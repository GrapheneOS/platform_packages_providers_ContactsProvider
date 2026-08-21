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
import android.annotation.Nullable;
import android.net.Uri;
import android.provider.PeopleContractInternal.UriType;

/** Enum representing the supported URI types and their default projections. */
// TODO: b/538178397 - consider replacing this enum with the internal UriType directly.
public enum PeopleProviderUriType {
    PERSON(UriType.PERSON),
    GROUP(UriType.GROUP),
    DIRECTORIES(UriType.DIRECTORIES);

    private final UriType mUriType;

    PeopleProviderUriType(@NonNull UriType uriType) {
        this.mUriType = uriType;
    }

    /** Returns the underlying {@link UriType}. */
    @NonNull
    public UriType toInternal() {
        return mUriType;
    }

    /** Converts a {@link UriType} to {@link PeopleProviderUriType}. */
    @NonNull
    public static PeopleProviderUriType fromInternal(@NonNull UriType uriType) {
        return switch (uriType) {
            case UriType.PERSON -> PERSON;
            case UriType.GROUP -> GROUP;
            case UriType.DIRECTORIES -> DIRECTORIES;
        };
    }

    /** Returns the default projection columns. */
    @NonNull
    public String[] getProjection() {
        return mUriType.getProjection();
    }

    /**
     * Matches a URI to a {@link PeopleProviderUriType} based on the path.
     *
     * @param uri The URI to match.
     * @return The matching {@link PeopleProviderUriType}, or null if no match.
     */
    @Nullable
    public static PeopleProviderUriType matchUri(@NonNull Uri uri) {
        UriType type = UriType.matchUri(uri);
        return type == null ? null : fromInternal(type);
    }

    /**
     * Builds the target directory URI for this URI type and the given directory authority.
     *
     * @param authority The directory provider authority.
     * @return The directory URI (e.g. content://<authority>/persons).
     * @throws IllegalStateException if the URI type is DIRECTORIES.
     */
    @NonNull
    public Uri buildDirectoryUri(@NonNull String authority) {
        return mUriType.buildDirectoryUri(authority);
    }
}
