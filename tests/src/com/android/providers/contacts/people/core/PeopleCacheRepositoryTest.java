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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.provider.PeopleContract;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleCacheRepositoryTest {

    private Context mContext;
    private PeopleCacheRepository mPeopleDb;
    private PeopleCacheDbHelper mDbHelper;

    @Before
    public void setUp() {
        mContext = ApplicationProvider.getApplicationContext();
        mContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
        mPeopleDb = new PeopleCacheRepository(mContext);
        mDbHelper = new PeopleCacheDbHelper(mContext);
    }

    @After
    public void tearDown() {
        mPeopleDb.close();
        mDbHelper.close();
        mContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
    }

    @Test
    public void testCachePersonsQueryResult() {
        String packageName = "com.test.package";
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
            PeopleContract.QUERY_ARG_SELECTION_TYPE,
            PeopleContract.QUERY_ARG_SELECTION_VALUE
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1",
                    1,
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                    "123456"
                });
        cursor.addRow(
                new Object[] {
                    "lookup2",
                    "photo2",
                    "name2",
                    2,
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                    "123456"
                });

        mPeopleDb.cachePersonsQueryResult(packageName, cursor);

        // Verify general person cache
        try (Cursor c =
                mPeopleDb.getPersonsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                                Arrays.asList("lookup1"))))) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals(
                    "name1", c.getString(c.getColumnIndex(PeopleContract.Persons.DISPLAY_NAME)));
        }

        // Verify query cache (phone)
        try (Cursor c =
                mPeopleDb.getPersonsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                                Arrays.asList("123456"))))) {
            assertNotNull(c);
            assertEquals(2, c.getCount());
        }
    }

    @Test
    public void testCachePersonsQueryResult_sameQueryKeysForDifferentPersons() {
        String packageName = "com.test.package";
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
            PeopleContract.QUERY_ARG_SELECTION_TYPE,
            PeopleContract.QUERY_ARG_SELECTION_VALUE
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name",
                    1,
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                    "123456"
                });
        cursor.addRow(
                new Object[] {
                    "lookup2",
                    "photo2",
                    "name",
                    1,
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                    "123456"
                });

        mPeopleDb.cachePersonsQueryResult(packageName, cursor);

        try (Cursor c =
                mPeopleDb.getPersonsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                                Arrays.asList("123456"))))) {
            assertNotNull(c);
            assertEquals(2, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals(
                    "lookup1", c.getString(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
            assertTrue(c.moveToNext());
            assertEquals(
                    "lookup2", c.getString(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
        }
    }

    @Test
    public void testCachePersonsQueryResult_override() {
        String packageName = "com.test.package";
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
            PeopleContract.QUERY_ARG_SELECTION_TYPE,
            PeopleContract.QUERY_ARG_SELECTION_VALUE
        };
        MatrixCursor cursor1 = new MatrixCursor(projection);
        cursor1.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1",
                    1,
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                    "123456"
                });
        mPeopleDb.cachePersonsQueryResult(packageName, cursor1);

        // Override the previous entry with a new one.
        MatrixCursor cursor2 = new MatrixCursor(projection);
        cursor2.addRow(
                new Object[] {
                    "lookup2",
                    "photo2",
                    "name2",
                    2,
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                    "123456"
                });
        mPeopleDb.cachePersonsQueryResult(packageName, cursor2);

        try (Cursor c =
                mPeopleDb.getPersonsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                                Arrays.asList("123456"))))) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals(
                    "lookup2", c.getString(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
        }
    }

    @Test
    public void testCachePersonsQueryResult_nullCursor() {
        mPeopleDb.cachePersonsQueryResult("com.test", null);
        // Should not crash
    }

    @Test
    public void testCachePersonsQueryResult_emptyCursorDoesNothing() {
        String packageName = "com.test.package";
        String[] projection = {PeopleContract.Persons.LOOKUP_KEY};
        MatrixCursor cursor = new MatrixCursor(projection);

        mPeopleDb.cachePersonsQueryResult(packageName, cursor);

        try (Cursor c =
                mPeopleDb.getPersonsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                                Arrays.asList("lookup1"))))) {
            assertNull(c);
        }
    }

    @Test
    public void testCachePersonsQueryResult_missingLookupKeyColumn() {
        String packageName = "com.test.package";
        String[] projection = {PeopleContract.Persons.DISPLAY_NAME};
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(new Object[] {"name1"});

        mPeopleDb.cachePersonsQueryResult(packageName, cursor);

        try (Cursor c =
                mPeopleDb.getPersonsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                                Arrays.asList("lookup1"))))) {
            assertNull(c);
        }
    }

    @Test
    public void testCacheGroupsQueryResult() {
        String packageName = "com.test.package";
        String[] projection = {
            PeopleContract.Groups.LOOKUP_KEY, PeopleContract.Groups.DISPLAY_NAME
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(new Object[] {"group1", "title1"});

        mPeopleDb.cacheGroupsQueryResult(packageName, cursor);

        try (Cursor c =
                mPeopleDb.getGroupsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                Arrays.asList("group1"))))) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals(
                    "title1", c.getString(c.getColumnIndex(PeopleContract.Groups.DISPLAY_NAME)));
        }
    }

    @Test
    public void testCacheGroupsQueryResult_nullCursor() {
        mPeopleDb.cacheGroupsQueryResult("com.test", null);
        // Should not crash
    }

    @Test
    public void testEvictPersons() {
        String packageName = "com.test.package";
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
            PeopleContract.QUERY_ARG_SELECTION_TYPE,
            PeopleContract.QUERY_ARG_SELECTION_VALUE
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1",
                    1,
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                    "123456"
                });
        mPeopleDb.cachePersonsQueryResult(packageName, cursor);

        mPeopleDb.evictPersons(
                packageName,
                PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                Arrays.asList("lookup1"));

        try (Cursor c =
                mPeopleDb.getPersonsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                                Arrays.asList("lookup1"))))) {
            assertNull(c);
        }
    }

    @Test
    public void testEvictPersons_byPhone() {
        String packageName = "com.test.package";
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
            PeopleContract.QUERY_ARG_SELECTION_TYPE,
            PeopleContract.QUERY_ARG_SELECTION_VALUE
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1",
                    1,
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                    "123456"
                });
        cursor.addRow(
                new Object[] {
                    "lookup2",
                    "photo2",
                    "name2",
                    2,
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                    "67890"
                });
        mPeopleDb.cachePersonsQueryResult(packageName, cursor);

        mPeopleDb.evictPersons(
                packageName,
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                Arrays.asList("123456", "67890"));

        try (Cursor c =
                mPeopleDb.getPersonsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                                Arrays.asList("123456"))))) {
            assertNull(c);
        }
        try (Cursor c =
                mPeopleDb.getPersonsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                                Arrays.asList("67890"))))) {
            assertNull(c);
        }
    }

    @Test
    public void testEvictGroups() {
        String packageName = "com.test.package";
        String[] projection = {
            PeopleContract.Groups.LOOKUP_KEY, PeopleContract.Groups.DISPLAY_NAME
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(new Object[] {"group1", "title1"});
        mPeopleDb.cacheGroupsQueryResult(packageName, cursor);

        try (Cursor c =
                mPeopleDb.getGroupsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                Arrays.asList("group1"))))) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
        }

        mPeopleDb.evictGroups(
                packageName,
                PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                Arrays.asList("group1"));

        try (Cursor c =
                mPeopleDb.getGroupsFromCache(
                        packageName,
                        Arrays.asList(new QueryParam(
                                PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                Arrays.asList("group1"))))) {
            assertNull(c);
        }
    }

    @Test
    public void testFilterUncoveredOrExpiredPersonQueryValues() {
        String packageName = "com.test.package";
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
            PeopleContract.QUERY_ARG_SELECTION_TYPE,
            PeopleContract.QUERY_ARG_SELECTION_VALUE
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1",
                    1,
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                    "12345"
                });
        mPeopleDb.cachePersonsQueryResult(packageName, cursor);

        List<String> uncovered =
                mPeopleDb.filterUncoveredOrExpiredPersonQueryValues(
                        packageName,
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        Arrays.asList("12345", "67890"),
                        100000);
        assertEquals(Arrays.asList("67890"), uncovered);
    }

    @Test
    public void testFilterUncoveredOrExpiredGroupQueryValues() {
        String packageName = "com.test.package";
        String[] projection = {
            PeopleContract.Groups.LOOKUP_KEY, PeopleContract.Groups.DISPLAY_NAME
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(new Object[] {"group1", "title1"});
        mPeopleDb.cacheGroupsQueryResult(packageName, cursor);

        List<String> uncovered =
                mPeopleDb.filterUncoveredOrExpiredGroupQueryValues(
                        packageName,
                        PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("group1", "group2"),
                        100000);
        assertEquals(Arrays.asList("group2"), uncovered);
    }
}
