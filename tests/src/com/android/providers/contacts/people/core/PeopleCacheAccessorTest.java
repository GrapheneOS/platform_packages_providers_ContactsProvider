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
import android.provider.PeopleContract;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.Collections;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleCacheAccessorTest {

    private Context mContext;
    private PeopleCacheDbHelper mDbHelper;
    private PeopleCacheAccessor mAccessor;

    @Before
    public void setUp() {
        mContext = ApplicationProvider.getApplicationContext();
        mContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
        mDbHelper = new PeopleCacheDbHelper(mContext);
        mAccessor = new PeopleCacheAccessor(mDbHelper);
    }

    @After
    public void tearDown() {
        mAccessor.close();
        mDbHelper.close();
        mContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
    }

    @Test
    public void testInsertAndQueryPerson() {
        mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);

        try (Cursor c = mAccessor.queryPerson("com.test", "lookup1")) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals(
                    "lookup1", c.getString(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
            assertEquals(
                    "name1", c.getString(c.getColumnIndex(PeopleContract.Persons.DISPLAY_NAME)));
        }
    }

    @Test
    public void testInsertPerson_withNullValues() {
        mAccessor.upsertPerson("com.test", "lookup1", null, null, 1);

        try (Cursor c = mAccessor.queryPerson("com.test", "lookup1")) {
            assertNotNull(c);
            assertTrue(c.moveToFirst());
            assertEquals(
                    "lookup1", c.getString(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
            assertTrue(c.isNull(c.getColumnIndex(PeopleContract.Persons.PHOTO_URI)));
            assertTrue(c.isNull(c.getColumnIndex(PeopleContract.Persons.DISPLAY_NAME)));
        }
    }

    @Test
    public void testInsertPerson_upsertUpdatesInPlace() {
        long id1 = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        long id2 = mAccessor.upsertPerson("com.test", "lookup1", "photo2", "name2", 2);

        assertEquals(id1, id2); // Verify ID remains the same

        try (Cursor c = mAccessor.queryPerson("com.test", "lookup1")) {
            assertNotNull(c);
            assertTrue(c.moveToFirst());
            assertEquals(
                    "name2", c.getString(c.getColumnIndex(PeopleContract.Persons.DISPLAY_NAME)));
            assertEquals(2, c.getInt(c.getColumnIndex(PeopleContract.Persons.CAPABILITY)));
        }
    }

    @Test
    public void testInsertAndQueryGroup() {
        mAccessor.upsertGroup("com.test", "group1", "title1");

        try (Cursor c = mAccessor.queryGroup("com.test", "group1")) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals("group1", c.getString(c.getColumnIndex(PeopleContract.Groups.LOOKUP_KEY)));
            assertEquals(
                    "title1", c.getString(c.getColumnIndex(PeopleContract.Groups.DISPLAY_NAME)));
        }
    }

    @Test
    public void testInsertQueryEntryAndResult() {
        long personId = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId));

        try (Cursor c =
                mAccessor.queryPersons(
                        "com.test", PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "12345")) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals(
                    "lookup1", c.getString(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
        }
    }

    @Test
    public void testDeletePersons() {
        mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        mAccessor.deletePersons("com.test", Arrays.asList("lookup1"));

        try (Cursor c = mAccessor.queryPerson("com.test", "lookup1")) {
            assertNotNull(c);
            assertEquals(0, c.getCount());
        }
    }

    @Test
    public void testDeleteGroups() {
        mAccessor.upsertGroup("com.test", "group1", "title1");
        mAccessor.deleteGroups("com.test", Arrays.asList("group1"));

        try (Cursor c = mAccessor.queryGroup("com.test", "group1")) {
            assertNotNull(c);
            assertEquals(0, c.getCount());
        }
    }

    @Test
    public void testDeleteQueryEntriesAndResults() {
        long personId = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId));
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "67890",
                Arrays.asList(personId));

        mAccessor.deleteQueryEntriesAndResults(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                Arrays.asList("12345", "67890"));

        try (Cursor c =
                mAccessor.queryPersons(
                        "com.test", PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "12345")) {
            assertNotNull(c);
            assertEquals(0, c.getCount());
        }
        try (Cursor c =
                mAccessor.queryPersons(
                        "com.test", PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "67890")) {
            assertNotNull(c);
            assertEquals(0, c.getCount());
        }
    }

    @Test
    public void testInsertQueryEntryAndResult_override() {
        long personId1 = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId1));

        // Override with new results
        long personId2 = mAccessor.upsertPerson("com.test", "lookup2", "photo2", "name2", 2);
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId2));

        try (Cursor c =
                mAccessor.queryPersons(
                        "com.test", PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "12345")) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals(
                    "lookup2", c.getString(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
        }
    }

    @Test
    public void testDeleteOutdatedCache_retainsFreshRecords() {
        long personId = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        mAccessor.upsertGroup("com.test", "group1", "title1");
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId));

        // Call deleteOutdatedCache with a large positive TTL (no deletion expected)
        mAccessor.deleteOutdatedCache(100000);

        // Verify data still exists
        try (Cursor c = mAccessor.queryPerson("com.test", "lookup1")) {
            assertEquals(1, c.getCount());
        }
        try (Cursor c = mAccessor.queryGroup("com.test", "group1")) {
            assertEquals(1, c.getCount());
        }
        try (Cursor c =
                mAccessor.queryPersons(
                        "com.test", PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "12345")) {
            assertEquals(1, c.getCount());
        }
    }

    @Test
    public void testDeleteOutdatedCache_deletesExpiredRecords() {
        long personId = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        mAccessor.upsertGroup("com.test", "group1", "title1");
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId));

        // Call deleteOutdatedCache with a negative TTL (simulates records being old)
        mAccessor.deleteOutdatedCache(-100000);

        // Verify data is gone
        try (Cursor c = mAccessor.queryPerson("com.test", "lookup1")) {
            assertEquals(0, c.getCount());
        }
        try (Cursor c = mAccessor.queryGroup("com.test", "group1")) {
            assertEquals(0, c.getCount());
        }
        try (Cursor c =
                mAccessor.queryPersons(
                        "com.test", PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "12345")) {
            assertEquals(0, c.getCount());
        }
    }

    @Test
    public void testCascadeDelete_PersonDeletesResults() {
        long personId = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId));

        // Verify data exists
        try (Cursor c =
                mAccessor.queryPersons(
                        "com.test", PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "12345")) {
            assertEquals(1, c.getCount());
        }

        // Delete the person
        mAccessor.deletePersons("com.test", Arrays.asList("lookup1"));

        // Verify query results are gone due to cascade delete
        try (Cursor c =
                mAccessor.queryPersons(
                        "com.test", PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "12345")) {
            assertEquals(0, c.getCount());
        }
    }

    @Test
    public void testDeletePersons_emptyListDoesNothing() {
        mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);

        mAccessor.deletePersons("com.test", Collections.emptyList());

        try (Cursor c = mAccessor.queryPerson("com.test", "lookup1")) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
        }
    }
}
