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

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.app.job.JobWorkItem;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.Log;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.people.PeopleProviderDefaults;
import com.android.providers.contacts.people.core.MergedQueryTargets;
import com.android.providers.contacts.people.core.QueryParam;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleMaintenanceSchedulerTest {

    @Mock private Context mMockContext;
    @Mock private Context mMockAppContext;
    @Mock private JobScheduler mMockJobSchedulerService;
    @Mock private PeopleDirectoryManager mMockDirectoryManager;

    private PeopleMaintenanceScheduler mScheduler;
    private PeopleJobScheduler mJobScheduler;
    private TestHandler mTestHandler;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        when(mMockContext.getApplicationContext()).thenReturn(mMockAppContext);
        when(mMockAppContext.getSystemServiceName(JobScheduler.class))
                .thenReturn(Context.JOB_SCHEDULER_SERVICE);
        when(mMockAppContext.getSystemService(Context.JOB_SCHEDULER_SERVICE))
                .thenReturn(mMockJobSchedulerService);
        when(mMockContext.getSystemServiceName(JobScheduler.class))
                .thenReturn(Context.JOB_SCHEDULER_SERVICE);
        when(mMockContext.getSystemService(Context.JOB_SCHEDULER_SERVICE))
                .thenReturn(mMockJobSchedulerService);
        when(mMockJobSchedulerService.enqueue(any(), any()))
                .thenReturn(JobScheduler.RESULT_SUCCESS);
        when(mMockJobSchedulerService.schedule(any())).thenReturn(JobScheduler.RESULT_SUCCESS);

        mTestHandler = new TestHandler();
        mScheduler =
                new PeopleMaintenanceScheduler(
                        mMockContext,
                        mTestHandler,
                        PeopleProviderDefaults.TARGETED_SYNC_DEBOUNCE_DELAY_MS,
                        PeopleProviderDefaults.MAX_BINDER_TRANSACTION_CHUNK_SIZE);
    }

    private List<QueryParam> createQueryParams(String type, String... values) {
        QueryParam param = new QueryParam(type, Arrays.asList(values));
        return List.of(param);
    }

    @Test
    public void scheduleIdle_callsScheduler() {
        when(mMockJobSchedulerService.getPendingJob(PeopleJobScheduler.IDLE_JOB_ID))
                .thenReturn(null);

        mScheduler.scheduleIdle();

        ArgumentCaptor<JobInfo> captor = ArgumentCaptor.forClass(JobInfo.class);
        verify(mMockJobSchedulerService).schedule(captor.capture());
        JobInfo jobInfo = captor.getValue();
        assertThat(jobInfo.getId()).isEqualTo(PeopleJobScheduler.IDLE_JOB_ID);
        assertThat(jobInfo.isRequireDeviceIdle()).isTrue();
    }

    @Test
    public void scheduleIdle_alreadyPending_ignored() {
        JobInfo mockJob = mock(JobInfo.class);
        when(mMockJobSchedulerService.getPendingJob(PeopleJobScheduler.IDLE_JOB_ID))
                .thenReturn(mockJob);

        mScheduler.scheduleIdle();

        verify(mMockJobSchedulerService, never()).schedule(any());
    }

    @Test
    public void cancelPackageRefreshes_callsScheduler() {
        mScheduler.cancelPackageRefreshes();

        verify(mMockJobSchedulerService).cancel(PeopleJobScheduler.PACKAGE_UNCONSTRAINED_JOB_ID);
    }

    @Test
    public void cancelPackageRefreshes_clearsEnqueuedPackages() {
        mScheduler.enqueuePackageRefresh("pkg");
        verify(mMockJobSchedulerService, times(1)).enqueue(any(), any());
        mScheduler.enqueuePackageRefresh("pkg");
        verify(mMockJobSchedulerService, times(1)).enqueue(any(), any());

        mScheduler.cancelPackageRefreshes();

        verify(mMockJobSchedulerService).cancel(PeopleJobScheduler.PACKAGE_UNCONSTRAINED_JOB_ID);
        mScheduler.enqueuePackageRefresh("pkg");
        verify(mMockJobSchedulerService, times(2)).enqueue(any(), any());
    }

    @Test
    public void enqueuePackageRefresh_callsScheduler() {
        mScheduler.enqueuePackageRefresh("pkg");

        ArgumentCaptor<JobInfo> jobCaptor = ArgumentCaptor.forClass(JobInfo.class);
        ArgumentCaptor<JobWorkItem> workCaptor = ArgumentCaptor.forClass(JobWorkItem.class);
        verify(mMockJobSchedulerService).enqueue(jobCaptor.capture(), workCaptor.capture());
        assertThat(jobCaptor.getValue().getId())
                .isEqualTo(PeopleJobScheduler.PACKAGE_UNCONSTRAINED_JOB_ID);
        JobWorkItem work = workCaptor.getValue();
        assertThat(MaintenanceWork.getPackage(work)).isEqualTo("pkg");
    }

    @Test
    public void enqueuePackageRefresh_duplicate_ignored() {
        mScheduler.enqueuePackageRefresh("pkg");
        mScheduler.enqueuePackageRefresh("pkg");

        verify(mMockJobSchedulerService, times(1)).enqueue(any(), any());
    }

    @Test
    public void enqueueTargetRefresh_enqueued() {
        stubDirectory(1L, "auth", "pkg");
        List<QueryParam> params = createQueryParams("lookup", "key1");
        QueryTarget qt = new QueryTarget(Uri.parse("content://auth/people"), params);
        MergedQueryTargets targets = mergedQueryTargetsOf(qt);

        mScheduler.enqueueTargetRefresh(targets, false);
        mTestHandler.flush();

        ArgumentCaptor<JobInfo> jobCaptor = ArgumentCaptor.forClass(JobInfo.class);
        ArgumentCaptor<JobWorkItem> workCaptor = ArgumentCaptor.forClass(JobWorkItem.class);
        verify(mMockJobSchedulerService).enqueue(jobCaptor.capture(), workCaptor.capture());
        assertThat(jobCaptor.getValue().getId())
                .isEqualTo(PeopleJobScheduler.TARGET_UNCONSTRAINED_JOB_ID);
        JobWorkItem work = workCaptor.getValue();
        QueryTarget target = MaintenanceWork.getTarget(work);
        assertThat(target).isNotNull();
        assertThat(target.uri()).isEqualTo(qt.uri());
    }

    @Test
    public void enqueueTargetRefresh_multiple_merged() {
        stubDirectory(1L, "auth1", "pkg1");
        List<QueryParam> params1 = createQueryParams("lookup", "key1");
        QueryTarget qt1 = new QueryTarget(Uri.parse("content://auth1/people"), params1);
        MergedQueryTargets targets1 = mergedQueryTargetsOf(qt1);

        stubDirectory(2L, "auth2", "pkg2");
        List<QueryParam> params2 = createQueryParams("lookup", "key2");
        QueryTarget qt2 = new QueryTarget(Uri.parse("content://auth2/people"), params2);
        MergedQueryTargets targets2 = mergedQueryTargetsOf(qt2);

        mScheduler.enqueueTargetRefresh(targets1, false);
        mScheduler.enqueueTargetRefresh(targets2, false);
        mTestHandler.flush();

        ArgumentCaptor<JobInfo> jobCaptor = ArgumentCaptor.forClass(JobInfo.class);
        ArgumentCaptor<JobWorkItem> workCaptor = ArgumentCaptor.forClass(JobWorkItem.class);
        verify(mMockJobSchedulerService, times(2))
                .enqueue(jobCaptor.capture(), workCaptor.capture());
        List<JobInfo> jobs = jobCaptor.getAllValues();
        List<JobWorkItem> works = workCaptor.getAllValues();
        assertThat(jobs.stream().map(JobInfo::getId).collect(Collectors.toList()))
                .containsExactly(
                        PeopleJobScheduler.TARGET_UNCONSTRAINED_JOB_ID,
                        PeopleJobScheduler.TARGET_UNCONSTRAINED_JOB_ID);
        assertThat(
                        works.stream()
                                .map(work -> MaintenanceWork.getTarget(work).uri().getAuthority())
                                .collect(Collectors.toList()))
                .containsExactly("auth1", "auth2");
    }

    @Test
    public void enqueueTargetRefresh_idleCharging() {
        stubDirectory(1L, "auth", "pkg");
        List<QueryParam> params = createQueryParams("lookup", "key1");
        QueryTarget qt = new QueryTarget(Uri.parse("content://auth/people"), params);
        MergedQueryTargets targets = mergedQueryTargetsOf(qt);

        mScheduler.enqueueTargetRefresh(targets, true);
        mTestHandler.flush();

        ArgumentCaptor<JobInfo> jobCaptor = ArgumentCaptor.forClass(JobInfo.class);
        verify(mMockJobSchedulerService).enqueue(jobCaptor.capture(), any());
        JobInfo jobInfo = jobCaptor.getValue();
        assertThat(jobInfo.getId()).isEqualTo(PeopleJobScheduler.TARGET_IDLE_CHARGING_JOB_ID);
        assertThat(jobInfo.isRequireDeviceIdle()).isTrue();
        assertThat(jobInfo.isRequireCharging()).isTrue();
    }

    private PeopleDirectoryInfo stubDirectory(long id, String auth, String pkg) {
        PeopleDirectoryInfo dir = new PeopleDirectoryInfo(id, auth, pkg);
        when(mMockDirectoryManager.getDirectoryInfoByAuthority(auth)).thenReturn(dir);
        return dir;
    }

    private static MergedQueryTargets mergedQueryTargetsOf(QueryTarget... targets) {
        MergedQueryTargets merged = new MergedQueryTargets();
        for (QueryTarget target : targets) {
            merged.add(target);
        }
        return merged;
    }

    private static class TestHandler extends Handler {
        private static final String TAG = "TestHandler";
        private final List<Runnable> mRunnables = new ArrayList<>();

        public TestHandler() {
            super(Looper.getMainLooper());
        }

        @Override
        public boolean sendMessageAtTime(Message msg, long uptimeMillis) {
            Runnable r = msg.getCallback();
            Log.d(TAG, "sendMessageAtTime: msg=" + msg + ", callback=" + r);
            if (r != null) {
                mRunnables.add(r);
                Log.d(TAG, "Added runnable. Current size: " + mRunnables.size());
            } else {
                Log.w(TAG, "Message callback is null!");
            }
            return true;
        }

        public void flush() {
            Log.d(TAG, "flush: size=" + mRunnables.size());
            for (Runnable r : mRunnables) {
                Log.d(TAG, "Running runnable: " + r);
                r.run();
            }
            mRunnables.clear();
        }
    }
}
