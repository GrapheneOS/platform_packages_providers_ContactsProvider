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
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.text.TextUtils;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.android.providers.contacts.util.NeededForTesting;

/** Reads contacts data (phones and emails) for prefetching. */
@NeededForTesting
public class ContactsReader {
    private static final String TAG = "ContactsReader";

    private static final String[] PHONE_PROJECTION =
            new String[] {Phone.NORMALIZED_NUMBER, Phone.NUMBER};
    private static final String[] EMAIL_PROJECTION = new String[] {Email.ADDRESS};

    private final ContentResolver mContentResolver;

    /**
     * Constructor.
     *
     * @param contentResolver The content resolver.
     */
    @NeededForTesting
    public ContactsReader(@NonNull ContentResolver contentResolver) {
        mContentResolver = contentResolver;
    }

    /**
     * Reads phone numbers and delivers them in chunks.
     *
     * @param chunkSize The size of each chunk.
     * @param chunkCallback Callback to receive chunks of phone numbers.
     */
    @NeededForTesting
    public void readPhones(int chunkSize, @NonNull Consumer<List<String>> chunkCallback) {
        readData(Phone.CONTENT_URI, PHONE_PROJECTION, chunkSize, chunkCallback);
    }

    /**
     * Reads email addresses and delivers them in chunks.
     *
     * @param chunkSize The size of each chunk.
     * @param chunkCallback Callback to receive chunks of email addresses.
     */
    @NeededForTesting
    public void readEmails(int chunkSize, @NonNull Consumer<List<String>> chunkCallback) {
        readData(Email.CONTENT_URI, EMAIL_PROJECTION, chunkSize, chunkCallback);
    }

    private void readData(
            @NonNull Uri uri,
            @NonNull String[] projection,
            int chunkSize,
            @NonNull Consumer<List<String>> chunkCallback) {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("chunkSize must be greater than 0");
        }
        Bundle queryArgs = new Bundle();
        queryArgs.putStringArray(
                ContentResolver.QUERY_ARG_SORT_COLUMNS,
                new String[] {ContactsContract.Contacts.STARRED});
        queryArgs.putInt(
                ContentResolver.QUERY_ARG_SORT_DIRECTION,
                ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);

        // Clear calling identity to ensure we can read contacts using the provider's own
        // permissions, regardless of the caller's permissions.
        final long identity = Binder.clearCallingIdentity();
        try (Cursor cursor = mContentResolver.query(uri, projection, queryArgs, null)) {
            if (cursor == null) {
                Log.w(TAG, "ContentResolver.query returned null cursor for URI: " + uri);
                return;
            }

            int[] columnIndexes = new int[projection.length];
            for (int i = 0; i < projection.length; i++) {
                columnIndexes[i] = cursor.getColumnIndexOrThrow(projection[i]);
            }

            List<String> chunk = new ArrayList<>();
            while (cursor.moveToNext()) {
                String value = null;
                for (int idx : columnIndexes) {
                    value = cursor.getString(idx);
                    if (!TextUtils.isEmpty(value)) {
                        break;
                    }
                }
                if (TextUtils.isEmpty(value)) continue;

                chunk.add(value);
                if (chunk.size() >= chunkSize) {
                    chunkCallback.accept(chunk);
                    chunk = new ArrayList<>();
                }
            }
            if (!chunk.isEmpty()) {
                chunkCallback.accept(chunk);
            }
        } catch (SecurityException e) {
            Log.e(TAG, "Permission denied to read data for URI: " + uri, e);
        } catch (SQLiteException e) {
            Log.e(TAG, "Database error reading data for URI: " + uri, e);
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Invalid column index for URI: " + uri, e);
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }
}
