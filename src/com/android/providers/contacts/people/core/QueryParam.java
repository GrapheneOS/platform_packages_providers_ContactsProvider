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
import android.provider.PeopleContract.Groups;
import android.provider.PeopleContract.Persons;

import com.android.providers.contacts.util.NeededForTesting;

import java.util.Collection;
import java.util.Objects;
import java.util.Set;

/**
 * Represents a batched collection of parameters of a specific selection type to look up in the
 * people cache.
 *
 * @param type The type of query (e.g., {@link Persons.Query#SELECTION_TYPE_PHONE}, {@link
 *     Persons.Query#SELECTION_TYPE_EMAIL}, {@link Persons.Query#SELECTION_TYPE_GROUP_LOOKUP_KEY}),
 *     {@link Persons.Query#SELECTION_TYPE_LOOKUP_KEY}, or {@link
 *     Groups.Query#SELECTION_TYPE_LOOKUP_KEY}).
 * @param values A list of values (e.g., lookup keys, phone numbers, email addresses, or group
 *     lookup keys) to look up.
 */
@NeededForTesting
public record QueryParam(@NonNull String type, @NonNull Set<String> values) {

    public QueryParam {
        Objects.requireNonNull(type, "type cannot be null");
        Objects.requireNonNull(values, "values cannot be null");
        values = Set.copyOf(values);
    }

    public QueryParam(@NonNull String type, @NonNull Collection<String> values) {
        this(type, Set.copyOf(values));
    }

    /** Factory creating a QueryParam from a collection of values. */
    public static QueryParam of(@NonNull String type, @NonNull Collection<String> values) {
        return new QueryParam(type, values);
    }

    /** Factory creating a QueryParam from vararg values. */
    public static QueryParam of(@NonNull String type, @NonNull String... values) {
        return new QueryParam(type, Set.of(values));
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }
}
