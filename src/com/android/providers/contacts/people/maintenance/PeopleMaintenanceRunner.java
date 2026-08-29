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
package com.android.providers.contacts.people.maintenance;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.os.CancellationSignal;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.providers.contacts.people.core.DirectoryQuery;
import com.android.providers.contacts.people.core.MergedDirectoryQueries;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.core.QueryParam;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;

import java.util.List;
import java.util.Set;

/** Executes the actual maintenance tasks on the calling thread. */
public class PeopleMaintenanceRunner {
    private static final String TAG = "PeopleMaintenanceRunner";
    private final PeopleMaintenanceTargetCalculator mTargetCalculator;
    private final SinglePeopleDirectoryQuerier mQuerier;
    private final NotificationDependencyManager mNotificationDependencyManager;
    private final PeopleDirectoryManager mDirectoryManager;
    private final int mMaxBinderTransactionChunkSize;

    PeopleMaintenanceRunner(
            @NonNull PeopleMaintenanceTargetCalculator targetCalculator,
            @NonNull SinglePeopleDirectoryQuerier querier,
            @NonNull NotificationDependencyManager notificationDependencyManager,
            @NonNull PeopleDirectoryManager directoryManager,
            int maxBinderTransactionChunkSize) {
        mTargetCalculator = targetCalculator;
        mQuerier = querier;
        mNotificationDependencyManager = notificationDependencyManager;
        mDirectoryManager = directoryManager;
        mMaxBinderTransactionChunkSize = maxBinderTransactionChunkSize;
    }

    /** Executes maintenance for all directories on the calling thread. */
    public void executeIdleMaintenance(@Nullable CancellationSignal signal) {
        Log.i(TAG, "Starting executeIdleMaintenance");
        MergedDirectoryQueries targets = mTargetCalculator.calculateMissingForAll(signal);
        executeTargetedSync(targets, signal);
        Log.i(
                TAG,
                "Completed executeIdleMaintenance with "
                        + targets.size()
                        + " targeted queries.");
    }

    /** Executes maintenance for a specific package on the calling thread. */
    public void executePackageMaintenance(
            @NonNull String packageName, @Nullable CancellationSignal signal) {
        Log.i(TAG, "Starting executePackageMaintenance for package: " + packageName);
        MergedDirectoryQueries targets =
                mTargetCalculator.calculateForDirectory(packageName, signal);
        executeTargetedSync(targets, signal);
        Log.i(
                TAG,
                "Completed executePackageMaintenance for "
                        + packageName
                        + " with "
                        + targets.size()
                        + " targeted queries.");
    }

    /** Executes targeted sync for specific targets on the calling thread. */
    public void executeTargetedSync(
            @NonNull MergedDirectoryQueries targets, @Nullable CancellationSignal signal) {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Executing targeted sync for " + targets.size() + " query targets.");
        }
        for (DirectoryQuery query : targets.getChunkedQueries(mMaxBinderTransactionChunkSize)) {
            if (signal != null && signal.isCanceled()) {
                Log.i(TAG, "Targeted sync execution canceled by signal.");
                break;
            }
            try {
                mQuerier.queryForRefresh(query, signal);
                String authority = mQuerier.resolveAuthority(query.getPackageName());
                if (query.uriType() == PeopleProviderUriType.GROUP) {
                    syncGroupMembers(query, authority, signal);
                }
                if (authority != null) {
                    mNotificationDependencyManager.notifyDependents(
                            query.buildDirectoryUri(authority), query.queryParams());
                }
            } catch (Exception e) {
                Log.e(
                        TAG,
                        "Failed to refresh directory for target package "
                                + query.getPackageName(),
                        e);
            }
        }
    }

    private void syncGroupMembers(
            @NonNull DirectoryQuery groupQuery,
            @Nullable String authority,
            @Nullable CancellationSignal signal) {
        if (signal != null && signal.isCanceled()) {
            return;
        }
        List<String> groupLookupKeys =
                groupQuery.queryParams().stream()
                        .map(QueryParam::values)
                        .flatMap(Set::stream)
                        .toList();
        if (groupLookupKeys.isEmpty()) {
            return;
        }
        DirectoryQuery memberQuery =
                DirectoryQuery.of(
                        groupQuery.getPackageName(),
                        PeopleProviderUriType.PERSON,
                        List.of(
                                QueryParam.of(
                                        PeopleContract.Persons.Query
                                                .SELECTION_TYPE_GROUP_LOOKUP_KEY,
                                        groupLookupKeys)));
        mQuerier.queryForRefresh(memberQuery, signal);
        if (authority != null) {
            mNotificationDependencyManager.notifyDependents(
                    memberQuery.buildDirectoryUri(authority), memberQuery.queryParams());
        }
    }
}
