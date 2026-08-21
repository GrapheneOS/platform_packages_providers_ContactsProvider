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

import android.annotation.NonNull;
import android.content.ContentResolver;
import android.net.Uri;
import android.provider.PeopleContract;
import android.util.Log;
import android.util.LruCache;

import com.android.providers.contacts.people.PeopleProviderDefaults;
import com.android.providers.contacts.people.core.QueryParam;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Manages dependencies between notification URIs and data URIs with query arguments.
 *
 * <p>It allows callers to generate a notification URI and register multiple dependencies (data URI
 * + query params) for it. When {@code notifyDependents} is called with a data URI and query params,
 * all notification URIs that depend on this pair are notified via {@code
 * ContentResolver.notifyChange}.
 *
 * <p>The use of {@code NotificationDependencyManager} is intended for People Directory apps to be
 * able to update data that it needs to load asynchronously after the query returns a Cursor with
 * pending or partial data. We expect the {@code notifyDependents} call to happen within a few
 * minutes after {@code generateNotificationUri} is called. Technically, we do not know definitively
 * when the notification URI is no longer needed, but it is reasonably safe to assume that there is
 * no need to keep it after X more notification URIs are generated. Therefore, the implementation
 * uses an LRU cache with a maximum capacity to prevent unbounded memory growth.
 */
@NeededForTesting
public class NotificationDependencyManager {

    private static final String TAG = "NotificationDepManager";

    private static class NotificationMetadata {
        final Set<NotificationDependency> dependencies;

        NotificationMetadata() {
            this.dependencies = new HashSet<>();
        }
    }

    private final ContentResolver mContentResolver;
    private final LruCache<Uri, NotificationMetadata> mNotificationUriData;
    private final HashMap<NotificationDependency, Set<Uri>> mDependencyToNotificationUris =
            new HashMap<>();
    private final ReentrantReadWriteLock mLock = new ReentrantReadWriteLock();

    @NeededForTesting
    public NotificationDependencyManager(ContentResolver contentResolver) {
        this(contentResolver, PeopleProviderDefaults.MAX_NOTIFICATION_URIS);
    }

    @NeededForTesting
    public NotificationDependencyManager(ContentResolver contentResolver, int maxCapacity) {
        mContentResolver = contentResolver;
        mNotificationUriData =
                new LruCache<Uri, NotificationMetadata>(maxCapacity) {
                    @Override
                    protected void entryRemoved(
                            boolean evicted,
                            Uri key,
                            NotificationMetadata oldValue,
                            NotificationMetadata newValue) {
                        if (evicted && Log.isLoggable(TAG, Log.DEBUG)) {
                            Log.d(TAG, "Notification URI evicted from cache: " + key);
                        }
                        if (oldValue != null) {
                            mLock.writeLock().lock();
                            try {
                                for (NotificationDependency dependency : oldValue.dependencies) {
                                    mDependencyToNotificationUris.computeIfPresent(
                                            dependency,
                                            (k, uris) -> {
                                                uris.remove(key);
                                                return uris.isEmpty() ? null : uris;
                                            });
                                }
                            } finally {
                                mLock.writeLock().unlock();
                            }
                        }
                    }
                };
    }

    /** Generates a unique notification URI. */
    @NeededForTesting
    public Uri generateNotificationUri() {
        Uri notificationUri =
                PeopleContract.CONTENT_NOTIFICATION_URI
                        .buildUpon()
                        .appendPath(UUID.randomUUID().toString())
                        .build();
        mNotificationUriData.put(notificationUri, new NotificationMetadata());
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Generated notification URI: " + notificationUri);
        }
        return notificationUri;
    }

    /**
     * Registers that {@code notificationUri} should be notified when data identified by {@code
     * dependsOnUri} and {@code dependsOnParams} changes. This method can be called multiple times
     * for the same {@code notificationUri} to add multiple dependencies.
     *
     * @param notificationUri An active notification URI previously generated by {@link
     *     #generateNotificationUri()}.
     * @param dependsOnUri The data URI this notification depends on.
     * @param dependsOnParams The query parameters associated with the data URI dependency.
     */
    @NeededForTesting
    public void addDependency(
            @NonNull Uri notificationUri,
            @NonNull Uri dependsOnUri,
            @NonNull List<QueryParam> dependsOnParams) {
        // Accessing the cache updates its LRU position
        NotificationMetadata metadata = mNotificationUriData.get(notificationUri);
        if (metadata == null) {
            Log.w(
                    TAG,
                    "Attempted to add dependency to unknown or evicted notification URI: "
                            + notificationUri);
            return;
        }

        NotificationDependency dependency =
                NotificationDependency.of(dependsOnUri, dependsOnParams);
        mLock.writeLock().lock();
        try {
            metadata.dependencies.add(dependency);
            mDependencyToNotificationUris
                    .computeIfAbsent(dependency, k -> new HashSet<>())
                    .add(notificationUri);
        } finally {
            mLock.writeLock().unlock();
        }

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Added dependency to "
                            + notificationUri
                            + ": "
                            + dependsOnUri
                            + ", "
                            + dependsOnParams);
        }
    }

    /**
     * Notifies all notification URIs that have registered a dependency on the given {@code
     * dependsOnUri} and {@code dependsOnParams}.
     *
     * @param dependsOnUri The data URI that has changed.
     * @param dependsOnParams The query parameters for the data URI that has changed.
     */
    @NeededForTesting
    public void notifyDependents(
            @NonNull Uri dependsOnUri, @NonNull List<QueryParam> dependsOnParams) {
        NotificationDependency dependency =
                NotificationDependency.of(dependsOnUri, dependsOnParams);
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Starting to notify dependents for dependency: " + dependency);
        }

        Set<Uri> notificationUrisToNotify = null;
        mLock.readLock().lock();
        try {
            Set<Uri> uris = mDependencyToNotificationUris.get(dependency);
            if (uris != null) {
                // Snapshot to avoid holding lock during notify
                notificationUrisToNotify = new HashSet<>(uris);
            }
        } finally {
            mLock.readLock().unlock();
        }
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "notificationUrisToNotify: "
                            + (notificationUrisToNotify != null
                                    ? notificationUrisToNotify
                                    : "null"));
        }
        if (notificationUrisToNotify == null) return;

        for (Uri notificationUri : notificationUrisToNotify) {
            // Ensure it's still in the cache (and implicitly update its LRU access)
            NotificationMetadata metadata = mNotificationUriData.get(notificationUri);
            if (metadata == null) continue;
            mContentResolver.notifyChange(notificationUri, null);
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "Notified notification URI: " + notificationUri);
            }
        }
    }
}
