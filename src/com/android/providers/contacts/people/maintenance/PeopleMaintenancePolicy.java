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

import android.annotation.NonNull;
import android.net.Uri;
import android.os.SystemClock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Evaluates maintenance sync requests against rate-limiting and performance policies to determine
 * the appropriate execution route (immediate, scheduled, or dropped).
 */
public class PeopleMaintenancePolicy {

    private final long mRefreshCooldownMs;
    private final Map<String, Long> mRefreshTracker = new ConcurrentHashMap<>();

    public PeopleMaintenancePolicy(long refreshCooldownMs) {
        mRefreshCooldownMs = refreshCooldownMs;
    }

    /** Execution routes for maintenance tasks. */
    public enum ExecutionRoute {
        IMMEDIATE,
        SCHEDULE_UNCONSTRAINED,
        SCHEDULE_IDLE_CHARGING,
        DROP
    }

    /** Evaluates the execution route for a targeted sync based on the target count and triggers. */
    public ExecutionRoute evaluateTargetedSync(
            int targetCount, boolean isTriggeredByNewCallLog, boolean isTriggeredByVoipAppRequest) {
        if (targetCount == 1 && isTriggeredByNewCallLog) {
            return ExecutionRoute.IMMEDIATE;
        } else if (isTriggeredByVoipAppRequest) {
            return ExecutionRoute.SCHEDULE_UNCONSTRAINED;
        } else {
            return ExecutionRoute.SCHEDULE_IDLE_CHARGING;
        }
    }

    /** Evaluates the execution route for a package sync, applying rate-limiting cooldowns. */
    public ExecutionRoute evaluatePackageSync(
            @NonNull String packageName, boolean isTriggeredByVoipAppRequest) {
        if (isTriggeredByVoipAppRequest) {
            long now = SystemClock.elapsedRealtime();
            // AtomicBoolean is used to be mutable in lambda (Java restricts local variables from
            // being modified in lambda)
            AtomicBoolean dropped = new AtomicBoolean(false);
            mRefreshTracker.compute(
                    packageName,
                    (key, val) -> {
                        if (val != null
                                && (now - val) < mRefreshCooldownMs) {
                            dropped.set(true);
                            return val;
                        }
                        return now;
                    });
            if (dropped.get()) {
                return ExecutionRoute.DROP;
            }
            return ExecutionRoute.SCHEDULE_UNCONSTRAINED;
        } else {
            return ExecutionRoute.SCHEDULE_IDLE_CHARGING;
        }
    }

    /** Evaluates the execution route for a global sync. */
    public ExecutionRoute evaluateGlobalSync() {
        return ExecutionRoute.SCHEDULE_IDLE_CHARGING;
    }
}
