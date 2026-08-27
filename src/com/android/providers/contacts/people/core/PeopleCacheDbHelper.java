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
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.provider.BaseColumns;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.internal.annotations.VisibleForTesting;
import com.android.providers.contacts.util.NeededForTesting;

/** Database helper for the caching layer of People Directory query results. */
@NeededForTesting
public class PeopleCacheDbHelper extends SQLiteOpenHelper {
    private static final String TAG = "PeopleCacheDbHelper";

    public static final int DATABASE_VERSION = 5;
    public static final String DATABASE_NAME = "people_cache.db";
    public static final String PERSON_CACHE_VIEW_NAME = "person_cache_view";
    public static final String GROUP_CACHE_VIEW_NAME = "group_cache_view";

    /**
     * Schema definition for the "persons" table. This table stores the profile data of cached
     * persons.
     */
    @NeededForTesting
    public static final class PersonEntry implements BaseColumns {
        public static final String TABLE_NAME = "persons";

        public static final String COLUMN_NAME_PACKAGE_NAME = "package_name";
        public static final String COLUMN_NAME_LOOKUP_KEY = "lookup_key";
        public static final String COLUMN_NAME_PHOTO_URI = "photo_uri";
        public static final String COLUMN_NAME_DISPLAY_NAME = "display_name";
        public static final String COLUMN_NAME_CAPABILITY = "capability";
        public static final String COLUMN_NAME_IS_KNOWN = "is_known";
        public static final String COLUMN_NAME_LAST_UPDATED = "last_updated";
    }

    /**
     * Schema definition for the "person_queries" table. This table stores the metadata for queries
     * (e.g., phone number searches) performed against directory providers.
     */
    @NeededForTesting
    public static final class PersonQueryEntry implements BaseColumns {
        public static final String TABLE_NAME = "person_queries";

        public static final String COLUMN_NAME_PACKAGE_NAME = "package_name";
        public static final String COLUMN_NAME_QUERY_TYPE = "query_type";
        public static final String COLUMN_NAME_QUERY_VALUE = "query_value";
        public static final String COLUMN_NAME_LAST_UPDATED = "last_updated";
    }

    /**
     * Schema definition for the "person_query_results" table. This table maps queries to the
     * persons that matched them.
     */
    @NeededForTesting
    public static final class PersonQueryResultEntry implements BaseColumns {
        public static final String TABLE_NAME = "person_query_results";

        public static final String COLUMN_NAME_QUERY_ID = "query_id";
        public static final String COLUMN_NAME_PERSON_ID = "person_id";
    }

    /** Schema definition for the "groups" table. This table stores cached group records. */
    @NeededForTesting
    public static final class GroupEntry implements BaseColumns {
        public static final String TABLE_NAME = "groups";

        public static final String COLUMN_NAME_PACKAGE_NAME = "package_name";
        public static final String COLUMN_NAME_GROUP_LOOKUP_KEY = "group_lookup_key";
        public static final String COLUMN_NAME_TITLE = "title";
        public static final String COLUMN_NAME_LAST_UPDATED = "last_updated";
    }

    /**
     * Schema definition for the "group_queries" table. This table stores metadata for queries
     * performed against directory providers for groups.
     */
    @NeededForTesting
    public static final class GroupQueryEntry implements BaseColumns {
        public static final String TABLE_NAME = "group_queries";

        public static final String COLUMN_NAME_PACKAGE_NAME = "package_name";
        public static final String COLUMN_NAME_QUERY_TYPE = "query_type";
        public static final String COLUMN_NAME_QUERY_VALUE = "query_value";
        public static final String COLUMN_NAME_LAST_UPDATED = "last_updated";
    }

    private static final String SQL_CREATE_PERSONS_TABLE =
            "CREATE TABLE "
                    + PersonEntry.TABLE_NAME
                    + " ("
                    + PersonEntry._ID
                    + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + PersonEntry.COLUMN_NAME_PACKAGE_NAME
                    + " TEXT NOT NULL, "
                    + PersonEntry.COLUMN_NAME_LOOKUP_KEY
                    + " TEXT NOT NULL, "
                    + PersonEntry.COLUMN_NAME_PHOTO_URI
                    + " TEXT, "
                    + PersonEntry.COLUMN_NAME_DISPLAY_NAME
                    + " TEXT, "
                    + PersonEntry.COLUMN_NAME_CAPABILITY
                    + " INTEGER, "
                    + PersonEntry.COLUMN_NAME_IS_KNOWN
                    + " INTEGER DEFAULT 0, "
                    + PersonEntry.COLUMN_NAME_LAST_UPDATED
                    + " INTEGER, "
                    + "UNIQUE ("
                    + PersonEntry.COLUMN_NAME_PACKAGE_NAME
                    + ", "
                    + PersonEntry.COLUMN_NAME_LOOKUP_KEY
                    + ")"
                    + ")";

