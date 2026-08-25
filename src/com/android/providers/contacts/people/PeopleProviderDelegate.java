/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License
 */

package com.android.providers.contacts.people;

import android.Manifest;
import android.annotation.NonNull;
import android.annotation.Nullable;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Trace;
import android.permission.flags.Flags;
import android.provider.PeopleContract;
import android.util.IndentingPrintWriter;
import android.util.Log;

import com.android.providers.contacts.people.core.DirectoryQuery;
import com.android.providers.contacts.people.core.PeopleCacheDao;
import com.android.providers.contacts.people.core.PeopleDirectoryQueryDispatcher;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.core.QueryArgsUtil;
import com.android.providers.contacts.people.core.QueryParam;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.maintenance.PeopleMaintenanceOrchestrator;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;
import com.android.providers.contacts.people.prefetch.PeopleChangeObserver;
import com.android.providers.contacts.util.ManageContactsPermissionHelper;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Delegate for {@link PeopleProvider} that handles the actual business logic. This separation
 * allows for better testability and dependency injection.
 */
public class PeopleProviderDelegate {
    private static final String TAG = "PeopleProviderDelegate";

    private final Context mContext;
    private final PeopleDirectoryManager mDirectoryManager;
    private final PeopleCacheDao mCacheDao;
    private final SinglePeopleDirectoryQuerier mSingleDirectoryQuerier;
    private final NotificationDependencyManager mNotificationDependencyManager;
    private final PeopleDirectoryQueryDispatcher mQueryDispatcher;
    private final PeopleMaintenanceOrchestrator mOrchestrator;
    private final ScheduledExecutorService mDirectoryExecutor;
    private final Object mDiscoverDirectoriesLock = new Object();
    private final Supplier<Long> mDiscoverDirectoriesDebounceDelayMsSupplier;
    private final Supplier<Long> mContentChangesDebounceMsSupplier;
    private Future<?> mDiscoverDirectoriesFuture;

    private BroadcastReceiver mPackageChangeReceiver;
    private PeopleChangeObserver mChangeObserver;

    /**
     * Constructor for PeopleProviderDelegate. All major dependencies are passed in to allow full
     * mocking in tests.
     */
    public PeopleProviderDelegate(
            @NonNull Context context,
            @NonNull PeopleDirectoryManager directoryManager,
            @NonNull SinglePeopleDirectoryQuerier singleDirectoryQuerier,
            @NonNull NotificationDependencyManager notificationDependencyManager,
            @NonNull PeopleCacheDao cacheDao,
            @NonNull PeopleDirectoryQueryDispatcher queryDispatcher,
            @NonNull PeopleMaintenanceOrchestrator orchestrator,
            @NonNull ScheduledExecutorService directoryExecutor,
            @NonNull Supplier<Long> discoverDirectoriesDebounceDelayMsSupplier,
            @NonNull Supplier<Long> contentChangesDebounceMsSupplier) {
        mContext = context;
        mDirectoryManager = directoryManager;
        mSingleDirectoryQuerier = singleDirectoryQuerier;
        mNotificationDependencyManager = notificationDependencyManager;
        mCacheDao = cacheDao;
        mQueryDispatcher = queryDispatcher;
        mOrchestrator = orchestrator;
        mDirectoryExecutor = directoryExecutor;
        mDiscoverDirectoriesDebounceDelayMsSupplier = discoverDirectoriesDebounceDelayMsSupplier;
        mContentChangesDebounceMsSupplier = contentChangesDebounceMsSupplier;
    }

    public boolean onCreate() {
        if (Log.isLoggable(TAG, Log.INFO)) {
            Log.i(TAG, "PeopleProviderDelegate.onCreate called");
        }
        // Pass 0 to run discovery immediately on startup, bypassing the debounce delay.
        discoverDirectories(0);
        registerPackageChangeReceiver();
        mChangeObserver =
                new PeopleChangeObserver(
                        mContext, mOrchestrator, mContentChangesDebounceMsSupplier.get());
        mChangeObserver.startObserving();
        return true;
    }

    private void discoverDirectories(long debounceMs) {
        synchronized (mDiscoverDirectoriesLock) {
            if (mDiscoverDirectoriesFuture != null) {
                mDiscoverDirectoriesFuture.cancel(false);
            }
            mDiscoverDirectoriesFuture =
                    mDirectoryExecutor.schedule(
                            () -> {
                                try {
                                    mDirectoryManager.discoverAndSyncDirectories();
                                } catch (Exception e) {
                                    Log.e(TAG, "Failed to discover directories", e);
                                }
                            },
                            debounceMs,
                            TimeUnit.MILLISECONDS);
        }
    }

