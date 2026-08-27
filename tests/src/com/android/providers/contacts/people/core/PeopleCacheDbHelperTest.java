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

import static com.google.common.truth.Truth.assertThat;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashSet;
import java.util.Set;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleCacheDbHelperTest {

    private Context mContext;
    private PeopleCacheDbHelper mDbHelper;

    @Before
    public void setUp() {
        mContext = ApplicationProvider.getApplicationContext();
        mContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
        mDbHelper = new PeopleCacheDbHelper(mContext);
    }

    @After
    public void tearDown() {
        mDbHelper.close();
        mContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
    }

    @Test
    public void testPersonCacheViewSqlConstruction() {
        String expected =
                """
                CREATE VIEW person_cache_view AS
                SELECT p.lookup_key AS "lookup_key",
                       p.photo_uri AS "photo_uri",
                       p.display_name AS "display_name",
                       p.capability AS "capability",
                       p.is_known AS "is_known",
                       q.query_value AS "android:query-arg-selection-value",
                       q.query_type AS "android:query-arg-selection-type",
                       q.package_name AS "package_name",
                       q.last_updated AS "last_updated"
                FROM person_queries q
                LEFT JOIN person_query_results qr ON q._id = qr.query_id
                LEFT JOIN persons p ON qr.person_id = p._id
                WHERE q.query_type != 'selection-type-lookup-key'
                   OR NOT EXISTS (
                       SELECT 1 FROM persons p2
                       WHERE p2.package_name = q.package_name
                         AND p2.lookup_key = q.query_value
                   )
                UNION ALL
                SELECT p.lookup_key AS "lookup_key",
                       p.photo_uri AS "photo_uri",
                       p.display_name AS "display_name",
                       p.capability AS "capability",
                       p.is_known AS "is_known",
                       p.lookup_key AS "android:query-arg-selection-value",
                       'selection-type-lookup-key' AS "android:query-arg-selection-type",
                       p.package_name AS "package_name",
                       p.last_updated AS "last_updated"
                FROM persons p
                """;

        assertThat(PeopleCacheDbHelper.SQL_CREATE_PERSON_CACHE_VIEW).isEqualTo(expected);
    }

    @Test
    public void testGroupCacheViewSqlConstruction() {
        String expected =
                """
                CREATE VIEW group_cache_view AS
                SELECT g.group_lookup_key AS "lookup_key",
                       g.title AS "display_name",
                       q.query_value AS "android:query-arg-selection-value",
                       q.query_type AS "android:query-arg-selection-type",
                       q.package_name AS "package_name",
                       q.last_updated AS "last_updated"
                FROM group_queries q
                LEFT JOIN groups g ON q.package_name = g.package_name
                        AND q.query_value = g.group_lookup_key
                WHERE q.query_type != 'selection-type-lookup-key'
                   OR NOT EXISTS (
                       SELECT 1 FROM groups g2
                       WHERE g2.package_name = q.package_name
                         AND g2.group_lookup_key = q.query_value
                   )
                UNION ALL
                SELECT g.group_lookup_key AS "lookup_key",
                       g.title AS "display_name",
                       g.group_lookup_key AS "android:query-arg-selection-value",
                       'selection-type-lookup-key' AS "android:query-arg-selection-type",
                       g.package_name AS "package_name",
                       g.last_updated AS "last_updated"
                FROM groups g
                """;

        assertThat(PeopleCacheDbHelper.SQL_CREATE_GROUP_CACHE_VIEW).isEqualTo(expected);
    }

    @Test
    public void testViewsCreatedInDatabaseSuccessfully() {
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        assertThat(db).isNotNull();

        // 1. Verify that the views exist in the schema from sqlite_master
        Set<String> views = new HashSet<>();
        try (Cursor cursor =
                db.rawQuery("SELECT name FROM sqlite_master WHERE type='view'", null)) {
            assertThat(cursor).isNotNull();
            while (cursor.moveToNext()) {
                views.add(cursor.getString(0));
            }
        }
        assertThat(views).contains(PeopleCacheDbHelper.PERSON_CACHE_VIEW_NAME);
        assertThat(views).contains(PeopleCacheDbHelper.GROUP_CACHE_VIEW_NAME);

        // 2. Verify that both views are queryable and do not throw syntactical/schema/mapping
        // errors
        try (Cursor c =
                db.query(
                        PeopleCacheDbHelper.PERSON_CACHE_VIEW_NAME,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null)) {
            assertThat(c).isNotNull();
            assertThat(c.getCount()).isEqualTo(0); // No records yet, but schema is valid
        }

        try (Cursor c =
                db.query(
                        PeopleCacheDbHelper.GROUP_CACHE_VIEW_NAME,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null)) {
            assertThat(c).isNotNull();
            assertThat(c.getCount()).isEqualTo(0); // No records yet, but schema is valid
        }
    }

    @Test
    public void testPersonCacheView_whenPersonExists_noDuplicateNullRowForLookupKey() {
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        db.execSQL(
                "INSERT INTO person_queries (package_name, query_type, query_value, last_updated) "
                        + "VALUES ('com.example.app', 'selection-type-lookup-key', 'key1', 1000)");
        db.execSQL(
                "INSERT INTO persons (package_name, lookup_key, display_name, last_updated) "
                        + "VALUES ('com.example.app', 'key1', 'Alice', 1000)");

        try (Cursor c =
                db.query(
                        PeopleCacheDbHelper.PERSON_CACHE_VIEW_NAME,
                        null,
                        "\"package_name\" = ? AND \"android:query-arg-selection-type\" = ? "
                                + "AND \"android:query-arg-selection-value\" = ?",
                        new String[] {"com.example.app", "selection-type-lookup-key", "key1"},
                        null,
                        null,
                        null)) {
            assertThat(c).isNotNull();
            assertThat(c.getCount()).isEqualTo(1);
            assertThat(c.moveToFirst()).isTrue();
            int lookupKeyIdx = c.getColumnIndex("lookup_key");
            assertThat(c.getString(lookupKeyIdx)).isEqualTo("key1");
        }
    }
}
