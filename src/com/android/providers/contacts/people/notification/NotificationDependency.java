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

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Represents a notification dependency on a specific People Directory URI and a set of query
 * parameters.
 */
record NotificationDependency(
        @NonNull Uri directoryUri, @NonNull Map<String, Set<String>> paramsByType) {

    NotificationDependency {
        paramsByType = Map.copyOf(paramsByType);
    }

    /** Factory method that creates a NotificationDependency from a URI and list of QueryParams. */
    public static NotificationDependency of(
            @NonNull Uri directoryUri, @NonNull List<QueryParam> queryParams) {
        Map<String, Set<String>> map = new HashMap<>();
        for (QueryParam param : queryParams) {
            map.computeIfAbsent(param.type(), k -> new HashSet<>()).addAll(param.values());
        }
        return new NotificationDependency(directoryUri, map);
    }

    /**
     * Checks if this dependency matches the changed directory URI and query parameters.
     *
     * <p>A match occurs if the directory URIs are identical AND at least one of the following is
     * true:
     *
     * <ul>
     *   <li>Either the registered dependency or the change notification has empty query parameters
     *       (representing a full directory-level change or dependency).
     *   <li>At least one query parameter in {@code changedParams} shares the same selection type
     *       and contains at least one matching selection value from this dependency.
     * </ul>
     */
    public boolean matches(@NonNull Uri changedUri, @NonNull List<QueryParam> changedParams) {
        if (!directoryUri.equals(changedUri)) {
            return false;
        }
        if (paramsByType.isEmpty() || changedParams.isEmpty()) {
            return true;
        }
        for (QueryParam changed : changedParams) {
            Set<String> registeredValues = paramsByType.get(changed.type());
            if (registeredValues != null
                    && !Collections.disjoint(registeredValues, changed.values())) {
                return true;
            }
        }
        return false;
    }
}
