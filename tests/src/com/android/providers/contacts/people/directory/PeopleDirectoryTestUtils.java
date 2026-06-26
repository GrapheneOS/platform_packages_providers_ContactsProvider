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
package com.android.providers.contacts.people.directory;

import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.os.Bundle;
import android.provider.PeopleContract;

/** Utility methods for People Directory tests. */
public final class PeopleDirectoryTestUtils {

    private PeopleDirectoryTestUtils() {}

    public static ProviderInfo createProviderInfo(
            String authority, String packageName, boolean isPeopleProvider) {
        ProviderInfo provider = new ProviderInfo();
        provider.authority = authority;
        provider.packageName = packageName;
        provider.name = packageName + ".Provider";
        if (isPeopleProvider) {
            provider.metaData = new Bundle();
            provider.metaData.putBoolean(PeopleContract.Directory.DIRECTORY_PROPERTY, true);
        }
        return provider;
    }

    public static PackageInfo createPackageInfo(
            String packageName, String authority, boolean isPeopleProvider) {
        ProviderInfo provider = createProviderInfo(authority, packageName, isPeopleProvider);
        PackageInfo pkg = new PackageInfo();
        pkg.packageName = packageName;
        pkg.providers = new ProviderInfo[] {provider};
        return pkg;
    }
}