    private static final String SQL_CREATE_GROUPS_TABLE =
            "CREATE TABLE "
                    + GroupEntry.TABLE_NAME
                    + " ("
                    + GroupEntry.COLUMN_NAME_PACKAGE_NAME
                    + " TEXT NOT NULL, "
                    + GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY
                    + " TEXT NOT NULL, "
                    + GroupEntry.COLUMN_NAME_TITLE
                    + " TEXT, "
                    + GroupEntry.COLUMN_NAME_LAST_UPDATED
                    + " INTEGER, "
                    + "PRIMARY KEY ("
                    + GroupEntry.COLUMN_NAME_PACKAGE_NAME
                    + ", "
                    + GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY
                    + ")"
                    + ")";

    /**
     * Stores all person queries (phone, email, etc.), except for lookup key queries that have
     * non-empty cache hits because they can be found from the {@link PersonEntry.TABLE_NAME}
     * directly. This means empty cache hits for lookup key queries are still stored in this table.
     */
    private static final String SQL_CREATE_PERSON_QUERIES_TABLE =
            "CREATE TABLE "
                    + PersonQueryEntry.TABLE_NAME
                    + " ("
                    + PersonQueryEntry._ID
                    + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME
                    + " TEXT NOT NULL, "
                    + PersonQueryEntry.COLUMN_NAME_QUERY_TYPE
                    + " TEXT NOT NULL, "
                    + PersonQueryEntry.COLUMN_NAME_QUERY_VALUE
                    + " TEXT NOT NULL, "
                    + PersonQueryEntry.COLUMN_NAME_LAST_UPDATED
                    + " INTEGER, "
                    + "UNIQUE ("
                    + PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME
                    + ", "
                    + PersonQueryEntry.COLUMN_NAME_QUERY_TYPE
                    + ", "
                    + PersonQueryEntry.COLUMN_NAME_QUERY_VALUE
                    + ")"
                    + ")";

    private static final String SQL_CREATE_PERSON_QUERY_RESULTS_TABLE =
            "CREATE TABLE "
                    + PersonQueryResultEntry.TABLE_NAME
                    + " ("
                    + PersonQueryResultEntry.COLUMN_NAME_QUERY_ID
                    + " INTEGER NOT NULL, "
                    + PersonQueryResultEntry.COLUMN_NAME_PERSON_ID
                    + " INTEGER NOT NULL, "
                    + "PRIMARY KEY ("
                    + PersonQueryResultEntry.COLUMN_NAME_QUERY_ID
                    + ", "
                    + PersonQueryResultEntry.COLUMN_NAME_PERSON_ID
                    + "), "
                    + "FOREIGN KEY ("
                    + PersonQueryResultEntry.COLUMN_NAME_QUERY_ID
                    + ") REFERENCES "
                    + PersonQueryEntry.TABLE_NAME
                    + "("
                    + PersonQueryEntry._ID
                    + ") ON DELETE CASCADE, "
                    + "FOREIGN KEY ("
                    + PersonQueryResultEntry.COLUMN_NAME_PERSON_ID
                    + ") REFERENCES "
                    + PersonEntry.TABLE_NAME
                    + "("
                    + PersonEntry._ID
                    + ") ON DELETE CASCADE"
                    + ")";

    /**
     * Stores all group queries, except for lookup key queries that have non-empty cache hits
     * because they can be found from the {@link GroupEntry.TABLE_NAME} directly. This means empty
     * cache hits for lookup key queries are still stored in this table.
     */
    private static final String SQL_CREATE_GROUP_QUERIES_TABLE =
            "CREATE TABLE "
                    + GroupQueryEntry.TABLE_NAME
                    + " ("
                    + GroupQueryEntry._ID
                    + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + GroupQueryEntry.COLUMN_NAME_PACKAGE_NAME
                    + " TEXT NOT NULL, "
                    + GroupQueryEntry.COLUMN_NAME_QUERY_TYPE
                    + " TEXT NOT NULL, "
                    + GroupQueryEntry.COLUMN_NAME_QUERY_VALUE
                    + " TEXT NOT NULL, "
                    + GroupQueryEntry.COLUMN_NAME_LAST_UPDATED
                    + " INTEGER, "
                    + "UNIQUE ("
                    + GroupQueryEntry.COLUMN_NAME_PACKAGE_NAME
                    + ", "
                    + GroupQueryEntry.COLUMN_NAME_QUERY_TYPE
                    + ", "
                    + GroupQueryEntry.COLUMN_NAME_QUERY_VALUE
                    + ")"
                    + ")";

