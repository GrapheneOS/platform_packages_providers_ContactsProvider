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

import android.database.ContentObserver;
import android.net.Uri;
import android.provider.PeopleContract;
import android.test.mock.MockContentResolver;
import android.test.mock.MockContext;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.people.PeopleProviderDefaults;
import com.android.providers.contacts.people.core.QueryParam;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class NotificationDependencyManagerTest {

    private MockContext mContext;
    private TestContentResolver mResolver;
    private NotificationDependencyManager mManager;

    private static class TestContentResolver extends MockContentResolver {
        private final Set<Uri> mNotifiedUris = new HashSet<>();
        private final Map<Uri, Integer> mNotifiedFlags = new HashMap<>();

        @Override
        public void notifyChange(Uri uri, ContentObserver observer) {
            mNotifiedUris.add(uri);
        }

        @Override
        public void notifyChange(Uri uri, ContentObserver observer, int flags) {
            mNotifiedUris.add(uri);
            mNotifiedFlags.put(uri, flags);
        }

        public boolean wasNotified(Uri uri) {
            return mNotifiedUris.contains(uri);
        }

        public int getNotifiedFlags(Uri uri) {
            return mNotifiedFlags.getOrDefault(uri, -1);
        }

        public void clearNotifications() {
            mNotifiedUris.clear();
            mNotifiedFlags.clear();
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
        Uri dependsOnUri = Uri.parse("content://com.example.directory.people/persons");
        List<QueryParam> params = List.of(new QueryParam("type1", List.of("value1")));
        mManager.addDependency(notificationUri, dependsOnUri, params);

        mManager.notifyDependents(dependsOnUri, params);

        assertTrue(
                "Notification URI should have been notified",
                mResolver.wasNotified(notificationUri));
    }

    @Test
    public void testNotifyDependents_withDifferentArgs_doesNotTrigger() {
        Uri notificationUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.example.directory.people/persons");
        List<QueryParam> params = List.of(new QueryParam("type1", List.of("value1")));
        mManager.addDependency(notificationUri, dependsOnUri, params);
        List<QueryParam> differentParams = List.of(new QueryParam("type1", List.of("value2")));

        mManager.notifyDependents(dependsOnUri, differentParams);

        assertTrue(
                "Notification URI should NOT have been notified",
                !mResolver.wasNotified(notificationUri));
    }

    @Test
    public void testNotifyDependents_multipleNotificationUris() {
        Uri notificationUri1 = mManager.generateNotificationUri();
        Uri notificationUri2 = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.example.directory.people/persons");
        List<QueryParam> params = List.of(new QueryParam("type1", List.of("value1")));
        mManager.addDependency(notificationUri1, dependsOnUri, params);
        mManager.addDependency(notificationUri2, dependsOnUri, params);

        mManager.notifyDependents(dependsOnUri, params);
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
        Uri uri1 = Uri.parse("content://com.example.directory.people/persons");
        List<QueryParam> params1 = List.of(new QueryParam("type1", List.of("value1")));
        Uri uri2 = Uri.parse("content://com.example.other.people/persons");
        List<QueryParam> params2 = List.of(new QueryParam("type2", List.of("value2")));
        mManager.addDependency(notificationUri, uri1, params1);
        mManager.addDependency(notificationUri, uri2, params2);

        mManager.notifyDependents(uri1, params1);
        assertTrue(
                "Notification URI should have been notified for first dependency",
                mResolver.wasNotified(notificationUri));

        mResolver.clearNotifications();
        mManager.notifyDependents(uri2, params2);
        assertTrue(
                "Notification URI should have been notified for second dependency",
                mResolver.wasNotified(notificationUri));
    }

    @Test
    public void testLRUEviction() {
        Uri firstUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.example.directory.people/persons");
        List<QueryParam> params = List.of(new QueryParam("type1", List.of("value1")));
        mManager.addDependency(firstUri, dependsOnUri, params);

        // Generate MAX_NOTIFICATION_URIS more URIs to trigger eviction of the firstUri
        for (int i = 0; i < PeopleProviderDefaults.MAX_NOTIFICATION_URIS; i++) {
            mManager.generateNotificationUri();
        }

        // The first URI should have been evicted by the LRU cache.
        mManager.notifyDependents(dependsOnUri, params);
        assertTrue("Evicted URI should NOT have been notified", !mResolver.wasNotified(firstUri));
    }

    @Test
    public void testNotifyDependents_withEmptyList() {
        Uri notificationUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.example.directory.people/persons");
        mManager.addDependency(notificationUri, dependsOnUri, List.of());

        mManager.notifyDependents(dependsOnUri, List.of());
        assertTrue(
                "Notification URI should have been notified for empty list",
                mResolver.wasNotified(notificationUri));
    }

    @Test
    public void testNotifyDependents_chunkedSubset_triggersNotification() {
        Uri notificationUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.example.directory.people/persons");
        List<QueryParam> params =
                List.of(new QueryParam("phone", List.of("+12345", "+67890")));
        mManager.addDependency(notificationUri, dependsOnUri, params);

        // Notify for only one of the chunked values
        mManager.notifyDependents(
                dependsOnUri, List.of(new QueryParam("phone", List.of("+12345"))));

        assertTrue(
                "Notification URI should be notified when a subset of chunked keys refreshes",
                mResolver.wasNotified(notificationUri));
    }

    @Test
    public void testNotifyDependents_compoundCriteria_individualChunkTriggersNotification() {
        Uri notificationUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.example.directory.people/persons");
        List<QueryParam> params =
                List.of(
                        new QueryParam("phone", List.of("+12345")),
                        new QueryParam("email", List.of("alice@example.com")));
        mManager.addDependency(notificationUri, dependsOnUri, params);

        // First chunk refreshes phone
        mManager.notifyDependents(
                dependsOnUri, List.of(new QueryParam("phone", List.of("+12345"))));
        assertTrue(
                "Notification URI should be notified for phone chunk",
                mResolver.wasNotified(notificationUri));
        // Second chunk refreshes email
        mResolver.clearNotifications();
        mManager.notifyDependents(
                dependsOnUri, List.of(new QueryParam("email", List.of("alice@example.com"))));
        assertTrue(
                "Notification URI should be notified for email chunk",
                mResolver.wasNotified(notificationUri));
    }

    @Test
    public void testNotifyDependents_fullDirectorySync_notifiesSpecificKeyListeners() {
        Uri notificationUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.example.directory.people/persons");
        mManager.addDependency(
                notificationUri,
                dependsOnUri,
                List.of(new QueryParam("phone", List.of("+12345"))));

        // Full directory refresh with empty params
        mManager.notifyDependents(dependsOnUri, List.of());
        assertTrue(
                "Full directory sync should notify specific key listeners",
                mResolver.wasNotified(notificationUri));
    }

    @Test
    public void testNotifyDependents_passesZeroFlagsToNotifyChange() {
        Uri notificationUri = mManager.generateNotificationUri();
        Uri dependsOnUri = Uri.parse("content://com.example.directory.people/persons");
        List<QueryParam> params = List.of(new QueryParam("phone", List.of("+12345")));
        mManager.addDependency(notificationUri, dependsOnUri, params);

        mManager.notifyDependents(dependsOnUri, params);

        assertTrue(mResolver.wasNotified(notificationUri));
        assertEquals(0, mResolver.getNotifiedFlags(notificationUri));
    }
}
