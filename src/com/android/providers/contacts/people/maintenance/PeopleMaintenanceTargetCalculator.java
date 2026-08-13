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
import android.annotation.Nullable;
import android.os.CancellationSignal;
import android.provider.PeopleContract;

import com.android.providers.contacts.people.core.MergedQueryTargets;
import com.android.providers.contacts.people.core.PeopleCacheDao;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.prefetch.CallLogsReader;
import com.android.providers.contacts.people.prefetch.ContactsReader;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Calculates the exact missing or expired targets for prefetching, analyzing Call Logs and Contacts
 * against the local SQLite cache TTLs.
 */
@NeededForTesting
public class PeopleMaintenanceTargetCalculator {
    private static final String TAG = "PeopleMaintenanceTarget";

    private final CallLogsReader mCallLogReader;
    private final ContactsReader mContactsReader;
    private final PeopleCacheDao mCacheDao;
    private final PeopleDirectoryManager mDirectoryManager;
    private final int mChunkSize;
    private final long mCacheTtlMs;

    /** Package-private constructor. Instantiated by {@link PeopleMaintenanceFactory}. */
    PeopleMaintenanceTargetCalculator(
            @NonNull CallLogsReader callLogReader,
            @NonNull ContactsReader contactsReader,
            @NonNull PeopleCacheDao cacheDao,
            @NonNull PeopleDirectoryManager directoryManager,
            int chunkSize,
            long cacheTtlMs) {
        mCallLogReader = callLogReader;
        mContactsReader = contactsReader;
        mCacheDao = cacheDao;
        mDirectoryManager = directoryManager;
        mChunkSize = chunkSize;
        mCacheTtlMs = cacheTtlMs;
    }

    /** Calculates missing query targets across all registered directories. */
    public MergedQueryTargets calculateMissingForAll(@Nullable CancellationSignal signal) {
        return internalCalculate(signal, /* singlePackageName= */ null);
    }

    /** Calculates missing query targets for a specific directory package. */
    public MergedQueryTargets calculateMissingForDirectory(
            String packageName, @Nullable CancellationSignal signal) {
        PeopleDirectoryInfo dir = mDirectoryManager.getDirectoryInfoByPackageName(packageName);
        if (dir == null) return new MergedQueryTargets();
        return internalCalculate(signal, packageName);
    }

    /** Calculates missing query targets for recent VoIP call log items. */
    public MergedQueryTargets calculateMissingForRecentItems(@Nullable CancellationSignal signal) {
        // Since caller only cares the most recent VoIP call, checking the most recent 5 to
        // sufficiently cover that.
        List<CallLogsReader.LookupItem> items =
                mCallLogReader.readRecentVoipItems(/* limit= */ 5);
        if (items == null || items.isEmpty()) return new MergedQueryTargets();
        return processCallLogItems(mDirectoryManager::getDirectoryInfoByPackageName, items);
    }

    private MergedQueryTargets internalCalculate(
            @Nullable CancellationSignal signal, @Nullable String singlePackageName) {
        MergedQueryTargets mergedTargets = new MergedQueryTargets();
        PeopleDirectoryInfo singleDir =
                singlePackageName != null
                        ? mDirectoryManager.getDirectoryInfoByPackageName(singlePackageName)
                        : null;

        mCallLogReader.readLookupKeys(
                mChunkSize,
                chunk -> {
                    if (signal != null) signal.throwIfCanceled();
                    mergedTargets.addAll(
                            processCallLogItems(
                                    pkg ->
                                            (singlePackageName == null
                                                            || singlePackageName.equals(pkg))
                                                    ? mDirectoryManager
                                                            .getDirectoryInfoByPackageName(pkg)
                                                    : null,
                                    chunk));
                });
        mContactsReader.readPhones(
                mChunkSize,
                chunk -> {
                    if (signal != null) signal.throwIfCanceled();
                    if (singleDir != null) {
                        addUncoveredPersonQueryValues(
                                mergedTargets,
                                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                                chunk,
                                singleDir);
                    } else if (singlePackageName == null) {
                        addUncoveredPersonQueryValues(
                                mergedTargets,
                                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                                chunk);
                    }
                });
        mContactsReader.readEmails(
                mChunkSize,
                chunk -> {
                    if (signal != null) signal.throwIfCanceled();
                    if (singleDir != null) {
                        addUncoveredPersonQueryValues(
                                mergedTargets,
                                PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL,
                                chunk,
                                singleDir);
                    } else if (singlePackageName == null) {
                        addUncoveredPersonQueryValues(
                                mergedTargets,
                                PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL,
                                chunk);
                    }
                });

        if (signal != null) signal.throwIfCanceled();
        return mergedTargets;
    }

