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

import com.android.providers.contacts.people.maintenance.PeopleMaintenanceOrchestrator;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.stream.Collectors;

/**
 * Dispatches queries to multiple directories in parallel, enforces timeouts, and merges the
 * results.
 */
@NeededForTesting
public class PeopleDirectoryQueryDispatcher {
    private static final String TAG = "PeopleDirQueryDisp";

    private final ThreadPoolExecutor mQueryExecutor;
    private final ScheduledExecutorService mCancellationTimeoutExecutor;
    private final SinglePeopleDirectoryQuerier mSingleDirectoryQuerier;
    private final NotificationDependencyManager mNotificationDependencyManager;
    private final PeopleMaintenanceOrchestrator mMaintenanceOrchestrator;

    private record QueryPartition(
            @NonNull List<PeopleModels.PeopleQueryResult> cachedResults,
            @NonNull List<DirectoryQuery> missQueries) {}

    /**
     * Constructs a new dispatcher with required dependencies.
     *
     * @param queryExecutor The executor to run queries in parallel.
     * @param cancellationTimeoutExecutor The scheduled executor to enforce active execution
     *     timeouts.
     * @param singleDirectoryQuerier The querier to perform queries on a single directory.
     * @param notificationDependencyManager The manager to handle notification URI dependencies.
     * @param maintenanceOrchestrator The maintenance orchestrator to route sync requests.
     */
    public PeopleDirectoryQueryDispatcher(
            ThreadPoolExecutor queryExecutor,
            ScheduledExecutorService cancellationTimeoutExecutor,
            SinglePeopleDirectoryQuerier singleDirectoryQuerier,
            NotificationDependencyManager notificationDependencyManager,
            PeopleMaintenanceOrchestrator maintenanceOrchestrator) {
        mQueryExecutor = queryExecutor;
        mCancellationTimeoutExecutor = cancellationTimeoutExecutor;
        mSingleDirectoryQuerier = singleDirectoryQuerier;
        mNotificationDependencyManager = notificationDependencyManager;
        mMaintenanceOrchestrator = maintenanceOrchestrator;
    }

    /**
     * Dispatches queries to the targeted directories in parallel and returns a merged cursor.
     * Generates a notification URI and attaches it to the merged cursor extras.
     */
    @Nullable
    public Cursor dispatchQueries(
            @NonNull List<DirectoryQuery> queries,
            @NonNull Uri originalUri,
            @Nullable String[] originalProjection,
            @Nullable CancellationSignal cancellationSignal) {
        if (queries.isEmpty()) {
            Log.w(TAG, "dispatchQueries called with empty queries list");
            return null;
        }

        Uri notificationUri = mNotificationDependencyManager.generateNotificationUri();
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Generated notification URI: " + notificationUri);
        }

        // 1. Query local SQLite cache first across all queries
        QueryPartition partition = queryCacheAndPartitionQueries(queries, notificationUri);

        // 2. If cache miss occurred, trigger targeted sync request via maintenance orchestrator
        if (!partition.missQueries().isEmpty()) {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(
                        TAG,
                        "Cache miss detected for "
                                + partition.missQueries().size()
                                + " queries. Triggering targeted sync via maintenance"
                                + " orchestrator.");
            }
            MergedDirectoryQueries missTargets =
                    MergedDirectoryQueries.from(partition.missQueries());
            if (!missTargets.isEmpty()) {
                mMaintenanceOrchestrator.requestTargetedSync(
                        missTargets,
                        /* isTriggeredByNewCallLog= */ false,
                        /* isTriggeredByVoipAppRequest= */ false);
            }
        }

        // 3. Convert results or return empty MatrixCursor fallback
        if (partition.cachedResults().isEmpty()) {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(
                        TAG,
                        "All queries resulted in cache misses; returning empty cursor with"
                                + " notification URI: "
                                + notificationUri);
            }
            return createEmptyCursorWithNotification(
                    originalUri, originalProjection, notificationUri);
        }

        // 4. Return cached results with notification URI attached so clients can listen for
        // updates
        Cursor resultCursor =
                convertResultsToCursor(
                        partition.cachedResults(), originalProjection, notificationUri);
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Returning cursor with "
                            + (resultCursor != null ? resultCursor.getCount() : 0)
                            + " rows and notification URI: "
                            + notificationUri);
        }
        return resultCursor;
    }

    private QueryPartition queryCacheAndPartitionQueries(
            @NonNull List<DirectoryQuery> queries,
            @NonNull Uri notificationUri) {
        List<PeopleModels.PeopleQueryResult> cachedResults = new ArrayList<>();
        List<DirectoryQuery> missQueries = new ArrayList<>();
        for (DirectoryQuery query : queries) {
            String authority = mSingleDirectoryQuerier.resolveAuthority(query.getPackageName());
            if (authority != null) {
                mNotificationDependencyManager.addDependency(
                        notificationUri, query.buildDirectoryUri(authority), query.queryParams());
            }
            PeopleModels.PeopleQueryResult res =
                    mSingleDirectoryQuerier.queryCachedOnly(query);
            if (res != null) {
                cachedResults.add(res);
            } else {
                missQueries.add(query);
            }
        }
        return new QueryPartition(cachedResults, missQueries);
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
}
