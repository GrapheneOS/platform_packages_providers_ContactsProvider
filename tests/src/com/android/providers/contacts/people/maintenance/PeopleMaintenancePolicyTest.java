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

import android.os.SystemClock;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.people.PeopleProviderDefaults;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.Map;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleMaintenancePolicyTest {

    private PeopleMaintenancePolicy mPolicy;

    @Before
    public void setUp() {
        mPolicy = new PeopleMaintenancePolicy(PeopleProviderDefaults.REFRESH_COOLDOWN_MS);
    }

    @Test
    public void evaluateTargetedSync_immediate() {
        assertThat(mPolicy.evaluateTargetedSync(1, true, false))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.IMMEDIATE);
    }

    @Test
    public void evaluateTargetedSync_immediate_multipleTargets() {
        assertThat(mPolicy.evaluateTargetedSync(2, true, false))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_IDLE_CHARGING);
    }

    @Test
    public void evaluateTargetedSync_voipRequest() {
        assertThat(mPolicy.evaluateTargetedSync(1, false, true))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_UNCONSTRAINED);
        assertThat(mPolicy.evaluateTargetedSync(5, false, true))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_UNCONSTRAINED);
        assertThat(mPolicy.evaluateTargetedSync(1, true, true))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.IMMEDIATE);
    }

    @Test
    public void evaluateTargetedSync_default() {
        assertThat(mPolicy.evaluateTargetedSync(5, false, false))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_IDLE_CHARGING);
    }

    @Test
    public void evaluatePackageSync_nonVoip() {
        assertThat(mPolicy.evaluatePackageSync("pkg", false))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_IDLE_CHARGING);
    }

    @Test
    public void evaluatePackageSync_voip_firstTime() {
        assertThat(mPolicy.evaluatePackageSync("pkg", true))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_UNCONSTRAINED);
    }

    @Test
    public void evaluatePackageSync_voip_cooldown() {
        assertThat(mPolicy.evaluatePackageSync("pkg", true))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_UNCONSTRAINED);
        assertThat(mPolicy.evaluatePackageSync("pkg", true))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.DROP);
    }

    @Test
    public void evaluatePackageSync_voip_afterCooldown() throws Exception {
        String pkg = "pkg";
        mPolicy.evaluatePackageSync(pkg, true);

        Map<String, Long> tracker = getRefreshTracker();
        long staleTime = SystemClock.elapsedRealtime()
                - PeopleProviderDefaults.REFRESH_COOLDOWN_MS - 1000;
        tracker.put(pkg, staleTime);

        assertThat(mPolicy.evaluatePackageSync(pkg, true))
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_UNCONSTRAINED);
    }

    @Test
    public void evaluateGlobalSync() {
        assertThat(mPolicy.evaluateGlobalSync())
                .isEqualTo(PeopleMaintenancePolicy.ExecutionRoute.SCHEDULE_IDLE_CHARGING);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Long> getRefreshTracker() throws Exception {
        Field field = PeopleMaintenancePolicy.class.getDeclaredField("mRefreshTracker");
        field.setAccessible(true);
        return (Map<String, Long>) field.get(mPolicy);
    }
}
