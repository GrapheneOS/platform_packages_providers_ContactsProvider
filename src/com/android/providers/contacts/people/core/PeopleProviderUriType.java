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
import android.provider.PeopleContract;

/** Enum representing the supported URI types and their default projections. */
public enum PeopleProviderUriType {
    PERSON(PeopleModels.PERSON_PROJECTION),
    GROUP(PeopleModels.GROUP_PROJECTION),
    DIRECTORIES(PeopleModels.DIRECTORY_PROJECTION);

    private final String[] projection;

    PeopleProviderUriType(String[] projection) {
        this.projection = projection;
    }

    @NonNull
    public String[] getProjection() {
        return projection;
    }

    /**
     * Matches a URI to a {@link PeopleProviderUriType} based on the path.
     *
     * @param uri The URI to match.
     * @return The matching {@link PeopleProviderUriType}, or null if no match.
     */
    @Nullable
    public static PeopleProviderUriType matchUri(@NonNull Uri uri) {
        String path = uri.getPath();
        if (path == null) return null;

        return switch (path) {
            case "/persons", "/persons/" -> PERSON;
            case "/groups", "/groups/" -> GROUP;
            case "/directories", "/directories/" -> DIRECTORIES;
            default -> null;
        };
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
        return switch (this) {
            case PERSON ->
                    PeopleContract.Persons.CONTENT_URI.buildUpon().authority(authority).build();
            case GROUP ->
                    PeopleContract.Groups.CONTENT_URI.buildUpon().authority(authority).build();
            case DIRECTORIES ->
                    throw new IllegalStateException(
                            "Cannot build directory URI for DIRECTORIES type");
        };
    }
}
