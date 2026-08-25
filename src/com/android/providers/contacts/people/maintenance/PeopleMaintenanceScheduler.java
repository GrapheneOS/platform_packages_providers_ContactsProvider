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
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.app.job.JobWorkItem;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;

import com.android.internal.annotations.GuardedBy;
import com.android.providers.contacts.people.core.DirectoryQuery;
import com.android.providers.contacts.people.core.MergedDirectoryQueries;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.core.QueryArgsUtil;
import com.android.providers.contacts.people.core.QueryParam;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Schedules background maintenance work using {@link JobScheduler}. Manages rate-limiting state and
 * debounces targeted sync requests.
 */
public class PeopleMaintenanceScheduler {
    static final String TAG = "PeopleMaintenanceSchedu";

    private final PeopleJobScheduler mJobScheduler;

    private final Object mLock = new Object();

    private final Handler mHandler;
    private final TargetDebouncer mUnconstrainedDebouncer;
    private final TargetDebouncer mIdleDebouncer;

    // Set-based deduplication, tracking packages that have been enqueued but work not yet started.
    @GuardedBy("mLock")
    private final Set<String> mEnqueuedPackages = new HashSet<>();

    // MergedDirectoryQueries-based deduplication, tracking targets that have been enqueued
    // but work not yet started.
    @GuardedBy("mLock")
    private final MergedDirectoryQueries mEnqueuedTargets = new MergedDirectoryQueries();

    PeopleMaintenanceScheduler(
            @NonNull Context context,
            @NonNull Handler handler,
            long targetedSyncDebounceDelayMs,
            int maxBinderTransactionChunkSize) {
        mJobScheduler = new PeopleJobScheduler(context, maxBinderTransactionChunkSize);
        mHandler = handler;

        mUnconstrainedDebouncer =
                new TargetDebouncer(
                        mHandler,
                        targetedSyncDebounceDelayMs,
                        targets -> drainBuffer(targets, /* requireIdleAndCharging= */ false),
                        mLock);
        mIdleDebouncer =
                new TargetDebouncer(
                        mHandler,
                        targetedSyncDebounceDelayMs,
                        targets -> drainBuffer(targets, /* requireIdleAndCharging= */ true),
                        mLock);
    }

    /** Shuts down the scheduler and releases resources. */
    public void shutdown() {
        mHandler.removeCallbacksAndMessages(null);
    }

    /** Schedules a periodic idle maintenance job. */
    public void scheduleIdle() {
        mJobScheduler.scheduleIdle();
    }

    /** Cancels all pending package-specific refresh jobs. */
    public void cancelPackageRefreshes() {
        mJobScheduler.cancelPackageRefreshes();
        synchronized (mLock) {
            mEnqueuedPackages.clear();
        }
    }

    /** Enqueues a refresh job for a specific package. */
    public void enqueuePackageRefresh(@NonNull String packageName) {
        synchronized (mLock) {
            // If a package is already enqueued, no need to enqueue again.
            if (!mEnqueuedPackages.add(packageName)) {
                if (Log.isLoggable(TAG, Log.DEBUG)) {
                    Log.d(TAG, "Package refresh already enqueued for: " + packageName);
                }
                return;
            }
        }
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Enqueuing package refresh for: " + packageName);
        }
        // If the job fails to be enqueued, remove it from the set of enqueued packages.
        if (!mJobScheduler.enqueuePackageRefresh(packageName)) {
            synchronized (mLock) {
                mEnqueuedPackages.remove(packageName);
            }
        }
    }

    /** Enqueues a targeted sync request, debouncing multiple requests. */
    public void enqueueTargetRefresh(
            @NonNull MergedDirectoryQueries targets, boolean requireIdleAndCharging) {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Enqueuing target refresh (requireIdleAndCharging="
                            + requireIdleAndCharging
                            + ")");
        }
        if (requireIdleAndCharging) {
            mIdleDebouncer.add(targets);
        } else {
            mUnconstrainedDebouncer.add(targets);
        }
    }

    /**
     * Callback to notify the scheduler that a job has started execution. Updates internal tracking
     * of enqueued work.
     */
    public void notifyWorkStarted(
            int jobId, @Nullable String packageName, @Nullable MergedDirectoryQueries targets) {
        switch (jobId) {
            case PeopleJobScheduler.PACKAGE_UNCONSTRAINED_JOB_ID -> {
                if (packageName == null) {
                    Log.e(TAG, "Expecting non-null packageName for package-specific job");
                    return;
                }
                synchronized (mLock) {
                    mEnqueuedPackages.remove(packageName);
                }
            }
            case PeopleJobScheduler.TARGET_UNCONSTRAINED_JOB_ID,
                    PeopleJobScheduler.TARGET_IDLE_CHARGING_JOB_ID -> {
                if (targets == null) {
                    Log.e(TAG, "Expecting non-null targets for target-specific job");
                    return;
                }
                synchronized (mLock) {
                    mEnqueuedTargets.removeAll(targets);
                }
            }
        }
    }

    /** Callback to notify the scheduler that a job has finished execution. */
    public void notifyWorkFinished(
            int jobId, @Nullable String packageName, @Nullable MergedDirectoryQueries targets) {
        // TODO: b/461859503 - maybe this is a good place to notify URIs.
    }

    private void drainBuffer(MergedDirectoryQueries buffer, boolean requireIdleAndCharging) {
        if (buffer == null || buffer.isEmpty()) return;

        // If some targets are already enqueued, no need to enqueue these targets again.
        synchronized (mLock) {
            buffer.removeAll(mEnqueuedTargets);
            if (buffer.isEmpty()) return;
            mEnqueuedTargets.addAll(buffer);
        }
        MergedDirectoryQueries successfullyEnqueued =
                mJobScheduler.enqueueTargets(buffer, requireIdleAndCharging);

        // If some targets failed to be enqueued, remove them from the set of enqueued targets.
        buffer.removeAll(successfullyEnqueued);
        if (!buffer.isEmpty()) {
            synchronized (mLock) {
                mEnqueuedTargets.removeAll(buffer);
            }
        }
    }
}

