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

import android.net.Uri;
import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleProviderUriTypeTest {

    @Test
    public void testMatchUri_persons() {
        Uri uri = Uri.parse("content://com.android.people/persons");
        assertThat(PeopleProviderUriType.matchUri(uri))
                .isEqualTo(PeopleProviderUriType.PERSON);
    }

    @Test
    public void testMatchUri_groups() {
        Uri uri = Uri.parse("content://com.android.people/groups");
        assertThat(PeopleProviderUriType.matchUri(uri))
                .isEqualTo(PeopleProviderUriType.GROUP);
    }

    @Test
    public void testMatchUri_directories() {
        Uri uri = Uri.parse("content://com.android.people/directories");
        assertThat(PeopleProviderUriType.matchUri(uri))
                .isEqualTo(PeopleProviderUriType.DIRECTORIES);
    }

    @Test
    public void testMatchUri_unknown() {
        Uri uri = Uri.parse("content://com.android.people/unknown");
        assertThat(PeopleProviderUriType.matchUri(uri)).isNull();
    }

    @Test
    public void testMatchUri_withTrailingSlash() {
        Uri uri = Uri.parse("content://com.android.people/persons/");
        assertThat(PeopleProviderUriType.matchUri(uri))
                .isEqualTo(PeopleProviderUriType.PERSON);
    }

    @Test
    public void testToAndFromInternal() {
        assertThat(PeopleProviderUriType.PERSON.toInternal())
                .isEqualTo(android.provider.PeopleContractInternal.UriType.PERSON);
        assertThat(
                        PeopleProviderUriType.fromInternal(
                                android.provider.PeopleContractInternal.UriType.PERSON))
                .isEqualTo(PeopleProviderUriType.PERSON);

        assertThat(PeopleProviderUriType.GROUP.toInternal())
                .isEqualTo(android.provider.PeopleContractInternal.UriType.GROUP);
        assertThat(
                        PeopleProviderUriType.fromInternal(
                                android.provider.PeopleContractInternal.UriType.GROUP))
                .isEqualTo(PeopleProviderUriType.GROUP);

        assertThat(PeopleProviderUriType.DIRECTORIES.toInternal())
                .isEqualTo(android.provider.PeopleContractInternal.UriType.DIRECTORIES);
        assertThat(
                        PeopleProviderUriType.fromInternal(
                                android.provider.PeopleContractInternal.UriType.DIRECTORIES))
                .isEqualTo(PeopleProviderUriType.DIRECTORIES);
    }

    @Test
    public void testDelegationMethods() {
        assertThat(PeopleProviderUriType.PERSON.getProjection()).isNotEmpty();
        assertThat(PeopleProviderUriType.PERSON.buildDirectoryUri("com.example.dir"))
                .isEqualTo(Uri.parse("content://com.example.dir/persons"));
    }
}
