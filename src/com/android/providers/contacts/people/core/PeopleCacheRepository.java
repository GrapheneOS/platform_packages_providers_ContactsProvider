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
import android.database.MatrixCursor;
import android.provider.PeopleContract;
import android.provider.PeopleContract.Groups;
import android.provider.PeopleContract.Persons;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import com.android.providers.contacts.util.NeededForTesting;
import com.google.common.annotations.VisibleForTesting;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Repository for storing and retrieving cached person and group data.
 *
 * <p>This class provides simple APIs that works with {@link Cursor}s to cache person and group
 * data. It is responsible for isolating cursor parsing logic and caching rules for the people
 * cache. It manages the storage and retrieval of person and group profile data and query mappings
 * (e.g., mapping phone numbers or emails to persons).
 *
 * <p>Cache storage APIs implement {@link Cursor} traversal, streaming data directly into the {@link
 * PeopleCacheAccessor} during an atomic transaction block to minimize heap allocations and maximize
 * throughput.
 *
 * <p>This class is intended to be used as a process-wide singleton accessed via {@link
 * #getInstance(Context)}.
 */
@NeededForTesting
public class PeopleCacheRepository {
    private static final String TAG = "PeopleCacheRepository";

    private static PeopleCacheRepository sInstance;

    /**
     * Returns the process-wide singleton instance of the repository.
     *
     * @param context The context used to initialize the database helper. Must be non-null. The
     *     application context will be used to avoid leaking activity contexts.
     * @return The singleton instance of {@link PeopleCacheRepository}.
     */
    @NeededForTesting
    @NonNull
    public static synchronized PeopleCacheRepository getInstance(@NonNull Context context) {
        if (sInstance == null) {
            sInstance = new PeopleCacheRepository(context);
        }
        return sInstance;
    }

    /** Resets the singleton instance for testing. */
    @VisibleForTesting
    @NeededForTesting
    public static synchronized void resetInstance() {
        sInstance = null;
    }

    private final PeopleCacheAccessor mAccessor;

    @NeededForTesting
    PeopleCacheRepository(@NonNull Context context) {
        mAccessor = new PeopleCacheAccessor(new PeopleCacheDbHelper(context));
    }

    private @Nullable String getStringOrNull(@NonNull Cursor cursor, int columnIndex) {
        if (columnIndex != -1 && !cursor.isNull(columnIndex)) {
            return cursor.getString(columnIndex);
        }
        return null;
    }

    private int getIntOrDefault(@NonNull Cursor cursor, int columnIndex, int defaultValue) {
        if (columnIndex != -1 && !cursor.isNull(columnIndex)) {
            return cursor.getInt(columnIndex);
        }
        return defaultValue;
    }

    /**
     * Extracts person profile data and query mappings from the provided cursor and persists them to
     * the cache. This operation is performed atomically within a single database transaction.
     *
     * <p>This method performs a two-pass traversal of the cursor: first to build query mappings
     * outside the transaction (to reduce lock holding time), and second to stream person data into
     * the DAO inside the transaction.
     *
     * @param packageName The package name of the directory provider. Must be non-null.
     * @param cursor The cursor containing the query results. Must be non-null and must contain at
     *     least the {@link Persons#LOOKUP_KEY} column.
     *     <p>Assumptions: The cursor is expected to contain columns corresponding to person fields
     *     and, if applicable, query augmentation fields like {@code QUERY_ARG_SELECTION_TYPE}.
     */
    @NeededForTesting
    public void cachePersonsQueryResult(@NonNull String packageName, @Nullable Cursor cursor) {
        if (cursor == null || cursor.isClosed()) return;
        int initialPosition = cursor.getPosition();
        try {
            int lookupKeyIdx = cursor.getColumnIndex(Persons.LOOKUP_KEY);
            int photoUriIdx = cursor.getColumnIndex(Persons.PHOTO_URI);
            int displayNameIdx = cursor.getColumnIndex(Persons.DISPLAY_NAME);
            int capabilityIdx = cursor.getColumnIndex(Persons.CAPABILITY);

            int typeIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE);
            int valueIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE);

            if (lookupKeyIdx == -1) {
                if (Log.isLoggable(TAG, Log.ERROR)) {
                    Log.e(TAG, "Cursor must contain LOOKUP_KEY column");
                }
                return;
            }

            // Execute everything in a single memory transaction
            Map<QueryKey, List<String>> queryToLookupKeyMapping = new HashMap<>();
            cursor.moveToPosition(-1);

            // Pass 1: Build query mapping outside transaction to reduce lock holding time.
            while (cursor.moveToNext()) {
                String lookupKey = getStringOrNull(cursor, lookupKeyIdx);
                if (lookupKey == null) {
                    if (Log.isLoggable(TAG, Log.WARN)) {
                        Log.w(TAG, "Lookup key is null in cursor");
                    }
                    continue;
                }

                String type = getStringOrNull(cursor, typeIdx);
                String value = getStringOrNull(cursor, valueIdx);

                if (type != null && value != null) {
                    if (Persons.Query.SELECTION_TYPE_PHONE.equals(type)
                            || Persons.Query.SELECTION_TYPE_EMAIL.equals(type)
                            || Persons.Query.SELECTION_TYPE_GROUP_LOOKUP_KEY.equals(type)) {
                        queryToLookupKeyMapping
                                .computeIfAbsent(new QueryKey(type, value), k -> new ArrayList<>())
                                .add(lookupKey);
                    }
                }
            }

            // Pass 2: Perform database writes inside a single transaction.
            mAccessor.runInTransaction(
                    () -> {
                        cursor.moveToPosition(-1);
                        Map<String, Long> lookupKeyToPersonId = new HashMap<>();
                        while (cursor.moveToNext()) {
                            String lookupKey = getStringOrNull(cursor, lookupKeyIdx);
                            if (lookupKey == null) {
                                continue;
                            }

                            String photoUri = getStringOrNull(cursor, photoUriIdx);
                            String displayName = getStringOrNull(cursor, displayNameIdx);
                            int capability = getIntOrDefault(cursor, capabilityIdx, 0);

                            // Write values directly using DAO using primitives to minimize
                            // allocations.
                            long personId =
                                    mAccessor.upsertPerson(
                                            packageName,
                                            lookupKey,
                                            photoUri,
                                            displayName,
                                            capability);
                            lookupKeyToPersonId.put(lookupKey, personId);
                        }

                        // Process query mapping inserts
                        for (Map.Entry<QueryKey, List<String>> entry :
                                queryToLookupKeyMapping.entrySet()) {
                            Set<Long> personIds = new HashSet<>();
                            for (String lKey : entry.getValue()) {
                                Long pId = lookupKeyToPersonId.get(lKey);
                                if (pId != null) {
                                    personIds.add(pId);
                                }
                            }
                            mAccessor.upsertQueryEntryAndResult(
                                    packageName,
                                    entry.getKey().type,
                                    entry.getKey().value,
                                    new ArrayList<>(personIds));
                        }
                    });
        } finally {
            cursor.moveToPosition(initialPosition);
        }
    }

    /**
     * Parses the cursor and updates the cache with group records. This operation is performed
     * atomically within a single database transaction.
     *
     * @param packageName The package name of the directory provider. Must be non-null.
     * @param cursor The cursor containing the group records. Must be non-null and must contain the
     *     {@link Groups#LOOKUP_KEY} column.
     */
    @NeededForTesting
    public void cacheGroupsQueryResult(@NonNull String packageName, @Nullable Cursor cursor) {
        if (cursor == null || cursor.isClosed()) return;
        int initialPosition = cursor.getPosition();
        try {
            int groupLookupKeyIdx = cursor.getColumnIndex(Groups.LOOKUP_KEY);
            int titleIdx = cursor.getColumnIndex(Groups.DISPLAY_NAME);

            if (groupLookupKeyIdx == -1) {
                if (Log.isLoggable(TAG, Log.ERROR)) {
                    Log.e(TAG, "Cursor must contain GROUP_LOOKUP_KEY column");
                }
                return;
            }

            // Batch group insertions into a single transaction
            mAccessor.runInTransaction(
                    () -> {
                        cursor.moveToPosition(-1);
                        while (cursor.moveToNext()) {
                            String currentGroupLookupKey =
                                    getStringOrNull(cursor, groupLookupKeyIdx);
                            if (currentGroupLookupKey == null) {
                                if (Log.isLoggable(TAG, Log.WARN)) {
                                    Log.w(TAG, "Group lookup key is null in cursor");
                                }
                                continue;
                            }

                            String title = getStringOrNull(cursor, titleIdx);

                            // Write directly to DAO
                            mAccessor.upsertGroup(packageName, currentGroupLookupKey, title);
                        }
                    });
        } finally {
            cursor.moveToPosition(initialPosition);
        }
    }

    /**
     * Retrieves cached person records associated with the specified package name and query
     * parameters.
     *
     * @param packageName The package name of the directory provider. Must be non-null.
     * @param params The list of query parameters specifying query criteria (e.g., phone, email, or
     *     lookup keys). Must be non-null.
     * @return A cursor containing the cached person records, or {@code null} if there are no
     *     parameters or a cache miss occurs.
     */
    @NeededForTesting
    public @Nullable Cursor getPersonsFromCache(
            @NonNull String packageName, @NonNull List<QueryParam> params) {
        // Upstream ensures that params is not empty but checking anyway just in case.
        if (params.isEmpty()) return null;
        return mAccessor.queryPersons(packageName, params).orElse(null);
    }

    /**
     * Retrieves cached group records associated with the specified package name and query
     * parameters.
     *
     * @param packageName The package name of the directory provider. Must be non-null.
     * @param params The list of query parameters specifying query criteria. Must be non-null.
     * @return A cursor containing the cached group records, or {@code null} if there are no
     *     parameters or a cache miss occurs.
     */
    @NeededForTesting
    public @Nullable Cursor getGroupsFromCache(
            @NonNull String packageName, @NonNull List<QueryParam> params) {
        // Upstream ensures that params is not empty but checking anyway just in case.
        if (params.isEmpty()) return null;
        return mAccessor.queryGroups(packageName, params).orElse(null);
    }

    /**
     * Filters candidate person values against the local SQLite cache to return only those that are
     * not covered or whose cache record is older than {@code ttlMillis}.
     *
     * @param packageName The directory provider package name.
     * @param queryType The query selection type.
     * @param candidateValues The candidate query values.
     * @param ttlMillis The TTL in milliseconds.
     * @return A subset of {@code candidateValues} containing only those that are uncovered or
     *     expired.
     */
    @NeededForTesting
    public @NonNull List<String> filterUncoveredOrExpiredPersonQueryValues(
            @NonNull String packageName,
            @NonNull String queryType,
            @NonNull List<String> candidateValues,
            long ttlMillis) {
        return mAccessor.filterUncoveredOrExpiredPersonQueryValues(
                packageName, queryType, candidateValues, ttlMillis);
    }

    /**
     * Filters candidate group values against the local SQLite cache to return only those that are
     * not covered or whose cache record is older than {@code ttlMillis}.
     *
     * @param packageName The directory provider package name.
     * @param queryType The query selection type.
     * @param candidateValues The candidate query values.
     * @param ttlMillis The TTL in milliseconds.
     * @return A subset of {@code candidateValues} containing only those that are uncovered or
     *     expired.
     */
    @NeededForTesting
    public @NonNull List<String> filterUncoveredOrExpiredGroupQueryValues(
            @NonNull String packageName,
            @NonNull String queryType,
            @NonNull List<String> candidateValues,
            long ttlMillis) {
        return mAccessor.filterUncoveredOrExpiredGroupQueryValues(
                packageName, queryType, candidateValues, ttlMillis);
    }

    /**
     * Evicts person records and query mappings from the cache based on the specified query.
     *
     * @param packageName The package name associated with the cache entry. Must be non-null.
     * @param type The type of query identifying the records to evict. Must be one of the {@code
     *     SELECTION_TYPE_*} constants from {@link Persons.Query}.
     * @param values A list of values (e.g., phone numbers or lookup keys) identifying the records
     *     to evict.
     */
    @NeededForTesting
    public void evictPersons(
            @NonNull String packageName, @NonNull String type, @NonNull List<String> values) {
        switch (type) {
            case Persons.Query.SELECTION_TYPE_LOOKUP_KEY ->
                    mAccessor.deletePersons(packageName, values);
            case Persons.Query.SELECTION_TYPE_PHONE ->
                    mAccessor.deleteQueryEntriesAndResults(
                            packageName, Persons.Query.SELECTION_TYPE_PHONE, values);
            case Persons.Query.SELECTION_TYPE_EMAIL ->
                    mAccessor.deleteQueryEntriesAndResults(
                            packageName, Persons.Query.SELECTION_TYPE_EMAIL, values);
            case Persons.Query.SELECTION_TYPE_GROUP_LOOKUP_KEY ->
                    mAccessor.deleteQueryEntriesAndResults(
                            packageName, Persons.Query.SELECTION_TYPE_GROUP_LOOKUP_KEY, values);
            default -> {
                if (Log.isLoggable(TAG, Log.ERROR)) {
                    Log.e(TAG, "Unsupported query type: " + type);
                }
            }
        }
    }

    /**
     * Evicts group records from the cache based on the specified query.
     *
     * @param packageName The package name associated with the cache entry. Must be non-null.
     * @param type The type of query identifying the records to evict. Currently only supports
     *     {@link Groups.Query#SELECTION_TYPE_LOOKUP_KEY}.
     * @param values A list of group lookup keys identifying the records to evict.
     */
    @NeededForTesting
    public void evictGroups(
            @NonNull String packageName, @NonNull String type, @NonNull List<String> values) {
        if (Groups.Query.SELECTION_TYPE_LOOKUP_KEY.equals(type)) {
            mAccessor.deleteGroups(packageName, values);
        } else {
            if (Log.isLoggable(TAG, Log.ERROR)) {
                Log.e(TAG, "Unsupported query type: " + type);
            }
        }
    }

    /** Closes the repository and releases backing resources. */
    @NeededForTesting
    public void close() {
        mAccessor.close();
    }

    /** Internal helper class used for in-memory mapping aggregation. */
    private record QueryKey(@NonNull String type, @NonNull String value) {}
}
