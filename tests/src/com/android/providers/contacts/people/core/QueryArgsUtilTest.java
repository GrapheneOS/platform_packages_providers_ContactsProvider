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
import static org.junit.Assert.assertTrue;

import android.os.Bundle;
import android.provider.PeopleContract;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class QueryArgsUtilTest {

    private static final String PKG_1 = "pkg1";
    private static final String PKG_2 = "pkg2";
    private static final Set<String> VALID_PACKAGES = Set.of(PKG_1, PKG_2);

    private static boolean isPackageValid(String pkg) {
        return VALID_PACKAGES.contains(pkg);
    }

    @Test
    public void unpackQueryArgs_nullArgs_throwsException() {
        assertThrows(IllegalArgumentException.class, () -> QueryArgsUtil.unpackQueryArgs(null));
    }

    @Test
    public void unpackQueryArgs_emptyQueries_throwsException() {
        Bundle args = new PeopleContract.Persons.Query.Builder().build();
        assertThrows(IllegalArgumentException.class, () -> QueryArgsUtil.unpackQueryArgs(args));
    }

    @Test
    public void unpackQueryArgs_missingPackage_throwsException() {
        Bundle query = new Bundle();
        query.putString(
                PeopleContract.QUERY_ARG_SELECTION_TYPE,
                PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY);
        query.putStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE, new String[] {"val1"});

        Bundle args = new Bundle();
        args.putParcelableArrayList(
                PeopleContract.QUERY_ARG_QUERIES, new ArrayList<>(List.of(query)));

        assertThrows(IllegalArgumentException.class, () -> QueryArgsUtil.unpackQueryArgs(args));
    }

    @Test
    public void unpackQueryArgs_missingSelectionType_throwsException() {
        Bundle query = new Bundle();
        query.putString(PeopleContract.QUERY_ARG_PACKAGE, PKG_1);
        query.putStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE, new String[] {"val1"});

        Bundle args = new Bundle();
        args.putParcelableArrayList(
                PeopleContract.QUERY_ARG_QUERIES, new ArrayList<>(List.of(query)));

        assertThrows(IllegalArgumentException.class, () -> QueryArgsUtil.unpackQueryArgs(args));
    }

    @Test
    public void unpackQueryArgs_missingSelectionValue_throwsException() {
        Bundle query = new Bundle();
        query.putString(PeopleContract.QUERY_ARG_PACKAGE, PKG_1);
        query.putString(
                PeopleContract.QUERY_ARG_SELECTION_TYPE,
                PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY);

        Bundle args = new Bundle();
        args.putParcelableArrayList(
                PeopleContract.QUERY_ARG_QUERIES, new ArrayList<>(List.of(query)));

        assertThrows(IllegalArgumentException.class, () -> QueryArgsUtil.unpackQueryArgs(args));
    }

    @Test
    public void unpackQueryArgs_success_preservesOrder() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_2, List.of("key_pkg2"))
                        .addLookupQuery(PKG_1, List.of("key_pkg1_a"))
                        .addLookupQuery(PKG_1, List.of("key_pkg1_b"))
                        .build();

        Map<String, List<QueryParam>> result = QueryArgsUtil.unpackQueryArgs(args);

        assertNotNull(result);
        assertEquals(2, result.size());
        List<String> keys = new ArrayList<>(result.keySet());
        assertEquals(PKG_2, keys.get(0));
        assertEquals(PKG_1, keys.get(1));
        assertEquals(1, result.get(PKG_2).size());
        assertEquals(2, result.get(PKG_1).size());
    }

    @Test
    public void packQueryArgs_success_and_roundtrip() {
        QueryParam param1 =
                QueryParam.of(
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY, List.of("key1"));
        QueryParam param2 =
                QueryParam.of(PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, List.of("12345"));

        Map<String, List<QueryParam>> inputMap =
                Map.of(
                        PKG_1, List.of(param1),
                        PKG_2, List.of(param2));

        Bundle packed = QueryArgsUtil.packQueryArgs(inputMap);
        assertNotNull(packed);

        Map<String, List<QueryParam>> unpacked = QueryArgsUtil.unpackQueryArgs(packed);
        assertEquals(2, unpacked.size());
        assertEquals(1, unpacked.get(PKG_1).size());
        assertEquals(param1, unpacked.get(PKG_1).get(0));
        assertEquals(1, unpacked.get(PKG_2).size());
        assertEquals(param2, unpacked.get(PKG_2).get(0));
    }

    @Test
    public void extractDirectoryQueries_nullArgs_throwsException() {
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        QueryArgsUtil.extractDirectoryQueries(
                                null,
                                PeopleProviderUriType.PERSON,
                                QueryArgsUtilTest::isPackageValid));
    }

    @Test
    public void extractDirectoryQueries_emptyQueries_throwsException() {
        Bundle args = new PeopleContract.Persons.Query.Builder().build();

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        QueryArgsUtil.extractDirectoryQueries(
                                args,
                                PeopleProviderUriType.PERSON,
                                QueryArgsUtilTest::isPackageValid));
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
                        args, PeopleProviderUriType.PERSON, QueryArgsUtilTest::isPackageValid);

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
                        args, PeopleProviderUriType.PERSON, QueryArgsUtilTest::isPackageValid);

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
                        args, PeopleProviderUriType.PERSON, QueryArgsUtilTest::isPackageValid);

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
                        args, PeopleProviderUriType.PERSON, QueryArgsUtilTest::isPackageValid);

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
                        args, PeopleProviderUriType.PERSON, pkg -> false);

        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    public void extractSingleDirectoryQuery_nullArgs_throwsException() {
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        QueryArgsUtil.extractSingleDirectoryQuery(
                                null,
                                PeopleProviderUriType.PERSON,
                                QueryArgsUtilTest::isPackageValid));
    }

    @Test
    public void extractSingleDirectoryQuery_emptyQueries_throwsException() {
        Bundle args = new PeopleContract.Persons.Query.Builder().build();
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        QueryArgsUtil.extractSingleDirectoryQuery(
                                args,
                                PeopleProviderUriType.PERSON,
                                QueryArgsUtilTest::isPackageValid));
    }

    @Test
    public void extractSingleDirectoryQuery_multipleQueries_throwsException() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_1, List.of("key_pkg1"))
                        .addLookupQuery(PKG_2, List.of("key_pkg2"))
                        .build();
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        QueryArgsUtil.extractSingleDirectoryQuery(
                                args,
                                PeopleProviderUriType.PERSON,
                                QueryArgsUtilTest::isPackageValid));
    }

    @Test
    public void extractSingleDirectoryQuery_invalidPackage_throwsException() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery("invalid_pkg", List.of("key_invalid"))
                        .build();
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        QueryArgsUtil.extractSingleDirectoryQuery(
                                args,
                                PeopleProviderUriType.PERSON,
                                QueryArgsUtilTest::isPackageValid));
    }

    @Test
    public void extractDirectoryQueries_malformedSubquery_throwsException() {
        Bundle query = new Bundle();
        query.putString(PeopleContract.QUERY_ARG_PACKAGE, PKG_1);
        // missing selection type
        query.putStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE, new String[] {"val1"});

        Bundle args = new Bundle();
        args.putParcelableArrayList(
                PeopleContract.QUERY_ARG_QUERIES, new ArrayList<>(List.of(query)));

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        QueryArgsUtil.extractDirectoryQueries(
                                args,
                                PeopleProviderUriType.PERSON,
                                QueryArgsUtilTest::isPackageValid));
    }

    @Test
    public void extractSingleDirectoryQuery_multipleQueriesSamePackage_returnsQuery() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_1, List.of("key_pkg1"))
                        .addPhoneQuery(PKG_1, List.of("12345"))
                        .build();
        DirectoryQuery query =
                QueryArgsUtil.extractSingleDirectoryQuery(
                        args, PeopleProviderUriType.PERSON, QueryArgsUtilTest::isPackageValid);
        assertNotNull(query);
        assertEquals(PKG_1, query.getPackageName());
        assertEquals(2, query.queryParams().size());
    }

    @Test
    public void extractSingleDirectoryQuery_malformedSubquery_throwsException() {
        Bundle query = new Bundle();
        query.putString(PeopleContract.QUERY_ARG_PACKAGE, PKG_1);
        // missing selection type
        query.putStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE, new String[] {"val1"});

        Bundle args = new Bundle();
        args.putParcelableArrayList(
                PeopleContract.QUERY_ARG_QUERIES, new ArrayList<>(List.of(query)));

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        QueryArgsUtil.extractSingleDirectoryQuery(
                                args,
                                PeopleProviderUriType.PERSON,
                                QueryArgsUtilTest::isPackageValid));
    }

    @Test
    public void extractSingleDirectoryQuery_success() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_1, List.of("key_pkg1"))
                        .build();
        DirectoryQuery query =
                QueryArgsUtil.extractSingleDirectoryQuery(
                        args, PeopleProviderUriType.PERSON, QueryArgsUtilTest::isPackageValid);
        assertNotNull(query);
        assertEquals(PKG_1, query.getPackageName());
        assertEquals(PeopleProviderUriType.PERSON, query.uriType());
        assertEquals(1, query.queryParams().size());
    }

    @Test
    public void debugString_nullArgs() {
        assertEquals("null", QueryArgsUtil.debugString(null));
    }

    @Test
    public void debugString_validArgs() {
        Bundle args =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(PKG_1, List.of("key_pkg1"))
                        .build();
        String debugStr = QueryArgsUtil.debugString(args);
        assertTrue(debugStr.contains(PKG_1));
        assertTrue(debugStr.contains("key_pkg1"));
    }
}
