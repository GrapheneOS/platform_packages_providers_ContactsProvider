package com.android.providers.contacts;

import android.database.AbstractWindowedCursor;
import android.database.Cursor;
import android.database.CursorWindow;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.ext.cscopes.ContactScope;
import android.ext.cscopes.ContactScopesStorage;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SystemClock;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.GroupMembership;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.DisplayNameSources;
import android.provider.ContactsContract.PinnedPositions;
import android.util.Log;

import com.android.internal.annotations.Keep;
import com.android.internal.annotations.VisibleForTesting;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Builds a read-only in-memory copy of the part of the contacts database that is accessible to an
 * app that has Contact Scopes enabled.
 * <p>
 * Queries from such apps are run against this copy instead of against the contacts database.
 * Projection, selection and sort order of these queries are supplied by the app. Restricting them
 * by adding a trusted selection to the query isn't sufficient: SQLite doesn't provide a way to
 * restrict which tables and rows subqueries and expressions in the untrusted part of the query can
 * access, and the query planner is free to evaluate the untrusted part of the query on rows that
 * are rejected by the trusted part, which can leak data through errors and timing. The copy
 * contains only the data that the app is allowed to access, which makes the restrictions
 * independent from the query.
 * <p>
 * The copy is made in the ContactsProvider process and is then transferred to the process of the
 * app, where queries of the app are handled by {@link ClientContactsProvider2}, see {@link Rows},
 * {@link ScopedContactsProvider} and {@link ClientScopedContactsProvider}.
 *
 * <h3>Keeping the copy in sync with the contacts database</h3>
 * The schema of the copy is created by the code that creates the schema of the contacts database,
 * see {@link ContactsDatabaseHelper#createScopedContactsDatabase}. Row IDs are preserved. This
 * allows {@link ContactsProvider2} to handle queries against the copy in the same way as queries
 * against the contacts database.
 * <p>
 * Accessible rows of the tables in {@link #COPIED_TABLES} are copied. Other tables contain only the
 * rows that are inserted when the schema is created. Copied rows retain the values of all of their
 * columns, including columns that are added to the schema in the future, except for columns with
 * data that isn't accessible to the app (see {@link CopiedTable#clearedColumns()},
 * {@link #hideAccounts} and {@link #replaceRawContactVersions}) and columns that reference or are
 * derived from rows that might not be copied (see {@link #FIXUPS}).
 * <p>
 * Search index rows that are derived from data rows that aren't copied aren't copied either.
 * They are rebuilt from the copied data rows by {@link ClientContactsProvider2}, with the code
 * that builds them in the contacts database, as are names of raw contacts that might be derived
 * from data rows that aren't copied.
 *
 * <h3>Visible data</h3>
 * <ul>
 * <li>Fully visible contacts: contacts from {@link android.ext.cscopes.ContactScope#TYPE_CONTACT}
 * scopes and contacts that are members of {@link android.ext.cscopes.ContactScope#TYPE_GROUP}
 * scopes. All of their raw contacts and data rows are visible, except for photo and group
 * membership data rows.
 * <li>Partially visible contacts: contacts that contain data rows from
 * {@link android.ext.cscopes.ContactScope#TYPE_NUMBER} and
 * {@link android.ext.cscopes.ContactScope#TYPE_EMAIL} scopes. All of their raw contacts and their
 * structured name data rows are visible, in addition to the scoped data rows, except for the
 * columns that the types of these data rows don't define. Options that the user chose for them
 * (ringtone, sending calls to voicemail, starred, pinned position, color) aren't visible.
 * </ul>
 * The copy contains only data that the app is allowed to access: it can be read by the app without
 * going through queries. Names and types of accounts aren't accessible to the app, they are
 * replaced with synthetic values, see {@link #hideAccounts}. Source IDs of raw contacts, which
 * are assigned by sync adapters, are retained for fully visible contacts only: the lookup keys of
 * their contacts contain them, and resolving the lookup keys that other apps have depends on
 * them. Lookup keys of partially visible contacts are built without them, see {@link #FIXUPS}.
 */
final class ScopedContactsDatabase {
    private static final String TAG = "ScopedContactsDatabase";

    /**
     * Creates the schema of the contacts database in the given empty database.
     *
     * @see ContactsDatabaseHelper#createScopedContactsDatabase
     */
    interface SchemaBuilder {
        void createSchema(SQLiteDatabase db);
    }

    private ScopedContactsDatabase() {}

    /**
     * @param rowSelection Selects the rows of the contacts database table that are copied. It's
     * evaluated against the contacts database table, it can refer to the scope selection temp
     * tables (see selectContacts()) and to tables that are earlier in COPIED_TABLES.
     * @param clearedColumns Columns with data that isn't accessible to the app, they are left at
     * their default value
     */
    @VisibleForTesting
    @Keep
    record CopiedTable(String name, String rowSelection, List<String> clearedColumns) {}

    private static CopiedTable copiedTable(String name, String rowSelection) {
        return new CopiedTable(name, rowSelection, List.of());
    }

    /** Returns a subquery for the IDs of the given MIME types in the given database. */
    private static String mimetypeIds(String schema, String... mimetypes) {
        var b = new StringBuilder("(SELECT _id FROM " + schema + ".mimetypes WHERE mimetype IN (");
        for (int i = 0; i < mimetypes.length; ++i) {
            if (i != 0) {
                b.append(", ");
            }
            b.append(DatabaseUtils.sqlEscapeString(mimetypes[i]));
        }
        return b.append("))").toString();
    }

    /**
     * Returns a selection of the data rows of the contacts database that have a number or an
     * email scope. A scope selects a row of its type only: its ID can be the ID of another row
     * by the time the copy is made, since apps that insert data rows are able to choose their
     * IDs.
     *
     * @param prefix of the columns of the data table, e.g. "d."
     */
    private static String scopedDataRows(String prefix) {
        return "((" + prefix + "_id IN (SELECT id FROM temp.scope_ids WHERE type = "
                        + ContactScope.TYPE_NUMBER + ")"
                + " AND " + prefix + "mimetype_id IN "
                        + mimetypeIds("src", Phone.CONTENT_ITEM_TYPE) + ")"
                + " OR (" + prefix + "_id IN (SELECT id FROM temp.scope_ids WHERE type = "
                        + ContactScope.TYPE_EMAIL + ")"
                + " AND " + prefix + "mimetype_id IN "
                        + mimetypeIds("src", Email.CONTENT_ITEM_TYPE) + "))";
    }

    // Visibility of data rows is decided based on the copied raw contacts, which are the raw
    // contacts of the copied contacts.
    private static final String VISIBLE_DATA_ROWS =
            "raw_contact_id IN (SELECT _id FROM main.raw_contacts) AND ("
            // data rows from number and email scopes
            + scopedDataRows("")
            // data rows of fully visible contacts, except for photos and group memberships
            + " OR (mimetype_id NOT IN "
                    + mimetypeIds("src", GroupMembership.CONTENT_ITEM_TYPE, Photo.CONTENT_ITEM_TYPE)
                    + " AND raw_contact_id IN (SELECT _id FROM main.raw_contacts"
                    + " WHERE contact_id IN (SELECT _id FROM temp.full_contacts)))"
            // names of partially visible contacts
            + " OR (mimetype_id IN " + mimetypeIds("src", StructuredName.CONTENT_ITEM_TYPE)
                    + " AND raw_contact_id IN (SELECT _id FROM main.raw_contacts"
                    + " WHERE contact_id IN (SELECT _id FROM temp.partial_contacts))))";

    /** Tables whose rows are copied, in the order in which they are copied. */
    @VisibleForTesting
    static final CopiedTable[] COPIED_TABLES = {
            new CopiedTable("contacts",
                    "_id IN (SELECT _id FROM temp.full_contacts"
                            + " UNION SELECT _id FROM temp.partial_contacts)",
                    // usage stats aren't exposed by ContactsProvider2
                    List.of("x_times_contacted", "x_last_time_contacted",
                    "times_contacted", "last_time_contacted")),

            new CopiedTable("raw_contacts", "contact_id IN (SELECT _id FROM main.contacts)",
                    // usage stats aren't exposed by ContactsProvider2
                    List.of("x_times_contacted", "x_last_time_contacted",
                    "times_contacted", "last_time_contacted",
                    // sync adapter data
                    "sync1", "sync2", "sync3", "sync4",
                    // sync state: whether the raw contact has changes that weren't synced, and
                    // the ID that identifies it in backups
                    "dirty", "backup_id",
                    // columns that ContactsProvider2 doesn't use anymore
                    "metadata_dirty", "name_verified",
                    // whether the raw contact has changes that it wasn't aggregated for yet,
                    // which queries don't depend on
                    "aggregation_needed")),

            new CopiedTable("data", VISIBLE_DATA_ROWS,
                    // sync adapter data
                    List.of("data_sync1", "data_sync2", "data_sync3", "data_sync4",
                    // hash of data1 and data2, which ContactsProvider2 updates but doesn't use
                    "hash_id",
                    // calling account (e.g. SIM) that the user chose for calls to the number
                    "preferred_phone_account_component_name", "preferred_phone_account_id",
                    "is_preferred_phone_account_migration_pending")),

            // MIME types are added to the contacts database when they are used for the first
            // time, and aren't removed. Custom MIME types show which apps stored data in it,
            // including data of contacts that aren't accessible: only the MIME types of the
            // copied data rows are copied.
            copiedTable("mimetypes", "_id IN (SELECT mimetype_id FROM main.data)"),

            new CopiedTable("accounts", "_id IN (SELECT account_id FROM main.raw_contacts)",
                    // account settings
                    List.of("sim_slot_index", "sim_ef_type", "ungrouped_visible", "should_sync",
                    "x_is_default", "x_account_attributes", "x_has_owner_set_attributes")),

            copiedTable("packages", "_id IN (SELECT package_id FROM main.data)"),
            copiedTable("name_lookup", "data_id IN (SELECT _id FROM main.data)"),
            copiedTable("phone_lookup", "data_id IN (SELECT _id FROM main.data)"),
            copiedTable("visible_contacts", "_id IN (SELECT _id FROM main.contacts)"),
            copiedTable("default_directory", "_id IN (SELECT _id FROM main.contacts)"),
            copiedTable("status_updates",
                    "status_update_data_id IN (SELECT _id FROM main.data)"),
            new CopiedTable("presence", "presence_data_id IN (SELECT _id FROM main.data)",
                    // IM account of the user that the presence was received through
                    List.of("im_account")),

            // Aggregated presence is derived from all data rows of the contact
            copiedTable("agg_presence",
                    "presence_contact_id IN (SELECT _id FROM temp.full_contacts)"),

            // Search index rows are derived from all data rows of the contact, they are copied
            // only for fully visible contacts. Photo and group membership data rows aren't
            // searchable.
            copiedTable("search_index", "rowid IN (SELECT _id FROM temp.full_contacts)"),
    };

    /**
     * Selects raw contacts of partially visible contacts whose names might be derived from data
     * rows that aren't copied. Names that are derived from structured names are retained:
     * structured names of partially visible contacts are copied.
     */
    private static final String RAW_CONTACTS_WITH_HIDDEN_NAME_SOURCE =
            "contact_id NOT IN (SELECT _id FROM temp.full_contacts)"
            + " AND display_name_source NOT IN (" + DisplayNameSources.UNDEFINED + ", "
                    + DisplayNameSources.STRUCTURED_PHONETIC_NAME + ", "
                    + DisplayNameSources.STRUCTURED_NAME + ")";

    /**
     * Updates columns of copied rows that reference or are derived from rows that might not be
     * copied, and columns of partially visible contacts that aren't visible. Executed after the
     * rows are copied, before the scope selection temp tables are dropped.
     * <p>
     * Names and lookup keys that are cleared are derived again from the copied rows by
     * {@link ClientContactsProvider2}, with the code that derives them in the contacts database.
     * A lookup key that is derived again contains the IDs and names of the raw contacts, as the
     * lookup key of a contact that isn't synced does. ContactsProvider2 of the contacts database
     * resolves it too, by the IDs of the raw contacts.
     */
    private static final String[] FIXUPS = {
            // photos aren't copied
            "UPDATE main.contacts SET photo_id = NULL, photo_file_id = NULL",

            // the status update might be attached to a data row that isn't copied
            "UPDATE main.contacts SET status_update_id = NULL"
                    + " WHERE status_update_id NOT IN (SELECT _id FROM main.data)",

            // The IM handle of a presence is the address that it was received for, which isn't
            // necessarily in the data row that the presence is attached to: it's set by the app
            // that inserts the presence. It's kept for data rows of fully visible contacts.
            "UPDATE main.presence SET im_handle = NULL WHERE presence_data_id NOT IN"
                    + " (SELECT d._id FROM main.data AS d"
                    + " JOIN main.raw_contacts AS rc ON (rc._id = d.raw_contact_id)"
                    + " WHERE rc.contact_id IN (SELECT _id FROM temp.full_contacts))",

            // All phone numbers of fully visible contacts are copied. Partially visible contacts
            // might have phone numbers that aren't copied, see
            // AbstractContactAggregator.updateHasPhoneNumber()
            "UPDATE main.contacts SET has_phone_number = EXISTS (SELECT 1"
                    + " FROM main.raw_contacts AS rc"
                    + " JOIN main.data AS d ON (d.raw_contact_id = rc._id)"
                    + " WHERE rc.contact_id = contacts._id"
                    + " AND d.mimetype_id IN " + mimetypeIds("main", Phone.CONTENT_ITEM_TYPE)
                    + " AND d.data1 NOT NULL)"
                    + " WHERE _id NOT IN (SELECT _id FROM temp.full_contacts)",

            // Source IDs aren't part of the data rows that partially visible contacts are
            // visible for, and a sync adapter can derive them from data that isn't visible,
            // e.g. from a phone number. They are cleared: lookup keys of these contacts that
            // other apps have, which contain them, can't be resolved.
            "UPDATE main.raw_contacts SET sourceid = NULL"
                    + " WHERE contact_id NOT IN (SELECT _id FROM temp.full_contacts)",

            // Lookup keys contain the source IDs of raw contacts, or the names of the ones that
            // don't have a source ID, see ContactLookupKey.appendToLookupKey(). The ones of
            // partially visible contacts are cleared: source IDs and names of their raw
            // contacts are cleared above and below. A lookup key isn't checked for them: it
            // contains a source ID that its raw contact doesn't have anymore if it wasn't
            // updated for a change of the source ID.
            "UPDATE main.contacts SET lookup = NULL"
                    + " WHERE _id NOT IN (SELECT _id FROM temp.full_contacts)",

            // The name of a raw contact that doesn't have a structured name is derived from its
            // nickname, organization, phone number or email, see
            // ContactsDatabaseHelper.updateRawContactDisplayName(), which might not be copied
            // for partially visible contacts.
            "UPDATE main.raw_contacts SET display_name = NULL, display_name_alt = NULL,"
                    + " display_name_source = " + DisplayNameSources.UNDEFINED + ","
                    + " phonetic_name = NULL, phonetic_name_style = NULL,"
                    + " sort_key = NULL, phonebook_label = NULL, phonebook_bucket = NULL,"
                    + " sort_key_alt = NULL, phonebook_label_alt = NULL,"
                    + " phonebook_bucket_alt = NULL"
                    + " WHERE " + RAW_CONTACTS_WITH_HIDDEN_NAME_SOURCE,

            // Phone numbers and email addresses are defined by data1 to data4, structured names
            // by data1 to data11. Apps that insert these data rows are able to store other data
            // in the rest of their columns, which isn't part of the number, email address and
            // names that partially visible contacts are visible for. Other data rows of these
            // contacts aren't copied.
            "UPDATE main.data SET data12 = NULL, data13 = NULL, data14 = NULL, data15 = NULL"
                    + " WHERE raw_contact_id IN (SELECT _id FROM main.raw_contacts"
                    + " WHERE contact_id NOT IN (SELECT _id FROM temp.full_contacts))",
            "UPDATE main.data SET data5 = NULL, data6 = NULL, data7 = NULL, data8 = NULL,"
                    + " data9 = NULL, data10 = NULL, data11 = NULL"
                    + " WHERE raw_contact_id IN (SELECT _id FROM main.raw_contacts"
                    + " WHERE contact_id NOT IN (SELECT _id FROM temp.full_contacts))"
                    + " AND mimetype_id NOT IN "
                            + mimetypeIds("main", StructuredName.CONTENT_ITEM_TYPE),

            // Options that the user chose for the contact aren't part of the data rows that
            // partially visible contacts are visible for.
            "UPDATE main.contacts SET custom_ringtone = NULL, send_to_voicemail = 0, starred = 0,"
                    + " pinned = " + PinnedPositions.UNPINNED + ","
                    + " color = NULL, color_flags = NULL,"
                    // The time of the last change of the contact, which changes of data rows that
                    // aren't copied update too. It's replaced with the time when the copy is
                    // made. Keep millisecond precision for incremental contact queries.
                    + " contact_last_updated_timestamp ="
                            + " CAST(round(unixepoch('subsec') * 1000) AS INTEGER)"
                    + " WHERE _id NOT IN (SELECT _id FROM temp.full_contacts)",
            "UPDATE main.raw_contacts SET custom_ringtone = NULL, send_to_voicemail = 0,"
                    + " starred = 0, pinned = " + PinnedPositions.UNPINNED + ","
                    + " color = NULL, color_flags = NULL"
                    + " WHERE contact_id NOT IN (SELECT _id FROM temp.full_contacts)",
    };

    /**
     * Makes a copy of the part of the contacts database that is accessible with the given contact
     * scopes. The returned database is read-only and has no other databases attached to it.
     *
     * @param contactsDbPath path of the contacts database
     * @param schemaBuilder creates the schema of the contacts database
     * @param css contact scopes of the app
     */
    static SQLiteDatabase create(String contactsDbPath, SchemaBuilder schemaBuilder,
                                 ContactScopesStorage css) {
        final long startTime = SystemClock.elapsedRealtime();

        SQLiteDatabase db = SQLiteDatabase.createInMemory(
                new SQLiteDatabase.OpenParams.Builder().build());
        boolean success = false;
        try {
            db.beginTransaction();
            try {
                schemaBuilder.createSchema(db);
                // Triggers maintain derived data when rows are modified. Derived data of the copy
                // is copied from the contacts database or is recomputed by FIXUPS, and the copy is
                // read-only.
                dropTriggers(db);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }

            db.execSQL("ATTACH DATABASE ? AS src", new Object[] { contactsDbPath });
            // All rows are read from one snapshot of the contacts database, which can be
            // modified while they are copied. A savepoint that is made outside of a transaction
            // starts a deferred transaction, which reads the contacts database as of its first
            // read and doesn't lock it against writes when it's in WAL mode, unlike the
            // transactions of SQLiteDatabase that allow writes to the copy. The transaction has to
            // end before the contacts database is detached: if it fails, the copy is closed.
            db.execSQL("SAVEPOINT copy");
            selectContacts(db, css);
            for (CopiedTable table : COPIED_TABLES) {
                copyRows(db, table);
            }
            db.execSQL("RELEASE copy");
            db.execSQL("DETACH DATABASE src");

            for (String sql : FIXUPS) {
                db.execSQL(sql);
            }
            replaceRawContactVersions(db);
            hideAccounts(db);

            for (String table : SCOPE_SELECTION_TABLES) {
                db.execSQL("DROP TABLE " + table);
            }
            checkIsolation(db);
            db.execSQL("PRAGMA query_only = 1");
            success = true;
        } finally {
            if (!success) {
                db.close();
            }
        }

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "created in " + (SystemClock.elapsedRealtime() - startTime) + " ms, "
                    + DatabaseUtils.queryNumEntries(db, "contacts") + " contacts, "
                    + DatabaseUtils.queryNumEntries(db, "data") + " data rows");
        }
        return db;
    }

    /**
     * Size of CursorWindows for rows that don't fit into a CursorWindow of the default size. Memory
     * of a CursorWindow is allocated as it's filled.
     */
    private static final long LARGE_CURSOR_WINDOW_SIZE = 64L << 20; // 64 MiB

    /**
     * Rows of {@link #COPIED_TABLES} of a copy, as CursorWindows, which are transferred as shared
     * memory. They are written to a Parcel in the ContactsProvider process, see {@link #read}, and
     * are inserted into a database with the same schema in the process of the app, see
     * {@link #insertInto}.
     * <p>
     * The CursorWindows are closed when they are written to a Parcel, which can be done only once,
     * and when they are inserted into a database.
     */
    static final class Rows implements Parcelable, AutoCloseable {
        private final String[] mTables;
        private final List<List<String>> mColumns;
        private final CursorWindow[][] mWindows;
        private boolean mClosed;

        private Rows(String[] tables, List<List<String>> columns, CursorWindow[][] windows) {
            mTables = tables;
            mColumns = columns;
            mWindows = windows;
        }

        /** Reads all rows of the given database, which was made by {@link #create}. */
        static Rows read(SQLiteDatabase db) {
            final int tableCount = COPIED_TABLES.length;
            final var tables = new String[tableCount];
            final var columns = new ArrayList<List<String>>(tableCount);
            final var windows = new CursorWindow[tableCount][];
            boolean success = false;
            try {
                for (int i = 0; i < tableCount; ++i) {
                    final String table = COPIED_TABLES[i].name;
                    final var tableColumns = new ArrayList<String>();
                    if (hasRowid(db, table)) {
                        tableColumns.add(ROWID);
                    }
                    tableColumns.addAll(getColumns(db, "main", table));
                    tables[i] = table;
                    columns.add(tableColumns);
                    try (Cursor c = db.rawQuery("SELECT " + joinColumns(tableColumns)
                            + " FROM main." + quote(table), null)) {
                        // All rows are transferred, rows that are too large for a CursorWindow of
                        // the default size would break all queries of the app, not only the
                        // queries that return them
                        if (c instanceof AbstractWindowedCursor windowedCursor) {
                            windowedCursor.setWindow(new CursorWindow(table,
                                    LARGE_CURSOR_WINDOW_SIZE));
                        }
                        windows[i] = fillWindows(c, table);
                    }
                }
                success = true;
                return new Rows(tables, columns, windows);
            } finally {
                if (!success) {
                    closeWindows(windows);
                }
            }
        }

        @Override
        public int describeContents() {
            return CONTENTS_FILE_DESCRIPTOR;
        }

        @Override
        public void writeToParcel(Parcel dest, int flags) {
            checkNotClosed();
            try {
                dest.writeInt(mTables.length);
                for (int i = 0; i < mTables.length; ++i) {
                    dest.writeString8(mTables[i]);
                    List<String> tableColumns = mColumns.get(i);
                    dest.writeInt(tableColumns.size());
                    for (String col : tableColumns) {
                        dest.writeString8(col);
                    }
                    CursorWindow[] tableWindows = mWindows[i];
                    dest.writeInt(tableWindows.length);
                    for (CursorWindow window : tableWindows) {
                        window.writeToParcel(dest, 0);
                    }
                }
            } finally {
                close();
            }
        }

        public static final Parcelable.Creator<Rows> CREATOR = new Parcelable.Creator<>() {
            @Override
            public Rows createFromParcel(Parcel source) {
                final int tableCount = source.readInt();
                final var tables = new String[tableCount];
                final var columns = new ArrayList<List<String>>(tableCount);
                final var windows = new CursorWindow[tableCount][];
                boolean success = false;
                try {
                    for (int i = 0; i < tableCount; ++i) {
                        tables[i] = Objects.requireNonNull(source.readString8());
                        int numCols = source.readInt();
                        var cols = new ArrayList<String>(numCols);
                        for (int colIdx = 0; colIdx < numCols; ++colIdx) {
                            cols.add(source.readString8());
                        }
                        columns.add(cols);
                        var tableWindows = new CursorWindow[source.readInt()];
                        windows[i] = tableWindows;
                        for (int j = 0; j < tableWindows.length; ++j) {
                            tableWindows[j] = CursorWindow.CREATOR.createFromParcel(source);
                        }
                    }
                    success = true;
                    return new Rows(tables, columns, windows);
                } finally {
                    if (!success) {
                        closeWindows(windows);
                    }
                }
            }

            @Override
            public Rows[] newArray(int size) {
                return new Rows[size];
            }
        };

        /**
         * Inserts the rows into the given new database, whose schema was created by
         * {@link ContactsDatabaseHelper#createScopedContactsDatabase}, and closes them. Rows that
         * were inserted when the schema was created are replaced, and triggers are dropped, as in
         * {@link #create}.
         */
        void insertInto(SQLiteDatabase db) {
            checkNotClosed();
            try {
                db.beginTransaction();
                try {
                    dropTriggers(db);
                    for (int i = 0; i < mTables.length; ++i) {
                        final String table = quote(mTables[i]);
                        db.execSQL("DELETE FROM main." + table);
                        insertRows(db, table, mColumns.get(i), mWindows[i]);
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            } finally {
                close();
            }
        }

        @Override
        public void close() {
            if (!mClosed) {
                mClosed = true;
                closeWindows(mWindows);
            }
        }

        private void checkNotClosed() {
            if (mClosed) {
                throw new IllegalStateException("closed");
            }
        }

        private static void closeWindows(CursorWindow[][] windows) {
            for (CursorWindow[] tableWindows : windows) {
                if (tableWindows == null) {
                    continue;
                }
                for (CursorWindow window : tableWindows) {
                    if (window != null) {
                        window.close();
                    }
                }
            }
        }
    }

    /**
     * Returns all rows of the given cursor as CursorWindows, which must be closed by the caller.
     */
    private static CursorWindow[] fillWindows(Cursor c, String name) {
        final var windows = new ArrayList<CursorWindow>();
        boolean success = false;
        try {
            final int count = c.getCount();
            int position = 0;
            while (position < count) {
                var window = new CursorWindow(name);
                windows.add(window);
                DatabaseUtils.cursorFillWindow(c, position, window);
                if (window.getNumRows() == 0) {
                    window.close();
                    window = new CursorWindow(name, LARGE_CURSOR_WINDOW_SIZE);
                    windows.set(windows.size() - 1, window);
                    DatabaseUtils.cursorFillWindow(c, position, window);
                    if (window.getNumRows() == 0) {
                        throw new IllegalStateException("row " + position + " of " + name
                                + " doesn't fit into a CursorWindow");
                    }
                }
                position += window.getNumRows();
            }
            success = true;
            return windows.toArray(new CursorWindow[0]);
        } finally {
            if (!success) {
                for (CursorWindow window : windows) {
                    window.close();
                }
            }
        }
    }

    private static void insertRows(SQLiteDatabase db, String quotedTable, List<String> columns,
            CursorWindow[] windows) {
        final String values = "?, ".repeat(columns.size() - 1) + "?";
        try (SQLiteStatement insert = db.compileStatement("INSERT INTO main." + quotedTable
                + " (" + joinColumns(columns) + ") VALUES (" + values + ")")) {
            for (CursorWindow window : windows) {
                final int end = window.getStartPosition() + window.getNumRows();
                for (int row = window.getStartPosition(); row < end; ++row) {
                    for (int column = 0; column < columns.size(); ++column) {
                        bind(insert, column + 1, window, row, column);
                    }
                    insert.executeInsert();
                }
            }
        }
    }

    private static void bind(SQLiteStatement statement, int index, CursorWindow window, int row,
            int column) {
        switch (window.getType(row, column)) {
            case Cursor.FIELD_TYPE_NULL:
                statement.bindNull(index);
                break;
            case Cursor.FIELD_TYPE_INTEGER:
                statement.bindLong(index, window.getLong(row, column));
                break;
            case Cursor.FIELD_TYPE_FLOAT:
                statement.bindDouble(index, window.getDouble(row, column));
                break;
            case Cursor.FIELD_TYPE_STRING:
                statement.bindString(index, window.getString(row, column));
                break;
            case Cursor.FIELD_TYPE_BLOB:
                statement.bindBlob(index, window.getBlob(row, column));
                break;
            default:
                throw new IllegalStateException("unknown type of row " + row + " column " + column);
        }
    }

    /**
     * Replaces the versions of raw contacts. The version of a raw contact is the number of changes
     * of its data rows, which includes the ones that aren't copied. Apps detect changes of
     * contacts by it: it's replaced with a checksum of the copied data rows of the raw contact,
     * which changes when one of them is inserted, updated or deleted.
     */
    private static void replaceRawContactVersions(SQLiteDatabase db) {
        // raw contacts that have no copied data rows
        db.execSQL("UPDATE main.raw_contacts SET version = 1");
        // The values of a data row, each one after its length, as one blob. The ID and the
        // version of a row (data_version) aren't enough: a row that is deleted and inserted
        // again with the same ID has both of them.
        final var values = new StringBuilder();
        for (String column : getColumns(db, "main", "data")) {
            if (values.length() != 0) {
                values.append(" || ");
            }
            values.append("quote(length(").append(column).append(")) || ':' || ifnull(")
                    .append(column).append(", '')");
        }
        final var checksum = new CRC32();
        try (Cursor c = db.rawQuery("SELECT raw_contact_id, CAST(" + values + " AS BLOB)"
                + " FROM main.data ORDER BY raw_contact_id, _id", null);
                SQLiteStatement update = db.compileStatement(
                        "UPDATE main.raw_contacts SET version = ? WHERE _id = ?")) {
            if (c instanceof AbstractWindowedCursor windowedCursor) {
                // for rows that are too large for a CursorWindow of the default size
                windowedCursor.setWindow(new CursorWindow("data", LARGE_CURSOR_WINDOW_SIZE));
            }
            boolean hasRow = c.moveToFirst();
            while (hasRow) {
                final long rawContactId = c.getLong(0);
                checksum.reset();
                do {
                    checksum.update(c.getBlob(1));
                    hasRow = c.moveToNext();
                } while (hasRow && c.getLong(0) == rawContactId);
                // a positive int that isn't the version of a raw contact without data rows
                update.bindLong(1, 2 + checksum.getValue() % (Integer.MAX_VALUE - 1));
                update.bindLong(2, rawContactId);
                update.executeUpdateDelete();
            }
        }
    }

    /** Account type of accounts in the copy whose type isn't null, see {@link #hideAccounts}. */
    @VisibleForTesting
    static final String HIDDEN_ACCOUNT_TYPE = "com.android.contacts.hidden";

    private static final String HIDDEN_ACCOUNT_NAME_PREFIX = "hidden-";
    private static final String HIDDEN_ACCOUNT_NAME_CHARS = "0123456789abcdefghijklmnopqrstuvwxyz";

    /**
     * Replaces names and types of copied accounts, which aren't accessible to the app, with
     * {@link #HIDDEN_ACCOUNT_TYPE} and with names from {@link #getHiddenAccountName}, and clears
     * their data sets. Null names and types are retained.
     * <p>
     * Lookup keys of raw contacts contain the hash of their account, see
     * {@link ContactLookupKey#getAccountHashCode}, and contacts are looked up by comparing it with
     * the hash of the account of raw contacts. Replacement names have the same hash as the names
     * that they replace, which keeps lookup keys resolvable. The hash has 12 bits and is part of
     * lookup keys, which are accessible to the app.
     * <p>
     * Selections of the app that refer to names and types of accounts are evaluated against the
     * replacement values: they can't be used for finding out the actual ones.
     */
    private static void hideAccounts(SQLiteDatabase db) {
        var accounts = new ArrayList<Object[]>();
        try (Cursor c = db.rawQuery(
                "SELECT _id, account_name, account_type, data_set FROM main.accounts", null)) {
            while (c.moveToNext()) {
                accounts.add(new Object[] {
                        c.getLong(0), c.getString(1), c.getString(2), c.getString(3) });
            }
        }
        try (SQLiteStatement update = db.compileStatement("UPDATE main.accounts"
                + " SET account_name = ?, account_type = ?, data_set = NULL WHERE _id = ?")) {
            for (Object[] account : accounts) {
                final String name = (String) account[1];
                final String type = (String) account[2];
                final String dataSet = (String) account[3];
                // see RawContacts.ACCOUNT_TYPE_AND_DATA_SET in ContactsDatabaseHelper
                final String typeAndDataSet =
                        type == null || dataSet == null ? type : type + "/" + dataSet;
                final int hashCode = ContactLookupKey.getAccountHashCode(typeAndDataSet, name);
                if (name == null) {
                    update.bindNull(1);
                } else {
                    update.bindString(1, getHiddenAccountName((Long) account[0], hashCode));
                }
                if (type == null) {
                    update.bindNull(2);
                } else {
                    update.bindString(2, HIDDEN_ACCOUNT_TYPE);
                }
                update.bindLong(3, (Long) account[0]);
                update.executeUpdateDelete();
            }
        }
    }

    /**
     * Includes the copied account ID so account filters can distinguish accounts with the same
     * 12-bit hash. A three-character suffix preserves the hash for contact lookups.
     */
    @VisibleForTesting
    static String getHiddenAccountName(long accountId, int accountHashCode) {
        final String prefix = HIDDEN_ACCOUNT_NAME_PREFIX + Long.toString(accountId, 36) + "-";
        // getAccountHashCode() is the lowest 12 bits of typeHash ^ nameHash. The hash of
        // prefix + c1 + c2 + c3 is
        // prefixHash * 31^3 + c1 * 31^2 + c2 * 31 + c3. For each c1 and c2, c3 is computed from
        // the needed lowest 12 bits, until it's one of HIDDEN_ACCOUNT_NAME_CHARS, which happens
        // for each of the 4096 hashes.
        final int nameHashCode = accountHashCode ^ HIDDEN_ACCOUNT_TYPE.hashCode();
        final String chars = HIDDEN_ACCOUNT_NAME_CHARS;
        for (int i = 0; i < chars.length(); ++i) {
            final char c1 = chars.charAt(i);
            for (int j = 0; j < chars.length(); ++j) {
                final char c2 = chars.charAt(j);
                final int c3 = (nameHashCode
                        - prefix.hashCode() * 31 * 31 * 31
                        - c1 * 31 * 31 - c2 * 31) & 0xFFF;
                if (chars.indexOf(c3) >= 0) {
                    return prefix + c1 + c2 + (char) c3;
                }
            }
        }
        throw new AssertionError(accountHashCode);
    }

    private static final String[] SCOPE_SELECTION_TABLES = {
            "temp.scope_ids",
            "temp.full_contacts",
            "temp.partial_contacts",
    };

    /**
     * Selects contacts that are visible with the given scopes into temp tables:
     * {@code scope_ids (type, id)}, {@code full_contacts (_id)} for fully visible contacts and
     * {@code partial_contacts (_id)} for partially visible contacts.
     */
    private static void selectContacts(SQLiteDatabase db, ContactScopesStorage css) {
        db.execSQL("CREATE TEMP TABLE scope_ids (type INTEGER NOT NULL, id INTEGER NOT NULL)");
        db.execSQL("CREATE TEMP TABLE full_contacts (_id INTEGER PRIMARY KEY)");
        db.execSQL("CREATE TEMP TABLE partial_contacts (_id INTEGER PRIMARY KEY)");

        try (SQLiteStatement insert =
                db.compileStatement("INSERT INTO temp.scope_ids (type, id) VALUES (?, ?)")) {
            for (int type = 0; type < ContactScope.TYPE_COUNT; ++type) {
                for (long id : css.getIds(type)) {
                    insert.bindLong(1, type);
                    insert.bindLong(2, id);
                    insert.executeInsert();
                }
            }
        }

        db.execSQL("INSERT OR IGNORE INTO temp.full_contacts (_id)"
                + " SELECT id FROM temp.scope_ids WHERE type = " + ContactScope.TYPE_CONTACT);
        // members of scoped groups
        db.execSQL("INSERT OR IGNORE INTO temp.full_contacts (_id)"
                + " SELECT rc.contact_id"
                + " FROM src.mimetypes AS m"
                + " CROSS JOIN src.data AS d ON (d.mimetype_id = m._id)"
                + " CROSS JOIN src.raw_contacts AS rc ON (rc._id = d.raw_contact_id)"
                + " WHERE m.mimetype = " + DatabaseUtils.sqlEscapeString(
                        GroupMembership.CONTENT_ITEM_TYPE)
                + " AND d.data1 IN (SELECT id FROM temp.scope_ids WHERE type = " + ContactScope.TYPE_GROUP + ")"
                // Memberships of a group are deleted with it. One that is inserted afterwards
                // doesn't make its contact visible: the ID of its group isn't checked
                + " AND d.data1 IN (SELECT _id FROM src.groups WHERE deleted = 0)"
                + " AND rc.contact_id NOT NULL");
        // contacts of scoped data rows
        db.execSQL("INSERT OR IGNORE INTO temp.partial_contacts (_id)"
                + " SELECT rc.contact_id"
                + " FROM src.data AS d"
                + " CROSS JOIN src.raw_contacts AS rc ON (rc._id = d.raw_contact_id)"
                + " WHERE " + scopedDataRows("d.")
                + " AND rc.contact_id NOT NULL");
    }

    /**
     * Copies the selected rows of the given table. Columns are matched by name, since the order of
     * columns of an upgraded contacts database can differ from the order of columns of a new one.
     */
    private static void copyRows(SQLiteDatabase db, CopiedTable table) {
        final List<String> columns = getColumns(db, "main", table.name);
        final HashSet<String> sourceColumns = new HashSet<>(getColumns(db, "src", table.name));
        if (columns.isEmpty() || sourceColumns.isEmpty()) {
            throw new IllegalStateException("missing table " + table.name);
        }
        for (String column : table.clearedColumns) {
            if (!columns.contains(column)) {
                throw new IllegalStateException("missing column " + table.name + "." + column);
            }
        }

        final String name = quote(table.name);
        var insertedColumns = new ArrayList<String>();
        var selectedValues = new ArrayList<String>();
        if (hasRowid(db, table.name)) {
            insertedColumns.add(ROWID);
            selectedValues.add(name + "." + ROWID);
        }
        for (String column : columns) {
            if (sourceColumns.contains(column) && !table.clearedColumns.contains(column)) {
                insertedColumns.add(quote(column));
                selectedValues.add(name + "." + quote(column));
            }
        }

        // remove rows that might have been inserted when the schema was created
        db.execSQL("DELETE FROM main." + name);
        db.execSQL("INSERT INTO main." + name + " (" + String.join(", ", insertedColumns) + ")"
                + " SELECT " + String.join(", ", selectedValues)
                + " FROM src." + name + " AS " + name
                + " WHERE " + table.rowSelection);
    }

    /**
     * Returns the names of columns of the given table that can be inserted into, or an empty list
     * if the table doesn't exist.
     */
    private static List<String> getColumns(SQLiteDatabase db, String schema, String table) {
        var res = new ArrayList<String>();
        try (Cursor c = db.rawQuery("PRAGMA " + schema + ".table_xinfo("
                + DatabaseUtils.sqlEscapeString(table) + ")", null)) {
            final int nameIdx = c.getColumnIndexOrThrow("name");
            final int hiddenIdx = c.getColumnIndexOrThrow("hidden");
            while (c.moveToNext()) {
                // skip hidden columns of virtual tables and generated columns
                if (c.getInt(hiddenIdx) == 0) {
                    res.add(c.getString(nameIdx));
                }
            }
        }
        return res;
    }

    private static boolean hasRowid(SQLiteDatabase db, String table) {
        try (Cursor c = db.rawQuery("PRAGMA main.table_list("
                + DatabaseUtils.sqlEscapeString(table) + ")", null)) {
            if (!c.moveToFirst()) {
                throw new IllegalStateException("missing table " + table);
            }
            return c.getInt(c.getColumnIndexOrThrow("wr")) == 0;
        }
    }

    private static void dropTriggers(SQLiteDatabase db) {
        var triggers = new ArrayList<String>();
        try (Cursor c = db.rawQuery(
                "SELECT name FROM main.sqlite_master WHERE type = 'trigger'", null)) {
            while (c.moveToNext()) {
                triggers.add(c.getString(0));
            }
        }
        for (String trigger : triggers) {
            db.execSQL("DROP TRIGGER main." + quote(trigger));
        }
    }

    private static void checkIsolation(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("PRAGMA database_list", null)) {
            final int nameIdx = c.getColumnIndexOrThrow("name");
            while (c.moveToNext()) {
                String name = c.getString(nameIdx);
                if (!"main".equals(name) && !"temp".equals(name)) {
                    throw new IllegalStateException("unexpected attached database " + name);
                }
            }
        }
        if (DatabaseUtils.longForQuery(db, "SELECT count(*) FROM temp.sqlite_master", null) != 0) {
            throw new IllegalStateException("unexpected temp schema objects");
        }
        if (DatabaseUtils.longForQuery(db,
                "SELECT count(*) FROM main.sqlite_master WHERE type = 'trigger'", null) != 0) {
            throw new IllegalStateException("unexpected triggers");
        }
    }

    private static String quote(String identifier) {
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }

    // Isn't quoted: a quoted identifier that doesn't match a column name can be interpreted as a
    // string literal.
    private static final String ROWID = "rowid";

    private static String joinColumns(List<String> columns) {
        var b = new StringBuilder();
        for (String column : columns) {
            if (!b.isEmpty()) {
                b.append(", ");
            }
            b.append(column.equals(ROWID) ? ROWID : quote(column));
        }
        return b.toString();
    }
}
