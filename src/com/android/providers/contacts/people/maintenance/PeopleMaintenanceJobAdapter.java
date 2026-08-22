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
import android.app.job.JobParameters;
import android.app.job.JobWorkItem;
import android.os.CancellationSignal;
import android.util.Log;

import com.android.providers.contacts.people.core.DirectoryQuery;
import com.android.providers.contacts.people.core.MergedDirectoryQueries;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Adapter that handles the execution of background maintenance jobs. It delegates the actual work
 * to {@link PeopleMaintenanceRunner} and coordinates with {@link PeopleMaintenanceScheduler} to
 * manage job lifecycle events.
 */
public class PeopleMaintenanceJobAdapter {
    private static final String TAG = "PeopleMaintenanceJobA";

    private final PeopleMaintenanceRunner mRunner;
    private final PeopleMaintenanceScheduler mScheduler;

    /** Package-private constructor. Instantiated by {@link PeopleMaintenanceFactory}. */
    PeopleMaintenanceJobAdapter(
            @NonNull PeopleMaintenanceRunner runner,
            @NonNull PeopleMaintenanceScheduler scheduler) {
        mRunner = runner;
        mScheduler = scheduler;
    }

    /** Executes a given job synchronously on the calling thread. */
    public void executeJob(@NonNull JobParameters params, @NonNull CancellationSignal signal) {
        switch (params.getJobId()) {
            case PeopleJobScheduler.IDLE_JOB_ID -> processGlobalSyncJob(params, signal);
            case PeopleJobScheduler.PACKAGE_UNCONSTRAINED_JOB_ID ->
                    processPackageJobs(params, signal);
            case PeopleJobScheduler.TARGET_UNCONSTRAINED_JOB_ID,
                    PeopleJobScheduler.TARGET_IDLE_CHARGING_JOB_ID ->
                    processTargetedSyncJobs(params, signal);
            default -> Log.e(TAG, "Unknown job ID: " + params.getJobId());
        }
    }

    private void processGlobalSyncJob(JobParameters params, CancellationSignal signal) {
        int jobId = params.getJobId();
        mScheduler.notifyWorkStarted(jobId, null, null);
        try {
            // Global sync subsumes package syncs, so cancel any pending package refresh jobs
            // now that the global sync is executing.
            mScheduler.cancelPackageRefreshes();
            mRunner.executeIdleMaintenance(signal);
        } catch (Exception e) {
            Log.e(TAG, "Global idle maintenance crashed; isolating fault.", e);
        } finally {
            mScheduler.notifyWorkFinished(jobId, null, null);
        }
    }

    private void processPackageJobs(JobParameters params, CancellationSignal signal) {
        Map<String, List<JobWorkItem>> packageToWork = new LinkedHashMap<>();
        while (!signal.isCanceled()) {
            JobWorkItem work = params.dequeueWork();
            if (work == null) break;

            String pkg = MaintenanceWork.getPackage(work);
            if (pkg != null) {
                packageToWork.computeIfAbsent(pkg, k -> new ArrayList<>()).add(work);
            } else {
                Log.w(
                        TAG,
                        "Expected PACKAGE work item, got invalid or null package; completing"
                                + " immediately.");
                params.completeWork(work);
            }
        }

        if (packageToWork.isEmpty()) {
            Log.w(
                    TAG,
                    "Package job " + params.getJobId() + " dequeued 0 valid package work items.");
            return;
        }

        for (Map.Entry<String, List<JobWorkItem>> entry : packageToWork.entrySet()) {
            if (signal.isCanceled()) {
                Log.w(
                        TAG,
                        "Package job "
                                + params.getJobId()
                                + " canceled; skipping remaining packages.");
                break;
            }
            String pkg = entry.getKey();
            List<JobWorkItem> workItems = entry.getValue();
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(
                        TAG,
                        "Executing package maintenance for: "
                                + pkg
                                + " with "
                                + workItems.size()
                                + " work items.");
            }
            try {
                mScheduler.notifyWorkStarted(params.getJobId(), pkg, null);
                mRunner.executePackageMaintenance(pkg, signal);
            } catch (Exception e) {
                Log.e(TAG, "Sync crashed for package " + pkg + "; isolating fault.", e);
            } finally {
                mScheduler.notifyWorkFinished(params.getJobId(), pkg, null);
                if (!signal.isCanceled()) {
                    workItems.forEach(params::completeWork);
                } else {
                    Log.w(
                            TAG,
                            "Job "
                                    + params.getJobId()
                                    + " canceled; leaving work items uncompleted.");
                }
            }
        }
    }

    private void processTargetedSyncJobs(JobParameters params, CancellationSignal signal) {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        List<JobWorkItem> workItems = new ArrayList<>();

        while (!signal.isCanceled()) {
            JobWorkItem work = params.dequeueWork();
            if (work == null) break;

            DirectoryQuery query = MaintenanceWork.getQuery(work);
            if (query != null) {
                targets.add(query);
                workItems.add(work);
            } else {
                Log.w(
                        TAG,
                        "Expected TARGET work item, got invalid or null query; completing"
                                + " immediately.");
                params.completeWork(work);
            }
        }

        if (workItems.isEmpty()) {
            Log.w(
                    TAG,
                    "Targeted sync job "
                            + params.getJobId()
                            + " dequeued 0 valid target work items.");
            return;
        }

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Executing targeted sync for "
                            + workItems.size()
                            + " work items across "
                            + targets.size()
                            + " targets.");
        }
        try {
            mScheduler.notifyWorkStarted(params.getJobId(), null, targets);
            mRunner.executeTargetedSync(targets, signal);
        } catch (Exception e) {
            Log.e(TAG, "Targeted sync batch crashed; isolating fault.", e);
        } finally {
            mScheduler.notifyWorkFinished(params.getJobId(), null, targets);
            if (!signal.isCanceled()) {
                workItems.forEach(params::completeWork);
            } else {
                Log.w(
                        TAG,
                        "Job "
                                + params.getJobId()
                                + " canceled; leaving "
                                + workItems.size()
                                + " work items uncompleted.");
            }
        }
    }
}
