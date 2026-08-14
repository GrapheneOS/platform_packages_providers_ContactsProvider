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

import android.annotation.NonNull;

import com.android.providers.contacts.util.NeededForTesting;

import java.util.Objects;

/**
 * Represents a registered People Directory provider.
 *
 * @param id The SQLite primary key ID.
 * @param authority The ContentProvider authority.
 * @param packageName The application package name.
 */
@NeededForTesting
public record PeopleDirectoryInfo(
        long id,
        @NonNull String authority,
        @NonNull String packageName) {

    public PeopleDirectoryInfo {
        Objects.requireNonNull(authority, "authority cannot be null");
        Objects.requireNonNull(packageName, "packageName cannot be null");
    }
}
