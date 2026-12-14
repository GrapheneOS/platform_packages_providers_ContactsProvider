package com.android.providers.contacts;

import static android.Manifest.permission.READ_CONTACTS;
import static android.content.pm.PackageManager.PERMISSION_DENIED;
import static android.content.pm.PackageManager.PERMISSION_GRANTED;

import android.annotation.Nullable;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.IContentProvider;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Process;
import android.util.ArrayMap;
import android.util.ArraySet;

import com.android.internal.annotations.GuardedBy;

import java.io.File;
import java.util.Map;
import java.util.Set;

/**
 * Context of {@link ClientContactsProvider2}, which runs in the process of an app that has Contact
 * Scopes enabled, see {@link ClientScopedContactsProvider}. Its base context is a context of the
 * ContactsProvider package, which provides its resources.
 * <p>
 * The process has the identity and the permissions of the app. ContactsProvider2 must not act on
 * behalf of the app beyond handling its queries, and access to the file system, content providers,
 * broadcasts and system services would either fail or use data of the app. This context stubs them
 * out, in a way that is sufficient for handling queries:
 * <ul>
 * <li>content providers aren't available. Settings uses the settings provider that it acquired
 * first in the process, so it returns default values only if the app hasn't read settings of the
 * same table, and reads them with the identity of the app otherwise. The settings that
 * ContactsProvider2 reads (the aggregator and WAL settings) don't affect queries.
 * <li>broadcast receivers aren't registered
 * <li>system services aren't available
 * <li>files aren't accessible, and shared preferences are kept in memory
 * </ul>
 * Permissions are checked as if the caller doesn't hold any permissions, and as if this context
 * holds only READ_CONTACTS, for its own database, which contains only the data that is accessible
 * to the app. As a result:
 * <ul>
 * <li>ContactsProvider2 doesn't enforce strict SQL checks for queries, since
 * {@link #checkCallingOrSelfPermission} grants READ_CONTACTS. Their purpose is to prevent queries
 * from using data that isn't returned to the caller, which matters only for data that the caller
 * isn't allowed to access. Apps that have Contact Scopes enabled see READ_CONTACTS as granted, and
 * expect their queries to be handled in the same way as for apps that hold it.
 * <li>checks of other permissions fail, e.g. the ones for access to contacts of other users.
 * </ul>
 * SQLite error messages aren't stripped, see
 * ContactsProvider2.maybeStripAndThrowSQLiteExceptionWithJson(): they can contain only data that
 * is accessible to the app.
 */
final class ClientProviderContext extends ContextWrapper {

    private final ContentResolver mContentResolver = new ContentResolver(this) {
        @Override
        protected IContentProvider acquireProvider(Context c, String name) {
            return null;
        }

        @Override
        public boolean releaseProvider(IContentProvider icp) {
            return false;
        }

        @Override
        protected IContentProvider acquireUnstableProvider(Context c, String name) {
            return null;
        }

        @Override
        public boolean releaseUnstableProvider(IContentProvider icp) {
            return false;
        }

        @Override
        public void unstableProviderDied(IContentProvider icp) {
        }
    };

    @GuardedBy("mSharedPreferences")
    private final ArrayMap<String, SharedPreferences> mSharedPreferences = new ArrayMap<>();

    ClientProviderContext(Context base) {
        super(base);
    }

    @Override
    public Context getApplicationContext() {
        return this;
    }

    @Override
    public ContentResolver getContentResolver() {
        return mContentResolver;
    }

    @Override
    public Object getSystemService(String name) {
        return null;
    }

