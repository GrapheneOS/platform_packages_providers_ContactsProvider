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
import static org.junit.Assert.assertThrows;

import android.os.Bundle;
import android.provider.PeopleContract;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class QueryArgsUtilTest {

    private static final String PKG_1 = "pkg1";
    private static final String PKG_2 = "pkg2";

    private static final PeopleDirectoryInfo DIR_1 = new PeopleDirectoryInfo(1L, "auth1", PKG_1);
    private static final PeopleDirectoryInfo DIR_2 = new PeopleDirectoryInfo(2L, "auth2", PKG_2);

    private static List<PeopleDirectoryInfo> directoryLookup(List<String> pkgs) {
        List<PeopleDirectoryInfo> dirs = new ArrayList<>();
        if (pkgs.contains(PKG_1)) dirs.add(DIR_1);
        if (pkgs.contains(PKG_2)) dirs.add(DIR_2);
        return dirs;
    }

    @Test
    public void extractDirectoryQueries_nullArgs() {
        List<DirectoryQuery> result =
                QueryArgsUtil.extractDirectoryQueries(
                        null, PeopleProviderUriType.PERSON, pkgs -> Collections.emptyList());
        assertNull(result);
    }

    @Test
    public void extractDirectoryQueries_emptyQueries() {
        Bundle args = new PeopleContract.Persons.Query.Builder().build();

        List<DirectoryQuery> result =
                QueryArgsUtil.extractDirectoryQueries(
                        args, PeopleProviderUriType.PERSON, pkgs -> Collections.emptyList());
        assertNull(result);
    }

    @Test
    public void extractDirectoryQueries_matchSuccessful() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_1, List.of("key_pkg1"))
                        .addLookupQuery(PKG_2, List.of("key_pkg2"))
                        .build();

        List<DirectoryQuery> result =
                QueryArgsUtil.extractDirectoryQueries(
                        args, PeopleProviderUriType.PERSON, QueryArgsUtilTest::directoryLookup);

        assertNotNull(result);
        assertEquals(2, result.size());
        assertEquals(PKG_1, result.get(0).getPackageName());
        assertEquals(PeopleProviderUriType.PERSON, result.get(0).uriType());
        assertEquals(PKG_2, result.get(1).getPackageName());
        assertEquals(PeopleProviderUriType.PERSON, result.get(1).uriType());
    }

    @Test
    public void extractDirectoryQueries_preservesOrder() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_2, List.of("key_pkg2"))
                        .addLookupQuery(PKG_1, List.of("key_pkg1"))
                        .build();

        List<DirectoryQuery> result =
                QueryArgsUtil.extractDirectoryQueries(
                        args, PeopleProviderUriType.PERSON, QueryArgsUtilTest::directoryLookup);

        assertNotNull(result);
        assertEquals(2, result.size());
        // Order should match input: pkg2 first, then pkg1
        assertEquals(PKG_2, result.get(0).getPackageName());
        assertEquals(PKG_1, result.get(1).getPackageName());
    }

    @Test
    public void extractDirectoryQueries_duplicatePackages() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_1, List.of("key_pkg1_a"))
                        .addLookupQuery(PKG_2, List.of("key_pkg2"))
                        .addLookupQuery(PKG_1, List.of("key_pkg1_b"))
                        .build();

        List<DirectoryQuery> result =
                QueryArgsUtil.extractDirectoryQueries(
                        args, PeopleProviderUriType.PERSON, QueryArgsUtilTest::directoryLookup);

        assertNotNull(result);
        assertEquals(2, result.size());
        // Order should match first appearance: pkg1 first, then pkg2
        assertEquals(PKG_1, result.get(0).getPackageName());
        assertEquals(PKG_2, result.get(1).getPackageName());

        // Verify that pkg1 target contains 2 query params
        assertEquals(2, result.get(0).queryParams().size());
        // Verify that pkg2 target contains 1 query param
        assertEquals(1, result.get(1).queryParams().size());
    }

    @Test
    public void extractDirectoryQueries_invalidPackage_skipped() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_1, List.of("key_pkg1"))
                        .addLookupQuery("invalid_pkg", List.of("key_invalid"))
                        .addLookupQuery(PKG_2, List.of("key_pkg2"))
                        .build();

        List<DirectoryQuery> result =
                QueryArgsUtil.extractDirectoryQueries(
                        args, PeopleProviderUriType.PERSON, QueryArgsUtilTest::directoryLookup);

        assertNotNull(result);
        assertEquals(2, result.size());
        // Only valid packages should be included, preserving order
        assertEquals(PKG_1, result.get(0).getPackageName());
        assertEquals(PKG_2, result.get(1).getPackageName());
    }

    @Test
    public void extractDirectoryQueries_noMatchingDirectories() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_1, List.of("key_pkg1"))
                        .build();

        List<DirectoryQuery> result =
                QueryArgsUtil.extractDirectoryQueries(
                        args, PeopleProviderUriType.PERSON, pkgs -> Collections.emptyList());

        assertNull(result);
    }

    @Test
    public void extractSingleQueryTargetPackage_emptyQueries_throwsException() {
        Bundle args = new PeopleContract.Persons.Query.Builder().build();
        assertThrows(
                IllegalArgumentException.class,
                () -> QueryArgsUtil.extractSingleQueryTargetPackage(args));
    }

    @Test
    public void extractSingleQueryTargetPackage_multipleQueries_throwsException() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_1, List.of("key_pkg1"))
                        .addLookupQuery(PKG_2, List.of("key_pkg2"))
                        .build();
        assertThrows(
                IllegalArgumentException.class,
                () -> QueryArgsUtil.extractSingleQueryTargetPackage(args));
    }

    @Test
    public void extractSingleQueryTargetPackage_missingPackage_throwsException() {
        // Put empty query without package name
        Bundle query = new Bundle();
        Bundle args = new Bundle();
        args.putParcelableArrayList(
                PeopleContract.QUERY_ARG_QUERIES, new ArrayList<>(List.of(query)));

        assertThrows(
                IllegalArgumentException.class,
                () -> QueryArgsUtil.extractSingleQueryTargetPackage(args));
    }

    @Test
    public void extractSingleQueryTargetPackage_success() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_1, List.of("key_pkg1"))
                        .build();
        String result = QueryArgsUtil.extractSingleQueryTargetPackage(args);
        assertEquals(PKG_1, result);
    }
}
