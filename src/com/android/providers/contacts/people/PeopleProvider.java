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
import android.os.Trace;
import android.provider.DeviceConfig;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.providers.contacts.people.core.PeopleCacheDao;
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
import com.android.providers.contacts.people.maintenance.PeopleMaintenanceFactory;
import com.android.providers.contacts.people.maintenance.PeopleMaintenanceJobAdapter;
import com.android.providers.contacts.people.maintenance.PeopleMaintenanceOrchestrator;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.List;
import java.util.function.Supplier;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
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

    private static final long DISCOVER_DIRECTORIES_DEBOUNCE_DELAY_MS = 30000;

    private PeopleProviderDelegate mDelegate;
    private PeopleMaintenanceJobAdapter mJobAdapter;
    private ThreadPoolExecutor mQueryExecutor;
    private ScheduledExecutorService mCancellationTimeoutExecutor;
    private ScheduledExecutorService mDirectoryExecutor;

    @Override
    public boolean onCreate() {
        if (Log.isLoggable(TAG, Log.INFO)) {
            Log.i(TAG, "PeopleProvider.onCreate called");
        }
        Context context = Objects.requireNonNull(getContext());

        // Create executors
        mQueryExecutor =
                new ThreadPoolExecutor(4, 4, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        mQueryExecutor.allowCoreThreadTimeOut(true);
        mCancellationTimeoutExecutor = Executors.newSingleThreadScheduledExecutor();
        mDirectoryExecutor = Executors.newSingleThreadScheduledExecutor();

        // Create dependencies for the delegate
        PeopleDirectoryManager directoryManager = new PeopleDirectoryManager(context);
        PeopleCacheDao cacheDao = PeopleCacheDao.getInstance(context);
        SinglePeopleDirectoryQuerier singleDirectoryQuerier =
                new SinglePeopleDirectoryQuerier(context, cacheDao);
        NotificationDependencyManager notificationDependencyManager =
                new NotificationDependencyManager(context.getContentResolver());
        CallLogsReader callLogsReader = new CallLogsReader(context.getContentResolver());
        ContactsReader contactsReader = new ContactsReader(context.getContentResolver());

        PeopleDirectoryPrefetcher prefetcher =
                new PeopleDirectoryPrefetcher(
                        context,
                        singleDirectoryQuerier,
                        callLogsReader,
                        contactsReader,
                        cacheDao);

        PeopleDirectoryQueryDispatcher queryDispatcher =
                new PeopleDirectoryQueryDispatcher(
                        mQueryExecutor,
                        mCancellationTimeoutExecutor,
                        singleDirectoryQuerier,
                        notificationDependencyManager);

        Supplier<PrefetchingQueue> prefetchingQueueSupplier =
                () ->
                        new PrefetchingQueue(
                                context,
                                directory -> {
                                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                                        Log.d(
                                                TAG,
                                                "Prefetching directory: " + directory.packageName);
                                    }
                                    Trace.beginSection("PeopleProvider.prefetchDirectory");
                                    try {
                                        prefetcher.prefetchDirectory(directory);
                                    } finally {
                                        Trace.endSection();
                                    }
                                });

        PeopleMaintenanceOrchestrator orchestrator =
                PeopleMaintenanceFactory.create(
                        context,
                        directoryManager,
                        singleDirectoryQuerier,
                        notificationDependencyManager,
                        callLogsReader,
                        contactsReader,
                        cacheDao,
                        mDirectoryExecutor);

        mJobAdapter = orchestrator.getJobAdapter();

        mDelegate =
                new PeopleProviderDelegate(
                        context,
                        directoryManager,
                        singleDirectoryQuerier,
                        notificationDependencyManager,
                        cacheDao,
                        prefetcher,
                        queryDispatcher,
                        prefetchingQueueSupplier,
                        mDirectoryExecutor,
                        () -> DeviceConfig.getLong(
                                DeviceConfig.NAMESPACE_CONTACTS_PROVIDER,
                                "discover_directories_debounce_delay_ms",
                                DISCOVER_DIRECTORIES_DEBOUNCE_DELAY_MS));

        return mDelegate.onCreate();
    }

    @Override
    public void shutdown() {
        super.shutdown();
        if (mDelegate != null) {
            mDelegate.shutdown();
        }
        if (mQueryExecutor != null) {
            mQueryExecutor.shutdown();
        }
        if (mCancellationTimeoutExecutor != null) {
            mCancellationTimeoutExecutor.shutdown();
        }
        if (mDirectoryExecutor != null) {
            mDirectoryExecutor.shutdown();
        }
        try {
            if (mQueryExecutor != null && !mQueryExecutor.awaitTermination(1, TimeUnit.SECONDS)) {
                mQueryExecutor.shutdownNow();
            }
            if (mCancellationTimeoutExecutor != null
                    && !mCancellationTimeoutExecutor.awaitTermination(1, TimeUnit.SECONDS)) {
                mCancellationTimeoutExecutor.shutdownNow();
            }
            if (mDirectoryExecutor != null
                    && !mDirectoryExecutor.awaitTermination(1, TimeUnit.SECONDS)) {
                mDirectoryExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            if (mQueryExecutor != null) mQueryExecutor.shutdownNow();
            if (mCancellationTimeoutExecutor != null) mCancellationTimeoutExecutor.shutdownNow();
            if (mDirectoryExecutor != null) mDirectoryExecutor.shutdownNow();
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
        throw new UnsupportedOperationException(
                "Use query with Bundle arguments (query(Uri, String[], Bundle, CancellationSignal))"
                        + " instead.");
    }

    @Override
    public Cursor query(
            @NonNull Uri uri,
            @Nullable String[] projection,
            @Nullable Bundle queryArgs,
            @Nullable CancellationSignal cancellationSignal) {
        String callingPackage = getCallingPackage();
        if (callingPackage == null) {
            Log.e(TAG, "query() failed: cannot resolve calling package name");
            return null;
        }
        return mDelegate.query(callingPackage, uri, projection, queryArgs, cancellationSignal);
    }

    @Override
    public boolean refresh(
            @NonNull Uri uri,
            @Nullable Bundle extras,
            @Nullable CancellationSignal cancellationSignal) {
        String callingPackage = getCallingPackage();
        if (callingPackage == null) {
            Log.e(TAG, "No calling package");
            return false;
        }
        return mDelegate.refresh(callingPackage, uri, extras, cancellationSignal);
    }

    @Override
    public String getType(Uri uri) {
        return mDelegate.getType(uri);
    }

    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        String callingPackage = getCallingPackage();
        if (callingPackage == null) {
            Log.e(TAG, "call() failed: cannot resolve calling package name");
            throw new SecurityException("Cannot resolve calling package name.");
        }

        return mDelegate.call(callingPackage, method, arg, extras);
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

    @NonNull
    public PeopleMaintenanceJobAdapter getJobAdapter() {
        return mJobAdapter;
    }
}
