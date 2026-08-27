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
import static org.mockito.Mockito.when;

import android.content.Context;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.PeopleContract;
import android.test.mock.MockContentResolver;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import com.android.providers.contacts.people.prefetch.CallLogsReader.LookupItem;
import com.android.providers.contacts.people.prefetch.CallLogsReader.LookupType;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

@RunWith(AndroidJUnit4.class)
@SmallTest
public class CallLogsReaderTest {

    @Mock private Context mContext;

    private MockContentResolver mMockContentResolver;
    private FakeContentProvider mFakeProvider;
    private CallLogsReader mCallLogsReader;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        mMockContentResolver = new MockContentResolver();
        mFakeProvider = new FakeContentProvider();
        ProviderInfo info = new ProviderInfo();
        info.authority = CallLog.AUTHORITY + ";" + ContactsContract.AUTHORITY;
        mFakeProvider.attachInfo(mContext, info);
        mMockContentResolver.addProvider(CallLog.AUTHORITY, mFakeProvider);
        mMockContentResolver.addProvider(ContactsContract.AUTHORITY, mFakeProvider);
        mCallLogsReader = new CallLogsReader(mMockContentResolver);
    }

    @Test
    public void testReadLookupKeys_success() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://com.android.people/persons/lookup/key1",
                                "com.example.app1/com.example.app1.VoipAppMainActivity"
                            },
                            {
                                "content://com.android.people/groups/lookup/key2",
                                "com.example.app2/com.example.app2.MainActivity"
                            }
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).hasSize(1);
        assertThat(deliveredChunks.get(0))
                .containsExactly(
                        new LookupItem(LookupType.PERSON, "key1", "com.example.app1"),
                        new LookupItem(LookupType.GROUP, "key2", "com.example.app2"))
                .inOrder();
    }

    @Test
    public void testReadLookupKeys_multiUserUris_success() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://0@com.android.people/persons/lookup/user0Key",
                                "com.example.app1/com.example.app1.VoipAppMainActivity"
                            },
                            {
                                "content://10@com.android.people/groups/lookup/user10Key",
                                "com.example.app2/com.example.app2.MainActivity"
                            }
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).hasSize(1);
        assertThat(deliveredChunks.get(0))
                .containsExactly(
                        new LookupItem(LookupType.PERSON, "user0Key", "com.example.app1"),
                        new LookupItem(LookupType.GROUP, "user10Key", "com.example.app2"))
                .inOrder();
    }

    @Test
    public void testReadLookupKeys_emptyCursor() {
        mFakeProvider.setCursor(createCallLogCursor(new String[][] {}));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadLookupKeys_nullCursor() {
        mFakeProvider.setCursor(null);

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadLookupKeys_chunking() {
        MatrixCursor cursor =
                new MatrixCursor(
                        new String[] {
                            CallLog.Calls.CACHED_LOOKUP_URI,
                            CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME
                        });
        for (int i = 1; i <= 205; i++) {
            cursor.addRow(
                    new Object[] {
                        "content://com.android.people/persons/lookup/key" + i,
                        "com.example.app/com.example.app.MainActivity"
                    });
        }
        mFakeProvider.setCursor(cursor);

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).hasSize(2);

        List<LookupItem> expectedChunk1 = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            expectedChunk1.add(new LookupItem(LookupType.PERSON, "key" + i, "com.example.app"));
        }
        assertThat(deliveredChunks.get(0)).containsExactlyElementsIn(expectedChunk1).inOrder();

        List<LookupItem> expectedChunk2 = new ArrayList<>();
        for (int i = 201; i <= 205; i++) {
            expectedChunk2.add(new LookupItem(LookupType.PERSON, "key" + i, "com.example.app"));
        }
        assertThat(deliveredChunks.get(1)).containsExactlyElementsIn(expectedChunk2).inOrder();
    }

    @Test
    public void testReadLookupKeys_securityException() {
        mFakeProvider.setException(new SecurityException("Test permission denied"));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadLookupKeys_sqliteException() {
        mFakeProvider.setException(new SQLiteException("Test DB error"));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadLookupKeys_invalidAuthority() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://com.android.contacts/persons/lookup/key1",
                                "com.example.app/com.example.app.MainActivity"
                            }
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadLookupKeys_invalidUserIndexedAuthority_ignored() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://0@com.android.contacts/persons/lookup/key1",
                                "com.example.app/com.example.app.MainActivity"
                            },
                            {
                                "content://0@evilcom.android.people/persons/lookup/key2",
                                "com.example.app/com.example.app.MainActivity"
                            }
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadLookupKeys_invalidPath() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://com.android.people/persons/invalid/key1",
                                "com.example.app/com.example.app.MainActivity"
                            }
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadLookupKeys_nullComponent() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {"content://com.android.people/persons/lookup/key1", null}
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadLookupKeys_noSlashInComponent_ignored() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {"content://com.android.people/persons/lookup/key1", "com.example.app"}
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadLookupKeys_emptyUriString() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {"", "com.example.app/com.example.app.MainActivity"},
                            {
                                "content://com.android.people/persons/lookup/key2",
                                "com.example.app/com.example.app.MainActivity"
                            }
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).hasSize(1);
        assertThat(deliveredChunks.get(0))
                .containsExactly(new LookupItem(LookupType.PERSON, "key2", "com.example.app"));
    }

    @Test
    public void testReadLookupKeys_invalidColumnIndex() {
        MatrixCursor cursor = new MatrixCursor(new String[] {"dummy_column"});
        mFakeProvider.setCursor(cursor);

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    private MatrixCursor createCallLogCursor(String[][] rows) {
        MatrixCursor cursor =
                new MatrixCursor(
                        new String[] {
                            CallLog.Calls.CACHED_LOOKUP_URI,
                            CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME
                        });
        for (String[] row : rows) {
            cursor.addRow(row);
        }
        return cursor;
    }

    @Test
    public void readLookupKeys_passesVoipCallLogSelection() {
        mFakeProvider.setCursor(createCallLogCursor(new String[][] {}));
        mCallLogsReader.readLookupKeys(200, chunk -> {});
        Bundle queryArgs = mFakeProvider.getCapturedQueryArgs();
        assertThat(queryArgs).isNotNull();
        String selection = queryArgs.getString(ContentResolver.QUERY_ARG_SQL_SELECTION);
        assertThat(selection)
                .contains(
                        CallLog.Calls.CACHED_LOOKUP_URI
                                + " LIKE '%"
                                + PeopleContract.AUTHORITY
                                + "%'");
        assertThat(selection).contains(CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME);
    }

    @Test
    public void readLookupKeys_queriesContentUriWithVoipCalls() {
        mFakeProvider.setCursor(createCallLogCursor(new String[][] {}));
        mCallLogsReader.readLookupKeys(200, chunk -> {});
        assertThat(mFakeProvider.getCapturedUri())
                .isEqualTo(CallLog.Calls.CONTENT_URI_WITH_VOIP_CALLS);
    }

    @Test
    public void readRecentVoipItems_queriesContentUriWithVoipCalls() {
        mFakeProvider.setCursor(createCallLogCursor(new String[][] {}));
        mCallLogsReader.readRecentVoipItems(5);
        assertThat(mFakeProvider.getCapturedUri())
                .isEqualTo(CallLog.Calls.CONTENT_URI_WITH_VOIP_CALLS);
    }

    @Test
    public void readRecentVoipItems_whenValidCursor_returnsLookupItems() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://com.android.people/persons/lookup/recent1",
                                "com.example.voip/com.example.voip.MainActivity"
                            },
                            {
                                "content://com.android.people/groups/lookup/recent2",
                                "com.example.voip/com.example.voip.MainActivity"
                            }
                        }));

        List<LookupItem> recentItems = mCallLogsReader.readRecentVoipItems(5);

        assertThat(recentItems)
                .containsExactly(
                        new LookupItem(LookupType.PERSON, "recent1", "com.example.voip"),
                        new LookupItem(LookupType.GROUP, "recent2", "com.example.voip"))
                .inOrder();
    }

    @Test
    public void readRecentVoipItems_whenEmptyCursor_returnsEmpty() {
        mFakeProvider.setCursor(createCallLogCursor(new String[][] {}));

        List<LookupItem> recentItems = mCallLogsReader.readRecentVoipItems(5);

        assertThat(recentItems).isEmpty();
    }

    @Test
    public void testReadRecentVoipItems_multiUserUri() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://10@com.android.people/persons/lookup/recentUser10",
                                "com.example.voip/com.example.voip.MainActivity"
                            }
                        }));

        List<LookupItem> recentItems = mCallLogsReader.readRecentVoipItems(5);

        assertThat(recentItems)
                .containsExactly(
                        new LookupItem(LookupType.PERSON, "recentUser10", "com.example.voip"));
    }

    @Test
    public void testReadLookupKeys_uriWithQueryParameters_stripsQueryParams() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://com.android.people/persons/lookup/key1"
                                        + "?package_name=com.example.app1",
                                "com.example.app1/com.example.app1.VoipAppMainActivity"
                            },
                            {
                                "content://com.android.people/groups/lookup/key2"
                                        + "?package=com.example.app2&foo=bar#frag",
                                "com.example.app2/com.example.app2.MainActivity"
                            }
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).hasSize(1);
        assertThat(deliveredChunks.get(0))
                .containsExactly(
                        new LookupItem(LookupType.PERSON, "key1", "com.example.app1"),
                        new LookupItem(LookupType.GROUP, "key2", "com.example.app2"))
                .inOrder();
    }

    @Test
    public void testReadLookupKeys_uriWithPackageQueryParam_untrustedWithoutComponent_ignored() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://com.android.people/persons/lookup/key1"
                                        + "?package_name=com.example.untrusted",
                                null
                            },
                            {
                                "content://com.android.people/groups/lookup/key2"
                                        + "?package=com.example.untrusted2",
                                "invalid_no_slash_component"
                            }
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadLookupKeys_emptyLookupKeyWithQueryParam_ignored() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://com.android.people/persons/lookup/"
                                        + "?package_name=com.example.app",
                                "com.example.app/com.example.app.MainActivity"
                            }
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).isEmpty();
    }

    @Test
    public void testReadRecentVoipItems_uriWithQueryParameters() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://com.android.people/persons/lookup/recent1"
                                        + "?package_name=com.example.voip",
                                "com.example.voip/com.example.voip.MainActivity"
                            }
                        }));

        List<LookupItem> recentItems = mCallLogsReader.readRecentVoipItems(5);

        assertThat(recentItems)
                .containsExactly(
                        new LookupItem(LookupType.PERSON, "recent1", "com.example.voip"));
    }

    @Test
    public void testReadLookupKeys_arbitraryQueryParamsAndMatrixParams_allStripped() {
        mFakeProvider.setCursor(
                createCallLogCursor(
                        new String[][] {
                            {
                                "content://com.android.people/persons/lookup/personKey"
                                        + "?custom_param=123&caller=dialer&foo=bar",
                                "com.example.app/com.example.app.Activity"
                            },
                            {
                                "content://com.android.people/groups/lookup/groupKey"
                                        + ";matrix=val?random=true#section",
                                "com.example.app/com.example.app.Activity"
                            }
                        }));

        List<List<LookupItem>> deliveredChunks = new ArrayList<>();
        Consumer<List<LookupItem>> callback = deliveredChunks::add;

        mCallLogsReader.readLookupKeys(200, callback);

        assertThat(deliveredChunks).hasSize(1);
        assertThat(deliveredChunks.get(0))
                .containsExactly(
                        new LookupItem(LookupType.PERSON, "personKey", "com.example.app"),
                        new LookupItem(LookupType.GROUP, "groupKey", "com.example.app"))
                .inOrder();
    }

    private static class FakeContentProvider extends ContentProvider {
        private Uri mCapturedUri;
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

        Uri getCapturedUri() {
            return mCapturedUri;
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
            mCapturedUri = uri;
            if (mException != null) throw mException;
            return mCursor;
        }

        @Override
        public Cursor query(
                Uri uri,
                String[] projection,
                Bundle queryArgs,
                android.os.CancellationSignal cancellationSignal) {
            mCapturedUri = uri;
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
