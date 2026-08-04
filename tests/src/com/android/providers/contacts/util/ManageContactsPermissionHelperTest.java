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

import static com.android.providers.contacts.ContactsActor.PACKAGE_GREY;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.os.Process;
import android.platform.test.annotations.DisableFlags;
import android.platform.test.annotations.EnableFlags;
import android.platform.test.flag.junit.SetFlagsRule;
import android.provider.ContactsContract;

import androidx.test.InstrumentationRegistry;
import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.ContactsActor;
import com.android.providers.contacts.ContactsMockPackageManager;
import com.android.providers.contacts.SynchronousContactsProvider2;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@SmallTest
public class ManageContactsPermissionHelperTest {

    @Rule public final SetFlagsRule mSetFlagsRule = new SetFlagsRule();

    private ContactsActor mActor;

    @Before
    public void setUp() throws Exception {
        mActor =
                new ContactsActor(
                        InstrumentationRegistry.getTargetContext(),
                        PACKAGE_GREY,
                        SynchronousContactsProvider2.class,
                        ContactsContract.AUTHORITY);
    }

    @Test
    public void testHasCallerOrSelfPermission_withStandardPerm_returnsTrue() {
        mActor.addPermissions(Manifest.permission.READ_CONTACTS);

        assertTrue(
                ManageContactsPermissionHelper.hasCallerOrSelfPermissionWithManageContactsFallback(
                        mActor.context, Manifest.permission.READ_CONTACTS));
    }

    @Test
    @EnableFlags({
        android.security.Flags.FLAG_FIX_WM_DEADLOCK_IN_CONTENT_URI_PERMISSION_APIS,
        android.permission.flags.Flags.FLAG_MANAGE_CONTACTS_PERMISSION_ENABLED
    })
    public void testHasCallerOrSelfPermission_missingStandardPerm_withManageContacts_returnsTrue() {
        mActor.removePermissions(Manifest.permission.READ_CONTACTS);
        mActor.addPermissions(Manifest.permission.MANAGE_CONTACTS);

        assertTrue(
                ManageContactsPermissionHelper.hasCallerOrSelfPermissionWithManageContactsFallback(
                        mActor.context, Manifest.permission.READ_CONTACTS));
    }

    @Test
    @DisableFlags(android.security.Flags.FLAG_FIX_WM_DEADLOCK_IN_CONTENT_URI_PERMISSION_APIS)
    @EnableFlags(android.permission.flags.Flags.FLAG_MANAGE_CONTACTS_PERMISSION_ENABLED)
    public void testHasCallerOrSelfPermission_wmLockDisabled_doesNotFallback() {
        mActor.removePermissions(Manifest.permission.READ_CONTACTS);
        mActor.addPermissions(Manifest.permission.MANAGE_CONTACTS);

        assertFalse(
                ManageContactsPermissionHelper.hasCallerOrSelfPermissionWithManageContactsFallback(
                        mActor.context, Manifest.permission.READ_CONTACTS));
    }

    @Test
    @EnableFlags(android.security.Flags.FLAG_FIX_WM_DEADLOCK_IN_CONTENT_URI_PERMISSION_APIS)
    @DisableFlags(android.permission.flags.Flags.FLAG_MANAGE_CONTACTS_PERMISSION_ENABLED)
    public void testHasCallerOrSelfPermission_manageContactsDisabled_doesNotFallback() {
        mActor.removePermissions(Manifest.permission.READ_CONTACTS);
        mActor.addPermissions(Manifest.permission.MANAGE_CONTACTS);

        assertFalse(
                ManageContactsPermissionHelper.hasCallerOrSelfPermissionWithManageContactsFallback(
                        mActor.context, Manifest.permission.READ_CONTACTS));
    }

    @Test
    @EnableFlags({
        android.security.Flags.FLAG_FIX_WM_DEADLOCK_IN_CONTENT_URI_PERMISSION_APIS,
        android.permission.flags.Flags.FLAG_MANAGE_CONTACTS_PERMISSION_ENABLED
    })
    public void testHasCallerOrSelfPermission_noPerms_returnsFalse() {
        mActor.removePermissions(
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.WRITE_CONTACTS,
                Manifest.permission.MANAGE_CONTACTS);

        assertFalse(
                ManageContactsPermissionHelper.hasCallerOrSelfPermissionWithManageContactsFallback(
                        mActor.context, Manifest.permission.READ_CONTACTS));
    }

    @Test
    public void testEnforceCallingOrSelfPermission_withPerm_doesNotThrow() {
        mActor.addPermissions(Manifest.permission.READ_CONTACTS);

        ManageContactsPermissionHelper.enforceCallingOrSelfPermissionWithManageContactsFallback(
                mActor.context, Manifest.permission.READ_CONTACTS);
    }

    @Test(expected = SecurityException.class)
    public void testEnforceCallingOrSelfPermission_noPerm_throwsSecurityException() {
        mActor.removePermissions(
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.WRITE_CONTACTS,
                Manifest.permission.MANAGE_CONTACTS);

        ManageContactsPermissionHelper.enforceCallingOrSelfPermissionWithManageContactsFallback(
                mActor.context, Manifest.permission.READ_CONTACTS);
    }

