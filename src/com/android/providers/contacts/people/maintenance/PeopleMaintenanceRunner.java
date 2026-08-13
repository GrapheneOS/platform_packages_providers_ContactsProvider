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
import android.util.Log;

import com.android.providers.contacts.people.core.MergedQueryTargets;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;

import java.util.HashMap;
import java.util.Map;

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
        MergedQueryTargets targets = mTargetCalculator.calculateMissingForAll(signal);
        executeTargetedSync(targets, signal);
    }

    /** Executes maintenance for a specific package on the calling thread. */
    public void executePackageMaintenance(
            @NonNull String packageName, @Nullable CancellationSignal signal) {
        MergedQueryTargets targets =
                mTargetCalculator.calculateMissingForDirectory(packageName, signal);
        executeTargetedSync(targets, signal);
    }

    /** Executes targeted sync for specific targets on the calling thread. */
    public void executeTargetedSync(
            @NonNull MergedQueryTargets targets, @Nullable CancellationSignal signal) {
        Map<String, PeopleDirectoryInfo> resolvedDirs = new HashMap<>();
        for (QueryTarget qt :
                targets.getChunkedTargets(
                        mMaxBinderTransactionChunkSize)) {
            if (signal != null && signal.isCanceled()) {
                Log.i(TAG, "Targeted sync execution canceled by signal.");
                break;
            }
            String authority = qt.uri().getAuthority();
            if (authority == null) {
                Log.w(TAG, "Skipping query target with null authority: " + qt.uri());
                continue;
            }
            PeopleDirectoryInfo directory =
                    resolvedDirs.computeIfAbsent(
                            authority, auth -> mDirectoryManager.getDirectoryInfoByAuthority(auth));
            if (directory == null) {
                Log.w(TAG, "Directory not found for authority: " + authority);
                continue;
            }
            try {
                mQuerier.queryForRefresh(directory, qt.uri(), qt.queryArgs(), signal);
                mNotificationDependencyManager.notifyDependents(qt.uri(), qt.queryArgs());
            } catch (Exception e) {
                Log.e(TAG, "Failed to refresh directory for target " + qt.uri(), e);
            }
        }
    }
}
