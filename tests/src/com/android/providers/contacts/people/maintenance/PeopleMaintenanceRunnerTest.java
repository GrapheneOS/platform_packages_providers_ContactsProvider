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
package com.android.providers.contacts.people.maintenance;

import com.android.providers.contacts.people.core.MergedQueryTargets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.people.PeopleProviderDefaults;
import com.android.providers.contacts.people.core.QueryArgsUtil;
import com.android.providers.contacts.people.core.QueryParam;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleMaintenanceRunnerTest {

    @Mock private PeopleMaintenanceTargetCalculator mTargetCalculator;
    @Mock private SinglePeopleDirectoryQuerier mQuerier;
    @Mock private NotificationDependencyManager mMockNotificationDependencyManager;
    @Mock private PeopleDirectoryManager mDirectoryManager;

    private PeopleMaintenanceRunner mRunner;
    private CancellationSignal mCancellationSignal;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        mRunner =
                new PeopleMaintenanceRunner(
                        mTargetCalculator,
                        mQuerier,
                        mMockNotificationDependencyManager,
                        mDirectoryManager,
                        PeopleProviderDefaults.MAX_BINDER_TRANSACTION_CHUNK_SIZE);
        mCancellationSignal = new CancellationSignal();
    }

    @Test
    public void executeIdleMaintenance_runsQueries() {
        PeopleDirectoryInfo dir1 = stubDirectory(1L, "auth1", "pkg1");
        Uri uri1 = Uri.parse("content://auth1/people");
        List<QueryParam> params1 = List.of(new QueryParam("lookup", List.of("key1")));
        QueryTarget qt1 = new QueryTarget(uri1, params1);
        PeopleDirectoryInfo dir2 = stubDirectory(2L, "auth2", "pkg2");
        Uri uri2 = Uri.parse("content://auth2/people");
        List<QueryParam> params2 = List.of(new QueryParam("lookup", List.of("key2")));
        QueryTarget qt2 = new QueryTarget(uri2, params2);
        MergedQueryTargets targets = mergedQueryTargetsOf(qt1, qt2);
        when(mTargetCalculator.calculateMissingForAll(mCancellationSignal)).thenReturn(targets);

        mRunner.executeIdleMaintenance(mCancellationSignal);

        verify(mQuerier)
                .queryForRefresh(
                        eq(dir1),
                        eq(uri1),
                        argThat(b -> bundlesEqual(b, qt1.queryArgs())),
                        eq(mCancellationSignal));
        verify(mQuerier)
                .queryForRefresh(
                        eq(dir2),
                        eq(uri2),
                        argThat(b -> bundlesEqual(b, qt2.queryArgs())),
                        eq(mCancellationSignal));
    }

    @Test
    public void executePackageMaintenance_runsQueries() {
        String pkg = "com.example.app";
        PeopleDirectoryInfo dir = stubDirectory(1L, "auth", "pkg");
        Uri uri = Uri.parse("content://auth/people");
        List<QueryParam> params = List.of(new QueryParam("lookup", List.of("key1")));
        QueryTarget qt = new QueryTarget(uri, params);
        MergedQueryTargets targets = mergedQueryTargetsOf(qt);
        when(mTargetCalculator.calculateMissingForDirectory(pkg, mCancellationSignal))
                .thenReturn(targets);

        mRunner.executePackageMaintenance(pkg, mCancellationSignal);

        verify(mQuerier)
                .queryForRefresh(
                        eq(dir),
                        eq(uri),
                        argThat(b -> bundlesEqual(b, qt.queryArgs())),
                        eq(mCancellationSignal));
    }

    @Test
    public void executeTargetedSync_respectsCancellation() {
        stubDirectory(1L, "auth1", "pkg1");
        Uri uri1 = Uri.parse("content://auth1/people");
        List<QueryParam> params1 = List.of(new QueryParam("lookup", List.of("key1")));
        QueryTarget qt1 = new QueryTarget(uri1, params1);
        stubDirectory(2L, "auth2", "pkg2");
        Uri uri2 = Uri.parse("content://auth2/people");
        List<QueryParam> params2 = List.of(new QueryParam("lookup", List.of("key2")));
        QueryTarget qt2 = new QueryTarget(uri2, params2);
        MergedQueryTargets targets = mergedQueryTargetsOf(qt1, qt2);
        CancellationSignal signal = new CancellationSignal();
        doAnswer(
                        invocation -> {
                            signal.cancel();
                            return null;
                        })
                .when(mQuerier)
                .queryForRefresh(any(), any(), any(), eq(signal));

        mRunner.executeTargetedSync(targets, signal);

        verify(mQuerier, times(1)).queryForRefresh(any(), any(), any(), eq(signal));
    }

    private static boolean bundlesEqual(Bundle b1, Bundle b2) {
        if (b1 == b2) return true;
        if (b1 == null || b2 == null) return false;
        return QueryArgsUtil.unpackQueries(b1).equals(QueryArgsUtil.unpackQueries(b2));
    }

    private PeopleDirectoryInfo stubDirectory(long id, String auth, String pkg) {
        PeopleDirectoryInfo dir = new PeopleDirectoryInfo(id, auth, pkg);
        when(mDirectoryManager.getDirectoryInfoByAuthority(auth)).thenReturn(dir);
        return dir;
    }

    private static MergedQueryTargets mergedQueryTargetsOf(QueryTarget... targets) {
        MergedQueryTargets merged = new MergedQueryTargets();
        for (QueryTarget target : targets) {
            merged.add(target);
        }
        return merged;
    }
}
