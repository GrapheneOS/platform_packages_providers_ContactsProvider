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

import java.util.List;

import com.android.providers.contacts.people.maintenance.PeopleMaintenanceOrchestrator;
import com.android.providers.contacts.util.NeededForTesting;

/**
 * Monitors Contacts (CP2) and VoIP Call Log changes to trigger background maintenance.
 *
 * <p>This class is solely responsible for observing platform databases (CP2 and CallLog),
 * debouncing consecutive change notifications, and evaluating triggers with {@link
 * PeopleMaintenanceOrchestrator}.
 */
@NeededForTesting
public class PeopleChangeObserver {
    private static final String TAG = "PeopleChangeObserver";

    private final Context mContext;
    private final ContentResolver mContentResolver;
    private final PeopleMaintenanceOrchestrator mOrchestrator;
    private final long mContentChangesDebounceMs;
    private final HandlerThread mHandlerThread;
    private final Handler mHandler;

    private final ContentObserver mContactsObserver;
    private final ContentObserver mCallLogObserver;
    private boolean mRegistered = false;

    private final Runnable mOnContactsChangeRunnable;
    private final Runnable mOnCallLogChangeRunnable;

    /**
     * @param context Application context.
     * @param orchestrator Orchestrator to route changes.
     * @param contentChangesDebounceMs Debounce delay in milliseconds for content changes.
     */
    public PeopleChangeObserver(
            @NonNull Context context,
            @NonNull PeopleMaintenanceOrchestrator orchestrator,
            long contentChangesDebounceMs) {
        mContext = context;
        mContentResolver = mContext.getContentResolver();
        mOrchestrator = orchestrator;
        mContentChangesDebounceMs = contentChangesDebounceMs;

        mHandlerThread = new HandlerThread("PeopleChangeObserverThread");
        mHandlerThread.start();
        mHandler = new Handler(mHandlerThread.getLooper());

        mOnContactsChangeRunnable =
                () -> {
                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                        Log.d(TAG, "Debounced change triggered. Requesting global sync.");
                    }
                    mOrchestrator.requestGlobalSync();
                };
        mOnCallLogChangeRunnable =
                () -> {
                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                        Log.d(
                                TAG,
                                "Debounced call log change triggered. Requesting sync for call log"
                                        + " changes.");
                    }
                    mOrchestrator.requestSyncForCallLogChanges();
                };
        mContactsObserver =
                new ContentObserver(mHandler) {
                    @Override
                    public void onChange(boolean selfChange, Uri uri) {
                        if (Log.isLoggable(TAG, Log.DEBUG)) {
                            Log.d(TAG, "Contacts changed (uri=" + uri + ")");
                        }
                        mHandler.removeCallbacks(mOnContactsChangeRunnable);
                        mHandler.postDelayed(mOnContactsChangeRunnable, mContentChangesDebounceMs);
                    }
                };
        mCallLogObserver =
                new ContentObserver(mHandler) {
                    @Override
                    public void onChange(boolean selfChange, Uri uri) {
                        if (Log.isLoggable(TAG, Log.DEBUG)) {
                            Log.d(TAG, "Call log changed (uri=" + uri + ")");
                        }
                        mHandler.removeCallbacks(mOnCallLogChangeRunnable);
                        mHandler.postDelayed(mOnCallLogChangeRunnable, mContentChangesDebounceMs);
                    }
                };
    }

    /** Registers content observers for CP2 phones/emails and VoIP call logs. */
    public synchronized void startObserving() {
        if (mRegistered) {
            return;
        }
        mContentResolver.registerContentObserver(
                ContactsContract.AUTHORITY_URI, true, mContactsObserver);
        mContentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, mCallLogObserver);
        mRegistered = true;
        Log.i(TAG, "Started observing CP2 and Call Log changes.");
    }

    /** Unregisters content observers and cancels pending debounce callbacks. */
    public synchronized void stopObserving() {
        if (!mRegistered) {
            return;
        }
        mContentResolver.unregisterContentObserver(mContactsObserver);
        mContentResolver.unregisterContentObserver(mCallLogObserver);
        mHandler.removeCallbacks(mOnContactsChangeRunnable);
        mHandler.removeCallbacks(mOnCallLogChangeRunnable);
        mRegistered = false;
        Log.i(TAG, "Stopped observing CP2 and Call Log changes.");
    }

    /** Unregisters content observers and shuts down background thread resources. */
    public void shutdown() {
        stopObserving();
        mHandlerThread.quitSafely();
    }
}
