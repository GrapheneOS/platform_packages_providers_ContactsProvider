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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.MatrixCursor;
import android.provider.PeopleContract;
import android.test.mock.MockContentResolver;
import android.test.mock.MockContext;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class SinglePeopleDirectoryQuerierTest {

    private Context mContext;
    private MockContentResolver mMockContentResolver;
    private PeopleDirectoryManager mDirectoryManager;
    private PeopleCacheDao mCacheDao;
    private SinglePeopleDirectoryQuerier mQuerier;
    private PeopleDirectoryInfo mDirectoryInfo;
    private FakePeopleDirectory mMockProvider;

    @Before
    public void setUp() {
        Context appContext = ApplicationProvider.getApplicationContext();
        mMockContentResolver = new MockContentResolver();
        mMockProvider = new FakePeopleDirectory();

        ProviderInfo info = new ProviderInfo();
        info.authority = "com.test.authority";
        mMockProvider.attachInfo(appContext, info);

        mMockContentResolver.addProvider("com.test.authority", mMockProvider);

        mContext =
                new MockContext() {
                    @Override
                    public ContentResolver getContentResolver() {
                        return mMockContentResolver;
                    }

                    @Override
                    public Context getApplicationContext() {
                        return this;
                    }

                    @Override
                    public String getPackageName() {
                        return "com.android.providers.contacts.tests";
                    }
                };

        appContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
        mCacheDao = new PeopleCacheDao(appContext);

        mDirectoryInfo = new PeopleDirectoryInfo(1L, "com.test.authority", "com.test.package");
        mDirectoryManager = mock(PeopleDirectoryManager.class);
        when(mDirectoryManager.getDirectoryInfoByPackageName("com.test.package"))
                .thenReturn(mDirectoryInfo);

        mQuerier = new SinglePeopleDirectoryQuerier(mContext, mDirectoryManager, mCacheDao);
    }

    @Test
    public void testQueryCachedOnly_cacheHit() {
        // First, seed the cache
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
            PeopleContract.Persons.IS_KNOWN,
            PeopleContract.QUERY_ARG_SELECTION_VALUE,
            PeopleContract.QUERY_ARG_SELECTION_TYPE
        };
        MatrixCursor seedCursor = new MatrixCursor(projection);
        seedCursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1",
                    1,
                    1, // isKnown = true
                    "123456",
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                });
        QueryParam queryParam =
                QueryParam.of(PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "123456");
        List<PeopleModels.Person> persons =
                PeopleModels.cursorToPersons(
                        seedCursor, mDirectoryInfo.packageName(), mDirectoryInfo.authority());
        mCacheDao.cachePersonsQueryResult(
                mDirectoryInfo.packageName(), persons, List.of(queryParam));

        DirectoryQuery query =
                DirectoryQuery.of(
                        mDirectoryInfo.packageName(),
                        PeopleProviderUriType.PERSON,
                        List.of(queryParam));

        // Execute queryCachedOnly
        PeopleModels.PeopleQueryResult result = mQuerier.queryCachedOnly(query);

        // Verify result
        assertThat(result).isInstanceOf(PeopleModels.PersonQueryResult.class);
        PeopleModels.Person expected =
                new PeopleModels.Person(
                        "lookup1",
                        "photo1",
                        "name1",
                        1,
                        true,
                        "123456",
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        mDirectoryInfo.packageName(),
                        mDirectoryInfo.authority());
        assertThat(((PeopleModels.PersonQueryResult) result).persons()).containsExactly(expected);

        // Verify provider was NOT queried (cache hit)
        assertThat(mMockProvider.queryCount).isEqualTo(0);
    }

    @Test
    public void testQueryCachedOnly_cacheMiss_returnsNull() {
        QueryParam queryParam =
                QueryParam.of(PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "123456");
        DirectoryQuery query =
                DirectoryQuery.of(
                        mDirectoryInfo.packageName(),
                        PeopleProviderUriType.PERSON,
                        List.of(queryParam));

        // Execute queryCachedOnly
        PeopleModels.PeopleQueryResult result = mQuerier.queryCachedOnly(query);

        // Verify result is null on cache miss
        assertThat(result).isNull();

        // Verify provider was NOT queried
        assertThat(mMockProvider.queryCount).isEqualTo(0);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testQueryCachedOnly_unsupportedQueryType_throwsIllegalArgumentException() {
        QueryParam queryParam = QueryParam.of("unsupported_type", "123");
        DirectoryQuery query =
                DirectoryQuery.of(
                        mDirectoryInfo.packageName(),
                        PeopleProviderUriType.PERSON,
                        List.of(queryParam));

        mQuerier.queryCachedOnly(query);
    }

    @Test
    public void testQueryForRefresh_queriesProviderAndUpdatesCache() {
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
            PeopleContract.Persons.IS_KNOWN,
            PeopleContract.QUERY_ARG_SELECTION_VALUE,
            PeopleContract.QUERY_ARG_SELECTION_TYPE
        };
        MatrixCursor seedCursor = new MatrixCursor(projection);
        seedCursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1",
                    1,
                    0, // isKnown = false
                    "123456",
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                });
        QueryParam queryParam =
                QueryParam.of(PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "123456");
        List<PeopleModels.Person> persons =
                PeopleModels.cursorToPersons(
                        seedCursor, mDirectoryInfo.packageName(), mDirectoryInfo.authority());
        mCacheDao.cachePersonsQueryResult(
                mDirectoryInfo.packageName(), persons, List.of(queryParam));

        DirectoryQuery query =
                DirectoryQuery.of(
                        mDirectoryInfo.packageName(),
                        PeopleProviderUriType.PERSON,
                        List.of(queryParam));

        MatrixCursor directoryCursor = new MatrixCursor(projection);
        directoryCursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1_updated",
                    1,
                    1, // isKnown = true
                    "123456",
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                });
        mMockProvider.resultCursor = directoryCursor;

        PeopleModels.PeopleQueryResult result =
                mQuerier.queryForRefresh(query, null);

        assertThat(result).isInstanceOf(PeopleModels.PersonQueryResult.class);
        PeopleModels.Person expected =
                new PeopleModels.Person(
                        "lookup1",
                        "photo1",
                        "name1_updated",
                        1,
                        true,
                        "123456",
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        mDirectoryInfo.packageName(),
                        mDirectoryInfo.authority());
        assertThat(((PeopleModels.PersonQueryResult) result).persons()).containsExactly(expected);
        assertThat(mMockProvider.queryCount).isEqualTo(1);
        // Verify that the updated result is now stored in the cache
        PeopleModels.PeopleQueryResult cachedResult = mQuerier.queryCachedOnly(query);
        assertThat(((PeopleModels.PersonQueryResult) cachedResult).persons())
                .containsExactly(expected);
        assertThat(mMockProvider.queryCount).isEqualTo(1);
    }

    @Test
    public void testQueryForRefresh_noExistingCache_queriesProviderAndCachesResult() {
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
            PeopleContract.Persons.IS_KNOWN,
            PeopleContract.QUERY_ARG_SELECTION_VALUE,
            PeopleContract.QUERY_ARG_SELECTION_TYPE
        };
        QueryParam queryParam =
                QueryParam.of(PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, "123456");
        DirectoryQuery query =
                DirectoryQuery.of(
                        mDirectoryInfo.packageName(),
                        PeopleProviderUriType.PERSON,
                        List.of(queryParam));

        MatrixCursor directoryCursor = new MatrixCursor(projection);
        directoryCursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1",
                    1,
                    1, // isKnown = true
                    "123456",
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                });
        mMockProvider.resultCursor = directoryCursor;

        PeopleModels.PeopleQueryResult result =
                mQuerier.queryForRefresh(query, null);

        assertThat(result).isInstanceOf(PeopleModels.PersonQueryResult.class);
        PeopleModels.Person expected =
                new PeopleModels.Person(
                        "lookup1",
                        "photo1",
                        "name1",
                        1,
                        true,
                        "123456",
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        mDirectoryInfo.packageName(),
                        mDirectoryInfo.authority());
        assertThat(((PeopleModels.PersonQueryResult) result).persons()).containsExactly(expected);
        assertThat(mMockProvider.queryCount).isEqualTo(1);

        // Verify correct projection was used
        assertThat(mMockProvider.lastProjection)
                .asList()
                .containsExactlyElementsIn(List.of(projection))
                .inOrder();

        // Verify result is now cached
        PeopleModels.PeopleQueryResult cachedResult = mQuerier.queryCachedOnly(query);
        assertThat(((PeopleModels.PersonQueryResult) cachedResult).persons())
                .containsExactly(expected);
        assertThat(mMockProvider.queryCount).isEqualTo(1);
    }
}
