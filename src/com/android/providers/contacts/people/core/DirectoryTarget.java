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
package com.android.providers.contacts.people.core;

import android.annotation.NonNull;

import com.android.providers.contacts.util.NeededForTesting;

import java.util.Objects;

/**
 * Minimal, orthogonal identity for a People Directory query destination.
 *
 * @param packageName The application package name of the People Directory.
 * @param uriType The table/resource being targeted (e.g. PERSON or GROUP).
 */
@NeededForTesting
public record DirectoryTarget(
        @NonNull String packageName,
        @NonNull PeopleProviderUriType uriType) {

    public DirectoryTarget {
        Objects.requireNonNull(packageName, "packageName cannot be null");
        Objects.requireNonNull(uriType, "uriType cannot be null");
    }

    /** Convenience factory for person queries. */
    public static DirectoryTarget person(@NonNull String packageName) {
        return new DirectoryTarget(packageName, PeopleProviderUriType.PERSON);
    }

    /** Convenience factory for group queries. */
    public static DirectoryTarget group(@NonNull String packageName) {
        return new DirectoryTarget(packageName, PeopleProviderUriType.GROUP);
    }
}

