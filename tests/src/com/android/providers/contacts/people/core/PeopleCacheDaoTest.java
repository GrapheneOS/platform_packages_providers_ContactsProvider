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

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.truth.Truth.assertThat;

import android.content.Context;
import android.provider.PeopleContract.Groups;
import android.provider.PeopleContract.Persons;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleCacheDaoTest {

    private Context mContext;
    private PeopleCacheDao mCacheDao;
    private PeopleCacheDbHelper mDbHelper;
    private long mFakeTime = 1000;

    private static final String PKG = "com.example.app";
    private static final String AUTHORITY = "com.example.app.people";

    @Before
    public void setUp() {
        mContext = ApplicationProvider.getApplicationContext();
        mContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
        mDbHelper = new PeopleCacheDbHelper(mContext);
        mFakeTime = 1000;
        mCacheDao = new PeopleCacheDao(mDbHelper, () -> mFakeTime);
    }

    @After
    public void tearDown() {
        if (mCacheDao != null) {
            mCacheDao.close();
        }
        mContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
    }

    @Test
    public void cachePersonsQueryResult_and_getPersonsFromCache_returnsCachedPersons() {
        List<PeopleModels.Person> persons =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                "photo1",
                                "Name 1",
                                1,
                                true,
                                "value1",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                PKG,
                                AUTHORITY),
                        new PeopleModels.Person(
                                "lookup2",
                                null,
                                "Name 2",
                                0,
                                false,
                                "value1",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                PKG,
                                AUTHORITY));

        List<QueryParam> params =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));

        mCacheDao.cachePersonsQueryResult(PKG, persons, params);

        Optional<List<PeopleModels.Person>> cached =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isTrue();
        assertThat(cached.get()).hasSize(2);
        assertThat(cached.get()).containsExactlyElementsIn(persons).inOrder();
    }

    @Test
    public void cachePersonsQueryResult_unqueriedSelectionPairs_droppedFromMappingAndNotCached() {
        // Queried param is value1, but person has unqueried selection value unqueried_value
        List<PeopleModels.Person> persons =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                "photo1",
                                "Name 1",
                                1,
                                true,
                                "unqueried_value",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                PKG,
                                AUTHORITY));

        List<QueryParam> queriedParams =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));

        mCacheDao.cachePersonsQueryResult(PKG, persons, queriedParams);

        // Querying for value1 should return a cache hit with empty results
        // (since unqueried_value was dropped)
        Optional<List<PeopleModels.Person>> cachedQueried =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, queriedParams);
        assertThat(cachedQueried.isPresent()).isTrue();
        assertThat(cachedQueried.get()).isEmpty();
        // Querying for unqueried_value should result in a cache miss (Optional.empty)
        List<QueryParam> unqueriedParams =
                List.of(
                        new QueryParam(
                                Persons.Query.SELECTION_TYPE_PHONE, List.of("unqueried_value")));
        Optional<List<PeopleModels.Person>> cachedUnqueried =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, unqueriedParams);
        assertThat(cachedUnqueried.isPresent()).isFalse();
    }

    @Test
    public void cachePersonsQueryResult_emptyList_getPersonsFromCache_returnsEmptyList() {
        // Cache empty result for a query
        List<PeopleModels.Person> persons = List.of();
        List<QueryParam> params =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));

        mCacheDao.cachePersonsQueryResult(PKG, persons, params);

        Optional<List<PeopleModels.Person>> cached =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isTrue();
        assertThat(cached.get()).isEmpty(); // Cache hit but empty list (negative hit caching)
    }

    @Test
    public void cachePersonsQueryResult_lookupKeyNegativeHit_cachesAndRetrieves() {
        List<PeopleModels.Person> persons = List.of();
        List<QueryParam> params =
                List.of(
                        new QueryParam(
                                Persons.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));

        mCacheDao.cachePersonsQueryResult(PKG, persons, params);

        Optional<List<PeopleModels.Person>> cached =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isTrue();
        assertThat(cached.get()).isEmpty();
    }

    @Test
    public void cachePersonsQueryResult_lookupKeyNegativeHit_populatedViaPhone_returnsPerson() {
        List<QueryParam> lookupParams =
                List.of(
                        new QueryParam(
                                Persons.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));
        mCacheDao.cachePersonsQueryResult(PKG, List.of(), lookupParams);

        // Person with 'lookup1' is populated via a phone query
        PeopleModels.Person person =
                new PeopleModels.Person(
                        "lookup1",
                        "photo1",
                        "Name 1",
                        1,
                        true,
                        "value1",
                        Persons.Query.SELECTION_TYPE_PHONE,
                        PKG,
                        AUTHORITY);
        List<QueryParam> phoneParams =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));
        mCacheDao.cachePersonsQueryResult(PKG, List.of(person), phoneParams);

        // Querying for lookup key should return the person, without duplicate empty rows
        Optional<List<PeopleModels.Person>> cached =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, lookupParams);
        assertThat(cached.isPresent()).isTrue();
        assertThat(cached.get())
                .containsExactly(
                        new PeopleModels.Person(
                                "lookup1",
                                "photo1",
                                "Name 1",
                                1,
                                true,
                                "lookup1",
                                Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                                PKG,
                                AUTHORITY));
    }

    @Test
    public void cachePersonsQueryResult_lookupKeyUpsert_preservesExistingPersonIdAndJunctions() {
        // Seed phone query mapping for lookup_key 'lookup1'
        List<PeopleModels.Person> initialPersons =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                "photo1",
                                "Name 1",
                                1,
                                true,
                                "value1",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                PKG,
                                AUTHORITY));
        List<QueryParam> phoneParams =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));
        mCacheDao.cachePersonsQueryResult(PKG, initialPersons, phoneParams);
        checkState(
                mCacheDao
                        .getPersonsFromCache(PKG, AUTHORITY, phoneParams)
                        .map(l -> l.equals(initialPersons))
                        .orElse(false),
                "Initial person is expected to be cached");

        // Perform upsert with lookup key query and updated name
        List<PeopleModels.Person> updatedPersons =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                "photo1_updated",
                                "Name 1 Updated",
                                2,
                                true,
                                "lookup1",
                                Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                                PKG,
                                AUTHORITY));
        List<QueryParam> lookupParams =
                List.of(
                        new QueryParam(
                                Persons.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));
        mCacheDao.cachePersonsQueryResult(PKG, updatedPersons, lookupParams);

        // Verify phone query still resolves and returns updated data
        Optional<List<PeopleModels.Person>> cachedPhone =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, phoneParams);
        assertThat(cachedPhone.isPresent()).isTrue();
        PeopleModels.Person expectedPerson =
                new PeopleModels.Person(
                        "lookup1",
                        "photo1_updated",
                        "Name 1 Updated",
                        2,
                        true,
                        "value1",
                        Persons.Query.SELECTION_TYPE_PHONE,
                        PKG,
                        AUTHORITY);
        assertThat(cachedPhone.get()).containsExactly(expectedPerson);
    }

    @Test
    public void cachePersonsQueryResult_lookupKeyEmptyList_deletesExistingPersonRowAndJunctions() {
        // Seed lookup1
        List<PeopleModels.Person> initialPersons =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                "photo1",
                                "Name 1",
                                1,
                                true,
                                "value1",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                PKG,
                                AUTHORITY));
        List<QueryParam> phoneParams =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));
        mCacheDao.cachePersonsQueryResult(PKG, initialPersons, phoneParams);
        checkState(
                mCacheDao
                        .getPersonsFromCache(PKG, AUTHORITY, phoneParams)
                        .map(l -> l.equals(initialPersons))
                        .orElse(false),
                "Initial person is expected to be cached");

        // Cache empty result for lookup1 (contact deleted remotely)
        List<QueryParam> lookupParams =
                List.of(
                        new QueryParam(
                                Persons.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));
        mCacheDao.cachePersonsQueryResult(PKG, List.of(), lookupParams);

        // Lookup query returns empty list (negative cache hit)
        Optional<List<PeopleModels.Person>> cachedLookup =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, lookupParams);
        assertThat(cachedLookup.isPresent()).isTrue();
        assertThat(cachedLookup.get()).isEmpty();
    }

    @Test
    public void getPersonsFromCache_cacheMiss_returnsEmptyOptional() {
        List<QueryParam> params =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));
        Optional<List<PeopleModels.Person>> cached =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isFalse(); // Cache miss
    }

    @Test
    public void getPersonsFromCache_invalidQueryType_ignored() {
        List<QueryParam> params = List.of(new QueryParam("invalid_type", List.of("value1")));
        Optional<List<PeopleModels.Person>> cached =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent())
                .isFalse(); // Should be cache miss because invalid type is ignored
    }

    @Test
    public void cacheGroupsQueryResult_and_getGroupsFromCache_returnsCachedGroups() {
        List<PeopleModels.Group> groups =
                List.of(
                        new PeopleModels.Group(
                                "lookup1",
                                "Title 1",
                                "lookup1",
                                Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                PKG,
                                AUTHORITY));

        List<QueryParam> params =
                List.of(new QueryParam(Groups.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));

        mCacheDao.cacheGroupsQueryResult(PKG, groups, params);

        Optional<List<PeopleModels.Group>> cached =
                mCacheDao.getGroupsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isTrue();
        assertThat(cached.get()).hasSize(1);
        assertThat(cached.get()).containsExactlyElementsIn(groups).inOrder();
    }

    @Test
    public void cacheGroupsQueryResult_emptyList_getGroupsFromCache_returnsEmptyList() {
        List<PeopleModels.Group> groups = List.of();
        List<QueryParam> params =
                List.of(new QueryParam(Groups.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));

        mCacheDao.cacheGroupsQueryResult(PKG, groups, params);

        Optional<List<PeopleModels.Group>> cached =
                mCacheDao.getGroupsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isTrue();
        assertThat(cached.get()).isEmpty();
    }

    @Test
    public void cacheGroupsQueryResult_lookupKeyEmptyList_deletesExistingGroupRow() {
        // Seed group lookup1
        List<PeopleModels.Group> initialGroups =
                List.of(
                        new PeopleModels.Group(
                                "lookup1",
                                "Title 1",
                                "lookup1",
                                Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                PKG,
                                AUTHORITY));
        List<QueryParam> params =
                List.of(new QueryParam(Groups.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));
        mCacheDao.cacheGroupsQueryResult(PKG, initialGroups, params);
        checkState(
                mCacheDao
                        .getGroupsFromCache(PKG, AUTHORITY, params)
                        .map(l -> l.equals(initialGroups))
                        .orElse(false),
                "Initial group is expected to be cached");

        // Cache empty result for lookup1
        mCacheDao.cacheGroupsQueryResult(PKG, List.of(), params);

        // Verify negative cache hit (hit empty list)
        Optional<List<PeopleModels.Group>> cached =
                mCacheDao.getGroupsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isTrue();
        assertThat(cached.get()).isEmpty();
    }

    @Test
    public void getGroupsFromCache_cacheMiss_returnsEmptyOptional() {
        List<QueryParam> params =
                List.of(new QueryParam(Groups.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));
        Optional<List<PeopleModels.Group>> cached =
                mCacheDao.getGroupsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isFalse();
    }

    @Test
    public void getGroupsFromCache_invalidQueryType_ignored() {
        List<QueryParam> params = List.of(new QueryParam("invalid_type", List.of("lookup1")));
        Optional<List<PeopleModels.Group>> cached =
                mCacheDao.getGroupsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isFalse(); // Cache miss because ignored
    }

    @Test
    public void filterUncoveredOrExpiredPersonQueryValues_returnsUncoveredValue() {
        List<PeopleModels.Person> persons =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                null,
                                "Name 1",
                                0,
                                false,
                                "value1",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                PKG,
                                AUTHORITY));
        List<QueryParam> params =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));

        mCacheDao.cachePersonsQueryResult(PKG, persons, params);

        List<String> candidates = List.of("value1", "value2");
        List<String> uncovered =
                mCacheDao.filterUncoveredOrExpiredPersonQueryValues(
                        PKG, Persons.Query.SELECTION_TYPE_PHONE, candidates, 10000);

        assertThat(uncovered).hasSize(1);
        assertThat(uncovered.get(0)).isEqualTo("value2");
    }

    @Test
    public void filterUncoveredOrExpiredPersonQueryValues_expiredValue_returnsExpiredValue() {
        List<PeopleModels.Person> persons =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                null,
                                "Name 1",
                                0,
                                false,
                                "value1",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                PKG,
                                AUTHORITY));
        List<QueryParam> params =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));

        mCacheDao.cachePersonsQueryResult(PKG, persons, params);

        mFakeTime += 100; // Advance time to make it expired

        List<String> candidates = List.of("value1");
        List<String> uncovered =
                mCacheDao.filterUncoveredOrExpiredPersonQueryValues(
                        PKG, Persons.Query.SELECTION_TYPE_PHONE, candidates, 50); // TTL 50 < 100

        assertThat(uncovered).hasSize(1);
        assertThat(uncovered.get(0)).isEqualTo("value1");
    }

    @Test
    public void filterUncoveredOrExpiredGroupQueryValues_returnsUncoveredValue() {
        List<PeopleModels.Group> groups =
                List.of(
                        new PeopleModels.Group(
                                "lookup1",
                                "Title 1",
                                "lookup1",
                                Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                PKG,
                                AUTHORITY));
        List<QueryParam> params =
                List.of(new QueryParam(Groups.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));

        mCacheDao.cacheGroupsQueryResult(PKG, groups, params);

        List<String> candidates = List.of("lookup1", "lookup2");
        List<String> uncovered =
                mCacheDao.filterUncoveredOrExpiredGroupQueryValues(
                        PKG, Groups.Query.SELECTION_TYPE_LOOKUP_KEY, candidates, 10000);

        assertThat(uncovered).hasSize(1);
        assertThat(uncovered.get(0)).isEqualTo("lookup2");
    }

    @Test
    public void filterUncoveredOrExpiredGroupQueryValues_expiredValue_returnsExpiredValue() {
        List<PeopleModels.Group> groups =
                List.of(
                        new PeopleModels.Group(
                                "lookup1",
                                "Title 1",
                                "lookup1",
                                Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                PKG,
                                AUTHORITY));
        List<QueryParam> params =
                List.of(new QueryParam(Groups.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));

        mCacheDao.cacheGroupsQueryResult(PKG, groups, params);

        mFakeTime += 100; // Advance time to make it expired

        List<String> candidates = List.of("lookup1");
        List<String> uncovered =
                mCacheDao.filterUncoveredOrExpiredGroupQueryValues(
                        PKG,
                        Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                        candidates,
                        50); // TTL 50 < 100

        assertThat(uncovered).hasSize(1);
        assertThat(uncovered.get(0)).isEqualTo("lookup1");
    }

    @Test
    public void evictPersons_byPhone_removesFromCache() {
        List<PeopleModels.Person> persons =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                null,
                                "Name 1",
                                0,
                                false,
                                "value1",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                PKG,
                                AUTHORITY));
        List<QueryParam> params =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));

        mCacheDao.cachePersonsQueryResult(PKG, persons, params);

        mCacheDao.evictPersons(PKG, Persons.Query.SELECTION_TYPE_PHONE, List.of("value1"));

        Optional<List<PeopleModels.Person>> cached =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isFalse(); // Should be cache miss after eviction
    }

    @Test
    public void evictGroups_byLookupKey_removesFromCache() {
        List<PeopleModels.Group> groups =
                List.of(
                        new PeopleModels.Group(
                                "lookup1",
                                "Title 1",
                                "lookup1",
                                Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                PKG,
                                AUTHORITY));
        List<QueryParam> params =
                List.of(new QueryParam(Groups.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1")));

        mCacheDao.cacheGroupsQueryResult(PKG, groups, params);

        mCacheDao.evictGroups(PKG, Groups.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("lookup1"));

        Optional<List<PeopleModels.Group>> cached =
                mCacheDao.getGroupsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isFalse(); // Should be cache miss after eviction
    }

    @Test
    public void deleteOutdatedCache_removesExpiredEntries() {
        List<PeopleModels.Person> persons =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                null,
                                "Name 1",
                                0,
                                false,
                                "value1",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                PKG,
                                AUTHORITY));
        List<QueryParam> params =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));

        mCacheDao.cachePersonsQueryResult(PKG, persons, params);

        mFakeTime += 10; // Advance time by 10ms (greater than TTL of 5ms below)

        mCacheDao.deleteOutdatedCache(5);

        Optional<List<PeopleModels.Person>> cached =
                mCacheDao.getPersonsFromCache(PKG, AUTHORITY, params);
        assertThat(cached.isPresent()).isFalse();
    }

    @Test
    public void filterUncoveredOrExpiredPersonQueryValuesForPackages_returnsUncoveredMap() {
        String pkg1 = "com.example.pkg1";
        String pkg2 = "com.example.pkg2";
        String auth1 = "com.example.pkg1.people";

        List<PeopleModels.Person> personsPkg1 =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                null,
                                "Name 1",
                                0,
                                false,
                                "123456",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                pkg1,
                                auth1));
        List<QueryParam> params =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("123456")));

        mCacheDao.cachePersonsQueryResult(pkg1, personsPkg1, params);

        Map<String, List<String>> result =
                mCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                        List.of(pkg1, pkg2),
                        Persons.Query.SELECTION_TYPE_PHONE,
                        List.of("123456", "999999"),
                        10000);

        assertThat(result.get(pkg1)).containsExactly("999999");
        assertThat(result.get(pkg2)).containsExactly("123456", "999999");
    }

    @Test
    public void filterUncoveredOrExpiredPersonQueryValues_expiredValue_returnsExpiredMap() {
        String pkg1 = "com.example.pkg1";
        String auth1 = "com.example.pkg1.people";

        List<PeopleModels.Person> personsPkg1 =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                null,
                                "Name 1",
                                0,
                                false,
                                "123456",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                pkg1,
                                auth1));
        List<QueryParam> params =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("123456")));

        mCacheDao.cachePersonsQueryResult(pkg1, personsPkg1, params);

        mFakeTime += 10;

        Map<String, List<String>> result =
                mCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                        List.of(pkg1),
                        Persons.Query.SELECTION_TYPE_PHONE,
                        List.of("123456"),
                        1);

        assertThat(result.get(pkg1)).containsExactly("123456");
    }

    @Test
    public void filterUncoveredOrExpiredGroupQueryValuesForPackages_returnsUncoveredMap() {
        String pkg1 = "com.example.pkg1";
        String pkg2 = "com.example.pkg2";
        String auth1 = "com.example.pkg1.people";

        List<PeopleModels.Group> groupsPkg1 =
                List.of(
                        new PeopleModels.Group(
                                "group1",
                                "Title 1",
                                "group1",
                                Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                pkg1,
                                auth1));
        List<QueryParam> params =
                List.of(new QueryParam(Groups.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("group1")));

        mCacheDao.cacheGroupsQueryResult(pkg1, groupsPkg1, params);

        Map<String, List<String>> result =
                mCacheDao.filterUncoveredOrExpiredGroupQueryValuesForPackages(
                        List.of(pkg1, pkg2),
                        Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                        List.of("group1", "group2"),
                        10000);

        assertThat(result.get(pkg1)).containsExactly("group2");
        assertThat(result.get(pkg2)).containsExactly("group1", "group2");
    }

    @Test
    public void deletePackageData_singlePackage_removesTargetPackageDataAndPreservesOthers() {
        String pkg1 = "com.example.pkg1";
        String pkg2 = "com.example.pkg2";
        String auth1 = "com.example.pkg1.people";
        String auth2 = "com.example.pkg2.people";
        List<PeopleModels.Person> personsPkg1 =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                "photo1",
                                "Name 1",
                                1,
                                true,
                                "123456",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                pkg1,
                                auth1));
        List<QueryParam> personParamsPkg1 =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("123456")));
        mCacheDao.cachePersonsQueryResult(pkg1, personsPkg1, personParamsPkg1);
        List<PeopleModels.Group> groupsPkg1 =
                List.of(
                        new PeopleModels.Group(
                                "group1",
                                "Title 1",
                                "group1",
                                Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                pkg1,
                                auth1));
        List<QueryParam> groupParamsPkg1 =
                List.of(new QueryParam(Groups.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("group1")));
        mCacheDao.cacheGroupsQueryResult(pkg1, groupsPkg1, groupParamsPkg1);
        List<PeopleModels.Person> personsPkg2 =
                List.of(
                        new PeopleModels.Person(
                                "lookup2",
                                "photo2",
                                "Name 2",
                                1,
                                true,
                                "654321",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                pkg2,
                                auth2));
        List<QueryParam> personParamsPkg2 =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("654321")));
        mCacheDao.cachePersonsQueryResult(pkg2, personsPkg2, personParamsPkg2);

        // Delete package 1 data
        mCacheDao.deletePackageData(pkg1);

        // Verify pkg1 is evicted from cache
        assertThat(mCacheDao.getPersonsFromCache(pkg1, auth1, personParamsPkg1).isPresent())
                .isFalse();
        assertThat(mCacheDao.getGroupsFromCache(pkg1, auth1, groupParamsPkg1).isPresent())
                .isFalse();
        // Verify pkg2 remains intact
        Optional<List<PeopleModels.Person>> cachedPkg2 =
                mCacheDao.getPersonsFromCache(pkg2, auth2, personParamsPkg2);
        assertThat(cachedPkg2.isPresent()).isTrue();
        assertThat(cachedPkg2.get()).hasSize(1);
    }

    @Test
    public void deletePackageData_multiplePackages_removesAllTargetPackagesData() {
        String pkg1 = "com.example.pkg1";
        String pkg2 = "com.example.pkg2";
        String pkg3 = "com.example.pkg3";
        String auth1 = "com.example.pkg1.people";
        String auth2 = "com.example.pkg2.people";
        String auth3 = "com.example.pkg3.people";
        List<PeopleModels.Person> personsPkg1 =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                "photo1",
                                "Name 1",
                                1,
                                true,
                                "111",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                pkg1,
                                auth1));
        List<QueryParam> params1 =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("111")));
        mCacheDao.cachePersonsQueryResult(pkg1, personsPkg1, params1);
        List<PeopleModels.Person> personsPkg2 =
                List.of(
                        new PeopleModels.Person(
                                "lookup2",
                                "photo2",
                                "Name 2",
                                1,
                                true,
                                "222",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                pkg2,
                                auth2));
        List<QueryParam> params2 =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("222")));
        mCacheDao.cachePersonsQueryResult(pkg2, personsPkg2, params2);
        List<PeopleModels.Person> personsPkg3 =
                List.of(
                        new PeopleModels.Person(
                                "lookup3",
                                "photo3",
                                "Name 3",
                                1,
                                true,
                                "333",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                pkg3,
                                auth3));
        List<QueryParam> params3 =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("333")));
        mCacheDao.cachePersonsQueryResult(pkg3, personsPkg3, params3);

        // Delete pkg1 and pkg2 in batch
        mCacheDao.deletePackageData(List.of(pkg1, pkg2));

        assertThat(mCacheDao.getPersonsFromCache(pkg1, auth1, params1).isPresent()).isFalse();
        assertThat(mCacheDao.getPersonsFromCache(pkg2, auth2, params2).isPresent()).isFalse();
        assertThat(mCacheDao.getPersonsFromCache(pkg3, auth3, params3).isPresent()).isTrue();
    }

    @Test
    public void getInstance_returnsSingleton() {
        // Ensure starting from clean state
        PeopleCacheDao.resetInstance();

        PeopleCacheDao instance1 = PeopleCacheDao.getInstance(mContext);
        PeopleCacheDao instance2 = PeopleCacheDao.getInstance(mContext);
        assertThat(instance1).isSameInstanceAs(instance2);

        PeopleCacheDao.resetInstance();
    }
}
