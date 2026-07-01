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

package com.android.providers.contacts.people.prefetch;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.provider.PeopleContract;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import com.android.providers.contacts.people.core.PeopleCacheRepository;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

@RunWith(AndroidJUnit4.class)
@SmallTest
public class PeopleDirectoryPrefetcherTest {

    @Mock private Context mContext;
    @Mock private SinglePeopleDirectoryQuerier mSingleDirectoryQuerier;
    @Mock private CallLogsReader mCallLogReader;
    @Mock private ContactsReader mContactsReader;
    @Mock private PeopleCacheRepository mCacheRepository;

    private PeopleDirectoryPrefetcher mPrefetcher;
    private PeopleDirectoryInfo mDirectory;
    private Uri expectedPersonUri;
    private Uri expectedGroupUri;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        // By default, assume all query values are not cached and should be prefetched.
        when(mCacheRepository.filterUncoveredOrExpiredPersonQueryValues(
                        any(), any(), any(), anyLong()))
                .thenAnswer(invocation -> invocation.getArgument(2));
        when(mCacheRepository.filterUncoveredOrExpiredGroupQueryValues(
                        any(), any(), any(), anyLong()))
                .thenAnswer(invocation -> invocation.getArgument(2));
        mPrefetcher =
                new PeopleDirectoryPrefetcher(
                        mContext,
                        mSingleDirectoryQuerier,
                        mCallLogReader,
                        mContactsReader,
                        mCacheRepository);
        mDirectory = new PeopleDirectoryInfo(1, "com.example.authority", "com.example.package");
        expectedPersonUri =
                PeopleContract.Persons.CONTENT_URI
                        .buildUpon()
                        .authority(mDirectory.authority)
                        .build();
        expectedGroupUri =
                PeopleContract.Groups.CONTENT_URI
                        .buildUpon()
                        .authority(mDirectory.authority)
                        .build();
    }

    @Test
    public void testPrefetchDirectory_personLookupKeys() throws Exception {
        mockCallLogLookupKeys(
                new CallLogsReader.LookupItem(
                        CallLogsReader.LookupType.PERSON, "person_lookup1", "com.example.package"));

        mPrefetcher.prefetchDirectory(mDirectory);

        assertPrefetchQuery(
                expectedPersonUri,
                "com.example.package",
                PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                new String[] {"person_lookup1"});
    }

    @Test
    public void testPrefetchDirectory_groupLookupKeys() throws Exception {
        mockCallLogLookupKeys(
                new CallLogsReader.LookupItem(
                        CallLogsReader.LookupType.GROUP, "group_lookup1", "com.example.package"));

        mPrefetcher.prefetchDirectory(mDirectory);

        assertPrefetchQuery(
                expectedGroupUri,
                "com.example.package",
                PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                new String[] {"group_lookup1"});
    }

    @Test
    public void testPrefetchDirectory_phones() throws Exception {
        mockContactsPhones("123-4567", "987-6543");

        mPrefetcher.prefetchDirectory(mDirectory);

        assertPrefetchQuery(
                expectedPersonUri,
                "com.example.package",
                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                new String[] {"123-4567", "987-6543"});
    }

    @Test
    public void testPrefetchDirectory_emails() throws Exception {
        mockContactsEmails("user@example.com");

        mPrefetcher.prefetchDirectory(mDirectory);

        assertPrefetchQuery(
                expectedPersonUri,
                "com.example.package",
                PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL,
                new String[] {"user@example.com"});
    }

    @Test
    public void testPrefetchDirectory_personFilteredOutSkipped() {
        when(mCacheRepository.filterUncoveredOrExpiredPersonQueryValues(
                        any(), any(), any(), anyLong()))
                .thenReturn(new ArrayList<>());
        mockContactsPhones("123-4567");
        mockContactsEmails("user@example.com");

        mPrefetcher.prefetchDirectory(mDirectory);

        verifyNoInteractions(mSingleDirectoryQuerier);
    }

    @Test
    public void testPrefetchDirectory_groupFilteredOutSkipped() {
        when(mCacheRepository.filterUncoveredOrExpiredGroupQueryValues(
                        any(), any(), any(), anyLong()))
                .thenReturn(new ArrayList<>());
        mockCallLogLookupKeys(
                new CallLogsReader.LookupItem(
                        CallLogsReader.LookupType.GROUP, "group_lookup1", "com.example.package"));

        mPrefetcher.prefetchDirectory(mDirectory);

        verifyNoInteractions(mSingleDirectoryQuerier);
    }

    @Test
    public void testPrefetchDirectory_packageMismatchSkipped() {
        mockCallLogLookupKeys(
                new CallLogsReader.LookupItem(
                        CallLogsReader.LookupType.PERSON, "person_lookup1", "com.other.package"));

        mPrefetcher.prefetchDirectory(mDirectory);

        verifyNoInteractions(mSingleDirectoryQuerier);
    }

    private void mockCallLogLookupKeys(CallLogsReader.LookupItem... items) {
        doAnswer(
                        invocation -> {
                            Consumer<List<CallLogsReader.LookupItem>> consumer =
                                    invocation.getArgument(1);
                            consumer.accept(Arrays.asList(items));
                            return null;
                        })
                .when(mCallLogReader)
                .readLookupKeys(anyInt(), any());
    }

    private void mockContactsPhones(String... phones) {
        doAnswer(
                        invocation -> {
                            Consumer<List<String>> consumer = invocation.getArgument(1);
                            consumer.accept(Arrays.asList(phones));
                            return null;
                        })
                .when(mContactsReader)
                .readPhones(anyInt(), any());
    }

    private void mockContactsEmails(String... emails) {
        doAnswer(
                        invocation -> {
                            Consumer<List<String>> consumer = invocation.getArgument(1);
                            consumer.accept(Arrays.asList(emails));
                            return null;
                        })
                .when(mContactsReader)
                .readEmails(anyInt(), any());
    }

    private void assertPrefetchQuery(
            Uri expectedUri,
            String expectedPackage,
            String expectedSelectionType,
            String[] expectedSelectionValues)
            throws Exception {
        ArgumentCaptor<Bundle> bundleCaptor = ArgumentCaptor.forClass(Bundle.class);
        verify(mSingleDirectoryQuerier)
                .queryForRefresh(eq(mDirectory), eq(expectedUri), bundleCaptor.capture(), any());

        Bundle bundle = bundleCaptor.getValue();
        ArrayList<Bundle> queries =
                bundle.getParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, Bundle.class);
        assertThat(queries).hasSize(1);

        Bundle query = queries.get(0);
        assertThat(query.getString(PeopleContract.QUERY_ARG_PACKAGE)).isEqualTo(expectedPackage);
        assertThat(query.getString(PeopleContract.QUERY_ARG_SELECTION_TYPE))
                .isEqualTo(expectedSelectionType);
        assertThat(query.getStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE))
                .isEqualTo(expectedSelectionValues);
    }
}
