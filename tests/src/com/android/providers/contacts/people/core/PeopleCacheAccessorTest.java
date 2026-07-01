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
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Optional;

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
    public void testUpsertAndQueryPerson() {
        mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);

        QueryParam param =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("lookup1"));
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(param)).get()) {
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
    public void testUpsertPerson_withNullValues() {
        mAccessor.upsertPerson("com.test", "lookup1", null, null, 1);

        QueryParam param =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("lookup1"));
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(param)).get()) {
            assertNotNull(c);
            assertTrue(c.moveToFirst());
            assertEquals(
                    "lookup1", c.getString(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
            assertTrue(c.isNull(c.getColumnIndex(PeopleContract.Persons.PHOTO_URI)));
            assertTrue(c.isNull(c.getColumnIndex(PeopleContract.Persons.DISPLAY_NAME)));
        }
    }

    @Test
    public void testUpsertPerson_upsertUpdatesInPlace() {
        long id1 = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        long id2 = mAccessor.upsertPerson("com.test", "lookup1", "photo2", "name2", 2);

        assertEquals(id1, id2); // Verify ID remains the same

        QueryParam param =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("lookup1"));
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(param)).get()) {
            assertNotNull(c);
            assertTrue(c.moveToFirst());
            assertEquals(
                    "name2", c.getString(c.getColumnIndex(PeopleContract.Persons.DISPLAY_NAME)));
            assertEquals(2, c.getInt(c.getColumnIndex(PeopleContract.Persons.CAPABILITY)));
        }
    }

    @Test
    public void testUpsertAndQueryGroup() {
        mAccessor.upsertGroup("com.test", "group1", "title1");

        QueryParam param =
                new QueryParam(
                        PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("group1"));
        try (Cursor c = mAccessor.queryGroups("com.test", Arrays.asList(param)).get()) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals("group1", c.getString(c.getColumnIndex(PeopleContract.Groups.LOOKUP_KEY)));
            assertEquals(
                    "title1", c.getString(c.getColumnIndex(PeopleContract.Groups.DISPLAY_NAME)));
        }
    }

    @Test
    public void testUpsertQueryEntryAndResult() {
        long personId = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId));

        QueryParam param =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, Arrays.asList("12345"));
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(param)).get()) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals(
                    "lookup1", c.getString(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
        }
    }

    @Test
    public void testDeletePersons_cacheMissOnRequery() {
        mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        mAccessor.deletePersons("com.test", Arrays.asList("lookup1"));

        QueryParam param =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("lookup1"));
        Optional<Cursor> c = mAccessor.queryPersons("com.test", Arrays.asList(param));
        assertTrue(c.isEmpty());
    }

    @Test
    public void testDeleteGroups_cacheMissOnRequery() {
        mAccessor.upsertGroup("com.test", "group1", "title1");
        mAccessor.deleteGroups("com.test", Arrays.asList("group1"));

        QueryParam param =
                new QueryParam(
                        PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("group1"));
        Optional<Cursor> c = mAccessor.queryGroups("com.test", Arrays.asList(param));
        assertTrue(c.isEmpty());
    }

    @Test
    public void testDeleteQueryEntriesAndResults_cacheMissOnRequery() {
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

        QueryParam param1 =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, Arrays.asList("12345"));
        Optional<Cursor> c = mAccessor.queryPersons("com.test", Arrays.asList(param1));
        assertTrue(c.isEmpty());
    }

    @Test
    public void testUpsertQueryEntryAndResult_override() {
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

        QueryParam param =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, Arrays.asList("12345"));
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(param)).get()) {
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

        QueryParam personParam =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("lookup1"));
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(personParam)).get()) {
            assertEquals(1, c.getCount());
        }

        QueryParam groupParam =
                new QueryParam(
                        PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("group1"));
        try (Cursor c = mAccessor.queryGroups("com.test", Arrays.asList(groupParam)).get()) {
            assertEquals(1, c.getCount());
        }

        QueryParam phoneParam =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, Arrays.asList("12345"));
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(phoneParam)).get()) {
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

        QueryParam personParam =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("lookup1"));
        Optional<Cursor> c = mAccessor.queryPersons("com.test", Arrays.asList(personParam));
        assertTrue(c.isEmpty());
    }

    @Test
    public void testCascadeDelete_personDeletesResults() {
        long personId1 = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        long personId2 = mAccessor.upsertPerson("com.test", "lookup2", "photo2", "name2", 2);
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId1, personId2));

        QueryParam phoneParam =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, Arrays.asList("12345"));
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(phoneParam)).get()) {
            assertEquals(2, c.getCount());
        }

        // Delete the person
        mAccessor.deletePersons("com.test", Arrays.asList("lookup1"));

        // Verify query results are gone due to cascade delete (treated as empty hit)
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(phoneParam)).get()) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertEquals(
                    "lookup2", c.getString(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
        }
    }

    @Test
    public void testCacheHitWithEmptyResults() {
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "99999",
                Arrays.asList());

        QueryParam param =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, Arrays.asList("99999"));
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(param)).get()) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            assertTrue(c.isNull(c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY)));
            assertEquals(
                    "99999",
                    c.getString(c.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE)));
        }
    }

    @Test
    public void testDeletePersons_emptyListDoesNothing() {
        mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);

        mAccessor.deletePersons("com.test", Collections.emptyList());

        QueryParam personParam =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("lookup1"));
        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(personParam)).get()) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
        }
    }

    @Test
    public void testQueryPersons_withLargeParameterCount() {
        List<String> largeLookupKeys = new ArrayList<>();
        // Using 600 because SQLite parameter binding has a default limit of 500.
        for (int i = 0; i < 600; i++) {
            String key = "lookup_" + i;
            mAccessor.upsertPerson("com.test", key, null, "name_" + i, 1);
            largeLookupKeys.add(key);
        }

        QueryParam param =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY, largeLookupKeys);

        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(param)).get()) {
            assertNotNull(c);
            assertEquals(600, c.getCount());
        }
    }

    @Test
    public void testQueryGroups_withLargeParameterCount() {
        List<String> largeGroupLookupKeys = new ArrayList<>();
        // Using 600 because SQLite parameter binding has a default limit of 500.
        for (int i = 0; i < 600; i++) {
            String key = "group_" + i;
            mAccessor.upsertGroup("com.test", key, "title_" + i);
            largeGroupLookupKeys.add(key);
        }

        QueryParam param =
                new QueryParam(
                        PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                        largeGroupLookupKeys);

        try (Cursor c = mAccessor.queryGroups("com.test", Arrays.asList(param)).get()) {
            assertNotNull(c);
            assertEquals(600, c.getCount());
        }
    }

    @Test
    public void testQueryPersons_mixedParameters() {
        long personId1 = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        long personId2 = mAccessor.upsertPerson("com.test", "lookup2", "photo2", "name2", 2);

        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId2));

        QueryParam param1 =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                        Arrays.asList("lookup1"));
        QueryParam param2 =
                new QueryParam(
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, Arrays.asList("12345"));

        try (Cursor c = mAccessor.queryPersons("com.test", Arrays.asList(param1, param2)).get()) {
            assertNotNull(c);
            assertEquals(2, c.getCount());

            boolean foundLookup1 = false;
            boolean foundPhone = false;

            int lookupKeyIdx = c.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY);
            int valIdx = c.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE);
            int typeIdx = c.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE);

            c.moveToPosition(-1);
            while (c.moveToNext()) {
                String lKey = c.getString(lookupKeyIdx);
                String val = c.getString(valIdx);
                String type = c.getString(typeIdx);

                if ("lookup1".equals(lKey)) {
                    foundLookup1 = true;
                    assertEquals("lookup1", val);
                    assertEquals(PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY, type);
                } else if ("lookup2".equals(lKey)) {
                    foundPhone = true;
                    assertEquals("12345", val);
                    assertEquals(PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, type);
                }
            }

            assertTrue(foundLookup1);
            assertTrue(foundPhone);
        }
    }

    @Test
    public void testFilterUncoveredOrExpiredPersonQueryValues() {
        long personId = mAccessor.upsertPerson("com.test", "lookup1", "photo1", "name1", 1);
        mAccessor.upsertQueryEntryAndResult(
                "com.test",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId));

        List<String> candidateValues = Arrays.asList("12345", "67890");

        // With large positive TTL, "12345" is covered and fresh, so only "67890" is uncovered.
        List<String> uncovered =
                mAccessor.filterUncoveredOrExpiredPersonQueryValues(
                        "com.test",
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        candidateValues,
                        100000);
        assertEquals(Arrays.asList("67890"), uncovered);

        // With negative TTL (simulating expired cache), both are treated as uncovered/expired.
        List<String> expired =
                mAccessor.filterUncoveredOrExpiredPersonQueryValues(
                        "com.test",
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        candidateValues,
                        -100000);
        assertEquals(candidateValues, expired);
    }

    @Test
    public void testFilterUncoveredOrExpiredGroupQueryValues() {
        mAccessor.upsertGroup("com.test", "group1", "title1");

        List<String> candidateValues = Arrays.asList("group1", "group2");

        // With large positive TTL, "group1" is covered and fresh, so only "group2" is uncovered.
        List<String> uncovered =
                mAccessor.filterUncoveredOrExpiredGroupQueryValues(
                        "com.test",
                        PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                        candidateValues,
                        100000);
        assertEquals(Arrays.asList("group2"), uncovered);

        // With negative TTL (simulating expired cache), both are treated as uncovered/expired.
        List<String> expired =
                mAccessor.filterUncoveredOrExpiredGroupQueryValues(
                        "com.test",
                        PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                        candidateValues,
                        -100000);
        assertEquals(candidateValues, expired);
    }

    @Test
    public void testFilterUncoveredOrExpiredPersonQueryValues_differentPackages() {
        long personId = mAccessor.upsertPerson("com.package.a", "lookup1", "photo1", "name1", 1);
        mAccessor.upsertQueryEntryAndResult(
                "com.package.a",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                "12345",
                Arrays.asList(personId));

        List<String> candidateValues = Arrays.asList("12345");

        // Querying with different package name -> should be uncovered
        List<String> diffPackage =
                mAccessor.filterUncoveredOrExpiredPersonQueryValues(
                        "com.package.b",
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        candidateValues,
                        100000);
        assertEquals(candidateValues, diffPackage);

        // Querying with different query type -> should be uncovered
        List<String> diffType =
                mAccessor.filterUncoveredOrExpiredPersonQueryValues(
                        "com.package.a",
                        PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL,
                        candidateValues,
                        100000);
        assertEquals(candidateValues, diffType);

        // Querying with same package and type -> should be covered (returns empty list)
        List<String> samePackageAndType =
                mAccessor.filterUncoveredOrExpiredPersonQueryValues(
                        "com.package.a",
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        candidateValues,
                        100000);
        assertTrue(samePackageAndType.isEmpty());
    }
}
