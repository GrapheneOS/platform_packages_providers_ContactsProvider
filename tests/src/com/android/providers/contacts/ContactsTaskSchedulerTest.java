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

import androidx.test.filters.LargeTest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@LargeTest
public class ContactsTaskSchedulerTest extends FixedAndroidTestCase {
    private static final int SHUTDOWN_SECONDS = 3;

    private static class TestContactsTaskScheduler extends ContactsTaskScheduler {
        final CountDownLatch latch;

        final List<String> executed = new ArrayList<>();

        TestContactsTaskScheduler(int numExpectedTasks) {
            this(numExpectedTasks, SHUTDOWN_SECONDS);
        }

        TestContactsTaskScheduler(int numExpectedTasks, int shutdownTimeoutSeconds) {
            super("Test", shutdownTimeoutSeconds);
            latch = new CountDownLatch(numExpectedTasks);
        }

        @Override
        public void onPerformTask(int taskId, Object arg) {
            executed.add("" + taskId + "," + arg);

            latch.countDown();
        }
    }

    public void testSimple() throws Exception {
        final TestContactsTaskScheduler scheduler = new TestContactsTaskScheduler(3);

        scheduler.scheduleTask(1);
        scheduler.scheduleTask(10);
        scheduler.scheduleTask(2, "arg");

        assertTrue(scheduler.latch.await(10, TimeUnit.SECONDS));

        assertEquals(Arrays.asList("1,null", "10,null", "2,arg"), scheduler.executed);

        // Only one thread has been created.
        assertEquals(1, scheduler.getThreadSequenceNumber());
    }

    public void testAutoShutdown() throws Exception {
        final TestContactsTaskScheduler scheduler = new TestContactsTaskScheduler(7);

        scheduler.scheduleTask(1);

        // Wait for 10 seconds and the thread should shut down.
        assertTrue(scheduler.isRunningForTest());
        Thread.sleep(10 * 1000);
        assertFalse(scheduler.isRunningForTest());

        scheduler.scheduleTask(2);
        assertTrue(scheduler.isRunningForTest());

        Thread.sleep(1 * 1000);
        scheduler.scheduleTask(3);

        Thread.sleep(1 * 1000);
        scheduler.scheduleTask(4);

        Thread.sleep(1 * 1000);
        scheduler.scheduleTask(5);

        Thread.sleep(1 * 1000);
        scheduler.scheduleTask(6);
        assertTrue(scheduler.isRunningForTest()); // Should still alive.

        // Wait for 10 seconds and the thread should shut down.
        Thread.sleep(10 * 1000);
        assertFalse(scheduler.isRunningForTest());

        scheduler.scheduleTask(7);
        assertTrue(scheduler.isRunningForTest());

        assertTrue(scheduler.latch.await(10, TimeUnit.SECONDS));
        assertEquals(7, scheduler.executed.size());

        // Only one thread has been created.
        assertEquals(3, scheduler.getThreadSequenceNumber());
    }

    public void testScheduleTaskDelayed_subsequentImmediateTaskDoesNotShortenLifespan()
            throws Exception {
        // Shutdown timeout is 1s, but we schedule a task with 2s delay.
        final TestContactsTaskScheduler scheduler =
                new TestContactsTaskScheduler(2, /* shutdownTimeoutSeconds= */ 1);

        // Schedule task 1 with 2000ms delay.
        scheduler.scheduleTaskDelayed(1, "delayed", 2000);

        // Schedule task 2 immediately (0ms delay).
        scheduler.scheduleTask(2, "immediate");

        // Wait for both tasks to execute. If immediate task 2 shortened lifespan to 1s,
        // the thread would quit at 1s and task 1 (at 2s) would be dropped.
        assertTrue(scheduler.latch.await(5, TimeUnit.SECONDS));
        assertEquals(2, scheduler.executed.size());
        assertEquals("2,immediate", scheduler.executed.get(0));
        assertEquals("1,delayed", scheduler.executed.get(1));
    }

