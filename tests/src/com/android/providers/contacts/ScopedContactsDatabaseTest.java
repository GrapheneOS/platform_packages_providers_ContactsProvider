package com.android.providers.contacts;

import static android.ext.cscopes.ContactScope.TYPE_CONTACT;
import static android.ext.cscopes.ContactScope.TYPE_COUNT;
import static android.ext.cscopes.ContactScope.TYPE_EMAIL;
import static android.ext.cscopes.ContactScope.TYPE_GROUP;
import static android.ext.cscopes.ContactScope.TYPE_NUMBER;
import static org.junit.Assert.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.accounts.Account;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.IContentProvider;
import android.content.PermissionChecker;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.ext.cscopes.ContactScopesApi;
import android.ext.cscopes.ContactScopesStorage;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.DeadObjectException;
import android.os.LocaleList;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteCallback;
import android.os.RemoteException;
import android.os.StrictMode;
import android.os.TransactionTooLargeException;
import android.os.UserHandle;
import android.provider.BaseColumns;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.GroupMembership;
import android.provider.ContactsContract.CommonDataKinds.Im;
import android.provider.ContactsContract.CommonDataKinds.Note;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.DisplayNameSources;
import android.provider.ContactsContract.Groups;
import android.provider.ContactsContract.PinnedPositions;
import android.provider.ContactsContract.RawContacts;
import android.provider.ContactsContract.StatusUpdates;

import androidx.test.filters.MediumTest;

import com.android.providers.contacts.ScopedContactsDatabase.CopiedTable;
import com.android.providers.contacts.testutil.DataUtil;
import com.android.providers.contacts.testutil.RawContactUtil;
import com.android.providers.contacts.util.ContactsProviderStatsLog;
import com.android.providers.contacts.util.LogFields;
import com.android.providers.contacts.util.LogUtils;
import com.android.providers.contacts.util.UserUtils;

import java.io.File;
import java.io.FileNotFoundException;
import java.nio.ByteBuffer;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tests for {@link ScopedContactsDatabase}.
 * <p>
 * Also tests {@link ClientContactsProvider2} and {@link ClientScopedContactsProvider}, which handle
 * queries against copies that are made by it.
 *
 * Run the test like this:
 * <code>
 * atest ContactsProviderTests:ScopedContactsDatabaseTest
 * </code>
 */
@MediumTest
public class ScopedContactsDatabaseTest extends BaseContactsProvider2Test {
    private static final String COUNTRY_ISO = "US";

    /**
     * Columns whose values are replaced in the copy of the test contacts: columns of the
     * contacts, raw_contacts and presence tables that are updated by
     * ScopedContactsDatabase.FIXUPS, versions of raw contacts, which are replaced by
     * ScopedContactsDatabase.replaceRawContactVersions(), and columns of the accounts table that
     * are updated by ScopedContactsDatabase.hideAccounts().
     */
    private static final Map<String, Set<String>> REPLACED_COLUMNS = Map.of(
            "contacts", Set.of("photo_id", "photo_file_id", "status_update_id", "has_phone_number",
                    // see testOptionsOfPartiallyVisibleContacts()
                    "custom_ringtone", "send_to_voicemail", "starred", "pinned", "color",
                    "color_flags", "contact_last_updated_timestamp",
                    // see testSourceIdsOfPartiallyVisibleContacts()
                    "lookup"),
            "raw_contacts", Set.of("custom_ringtone", "send_to_voicemail", "starred", "pinned",
                    "color", "color_flags",
                    // see testRawContactVersions()
                    "version"),
            // see testPresenceOfPartiallyVisibleContacts()
            "presence", Set.of("im_handle"),
            "accounts", Set.of("account_name", "account_type", "data_set"));

    /**
     * Values from data of {@link TestContacts} that isn't accessible with the test scopes.
     * Compared case-insensitively.
     */
    private static final String[] HIDDEN_VALUES = {
            // emails, note, status update, group title, sync adapter data, and the custom MIME
            // type and data of the contact that isn't accessible
            "secret",
            // name and type of the account of the test contacts
            "account1",
            "account type1",
            // name of the contact that isn't accessible
            "unscoped",
            // digits of phone numbers
            "555731",
            // reversed digits of phone numbers, see phone_lookup.min_match
            "137555",
    };

