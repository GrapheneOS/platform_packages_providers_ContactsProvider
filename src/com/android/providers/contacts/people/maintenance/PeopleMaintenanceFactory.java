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

import android.Manifest;
import android.annotation.NonNull;
import android.content.Context;

import android.os.Handler;
import android.os.Looper;

import com.android.providers.contacts.people.core.PeopleCacheDao;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;
import com.android.providers.contacts.people.prefetch.CallLogsReader;
import com.android.providers.contacts.people.prefetch.ContactsReader;
import com.android.providers.contacts.util.ManageContactsPermissionHelper;

import java.util.concurrent.ExecutorService;

/** Factory to initialize the people maintenance package components. */
public final class PeopleMaintenanceFactory {

    private PeopleMaintenanceFactory() {}

    /** Creates and configures the people maintenance orchestration graph. */
    @NonNull
    public static PeopleMaintenanceOrchestrator create(
            @NonNull Context context,
            @NonNull PeopleDirectoryManager directoryManager,
            @NonNull SinglePeopleDirectoryQuerier singleDirectoryQuerier,
            @NonNull NotificationDependencyManager notificationDependencyManager,
            @NonNull CallLogsReader callLogsReader,
            @NonNull ContactsReader contactsReader,
            @NonNull PeopleCacheDao cacheDao,
            @NonNull ExecutorService directoryExecutor,
            long targetedSyncDebounceDelayMs,
            long refreshCooldownMs,
            long cacheTtlMs,
            int readerChunkSize,
            int maxBinderTransactionChunkSize) {

        PeopleMaintenanceTargetCalculator targetCalculator =
                new PeopleMaintenanceTargetCalculator(
                        callLogsReader,
                        contactsReader,
                        cacheDao,
                        directoryManager,
                        pkg ->
                                ManageContactsPermissionHelper
                                        .hasPackagePermissionWithManageContactsFallback(
                                                context, Manifest.permission.READ_CONTACTS, pkg),
                        readerChunkSize,
                        cacheTtlMs);
        PeopleMaintenancePolicy policy = new PeopleMaintenancePolicy(refreshCooldownMs);
        PeopleMaintenanceScheduler maintenanceScheduler =
                new PeopleMaintenanceScheduler(
                        context,
                        new Handler(Looper.getMainLooper()),
                        targetedSyncDebounceDelayMs,
                        maxBinderTransactionChunkSize);
        PeopleMaintenanceRunner runner =
                new PeopleMaintenanceRunner(
                        targetCalculator,
                        singleDirectoryQuerier,
                        notificationDependencyManager,
                        directoryManager,
                        maxBinderTransactionChunkSize);
        PeopleMaintenanceJobAdapter jobAdapter =
                new PeopleMaintenanceJobAdapter(runner, maintenanceScheduler);
        return new PeopleMaintenanceOrchestrator(
                policy,
                runner,
                maintenanceScheduler,
                targetCalculator,
                jobAdapter,
                directoryExecutor);
    }
}
