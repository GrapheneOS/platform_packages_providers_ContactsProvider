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
package com.android.providers.contacts.people.directory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import static com.android.providers.contacts.people.directory.PeopleDirectoryTestUtils.createPackageInfo;
import static com.android.providers.contacts.people.directory.PeopleDirectoryTestUtils.createProviderInfo;
import static com.google.common.truth.Truth.assertThat;

import com.android.providers.contacts.ContactsMockPackageManager;
import com.android.providers.contacts.RenamingDelegatingContext;
import android.provider.PeopleContract;
import android.provider.PeopleContract.Persons;
import com.android.providers.contacts.people.core.PeopleCacheDao;
import com.android.providers.contacts.people.core.PeopleCacheDbHelper;
import com.android.providers.contacts.people.core.PeopleModels;
import com.android.providers.contacts.people.core.QueryParam;

import com.google.common.collect.ImmutableList;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleDirectoryManagerTest {

    private Context mRealContext;
    private RenamingDelegatingContext mRenamingContext;
    private MockContext mMockContext;
    private ContactsMockPackageManager mMockPackageManager;
    private PeopleDirectoryManager mManager;

    @Before
    public void setUp() {
        mRealContext = ApplicationProvider.getApplicationContext();
        mRenamingContext = new RenamingDelegatingContext(mRealContext, "test_");
        mRenamingContext.deleteDatabase(PeopleDirectoryDbHelper.DATABASE_NAME);
        mRenamingContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
        PeopleCacheDao.resetInstance();
        mMockPackageManager = new ContactsMockPackageManager(mRealContext);
        mMockContext = new MockContext(mRenamingContext, mMockPackageManager);
        PeopleCacheDao cacheDao = PeopleCacheDao.getInstance(mMockContext);
        mManager = new PeopleDirectoryManager(mMockContext, cacheDao);
    }

    @After
    public void tearDown() {
        // Clean up the test databases
        PeopleCacheDao.resetInstance();
        mRenamingContext.deleteDatabase(PeopleDirectoryDbHelper.DATABASE_NAME);
        mRenamingContext.deleteDatabase(PeopleCacheDbHelper.DATABASE_NAME);
    }

    @Test
    public void testDiscoverAndSyncDirectories() {
        // Prepare mock packages and providers
        List<PackageInfo> packages = new ArrayList<>();

        // Package with a valid PeopleDirectory provider
        packages.add(createPackageInfo("com.test.pkg1", "com.test.pkg1.auth", true));

        // Package with an invalid provider (no metadata)
        packages.add(createPackageInfo("com.test.pkg2", "com.test.pkg2.auth", false));

        // Package with a valid PeopleDirectory provider but false metadata
        PackageInfo pkg3 = createPackageInfo("com.test.pkg3", "com.test.pkg3.auth", true);
        pkg3.providers[0].metaData.putBoolean(PeopleContract.Directory.DIRECTORY_PROPERTY, false);
        packages.add(pkg3);

        mMockPackageManager.setInstalledPackages(packages);

        // Run the discovery
        mManager.discoverAndSyncDirectories();

        // Verify that only the valid provider was saved
        List<PeopleDirectoryInfo> infos = mManager.getAllDirectoryInfos();
        assertEquals(1, infos.size());
        assertDirectoryInfo("com.test.pkg1.auth", "com.test.pkg1", infos.get(0));
    }

    @Test
    public void testDiscoverAndSyncDirectories_ignoresPackagesWithMultipleProviders() {
        List<PackageInfo> packages = new ArrayList<>();

        packages.add(createPackageInfo("com.test.pkg1", "com.test.pkg1.auth", true));

        PackageInfo multiPkg = new PackageInfo();
        multiPkg.packageName = "com.test.pkg2";
        ProviderInfo provider1 = createProviderInfo("com.test.pkg2.auth1", "com.test.pkg2", true);
        ProviderInfo provider2 = createProviderInfo("com.test.pkg2.auth2", "com.test.pkg2", true);
        multiPkg.providers = new ProviderInfo[] {provider1, provider2};
        packages.add(multiPkg);

        mMockPackageManager.setInstalledPackages(packages);

        mManager.discoverAndSyncDirectories();

        List<PeopleDirectoryInfo> infos = mManager.getAllDirectoryInfos();
        assertEquals(1, infos.size());
        assertDirectoryInfo("com.test.pkg1.auth", "com.test.pkg1", infos.get(0));
    }

    @Test
    public void testQueryDirectoriesTable() {
        // Setup database with one entry
        mMockPackageManager.setInstalledPackages(
                ImmutableList.of(createPackageInfo("com.test.pkg", "com.test.auth", true)));
        mManager.discoverAndSyncDirectories();

        String[] projection =
                new String[] {
                    PeopleContract.Directory.DIRECTORY_AUTHORITY,
                    PeopleContract.Directory.PACKAGE_NAME
                };

        try (Cursor cursor = mManager.queryDirectoriesTable(pkg -> true, projection)) {
            assertNotNull(cursor);
            assertEquals(1, cursor.getCount());
            assertTrue(cursor.moveToFirst());
            assertEquals("com.test.auth", cursor.getString(0));
            assertEquals("com.test.pkg", cursor.getString(1));
        }
    }

    @Test
    public void testQueryDirectoriesTable_withVisibilityFiltering() {
        // Setup database with two entries
        mMockPackageManager.setInstalledPackages(
                ImmutableList.of(
                        createPackageInfo("com.visible.pkg", "com.visible.auth", true),
                        createPackageInfo("com.hidden.pkg", "com.hidden.auth", true)));
        mManager.discoverAndSyncDirectories();

        String[] projection = new String[] {PeopleContract.Directory.PACKAGE_NAME};

        try (Cursor cursor =
                mManager.queryDirectoriesTable(pkg -> "com.visible.pkg".equals(pkg), projection)) {
            assertNotNull(cursor);
            assertEquals(1, cursor.getCount());
            assertTrue(cursor.moveToFirst());
            assertEquals("com.visible.pkg", cursor.getString(0));
        }
    }

    @Test
    public void testGetDirectoryInfosByPackageNames() {
        // Setup database with multiple entries
        mMockPackageManager.setInstalledPackages(
                ImmutableList.of(
                        createPackageInfo("com.test.pkg1", "com.test.auth1", true),
                        createPackageInfo("com.test.pkg2", "com.test.auth2", true),
                        createPackageInfo("com.test.pkg3", "com.test.auth3", true)));
        mManager.discoverAndSyncDirectories();

        // Query for specific packages
        List<PeopleDirectoryInfo> infos =
                mManager.getDirectoryInfosByPackageNames(
                        Arrays.asList("com.test.pkg1", "com.test.pkg3"));
        assertEquals(2, infos.size());

        PeopleDirectoryInfo info1 = null;
        PeopleDirectoryInfo info3 = null;
        for (PeopleDirectoryInfo info : infos) {
            if ("com.test.pkg1".equals(info.packageName())) {
                info1 = info;
            } else if ("com.test.pkg3".equals(info.packageName())) {
                info3 = info;
            }
        }
        assertDirectoryInfo("com.test.auth1", "com.test.pkg1", info1);
        assertDirectoryInfo("com.test.auth3", "com.test.pkg3", info3);
    }

    @Test
    public void testGetAllDirectoryInfos() {
        // Setup database with multiple entries
        mMockPackageManager.setInstalledPackages(
                ImmutableList.of(
                        createPackageInfo("com.test.pkg1", "com.test.auth1", true),
                        createPackageInfo("com.test.pkg2", "com.test.auth2", true)));
        mManager.discoverAndSyncDirectories();

        List<PeopleDirectoryInfo> infos = mManager.getAllDirectoryInfos();
        assertEquals(2, infos.size());
    }

    @Test
    public void testGetDirectoryInfoByAuthority() {
        mMockPackageManager.setInstalledPackages(
                ImmutableList.of(
                        createPackageInfo("com.test.pkg1", "com.test.auth1", true),
                        createPackageInfo("com.test.pkg2", "com.test.auth2", true)));
        mManager.discoverAndSyncDirectories();

        PeopleDirectoryInfo info = mManager.getDirectoryInfoByAuthority("com.test.auth1");
        assertDirectoryInfo("com.test.auth1", "com.test.pkg1", info);

        PeopleDirectoryInfo infoNull = mManager.getDirectoryInfoByAuthority("non_existent_auth");
        assertNull(infoNull);
    }

    @Test
    public void testGetDirectoryInfoByPackageName() {
        mMockPackageManager.setInstalledPackages(
                ImmutableList.of(
                        createPackageInfo("com.test.pkg1", "com.test.auth1", true),
                        createPackageInfo("com.test.pkg2", "com.test.auth2", true)));
        mManager.discoverAndSyncDirectories();

        PeopleDirectoryInfo info = mManager.getDirectoryInfoByPackageName("com.test.pkg1");
        assertDirectoryInfo("com.test.auth1", "com.test.pkg1", info);

        PeopleDirectoryInfo infoNull = mManager.getDirectoryInfoByPackageName("non_existent_pkg");
        assertNull(infoNull);
    }

    @Test
    public void testCacheInvalidationOnSync() {
        // 1. Initial sync with pkg1
        mMockPackageManager.setInstalledPackages(
                ImmutableList.of(createPackageInfo("com.test.pkg1", "com.test.auth1", true)));
        mManager.discoverAndSyncDirectories();

        // 2. Get info (caches it)
        List<PeopleDirectoryInfo> infos1 = mManager.getAllDirectoryInfos();
        assertEquals(1, infos1.size());
        assertDirectoryInfo("com.test.auth1", "com.test.pkg1", infos1.get(0));

        // 3. Update packages to pkg2
        mMockPackageManager.setInstalledPackages(
                ImmutableList.of(createPackageInfo("com.test.pkg2", "com.test.auth2", true)));
        mManager.discoverAndSyncDirectories(); // Should invalidate cache

        // 4. Get info again (should be updated)
        List<PeopleDirectoryInfo> infos2 = mManager.getAllDirectoryInfos();
        assertEquals(1, infos2.size());
        assertDirectoryInfo("com.test.auth2", "com.test.pkg2", infos2.get(0));
    }

    @Test
    public void testDiscoverAndSyncDirectories_purgesRemovedPackageCache() {
        mMockPackageManager.setInstalledPackages(
                ImmutableList.of(
                        createPackageInfo("com.test.pkg1", "com.test.auth1", true),
                        createPackageInfo("com.test.pkg2", "com.test.auth2", true)));
        mManager.discoverAndSyncDirectories();
        PeopleCacheDao cacheDao = PeopleCacheDao.getInstance(mMockContext);
        List<PeopleModels.Person> personsPkg1 =
                List.of(
                        new PeopleModels.Person(
                                "lookup1",
                                "photo1",
                                "Name 1",
                                1,
                                true,
                                "value1",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                "com.test.pkg1",
                                "com.test.auth1"));
        List<QueryParam> paramsPkg1 =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value1")));
        cacheDao.cachePersonsQueryResult("com.test.pkg1", personsPkg1, paramsPkg1);
        List<PeopleModels.Person> personsPkg2 =
                List.of(
                        new PeopleModels.Person(
                                "lookup2",
                                "photo2",
                                "Name 2",
                                1,
                                true,
                                "value2",
                                Persons.Query.SELECTION_TYPE_PHONE,
                                "com.test.pkg2",
                                "com.test.auth2"));
        List<QueryParam> paramsPkg2 =
                List.of(new QueryParam(Persons.Query.SELECTION_TYPE_PHONE, List.of("value2")));
        cacheDao.cachePersonsQueryResult("com.test.pkg2", personsPkg2, paramsPkg2);
        assertThat(
                        cacheDao.getPersonsFromCache("com.test.pkg1", "com.test.auth1", paramsPkg1)
                                .isPresent())
                .isTrue();
        assertThat(
                        cacheDao.getPersonsFromCache("com.test.pkg2", "com.test.auth2", paramsPkg2)
                                .isPresent())
                .isTrue();

        mMockPackageManager.setInstalledPackages(
                ImmutableList.of(createPackageInfo("com.test.pkg2", "com.test.auth2", true)));
        mManager.discoverAndSyncDirectories();

        assertThat(
                        cacheDao.getPersonsFromCache("com.test.pkg1", "com.test.auth1", paramsPkg1)
                                .isPresent())
                .isFalse();
        assertThat(
                        cacheDao.getPersonsFromCache("com.test.pkg2", "com.test.auth2", paramsPkg2)
                                .isPresent())
                .isTrue();

        List<PeopleDirectoryInfo> dirs = mManager.getAllDirectoryInfos();
        assertThat(dirs).hasSize(1);
        assertThat(dirs.get(0).packageName()).isEqualTo("com.test.pkg2");
    }

    private void assertDirectoryInfo(
            String expectedAuth, String expectedPkg, PeopleDirectoryInfo actual) {
        assertNotNull(actual);
        assertEquals(expectedAuth, actual.authority());
        assertEquals(expectedPkg, actual.packageName());
    }

    /**
     * A mock Context that delegates to RenamingDelegatingContext for database operations and
     * provides a MockPackageManager.
     */
    private static class MockContext extends ContextWrapper {
        private final PackageManager mPackageManager;

        MockContext(Context base, PackageManager packageManager) {
            super(base);
            mPackageManager = packageManager;
        }

        @Override
        public PackageManager getPackageManager() {
            return mPackageManager;
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }
    }
}
