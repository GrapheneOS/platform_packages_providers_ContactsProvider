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
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.providers.contacts.people.core.PeopleCacheRepository;
import com.android.providers.contacts.people.core.PeopleDirectoryQueryDispatcher;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.core.QueryArgsUtil;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * The {@link ContentProvider} that acts as a centralized hub for people-related data in the Android
 * system.
 *
 * <p>It orchestrates discovery of third-party "People Directories" and provides a unified,
 * read-only interface for clients to query person and group information across all available
 * sources.
 */
@NeededForTesting
public class PeopleProvider extends ContentProvider {
    private static final String TAG = "PeopleProvider";

    private PeopleDirectoryManager mDirectoryManager;
    private PeopleCacheRepository mPrefetchDb;
    private SinglePeopleDirectoryQuerier mSingleDirectoryQuerier;
    private NotificationDependencyManager mNotificationDependencyManager;
    private PeopleDirectoryQueryDispatcher mQueryDispatcher;

    private static final int MAX_CONCURRENT_QUERIES = 4;
    private final ThreadPoolExecutor mQueryExecutor =
            new ThreadPoolExecutor(
                    MAX_CONCURRENT_QUERIES,
                    MAX_CONCURRENT_QUERIES,
                    60L,
                    TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>());
    private final ExecutorService mDirectoryExecutor = Executors.newSingleThreadExecutor();
    private BroadcastReceiver mPackageChangeReceiver;

    @Override
    public boolean onCreate() {
        if (Log.isLoggable(TAG, Log.INFO)) {
            Log.i(TAG, "PeopleProvider.onCreate called");
        }
        Context context = Objects.requireNonNull(getContext());
        mQueryExecutor.allowCoreThreadTimeOut(true);
        mDirectoryManager = new PeopleDirectoryManager(context);
        mPrefetchDb = PeopleCacheRepository.getInstance(context);
        mSingleDirectoryQuerier = new SinglePeopleDirectoryQuerier(context, mPrefetchDb);
        mNotificationDependencyManager =
                new NotificationDependencyManager(context.getContentResolver());
        mQueryDispatcher =
                new PeopleDirectoryQueryDispatcher(
                        mQueryExecutor, mSingleDirectoryQuerier, mNotificationDependencyManager);

        // TODO (b/461859503): Prefetching classes (CallLogReader, ContactsReader,
        // PrefetchingQueue, RingDirectoryPrefetcher) are omitted here. We can add them later.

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
        Context context = Objects.requireNonNull(getContext());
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
        context.registerReceiver(mPackageChangeReceiver, intentFilter);
    }

    @Override
    public void shutdown() {
        super.shutdown();
        if (mPrefetchDb != null) {
            mPrefetchDb.close();
        }
        if (mPackageChangeReceiver != null) {
            getContext().unregisterReceiver(mPackageChangeReceiver);
            mPackageChangeReceiver = null;
        }
        mQueryExecutor.shutdown();
        mDirectoryExecutor.shutdown();
        try {
            if (!mQueryExecutor.awaitTermination(1, TimeUnit.SECONDS)) {
                mQueryExecutor.shutdownNow();
            }
            if (!mDirectoryExecutor.awaitTermination(1, TimeUnit.SECONDS)) {
                mDirectoryExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            mQueryExecutor.shutdownNow();
            mDirectoryExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Nullable
    @Override
    public Cursor query(
            @NonNull Uri uri,
            @Nullable String[] projection,
            @Nullable String selection,
            @Nullable String[] selectionArgs,
            @Nullable String sortOrder) {
        // TODO (b/461859503): maybe support the "/directories" case here?
        throw new UnsupportedOperationException(
                "Use query with Bundle arguments (query(Uri, String[], Bundle, CancellationSignal))"
                        + " instead.");
    }

    /**
     * Queries the People Provider.
     *
     * <p>If the URI is {@code /directories}, it returns the list of discovered directories.
     * Otherwise, it routes the query to the appropriate directories based on the query arguments.
     */
    @Override
    public Cursor query(
            @NonNull Uri uri,
            @Nullable String[] projection,
            @Nullable Bundle queryArgs,
            @Nullable CancellationSignal cancellationSignal) {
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
    }

    /** Refreshes data for a specific directory or triggers prefetching. */
    @Override
    public boolean refresh(
            @NonNull Uri uri,
            @Nullable Bundle extras,
            @Nullable CancellationSignal cancellationSignal) {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Received refresh: " + uri + ", extras: " + QueryArgsUtil.debugString(extras));
        }

        String packageName = getCallingPackage();
        if (packageName == null) {
            Log.e(TAG, "No calling package");
            return false;
        }

        PeopleDirectoryInfo directory =
                mDirectoryManager.getDirectoryInfosByPackageNames(List.of(packageName)).stream()
                        .findFirst()
                        .orElse(null);
        if (directory == null) {
            Log.e(TAG, "Not a directory provider: " + packageName);
            return false;
        }

        if (extras == null || extras.isEmpty()) {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "Empty refresh, triggering prefetch build for " + packageName);
            }
            // TODO (b/461859503): Prefetch logic goes here for the specific directory
            return true;
        }
        Uri directoryUri = extras.getParcelable(PeopleContract.QUERY_ARG_DEPENDENCY_URI, Uri.class);
        if (directoryUri == null) {
            Log.e(TAG, "No directory URI found in extras");
            return false;
        }
        mSingleDirectoryQuerier.queryForRefresh(
                directory, directoryUri, extras, cancellationSignal);
        mNotificationDependencyManager.notifyDependents(directoryUri, extras);
        return true;
    }

    @Override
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

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
