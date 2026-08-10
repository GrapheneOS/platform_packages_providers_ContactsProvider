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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.CallLog;
import android.provider.ContactsContract;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;
import androidx.test.platform.app.InstrumentationRegistry;

import com.android.providers.contacts.people.maintenance.PeopleMaintenanceOrchestrator;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.ArrayList;
import java.util.List;

@RunWith(AndroidJUnit4.class)
@SmallTest
public class PeopleChangeObserverTest {

    private Context mContext;
    private ContentResolver mContentResolver;
    @Mock private PeopleMaintenanceOrchestrator mOrchestrator;

    private PeopleChangeObserver mChangeObserver;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        mContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        mContentResolver = mContext.getContentResolver();
        mChangeObserver = new PeopleChangeObserver(mContext, mOrchestrator, 0L);
    }

    @After
    public void tearDown() {
        if (mChangeObserver != null) {
            mChangeObserver.shutdown();
        }
    }

    @Test
    public void testStartObserving_doesNotCrash() {
        mChangeObserver.startObserving();
        // Liveness check, should not crash
    }

    @Test
    public void testOnChangeContacts_triggersGlobalSync() throws Throwable {
        mChangeObserver.startObserving();

        // Trigger change via real ContentResolver
        mContentResolver.notifyChange(ContactsContract.AUTHORITY_URI, null);

        // Verify global sync is requested
        verify(mOrchestrator, timeout(1000).atLeastOnce()).requestGlobalSync();
    }

    @Test
    public void testOnChangeCallLog_triggersTargetedSync() throws Throwable {
        mChangeObserver.startObserving();

        // Trigger change via real ContentResolver
        mContentResolver.notifyChange(CallLog.Calls.CONTENT_URI, null);

        // Verify targeted sync is requested
        verify(mOrchestrator, timeout(1000)).requestSyncForCallLogChanges();
    }

    @Test
    public void testStopObserving_unregistersObservers() throws Throwable {
        mChangeObserver.startObserving();
        mChangeObserver.stopObserving();

        // Trigger change
        mContentResolver.notifyChange(ContactsContract.AUTHORITY_URI, null);
        mContentResolver.notifyChange(CallLog.Calls.CONTENT_URI, null);

        // Wait brief period for any async callbacks that shouldn't occur
        Thread.sleep(100);

        // Verify no interactions
        verifyNoInteractions(mOrchestrator);
    }
}
