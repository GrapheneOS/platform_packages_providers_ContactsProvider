/*
 * Copyright (C) 2025 The Android Open Source Project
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
 * limitations under the License.
 */

package com.android.providers.contacts;

import android.Manifest;
import android.accounts.Account;
import android.accounts.AuthenticatorDescription;
import android.content.ContentProviderOperation;
import android.content.ContentValues;
import android.content.SyncAdapterType;
import android.database.Cursor;
import android.net.Uri;
import android.platform.test.flag.junit.CheckFlagsRule;
import android.platform.test.flag.junit.DeviceFlagsValueProvider;
import android.provider.ContactsContract;
import android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState;
import android.stats.contactsprovider.MimeType;
import android.stats.contactsprovider.OperationContext;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.android.os.AtomsProto;
import com.android.os.AtomsProto.ContactsProviderStatusReported.AccountSyncMode;
import com.android.os.AtomsProto.ContactsProviderStatusReported.CallerAccountTypeOwnership;
import com.android.providers.contacts.testutil.RawContactUtil;
import com.android.providers.contacts.util.LogUtils;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;

/** Tests of the StatsLog logging performed in {@link ContactsProvider2}. */
@RunWith(AndroidJUnit4.class)
public class ContactsProvider2LoggingTest extends BaseContactsProvider2Test {

    @Rule
    public final CheckFlagsRule mCheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule();

    private RecordingContactsProviderStatsLog mContactsProviderStatsLog;

    @Before
    @Override
    public void setUp() throws Exception {
        super.setUp();
        mActor.addPermissions(Manifest.permission.SET_DEFAULT_ACCOUNT_FOR_CONTACTS);
        mContactsProviderStatsLog = new RecordingContactsProviderStatsLog();
        LogUtils.setContactsProviderStatsLogForTesting(mContactsProviderStatsLog);
    }

    @After
    public void tearDown() throws Exception {
        super.tearDown();
    }

    @Test
    public void testInsertRawContact_localAccount_logsEventWithAccountTypeAndOrigin() {
        ContentValues values = new ContentValues();
        values.putNull(ContactsContract.RawContacts.ACCOUNT_NAME);
        values.putNull(ContactsContract.RawContacts.ACCOUNT_TYPE);
        Uri unused = mResolver.insert(ContactsContract.RawContacts.CONTENT_URI, values);

        List<AtomsProto.ContactsProviderStatusReported> loggedRawContactInsertEvents =
                mContactsProviderStatsLog.getLoggedEvents(
                        RecordingContactsProviderStatsLog::isRawContactInsertEvent);
        assertEquals(1, loggedRawContactInsertEvents.size());
        AtomsProto.ContactsProviderStatusReported event = loggedRawContactInsertEvents.getFirst();
        assertEquals("", event.getAccountType());
        assertEquals(
                AtomsProto.ContactsProviderStatusReported.AccountDataOrigin.ACCOUNT_DATA_ORIGIN_LOCAL,
                event.getAccountDataOrigin());
    }

    @Test
    public void testInsertRawContact_cloudAccount_logsEventWithAccountTypeAndOrigin() {
        mActor.setAccounts(new Account[]{mAccount});

        long unused = RawContactUtil.createRawContactWithName(mResolver, mAccount);

        List<AtomsProto.ContactsProviderStatusReported> loggedRawContactInsertEvents =
                mContactsProviderStatsLog.getLoggedEvents(
                        RecordingContactsProviderStatsLog::isRawContactInsertEvent);
        assertEquals(1, loggedRawContactInsertEvents.size());
        AtomsProto.ContactsProviderStatusReported event = loggedRawContactInsertEvents.getFirst();
        assertEquals(mAccount.type, event.getAccountType());
        assertEquals(
                AtomsProto.ContactsProviderStatusReported.AccountDataOrigin.ACCOUNT_DATA_ORIGIN_CLOUD,
                event.getAccountDataOrigin());
    }

    @Test
    public void testInsertRawContact_logsEventWithDcaState() {
        mActor.setAccounts(new Account[]{mAccount});
        ContactsContract.RawContacts.DefaultAccount.setDefaultAccountForNewContacts(mResolver,
                DefaultAccountAndState.ofCloud(mAccount));

        long unused = RawContactUtil.createRawContactWithName(mResolver);

        List<AtomsProto.ContactsProviderStatusReported> loggedRawContactInsertEvents =
                mContactsProviderStatsLog.getLoggedEvents(
                        RecordingContactsProviderStatsLog::isRawContactInsertEvent);
        assertEquals(1, loggedRawContactInsertEvents.size());
        AtomsProto.ContactsProviderStatusReported event = loggedRawContactInsertEvents.getFirst();
        assertEquals(DefaultAccountAndState.DEFAULT_ACCOUNT_STATE_CLOUD,
                event.getDefaultAccountState());
    }

