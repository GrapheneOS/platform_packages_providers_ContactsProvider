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
package com.android.providers.contacts.people.core;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Dispatches queries to multiple directories in parallel, enforces timeouts, and merges the
 * results.
 */
@NeededForTesting
public class PeopleDirectoryQueryDispatcher {
    private static final String TAG = "PeopleDirQueryDisp";
    private static final long PER_DIRECTORY_TIMEOUT_MS = 1000L;

    private final ThreadPoolExecutor mQueryExecutor;
    private final ScheduledExecutorService mCancellationTimeoutExecutor;
    private final SinglePeopleDirectoryQuerier mSingleDirectoryQuerier;
    private final NotificationDependencyManager mNotificationDependencyManager;

    private record TargetPartition(
            @NonNull List<PeopleModels.PeopleQueryResult> cachedResults,
            @NonNull List<QueryArgsUtil.DirectoryQueryTarget> missTargets) {}

    /**
     * Constructs a new dispatcher with required dependencies.
     *
     * @param queryExecutor The executor to run queries in parallel.
     * @param cancellationTimeoutExecutor The scheduled executor to enforce active execution
     *     timeouts.
     * @param singleDirectoryQuerier The querier to perform queries on a single directory.
     * @param notificationDependencyManager The manager to handle notification URI dependencies.
     */
    public PeopleDirectoryQueryDispatcher(
            ThreadPoolExecutor queryExecutor,
            ScheduledExecutorService cancellationTimeoutExecutor,
            SinglePeopleDirectoryQuerier singleDirectoryQuerier,
            NotificationDependencyManager notificationDependencyManager) {
        mQueryExecutor = queryExecutor;
        mCancellationTimeoutExecutor = cancellationTimeoutExecutor;
        mSingleDirectoryQuerier = singleDirectoryQuerier;
        mNotificationDependencyManager = notificationDependencyManager;
    }

    /**
     * Dispatches queries to the targeted directories in parallel and returns a merged cursor.
     * Generates a notification URI and attaches it to the merged cursor extras.
     */
    @Nullable
    public Cursor dispatchQueries(
            @NonNull List<QueryArgsUtil.DirectoryQueryTarget> targets,
            @NonNull Uri originalUri,
            @Nullable String[] originalProjection,
            @Nullable CancellationSignal cancellationSignal) {
        if (targets.isEmpty()) return null;

        Uri notificationUri = mNotificationDependencyManager.generateNotificationUri();
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Generated notification URI: " + notificationUri);
        }

        // 1. Query local SQLite cache first across all targets
        TargetPartition partition =
                queryCacheAndPartitionTargets(targets, originalUri, notificationUri);

