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
package com.android.providers.contacts.people.prefetch;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.app.ActivityManager;
import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import android.util.Log;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;

/**
 * A queue that manages prefetching tasks for people directories.
 *
 * <p>It processes tasks one by one and pauses when system health signals are detected, retrying
 * with exponential backoff. This prevents background prefetching from impacting system performance
 * during periods of memory contention.
 *
 * <p>The queue monitors memory conditions using {@link ActivityManager.MemoryInfo}. If memory
 * pressure is detected (i.e., `MemoryInfo.lowMemory` is true when a task is about to start),
 * processing is paused. When paused, the queue schedules a retry after a delay, starting at 30
 * seconds. If memory pressure persists and causes subsequent pauses, this delay is doubled
 * exponentially up to a maximum of 5 minutes. The delay is reset to 30 seconds once a task can be
 * processed without interruption.
 *
 * <p>If a new task is pushed via {@link #push}, any scheduled delay is cancelled, and the queue
 * attempts to process the next item immediately.
 *
 * <p>Example Usage:
 *
 * <pre>
 * PrefetchingQueue prefetchingQueue = new PrefetchingQueue(context, directory -> {
 *     Log.d(TAG, "Processing " + directory.packageName);
 *     // Your prefetching logic here...
 * });
 *
 * // Add a directory to the queue
 * prefetchingQueue.push(directoryInfo);
 *
 * // Call shutdown() when the queue is no longer needed to release resources
 * // e.g., in ContentProvider.shutdown() or Service.onDestroy()
 * prefetchingQueue.shutdown();
 * </pre>
 */
@NeededForTesting
public class PrefetchingQueue {
    private static final String TAG = "PrefetchingQueue";
    private static final int MSG_PROCESS_NEXT = 1;

    // Backoff configurations
    private static final long INITIAL_BACKOFF_MS = 30_000L; // 30 seconds
    private static final long MAX_BACKOFF_MS = 300_000L; // 5 minutes

    private final Context mApplicationContext;
    private final ActivityManager mActivityManager;
    private final Consumer<PeopleDirectoryInfo> mProcessTask;

    private final LinkedBlockingQueue<PeopleDirectoryInfo> mQueue = new LinkedBlockingQueue<>();
    private final Set<PeopleDirectoryInfo> mPendingTasks = ConcurrentHashMap.newKeySet();

    // TODO (b/461859503): Consider using ScheduledExecutorService instead of HandlerThread.
    private final HandlerThread mHandlerThread;
    private final Handler mHandler;

    // Volatile is required because these variables are written by the background HandlerThread
    // and read/written by other threads calling push(). Without volatile, thread-local caching
    // could cause the values to be stale when read.
    private volatile long mBackoffDelayMs = INITIAL_BACKOFF_MS;
    private volatile boolean mIsBackedOff = false;

    /**
     * @param context The application context.
     * @param processTask A function that will be called on a background thread to process each
     *     {@link PeopleDirectoryInfo} in the queue.
     */
    public PrefetchingQueue(
            @NonNull Context context, @NonNull Consumer<PeopleDirectoryInfo> processTask) {
        mApplicationContext = context.getApplicationContext();
        mActivityManager = mApplicationContext.getSystemService(ActivityManager.class);
        mProcessTask = processTask;

        mHandlerThread = new HandlerThread("PrefetchQueueThread");
        mHandlerThread.start();

        mHandler =
                new Handler(mHandlerThread.getLooper()) {
                    @Override
                    public void handleMessage(Message msg) {
                        if (msg.what == MSG_PROCESS_NEXT) {
                            processNext();
                        }
                    }
                };
    }

    /**
     * Adds a directory to the prefetching queue.
     *
     * <p>If the directory is already pending, the request is ignored. Adding a new task resets any
     * backoff delay, signaling that the system is active and processing should resume.
     *
     * @param directory The people directory to prefetch.
     */
    public void push(@NonNull PeopleDirectoryInfo directory) {
        String packageName = directory.packageName;
        if (!mPendingTasks.add(directory)) {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "Task for " + packageName + " already pending, skipping");
            }
            return;
        }
        mQueue.offer(directory);

        // If we are backed off, cancel the delay and attempt to process immediately.
        // Adding a new task resets any backoff delay.
        if (mIsBackedOff) {
            Log.i(TAG, "Resetting backoff on push.");
            mHandler.removeMessages(MSG_PROCESS_NEXT);
            mIsBackedOff = false;
            mBackoffDelayMs = INITIAL_BACKOFF_MS;
            mHandler.sendEmptyMessage(MSG_PROCESS_NEXT);
        } else if (!mHandler.hasMessages(MSG_PROCESS_NEXT)) {
            mHandler.sendEmptyMessage(MSG_PROCESS_NEXT);
        }
    }

    private void processNext() {
        // We are processing, so we are no longer in a backoff state.
        mIsBackedOff = false;

        // 1. Active System Health Check
        ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
        if (mActivityManager != null) {
            mActivityManager.getMemoryInfo(memoryInfo);
        }

        if (memoryInfo.lowMemory) {
            Log.w(TAG, "Active memory check reports low memory. Yielding.");
            pauseAndScheduleRetry();
            return;
        }

        // 2. Health is good. Reset backoff delay.
        mBackoffDelayMs = INITIAL_BACKOFF_MS;

        // 3. Pull the next task
        PeopleDirectoryInfo directory = mQueue.poll();
        if (directory == null) return;
        String packageName = directory.packageName;
        try {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "Processing prefetching for " + packageName);
            }
            mProcessTask.accept(directory);
        } catch (Exception e) {
            Log.e(TAG, "Error prefetching " + packageName, e);
        } finally {
            mPendingTasks.remove(directory);
            if (!mQueue.isEmpty()) {
                // Schedule the next chunk immediately, letting the message queue breathe
                mHandler.sendEmptyMessage(MSG_PROCESS_NEXT);
            }
        }
    }

    private void pauseAndScheduleRetry() {
        mIsBackedOff = true;
        // Clear any immediate execution messages
        mHandler.removeMessages(MSG_PROCESS_NEXT);

        Log.i(TAG, "Pausing queue. Retrying in " + (mBackoffDelayMs / 1000) + " seconds.");
        mHandler.sendEmptyMessageDelayed(MSG_PROCESS_NEXT, mBackoffDelayMs);

        // Apply exponential backoff, capped at MAX_BACKOFF_MS
        mBackoffDelayMs = Math.min(mBackoffDelayMs * 2, MAX_BACKOFF_MS);
    }

    /** Shuts down the thread. Call when queue is no longer needed. */
    public void shutdown() {
        mHandler.removeCallbacksAndMessages(null);
        mHandlerThread.quitSafely();
    }
}
