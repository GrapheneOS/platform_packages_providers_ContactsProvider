package com.android.providers.contacts;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.ContactsContract.DisplayNameSources;
import android.provider.ContactsContract.RawContacts;

import com.android.providers.contacts.ContactsDatabaseHelper.Views;

import java.util.List;

/**
 * ContactsProvider2 that handles queries of an app that has Contact Scopes enabled, in the process
 * of the app, see {@link ClientScopedContactsProvider}.
 * <p>
 * Its database is an in-memory copy of a {@link ScopedContactsDatabase}, which contains only the
 * data that is accessible to the app. Queries are handled by the unmodified code of
 * ContactsProvider2, in the same way as regular queries.
 * <p>
 * Parts of ContactsProvider2 that aren't needed for handling queries, and that would act on behalf
 * of the app or use data of the app, are skipped or stubbed out, here and in
 * {@link ClientProviderContext}:
 * <ul>
 * <li>background tasks that maintain the contacts database and its state, which isn't modified
 * after it's loaded
 * <li>photo stores: photos aren't copied
 * <li>the profile database, which isn't covered by Contact Scopes: it's left empty
 * <li>sharing of contacts with clone profiles, which is handled by {@link ScopedContactsProvider}
 * </ul>
 * Locale-dependent processing uses the default locales of ContactsProvider instead of the default
 * locales of the app, see {@link #create}.
 */
final class ClientContactsProvider2 extends ContactsProvider2 {

    /**
     * Cursors register a content observer when their notification URI is set, with the content
     * resolver of {@link ClientProviderContext}, which doesn't support it. Notification URIs of
     * query results are set by {@link ClientScopedContactsProvider}.
     */
    private static final SQLiteDatabase.OpenParams OPEN_PARAMS =
            new SQLiteDatabase.OpenParams.Builder()
                    .setCursorFactory((db, driver, editTable, query) ->
                            new SQLiteCursor(driver, editTable, query) {
                                @Override
                                public void setNotificationUris(ContentResolver cr,
                                        List<Uri> notifyUris) {
                                    setNotificationUris(cr, notifyUris, cr.getUserId(),
                                            /* registerSelfObserver= */ false);
                                }
                            })
                    .build();

    private final ContactsDatabaseHelper mContactsDbHelper;
    final boolean hasNoScopes;
    private ProfileDatabaseHelper mProfileDbHelper;

    // see newDefaultLocaleSet()
    private final LocaleSet mLocales;

    // see query()
    private final ThreadLocal<Boolean> mDataProjectionRestricted = new ThreadLocal<>();

    private ClientContactsProvider2(ContactsDatabaseHelper contactsDbHelper, LocaleSet locales,
            boolean hasNoScopes) {
        mContactsDbHelper = contactsDbHelper;
        this.hasNoScopes = hasNoScopes;
        mLocales = locales;
    }

    static ClientContactsProvider2 create(ClientProviderContext context, ScopedDatabaseContext sdc) {
        ClientDatabaseHelper dbHelper = null;
        ClientContactsProvider2 provider = null;
        boolean success = false;
        try {
            // The default locales are the locales of the app, which can differ from the locales of
            // ContactsProvider, e.g. if the app has its own language. Data that is derived from
            // the rows, and names in queries, which are compared with name lookup data, are
            // normalized for the locales of ContactsProvider.
            final LocaleSet localeSet = sdc.locales.isEmpty() ? LocaleSet.newDefault()
                    : LocaleSet.newForLocales(sdc.locales, sdc.primaryLocale);
            NameNormalizer.setLocale(localeSet.getPrimaryLocale());
            dbHelper = new ClientDatabaseHelper(context, sdc.countryIso);
            final SQLiteDatabase db = dbHelper.getWritableDatabase();
            // locale of the collators of sort keys, before rows are inserted into their indexes
            db.setLocale(localeSet.getPrimaryLocale());
            sdc.rows.insertInto(db);
            // IDs of MIME types are cached by ContactsProvider2 when it's initialized
            dbHelper.reloadCommonMimeTypeIds();

            provider = new ClientContactsProvider2(dbHelper, localeSet, sdc.hasNoScopes);
            var info = new ProviderInfo();
            info.authority = ContactsContract.AUTHORITY;
            provider.attachInfo(context, info);

            provider.buildMissingNames(db);
            provider.buildMissingSearchIndexRows(db);
            // the cache is shared by all instances that are created with the same context
            FastScrollingIndexCache.getInstance(context).invalidate();
            db.execSQL("PRAGMA query_only = 1");
            success = true;
            return provider;
        } finally {
            if (provider != null) {
                provider.clearThreadState();
            }
            if (!success) {
                sdc.rows.close();
                if (provider != null) {
                    provider.destroy();
                } else if (dbHelper != null) {
                    dbHelper.close();
                }
            }
        }
    }

