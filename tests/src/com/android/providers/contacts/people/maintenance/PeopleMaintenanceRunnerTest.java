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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.PeopleContract;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.people.PeopleProviderDefaults;
import com.android.providers.contacts.people.core.DirectoryQuery;
import com.android.providers.contacts.people.core.MergedDirectoryQueries;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.core.QueryParam;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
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
        when(mQuerier.resolveAuthority("pkg1")).thenReturn("auth1");
        when(mQuerier.resolveAuthority("pkg2")).thenReturn("auth2");
        DirectoryQuery q1 =
                DirectoryQuery.of(
                        "pkg1",
                        PeopleProviderUriType.PERSON,
                        List.of(QueryParam.of("lookup", "key1")));
        DirectoryQuery q2 =
                DirectoryQuery.of(
                        "pkg2",
                        PeopleProviderUriType.PERSON,
                        List.of(QueryParam.of("lookup", "key2")));
        MergedDirectoryQueries targets = mergedQueriesOf(q1, q2);
        when(mTargetCalculator.calculateMissingForAll(mCancellationSignal)).thenReturn(targets);

        mRunner.executeIdleMaintenance(mCancellationSignal);

        verify(mQuerier).queryForRefresh(eq(q1), eq(mCancellationSignal));
        verify(mQuerier).queryForRefresh(eq(q2), eq(mCancellationSignal));
        verify(mMockNotificationDependencyManager)
                .notifyDependents(eq(Uri.parse("content://auth1/persons")), eq(q1.queryParams()));
        verify(mMockNotificationDependencyManager)
                .notifyDependents(eq(Uri.parse("content://auth2/persons")), eq(q2.queryParams()));
    }

    @Test
    public void executePackageMaintenance_runsQueries() {
        String pkg = "com.example.app";
        when(mQuerier.resolveAuthority(pkg)).thenReturn("auth");
        DirectoryQuery query =
                DirectoryQuery.of(
                        pkg,
                        PeopleProviderUriType.PERSON,
                        List.of(QueryParam.of("lookup", "key1")));
        MergedDirectoryQueries targets = mergedQueriesOf(query);
        when(mTargetCalculator.calculateForDirectory(pkg, mCancellationSignal))
                .thenReturn(targets);

        mRunner.executePackageMaintenance(pkg, mCancellationSignal);

        verify(mQuerier).queryForRefresh(eq(query), eq(mCancellationSignal));
        verify(mMockNotificationDependencyManager)
                .notifyDependents(eq(Uri.parse("content://auth/persons")), eq(query.queryParams()));
    }

    @Test
    public void executeTargetedSync_respectsCancellation() {
        when(mQuerier.resolveAuthority("pkg1")).thenReturn("auth1");
        when(mQuerier.resolveAuthority("pkg2")).thenReturn("auth2");
        DirectoryQuery q1 =
                DirectoryQuery.of(
                        "pkg1",
                        PeopleProviderUriType.PERSON,
                        List.of(QueryParam.of("lookup", "key1")));
        DirectoryQuery q2 =
                DirectoryQuery.of(
                        "pkg2",
                        PeopleProviderUriType.PERSON,
                        List.of(QueryParam.of("lookup", "key2")));
        MergedDirectoryQueries targets = mergedQueriesOf(q1, q2);
        CancellationSignal signal = new CancellationSignal();
        doAnswer(
                        invocation -> {
                            signal.cancel();
                            return null;
                        })
                .when(mQuerier)
                .queryForRefresh(any(), eq(signal));

        mRunner.executeTargetedSync(targets, signal);

        verify(mQuerier, times(1)).queryForRefresh(any(), eq(signal));
    }

    @Test
    public void executeTargetedSync_groupQuery_syncsGroupAndGroupMembers() {
        String pkg = "com.example.app";
        when(mQuerier.resolveAuthority(pkg)).thenReturn("auth");
        DirectoryQuery groupQuery =
                DirectoryQuery.of(
                        pkg,
                        PeopleProviderUriType.GROUP,
                        List.of(
                                QueryParam.of(
                                        PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                        "group_key_1",
                                        "group_key_2")));
        MergedDirectoryQueries targets = mergedQueriesOf(groupQuery);

        mRunner.executeTargetedSync(targets, mCancellationSignal);

        // Verify group query was refreshed and dependents notified
        verify(mQuerier).queryForRefresh(eq(groupQuery), eq(mCancellationSignal));
        verify(mMockNotificationDependencyManager)
                .notifyDependents(
                        eq(Uri.parse("content://auth/groups")), eq(groupQuery.queryParams()));
        // Verify member query was constructed and refreshed, and dependents notified
        DirectoryQuery expectedMemberQuery =
                DirectoryQuery.of(
                        pkg,
                        PeopleProviderUriType.PERSON,
                        List.of(
                                QueryParam.of(
                                        PeopleContract.Persons.Query
                                                .SELECTION_TYPE_GROUP_LOOKUP_KEY,
                                        List.of("group_key_1", "group_key_2"))));
        verify(mQuerier).queryForRefresh(eq(expectedMemberQuery), eq(mCancellationSignal));
        verify(mMockNotificationDependencyManager)
                .notifyDependents(
                        eq(Uri.parse("content://auth/persons")),
                        eq(expectedMemberQuery.queryParams()));
    }

    @Test
    public void executeTargetedSync_groupQuery_cancellationBeforeMemberSync_skipsMemberSync() {
        String pkg = "com.example.app";
        when(mQuerier.resolveAuthority(pkg)).thenReturn("auth");
        DirectoryQuery groupQuery =
                DirectoryQuery.of(
                        pkg,
                        PeopleProviderUriType.GROUP,
                        List.of(
                                QueryParam.of(
                                        PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                        "group_key_1")));
        MergedDirectoryQueries targets = mergedQueriesOf(groupQuery);
        CancellationSignal signal = new CancellationSignal();
        doAnswer(
                        invocation -> {
                            signal.cancel();
                            return null;
                        })
                .when(mQuerier)
                .queryForRefresh(eq(groupQuery), eq(signal));

        mRunner.executeTargetedSync(targets, signal);

        verify(mQuerier, times(1)).queryForRefresh(eq(groupQuery), eq(signal));
        // Verify member query was NOT called because signal was canceled
        DirectoryQuery expectedMemberQuery =
                DirectoryQuery.of(
                        pkg,
                        PeopleProviderUriType.PERSON,
                        List.of(
                                QueryParam.of(
                                        PeopleContract.Persons.Query
                                                .SELECTION_TYPE_GROUP_LOOKUP_KEY,
                                        List.of("group_key_1"))));
        verify(mQuerier, times(0)).queryForRefresh(eq(expectedMemberQuery), any());
    }

    private static MergedDirectoryQueries mergedQueriesOf(DirectoryQuery... queries) {
        MergedDirectoryQueries merged = new MergedDirectoryQueries();
        for (DirectoryQuery query : queries) {
            merged.add(query);
        }
        return merged;
    }
}
