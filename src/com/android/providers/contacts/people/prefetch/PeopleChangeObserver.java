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
import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.util.Log;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.List;
import java.util.function.Supplier;

/**
 * Monitors Contacts (CP2) and VoIP Call Log changes to trigger background prefetching.
 *
 * <p>This class is solely responsible for observing platform databases (CP2 and CallLog),
 * debouncing consecutive change notifications, and enqueuing tasks to {@link PrefetchingQueue}.
 */
@NeededForTesting
public class PeopleChangeObserver {
    private static final String TAG = "PeopleChangeObserver";
    @NeededForTesting static long sDebounceDelayMs = 5000L; // 5 seconds

    private final Context mContext;
    private final ContentResolver mContentResolver;
    private final PeopleDirectoryManager mDirectoryManager;
    private final Supplier<PrefetchingQueue> mPrefetchingQueueSupplier;
    private final HandlerThread mHandlerThread;
    private final Handler mHandler;

    private final ContentObserver mObserver;
    private boolean mRegistered = false;

    private final Runnable mOnChangeRunnable;

    /**
     * @param context Application context.
     * @param directoryManager Directory manager for retrieving discovered directories.
     * @param prefetchingQueueSupplier Supplier for obtaining the active {@link PrefetchingQueue}.
     */
    public PeopleChangeObserver(
            @NonNull Context context,
            @NonNull PeopleDirectoryManager directoryManager,
            @NonNull Supplier<PrefetchingQueue> prefetchingQueueSupplier) {
        mContext = context;
        mContentResolver = mContext.getContentResolver();
        mDirectoryManager = directoryManager;
        mPrefetchingQueueSupplier = prefetchingQueueSupplier;

        mHandlerThread = new HandlerThread("PeopleChangeObserverThread");
        mHandlerThread.start();
        mHandler = new Handler(mHandlerThread.getLooper());

        mOnChangeRunnable =
                () -> {
                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                        Log.d(TAG, "Debounced change triggered. Enqueuing prefetch tasks.");
                    }
                    PrefetchingQueue queue = mPrefetchingQueueSupplier.get();
                    List<PeopleDirectoryInfo> directories =
                            mDirectoryManager.getAllDirectoryInfos();
                    for (PeopleDirectoryInfo directory : directories) {
                        queue.push(directory);
                    }
                };

        mObserver =
                new ContentObserver(mHandler) {
                    @Override
                    public void onChange(boolean selfChange, Uri uri) {
                        mHandler.removeCallbacks(mOnChangeRunnable);
                        mHandler.postDelayed(mOnChangeRunnable, sDebounceDelayMs);
                    }
                };
    }

    /** Registers content observers for CP2 phones/emails and VoIP call logs. */
    public synchronized void startObserving() {
        if (mRegistered) {
            return;
        }
        mContentResolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, mObserver);
        mContentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, mObserver);
        mRegistered = true;
        Log.i(TAG, "Started observing CP2 and Call Log changes.");
    }

    /** Unregisters content observers and cancels pending debounce callbacks. */
    public synchronized void stopObserving() {
        if (!mRegistered) {
            return;
        }
        mContentResolver.unregisterContentObserver(mObserver);
        mHandler.removeCallbacks(mOnChangeRunnable);
        mRegistered = false;
        Log.i(TAG, "Stopped observing CP2 and Call Log changes.");
    }

    /** Unregisters content observers and shuts down background thread resources. */
    public void shutdown() {
        stopObserving();
        mHandlerThread.quitSafely();
    }
}