    /** Closes the databases of this instance, which can't be used afterwards. */
    void destroy() {
        mContactsDbHelper.close();
        if (mProfileDbHelper != null) {
            mProfileDbHelper.close();
        }
    }

    /**
     * Runs a query of the app.
     *
     * @param restrictDataColumns value of {@link ContactsProvider2#isDataProjectionRestricted} for
     *        the app, which depends on its target SDK
     */
    Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
            String sortOrder, boolean restrictDataColumns) {
        mDataProjectionRestricted.set(restrictDataColumns);
        try {
            return query(uri, projection, selection, selectionArgs, sortOrder);
        } finally {
            mDataProjectionRestricted.remove();
            // The state of ContactsProvider2 for this thread references this instance, which is
            // replaced when the data is reloaded. It's set by each query.
            clearThreadState();
        }
    }

    @Override
    boolean isDataProjectionRestricted() {
        return Boolean.TRUE.equals(mDataProjectionRestricted.get());
    }

    /**
     * Derives names of raw contacts and lookup keys of contacts that are cleared in the copy from
     * the copied rows. Names of raw contacts of partially visible contacts that might be derived
     * from data rows that aren't copied are cleared, as are the lookup keys of partially visible
     * contacts, which contain names or source IDs of raw contacts, see
     * {@link ScopedContactsDatabase}.
     */
    private void buildMissingNames(SQLiteDatabase db) {
        db.beginTransaction();
        try {
            final String clearedContacts = "SELECT _id FROM contacts WHERE lookup IS NULL";
            for (long rawContactId : queryIds(db, "SELECT _id FROM raw_contacts"
                    + " WHERE contact_id IN (" + clearedContacts + ")"
                    + " AND display_name_source = " + DisplayNameSources.UNDEFINED)) {
                mContactsDbHelper.updateRawContactDisplayName(db, rawContactId);
            }
            // A super-primary structured name takes precedence over source rank, even if
            // the raw contact uses another visible row for its display value. See
            // AbstractContactAggregator.processDisplayNameCandidate().
            // Structured names are copied unchanged. Keep one if already selected, but
            // never promote an empty rendered name over a visible value.
            final String candidates = " FROM raw_contacts AS rc WHERE rc.contact_id = contacts._id"
                    + " AND rc.display_name != ''";
            db.execSQL("UPDATE contacts SET name_raw_contact_id = ifnull((SELECT rc._id"
                    + candidates + " ORDER BY rc.display_name_source DESC, rc._id LIMIT 1),"
                    + " name_raw_contact_id)"
                    + " WHERE lookup IS NULL AND NOT EXISTS (SELECT 1 FROM raw_contacts AS cur"
                    + " WHERE cur._id = contacts.name_raw_contact_id"
                    + " AND cur.contact_id = contacts._id"
                    + " AND (cur.display_name_source IN (" + DisplayNameSources.STRUCTURED_NAME
                    + ", " + DisplayNameSources.STRUCTURED_PHONETIC_NAME + ")"
                    + " OR (cur.display_name != ''"
                    + " AND (cur.display_name_source = (SELECT max(rc.display_name_source)"
                    + candidates + ") OR EXISTS (SELECT 1 FROM data AS d"
                    + " WHERE d.raw_contact_id = cur._id AND d.is_super_primary = 1"
                    + " AND d.mimetype_id = " + mContactsDbHelper.getMimeTypeIdForStructuredName(db)
                    + ")))))");
            try (SQLiteStatement update =
                    db.compileStatement("UPDATE contacts SET lookup = ? WHERE _id = ?")) {
                for (long contactId : queryIds(db, clearedContacts)) {
                    update.bindString(1, Uri.encode(computeLookupKey(db, contactId)));
                    update.bindLong(2, contactId);
                    update.executeUpdateDelete();
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** See AbstractContactAggregator.computeLookupKeyForContact(). */
    private static String computeLookupKey(SQLiteDatabase db, long contactId) {
        final var lookupKey = new StringBuilder();
        try (Cursor c = db.query(Views.RAW_CONTACTS,
                new String[] { RawContacts.ACCOUNT_TYPE_AND_DATA_SET, RawContacts.ACCOUNT_NAME,
                        RawContacts._ID, RawContacts.SOURCE_ID,
                        RawContacts.DISPLAY_NAME_PRIMARY },
                RawContacts.CONTACT_ID + " = ?", new String[] { String.valueOf(contactId) },
                null, null, RawContacts._ID)) {
            while (c.moveToNext()) {
                ContactLookupKey.appendToLookupKey(lookupKey, c.getString(0), c.getString(1),
                        c.getLong(2), c.getString(3), c.getString(4));
            }
        }
        return lookupKey.toString();
    }

    private static long[] queryIds(SQLiteDatabase db, String sql) {
        try (Cursor c = db.rawQuery(sql, null)) {
            final long[] ids = new long[c.getCount()];
            for (int i = 0; c.moveToNext(); ++i) {
                ids[i] = c.getLong(0);
            }
            return ids;
        }
    }

    /**
     * Builds search index rows of contacts that don't have them. Search index rows of partially
     * visible contacts aren't copied, see {@link ScopedContactsDatabase}.
     */
    private void buildMissingSearchIndexRows(SQLiteDatabase db) {
        db.beginTransaction();
        try {
            // see SearchIndexManager.updateIndexForRawContacts(long)
            db.execSQL("CREATE TEMP TABLE IF NOT EXISTS stale_search_index_contacts"
                    + " (id INTEGER PRIMARY KEY)");
            db.execSQL("INSERT INTO temp.stale_search_index_contacts (id)"
                    + " SELECT _id FROM contacts"
                    + " WHERE _id NOT IN (SELECT rowid FROM search_index)");
            final long count =
                    DatabaseUtils.queryNumEntries(db, "temp.stale_search_index_contacts");
            if (count != 0) {
                new SearchIndexManager(this).updateIndexForRawContacts(count);
            }
            db.execSQL("DROP TABLE temp.stale_search_index_contacts");
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    @Override
    public ContactsDatabaseHelper newDatabaseHelper(Context context) {
        return mContactsDbHelper;
    }

    @Override
    public ProfileProvider newProfileProvider() {
        return new ProfileProvider(this) {
            @Override
            protected ProfileDatabaseHelper newDatabaseHelper(Context context) {
                // in-memory database, which is left empty
                var dbHelper = ProfileDatabaseHelper.getNewInstanceForTest(context, null);
                dbHelper.setOpenParams(OPEN_PARAMS);
                mProfileDbHelper = dbHelper;
                return dbHelper;
            }
        };
    }

    @Override
    protected LocaleSet newDefaultLocaleSet() {
        return mLocales;
    }

    // Photos aren't stored or resized by this provider. PhotoProcessor, which provides the size
    // limits of photos, reads memory info that isn't accessible to apps, which is logged as
    // SELinux denials.
    @Override
    public int getMaxThumbnailDim() {
        return 0;
    }

    @Override
    public int getMaxDisplayPhotoDim() {
        return 0;
    }

    @Override
    protected boolean isContactSharingEnabledForCloneProfile() {
        return false;
    }

    @Override
    protected boolean shouldThrowExceptionForInitializationError() {
        return true;
    }

    @Override
    protected void scheduleBackgroundTask(int task, Object arg) {
        switch (task) {
            case BACKGROUND_TASK_INITIALIZE:
            case BACKGROUND_TASK_OPEN_WRITE_ACCESS:
                performBackgroundTask(task, arg);
                break;
            default:
                // other tasks maintain the contacts database and the state of the provider
        }
    }

    @Override
    protected void notifyChange(boolean syncToNetwork) {
        // the database isn't modified after it's loaded
    }

    /** In-memory contacts database. */
    private static final class ClientDatabaseHelper extends ContactsDatabaseHelper {
        private final String mCountryIso;
        // see reloadCommonMimeTypeIds()
        private volatile boolean mCommonMimeTypeIdsReloaded;

        ClientDatabaseHelper(Context context, String countryIso) {
            super(context, /* databaseName= */ null, /* optimizationEnabled= */ true,
                    /* isTestInstance= */ false);
            mCountryIso = countryIso;
            setOpenParams(OPEN_PARAMS);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            createScopedContactsDatabase(db);
        }

        @Override
        protected void loadDatabaseCreationTime(SQLiteDatabase db) {
            // isn't set by createScopedContactsDatabase()
        }

        @Override
        protected void startListeningToDeviceConfigUpdates() {
            // DeviceConfig isn't accessible to apps
        }

        @Override
        protected void updateUseStrictPhoneNumberComparison() {
            // Needs DeviceConfig, which isn't accessible to apps. Phone number comparison settings
            // are used only by phone lookup queries, which aren't supported, see
            // ClientScopedContactsProvider.isSupportedUriMatch()
        }

        @Override
        public String getCurrentCountryIso() {
            return mCountryIso;
        }

        /**
         * IDs of common MIME types are cached when the database is opened, before MIME types that
         * are inserted when the schema is created are replaced by the copied ones. The copy
         * contains only the MIME types of its data rows: common MIME types that it doesn't
         * contain are inserted.
         */
        void reloadCommonMimeTypeIds() {
            final SQLiteDatabase db = getWritableDatabase();
            mCommonMimeTypeIdsCache.clear();
            for (String mimeType : COMMON_MIME_TYPES) {
                // super.getMimeTypeId() logs an error for each MIME type that it inserts
                long id = queryIdWithOneArg(db,
                        "SELECT _id FROM mimetypes WHERE mimetype = ?", mimeType);
                if (id < 0) {
                    id = insertWithOneArgAndReturnId(db,
                            "INSERT INTO mimetypes (mimetype) VALUES (?)", mimeType);
                }
                mCommonMimeTypeIdsCache.put(mimeType, id);
            }
            mCommonMimeTypeIdsReloaded = true;
        }

        /**
         * ContactsDatabaseHelper inserts the MIME type if the database doesn't contain it. Other
         * MIME types than the common ones aren't inserted: the database is read-only after it's
         * loaded. -1 is returned for them, which isn't the MIME type ID of a data row.
         */
        @Override
        public long getMimeTypeId(String mimeType) {
            if (!mCommonMimeTypeIdsReloaded) {
                return super.getMimeTypeId(mimeType);
            }
            final Long id = mCommonMimeTypeIdsCache.get(mimeType);
            if (id != null) {
                return id;
            }
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT _id FROM mimetypes WHERE mimetype = ?", new String[] { mimeType })) {
                return c.moveToFirst() ? c.getLong(0) : -1;
            }
        }
    }
}
