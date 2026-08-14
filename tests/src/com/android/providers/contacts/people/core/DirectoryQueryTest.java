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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.net.Uri;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class DirectoryQueryTest {

    private static final String PKG = "com.example.app";
    private static final String AUTHORITY = "com.example.provider";

    @Test
    public void constructor_nullTarget_throwsNullPointerException() {
        assertThrows(
                NullPointerException.class,
                () -> new DirectoryQuery(null, List.of()));
    }

    @Test
    public void constructor_nullQueryParams_defaultsToEmptyList() {
        DirectoryQuery query = DirectoryQuery.of(PKG, PeopleProviderUriType.PERSON, null);
        assertTrue(query.queryParams().isEmpty());
        assertTrue(query.isEmpty());
    }

    @Test
    public void buildDirectoryUri_personUriType() {
        DirectoryQuery query = DirectoryQuery.of(PKG, PeopleProviderUriType.PERSON, List.of());
        assertEquals(
                Uri.parse("content://com.example.provider/persons"),
                query.buildDirectoryUri(AUTHORITY));
    }

    @Test
    public void buildDirectoryUri_groupUriType() {
        DirectoryQuery query = DirectoryQuery.of(PKG, PeopleProviderUriType.GROUP, List.of());
        assertEquals(
                Uri.parse("content://com.example.provider/groups"),
                query.buildDirectoryUri(AUTHORITY));
    }

    @Test
    public void getPackageNameAndUriType() {
        DirectoryQuery query = DirectoryQuery.of(PKG, PeopleProviderUriType.PERSON, List.of());
        assertEquals(PKG, query.getPackageName());
        assertEquals(PeopleProviderUriType.PERSON, query.uriType());
    }

    @Test
    public void queryParams_immutableCopy() {
        List<QueryParam> mutableList = new ArrayList<>();
        mutableList.add(QueryParam.of("phone", "12345"));
        DirectoryQuery query = DirectoryQuery.of(PKG, PeopleProviderUriType.PERSON, mutableList);

        assertFalse(query.isEmpty());
        assertEquals(1, query.queryParams().size());

        // Modifying original list should not affect the record's list
        mutableList.clear();
        assertEquals(1, query.queryParams().size());

        // Attempting to modify the returned list should throw UnsupportedOperationException
        assertThrows(
                UnsupportedOperationException.class,
                () -> query.queryParams().add(QueryParam.of("email", "a@b.com")));
    }
}
