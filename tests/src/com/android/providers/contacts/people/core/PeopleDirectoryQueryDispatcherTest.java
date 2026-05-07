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

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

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

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleDirectoryQueryDispatcherTest {

    @Mock private SinglePeopleDirectoryQuerier mMockQuerier;
    @Mock private NotificationDependencyManager mMockNotificationManager;

    private ThreadPoolExecutor mExecutor;
    private PeopleDirectoryQueryDispatcher mDispatcher;
    private AutoCloseable mMockitoCloseable;

    @Before
    public void setUp() throws Exception {
        mMockitoCloseable = MockitoAnnotations.openMocks(this);

        // Real executor with 2 threads to test parallelism
        mExecutor =
                new ThreadPoolExecutor(2, 2, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        mExecutor.allowCoreThreadTimeOut(true);

        mDispatcher =
                new PeopleDirectoryQueryDispatcher(
                        mExecutor, mMockQuerier, mMockNotificationManager);

        when(mMockNotificationManager.generateNotificationUri())
                .thenReturn(Uri.parse("content://notification_uri"));
    }

    @After
    public void tearDown() throws Exception {
        if (mExecutor != null) {
            MoreExecutors.shutdownAndAwaitTermination(mExecutor, 5, TimeUnit.SECONDS);
        }
        if (mMockitoCloseable != null) {
            mMockitoCloseable.close();
        }
    }

    @Test
    public void testDispatchQueries_success_returnsMergedCursor() throws Exception {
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
        p1.add(new PeopleModels.Person("k1", null, "User1", 0, null, null, "pkg1", "auth1"));
        List<PeopleModels.Person> p2 = new ArrayList<>();
        p2.add(new PeopleModels.Person("k2", null, "User2", 0, null, null, "pkg2", "auth2"));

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
        assertThat(result.getCount()).isEqualTo(2);
        verify(mMockNotificationManager, times(2))
                .addDependency(any(Uri.class), any(Uri.class), any(Bundle.class));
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
    public void testDispatchQueries_slowDirectory_collectedBeforeOverallTimeout() throws Exception {
        PeopleDirectoryInfo dir1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
        PeopleDirectoryInfo dir2 = new PeopleDirectoryInfo(2L, "auth2", "pkg2");

        List<QueryArgsUtil.DirectoryQueryTarget> targets = new ArrayList<>();
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir1, new Bundle()));
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir2, new Bundle()));

        List<PeopleModels.Person> p1 = new ArrayList<>();
        p1.add(new PeopleModels.Person("k1", null, "User1", 0, null, null, "pkg1", "auth1"));
        List<PeopleModels.Person> p2 = new ArrayList<>();
        p2.add(new PeopleModels.Person("k2", null, "User2", 0, null, null, "pkg2", "auth2"));

        when(mMockQuerier.query(
                        any(PeopleDirectoryInfo.class),
                        any(Uri.class),
                        nullable(Bundle.class),
                        nullable(CancellationSignal.class)))
                .thenAnswer(
                        invocation -> {
                            PeopleDirectoryInfo dir = invocation.getArgument(0);
                            if ("pkg1".equals(dir.packageName)) {
                                Thread.sleep(1500);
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
        assertThat(result.getCount()).isEqualTo(2); // Both collected since 1.5s < 5s
        result.close();
    }

    @Test
    public void testDispatchQueries_overallTimeout_cancelsRemainingQueries() throws Exception {
        PeopleDirectoryInfo dir1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
        PeopleDirectoryInfo dir2 = new PeopleDirectoryInfo(2L, "auth2", "pkg2");
        PeopleDirectoryInfo dir3 = new PeopleDirectoryInfo(3L, "auth3", "pkg3");

        List<QueryArgsUtil.DirectoryQueryTarget> targets = new ArrayList<>();
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir1, new Bundle()));
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir2, new Bundle()));
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir3, new Bundle()));

        List<PeopleModels.Person> p1 = new ArrayList<>();
        p1.add(new PeopleModels.Person("k1", null, "User1", 0, null, null, "pkg1", "auth1"));
        List<PeopleModels.Person> p2 = new ArrayList<>();
        p2.add(new PeopleModels.Person("k2", null, "User2", 0, null, null, "pkg2", "auth2"));
        List<PeopleModels.Person> p3 = new ArrayList<>();
        p3.add(new PeopleModels.Person("k3", null, "User3", 0, null, null, "pkg3", "auth3"));

        when(mMockQuerier.query(
                        any(PeopleDirectoryInfo.class),
                        any(Uri.class),
                        nullable(Bundle.class),
                        nullable(CancellationSignal.class)))
                .thenAnswer(
                        invocation -> {
                            PeopleDirectoryInfo dir = invocation.getArgument(0);
                            if ("pkg1".equals(dir.packageName)) {
                                Thread.sleep(800);
                                return new PeopleModels.PersonQueryResult(p1);
                            } else if ("pkg2".equals(dir.packageName)) {
                                Thread.sleep(800);
                                return new PeopleModels.PersonQueryResult(p2);
                            } else if ("pkg3".equals(dir.packageName)) {
                                // Exceeds overall timeout (5s)
                                Thread.sleep(6000);
                                return new PeopleModels.PersonQueryResult(p3);
                            }
                            return null;
                        });

        Cursor result =
                mDispatcher.dispatchQueries(
                        targets, Uri.parse("content://people/persons"), null, null);

        assertThat(result).isNotNull();
        assertThat(result.getCount()).isEqualTo(2); // Only D1 and D2 collected; D3 abandoned
        result.close();
    }

    @Test
    public void testDispatchQueries_queryFailure_ignoresFailedDirectory() throws Exception {
        PeopleDirectoryInfo dir1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
        PeopleDirectoryInfo dir2 = new PeopleDirectoryInfo(2L, "auth2", "pkg2");

        List<QueryArgsUtil.DirectoryQueryTarget> targets = new ArrayList<>();
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir1, new Bundle()));
        targets.add(new QueryArgsUtil.DirectoryQueryTarget(dir2, new Bundle()));

        List<PeopleModels.Person> p2 = new ArrayList<>();
        p2.add(new PeopleModels.Person("k2", null, "User2", 0, null, null, "pkg2", "auth2"));

        when(mMockQuerier.query(
                        any(PeopleDirectoryInfo.class),
                        any(Uri.class),
                        nullable(Bundle.class),
                        nullable(CancellationSignal.class)))
                .thenAnswer(
                        invocation -> {
                            PeopleDirectoryInfo dir = invocation.getArgument(0);
                            if ("pkg1".equals(dir.packageName)) {
                                throw new RuntimeException("Simulated failure");
                            } else if ("pkg2".equals(dir.packageName)) {
                                return new PeopleModels.PersonQueryResult(p2);
                            }
                            return null;
                        });

        Cursor result =
                mDispatcher.dispatchQueries(
                        targets, Uri.parse("content://people/persons"), null, null);

        assertThat(result).isNotNull();
        assertThat(result.getCount()).isEqualTo(1); // Only dir2 results
        result.close();
    }
}
