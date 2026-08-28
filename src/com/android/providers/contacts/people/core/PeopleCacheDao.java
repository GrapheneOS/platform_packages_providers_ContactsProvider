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
package com.android.providers.contacts.people.core;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.provider.PeopleContract;
import android.provider.PeopleContract.Groups;
import android.provider.PeopleContract.Persons;
import android.provider.PeopleContractInternal.UriType;
import android.util.Log;

import com.android.providers.contacts.people.core.PeopleCacheDbHelper.GroupEntry;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper.GroupQueryEntry;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper.PersonEntry;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper.PersonQueryEntry;
import com.android.providers.contacts.util.NeededForTesting;
import com.google.common.annotations.VisibleForTesting;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Process-wide Data Access Object (DAO) providing all Read, Write, and Eviction POJO APIs for the
 * People Directory cache.
 */
@NeededForTesting
public class PeopleCacheDao {
    private static final String TAG = "PeopleCacheDao";
    private static final int SQLITE_MAX_PARAMS = 500;
    private static final int SQLITE_MAX_BATCH_SIZE = SQLITE_MAX_PARAMS - 50; // buffer for safety

    record QueryKey(@NonNull String type, @NonNull String value) {}

    private static PeopleCacheDao sInstance;

    /**
     * Returns the singleton instance of {@link PeopleCacheDao}.
     *
     * @param context the context to use (will use application context if available).
     */
    @NeededForTesting
    @NonNull
    public static synchronized PeopleCacheDao getInstance(@NonNull Context context) {
        if (sInstance == null) {
            Context appContext = context.getApplicationContext();
            sInstance = new PeopleCacheDao(appContext != null ? appContext : context);
        }
        return sInstance;
    }

    /** Resets the singleton instance, closing the database and statement helper. */
    @VisibleForTesting
    @NeededForTesting
    public static synchronized void resetInstance() {
        if (sInstance != null) {
            sInstance.close();
            sInstance = null;
        }
    }

    private final PeopleCacheDbHelper mDbHelper;
    private final PeopleCacheStatementHelper mStmtHelper;
    private final Supplier<Long> mTimeSource;

    @NeededForTesting
    public PeopleCacheDao(@NonNull Context context) {
        this(new PeopleCacheDbHelper(context), System::currentTimeMillis);
    }

    @VisibleForTesting
    @NeededForTesting
    public PeopleCacheDao(@NonNull PeopleCacheDbHelper dbHelper) {
        this(dbHelper, System::currentTimeMillis);
    }

    @VisibleForTesting
    @NeededForTesting
    public PeopleCacheDao(
            @NonNull PeopleCacheDbHelper dbHelper, @NonNull Supplier<Long> timeSource) {
        mDbHelper = dbHelper;
        mStmtHelper = new PeopleCacheStatementHelper(dbHelper);
        mTimeSource = timeSource;
    }

    /** Runs the given action within a SQLite database transaction. */
    private synchronized void runInTransaction(@NonNull Runnable action) {
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        db.beginTransaction();
        try {
            action.run();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ==================== WRITE APIS (POJOs) ====================

    /**
     * Caches the results of a persons query.
     *
     * @param packageName the package name of the directory provider.
     * @param persons the list of persons to cache.
     * @param queriedParams the parameters that were queried.
     */
    @NeededForTesting
    public void cachePersonsQueryResult(
            @NonNull String packageName,
            @NonNull List<PeopleModels.Person> persons,
            @NonNull List<QueryParam> queriedParams) {
        Map<QueryKey, Set<String>> queryMapping = extractPersonMapping(persons, queriedParams);
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Caching "
                            + persons.size()
                            + " persons for package "
                            + packageName
                            + ", mapped to "
                            + queryMapping.size()
                            + " query keys.");
        }
        runInTransaction(
                () -> {
                    Map<String, Long> lookupKeyToPersonId = new HashMap<>();
                    long now = mTimeSource.get();
                    for (PeopleModels.Person person : persons) {
                        long personId =
                                mStmtHelper.upsertPersonRow(
                                        packageName,
                                        person.lookupKey(),
                                        person.photoUri(),
                                        person.displayName(),
                                        person.capability(),
                                        person.isKnown(),
                                        now);
                        lookupKeyToPersonId.put(person.lookupKey(), personId);
                    }
                    List<String> missingLookupKeys = new ArrayList<>();
                    queryMapping.forEach(
                            (queryKey, lookupKeys) -> {
                                if (Persons.Query.SELECTION_TYPE_LOOKUP_KEY.equals(
                                        queryKey.type())) {
                                    if (lookupKeys.isEmpty()) {
                                        missingLookupKeys.add(queryKey.value());
                                    } else {
                                        return; // Auto-included in person_cache_view via UNION ALL
                                    }
                                }
                                List<Long> personIds =
                                        lookupKeys.stream()
                                                .map(lookupKeyToPersonId::get)
                                                .filter(Objects::nonNull)
                                                .toList();
                                mStmtHelper.upsertPersonQueryEntryAndResultRow(
                                        packageName,
                                        queryKey.type(),
                                        queryKey.value(),
                                        personIds,
                                        now);
                            });
                    if (!missingLookupKeys.isEmpty()) {
                        mStmtHelper.deleteBatch(
                                PersonEntry.TABLE_NAME,
                                PersonEntry.COLUMN_NAME_PACKAGE_NAME,
                                PersonEntry.COLUMN_NAME_LOOKUP_KEY,
                                packageName,
                                missingLookupKeys);
                    }
                });
    }

