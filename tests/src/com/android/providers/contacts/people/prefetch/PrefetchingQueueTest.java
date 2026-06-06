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

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.app.ActivityManager;
import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

@RunWith(AndroidJUnit4.class)
public class PrefetchingQueueTest {

    private final ConcurrentLinkedQueue<PeopleDirectoryInfo> mProcessedTasks =
            new ConcurrentLinkedQueue<>();
    private CountDownLatch mCompletionLatch;

    private static final PeopleDirectoryInfo DIR_1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
    private static final PeopleDirectoryInfo DIR_2 = new PeopleDirectoryInfo(2L, "auth2", "pkg2");

    private Context mMockContext;
    private ActivityManager mMockActivityManager;
    private boolean mIsLowMemory = false;
    private PrefetchingQueue mQueue;

    // Simulates a task that takes time and signals when it starts and finishes
    private final Consumer<PeopleDirectoryInfo> mProcessTask =
            dir -> {
                try {
                    Thread.sleep(50); // Simulate work
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                mProcessedTasks.add(dir);
                mCompletionLatch.countDown(); // Signal that processing has finished
            };

    @Before
    public void setUp() {
        mProcessedTasks.clear();
        mCompletionLatch = new CountDownLatch(0);
        mIsLowMemory = false;

        mMockContext = mock(Context.class);
        mMockActivityManager = mock(ActivityManager.class);

        when(mMockContext.getApplicationContext()).thenReturn(mMockContext);
        when(mMockContext.getSystemServiceName(ActivityManager.class))
                .thenReturn(Context.ACTIVITY_SERVICE);
        when(mMockContext.getSystemService(Context.ACTIVITY_SERVICE))
                .thenReturn(mMockActivityManager);

        doAnswer(
                        invocation -> {
                            ActivityManager.MemoryInfo info = invocation.getArgument(0);
                            info.lowMemory = mIsLowMemory;
                            return null;
                        })
                .when(mMockActivityManager)
                .getMemoryInfo(any());

        mQueue = new PrefetchingQueue(mMockContext, mProcessTask);
    }

    @After
    public void tearDown() {
        if (mQueue != null) {
            mQueue.shutdown();
        }
    }

    private void setLowMemory(boolean isLow) {
        mIsLowMemory = isLow;
    }

    @Test
    public void push_singleTask_processesTask() throws InterruptedException {
        mCompletionLatch = new CountDownLatch(1);

        mQueue.push(DIR_1);

        assertThat(mCompletionLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(mProcessedTasks).containsExactly(DIR_1);
    }

    @Test
    public void push_multipleTasks_processesAllTasks() throws InterruptedException {
        mCompletionLatch = new CountDownLatch(2);

        mQueue.push(DIR_1);
        mQueue.push(DIR_2);

        assertThat(mCompletionLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(mProcessedTasks).containsExactly(DIR_1, DIR_2).inOrder();
    }

    @Test
    public void push_duplicateTask_processesOnlyOnce() throws InterruptedException {
        mCompletionLatch = new CountDownLatch(1);

        mQueue.push(DIR_1);
        mQueue.push(DIR_1); // Should be deduped

        assertThat(mCompletionLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(mProcessedTasks).containsExactly(DIR_1);
    }

    @Test
    public void push_lowMemoryIsTrue_pausesProcessing() throws InterruptedException {
        setLowMemory(true);
        mCompletionLatch = new CountDownLatch(1);

        mQueue.push(DIR_1);

        // Task should not complete processing because lowMemory is true
        assertThat(mCompletionLatch.await(2, TimeUnit.SECONDS)).isFalse();
        assertThat(mProcessedTasks).isEmpty();
    }

    @Test
    public void push_newTaskWhenPausedForLowMemory_repausesProcessing()
            throws InterruptedException {
        setLowMemory(true);
        mQueue.push(DIR_1); // This will trigger pause and schedule retry for 30s.

        mCompletionLatch = new CountDownLatch(1);
        mQueue.push(DIR_2); // This push should override backoff and trigger processNext immediately

        // processNext will run, but it will check lowMemory=true again, and pause again.
        // So neither task 1 nor 2 should be processed.
        assertThat(mCompletionLatch.await(2, TimeUnit.SECONDS)).isFalse();
        assertThat(mProcessedTasks).isEmpty();
    }

    @Test
    public void push_whileBackedOff_triggersImmediately() throws InterruptedException {
        // 1. Starve memory and push DIR_1 to trigger backoff
        setLowMemory(true);
        mQueue.push(DIR_1);

        // Give it a brief moment to execute processNext and enter backoff
        Thread.sleep(100);
        assertThat(mProcessedTasks).isEmpty(); // verified backed-off

        // 2. Restore memory
        setLowMemory(false);
        mCompletionLatch = new CountDownLatch(2);

        // 3. Push DIR_2 while backed off, should override backoff and process immediately
        mQueue.push(DIR_2);

        boolean processed = mCompletionLatch.await(5, TimeUnit.SECONDS);
        assertThat(processed).isTrue();
        assertThat(mProcessedTasks).containsExactly(DIR_1, DIR_2).inOrder();
    }
}
