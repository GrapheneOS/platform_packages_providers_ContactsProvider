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
import android.net.Uri;

import com.android.providers.contacts.util.NeededForTesting;

import java.util.List;
import java.util.Objects;

/**
 * Immutable domain model representing an executable query targeted at a single People Directory.
 *
 * @param target The destination directory and resource type.
 * @param queryParams The search criteria parameters.
 */
@NeededForTesting
public record DirectoryQuery(
        @NonNull DirectoryTarget target,
        @NonNull List<QueryParam> queryParams) {

    public DirectoryQuery {
        Objects.requireNonNull(target, "target cannot be null");
        queryParams = queryParams == null ? List.of() : List.copyOf(queryParams);
    }

    /** Factory constructor using package name and URI type. */
    public static DirectoryQuery of(
            @NonNull String packageName,
            @NonNull PeopleProviderUriType uriType,
            @NonNull List<QueryParam> queryParams) {
        return new DirectoryQuery(new DirectoryTarget(packageName, uriType), queryParams);
    }

    /** Returns the target package name. */
    @NonNull
    public String getPackageName() {
        return target.packageName();
    }

    /** Returns the target URI type. */
    @NonNull
    public PeopleProviderUriType uriType() {
        return target.uriType();
    }

    public boolean isEmpty() {
        return queryParams.isEmpty();
    }

    /** Builds the remote ContentProvider URI given the directory's authority. */
    @NonNull
    public Uri buildDirectoryUri(@NonNull String authority) {
        return target.uriType().buildDirectoryUri(authority);
    }
}