    public void testPerformWithRetry_success_returnsTrueAndClearsRetries() {
        final TestContactsTaskScheduler scheduler = new TestContactsTaskScheduler(0);
        final AtomicInteger count = new AtomicInteger(0);

        boolean finished = scheduler.performWithRetry("key1", 1, null, count::incrementAndGet);

        assertTrue(finished);
        assertEquals(1, count.get());
        assertEquals(0, scheduler.getRetryCountForTest("key1"));
    }

    public void testPerformWithRetry_taskIdOverload_success() {
        final TestContactsTaskScheduler scheduler = new TestContactsTaskScheduler(0);
        final AtomicInteger count = new AtomicInteger(0);

        boolean finished = scheduler.performWithRetry(1, "arg1", count::incrementAndGet);

        assertTrue(finished);
        assertEquals(1, count.get());
        assertEquals(0, scheduler.getRetryCountForTest(1));
    }

    public void testPerformWithRetry_runtimeException_cleansUpRetryCountAndPropagates() {
        final TestContactsTaskScheduler scheduler = new TestContactsTaskScheduler(0);
        boolean exceptionThrown = false;
        try {
            scheduler.performWithRetry(
                    "key1",
                    1,
                    null,
                    () -> {
                        throw new NullPointerException("Simulated error");
                    });
        } catch (NullPointerException e) {
            exceptionThrown = true;
        }

        assertTrue(exceptionThrown);
        assertEquals(0, scheduler.getRetryCountForTest("key1"));
    }

    public void testPerformWithRetry_databaseLocked_schedulesExponentialBackoffAndExhausts() {
        final List<Long> scheduledDelays = new ArrayList<>();
        final ContactsTaskScheduler scheduler =
                new ContactsTaskScheduler("TestRetry", 3) {
                    @Override
                    public void onPerformTask(int taskId, Object arg) {}

                    @Override
                    public void scheduleTaskDelayed(int taskId, Object arg, long delayMillis) {
                        scheduledDelays.add(delayMillis);
                    }
                };

        // Attempt 1: throws SQLiteDatabaseLockedException -> returns false, schedules 1000ms
        boolean finished1 =
                scheduler.performWithRetry(
                        "pkg.a",
                        10,
                        "arg1",
                        () -> {
                            throw new SQLiteDatabaseLockedException("Locked");
                        });
        assertFalse(finished1);
        assertEquals(1, scheduler.getRetryCountForTest("pkg.a"));
        assertEquals(Arrays.asList(1000L), scheduledDelays);

        // Attempt 2: returns false, schedules 2000ms
        boolean finished2 =
                scheduler.performWithRetry(
                        "pkg.a",
                        10,
                        "arg1",
                        () -> {
                            throw new SQLiteDatabaseLockedException("Locked");
                        });
        assertFalse(finished2);
        assertEquals(2, scheduler.getRetryCountForTest("pkg.a"));
        assertEquals(Arrays.asList(1000L, 2000L), scheduledDelays);

        // Attempt 3: returns false, schedules 4000ms
        boolean finished3 =
                scheduler.performWithRetry(
                        "pkg.a",
                        10,
                        "arg1",
                        () -> {
                            throw new SQLiteDatabaseLockedException("Locked");
                        });
        assertFalse(finished3);
        assertEquals(3, scheduler.getRetryCountForTest("pkg.a"));
        assertEquals(Arrays.asList(1000L, 2000L, 4000L), scheduledDelays);

        // Attempt 4 (Exhaustion): returns true, does NOT schedule another retry, clears retry count
        boolean finished4 =
                scheduler.performWithRetry(
                        "pkg.a",
                        10,
                        "arg1",
                        () -> {
                            throw new SQLiteDatabaseLockedException("Locked");
                        });
        assertTrue(finished4);
        assertEquals(0, scheduler.getRetryCountForTest("pkg.a"));
        assertEquals(3, scheduledDelays.size());
    }
}
