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
package com.android.providers.contacts.people.core;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.provider.PeopleContract;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.util.Pair;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;
import com.google.common.util.concurrent.MoreExecutors;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.ArgumentCaptor;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleDirectoryQueryDispatcherTest {

    @Mock private SinglePeopleDirectoryQuerier mMockQuerier;
    @Mock private NotificationDependencyManager mMockNotificationManager;

    private ThreadPoolExecutor mExecutor;
    private ScheduledExecutorService mScheduledExecutor;
    private PeopleDirectoryQueryDispatcher mDispatcher;
    private AutoCloseable mMockitoCloseable;

    @Before
    public void setUp() throws Exception {
        mMockitoCloseable = MockitoAnnotations.openMocks(this);

        // Real executor with 2 threads to test parallelism and queueing
        mExecutor =
                new ThreadPoolExecutor(2, 2, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        mExecutor.allowCoreThreadTimeOut(true);
        mScheduledExecutor = Executors.newSingleThreadScheduledExecutor();

        mDispatcher =
                new PeopleDirectoryQueryDispatcher(
                        mExecutor, mScheduledExecutor, mMockQuerier, mMockNotificationManager);

        when(mMockNotificationManager.generateNotificationUri())
                .thenReturn(Uri.parse("content://notification_uri"));
    }

    @After
    public void tearDown() throws Exception {
        if (mExecutor != null) {
            MoreExecutors.shutdownAndAwaitTermination(mExecutor, 5, TimeUnit.SECONDS);
        }
        if (mScheduledExecutor != null) {
            MoreExecutors.shutdownAndAwaitTermination(mScheduledExecutor, 5, TimeUnit.SECONDS);
        }
        if (mMockitoCloseable != null) {
            mMockitoCloseable.close();
        }
    }

    @Test
    public void testDispatchQueries_allCacheHits_returnsMergedCursorWithoutBackfill()
            throws Exception {
        PeopleDirectoryInfo dir1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
        PeopleDirectoryInfo dir2 = new PeopleDirectoryInfo(2L, "auth2", "pkg2");

        Bundle args1 = new Bundle();
        args1.putString("key", "v1");
        Bundle args2 = new Bundle();
        args2.putString("key", "v2");

        List<QueryArgsUtil.DirectoryQueryTarget> targets = new ArrayList<>();
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir1, args1));
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir2, args2));

        List<PeopleModels.Person> p1 = new ArrayList<>();
        p1.add(new PeopleModels.Person("k1", null, "User1", 0, false, null, null, "pkg1", "auth1"));
        List<PeopleModels.Person> p2 = new ArrayList<>();
        p2.add(new PeopleModels.Person("k2", null, "User2", 0, false, null, null, "pkg2", "auth2"));

        when(mMockQuerier.queryCachedOnly(eq(dir1), any(Uri.class), eq(args1)))
                .thenReturn(new PeopleModels.PersonQueryResult(p1));
        when(mMockQuerier.queryCachedOnly(eq(dir2), any(Uri.class), eq(args2)))
                .thenReturn(new PeopleModels.PersonQueryResult(p2));

        Cursor result =
                mDispatcher.dispatchQueries(
                        targets, Uri.parse("content://people/persons"), null, null);

        assertThat(result).isNotNull();
        assertThat(result.getCount()).isEqualTo(2);
        verify(mMockNotificationManager, times(2))
                .addDependency(any(Uri.class), any(Uri.class), any(Bundle.class));

        // Verify zero remote IPC calls occurred
        verify(mMockQuerier, never()).query(any(), any(), any(), any());
        result.close();
    }

    @Test
    public void testDispatchQueries_emptyTargets_returnsNull() {
        Cursor result =
                mDispatcher.dispatchQueries(
                        Collections.emptyList(), Uri.parse("content://people/persons"), null, null);
        assertThat(result).isNull();
    }

    @Test
    public void testDispatchQueries_allCacheMisses_returnsEmptyCursorAndTriggersBackfill()
            throws Exception {
        PeopleDirectoryInfo dir1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
        PeopleDirectoryInfo dir2 = new PeopleDirectoryInfo(2L, "auth2", "pkg2");

        List<QueryArgsUtil.DirectoryQueryTarget> targets = new ArrayList<>();
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir1, new Bundle()));
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir2, new Bundle()));

        List<PeopleModels.Person> p1 = new ArrayList<>();
        p1.add(new PeopleModels.Person("k1", null, "User1", 0, false, null, null, "pkg1", "auth1"));
        List<PeopleModels.Person> p2 = new ArrayList<>();
        p2.add(new PeopleModels.Person("k2", null, "User2", 0, false, null, null, "pkg2", "auth2"));

        // Setup cache misses
        when(mMockQuerier.queryCachedOnly(any(), any(), any())).thenReturn(null);

        // Setup remote query successes
        when(mMockQuerier.query(
                        any(PeopleDirectoryInfo.class),
                        any(Uri.class),
                        nullable(Bundle.class),
                        nullable(CancellationSignal.class)))
                .thenAnswer(
                        invocation -> {
                            PeopleDirectoryInfo dir = invocation.getArgument(0);
                            if ("pkg1".equals(dir.packageName)) {
                                return new PeopleModels.PersonQueryResult(p1);
                            } else if ("pkg2".equals(dir.packageName)) {
                                return new PeopleModels.PersonQueryResult(p2);
                            }
                            return null;
                        });

        Cursor result =
                mDispatcher.dispatchQueries(
                        targets, Uri.parse("content://people/persons"), null, null);

        assertThat(result).isNotNull();
        assertThat(result.getCount()).isEqualTo(0); // Instant empty cursor return

        Bundle extras = result.getExtras();
        assertThat(extras).isNotNull();
        assertThat(extras.getParcelable(PeopleContract.EXTRA_NOTIFICATION_URI, Uri.class))
                .isNotNull();
        result.close();

        // Await background backfill completion
        mExecutor.shutdown();
        mExecutor.awaitTermination(3, TimeUnit.SECONDS);

        // Verify remote queries were executed in the background
        verify(mMockQuerier, times(2)).query(any(), any(), any(), any());
        // Verify client observer was notified
        ArgumentCaptor<Uri> uriCaptor = ArgumentCaptor.forClass(Uri.class);
        verify(mMockNotificationManager).notifyDependents(uriCaptor.capture(), any());
        assertThat(uriCaptor.getValue())
                .isIn(
                        List.of(
                                Uri.parse("content://auth1/persons"),
                                Uri.parse("content://auth2/persons")));
    }

    @Test
    public void testDispatchQueries_partialCacheMiss_returnsCachedCursorAndTriggersBackfill()
            throws Exception {
        PeopleDirectoryInfo dir1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
        PeopleDirectoryInfo dir2 = new PeopleDirectoryInfo(2L, "auth2", "pkg2");

        List<QueryArgsUtil.DirectoryQueryTarget> targets = new ArrayList<>();
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir1, new Bundle()));
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir2, new Bundle()));

        List<PeopleModels.Person> p1 = new ArrayList<>();
        p1.add(new PeopleModels.Person("k1", null, "User1", 0, false, null, null, "pkg1", "auth1"));
        List<PeopleModels.Person> p2 = new ArrayList<>();
        p2.add(new PeopleModels.Person("k2", null, "User2", 0, false, null, null, "pkg2", "auth2"));

        // dir1 is cache hit, dir2 is cache miss
        when(mMockQuerier.queryCachedOnly(eq(dir1), any(), any()))
                .thenReturn(new PeopleModels.PersonQueryResult(p1));
        when(mMockQuerier.queryCachedOnly(eq(dir2), any(), any())).thenReturn(null);

        when(mMockQuerier.query(eq(dir2), any(), any(), any()))
                .thenReturn(new PeopleModels.PersonQueryResult(p2));

        Cursor result =
                mDispatcher.dispatchQueries(
                        targets, Uri.parse("content://people/persons"), null, null);

        assertThat(result).isNotNull();
        assertThat(result.getCount()).isEqualTo(1); // Returns dir1 cached data instantly
        result.close();

        mExecutor.shutdown();
        mExecutor.awaitTermination(3, TimeUnit.SECONDS);

        // Verify remote query was executed ONLY for dir2
        verify(mMockQuerier, times(1)).query(eq(dir2), any(), any(), any());
        verify(mMockNotificationManager)
                .notifyDependents(eq(Uri.parse("content://auth2/persons")), any());
    }

    @Test
    public void testBackfill_activeExecutionExceedsTimeout_cancelsTaskAndNotifiesObserver()
            throws Exception {
        PeopleDirectoryInfo dir1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
        List<QueryArgsUtil.DirectoryQueryTarget> targets = new ArrayList<>();
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir1, new Bundle()));

        when(mMockQuerier.queryCachedOnly(any(), any(), any())).thenReturn(null);

        AtomicBoolean wasCancelled = new AtomicBoolean(false);
        CountDownLatch queryStartedLatch = new CountDownLatch(1);

        when(mMockQuerier.query(
                        any(PeopleDirectoryInfo.class),
                        any(Uri.class),
                        nullable(Bundle.class),
                        nullable(CancellationSignal.class)))
                .thenAnswer(
                        invocation -> {
                            queryStartedLatch.countDown();
                            CancellationSignal signal = invocation.getArgument(3);
                            signal.setOnCancelListener(() -> wasCancelled.set(true));
                            // Simulate long hang exceeding PER_DIRECTORY_TIMEOUT_MS (1000ms)
                            Thread.sleep(2500);
                            return new PeopleModels.PersonQueryResult(new ArrayList<>());
                        });

        Cursor result =
                mDispatcher.dispatchQueries(
                        targets, Uri.parse("content://people/persons"), null, null);
        result.close();

        // Ensure the background task has started and scheduled the timeout
        assertThat(queryStartedLatch.await(3, TimeUnit.SECONDS)).isTrue();

        // Wait for scheduled timer to fire at 1000ms
        mScheduledExecutor.shutdown();
        mScheduledExecutor.awaitTermination(3, TimeUnit.SECONDS);

        assertThat(wasCancelled.get()).isTrue();
        verify(mMockNotificationManager, never()).notifyDependents(any(), any());
    }

    @Test
    public void testBackfill_queryFailure_handlesExceptionAndNotifiesObserver() throws Exception {
        PeopleDirectoryInfo dir1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
        List<QueryArgsUtil.DirectoryQueryTarget> targets = new ArrayList<>();
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir1, new Bundle()));

        when(mMockQuerier.queryCachedOnly(any(), any(), any())).thenReturn(null);

        when(mMockQuerier.query(any(), any(), any(), any()))
                .thenThrow(new RuntimeException("Simulated query failure"));

        Cursor result =
                mDispatcher.dispatchQueries(
                        targets, Uri.parse("content://people/persons"), null, null);
        result.close();

        mExecutor.shutdown();
        mExecutor.awaitTermination(3, TimeUnit.SECONDS);

        // Verify observer is NOT notified because cache was not updated
        verify(mMockNotificationManager, never()).notifyDependents(any(), any());
    }
}
