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

import android.content.ContentProvider;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.PeopleContract;
import android.test.mock.MockContentResolver;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.test.mock.MockContext;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class SinglePeopleDirectoryQuerierTest {

    private Context mContext;
    private MockContentResolver mMockContentResolver;
    private PeopleCacheRepository mPeopleDb;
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
        mPeopleDb = new PeopleCacheRepository(appContext);

        mQuerier = new SinglePeopleDirectoryQuerier(mContext, mPeopleDb);

        mDirectoryInfo = new PeopleDirectoryInfo(1L, "com.test.authority", "com.test.package");
    }

    @Test
    public void testQuery_cacheHit() {
        // First, seed the cache
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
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
                    "123456",
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                });
        mPeopleDb.cachePersonsQueryResult(mDirectoryInfo.packageName, seedCursor);

        // Prepare query args
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addPhoneQuery(mDirectoryInfo.packageName, Arrays.asList("123456"))
                        .build();

        Uri uri = Uri.parse("content://com.test.authority/persons");

        // Execute query
        PeopleModels.PeopleQueryResult result =
                mQuerier.query(mDirectoryInfo, uri, queryArgs, null);

        // Verify result
        assertThat(result).isInstanceOf(PeopleModels.PersonQueryResult.class);
        PeopleModels.Person expected =
                new PeopleModels.Person(
                        "lookup1",
                        "photo1",
                        "name1",
                        1,
                        "123456",
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        mDirectoryInfo.packageName,
                        mDirectoryInfo.authority);
        assertThat(((PeopleModels.PersonQueryResult) result).persons()).containsExactly(expected);

        // Verify provider was NOT queried (cache hit)
        assertThat(mMockProvider.queryCount).isEqualTo(0);
    }

    @Test
    public void testQuery_cacheMiss() {
        // Prepare query args
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addPhoneQuery(mDirectoryInfo.packageName, Arrays.asList("123456"))
                        .build();

        Uri uri = Uri.parse("content://com.test.authority/persons");

        // Mock directory response
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
            PeopleContract.QUERY_ARG_SELECTION_VALUE,
            PeopleContract.QUERY_ARG_SELECTION_TYPE
        };
        MatrixCursor directoryCursor = new MatrixCursor(projection);
        directoryCursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1",
                    1,
                    "123456",
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                });
        mMockProvider.resultCursor = directoryCursor;

        // Execute query
        PeopleModels.PeopleQueryResult result =
                mQuerier.query(mDirectoryInfo, uri, queryArgs, null);

        // Verify result
        assertThat(result).isInstanceOf(PeopleModels.PersonQueryResult.class);
        PeopleModels.Person expected =
                new PeopleModels.Person(
                        "lookup1",
                        "photo1",
                        "name1",
                        1,
                        "123456",
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        mDirectoryInfo.packageName,
                        mDirectoryInfo.authority);
        assertThat(((PeopleModels.PersonQueryResult) result).persons()).containsExactly(expected);

        // Verify provider WAS queried
        assertThat(mMockProvider.queryCount).isEqualTo(1);

        // Verify correct projection was used
        assertThat(mMockProvider.lastProjection)
                .asList()
                .containsExactlyElementsIn(Arrays.asList(projection))
                .inOrder();

        // Verify it was cached (next call should be cache hit)
        mQuerier.query(mDirectoryInfo, uri, queryArgs, null);
        assertThat(mMockProvider.queryCount).isEqualTo(1);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testQuery_noQueries() {
        Bundle queryArgs = new Bundle();
        Uri uri = Uri.parse("content://com.test.authority/persons");

        mQuerier.query(mDirectoryInfo, uri, queryArgs, null);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testQuery_unsupportedQueryType() {
        Bundle queryArgs = new Bundle();
        Bundle queryBundle = new Bundle();
        queryBundle.putString(PeopleContract.QUERY_ARG_SELECTION_TYPE, "unsupported_type");
        queryBundle.putStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE, new String[] {"123"});
        ArrayList<Bundle> queries = new ArrayList<>();
        queries.add(queryBundle);
        queryArgs.putParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, queries);

        Uri uri = Uri.parse("content://com.test.authority/persons");

        mQuerier.query(mDirectoryInfo, uri, queryArgs, null);
    }

    @Test
    public void testQueryForRefresh() {
        String[] projection = {
            PeopleContract.Persons.LOOKUP_KEY,
            PeopleContract.Persons.PHOTO_URI,
            PeopleContract.Persons.DISPLAY_NAME,
            PeopleContract.Persons.CAPABILITY,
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
                    "123456",
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                });
        mPeopleDb.cachePersonsQueryResult(mDirectoryInfo.packageName, seedCursor);

        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addPhoneQuery(mDirectoryInfo.packageName, Arrays.asList("123456"))
                        .build();

        Uri uri = Uri.parse("content://com.test.authority/persons");

        MatrixCursor directoryCursor = new MatrixCursor(projection);
        directoryCursor.addRow(
                new Object[] {
                    "lookup1",
                    "photo1",
                    "name1_updated",
                    1,
                    "123456",
                    PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                });
        mMockProvider.resultCursor = directoryCursor;

        PeopleModels.PeopleQueryResult result =
                mQuerier.queryForRefresh(mDirectoryInfo, uri, queryArgs, null);

        assertThat(result).isInstanceOf(PeopleModels.PersonQueryResult.class);
        PeopleModels.Person expected =
                new PeopleModels.Person(
                        "lookup1",
                        "photo1",
                        "name1_updated",
                        1,
                        "123456",
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                        mDirectoryInfo.packageName,
                        mDirectoryInfo.authority);
        assertThat(((PeopleModels.PersonQueryResult) result).persons()).containsExactly(expected);
        assertThat(mMockProvider.queryCount).isEqualTo(1);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testQuery_invalidUri() {
        Bundle queryArgs = new Bundle();
        Uri uri = Uri.parse("content://com.test.authority/invalid");

        mQuerier.query(mDirectoryInfo, uri, queryArgs, null);
    }
}
