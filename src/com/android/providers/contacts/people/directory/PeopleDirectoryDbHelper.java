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

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.provider.BaseColumns;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.providers.contacts.util.NeededForTesting;

/**
 * SQLiteOpenHelper for the People Directory database, which stores the directories that are
 * registered on the device.
 */
@NeededForTesting
class PeopleDirectoryDbHelper extends SQLiteOpenHelper {
    private static final String TAG = "PeopleDirectoryDbHelper";

    private static final int DATABASE_VERSION = 1;

    public static final String DATABASE_NAME = "people_directory.db";
    public static final String TABLE_NAME = "directories";

    public static final String COLUMN_ID = BaseColumns._ID;
    public static final String COLUMN_AUTHORITY = PeopleContract.Directory.DIRECTORY_AUTHORITY;
    public static final String COLUMN_PACKAGE_NAME = PeopleContract.Directory.PACKAGE_NAME;

    private static final String SQL_CREATE_DIRECTORIES_TABLE =
            "CREATE TABLE "
                    + TABLE_NAME
                    + " ("
                    + COLUMN_ID
                    + " INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + COLUMN_AUTHORITY
                    + " TEXT NOT NULL,"
                    + COLUMN_PACKAGE_NAME
                    + " TEXT NOT NULL UNIQUE"
                    + ")";

    private static final String SQL_DELETE_DIRECTORIES_TABLE = "DROP TABLE IF EXISTS " + TABLE_NAME;

    @NeededForTesting
    PeopleDirectoryDbHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        Log.i(TAG, "Creating PeopleDirectory database tables.");
        db.execSQL(SQL_CREATE_DIRECTORIES_TABLE);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        Log.e(TAG, "onUpgrade called unexpectedly: " + oldVersion + " -> " + newVersion);
        // No upgrade logic is needed as this is the first version of the database.
    }

    @Override
    public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        Log.e(TAG, "onDowngrade called unexpectedly: " + oldVersion + " -> " + newVersion);
        // No downgrade logic is needed as this is the first version of the database.
    }
}
