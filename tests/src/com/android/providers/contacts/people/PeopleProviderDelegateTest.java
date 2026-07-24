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
import com.android.providers.contacts.people.core.PeopleCacheDao;
import com.android.providers.contacts.people.core.PeopleDirectoryQueryDispatcher;
import com.android.providers.contacts.people.core.PeopleModels;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.notification.NotificationDependencyManager;
import com.android.providers.contacts.people.prefetch.CallLogsReader;
import com.android.providers.contacts.people.prefetch.ContactsReader;
import com.android.providers.contacts.people.prefetch.PeopleDirectoryPrefetcher;
import com.android.providers.contacts.people.prefetch.PrefetchingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.Set;
import java.util.HashSet;
import java.util.Collections;
import java.util.UUID;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.app.ActivityManager;
import android.app.PendingIntent;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.ComponentName;
import android.content.pm.PackageManager.NameNotFoundException;
import android.content.pm.PackageManager.Property;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.database.ContentObserver;
import java.util.HashMap;
import java.util.Map;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.test.IsolatedContext;
import android.test.RenamingDelegatingContext;
import android.test.mock.MockContentResolver;
import android.test.mock.MockContext;
import android.test.mock.MockPackageManager;
import android.test.mock.MockContentProvider;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;
import com.android.providers.contacts.util.ContactsPermissions;
import android.permission.PermissionCheckerManager;
import android.content.PermissionChecker;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.mockito.Mockito;
import java.util.stream.Collectors;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleProviderDelegateTest {
    private static final String TEST_AUTHORITY_1 = "com.test.provider1";
    private static final String TEST_PACKAGE_1 = "com.test.package1";
    private static final String TEST_AUTHORITY_2 = "com.test.provider2";
    private static final String TEST_PACKAGE_2 = "com.test.package2";
    private static final long TEST_DEBOUNCE_DELAY_MS = 500;
    private static final String DEFAULT_CLIENT_PACKAGE = "com.example.client";

    private MockContentResolver mResolver;
    private IsolatedContext mContext;
    private PeopleProviderDelegate mDelegate;
    private BroadcastReceiver mCapturedPackageChangeReceiver;
    private FakePackageManager mPackageManager;
    private int mPrefetchPushCount = 0;

    private PeopleDirectoryManager mDirectoryManager;
    private PeopleCacheDao mCacheDao;
    private SinglePeopleDirectoryQuerier mSingleDirectoryQuerier;
    private NotificationDependencyManager mNotificationDependencyManager;
    @Mock private ActivityManager mMockActivityManager;
    @Mock private PermissionCheckerManager mMockPermissionCheckerManager;
    @Mock private NotificationDependencyManager mMockNotificationDependencyManager;
    private PeopleDirectoryQueryDispatcher mQueryDispatcher;
    private PeopleDirectoryPrefetcher mPrefetcher;
    private PrefetchingQueue mPrefetchingQueue;
    private ThreadPoolExecutor mQueryExecutor;
    private ScheduledExecutorService mDirectoryExecutor;
    private ScheduledExecutorService mTimeoutExecutor;

    private List<CallLogsReader.LookupItem> mFakeCallLogItems = null;
    private List<String> mFakePhones = null;
    private List<String> mFakeEmails = null;
    private boolean mHasReadContactsPermission = true;
    private boolean mHasManageContactsPermission = true;

    private static final String[] FULL_PROJECTION = PeopleModels.PERSON_PROJECTION;

    @Before
    public void setUp() throws Exception {
        // TODO (b/461859503): create new PeopleCacheDao instance for each test instead of
        // resetting the singleton.
        ContactsPermissions.ALLOW_SELF_CALL = false;
        PeopleCacheDao.resetInstance();
        MockitoAnnotations.openMocks(this);
        mockPermissionCheckerManager();
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        mResolver = new MockContentResolver();
        mPackageManager = new FakePackageManager(targetContext.getPackageName());

        targetContext.deleteDatabase("test." + PeopleCacheDbHelper.DATABASE_NAME);
        targetContext.deleteDatabase("test.people_directory.db");

        mContext = createIsolatedContext(targetContext);

        mDirectoryManager = new PeopleDirectoryManager(mContext);
        mCacheDao = PeopleCacheDao.getInstance(mContext);
        mSingleDirectoryQuerier = new SinglePeopleDirectoryQuerier(mContext, mCacheDao);
        when(mMockNotificationDependencyManager.generateNotificationUri())
                .thenAnswer(
                        invocation ->
                                Uri.parse(
                                        "content://com.android.people/notification/"
                                                + UUID.randomUUID().toString()));
        mNotificationDependencyManager = mMockNotificationDependencyManager;

        mQueryExecutor =
                new ThreadPoolExecutor(4, 4, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        mQueryExecutor.allowCoreThreadTimeOut(true);
        mDirectoryExecutor = Executors.newSingleThreadScheduledExecutor();
        mTimeoutExecutor = Executors.newSingleThreadScheduledExecutor();

        mFakeCallLogItems = new ArrayList<>();
        mFakePhones = new ArrayList<>();
        mFakeEmails = new ArrayList<>();
        mHasReadContactsPermission = true;
        mHasManageContactsPermission = true;
        mPackageManager.setVisiblePackages(
                DEFAULT_CLIENT_PACKAGE, Set.of(TEST_PACKAGE_1, TEST_PACKAGE_2));
    }

    private void startDelegate() {
        CallLogsReader callLogsReader = new FakeCallLogsReader(mResolver, mFakeCallLogItems);
        ContactsReader contactsReader = new FakeContactsReader(mResolver, mFakePhones, mFakeEmails);

        mPrefetcher =
                new PeopleDirectoryPrefetcher(
                        mContext,
                        mSingleDirectoryQuerier,
                        callLogsReader,
                        contactsReader,
                        mCacheDao);
        mQueryDispatcher =
                new PeopleDirectoryQueryDispatcher(
                        mQueryExecutor,
                        mTimeoutExecutor,
                        mSingleDirectoryQuerier,
                        mNotificationDependencyManager);

        mPrefetchingQueue =
                new PrefetchingQueue(
                        mContext,
                        directory -> {
                            mPrefetchPushCount++;
                            mPrefetcher.prefetchDirectory(directory);
                        }) {
                    @Override
                    public void push(@NonNull PeopleDirectoryInfo directory) {
                        mPrefetchPushCount++;
                        mPrefetcher.prefetchDirectory(directory);
                    }
                };

        mDelegate =
                new PeopleProviderDelegate(
                        mContext,
                        mDirectoryManager,
                        mSingleDirectoryQuerier,
                        mNotificationDependencyManager,
                        mCacheDao,
                        mPrefetcher,
                        mQueryDispatcher,
                        () -> mPrefetchingQueue,
                        mDirectoryExecutor,
                        () -> TEST_DEBOUNCE_DELAY_MS);
        mDelegate.onCreate();
    }

    @After
    public void tearDown() throws Exception {
        ContactsPermissions.ALLOW_SELF_CALL = true;
        if (mDelegate != null) {
            mDelegate.shutdown();
        }
        if (mQueryExecutor != null) mQueryExecutor.shutdownNow();
        if (mDirectoryExecutor != null) mDirectoryExecutor.shutdownNow();
        if (mTimeoutExecutor != null) mTimeoutExecutor.shutdownNow();
    }

    @Test
    public void testQuery_directories() throws Exception {
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);
        startDelegate();
        waitForDirectories(1);
        Uri uri = PeopleContract.Directory.CONTENT_URI;
        try (Cursor result = mDelegate.query(DEFAULT_CLIENT_PACKAGE, uri, null, null, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(1);
            List<String> authorities =
                    getColumnValues(result, PeopleContract.Directory.DIRECTORY_AUTHORITY);
            assertThat(authorities).containsExactly(TEST_AUTHORITY_1);
        }
    }

    @Test
    public void testQuery_directories_filteredByVisibility() throws Exception {
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);
        setupFakePeopleDirectory(TEST_AUTHORITY_2, TEST_PACKAGE_2, null);
        startDelegate();
        waitForDirectories(2);

        // Caller DEFAULT_CLIENT_PACKAGE can only see TEST_PACKAGE_1
        mPackageManager.setVisiblePackages(DEFAULT_CLIENT_PACKAGE, Set.of(TEST_PACKAGE_1));

        Uri uri = PeopleContract.Directory.CONTENT_URI;
        try (Cursor result = mDelegate.query(DEFAULT_CLIENT_PACKAGE, uri, null, null, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(1);
            List<String> authorities =
                    getColumnValues(result, PeopleContract.Directory.DIRECTORY_AUTHORITY);
            assertThat(authorities).containsExactly(TEST_AUTHORITY_1);
        }
    }

    @Test
    public void testQuery_discoveryAndRouting() throws Exception {
        MatrixCursor cursor1 =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_1",
                            null,
                            "User One",
                            0,
                            0,
                            "lookup_key_1",
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, cursor1);

        MatrixCursor cursor2 =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_2",
                            null,
                            "User Two",
                            0,
                            0,
                            "lookup_key_2",
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        setupFakePeopleDirectory(TEST_AUTHORITY_2, TEST_PACKAGE_2, cursor2);

        startDelegate();
        waitForDirectories(2);

        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup_key_1"))
                        .addLookupQuery(TEST_PACKAGE_2, List.of("lookup_key_2"))
                        .build();

        try (Cursor result = queryAndWaitForNotification(queryUri, queryArgs)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(2);
            List<String> names = getColumnValues(result, "display_name");
            assertThat(names).containsExactly("User One", "User Two");
        }
    }

    @Test
    public void testQuery_mixedHealthyAndFailingProviders() throws Exception {
        MatrixCursor healthyCursor =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_1",
                            null,
                            "Healthy User",
                            0,
                            0,
                            "lookup_key_1",
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, healthyCursor);

        FakePeopleDirectory misbehavingDir =
                setupFakePeopleDirectory(TEST_AUTHORITY_2, TEST_PACKAGE_2, null);
        misbehavingDir.behavior = new FakePeopleDirectory.ThrowException(null);

        startDelegate();
        waitForDirectories(2);

        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup_key_1"))
                        .addLookupQuery(TEST_PACKAGE_2, List.of("lookup_key_2"))
                        .build();

        try (Cursor result = queryAndWaitForNotification(queryUri, queryArgs)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(1);
            List<String> names = getColumnValues(result, "display_name");
            assertThat(names).containsExactly("Healthy User");
        }
    }

    @Test
    public void testQuery_batchQuery_combinesResultsFromMultipleProviders() throws Exception {
        MatrixCursor cursor1 =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_1",
                            null,
                            "name1",
                            0,
                            0,
                            "555-0001",
                            PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                        },
                        new Object[] {
                            "lookup_key_2",
                            null,
                            "name2",
                            0,
                            0,
                            "555-0002",
                            PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                        });
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, cursor1);

        MatrixCursor cursor2 =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_3",
                            null,
                            "name3",
                            0,
                            0,
                            "555-0003",
                            PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                        },
                        new Object[] {
                            "lookup_key_4",
                            null,
                            "name4",
                            0,
                            0,
                            "555-0003",
                            PeopleContract.Persons.Query.SELECTION_TYPE_PHONE
                        });
        setupFakePeopleDirectory(TEST_AUTHORITY_2, TEST_PACKAGE_2, cursor2);

        startDelegate();
        waitForDirectories(2);

        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addPhoneQuery(TEST_PACKAGE_1, List.of("555-0001", "555-0002"))
                        .addPhoneQuery(TEST_PACKAGE_2, List.of("555-0003"))
                        .build();

        try (Cursor result = queryAndWaitForNotification(queryUri, queryArgs)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(4);
            List<String> names = getColumnValues(result, "display_name");
            assertThat(names).containsExactly("name1", "name2", "name3", "name4");
        }
    }

    @Test
    public void testQuery_noMatchingDirectories_returnsEmptyCursor() throws Exception {
        startDelegate();
        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs = new PeopleContract.Persons.Query.Builder().build();
        queryAndAssertNoBackfill(queryUri, queryArgs);
    }

    @Test
    public void testQuery_nullQueryArgs_returnsEmptyCursor() throws Exception {
        startDelegate();
        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        queryAndAssertNoBackfill(queryUri, null);
    }

    @Test
    public void testQuery_invalidSubpathInUri_throwsIllegalArgumentException() {
        startDelegate();
        Uri invalidUri =
                PeopleContract.Persons.CONTENT_URI
                        .buildUpon()
                        .appendPath("invalid_subpath")
                        .build();
        assertThrows(
                IllegalArgumentException.class,
                () -> mDelegate.query(DEFAULT_CLIENT_PACKAGE, invalidUri, null, null, null));
    }

    @Test
    public void testQuery_invalidUri_throwsIllegalArgumentException() {
        startDelegate();
        Uri invalidUri = Uri.parse("content://" + PeopleContract.AUTHORITY + "/invalid_path");
        assertThrows(
                IllegalArgumentException.class,
                () -> mDelegate.query(DEFAULT_CLIENT_PACKAGE, invalidUri, null, null, null));
    }

    @Test
    public void testQuery_persons_allowedByVisibility() throws Exception {
        MatrixCursor cursor =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_1",
                            null,
                            "User One",
                            0,
                            0,
                            "lookup_key_1",
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, cursor);
        startDelegate();
        waitForDirectories(1);

        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup_key_1"))
                        .build();

        // Caller DEFAULT_CLIENT_PACKAGE CAN see TEST_PACKAGE_1
        mPackageManager.setVisiblePackages(DEFAULT_CLIENT_PACKAGE, Set.of(TEST_PACKAGE_1));

        try (Cursor result =
                queryAndWaitForNotification(DEFAULT_CLIENT_PACKAGE, queryUri, queryArgs)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(1);
            List<String> names = getColumnValues(result, "display_name");
            assertThat(names).containsExactly("User One");
        }
    }

    @Test
    public void testQuery_persons_invisible_returnsEmptyCursor() throws Exception {
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);
        startDelegate();
        waitForDirectories(1);

        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup_key_1"))
                        .build();

        // Caller DEFAULT_CLIENT_PACKAGE cannot see TEST_PACKAGE_1 (visible packages is empty)
        mPackageManager.setVisiblePackages(DEFAULT_CLIENT_PACKAGE, Collections.emptySet());

        try (Cursor result =
                mDelegate.query(DEFAULT_CLIENT_PACKAGE, queryUri, null, queryArgs, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(0);
        }
    }

    @Test
    public void testQuery_persons_withCustomProjection_returnsAuthorityAndPackage()
            throws Exception {
        MatrixCursor cursor =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_1",
                            null,
                            "User One",
                            0,
                            0,
                            "lookup_key_1",
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, cursor);
        startDelegate();
        waitForDirectories(1);

        Uri queryUri = PeopleContract.Persons.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup_key_1"))
                        .build();

        String[] projection =
                new String[] {
                    PeopleContract.Persons.DISPLAY_NAME,
                    PeopleContract.Directory.DIRECTORY_AUTHORITY,
                    PeopleContract.Directory.PACKAGE_NAME
                };

        CountDownLatch latch = new CountDownLatch(1);
        doAnswer(
                        invocation -> {
                            latch.countDown();
                            return null;
                        })
                .when(mMockNotificationDependencyManager)
                .notifyDependents(any(), any());

        // First query to trigger backfill (returns empty immediately)
        try (Cursor result =
                mDelegate.query(DEFAULT_CLIENT_PACKAGE, queryUri, projection, queryArgs, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(0);
        }

        // Wait for backfill to finish and notify
        assertThat(latch.await(3, TimeUnit.SECONDS)).isTrue();

        // Second query to get the backfilled data from cache
        try (Cursor result =
                mDelegate.query(DEFAULT_CLIENT_PACKAGE, queryUri, projection, queryArgs, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(1);
            assertThat(result.moveToFirst()).isTrue();
            assertThat(getRowAsMap(result))
                    .containsAtLeastEntriesIn(
                            Map.of(
                                    PeopleContract.Persons.DISPLAY_NAME,
                                    "User One",
                                    PeopleContract.Directory.DIRECTORY_AUTHORITY,
                                    TEST_AUTHORITY_1,
                                    PeopleContract.Directory.PACKAGE_NAME,
                                    TEST_PACKAGE_1));
        }
    }

    @Test
    public void testQuery_groups_allowedByVisibility() throws Exception {
        MatrixCursor cursor =
                createCursor(
                        PeopleModels.GROUP_PROJECTION,
                        new Object[] {
                            "group_key_1",
                            "Group One",
                            "group_key_1",
                            PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, cursor);
        startDelegate();
        waitForDirectories(1);

        Uri queryUri = PeopleContract.Groups.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Groups.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("group_key_1"))
                        .build();

        // Caller DEFAULT_CLIENT_PACKAGE CAN see TEST_PACKAGE_1
        mPackageManager.setVisiblePackages(DEFAULT_CLIENT_PACKAGE, Set.of(TEST_PACKAGE_1));

        try (Cursor result =
                queryAndWaitForNotification(DEFAULT_CLIENT_PACKAGE, queryUri, queryArgs)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(1);
            List<String> names = getColumnValues(result, "display_name");
            assertThat(names).containsExactly("Group One");
        }
    }

    @Test
    public void testQuery_groups_invisible_returnsEmptyCursor() throws Exception {
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);
        startDelegate();
        waitForDirectories(1);

        Uri queryUri = PeopleContract.Groups.CONTENT_URI;
        Bundle queryArgs =
                new PeopleContract.Groups.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("group_key_1"))
                        .build();

        // Caller DEFAULT_CLIENT_PACKAGE cannot see TEST_PACKAGE_1 (visible packages is empty)
        mPackageManager.setVisiblePackages(DEFAULT_CLIENT_PACKAGE, Collections.emptySet());

        try (Cursor result =
                mDelegate.query(DEFAULT_CLIENT_PACKAGE, queryUri, null, queryArgs, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(0);
        }
    }

    @Test
    public void testRefresh_unregisteredDirectory_returnsFalse() {
        startDelegate();
        boolean result =
                mDelegate.refresh(
                        "com.unregistered.package",
                        PeopleContract.Persons.CONTENT_URI,
                        new Bundle(),
                        null);
        assertThat(result).isFalse();
    }

    @Test
    public void testRefresh_noDependencyUriInExtras_returnsFalse() throws Exception {
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);
        startDelegate();
        waitForDirectories(1);

        Bundle extras = new Bundle();
        extras.putString("some_other_key", "value");
        boolean result =
                mDelegate.refresh(TEST_PACKAGE_1, PeopleContract.Persons.CONTENT_URI, extras, null);
        assertThat(result).isFalse();
    }

    @Test
    public void testRefresh_withDependencyUri_queriesSingleDirectoryAndNotifies() throws Exception {
        MatrixCursor cursor =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_1",
                            null,
                            "User One",
                            0,
                            0,
                            "lookup_key_1",
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        FakePeopleDirectory remoteDir =
                setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, cursor);

        startDelegate();
        waitForDirectories(1);

        Uri dependencyUri = PeopleContract.Persons.CONTENT_URI;
        Bundle extras = new Bundle();
        extras.putParcelable(PeopleContract.QUERY_ARG_DEPENDENCY_URI, dependencyUri);

        Bundle queryBundle = new Bundle();
        queryBundle.putString(
                PeopleContract.QUERY_ARG_SELECTION_TYPE,
                PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY);
        queryBundle.putStringArray(
                PeopleContract.QUERY_ARG_SELECTION_VALUE, new String[] {"lookup_key_1"});
        ArrayList<Bundle> queries = new ArrayList<>();
        queries.add(queryBundle);
        extras.putParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, queries);

        boolean result =
                mDelegate.refresh(TEST_PACKAGE_1, PeopleContract.Persons.CONTENT_URI, extras, null);
        assertThat(result).isTrue();
        assertThat(remoteDir.queryCount).isEqualTo(1);
    }

    @Test
    public void testRefresh_emptyExtras_schedulesPrefetchQueue() throws Exception {
        MatrixCursor remoteDirResult =
                createCursor(
                        FULL_PROJECTION,
                        new Object[] {
                            "lookup_key_prefetch_1",
                            null,
                            "User Prefetched One",
                            0,
                            0,
                            "lookup_key_prefetch_1",
                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY
                        });
        FakePeopleDirectory remoteDir =
                setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, remoteDirResult);

        mFakeCallLogItems.add(
                new CallLogsReader.LookupItem(
                        CallLogsReader.LookupType.PERSON, "lookup_key_prefetch_1", TEST_PACKAGE_1));

        mFakePhones.add("555-0001");
        mFakeEmails.add("user1@example.com");

        startDelegate();
        waitForDirectories(1);

        boolean result =
                mDelegate.refresh(
                        TEST_PACKAGE_1, PeopleContract.Persons.CONTENT_URI, new Bundle(), null);
        assertThat(result).isTrue();
        assertThat(mPrefetchPushCount).isGreaterThan(0);

        long timeout = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < timeout && remoteDir.queryCount < 3) {
            Thread.sleep(100);
        }
        assertThat(remoteDir.queryCount).isEqualTo(3);
    }

    @Test
    public void testGetType() {
        startDelegate();
        assertThat(mDelegate.getType(PeopleContract.Persons.CONTENT_URI))
                .isEqualTo(PeopleContract.Persons.CONTENT_TYPE);
        assertThat(mDelegate.getType(PeopleContract.Groups.CONTENT_URI))
                .isEqualTo(PeopleContract.Groups.CONTENT_TYPE);
        assertThat(mDelegate.getType(Uri.parse("content://com.android.people/invalid"))).isNull();
    }

    @Test
    public void testCall_createInteractionIntent_noPermission_throwsSecurityException() {
        startDelegate();
        mHasReadContactsPermission = false;
        mHasManageContactsPermission = false;
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);

        Bundle queryArgs = new Bundle();
        ArrayList<Bundle> queries = new ArrayList<>();
        Bundle query = new Bundle();
        query.putString(PeopleContract.QUERY_ARG_PACKAGE, TEST_PACKAGE_1);
        queries.add(query);
        queryArgs.putParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, queries);

        Bundle extras = new Bundle();
        extras.putString(
                PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_TYPE,
                PeopleContract.Intents.PEOPLE_INTERACTION_TYPE_VOICE);
        extras.putParcelable(PeopleContract.Intents.EXTRA_PEOPLE_QUERY_ARGS, queryArgs);

        assertThrows(
                SecurityException.class,
                () ->
                        mDelegate.call(
                                "com.example.client",
                                PeopleContract.Intents.METHOD_CREATE_INTERACTION_INTENT,
                                null,
                                extras));
    }

    @Test
    public void testCall_persons_success() throws Exception {
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);
        startDelegate();
        waitForDirectories(1);

        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup-123"))
                        .build();

        Bundle extras = new Bundle();
        extras.putString(
                PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_TYPE,
                PeopleContract.Intents.PEOPLE_INTERACTION_TYPE_VOICE);
        extras.putParcelable(PeopleContract.Intents.EXTRA_PEOPLE_QUERY_ARGS, queryArgs);

        Bundle result =
                mDelegate.call(
                        "com.example.client",
                        PeopleContract.Intents.METHOD_CREATE_INTERACTION_INTENT,
                        null,
                        extras);

        assertThat(result).isNotNull();
        PendingIntent pendingIntent =
                result.getParcelable(
                        PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_PENDING_INTENT,
                        PendingIntent.class);
        assertThat(pendingIntent).isNotNull();
        InstrumentationRegistry.getInstrumentation()
                .getUiAutomation()
                .adoptShellPermissionIdentity("android.permission.GET_INTENT_SENDER_INTENT");
        try {
            Intent intent = pendingIntent.getIntent();
            assertThat(intent).isNotNull();
            assertThat(intent.getParcelableExtra(Intent.EXTRA_REFERRER, Uri.class))
                    .isEqualTo(Uri.parse("android-app://com.example.client"));
        } finally {
            InstrumentationRegistry.getInstrumentation()
                    .getUiAutomation()
                    .dropShellPermissionIdentity();
        }
    }

    @Test
    public void testCall_createInteractionIntent_rejectedByVisibility() throws Exception {
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);
        startDelegate();
        waitForDirectories(1);

        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup-123"))
                        .build();

        Bundle extras = new Bundle();
        extras.putString(
                PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_TYPE,
                PeopleContract.Intents.PEOPLE_INTERACTION_TYPE_VOICE);
        extras.putParcelable(PeopleContract.Intents.EXTRA_PEOPLE_QUERY_ARGS, queryArgs);

        // Caller DEFAULT_CLIENT_PACKAGE cannot see TEST_PACKAGE_1 (visible packages is empty)
        mPackageManager.setVisiblePackages(DEFAULT_CLIENT_PACKAGE, Collections.emptySet());

        IllegalArgumentException e =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                mDelegate.call(
                                        DEFAULT_CLIENT_PACKAGE,
                                        PeopleContract.Intents.METHOD_CREATE_INTERACTION_INTENT,
                                        null,
                                        extras));
        assertThat(e.getMessage())
                .isEqualTo(
                        "Target package '"
                                + TEST_PACKAGE_1
                                + "' is not a recognized People Directory app.");
    }

    @Test
    public void testCall_appNotRegistered_throwsIllegalArgumentException() {
        startDelegate();
        // TEST_PACKAGE_1 is NOT registered via setupFakePeopleDirectory

        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup-123"))
                        .build();

        Bundle extras = new Bundle();
        extras.putString(
                PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_TYPE,
                PeopleContract.Intents.PEOPLE_INTERACTION_TYPE_VOICE);
        extras.putParcelable(PeopleContract.Intents.EXTRA_PEOPLE_QUERY_ARGS, queryArgs);

        IllegalArgumentException e =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                mDelegate.call(
                                        "com.example.client",
                                        PeopleContract.Intents.METHOD_CREATE_INTERACTION_INTENT,
                                        null,
                                        extras));
        assertThat(e.getMessage())
                .isEqualTo(
                        "Target package '"
                                + TEST_PACKAGE_1
                                + "' is not a recognized People Directory app.");
    }

    @Test
    public void testCall_groups_success() throws Exception {
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);
        startDelegate();
        waitForDirectories(1);

        Bundle queryArgs =
                new PeopleContract.Groups.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("group-123"))
                        .build();

        Bundle extras = new Bundle();
        extras.putString(
                PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_TYPE,
                PeopleContract.Intents.PEOPLE_INTERACTION_TYPE_VOICE);
        extras.putParcelable(PeopleContract.Intents.EXTRA_PEOPLE_QUERY_ARGS, queryArgs);

        Bundle result =
                mDelegate.call(
                        "com.example.client",
                        PeopleContract.Intents.METHOD_CREATE_INTERACTION_INTENT,
                        null,
                        extras);

        assertThat(result).isNotNull();
        PendingIntent pendingIntent =
                result.getParcelable(
                        PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_PENDING_INTENT,
                        PendingIntent.class);
        assertThat(pendingIntent).isNotNull();
        InstrumentationRegistry.getInstrumentation()
                .getUiAutomation()
                .adoptShellPermissionIdentity("android.permission.GET_INTENT_SENDER_INTENT");
        try {
            Intent intent = pendingIntent.getIntent();
            assertThat(intent).isNotNull();
            assertThat(intent.getParcelableExtra(Intent.EXTRA_REFERRER, Uri.class))
                    .isEqualTo(Uri.parse("android-app://com.example.client"));
        } finally {
            InstrumentationRegistry.getInstrumentation()
                    .getUiAutomation()
                    .dropShellPermissionIdentity();
        }
    }

    @Test
    public void testCall_multipleQueries_throwsIllegalArgumentException() throws Exception {
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);
        setupFakePeopleDirectory(TEST_AUTHORITY_2, TEST_PACKAGE_2, null);
        startDelegate();
        waitForDirectories(2);

        // Create a queries list size of 2
        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup-123"))
                        .addLookupQuery(TEST_PACKAGE_2, List.of("lookup-456"))
                        .build();
        Bundle extras = new Bundle();
        extras.putString(
                PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_TYPE,
                PeopleContract.Intents.PEOPLE_INTERACTION_TYPE_VOICE);
        extras.putParcelable(PeopleContract.Intents.EXTRA_PEOPLE_QUERY_ARGS, queryArgs);

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        mDelegate.call(
                                "com.example.client",
                                PeopleContract.Intents.METHOD_CREATE_INTERACTION_INTENT,
                                null,
                                extras));
    }

    @Test
    public void testCall_activityNotImplemented_throwsIllegalArgumentException() throws Exception {
        // Register the directory safely
        setupFakePeopleDirectory(TEST_AUTHORITY_1, TEST_PACKAGE_1, null);
        startDelegate();
        waitForDirectories(1);
        // Disable activity resolution in FakePackageManager
        mPackageManager.setResolveIntentActivitiesSucceeds(false);

        Bundle queryArgs =
                new PeopleContract.Persons.Query.Builder()
                        .addLookupQuery(TEST_PACKAGE_1, List.of("lookup-123"))
                        .build();

        Bundle extras = new Bundle();
        extras.putString(
                PeopleContract.Intents.EXTRA_PEOPLE_INTERACTION_TYPE,
                PeopleContract.Intents.PEOPLE_INTERACTION_TYPE_VOICE);
        extras.putParcelable(PeopleContract.Intents.EXTRA_PEOPLE_QUERY_ARGS, queryArgs);

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        mDelegate.call(
                                "com.example.client",
                                PeopleContract.Intents.METHOD_CREATE_INTERACTION_INTENT,
                                null,
                                extras));
    }

    @Test
    public void testPackageChange_debounced() throws Exception {
        // Spy on directory manager to verify calls
        mDirectoryManager = Mockito.spy(mDirectoryManager);

        // Start delegate with debounce delay
        startDelegate();

        // Wait for onCreate discovery to finish
        mDirectoryExecutor.submit(() -> {}).get();
        Mockito.clearInvocations(mDirectoryManager);

        // Set up latch and stub after onCreate
        CountDownLatch latch = new CountDownLatch(1);
        Mockito.doAnswer(
                        invocation -> {
                            invocation.callRealMethod();
                            latch.countDown();
                            return null;
                        })
                .when(mDirectoryManager)
                .discoverAndSyncDirectories();

        // Trigger package change events
        Intent intent = new Intent(Intent.ACTION_PACKAGE_ADDED);
        intent.setData(Uri.parse("package:com.test.newpackage"));
        mCapturedPackageChangeReceiver.onReceive(mContext, intent);
        mCapturedPackageChangeReceiver.onReceive(mContext, intent);
        mCapturedPackageChangeReceiver.onReceive(mContext, intent);

        // Verify no immediate discovery
        Mockito.verify(mDirectoryManager, Mockito.never()).discoverAndSyncDirectories();

        // Wait for debounce delay
        boolean called = latch.await(1, TimeUnit.SECONDS);
        assertThat(called).isTrue();

        mDirectoryExecutor.submit(() -> {}).get(); // Wait for executor to idle

        // Verify discovery was called exactly once
        Mockito.verify(mDirectoryManager, Mockito.times(1)).discoverAndSyncDirectories();
    }

    private IsolatedContext createIsolatedContext(Context targetContext) {
        MockContext mockContext =
                new MockContext() {
                    @Override
                    public void enforceCallingOrSelfPermission(String permission, String message) {
                        if (android.Manifest.permission.READ_CONTACTS.equals(permission)) {
                            if (!mHasReadContactsPermission) {
                                throw new SecurityException(message);
                            }
                            return;
                        }
                        // No-op for other permissions
                    }

                    @Override
                    public int checkCallingOrSelfPermission(String permission) {
                        if (android.Manifest.permission.READ_CONTACTS.equals(permission)) {
                            return mHasReadContactsPermission
                                    ? PackageManager.PERMISSION_GRANTED
                                    : PackageManager.PERMISSION_DENIED;
                        }
                        return PackageManager.PERMISSION_DENIED;
                    }

                    @Override
                    public int checkPermission(String permission, int pid, int uid) {
                        if (android.Manifest.permission.READ_CONTACTS.equals(permission)) {
                            return mHasReadContactsPermission
                                    ? PackageManager.PERMISSION_GRANTED
                                    : PackageManager.PERMISSION_DENIED;
                        }
                        return PackageManager.PERMISSION_DENIED;
                    }

                    @Override
                    public int checkCallingPermission(String permission) {
                        if (android.Manifest.permission.READ_CONTACTS.equals(permission)) {
                            return mHasReadContactsPermission
                                    ? PackageManager.PERMISSION_GRANTED
                                    : PackageManager.PERMISSION_DENIED;
                        }
                        return PackageManager.PERMISSION_DENIED;
                    }

                    @Override
                    public PackageManager getPackageManager() {
                        return mPackageManager;
                    }

                    @Override
                    public ContentResolver getContentResolver() {
                        return mResolver;
                    }

                    @Override
                    public String getPackageName() {
                        return targetContext.getPackageName();
                    }

                    @Override
                    public Object getSystemService(String name) {
                        if (Context.ACTIVITY_SERVICE.equals(name)) {
                            return mMockActivityManager;
                        }
                        if (Context.PERMISSION_CHECKER_SERVICE.equals(name)) {
                            return mMockPermissionCheckerManager;
                        }
                        return targetContext.getSystemService(name);
                    }

                    @Override
                    public String getSystemServiceName(Class<?> serviceClass) {
                        if (serviceClass == android.app.ActivityManager.class) {
                            return Context.ACTIVITY_SERVICE;
                        }
                        return targetContext.getSystemServiceName(serviceClass);
                    }

                    @Override
                    public Intent registerReceiver(
                            BroadcastReceiver receiver, IntentFilter filter) {
                        mCapturedPackageChangeReceiver = receiver;
                        return null;
                    }

                    @Override
                    public Intent registerReceiver(
                            BroadcastReceiver receiver, IntentFilter filter, int flags) {
                        mCapturedPackageChangeReceiver = receiver;
                        return null;
                    }

                    @Override
                    public void unregisterReceiver(BroadcastReceiver receiver) {
                        // Ignore
                    }
                };
        RenamingDelegatingContext renamingContext =
                new RenamingDelegatingContext(mockContext, targetContext, "test.") {
                    @Override
                    public Context getApplicationContext() {
                        return this;
                    }
                };
        return new IsolatedContext(mResolver, renamingContext) {
            @Override
            public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter) {
                return renamingContext.registerReceiver(
                        receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            }

            @Override
            public Intent registerReceiver(
                    BroadcastReceiver receiver, IntentFilter filter, int flags) {
                return renamingContext.registerReceiver(receiver, filter, flags);
            }

            @Override
            public void unregisterReceiver(BroadcastReceiver receiver) {
                renamingContext.unregisterReceiver(receiver);
            }

            @Override
            public Object getSystemService(String name) {
                Object service = super.getSystemService(name);
                if (service != null) {
                    return service;
                }
                return renamingContext.getSystemService(name);
            }
        };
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

    private Map<String, String> getRowAsMap(Cursor cursor) {
        Map<String, String> map = new HashMap<>();
        for (String col : cursor.getColumnNames()) {
            int idx = cursor.getColumnIndex(col);
            map.put(col, cursor.isNull(idx) ? null : cursor.getString(idx));
        }
        return map;
    }

    private void waitForDirectories(int expectedCount) throws Exception {
        int retries = 50;
        while (retries > 0) {
            try (Cursor c =
                    mDelegate.query(
                            DEFAULT_CLIENT_PACKAGE,
                            PeopleContract.Directory.CONTENT_URI,
                            null,
                            null,
                            null)) {
                if (c != null && c.getCount() >= expectedCount) return;
            }
            Thread.sleep(100);
            retries--;
        }
        throw new RuntimeException("Timed out waiting for directories");
    }

    private FakePeopleDirectory setupFakePeopleDirectory(
            String authority, String packageName, @Nullable MatrixCursor cursor) {
        ProviderInfo info = new ProviderInfo();
        info.authority = authority;
        info.packageName = packageName;
        info.name = packageName + ".Provider";
        info.metaData = new Bundle();
        info.metaData.putBoolean(PeopleContract.Directory.DIRECTORY_PROPERTY, true);
        mPackageManager.addProvider(info);

        ComponentName componentName = new ComponentName(packageName, info.name);
        Property property =
                new Property(
                        PeopleContract.Directory.DIRECTORY_PROPERTY, true, packageName, info.name);
        mPackageManager.addProperty(componentName, property);

        FakePeopleDirectory provider = new FakePeopleDirectory();
        provider.resultCursor = cursor;
        provider.attachInfo(mContext, info);
        mResolver.addProvider(authority, provider);
        return provider;
    }

    private static class FakePackageManager extends MockPackageManager {
        private final String mSelfPackageName;
        private final List<PackageInfo> mPackages = new ArrayList<>();
        private final Map<ComponentName, Property> mProperties = new HashMap<>();
        private final Map<String, Set<String>> mVisiblePackagesMap = new HashMap<>();
        private boolean mResolveIntentActivitiesSucceeds = true;

        FakePackageManager(String selfPackageName) {
            mSelfPackageName = selfPackageName;
        }

        void setVisiblePackages(String callingPackage, Set<String> visiblePackages) {
            mVisiblePackagesMap.put(callingPackage, new HashSet<>(visiblePackages));
        }

        @Override
        public boolean canPackageQuery(String sourcePackageName, String targetPackageName) {
            if (sourcePackageName.equals(mSelfPackageName)) {
                return true;
            }
            Set<String> visible = mVisiblePackagesMap.get(sourcePackageName);
            return visible != null && visible.contains(targetPackageName);
        }

        void addProperty(ComponentName componentName, Property property) {
            mProperties.put(componentName, property);
        }

        @Override
        public Property getProperty(String propertyName, ComponentName componentName)
                throws NameNotFoundException {
            Property property = mProperties.get(componentName);
            if (property != null && property.getName().equals(propertyName)) {
                return property;
            }
            throw new NameNotFoundException(
                    "Property " + propertyName + " not found for " + componentName);
        }

        void setResolveIntentActivitiesSucceeds(boolean succeeds) {
            mResolveIntentActivitiesSucceeds = succeeds;
        }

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
        public List<ResolveInfo> queryIntentActivities(Intent intent, int flags) {
            List<ResolveInfo> res = new ArrayList<>();
            if (mResolveIntentActivitiesSucceeds) {
                res.add(new ResolveInfo());
            }
            return res;
        }

        @Override
        public List<ResolveInfo> queryIntentActivities(
                Intent intent, PackageManager.ResolveInfoFlags flags) {
            List<ResolveInfo> res = new ArrayList<>();
            if (mResolveIntentActivitiesSucceeds) {
                res.add(new ResolveInfo());
            }
            return res;
        }

        @Override
        public List<ProviderInfo> queryContentProviders(String processName, int uid, int flags) {
            return mPackages.stream()
                    .filter(pkg -> pkg.providers != null)
                    .flatMap(pkg -> java.util.Arrays.stream(pkg.providers))
                    .filter(p -> processName == null || processName.equals(p.processName))
                    .collect(Collectors.toList());
        }

        @Override
        public String[] getPackagesForUid(int uid) {
            return null;
        }
    }

    private class FakeCallLogsReader extends CallLogsReader {
        private final List<CallLogsReader.LookupItem> mItems;

        FakeCallLogsReader(ContentResolver resolver, List<CallLogsReader.LookupItem> items) {
            super(resolver);
            mItems = items;
        }

        @Override
        public void readLookupKeys(
                int chunkSize, Consumer<List<CallLogsReader.LookupItem>> chunkCallback) {
            if (mItems != null && !mItems.isEmpty()) chunkCallback.accept(mItems);
        }
    }

    private class FakeContactsReader extends ContactsReader {
        private final List<String> mPhones;
        private final List<String> mEmails;

        FakeContactsReader(ContentResolver resolver, List<String> phones, List<String> emails) {
            super(resolver);
            mPhones = phones;
            mEmails = emails;
        }

        @Override
        public void readPhones(int chunkSize, Consumer<List<String>> chunkCallback) {
            if (mPhones != null && !mPhones.isEmpty()) chunkCallback.accept(mPhones);
        }

        @Override
        public void readEmails(int chunkSize, Consumer<List<String>> chunkCallback) {
            if (mEmails != null && !mEmails.isEmpty()) chunkCallback.accept(mEmails);
        }
    }

    private void mockPermissionCheckerManager() {
        when(mMockPermissionCheckerManager.checkPermission(
                        anyString(),
                        any(),
                        any(),
                        anyBoolean(),
                        anyBoolean(),
                        anyBoolean(),
                        anyInt()))
                .thenAnswer(
                        invocation -> {
                            String perm = invocation.getArgument(0);
                            if (android.Manifest.permission.READ_CONTACTS.equals(perm)) {
                                return mHasReadContactsPermission
                                        ? PermissionChecker.PERMISSION_GRANTED
                                        : PermissionChecker.PERMISSION_HARD_DENIED;
                            }
                            if (android.Manifest.permission.MANAGE_CONTACTS.equals(perm)) {
                                return mHasManageContactsPermission
                                        ? PermissionChecker.PERMISSION_GRANTED
                                        : PermissionChecker.PERMISSION_HARD_DENIED;
                            }
                            return PermissionChecker.PERMISSION_HARD_DENIED;
                        });
    }

    private Cursor queryAndWaitForNotification(Uri uri, Bundle args, int expectedInitialCount)
            throws InterruptedException {
        return queryAndWaitForNotification(DEFAULT_CLIENT_PACKAGE, uri, args, expectedInitialCount);
    }

    private Cursor queryAndWaitForNotification(
            String callingPackage, Uri uri, Bundle args, int expectedInitialCount)
            throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        doAnswer(
                        invocation -> {
                            latch.countDown();
                            return null;
                        })
                .when(mMockNotificationDependencyManager)
                .notifyDependents(any(), any());

        // The first query would only get cache result (empty) and trigger backfill
        try (Cursor result = mDelegate.query(callingPackage, uri, null, args, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(expectedInitialCount);
        }

        // The second query would get the backfilled result
        assertThat(latch.await(3, TimeUnit.SECONDS)).isTrue();
        return mDelegate.query(callingPackage, uri, null, args, null);
    }

    private Cursor queryAndWaitForNotification(Uri uri, Bundle args) throws InterruptedException {
        return queryAndWaitForNotification(uri, args, 0);
    }

    private Cursor queryAndWaitForNotification(String callingPackage, Uri uri, Bundle args)
            throws InterruptedException {
        return queryAndWaitForNotification(callingPackage, uri, args, 0);
    }

    private void queryAndAssertNoBackfill(Uri uri, Bundle args, int expectedCount) {
        queryAndAssertNoBackfill(DEFAULT_CLIENT_PACKAGE, uri, args, expectedCount);
    }

    private void queryAndAssertNoBackfill(
            String callingPackage, Uri uri, Bundle args, int expectedCount) {
        try (Cursor result = mDelegate.query(callingPackage, uri, null, args, null)) {
            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(expectedCount);
        }

        // Verify the executor is idle. Since task submission is synchronous, if any task
        // was scheduled it would already be in the queue or executing by now.
        assertThat(mQueryExecutor.getActiveCount()).isEqualTo(0);
        assertThat(mQueryExecutor.getQueue().isEmpty()).isTrue();

        // Verify no notifications were sent
        verify(mMockNotificationDependencyManager, never()).notifyDependents(any(), any());
    }

    private void queryAndAssertNoBackfill(Uri uri, Bundle args) {
        queryAndAssertNoBackfill(uri, args, 0);
    }
}