    private @NonNull MergedQueryTargets processCallLogItems(
            @NonNull Function<String, PeopleDirectoryInfo> getDirectoryInfo,
            List<CallLogsReader.LookupItem> items) {
        MergedQueryTargets targets = new MergedQueryTargets();
        if (items.isEmpty()) return targets;

        Map<String, Map<CallLogsReader.LookupType, List<String>>> groupedItems =
                items.stream()
                        .collect(
                                Collectors.groupingBy(
                                        CallLogsReader.LookupItem::packageName,
                                        Collectors.groupingBy(
                                                CallLogsReader.LookupItem::type,
                                                Collectors.mapping(
                                                        CallLogsReader.LookupItem::lookupKey,
                                                        Collectors.toList()))));

        groupedItems.forEach(
                (pkg, lookupKeyByLookupType) -> {
                    PeopleDirectoryInfo dir = getDirectoryInfo.apply(pkg);
                    if (dir == null) return;

                    List<String> personLookupKeys =
                            lookupKeyByLookupType.getOrDefault(
                                    CallLogsReader.LookupType.PERSON, Collections.emptyList());
                    addUncoveredPersonQueryValues(
                            targets,
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                            personLookupKeys,
                            dir);
                    List<String> groupLookupKeys =
                            lookupKeyByLookupType.getOrDefault(
                                    CallLogsReader.LookupType.GROUP, Collections.emptyList());
                    addUncoveredGroupQueryValues(
                            targets,
                            PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                            groupLookupKeys,
                            dir);
                });
        return targets;
    }

    private void addUncoveredPersonQueryValues(
            MergedQueryTargets targets, String queryType, List<String> queryValues) {
        if (queryValues.isEmpty()) return;

        List<String> packages =
                mDirectoryManager.getAllDirectoryInfos().stream()
                        .map(d -> d.packageName)
                        .distinct()
                        .collect(Collectors.toList());
        if (packages.isEmpty()) return;

        Map<String, List<String>> missingQueryValuesByPkg =
                mCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                        packages, queryType, queryValues, mCacheTtlMs);
        if (missingQueryValuesByPkg.isEmpty()) return;

        missingQueryValuesByPkg.forEach(
                (pkg, missingQueryValues) -> {
                    PeopleDirectoryInfo dir = mDirectoryManager.getDirectoryInfoByPackageName(pkg);
                    if (dir == null) return;

                    targets.addQueryValues(
                            PeopleContract.Persons.CONTENT_URI
                                    .buildUpon()
                                    .authority(dir.authority)
                                    .build(),
                            queryType,
                            missingQueryValues);
                });
    }

    private void addUncoveredPersonQueryValues(
            MergedQueryTargets targets,
            String queryType,
            List<String> queryValues,
            PeopleDirectoryInfo dir) {
        if (dir == null || queryValues.isEmpty()) return;

        List<String> missingQueryValues =
                mCacheDao.filterUncoveredOrExpiredPersonQueryValues(
                        dir.packageName, queryType, queryValues, mCacheTtlMs);
        if (missingQueryValues.isEmpty()) return;

        targets.addQueryValues(
                PeopleContract.Persons.CONTENT_URI.buildUpon().authority(dir.authority).build(),
                queryType,
                missingQueryValues);
    }

    private void addUncoveredGroupQueryValues(
            MergedQueryTargets targets,
            String queryType,
            List<String> queryValues,
            PeopleDirectoryInfo dir) {
        if (dir == null || queryValues.isEmpty()) return;

        List<String> missingQueryValues =
                mCacheDao.filterUncoveredOrExpiredGroupQueryValues(
                        dir.packageName, queryType, queryValues, mCacheTtlMs);
        if (missingQueryValues.isEmpty()) return;

        targets.addQueryValues(
                PeopleContract.Groups.CONTENT_URI.buildUpon().authority(dir.authority).build(),
                queryType,
                missingQueryValues);
    }
}