    /**
     * Caches the results of a groups query.
     *
     * @param packageName the package name of the directory provider.
     * @param groups the list of groups to cache.
     * @param queriedParams the parameters that were queried.
     */
    @NeededForTesting
    public void cacheGroupsQueryResult(
            @NonNull String packageName,
            @NonNull List<PeopleModels.Group> groups,
            @NonNull List<QueryParam> queriedParams) {
        Map<QueryKey, Set<String>> queryMapping = extractGroupMapping(groups, queriedParams);
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Caching "
                            + groups.size()
                            + " groups for package "
                            + packageName
                            + ", mapped to "
                            + queryMapping.size()
                            + " query keys.");
        }
        runInTransaction(
                () -> {
                    long now = mTimeSource.get();
                    for (PeopleModels.Group group : groups) {
                        mStmtHelper.upsertGroupRow(
                                packageName, group.lookupKey(), group.displayName(), now);
                    }
                    List<String> missingGroupLookupKeys = new ArrayList<>();
                    queryMapping.forEach(
                            (queryKey, lookupKeys) -> {
                                if (Groups.Query.SELECTION_TYPE_LOOKUP_KEY.equals(
                                        queryKey.type())) {
                                    if (lookupKeys.isEmpty()) {
                                        missingGroupLookupKeys.add(queryKey.value());
                                    } else {
                                        return;
                                    }
                                }
                                mStmtHelper.upsertGroupQueryEntryRow(
                                        packageName, queryKey.type(), queryKey.value(), now);
                            });
                    if (!missingGroupLookupKeys.isEmpty()) {
                        mStmtHelper.deleteBatch(
                                GroupEntry.TABLE_NAME,
                                GroupEntry.COLUMN_NAME_PACKAGE_NAME,
                                GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY,
                                packageName,
                                missingGroupLookupKeys);
                    }
                });
    }

    // ==================== READ APIS (POJOs) ====================

    /**
     * Retrieves cached persons for the given parameters.
     *
     * @param packageName the package name of the directory provider.
     * @param authority the authority of the directory provider.
     * @param params the query parameters.
     * @return an {@link Optional} containing the list of cached persons, or {@link
     *     Optional#empty()} if there is a cache miss (incomplete results in cache).
     */
    @NeededForTesting
    public @NonNull Optional<List<PeopleModels.Person>> getPersonsFromCache(
            @NonNull String packageName,
            @NonNull String authority,
            @NonNull List<QueryParam> params) {
        List<QueryParam> validParams =
                filterValidParams(params, this::isValidPersonQueryType).toList();
        if (validParams.isEmpty()) return Optional.empty();

        List<List<QueryParam>> chunks =
                PeopleCacheBatchHelper.chunkParams(validParams, SQLITE_MAX_BATCH_SIZE);
        List<PeopleModels.Person> results = new ArrayList<>();
        SQLiteDatabase db = mDbHelper.getReadableDatabase();

        for (List<QueryParam> chunk : chunks) {
            List<String> selectionArgs = new ArrayList<>();
            String selection = mStmtHelper.buildQuerySelection(packageName, chunk, selectionArgs);
            if (selection == null) continue;

            try (Cursor cursor =
                    db.query(
                            PeopleCacheDbHelper.PERSON_CACHE_VIEW_NAME,
                            null,
                            selection,
                            selectionArgs.toArray(new String[0]),
                            null,
                            null,
                            null)) {
                if (cursor != null && !validateCacheResults(cursor, chunk)) {
                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                        Log.d(
                                TAG,
                                "Cache miss (incomplete results) for persons query in package "
                                        + packageName);
                    }
                    return Optional.empty(); // Cache miss (incomplete results in cache view)
                }
                if (cursor != null) {
                    results.addAll(PeopleModels.cursorToPersons(cursor, packageName, authority));
                }
            }
        }
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Cache hit for persons query in package "
                            + packageName
                            + ": "
                            + results.size()
                            + " persons found.");
        }
        return Optional.of(results);
    }

    /**
     * Retrieves cached groups for the given parameters.
     *
     * @param packageName the package name of the directory provider.
     * @param authority the authority of the directory provider.
     * @param params the query parameters.
     * @return an {@link Optional} containing the list of cached groups, or {@link Optional#empty()}
     *     if there is a cache miss.
     */
    @NeededForTesting
    public @NonNull Optional<List<PeopleModels.Group>> getGroupsFromCache(
            @NonNull String packageName,
            @NonNull String authority,
            @NonNull List<QueryParam> params) {
        List<QueryParam> validParams =
                filterValidParams(params, this::isValidGroupQueryType).toList();
        if (validParams.isEmpty()) return Optional.empty();

        List<List<QueryParam>> chunks =
                PeopleCacheBatchHelper.chunkParams(validParams, SQLITE_MAX_BATCH_SIZE);
        List<PeopleModels.Group> results = new ArrayList<>();
        SQLiteDatabase db = mDbHelper.getReadableDatabase();

        for (List<QueryParam> chunk : chunks) {
            List<String> selectionArgs = new ArrayList<>();
            String selection = mStmtHelper.buildQuerySelection(packageName, chunk, selectionArgs);
            if (selection == null) continue;

            try (Cursor cursor =
                    db.query(
                            PeopleCacheDbHelper.GROUP_CACHE_VIEW_NAME,
                            null,
                            selection,
                            selectionArgs.toArray(new String[0]),
                            null,
                            null,
                            null)) {
                if (cursor != null && !validateCacheResults(cursor, chunk)) {
                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                        Log.d(
                                TAG,
                                "Cache miss (incomplete results) for groups query in package "
                                        + packageName);
                    }
                    return Optional.empty(); // Cache miss
                }
                if (cursor != null) {
                    results.addAll(PeopleModels.cursorToGroups(cursor, packageName, authority));
                }
            }
        }
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Cache hit for groups query in package "
                            + packageName
                            + ": "
                            + results.size()
                            + " groups found.");
        }
        return Optional.of(results);
    }

    // ==================== EXPIRATION & EVICTION APIS ====================

    /**
     * Filters the candidate query values, returning only those that are either not cached or
     * expired.
     *
     * @param packageName the package name of the directory provider.
     * @param queryType the type of the query (e.g. phone, email).
     * @param candidateValues the values to check.
     * @param ttlMillis the Time To Live of the cache in milliseconds.
     * @return the list of values that need to be fetched from the provider.
     */
    @NeededForTesting
    public @NonNull List<String> filterUncoveredOrExpiredPersonQueryValues(
            @NonNull String packageName,
            @NonNull String queryType,
            @NonNull List<String> candidateValues,
            long ttlMillis) {
        return filterUncoveredOrExpiredValues(
                packageName,
                queryType,
                candidateValues,
                ttlMillis,
                PeopleCacheDbHelper.PERSON_CACHE_VIEW_NAME,
                PersonEntry.COLUMN_NAME_LAST_UPDATED);
    }

    /**
     * Filters the candidate group query values, returning only those that are not cached or
     * expired.
     *
     * @param packageName the package name of the directory provider.
     * @param queryType the type of the query.
     * @param candidateValues the values to check.
     * @param ttlMillis the TTL of the cache.
     * @return the list of values that need to be fetched.
     */
    @NeededForTesting
    public @NonNull List<String> filterUncoveredOrExpiredGroupQueryValues(
            @NonNull String packageName,
            @NonNull String queryType,
            @NonNull List<String> candidateValues,
            long ttlMillis) {
        return filterUncoveredOrExpiredValues(
                packageName,
                queryType,
                candidateValues,
                ttlMillis,
                PeopleCacheDbHelper.GROUP_CACHE_VIEW_NAME,
                GroupEntry.COLUMN_NAME_LAST_UPDATED);
    }

    /**
     * Filters candidate person query values across multiple packages at once, returning a map of
     * package name to the list of values that are either not cached or expired for that package.
     *
     * @param packageNames the package names of the directory providers to check against.
     * @param queryType the type of the query (e.g. phone, email).
     * @param candidateValues the values to check.
     * @param ttlMillis the Time To Live of the cache in milliseconds.
     * @return a map from package name to the list of values that need to be fetched.
     */
    @NeededForTesting
    public @NonNull Map<String, List<String>> filterUncoveredOrExpiredPersonQueryValuesForPackages(
            @NonNull Collection<String> packageNames,
            @NonNull String queryType,
            @NonNull List<String> candidateValues,
            long ttlMillis) {
        return filterUncoveredOrExpiredValuesForPackages(
                packageNames,
                queryType,
                candidateValues,
                ttlMillis,
                PeopleCacheDbHelper.PERSON_CACHE_VIEW_NAME,
                PersonEntry.COLUMN_NAME_LAST_UPDATED);
    }

    /**
     * Filters candidate group query values across multiple packages at once, returning a map of
     * package name to the list of values that are not cached or expired for that package.
     *
     * @param packageNames the package names of the directory providers to check against.
     * @param queryType the type of the query.
     * @param candidateValues the values to check.
     * @param ttlMillis the TTL of the cache.
     * @return a map from package name to the list of values that need to be fetched.
     */
    @NeededForTesting
    public @NonNull Map<String, List<String>> filterUncoveredOrExpiredGroupQueryValuesForPackages(
            @NonNull Collection<String> packageNames,
            @NonNull String queryType,
            @NonNull List<String> candidateValues,
            long ttlMillis) {
        return filterUncoveredOrExpiredValuesForPackages(
                packageNames,
                queryType,
                candidateValues,
                ttlMillis,
                PeopleCacheDbHelper.GROUP_CACHE_VIEW_NAME,
                GroupEntry.COLUMN_NAME_LAST_UPDATED);
    }

    /** Evicts cached persons matching the given package name, query type, and values. */
    @NeededForTesting
    public void evictPersons(
            @NonNull String packageName, @NonNull String type, @NonNull List<String> values) {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Evicting "
                            + values.size()
                            + " persons for package "
                            + packageName
                            + " of type "
                            + type);
        }
        switch (type) {
            case Persons.Query.SELECTION_TYPE_LOOKUP_KEY ->
                    runInTransaction(
                            () -> {
                                mStmtHelper.deleteBatch(
                                        PersonEntry.TABLE_NAME,
                                        PersonEntry.COLUMN_NAME_PACKAGE_NAME,
                                        PersonEntry.COLUMN_NAME_LOOKUP_KEY,
                                        packageName,
                                        values);
                                mStmtHelper.deleteQueryEntries(
                                        PersonQueryEntry.TABLE_NAME,
                                        PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME,
                                        PersonQueryEntry.COLUMN_NAME_QUERY_TYPE,
                                        PersonQueryEntry.COLUMN_NAME_QUERY_VALUE,
                                        packageName,
                                        type,
                                        values);
                            });
            case Persons.Query.SELECTION_TYPE_PHONE,
                    Persons.Query.SELECTION_TYPE_EMAIL,
                    Persons.Query.SELECTION_TYPE_GROUP_LOOKUP_KEY ->
                    runInTransaction(
                            () ->
                                     mStmtHelper.deleteQueryEntries(
                                            PersonQueryEntry.TABLE_NAME,
                                            PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME,
                                            PersonQueryEntry.COLUMN_NAME_QUERY_TYPE,
                                            PersonQueryEntry.COLUMN_NAME_QUERY_VALUE,
                                            packageName,
                                            type,
                                            values));
            default -> Log.e(TAG, "Unsupported query type: " + type);
        }
    }

    /** Evicts cached groups matching the given package name, query type, and values. */
    @NeededForTesting
    public void evictGroups(
            @NonNull String packageName, @NonNull String type, @NonNull List<String> values) {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Evicting "
                            + values.size()
                            + " groups for package "
                            + packageName
                            + " of type "
                            + type);
        }
        switch (type) {
            case Groups.Query.SELECTION_TYPE_LOOKUP_KEY ->
                    runInTransaction(
                            () -> {
                                mStmtHelper.deleteBatch(
                                        GroupEntry.TABLE_NAME,
                                        GroupEntry.COLUMN_NAME_PACKAGE_NAME,
                                        GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY,
                                        packageName,
                                        values);
                                mStmtHelper.deleteQueryEntries(
                                        GroupQueryEntry.TABLE_NAME,
                                        GroupQueryEntry.COLUMN_NAME_PACKAGE_NAME,
                                        GroupQueryEntry.COLUMN_NAME_QUERY_TYPE,
                                        GroupQueryEntry.COLUMN_NAME_QUERY_VALUE,
                                        packageName,
                                        type,
                                        values);
                            });
            default -> Log.e(TAG, "Unsupported group query type: " + type);
        }
    }

    /**
     * Deletes all cached data (persons, groups, queries) associated with the given package name.
     *
     * @param packageName the package name of the directory provider to delete.
     */
    @NeededForTesting
    public void deletePackageData(@NonNull String packageName) {
        deletePackageData(Collections.singleton(packageName));
    }

    /**
     * Deletes all cached data (persons, groups, queries) associated with the given package names.
     *
     * @param packageNames the package names of the directory providers to delete.
     */
    @NeededForTesting
    public void deletePackageData(@NonNull Collection<String> packageNames) {
        if (packageNames.isEmpty()) {
            return;
        }
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Deleting all cache data for packages: " + packageNames);
        }
        runInTransaction(
                () -> {
                    SQLiteDatabase db = mDbHelper.getWritableDatabase();
                    for (String packageName : packageNames) {
                        String[] selectionArgs = {packageName};
                        int deletedPersonQueries =
                                db.delete(
                                        PersonQueryEntry.TABLE_NAME,
                                        PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME + " = ?",
                                        selectionArgs);
                        int deletedPersons =
                                db.delete(
                                        PersonEntry.TABLE_NAME,
                                        PersonEntry.COLUMN_NAME_PACKAGE_NAME + " = ?",
                                        selectionArgs);
                        int deletedGroupQueries =
                                db.delete(
                                        GroupQueryEntry.TABLE_NAME,
                                        GroupQueryEntry.COLUMN_NAME_PACKAGE_NAME + " = ?",
                                        selectionArgs);
                        int deletedGroups =
                                db.delete(
                                        GroupEntry.TABLE_NAME,
                                        GroupEntry.COLUMN_NAME_PACKAGE_NAME + " = ?",
                                        selectionArgs);
                        if (Log.isLoggable(TAG, Log.DEBUG)) {
                            Log.d(
                                    TAG,
                                    "Deleted cache for package "
                                            + packageName
                                            + ": "
                                            + deletedPersons
                                            + " persons, "
                                            + deletedPersonQueries
                                            + " person queries, "
                                            + deletedGroups
                                            + " groups, "
                                            + deletedGroupQueries
                                            + " group queries.");
                        }
                    }
                });
    }

    /** Deletes all cache entries (persons, groups, queries) that are older than the given TTL. */
    @NeededForTesting
    public void deleteOutdatedCache(long ttlMillis) {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Deleting outdated cache entries older than TTL ms: " + ttlMillis);
        }
        runInTransaction(
                () -> {
                    SQLiteDatabase db = mDbHelper.getWritableDatabase();
                    long cutoffTime = mTimeSource.get() - ttlMillis;
                    String[] selectionArgs = {String.valueOf(cutoffTime)};
                    int deletedPersonQueries =
                            db.delete(
                                    PersonQueryEntry.TABLE_NAME,
                                    PersonQueryEntry.COLUMN_NAME_LAST_UPDATED + " < ?",
                                    selectionArgs);
                    int deletedPersons =
                            db.delete(
                                    PersonEntry.TABLE_NAME,
                                    PersonEntry.COLUMN_NAME_LAST_UPDATED + " < ?",
                                    selectionArgs);
                    int deletedGroupQueries =
                            db.delete(
                                    GroupQueryEntry.TABLE_NAME,
                                    GroupQueryEntry.COLUMN_NAME_LAST_UPDATED + " < ?",
                                    selectionArgs);
                    int deletedGroups =
                            db.delete(
                                    GroupEntry.TABLE_NAME,
                                    GroupEntry.COLUMN_NAME_LAST_UPDATED + " < ?",
                                    selectionArgs);
                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                        Log.d(
                                TAG,
                                "Purged outdated cache entries: "
                                        + deletedPersons
                                        + " persons, "
                                        + deletedPersonQueries
                                        + " person queries, "
                                        + deletedGroups
                                        + " groups, "
                                        + deletedGroupQueries
                                        + " group queries.");
                    }
                });
    }

    // ==================== INTERNAL VALIDATION & MAPPING HELPERS ====================

    private Map<QueryKey, Set<String>> extractPersonMapping(
            List<PeopleModels.Person> persons, List<QueryParam> params) {
        Map<QueryKey, Set<String>> mapping = new HashMap<>();
        toQueryKeys(filterValidParams(params, this::isValidPersonQueryType))
                .forEach(key -> mapping.putIfAbsent(key, new LinkedHashSet<>()));

        for (PeopleModels.Person p : persons) {
            if (isValidPersonQueryType(p.selectionType())) {
                Set<String> lookupKeys =
                        mapping.get(new QueryKey(p.selectionType(), p.selectionValue()));
                if (lookupKeys != null) {
                    lookupKeys.add(p.lookupKey());
                }
            }
        }
        return mapping;
    }

    private Map<QueryKey, Set<String>> extractGroupMapping(
            List<PeopleModels.Group> groups, List<QueryParam> params) {
        Map<QueryKey, Set<String>> mapping = new HashMap<>();
        toQueryKeys(filterValidParams(params, this::isValidGroupQueryType))
                .forEach(key -> mapping.putIfAbsent(key, new LinkedHashSet<>()));

        for (PeopleModels.Group g : groups) {
            if (isValidGroupQueryType(g.selectionType())) {
                Set<String> lookupKeys =
                        mapping.get(new QueryKey(g.selectionType(), g.selectionValue()));
                if (lookupKeys != null) {
                    lookupKeys.add(g.lookupKey());
                }
            }
        }
        return mapping;
    }

    private boolean validateCacheResults(Cursor cursor, List<QueryParam> params) {
        int valIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE);
        int typeIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE);
        if (valIdx == -1 || typeIdx == -1) return false;

        Set<QueryKey> foundSelections = new HashSet<>();
        int initialPos = cursor.getPosition();
        try {
            cursor.moveToPosition(-1);
            while (cursor.moveToNext()) {
                if (!cursor.isNull(valIdx) && !cursor.isNull(typeIdx)) {
                    foundSelections.add(
                            new QueryKey(cursor.getString(typeIdx), cursor.getString(valIdx)));
                }
            }
        } finally {
            cursor.moveToPosition(initialPos);
        }

        Set<QueryKey> requestedSelections =
                toQueryKeys(params.stream()).collect(Collectors.toSet());

        return foundSelections.containsAll(requestedSelections);
    }

    private @NonNull List<String> filterUncoveredOrExpiredValues(
            @NonNull String packageName,
            @NonNull String queryType,
            @NonNull List<String> candidateValues,
            long ttlMillis,
            @NonNull String viewName,
            @NonNull String lastUpdatedColumn) {
        return filterUncoveredOrExpiredValuesForPackages(
                        Collections.singleton(packageName),
                        queryType,
                        candidateValues,
                        ttlMillis,
                        viewName,
                        lastUpdatedColumn)
                .getOrDefault(packageName, Collections.emptyList());
    }

    private @NonNull Map<String, List<String>> filterUncoveredOrExpiredValuesForPackages(
            @NonNull Collection<String> packageNames,
            @NonNull String queryType,
            @NonNull List<String> candidateValues,
            long ttlMillis,
            @NonNull String viewName,
            @NonNull String lastUpdatedColumn) {
        Map<String, List<String>> result = new HashMap<>();
        if (packageNames.isEmpty() || candidateValues.isEmpty()) {
            return result;
        }
        List<String> pkgList = new ArrayList<>(packageNames);
        SQLiteDatabase db = mDbHelper.getReadableDatabase();
        long minLastUpdated = mTimeSource.get() - ttlMillis;

        Map<String, Set<String>> coveredByPkg = new HashMap<>();
        for (String pkg : pkgList) {
            coveredByPkg.put(pkg, new HashSet<>());
        }

        int maxPkgsPerBatch = 50;
        int maxValsPerBatch = SQLITE_MAX_BATCH_SIZE - maxPkgsPerBatch - 2;

        for (int p = 0; p < pkgList.size(); p += maxPkgsPerBatch) {
            List<String> pkgSubList =
                    pkgList.subList(p, Math.min(p + maxPkgsPerBatch, pkgList.size()));
            String pkgPlaceholders = String.join(",", Collections.nCopies(pkgSubList.size(), "?"));

            for (int i = 0; i < candidateValues.size(); i += maxValsPerBatch) {
                List<String> valSubList =
                        candidateValues.subList(
                                i, Math.min(i + maxValsPerBatch, candidateValues.size()));
                String valPlaceholders =
                        String.join(",", Collections.nCopies(valSubList.size(), "?"));

                String selection =
                        "\""
                                + PeopleContract.Directory.PACKAGE_NAME
                                + "\" IN ("
                                + pkgPlaceholders
                                + ") AND \""
                                + PeopleContract.QUERY_ARG_SELECTION_TYPE
                                + "\" = ? AND \""
                                + lastUpdatedColumn
                                + "\" >= ? AND \""
                                + PeopleContract.QUERY_ARG_SELECTION_VALUE
                                + "\" IN ("
                                + valPlaceholders
                                + ")";

                List<String> argsList = new ArrayList<>(pkgSubList);
                argsList.add(queryType);
                argsList.add(String.valueOf(minLastUpdated));
                argsList.addAll(valSubList);
                String[] selectionArgs = argsList.toArray(new String[0]);

                try (Cursor cursor =
                        db.query(
                                viewName,
                                new String[] {
                                    "\"" + PeopleContract.Directory.PACKAGE_NAME + "\"",
                                    "\"" + PeopleContract.QUERY_ARG_SELECTION_VALUE + "\""
                                },
                                selection,
                                selectionArgs,
                                null,
                                null,
                                null)) {
                    if (cursor != null) {
                        while (cursor.moveToNext()) {
                            String pkg = cursor.getString(0);
                            String val = cursor.getString(1);
                            if (pkg != null && val != null) {
                                // coveredSet is non-null because coveredByPkg is initialized for
                                // all target packages before querying.
                                Set<String> coveredSet = coveredByPkg.get(pkg);
                                if (coveredSet != null) {
                                    coveredSet.add(val);
                                }
                            }
                        }
                    }
                }
            }
        }

        for (String pkg : pkgList) {
            Set<String> coveredSet = coveredByPkg.getOrDefault(pkg, Collections.emptySet());
            List<String> missing =
                    candidateValues.stream()
                            .filter(val -> !coveredSet.contains(val))
                            .collect(Collectors.toList());
            if (!missing.isEmpty()) {
                result.put(pkg, missing);
            }
        }
        return result;
    }

    private static Stream<QueryKey> toQueryKeys(Stream<QueryParam> queryParams) {
        return queryParams.flatMap(
                p ->
                        p.values().stream()
                                .filter(Objects::nonNull)
                                .map(v -> new QueryKey(p.type(), v)));
    }

    private Stream<QueryParam> filterValidParams(
            List<QueryParam> params, Predicate<String> validator) {
        return params.stream()
                .filter(
                        p ->
                                p != null
                                        && validator.test(p.type())
                                        && p.values() != null
                                        && !p.values().isEmpty());
    }

    private boolean isValidPersonQueryType(String type) {
        return UriType.PERSON.isValidSelectionType(type);
    }

    private boolean isValidGroupQueryType(String type) {
        return UriType.GROUP.isValidSelectionType(type);
    }

    /** Closes the database helper and statement helper. */
    @NeededForTesting
    public synchronized void close() {
        mStmtHelper.close();
        mDbHelper.close();
    }
}
