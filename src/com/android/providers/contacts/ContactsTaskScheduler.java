/*
 * Copyright (C) 2017 The Android Open Source Project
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
package com.android.providers.contacts;

import android.database.sqlite.SQLiteDatabaseLockedException;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.util.Log;

import com.android.internal.annotations.VisibleForTesting;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import javax.annotation.concurrent.GuardedBy;

/** Runs tasks in a worker thread, which is created on-demand and shuts down after a timeout. */
@NeededForTesting
public abstract class ContactsTaskScheduler {
    private static final String TAG = "ContactsTaskScheduler";

    public static final boolean VERBOSE_LOGGING = AbstractContactsProvider.VERBOSE_LOGGING;

    private static final int SHUTDOWN_TIMEOUT_SECONDS = 60;
    public static final int MAX_TASK_RETRIES = 3;
    public static final long INITIAL_RETRY_DELAY_MS = 1000L;

    private final AtomicInteger mThreadSequenceNumber = new AtomicInteger();

    private final Object mLock = new Object();

    /**
     * Name of this scheduler for logging.
     */
    private final String mName;

    @GuardedBy("mLock")
    private HandlerThread mThread;

    @GuardedBy("mLock")
    private MyHandler mHandler;

    @GuardedBy("mLock")
    private long mTargetShutdownTimeMs;

    private final int mShutdownTimeoutSeconds;

    private final ConcurrentHashMap<Object, Integer> mRetries = new ConcurrentHashMap<>();

    public ContactsTaskScheduler(String name) {
        this(name, SHUTDOWN_TIMEOUT_SECONDS);
    }

    /** With explicit timeout seconds, for testing. */
    protected ContactsTaskScheduler(String name, int shutdownTimeoutSeconds) {
        mName = name;
        mShutdownTimeoutSeconds = shutdownTimeoutSeconds;
    }

    private class MyHandler extends Handler {
        public MyHandler(Looper looper) {
            super(looper);
        }

        @Override
        public void handleMessage(Message msg) {
            if (VERBOSE_LOGGING) {
                Log.v(TAG, "[" + mName + "] " + mThread + " dispatching " + msg.what);
            }
            onPerformTask(msg.what, msg.obj);
        }
    }

    private final Runnable mQuitter = () -> {
        synchronized (mLock) {
            stopThread(/* joinOnlyForTest=*/ false);
        }
    };

    private boolean isRunning() {
        synchronized (mLock) {
            return mThread != null;
        }
    }

    /** Schedule a task with no arguments. */
    @VisibleForTesting
    public void scheduleTask(int taskId) {
        scheduleTask(taskId, null);
    }

    /** Schedule a task with an argument. */
    @VisibleForTesting
    public void scheduleTask(int taskId, Object arg) {
        scheduleTaskDelayed(taskId, arg, 0);
    }

    /** Schedule a task with an argument and delay. */
    public void scheduleTaskDelayed(int taskId, Object arg, long delayMillis) {
        synchronized (mLock) {
            if (!isRunning()) {
                mThread = new HandlerThread("Worker-" + mThreadSequenceNumber.incrementAndGet());
                mThread.start();
                mHandler = new MyHandler(mThread.getLooper());

                if (VERBOSE_LOGGING) {
                    Log.v(TAG, "[" + mName + "] " + mThread + " started.");
                }
            }
            if (arg == null) {
                mHandler.sendEmptyMessageDelayed(taskId, delayMillis);
            } else {
                mHandler.sendMessageDelayed(mHandler.obtainMessage(taskId, arg), delayMillis);
            }

            // Schedule thread shutdown.
            long targetTime =
                    SystemClock.uptimeMillis() + mShutdownTimeoutSeconds * 1000L + delayMillis;
            mTargetShutdownTimeMs = Math.max(mTargetShutdownTimeMs, targetTime);
            mHandler.removeCallbacks(mQuitter);
            mHandler.postAtTime(mQuitter, mTargetShutdownTimeMs);
        }
    }

    public abstract void onPerformTask(int taskId, Object arg);

    @VisibleForTesting
    public void shutdownForTest() {
        stopThread(/* joinOnlyForTest=*/ true);
    }

    private void stopThread(boolean joinOnlyForTest) {
        synchronized (mLock) {
            if (VERBOSE_LOGGING) {
                Log.v(TAG, "[" + mName + "] " + mThread + " stopping...");
            }
            if (mThread != null) {
                mThread.quit();
                if (joinOnlyForTest) {
                    try {
                        mThread.join();
                    } catch (InterruptedException ignore) {
                    }
                }
            }
            mThread = null;
            mHandler = null;
            mTargetShutdownTimeMs = 0;
        }
    }

    /** Functional interface for tasks that can throw {@link SQLiteDatabaseLockedException}. */
    @FunctionalInterface
    public interface TaskRunnable {
        /** Executes the task. */
        void run() throws SQLiteDatabaseLockedException;
    }

    /**
     * Executes the given task with exponential backoff retries when {@link
     * SQLiteDatabaseLockedException} is encountered, using {@code taskId} as the retry tracking
     * key.
     *
     * @param taskId the task ID to reschedule if locked
     * @param arg optional argument to pass when rescheduling
     * @param task the runnable to execute
     * @return true if the task completed successfully or exhausted all retries, false if a retry
     *     was scheduled.
     */
    public boolean performWithRetry(int taskId, Object arg, TaskRunnable task) {
        return performWithRetry(taskId, taskId, arg, task);
    }

    /**
     * Executes the given task with exponential backoff retries when {@link
     * SQLiteDatabaseLockedException} is encountered.
     *
     * @param key unique identifier for tracking retry counts (e.g. taskId or packageName)
     * @param taskId the task ID to reschedule if locked
     * @param arg optional argument to pass when rescheduling
     * @param task the runnable to execute
     * @return true if the task completed successfully or exhausted all retries, false if a retry
     *     was scheduled.
     */
    public boolean performWithRetry(Object key, int taskId, Object arg, TaskRunnable task) {
        Object safeKey = key != null ? key : taskId;
        boolean retryScheduled = false;
        try {
            task.run();
            return true;
        } catch (SQLiteDatabaseLockedException e) {
            int retries = mRetries.getOrDefault(safeKey, 0);
            if (retries < MAX_TASK_RETRIES) {
                long delay = INITIAL_RETRY_DELAY_MS << retries;
                mRetries.put(safeKey, retries + 1);
                Log.w(
                        TAG,
                        "["
                                + mName
                                + "] SQLiteDatabaseLockedException for "
                                + safeKey
                                + ", retrying in "
                                + delay
                                + "ms (attempt "
                                + (retries + 1)
                                + "/"
                                + MAX_TASK_RETRIES
                                + ")",
                        e);
                scheduleTaskDelayed(taskId, arg, delay);
                retryScheduled = true;
                return false;
            } else {
                Log.e(
                        TAG,
                        "["
                                + mName
                                + "] SQLiteDatabaseLockedException retries exhausted for "
                                + safeKey,
                        e);
                return true;
            }
        } finally {
            if (!retryScheduled) {
                mRetries.remove(safeKey);
            }
        }
    }

    /** Returns the current retry count for the given key, for testing. */
    @VisibleForTesting
    public int getRetryCountForTest(Object key) {
        return key != null ? mRetries.getOrDefault(key, 0) : 0;
    }

    @VisibleForTesting
    public int getThreadSequenceNumber() {
        return mThreadSequenceNumber.get();
    }

    @VisibleForTesting
    public boolean isRunningForTest() {
        return isRunning();
    }
}
