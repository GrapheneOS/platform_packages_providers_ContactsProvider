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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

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
                       q.query_value AS "android:query-arg-selection-value",
                       q.query_type AS "android:query-arg-selection-type",
                       q.package_name AS "package_name",
                       q.last_updated AS "last_updated"
                FROM person_queries q
                LEFT JOIN person_query_results qr ON q._id = qr.query_id
                LEFT JOIN persons p ON qr.person_id = p._id
                UNION ALL
                SELECT p.lookup_key AS "lookup_key",
                       p.photo_uri AS "photo_uri",
                       p.display_name AS "display_name",
                       p.capability AS "capability",
                       p.lookup_key AS "android:query-arg-selection-value",
                       'selection-type-lookup-key' AS "android:query-arg-selection-type",
                       p.package_name AS "package_name",
                       p.last_updated AS "last_updated"
                FROM persons p\
                """;

        assertEquals(expected, PeopleCacheDbHelper.SQL_CREATE_PERSON_CACHE_VIEW);
    }

    @Test
    public void testGroupCacheViewSqlConstruction() {
        String expected =
                """
                CREATE VIEW group_cache_view AS
                SELECT group_lookup_key AS "lookup_key",
                       title AS "display_name",
                       group_lookup_key AS "android:query-arg-selection-value",
                       'selection-type-lookup-key' AS "android:query-arg-selection-type",
                       package_name AS "package_name",
                       last_updated AS "last_updated"
                FROM groups\
                """;

        assertEquals(expected, PeopleCacheDbHelper.SQL_CREATE_GROUP_CACHE_VIEW);
    }

    @Test
    public void testViewsCreatedInDatabaseSuccessfully() {
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        assertNotNull(db);

        // 1. Verify that the views exist in the schema from sqlite_master
        Set<String> views = new HashSet<>();
        try (Cursor cursor =
                db.rawQuery("SELECT name FROM sqlite_master WHERE type='view'", null)) {
            assertNotNull(cursor);
            while (cursor.moveToNext()) {
                views.add(cursor.getString(0));
            }
        }
        assertTrue(
                "View " + PeopleCacheDbHelper.PERSON_CACHE_VIEW_NAME + " should be created",
                views.contains(PeopleCacheDbHelper.PERSON_CACHE_VIEW_NAME));
        assertTrue(
                "View " + PeopleCacheDbHelper.GROUP_CACHE_VIEW_NAME + " should be created",
                views.contains(PeopleCacheDbHelper.GROUP_CACHE_VIEW_NAME));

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
            assertNotNull(c);
            assertEquals(0, c.getCount()); // No records yet, but schema is valid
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
            assertNotNull(c);
            assertEquals(0, c.getCount()); // No records yet, but schema is valid
        }
    }
}
