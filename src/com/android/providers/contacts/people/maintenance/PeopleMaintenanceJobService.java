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

import android.annotation.Nullable;
import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.ContentProviderClient;
import android.os.CancellationSignal;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.providers.contacts.people.PeopleProvider;
import com.google.common.annotations.VisibleForTesting;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Background {@link JobService} that executes people maintenance tasks. It retrieves the {@link
 * PeopleMaintenanceJobAdapter} from {@link PeopleProvider} to run the jobs off the main thread.
 */
public class PeopleMaintenanceJobService extends JobService {
    private static final String TAG = "PeopleMaintenanceJob";
    private ExecutorService mExecutorService;
    private PeopleMaintenanceJobServiceDelegate mDelegate;

    @Override
    public void onCreate() {
        super.onCreate();
        mExecutorService = Executors.newFixedThreadPool(2);
        mDelegate =
                new PeopleMaintenanceJobServiceDelegate(
                        mExecutorService, getJobAdapter(), this::jobFinished);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mExecutorService.shutdown();
    }

    /**
     * Called by the system when the job starts. It delegates the execution to the {@link
     * PeopleMaintenanceJobAdapter} on a background thread.
     */
    @Override
    public boolean onStartJob(JobParameters params) {
        return mDelegate.onStartJob(params);
    }

    /**
     * Called by the system if the job is stopped before it finished. It signals cancellation to the
     * running job.
     */
    @Override
    public boolean onStopJob(JobParameters params) {
        return mDelegate.onStopJob(params);
    }

    @Nullable
    private PeopleMaintenanceJobAdapter getJobAdapter() {
        try (ContentProviderClient cpc =
                getContentResolver().acquireContentProviderClient(PeopleContract.AUTHORITY)) {
            if (cpc == null) {
                Log.w(
                        TAG,
                        "Failed to acquire ContentProviderClient for authority "
                                + PeopleContract.AUTHORITY);
                return null;
            }
            PeopleProvider provider = (PeopleProvider) cpc.getLocalContentProvider();
            if (provider == null) {
                Log.w(TAG, "LocalContentProvider instance is null for PeopleProvider.");
                return null;
            }
            PeopleMaintenanceJobAdapter adapter = provider.getJobAdapter();
            if (adapter == null) {
                Log.w(TAG, "PeopleProvider returned null PeopleMaintenanceJobAdapter.");
            }
            return adapter;
        } catch (Exception e) {
            Log.e(TAG, "Failed to get PeopleMaintenanceJobAdapter", e);
            return null;
        }
    }
}

/**
 * Package-private delegate that executes people maintenance job logic off the main thread,
 * decoupled from Android {@link JobService} lifecycle for easier testing.
 */
@VisibleForTesting
class PeopleMaintenanceJobServiceDelegate {
    private static final String TAG = "PeopleMaintenanceJob";
    private final Map<Integer, CancellationSignal> mActiveSignals = new ConcurrentHashMap<>();
    private final ExecutorService mExecutorService;
    private final PeopleMaintenanceJobAdapter mJobAdapter;
    private final JobFinishedCallback mJobFinishedCallback;

    @FunctionalInterface
    interface JobFinishedCallback {
        void onJobFinished(JobParameters params, boolean wantsReschedule);
    }

    @VisibleForTesting
    PeopleMaintenanceJobServiceDelegate(
            ExecutorService executorService,
            @Nullable PeopleMaintenanceJobAdapter jobAdapter,
            JobFinishedCallback jobFinishedCallback) {
        mExecutorService = executorService;
        mJobAdapter = jobAdapter;
        mJobFinishedCallback = jobFinishedCallback;
    }

    boolean onStartJob(JobParameters params) {
        if (mJobAdapter == null) {
            Log.w(
                    TAG,
                    "Cannot start job "
                            + params.getJobId()
                            + ": PeopleMaintenanceJobAdapter unavailable.");
            return false;
        }

        Log.i(TAG, "Starting JobService job ID: " + params.getJobId());
        var signal = new CancellationSignal();
        mActiveSignals.put(params.getJobId(), signal);

        // Run work on a background thread since the adapter executes jobs on the calling thread.
        mExecutorService.execute(
                () -> {
                    try {
                        mJobAdapter.executeJob(params, signal);
                    } catch (Exception e) {
                        Log.e(TAG, "Execution failed for job " + params.getJobId(), e);
                    } finally {
                        mActiveSignals.remove(params.getJobId());
                        if (!signal.isCanceled()) {
                            Log.i(TAG, "Completed JobService job ID: " + params.getJobId());
                            mJobFinishedCallback.onJobFinished(params, false);
                        } else {
                            Log.w(
                                    TAG,
                                    "Job "
                                            + params.getJobId()
                                            + " finished with active cancellation signal.");
                        }
                    }
                });
        return true;
    }

    boolean onStopJob(JobParameters params) {
        CancellationSignal signal = mActiveSignals.remove(params.getJobId());
        if (signal != null) {
            Log.w(TAG, "Job " + params.getJobId() + " stopped by system; signaling cancellation.");
            signal.cancel();
        } else {
            Log.w(TAG, "Job " + params.getJobId() + " stop requested, but no active signal found.");
        }
        return true; // True means we want the job to be rescheduled
    }
}