    private File mTestDir;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        mTestDir = new File(mContext.getCacheDir(), "ScopedContactsDatabaseTest");
        deleteTestDir();
        assertTrue(mTestDir.mkdirs());
    }

    @Override
    protected void tearDown() throws Exception {
        // set by ClientContactsProvider2
        NameNormalizer.setLocale(null);
        deleteTestDir();
        super.tearDown();
    }

    private void deleteTestDir() {
        File[] files = mTestDir.listFiles();
        if (files != null) {
            for (File file : files) {
                assertTrue(file.delete());
            }
        }
        mTestDir.delete();
    }

    /**
     * The schema of the copy is created by the code that creates the contacts database, except for
     * triggers, which aren't needed in a read-only database.
     */
    public void testSchemaMatchesNewDatabase() {
        File file = new File(mTestDir, "new.db");
        createNewDatabase(file);
        try (SQLiteDatabase contactsDb = openReadOnly(file);
                SQLiteDatabase copy = createCopy(file, ContactScopesStorage.createEmpty())) {
            List<String> schema = getSchema(contactsDb);
            schema.removeIf(o -> o.startsWith("trigger "));
            assertEquals(schema, getSchema(copy));
        }
    }

    /**
     * Upgraded databases have tables that new databases don't have, and the order of their columns
     * can differ.
     */
    public void testCopyOfUpgradedDatabase() {
        File file = new File(mTestDir, "upgraded.db");
        // The database of the helper is in-memory and isn't used, see
        // ContactsDatabaseHelperUpgradeTest
        ContactsDatabaseHelper helper =
                ContactsDatabaseHelper.getNewInstanceForTest(mContext, null);
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null)) {
            TestUtils.executeSqlFromAssetFile(getTestContext(), db, ContactsDatabaseHelperUpgradeTest.CONTACTS2_DB_1108_ASSET_NAME);
            helper.onUpgrade(db, 1108, ContactsDatabaseHelper.DATABASE_VERSION);
        } finally {
            helper.close();
        }
        createCopy(file, ContactScopesStorage.createEmpty()).close();
    }

    /**
     * A column with data that isn't accessible to the app is left at its default value. When such
     * a column doesn't exist, e.g. because it was renamed, the copy isn't made, which prevents its
     * data from being copied under the new name.
     */
    public void testMissingClearedColumnIsDetected() {
        final ContactsDatabaseHelper dbHelper = getContactsProvider().getDatabaseHelper();
        File contactsDbFile = exportContactsDatabase();
        try {
            ScopedContactsDatabase.create(contactsDbFile.getPath(),
                    db -> {
                        dbHelper.createScopedContactsDatabase(db);
                        db.execSQL("ALTER TABLE accounts DROP COLUMN x_has_owner_set_attributes");
                    },
                    ContactScopesStorage.createEmpty()).close();
            fail("missing column wasn't detected");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(
                    "missing column accounts.x_has_owner_set_attributes"));
        }
    }

    /**
     * Verifies that each row of the copy is the same as the row of the contacts database that it
     * was copied from, except for the columns that are cleared or are updated by
     * ScopedContactsDatabase.FIXUPS, and that other tables contain only the rows that are inserted
     * when the schema is created.
     */
    public void testCopiedRowsMatchContactsDatabase() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            var copiedTables = new HashSet<String>();
            for (CopiedTable table : ScopedContactsDatabase.COPIED_TABLES) {
                copiedTables.add(table.name());
                List<String> columns = getColumns(copy, table.name());
                List<String> keyColumns = getKeyColumns(copy, table.name());
                HashMap<List<Object>, Object[]> sourceRows =
                        readRows(contactsDb, table.name(), keyColumns, columns);
                for (var copiedRow : readRows(copy, table.name(), keyColumns, columns).entrySet()) {
                    List<Object> key = copiedRow.getKey();
                    Object[] source = sourceRows.get(key);
                    assertNotNull(table.name() + " row " + key + " isn't in the contacts database",
                            source);
                    Object[] copied = copiedRow.getValue();
                    for (int i = 0; i < columns.size(); ++i) {
                        final String column = columns.get(i);
                        final String where = table.name() + "." + column + " of row " + key;
                        if (table.clearedColumns().contains(column)) {
                            assertEquals(where, getDefaultValue(copy, table.name(), column),
                                    copied[i]);
                        } else if (!REPLACED_COLUMNS.getOrDefault(table.name(), Set.of())
                                .contains(column)) {
                            assertEquals(where, source[i], copied[i]);
                        }
                    }
                }
            }

            try (SQLiteDatabase newDb = SQLiteDatabase.createInMemory(
                    new SQLiteDatabase.OpenParams.Builder().build())) {
                getContactsProvider().getDatabaseHelper().createScopedContactsDatabase(newDb);
                for (String table : getTables(copy)) {
                    if (!copiedTables.contains(table)) {
                        assertEquals("rows of " + table, readAllRows(newDb, table),
                                readAllRows(copy, table));
                    }
                }
            }
        }
    }

    public void testVisibleRows() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            assertEquals(Set.of(t.contactA, t.contactB, t.contactC, t.contactD),
                    queryIds(copy, "SELECT _id FROM contacts"));
            assertEquals(Set.of(t.rawContactA, t.rawContactB, t.rawContactC, t.rawContactD),
                    queryIds(copy, "SELECT _id FROM raw_contacts"));

            final String dataRows = "SELECT data._id FROM data"
                    + " JOIN mimetypes ON (data.mimetype_id = mimetypes._id)"
                    + " WHERE raw_contact_id IN (?, ?)";
            // photo and group membership of A, group membership of B
            assertEquals(3, queryIds(contactsDb, dataRows + " AND mimetype IN (?, ?)",
                    t.rawContactA, t.rawContactB, Photo.CONTENT_ITEM_TYPE,
                    GroupMembership.CONTENT_ITEM_TYPE).size());
            var expectedDataIds = new HashSet<Long>();
            // data rows of fully visible contacts, except for photos and group memberships
            expectedDataIds.addAll(queryIds(contactsDb, dataRows + " AND mimetype NOT IN (?, ?)",
                    t.rawContactA, t.rawContactB, Photo.CONTENT_ITEM_TYPE,
                    GroupMembership.CONTENT_ITEM_TYPE));
            // names of partially visible contacts
            expectedDataIds.addAll(queryIds(contactsDb, dataRows + " AND mimetype = ?",
                    t.rawContactC, t.rawContactD, StructuredName.CONTENT_ITEM_TYPE));
            // scoped data rows
            expectedDataIds.add(t.scopedPhoneC);
            expectedDataIds.add(t.scopedEmailD);
            Set<Long> dataIds = queryIds(copy, "SELECT _id FROM data");
            assertEquals(expectedDataIds, dataIds);
            // only the MIME types of the copied data rows are copied
            assertEquals(queryIds(copy, "SELECT mimetype_id FROM data"),
                    queryIds(copy, "SELECT _id FROM mimetypes"));

            // rows that are derived from copied rows are copied
            for (String query : new String[] {
                    "SELECT data_id FROM name_lookup",
                    "SELECT data_id FROM phone_lookup",
                    "SELECT status_update_data_id FROM status_updates",
                    "SELECT presence_data_id FROM presence"}) {
                assertEquals(query, intersect(queryIds(contactsDb, query), dataIds),
                        queryIds(copy, query));
            }
            Set<Long> contactIds = queryIds(copy, "SELECT _id FROM contacts");
            for (String query : new String[] {
                    "SELECT _id FROM visible_contacts",
                    "SELECT _id FROM default_directory"}) {
                assertEquals(query, intersect(queryIds(contactsDb, query), contactIds),
                        queryIds(copy, query));
            }
            assertEquals(Set.of(t.emailA, t.hiddenEmailC, t.scopedEmailD),
                    queryIds(contactsDb, "SELECT status_update_data_id FROM status_updates"));
            assertEquals(Set.of(t.emailA, t.scopedEmailD),
                    queryIds(copy, "SELECT status_update_data_id FROM status_updates"));
            // aggregated presence is derived from all data rows of the contact
            assertEquals(Set.of(t.contactA),
                    queryIds(copy, "SELECT presence_contact_id FROM agg_presence"));
        }
    }

    public void testHiddenDataIsAbsent() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            for (String value : HIDDEN_VALUES) {
                assertFalse(value + " isn't in the contacts database",
                        findValue(contactsDb, value).isEmpty());
                assertEquals(value + " is in the copy", List.of(), findValue(copy, value));
            }
        }
    }

    /**
     * Names and types of accounts are replaced with values that have the same hash, which is part
     * of lookup keys.
     */
    public void testAccountsAreHidden() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            final String accounts = "SELECT _id, account_name, account_type, data_set"
                    + " FROM accounts WHERE _id IN (SELECT account_id FROM raw_contacts)";
            HashMap<Long, String[]> sourceAccounts = readAccounts(contactsDb, accounts);
            HashMap<Long, String[]> copiedAccounts = readAccounts(copy, accounts);
            assertEquals(sourceAccounts.keySet(), copiedAccounts.keySet());
            assertTrue(sourceAccounts.values().stream().anyMatch(a -> a[0] != null));
            for (var e : copiedAccounts.entrySet()) {
                String[] source = sourceAccounts.get(e.getKey());
                String[] copied = e.getValue();
                assertEquals(source[0] == null, copied[0] == null);
                assertEquals(source[1] == null ? null : ScopedContactsDatabase.HIDDEN_ACCOUNT_TYPE,
                        copied[1]);
                assertNull(copied[2]);
                String sourceTypeAndDataSet = source[2] == null || source[1] == null
                        ? source[1] : source[1] + "/" + source[2];
                assertEquals(ContactLookupKey.getAccountHashCode(sourceTypeAndDataSet, source[0]),
                        ContactLookupKey.getAccountHashCode(copied[1], copied[0]));
            }
        }
    }

    public void testHiddenAccountNames() {
        for (int hashCode = 0; hashCode <= 0xFFF; ++hashCode) {
            String name = ScopedContactsDatabase.getHiddenAccountName(42, hashCode);
            assertEquals(hashCode, ContactLookupKey.getAccountHashCode(
                    ScopedContactsDatabase.HIDDEN_ACCOUNT_TYPE, name));
            // the app might show it to the user
            assertTrue(name, name.matches("hidden-[0-9a-z]+-[0-9a-z]{3}"));
        }
    }

    public void testAccountFiltersDistinguishCollidingHashes() {
        var first = new Account("Aa", mAccount.type);
        var second = new Account("BB", mAccount.type);
        assertEquals(ContactLookupKey.getAccountHashCode(first.type, first.name),
                ContactLookupKey.getAccountHashCode(second.type, second.name));
        long firstRaw = RawContactUtil.createRawContactWithName(mResolver, "Alice", "A", first);
        long secondRaw = RawContactUtil.createRawContactWithName(mResolver, "Bob", "B", second);
        var scopes = ContactScopesStorage.createEmpty();
        scopes.add(TYPE_CONTACT, queryContactId(firstRaw));
        scopes.add(TYPE_CONTACT, queryContactId(secondRaw));
        var provider = createClientScopedProvider(new TestDataSource(exportContactsDatabase(),
                scopes));

        var names = new HashSet<String>();
        for (long rawId : new long[] { firstRaw, secondRaw }) {
            Uri raw = ContentUris.withAppendedId(RawContacts.CONTENT_URI, rawId);
            try (Cursor c = provider.query(raw, new String[] { RawContacts.ACCOUNT_NAME,
                    RawContacts.ACCOUNT_TYPE }, null, null, null)) {
                assertTrue(c.moveToFirst());
                assertTrue(names.add(c.getString(0)));
                Uri filtered = RawContacts.CONTENT_URI.buildUpon()
                        .appendQueryParameter(RawContacts.ACCOUNT_NAME, c.getString(0))
                        .appendQueryParameter(RawContacts.ACCOUNT_TYPE, c.getString(1)).build();
                assertEquals(Set.of(rawId), queryIds(provider, filtered, null));
            }
        }
    }

    public void testDerivedColumns() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            final String hasPhoneNumber = "SELECT has_phone_number FROM contacts WHERE _id = ?";
            // all phone numbers of fully visible contacts are copied
            assertEquals(1, queryLong(contactsDb, hasPhoneNumber, t.contactA));
            assertEquals(1, queryLong(copy, hasPhoneNumber, t.contactA));
            assertEquals(0, queryLong(contactsDb, hasPhoneNumber, t.contactB));
            assertEquals(0, queryLong(copy, hasPhoneNumber, t.contactB));
            assertEquals(1, queryLong(copy, hasPhoneNumber, t.contactC));
            // the phone number of contact D isn't copied
            assertEquals(1, queryLong(contactsDb, hasPhoneNumber, t.contactD));
            assertEquals(0, queryLong(copy, hasPhoneNumber, t.contactD));

            // photos aren't copied
            assertNotNull(queryString(contactsDb, "SELECT photo_id FROM contacts WHERE _id = ?",
                    t.contactA));
            assertNull(queryString(copy, "SELECT photo_id FROM contacts WHERE _id = ?",
                    t.contactA));
            assertNull(queryString(copy, "SELECT photo_file_id FROM contacts WHERE _id = ?",
                    t.contactA));

            // the status update of contact C is attached to a data row that isn't copied
            final String statusUpdateId = "SELECT status_update_id FROM contacts WHERE _id = ?";
            assertEquals(t.hiddenEmailC, queryLong(contactsDb, statusUpdateId, t.contactC));
            assertNull(queryString(copy, statusUpdateId, t.contactC));
            assertEquals(t.scopedEmailD, queryLong(contactsDb, statusUpdateId, t.contactD));
            assertEquals(t.scopedEmailD, queryLong(copy, statusUpdateId, t.contactD));
        }
    }

    /**
     * Options that the user chose for a contact and the time of its last change, which includes
     * changes of data rows that aren't copied, are copied only for fully visible contacts.
     * Preferred phone accounts of phone numbers aren't copied.
     */
    public void testOptionsOfPartiallyVisibleContacts() {
        TestContacts t = insertTestContacts();
        for (long contact : new long[] { t.contactA, t.contactC }) {
            var options = new ContentValues();
            options.put(Contacts.CUSTOM_RINGTONE, "content://media/ringtone-of-" + contact);
            options.put(Contacts.SEND_TO_VOICEMAIL, 1);
            options.put(Contacts.STARRED, 1);
            options.put(Contacts.PINNED, 3);
            assertEquals(1, mResolver.update(
                    ContentUris.withAppendedId(Contacts.CONTENT_URI, contact), options, null,
                    null));
        }
        // set directly: the provider ignores colors unless their feature flags are enabled
        final SQLiteDatabase db = getContactsProvider().getDatabaseHelper().getWritableDatabase();
        db.execSQL("UPDATE raw_contacts SET color = 'color-of-' || contact_id, color_flags = 3");
        db.execSQL("UPDATE contacts SET color = 'color-of-' || _id, color_flags = 3");
        for (long phone : new long[] { t.phoneA, t.scopedPhoneC }) {
            var phoneAccount = new ContentValues();
            phoneAccount.put(Data.PREFERRED_PHONE_ACCOUNT_COMPONENT_NAME,
                    "com.example/.PhoneAccountService");
            phoneAccount.put(Data.PREFERRED_PHONE_ACCOUNT_ID, "phone-account-id");
            assertEquals(1, mResolver.update(ContentUris.withAppendedId(Data.CONTENT_URI, phone),
                    phoneAccount, null, null));
        }

        final String contactOptions = "SELECT custom_ringtone, send_to_voicemail, starred, pinned,"
                + " color, color_flags FROM contacts WHERE _id = ?";
        final String rawContactOptions = "SELECT custom_ringtone, send_to_voicemail, starred,"
                + " pinned, color, color_flags FROM raw_contacts WHERE _id = ?";
        final String lastUpdated =
                "SELECT contact_last_updated_timestamp FROM contacts WHERE _id = ?";
        final Set<List<Object>> noOptions = Set.of(Arrays.<Object>asList(
                null, 0L, 0L, (long) PinnedPositions.UNPINNED, null, null));

        File contactsDbFile = exportContactsDatabase();
        long timeBeforeCopy = System.currentTimeMillis();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            long timeAfterCopy = System.currentTimeMillis();
            for (long contact : new long[] { t.contactA, t.contactC }) {
                assertEquals(Set.of(Arrays.<Object>asList(
                        "content://media/ringtone-of-" + contact, 1L, 1L, 3L,
                        "color-of-" + contact, 3L)),
                        queryRows(contactsDb, contactOptions, contact));
            }
            assertEquals(queryRows(contactsDb, rawContactOptions, t.rawContactC),
                    queryRows(contactsDb, contactOptions, t.contactC));

            assertEquals(queryRows(contactsDb, contactOptions, t.contactA),
                    queryRows(copy, contactOptions, t.contactA));
            assertEquals(queryRows(contactsDb, rawContactOptions, t.rawContactA),
                    queryRows(copy, rawContactOptions, t.rawContactA));
            assertEquals(queryLong(contactsDb, lastUpdated, t.contactA),
                    queryLong(copy, lastUpdated, t.contactA));

            assertEquals(noOptions, queryRows(copy, contactOptions, t.contactC));
            assertEquals(noOptions, queryRows(copy, rawContactOptions, t.rawContactC));
            assertEquals(List.of(), findValue(copy, "ringtone-of-" + t.contactC));
            assertEquals(List.of(), findValue(copy, "color-of-" + t.contactC));
            assertNotEquals(List.of(), findValue(copy, "color-of-" + t.contactA));
            // The timestamp must be within the copy interval, even within one second.
            long lastUpdatedC = queryLong(copy, lastUpdated, t.contactC);
            assertTrue(lastUpdatedC >= timeBeforeCopy);
            assertTrue(lastUpdatedC <= timeAfterCopy);

            final String phoneAccounts = "SELECT count(*) FROM data"
                    + " WHERE preferred_phone_account_component_name NOT NULL"
                    + " OR preferred_phone_account_id NOT NULL";
            assertEquals(2, queryLong(contactsDb, phoneAccounts));
            assertEquals(0, queryLong(copy, phoneAccounts));
            assertEquals(List.of(), findValue(copy, "phone-account-id"));
            assertEquals(List.of(), findValue(copy, "PhoneAccountService"));
        }
    }

    public void testBlankPhoneticNameDoesNotReplaceVisibleNumber() {
        checkBlankPhoneticName(false);
    }

    public void testAlreadySelectedBlankPhoneticNameIsRetained() {
        checkBlankPhoneticName(true);
    }

    private void checkBlankPhoneticName(boolean blankFirst) {
        long first = RawContactUtil.createRawContact(mResolver, mAccount);
        long other = RawContactUtil.createRawContact(mResolver, mAccountTwo);
        String phone = "+1 650-555-0107";
        long number = ContentUris.parseId(insertPhoneNumber(blankFirst ? other : first, phone));
        var name = new ContentValues();
        name.put(StructuredName.PHONETIC_FAMILY_NAME, "   ");
        DataUtil.insertStructuredName(mResolver, blankFirst ? first : other, name);
        setAggregationException(ContactsContract.AggregationExceptions.TYPE_KEEP_TOGETHER,
                first, other);
        long contact = queryContactId(first);
        assertEquals(contact, queryContactId(other));

        var scopes = ContactScopesStorage.createEmpty();
        scopes.add(TYPE_NUMBER, number);
        var provider = createClientScopedProvider(new TestDataSource(exportContactsDatabase(),
                scopes));
        Uri uri = ContentUris.withAppendedId(Contacts.CONTENT_URI, contact);
        String[] projection = { Contacts.DISPLAY_NAME_PRIMARY };
        try (Cursor original = mResolver.query(uri, projection, null, null, null);
                Cursor scoped = provider.query(uri, projection, null, null, null)) {
            assertTrue(original.moveToFirst());
            assertTrue(scoped.moveToFirst());
            assertEquals(blankFirst ? null : phone, original.getString(0));
            assertEquals(original.getString(0), scoped.getString(0));
        }
    }

    public void testPartialContactKeepsSuperPrimaryPhoneticName() {
        checkSuperPrimaryName(StructuredName.PHONETIC_FAMILY_NAME, "Caro");
    }

    public void testPartialContactKeepsSuperPrimaryNameWithPhoneDisplayValue() {
        // A phonetic given name alone is skipped by RawContactNameQuery. The number is
        // still the display value of the raw contact with the super-primary name.
        checkSuperPrimaryName(StructuredName.PHONETIC_GIVEN_NAME, "+1 650-555-0106");
    }

    private void checkSuperPrimaryName(String field, String expectedDisplayName) {
        long phonetic = RawContactUtil.createRawContact(mResolver, mAccount);
        long number = ContentUris.parseId(insertPhoneNumber(phonetic, "+1 650-555-0106"));
        var name = new ContentValues();
        name.put(field, "Caro");
        name.put(Data.IS_SUPER_PRIMARY, 1);
        DataUtil.insertStructuredName(mResolver, phonetic, name);
        long other = RawContactUtil.createRawContactWithName(mResolver, "Caroline", "Lee",
                mAccountTwo);
        setAggregationException(ContactsContract.AggregationExceptions.TYPE_KEEP_TOGETHER,
                phonetic, other);
        long contact = queryContactId(phonetic);
        assertEquals(contact, queryContactId(other));

        var scopes = ContactScopesStorage.createEmpty();
        scopes.add(TYPE_NUMBER, number);
        String selected = "SELECT name_raw_contact_id FROM contacts WHERE _id = ?";
        String display = "SELECT display_name FROM raw_contacts WHERE _id = ?";
        File file = exportContactsDatabase();
        try (SQLiteDatabase original = openReadOnly(file);
                SQLiteDatabase copy = createCopy(file, scopes)) {
            assertEquals(phonetic, queryLong(original, selected, contact));
            assertEquals(expectedDisplayName, queryString(original, display, phonetic));
            ClientContactsProvider2 provider = load(copy);
            try {
                SQLiteDatabase db = getDatabase(provider);
                assertEquals(phonetic, queryLong(db, selected, contact));
                assertEquals(expectedDisplayName, queryString(db, display, phonetic));
            } finally {
                provider.destroy();
            }
        }
    }

    /**
     * Names of raw contacts that don't have a structured name are derived from their other data
     * rows, and are part of the lookup keys of their contacts. They are cleared in the copy for
     * partially visible contacts, and are derived from the copied data rows when the copy is
     * loaded. Names that are derived from structured names, which are copied, are retained, see
     * testCopiedRowsMatchContactsDatabase().
     */
    public void testNamesFromHiddenDataRows() {
        // phone numbers are preferred to emails as the source of the name
        long partialRawContact = RawContactUtil.createRawContact(mResolver, mAccount);
        insertPhoneNumber(partialRawContact, "+1 650-555-7319");
        long scopedEmail = ContentUris.parseId(
                insertEmail(partialRawContact, "nameless-scoped@example.com"));
        long partialContact = queryContactId(partialRawContact);
        long fullRawContact = RawContactUtil.createRawContact(mResolver, mAccount);
        insertPhoneNumber(fullRawContact, "+1 650-555-0108");
        long fullContact = queryContactId(fullRawContact);
        assertTrue(partialContact != fullContact);
        String partialLookupKey = queryLookupKey(partialContact);
        String fullLookupKey = queryLookupKey(fullContact);

        var ids = new long[TYPE_COUNT][];
        Arrays.fill(ids, new long[0]);
        ids[TYPE_CONTACT] = new long[] { fullContact };
        ids[TYPE_EMAIL] = new long[] { scopedEmail };

        final String name = "SELECT display_name, display_name_alt, display_name_source,"
                + " sort_key, sort_key_alt FROM raw_contacts WHERE _id = ?";
        final String phonebook = "SELECT phonebook_label, phonebook_bucket, phonebook_label_alt,"
                + " phonebook_bucket_alt FROM raw_contacts WHERE _id = ?";
        final Set<List<Object>> noPhonebook = Set.of(Arrays.<Object>asList(null, null, null, null));
        final String lookup = "SELECT lookup FROM contacts WHERE _id = ?";
        final String[] hiddenValues = { "555-7319", "5557319", "9137555" };

        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, new ContactScopesStorage(ids))) {
            final String number = "+1 650-555-7319";
            assertEquals(Set.of(Arrays.<Object>asList(number, number,
                    (long) DisplayNameSources.PHONE, number, number)),
                    queryRows(contactsDb, name, partialRawContact));
            assertNotEquals(noPhonebook, queryRows(contactsDb, phonebook, partialRawContact));
            assertEquals(partialLookupKey, queryString(contactsDb, lookup, partialContact));

            assertEquals(Set.of(Arrays.<Object>asList(null, null,
                    (long) DisplayNameSources.UNDEFINED, null, null)),
                    queryRows(copy, name, partialRawContact));
            assertEquals(noPhonebook, queryRows(copy, phonebook, partialRawContact));
            assertNull(queryString(copy, lookup, partialContact));
            // the contact that is fully visible
            assertEquals(queryRows(contactsDb, name, fullRawContact),
                    queryRows(copy, name, fullRawContact));
            assertEquals(queryRows(contactsDb, phonebook, fullRawContact),
                    queryRows(copy, phonebook, fullRawContact));
            assertEquals(fullLookupKey, queryString(copy, lookup, fullContact));
            for (String value : hiddenValues) {
                assertFalse(value + " isn't in the contacts database",
                        findValue(contactsDb, value).isEmpty());
                assertEquals(value + " is in the copy", List.of(), findValue(copy, value));
            }

            ClientContactsProvider2 provider = load(copy);
            try {
                SQLiteDatabase db = getDatabase(provider);
                final String email = "nameless-scoped@example.com";
                assertEquals(Set.of(Arrays.<Object>asList(email, email,
                        (long) DisplayNameSources.EMAIL, email, email)),
                        queryRows(db, name, partialRawContact));
                assertNotEquals(noPhonebook, queryRows(db, phonebook, partialRawContact));
                assertEquals(partialRawContact, queryLong(db,
                        "SELECT name_raw_contact_id FROM contacts WHERE _id = ?", partialContact));
                var expectedLookupKey = new StringBuilder();
                ContactLookupKey.appendToLookupKey(expectedLookupKey, mAccount.type, mAccount.name,
                        partialRawContact, null, email);
                String loadedLookupKey = queryString(db, lookup, partialContact);
                assertEquals(Uri.encode(expectedLookupKey.toString()), loadedLookupKey);
                assertNotEquals(partialLookupKey, loadedLookupKey);
                assertEquals(queryRows(copy, name, fullRawContact),
                        queryRows(db, name, fullRawContact));
                assertEquals(fullLookupKey, queryString(db, lookup, fullContact));
                for (String value : hiddenValues) {
                    assertEquals(value + " is in the loaded copy", List.of(),
                            findValue(db, value));
                }

                try (Cursor c = provider.query(Contacts.CONTENT_URI,
                        new String[] { Contacts._ID, Contacts.DISPLAY_NAME_PRIMARY,
                                Contacts.LOOKUP_KEY },
                        Contacts._ID + " = " + partialContact, null, null, false)) {
                    assertTrue(c.moveToFirst());
                    assertEquals(email, c.getString(1));
                    assertEquals(loadedLookupKey, c.getString(2));
                }
                assertEquals(Set.of(partialContact), queryIds(provider, Uri.withAppendedPath(
                        Contacts.CONTENT_LOOKUP_URI, loadedLookupKey), null));
                // the lookup key that other apps have
                assertEquals(Set.of(partialContact), queryIds(provider, Uri.withAppendedPath(
                        Contacts.CONTENT_LOOKUP_URI, partialLookupKey), null));
            } finally {
                provider.destroy();
            }
        }
    }

    /**
     * The version of a raw contact is updated by changes of its data rows, which includes the
     * ones that aren't copied. The version in the copy is a checksum of the copied data rows. The
     * dirty flag and the backup ID aren't copied.
     */
    public void testRawContactVersions() {
        TestContacts t = insertTestContacts();
        getContactsProvider().getDatabaseHelper().getWritableDatabase()
                .execSQL("UPDATE raw_contacts SET backup_id = 'backup-id-' || _id");
        final long[] rawContacts = { t.rawContactA, t.rawContactC, t.rawContactD };

        final String version = "SELECT version FROM raw_contacts WHERE _id = ?";
        final String syncState = "SELECT dirty, backup_id FROM raw_contacts WHERE _id = ?";
        File contactsDbFile = exportContactsDatabase();
        final var versions = new HashMap<Long, Long>();
        final var copiedVersions = new HashMap<Long, Long>();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            for (long rawContact : rawContacts) {
                versions.put(rawContact, queryLong(contactsDb, version, rawContact));
                copiedVersions.put(rawContact, queryLong(copy, version, rawContact));
                // the test contacts aren't inserted by a sync adapter
                assertEquals(Set.of(Arrays.<Object>asList(1L, "backup-id-" + rawContact)),
                        queryRows(contactsDb, syncState, rawContact));
                assertEquals(Set.of(Arrays.<Object>asList(0L, null)),
                        queryRows(copy, syncState, rawContact));
            }
            assertEquals(List.of(), findValue(copy, "backup-id-"));
        }

        // data rows that aren't copied: a group membership of a fully visible contact, and an
        // email of a partially visible contact
        insertGroupMembership(t.rawContactA, t.scopedGroup);
        var email = new ContentValues();
        email.put(Email.DATA, "secret-c2@example.com");
        assertEquals(1, mResolver.update(
                ContentUris.withAppendedId(Data.CONTENT_URI, t.hiddenEmailC), email, null, null));
        // a data row that is copied
        email.put(Email.DATA, "dave-scoped2@example.com");
        assertEquals(1, mResolver.update(
                ContentUris.withAppendedId(Data.CONTENT_URI, t.scopedEmailD), email, null, null));
        assertTrue(contactsDbFile.delete());
        contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            for (long rawContact : rawContacts) {
                assertTrue(queryLong(contactsDb, version, rawContact) > versions.get(rawContact));
            }
            assertEquals((long) copiedVersions.get(t.rawContactA),
                    queryLong(copy, version, t.rawContactA));
            assertEquals((long) copiedVersions.get(t.rawContactC),
                    queryLong(copy, version, t.rawContactC));
            assertNotEquals((long) copiedVersions.get(t.rawContactD),
                    queryLong(copy, version, t.rawContactD));
        }

        // data rows that are copied are inserted, then deleted
        Uri phone = insertPhoneNumber(t.rawContactA, "+1 650-555-0109");
        Uri name = DataUtil.insertStructuredName(mResolver, t.rawContactC, "Caroline", "Number");
        assertTrue(contactsDbFile.delete());
        contactsDbFile = exportContactsDatabase();
        final long versionWithPhoneA, versionWithNameC;
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            versionWithPhoneA = queryLong(copy, version, t.rawContactA);
            versionWithNameC = queryLong(copy, version, t.rawContactC);
            assertNotEquals((long) copiedVersions.get(t.rawContactA), versionWithPhoneA);
            assertNotEquals((long) copiedVersions.get(t.rawContactC), versionWithNameC);
        }
        assertEquals(1, mResolver.delete(phone, null, null));
        assertEquals(1, mResolver.delete(name, null, null));
        assertTrue(contactsDbFile.delete());
        contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            assertNotEquals(versionWithPhoneA, queryLong(copy, version, t.rawContactA));
            assertNotEquals(versionWithNameC, queryLong(copy, version, t.rawContactC));
        }

        // a data row that was updated once is replaced with a new data row, which has the next
        // ID and no updates
        phone = insertPhoneNumber(t.rawContactA, "+1 650-555-0110");
        var number = new ContentValues();
        number.put(Phone.NUMBER, "+1 650-555-0111");
        assertEquals(1, mResolver.update(phone, number, null, null));
        assertTrue(contactsDbFile.delete());
        contactsDbFile = exportContactsDatabase();
        final long versionWithUpdatedPhoneA;
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            versionWithUpdatedPhoneA = queryLong(copy, version, t.rawContactA);
        }
        assertEquals(1, mResolver.delete(phone, null, null));
        assertEquals(ContentUris.parseId(phone) + 1,
                ContentUris.parseId(insertPhoneNumber(t.rawContactA, "+1 650-555-0112")));
        assertTrue(contactsDbFile.delete());
        contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            assertNotEquals(versionWithUpdatedPhoneA, queryLong(copy, version, t.rawContactA));
        }

        // A data row is replaced with a data row that has its ID and version. Its only value
        // that differs is as long as the value that it replaces, and differs at its end.
        final String longNote = "n".repeat(3000);
        final long note = ContentUris.parseId(insertNote(t.rawContactA, longNote + "1"));
        assertTrue(contactsDbFile.delete());
        contactsDbFile = exportContactsDatabase();
        final String noteRow = "SELECT data_version, data1 FROM data WHERE _id = ?";
        final long versionWithNoteA;
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            versionWithNoteA = queryLong(copy, version, t.rawContactA);
            assertEquals(Set.of(List.<Object>of(0L, longNote + "1")),
                    queryRows(copy, noteRow, note));
        }
        assertEquals(1, mResolver.delete(
                ContentUris.withAppendedId(Data.CONTENT_URI, note), null, null));
        var restoredNote = new ContentValues();
        restoredNote.put(Data._ID, note);
        restoredNote.put(Data.RAW_CONTACT_ID, t.rawContactA);
        restoredNote.put(Data.MIMETYPE, Note.CONTENT_ITEM_TYPE);
        restoredNote.put(Note.NOTE, longNote + "2");
        assertEquals(note, ContentUris.parseId(mResolver.insert(Data.CONTENT_URI, restoredNote)));
        assertTrue(contactsDbFile.delete());
        contactsDbFile = exportContactsDatabase();
        final long versionWithRestoredNoteA;
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            versionWithRestoredNoteA = queryLong(copy, version, t.rawContactA);
            assertEquals(Set.of(List.<Object>of(0L, longNote + "2")),
                    queryRows(copy, noteRow, note));
            assertNotEquals(versionWithNoteA, versionWithRestoredNoteA);
        }
        // the same data has the same version in another copy
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            assertEquals(versionWithRestoredNoteA, queryLong(copy, version, t.rawContactA));
            assertTrue(versionWithRestoredNoteA > 1);
            assertTrue(versionWithRestoredNoteA <= Integer.MAX_VALUE);
        }
    }

    /**
     * Source IDs of raw contacts are copied for fully visible contacts only. Lookup keys of
     * partially visible contacts, which contain them, are cleared in the copy, and are derived
     * from the IDs and names of the raw contacts when the copy is loaded.
     */
    public void testSourceIdsOfPartiallyVisibleContacts() {
        TestContacts t = insertTestContacts();
        for (long rawContact : new long[] { t.rawContactA, t.rawContactC, t.rawContactE }) {
            var sourceId = new ContentValues();
            sourceId.put(RawContacts.SOURCE_ID, "source-id-" + rawContact);
            RawContactUtil.update(mResolver, rawContact, sourceId);
        }
        final String lookupKeyA = queryLookupKey(t.contactA);
        final String lookupKeyC = queryLookupKey(t.contactC);
        final String lookupKeyD = queryLookupKey(t.contactD);
        assertTrue(lookupKeyA.contains("source-id-" + t.rawContactA));
        assertTrue(lookupKeyC.contains("source-id-" + t.rawContactC));

        final String sourceId = "SELECT sourceid FROM raw_contacts WHERE _id = ?";
        final String lookup = "SELECT lookup FROM contacts WHERE _id = ?";
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            assertEquals("source-id-" + t.rawContactA, queryString(copy, sourceId, t.rawContactA));
            assertEquals(lookupKeyA, queryString(copy, lookup, t.contactA));
            assertNull(queryString(copy, sourceId, t.rawContactC));
            assertNull(queryString(copy, lookup, t.contactC));
            // a partially visible contact that doesn't have a source ID: its lookup key is
            // derived again too, and is the same
            assertNull(queryString(copy, lookup, t.contactD));
            assertEquals(Set.of("contacts.lookup", "raw_contacts.sourceid"),
                    Set.copyOf(findValue(copy, "source-id-")));
            assertEquals(List.of(), findValue(copy, "source-id-" + t.rawContactC));

            ClientContactsProvider2 provider = load(copy);
            try {
                SQLiteDatabase db = getDatabase(provider);
                var expectedLookupKey = new StringBuilder();
                ContactLookupKey.appendToLookupKey(expectedLookupKey, mAccount.type, mAccount.name,
                        t.rawContactC, null, "Carol Number");
                final String loadedLookupKeyC = queryString(db, lookup, t.contactC);
                assertEquals(Uri.encode(expectedLookupKey.toString()), loadedLookupKeyC);
                assertEquals(lookupKeyA, queryString(db, lookup, t.contactA));
                assertEquals(lookupKeyD, queryString(db, lookup, t.contactD));
                assertEquals(List.of(), findValue(db, "source-id-" + t.rawContactC));

                assertEquals(Set.of(t.rawContactA), queryIds(provider, RawContacts.CONTENT_URI,
                        RawContacts.SOURCE_ID + " NOT NULL"));
                try (Cursor c = provider.query(Contacts.CONTENT_URI,
                        new String[] { Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY },
                        Contacts._ID + " = " + t.contactC, null, null, false)) {
                    assertTrue(c.moveToFirst());
                    assertEquals(loadedLookupKeyC, c.getString(0));
                    assertEquals("Carol Number", c.getString(1));
                }
                assertEquals(Set.of(t.contactC), queryIds(provider, Uri.withAppendedPath(
                        Contacts.CONTENT_LOOKUP_URI, loadedLookupKeyC), null));
                // with a contact ID that doesn't match
                assertEquals(Set.of(t.contactC), queryIds(provider,
                        Contacts.getLookupUri(t.contactA, loadedLookupKeyC), null));
                assertEquals(Set.of(t.contactA), queryIds(provider, Uri.withAppendedPath(
                        Contacts.CONTENT_LOOKUP_URI, lookupKeyA), null));
                // the lookup key that other apps have can't be resolved without the source ID
                assertEquals(Set.of(), queryIds(provider, Uri.withAppendedPath(
                        Contacts.CONTENT_LOOKUP_URI, lookupKeyC), null));
                assertEquals(Set.of(), queryIds(provider,
                        Contacts.getLookupUri(t.contactC, lookupKeyC), null));

                // other apps resolve the lookup key of the copy, by the ID of the raw contact
                try (Cursor c = mResolver.query(
                        Contacts.getLookupUri(t.contactE, loadedLookupKeyC),
                        new String[] { Contacts._ID }, null, null, null)) {
                    assertEquals(1, c.getCount());
                    assertTrue(c.moveToFirst());
                    assertEquals(t.contactC, c.getLong(0));
                }
            } finally {
                provider.destroy();
            }
        }
    }

    /**
     * Columns that queries of the copy don't depend on are cleared, see
     * ScopedContactsDatabase.COPIED_TABLES: the test contacts have values of them that differ
     * from the values in the copy.
     */
    public void testUnusedColumnsAreCleared() {
        TestContacts t = insertTestContacts();
        getContactsProvider().getDatabaseHelper().getWritableDatabase()
                .execSQL("UPDATE raw_contacts SET metadata_dirty = 1, name_verified = 1");

        final String rawContactColumns = "SELECT metadata_dirty, name_verified,"
                + " aggregation_needed FROM raw_contacts WHERE _id = ?";
        final String hashId = "SELECT hash_id FROM data WHERE _id = ?";
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            for (long rawContact : new long[] { t.rawContactA, t.rawContactB, t.rawContactC,
                    t.rawContactD }) {
                assertEquals(Set.of(List.<Object>of(1L, 1L, 0L)),
                        queryRows(contactsDb, rawContactColumns, rawContact));
                // the default values of the columns
                assertEquals(Set.of(List.<Object>of(0L, 0L, 1L)),
                        queryRows(copy, rawContactColumns, rawContact));
            }
            for (long dataId : new long[] { t.phoneA, t.emailA, t.scopedPhoneC,
                    t.scopedEmailD }) {
                assertNotNull(queryString(contactsDb, hashId, dataId));
                assertNull(queryString(copy, hashId, dataId));
            }
            assertEquals(0, queryLong(copy, "SELECT count(*) FROM data WHERE hash_id NOT NULL"));
            assertTrue(queryLong(copy, "SELECT count(*) FROM data") > 4);
        }
    }

    /**
     * Columns of phone number, email and structured name data rows that these types don't define
     * are cleared in the copy for partially visible contacts.
     */
    public void testUndefinedDataColumnsOfPartiallyVisibleContacts() {
        TestContacts t = insertTestContacts();
        final var columns = new ArrayList<String>();
        for (int i = 1; i <= 15; ++i) {
            columns.add("data" + i);
        }
        // each column of these data rows has a value
        final SQLiteDatabase db = getContactsProvider().getDatabaseHelper().getWritableDatabase();
        for (String column : columns) {
            db.execSQL("UPDATE data SET " + column + " = '" + column + "-of-row-' || _id"
                    + " WHERE " + column + " IS NULL AND mimetype_id IN (SELECT _id"
                    + " FROM mimetypes WHERE mimetype IN (?, ?, ?))",
                    new Object[] { Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE,
                            StructuredName.CONTENT_ITEM_TYPE });
        }

        final String row = "SELECT " + String.join(", ", columns) + " FROM data WHERE _id = ?";
        final String nameRow = "SELECT _id FROM data WHERE raw_contact_id = ? AND mimetype_id ="
                + " (SELECT _id FROM mimetypes WHERE mimetype = ?)";
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            // IDs of data rows and the number of columns that their types define
            final var rows = new HashMap<Long, Integer>();
            rows.put(t.scopedPhoneC, 4);
            rows.put(t.scopedEmailD, 4);
            for (long rawContact : new long[] { t.rawContactC, t.rawContactD }) {
                rows.put(queryLong(contactsDb, nameRow, rawContact,
                        StructuredName.CONTENT_ITEM_TYPE), 11);
            }
            // rows of fully visible contacts
            rows.put(t.phoneA, 15);
            rows.put(t.emailA, 15);
            rows.put(queryLong(contactsDb, nameRow, t.rawContactA,
                    StructuredName.CONTENT_ITEM_TYPE), 15);
            assertEquals(7, rows.size());

            for (Map.Entry<Long, Integer> entry : rows.entrySet()) {
                final long dataId = entry.getKey();
                final List<Object> values = queryRows(contactsDb, row, dataId).iterator().next();
                assertFalse(values.toString(), values.contains(null));
                final var expectedValues = new ArrayList<Object>(values);
                for (int i = entry.getValue(); i < columns.size(); ++i) {
                    expectedValues.set(i, null);
                    assertEquals(List.of(),
                            findValue(copy, columns.get(i) + "-of-row-" + dataId));
                }
                assertEquals(Set.of(expectedValues), queryRows(copy, row, dataId));
            }
        }
    }

    /**
     * The presence of a copied data row is copied. Its IM handle is set by the app that inserts
     * the presence and can differ from the data of the row: it's copied for fully visible
     * contacts only.
     */
    public void testPresenceOfPartiallyVisibleContacts() {
        TestContacts t = insertTestContacts();
        for (long dataId : new long[] { t.phoneA, t.scopedPhoneC, t.scopedEmailD }) {
            var presence = new ContentValues();
            presence.put(StatusUpdates.DATA_ID, dataId);
            presence.put(StatusUpdates.PROTOCOL, Im.PROTOCOL_JABBER);
            presence.put(StatusUpdates.IM_HANDLE, "im-handle-" + dataId + "@example.com");
            presence.put(StatusUpdates.PRESENCE, StatusUpdates.AWAY);
            assertNotNull(mResolver.insert(StatusUpdates.CONTENT_URI, presence));
        }

        final String handle = "SELECT im_handle FROM presence WHERE presence_data_id = ?";
        final String mode = "SELECT mode FROM presence WHERE presence_data_id = ?";
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase db = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            for (long dataId : new long[] { t.phoneA, t.scopedPhoneC, t.scopedEmailD }) {
                assertEquals("im-handle-" + dataId + "@example.com",
                        queryString(db, handle, dataId));
                assertEquals(StatusUpdates.AWAY, queryLong(copy, mode, dataId));
            }
            assertEquals("im-handle-" + t.phoneA + "@example.com",
                    queryString(copy, handle, t.phoneA));
            assertNull(queryString(copy, handle, t.scopedPhoneC));
            assertNull(queryString(copy, handle, t.scopedEmailD));
            assertEquals(Set.of("presence.im_handle"),
                    Set.copyOf(findValue(copy, "im-handle-")));
        }
    }

    /**
     * The scopes UI shows the data row of a number or email scope only if it has the type of the
     * scope, as it's selected for the copy, see testScopesSelectDataRowsOfTheirType().
     */
    public void testScopesUiChecksTypesOfDataRows() {
        TestContacts t = insertTestContacts();
        var scopedProvider = new ScopedContactsProvider() {
            @Override
            public boolean onCreate() {
                // its content observer would stay registered after the test
                return true;
            }
        };
        var info = new ProviderInfo();
        info.authority = ContactScopesApi.SCOPED_CONTACTS_PROVIDER_AUTHORITY;
        // it queries the ContactsProvider2 of the test contacts
        scopedProvider.attachInfo(new ContextWrapper(mContext) {
            @Override
            public ContentResolver getContentResolver() {
                return mResolver;
            }
        }, info);

        var phone = ContactScopesUiHelper.CommonDataColumns.get(scopedProvider, t.scopedPhoneC,
                Phone.CONTENT_ITEM_TYPE);
        assertEquals(t.rawContactC, phone.rawContactId);
        assertEquals("+1 650-555-0103", phone.data1);
        assertNull(ContactScopesUiHelper.CommonDataColumns.get(scopedProvider, t.scopedPhoneC,
                Email.CONTENT_ITEM_TYPE));
        var email = ContactScopesUiHelper.CommonDataColumns.get(scopedProvider, t.scopedEmailD,
                Email.CONTENT_ITEM_TYPE);
        assertEquals(t.rawContactD, email.rawContactId);
        assertEquals("dave-scoped@example.com", email.data1);
        assertNull(ContactScopesUiHelper.CommonDataColumns.get(scopedProvider, t.scopedEmailD,
                Phone.CONTENT_ITEM_TYPE));
        final long note = ContentUris.parseId(insertNote(t.rawContactE, "Secret note of E"));
        for (String type : new String[] { Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE }) {
            assertNull(ContactScopesUiHelper.CommonDataColumns.get(scopedProvider, note, type));
        }
    }

    /**
     * The scope of a deleted group doesn't select contacts. Memberships of a group are deleted
     * with it, but the group of a membership that is inserted isn't checked.
     */
    public void testScopeOfDeletedGroup() {
        TestContacts t = insertTestContacts();
        final Uri group = ContentUris.withAppendedId(Groups.CONTENT_URI, t.scopedGroup);
        // marked as deleted, until the deletion is synced
        assertEquals(1, mResolver.delete(group, null, null));
        insertGroupMembership(t.rawContactE, t.scopedGroup);
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            assertEquals(1, queryLong(contactsDb, "SELECT deleted FROM groups WHERE _id = ?",
                    t.scopedGroup));
            assertEquals(Set.of(t.contactA, t.contactC, t.contactD),
                    queryIds(copy, "SELECT _id FROM contacts"));
        }

        assertEquals(1, mResolver.delete(group.buildUpon()
                .appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true").build(),
                null, null));
        insertGroupMembership(t.rawContactE, t.scopedGroup);
        assertTrue(contactsDbFile.delete());
        contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            assertEquals(0, queryLong(contactsDb, "SELECT count(*) FROM groups WHERE _id = ?",
                    t.scopedGroup));
            assertEquals(1, queryLong(contactsDb, "SELECT count(*) FROM data WHERE data1 = ?"
                    + " AND mimetype_id IN (SELECT _id FROM mimetypes WHERE mimetype = '"
                    + GroupMembership.CONTENT_ITEM_TYPE + "')", t.scopedGroup));
            assertEquals(Set.of(t.contactA, t.contactC, t.contactD),
                    queryIds(copy, "SELECT _id FROM contacts"));
        }
    }

    /**
     * A number scope selects a phone number and an email scope selects an email address: a data
     * row of another type that has the ID of a scope isn't visible. An app that inserts a data
     * row is able to choose its ID.
     */
    public void testScopesSelectDataRowsOfTheirType() {
        TestContacts t = insertTestContacts();
        final long noteE = ContentUris.parseId(insertNote(t.rawContactE, "Secret note of E"));
        final long phoneE =
                ContentUris.parseId(insertPhoneNumber(t.rawContactE, "+1 650-555-7315"));
        // a row of another type takes the ID of the scoped phone number of C
        assertEquals(1, mResolver.delete(
                ContentUris.withAppendedId(Data.CONTENT_URI, t.scopedPhoneC), null, null));
        var note = new ContentValues();
        note.put(Data._ID, t.scopedPhoneC);
        note.put(Data.RAW_CONTACT_ID, t.rawContactC);
        note.put(Data.MIMETYPE, Note.CONTENT_ITEM_TYPE);
        note.put(Note.NOTE, "Secret note of C");
        assertEquals(t.scopedPhoneC, ContentUris.parseId(mResolver.insert(Data.CONTENT_URI, note)));

        var ids = new long[TYPE_COUNT][];
        ids[TYPE_GROUP] = new long[0];
        ids[TYPE_CONTACT] = new long[0];
        ids[TYPE_NUMBER] = new long[] { t.scopedPhoneC, noteE, t.scopedEmailD };
        ids[TYPE_EMAIL] = new long[] { noteE, phoneE };
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, new ContactScopesStorage(ids))) {
            assertEquals(Set.of(), queryIds(copy, "SELECT _id FROM contacts"));
            assertEquals(Set.of(), queryIds(copy, "SELECT _id FROM raw_contacts"));
            assertEquals(Set.of(), queryIds(copy, "SELECT _id FROM data"));
        }

        ids[TYPE_NUMBER] = new long[] { phoneE, noteE };
        ids[TYPE_EMAIL] = new long[] { t.scopedEmailD, t.scopedPhoneC };
        assertTrue(contactsDbFile.delete());
        contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, new ContactScopesStorage(ids))) {
            assertEquals(Set.of(t.contactD, t.contactE),
                    queryIds(copy, "SELECT _id FROM contacts"));
            assertEquals(Set.of(phoneE, t.scopedEmailD), queryIds(copy, "SELECT _id FROM data"
                    + " WHERE mimetype_id NOT IN (SELECT _id FROM mimetypes WHERE mimetype = '"
                    + StructuredName.CONTENT_ITEM_TYPE + "')"));
            assertEquals(List.of(), findValue(copy, "Secret note"));
        }
    }

    /**
     * The lookup key of a partially visible contact is cleared in the copy even if its raw
     * contacts have no source IDs: it contains a source ID that was cleared by an update that
     * ContactsProvider2 didn't update the lookup key for.
     */
    public void testStaleLookupKeyOfPartiallyVisibleContact() {
        TestContacts t = insertTestContacts();
        var sourceId = new ContentValues();
        sourceId.put(RawContacts.SOURCE_ID, "source-id-d");
        RawContactUtil.update(mResolver, t.rawContactD, sourceId);
        getContactsProvider().getDatabaseHelper().getWritableDatabase().execSQL(
                "UPDATE raw_contacts SET sourceid = NULL WHERE _id = " + t.rawContactD);
        assertTrue(queryLookupKey(t.contactD).contains("source-id-d"));

        final String lookup = "SELECT lookup FROM contacts WHERE _id = ?";
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            assertNull(queryString(copy, lookup, t.contactD));
            assertEquals(List.of(), findValue(copy, "source-id-d"));

            ClientContactsProvider2 provider = load(copy);
            try {
                var expectedLookupKey = new StringBuilder();
                ContactLookupKey.appendToLookupKey(expectedLookupKey, mAccount.type, mAccount.name,
                        t.rawContactD, null, "Dave Email");
                assertEquals(Uri.encode(expectedLookupKey.toString()),
                        queryString(getDatabase(provider), lookup, t.contactD));
            } finally {
                provider.destroy();
            }
        }
    }

    /**
     * Search index rows of fully visible contacts are copied, see
     * testCopiedRowsMatchContactsDatabase(). Rows of partially visible contacts aren't copied:
     * they are derived from data rows that aren't copied.
     */
    public void testSearchIndex() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            assertEquals(Set.of(t.contactA, t.contactB),
                    queryIds(copy, "SELECT rowid FROM search_index"));
        }
    }

    public void testCopyIsReadOnly() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            try {
                copy.execSQL("DELETE FROM contacts");
                fail("the copy is writable");
            } catch (SQLiteException expected) {
            }
            assertEquals(4, DatabaseUtils.queryNumEntries(copy, "contacts"));

            try (Cursor c = copy.rawQuery("PRAGMA database_list", null)) {
                while (c.moveToNext()) {
                    String name = c.getString(c.getColumnIndexOrThrow("name"));
                    assertTrue("attached database " + name,
                            name.equals("main") || name.equals("temp"));
                }
            }
            assertEquals(0, queryLong(copy, "SELECT count(*) FROM temp.sqlite_master"));
            assertEquals(0, queryLong(copy,
                    "SELECT count(*) FROM sqlite_master WHERE type = 'trigger'"));
        }
    }

    /**
     * The database of ClientContactsProvider2 is the same as the copy that it was loaded from,
     * except for search index rows of partially visible contacts, see
     * testLoadedCopySearchIndex(), and for their lookup keys.
     */
    public void testLoadedCopyMatchesCopy() {
        TestContacts t = insertTestContacts();
        // Lookup keys of partially visible contacts are cleared in the copy and derived from
        // its rows. Raw contacts of contacts C and D have the names and source IDs that they
        // have in the contacts database: the lookup keys are the same.
        final var lookupKeys = new HashMap<Long, String>();
        for (long contactId : new long[] { t.contactC, t.contactD }) {
            lookupKeys.put(contactId, queryLookupKey(contactId));
        }
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            ClientContactsProvider2 provider = load(copy);
            try {
                SQLiteDatabase db = getDatabase(provider);
                assertEquals(getSchema(copy), getSchema(db));
                for (String table : getTables(copy)) {
                    Set<List<Object>> copiedRows = readAllRows(copy, table);
                    Set<List<Object>> rows = readAllRows(db, table);
                    if (table.equals("mimetypes")) {
                        // common MIME types that the copy doesn't contain are inserted, see
                        // ClientContactsProvider2.ClientDatabaseHelper.reloadCommonMimeTypeIds()
                        rows.removeIf(row -> !copiedRows.contains(row)
                                && Arrays.asList(ContactsDatabaseHelper.COMMON_MIME_TYPES)
                                        .contains(row.get(1)));
                    } else if (table.equals("contacts")) {
                        final int lookupColumn = getColumns(copy, table).indexOf("lookup");
                        for (List<Object> row : List.copyOf(copiedRows)) {
                            final String lookupKey = lookupKeys.get((Long) row.get(0));
                            if (lookupKey != null) {
                                assertTrue(copiedRows.remove(row));
                                assertNull(row.set(lookupColumn, lookupKey));
                                copiedRows.add(row);
                            }
                        }
                    }
                    assertEquals("rows of " + table, copiedRows, rows);
                }
                final String searchIndexRows = "SELECT rowid, contact_id, content, name, tokens"
                        + " FROM search_index WHERE rowid IN (?, ?)";
                assertEquals(queryRows(copy, searchIndexRows, t.contactA, t.contactB),
                        queryRows(db, searchIndexRows, t.contactA, t.contactB));
            } finally {
                provider.destroy();
            }
        }
    }

    public void testLoadedCopyIsReadOnly() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            ClientContactsProvider2 provider = load(copy);
            try {
                SQLiteDatabase db = getDatabase(provider);
                try {
                    db.execSQL("DELETE FROM contacts");
                    fail("the loaded copy is writable");
                } catch (SQLiteException expected) {
                }
                assertEquals(4, DatabaseUtils.queryNumEntries(db, "contacts"));
            } finally {
                provider.destroy();
            }
        }
    }

    /**
     * ContactsDatabaseHelper inserts MIME types that the contacts database doesn't contain when
     * their IDs are looked up, which the database of ClientContactsProvider2 doesn't allow after
     * it's loaded.
     */
    public void testLoadedCopyMimeTypeIds() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            ClientContactsProvider2 provider = load(copy);
            try {
                SQLiteDatabase db = getDatabase(provider);
                ContactsDatabaseHelper dbHelper = provider.getDatabaseHelper();
                Set<List<Object>> mimeTypes = readAllRows(db, "mimetypes");
                assertEquals(-1,
                        dbHelper.getMimeTypeId("vnd.android.cursor.item/vnd.example.unknown"));
                // the MIME type of the custom data row of contact E, which isn't copied
                assertEquals(-1,
                        dbHelper.getMimeTypeId("vnd.android.cursor.item/vnd.example.secret"));
                for (String mimeType : new String[] { Phone.CONTENT_ITEM_TYPE,
                        StructuredName.CONTENT_ITEM_TYPE, Photo.CONTENT_ITEM_TYPE }) {
                    assertEquals(queryLong(db, "SELECT _id FROM mimetypes WHERE mimetype = ?",
                            mimeType), dbHelper.getMimeTypeId(mimeType));
                }
                assertEquals(mimeTypes, readAllRows(db, "mimetypes"));
            } finally {
                provider.destroy();
            }
        }
    }

    public void testHiddenDataIsAbsentFromLoadedCopy() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            ClientContactsProvider2 provider = load(copy);
            try {
                SQLiteDatabase db = getDatabase(provider);
                for (String value : HIDDEN_VALUES) {
                    assertEquals(value + " is in the loaded copy", List.of(),
                            findValue(db, value));
                }
            } finally {
                provider.destroy();
            }
        }
    }

    /**
     * Search index rows of partially visible contacts are rebuilt from the copied data rows when
     * the copy is loaded.
     */
    public void testLoadedCopySearchIndex() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase contactsDb = openReadOnly(contactsDbFile);
                SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            ClientContactsProvider2 provider = load(copy);
            try {
                SQLiteDatabase db = getDatabase(provider);
                assertEquals(Set.of(t.contactA, t.contactB, t.contactC, t.contactD),
                        queryIds(db, "SELECT rowid FROM search_index"));
                for (long contactId : new long[] { t.contactC, t.contactD }) {
                    assertEquals(contactId, queryLong(db,
                            "SELECT contact_id FROM search_index WHERE rowid = ?", contactId));
                    // contacts C and D don't have other name data
                    assertEquals(
                            queryString(contactsDb,
                                    "SELECT name FROM search_index WHERE rowid = ?", contactId),
                            queryString(db,
                                    "SELECT name FROM search_index WHERE rowid = ?", contactId));
                }
                String tokensC = queryString(db,
                        "SELECT tokens FROM search_index WHERE rowid = ?", t.contactC);
                assertTrue(tokensC, tokensC.contains("6505550103"));
                String contentD = queryString(db,
                        "SELECT content FROM search_index WHERE rowid = ?", t.contactD);
                assertTrue(contentD, contentD.contains("dave-scoped@example.com"));
            } finally {
                provider.destroy();
            }
        }
    }

    /** Rows are closed when they are written to a Parcel, which can be done only once. */
    public void testRowsAreWrittenOnce() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            ScopedContactsDatabase.Rows rows = ScopedContactsDatabase.Rows.read(copy);
            Parcel parcel = Parcel.obtain();
            try {
                rows.writeToParcel(parcel, 0);
                try {
                    rows.writeToParcel(parcel, 0);
                    fail("rows were written twice");
                } catch (IllegalStateException expected) {
                }
            } finally {
                parcel.recycle();
            }
        }
    }

    /**
     * Queries of ClientContactsProvider2 are handled in the same way as regular queries, against
     * the loaded copy.
     */
    public void testClientProviderQueries() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            ClientContactsProvider2 provider = load(copy);
            try {
                assertEquals(Set.of(t.contactA, t.contactB, t.contactC, t.contactD),
                        queryIds(provider, Contacts.CONTENT_URI, null));
                assertEquals(Set.of(t.rawContactA, t.rawContactB, t.rawContactC, t.rawContactD),
                        queryIds(provider, RawContacts.CONTENT_URI, null));
                assertEquals(Set.of(t.phoneA, t.scopedPhoneC),
                        queryIds(provider, Phone.CONTENT_URI, null));
                assertEquals(Set.of(t.scopedPhoneC), queryIds(provider, Phone.CONTENT_URI,
                        Phone.CONTACT_ID + " = ?", String.valueOf(t.contactC)));

                // search uses the search index, which is rebuilt for partially visible contacts
                assertEquals(Set.of(t.contactC), queryIds(provider,
                        Uri.withAppendedPath(Contacts.CONTENT_FILTER_URI, "Carol"), null));
                assertEquals(Set.of(t.contactD), queryIds(provider,
                        Uri.withAppendedPath(Contacts.CONTENT_FILTER_URI, "Dave"), null));
                assertEquals(Set.of(), queryIds(provider,
                        Uri.withAppendedPath(Contacts.CONTENT_FILTER_URI, "Erin"), null));
                assertEquals(Set.of(), queryIds(provider,
                        Uri.withAppendedPath(Contacts.CONTENT_FILTER_URI, "secret"), null));
                assertEquals(Set.of(t.scopedEmailD), queryIds(provider,
                        Uri.withAppendedPath(Email.CONTENT_FILTER_URI, "dave"), null));

                Uri indexUri = Contacts.CONTENT_URI.buildUpon()
                        .appendQueryParameter(Contacts.EXTRA_ADDRESS_BOOK_INDEX, "true").build();
                try (Cursor c = provider.query(indexUri, new String[] { Contacts._ID }, null,
                        null, Contacts.SORT_KEY_PRIMARY, false)) {
                    assertEquals(ContactsContract.AUTHORITY_URI, c.getNotificationUri());
                    Bundle extras = c.getExtras();
                    String[] titles = extras.getStringArray(
                            Contacts.EXTRA_ADDRESS_BOOK_INDEX_TITLES);
                    int[] counts = extras.getIntArray(Contacts.EXTRA_ADDRESS_BOOK_INDEX_COUNTS);
                    assertNotNull(titles);
                    assertNotNull(counts);
                    assertEquals(titles.length, counts.length);
                    assertEquals(4, Arrays.stream(counts).sum());
                }

                // see ContactsProvider2.isDataProjectionRestricted()
                try (Cursor c = provider.query(Data.CONTENT_URI, null, null, null, null, true)) {
                    assertEquals(-1, c.getColumnIndex(RawContacts.ACCOUNT_NAME));
                }
                try (Cursor c = provider.query(Data.CONTENT_URI, null, null, null, null, false)) {
                    assertTrue(c.getColumnIndex(RawContacts.ACCOUNT_NAME) >= 0);
                }

                try {
                    provider.query(Contacts.CONTENT_URI, new String[] { Contacts._ID },
                            "no_such_column = 1", null, null, false).close();
                    fail("invalid selection was accepted");
                } catch (SQLiteException expected) {
                }
            } finally {
                provider.destroy();
            }
        }
    }

    /**
     * ContactsProvider2.query() logs the current user when verbose logging is enabled. System
     * services aren't available to ClientContactsProvider2.
     */
    public void testClientProviderCurrentUser() {
        assertEquals(UserHandle.myUserId(),
                UserUtils.getCurrentUserHandle(new ClientProviderContext(mContext)));
    }

    /**
     * ContactsProvider2 keeps state for each thread that uses it, which references the instance.
     * Instances of ClientContactsProvider2 are replaced when their data is reloaded: the state
     * would keep them reachable from the threads that used them.
     */
    public void testClientProviderClearsThreadState() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            ClientContactsProvider2 provider = load(copy);
            try {
                assertNull(provider.getThreadActiveDatabaseHelperForTest());
                assertEquals(Set.of(t.contactA, t.contactB, t.contactC, t.contactD),
                        queryIds(provider, Contacts.CONTENT_URI, null));
                assertNull(provider.getThreadActiveDatabaseHelperForTest());
            } finally {
                provider.destroy();
            }
        }
    }

    /**
     * Names in queries are normalized for the primary locale of ContactsProvider, which name
     * lookup data and the search index of the copy were built for, instead of for the default
     * locales of the process of ClientContactsProvider2, which are the locales of the app. The
     * primary locale of ContactsProvider is its default locale, which isn't the first one of its
     * default locales if the system chose another one of them.
     */
    public void testClientProviderUsesLocalesOfContactsProvider() {
        final LocaleList contactsProviderLocales = LocaleList.getDefault();
        final Locale contactsProviderLocale = Locale.getDefault();
        // locales in which "Å" is a different letter than "A" if it's a variant of "A" in the
        // primary locale of ContactsProvider, and the other way around
        final Collator collator = Collator.getInstance(contactsProviderLocale);
        collator.setStrength(Collator.PRIMARY);
        final LocaleList appLocales = LocaleList.forLanguageTags(
                collator.compare("Å", "A") == 0 ? "sv-SE" : "en-US");
        // default locales of ContactsProvider whose first locale isn't its default locale
        var otherLocaleFirst = new ArrayList<Locale>();
        otherLocaleFirst.add(appLocales.get(0));
        for (int i = 0; i < contactsProviderLocales.size(); ++i) {
            if (!otherLocaleFirst.contains(contactsProviderLocales.get(i))) {
                otherLocaleFirst.add(contactsProviderLocales.get(i));
            }
        }

        long contactId = queryContactId(RawContactUtil.createRawContactWithName(mResolver, "Åke",
                "Locale", mAccount));
        final Uri filterUri = Uri.withAppendedPath(Contacts.CONTENT_FILTER_URI, "åke");
        try (Cursor c = mResolver.query(filterUri, new String[] { Contacts._ID }, null, null,
                null)) {
            assertEquals(Set.of(contactId), readIds(c));
        }
        var ids = new long[TYPE_COUNT][];
        Arrays.fill(ids, new long[0]);
        ids[TYPE_CONTACT] = new long[] { contactId };
        File contactsDbFile = exportContactsDatabase();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, new ContactScopesStorage(ids))) {
            for (LocaleList locales : new LocaleList[] { contactsProviderLocales,
                    new LocaleList(otherLocaleFirst.toArray(new Locale[0])) }) {
                ClientContactsProvider2 provider = null;
                LocaleList.setDefault(appLocales);
                var sdc = new ScopedDatabaseContext();
                sdc.countryIso = COUNTRY_ISO;
                sdc.locales = locales;
                sdc.primaryLocale = contactsProviderLocale;
                sdc.rows = transfer(ScopedContactsDatabase.Rows.read(copy));
                try {
                    provider = ClientContactsProvider2.create(new ClientProviderContext(mContext), sdc);
                    assertEquals(locales.toLanguageTags(), Set.of(contactId),
                            queryIds(provider, filterUri, null));
                } finally {
                    LocaleList.setDefault(contactsProviderLocales);
                    if (provider != null) {
                        provider.destroy();
                    }
                }
            }
        }
    }

    /**
     * ContactsProvider2.onCreate() sets StrictMode policies, which would replace the policies of
     * the app.
     */
    public void testClientProviderKeepsStrictModePolicies() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        final StrictMode.ThreadPolicy threadPolicy = StrictMode.getThreadPolicy();
        final StrictMode.VmPolicy vmPolicy = StrictMode.getVmPolicy();
        final StrictMode.ThreadPolicy appThreadPolicy = new StrictMode.ThreadPolicy.Builder()
                .detectCustomSlowCalls().penaltyLog().build();
        final StrictMode.VmPolicy appVmPolicy = new StrictMode.VmPolicy.Builder()
                .detectActivityLeaks().penaltyLog().build();
        try (SQLiteDatabase copy = createCopy(contactsDbFile, t.scopes())) {
            StrictMode.setThreadPolicy(appThreadPolicy);
            int prevThreadPolicyMask = StrictMode.getThreadPolicyMask() & ~StrictMode.BINDER_HINT_ALL_MASK;
            StrictMode.setVmPolicy(appVmPolicy);
            ClientContactsProvider2 provider = load(copy);
            int curThreadPolicyMask = StrictMode.getThreadPolicyMask() & ~StrictMode.BINDER_HINT_ALL_MASK;
            try {
                assertEquals(prevThreadPolicyMask, curThreadPolicyMask);
                assertEquals(appVmPolicy.toString(), StrictMode.getVmPolicy().toString());
            } finally {
                provider.destroy();
            }
        } finally {
            StrictMode.setThreadPolicy(threadPolicy);
            StrictMode.setVmPolicy(vmPolicy);
        }
    }

    /** Returns the lookup key of a contact that has a raw contact without a source ID. */
    private String getLookupKey(long rawContactId, String displayName) {
        var lookupKey = new StringBuilder();
        ContactLookupKey.appendToLookupKey(lookupKey, mAccount.type, mAccount.name, rawContactId,
                null, displayName);
        return lookupKey.toString();
    }

    /**
     * Results of ClientScopedContactsProvider contain the synthetic names and types of accounts
     * of the copy, which selections are evaluated against, and don't contain values of columns
     * that are cleared in the copy.
     */
    public void testClientScopedProviderResults() {
        TestContacts t = insertTestContacts();
        var sourceId = new ContentValues();
        sourceId.put(RawContacts.SOURCE_ID, "source-a");
        RawContactUtil.update(mResolver, t.rawContactA, sourceId);
        File contactsDbFile = exportContactsDatabase();
        ClientScopedContactsProvider provider = createClientScopedProvider(
                new TestDataSource(contactsDbFile, t.scopes()));

        final String hiddenName;
        try (Cursor c = provider.query(RawContacts.CONTENT_URI, new String[] {
                RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE,
                RawContacts.ACCOUNT_TYPE_AND_DATA_SET, RawContacts.SOURCE_ID, RawContacts.SYNC1,
        }, null, null, null)) {
            assertEquals(4, c.getCount());
            assertTrue(c.moveToFirst());
            hiddenName = c.getString(0);
            assertNotNull(hiddenName);
            do {
                assertEquals(hiddenName, c.getString(0));
                assertEquals(ScopedContactsDatabase.HIDDEN_ACCOUNT_TYPE, c.getString(1));
                assertEquals(ScopedContactsDatabase.HIDDEN_ACCOUNT_TYPE, c.getString(2));
                assertNull(c.getString(3));
                assertNull(c.getString(4));
            } while (c.moveToNext());
        }

        // selections that use values from query results match them
        final Set<Long> rawContacts =
                Set.of(t.rawContactA, t.rawContactB, t.rawContactC, t.rawContactD);
        assertEquals(rawContacts, queryIds(provider, RawContacts.CONTENT_URI,
                RawContacts.ACCOUNT_NAME + " = ? AND " + RawContacts.ACCOUNT_TYPE + " = ?",
                hiddenName, ScopedContactsDatabase.HIDDEN_ACCOUNT_TYPE));
        assertEquals(rawContacts, queryIds(provider, RawContacts.CONTENT_URI.buildUpon()
                .appendQueryParameter(RawContacts.ACCOUNT_NAME, hiddenName)
                .appendQueryParameter(RawContacts.ACCOUNT_TYPE,
                        ScopedContactsDatabase.HIDDEN_ACCOUNT_TYPE).build(), null));
        assertEquals(Set.of(), queryIds(provider, RawContacts.CONTENT_URI,
                RawContacts.ACCOUNT_NAME + " IS NULL"));
        // actual names and types of accounts don't match
        assertEquals(Set.of(), queryIds(provider, RawContacts.CONTENT_URI,
                RawContacts.ACCOUNT_NAME + " = ?", mAccount.name));
        assertEquals(Set.of(), queryIds(provider, RawContacts.CONTENT_URI,
                RawContacts.ACCOUNT_TYPE + " = ?", mAccount.type));
        // the copy retains source IDs of fully visible contacts, see ScopedContactsDatabase
        assertEquals(Set.of(t.rawContactA), queryIds(provider, RawContacts.CONTENT_URI,
                RawContacts.SOURCE_ID + " = ?", "source-a"));

        assertEquals(Set.of(t.contactA), queryIds(provider,
                Uri.withAppendedPath(Contacts.CONTENT_LOOKUP_URI, queryLookupKey(t.contactA)),
                null));
    }

    /**
     * The data of ClientScopedContactsProvider is reloaded when its version changes, see
     * ScopedContactsProvider.METHOD_GET_SCOPED_DATABASE.
     */
    public void testClientScopedProviderReloadsData() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        var dataSource = new TestDataSource(contactsDbFile, t.scopes());
        ClientScopedContactsProvider provider = createClientScopedProvider(dataSource);

        final Set<Long> contacts = Set.of(t.contactA, t.contactB, t.contactC, t.contactD);
        assertEquals(contacts, queryIds(provider, Contacts.CONTENT_URI, null));
        assertEquals(contacts, queryIds(provider, Contacts.CONTENT_URI, null));
        assertEquals(1, dataSource.mCopies);

        var ids = new long[TYPE_COUNT][];
        Arrays.fill(ids, new long[0]);
        ids[TYPE_CONTACT] = new long[] { t.contactE };
        dataSource.mScopes = new ContactScopesStorage(ids);
        assertEquals(contacts, queryIds(provider, Contacts.CONTENT_URI, null));
        dataSource.mVersion = "2";
        assertEquals(Set.of(t.contactE), queryIds(provider, Contacts.CONTENT_URI, null));
        assertEquals(2, dataSource.mCopies);
    }

    /**
     * Calls to ScopedContactsProvider, including the calls that are forwarded to it, are made
     * through one stable connection, which isn't released. The process is stopped if a call
     * fails, which it does if the ContactsProvider process died: the call isn't made again, and
     * the connection isn't replaced. It isn't stopped if ScopedContactsProvider isn't available.
     */
    public void testClientScopedProviderStopsProcessIfCallFails() throws Exception {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        var dataSource = new TestDataSource(contactsDbFile, t.scopes());
        final String authority = ContactScopesApi.SCOPED_CONTACTS_PROVIDER_AUTHORITY;
        final var forwardedResult = new Bundle();

        // number of connections that were acquired, and the providers of the ones that are held
        final var acquired = new int[1];
        final var held = new HashSet<IContentProvider>();
        final var calls = new int[1];
        // thrown by the next call
        final var failure = new Exception[1];
        // whether ScopedContactsProvider is available
        final var available = new boolean[1];
        // whether the call that requests the data has no result
        final var noData = new boolean[1];
        final var resolver = new ContentResolver(mContext) {
            @Override
            protected IContentProvider acquireProvider(Context c, String name) {
                assertEquals(authority, name);
                if (!available[0]) {
                    return null;
                }
                final IContentProvider scopedProvider = mock(IContentProvider.class);
                try {
                    when(scopedProvider.call(any(), eq(authority), any(), any(), any()))
                            .thenAnswer(invocation -> {
                                ++calls[0];
                                final Exception e = failure[0];
                                if (e != null) {
                                    failure[0] = null;
                                    throw e;
                                }
                                final String method = invocation.getArgument(2);
                                final String arg = invocation.getArgument(3);
                                final Bundle extras = invocation.getArgument(4);
                                if ("forwarded".equals(method)) {
                                    assertEquals("arg", arg);
                                    return forwardedResult;
                                }
                                if ("no-result".equals(method)) {
                                    return null;
                                }
                                assertEquals(ScopedContactsProvider.METHOD_GET_SCOPED_DATABASE,
                                        method);
                                assertNotNull(extras.getParcelable(
                                        ScopedContactsProvider.KEY_CHANGE_CALLBACK,
                                        RemoteCallback.class));
                                return noData[0] ? null : dataSource.getScopedDatabase(arg);
                            });
                } catch (RemoteException e) {
                    throw new AssertionError(e);
                }
                ++acquired[0];
                held.add(scopedProvider);
                return scopedProvider;
            }

            @Override
            public boolean releaseProvider(IContentProvider icp) {
                assertTrue(held.remove(icp));
                return true;
            }

            @Override
            protected IContentProvider acquireUnstableProvider(Context c, String name) {
                throw new AssertionError("unstable connection");
            }

            @Override
            public boolean releaseUnstableProvider(IContentProvider icp) {
                throw new AssertionError("unstable connection");
            }

            @Override
            public void unstableProviderDied(IContentProvider icp) {
                throw new AssertionError("unstable connection");
            }
        };
        final var context = new ContextWrapper(mContext) {
            @Override
            public ContentResolver getContentResolver() {
                return resolver;
            }
        };

        final ClientScopedContactsProvider provider;
        try {
            // the constructor that ContactScopes uses: calls aren't made through a DataSource
            provider = new ClientScopedContactsProvider();
        } finally {
            LogUtils.setLoggingEnabled(true);
        }
        // the process of the test isn't stopped
        final var stops = new int[1];
        provider.mStopProcess = () -> ++stops[0];
        var info = new ProviderInfo();
        info.authority = ContactsContract.AUTHORITY;
        info.applicationInfo = mContext.getApplicationInfo();
        provider.attachInfo(context, info);
        assertEquals(0, acquired[0]);

        final String[] projection = { Contacts._ID };
        // ScopedContactsProvider isn't available: calls aren't made
        assertNull(provider.query(Contacts.CONTENT_URI, projection, null, null, null));
        try {
            provider.call("forwarded", "arg", null);
            fail();
        } catch (IllegalStateException expected) {
        }
        assertEquals(0, stops[0]);
        assertEquals(0, calls[0]);
        available[0] = true;

        final Set<Long> contacts = Set.of(t.contactA, t.contactB, t.contactC, t.contactD);
        assertEquals(contacts, queryIds(provider, Contacts.CONTENT_URI, null));
        assertEquals(contacts, queryIds(provider, Contacts.CONTENT_URI, null));
        assertSame(forwardedResult, provider.call("forwarded", "arg", null));
        assertNull(provider.call("no-result", null, null));
        assertEquals(1, dataSource.mCopies);
        assertEquals(1, acquired[0]);
        assertEquals(1, held.size());
        assertEquals(0, stops[0]);

        // The call that requests the data fails: the ContactsProvider process died, an
        // exception is thrown by ScopedContactsProvider
        int expectedStops = 0;
        for (Exception e : new Exception[] { new DeadObjectException(),
                new TransactionTooLargeException(), new SQLiteException("test"),
                new SecurityException("test") }) {
            failure[0] = e;
            calls[0] = 0;
            assertNull(provider.query(Contacts.CONTENT_URI, projection, null, null, null));
            assertEquals(++expectedStops, stops[0]);
            assertEquals(1, calls[0]);
        }
        noData[0] = true;
        calls[0] = 0;
        assertNull(provider.query(Contacts.CONTENT_URI, projection, null, null, null));
        assertEquals(++expectedStops, stops[0]);
        assertEquals(1, calls[0]);
        noData[0] = false;
        assertEquals(contacts, queryIds(provider, Contacts.CONTENT_URI, null));
        assertEquals(expectedStops, stops[0]);

        // a forwarded call fails
        for (Exception e : new Exception[] { new DeadObjectException(),
                new TransactionTooLargeException() }) {
            failure[0] = e;
            calls[0] = 0;
            try {
                provider.call("forwarded", "arg", null);
                fail();
            } catch (IllegalStateException expected) {
                assertSame(e, expected.getCause());
            }
            assertEquals(++expectedStops, stops[0]);
            assertEquals(1, calls[0]);
        }
        // an exception that ScopedContactsProvider throws for a forwarded call is thrown to
        // the app
        final var forwardedFailure = new IllegalArgumentException("test");
        failure[0] = forwardedFailure;
        try {
            provider.call("forwarded", "arg", null);
            fail();
        } catch (IllegalArgumentException expected) {
            assertSame(forwardedFailure, expected);
        }
        assertEquals(expectedStops, stops[0]);

        assertEquals(1, acquired[0]);
        assertEquals(1, held.size());
    }

    /**
     * ClientScopedContactsProvider instances that ContactScopes creates in processes of apps
     * disable statsd logging, events of queries would be reported by the app.
     */
    public void testClientScopedProviderDisablesLogging() {
        var events = new AtomicInteger();
        LogUtils.setContactsProviderStatsLogForTesting(new ContactsProviderStatsLog() {
            @Override
            public void write(int code, int arg1, int arg2, int arg3, int arg4, int arg5,
                    long arg6, int arg7, int arg8, int arg9, String arg10, int arg11, int arg12,
                    int arg13, int arg14, int arg15, int[] arg16) {
                events.incrementAndGet();
            }
        });
        try {
            new ClientScopedContactsProvider();
            LogUtils.log(LogFields.Builder.aLogFields().build());
            assertEquals(0, events.get());

            LogUtils.setLoggingEnabled(true);
            LogUtils.log(LogFields.Builder.aLogFields().build());
            assertEquals(1, events.get());
        } finally {
            LogUtils.setLoggingEnabled(true);
            LogUtils.setContactsProviderStatsLogForTesting(new ContactsProviderStatsLog());
        }
    }

    /**
     * The calling identity isn't the identity of the app when the app uses the provider while it
     * handles a binder transaction. Calls to a provider in another process are made with the
     * identity of the app.
     */
    public void testClientScopedProviderIgnoresCallingIdentity() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        ClientScopedContactsProvider provider = createClientScopedProvider(
                new TestDataSource(contactsDbFile, t.scopes()));

        // an app of another user
        final int callingUid = UserHandle.getUid(UserHandle.myUserId() + 1,
                Process.FIRST_APPLICATION_UID);
        final long token = Binder.clearCallingIdentity();
        // see Binder.clearCallingIdentity()
        Binder.restoreCallingIdentity(((long) callingUid << 32) | Process.myPid());
        try {
            assertEquals(callingUid, Binder.getCallingUid());
            assertEquals(PermissionChecker.PERMISSION_GRANTED,
                    provider.enforceReadPermissionInner(Contacts.CONTENT_URI, null));
            assertEquals(PermissionChecker.PERMISSION_GRANTED,
                    provider.enforceWritePermissionInner(Contacts.CONTENT_URI, null));
            assertEquals(Set.of(t.contactA, t.contactB, t.contactC, t.contactD),
                    queryIds(provider, Contacts.CONTENT_URI, null));
            assertEquals(callingUid, Binder.getCallingUid());
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    public void testGroupedCountsWithEmptyScopes() {
        insertTestContacts();
        long emptyGroup = createGroup(mAccount, "unused", "Empty group");
        var groupScope = ContactScopesStorage.createEmpty();
        groupScope.add(TYPE_GROUP, emptyGroup);
        File file = exportContactsDatabase();
        var provider = createClientScopedProvider(new TestDataSource(file,
                ContactScopesStorage.createEmpty()));
        var withGroup = createClientScopedProvider(new TestDataSource(file, groupScope));
        String[] count = { BaseColumns._COUNT };
        for (Uri uri : new Uri[] {
                Phone.CONTENT_URI.buildUpon().appendQueryParameter(
                        ContactsContract.REMOVE_DUPLICATE_ENTRIES, "true").build(),
                Email.CONTENT_URI.buildUpon().appendQueryParameter(
                        ContactsContract.REMOVE_DUPLICATE_ENTRIES, "true").build(),
                Phone.ENTERPRISE_CONTENT_URI.buildUpon().appendQueryParameter(
                        ContactsContract.REMOVE_DUPLICATE_ENTRIES, "true").build(),
                Groups.CONTENT_SUMMARY_URI,
                Contacts.CONTENT_FREQUENT_URI,
                Email.ENTERPRISE_CONTENT_FILTER_URI.buildUpon().appendPath("alex")
                        .appendQueryParameter(ContactsContract.DIRECTORY_PARAM_KEY, "0").build(),
                Phone.ENTERPRISE_CONTENT_FILTER_URI.buildUpon().appendPath("123")
                        .appendQueryParameter(ContactsContract.DIRECTORY_PARAM_KEY, "0").build(),
        }) {
            assertEquals(Set.of(), queryIds(provider, uri, null));
            try (Cursor c = withGroup.query(uri, count, null, null, null)) {
                assertEquals(uri.toString(), 0, c.getCount());
            }
            try (Cursor c = provider.query(uri, count, null, null, null)) {
                assertEquals(1, c.getCount());
                assertTrue(c.moveToFirst());
                assertEquals(BaseColumns._COUNT, c.getColumnName(0));
                assertEquals(0, c.getInt(0));
            }
            Uri limited = uri.buildUpon().appendQueryParameter(
                    ContactsContract.LIMIT_PARAM_KEY, "0").build();
            try (Cursor c = provider.query(limited, count, null, null, null)) {
                assertEquals(0, c.getCount());
            }
        }
    }

    /** Queries that aren't covered by Contact Scopes return empty results. */
    public void testClientScopedProviderUnsupportedQueries() {
        TestContacts t = insertTestContacts();
        File contactsDbFile = exportContactsDatabase();
        ClientScopedContactsProvider provider = createClientScopedProvider(
                new TestDataSource(contactsDbFile, t.scopes()));
        assertEquals(Set.of(), queryIds(provider, Groups.CONTENT_URI, null));
        assertEquals(Set.of(), queryIds(provider, Contacts.CONTENT_URI.buildUpon()
                .appendQueryParameter(ContactsContract.DIRECTORY_PARAM_KEY, "5").build(), null));
        // contacts that have data rows of the given MIME types, for the system contacts picker
        assertEquals(Set.of(), queryIds(provider, Contacts.CONTENT_URI.buildUpon()
                .appendPath("mimes")
                .appendQueryParameter(Contacts.REQUESTED_MIMETYPES_PARAM_KEY,
                        Phone.CONTENT_ITEM_TYPE + ",vnd.android.cursor.item/vnd.example.unknown")
                .appendQueryParameter(Contacts.MATCH_ALL_MIMETYPES_PARAM_KEY, "true").build(),
                null));
        // count queries return a row, as the ones that are handled by the contacts provider do
        final String[] countProjection = { BaseColumns._COUNT };
        for (Uri uri : new Uri[] {
                Groups.CONTENT_URI,
                Contacts.CONTENT_URI.buildUpon()
                        .appendQueryParameter(ContactsContract.DIRECTORY_PARAM_KEY, "5").build(),
                Contacts.CONTENT_URI,
        }) {
            try (Cursor c = provider.query(uri, countProjection, null, null, null)) {
                assertEquals(uri.toString(), 1, c.getCount());
                assertTrue(c.moveToFirst());
                assertEquals(BaseColumns._COUNT, c.getColumnName(0));
                assertEquals(uri.toString(), uri == Contacts.CONTENT_URI ? 4 : 0, c.getInt(0));
            }
            // unless the query is limited to 0 rows
            final Uri limitedUri = uri.buildUpon()
                    .appendQueryParameter(ContactsContract.LIMIT_PARAM_KEY, "0").build();
            try (Cursor c = provider.query(limitedUri, countProjection, null, null, null)) {
                assertEquals(limitedUri.toString(), 0, c.getCount());
            }
        }
        // the count query of group summaries has a row for each group
        try (Cursor c = provider.query(Groups.CONTENT_SUMMARY_URI, countProjection, null, null,
                null)) {
            assertEquals(0, c.getCount());
        }
        try (Cursor c = mResolver.query(Groups.CONTENT_SUMMARY_URI, countProjection,
                Groups._ID + " = 0", null, null)) {
            assertEquals(0, c.getCount());
        }
        // as does the one of frequent contacts, which are empty
        for (ContentProvider p : new ContentProvider[] { provider, getContactsProvider() }) {
            try (Cursor c = p.query(Contacts.CONTENT_FREQUENT_URI, countProjection, null, null,
                    null)) {
                assertEquals(0, c.getCount());
            }
        }
        // the columns of groups aren't known to queries that aren't handled
        assertNull(provider.query(Groups.CONTENT_URI, null, null, null, null));
        assertNull(provider.insert(RawContacts.CONTENT_URI, new ContentValues()));
        assertEquals(0, provider.delete(Contacts.CONTENT_URI, null, null));
        // files aren't available, as with the scoped contacts provider of ContactsProvider
        final Uri photoUri = Uri.withAppendedPath(
                ContentUris.withAppendedId(Contacts.CONTENT_URI, t.contactA),
                Contacts.Photo.DISPLAY_PHOTO);
        assertNull(provider.openFile(photoUri, "r"));
        try {
            assertNull(provider.openAssetFile(photoUri, "r"));
            assertNull(provider.openTypedAssetFile(photoUri, "*/*", null));
        } catch (FileNotFoundException e) {
            throw new AssertionError(e);
        }
        assertEquals(Set.of(t.contactA, t.contactB, t.contactC, t.contactD),
                queryIds(provider, Contacts.CONTENT_URI, null));
    }

    /**
     * <ul>
     * <li>A: fully visible, from a contact scope
     * <li>B: fully visible, member of a scoped group
     * <li>C: partially visible, from a number scope
     * <li>D: partially visible, from an email scope
     * <li>E: not visible
     * </ul>
     * Data that isn't visible contains one of {@link #HIDDEN_VALUES}.
     */
    private static final class TestContacts {
        long rawContactA, rawContactB, rawContactC, rawContactD, rawContactE;
        long contactA, contactB, contactC, contactD, contactE;
        long phoneA;
        long emailA;
        long scopedGroup;
        long scopedPhoneC;
        long hiddenEmailC;
        long scopedEmailD;

        ContactScopesStorage scopes() {
            var ids = new long[TYPE_COUNT][];
            ids[TYPE_GROUP] = new long[] { scopedGroup };
            ids[TYPE_CONTACT] = new long[] { contactA };
            ids[TYPE_NUMBER] = new long[] { scopedPhoneC };
            ids[TYPE_EMAIL] = new long[] { scopedEmailD };
            return new ContactScopesStorage(ids);
        }
    }

    private TestContacts insertTestContacts() {
        var t = new TestContacts();

        t.rawContactA = RawContactUtil.createRawContactWithName(mResolver, "Alice", "Scoped",
                mAccount);
        t.phoneA = ContentUris.parseId(insertPhoneNumber(t.rawContactA, "+1 650-555-0101"));
        var syncData = new ContentValues();
        syncData.put(Data.SYNC1, "Secret sync data");
        assertEquals(1, mResolver.update(ContentUris.withAppendedId(Data.CONTENT_URI, t.phoneA),
                syncData, null, null));
        t.emailA = ContentUris.parseId(insertEmail(t.rawContactA, "alice@example.com"));
        insertNickname(t.rawContactA, "Ali");
        insertPhoto(t.rawContactA);
        insertGroupMembership(t.rawContactA, createGroup(mAccount, "group1", "Secret group"));
        insertStatusUpdate(Im.PROTOCOL_GOOGLE_TALK, null, "alice@example.com",
                StatusUpdates.AVAILABLE, "Status of A", StatusUpdates.CAPABILITY_HAS_VOICE);
        // presence that was received through an IM account of the user
        var presence = new ContentValues();
        presence.put(StatusUpdates.PROTOCOL, Im.PROTOCOL_GOOGLE_TALK);
        presence.put(StatusUpdates.IM_HANDLE, "alice@example.com");
        presence.put(StatusUpdates.IM_ACCOUNT, "secret-im-account@example.com");
        presence.put(StatusUpdates.PRESENCE, StatusUpdates.AVAILABLE);
        assertNotNull(mResolver.insert(StatusUpdates.CONTENT_URI, presence));

        t.scopedGroup = createGroup(mAccount, "group2", "Scoped group");
        t.rawContactB = RawContactUtil.createRawContactWithName(mResolver, "Bob", "Member",
                mAccount);
        insertEmail(t.rawContactB, "bob@example.com");
        insertGroupMembership(t.rawContactB, t.scopedGroup);

        t.rawContactC = RawContactUtil.createRawContactWithName(mResolver, "Carol", "Number",
                mAccount);
        t.scopedPhoneC = ContentUris.parseId(insertPhoneNumber(t.rawContactC, "+1 650-555-0103"));
        insertPhoneNumber(t.rawContactC, "+1 650-555-7318");
        t.hiddenEmailC = ContentUris.parseId(insertEmail(t.rawContactC, "secret-c@example.com"));
        insertNote(t.rawContactC, "Secret note");
        insertStatusUpdate(Im.PROTOCOL_GOOGLE_TALK, null, "secret-c@example.com",
                StatusUpdates.AVAILABLE, "Secret status", StatusUpdates.CAPABILITY_HAS_VOICE);

        t.rawContactD = RawContactUtil.createRawContactWithName(mResolver, "Dave", "Email",
                mAccount);
        t.scopedEmailD = ContentUris.parseId(insertEmail(t.rawContactD, "dave-scoped@example.com"));
        insertPhoneNumber(t.rawContactD, "+1 650-555-7317");
        insertStatusUpdate(Im.PROTOCOL_GOOGLE_TALK, null, "dave-scoped@example.com",
                StatusUpdates.AVAILABLE, "Status of D", StatusUpdates.CAPABILITY_HAS_VOICE);

        t.rawContactE = RawContactUtil.createRawContactWithName(mResolver, "Erin", "Unscoped",
                mAccount);
        insertPhoneNumber(t.rawContactE, "+1 650-555-7316");
        insertEmail(t.rawContactE, "secret-e@example.com");
        // custom MIME types show which apps stored data in the contacts database
        var customData = new ContentValues();
        customData.put(Data.RAW_CONTACT_ID, t.rawContactE);
        customData.put(Data.MIMETYPE, "vnd.android.cursor.item/vnd.example.secret");
        customData.put(Data.DATA1, "Secret custom data");
        assertNotNull(mResolver.insert(Data.CONTENT_URI, customData));

        t.contactA = queryContactId(t.rawContactA);
        t.contactB = queryContactId(t.rawContactB);
        t.contactC = queryContactId(t.rawContactC);
        t.contactD = queryContactId(t.rawContactD);
        t.contactE = queryContactId(t.rawContactE);
        assertEquals("test contacts were aggregated", 5,
                Set.of(t.contactA, t.contactB, t.contactC, t.contactD, t.contactE).size());
        return t;
    }

    /** Creates a contacts database with the current schema. */
    private void createNewDatabase(File file) {
        // The database of the helper is in-memory and isn't used, see
        // ContactsDatabaseHelperUpgradeTest
        ContactsDatabaseHelper helper =
                ContactsDatabaseHelper.getNewInstanceForTest(mContext, null);
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null)) {
            helper.onCreate(db);
        } finally {
            helper.close();
        }
    }

    /**
     * Returns a copy of the contacts database. Test contacts databases are in-memory, while
     * ScopedContactsDatabase attaches the contacts database by its path.
     */
    private File exportContactsDatabase() {
        File file = new File(mTestDir, "contacts2.db");
        getContactsProvider().getDatabaseHelper().getWritableDatabase()
                .execSQL("VACUUM INTO ?", new Object[] { file.getPath() });
        return file;
    }

    /** Creates a copy of the given contacts database for the given scopes. */
    private SQLiteDatabase createCopy(File contactsDbFile, ContactScopesStorage css) {
        final ContactsDatabaseHelper dbHelper = getContactsProvider().getDatabaseHelper();
        return ScopedContactsDatabase.create(contactsDbFile.getPath(),
                dbHelper::createScopedContactsDatabase, css);
    }

    /**
     * Loads the given copy into a new ClientContactsProvider2, in the same way as
     * ClientScopedContactsProvider: its rows are transferred through a Parcel. The caller must
     * destroy it.
     */
    private ClientContactsProvider2 load(SQLiteDatabase copy) {
        var sdc = new ScopedDatabaseContext();
        sdc.countryIso = COUNTRY_ISO;
        sdc.locales = LocaleList.getDefault();
        sdc.primaryLocale = Locale.getDefault();
        sdc.rows = transfer(ScopedContactsDatabase.Rows.read(copy));
        return ClientContactsProvider2.create(new ClientProviderContext(mContext), sdc);
    }

    /** Writes the given rows to a Parcel and reads them from it. */
    private static ScopedContactsDatabase.Rows transfer(ScopedContactsDatabase.Rows rows) {
        Parcel parcel = Parcel.obtain();
        try {
            rows.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return ScopedContactsDatabase.Rows.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    private static SQLiteDatabase getDatabase(ClientContactsProvider2 provider) {
        return provider.getDatabaseHelper().getReadableDatabase();
    }

    /**
     * Returns a ClientScopedContactsProvider, set up in the same way as by ContactScopes in
     * frameworks/base.
     */
    private ClientScopedContactsProvider createClientScopedProvider(
            ClientScopedContactsProvider.DataSource dataSource) {
        var provider = new ClientScopedContactsProvider(dataSource);
        var info = new ProviderInfo();
        info.authority = ContactsContract.AUTHORITY;
        info.applicationInfo = mContext.getApplicationInfo();
        provider.attachInfo(mContext, info);
        return provider;
    }

    /**
     * Returns copies of a contacts database in the same way as
     * ScopedContactsProvider.METHOD_GET_SCOPED_DATABASE, through a Parcel.
     */
    private final class TestDataSource implements ClientScopedContactsProvider.DataSource {
        private final File mContactsDbFile;
        ContactScopesStorage mScopes;
        String mVersion = "1";
        int mCopies;
        // whether the rows can't be loaded
        boolean mInvalidRows;

        TestDataSource(File contactsDbFile, ContactScopesStorage scopes) {
            mContactsDbFile = contactsDbFile;
            mScopes = scopes;
        }

        @Override
        public Bundle getScopedDatabase(String version) {
            var res = new Bundle();
            res.putString(ScopedContactsProvider.KEY_VERSION, mVersion);
            if (!mVersion.equals(version)) {
                var sdc = new ScopedDatabaseContext();
                try (SQLiteDatabase copy = createCopy(mContactsDbFile, mScopes)) {
                    if (mInvalidRows) {
                        copy.execSQL("PRAGMA query_only = 0");
                        copy.execSQL("ALTER TABLE contacts ADD COLUMN invalid_column INTEGER");
                    }
                    sdc.rows = ScopedContactsDatabase.Rows.read(copy);
                }
                sdc.countryIso = COUNTRY_ISO;
                sdc.locales = LocaleList.getDefault();
                sdc.primaryLocale = Locale.getDefault();
                sdc.restrictDataColumns = false;
                sdc.hasNoScopes = mScopes.getCount() == 0;
                res.putParcelable(ScopedContactsProvider.KEY_SCOPED_DATABASE_CONTEXT, sdc);
                ++mCopies;
            }
            Parcel parcel = Parcel.obtain();
            try {
                parcel.writeBundle(res);
                parcel.setDataPosition(0);
                return parcel.readBundle();
            } finally {
                parcel.recycle();
            }
        }
    }

    /** Returns values of the first column of the result of the given query. */
    private static Set<Long> queryIds(ClientContactsProvider2 provider, Uri uri,
            String selection, String... selectionArgs) {
        try (Cursor c = provider.query(uri, new String[] { BaseColumns._ID }, selection,
                selectionArgs, null, false)) {
            return readIds(c);
        }
    }

    /** Returns values of the first column of the result of the given query. */
    private static Set<Long> queryIds(ClientScopedContactsProvider provider, Uri uri,
            String selection, String... selectionArgs) {
        try (Cursor c = provider.query(uri, new String[] { BaseColumns._ID }, selection,
                selectionArgs, null)) {
            return readIds(c);
        }
    }

    private static Set<Long> readIds(Cursor c) {
        var res = new HashSet<Long>();
        while (c.moveToNext()) {
            res.add(c.getLong(0));
        }
        return res;
    }

    /** Returns the rows of the result of the given query. */
    private static Set<List<Object>> queryRows(SQLiteDatabase db, String sql, Object... args) {
        var res = new HashSet<List<Object>>();
        try (Cursor c = db.rawQuery(sql, toSelectionArgs(args))) {
            while (c.moveToNext()) {
                var row = new ArrayList<Object>();
                for (int i = 0; i < c.getColumnCount(); ++i) {
                    row.add(getValue(c, i));
                }
                res.add(row);
            }
        }
        return res;
    }

    /** Returns name, type and data set of accounts, by ID. */
    private static HashMap<Long, String[]> readAccounts(SQLiteDatabase db, String sql) {
        var res = new HashMap<Long, String[]>();
        try (Cursor c = db.rawQuery(sql, null)) {
            while (c.moveToNext()) {
                res.put(c.getLong(0), new String[] { c.getString(1), c.getString(2),
                        c.getString(3) });
            }
        }
        return res;
    }

    private static SQLiteDatabase openReadOnly(File file) {
        return SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READONLY);
    }

    /** Returns the tables, virtual tables, indexes, views and triggers, sorted. */
    private static List<String> getSchema(SQLiteDatabase db) {
        var res = new ArrayList<String>();
        try (Cursor c = db.rawQuery("SELECT type, name, tbl_name, sql FROM sqlite_master"
                + " WHERE name NOT LIKE 'sqlite_%' AND name != 'android_metadata'", null)) {
            while (c.moveToNext()) {
                res.add(c.getString(0) + " " + c.getString(1) + " on " + c.getString(2) + ": "
                        + c.getString(3));
            }
        }
        res.sort(null);
        return res;
    }

    /** Returns the tables, except for virtual tables, their shadow tables and internal tables. */
    private static List<String> getTables(SQLiteDatabase db) {
        var res = new ArrayList<String>();
        try (Cursor c = db.rawQuery("SELECT name FROM pragma_table_list"
                + " WHERE schema = 'main' AND type = 'table'"
                + " AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata'", null)) {
            while (c.moveToNext()) {
                res.add(c.getString(0));
            }
        }
        return res;
    }

    /**
     * Returns the names of columns of the given table, except for hidden columns of virtual
     * tables.
     */
    private static List<String> getColumns(SQLiteDatabase db, String table) {
        var res = new ArrayList<String>();
        try (Cursor c = db.rawQuery("SELECT name FROM pragma_table_xinfo(?) WHERE hidden = 0",
                new String[] { table })) {
            while (c.moveToNext()) {
                res.add(c.getString(0));
            }
        }
        return res;
    }

    /** Returns the columns that identify rows of the given table. */
    private static List<String> getKeyColumns(SQLiteDatabase db, String table) {
        if (queryLong(db, "SELECT wr FROM pragma_table_list(?) WHERE schema = 'main'",
                table) == 0) {
            return List.of("rowid");
        }
        var res = new ArrayList<String>();
        try (Cursor c = db.rawQuery("SELECT name FROM pragma_table_xinfo(?) WHERE pk > 0"
                + " ORDER BY pk", new String[] { table })) {
            while (c.moveToNext()) {
                res.add(c.getString(0));
            }
        }
        return res;
    }

    /**
     * Returns values of the given columns of the given table, keyed by the values of the key
     * columns.
     */
    private static HashMap<List<Object>, Object[]> readRows(SQLiteDatabase db, String table,
            List<String> keyColumns, List<String> columns) {
        var selected = new ArrayList<String>();
        for (String column : keyColumns) {
            selected.add(column.equals("rowid") ? column : quote(column));
        }
        for (String column : columns) {
            selected.add(quote(column));
        }
        var res = new HashMap<List<Object>, Object[]>();
        try (Cursor c = db.rawQuery("SELECT " + String.join(", ", selected)
                + " FROM " + quote(table), null)) {
            while (c.moveToNext()) {
                var key = new ArrayList<Object>();
                for (int i = 0; i < keyColumns.size(); ++i) {
                    key.add(getValue(c, i));
                }
                var values = new Object[columns.size()];
                for (int i = 0; i < values.length; ++i) {
                    values[i] = getValue(c, keyColumns.size() + i);
                }
                assertNull("duplicate row " + key + " in " + table, res.put(key, values));
            }
        }
        return res;
    }

    /** Returns all rows of the given table, as a set of lists of column values. */
    private static Set<List<Object>> readAllRows(SQLiteDatabase db, String table) {
        var res = new HashSet<List<Object>>();
        try (Cursor c = db.rawQuery("SELECT * FROM " + quote(table), null)) {
            while (c.moveToNext()) {
                var row = new ArrayList<Object>();
                for (int i = 0; i < c.getColumnCount(); ++i) {
                    row.add(getValue(c, i));
                }
                assertTrue("duplicate row " + row + " in " + table, res.add(row));
            }
        }
        return res;
    }

    private static Object getDefaultValue(SQLiteDatabase db, String table, String column) {
        String defaultValue = queryString(db,
                "SELECT dflt_value FROM pragma_table_xinfo(?) WHERE name = ?", table, column);
        if (defaultValue == null) {
            return null;
        }
        try (Cursor c = db.rawQuery("SELECT " + defaultValue, null)) {
            assertTrue(c.moveToFirst());
            return getValue(c, 0);
        }
    }

    private static Object getValue(Cursor c, int column) {
        switch (c.getType(column)) {
            case Cursor.FIELD_TYPE_NULL:
                return null;
            case Cursor.FIELD_TYPE_INTEGER:
                return c.getLong(column);
            case Cursor.FIELD_TYPE_FLOAT:
                return c.getDouble(column);
            case Cursor.FIELD_TYPE_STRING:
                return c.getString(column);
            case Cursor.FIELD_TYPE_BLOB:
                return ByteBuffer.wrap(c.getBlob(column));
            default:
                throw new IllegalStateException();
        }
    }

    /**
     * Returns columns of tables (including virtual tables and their shadow tables) that contain
     * the given value in their text or blob values, ignoring case.
     */
    private static List<String> findValue(SQLiteDatabase db, String value) {
        var res = new ArrayList<String>();
        var tables = new ArrayList<String>();
        try (Cursor c = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'",
                null)) {
            while (c.moveToNext()) {
                tables.add(c.getString(0));
            }
        }
        for (String table : tables) {
            var columns = new ArrayList<String>();
            try (Cursor c = db.rawQuery("SELECT name FROM pragma_table_xinfo(?) WHERE hidden = 0",
                    new String[] { table })) {
                while (c.moveToNext()) {
                    columns.add(c.getString(0));
                }
            }
            for (String column : columns) {
                String quotedColumn = quote(column);
                if (queryLong(db, "SELECT count(*) FROM " + quote(table)
                        + " WHERE typeof(" + quotedColumn + ") IN ('text', 'blob')"
                        + " AND instr(lower(CAST(" + quotedColumn + " AS TEXT)), lower(?)) > 0",
                        value) != 0) {
                    res.add(table + "." + column);
                }
            }
        }
        return res;
    }

    private static Set<Long> queryIds(SQLiteDatabase db, String sql, Object... args) {
        var res = new HashSet<Long>();
        try (Cursor c = db.rawQuery(sql, toSelectionArgs(args))) {
            while (c.moveToNext()) {
                res.add(c.getLong(0));
            }
        }
        return res;
    }

    private static long queryLong(SQLiteDatabase db, String sql, Object... args) {
        return DatabaseUtils.longForQuery(db, sql, toSelectionArgs(args));
    }

    private static String queryString(SQLiteDatabase db, String sql, Object... args) {
        return DatabaseUtils.stringForQuery(db, sql, toSelectionArgs(args));
    }

    private static String[] toSelectionArgs(Object[] args) {
        var res = new String[args.length];
        for (int i = 0; i < args.length; ++i) {
            res[i] = String.valueOf(args[i]);
        }
        return res;
    }

    private static Set<Long> intersect(Set<Long> a, Set<Long> b) {
        var res = new HashSet<>(a);
        res.retainAll(b);
        return res;
    }

    private static String quote(String identifier) {
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }
}