/** Utility to debounce and buffer {@link MergedDirectoryQueries} requests before processing. */
class TargetDebouncer {
    private final Handler mHandler;
    private final long mDelayMs;
    private final Consumer<MergedDirectoryQueries> mOnFlush;
    private final Object mLock;
    private final Runnable mRunnable = this::flush;

    @GuardedBy("mLock")
    private MergedDirectoryQueries mBuffer = new MergedDirectoryQueries();

    TargetDebouncer(
            @NonNull Handler handler,
            long delayMs,
            @NonNull Consumer<MergedDirectoryQueries> onFlush,
            @NonNull Object lock) {
        mHandler = handler;
        mDelayMs = delayMs;
        mOnFlush = onFlush;
        mLock = lock;
    }

    void add(@NonNull MergedDirectoryQueries targets) {
        synchronized (mLock) {
            mBuffer.addAll(targets);
            mHandler.removeCallbacks(mRunnable);
            mHandler.postDelayed(mRunnable, mDelayMs);
        }
    }

    private void flush() {
        MergedDirectoryQueries targetsToDrain;
        synchronized (mLock) {
            if (mBuffer.isEmpty()) return;
            targetsToDrain = mBuffer;
            mBuffer = new MergedDirectoryQueries();
        }
        mOnFlush.accept(targetsToDrain);
    }
}

/** Schedules maintenance jobs using {@link JobScheduler}. */
class PeopleJobScheduler {
    /**
     * Job ID for maintenance jobs that prefetch all directories when device is idle and charging.
     */
    static final int IDLE_JOB_ID = 201;

    /**
     * Job ID for maintenance jobs that refresh a specific package's directory without idle or
     * charging constraints.
     */
    static final int PACKAGE_UNCONSTRAINED_JOB_ID = 202;

    /**
     * Job ID for maintenance jobs that refresh specific targets without idle or charging
     * constraints.
     */
    static final int TARGET_UNCONSTRAINED_JOB_ID = 203;

    /**
     * Job ID for maintenance jobs that refresh specific targets with idle and charging constraints.
     */
    static final int TARGET_IDLE_CHARGING_JOB_ID = 204;

    private final JobScheduler mJobScheduler;
    private final ComponentName mServiceComponent;
    private final int mMaxBinderTransactionChunkSize;

    PeopleJobScheduler(@NonNull Context context, int maxBinderTransactionChunkSize) {
        Context appContext = context.getApplicationContext();
        Context ctx = appContext != null ? appContext : context;
        mJobScheduler = ctx.getSystemService(JobScheduler.class);
        mServiceComponent = new ComponentName(ctx, PeopleMaintenanceJobService.class);
        mMaxBinderTransactionChunkSize = maxBinderTransactionChunkSize;
    }

    /** Schedules a global maintenance job. See {@link IDLE_JOB_ID}. */
    void scheduleIdle() {
        if (mJobScheduler == null) {
            Log.e(PeopleMaintenanceScheduler.TAG, "JobScheduler service unavailable.");
            return;
        }
        if (mJobScheduler.getPendingJob(IDLE_JOB_ID) != null) return;

        int result =
                mJobScheduler.schedule(
                        createJobInfo(IDLE_JOB_ID, /* requireIdleAndCharging= */ true));
        if (result == JobScheduler.RESULT_SUCCESS) {
            Log.i(PeopleMaintenanceScheduler.TAG, "Successfully scheduled idle maintenance job.");
        } else {
            Log.e(PeopleMaintenanceScheduler.TAG, "Failed to schedule idle job: " + result);
        }
    }