    /**
     * SQL statement to create the {@code person_cache_view} SQLite view.
     *
     * <p>Compiles to:
     * <pre>{@code
     * CREATE VIEW person_cache_view AS
     * SELECT p.lookup_key AS "lookup_key",
     *        p.photo_uri AS "photo_uri",
     *        p.display_name AS "display_name",
     *        p.capability AS "capability",
     *        p.is_known AS "is_known",
     *        q.query_value AS "android:query-arg-selection-value",
     *        q.query_type AS "android:query-arg-selection-type",
     *        q.package_name AS "package_name",
     *        q.last_updated AS "last_updated"
     * FROM person_queries q
     * LEFT JOIN person_query_results qr ON q._id = qr.query_id
     * LEFT JOIN persons p ON qr.person_id = p._id
     * WHERE q.query_type != 'selection-type-lookup-key'
     *    OR NOT EXISTS (
     *        SELECT 1 FROM persons p2
     *        WHERE p2.package_name = q.package_name
     *          AND p2.lookup_key = q.query_value
     *    )
     * UNION ALL
     * SELECT p.lookup_key AS "lookup_key",
     *        p.photo_uri AS "photo_uri",
     *        p.display_name AS "display_name",
     *        p.capability AS "capability",
     *        p.is_known AS "is_known",
     *        p.lookup_key AS "android:query-arg-selection-value",
     *        'selection-type-lookup-key' AS "android:query-arg-selection-type",
     *        p.package_name AS "package_name",
     *        p.last_updated AS "last_updated"
     * FROM persons p
     * }</pre>
     */
    @VisibleForTesting
    static final String SQL_CREATE_PERSON_CACHE_VIEW =
            """
            CREATE VIEW %s AS
            SELECT p.%s AS "%s",
                   p.%s AS "%s",
                   p.%s AS "%s",
                   p.%s AS "%s",
                   p.%s AS "%s",
                   q.%s AS "%s",
                   q.%s AS "%s",
                   q.%s AS "%s",
                   q.%s AS "%s"
            FROM %s q
            LEFT JOIN %s qr ON q.%s = qr.%s
            LEFT JOIN %s p ON qr.%s = p.%s
            WHERE q.%s != '%s'
               OR NOT EXISTS (
                   SELECT 1 FROM %s p2
                   WHERE p2.%s = q.%s
                     AND p2.%s = q.%s
               )
            UNION ALL
            SELECT p.%s AS "%s",
                   p.%s AS "%s",
                   p.%s AS "%s",
                   p.%s AS "%s",
                   p.%s AS "%s",
                   p.%s AS "%s",
                   '%s' AS "%s",
                   p.%s AS "%s",
                   p.%s AS "%s"
            FROM %s p
            """
                    .formatted(
                            PERSON_CACHE_VIEW_NAME,
                            // Branch 1: SELECT
                            PersonEntry.COLUMN_NAME_LOOKUP_KEY,
                            PeopleContract.Persons.LOOKUP_KEY,
                            PersonEntry.COLUMN_NAME_PHOTO_URI,
                            PeopleContract.Persons.PHOTO_URI,
                            PersonEntry.COLUMN_NAME_DISPLAY_NAME,
                            PeopleContract.Persons.DISPLAY_NAME,
                            PersonEntry.COLUMN_NAME_CAPABILITY,
                            PeopleContract.Persons.CAPABILITY,
                            PersonEntry.COLUMN_NAME_IS_KNOWN,
                            PeopleContract.Persons.IS_KNOWN,
                            PersonQueryEntry.COLUMN_NAME_QUERY_VALUE,
                            PeopleContract.QUERY_ARG_SELECTION_VALUE,
                            PersonQueryEntry.COLUMN_NAME_QUERY_TYPE,
                            PeopleContract.QUERY_ARG_SELECTION_TYPE,
                            PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME,
                            PeopleContract.Directory.PACKAGE_NAME,
                            PersonQueryEntry.COLUMN_NAME_LAST_UPDATED,
                            PersonQueryEntry.COLUMN_NAME_LAST_UPDATED,
                            // Branch 1: FROM
                            PersonQueryEntry.TABLE_NAME,
                            PersonQueryResultEntry.TABLE_NAME,
                            PersonQueryEntry._ID,
                            PersonQueryResultEntry.COLUMN_NAME_QUERY_ID,
                            PersonEntry.TABLE_NAME,
                            PersonQueryResultEntry.COLUMN_NAME_PERSON_ID,
                            PersonEntry._ID,
                            // WHERE clause:
                            PersonQueryEntry.COLUMN_NAME_QUERY_TYPE,
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                            PersonEntry.TABLE_NAME,
                            PersonEntry.COLUMN_NAME_PACKAGE_NAME,
                            PersonQueryEntry.COLUMN_NAME_PACKAGE_NAME,
                            PersonEntry.COLUMN_NAME_LOOKUP_KEY,
                            PersonQueryEntry.COLUMN_NAME_QUERY_VALUE,

                            // Branch 2: SELECT
                            PersonEntry.COLUMN_NAME_LOOKUP_KEY,
                            PeopleContract.Persons.LOOKUP_KEY,
                            PersonEntry.COLUMN_NAME_PHOTO_URI,
                            PeopleContract.Persons.PHOTO_URI,
                            PersonEntry.COLUMN_NAME_DISPLAY_NAME,
                            PeopleContract.Persons.DISPLAY_NAME,
                            PersonEntry.COLUMN_NAME_CAPABILITY,
                            PeopleContract.Persons.CAPABILITY,
                            PersonEntry.COLUMN_NAME_IS_KNOWN,
                            PeopleContract.Persons.IS_KNOWN,
                            PersonEntry.COLUMN_NAME_LOOKUP_KEY,
                            PeopleContract.QUERY_ARG_SELECTION_VALUE,
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                            PeopleContract.QUERY_ARG_SELECTION_TYPE,
                            PersonEntry.COLUMN_NAME_PACKAGE_NAME,
                            PeopleContract.Directory.PACKAGE_NAME,
                            PersonEntry.COLUMN_NAME_LAST_UPDATED,
                            PersonEntry.COLUMN_NAME_LAST_UPDATED,
                            // Branch 2: FROM
                            PersonEntry.TABLE_NAME);

