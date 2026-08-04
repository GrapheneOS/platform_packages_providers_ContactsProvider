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
 * limitations under the License.
 */
package com.android.providers.contacts.util;

import android.Manifest;
import android.content.Context;
import android.content.PermissionChecker;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Process;

public class ManageContactsPermissionHelper {

    private ManageContactsPermissionHelper() {}

    /**
     * Returns true if fallback to MANAGE_CONTACTS is allowed for the given permission when the
     * relevant feature flags are enabled.
     */
    private static boolean canFallbackToManageContacts(String permission) {
        return android.security.Flags.fixWmDeadlockInContentUriPermissionApis()
                && android.permission.flags.Flags.manageContactsPermissionEnabled()
                && (Manifest.permission.READ_CONTACTS.equals(permission)
                        || Manifest.permission.WRITE_CONTACTS.equals(permission));
    }

    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    private static boolean hasPermissionOrAppOp(
            Context context, String permission, int pid, int uid) {
        String[] packages = context.getPackageManager().getPackagesForUid(uid);
        if (packages == null || packages.length == 0) {
            return PermissionChecker.checkPermissionForPreflight(
                            context, permission, pid, uid, null)
                    == PermissionChecker.PERMISSION_GRANTED;
        }

        for (String pkg : packages) {
            if (PermissionChecker.checkPermissionForPreflight(
                            context, permission, pid, uid, pkg)
                    == PermissionChecker.PERMISSION_GRANTED) {
                return true;
            }
        }
        return false;
    }

    /** Checks if caller or self has the specified permission, falling back to MANAGE_CONTACTS. */
    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    public static boolean hasCallerOrSelfPermissionWithManageContactsFallback(
            Context context, String permission) {
        boolean ok = ContactsPermissions.hasCallerOrSelfPermission(context, permission);
        if (!ok
                && (Manifest.permission.MANAGE_CONTACTS.equals(permission)
                        || canFallbackToManageContacts(permission))) {
            ok =
                    hasPermissionOrAppOp(
                            context,
                            Manifest.permission.MANAGE_CONTACTS,
                            Binder.getCallingPid(),
                            Binder.getCallingUid());
        }
        return ok;
    }

    /** Checks if caller process has the specified permission, falling back to MANAGE_CONTACTS. */
    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    public static boolean hasCallingPermissionWithManageContactsFallback(
            Context context, String permission) {
        boolean ok =
                context.checkCallingPermission(permission) == PackageManager.PERMISSION_GRANTED;
        if (!ok
                && (Manifest.permission.MANAGE_CONTACTS.equals(permission)
                        || canFallbackToManageContacts(permission))) {
            ok =
                    hasPermissionOrAppOp(
                            context,
                            Manifest.permission.MANAGE_CONTACTS,
                            Binder.getCallingPid(),
                            Binder.getCallingUid());
        }
        return ok;
    }

    /**
     * Enforces caller or self to have the specified permission, falling back to MANAGE_CONTACTS.
     */
    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    public static void enforceCallingOrSelfPermissionWithManageContactsFallback(
            Context context, String permission) {
        final boolean ok =
                hasCallerOrSelfPermissionWithManageContactsFallback(context, permission);
        if (!ok) {
            throw new SecurityException(
                    String.format("The caller must have the %s permission.", permission));
        }
    }

    /** Checks if caller or self has MANAGE_CONTACTS permission (including AppOp check). */
    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    private static boolean hasCallerOrSelfManageContactsPermission(Context context) {
        if (ContactsPermissions.ALLOW_SELF_CALL && Binder.getCallingPid() == Process.myPid()) {
            return true;
        }
        return hasPermissionOrAppOp(
                context,
                Manifest.permission.MANAGE_CONTACTS,
                Binder.getCallingPid(),
                Binder.getCallingUid());
    }

    /** Enforces caller or self to have MANAGE_CONTACTS permission (including AppOp check). */
    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    public static void enforceCallingOrSelfManageContactsPermission(Context context) {
        final boolean ok = hasCallerOrSelfManageContactsPermission(context);
        if (!ok) {
            throw new SecurityException("The caller must have the MANAGE_CONTACTS permission.");
        }
    }

    /**
     * Enforces caller or self to have READ_CONTACTS or WRITE_CONTACTS (or MANAGE_CONTACTS
     * fallback).
     */
    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    public static void enforceCallingOrSelfReadOrWritePermissionWithManageContactsFallback(
            Context context) {
        boolean ok =
                hasCallerOrSelfPermissionWithManageContactsFallback(
                                context, Manifest.permission.READ_CONTACTS)
                        || hasCallerOrSelfPermissionWithManageContactsFallback(
                                context, Manifest.permission.WRITE_CONTACTS);
        if (!ok) {
            throw new SecurityException(
                    "The caller must have either READ_CONTACTS or WRITE_CONTACTS permission.");
        }
    }

    /** Checks if the given package has the permission, falling back to MANAGE_CONTACTS. */
    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    public static boolean hasPackagePermissionWithManageContactsFallback(
            Context context, String permission, String pkg) {
        boolean ok = ContactsPermissions.hasPackagePermission(context, permission, pkg);
        if (!ok
                && (Manifest.permission.MANAGE_CONTACTS.equals(permission)
                        || canFallbackToManageContacts(permission))) {
            try {
                int uid = context.getPackageManager().getPackageUid(pkg, 0);
                ok =
                        PermissionChecker.checkPermissionForPreflight(
                                        context, Manifest.permission.MANAGE_CONTACTS, -1, uid, pkg)
                                == PermissionChecker.PERMISSION_GRANTED;
            } catch (PackageManager.NameNotFoundException e) {
                ok = false;
            }
        }
        return ok;
    }

    /** Checks if UID has permission, falling back to MANAGE_CONTACTS. */
    @SuppressWarnings("AndroidFrameworkRequiresPermission")
    public static boolean hasPermissionWithManageContactsFallback(
            Context context, String permission, int pid, int uid) {
        boolean ok = hasPermissionOrAppOp(context, permission, pid, uid);
        if (!ok
                && (Manifest.permission.MANAGE_CONTACTS.equals(permission)
                        || canFallbackToManageContacts(permission))) {
            ok =
                    hasPermissionOrAppOp(
                            context, Manifest.permission.MANAGE_CONTACTS, pid, uid);
        }
        return ok;
    }
}
