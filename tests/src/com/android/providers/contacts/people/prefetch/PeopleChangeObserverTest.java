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

import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.ContactsContract;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;
import androidx.test.platform.app.InstrumentationRegistry;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.Arrays;
import java.util.function.Supplier;

@RunWith(AndroidJUnit4.class)
@SmallTest
public class PeopleChangeObserverTest {

    private Context mContext;
    private ContentResolver mContentResolver;
    @Mock private PeopleDirectoryManager mDirectoryManager;
    @Mock private PrefetchingQueue mPrefetchingQueue;

    private PeopleChangeObserver mChangeObserver;
    private long mOriginalDelay;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        mContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        mContentResolver = mContext.getContentResolver();
        mChangeObserver =
                new PeopleChangeObserver(mContext, mDirectoryManager, () -> mPrefetchingQueue);
        mOriginalDelay = PeopleChangeObserver.sDebounceDelayMs;
        PeopleChangeObserver.sDebounceDelayMs = 0L; // Speed up tests
    }

    @After
    public void tearDown() {
        if (mChangeObserver != null) {
            mChangeObserver.shutdown();
        }
        PeopleChangeObserver.sDebounceDelayMs = mOriginalDelay;
    }

    @Test
    public void testStartObserving_doesNotCrash() {
        mChangeObserver.startObserving();
        // Liveness check, should not crash
    }

    @Test
    public void testOnChange_triggersPrefetch() throws Throwable {
        mChangeObserver.startObserving();

        PeopleDirectoryInfo dir1 = new PeopleDirectoryInfo(1, "auth1", "pkg1");
        PeopleDirectoryInfo dir2 = new PeopleDirectoryInfo(2, "auth2", "pkg2");
        when(mDirectoryManager.getAllDirectoryInfos()).thenReturn(Arrays.asList(dir1, dir2));

        // Trigger change via real ContentResolver
        mContentResolver.notifyChange(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, null);

        // Wait for background HandlerThread to process and push to queue using timeout
        verify(mPrefetchingQueue, timeout(1000)).push(dir1);
        verify(mPrefetchingQueue, timeout(1000)).push(dir2);
    }

    @Test
    public void testStopObserving_unregistersObservers() throws Throwable {
        mChangeObserver.startObserving();
        mChangeObserver.stopObserving();

        PeopleDirectoryInfo dir1 = new PeopleDirectoryInfo(1, "auth1", "pkg1");
        when(mDirectoryManager.getAllDirectoryInfos()).thenReturn(Arrays.asList(dir1));

        // Trigger change
        mContentResolver.notifyChange(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, null);

        // Wait brief period for any async callbacks that shouldn't occur
        Thread.sleep(100);

        // Verify it was NOT called
        verifyNoInteractions(mPrefetchingQueue);
    }
}