        // 2. If cache miss occurred, trigger asynchronous backfill ONLY for missing targets
        if (!partition.missTargets().isEmpty()) {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "Cache miss detected. Triggering asynchronous fast priority backfill.");
            }
            dispatchQueriesForBackfillAsync(partition.missTargets(), originalUri, notificationUri);
        }

        // 3. Convert results or return empty MatrixCursor fallback
        if (partition.cachedResults().isEmpty()) {
            return createEmptyCursorWithNotification(
                    originalUri, originalProjection, notificationUri);
        }

        // 4. Return cached results with notification URI attached so clients can listen for
        // updates
        Cursor resultCursor =
                convertResultsToCursor(
                        partition.cachedResults(), originalProjection, notificationUri);
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Set notification URI: " + notificationUri);
        }
        return resultCursor;
    }

    private TargetPartition queryCacheAndPartitionTargets(
            @NonNull List<QueryArgsUtil.DirectoryQueryTarget> targets,
            @NonNull Uri originalUri,
            @NonNull Uri notificationUri) {
        List<PeopleModels.PeopleQueryResult> cachedResults = new ArrayList<>();
        List<QueryArgsUtil.DirectoryQueryTarget> missTargets = new ArrayList<>();
        for (QueryArgsUtil.DirectoryQueryTarget target : targets) {
            PeopleDirectoryInfo directory = target.directory();
            Bundle singleArgs = target.queryArgs();
            Uri singleUri =
                    originalUri.buildUpon().authority(directory.authority).clearQuery().build();
            mNotificationDependencyManager.addDependency(notificationUri, singleUri, singleArgs);
            PeopleModels.PeopleQueryResult res =
                    mSingleDirectoryQuerier.queryCachedOnly(directory, singleUri, singleArgs);
            if (res != null) {
                cachedResults.add(res);
            } else {
                missTargets.add(target);
            }
        }
        return new TargetPartition(cachedResults, missTargets);
    }

    private Cursor createEmptyCursorWithNotification(
            @NonNull Uri originalUri,
            @Nullable String[] originalProjection,
            @NonNull Uri notificationUri) {
        PeopleProviderUriType type = PeopleProviderUriType.matchUri(originalUri);
        String[] actualProjection =
                originalProjection != null
                        ? originalProjection
                        : (type != null ? type.getProjection() : new String[0]);
        MatrixCursor emptyCursor = new MatrixCursor(actualProjection);
        Bundle extras = new Bundle();
        extras.putParcelable(PeopleContract.EXTRA_NOTIFICATION_URI, notificationUri);
        emptyCursor.setExtras(extras);
        return emptyCursor;
    }

    private Cursor convertResultsToCursor(
            @NonNull List<PeopleModels.PeopleQueryResult> cachedResults,
            @Nullable String[] originalProjection,
            @NonNull Uri notificationUri) {
        Cursor resultCursor;
        if (cachedResults.get(0) instanceof PeopleModels.PersonQueryResult) {
            List<PeopleModels.Person> combinedPersons =
                    cachedResults.stream()
                            .map(res -> ((PeopleModels.PersonQueryResult) res).persons())
                            .flatMap(List::stream)
                            .collect(Collectors.toList());
            resultCursor = PeopleModels.convertPersonsToCursor(combinedPersons, originalProjection);
        } else {
            List<PeopleModels.Group> combinedGroups =
                    cachedResults.stream()
                            .map(res -> ((PeopleModels.GroupQueryResult) res).groups())
                            .flatMap(List::stream)
                            .collect(Collectors.toList());
            resultCursor = PeopleModels.convertGroupsToCursor(combinedGroups, originalProjection);
        }
        Bundle extras = new Bundle();
        extras.putParcelable(PeopleContract.EXTRA_NOTIFICATION_URI, notificationUri);
        resultCursor.setExtras(extras);
        return resultCursor;
    }

    /** Asynchronously dispatches backfill queries to the fixed thread pool. */
    private void dispatchQueriesForBackfillAsync(
            @NonNull List<QueryArgsUtil.DirectoryQueryTarget> targets,
            @NonNull Uri originalUri,
            @NonNull Uri notificationUri) {
        if (targets.isEmpty()) return;

        AtomicInteger remainingTasks = new AtomicInteger(targets.size());
        AtomicBoolean cacheUpdated = new AtomicBoolean(false);

        for (QueryArgsUtil.DirectoryQueryTarget target : targets) {
            executeSingleBackfillTask(
                    target, originalUri, notificationUri, remainingTasks, cacheUpdated);
        }
    }

    private void executeSingleBackfillTask(
            @NonNull QueryArgsUtil.DirectoryQueryTarget target,
            @NonNull Uri originalUri,
            @NonNull Uri notificationUri,
            @NonNull AtomicInteger remainingTasks,
            @NonNull AtomicBoolean cacheUpdated) {
        PeopleDirectoryInfo directory = target.directory();
        Bundle singleArgs = target.queryArgs();
        Uri singleUri = originalUri.buildUpon().authority(directory.authority).clearQuery().build();

        mQueryExecutor.execute(
                () -> {
                    AtomicBoolean completedOrCancelled = new AtomicBoolean(false);
                    CancellationSignal cancelSignal = new CancellationSignal();

                    // Instantly schedule active execution cancellation timer.
                    ScheduledFuture<?> timer = null;
                    try {
                        timer =
                                mCancellationTimeoutExecutor.schedule(
                                        () -> {
                                            if (completedOrCancelled.compareAndSet(false, true)) {
                                                Log.w(
                                                        TAG,
                                                        "Directory backfill timed out: "
                                                                + directory.packageName);
                                                cancelSignal.cancel();
                                                checkBatchCompletionAndNotify(
                                                        remainingTasks,
                                                        cacheUpdated,
                                                        singleUri,
                                                        singleArgs);
                                            }
                                        },
                                        PER_DIRECTORY_TIMEOUT_MS,
                                        TimeUnit.MILLISECONDS);

                        PeopleModels.PeopleQueryResult res =
                                mSingleDirectoryQuerier.query(
                                        directory, singleUri, singleArgs, cancelSignal);
                        if (completedOrCancelled.compareAndSet(false, true)) {
                            timer.cancel(false);
                            if (res != null) {
                                cacheUpdated.set(true);
                            }
                            checkBatchCompletionAndNotify(
                                    remainingTasks, cacheUpdated, singleUri, singleArgs);
                        }
                    } catch (Exception e) {
                        if (completedOrCancelled.compareAndSet(false, true)) {
                            if (timer != null) {
                                timer.cancel(false);
                            }
                            Log.e(
                                    TAG,
                                    "Directory backfill task failed for " + directory.packageName,
                                    e);
                            checkBatchCompletionAndNotify(
                                    remainingTasks, cacheUpdated, singleUri, singleArgs);
                        }
                    }
                });
    }

    private void checkBatchCompletionAndNotify(
            @NonNull AtomicInteger remainingTasks,
            @NonNull AtomicBoolean cacheUpdated,
            @NonNull Uri dependencyUri,
            @Nullable Bundle dependencyArgs) {
        // Only notify if the backfill batch finishes its run (all successful, failed, or
        // cancelled), and at least one backfill task was successful
        if (remainingTasks.decrementAndGet() == 0 && cacheUpdated.get()) {
            mNotificationDependencyManager.notifyDependents(dependencyUri, dependencyArgs);
        }
    }
}
