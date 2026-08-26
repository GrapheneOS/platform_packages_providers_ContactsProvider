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
import android.util.Log;

import com.android.providers.contacts.people.core.MergedDirectoryQueries;
import com.android.providers.contacts.people.core.PeopleCacheDao;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.prefetch.CallLogsReader;
import com.android.providers.contacts.people.prefetch.ContactsReader;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.Collections;
import java.util.List;
import java.util.Map;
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
    public MergedDirectoryQueries calculateMissingForAll(@Nullable CancellationSignal signal) {
        return internalCalculate(signal, /* targetPackage= */ null, /* forceRefreshAll= */ false);
    }

    /** Calculates query targets for a specific directory package, refreshing all records. */
    public MergedDirectoryQueries calculateForDirectory(
            @NonNull String packageName, @Nullable CancellationSignal signal) {
        PeopleDirectoryInfo dir = mDirectoryManager.getDirectoryInfoByPackageName(packageName);
        if (dir == null) return new MergedDirectoryQueries();
        return internalCalculate(signal, packageName, /* forceRefreshAll= */ true);
    }

    /** Calculates missing query targets for recent VoIP call log items. */
    public MergedDirectoryQueries calculateMissingForRecentItems(
            @Nullable CancellationSignal signal) {
        List<CallLogsReader.LookupItem> items = mCallLogReader.readRecentVoipItems(/* limit= */ 5);
        if (items == null || items.isEmpty()) return new MergedDirectoryQueries();
        if (signal != null) signal.throwIfCanceled();

        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        collectCallLogTargets(
                targets, items, /* targetPackage= */ null, /* forceRefreshAll= */ false, signal);
        return targets;
    }

    private MergedDirectoryQueries internalCalculate(
            @Nullable CancellationSignal signal,
            @Nullable String targetPackage,
            boolean forceRefreshAll) {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();

        mCallLogReader.readLookupKeys(
                mChunkSize,
                chunk ->
                        collectCallLogTargets(
                                targets, chunk, targetPackage, forceRefreshAll, signal));
        collectContactsTargets(targets, targetPackage, forceRefreshAll, signal);

        if (signal != null) signal.throwIfCanceled();
        logCalculatedTargets(targets, targetPackage);
        return targets;
    }

    private void collectCallLogTargets(
            @NonNull MergedDirectoryQueries targets,
            @Nullable List<CallLogsReader.LookupItem> items,
            @Nullable String targetPackage,
            boolean forceRefreshAll,
            @Nullable CancellationSignal signal) {
        if (signal != null) signal.throwIfCanceled();
        if (items == null || items.isEmpty()) return;

        Map<String, Map<CallLogsReader.LookupType, List<String>>> groupedItems =
                items.stream()
                        .filter(
                                item ->
                                        targetPackage == null
                                                || targetPackage.equals(item.packageName()))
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
                    PeopleDirectoryInfo dir = mDirectoryManager.getDirectoryInfoByPackageName(pkg);
                    if (dir == null) return;

                    List<String> personLookupKeys =
                            lookupKeyByLookupType.getOrDefault(
                                    CallLogsReader.LookupType.PERSON, Collections.emptyList());
                    addPersonTargets(
                            targets,
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                            personLookupKeys,
                            pkg,
                            forceRefreshAll);

                    List<String> groupLookupKeys =
                            lookupKeyByLookupType.getOrDefault(
                                    CallLogsReader.LookupType.GROUP, Collections.emptyList());
                    addGroupTargets(
                            targets,
                            PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                            groupLookupKeys,
                            pkg,
                            forceRefreshAll);
                });
    }

    private void collectContactsTargets(
            @NonNull MergedDirectoryQueries targets,
            @Nullable String targetPackage,
            boolean forceRefreshAll,
            @Nullable CancellationSignal signal) {
        mContactsReader.readPhones(
                mChunkSize,
                chunk -> {
                    if (signal != null) signal.throwIfCanceled();
                    addPersonTargets(
                            targets,
                            PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                            chunk,
                            targetPackage,
                            forceRefreshAll);
                });
        mContactsReader.readEmails(
                mChunkSize,
                chunk -> {
                    if (signal != null) signal.throwIfCanceled();
                    addPersonTargets(
                            targets,
                            PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL,
                            chunk,
                            targetPackage,
                            forceRefreshAll);
                });
    }

    private void addPersonTargets(
            @NonNull MergedDirectoryQueries targets,
            @NonNull String queryType,
            @NonNull List<String> values,
            @Nullable String targetPackage,
            boolean forceRefreshAll) {
        if (values.isEmpty()) return;

        if (forceRefreshAll && targetPackage != null) {
            targets.add(targetPackage, PeopleProviderUriType.PERSON, queryType, values);
        } else if (targetPackage != null) {
            filterAndAddPersonTargetsForPackage(targets, targetPackage, queryType, values);
        } else {
            filterAndAddPersonTargetsForAllPackages(targets, queryType, values);
        }
    }

    private void addGroupTargets(
            @NonNull MergedDirectoryQueries targets,
            @NonNull String queryType,
            @NonNull List<String> values,
            @NonNull String targetPackage,
            boolean forceRefreshAll) {
        if (values.isEmpty()) return;

        if (forceRefreshAll) {
            targets.add(targetPackage, PeopleProviderUriType.GROUP, queryType, values);
        } else {
            filterAndAddGroupTargetsForPackage(targets, targetPackage, queryType, values);
        }
    }

    private void filterAndAddPersonTargetsForAllPackages(
            @NonNull MergedDirectoryQueries targets,
            @NonNull String queryType,
            @NonNull List<String> queryValues) {
        List<String> packages =
                mDirectoryManager.getAllDirectoryInfos().stream()
                        .map(PeopleDirectoryInfo::packageName)
                        .distinct()
                        .collect(Collectors.toList());
        if (packages.isEmpty()) return;

        Map<String, List<String>> missingQueryValuesByPkg =
                mCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                        packages, queryType, queryValues, mCacheTtlMs);
        if (missingQueryValuesByPkg.isEmpty()) return;

        missingQueryValuesByPkg.forEach(
                (pkg, missingQueryValues) ->
                        targets.add(
                                pkg, PeopleProviderUriType.PERSON, queryType, missingQueryValues));
    }

    private void filterAndAddPersonTargetsForPackage(
            @NonNull MergedDirectoryQueries targets,
            @NonNull String targetPackage,
            @NonNull String queryType,
            @NonNull List<String> queryValues) {
        List<String> missingQueryValues =
                mCacheDao.filterUncoveredOrExpiredPersonQueryValues(
                        targetPackage, queryType, queryValues, mCacheTtlMs);
        if (missingQueryValues.isEmpty()) return;

        targets.add(targetPackage, PeopleProviderUriType.PERSON, queryType, missingQueryValues);
    }

    private void filterAndAddGroupTargetsForPackage(
            @NonNull MergedDirectoryQueries targets,
            @NonNull String targetPackage,
            @NonNull String queryType,
            @NonNull List<String> values) {
        List<String> missingQueryValues =
                mCacheDao.filterUncoveredOrExpiredGroupQueryValues(
                        targetPackage, queryType, values, mCacheTtlMs);
        if (missingQueryValues.isEmpty()) return;

        targets.add(targetPackage, PeopleProviderUriType.GROUP, queryType, missingQueryValues);
    }

    private void logCalculatedTargets(
            @NonNull MergedDirectoryQueries targets, @Nullable String targetPackage) {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Calculated "
                            + targets.size()
                            + " missing target queries (package: "
                            + (targetPackage != null ? targetPackage : "all")
                            + ")");
        }
    }
}
