package com.android.providers.contacts;

import static com.android.providers.contacts.ContactsProvider2.*;

import android.annotation.Nullable;
import android.content.AttributionSource;
import android.content.ContentProvider;
import android.content.ContentProviderClient;
import android.content.ContentValues;
import android.content.Context;
import android.content.PermissionChecker;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.ext.cscopes.ContactScopesApi;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteCallback;
import android.os.RemoteException;
import android.provider.BaseColumns;
import android.provider.ContactsContract;
import android.util.Log;

import com.android.internal.annotations.GuardedBy;
import com.android.internal.annotations.VisibleForTesting;
import com.android.internal.app.ContactScopes;
import com.android.providers.contacts.util.LogUtils;

import java.util.List;
import java.util.Objects;

/**
 * Provider of {@link ContactsContract#AUTHORITY} in the process of an app that has Contact Scopes
 * enabled.
 * <p>
 * It's loaded from the ContactsProvider APK into the process of the app by ContactScopes in
 * frameworks/base, similarly to how WebView is loaded, and is attached with the ApplicationInfo of
 * ContactsProvider. Its code can use non-SDK APIs in the same way as in the ContactsProvider
 * process, since ART assigns the platform domain to the ContactsProvider APK on the system image.
 * <p>
 * Queries are handled by a {@link ClientContactsProvider2}, whose database is a
 * {@link ScopedContactsDatabase} for the contact scopes of the app, which is made by
 * {@link ScopedContactsProvider} in the ContactsProvider process. Their projection, selection and
 * sort order are supplied by the app, and are run with the privileges of the app, against data that
 * the app is allowed to access. The version of the data is checked before each query, the data is
 * reloaded when the contacts database or the contact scopes of the app change. The process of the
 * app is stopped if the call that requests the data fails, see {@link #stopProcess}. Queries return
 * null if ScopedContactsProvider isn't available or the data that it returned can't be loaded: an
 * empty result would look like there are no contacts.
 * <p>
 * Writes aren't supported, as in {@link ScopedContactsProvider}. Calls and MIME type queries are
 * forwarded to it.
 * <p>
 * The connection to ScopedContactsProvider is stable and is kept, see {@link #mScopedProvider}.
 */
public final class ClientScopedContactsProvider extends ContentProvider {
    private static final String TAG = "ClientScopedContactsProvider";

    private static final Uri SCOPED_PROVIDER_URI =
            Uri.parse("content://" + ContactScopesApi.SCOPED_CONTACTS_PROVIDER_AUTHORITY);

    /** Source of the data, see {@link ScopedContactsProvider#METHOD_GET_SCOPED_DATABASE}. */
    @VisibleForTesting
    interface DataSource {
        Bundle getScopedDatabase(@Nullable String version);
    }

    @Nullable
    private final DataSource mDataSource;

    // ApplicationInfo of ContactsProvider
    private ApplicationInfo mProviderAppInfo;

    private final Object mLock = new Object();

    @GuardedBy("mLock")
    private ClientProviderContext mProviderContext;

    @GuardedBy("mLock")
    private ClientContactsProvider2 mProvider;

    @GuardedBy("mLock")
    private String mVersion;

    @GuardedBy("mLock")
    private boolean mRestrictDataColumns;

    private final Object mScopedProviderLock = new Object();

    /**
     * Stable connection to {@link ScopedContactsProvider}, which is acquired by the first call
     * to it and isn't released. It keeps the ContactsProvider process alive for as long as this
     * process uses it, and the system kills this process if the ContactsProvider process dies,
     * unless it's persistent. ScopedContactsProvider keeps {@link #mChangeCallback} in memory: a
     * process that outlives the ContactsProvider process wouldn't be notified about changes of
     * the contacts database until its next query.
     */
    @GuardedBy("mScopedProviderLock")
    private ContentProviderClient mScopedProvider;