    /**
     * SQL statement to create the {@code group_cache_view} SQLite view.
     *
     * <p>Compiles to:
     * <pre>{@code
     * CREATE VIEW group_cache_view AS
     * SELECT g.group_lookup_key AS "lookup_key",
     *        g.title AS "display_name",
     *        q.query_value AS "android:query-arg-selection-value",
     *        q.query_type AS "android:query-arg-selection-type",
     *        q.package_name AS "package_name",
     *        q.last_updated AS "last_updated"
     * FROM group_queries q
     * LEFT JOIN groups g ON q.package_name = g.package_name
     *         AND q.query_value = g.group_lookup_key
     * WHERE q.query_type != 'selection-type-lookup-key'
     *    OR NOT EXISTS (
     *        SELECT 1 FROM groups g2
     *        WHERE g2.package_name = q.package_name
     *          AND g2.group_lookup_key = q.query_value
     *    )
     * UNION ALL
     * SELECT g.group_lookup_key AS "lookup_key",
     *        g.title AS "display_name",
     *        g.group_lookup_key AS "android:query-arg-selection-value",
     *        'selection-type-lookup-key' AS "android:query-arg-selection-type",
     *        g.package_name AS "package_name",
     *        g.last_updated AS "last_updated"
     * FROM groups g
     * }</pre>
     */
    @VisibleForTesting
    static final String SQL_CREATE_GROUP_CACHE_VIEW =
            """
            CREATE VIEW %s AS
            SELECT g.%s AS "%s",
                   g.%s AS "%s",
                   q.%s AS "%s",
                   q.%s AS "%s",
                   q.%s AS "%s",
                   q.%s AS "%s"
            FROM %s q
            LEFT JOIN %s g ON q.%s = g.%s
                    AND q.%s = g.%s
            WHERE q.%s != '%s'
               OR NOT EXISTS (
                   SELECT 1 FROM %s g2
                   WHERE g2.%s = q.%s
                     AND g2.%s = q.%s
               )
            UNION ALL
            SELECT g.%s AS "%s",
                   g.%s AS "%s",
                   g.%s AS "%s",
                   '%s' AS "%s",
                   g.%s AS "%s",
                   g.%s AS "%s"
            FROM %s g
            """
                    .formatted(
                            GROUP_CACHE_VIEW_NAME,
                            GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY,
                            PeopleContract.Groups.LOOKUP_KEY,
                            GroupEntry.COLUMN_NAME_TITLE,
                            PeopleContract.Groups.DISPLAY_NAME,
                            GroupQueryEntry.COLUMN_NAME_QUERY_VALUE,
                            PeopleContract.QUERY_ARG_SELECTION_VALUE,
                            GroupQueryEntry.COLUMN_NAME_QUERY_TYPE,
                            PeopleContract.QUERY_ARG_SELECTION_TYPE,
                            GroupQueryEntry.COLUMN_NAME_PACKAGE_NAME,
                            PeopleContract.Directory.PACKAGE_NAME,
                            GroupQueryEntry.COLUMN_NAME_LAST_UPDATED,
                            GroupQueryEntry.COLUMN_NAME_LAST_UPDATED,
                            GroupQueryEntry.TABLE_NAME,
                            GroupEntry.TABLE_NAME,
                            GroupQueryEntry.COLUMN_NAME_PACKAGE_NAME,
                            GroupEntry.COLUMN_NAME_PACKAGE_NAME,
                            GroupQueryEntry.COLUMN_NAME_QUERY_VALUE,
                            GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY,
                            // WHERE clause:
                            GroupQueryEntry.COLUMN_NAME_QUERY_TYPE,
                            PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                            GroupEntry.TABLE_NAME,
                            GroupEntry.COLUMN_NAME_PACKAGE_NAME,
                            GroupQueryEntry.COLUMN_NAME_PACKAGE_NAME,
                            GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY,
                            GroupQueryEntry.COLUMN_NAME_QUERY_VALUE,
                            // Bottom half:
                            GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY,
                            PeopleContract.Groups.LOOKUP_KEY,
                            GroupEntry.COLUMN_NAME_TITLE,
                            PeopleContract.Groups.DISPLAY_NAME,
                            GroupEntry.COLUMN_NAME_GROUP_LOOKUP_KEY,
                            PeopleContract.QUERY_ARG_SELECTION_VALUE,
                            PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                            PeopleContract.QUERY_ARG_SELECTION_TYPE,
                            GroupEntry.COLUMN_NAME_PACKAGE_NAME,
                            PeopleContract.Directory.PACKAGE_NAME,
                            GroupEntry.COLUMN_NAME_LAST_UPDATED,
                            GroupEntry.COLUMN_NAME_LAST_UPDATED,
                            // FROM
                            GroupEntry.TABLE_NAME);

