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

// TODO(b/461859503): Refactor this class to a Java record.
/** Represents a registered People Directory provider. */
@NeededForTesting
public class PeopleDirectoryInfo {
    public final long id;
    @NonNull public final String authority;
    @NonNull public final String packageName;

    public PeopleDirectoryInfo(long id, @NonNull String authority, @NonNull String packageName) {
        this.id = id;
        this.authority = Objects.requireNonNull(authority);
        this.packageName = Objects.requireNonNull(packageName);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PeopleDirectoryInfo)) return false;
        PeopleDirectoryInfo that = (PeopleDirectoryInfo) o;
        return id == that.id
                && Objects.equals(authority, that.authority)
                && Objects.equals(packageName, that.packageName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, authority, packageName);
    }

    @Override
    public String toString() {
        return "PeopleDirectoryInfo{"
                + "id="
                + id
                + ", authority='"
                + authority
                + '\''
                + ", packageName='"
                + packageName
                + '\''
                + '}';
    }
}
