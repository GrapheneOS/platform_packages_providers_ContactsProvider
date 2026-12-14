package com.android.providers.contacts;

import android.Manifest;
import android.annotation.Nullable;
import android.content.ContentProvider;
import android.content.IContentProvider;
import android.content.pm.GosPackageState;
import android.content.pm.GosPackageStateFlag;
import android.database.ContentObserver;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.ext.cscopes.ContactScopesApi;
import android.ext.cscopes.ContactScopesStorage;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IRemoteCallback;
import android.os.LocaleList;
import android.os.RemoteCallback;
import android.os.RemoteException;
import android.provider.ContactsContract;
import android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState;
import android.util.SparseArray;

import com.android.internal.annotations.GuardedBy;
import com.android.internal.app.RedirectedContentProvider;
import com.android.providers.contacts.util.UserUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Provider that apps that have Contact Scopes enabled access instead of ContactsProvider2, see
 * ContactScopes in frameworks/base.
 * <p>
 * Queries of these apps are handled in their own processes, by
 * {@link ClientScopedContactsProvider}, which is loaded from this APK. This provider makes its
 * data: a {@link ScopedContactsDatabase} for the contact scopes of the app, see
 * {@link #METHOD_GET_SCOPED_DATABASE}. Queries that reach this provider return null.
 */
public class ScopedContactsProvider extends RedirectedContentProvider {

    /**
     * Returns the data of {@link ClientScopedContactsProvider} for the calling app.
     * <p>
     * Argument: {@link #KEY_VERSION} of the data that the caller has, or null. Result:
     * {@link #KEY_VERSION} of the current data, and, if it differs from the argument,
     * {@link #KEY_SCOPED_DATABASE_CONTEXT}: a {@link ScopedDatabaseContext}.
     * <p>
     * Extras: {@link #KEY_CHANGE_CALLBACK}.
     */
    static final String METHOD_GET_SCOPED_DATABASE = "get_scoped_database";
    static final String KEY_VERSION = "version";
    static final String KEY_SCOPED_DATABASE_CONTEXT = "scoped_db_context";
    /**
     * RemoteCallback of the calling app that is called when the contacts database changes, for as
     * long as its process exists and it has Contact Scopes enabled, optional.
     */
    static final String KEY_CHANGE_CALLBACK = "change_callback";


    /** Callback of a process of an app, see {@link #KEY_CHANGE_CALLBACK}. */
    private final class ChangeCallback implements IBinder.DeathRecipient {
        final int mPid;
        final String mPackageName;
        final IRemoteCallback mCallback;

        ChangeCallback(int pid, String packageName, IRemoteCallback callback) {
            mPid = pid;
            mPackageName = packageName;
            mCallback = callback;
        }

        @Override
        public void binderDied() {
            synchronized (mChangeCallbacks) {
                if (mChangeCallbacks.get(mPid) == this) {
                    mChangeCallbacks.remove(mPid);
                }
            }
        }
    }

    // By the PID of the process of the app: a process can register one callback
    @GuardedBy("mChangeCallbacks")
    private final SparseArray<ChangeCallback> mChangeCallbacks = new SparseArray<>();

    // distinguishes data versions of different instances, which have independent data_version
    // values
    private final String mInstanceId = UUID.randomUUID().toString();

    private final Object mDataVersionLock = new Object();

    // Never closed: data_version values are comparable only within the same connection
    @GuardedBy("mDataVersionLock")
    private SQLiteDatabase mDataVersionDb;

    @Override
    public boolean onCreate() {
        TAG = "ScopedContactsProvider";
        authorityOverride = ContactsContract.AUTHORITY;

        super.onCreate();

        // Apps that have Contact Scopes enabled can't register content observers for the contacts
        // authority, see ContactScopes in frameworks/base. Changes of the contacts database are
        // announced to the callbacks that they pass to METHOD_GET_SCOPED_DATABASE instead. This
        // reveals only that the contacts database changed, as did content observers of cursors
        // that were returned by this provider before queries were moved to the processes of the
        // apps. Changes aren't announced through the authority of this provider: apps that
        // don't have Contact Scopes enabled are able to register content observers for it.
        requireContext().getContentResolver().registerContentObserver(
                ContactsContract.AUTHORITY_URI, true, new ContentObserver(null) {
                    @Override
                    public void onChange(boolean selfChange) {
                        notifyChangeCallbacks();
                    }
                });
        return true;
    }

    private void registerChangeCallback(IRemoteCallback callback, String packageName) {
        final int pid = Binder.getCallingPid();
        synchronized (mChangeCallbacks) {
            final ChangeCallback registered = mChangeCallbacks.get(pid);
            if (registered != null) {
                if (registered.mCallback.asBinder().equals(callback.asBinder())) {
                    return;
                }
                registered.mCallback.asBinder().unlinkToDeath(registered, 0);
                mChangeCallbacks.remove(pid);
            }
            final var changeCallback = new ChangeCallback(pid, packageName, callback);
            try {
                callback.asBinder().linkToDeath(changeCallback, 0);
            } catch (RemoteException e) {
                // the process of the app died
                return;
            }
            mChangeCallbacks.put(pid, changeCallback);
        }
    }

    private void notifyChangeCallbacks() {
        final ChangeCallback[] callbacks;
        synchronized (mChangeCallbacks) {
            callbacks = new ChangeCallback[mChangeCallbacks.size()];
            for (int i = 0; i < callbacks.length; ++i) {
                callbacks[i] = mChangeCallbacks.valueAt(i);
            }
        }
        for (ChangeCallback callback : callbacks) {
            // Contact Scopes might have been disabled since the callback was registered
            if (!GosPackageState.get(callback.mPackageName, requireContext().getUser())
                    .hasFlag(GosPackageStateFlag.CONTACT_SCOPES_ENABLED)) {
                continue;
            }
            try {
                callback.mCallback.sendResult(null);
            } catch (RemoteException e) {
                // the process of the app died, the callback is removed by binderDied()
            }
        }
    }

    private volatile ContactsProvider2 cachedProvider;

    ContactsProvider2 provider() {
        ContactsProvider2 res = cachedProvider;
        if (res != null) {
            return res;
        }
        synchronized (this) {
            res = cachedProvider;
            if (res != null) {
                return res;
            }
            IContentProvider iprovider = requireContext().getContentResolver().acquireProvider(ContactsContract.AUTHORITY);
            res = (ContactsProvider2) ContentProvider.coerceToLocalContentProvider(iprovider);
            cachedProvider = res;
            return res;
        }
    }

    private static void checkAccess(GosPackageState ps) {
        boolean canAccess = ps.hasFlag(GosPackageStateFlag.CONTACT_SCOPES_ENABLED);
        if (!canAccess) {
            throw new SecurityException();
        }
    }

    private GosPackageState getCallerGosPackageState() {
        return GosPackageState.get(Objects.requireNonNull(getCallingPackage()), requireContext().getUser());
    }

    @Override
    public Cursor queryInner(Uri uri, @Nullable String[] projection, @Nullable String selection,
                             @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        checkAccess(getCallerGosPackageState());
        // Queries are handled by ClientScopedContactsProvider, in the process of the app. Running
        // them here would give their projection, selection and sort order, which are supplied by
        // the app, access to all data of the contacts database. They reach this provider if
        // they aren't passed to ClientScopedContactsProvider, e.g. queries of the contacts of
        // another user, see ContactScopes.maybeGetClientProvider() in frameworks/base: an empty
        // result would look like there are no contacts.
        return null;
    }

    private Bundle getScopedDatabase(@Nullable String callerVersion, @Nullable Bundle extras) {
        final GosPackageState ps = getCallerGosPackageState();
        checkAccess(ps);
        final RemoteCallback changeCallback = extras == null ? null
                : extras.getParcelable(KEY_CHANGE_CALLBACK, RemoteCallback.class);
        if (changeCallback != null) {
            registerChangeCallback(changeCallback.getInterface(), getCallingPackage());
        }
        final ContactsProvider2 cp2 = provider();
        // depends on the target SDK of the app, which is determined from the calling identity
        final boolean restrictDataColumns = cp2.isDataProjectionRestricted();

        final long token = Binder.clearCallingIdentity();
        try {
            final ContactsDatabaseHelper dbHelper = cp2.getDatabaseHelper();
            // contacts of the parent profile aren't covered by Contact Scopes
            final boolean noContacts = cp2.isContactSharingEnabledForCloneProfile()
                    && UserUtils.shouldUseParentsContacts(requireContext());
            final String countryIso = dbHelper.getCurrentCountryIso();

            LocaleList locales = LocaleList.getDefault();
            Locale primaryLocale = Locale.getDefault();

            // The data version is read before the copy is made: if the contacts database is
            // modified while the copy is being made, the copy is replaced when it's used next time
            // Hashed: the data version counts the changes of the contacts database, and the hash
            // of the contact scopes could be used for finding out their IDs. The instance ID
            // isn't known to apps.
            final String version = sha256(String.join(",", mInstanceId,
                    Long.toString(getDataVersion(dbHelper)), sha256(ps.contactScopes),
                    Boolean.toString(noContacts), String.valueOf(countryIso),
                    Boolean.toString(restrictDataColumns), locales.toLanguageTags(), primaryLocale.toLanguageTag())
                    .getBytes(StandardCharsets.UTF_8));

            final var res = new Bundle();
            res.putString(KEY_VERSION, version);
            if (version.equals(callerVersion)) {
                return res;
            }

            ContactScopesStorage css = noContacts ? ContactScopesStorage.createEmpty()
                    : ContactScopesStorage.deserialize(ps);
            var sdc = new ScopedDatabaseContext();
            try (SQLiteDatabase db = ScopedContactsDatabase.create(
                    dbHelper.getReadableDatabase().getPath(),
                    dbHelper::createScopedContactsDatabase, css)) {
                sdc.rows = ScopedContactsDatabase.Rows.read(db);
            }
            sdc.countryIso = countryIso;
            sdc.locales = locales;
            sdc.primaryLocale = primaryLocale;
            sdc.restrictDataColumns = restrictDataColumns;
            // Clone profiles can need an empty copy even when grants are configured.
            sdc.hasNoScopes = ContactScopesStorage.isEmpty(ps);

            res.putParcelable(KEY_SCOPED_DATABASE_CONTEXT, sdc);

            return res;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    /**
     * Returns the value of {@code PRAGMA data_version} for a dedicated connection to the contacts
     * database, which changes when another connection commits a change to the database.
     */
    private long getDataVersion(ContactsDatabaseHelper dbHelper) {
        synchronized (mDataVersionLock) {
            if (mDataVersionDb == null) {
                mDataVersionDb = SQLiteDatabase.openDatabase(
                        dbHelper.getReadableDatabase().getPath(), null,
                        SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            }
            return DatabaseUtils.longForQuery(mDataVersionDb, "PRAGMA data_version", null);
        }
    }

    private static String sha256(@Nullable byte[] data) {
        if (data == null) {
            return "";
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static Uri getUri(Uri base, long id) {
        Uri.Builder b = base.buildUpon();
        b.appendPath(Long.toString(id));
        return b.build();
    }

    private void checkContactScopesUiCaller() {
        // UI is implemented in PermissionController
        requireContext().enforceCallingPermission(Manifest.permission.GRANT_RUNTIME_PERMISSIONS, null);
    }

    @Nullable
    @Override
    public Bundle call(String method, @Nullable String arg, @Nullable Bundle extras) {
        Bundle superRes = super.call(method, arg, extras);

        switch (method) {
            case ContactsContract.RawContacts.DefaultAccount.QUERY_DEFAULT_ACCOUNT_FOR_NEW_CONTACTS_METHOD: {
                var res = new Bundle();
                res.putInt(ContactsContract.RawContacts.DefaultAccount.KEY_DEFAULT_ACCOUNT_STATE,
                        DefaultAccountAndState.DEFAULT_ACCOUNT_STATE_LOCAL);
                return res;
            }
            case ContactScopesApi.METHOD_GET_IDS_FROM_URIS: {
                checkContactScopesUiCaller();
                Uri[] uris = extras.getParcelableArray(ContactScopesApi.KEY_URIS, Uri.class);
                return Binder.withCleanCallingIdentity(() ->
                        ContactScopesUiHelper.getIdsFromUris(this, uris));
            }
            case ContactScopesApi.METHOD_GET_VIEW_MODEL: {
                checkContactScopesUiCaller();
                return Binder.withCleanCallingIdentity(() ->
                        ContactScopesUiHelper.getAppScopesViewModel(this, arg));
            }
            case ContactScopesApi.METHOD_GET_GROUPS: {
                checkContactScopesUiCaller();
                return Binder.withCleanCallingIdentity(() ->
                        ContactScopesUiHelper.getGroups(this));
            }
            case METHOD_GET_SCOPED_DATABASE:
                return getScopedDatabase(arg, extras);
        }

        return superRes;
    }
}
