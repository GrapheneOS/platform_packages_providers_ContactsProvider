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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.job.JobParameters;
import android.os.CancellationSignal;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleMaintenanceJobServiceTest {

    @Mock private PeopleMaintenanceJobAdapter mMockJobAdapter;
    @Mock private JobParameters mJobParameters;

    private PeopleMaintenanceJobServiceDelegate mDelegate;
    private FakeExecutorService mExecutorService;

    @Before
    public void setUp() throws Exception {
        MockitoAnnotations.initMocks(this);
        mExecutorService = new FakeExecutorService();
        mDelegate =
                new PeopleMaintenanceJobServiceDelegate(
                        mExecutorService, mMockJobAdapter, (params, wantsReschedule) -> {});

        when(mJobParameters.getJobId()).thenReturn(123);
    }

    @Test
    public void onStartJob_runsAdapterJob() throws Exception {
        boolean result = mDelegate.onStartJob(mJobParameters);

        mExecutorService.runPending();

        assertThat(result).isTrue();
        verify(mMockJobAdapter).executeJob(eq(mJobParameters), any(CancellationSignal.class));
    }

    @Test
    public void onStartJob_nullAdapter_returnsFalse() throws Exception {
        mDelegate =
                new PeopleMaintenanceJobServiceDelegate(
                        mExecutorService, /* jobAdapter= */ null, (params, wantsReschedule) -> {});

        boolean result = mDelegate.onStartJob(mJobParameters);

        assertThat(result).isFalse();
        verify(mMockJobAdapter, never()).executeJob(any(), any());
    }

    @Test
    public void onStopJob_cancelsSignal() throws Exception {
        final CancellationSignal[] capturedSignal = new CancellationSignal[1];
        doAnswer(
                        invocation -> {
                            capturedSignal[0] = invocation.getArgument(1);
                            return null;
                        })
                .when(mMockJobAdapter)
                .executeJob(any(), any());
        mDelegate.onStartJob(mJobParameters);

        boolean result = mDelegate.onStopJob(mJobParameters);

        mExecutorService.runPending();
        assertThat(result).isTrue();
        assertThat(capturedSignal[0].isCanceled()).isTrue();
    }

    private static class FakeExecutorService extends AbstractExecutorService {
        private Runnable mPendingRunnable;

        @Override
        public void shutdown() {}

        @Override
        public java.util.List<Runnable> shutdownNow() {
            return null;
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return false;
        }

        @Override
        public void execute(Runnable command) {
            mPendingRunnable = command;
        }

        void runPending() {
            if (mPendingRunnable != null) {
                mPendingRunnable.run();
                mPendingRunnable = null;
            }
        }
    }
}
