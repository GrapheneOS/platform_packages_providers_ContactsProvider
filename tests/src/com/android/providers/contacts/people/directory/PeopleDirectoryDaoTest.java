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
import android.content.pm.ProviderInfo;
import android.database.Cursor;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;
import com.android.providers.contacts.RenamingDelegatingContext;

import static com.android.providers.contacts.people.directory.PeopleDirectoryTestUtils.createProviderInfo;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleDirectoryDaoTest {

    private Context mContext;
    private PeopleDirectoryDbHelper mDbHelper;
    private PeopleDirectoryDao mDao;

    @Before
    public void setUp() {
        mContext =
                new RenamingDelegatingContext(
                        ApplicationProvider.getApplicationContext(), "test_");
        // Delete any existing database
        mContext.deleteDatabase(PeopleDirectoryDbHelper.DATABASE_NAME);
        mDbHelper = new PeopleDirectoryDbHelper(mContext);
        mDao = new PeopleDirectoryDao(mDbHelper);
    }

    @After
    public void tearDown() {
        if (mDbHelper != null) {
            mDbHelper.close();
        }
        mContext.deleteDatabase(PeopleDirectoryDbHelper.DATABASE_NAME);
    }

    @Test
    public void testReplaceAllDirectories_insertsNew() {
        List<ProviderInfo> providers =
                Arrays.asList(
                        createProviderInfo("auth1", "pkg1", true),
                        createProviderInfo("auth2", "pkg2", true));

        mDao.replaceAllDirectories(providers);

        List<PeopleDirectoryInfo> infos = mDao.getDirectoryInfos();
        assertEquals(2, infos.size());
        assertDirectoryInfo("auth1", "pkg1", infos.get(0));
        assertDirectoryInfo("auth2", "pkg2", infos.get(1));
    }

    @Test
    public void testReplaceAllDirectories_emptyListInput_deletesAllRecords() {
        mDao.replaceAllDirectories(
                Arrays.asList(
                        createProviderInfo("auth1", "pkg1", true),
                        createProviderInfo("auth2", "pkg2", true)));
        List<PeopleDirectoryInfo> initialInfos = mDao.getDirectoryInfos();
        assertEquals(2, initialInfos.size());

        mDao.replaceAllDirectories(java.util.Collections.emptyList());

        List<PeopleDirectoryInfo> infos = mDao.getDirectoryInfos();
        assertTrue(infos.isEmpty());
    }

    @Test
    public void testReplaceAllDirectories_deletesRecordsNotInNewList() {
        mDao.replaceAllDirectories(
                Arrays.asList(
                        createProviderInfo("auth1", "pkg1", true),
                        createProviderInfo("auth2", "pkg2", true),
                        createProviderInfo("auth3", "pkg3", true)));

        // Keep auth1, add auth4, removing auth2 and auth3
        mDao.replaceAllDirectories(
                Arrays.asList(
                        createProviderInfo("auth1", "pkg1", true),
                        createProviderInfo("auth4", "pkg4", true)));

        List<PeopleDirectoryInfo> infos = mDao.getDirectoryInfos();
        assertEquals(2, infos.size());

        PeopleDirectoryInfo info1 = null;
        PeopleDirectoryInfo info4 = null;
        for (PeopleDirectoryInfo info : infos) {
            if ("pkg1".equals(info.packageName())) {
                info1 = info;
            } else if ("pkg4".equals(info.packageName())) {
                info4 = info;
            }
        }
        assertNotNull(info1);
        assertDirectoryInfo("auth1", "pkg1", info1);
        assertNotNull(info4);
        assertDirectoryInfo("auth4", "pkg4", info4);
    }

    @Test
    public void testReplaceAllDirectories_updatesExisting() {
        List<ProviderInfo> initialProviders =
                Arrays.asList(
                        createProviderInfo("auth1", "pkg1", true),
                        createProviderInfo("auth2", "pkg2", true));
        mDao.replaceAllDirectories(initialProviders);

        // Update pkg for auth1, and remove auth2, and add auth3
        List<ProviderInfo> updatedProviders =
                Arrays.asList(
                        createProviderInfo("auth1_updated", "pkg1", true),
                        createProviderInfo("auth3", "pkg3", true));
        mDao.replaceAllDirectories(updatedProviders);

        List<PeopleDirectoryInfo> infos = mDao.getDirectoryInfos();
        assertEquals(2, infos.size());
        // We don't guarantee the order, so let's find them
        PeopleDirectoryInfo info1 = null;
        PeopleDirectoryInfo info3 = null;
        for (PeopleDirectoryInfo info : infos) {
            if ("pkg1".equals(info.packageName())) {
                info1 = info;
            } else if ("pkg3".equals(info.packageName())) {
                info3 = info;
            }
        }
        assertNotNull(info1);
        assertDirectoryInfo("auth1_updated", "pkg1", info1);
        assertNotNull(info3);
        assertDirectoryInfo("auth3", "pkg3", info3);
    }

    @Test
    public void testQueryDirectoriesTable() {
        mDao.replaceAllDirectories(Arrays.asList(createProviderInfo("auth1", "pkg1", true)));

        String[] projection =
                new String[] {
                    PeopleDirectoryDbHelper.COLUMN_ID,
                    PeopleDirectoryDbHelper.COLUMN_AUTHORITY,
                    PeopleDirectoryDbHelper.COLUMN_PACKAGE_NAME
                };

        try (Cursor cursor = mDao.queryDirectoriesTable(projection)) {
            assertNotNull(cursor);
            assertEquals(1, cursor.getCount());
            assertTrue(cursor.moveToFirst());
            long id = cursor.getLong(0);
            String auth = cursor.getString(1);
            String pkg = cursor.getString(2);
            assertTrue(id > 0);
            assertEquals("auth1", auth);
            assertEquals("pkg1", pkg);
        }
    }

    @Test
    public void testGetDirectoryInfos_byPackageNames() {
        mDao.replaceAllDirectories(
                Arrays.asList(
                        createProviderInfo("auth1", "pkg1", true),
                        createProviderInfo("auth2", "pkg2", true),
                        createProviderInfo("auth3", "pkg3", true)));

        List<PeopleDirectoryInfo> infos = mDao.getDirectoryInfos(Arrays.asList("pkg1", "pkg2"));
        assertEquals(2, infos.size());

        PeopleDirectoryInfo info1 = null;
        PeopleDirectoryInfo info2 = null;
        for (PeopleDirectoryInfo info : infos) {
            if ("pkg1".equals(info.packageName())) {
                info1 = info;
            }
            if ("pkg2".equals(info.packageName())) {
                info2 = info;
            }
        }
        assertNotNull(info1);
        assertDirectoryInfo("auth1", "pkg1", info1);
        assertNotNull(info2);
        assertDirectoryInfo("auth2", "pkg2", info2);

        // Package name not in the list should return empty list
        List<PeopleDirectoryInfo> infosEmpty = mDao.getDirectoryInfos(Arrays.asList("pkg_invalid"));
        assertTrue(infosEmpty.isEmpty());

        List<PeopleDirectoryInfo> infosNull = mDao.getDirectoryInfos(null);
        assertTrue(infosNull.isEmpty());
    }

    @Test
    public void testGetDirectoryInfos_noParams() {
        mDao.replaceAllDirectories(
                Arrays.asList(
                        createProviderInfo("auth1", "pkg1", true),
                        createProviderInfo("auth2", "pkg2", true)));

        List<PeopleDirectoryInfo> infos = mDao.getDirectoryInfos();
        assertEquals(2, infos.size());
    }

    private void assertDirectoryInfo(
            String expectedAuth, String expectedPkg, PeopleDirectoryInfo actual) {
        assertNotNull(actual);
        assertEquals(expectedAuth, actual.authority());
        assertEquals(expectedPkg, actual.packageName());
    }
}
