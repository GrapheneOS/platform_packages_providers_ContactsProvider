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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.people.PeopleProviderDefaults;
import com.android.providers.contacts.people.core.MergedDirectoryQueries;
import com.android.providers.contacts.people.core.PeopleProviderUriType;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;
import java.util.concurrent.ExecutorService;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleMaintenanceOrchestratorTest {

    private PeopleMaintenancePolicy mPolicy;
    @Mock private PeopleMaintenanceRunner mRunner;
    @Mock private PeopleMaintenanceScheduler mScheduler;
    @Mock private PeopleMaintenanceTargetCalculator mTargetCalculator;
    @Mock private PeopleMaintenanceJobAdapter mJobAdapter;
    @Mock private ExecutorService mDirectoryExecutor;

    private PeopleMaintenanceOrchestrator mOrchestrator;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        mPolicy = new PeopleMaintenancePolicy(PeopleProviderDefaults.REFRESH_COOLDOWN_MS);
        mOrchestrator =
                new PeopleMaintenanceOrchestrator(
                        mPolicy,
                        mRunner,
                        mScheduler,
                        mTargetCalculator,
                        mJobAdapter,
                        mDirectoryExecutor);

        doAnswer(
                        invocation -> {
                            Runnable runnable = invocation.getArgument(0);
                            runnable.run();
                            return null;
                        })
                .when(mDirectoryExecutor)
                .execute(any());
    }

    @Test
    public void requestGlobalSync_scheduled() {
        mOrchestrator.requestGlobalSync();

        verify(mScheduler).scheduleIdle();
    }

    @Test
    public void requestPackageSync_scheduled() {
        String pkg = "com.example.app";

        boolean result = mOrchestrator.requestPackageSync(pkg, true);

        assertThat(result).isTrue();
        verify(mScheduler).enqueuePackageRefresh(pkg);
    }

    @Test
    public void requestPackageSync_ignored() {
        String pkg = "com.example.app";
        mOrchestrator.requestPackageSync(pkg, true);

        boolean result = mOrchestrator.requestPackageSync(pkg, true);

        assertThat(result).isFalse();
        verify(mScheduler, times(1)).enqueuePackageRefresh(pkg);
    }

    @Test
    public void requestTargetedSync_immediate() {
        MergedDirectoryQueries targets = createMergedDirectoryQueries(1);

        mOrchestrator.requestTargetedSync(targets, true, false);

        verify(mDirectoryExecutor).execute(any());
        verify(mRunner).executeTargetedSync(targets, null);
    }

    @Test
    public void requestTargetedSync_scheduleUnconstrained() {
        MergedDirectoryQueries targets = createMergedDirectoryQueries(5);

        mOrchestrator.requestTargetedSync(targets, false, true);

        verify(mScheduler).enqueueTargetRefresh(targets, false);
        verify(mRunner, never()).executeTargetedSync(any(), any());
    }

    @Test
    public void requestTargetedSync_scheduleIdleCharging() {
        MergedDirectoryQueries targets = createMergedDirectoryQueries(5);

        mOrchestrator.requestTargetedSync(targets, false, false);

        verify(mScheduler).enqueueTargetRefresh(targets, true);
        verify(mRunner, never()).executeTargetedSync(any(), any());
    }

    private MergedDirectoryQueries createMergedDirectoryQueries(int size) {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        for (int i = 0; i < size; i++) {
            targets.add("pkg" + i, PeopleProviderUriType.PERSON, "phone", List.of("1"));
        }
        return targets;
    }
}
