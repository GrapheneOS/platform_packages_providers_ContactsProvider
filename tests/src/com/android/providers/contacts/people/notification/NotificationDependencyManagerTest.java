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
package com.android.providers.contacts.people.notification;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.ContentResolver;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.test.mock.MockContentResolver;
import android.test.mock.MockContext;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import android.provider.PeopleContract;

import com.android.providers.contacts.people.PeopleProviderDefaults;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class NotificationDependencyManagerTest {

    private MockContext mContext;
    private TestContentResolver mResolver;
    private NotificationDependencyManager mManager;

    private static class TestContentResolver extends MockContentResolver {
        private final Set<Uri> mNotifiedUris = new HashSet<>();

        @Override
        public void notifyChange(Uri uri, ContentObserver observer) {
            mNotifiedUris.add(uri);
        }

        public boolean wasNotified(Uri uri) {
            return mNotifiedUris.contains(uri);
        }

        public void clearNotifications() {
            mNotifiedUris.clear();
        }
    }

    @Before
    public void setUp() {
        mResolver = new TestContentResolver();
        mManager = new NotificationDependencyManager(mResolver);
    }

    @Test
    public void testGenerateNotificationUri_returnsUniqueUris() {
        Uri uri1 = mManager.generateNotificationUri();
        Uri uri2 = mManager.generateNotificationUri();

        assertNotNull(uri1);
        assertNotNull(uri2);
        assertNotEquals(uri1, uri2);
        assertEquals(PeopleContract.AUTHORITY, uri1.getAuthority());
        assertEquals("notification", uri1.getPathSegments().get(0));
    }

    @Test
    public void testNotifyDependents_triggersNotification() {
        Uri notificationUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.android.people/persons");
        Bundle dependsOnArgs = createTestBundle("type1", new String[] {"value1"});

        mManager.addDependency(notificationUri, dependsOnUri, dependsOnArgs);

        mManager.notifyDependents(dependsOnUri, dependsOnArgs);
        assertTrue(
                "Notification URI should have been notified",
                mResolver.wasNotified(notificationUri));
    }

    @Test
    public void testNotifyDependents_withDifferentArgs_doesNotTrigger() {
        Uri notificationUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.android.people/persons");
        Bundle dependsOnArgs = createTestBundle("type1", new String[] {"value1"});

        mManager.addDependency(notificationUri, dependsOnUri, dependsOnArgs);

        Bundle differentArgs = createTestBundle("type1", new String[] {"value2"});
        mManager.notifyDependents(dependsOnUri, differentArgs);
        assertTrue(
                "Notification URI should NOT have been notified",
                !mResolver.wasNotified(notificationUri));
    }

    @Test
    public void testNotifyDependents_multipleNotificationUris() {
        Uri notificationUri1 = mManager.generateNotificationUri();
        Uri notificationUri2 = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.android.people/persons");
        Bundle dependsOnArgs = createTestBundle("type1", new String[] {"value1"});

        mManager.addDependency(notificationUri1, dependsOnUri, dependsOnArgs);
        mManager.addDependency(notificationUri2, dependsOnUri, dependsOnArgs);

        mManager.notifyDependents(dependsOnUri, dependsOnArgs);
        assertTrue(
                "Notification URI 1 should have been notified",
                mResolver.wasNotified(notificationUri1));
        assertTrue(
                "Notification URI 2 should have been notified",
                mResolver.wasNotified(notificationUri2));
    }

    @Test
    public void testNotifyDependents_multipleDependencies() {
        Uri notificationUri = mManager.generateNotificationUri();
        Uri uri1 = Uri.parse("content://com.android.people/persons");
        Bundle args1 = createTestBundle("type1", new String[] {"value1"});
        Uri uri2 = Uri.parse("content://com.android.people/persons");
        Bundle args2 = createTestBundle("type2", new String[] {"value2"});

        mManager.addDependency(notificationUri, uri1, args1);
        mManager.addDependency(notificationUri, uri2, args2);

        mManager.notifyDependents(uri1, args1);
        assertTrue(
                "Notification URI should have been notified for first dependency",
                mResolver.wasNotified(notificationUri));

        mResolver.clearNotifications();
        mManager.notifyDependents(uri2, args2);
        assertTrue(
                "Notification URI should have been notified for second dependency",
                mResolver.wasNotified(notificationUri));
    }

    @Test
    public void testLRUEviction() {
        Uri firstUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.android.people/persons");
        Bundle dependsOnArgs = createTestBundle("type1", new String[] {"value1"});
        mManager.addDependency(firstUri, dependsOnUri, dependsOnArgs);

        // Generate MAX_NOTIFICATION_URIS more URIs to trigger eviction of the firstUri
        for (int i = 0; i < PeopleProviderDefaults.MAX_NOTIFICATION_URIS; i++) {
            mManager.generateNotificationUri();
        }

        // The first URI should have been evicted by the LRU cache.
        mManager.notifyDependents(dependsOnUri, dependsOnArgs);
        assertTrue("Evicted URI should NOT have been notified", !mResolver.wasNotified(firstUri));
    }

    @Test
    public void testNotifyDependents_withNullBundle() {
        Uri notificationUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.android.people/persons");

        mManager.addDependency(notificationUri, dependsOnUri, null);

        mManager.notifyDependents(dependsOnUri, null);
        assertTrue(
                "Notification URI should have been notified for null bundle",
                mResolver.wasNotified(notificationUri));
    }

    private Bundle createTestBundle(String type, String[] values) {
        Bundle query = new Bundle();
        query.putString(PeopleContract.QUERY_ARG_SELECTION_TYPE, type);
        query.putStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE, values);

        ArrayList<Bundle> queries = new ArrayList<>();
        queries.add(query);

        Bundle bundle = new Bundle();
        bundle.putParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, queries);
        return bundle;
    }
}