    @NeededForTesting
    public PeopleCacheDbHelper(@NonNull Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onConfigure(@NonNull SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(@NonNull SQLiteDatabase db) {
        Log.i(TAG, "Creating PeopleCache database tables and views.");
        db.execSQL(SQL_CREATE_PERSONS_TABLE);
        db.execSQL(SQL_CREATE_GROUPS_TABLE);
        db.execSQL(SQL_CREATE_PERSON_QUERIES_TABLE);
        db.execSQL(SQL_CREATE_PERSON_QUERY_RESULTS_TABLE);
        db.execSQL(SQL_CREATE_GROUP_QUERIES_TABLE);
        db.execSQL(SQL_CREATE_PERSON_CACHE_VIEW);
        db.execSQL(SQL_CREATE_GROUP_CACHE_VIEW);
    }

    @Override
    public void onUpgrade(@NonNull SQLiteDatabase db, int oldVersion, int newVersion) {
        Log.i(
                TAG,
                "Upgrading PeopleCache database from version "
                        + oldVersion
                        + " to "
                        + newVersion
                        + ", dropping all existing tables/views.");
        db.execSQL("DROP VIEW IF EXISTS " + PERSON_CACHE_VIEW_NAME);
        db.execSQL("DROP VIEW IF EXISTS " + GROUP_CACHE_VIEW_NAME);
        db.execSQL("DROP TABLE IF EXISTS " + PersonQueryResultEntry.TABLE_NAME);
        db.execSQL("DROP TABLE IF EXISTS " + PersonQueryEntry.TABLE_NAME);
        db.execSQL("DROP TABLE IF EXISTS " + GroupQueryEntry.TABLE_NAME);
        db.execSQL("DROP TABLE IF EXISTS " + GroupEntry.TABLE_NAME);
        db.execSQL("DROP TABLE IF EXISTS " + PersonEntry.TABLE_NAME);
        onCreate(db);
    }

    @Override
    public void onDowngrade(@NonNull SQLiteDatabase db, int oldVersion, int newVersion) {
        Log.w(
                TAG,
                "Downgrading PeopleCache database from version "
                        + oldVersion
                        + " to "
                        + newVersion
                        + ", dropping all existing tables/views.");
        onUpgrade(db, oldVersion, newVersion);
    }
}