    /**
     * Stops this process, see {@link #stopProcess}. Tests replace it.
     */
    @VisibleForTesting
    Runnable mStopProcess = () -> {
        Process.killProcess(Process.myPid());
        System.exit(10);
    };

    /**
     * Called by ScopedContactsProvider when the contacts database changes, see
     * {@link ScopedContactsProvider#KEY_CHANGE_CALLBACK}. Content observers of the app for
     * contacts URIs can't be registered, see ContactScopes in frameworks/base, which notifies
     * them instead.
     */
    private final RemoteCallback mChangeCallback =
            new RemoteCallback(result -> ContactScopes.notifyContentObservers());

    /** Used by ContactScopes in frameworks/base, in the process of the app. */
    public ClientScopedContactsProvider() {
        mDataSource = null;
        // Statsd events of queries would be reported by the app. The ContactsProvider code that
        // is loaded into the process of the app is used only by this provider.
        LogUtils.setLoggingEnabled(false);
    }

    @VisibleForTesting
    ClientScopedContactsProvider(DataSource dataSource) {
        mDataSource = dataSource;
    }

    @Override
    public void attachInfo(Context context, ProviderInfo info) {
        mProviderAppInfo = Objects.requireNonNull(info.applicationInfo);
        super.attachInfo(context, info);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    /**
     * This provider is reachable only from the process of the app, which is allowed to access its
     * data. The calling identity isn't the identity of the app when the app uses this provider
     * while it handles an incoming binder transaction, e.g. in one of its services or providers,
     * unlike for calls to a provider in another process, which are made with the identity of the
     * app.
     */
    @Override
    protected int enforceReadPermissionInner(Uri uri, AttributionSource attributionSource) {
        return PermissionChecker.PERMISSION_GRANTED;
    }

    /** See {@link #enforceReadPermissionInner}. Writes aren't supported. */
    @Override
    protected int enforceWritePermissionInner(Uri uri, AttributionSource attributionSource) {
        return PermissionChecker.PERMISSION_GRANTED;
    }

    @Override
    public Cursor query(Uri uri, @Nullable String[] projection, @Nullable String selection,
            @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        // ContactsProvider2 uses the calling identity, e.g. for checking the user of the caller,
        // see enforceReadPermissionInner()
        final long token = Binder.clearCallingIdentity();
        try {
            return queryInner(uri, projection, selection, selectionArgs, sortOrder);
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    @Nullable
    private Cursor queryInner(Uri uri, @Nullable String[] projection, @Nullable String selection,
            @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        synchronized (mLock) {
            final ClientContactsProvider2 provider;
            try {
                provider = updateProvider();
            } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
                // e.g. ScopedContactsProvider isn't available. Errors would be thrown to the app,
                // which doesn't expect them from a query: a provider in another process can't
                // throw them
                Log.e(TAG, "unable to load data", e);
                return null;
            }

            if (!isSupportedUriMatch(sUriMatcher.match(uri))
                    // remote directories aren't covered by Contact Scopes
                    || isRemoteDirectoryQuery(uri)) {
                return createEmptyResult(uri, projection, sortOrder);
            }
            try (Cursor c = provider.query(uri, projection, selection, selectionArgs, sortOrder,
                    mRestrictDataColumns)) {
                // A copy is returned, the database of the provider is closed when the data is
                // reloaded
                return copyResult(c);
            }
        }
    }

    // Keep the count shape of the corresponding local query, including for enterprise filters.
    private static boolean isGroupedQuery(Uri uri) {
        return switch (sUriMatcher.match(uri)) {
            case GROUPS_SUMMARY, CONTACTS_FREQUENT, PHONES_FILTER, CALLABLES_FILTER, EMAILS_FILTER,
                    PHONES_FILTER_ENTERPRISE, CALLABLES_FILTER_ENTERPRISE,
                    EMAILS_FILTER_ENTERPRISE -> true;
            case PHONES, PHONES_ENTERPRISE, CALLABLES, EMAILS, POSTALS ->
                    readBooleanQueryParameter(uri, ContactsContract.REMOVE_DUPLICATE_ENTRIES, false);
            default -> false;
        };
    }

    /**
     * Returns the result of a query that isn't covered by Contact Scopes: no rows, or a row with
     * a count of 0 for an ungrouped count or no grants. It's null if the projection is null and
     * the columns of the URI aren't known, see {@link ContactsProvider2#createEmptyCursor}.
     */
    @GuardedBy("mLock")
    @Nullable
    private Cursor createEmptyResult(Uri uri, @Nullable String[] projection,
            @Nullable String sortOrder) {
        if (projection != null && projection.length == 1
                && BaseColumns._COUNT.equals(projection[0])
                // the limit of the query applies to the count row
                && !"0".equals(getLimit(uri))
                // Preserve the empty-scope count result even for per-group counts.
                && (mProvider.hasNoScopes || !isGroupedQuery(uri))) {
            // A count query returns a row for an empty result too, see
            // ContactsProvider2.doQuery(): apps read the count without checking for it
            final var res = new MatrixCursor(projection, 1);
            res.addRow(new Object[] { 0 });
            return res;
        }
        return createEmptyCursor(uri, projection, mRestrictDataColumns);
    }

    /** Reloads the data if it changed, and returns the provider that has the current data. */
    @GuardedBy("mLock")
    private ClientContactsProvider2 updateProvider() {
        // made before the data is received: nothing fails between unparcelling the rows of the
        // data and create(), which closes them
        final ClientProviderContext context = getProviderContext();
        final Bundle data = getScopedDatabase();
        data.setClassLoader(ScopedDatabaseContext.class.getClassLoader());
        final String version = Objects.requireNonNull(
                data.getString(ScopedContactsProvider.KEY_VERSION));
        ScopedDatabaseContext sdc = data.getParcelable(
                ScopedContactsProvider.KEY_SCOPED_DATABASE_CONTEXT, ScopedDatabaseContext.class);
        if (sdc == null) {
            if (mProvider == null || !version.equals(mVersion)) {
                throw new IllegalStateException("data couldn't be loaded");
            }
            return mProvider;
        }

        final ClientContactsProvider2 provider = ClientContactsProvider2.create(context, sdc);

        if (mProvider != null) {
            mProvider.destroy();
        }
        mProvider = provider;
        mVersion = version;
        mRestrictDataColumns = sdc.restrictDataColumns;
        return provider;
    }

    /**
     * Requests the data if its version differs from the version of the loaded data.
     */
    @GuardedBy("mLock")
    private Bundle getScopedDatabase() {
        final String version = mVersion;
        if (mDataSource != null) {
            return mDataSource.getScopedDatabase(version);
        }
        // passed with each call, ScopedContactsProvider registers it once
        final var extras = new Bundle();
        extras.putParcelable(ScopedContactsProvider.KEY_CHANGE_CALLBACK, mChangeCallback);
        final ContentProviderClient provider = getScopedProvider();
        final Bundle data;
        try {
            data = provider.call(ScopedContactsProvider.METHOD_GET_SCOPED_DATABASE, version,
                    extras);
        } catch (RemoteException | RuntimeException e) {
            // a RuntimeException is thrown by ScopedContactsProvider, e.g. if it's unable to
            // make the copy
            throw stopProcess(e);
        }
        if (data == null) {
            throw stopProcess(new IllegalStateException("no data"));
        }
        return data;
    }

    /**
     * Returns {@link #mScopedProvider}.
     *
     * @throws IllegalStateException if ScopedContactsProvider isn't available, e.g. before the
     * user is unlocked. The call isn't made, and the process isn't stopped: ContactsProvider
     * isn't available to apps that don't use Contact Scopes either.
     */
    private ContentProviderClient getScopedProvider() {
        synchronized (mScopedProviderLock) {
            if (mScopedProvider == null) {
                mScopedProvider = requireContext().getContentResolver()
                        .acquireContentProviderClient(SCOPED_PROVIDER_URI);
                if (mScopedProvider == null) {
                    throw new IllegalStateException("ScopedContactsProvider isn't available");
                }
            }
            return mScopedProvider;
        }
    }

    /**
     * Stops this process after a call to {@link ScopedContactsProvider} that failed, which it
     * does if the ContactsProvider process died. The call isn't made again, and
     * {@link #mScopedProvider} isn't replaced.
     *
     * @return an exception for the caller to throw: tests don't stop the process
     */
    private RuntimeException stopProcess(Exception failure) {
        Log.e(TAG, "call to ScopedContactsProvider failed, stopping the process", failure);
        mStopProcess.run();
        return new IllegalStateException(failure);
    }

    @GuardedBy("mLock")
    private ClientProviderContext getProviderContext() {
        if (mProviderContext == null) {
            final Context base;
            try {
                // provides the resources of ContactsProvider, its code is loaded by ContactScopes
                base = requireContext().createApplicationContext(mProviderAppInfo, 0);
            } catch (PackageManager.NameNotFoundException e) {
                throw new IllegalStateException(e);
            }
            mProviderContext = new ClientProviderContext(base);
        }
        return mProviderContext;
    }

    // see ContactsProvider2.queryDirectoryIfNecessary()
    private static boolean isRemoteDirectoryQuery(Uri uri) {
        String directory = getQueryParameter(uri, ContactsContract.DIRECTORY_PARAM_KEY);
        return directory != null && !directory.equals("0") && !directory.equals("1")
                && isDirectoryParamValid(uri);
    }

    /**
     * Returns whether URIs with the given {@link ContactsProvider2#sUriMatcher} match are
     * supported by this provider. Queries of other URIs return an empty result, see
     * {@link #createEmptyResult}: they aren't covered by Contact Scopes.
     */
    static boolean isSupportedUriMatch(int match) {
        // see ContactsProvider2.queryLocal()
        switch (match) {
            // setTablesAndProjectionMapForContacts()
            case CONTACTS:
            case CONTACTS_ID:
            case CONTACTS_LOOKUP:
            case CONTACTS_LOOKUP_ID:
            case CONTACTS_FILTER:

            // setTablesAndProjectionMapForData()
            case CONTACTS_LOOKUP_DATA:
            case CONTACTS_LOOKUP_ID_DATA:
            case CONTACTS_LOOKUP_PHOTO:
            case CONTACTS_LOOKUP_ID_PHOTO:
            case CONTACTS_ID_DATA:
            case PHONES:
            case PHONES_ID:
            case CALLABLES:
            case CALLABLES_ID:
            case PHONES_FILTER:
            case CALLABLES_FILTER:
            case EMAILS:
            case EMAILS_ID:
            case EMAILS_LOOKUP:
            case EMAILS_FILTER:
            case CONTACTABLES:
            case CONTACTABLES_FILTER:
            case POSTALS:
            case POSTALS_ID:
            case RAW_CONTACTS_ID_DATA:
            case DATA:
            case DATA_ID:

            // setTablesAndProjectionMapForEntities()
            case CONTACTS_ID_ENTITIES:
            case CONTACTS_LOOKUP_ENTITIES:
            case CONTACTS_LOOKUP_ID_ENTITIES:
            // setTablesAndProjectionMapForRawEntities()
            case RAW_CONTACT_ENTITIES:
            case RAW_CONTACT_ID_ENTITY:

            // setTablesAndProjectionMapForRawContacts()
            case RAW_CONTACTS:
            case RAW_CONTACTS_ID:
                return true;

            default:
                return false;
        }
    }

    /**
     * Returns whether values of the given column are removed from query results: columns whose
     * actual values the copy doesn't contain, since they are cleared or are derived from cleared
     * columns, and source IDs, which the copy retains only for fully visible contacts, as part
     * of their lookup keys.
     * <p>
     * Names and types of accounts are returned: the copy contains synthetic values, see
     * {@link ScopedContactsDatabase}. Returning them keeps query results consistent with
     * selections, which are evaluated against them, e.g. for apps that select contacts by the
     * names of accounts that they read from query results.
     */
    private static boolean isRemovedColumn(String column) {
        switch (column) {
            case ContactsContract.RawContacts.SOURCE_ID:
            case ContactsContract.RawContacts.SYNC1:
            case ContactsContract.RawContacts.SYNC2:
            case ContactsContract.RawContacts.SYNC3:
            case ContactsContract.RawContacts.SYNC4:
            case ContactsContract.Data.SYNC1:
            case ContactsContract.Data.SYNC2:
            case ContactsContract.Data.SYNC3:
            case ContactsContract.Data.SYNC4:
            case ContactsContract.Data.PHOTO_FILE_ID:
            case ContactsContract.Data.PHOTO_ID:
            case ContactsContract.Data.PHOTO_THUMBNAIL_URI:
            case ContactsContract.Data.PHOTO_URI:
                return true;
            default:
                return false;
        }
    }

    /**
     * Returns a copy of the given query result, without the values of
     * {@link #isRemovedColumn removed columns}.
     */
    @Nullable
    private Cursor copyResult(@Nullable Cursor c) {
        if (c == null) {
            return null;
        }
        final String[] columnNames = c.getColumnNames();
        final int columnCount = columnNames.length;
        final boolean[] removedColumns = new boolean[columnCount];
        for (int i = 0; i < columnCount; ++i) {
            removedColumns[i] = isRemovedColumn(columnNames[i]);
        }

        final var res = new MatrixCursor(columnNames, c.getCount());
        final var row = new Object[columnCount];
        while (c.moveToNext()) {
            for (int i = 0; i < columnCount; ++i) {
                row[i] = removedColumns[i] ? null : getValue(c, i);
            }
            res.addRow(row);
        }

        final List<Uri> notificationUris = c.getNotificationUris();
        if (notificationUris != null) {
            // Content observers for contacts URIs are notified by ContactScopes in frameworks/base,
            // see mChangeCallback
            res.setNotificationUris(getContext().getContentResolver(), notificationUris);
        }
        res.setExtras(new Bundle(c.getExtras()));
        return res;
    }

    @Nullable
    private static Object getValue(Cursor c, int column) {
        switch (c.getType(column)) {
            case Cursor.FIELD_TYPE_INTEGER:
                return c.getLong(column);
            case Cursor.FIELD_TYPE_FLOAT:
                return c.getDouble(column);
            case Cursor.FIELD_TYPE_STRING:
                return c.getString(column);
            case Cursor.FIELD_TYPE_BLOB:
                return c.getBlob(column);
            case Cursor.FIELD_TYPE_NULL:
            default:
                return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        // MIME types of contacts URIs are available without permissions, see
        // RedirectedContentProvider.getType()
        return getContext().getContentResolver().getType(
                uri.buildUpon().authority(ContactScopesApi.SCOPED_CONTACTS_PROVIDER_AUTHORITY)
                        .build());
    }

    @Override
    public Uri insert(Uri uri, @Nullable ContentValues values) {
        // writes aren't supported, see RedirectedContentProvider.insert()
        return null;
    }

    @Override
    public int update(Uri uri, @Nullable ContentValues values, @Nullable String selection,
            @Nullable String[] selectionArgs) {
        return 0;
    }

    @Override
    public int delete(Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }

    @Nullable
    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) {
        // Files (photos and vCards) aren't supported, see RedirectedContentProvider.openFile().
        // ContentProvider.openFile() throws FileNotFoundException
        return null;
    }

    @Nullable
    @Override
    public Bundle call(String method, @Nullable String arg, @Nullable Bundle extras) {
        try {
            // A RuntimeException that ScopedContactsProvider throws is thrown to the app, as
            // the ones of ContactsProvider are
            return getScopedProvider().call(method, arg, extras);
        } catch (RemoteException e) {
            throw stopProcess(e);
        }
    }
}