    private void registerPackageChangeReceiver() {
        mPackageChangeReceiver =
                new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context ctx, Intent intent) {
                        String action = intent.getAction();
                        boolean isReplacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false);
                        if (isReplacing && !Intent.ACTION_PACKAGE_REPLACED.equals(action)) {
                            return;
                        }
                        if (Intent.ACTION_PACKAGE_ADDED.equals(action)
                                || Intent.ACTION_PACKAGE_REMOVED.equals(action)
                                || Intent.ACTION_PACKAGE_REPLACED.equals(action)
                                || Intent.ACTION_PACKAGE_CHANGED.equals(action)) {
                            if (Log.isLoggable(TAG, Log.DEBUG)) {
                                Log.d(
                                        TAG,
                                        "Package change detected ("
                                                + action
                                                + "), rediscovering directories.");
                            }
                            discoverDirectories(mDiscoverDirectoriesDebounceDelayMsSupplier.get());
                        }
                    }
                };
        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(Intent.ACTION_PACKAGE_ADDED);
        intentFilter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        intentFilter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        intentFilter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        intentFilter.addDataScheme("package");
        mContext.registerReceiver(mPackageChangeReceiver, intentFilter);
    }

    public void shutdown() {
        if (mOrchestrator != null) {
            mOrchestrator.shutdown();
        }
        if (mChangeObserver != null) {
            mChangeObserver.shutdown();
            mChangeObserver = null;
        }
        if (mCacheDao != null) {
            mCacheDao.close();
        }
        if (mPackageChangeReceiver != null) {
            mContext.unregisterReceiver(mPackageChangeReceiver);
            mPackageChangeReceiver = null;
        }
        synchronized (mDiscoverDirectoriesLock) {
            if (mDiscoverDirectoriesFuture != null) {
                mDiscoverDirectoriesFuture.cancel(false);
                mDiscoverDirectoriesFuture = null;
            }
        }
    }

    public Cursor query(
            @NonNull String callingPackage,
            @NonNull Uri uri,
            @Nullable String[] projection,
            @Nullable Bundle queryArgs,
            @Nullable CancellationSignal cancellationSignal) {
        Trace.beginSection("PeopleProviderDelegate.query");
        try {
            enforceManageContactsPermissions();
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(
                        TAG,
                        "Received query: "
                                + uri
                                + ", queryArgs: "
                                + QueryArgsUtil.debugString(queryArgs));
            }
            PeopleProviderUriType type = PeopleProviderUriType.matchUri(uri);
            if (type == null) {
                Log.w(TAG, "query() failed: unsupported URI: " + uri);
                throw new IllegalArgumentException("Unsupported URI: " + uri);
            }

            Predicate<String> canAccess =
                    targetPackage -> isPackageVisible(callingPackage, targetPackage);

            if (type == PeopleProviderUriType.DIRECTORIES) {
                return mDirectoryManager.queryDirectoriesTable(canAccess, projection);
            }

            Predicate<String> isPackageValid =
                    targetPackage -> {
                        boolean isDir =
                                mDirectoryManager.getDirectoryInfoByPackageName(targetPackage)
                                        != null;
                        boolean isVisible = canAccess.test(targetPackage);
                        if (!isVisible) {
                            Log.w(TAG, "Filtering out invisible target package: " + targetPackage);
                        }
                        return isDir && isVisible;
                    };
            List<DirectoryQuery> directoryQueries =
                    QueryArgsUtil.extractDirectoryQueries(queryArgs, type, isPackageValid);

            if (directoryQueries == null || directoryQueries.isEmpty()) {
                Log.w(TAG, "No matching directories or queries");
                String[] actualProjection = projection;
                if (actualProjection == null) {
                    actualProjection = type.getProjection();
                }
                return new MatrixCursor(actualProjection);
            }

            Cursor cursor =
                    mQueryDispatcher.dispatchQueries(
                            directoryQueries, uri, projection, cancellationSignal);
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(
                        TAG,
                        "Query completed with "
                                + (cursor != null ? cursor.getCount() : 0)
                                + " rows for "
                                + callingPackage);
            }
            return cursor;
        } finally {
            Trace.endSection();
        }
    }

    public boolean refresh(
            @NonNull String callingPackage,
            @NonNull Uri uri,
            @Nullable Bundle extras,
            @Nullable CancellationSignal cancellationSignal) {
        Trace.beginSection("PeopleProviderDelegate.refresh");
        try {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(
                        TAG,
                        "Received refresh: "
                                + uri
                                + ", extras: "
                                + QueryArgsUtil.debugString(extras));
            }

            PeopleDirectoryInfo directory =
                    mDirectoryManager.getDirectoryInfoByPackageName(callingPackage);
            if (directory == null) {
                if (Log.isLoggable(TAG, Log.DEBUG)) {
                    Log.d(
                            TAG,
                            "Directory info not indexed for "
                                    + callingPackage
                                    + ", performing on-demand discovery.");
                }
                mDirectoryManager.discoverAndSyncDirectories();
                directory = mDirectoryManager.getDirectoryInfoByPackageName(callingPackage);
            }
            if (directory == null) {
                Log.e(TAG, "Not a directory provider: " + callingPackage);
                return false;
            }

            if (extras == null || extras.isEmpty()) {
                boolean accepted =
                        mOrchestrator.requestPackageSync(
                                callingPackage, /* isTriggeredByVoipAppRequest= */ true);
                if (!accepted) {
                    Log.w(TAG, "Dropping rate-limited refresh request for " + callingPackage);
                }
                return accepted;
            }
            Uri directoryUri =
                    extras.getParcelable(PeopleContract.QUERY_ARG_DEPENDENCY_URI, Uri.class);
            if (directoryUri == null) {
                Log.e(TAG, "No directory URI found in extras");
                return false;
            }
            PeopleProviderUriType uriType = PeopleProviderUriType.matchUri(directoryUri);
            if (uriType == null) {
                Log.e(TAG, "Unsupported directory URI: " + directoryUri);
                return false;
            }
            DirectoryQuery query =
                    QueryArgsUtil.extractSingleDirectoryQuery(
                            extras, uriType, callingPackage::equals);
            if (query == null) {
                Log.e(TAG, "Invalid directory query in refresh extras");
                return false;
            }
            mOrchestrator.requestTargetedSync(
                    query,
                    /* isTriggeredByNewCallLog= */ false,
                    /* isTriggeredByVoipAppRequest= */ true);
            return true;
        } finally {
            Trace.endSection();
        }
    }

    public Bundle call(
            @NonNull String callingPackage,
            @Nullable String method,
            @Nullable String arg,
            @Nullable Bundle extras) {
        if (method == null
                || !PeopleContract.Intents.METHOD_CREATE_INTERACTION_INTENT.equals(method)) {
            Log.w(TAG, "call() failed: Unsupported call method: " + method);
            return null;
        }
        if (extras == null) {
            Log.w(TAG, "call() failed: extras bundle is null");
            throw new IllegalArgumentException("Extras bundle cannot be null");
        }
        enforceManageContactsPermissions();

        // Parse query and interaction variables
        String interactionType =
                extras.getString(PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_TYPE);
        if (interactionType == null) {
            Log.w(TAG, "call() failed: missing interaction type");
            throw new IllegalArgumentException("Missing interaction type");
        }
        Bundle queryArgs =
                extras.getParcelable(PeopleContract.Intents.EXTRA_PEOPLE_QUERY_ARGS, Bundle.class);
        if (queryArgs == null) {
            Log.w(TAG, "call() failed: query arguments bundle is null");
            throw new IllegalArgumentException("Query arguments bundle cannot be null");
        }
        DirectoryQuery directoryQuery =
                QueryArgsUtil.extractSingleDirectoryQuery(
                        queryArgs, PeopleProviderUriType.PERSON, pkg -> true);
        if (directoryQuery == null) {
            IllegalArgumentException e =
                    new IllegalArgumentException(
                            "Query request lists cannot be empty and must contain exactly one"
                                    + " subquery");
            Log.w(TAG, "call() failed: failed to extract target package from query args", e);
            throw e;
        }
        String targetPackage = directoryQuery.getPackageName();

        // Enforce package visibility
        boolean isInvalidTarget = false;

        // 1. Enforce that the target package is a registered People Directory
        List<PeopleDirectoryInfo> matchedDirs =
                mDirectoryManager.getDirectoryInfosByPackageNames(List.of(targetPackage));
        if (matchedDirs == null || matchedDirs.isEmpty()) {
            isInvalidTarget = true;
            Log.w(TAG, "call() failed: target package '" + targetPackage + "' is not recognized");
        }
        // 2. Enforce package visibility (if registered and not self)
        else if (!isPackageVisible(callingPackage, targetPackage)) {
            isInvalidTarget = true;
            Log.w(
                    TAG,
                    "call() failed: target package '"
                            + targetPackage
                            + "' is not visible to "
                            + callingPackage);
        }

        if (isInvalidTarget) {
            throw new IllegalArgumentException(
                    "Target package '"
                            + targetPackage
                            + "' is not a recognized People Directory app.");
        }

        PendingIntent pendingIntent =
                createSecureInteractionIntent(
                        targetPackage,
                        interactionType,
                        queryArgs,
                        callingPackage,
                        directoryQuery);
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Created interaction PendingIntent for target package: "
                            + targetPackage
                            + ", interactionType: "
                            + interactionType
                            + ", caller: "
                            + callingPackage);
        }

        Bundle result = new Bundle();
        result.putParcelable(
                PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_PENDING_INTENT, pendingIntent);
        return result;
    }

    private PendingIntent createSecureInteractionIntent(
            @NonNull String targetPackage,
            @NonNull String interactionType,
            @NonNull Bundle queryArgs,
            @NonNull String callingPackage,
            @NonNull DirectoryQuery directoryQuery) {
        Intent intent = new Intent(PeopleContract.Intents.ACTION_START_PEOPLE_INTERACTION);
        intent.setPackage(targetPackage);
        intent.setIdentifier(
                generateInteractionIdentifier(
                        callingPackage, targetPackage, interactionType, directoryQuery));
        intent.putExtra(PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_TYPE, interactionType);
        intent.putExtra(PeopleContract.Intents.EXTRA_PEOPLE_QUERY_ARGS, queryArgs);
        intent.putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://" + callingPackage));

        // Verify that the target app can accept the Intent
        List<ResolveInfo> resolveInfos =
                mContext.getPackageManager()
                        .queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0));
        if (resolveInfos == null || resolveInfos.isEmpty()) {
            Log.w(
                    TAG,
                    "createSecureInteractionIntent() failed: target package '"
                            + targetPackage
                            + "' does not expose any Activity to handle "
                            + PeopleContract.Intents.ACTION_START_PEOPLE_INTERACTION);
            throw new IllegalArgumentException(
                    "Target package '"
                            + targetPackage
                            + "' does not expose any Activity declared to handle the interaction"
                            + " intent.");
        }

        ActivityOptions options =
                ActivityOptions.makeBasic()
                        .setPendingIntentCreatorBackgroundActivityStartMode(
                                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
        return PendingIntent.getActivity(
                mContext,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT,
                options.toBundle());
    }

    /**
     * Generates a deterministic canonical identifier string for an interaction request.
     * Setting this on {@link Intent#setIdentifier(String)} ensures that {@link Intent#filterEquals}
     * distinguishes requests for different contacts, interaction types, and calling apps, while
     * allowing ActivityManagerService to reuse cached {@link PendingIntent} tokens for identical
     * requests.
     */
    private static String generateInteractionIdentifier(
            @NonNull String callingPackage,
            @NonNull String targetPackage,
            @NonNull String interactionType,
            @NonNull DirectoryQuery directoryQuery) {
        return "people_interaction:"
                + callingPackage
                + ":"
                + targetPackage
                + ":"
                + interactionType
                + ":"
                + directoryQuery.hashCode();
    }

    private void enforceManageContactsPermissions() {
        if (Flags.manageContactsPermissionEnabled()) {
            ManageContactsPermissionHelper.enforceCallingOrSelfManageContactsPermission(mContext);
        } else {
            mContext.enforceCallingOrSelfPermission(
                    Manifest.permission.READ_CONTACTS,
                    "READ_CONTACTS permission required to access People Provider");
        }
    }

    public String getType(Uri uri) {
        PeopleProviderUriType type = PeopleProviderUriType.matchUri(uri);
        if (type == null) {
            return null;
        }
        return switch (type) {
            case PeopleProviderUriType.PERSON -> PeopleContract.Persons.CONTENT_TYPE;
            case PeopleProviderUriType.GROUP -> PeopleContract.Groups.CONTENT_TYPE;
            case PeopleProviderUriType.DIRECTORIES -> PeopleContract.Directory.CONTENT_TYPE;
            default -> null;
        };
    }

    private boolean isPackageVisible(
            @NonNull String callingPackage, @NonNull String targetPackage) {
        if (callingPackage.equals(mContext.getPackageName())) {
            return true;
        }
        try {
            return mContext.getPackageManager().canPackageQuery(callingPackage, targetPackage);
        } catch (PackageManager.NameNotFoundException e) {
            Log.e(TAG, "Failed to check package visibility for " + targetPackage, e);
            return false;
        }
    }

    /** Dumps People Provider internal state for bug reports and dumpsys. */
    public void dump(FileDescriptor fd, PrintWriter writer, String[] args) {
        IndentingPrintWriter ipw = new IndentingPrintWriter(writer, "  ");
        ipw.println("PEOPLE PROVIDER (com.android.people):");
        ipw.increaseIndent();

        ipw.println("Registered People Directories:");
        ipw.increaseIndent();
        List<PeopleDirectoryInfo> dirs = mDirectoryManager.getAllDirectoryInfos();
        if (dirs.isEmpty()) {
            ipw.println("(none)");
        } else {
            for (PeopleDirectoryInfo dir : dirs) {
                ipw.printf(
                        "id=%d pkg=%s authority=%s\n",
                        dir.id(), dir.packageName(), dir.authority());
            }
        }
        ipw.decreaseIndent();
    }
}
