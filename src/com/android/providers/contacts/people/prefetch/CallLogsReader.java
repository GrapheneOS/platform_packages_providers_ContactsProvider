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

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.content.ContentResolver;
import android.content.ComponentName;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.provider.CallLog;
import android.text.TextUtils;
import android.provider.PeopleContract;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.android.providers.contacts.util.NeededForTesting;

/** Reads call log entries to extract lookup keys for prefetching. */
@NeededForTesting
public class CallLogsReader {
    private static final String TAG = "CallLogsReader";

    private static final String[] PROJECTION =
            new String[] {
                CallLog.Calls.CACHED_LOOKUP_URI, CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME
            };

    private static final String VOIP_CALL_LOG_SELECTION =
            CallLog.Calls.CACHED_LOOKUP_URI
                    + " LIKE '%"
                    + PeopleContract.AUTHORITY
                    + "%' AND "
                    + CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME
                    + " IS NOT NULL AND "
                    + CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME
                    + " != ''";

    private final ContentResolver mContentResolver;

    private static final String PERSONS_LOOKUP_PATH_PREFIX =
            PeopleContract.Persons.CONTENT_LOOKUP_URI.getPath() + "/";
    private static final String GROUPS_LOOKUP_PATH_PREFIX =
            PeopleContract.Groups.CONTENT_LOOKUP_URI.getPath() + "/";

    /** Type of lookup key. */
    public enum LookupType {
        PERSON,
        GROUP
    }

    /** Represents a parsed lookup key with its type. */
    public record LookupItem(
            @NonNull LookupType type, @NonNull String lookupKey, @NonNull String packageName) {}

    /**
     * Constructor.
     *
     * @param contentResolver The content resolver.
     */
    @NeededForTesting
    public CallLogsReader(@NonNull ContentResolver contentResolver) {
        mContentResolver = contentResolver;
    }

    /**
     * Reads lookup keys from the call log and delivers them in chunks.
     *
     * @param chunkSize The size of each chunk.
     * @param chunkCallback Callback to receive chunks of lookup items.
     */
    @NeededForTesting
    public void readLookupKeys(int chunkSize, @NonNull Consumer<List<LookupItem>> chunkCallback) {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("chunkSize must be greater than 0");
        }
        Uri uri = CallLog.Calls.CONTENT_URI_WITH_VOIP_CALLS;

        Bundle queryArgs = new Bundle();
        queryArgs.putStringArray(
                ContentResolver.QUERY_ARG_SORT_COLUMNS, new String[] {CallLog.Calls.DATE});
        queryArgs.putInt(
                ContentResolver.QUERY_ARG_SORT_DIRECTION,
                ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
        queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, VOIP_CALL_LOG_SELECTION);

        // Clear calling identity to ensure we can read CallLog using the provider's own
        // permissions, regardless of the caller's permissions.
        final long identity = Binder.clearCallingIdentity();
        try (Cursor cursor = mContentResolver.query(uri, PROJECTION, queryArgs, null)) {
            if (cursor == null) {
                Log.w(TAG, "ContentResolver.query returned null cursor for CallLog");
                return;
            }

            int cachedLookupUriIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.CACHED_LOOKUP_URI);
            int phoneAccountComponentIdx =
                    cursor.getColumnIndexOrThrow(CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME);

