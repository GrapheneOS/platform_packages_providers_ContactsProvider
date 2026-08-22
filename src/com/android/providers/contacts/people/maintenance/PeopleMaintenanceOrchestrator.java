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

import com.android.providers.contacts.people.core.DirectoryQuery;
import com.android.providers.contacts.people.core.MergedDirectoryQueries;

import java.util.concurrent.ExecutorService;

/**
 * Orchestrates and routes people maintenance requests (global, package-specific, and targeted) to
 * the appropriate execution paths based on policy evaluations.
 *
 * <p>When a policy evaluates to an immediate execution, the orchestrator will directly call the
 * runner to execute the maintenance task on the directory executor. Otherwise, it will delegate to
 * the scheduler to enqueue the work using {@link JobScheduler}.
 *
 * <p>The orchestrator debounces and deduplicates downstream execution requests to avoid redundant
 * work for performance optimization.
 */
public class PeopleMaintenanceOrchestrator {
    private static final String TAG = "PeopleMaintOrchestrator";

    private final PeopleMaintenancePolicy mPolicy;
    private final PeopleMaintenanceRunner mRunner;
    private final PeopleMaintenanceScheduler mScheduler;
    private final PeopleMaintenanceTargetCalculator mTargetCalculator;
    private final PeopleMaintenanceJobAdapter mJobAdapter;
    private final ExecutorService mDirectoryExecutor;

    /** Package-private constructor. Use {@link PeopleMaintenanceFactory#create} to instantiate. */
    PeopleMaintenanceOrchestrator(
            @NonNull PeopleMaintenancePolicy policy,
            @NonNull PeopleMaintenanceRunner runner,
            @NonNull PeopleMaintenanceScheduler scheduler,
            @NonNull PeopleMaintenanceTargetCalculator targetCalculator,
            @NonNull PeopleMaintenanceJobAdapter jobAdapter,
            @NonNull ExecutorService directoryExecutor) {
        mPolicy = policy;
        mRunner = runner;
        mScheduler = scheduler;
        mTargetCalculator = targetCalculator;
        mJobAdapter = jobAdapter;
        mDirectoryExecutor = directoryExecutor;
    }

    /**
     * Returns the job adapter associated with this orchestrator, used to handle JobScheduler
     * callbacks.
     */
    @NonNull
    public PeopleMaintenanceJobAdapter getJobAdapter() {
        return mJobAdapter;
    }

    /**
     * Requests a global sync across all directories. Evaluated against the maintenance policy and
     * typically scheduled to run during device idle and charging state.
     */
    public void requestGlobalSync() {
        if (mPolicy.evaluateGlobalSync()
                != PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_IDLE_CHARGING) {
            Log.e(
                    TAG,
                    "Global sync request without constraints not supported by design, dropping.");
            return;
        }
        mScheduler.scheduleIdle();
    }

    /**
     * Requests a sync for a specific package. Evaluated against the maintenance policy and
     * scheduled if accepted. Returns true if the sync request was accepted and scheduled.
     */
    public boolean requestPackageSync(
            @NonNull String packageName, boolean isTriggeredByVoipAppRequest) {
        PeopleMaintenancePolicy.ExecutionRoute route =
                mPolicy.evaluatePackageSync(packageName, isTriggeredByVoipAppRequest);
        if (route == PeopleMaintenancePolicy.ExecutionRoute.DROP) {
            Log.w(TAG, "Dropping rate-limited package sync request for: " + packageName);
            return false;
        } else if (route != PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_UNCONSTRAINED) {
            Log.e(
                    TAG,
                    "Package sync request not from VoIP app is not supported by design, dropping.");
            return false;
        }
        mScheduler.enqueuePackageRefresh(packageName);
        return true;
    }

    /**
     * Requests a targeted sync for a specific DirectoryQuery. Evaluated against the maintenance
     * policy and executed immediately or scheduled.
     */
    public void requestTargetedSync(
            @NonNull DirectoryQuery query,
            boolean isTriggeredByNewCallLog,
            boolean isTriggeredByVoipAppRequest) {
        MergedDirectoryQueries queryTargets = new MergedDirectoryQueries();
        queryTargets.add(query);
        requestTargetedSync(queryTargets, isTriggeredByNewCallLog, isTriggeredByVoipAppRequest);
    }

    /**
     * Requests a sync due to call log changes. Evaluated against the maintenance policy and
     * executed immediately or scheduled.
     */
    public void requestSyncForCallLogChanges() {
        MergedDirectoryQueries missingItems =
                mTargetCalculator.calculateMissingForRecentItems((CancellationSignal) null);
        if (missingItems.isEmpty()) {
            return;
        }
        requestTargetedSync(
                missingItems,
                /* isTriggeredByNewCallLog= */ true,
                /* isTriggeredByVoipAppRequest= */ false);
    }

    /** Public method to route a batch of merged directory queries. */
    public void requestTargetedSync(
            @NonNull MergedDirectoryQueries queryTargets,
            boolean isTriggeredByNewCallLog,
            boolean isTriggeredByVoipAppRequest) {

        PeopleMaintenancePolicy.ExecutionRoute route =
                mPolicy.evaluateTargetedSync(
                        queryTargets.size(), isTriggeredByNewCallLog, isTriggeredByVoipAppRequest);

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Routing targeted sync for "
                            + queryTargets.size()
                            + " targets with route: "
                            + route
                            + " (newCallLog="
                            + isTriggeredByNewCallLog
                            + ", voip="
                            + isTriggeredByVoipAppRequest
                            + ")");
        }

        if (route == PeopleMaintenancePolicy.ExecutionRoute.IMMEDIATE) {
            mDirectoryExecutor.execute(() -> mRunner.executeTargetedSync(queryTargets, null));
        } else if (route == PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_UNCONSTRAINED) {
            mScheduler.enqueueTargetRefresh(queryTargets, /* requireIdleAndCharging= */ false);
        } else if (route == PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_IDLE_CHARGING) {
            mScheduler.enqueueTargetRefresh(queryTargets, /* requireIdleAndCharging= */ true);
        }
    }

    /** Shuts down the orchestrator and releases scheduler resources. */
    public void shutdown() {
        mScheduler.shutdown();
    }
}
