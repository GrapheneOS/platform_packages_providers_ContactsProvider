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

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.PeopleContract;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.people.maintenance.PeopleMaintenanceOrchestrator;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;
import com.google.common.util.concurrent.MoreExecutors;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleDirectoryQueryDispatcherTest {

    @Mock private SinglePeopleDirectoryQuerier mMockQuerier;
    @Mock private NotificationDependencyManager mMockNotificationManager;
    @Mock private PeopleMaintenanceOrchestrator mMockOrchestrator;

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
                        mExecutor,
                        mScheduledExecutor,
                        mMockQuerier,
                        mMockNotificationManager,
                        mMockOrchestrator);

        when(mMockNotificationManager.generateNotificationUri())
                .thenReturn(Uri.parse("content://notification_uri"));
        when(mMockQuerier.resolveAuthority("pkg1")).thenReturn("auth1");
        when(mMockQuerier.resolveAuthority("pkg2")).thenReturn("auth2");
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
        QueryParam param1 = QueryParam.of("phone", "12345");
        QueryParam param2 = QueryParam.of("phone", "67890");

        DirectoryQuery query1 =
                DirectoryQuery.of("pkg1", PeopleProviderUriType.PERSON, List.of(param1));
        DirectoryQuery query2 =
                DirectoryQuery.of("pkg2", PeopleProviderUriType.PERSON, List.of(param2));

        List<DirectoryQuery> queries = List.of(query1, query2);

        List<PeopleModels.Person> p1 = new ArrayList<>();
        p1.add(new PeopleModels.Person(
                "k1", null, "User1", 0, false, "12345", "phone", "pkg1", "auth1"));
        List<PeopleModels.Person> p2 = new ArrayList<>();
        p2.add(new PeopleModels.Person(
                "k2", null, "User2", 0, false, "67890", "phone", "pkg2", "auth2"));

        when(mMockQuerier.queryCachedOnly(eq(query1)))
                .thenReturn(new PeopleModels.PersonQueryResult(p1));
        when(mMockQuerier.queryCachedOnly(eq(query2)))
                .thenReturn(new PeopleModels.PersonQueryResult(p2));

        Cursor result =
                mDispatcher.dispatchQueries(
                        queries, Uri.parse("content://people/persons"), null, null);

        assertThat(result).isNotNull();
        assertThat(result.getCount()).isEqualTo(2);
        verify(mMockNotificationManager, times(2))
                .addDependency(any(Uri.class), any(Uri.class), any());

        // Verify zero remote IPC calls occurred
        verify(mMockQuerier, never()).queryForRefresh(any(), any());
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
    public void testDispatchQueries_allCacheMisses_returnsEmptyCursorAndTriggersTargetedSync() {
        QueryParam param1 = QueryParam.of("phone", "12345");
        QueryParam param2 = QueryParam.of("phone", "67890");

        DirectoryQuery query1 =
                DirectoryQuery.of("pkg1", PeopleProviderUriType.PERSON, List.of(param1));
        DirectoryQuery query2 =
                DirectoryQuery.of("pkg2", PeopleProviderUriType.PERSON, List.of(param2));

        List<DirectoryQuery> queries = List.of(query1, query2);

        // Setup cache misses
        when(mMockQuerier.queryCachedOnly(any())).thenReturn(null);

        Cursor result =
                mDispatcher.dispatchQueries(
                        queries, Uri.parse("content://people/persons"), null, null);

        assertThat(result).isNotNull();
        assertThat(result.getCount()).isEqualTo(0); // Instant empty cursor return

        Bundle extras = result.getExtras();
        assertThat(extras).isNotNull();
        assertThat(extras.getParcelable(PeopleContract.EXTRA_NOTIFICATION_URI, Uri.class))
                .isNotNull();
        result.close();

        // Verify targeted sync request was dispatched to maintenance orchestrator for miss targets
        verify(mMockOrchestrator, times(1))
                .requestTargetedSync(
                        any(MergedDirectoryQueries.class),
                        /* isTriggeredByNewCallLog= */ eq(false),
                        /* isTriggeredByVoipAppRequest= */ eq(false));
    }

    @Test
    public void testDispatchQueries_partialCacheMiss_returnsCachedCursorAndTriggersTargetedSync() {
        QueryParam param1 = QueryParam.of("phone", "12345");
        QueryParam param2 = QueryParam.of("phone", "67890");

        DirectoryQuery query1 =
                DirectoryQuery.of("pkg1", PeopleProviderUriType.PERSON, List.of(param1));
        DirectoryQuery query2 =
                DirectoryQuery.of("pkg2", PeopleProviderUriType.PERSON, List.of(param2));

        List<DirectoryQuery> queries = List.of(query1, query2);

        List<PeopleModels.Person> p1 = new ArrayList<>();
        p1.add(new PeopleModels.Person(
                "k1", null, "User1", 0, false, "12345", "phone", "pkg1", "auth1"));

        // dir1 is cache hit, dir2 is cache miss
        when(mMockQuerier.queryCachedOnly(eq(query1)))
                .thenReturn(new PeopleModels.PersonQueryResult(p1));
        when(mMockQuerier.queryCachedOnly(eq(query2))).thenReturn(null);

        Cursor result =
                mDispatcher.dispatchQueries(
                        queries, Uri.parse("content://people/persons"), null, null);

        assertThat(result).isNotNull();
        assertThat(result.getCount()).isEqualTo(1); // Returns dir1 cached data instantly
        result.close();

        // Verify targeted sync request was dispatched to maintenance orchestrator for dir2
        verify(mMockOrchestrator)
                .requestTargetedSync(
                        any(MergedDirectoryQueries.class),
                        /* isTriggeredByNewCallLog= */ eq(false),
                        /* isTriggeredByVoipAppRequest= */ eq(false));
    }
}
