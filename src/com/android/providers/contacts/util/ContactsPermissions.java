/*
 * Copyright (C) 2015 The Android Open Source Project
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
package com.android.providers.contacts.util;

import static android.Manifest.permission.MANAGE_CONTACTS_PICKER_SESSION;

import android.Manifest;
import android.content.Context;
import android.content.PermissionChecker;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Binder;
import android.os.Process;
import android.permission.flags.Flags;
import android.util.Log;

public class ContactsPermissions {
    private static final String TAG = "ContactsPermissions";

    private static final boolean DEBUG = false; // DO NOT submit with true

    // Normally, we allow calls from self, *except* in unit tests, where we clear this flag
    // to emulate calls from other apps.
    public static boolean ALLOW_SELF_CALL = true;

    private ContactsPermissions() {
    }

    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    public static boolean hasCallerOrSelfPermission(Context context, String permission) {
        boolean ok = false;
        String fallbackMsg = "";

        if (ALLOW_SELF_CALL && Binder.getCallingPid() == Process.myPid()) {
            ok = true; // Called by self; always allow.
        } else {
            ok = context.checkCallingOrSelfPermission(permission)
                    == PackageManager.PERMISSION_GRANTED;
        }
        if (!ok && (Manifest.permission.MANAGE_CONTACTS.equals(permission)
                || canFallbackToManageContacts(permission))) {
            ok = hasPermissionOrAppOp(context, Manifest.permission.MANAGE_CONTACTS,
                    Binder.getCallingPid(), Binder.getCallingUid());
            if (ok && !Manifest.permission.MANAGE_CONTACTS.equals(permission)) {
                fallbackMsg = " (via MANAGE_CONTACTS fallback)";
            }
        }
        if (DEBUG) {
            Log.d(
                    TAG,
                    "hasCallerOrSelfPermission: "
                            + " perm="
                            + permission
                            + fallbackMsg
                            + " caller="
                            + Binder.getCallingPid()
                            + " self="
                            + Process.myPid()
                            + " ok="
                            + ok);
        }
        return ok;
    }

    /**
     * Checks if the caller has the specified permission, falling back to MANAGE_CONTACTS if the
     * flag is enabled and the checked permission is READ_CONTACTS or WRITE_CONTACTS.
     *
     * @param context The context to use for the check.
     * @param permission The permission to check.
     * @return true if the caller has the permission (or fallback), false otherwise.
     */
    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    public static boolean hasCallingPermission(Context context, String permission) {
        boolean ok =
                context.checkCallingPermission(permission) == PackageManager.PERMISSION_GRANTED;
        String fallbackMsg = "";

        if (!ok && (Manifest.permission.MANAGE_CONTACTS.equals(permission)
                || canFallbackToManageContacts(permission))) {
            ok = hasPermissionOrAppOp(context, Manifest.permission.MANAGE_CONTACTS,
                    Binder.getCallingPid(), Binder.getCallingUid());
            if (ok && !Manifest.permission.MANAGE_CONTACTS.equals(permission)) {
                fallbackMsg = " (via MANAGE_CONTACTS fallback)";
            }
        }

        if (DEBUG) {
            Log.d(
                    TAG,
                    "hasCallingPermission: "
                            + " perm="
                            + permission
                            + fallbackMsg
                            + " caller="
                            + Binder.getCallingUid()
                            + " => "
                            + ok);
        }
        return ok;
    }

    public static void enforceCallingOrSelfPermission(Context context, String permission) {
        final boolean ok = hasCallerOrSelfPermission(context, permission);
        if (!ok) {
            throw new SecurityException(String.format("The caller must have the %s permission.",
                    permission));
        }
    }

    /**
     * Returns true if the caller has either READ_CONTACTS or WRITE_CONTACTS permission (or
     * MANAGE_CONTACTS if the manage contacts fallback flag is enabled).
     */
    public static boolean hasCallingOrSelfReadOrWritePermission(Context context) {
        return hasCallerOrSelfPermission(context, Manifest.permission.READ_CONTACTS)
                || hasCallerOrSelfPermission(context, Manifest.permission.WRITE_CONTACTS);
    }

    /**
     * Enforces that the caller has either READ_CONTACTS or WRITE_CONTACTS permission (or
     * MANAGE_CONTACTS if the manage contacts fallback flag is enabled).
     */
    public static void enforceCallingOrSelfReadOrWritePermission(Context context) {
        if (!hasCallingOrSelfReadOrWritePermission(context)) {
            throw new SecurityException(
                    "The caller must have either READ_CONTACTS or WRITE_CONTACTS permission.");
        }
    }

    public static boolean hasPackagePermission(Context context, String permission, String pkg) {
        boolean ok = false;
        if (ALLOW_SELF_CALL && context.getPackageName().equals(pkg)) {
            ok =  true; // Called by self; always allow.
        } else {
            ok = context.getPackageManager().checkPermission(permission, pkg)
                    == PackageManager.PERMISSION_GRANTED;
        }
        if (DEBUG) {
            Log.d(TAG, "hasCallerOrSelfPermission: "
                    + " perm=" + permission
                    + " pkg=" + pkg
                    + " self=" + context.getPackageName()
                    + " ok=" + ok);
        }
        return ok;
    }

    public static boolean hasCallerUriPermission(Context context, Uri uri, int modeFlags) {
        boolean ok = false;
        if (ALLOW_SELF_CALL && Binder.getCallingPid() == Process.myPid()) {
            ok =  true; // Called by self; always allow.
        } else {
            ok = context.checkCallingUriPermission(uri, modeFlags)
                    == PackageManager.PERMISSION_GRANTED;
        }
        if (DEBUG) {
            Log.d(TAG, "hasCallerUriPermission: "
                    + " uri=" + uri
                    + " caller=" + Binder.getCallingPid()
                    + " self=" + Process.myPid()
                    + " ok=" + ok);
        }
        return ok;
    }

    /** Enforce the caller to be the contacts system picker */
    public static void enforceSystemContactsPickerPermission(Context context) {
        if (!android.content.flags.Flags.enableSystemContactsPicker()) {
            throw new UnsupportedOperationException("Uri not supported");
        }
        enforceCallingOrSelfPermission(context, MANAGE_CONTACTS_PICKER_SESSION);
    }

    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    private static boolean hasPermissionOrAppOp(Context context, String permission, int pid,
            int uid) {
        String[] packages = context.getPackageManager().getPackagesForUid(uid);
        if (packages == null || packages.length == 0) {
            return PermissionChecker.checkPermissionForPreflight(context, permission, pid, uid,
                    null)
                    == PermissionChecker.PERMISSION_GRANTED;
        }

        for (String pkg : packages) {
            if (PermissionChecker.checkPermissionForPreflight(context, permission, pid, uid, pkg)
                    == PermissionChecker.PERMISSION_GRANTED) {
                return true;
            }
        }
        return false;
    }

    private static boolean canFallbackToManageContacts(String permission) {
        return Flags.manageContactsPermissionEnabled()
                && (Manifest.permission.READ_CONTACTS.equals(permission)
                || Manifest.permission.WRITE_CONTACTS.equals(permission));
    }
}
