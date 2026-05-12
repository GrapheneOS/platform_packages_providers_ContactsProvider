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
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.MergeCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.provider.PeopleContract;
import android.provider.PeopleContract.Groups;
import android.provider.PeopleContract.Persons;
import android.util.Log;

import com.android.providers.contacts.people.core.PeopleCacheDbHelper.GroupEntry;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper.PersonEntry;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper.PersonQueryEntry;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper.PersonQueryResultEntry;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Accessor for the caching layer of People Directory query results.
 *
 * <p>This class provides a thread-safe interface for interacting with the SQLite database backing
 * the people cache. It does not know about Android framework {@link Cursor} parsing and isolates
 * all direct SQLite persistence mechanics using pre-compiled statements.
 *
 * <p>All write operations are thread-safe (synchronized) and should ideally be batched using {@link
 * #runInTransaction(Runnable)} for performance.
 */
@NeededForTesting
public class PeopleCacheAccessor {
    private static final String TAG = "PeopleCacheAccessor";
    private static final int SQLITE_MAX_PARAMS = 500;

    private static final String[] PERSON_PROJECTION = {
        PeopleContract.Persons.LOOKUP_KEY,
        PeopleContract.Persons.PHOTO_URI,
        PeopleContract.Persons.DISPLAY_NAME,
        PeopleContract.Persons.CAPABILITY,
        PeopleContract.QUERY_ARG_SELECTION_VALUE,
        PeopleContract.QUERY_ARG_SELECTION_TYPE
    };
    private static final String[] GROUP_PROJECTION = {
        PeopleContract.Groups.LOOKUP_KEY,
        PeopleContract.Groups.DISPLAY_NAME,
        PeopleContract.QUERY_ARG_SELECTION_VALUE,
        PeopleContract.QUERY_ARG_SELECTION_TYPE
    };

    // SQL Query Templates to simplify string building and improve readability
    private static final String PERSON_JOIN_QUERY_BASE =
            """
            SELECT p.%s AS %s,
                   p.%s AS %s,
                   p.%s AS %s,
                   p.%s AS %s,
                   q.%s AS "%s",
                   q.%s AS "%s"
            FROM %s q
            LEFT JOIN %s qr
              ON q.%s = qr.%s
            LEFT JOIN %s p
              ON qr.%s = p.%s
            WHERE q.%s = ?
              AND (p.%s = ? OR p.%s IS NULL)
              AND (%%s)\
            """
                    .formatted(
                            // SELECT columns
                            PersonEntry.COLUMN_NAME_LOOKUP_KEY,
                            Persons.LOOKUP_KEY,
                            PersonEntry.COLUMN_NAME_PHOTO_URI,
                            Persons.PHOTO_URI,
                            PersonEntry.COLUMN_NAME_DISPLAY_NAME,
                            Persons.DISPLAY_NAME,
                            PersonEntry.COLUMN_NAME_CAPABILITY,
                            Persons.CAPABILITY,
                            PersonQueryEntry.COLUMN_NAME_QUERY_VALUE,
                            PeopleContract.QUERY_ARG_SELECTION_VALUE,
                            PersonQueryEntry.COLUMN_NAME_QUERY_TYPE,
                            PeopleContract.QUERY_ARG_SELECTION_TYPE,
                            // FROM / JOIN tables
                            PersonQueryEntry.TABLE_NAME,
                            PersonQueryResultEntry.TABLE_NAME,
                            PersonQueryEntry._ID,
                            PersonQueryResultEntry.COLUMN_NAME_QUERY_ID,
                            PersonEntry.TABLE_NAME,
                            PersonQueryResultEntry.COLUMN_NAME_PERSON_ID,
                            PersonEntry._ID,
                            // WHERE conditions
                            PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME,
                            PersonEntry.COLUMN_NAME_PACKAGE_NAME,
                            PersonEntry.COLUMN_NAME_PACKAGE_NAME);

    private static final String PERSON_QUERY_CONDITION_TEMPLATE =
            "(q.%s = ? AND q.%s IN (%%s))"
                    .formatted(
                            PersonQueryEntry.COLUMN_NAME_QUERY_TYPE,
                            PersonQueryEntry.COLUMN_NAME_QUERY_VALUE);

    private static final String PERSON_DIRECT_QUERY_BASE =
            """
            SELECT p.%s AS %s,
                   p.%s AS %s,
                   p.%s AS %s,
                   p.%s AS %s,
                   p.%s AS "%s",
                   "%s" AS "%s"
            FROM %s p
            WHERE p.%s = ?
              AND p.%s IN (%%s)\
            """
                    .formatted(
                            // SELECT columns
                            PersonEntry.COLUMN_NAME_LOOKUP_KEY,
                            Persons.LOOKUP_KEY,
                            PersonEntry.COLUMN_NAME_PHOTO_URI,
                            Persons.PHOTO_URI,
                            PersonEntry.COLUMN_NAME_DISPLAY_NAME,
                            Persons.DISPLAY_NAME,
                            PersonEntry.COLUMN_NAME_CAPABILITY,
                            Persons.CAPABILITY,
                            PersonEntry.COLUMN_NAME_LOOKUP_KEY,
                            PeopleContract.QUERY_ARG_SELECTION_VALUE,
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                            PeopleContract.QUERY_ARG_SELECTION_TYPE,
                            // FROM
                            PersonEntry.TABLE_NAME,
                            // WHERE conditions
                            PersonEntry.COLUMN_NAME_PACKAGE_NAME,
                            PersonEntry.COLUMN_NAME_LOOKUP_KEY);

    private static final String GROUP_QUERY_BASE =
            """
            SELECT %s AS %s,
                   %s AS %s,
                   %s AS "%s",
                   ? AS "%s"
            FROM %s
            WHERE %s = ?
              AND %s IN (%%s)\
            """
                    .formatted(
                            GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY,
                            PeopleContract.Groups.LOOKUP_KEY,
                            GroupEntry.COLUMN_NAME_TITLE,
                            PeopleContract.Groups.DISPLAY_NAME,
                            GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY,
                            PeopleContract.QUERY_ARG_SELECTION_VALUE,
                            PeopleContract.QUERY_ARG_SELECTION_TYPE,
                            GroupEntry.TABLE_NAME,
                            GroupEntry.COLUMN_NAME_PACKAGE_NAME,
                            GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY);

    private final PeopleCacheDbHelper mDbHelper;

    // Pre-compiled reusable SQLiteStatements to eliminate SQL generation overhead inside loops.
    private SQLiteStatement mInsertPersonStatement;
    private SQLiteStatement mInsertGroupStatement;
    private SQLiteStatement mInsertQueryMetadataStatement;
    private SQLiteStatement mInsertQueryResultStatement;
    private SQLiteStatement mQueryPersonIdStatement;

    @NeededForTesting
    public PeopleCacheAccessor(@NonNull PeopleCacheDbHelper dbHelper) {
        mDbHelper = dbHelper;
    }

    private synchronized void ensureStatementsCompiled() {
        if (mInsertPersonStatement != null) {
            return;
        }
        SQLiteDatabase db = mDbHelper.getWritableDatabase();

        mInsertPersonStatement =
                db.compileStatement(
                        "INSERT INTO "
                                + PersonEntry.TABLE_NAME
                                + " ("
                                + PersonEntry.COLUMN_NAME_PACKAGE_NAME
                                + ", "
                                + PersonEntry.COLUMN_NAME_LOOKUP_KEY
                                + ", "
                                + PersonEntry.COLUMN_NAME_PHOTO_URI
                                + ", "
                                + PersonEntry.COLUMN_NAME_DISPLAY_NAME
                                + ", "
                                + PersonEntry.COLUMN_NAME_CAPABILITY
                                + ", "
                                + PersonEntry.COLUMN_NAME_LAST_UPDATED
                                + ") VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT("
                                + PersonEntry.COLUMN_NAME_PACKAGE_NAME
                                + ", "
                                + PersonEntry.COLUMN_NAME_LOOKUP_KEY
                                + ") DO UPDATE SET "
                                + PersonEntry.COLUMN_NAME_PHOTO_URI
                                + " = excluded."
                                + PersonEntry.COLUMN_NAME_PHOTO_URI
                                + ", "
                                + PersonEntry.COLUMN_NAME_DISPLAY_NAME
                                + " = excluded."
                                + PersonEntry.COLUMN_NAME_DISPLAY_NAME
                                + ", "
                                + PersonEntry.COLUMN_NAME_CAPABILITY
                                + " = excluded."
                                + PersonEntry.COLUMN_NAME_CAPABILITY
                                + ", "
                                + PersonEntry.COLUMN_NAME_LAST_UPDATED
                                + " = excluded."
                                + PersonEntry.COLUMN_NAME_LAST_UPDATED);

        mInsertGroupStatement =
                db.compileStatement(
                        "INSERT OR REPLACE INTO "
                                + GroupEntry.TABLE_NAME
                                + " ("
                                + GroupEntry.COLUMN_NAME_PACKAGE_NAME
                                + ", "
                                + GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY
                                + ", "
                                + GroupEntry.COLUMN_NAME_TITLE
                                + ", "
                                + GroupEntry.COLUMN_NAME_LAST_UPDATED
                                + ") VALUES (?, ?, ?, ?)");

        mInsertQueryMetadataStatement =
                db.compileStatement(
                        "INSERT OR REPLACE INTO "
                                + PersonQueryEntry.TABLE_NAME
                                + " ("
                                + PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME
                                + ", "
                                + PersonQueryEntry.COLUMN_NAME_QUERY_TYPE
                                + ", "
                                + PersonQueryEntry.COLUMN_NAME_QUERY_VALUE
                                + ", "
                                + PersonQueryEntry.COLUMN_NAME_LAST_UPDATED
                                + ") VALUES (?, ?, ?, ?)");

        mInsertQueryResultStatement =
                db.compileStatement(
                        "INSERT INTO "
                                + PersonQueryResultEntry.TABLE_NAME
                                + " ("
                                + PersonQueryResultEntry.COLUMN_NAME_QUERY_ID
                                + ", "
                                + PersonQueryResultEntry.COLUMN_NAME_PERSON_ID
                                + ") VALUES (?, ?)");

        mQueryPersonIdStatement =
                db.compileStatement(
                        "SELECT "
                                + PersonEntry._ID
                                + " FROM "
                                + PersonEntry.TABLE_NAME
                                + " WHERE "
                                + PersonEntry.COLUMN_NAME_PACKAGE_NAME
                                + " = ? AND "
                                + PersonEntry.COLUMN_NAME_LOOKUP_KEY
                                + " = ?");
    }

    /**
     * Executes a block of operations inside a single database write transaction.
     *
     * <p>This method guarantees atomic commits and ensures that database locks are released even if
     * an exception occurs within the action.
     *
     * @param action The block of operations to execute. Must be non-null.
     */
    @NeededForTesting
    public synchronized void runInTransaction(@NonNull Runnable action) {
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        db.beginTransaction();
        try {
            action.run();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /**
     * Upserts a person entry in the cache.
     *
     * <p>This method is synchronized to ensure thread safety when using shared pre-compiled
     * statements.
     *
     * @param packageName The package name of the directory provider. Must be non-null.
     * @param lookupKey The unique lookup key for the person. Must be non-null.
     * @param photoUri The URI of the person's photo. May be null.
     * @param displayName The display name of the person. May be null.
     * @param capability The capability bitmask for the person.
     * @return The unique internal ID of the person in the cache.
     */
    @NeededForTesting
    public synchronized long upsertPerson(
            @NonNull String packageName,
            @NonNull String lookupKey,
            @Nullable String photoUri,
            @Nullable String displayName,
            int capability) {
        ensureStatementsCompiled();
        mInsertPersonStatement.clearBindings();
        mInsertPersonStatement.bindString(1, packageName);
        mInsertPersonStatement.bindString(2, lookupKey);

        if (photoUri == null) mInsertPersonStatement.bindNull(3);
        else mInsertPersonStatement.bindString(3, photoUri);

        if (displayName == null) mInsertPersonStatement.bindNull(4);
        else mInsertPersonStatement.bindString(4, displayName);

        mInsertPersonStatement.bindLong(5, capability);
        mInsertPersonStatement.bindLong(6, System.currentTimeMillis());
        mInsertPersonStatement.executeInsert();

        mQueryPersonIdStatement.clearBindings();
        mQueryPersonIdStatement.bindString(1, packageName);
        mQueryPersonIdStatement.bindString(2, lookupKey);
        return mQueryPersonIdStatement.simpleQueryForLong();
    }

    /**
     * Upserts a group entry in the cache.
     *
     * <p>This method is synchronized to ensure thread safety when using shared pre-compiled
     * statements.
     *
     * @param packageName The package name of the directory provider. Must be non-null.
     * @param groupLookupKey The unique lookup key for the group. Must be non-null.
     * @param title The title of the group. May be null.
     */
    @NeededForTesting
    public synchronized void upsertGroup(
            @NonNull String packageName, @NonNull String groupLookupKey, @Nullable String title) {
        ensureStatementsCompiled();
        mInsertGroupStatement.clearBindings();
        mInsertGroupStatement.bindString(1, packageName);
        mInsertGroupStatement.bindString(2, groupLookupKey);

        if (title == null) mInsertGroupStatement.bindNull(3);
        else mInsertGroupStatement.bindString(3, title);

        mInsertGroupStatement.bindLong(4, System.currentTimeMillis());
        mInsertGroupStatement.executeInsert();
    }

    /**
     * Deletes multiple person entries by their lookup keys.
     *
     * @param packageName The package name associated with the cache entries. Must be non-null.
     * @param lookupKeys The list of lookup keys identifying the persons to delete.
     */
    @NeededForTesting
    public synchronized void deletePersons(
            @NonNull String packageName, @Nullable List<String> lookupKeys) {
        if (lookupKeys == null || lookupKeys.isEmpty()) return;

        List<String> nonNullLookupKeys = new ArrayList<>(lookupKeys);
        nonNullLookupKeys.removeIf(Objects::isNull);
        if (nonNullLookupKeys.isEmpty()) return;

        SQLiteDatabase db = mDbHelper.getWritableDatabase();

        int batchSize = SQLITE_MAX_PARAMS;
        for (int i = 0; i < nonNullLookupKeys.size(); i += batchSize) {
            List<String> subList =
                    nonNullLookupKeys.subList(i, Math.min(i + batchSize, nonNullLookupKeys.size()));

            String placeholders = String.join(",", Collections.nCopies(subList.size(), "?"));

            String selection =
                    PersonEntry.COLUMN_NAME_PACKAGE_NAME
                            + " = ? AND "
                            + PersonEntry.COLUMN_NAME_LOOKUP_KEY
                            + " IN ("
                            + placeholders
                            + ")";

            String[] selectionArgs = new String[subList.size() + 1];
            selectionArgs[0] = packageName;
            for (int j = 0; j < subList.size(); j++) {
                selectionArgs[j + 1] = subList.get(j);
            }
            db.delete(PersonEntry.TABLE_NAME, selection, selectionArgs);
        }
    }

    /**
     * Deletes multiple group entries by their group lookup keys.
     *
     * @param packageName The package name associated with the cache entries. Must be non-null.
     * @param groupLookupKeys The list of group lookup keys identifying the groups to delete.
     */
    @NeededForTesting
    public synchronized void deleteGroups(
            @NonNull String packageName, @Nullable List<String> groupLookupKeys) {
        if (groupLookupKeys == null || groupLookupKeys.isEmpty()) return;

        List<String> nonNullGroupLookupKeys = new ArrayList<>(groupLookupKeys);
        nonNullGroupLookupKeys.removeIf(Objects::isNull);
        if (nonNullGroupLookupKeys.isEmpty()) return;

        SQLiteDatabase db = mDbHelper.getWritableDatabase();

        int batchSize = SQLITE_MAX_PARAMS;
        for (int i = 0; i < nonNullGroupLookupKeys.size(); i += batchSize) {
            List<String> subList =
                    nonNullGroupLookupKeys.subList(
                            i, Math.min(i + batchSize, nonNullGroupLookupKeys.size()));

            String placeholders = String.join(",", Collections.nCopies(subList.size(), "?"));

            String selection =
                    GroupEntry.COLUMN_NAME_PACKAGE_NAME
                            + " = ? AND "
                            + GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY
                            + " IN ("
                            + placeholders
                            + ")";

            String[] selectionArgs = new String[subList.size() + 1];
            selectionArgs[0] = packageName;
            for (int j = 0; j < subList.size(); j++) {
                selectionArgs[j + 1] = subList.get(j);
            }
            db.delete(GroupEntry.TABLE_NAME, selection, selectionArgs);
        }
    }

    /**
     * Deletes multiple query definitions and their mapped results from the cache.
     *
     * <p>Note: This method only deletes from the {@code person_queries} table. The mapped results
     * in the {@code person_query_results} table are automatically removed due to the foreign key
     * constraint with {@code ON DELETE CASCADE}.
     *
     * @param packageName The package name associated with the cache entry. Must be non-null.
     * @param queryType The type of query (e.g., phone or email). Must be non-null.
     * @param queryValues The list of values searched for.
     */
    @NeededForTesting
    public synchronized void deleteQueryEntriesAndResults(
            @NonNull String packageName,
            @NonNull String queryType,
            @Nullable List<String> queryValues) {
        if (queryValues == null || queryValues.isEmpty()) return;

        List<String> nonNullQueryValues = new ArrayList<>(queryValues);
        nonNullQueryValues.removeIf(Objects::isNull);
        if (nonNullQueryValues.isEmpty()) return;

        SQLiteDatabase db = mDbHelper.getWritableDatabase();

        int batchSize = SQLITE_MAX_PARAMS;
        for (int i = 0; i < nonNullQueryValues.size(); i += batchSize) {
            List<String> subList =
                    nonNullQueryValues.subList(
                            i, Math.min(i + batchSize, nonNullQueryValues.size()));

            String placeholders = String.join(",", Collections.nCopies(subList.size(), "?"));

            String selection =
                    PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME
                            + " = ? AND "
                            + PersonQueryEntry.COLUMN_NAME_QUERY_TYPE
                            + " = ? AND "
                            + PersonQueryEntry.COLUMN_NAME_QUERY_VALUE
                            + " IN ("
                            + placeholders
                            + ")";

            String[] selectionArgs = new String[subList.size() + 2];
            selectionArgs[0] = packageName;
            selectionArgs[1] = queryType;
            for (int j = 0; j < subList.size(); j++) {
                selectionArgs[j + 2] = subList.get(j);
            }
            db.delete(PersonQueryEntry.TABLE_NAME, selection, selectionArgs);
        }
    }

    /**
     * Deletes cache entries that are older than the specified TTL.
     *
     * @param maxTtlMillis The maximum time-to-live for cache entries in milliseconds. Records older
     *     than {@code System.currentTimeMillis() - maxTtlMillis} will be deleted.
     */
    @NeededForTesting
    public synchronized void deleteOutdatedCache(long maxTtlMillis) {
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        long cutoffTime = System.currentTimeMillis() - maxTtlMillis;
        String[] selectionArgs = {String.valueOf(cutoffTime)};

        // Evict from person_queries (cascades to results)
        db.delete(
                PersonQueryEntry.TABLE_NAME,
                PersonQueryEntry.COLUMN_NAME_LAST_UPDATED + " < ?",
                selectionArgs);

        // Evict from persons
        db.delete(
                PersonEntry.TABLE_NAME,
                PersonEntry.COLUMN_NAME_LAST_UPDATED + " < ?",
                selectionArgs);

        // Evict from groups
        db.delete(
                GroupEntry.TABLE_NAME, GroupEntry.COLUMN_NAME_LAST_UPDATED + " < ?", selectionArgs);
    }

    /**
     * Saves a query mapping and its matching person results in the cache.
     *
     * <p>This method is synchronized for thread safety. It assumes it is called within a
     * transaction (via {@link #runInTransaction(Runnable)}) to ensure consistency and performance.
     *
     * @param packageName The package name associated with the cache entry. Must be non-null.
     * @param queryType The type of query (e.g., phone or email). Must be non-null.
     * @param queryValue The value searched for. Must be non-null.
     * @param personIds The list of person IDs that match this query.
     */
    @NeededForTesting
    public synchronized void upsertQueryEntryAndResult(
            @NonNull String packageName,
            @NonNull String queryType,
            @NonNull String queryValue,
            @NonNull List<Long> personIds) {
        ensureStatementsCompiled();
        // 1. Insert or Replace a query metadata entry
        mInsertQueryMetadataStatement.clearBindings();
        mInsertQueryMetadataStatement.bindString(1, packageName);
        mInsertQueryMetadataStatement.bindString(2, queryType);
        mInsertQueryMetadataStatement.bindString(3, queryValue);
        mInsertQueryMetadataStatement.bindLong(4, System.currentTimeMillis());

        long queryId;
        try {
            queryId = mInsertQueryMetadataStatement.executeInsert();
        } catch (android.database.sqlite.SQLiteException e) {
            if (Log.isLoggable(TAG, Log.ERROR)) {
                Log.e(TAG, "Failed to insert query metadata entry for query: " + queryValue, e);
            }
            return;
        }

        // 2. Insert new query results for this batch
        // Note: Cascade delete automatically removes old results when the query is replaced.
        for (Long personId : personIds) {
            mInsertQueryResultStatement.clearBindings();
            mInsertQueryResultStatement.bindLong(1, queryId);
            mInsertQueryResultStatement.bindLong(2, personId);
            mInsertQueryResultStatement.executeInsert();
        }
    }

    /**
     * Queries person records from the cache layer based on a list of parameters. Handles large
     * parameter collections by internally chunking and aggregating sub-queries.
     *
     * <p>The returned cursor should NOT be directly passed on as Ring Provider results. Further
     * processing is required to ensure that the returned cursor is closed properly, in order to
     * avoid keeping too many cursors open.
     *
     * <p>The returned cursor will contain the columns specified in {@link #PERSON_PROJECTION}. It
     * may contain rows with empty or null person profile information (e.g., null lookup key) and
     * these rows should have valid {@link PeopleContract.Persons.Query#QUERY_ARG_SELECTION_VALUE}
     * and {@link PeopleContract.Persons.Query#QUERY_ARG_SELECTION_TYPE} columns, which signifies a
     * cache hit for an empty list of matching records. For optimization, these rows are not
     * stripped, since this cursor is NOT intended to be passed on as Ring Provider results.
     *
     * @param packageName The package name of the directory provider. Must be non-null.
     * @param params The list of query parameters specifying selection types and lookup criteria.
     * @return An Optional containing a cursor pointing to matching person records. An empty
     *     Optional signifies a cache miss.
     */
    @NeededForTesting
    public @NonNull Optional<Cursor> queryPersons(
            @NonNull String packageName, @NonNull List<QueryParam> params) {
        if (params.isEmpty()) {
            return Optional.of(new MatrixCursor(PERSON_PROJECTION));
        }

        List<List<QueryParam>> chunks =
                PeopleCacheBatchHelper.chunkParams(params, SQLITE_MAX_PARAMS);
        List<Cursor> componentCursors = new ArrayList<>();
        try {
            chunks.forEach(chunk -> componentCursors.add(queryPersonsBatch(packageName, chunk)));
            Cursor rawMerged = new MergeCursor(componentCursors.toArray(new Cursor[0]));

            if (!validatePersonCacheResults(rawMerged, params)) {
                rawMerged.close();
                return Optional.empty();
            }

            return Optional.of(rawMerged);
        } catch (Exception e) {
            for (Cursor opened : componentCursors) {
                opened.close();
            }
            throw e;
        }
    }

    private @NonNull Cursor queryPersonsBatch(
            @NonNull String packageName, @NonNull List<QueryParam> paramChunk) {
        List<String> bindArgs = new ArrayList<>();
        String finalSql = buildPersonQuerySql(packageName, paramChunk, bindArgs);
        if (finalSql == null || finalSql.isEmpty()) {
            return new MatrixCursor(PERSON_PROJECTION);
        }
        SQLiteDatabase db = mDbHelper.getReadableDatabase();
        return db.rawQuery(finalSql, bindArgs.toArray(new String[0]));
    }

    /**
     * Builds the SQL string to query persons from the cache.
     *
     * <p>Note: If any entries in {@code params} have an empty {@code values()} list, this function
     * will either return a malformed SQL string containing an empty "IN ()" syntax error (for
     * standard phone/email types) or return {@code null} (if all params are lookup keys with empty
     * values). Therefore, callers should handle this case to avoid runtime errors.
     */
    private @Nullable String buildPersonQuerySql(
            @NonNull String packageName,
            @NonNull List<QueryParam> params,
            @NonNull List<String> bindArgs) {

        // Pick up the "lookup_key" queries in a separate list because they are queried directly
        // from persons table, while the other queries are queried from the person_queries table.
        List<String> lookupKeys = new ArrayList<>();
        List<QueryParam> joinedTablesQueryParams = new ArrayList<>();
        for (QueryParam param : params) {
            if (PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY.equals(param.type())) {
                lookupKeys.addAll(param.values());
            } else {
                joinedTablesQueryParams.add(param);
            }
        }

        StringBuilder joinedTablesSql = new StringBuilder();
        if (!joinedTablesQueryParams.isEmpty()) {
            StringBuilder conditionsListSql = new StringBuilder();
            for (int i = 0; i < joinedTablesQueryParams.size(); i++) {
                QueryParam param = joinedTablesQueryParams.get(i);
                if (i > 0) conditionsListSql.append(" OR ");
                String placeholders =
                        String.join(",", Collections.nCopies(param.values().size(), "?"));
                conditionsListSql.append(PERSON_QUERY_CONDITION_TEMPLATE.formatted(placeholders));
            }

            joinedTablesSql.append(PERSON_JOIN_QUERY_BASE.formatted(conditionsListSql.toString()));

            bindArgs.add(packageName);
            bindArgs.add(packageName);
            for (QueryParam param : joinedTablesQueryParams) {
                bindArgs.add(param.type());
                bindArgs.addAll(param.values());
            }
        }

        StringBuilder personsTableSql = new StringBuilder();
        if (!lookupKeys.isEmpty()) {
            String placeholders = String.join(",", Collections.nCopies(lookupKeys.size(), "?"));
            personsTableSql.append(PERSON_DIRECT_QUERY_BASE.formatted(placeholders));

            bindArgs.add(packageName);
            bindArgs.addAll(lookupKeys);
        }

        if (joinedTablesSql.length() > 0 && personsTableSql.length() > 0) {
            return joinedTablesSql.toString() + " UNION ALL " + personsTableSql.toString();
        } else if (joinedTablesSql.length() > 0) {
            return joinedTablesSql.toString();
        } else if (personsTableSql.length() > 0) {
            return personsTableSql.toString();
        } else {
            return null;
        }
    }

    /**
     * Queries group records from the cache layer based on a list of parameters. Handles large
     * parameter collections by internally chunking and aggregating sub-queries.
     *
     * <p>The returned cursor should NOT be directly passed on as Ring Provider results. Further
     * processing is required to ensure that the returned cursor is closed properly, in order to
     * avoid keeping too many cursors open.
     *
     * <p>The returned cursor will contain the columns specified in {@link #GROUP_PROJECTION}.
     *
     * @param packageName The package name of the directory provider. Must be non-null.
     * @param params The list of query parameters specifying lookup group criteria.
     * @return An Optional containing a cursor pointing to matching group records. An empty Optional
     *     signifies a cache miss.
     */
    @NeededForTesting
    public @NonNull Optional<Cursor> queryGroups(
            @NonNull String packageName, @NonNull List<QueryParam> params) {
        if (params.isEmpty()) {
            return Optional.of(new MatrixCursor(GROUP_PROJECTION));
        }

        List<List<QueryParam>> chunks =
                PeopleCacheBatchHelper.chunkParams(params, SQLITE_MAX_PARAMS);
        List<Cursor> componentCursors = new ArrayList<>();
        try {
            chunks.forEach(chunk -> componentCursors.add(queryGroupsBatch(packageName, chunk)));

            Cursor rawMerged = new MergeCursor(componentCursors.toArray(new Cursor[0]));
            if (!validateGroupCacheResults(rawMerged, params)) {
                rawMerged.close();
                return Optional.empty();
            }

            return Optional.of(rawMerged);
        } catch (Exception e) {
            for (Cursor opened : componentCursors) {
                opened.close();
            }
            throw e;
        }
    }

    private @NonNull Cursor queryGroupsBatch(
            @NonNull String packageName, @NonNull List<QueryParam> paramChunk) {
        List<String> bindArgs = new ArrayList<>();
        String sql = buildGroupQuerySql(packageName, paramChunk, bindArgs);
        if (sql == null || sql.isEmpty()) {
            return new MatrixCursor(GROUP_PROJECTION);
        }

        SQLiteDatabase db = mDbHelper.getReadableDatabase();
        return db.rawQuery(sql, bindArgs.toArray(new String[0]));
    }

    /**
     * Builds the SQL string to query groups from the cache.
     *
     * <p>Note: If all aggregated lookup keys from {@code params} are empty, this method returns
     * {@code null}.
     */
    private @Nullable String buildGroupQuerySql(
            @NonNull String packageName,
            @NonNull List<QueryParam> params,
            @NonNull List<String> bindArgs) {
        List<String> groupLookupKeys = new ArrayList<>();
        for (QueryParam param : params) {
            groupLookupKeys.addAll(param.values());
        }

        if (groupLookupKeys.isEmpty()) {
            return null;
        }

        String placeholders = String.join(",", Collections.nCopies(groupLookupKeys.size(), "?"));
        String sql = GROUP_QUERY_BASE.formatted(placeholders);

        bindArgs.add(PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY);
        bindArgs.add(packageName);
        bindArgs.addAll(groupLookupKeys);

        return sql;
    }

    /** Closes the pre-compiled statements to prevent low-level memory leaks. */
    @NeededForTesting
    public synchronized void close() {
        if (mInsertPersonStatement != null) mInsertPersonStatement.close();
        if (mInsertGroupStatement != null) mInsertGroupStatement.close();
        if (mInsertQueryMetadataStatement != null) mInsertQueryMetadataStatement.close();
        if (mInsertQueryResultStatement != null) mInsertQueryResultStatement.close();
        if (mQueryPersonIdStatement != null) mQueryPersonIdStatement.close();
    }

    private boolean validatePersonCacheResults(
            @NonNull Cursor cursor, @NonNull List<QueryParam> params) {
        record Selection(String type, String value) {}

        int valIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE);
        int typeIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE);

        Set<Selection> foundSelections = new HashSet<>();
        int initialPos = cursor.getPosition();
        cursor.moveToPosition(-1);
        while (cursor.moveToNext()) {
            if (valIdx != -1
                    && typeIdx != -1
                    && !cursor.isNull(valIdx)
                    && !cursor.isNull(typeIdx)) {
                foundSelections.add(
                        new Selection(cursor.getString(typeIdx), cursor.getString(valIdx)));
            }
        }
        cursor.moveToPosition(initialPos);

        Set<Selection> requestedSelections =
                params.stream()
                        .flatMap(p -> p.values().stream().map(val -> new Selection(p.type(), val)))
                        .collect(Collectors.toSet());

        return foundSelections.containsAll(requestedSelections);
    }

    private boolean validateGroupCacheResults(
            @NonNull Cursor cursor, @NonNull List<QueryParam> params) {
        // We could use a similar implementation as the "person" validatePersonCacheResults, but
        // this simpler approach is easier because lookup keys are the only query mechanism for
        // groups.
        int keyIdx = cursor.getColumnIndex(PeopleContract.Groups.LOOKUP_KEY);

        Set<String> foundKeys = new HashSet<>();
        int initialPos = cursor.getPosition();
        cursor.moveToPosition(-1);
        while (cursor.moveToNext()) {
            if (keyIdx != -1 && !cursor.isNull(keyIdx)) {
                foundKeys.add(cursor.getString(keyIdx));
            }
        }
        cursor.moveToPosition(initialPos);

        Set<String> requestedKeys = new HashSet<>();
        for (QueryParam param : params) {
            requestedKeys.addAll(param.values());
        }
        return foundKeys.containsAll(requestedKeys);
    }
}