    @Test
    public void testInsertRawContact_logsEventWithAccountOwnershipAndSyncMode() {
        mActor.setAccounts(new Account[]{mAccount});
        getContactsProvider().setSyncAdapterTypesForTest(new SyncAdapterType[]{
                new SyncAdapterType(ContactsContract.AUTHORITY, mAccount.type, false, true)});
        // Since there are no authenticators the account will be NOT_OWNED.
        mActor.setAuthenticators(new AuthenticatorDescription[0]);

        RawContactUtil.createRawContactWithName(mResolver, mAccount);

        List<AtomsProto.ContactsProviderStatusReported> loggedRawContactInsertEvents =
                mContactsProviderStatsLog.getLoggedEvents(
                        RecordingContactsProviderStatsLog::isRawContactInsertEvent);
        assertEquals(1, loggedRawContactInsertEvents.size());
        AtomsProto.ContactsProviderStatusReported event = loggedRawContactInsertEvents.getFirst();
        assertEquals(
                CallerAccountTypeOwnership.CALLER_ACCOUNT_TYPE_OWNERSHIP_NOT_OWNED,
                event.getCallerAccountTypeOwnership());
        assertEquals(
                AccountSyncMode.ACCOUNT_SYNC_MODE_BIDIRECTIONAL,
                event.getAccountSyncMode());
    }

    @Test
    public void testInsertRawContact_individual_logsIndividualContext() {
        ContentValues values = new ContentValues();
        values.putNull(ContactsContract.RawContacts.ACCOUNT_NAME);
        values.putNull(ContactsContract.RawContacts.ACCOUNT_TYPE);
        Uri unused = mResolver.insert(ContactsContract.RawContacts.CONTENT_URI, values);

        List<AtomsProto.ContactsProviderStatusReported> loggedRawContactInsertEvents =
                mContactsProviderStatsLog.getLoggedEvents(
                        RecordingContactsProviderStatsLog::isRawContactInsertEvent);
        assertEquals(1, loggedRawContactInsertEvents.size());
        AtomsProto.ContactsProviderStatusReported event = loggedRawContactInsertEvents.getFirst();
        assertEquals(OperationContext.OPERATION_CONTEXT_INDIVIDUAL, event.getOperationContext());
    }

    @Test
    public void testInsertRawContact_batch_logsBatchContext() throws Exception {
        ContentValues values = new ContentValues();
        values.putNull(ContactsContract.RawContacts.ACCOUNT_NAME);
        values.putNull(ContactsContract.RawContacts.ACCOUNT_TYPE);

        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        ops.add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                        .withValues(values)
                        .build());

        mResolver.applyBatch(ContactsContract.AUTHORITY, ops);

