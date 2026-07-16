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
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.providers.contacts.people.core.PeopleCacheDbHelper.GroupEntry;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper.GroupQueryEntry;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper.PersonEntry;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper.PersonQueryEntry;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper.PersonQueryResultEntry;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Low-level engine handling pre-compiled SQLite statement bindings and SQL query building. */
@NeededForTesting
class PeopleCacheStatementHelper {
    private static final String TAG = "PeopleCacheStmtHelper";
    private static final int SQLITE_MAX_BATCH_SIZE = 450;
    private final PeopleCacheDbHelper mDbHelper;

    private SQLiteStatement mInsertPersonStatement;
    private SQLiteStatement mInsertGroupStatement;
    private SQLiteStatement mInsertPersonQueryMetadataStatement;
    private SQLiteStatement mInsertQueryResultStatement;
    private SQLiteStatement mQueryPersonIdStatement;
    private SQLiteStatement mInsertGroupQueryMetadataStatement;

    public PeopleCacheStatementHelper(@NonNull PeopleCacheDbHelper dbHelper) {
        mDbHelper = dbHelper;
    }

    private synchronized void ensureStatementsCompiled() {
        if (mInsertPersonStatement != null) return;
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        mInsertPersonStatement = db.compileStatement(
                "INSERT INTO " + PersonEntry.TABLE_NAME + " ("
                + PersonEntry.COLUMN_NAME_PACKAGE_NAME + ", "
                + PersonEntry.COLUMN_NAME_LOOKUP_KEY + ", "
                + PersonEntry.COLUMN_NAME_PHOTO_URI + ", "
                + PersonEntry.COLUMN_NAME_DISPLAY_NAME + ", "
                + PersonEntry.COLUMN_NAME_CAPABILITY + ", "
                + PersonEntry.COLUMN_NAME_IS_KNOWN + ", "
                + PersonEntry.COLUMN_NAME_LAST_UPDATED
                + ") VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT("
                + PersonEntry.COLUMN_NAME_PACKAGE_NAME + ", "
                + PersonEntry.COLUMN_NAME_LOOKUP_KEY
                + ") DO UPDATE SET "
                + PersonEntry.COLUMN_NAME_PHOTO_URI + " = excluded."
                + PersonEntry.COLUMN_NAME_PHOTO_URI + ", "
                + PersonEntry.COLUMN_NAME_DISPLAY_NAME + " = excluded."
                + PersonEntry.COLUMN_NAME_DISPLAY_NAME + ", "
                + PersonEntry.COLUMN_NAME_CAPABILITY + " = excluded."
                + PersonEntry.COLUMN_NAME_CAPABILITY + ", "
                + PersonEntry.COLUMN_NAME_IS_KNOWN + " = excluded."
                + PersonEntry.COLUMN_NAME_IS_KNOWN + ", "
                + PersonEntry.COLUMN_NAME_LAST_UPDATED + " = excluded."
                + PersonEntry.COLUMN_NAME_LAST_UPDATED
        );
        mInsertGroupStatement = db.compileStatement(
                "INSERT OR REPLACE INTO " + GroupEntry.TABLE_NAME + " ("
                + GroupEntry.COLUMN_NAME_PACKAGE_NAME + ", "
                + GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY + ", "
                + GroupEntry.COLUMN_NAME_TITLE + ", "
                + GroupEntry.COLUMN_NAME_LAST_UPDATED
                + ") VALUES (?, ?, ?, ?)"
        );
        mInsertPersonQueryMetadataStatement = db.compileStatement(
                "INSERT OR REPLACE INTO " + PersonQueryEntry.TABLE_NAME + " ("
                + PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME + ", "
                + PersonQueryEntry.COLUMN_NAME_QUERY_TYPE + ", "
                + PersonQueryEntry.COLUMN_NAME_QUERY_VALUE + ", "
                + PersonQueryEntry.COLUMN_NAME_LAST_UPDATED
                + ") VALUES (?, ?, ?, ?)"
        );
        mInsertGroupQueryMetadataStatement = db.compileStatement(
                "INSERT OR REPLACE INTO " + GroupQueryEntry.TABLE_NAME + " ("
                + GroupQueryEntry.COLUMN_NAME_PACKAGE_NAME + ", "
                + GroupQueryEntry.COLUMN_NAME_QUERY_TYPE + ", "
                + GroupQueryEntry.COLUMN_NAME_QUERY_VALUE + ", "
                + GroupQueryEntry.COLUMN_NAME_LAST_UPDATED
                + ") VALUES (?, ?, ?, ?)"
        );
        mInsertQueryResultStatement = db.compileStatement(
                "INSERT INTO " + PersonQueryResultEntry.TABLE_NAME + " ("
                + PersonQueryResultEntry.COLUMN_NAME_QUERY_ID + ", "
                + PersonQueryResultEntry.COLUMN_NAME_PERSON_ID
                + ") VALUES (?, ?)"
        );
        mQueryPersonIdStatement = db.compileStatement(
                "SELECT " + PersonEntry._ID + " FROM " + PersonEntry.TABLE_NAME
                + " WHERE " + PersonEntry.COLUMN_NAME_PACKAGE_NAME + " = ? AND "
                + PersonEntry.COLUMN_NAME_LOOKUP_KEY + " = ?"
        );
    }

