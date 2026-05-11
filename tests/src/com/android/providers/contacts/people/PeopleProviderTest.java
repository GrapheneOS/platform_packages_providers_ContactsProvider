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
package com.android.providers.contacts.people;

import android.provider.PeopleContract;
import com.android.providers.contacts.people.core.FakePeopleDirectory;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper;
import com.android.providers.contacts.people.core.PeopleCacheRepository;
import com.android.providers.contacts.people.core.PeopleModels;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.test.IsolatedContext;
import android.test.RenamingDelegatingContext;
import android.test.mock.MockContentResolver;
import android.test.mock.MockContext;
import android.test.mock.MockPackageManager;
import androidx.test.InstrumentationRegistry;
import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleProviderTest {
    private static final String TEST_AUTHORITY_1 = "com.test.provider1";
    private static final String TEST_PACKAGE_1 = "com.test.package1";
    private static final String TEST_AUTHORITY_2 = "com.test.provider2";
    private static final String TEST_PACKAGE_2 = "com.test.package2";
    private MockContentResolver mResolver;
    private IsolatedContext mContext;
    private PeopleProvider mProvider;
    private FakePackageManager mPackageManager;

    private static final String[] FULL_PROJECTION = {
        "lookup_key",
        "display_name",
        PeopleContract.QUERY_ARG_SELECTION_VALUE,
        PeopleContract.QUERY_ARG_SELECTION_TYPE
    };

    private static final String[] BATCH_PROJECTION = {
        "lookup_key",
        "display_name",
        PeopleContract.Directory.DIRECTORY_AUTHORITY,
        PeopleContract.QUERY_ARG_SELECTION_VALUE,
        PeopleContract.QUERY_ARG_SELECTION_TYPE
    };

    @Before
    public void setUp() throws Exception {
        PeopleCacheRepository.resetInstance();
        Context targetContext = InstrumentationRegistry.getTargetContext();
        mResolver = new MockContentResolver();
        mPackageManager = new FakePackageManager();

        targetContext.deleteDatabase("test." + PeopleCacheDbHelper.DATABASE_NAME);
        targetContext.deleteDatabase("test.people_directory.db");

        mContext = createIsolatedContext(targetContext);
    }

    private void startProvider() {
        mProvider = new PeopleProvider();
        ProviderInfo peopleProviderInfo = new ProviderInfo();
        peopleProviderInfo.authority = PeopleContract.AUTHORITY;
        mProvider.attachInfo(mContext, peopleProviderInfo);
        mResolver.addProvider(PeopleContract.AUTHORITY, mProvider);
    }

    @After
    public void tearDown() throws Exception {
        if (mProvider != null) {
            mProvider.shutdown();
        }
    }

    @Test
    public void testQuery_directories() throws Exception {
        setupMockProvider(TEST_AUTHORITY_1, TEST_PACKAGE_1);
        startProvider();
        waitForDirectories(1);
        Uri uri = PeopleContract.Directory.CONTENT_URI;
        try (Cursor result = mResolver.query(uri, null, (Bundle) null, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(1);

            List<String> authorities =
                    getColumnValues(result, PeopleContract.Directory.DIRECTORY_AUTHORITY);
            assertThat(authorities).containsExactly(TEST_AUTHORITY_1);
        }
    }

    @Test
    public void testQuery_discoveryAndRouting() throws Exception {
        setupMockProvider(TEST_AUTHORITY_1, TEST_PACKAGE_1);
        setupMockProvider(TEST_AUTHORITY_2, TEST_PACKAGE_2);
        MatrixCursor cursor1 =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_1",
                            "User One",
                            "lookup_key_1",
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        setupRemoteProvider(TEST_AUTHORITY_1, cursor1);
        MatrixCursor cursor2 =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_2",
                            "User Two",
                            "lookup_key_2",
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        setupRemoteProvider(TEST_AUTHORITY_2, cursor2);
        startProvider();
        waitForDirectories(2);

        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup_key_1"))
                        .addLookupQuery(TEST_PACKAGE_2, List.of("lookup_key_2"))
                        .build();

        try (Cursor result = mResolver.query(queryUri, null, queryArgs, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(2);

            List<String> names = getColumnValues(result, "display_name");
            assertThat(names).containsExactly("User One", "User Two");
        }
    }

    @Test
    public void testQuery_mixedHealthyAndFailingProviders() throws Exception {
        setupMockProvider(TEST_AUTHORITY_1, TEST_PACKAGE_1);
        setupMockProvider(TEST_AUTHORITY_2, TEST_PACKAGE_2);

        MatrixCursor healthyCursor =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_1",
                            "Healthy User",
                            "lookup_key_1",
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        setupRemoteProvider(TEST_AUTHORITY_1, healthyCursor);

        setupMisbehavingProvider(TEST_AUTHORITY_2, new FakePeopleDirectory.ThrowException(null));

        startProvider();
        waitForDirectories(2);

        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup_key_1"))
                        .addLookupQuery(TEST_PACKAGE_2, List.of("lookup_key_2"))
                        .build();

        try (Cursor result = mResolver.query(queryUri, null, queryArgs, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(1);

            List<String> names = getColumnValues(result, "display_name");
            assertThat(names).containsExactly("Healthy User");
        }
    }

    @Test
    public void testQuery_batchQuery_combinesResultsFromMultipleProviders() throws Exception {
        setupMockProvider(TEST_AUTHORITY_1, TEST_PACKAGE_1);
        setupMockProvider(TEST_AUTHORITY_2, TEST_PACKAGE_2);

        // Provider 1 matches the 1st and 3rd lookup.
        MatrixCursor cursor1 =
                createCursor(
                        BATCH_PROJECTION,
                        new Object[] {
                            "lookup_key_1",
                            "name1",
                            TEST_AUTHORITY_1,
                            "555-0001",
                            PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                        },
                        new Object[] {
                            "lookup_key_2",
                            "name2",
                            TEST_AUTHORITY_1,
                            "555-0002",
                            PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                        });
        setupRemoteProvider(TEST_AUTHORITY_1, cursor1);

        MatrixCursor cursor2 =
                createCursor(
                        BATCH_PROJECTION,
                        new Object[] {
                            "lookup_key_3",
                            "name3",
                            TEST_AUTHORITY_2,
                            "555-0003",
                            PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                        },
                        new Object[] {
                            "lookup_key_4",
                            "name4",
                            TEST_AUTHORITY_2,
                            "555-0003", // same number as lookup_key_3
                            PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                        });
        setupRemoteProvider(TEST_AUTHORITY_2, cursor2);

        startProvider();
        waitForDirectories(2);

        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addPhoneQuery(TEST_PACKAGE_1, List.of("555-0001", "555-0002"))
                        .addPhoneQuery(TEST_PACKAGE_2, List.of("555-0003"))
                        .build();

        try (Cursor result = mResolver.query(queryUri, null, queryArgs, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(4);

            List<String> names = getColumnValues(result, "display_name");
            assertThat(names).containsExactly("name1", "name2", "name3", "name4");
        }
    }

    @Test
    public void testQuery_noMatchingDirectories_returnsEmptyCursor() throws Exception {
        startProvider();
        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs = new PeopleContract.Persons.Query.Builder().build();

        try (Cursor result = mResolver.query(queryUri, null, queryArgs, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(0);
            assertThat(result.getColumnNames()).isEqualTo(PeopleModels.PERSON_PROJECTION);
        }
    }

    @Test
    public void testQuery_nullQueryArgs_returnsEmptyCursor() throws Exception {
        startProvider();
        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        try (Cursor result = mResolver.query(queryUri, null, (Bundle) null, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(0);
        }
    }

    @Test
    public void testQuery_invalidSubpathInUri_throwsIllegalArgumentException() {
        startProvider();
        Uri invalidUri =
                PeopleContract.Persons.CONTENT_URI
                        .buildUpon()
                        .appendPath("invalid_subpath")
                        .build();
        IllegalArgumentException thrown =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> mResolver.query(invalidUri, null, (Bundle) null, null));
        assertThat(thrown).hasMessageThat().contains("Unsupported URI");
    }

    @Test
    public void testQuery_invalidUri_throwsIllegalArgumentException() {
        startProvider();
        Uri invalidUri = Uri.parse("content://" + PeopleContract.AUTHORITY + "/invalid_path");
        IllegalArgumentException thrown =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> mResolver.query(invalidUri, null, (Bundle) null, null));
        assertThat(thrown).hasMessageThat().contains("Unsupported URI");
    }

    @Test
    public void testInsert_throwsUnsupportedOperationException() {
        startProvider();
        Uri uri = PeopleContract.Persons.CONTENT_URI;
        assertThrows(
                UnsupportedOperationException.class,
                () -> mResolver.insert(uri, new android.content.ContentValues()));
    }

    @Test
    public void testUpdate_throwsUnsupportedOperationException() {
        startProvider();
        Uri uri = PeopleContract.Persons.CONTENT_URI;
        assertThrows(
                UnsupportedOperationException.class,
                () -> mResolver.update(uri, new android.content.ContentValues(), null, null));
    }

    @Test
    public void testDelete_throwsUnsupportedOperationException() {
        startProvider();
        Uri uri = PeopleContract.Persons.CONTENT_URI;
        assertThrows(UnsupportedOperationException.class, () -> mResolver.delete(uri, null, null));
    }

    private IsolatedContext createIsolatedContext(Context targetContext) {
        MockContext mockContext =
                new MockContext() {
                    @Override
                    public PackageManager getPackageManager() {
                        return mPackageManager;
                    }

                    @Override
                    public ContentResolver getContentResolver() {
                        return mResolver;
                    }

                    @Override
                    public Object getSystemService(String name) {
                        if (Context.USER_SERVICE.equals(name)) {
                            return targetContext.getSystemService(name);
                        }
                        return null;
                    }
                };

        RenamingDelegatingContext renamingContext =
                new RenamingDelegatingContext(mockContext, targetContext, "test.") {
                    @Override
                    public Context getApplicationContext() {
                        return this;
                    }
                };
        return new IsolatedContext(mResolver, renamingContext);
    }

    private MatrixCursor createCursor(String[] projection, Object[]... rows) {
        MatrixCursor cursor = new MatrixCursor(projection);
        for (Object[] row : rows) {
            cursor.addRow(row);
        }
        return cursor;
    }

    private List<String> getColumnValues(Cursor cursor, String columnName) {
        List<String> values = new ArrayList<>();
        int index = cursor.getColumnIndex(columnName);
        while (cursor.moveToNext()) {
            values.add(cursor.getString(index));
        }
        return values;
    }

    private void waitForDirectories(int expectedCount) throws Exception {
        int retries = 50;
        while (retries > 0) {
            try (Cursor c =
                    mResolver.query(
                            PeopleContract.Directory.CONTENT_URI, null, (Bundle) null, null)) {
                if (c != null) {
                    int count = c.getCount();
                    if (count >= expectedCount) {
                        return;
                    }
                }
            }
            Thread.sleep(100);
            retries--;
        }
        throw new RuntimeException("Timed out waiting for directories");
    }

    private void setupMockProvider(String authority, String packageName) {
        ProviderInfo info = new ProviderInfo();
        info.authority = authority;
        info.packageName = packageName;
        info.metaData = new Bundle();
        info.metaData.putBoolean(PeopleContract.Directory.DIRECTORY_METADATA, true);
        mPackageManager.addProvider(info);
    }

    private void setupRemoteProvider(String authority, MatrixCursor cursor) {
        FakePeopleDirectory provider = new FakePeopleDirectory();
        provider.resultCursor = cursor;
        ProviderInfo info = new ProviderInfo();
        info.authority = authority;
        provider.attachInfo(mContext, info);
        mResolver.addProvider(authority, provider);
    }

    private void setupMisbehavingProvider(String authority, FakePeopleDirectory.Behavior behavior) {
        FakePeopleDirectory provider = new FakePeopleDirectory();
        provider.behavior = behavior;
        ProviderInfo info = new ProviderInfo();
        info.authority = authority;
        provider.attachInfo(mContext, info);
        mResolver.addProvider(authority, provider);
    }

    private static class FakePackageManager extends MockPackageManager {
        private final List<PackageInfo> mPackages = new ArrayList<>();

        FakePackageManager() {}

        void addProvider(ProviderInfo provider) {
            PackageInfo pkg = new PackageInfo();
            pkg.packageName = provider.packageName;
            pkg.providers = new ProviderInfo[] {provider};
            mPackages.add(pkg);
        }

        @Override
        public List<PackageInfo> getInstalledPackages(int flags) {
            return mPackages;
        }

        @Override
        public List<ProviderInfo> queryContentProviders(String processName, int uid, int flags) {
            return mPackages.stream()
                    .filter(pkg -> pkg.providers != null)
                    .flatMap(pkg -> java.util.Arrays.stream(pkg.providers))
                    .filter(p -> processName == null || processName.equals(p.processName))
                    .collect(Collectors.toList());
        }
    }
}
