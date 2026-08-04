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
 * limitations under the License
 */

package com.android.providers.contacts.util;

import static com.android.providers.contacts.ContactsActor.PACKAGE_GREY;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.provider.ContactsContract;

import androidx.test.InstrumentationRegistry;
import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.ContactsActor;
import com.android.providers.contacts.ContactsMockPackageManager;
import com.android.providers.contacts.SynchronousContactsProvider2;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@SmallTest
public class ContactsPermissionsTest {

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
    public void testHasCallerOrSelfPermission_granted_returnsTrue() {
        mActor.addPermissions(Manifest.permission.READ_CONTACTS);

        assertTrue(
                ContactsPermissions.hasCallerOrSelfPermission(
                        mActor.context, Manifest.permission.READ_CONTACTS));
    }

    @Test
    public void testHasCallerOrSelfPermission_denied_returnsFalse() {
        mActor.removePermissions(Manifest.permission.READ_CONTACTS);

        assertFalse(
                ContactsPermissions.hasCallerOrSelfPermission(
                        mActor.context, Manifest.permission.READ_CONTACTS));
    }

    @Test
    public void testEnforceCallingOrSelfPermission_granted_doesNotThrow() {
        mActor.addPermissions(Manifest.permission.READ_CONTACTS);

        ContactsPermissions.enforceCallingOrSelfPermission(
                mActor.context, Manifest.permission.READ_CONTACTS);
    }

    @Test(expected = SecurityException.class)
    public void testEnforceCallingOrSelfPermission_denied_throwsSecurityException() {
        mActor.removePermissions(Manifest.permission.READ_CONTACTS);

        ContactsPermissions.enforceCallingOrSelfPermission(
                mActor.context, Manifest.permission.READ_CONTACTS);
    }

    @Test
    public void testHasPackagePermission_granted_returnsTrue() {
        mActor.addPermissions(Manifest.permission.READ_CONTACTS);
        if (mActor.context.getPackageManager() instanceof ContactsMockPackageManager pm) {
            pm.grantRuntimePermission(mActor.packageName, Manifest.permission.READ_CONTACTS);
        }

        assertTrue(
                ContactsPermissions.hasPackagePermission(
                        mActor.context, Manifest.permission.READ_CONTACTS, mActor.packageName));
    }

    @Test
    public void testHasPackagePermission_denied_returnsFalse() {
        mActor.removePermissions(Manifest.permission.READ_CONTACTS);

        assertFalse(
                ContactsPermissions.hasPackagePermission(
                        mActor.context, Manifest.permission.READ_CONTACTS, mActor.packageName));
    }
}