    @Override
    public File getFilesDir() {
        // Files of ContactsProvider aren't accessible. The files directory is used only by photo
        // stores, which aren't created, see ContactsProvider2.initForDefaultLocale()
        return new File("/nonexistent");
    }

    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
        synchronized (mSharedPreferences) {
            return mSharedPreferences.computeIfAbsent(name, k -> new InMemorySharedPreferences());
        }
    }

    @Override
    public Intent registerReceiver(@Nullable BroadcastReceiver receiver, IntentFilter filter) {
        return null;
    }

    @Override
    public Intent registerReceiver(@Nullable BroadcastReceiver receiver, IntentFilter filter,
            int flags) {
        return null;
    }

    @Override
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter,
            @Nullable String broadcastPermission, @Nullable Handler scheduler) {
        return null;
    }

    @Override
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter,
            @Nullable String broadcastPermission, @Nullable Handler scheduler, int flags) {
        return null;
    }

    @Override
    public int checkSelfPermission(String permission) {
        return READ_CONTACTS.equals(permission) ? PERMISSION_GRANTED : PERMISSION_DENIED;
    }

    @Override
    public int checkCallingPermission(String permission) {
        return PERMISSION_DENIED;
    }

    @Override
    public int checkCallingOrSelfPermission(String permission) {
        return checkSelfPermission(permission);
    }

    @Override
    public int checkPermission(String permission, int pid, int uid) {
        return pid == Process.myPid() && uid == Process.myUid()
                ? checkSelfPermission(permission) : PERMISSION_DENIED;
    }

    @Override
    public void enforcePermission(String permission, int pid, int uid, @Nullable String message) {
        enforce(checkPermission(permission, pid, uid), permission, message);
    }

    @Override
    public void enforceCallingPermission(String permission, @Nullable String message) {
        enforce(checkCallingPermission(permission), permission, message);
    }

    @Override
    public void enforceCallingOrSelfPermission(String permission, @Nullable String message) {
        enforce(checkCallingOrSelfPermission(permission), permission, message);
    }

    private static void enforce(int result, String permission, @Nullable String message) {
        if (result != PERMISSION_GRANTED) {
            throw new SecurityException((message != null ? message + ": " : "")
                    + "permission " + permission + " isn't granted");
        }
    }

    @Override
    public int checkUriPermission(Uri uri, int pid, int uid, int modeFlags) {
        return PERMISSION_DENIED;
    }

    @Override
    public int checkUriPermission(@Nullable Uri uri, @Nullable String readPermission,
            @Nullable String writePermission, int pid, int uid, int modeFlags) {
        return PERMISSION_DENIED;
    }

    @Override
    public int checkCallingUriPermission(Uri uri, int modeFlags) {
        return PERMISSION_DENIED;
    }

    @Override
    public int checkCallingOrSelfUriPermission(Uri uri, int modeFlags) {
        return PERMISSION_DENIED;
    }

    @Override
    public void enforceUriPermission(Uri uri, int pid, int uid, int modeFlags, String message) {
        throw new SecurityException(message);
    }

    @Override
    public void enforceUriPermission(@Nullable Uri uri, @Nullable String readPermission,
            @Nullable String writePermission, int pid, int uid, int modeFlags,
            @Nullable String message) {
        throw new SecurityException(message);
    }

    @Override
    public void enforceCallingUriPermission(Uri uri, int modeFlags, String message) {
        throw new SecurityException(message);
    }

    @Override
    public void enforceCallingOrSelfUriPermission(Uri uri, int modeFlags, String message) {
        throw new SecurityException(message);
    }

    private static final class InMemorySharedPreferences implements SharedPreferences {
        @GuardedBy("mValues")
        private final ArrayMap<String, Object> mValues = new ArrayMap<>();

        @Override
        public Map<String, ?> getAll() {
            synchronized (mValues) {
                return new ArrayMap<>(mValues);
            }
        }

        @Nullable
        private Object get(String key, @Nullable Object defValue) {
            synchronized (mValues) {
                Object value = mValues.get(key);
                return value != null ? value : defValue;
            }
        }

        @Nullable
        @Override
        public String getString(String key, @Nullable String defValue) {
            return (String) get(key, defValue);
        }

        @Nullable
        @Override
        public Set<String> getStringSet(String key, @Nullable Set<String> defValues) {
            return (Set<String>) get(key, defValues);
        }

        @Override
        public int getInt(String key, int defValue) {
            Object res = get(key, null);
            return res != null ? (int) res : defValue;
        }

        @Override
        public long getLong(String key, long defValue) {
            Object res = get(key, null);
            return res != null ? (long) res : defValue;
        }

        @Override
        public float getFloat(String key, float defValue) {
            Object res = get(key, null);
            return res != null ? (float) res : defValue;
        }

        @Override
        public boolean getBoolean(String key, boolean defValue) {
            Object res = get(key, null);
            return res != null ? (boolean) res : defValue;
        }

        @Override
        public boolean contains(String key) {
            synchronized (mValues) {
                return mValues.containsKey(key);
            }
        }

        @Override
        public void registerOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void unregisterOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Editor edit() {
            return new EditorImpl();
        }

        private final class EditorImpl implements Editor {
            // null values are removed
            @GuardedBy("this")
            private final ArrayMap<String, Object> mModified = new ArrayMap<>();
            @GuardedBy("this")
            private boolean mClear;

            private synchronized Editor put(String key, @Nullable Object value) {
                mModified.put(key, value);
                return this;
            }

            @Override
            public Editor putString(String key, @Nullable String value) {
                return put(key, value);
            }

            @Override
            public Editor putStringSet(String key, @Nullable Set<String> values) {
                return put(key, values != null ? new ArraySet<>(values) : null);
            }

            @Override
            public Editor putInt(String key, int value) {
                return put(key, value);
            }

            @Override
            public Editor putLong(String key, long value) {
                return put(key, value);
            }

            @Override
            public Editor putFloat(String key, float value) {
                return put(key, value);
            }

            @Override
            public Editor putBoolean(String key, boolean value) {
                return put(key, value);
            }

            @Override
            public Editor remove(String key) {
                return put(key, null);
            }

            @Override
            public synchronized Editor clear() {
                mClear = true;
                return this;
            }

            @Override
            public boolean commit() {
                apply();
                return true;
            }

            @Override
            public synchronized void apply() {
                synchronized (mValues) {
                    if (mClear) {
                        mValues.clear();
                    }
                    for (int i = 0, m = mModified.size(); i < m; ++i) {
                        String key = mModified.keyAt(i);
                        Object value = mModified.valueAt(i);
                        if (value != null) {
                            mValues.put(key, value);
                        } else {
                            mValues.remove(key);
                        }
                    }
                }
                mClear = false;
                mModified.clear();
            }
        }
    }
}