    /**
     * Cancels all pending package-specific refresh jobs. See {@link PACKAGE_UNCONSTRAINED_JOB_ID}.
     */
    void cancelPackageRefreshes() {
        if (mJobScheduler != null) {
            mJobScheduler.cancel(PACKAGE_UNCONSTRAINED_JOB_ID);
        }
    }

    /** Enqueues a package-specific refresh job. See {@link PACKAGE_UNCONSTRAINED_JOB_ID}. */
    boolean enqueuePackageRefresh(String packageName) {
        if (mJobScheduler == null) return false;

        JobWorkItem workItem = MaintenanceWork.packageWork(packageName);
        int result =
                mJobScheduler.enqueue(createJobInfo(PACKAGE_UNCONSTRAINED_JOB_ID, false), workItem);
        if (result != JobScheduler.RESULT_SUCCESS) {
            Log.e(
                    PeopleMaintenanceScheduler.TAG,
                    "Failed to enqueue package refresh for " + packageName + ": " + result);
            return false;
        }
        return true;
    }

    /**
     * Enqueues a targeted sync request. See {@link TARGET_UNCONSTRAINED_JOB_ID} and {@link
     * TARGET_IDLE_CHARGING_JOB_ID}.
     */
    MergedDirectoryQueries enqueueTargets(
            MergedDirectoryQueries targets, boolean requireIdleAndCharging) {
        MergedDirectoryQueries successfullyEnqueued = new MergedDirectoryQueries();
        if (mJobScheduler == null || targets == null || targets.isEmpty()) {
            return successfullyEnqueued;
        }

        int jobId =
                requireIdleAndCharging ? TARGET_IDLE_CHARGING_JOB_ID : TARGET_UNCONSTRAINED_JOB_ID;
        JobInfo jobInfo = createJobInfo(jobId, requireIdleAndCharging);
        for (DirectoryQuery query : targets.getChunkedQueries(mMaxBinderTransactionChunkSize)) {
            JobWorkItem workItem = MaintenanceWork.queryWork(query);
            int result = mJobScheduler.enqueue(jobInfo, workItem);
            if (result == JobScheduler.RESULT_SUCCESS) {
                successfullyEnqueued.add(query);
            } else {
                Log.e(
                        PeopleMaintenanceScheduler.TAG,
                        "Failed to enqueue target query " + query.getPackageName() + ": " + result);
            }
        }
        return successfullyEnqueued;
    }

    private JobInfo createJobInfo(int jobId, boolean requireIdleAndCharging) {
        return new JobInfo.Builder(jobId, mServiceComponent)
                .setRequiresDeviceIdle(requireIdleAndCharging)
                .setRequiresCharging(requireIdleAndCharging)
                .build();
    }
}

/** Utility class to encode parameters into {@link JobWorkItem}s and decode them back. */
class MaintenanceWork {
    private static final String EXTRA_PKG = "pkg";
    private static final String EXTRA_URI_TYPE = "uri_type";
    private static final String EXTRA_QUERY_ARGS = "queryArgs";

    static JobWorkItem packageWork(String packageName) {
        return new JobWorkItem(new Intent().putExtra(EXTRA_PKG, packageName));
    }

    static JobWorkItem queryWork(DirectoryQuery query) {
        Intent intent =
                new Intent()
                        .putExtra(EXTRA_PKG, query.getPackageName())
                        .putExtra(EXTRA_URI_TYPE, query.uriType().name())
                        .putExtra(
                                EXTRA_QUERY_ARGS,
                                QueryArgsUtil.packQueryArgs(
                                        Map.of(query.getPackageName(), query.queryParams())));
        return new JobWorkItem(intent);
    }

    @Nullable
    static String getPackage(JobWorkItem work) {
        Intent intent = work.getIntent();
        return intent != null ? intent.getStringExtra(EXTRA_PKG) : null;
    }

    @Nullable
    static DirectoryQuery getQuery(JobWorkItem work) {
        Intent intent = work.getIntent();
        if (intent == null) {
            return null;
        }
        String pkg = intent.getStringExtra(EXTRA_PKG);
        String uriTypeName = intent.getStringExtra(EXTRA_URI_TYPE);
        Bundle queryArgs = intent.getParcelableExtra(EXTRA_QUERY_ARGS, Bundle.class);
        if (pkg == null || uriTypeName == null || queryArgs == null) {
            return null;
        }
        PeopleProviderUriType uriType = PeopleProviderUriType.valueOf(uriTypeName);
        try {
            return QueryArgsUtil.extractSingleDirectoryQuery(queryArgs, uriType, pkg::equals);
        } catch (IllegalArgumentException e) {
            Log.w(
                    PeopleMaintenanceScheduler.TAG,
                    "Failed to extract directory query from intent: " + intent,
                    e);
            return null;
        }
    }
}
