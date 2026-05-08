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
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.util.Log;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

/**
 * Dispatches queries to multiple directories in parallel, enforces timeouts, and merges the
 * results.
 */
@NeededForTesting
public class PeopleDirectoryQueryDispatcher {
    private static final String TAG = "PeopleDirQueryDisp";
    private static final long PER_DIRECTORY_TIMEOUT_MS = 1000L;
    private static final long OVERALL_TIMEOUT_MS = 5000L;

    private final ThreadPoolExecutor mQueryExecutor;
    private final SinglePeopleDirectoryQuerier mSingleDirectoryQuerier;
    private final NotificationDependencyManager mNotificationDependencyManager;

    private record QueryTaskResult(
            @Nullable PeopleModels.PeopleQueryResult queryResult,
            @NonNull PeopleDirectoryInfo directory) {}

    /**
     * Constructs a new dispatcher with required dependencies.
     *
     * @param queryExecutor The executor to run queries in parallel.
     * @param singleDirectoryQuerier The querier to perform queries on a single directory.
     * @param notificationDependencyManager The manager to handle notification URI dependencies.
     */
    public PeopleDirectoryQueryDispatcher(
            ThreadPoolExecutor queryExecutor,
            SinglePeopleDirectoryQuerier singleDirectoryQuerier,
            NotificationDependencyManager notificationDependencyManager) {
        mQueryExecutor = queryExecutor;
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
        Uri notificationUri = mNotificationDependencyManager.generateNotificationUri();
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Generated notification URI: " + notificationUri);
        }

        if (targets.isEmpty()) return null;

        ExecutorCompletionService<QueryTaskResult> completionService =
                new ExecutorCompletionService<>(mQueryExecutor);

        // 1. Submit parallel execution tasks
        List<Future<QueryTaskResult>> futures =
                submitQueries(
                        targets,
                        originalUri,
                        notificationUri,
                        cancellationSignal,
                        completionService);

        // 2. Collect matching directory results out-of-order under timeout limits
        List<PeopleModels.PeopleQueryResult> results =
                collectResults(targets.size(), completionService, cancellationSignal);

        // 3. Safe cleanup: cancel any remaining running task threads
        cancelOutstandingTasks(futures);

        // TODO (b/461859503): consider returning empty cursor instead of null. We will need to move
        // the URI matching logic to here to determine projections first.
        if (results.isEmpty()) return null;

        // 4. Map the collected POJO data models back into a projection-filtered MatrixCursor
        // Since all results are guaranteed to be the same type, we can pick the first one to
        // determine whether we need to convert a list of Person or Group back into a Cursor.
        Cursor resultCursor;
        if (results.get(0) instanceof PeopleModels.PersonQueryResult) {
            List<PeopleModels.Person> combinedPersons =
                    results.stream()
                            .map(res -> ((PeopleModels.PersonQueryResult) res).persons())
                            .flatMap(List::stream)
                            .collect(Collectors.toList());
            resultCursor = PeopleModels.convertPersonsToCursor(combinedPersons, originalProjection);
        } else {
            List<PeopleModels.Group> combinedGroups =
                    results.stream()
                            .map(res -> ((PeopleModels.GroupQueryResult) res).groups())
                            .flatMap(List::stream)
                            .collect(Collectors.toList());
            resultCursor = PeopleModels.convertGroupsToCursor(combinedGroups, originalProjection);
        }

        // 5. Populate cursor notification extras metadata context
        Bundle extras = new Bundle();
        // TODO (b/461859503): move the hardcoded string to PeopleContract. We don't use
        // setNotificationUri because the setNotificationUri API seems to have a bug
        // (b/37056032), OR may not be used for the intended purpose, where the result cursor's
        // getNotificationUri in a different process would not get the set URI (it will get null).
        extras.putParcelable("notification_uri", notificationUri);
        resultCursor.setExtras(extras);

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Set notification URI: " + notificationUri);
        }

        return resultCursor;
    }

    @NonNull
    private List<Future<QueryTaskResult>> submitQueries(
            @NonNull List<QueryArgsUtil.DirectoryQueryTarget> targets,
            @NonNull Uri originalUri,
            @NonNull Uri notificationUri,
            @Nullable CancellationSignal cancellationSignal,
            @NonNull ExecutorCompletionService<QueryTaskResult> completionService) {
        List<Future<QueryTaskResult>> futures = new ArrayList<>();
        for (QueryArgsUtil.DirectoryQueryTarget target : targets) {
            PeopleDirectoryInfo directory = target.directory();
            Bundle singleArgs = target.queryArgs();
            Uri singleUri =
                    originalUri.buildUpon().authority(directory.authority).clearQuery().build();
            mNotificationDependencyManager.addDependency(notificationUri, singleUri, singleArgs);

            futures.add(
                    completionService.submit(
                            () -> {
                                PeopleModels.PeopleQueryResult res =
                                        mSingleDirectoryQuerier.query(
                                                directory,
                                                singleUri,
                                                singleArgs,
                                                cancellationSignal);
                                return new QueryTaskResult(res, directory);
                            }));
        }
        return futures;
    }

    @NonNull
    private List<PeopleModels.PeopleQueryResult> collectResults(
            int totalCount,
            @NonNull ExecutorCompletionService<QueryTaskResult> completionService,
            @Nullable CancellationSignal cancellationSignal) {

        // NOTE: this code is not strictly respecting PER_DIRECTORY_TIMEOUT_MS. There is nothing
        // we can do if a directory does not respect the cancellation signal, and therefore causing
        // a thread leak. It is worth thinking about a defensive mechanism to mitigate this.

        List<PeopleModels.PeopleQueryResult> results = new ArrayList<>();
        long startTime = System.currentTimeMillis();

        int collectedOrFailed = 0;
        while (collectedOrFailed < totalCount) {
            if (cancellationSignal != null && cancellationSignal.isCanceled()) {
                break;
            }
            long elapsed = System.currentTimeMillis() - startTime;
            long remainingOverall = OVERALL_TIMEOUT_MS - elapsed;
            if (remainingOverall <= 0) {
                if (Log.isLoggable(TAG, Log.WARN)) {
                    Log.w(TAG, "Overall timeout reached during collection.");
                }
                break;
            }
            long waitTime = Math.min(PER_DIRECTORY_TIMEOUT_MS, remainingOverall);
            try {
                Future<QueryTaskResult> completedFuture =
                        completionService.poll(waitTime, TimeUnit.MILLISECONDS);
                if (completedFuture != null) {
                    collectedOrFailed++;
                    QueryTaskResult taskResult = completedFuture.get();
                    if (taskResult.queryResult() != null) {
                        results.add(taskResult.queryResult());
                    }
                } else {
                    Log.w(TAG, "A directory query timed out under the directory timeout limit.");
                }
            } catch (InterruptedException e) {
                Log.e(TAG, "Interrupted waiting for directory results", e);
                Thread.currentThread().interrupt();
                break;
            } catch (ExecutionException e) {
                Log.e(TAG, "Directory query task failed", e);
            } catch (Exception e) {
                Log.e(TAG, "Unexpected error fetching finished directory task", e);
            }
        }
        return results;
    }

    private void cancelOutstandingTasks(@NonNull List<Future<QueryTaskResult>> futures) {
        for (Future<QueryTaskResult> f : futures) {
            if (!f.isDone()) {
                f.cancel(true);
            }
        }
    }
}
