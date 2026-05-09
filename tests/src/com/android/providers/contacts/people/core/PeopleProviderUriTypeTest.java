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
    public void testMatchUri_withQueryParam() {
        Uri uri =
                Uri.parse(
                        "content://com.android.people/persons?callingPackage=com.android.contacts");
        assertThat(PeopleProviderUriType.matchUri(uri))
                .isEqualTo(PeopleProviderUriType.PERSON);
    }
}