    /**
     * Inserts or updates a person row in the database.
     *
     * @return the row ID of the inserted or updated person.
     */
    public synchronized long upsertPersonRow(
            @NonNull String packageName, @NonNull String lookupKey,
            @Nullable String photoUri, @Nullable String displayName,
            int capability, boolean isKnown, long lastUpdated) {
        ensureStatementsCompiled();
        mInsertPersonStatement.clearBindings();
        mInsertPersonStatement.bindString(1, packageName);
        mInsertPersonStatement.bindString(2, lookupKey);
        if (photoUri == null) {
            mInsertPersonStatement.bindNull(3);
        } else {
            mInsertPersonStatement.bindString(3, photoUri);
        }
        if (displayName == null) {
            mInsertPersonStatement.bindNull(4);
        } else {
            mInsertPersonStatement.bindString(4, displayName);
        }
        mInsertPersonStatement.bindLong(5, capability);
        mInsertPersonStatement.bindLong(6, isKnown ? 1 : 0);
        mInsertPersonStatement.bindLong(7, lastUpdated);
        mInsertPersonStatement.executeInsert();

        mQueryPersonIdStatement.clearBindings();
        mQueryPersonIdStatement.bindString(1, packageName);
        mQueryPersonIdStatement.bindString(2, lookupKey);
        return mQueryPersonIdStatement.simpleQueryForLong();
    }

    /** Inserts or updates a group row in the database. */
    public synchronized void upsertGroupRow(
            @NonNull String packageName, @NonNull String groupLookupKey,
            @Nullable String title, long lastUpdated) {
        ensureStatementsCompiled();
        mInsertGroupStatement.clearBindings();
        mInsertGroupStatement.bindString(1, packageName);
        mInsertGroupStatement.bindString(2, groupLookupKey);
        if (title == null) {
            mInsertGroupStatement.bindNull(3);
        } else {
            mInsertGroupStatement.bindString(3, title);
        }
        mInsertGroupStatement.bindLong(4, lastUpdated);
        mInsertGroupStatement.executeInsert();
    }

    /** Inserts a query entry and maps it to the associated person IDs in the database. */
    public synchronized void upsertPersonQueryEntryAndResultRow(
            @NonNull String packageName, @NonNull String queryType,
            @NonNull String queryValue, @NonNull List<Long> personIds, long lastUpdated) {
        ensureStatementsCompiled();
        mInsertPersonQueryMetadataStatement.clearBindings();
        mInsertPersonQueryMetadataStatement.bindString(1, packageName);
        mInsertPersonQueryMetadataStatement.bindString(2, queryType);
        mInsertPersonQueryMetadataStatement.bindString(3, queryValue);
        mInsertPersonQueryMetadataStatement.bindLong(4, lastUpdated);

        long queryId;
        try {
            queryId = mInsertPersonQueryMetadataStatement.executeInsert();
        } catch (android.database.sqlite.SQLiteException e) {
            if (Log.isLoggable(TAG, Log.ERROR)) {
                Log.e(TAG, "Failed to insert query entry: " + queryValue, e);
            }
            return;
        }

        for (Long personId : personIds) {
            mInsertQueryResultStatement.clearBindings();
            mInsertQueryResultStatement.bindLong(1, queryId);
            mInsertQueryResultStatement.bindLong(2, personId);
            mInsertQueryResultStatement.executeInsert();
        }
    }

    /** Inserts a group query entry in the database. */
    public synchronized void upsertGroupQueryEntryRow(
            @NonNull String packageName, @NonNull String queryType,
            @NonNull String queryValue, long lastUpdated) {
        ensureStatementsCompiled();
        mInsertGroupQueryMetadataStatement.clearBindings();
        mInsertGroupQueryMetadataStatement.bindString(1, packageName);
        mInsertGroupQueryMetadataStatement.bindString(2, queryType);
        mInsertGroupQueryMetadataStatement.bindString(3, queryValue);
        mInsertGroupQueryMetadataStatement.bindLong(4, lastUpdated);
        try {
            mInsertGroupQueryMetadataStatement.executeInsert();
        } catch (android.database.sqlite.SQLiteException e) {
            if (Log.isLoggable(TAG, Log.ERROR)) {
                Log.e(TAG, "Failed to insert group query entry: " + queryValue, e);
            }
        }
    }

