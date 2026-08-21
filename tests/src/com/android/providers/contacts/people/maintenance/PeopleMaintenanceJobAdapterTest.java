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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.job.JobParameters;
import android.app.job.JobWorkItem;
import android.os.CancellationSignal;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import android.provider.PeopleContract;

import com.android.providers.contacts.people.core.DirectoryQuery;
import com.android.providers.contacts.people.core.MergedDirectoryQueries;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.core.QueryParam;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.stubbing.OngoingStubbing;

import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleMaintenanceJobAdapterTest {

    @Mock private PeopleMaintenanceRunner mRunner;
    @Mock private PeopleMaintenanceScheduler mScheduler;
    @Mock private JobParameters mJobParameters;
    private CancellationSignal mCancellationSignal;

    private PeopleMaintenanceJobAdapter mAdapter;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        mCancellationSignal = new CancellationSignal();
        mAdapter = new PeopleMaintenanceJobAdapter(mRunner, mScheduler);
    }

    @Test
    public void executeJob_idleJob_runsIdleMaintenance() {
        when(mJobParameters.getJobId()).thenReturn(PeopleJobScheduler.IDLE_JOB_ID);

        mAdapter.executeJob(mJobParameters, mCancellationSignal);

        verify(mScheduler).notifyWorkStarted(PeopleJobScheduler.IDLE_JOB_ID, null, null);
        verify(mScheduler).cancelPackageRefreshes();
        verify(mRunner).executeIdleMaintenance(mCancellationSignal);
        verify(mScheduler).notifyWorkFinished(PeopleJobScheduler.IDLE_JOB_ID, null, null);
    }

    @Test
    public void executeJob_packageUnconstrainedJob_runsPackageMaintenance() {
        int jobId = PeopleJobScheduler.PACKAGE_UNCONSTRAINED_JOB_ID;
        JobWorkItem workItem = MaintenanceWork.packageWork("com.example.app");
        stubJobWithWork(jobId, workItem);

        mAdapter.executeJob(mJobParameters, mCancellationSignal);

        verify(mScheduler).notifyWorkStarted(jobId, "com.example.app", null);
        verify(mRunner).executePackageMaintenance(eq("com.example.app"), eq(mCancellationSignal));
        verify(mJobParameters).completeWork(workItem);
        verify(mScheduler).notifyWorkFinished(jobId, "com.example.app", null);
    }

    @Test
    public void executeJob_packageUnconstrainedJob_crashed_completesAndNotifies() {
        int jobId = PeopleJobScheduler.PACKAGE_UNCONSTRAINED_JOB_ID;
        JobWorkItem workItem = MaintenanceWork.packageWork("com.example.app");
        stubJobWithWork(jobId, workItem);
        doThrow(new RuntimeException("Test crash"))
                .when(mRunner)
                .executePackageMaintenance(any(), any());

        mAdapter.executeJob(mJobParameters, mCancellationSignal);

        verify(mScheduler).notifyWorkStarted(jobId, "com.example.app", null);
        verify(mRunner).executePackageMaintenance(eq("com.example.app"), eq(mCancellationSignal));
        verify(mJobParameters).completeWork(workItem);
        verify(mScheduler).notifyWorkFinished(jobId, "com.example.app", null);
    }

    @Test
    public void executeJob_packageUnconstrainedJob_emptyQueue_noMaintenance() {
        stubJobWithWork(PeopleJobScheduler.PACKAGE_UNCONSTRAINED_JOB_ID);

        mAdapter.executeJob(mJobParameters, mCancellationSignal);

        verify(mScheduler, never()).notifyWorkStarted(anyInt(), any(), any());
        verify(mRunner, never()).executePackageMaintenance(any(), any());
        verify(mScheduler, never()).notifyWorkFinished(anyInt(), any(), any());
    }

    @Test
    public void executeJob_packageUnconstrainedJob_multiplePackages_runsAll() {
        int jobId = PeopleJobScheduler.PACKAGE_UNCONSTRAINED_JOB_ID;
        JobWorkItem item1 = MaintenanceWork.packageWork("com.example.app1");
        JobWorkItem item2 = MaintenanceWork.packageWork("com.example.app2");
        stubJobWithWork(jobId, item1, item2);

        mAdapter.executeJob(mJobParameters, mCancellationSignal);

        verify(mScheduler).notifyWorkStarted(jobId, "com.example.app1", null);
        verify(mRunner).executePackageMaintenance(eq("com.example.app1"), eq(mCancellationSignal));
        verify(mJobParameters).completeWork(item1);
        verify(mScheduler).notifyWorkFinished(jobId, "com.example.app1", null);
        verify(mScheduler).notifyWorkStarted(jobId, "com.example.app2", null);
        verify(mRunner).executePackageMaintenance(eq("com.example.app2"), eq(mCancellationSignal));
        verify(mJobParameters).completeWork(item2);
        verify(mScheduler).notifyWorkFinished(jobId, "com.example.app2", null);
    }

    @Test
    public void executeJob_packageUnconstrainedJob_canceled_skipsRemainingWork() {
        int jobId = PeopleJobScheduler.PACKAGE_UNCONSTRAINED_JOB_ID;
        JobWorkItem item1 = MaintenanceWork.packageWork("com.example.app1");
        JobWorkItem item2 = MaintenanceWork.packageWork("com.example.app2");
        stubJobWithWork(jobId, item1, item2);
        doAnswer(
                        invocation -> {
                            mCancellationSignal.cancel();
                            return null;
                        })
                .when(mRunner)
                .executePackageMaintenance(eq("com.example.app1"), any(CancellationSignal.class));

        mAdapter.executeJob(mJobParameters, mCancellationSignal);

        verify(mRunner).executePackageMaintenance(eq("com.example.app1"), eq(mCancellationSignal));
        verify(mRunner, never()).executePackageMaintenance(eq("com.example.app2"), any());
        verify(mJobParameters, never()).completeWork(any());
    }

    @Test
    public void executeJob_targetedSyncJob_unconstrained_runsTargetedSync() {
        int jobId = PeopleJobScheduler.TARGET_UNCONSTRAINED_JOB_ID;
        DirectoryQuery query =
                DirectoryQuery.of(
                        "com.example.app",
                        PeopleProviderUriType.PERSON,
                        List.of(
                                QueryParam.of(
                                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                                        "key")));
        JobWorkItem workItem = MaintenanceWork.queryWork(query);
        stubJobWithWork(jobId, workItem);

        mAdapter.executeJob(mJobParameters, mCancellationSignal);

        verify(mScheduler)
                .notifyWorkStarted(eq(jobId), eq(null), any(MergedDirectoryQueries.class));
        verify(mRunner)
                .executeTargetedSync(any(MergedDirectoryQueries.class), eq(mCancellationSignal));
        verify(mJobParameters).completeWork(workItem);
        verify(mScheduler)
                .notifyWorkFinished(eq(jobId), eq(null), any(MergedDirectoryQueries.class));
    }

    @Test
    public void executeJob_targetedSyncJob_idleCharging_runsTargetedSync() {
        int jobId = PeopleJobScheduler.TARGET_IDLE_CHARGING_JOB_ID;
        DirectoryQuery query =
                DirectoryQuery.of(
                        "com.example.app",
                        PeopleProviderUriType.PERSON,
                        List.of(
                                QueryParam.of(
                                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                                        "key")));
        JobWorkItem workItem = MaintenanceWork.queryWork(query);
        stubJobWithWork(jobId, workItem);

        mAdapter.executeJob(mJobParameters, mCancellationSignal);

        verify(mScheduler)
                .notifyWorkStarted(eq(jobId), eq(null), any(MergedDirectoryQueries.class));
        verify(mRunner)
                .executeTargetedSync(any(MergedDirectoryQueries.class), eq(mCancellationSignal));
        verify(mJobParameters).completeWork(workItem);
        verify(mScheduler)
                .notifyWorkFinished(eq(jobId), eq(null), any(MergedDirectoryQueries.class));
    }

    @Test
    public void executeJob_targetedSyncJob_emptyQueue_noMaintenance() {
        stubJobWithWork(PeopleJobScheduler.TARGET_UNCONSTRAINED_JOB_ID);

        mAdapter.executeJob(mJobParameters, mCancellationSignal);

        verify(mScheduler, never()).notifyWorkStarted(anyInt(), any(), any());
        verify(mRunner, never()).executeTargetedSync(any(), any());
        verify(mScheduler, never()).notifyWorkFinished(anyInt(), any(), any());
    }

    private void stubJobWithWork(int jobId, JobWorkItem... workItems) {
        when(mJobParameters.getJobId()).thenReturn(jobId);
        OngoingStubbing<JobWorkItem> stubbing = when(mJobParameters.dequeueWork());
        for (JobWorkItem item : workItems) {
            stubbing = stubbing.thenReturn(item);
        }
        stubbing.thenReturn(null);
    }
}
