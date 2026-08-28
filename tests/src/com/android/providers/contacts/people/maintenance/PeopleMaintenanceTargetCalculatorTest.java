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
package com.android.providers.contacts.people.maintenance;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.provider.PeopleContract.Groups;
import android.provider.PeopleContract.Persons;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.people.PeopleProviderDefaults;
import com.android.providers.contacts.people.core.DirectoryQuery;
import com.android.providers.contacts.people.core.MergedDirectoryQueries;
import com.android.providers.contacts.people.core.PeopleCacheDao;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.core.QueryParam;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.prefetch.CallLogsReader;
import com.android.providers.contacts.people.prefetch.CallLogsReader.LookupItem;
import com.android.providers.contacts.people.prefetch.CallLogsReader.LookupType;
import com.android.providers.contacts.people.prefetch.ContactsReader;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleMaintenanceTargetCalculatorTest {

    private static final PeopleDirectoryInfo DIR_1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
    private static final PeopleDirectoryInfo DIR_2 = new PeopleDirectoryInfo(2L, "auth2", "pkg2");

    @Mock private CallLogsReader mMockCallLogsReader;
    @Mock private ContactsReader mMockContactsReader;
    @Mock private PeopleCacheDao mMockCacheDao;
    @Mock private PeopleDirectoryManager mMockDirectoryManager;

    private PeopleMaintenanceTargetCalculator mCalculator;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        mCalculator =
                new PeopleMaintenanceTargetCalculator(
                        mMockCallLogsReader,
                        mMockContactsReader,
                        mMockCacheDao,
                        mMockDirectoryManager,
                        pkg -> true,
                        PeopleProviderDefaults.DATABASE_READ_CHUNK_SIZE,
                        PeopleProviderDefaults.CACHE_TTL_MS);

        when(mMockDirectoryManager.getAllDirectoryInfos()).thenReturn(List.of(DIR_1, DIR_2));
        when(mMockDirectoryManager.getDirectoryInfoByPackageName("pkg1")).thenReturn(DIR_1);
        when(mMockDirectoryManager.getDirectoryInfoByPackageName("pkg2")).thenReturn(DIR_2);

        doAnswer(invocation -> null).when(mMockCallLogsReader).readLookupKeys(anyInt(), any());
        doAnswer(invocation -> null).when(mMockContactsReader).readPhones(anyInt(), any());
        doAnswer(invocation -> null).when(mMockContactsReader).readEmails(anyInt(), any());
    }

    @Test
    public void calculateMissingForAll_whenReadersEmpty_returnsEmptyTargets() {
        MergedDirectoryQueries targets = mCalculator.calculateMissingForAll(null);

        assertThat(targets.getChunkedQueries(Integer.MAX_VALUE)).isEmpty();
    }

    @Test
    public void calculateMissingForAll_whenReadersHaveMissingValues_returnsQueries() {
        stubCallLogs(
                new LookupItem(LookupType.PERSON, "person_key_1", "pkg1"),
                new LookupItem(LookupType.GROUP, "group_key_1", "pkg1"));
        stubPhones("1234567890");
        stubEmails("email@example.com");
        when(mMockCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                        eq(List.of("pkg1")),
                        eq(Persons.Query.SELECTION_TYPE_LOOKUP_KEY),
                        eq(List.of("person_key_1")),
                        anyLong()))
                .thenReturn(Map.of("pkg1", List.of("person_key_1")));
        when(mMockCacheDao.filterUncoveredOrExpiredGroupQueryValuesForPackages(
                        eq(List.of("pkg1")),
                        eq(Groups.Query.SELECTION_TYPE_LOOKUP_KEY),
                        eq(List.of("group_key_1")),
                        anyLong()))
                .thenReturn(Map.of("pkg1", List.of("group_key_1")));
        when(mMockCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                        any(),
                        eq(Persons.Query.SELECTION_TYPE_PHONE),
                        eq(List.of("1234567890")),
                        anyLong()))
                .thenReturn(Map.of("pkg1", List.of("1234567890"), "pkg2", List.of("1234567890")));
        when(mMockCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                        any(), eq(Persons.Query.SELECTION_TYPE_EMAIL), any(), anyLong()))
                .thenReturn(Map.of());

        MergedDirectoryQueries targets = mCalculator.calculateMissingForAll(null);

        assertThat(targets.getChunkedQueries(Integer.MAX_VALUE))
                .containsExactly(
                        personQuery(
                                "pkg1", Persons.Query.SELECTION_TYPE_LOOKUP_KEY, "person_key_1"),
                        groupQuery("pkg1", Groups.Query.SELECTION_TYPE_LOOKUP_KEY, "group_key_1"),
                        personQuery("pkg1", Persons.Query.SELECTION_TYPE_PHONE, "1234567890"),
                        personQuery("pkg2", Persons.Query.SELECTION_TYPE_PHONE, "1234567890"));
    }

    @Test
    public void calculateForDirectory_whenPackageSpecified_onlyQueriesDirectory() {
        stubCallLogs(
                new LookupItem(LookupType.PERSON, "key_pkg1", "pkg1"),
                new LookupItem(LookupType.PERSON, "key_pkg2", "pkg2"));

        MergedDirectoryQueries targets = mCalculator.calculateForDirectory("pkg1", null);

        assertThat(targets.getChunkedQueries(Integer.MAX_VALUE))
                .containsExactly(
                        personQuery("pkg1", Persons.Query.SELECTION_TYPE_LOOKUP_KEY, "key_pkg1"));
    }

    @Test
    public void calculateForDirectory_includesAllRecordsIncludingUnexpired() {
        stubCallLogs(
                new LookupItem(LookupType.PERSON, "person_key_1", "pkg1"),
                new LookupItem(LookupType.GROUP, "group_key_1", "pkg1"));
        stubPhones("1234567890");
        stubEmails("email@example.com");

        MergedDirectoryQueries targets = mCalculator.calculateForDirectory("pkg1", null);

        assertThat(targets.getChunkedQueries(Integer.MAX_VALUE))
                .containsExactly(
                        personQuery(
                                "pkg1", Persons.Query.SELECTION_TYPE_LOOKUP_KEY, "person_key_1"),
                        groupQuery("pkg1", Groups.Query.SELECTION_TYPE_LOOKUP_KEY, "group_key_1"),
                        personQuery("pkg1", Persons.Query.SELECTION_TYPE_PHONE, "1234567890"),
                        personQuery(
                                "pkg1", Persons.Query.SELECTION_TYPE_EMAIL, "email@example.com"));
    }

    @Test
    public void calculateMissingForRecentItems_whenRecentItemsPresent_returnsMatchingTargets() {
        List<LookupItem> items =
                List.of(
                        new LookupItem(LookupType.PERSON, "recent_person", "pkg1"),
                        new LookupItem(LookupType.GROUP, "recent_group", "pkg2"));
        when(mMockCallLogsReader.readRecentVoipItems(anyInt())).thenReturn(items);
        when(mMockCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                eq(List.of("pkg1")), any(), eq(List.of("recent_person")), anyLong()))
                .thenReturn(Map.of("pkg1", List.of("recent_person")));
        when(mMockCacheDao.filterUncoveredOrExpiredGroupQueryValuesForPackages(
                eq(List.of("pkg2")), any(), eq(List.of("recent_group")), anyLong()))
                .thenReturn(Map.of("pkg2", List.of("recent_group")));

        MergedDirectoryQueries targets = mCalculator.calculateMissingForRecentItems(null);

        assertThat(targets.getChunkedQueries(Integer.MAX_VALUE))
                .containsExactly(
                        personQuery(
                                "pkg1", Persons.Query.SELECTION_TYPE_LOOKUP_KEY, "recent_person"),
                        groupQuery("pkg2", Groups.Query.SELECTION_TYPE_LOOKUP_KEY, "recent_group"));
    }

    @Test
    public void calculateForDirectory_whenDirectoryNotFound_returnsEmptyTargets() {
        when(mMockDirectoryManager.getDirectoryInfoByPackageName("non_existent_pkg"))
                .thenReturn(null);

        MergedDirectoryQueries targets =
                mCalculator.calculateForDirectory("non_existent_pkg", null);

        assertThat(targets.getChunkedQueries(Integer.MAX_VALUE)).isEmpty();
    }

    @Test
    public void calculateMissingForRecentItems_whenCancelled_throwsOperationCanceledException() {
        when(mMockCallLogsReader.readRecentVoipItems(anyInt()))
                .thenReturn(List.of(new LookupItem(LookupType.PERSON, "key", "pkg1")));
        CancellationSignal signal = new CancellationSignal();
        signal.cancel();

        assertThrows(
                OperationCanceledException.class,
                () -> mCalculator.calculateMissingForRecentItems(signal));
    }

    @Test
    public void calculateMissingForAll_whenCancelled_throwsOperationCanceledException() {
        stubCallLogs(new LookupItem(LookupType.PERSON, "key", "pkg1"));
        CancellationSignal signal = new CancellationSignal();
        signal.cancel();

        assertThrows(
                OperationCanceledException.class, () -> mCalculator.calculateMissingForAll(signal));
    }

    @Test
    public void calculateMissingForAll_whenPackageLacksPermission_excludesFromContactsQueries() {
        // pkg1 has permission, pkg2 lacks permission
        PeopleMaintenanceTargetCalculator calculator =
                new PeopleMaintenanceTargetCalculator(
                        mMockCallLogsReader,
                        mMockContactsReader,
                        mMockCacheDao,
                        mMockDirectoryManager,
                        "pkg1"::equals,
                        PeopleProviderDefaults.DATABASE_READ_CHUNK_SIZE,
                        PeopleProviderDefaults.CACHE_TTL_MS);

        stubPhones("1234567890");
        stubEmails("email@example.com");
        when(mMockCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                        eq(List.of("pkg1")),
                        eq(Persons.Query.SELECTION_TYPE_PHONE),
                        eq(List.of("1234567890")),
                        anyLong()))
                .thenReturn(Map.of("pkg1", List.of("1234567890")));
        when(mMockCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                        eq(List.of("pkg1")),
                        eq(Persons.Query.SELECTION_TYPE_EMAIL),
                        eq(List.of("email@example.com")),
                        anyLong()))
                .thenReturn(Map.of("pkg1", List.of("email@example.com")));

        MergedDirectoryQueries targets = calculator.calculateMissingForAll(null);

        // pkg2 should NOT receive phone or email queries
        assertThat(targets.getChunkedQueries(Integer.MAX_VALUE))
                .containsExactly(
                        personQuery("pkg1", Persons.Query.SELECTION_TYPE_PHONE, "1234567890"),
                        personQuery(
                                "pkg1", Persons.Query.SELECTION_TYPE_EMAIL, "email@example.com"));
    }

    @Test
    public void calculateForDirectory_whenPackageLacksPermission_doesNotQueryContacts() {
        // pkg2 lacks permission
        PeopleMaintenanceTargetCalculator calculator =
                new PeopleMaintenanceTargetCalculator(
                        mMockCallLogsReader,
                        mMockContactsReader,
                        mMockCacheDao,
                        mMockDirectoryManager,
                        "pkg1"::equals,
                        PeopleProviderDefaults.DATABASE_READ_CHUNK_SIZE,
                        PeopleProviderDefaults.CACHE_TTL_MS);

        stubCallLogs(new LookupItem(LookupType.PERSON, "person_key_2", "pkg2"));
        stubPhones("1234567890");
        stubEmails("email@example.com");

        MergedDirectoryQueries targets = calculator.calculateForDirectory("pkg2", null);

        // pkg2 still receives its own VoIP call log lookup key, but NO phone or email queries
        assertThat(targets.getChunkedQueries(Integer.MAX_VALUE))
                .containsExactly(
                        personQuery(
                                "pkg2", Persons.Query.SELECTION_TYPE_LOOKUP_KEY, "person_key_2"));
    }

    @Test
    public void calculateMissingForAll_whenNoPackageHasPermission_doesNotQueryContacts() {
        // Neither pkg1 nor pkg2 has permission
        PeopleMaintenanceTargetCalculator calculator =
                new PeopleMaintenanceTargetCalculator(
                        mMockCallLogsReader,
                        mMockContactsReader,
                        mMockCacheDao,
                        mMockDirectoryManager,
                        pkg -> false,
                        PeopleProviderDefaults.DATABASE_READ_CHUNK_SIZE,
                        PeopleProviderDefaults.CACHE_TTL_MS);

        stubCallLogs(new LookupItem(LookupType.PERSON, "person_key_1", "pkg1"));
        stubPhones("1234567890");
        stubEmails("email@example.com");
        when(mMockCacheDao.filterUncoveredOrExpiredPersonQueryValuesForPackages(
                        eq(List.of("pkg1")),
                        eq(Persons.Query.SELECTION_TYPE_LOOKUP_KEY),
                        eq(List.of("person_key_1")),
                        anyLong()))
                .thenReturn(Map.of("pkg1", List.of("person_key_1")));

        MergedDirectoryQueries targets = calculator.calculateMissingForAll(null);

        // Only call logs are queried, no contacts
        assertThat(targets.getChunkedQueries(Integer.MAX_VALUE))
                .containsExactly(
                        personQuery(
                                "pkg1", Persons.Query.SELECTION_TYPE_LOOKUP_KEY, "person_key_1"));
    }

    private void stubCallLogs(LookupItem... items) {
        doAnswer(
                        invocation -> {
                            Consumer<List<LookupItem>> callback = invocation.getArgument(1);
                            callback.accept(List.of(items));
                            return null;
                        })
                .when(mMockCallLogsReader)
                .readLookupKeys(anyInt(), any());
    }

    private void stubPhones(String... phones) {
        doAnswer(
                        invocation -> {
                            Consumer<List<String>> callback = invocation.getArgument(1);
                            callback.accept(List.of(phones));
                            return null;
                        })
                .when(mMockContactsReader)
                .readPhones(anyInt(), any());
    }

    private void stubEmails(String... emails) {
        doAnswer(
                        invocation -> {
                            Consumer<List<String>> callback = invocation.getArgument(1);
                            callback.accept(List.of(emails));
                            return null;
                        })
                .when(mMockContactsReader)
                .readEmails(anyInt(), any());
    }

    private static DirectoryQuery personQuery(
            String packageName, String selectionType, String value) {
        return DirectoryQuery.of(
                packageName,
                PeopleProviderUriType.PERSON,
                List.of(QueryParam.of(selectionType, value)));
    }

    private static DirectoryQuery groupQuery(
            String packageName, String selectionType, String value) {
        return DirectoryQuery.of(
                packageName,
                PeopleProviderUriType.GROUP,
                List.of(QueryParam.of(selectionType, value)));
    }
}