    /** Deletes rows from a table in batches to avoid SQLite parameter limits. */
    public synchronized void deleteBatch(
            @NonNull String table, @NonNull String pkgCol, @NonNull String valCol,
            @NonNull String pkg, @Nullable List<String> vals) {
        if (vals == null || vals.isEmpty()) return;
        List<String> nonNullVals = vals.stream().filter(Objects::nonNull).toList();
        if (nonNullVals.isEmpty()) return;

        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        for (int i = 0; i < nonNullVals.size(); i += SQLITE_MAX_BATCH_SIZE) {
            List<String> subList = nonNullVals.subList(
                    i, Math.min(i + SQLITE_MAX_BATCH_SIZE, nonNullVals.size()));
            String placeholders = String.join(",", Collections.nCopies(subList.size(), "?"));
            String selection = pkgCol + " = ? AND " + valCol + " IN (" + placeholders + ")";
            String[] selectionArgs = new String[subList.size() + 1];
            selectionArgs[0] = pkg;
            for (int j = 0; j < subList.size(); j++) selectionArgs[j + 1] = subList.get(j);
            db.delete(table, selection, selectionArgs);
        }
    }

    /** Deletes query entries from a table in batches. */
    public synchronized void deleteQueryEntries(
            @NonNull String table, @NonNull String pkgCol, @NonNull String typeCol,
            @NonNull String valCol, @NonNull String pkg, @NonNull String type,
            @Nullable List<String> vals) {
        if (vals == null || vals.isEmpty()) return;
        List<String> nonNullVals = vals.stream().filter(Objects::nonNull).toList();
        if (nonNullVals.isEmpty()) return;

        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        for (int i = 0; i < nonNullVals.size(); i += SQLITE_MAX_BATCH_SIZE) {
            List<String> subList = nonNullVals.subList(
                    i, Math.min(i + SQLITE_MAX_BATCH_SIZE, nonNullVals.size()));
            String placeholders = String.join(",", Collections.nCopies(subList.size(), "?"));
            String selection = pkgCol + " = ? AND " + typeCol + " = ? AND " + valCol
                    + " IN (" + placeholders + ")";
            String[] selectionArgs = new String[subList.size() + 2];
            selectionArgs[0] = pkg;
            selectionArgs[1] = type;
            for (int j = 0; j < subList.size(); j++) {
                selectionArgs[j + 2] = subList.get(j);
            }
            db.delete(table, selection, selectionArgs);
        }
    }

    /** Builds the SQL selection clause and populates selection arguments for a query. */
    public @Nullable String buildQuerySelection(
            @NonNull String packageName, @NonNull List<QueryParam> params,
            @NonNull List<String> selectionArgs) {
        if (params.isEmpty()) return null;
        selectionArgs.add(packageName);
        StringBuilder selection = new StringBuilder();
        selection.append("\"").append(PeopleContract.Directory.PACKAGE_NAME).append("\" = ? AND (");
        for (int i = 0; i < params.size(); i++) {
            QueryParam param = params.get(i);
            if (i > 0) selection.append(" OR ");
            String placeholders = String.join(",", Collections.nCopies(param.values().size(), "?"));
            selection.append("(\"").append(PeopleContract.QUERY_ARG_SELECTION_TYPE)
                    .append("\" = ? AND \"").append(PeopleContract.QUERY_ARG_SELECTION_VALUE)
                    .append("\" IN (").append(placeholders).append("))");
            selectionArgs.add(param.type());
            selectionArgs.addAll(param.values());
        }
        selection.append(")");
        return selection.toString();
    }

    /** Closes all pre-compiled statements. */
    public synchronized void close() {
        if (mInsertPersonStatement != null) {
            mInsertPersonStatement.close();
        }
        if (mInsertGroupStatement != null) {
            mInsertGroupStatement.close();
        }
        if (mInsertPersonQueryMetadataStatement != null) {
            mInsertPersonQueryMetadataStatement.close();
        }
        if (mInsertQueryResultStatement != null) {
            mInsertQueryResultStatement.close();
        }
        if (mQueryPersonIdStatement != null) {
            mQueryPersonIdStatement.close();
        }
        if (mInsertGroupQueryMetadataStatement != null) {
            mInsertGroupQueryMetadataStatement.close();
        }
    }
}
