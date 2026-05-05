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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.pm.ProviderInfo;
import android.test.mock.MockContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

@RunWith(AndroidJUnit4.class)
@SmallTest
public class ContactsReaderTest {

    @Mock private Context mContext;

    private MockContentResolver mMockContentResolver;
    private FakeContentProvider mFakeProvider;
    private ContactsReader mContactsReader;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        mMockContentResolver = new MockContentResolver();
        mFakeProvider = new FakeContentProvider();
        ProviderInfo info = new ProviderInfo();
        info.authority = ContactsContract.AUTHORITY;
        mFakeProvider.attachInfo(mContext, info);
        mMockContentResolver.addProvider(ContactsContract.AUTHORITY, mFakeProvider);
        mContactsReader = new ContactsReader(mMockContentResolver);
    }

    @Test
    public void testReadPhones_success() {
        mFakeProvider.setCursor(
                createPhoneCursor(
                        new String[][] {
                            {"+11234567890", "1234567890"},
                            {null, "0987654321"},
                            {"", "5555555"}
                        }));

        List<List<String>> deliveredChunks = new ArrayList<>();
        Consumer<List<String>> callback = deliveredChunks::add;

        mContactsReader.readPhones(200, callback);

        assertThat(deliveredChunks).hasSize(1);
        assertThat(deliveredChunks.get(0))
                .containsExactly("+11234567890", "0987654321", "5555555")
                .inOrder();
    }

    @Test
    public void testReadEmails_success() {
        mFakeProvider.setCursor(
                createSingleColumnCursor(
                        ContactsContract.CommonDataKinds.Email.ADDRESS,
                        "test1@example.com",
                        "test2@example.com"));

        List<List<String>> deliveredChunks = new ArrayList<>();
        Consumer<List<String>> callback = deliveredChunks::add;

        mContactsReader.readEmails(200, callback);

        assertThat(deliveredChunks).hasSize(1);
        assertThat(deliveredChunks.get(0))
                .containsExactly("test1@example.com", "test2@example.com")
                .inOrder();
    }

    @Test
    public void testReadPhones_verifyQueryArgs() {
        mFakeProvider.setCursor(createPhoneCursor(new String[][] {}));

        mContactsReader.readPhones(200, chunks -> {});

        Bundle queryArgs = mFakeProvider.getCapturedQueryArgs();
        assertThat(queryArgs).isNotNull();
        String[] sortColumns = queryArgs.getStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS);
        assertThat(sortColumns).hasLength(1);
        assertThat(sortColumns[0]).isEqualTo(ContactsContract.Contacts.STARRED);
        assertThat(queryArgs.getInt(ContentResolver.QUERY_ARG_SORT_DIRECTION))
                .isEqualTo(ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
        assertThat(queryArgs.containsKey(ContentResolver.QUERY_ARG_LIMIT)).isFalse();
    }

    @Test
    public void testReadPhones_chunking() {
        MatrixCursor cursor =
                new MatrixCursor(
                        new String[] {
                            ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                            ContactsContract.CommonDataKinds.Phone.NUMBER
                        });
        for (int i = 0; i < 205; i++) {
            cursor.addRow(new Object[] {"+12345" + i, "12345" + i});
        }
        mFakeProvider.setCursor(cursor);

        List<List<String>> deliveredChunks = new ArrayList<>();
        Consumer<List<String>> callback = deliveredChunks::add;

        mContactsReader.readPhones(200, callback);

        assertThat(deliveredChunks).hasSize(2);
        assertThat(deliveredChunks.get(0)).hasSize(200);
        assertThat(deliveredChunks.get(1)).hasSize(5);
    }

    @Test
    public void testReadPhones_nullCursor() {
        mFakeProvider.setCursor(null);

        List<List<String>> deliveredChunks = new ArrayList<>();
        Consumer<List<String>> callback = deliveredChunks::add;

        mContactsReader.readPhones(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadPhones_securityException() {
        mFakeProvider.setException(new SecurityException("Test permission denied"));

        List<List<String>> deliveredChunks = new ArrayList<>();
        Consumer<List<String>> callback = deliveredChunks::add;

        mContactsReader.readPhones(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    private MatrixCursor createPhoneCursor(String[][] rows) {
        MatrixCursor cursor =
                new MatrixCursor(
                        new String[] {
                            ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                            ContactsContract.CommonDataKinds.Phone.NUMBER
                        });
        for (String[] row : rows) {
            cursor.addRow(row);
        }
        return cursor;
    }

    private MatrixCursor createSingleColumnCursor(String columnName, String... values) {
        MatrixCursor cursor = new MatrixCursor(new String[] {columnName});
        for (String value : values) {
            cursor.addRow(new Object[] {value});
        }
        return cursor;
    }

    private static class FakeContentProvider extends ContentProvider {
        private Cursor mCursor;
        private RuntimeException mException;
        private Bundle mCapturedQueryArgs;

        void setCursor(Cursor cursor) {
            mCursor = cursor;
        }

        void setException(RuntimeException e) {
            mException = e;
        }

        Bundle getCapturedQueryArgs() {
            return mCapturedQueryArgs;
        }

        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public Cursor query(
                Uri uri,
                String[] projection,
                String selection,
                String[] selectionArgs,
                String sortOrder) {
            if (mException != null) throw mException;
            return mCursor;
        }

        @Override
        public Cursor query(
                Uri uri,
                String[] projection,
                Bundle queryArgs,
                android.os.CancellationSignal cancellationSignal) {
            mCapturedQueryArgs = queryArgs;
            if (mException != null) throw mException;
            return mCursor;
        }

        @Override
        public String getType(Uri uri) {
            return null;
        }

        @Override
        public Uri insert(Uri uri, android.content.ContentValues values) {
            return null;
        }

        @Override
        public int delete(Uri uri, String selection, String[] selectionArgs) {
            return 0;
        }

        @Override
        public int update(
                Uri uri,
                android.content.ContentValues values,
                String selection,
                String[] selectionArgs) {
            return 0;
        }
    }
}
