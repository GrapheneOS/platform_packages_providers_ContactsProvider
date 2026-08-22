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
package com.android.providers.contacts.people.directory;

import android.annotation.NonNull;
import android.content.ContentValues;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import com.android.providers.contacts.util.NeededForTesting;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Data access object for reading and writing to the SQLite index of People Directories.
 *
 * <p>The SQLite database reflects the most recent state of registered People Directory providers on
 * the device.
 */
@NeededForTesting
class PeopleDirectoryDao {

    private static final String TAG = "PeopleDirectoryDao";

    private final PeopleDirectoryDbHelper mDbHelper;

    @NeededForTesting
    PeopleDirectoryDao(PeopleDirectoryDbHelper dbHelper) {
        mDbHelper = dbHelper;
    }

    /**
     * Replaces all existing directories in the database with the given list of providers.
     *
     * <p>This performs a full replacement by deleting all existing directories and inserting the
     * new ones.
     *
     * @param providers The list of {@link ProviderInfo} representing the new directories.
     */
    void replaceAllDirectories(@NonNull List<ProviderInfo> providers) {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "replaceAllDirectories with " + providers.size() + " providers.");
        }
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        db.beginTransaction();
        try {
            // Delete all existing directories
            db.delete(PeopleDirectoryDbHelper.TABLE_NAME, null, null);

            // Insert new directories
            for (ProviderInfo provider : providers) {
                ContentValues values = new ContentValues();
                values.put(PeopleDirectoryDbHelper.COLUMN_AUTHORITY, provider.authority);
                values.put(PeopleDirectoryDbHelper.COLUMN_PACKAGE_NAME, provider.packageName);
                db.insert(PeopleDirectoryDbHelper.TABLE_NAME, null, values);
            }

            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /**
     * Queries the directories table.
     *
     * @param projection The columns to return.
     * @return A {@link Cursor} containing the query results.
     */
    Cursor queryDirectoriesTable(String[] projection) {
        SQLiteDatabase db = mDbHelper.getReadableDatabase();
        return db.query(
                PeopleDirectoryDbHelper.TABLE_NAME,
                projection,
                null,
                null,
                null,
                null,
                PeopleDirectoryDbHelper.COLUMN_ID + " ASC");
    }

    /**
     * Gets the directory info for a collection of package names.
     *
     * @param packageNames The collection of package names to filter by.
     * @return A list of {@link PeopleDirectoryInfo} matching the given package names.
     */
    List<PeopleDirectoryInfo> getDirectoryInfos(Collection<String> packageNames) {
        List<PeopleDirectoryInfo> list = new ArrayList<>();
        if (packageNames == null || packageNames.isEmpty()) {
            return list;
        }
        SQLiteDatabase db = mDbHelper.getReadableDatabase();

        StringBuilder selection =
                new StringBuilder(PeopleDirectoryDbHelper.COLUMN_PACKAGE_NAME + " IN (");
        for (int i = 0; i < packageNames.size(); i++) {
            selection.append("?");
            if (i < packageNames.size() - 1) {
                selection.append(",");
            }
        }
        selection.append(")");

        String[] selectionArgs = packageNames.toArray(new String[0]);

        try (Cursor cursor =
                db.query(
                        PeopleDirectoryDbHelper.TABLE_NAME,
                        /* columns= */ null,
                        selection.toString(),
                        selectionArgs,
                        /* groupBy= */ null,
                        null,
                        null)) {
            while (cursor.moveToNext()) {
                list.add(toPeopleDirectoryInfo(cursor));
            }
        }
        return list;
    }

    /**
     * Gets all directory info from the database.
     *
     * @return A list of all {@link PeopleDirectoryInfo} in the database.
     */
    List<PeopleDirectoryInfo> getDirectoryInfos() {
        List<PeopleDirectoryInfo> list = new ArrayList<>();
        SQLiteDatabase db = mDbHelper.getReadableDatabase();
        try (Cursor cursor =
                db.query(PeopleDirectoryDbHelper.TABLE_NAME, null, null, null, null, null, null)) {
            while (cursor.moveToNext()) {
                list.add(toPeopleDirectoryInfo(cursor));
            }
        }
        return list;
    }

    private PeopleDirectoryInfo toPeopleDirectoryInfo(Cursor cursor) {
        long id = cursor.getLong(cursor.getColumnIndexOrThrow(PeopleDirectoryDbHelper.COLUMN_ID));
        String authority =
                cursor.getString(
                        cursor.getColumnIndexOrThrow(PeopleDirectoryDbHelper.COLUMN_AUTHORITY));
        String packageName =
                cursor.getString(
                        cursor.getColumnIndexOrThrow(PeopleDirectoryDbHelper.COLUMN_PACKAGE_NAME));
        return new PeopleDirectoryInfo(id, authority, packageName);
    }
}
