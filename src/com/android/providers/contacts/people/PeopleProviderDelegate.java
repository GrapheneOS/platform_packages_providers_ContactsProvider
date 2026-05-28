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

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Trace;
import android.provider.PeopleContract;
import java.util.function.Supplier;
import android.util.Log;

import com.android.providers.contacts.people.core.PeopleCacheRepository;
import com.android.providers.contacts.people.core.PeopleDirectoryQueryDispatcher;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.core.QueryArgsUtil;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;
import com.android.providers.contacts.people.prefetch.CallLogsReader;
import com.android.providers.contacts.people.prefetch.ContactsReader;
import com.android.providers.contacts.people.prefetch.PeopleDirectoryPrefetcher;
import com.android.providers.contacts.people.prefetch.PrefetchingQueue;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Delegate for {@link PeopleProvider} that handles the actual business logic. This separation
 * allows for better testability and dependency injection.
 */
public class PeopleProviderDelegate {
    private static final String TAG = "PeopleProviderDelegate";

    private final Context mContext;
    private final PeopleDirectoryManager mDirectoryManager;
    private final PeopleCacheRepository mPrefetchDb;
    private final SinglePeopleDirectoryQuerier mSingleDirectoryQuerier;
    private final NotificationDependencyManager mNotificationDependencyManager;
    private final PeopleDirectoryQueryDispatcher mQueryDispatcher;
    private final PeopleDirectoryPrefetcher mPrefetcher;
    private final ExecutorService mDirectoryExecutor;
    private final Supplier<PrefetchingQueue> mPrefetchingQueueSupplier;
    private PrefetchingQueue mPrefetchingQueue;

    private BroadcastReceiver mPackageChangeReceiver;

    /**
     * Constructor for PeopleProviderDelegate. All major dependencies are passed in to allow full
     * mocking in tests.
     */
    public PeopleProviderDelegate(
            @NonNull Context context,
            @NonNull PeopleDirectoryManager directoryManager,
            @NonNull SinglePeopleDirectoryQuerier singleDirectoryQuerier,
            @NonNull NotificationDependencyManager notificationDependencyManager,
            @NonNull PeopleCacheRepository prefetchDb,
            @NonNull PeopleDirectoryPrefetcher prefetcher,
            @NonNull PeopleDirectoryQueryDispatcher queryDispatcher,
            @NonNull Supplier<PrefetchingQueue> prefetchingQueueSupplier,
            @NonNull ExecutorService directoryExecutor) {
        mContext = context;
        mDirectoryManager = directoryManager;
        mSingleDirectoryQuerier = singleDirectoryQuerier;
        mNotificationDependencyManager = notificationDependencyManager;
        mPrefetchDb = prefetchDb;
        mPrefetcher = prefetcher;
        mQueryDispatcher = queryDispatcher;
        mPrefetchingQueueSupplier = prefetchingQueueSupplier;
        mDirectoryExecutor = directoryExecutor;
    }

    private synchronized PrefetchingQueue getPrefetchingQueue() {
        if (mPrefetchingQueue == null) {
            mPrefetchingQueue = mPrefetchingQueueSupplier.get();
        }
        return mPrefetchingQueue;
    }

    public boolean onCreate() {
        if (Log.isLoggable(TAG, Log.INFO)) {
            Log.i(TAG, "PeopleProviderDelegate.onCreate called");
        }
        discoverDirectories();
        registerPackageChangeReceiver();
        return true;
    }

    private void discoverDirectories() {
        Future<?> unused =
                mDirectoryExecutor.submit(
                        () -> {
                            try {
                                mDirectoryManager.discoverAndSyncDirectories();
                            } catch (Exception e) {
                                Log.e(TAG, "Failed to discover directories", e);
                            }
                        });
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
                                || Intent.ACTION_PACKAGE_REPLACED.equals(action)) {
                            if (Log.isLoggable(TAG, Log.DEBUG)) {
                                Log.d(TAG, "Package change detected, rediscovering directories.");
                            }
                            discoverDirectories();
                        }
                    }
                };
        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(Intent.ACTION_PACKAGE_ADDED);
        intentFilter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        intentFilter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        intentFilter.addDataScheme("package");
        mContext.registerReceiver(mPackageChangeReceiver, intentFilter);
    }

    public void shutdown() {
        if (mPrefetchingQueue != null) {
            mPrefetchingQueue.shutdown();
        }
        if (mPrefetchDb != null) {
            mPrefetchDb.close();
        }
        if (mPackageChangeReceiver != null) {
            mContext.unregisterReceiver(mPackageChangeReceiver);
            mPackageChangeReceiver = null;
        }
    }

    public Cursor query(
            @NonNull Uri uri,
            @Nullable String[] projection,
            @Nullable Bundle queryArgs,
            @Nullable CancellationSignal cancellationSignal) {
        Trace.beginSection("PeopleProviderDelegate.query");
        try {
            // TODO (b/461859503): check permissions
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
                throw new IllegalArgumentException("Unsupported URI: " + uri);
            }
            if (type == PeopleProviderUriType.DIRECTORIES) {
                return mDirectoryManager.queryDirectoriesTable(projection);
            }
            List<QueryArgsUtil.DirectoryQueryTarget> targets =
                    QueryArgsUtil.extractDirectoryQueryTargets(
                            queryArgs, mDirectoryManager::getDirectoryInfosByPackageNames);
            if (targets == null || targets.isEmpty()) {
                Log.w(TAG, "No matching directories or queries");
                String[] actualProjection = projection;
                if (actualProjection == null) {
                    actualProjection = type.getProjection();
                }
                return new MatrixCursor(actualProjection);
            }
            return mQueryDispatcher.dispatchQueries(targets, uri, projection, cancellationSignal);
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
                    mDirectoryManager
                            .getDirectoryInfosByPackageNames(List.of(callingPackage))
                            .stream()
                            .findFirst()
                            .orElse(null);
            if (directory == null) {
                Log.e(TAG, "Not a directory provider: " + callingPackage);
                return false;
            }

            if (extras == null || extras.isEmpty()) {
                if (Log.isLoggable(TAG, Log.DEBUG)) {
                    Log.d(TAG, "Empty refresh, pushing to prefetch queue for " + callingPackage);
                }
                getPrefetchingQueue().push(directory);
                return true;
            }
            Uri directoryUri =
                    extras.getParcelable(PeopleContract.QUERY_ARG_DEPENDENCY_URI, Uri.class);
            if (directoryUri == null) {
                Log.e(TAG, "No directory URI found in extras");
                return false;
            }
            Uri singleUri =
                    directoryUri.buildUpon().authority(directory.authority).clearQuery().build();
            mSingleDirectoryQuerier.queryForRefresh(
                    directory, singleUri, extras, cancellationSignal);
            mNotificationDependencyManager.notifyDependents(directoryUri, extras);
            return true;
        } finally {
            Trace.endSection();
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
            // TODO (b/461859503): add content type for Directory case
            default -> null;
        };
    }
}
