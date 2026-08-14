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
package com.android.providers.contacts.people.notification;

import android.annotation.NonNull;
import android.net.Uri;

import com.android.providers.contacts.people.core.QueryParam;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Represents a notification dependency on a specific People Directory URI and a set of query
 * parameters.
 */
record NotificationDependency(
        @NonNull Uri directoryUri, @NonNull Set<QueryParam> queryParams) {

    NotificationDependency {
        Objects.requireNonNull(directoryUri, "directoryUri cannot be null");
        Objects.requireNonNull(queryParams, "queryParams cannot be null");
        queryParams = Set.copyOf(queryParams);
    }

    /**
     * Factory method that creates a NotificationDependency from a URI and list of QueryParams.
     */
    public static NotificationDependency of(
            @NonNull Uri directoryUri, @NonNull List<QueryParam> queryParams) {
        return new NotificationDependency(directoryUri, Set.copyOf(queryParams));
    }
}