            List<LookupItem> chunk = new ArrayList<>();
            while (cursor.moveToNext()) {
                String uriString = cursor.getString(cachedLookupUriIdx);
                if (TextUtils.isEmpty(uriString)) continue;

                String componentName = cursor.getString(phoneAccountComponentIdx);
                LookupItem item = parseLookupItem(componentName, uriString);
                if (item == null) continue;

                chunk.add(item);
                if (chunk.size() >= chunkSize) {
                    chunkCallback.accept(chunk);
                    chunk = new ArrayList<>();
                }
            }
            if (!chunk.isEmpty()) {
                chunkCallback.accept(chunk);
            }
        } catch (SecurityException e) {
            Log.e(TAG, "Permission denied to read call log", e);
        } catch (SQLiteException e) {
            Log.e(TAG, "Database error reading call log", e);
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Invalid column index", e);
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    /**
     * Reads a chunk of the most recent VoIP lookup items (sorted by DATE DESC).
     *
     * @param limit The maximum number of items to return.
     * @return List of recent lookup items.
     */
    @NeededForTesting
    public List<LookupItem> readRecentVoipItems(int limit) {
        Uri uri = CallLog.Calls.CONTENT_URI_WITH_VOIP_CALLS;
        Bundle queryArgs = new Bundle();
        queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, VOIP_CALL_LOG_SELECTION);
        queryArgs.putStringArray(
                ContentResolver.QUERY_ARG_SORT_COLUMNS, new String[] {CallLog.Calls.DATE});
        queryArgs.putInt(
                ContentResolver.QUERY_ARG_SORT_DIRECTION,
                ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
        queryArgs.putInt(ContentResolver.QUERY_ARG_LIMIT, limit);

        List<LookupItem> recentItems = new ArrayList<>();
        final long identity = Binder.clearCallingIdentity();
        try (Cursor cursor = mContentResolver.query(uri, PROJECTION, queryArgs, null)) {
            if (cursor == null) {
                Log.w(
                        TAG,
                        "ContentResolver.query returned null cursor for recent VoIP CallLog items");
                return recentItems;
            }

            int cachedLookupUriIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.CACHED_LOOKUP_URI);
            int phoneAccountComponentIdx =
                    cursor.getColumnIndexOrThrow(CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME);

            while (cursor.moveToNext()) {
                String uriString = cursor.getString(cachedLookupUriIdx);
                if (TextUtils.isEmpty(uriString)) continue;

                String componentName = cursor.getString(phoneAccountComponentIdx);
                LookupItem item = parseLookupItem(componentName, uriString);
                if (item != null) {
                    recentItems.add(item);
                }
            }
        } catch (SecurityException e) {
            Log.e(TAG, "Permission denied to read call log", e);
        } catch (SQLiteException e) {
            Log.e(TAG, "Database error reading call log", e);
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Invalid column index", e);
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
        return recentItems;
    }

    /**
     * Parses the PeopleContract person or group lookup URI and returns the parsed LookupItem.
     *
     * @param phoneAccountComponentString The phone account component name string (e.g.,
     *     "com.android.example.app/com.android.example.app.VoipAppMainActivity"). The package name
     *     is the first part before the '/'.
     * @param cachedContactUriString The URI string to parse. It should be in the format of
     *     "content://com.android.people/{type}/lookup/{key}", where type is "persons" or "groups",
     *     and may optionally include arbitrary query parameters.
     * @return The parsed lookup item, or null if the URI is not valid.
     */
    @Nullable
    private LookupItem parseLookupItem(
            @Nullable String phoneAccountComponentString, @NonNull String cachedContactUriString) {
        String packageName = null;
        if (phoneAccountComponentString != null) {
            ComponentName componentName =
                    ComponentName.unflattenFromString(phoneAccountComponentString);
            if (componentName != null) {
                packageName = componentName.getPackageName();
            }
        }
        if (TextUtils.isEmpty(packageName)) {
            Log.w(TAG, "Phone account component name is empty, invalid, or null");
            return null;
        }

        if (TextUtils.isEmpty(cachedContactUriString)) {
            return null;
        }

        Uri uri = Uri.parse(cachedContactUriString);
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            return null;
        }
        if (!isPeopleProviderAuthority(uri.getAuthority())) {
            return null;
        }

        String path = uri.getPath();
        if (path == null) {
            return null;
        }

        LookupType type;
        String rawKey;
        if (path.startsWith(PERSONS_LOOKUP_PATH_PREFIX)) {
            type = LookupType.PERSON;
            rawKey = path.substring(PERSONS_LOOKUP_PATH_PREFIX.length());
        } else if (path.startsWith(GROUPS_LOOKUP_PATH_PREFIX)) {
            type = LookupType.GROUP;
            rawKey = path.substring(GROUPS_LOOKUP_PATH_PREFIX.length());
        } else {
            Log.w(TAG, "Could not parse lookup key from URI: " + cachedContactUriString);
            return null;
        }

        // Strip any query parameters, fragments, or matrix parameters from the lookup key
        int queryIndex = rawKey.indexOf('?');
        if (queryIndex != -1) {
            rawKey = rawKey.substring(0, queryIndex);
        }
        int fragmentIndex = rawKey.indexOf('#');
        if (fragmentIndex != -1) {
            rawKey = rawKey.substring(0, fragmentIndex);
        }
        int semiIndex = rawKey.indexOf(';');
        if (semiIndex != -1) {
            rawKey = rawKey.substring(0, semiIndex);
        }

        if (TextUtils.isEmpty(rawKey)) {
            Log.w(TAG, "Lookup key is empty in URI: " + cachedContactUriString);
            return null;
        }

        String lookupKey = Uri.decode(rawKey);
        if (TextUtils.isEmpty(lookupKey)) {
            Log.w(TAG, "Decoded lookup key is empty in URI: " + cachedContactUriString);
            return null;
        }

        return new LookupItem(type, lookupKey, packageName);
    }

    private static boolean isPeopleProviderAuthority(@Nullable String authority) {
        if (authority == null) {
            return false;
        }
        return authority.equals(PeopleContract.AUTHORITY)
                || authority.endsWith("@" + PeopleContract.AUTHORITY);
    }
}
