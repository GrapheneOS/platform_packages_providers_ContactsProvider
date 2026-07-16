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
    public void getInstance_returnsSingleton() {
        // Ensure starting from clean state
        PeopleCacheDao.resetInstance();

        PeopleCacheDao instance1 = PeopleCacheDao.getInstance(mContext);
        PeopleCacheDao instance2 = PeopleCacheDao.getInstance(mContext);
        assertThat(instance1).isSameInstanceAs(instance2);

        PeopleCacheDao.resetInstance();
    }
}