        List<AtomsProto.ContactsProviderStatusReported> loggedRawContactInsertEvents =
                mContactsProviderStatsLog.getLoggedEvents(
                        RecordingContactsProviderStatsLog::isRawContactInsertEvent);
        assertEquals(1, loggedRawContactInsertEvents.size());
        AtomsProto.ContactsProviderStatusReported event = loggedRawContactInsertEvents.getFirst();
        assertEquals(OperationContext.OPERATION_CONTEXT_BATCH, event.getOperationContext());
    }

    @Test
    public void testInsertRawContact_bulk_logsBulkContext() {
        ContentValues values = new ContentValues();
        values.putNull(ContactsContract.RawContacts.ACCOUNT_NAME);
        values.putNull(ContactsContract.RawContacts.ACCOUNT_TYPE);

        mResolver.bulkInsert(
                ContactsContract.RawContacts.CONTENT_URI, new ContentValues[] {values});

        List<AtomsProto.ContactsProviderStatusReported> loggedRawContactInsertEvents =
                mContactsProviderStatsLog.getLoggedEvents(
                        RecordingContactsProviderStatsLog::isRawContactInsertEvent);
        assertEquals(1, loggedRawContactInsertEvents.size());
        AtomsProto.ContactsProviderStatusReported event = loggedRawContactInsertEvents.getFirst();
        assertEquals(OperationContext.OPERATION_CONTEXT_BULK, event.getOperationContext());
    }

    @Test
    public void testMimeTypeLogging_insert_logsSingleMimeType() {
        long rawContactId = RawContactUtil.createRawContact(mResolver);

        ContentValues values = new ContentValues();
        values.put(ContactsContract.Data.RAW_CONTACT_ID, rawContactId);
        values.put(
                ContactsContract.Data.MIMETYPE,
                ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE);
        values.put(ContactsContract.CommonDataKinds.Phone.NUMBER, "555-1234");

        mResolver.insert(ContactsContract.Data.CONTENT_URI, values);

        List<AtomsProto.ContactsProviderStatusReported> events =
                mContactsProviderStatsLog.getLoggedEvents(
                        e ->
                                e.getApiType()
                                        == AtomsProto.ContactsProviderStatusReported.ApiType
                                                .INSERT);

        AtomsProto.ContactsProviderStatusReported event = events.getLast();
        assertEquals(1, event.getMimeTypeCount());
        assertEquals(MimeType.MIME_TYPE_PHONE, event.getMimeType(0));
    }

    @Test
    public void testMimeTypeLogging_queryDedicatedUri_usesUriMatcher() {
        // Insert dummy data so the query returns a result > 0
        long rawContactId = RawContactUtil.createRawContact(mResolver);
        ContentValues values = new ContentValues();
        values.put(ContactsContract.Data.RAW_CONTACT_ID, rawContactId);
        values.put(
                ContactsContract.Data.MIMETYPE,
                ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE);
        mResolver.insert(ContactsContract.Data.CONTENT_URI, values);

        // Query the dedicated Phone URI directly
        Cursor c =
                mResolver.query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI, null, null, null, null);
        int cursorSize = 0;
        if (c != null) {
            cursorSize = c.getCount();
            c.close();
        }

        List<AtomsProto.ContactsProviderStatusReported> events =
                mContactsProviderStatsLog.getLoggedEvents(
                        e ->
                                e.getApiType()
                                        == AtomsProto.ContactsProviderStatusReported.ApiType.QUERY);

        AtomsProto.ContactsProviderStatusReported event = events.getLast();
        assertTrue(cursorSize > 0);
        assertEquals(1, event.getMimeTypeCount());
        assertEquals(MimeType.MIME_TYPE_PHONE, event.getMimeType(0));
    }

    @Test
    public void testMimeTypeLogging_queryGenericUri_reportsMimeTypeGenericData() {
        // Insert dummy email data
        long rawContactId = RawContactUtil.createRawContact(mResolver);
        ContentValues values = new ContentValues();
        values.put(ContactsContract.Data.RAW_CONTACT_ID, rawContactId);
        values.put(
                ContactsContract.Data.MIMETYPE,
                ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE);
        mResolver.insert(ContactsContract.Data.CONTENT_URI, values);

        Cursor c =
                mResolver.query(
                        ContactsContract.Data.CONTENT_URI,
                        null,
                        ContactsContract.Data.MIMETYPE + " = ?",
                        new String[] {ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE},
                        null);
        int cursorSize = 0;
        if (c != null) {
            cursorSize = c.getCount();
            c.close();
        }

        List<AtomsProto.ContactsProviderStatusReported> events =
                mContactsProviderStatsLog.getLoggedEvents(
                        e ->
                                e.getApiType()
                                        == AtomsProto.ContactsProviderStatusReported.ApiType.QUERY);

        AtomsProto.ContactsProviderStatusReported event = events.getLast();
        assertTrue(cursorSize > 0);
        assertEquals(1, event.getMimeTypeCount());
        assertEquals(MimeType.MIME_TYPE_GENERIC_DATA, event.getMimeType(0));
    }

    @Test
    public void testMimeTypeLogging_zeroResults_logsIntent() {
        // Query the dedicated Phone URI, but for a non-existent contact
        Cursor c =
                mResolver.query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        null,
                        ContactsContract.Data._ID + " = -1",
                        null,
                        null);
        if (c != null) c.close();

        List<AtomsProto.ContactsProviderStatusReported> events =
                mContactsProviderStatsLog.getLoggedEvents(
                        e ->
                                e.getApiType()
                                        == AtomsProto.ContactsProviderStatusReported.ApiType.QUERY);

        AtomsProto.ContactsProviderStatusReported event = events.getLast();

        assertEquals(0, event.getResultCount());

        assertEquals(1, event.getMimeTypeCount());
        assertEquals(MimeType.MIME_TYPE_PHONE, event.getMimeType(0));
    }
}