    @Test
    public void testEnforceCallingOrSelfReadOrWrite_withReadPerm_doesNotThrow() {
        mActor.addPermissions(Manifest.permission.READ_CONTACTS);
        mActor.removePermissions(Manifest.permission.WRITE_CONTACTS);

        ManageContactsPermissionHelper
                .enforceCallingOrSelfReadOrWritePermissionWithManageContactsFallback(
                        mActor.context);
    }

    @Test
    public void testEnforceCallingOrSelfReadOrWrite_withWritePerm_doesNotThrow() {
        mActor.addPermissions(Manifest.permission.WRITE_CONTACTS);
        mActor.removePermissions(Manifest.permission.READ_CONTACTS);

        ManageContactsPermissionHelper
                .enforceCallingOrSelfReadOrWritePermissionWithManageContactsFallback(
                        mActor.context);
    }

    @Test
    @EnableFlags({
        android.security.Flags.FLAG_FIX_WM_DEADLOCK_IN_CONTENT_URI_PERMISSION_APIS,
        android.permission.flags.Flags.FLAG_MANAGE_CONTACTS_PERMISSION_ENABLED
    })
    public void testEnforceCallingOrSelfReadOrWrite_withManageContactsPerm_doesNotThrow() {
        mActor.removePermissions(
                Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS);
        mActor.addPermissions(Manifest.permission.MANAGE_CONTACTS);

        ManageContactsPermissionHelper
                .enforceCallingOrSelfReadOrWritePermissionWithManageContactsFallback(
                        mActor.context);
    }

    @Test(expected = SecurityException.class)
    public void testEnforceCallingOrSelfReadOrWrite_noPerms_throwsSecurityException() {
        mActor.removePermissions(
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.WRITE_CONTACTS,
                Manifest.permission.MANAGE_CONTACTS);

        ManageContactsPermissionHelper
                .enforceCallingOrSelfReadOrWritePermissionWithManageContactsFallback(
                        mActor.context);
    }

    @Test
    public void testHasPackagePermission_withStandardPerm_returnsTrue() {
        mActor.addPermissions(Manifest.permission.READ_CONTACTS);
        if (mActor.context.getPackageManager() instanceof ContactsMockPackageManager pm) {
            pm.grantRuntimePermission(mActor.packageName, Manifest.permission.READ_CONTACTS);
        }

        assertTrue(
                ManageContactsPermissionHelper.hasPackagePermissionWithManageContactsFallback(
                        mActor.context, Manifest.permission.READ_CONTACTS, mActor.packageName));
    }

    @Test
    @EnableFlags({
        android.security.Flags.FLAG_FIX_WM_DEADLOCK_IN_CONTENT_URI_PERMISSION_APIS,
        android.permission.flags.Flags.FLAG_MANAGE_CONTACTS_PERMISSION_ENABLED
    })
    public void testHasPackagePermission_missingStandard_withManageContacts_returnsTrue() {
        mActor.removePermissions(Manifest.permission.READ_CONTACTS);
        mActor.addPermissions(Manifest.permission.MANAGE_CONTACTS);

        assertTrue(
                ManageContactsPermissionHelper.hasPackagePermissionWithManageContactsFallback(
                        mActor.context, Manifest.permission.READ_CONTACTS, mActor.packageName));
    }

    @Test
    public void testHasPermission_withStandardPerm_returnsTrue() {
        mActor.addPermissions(Manifest.permission.READ_CONTACTS);

        assertTrue(
                ManageContactsPermissionHelper.hasPermissionWithManageContactsFallback(
                        mActor.context,
                        Manifest.permission.READ_CONTACTS,
                        Process.myPid(),
                        Process.myUid()));
    }

    @Test
    @EnableFlags({
        android.security.Flags.FLAG_FIX_WM_DEADLOCK_IN_CONTENT_URI_PERMISSION_APIS,
        android.permission.flags.Flags.FLAG_MANAGE_CONTACTS_PERMISSION_ENABLED
    })
    public void testHasPermission_missingStandard_withManageContacts_returnsTrue() {
        mActor.removePermissions(Manifest.permission.READ_CONTACTS);
        mActor.addPermissions(Manifest.permission.MANAGE_CONTACTS);

        assertTrue(
                ManageContactsPermissionHelper.hasPermissionWithManageContactsFallback(
                        mActor.context,
                        Manifest.permission.READ_CONTACTS,
                        Process.myPid(),
                        Process.myUid()));
    }

    @Test
    public void testHasCallingPermission_withStandardPerm_returnsTrue() {
        mActor.addPermissions(Manifest.permission.READ_CONTACTS);

        assertTrue(
                ManageContactsPermissionHelper.hasCallingPermissionWithManageContactsFallback(
                        mActor.context, Manifest.permission.READ_CONTACTS));
    }
}
