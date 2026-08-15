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

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Aggregates, deduplicates, and chunks query criteria keyed by {@link DirectoryTarget}.
 */
@NeededForTesting
public class MergedDirectoryQueries {

    // Target (packageName + uriType) -> selectionType -> unique search values
    private final Map<DirectoryTarget, Map<String, Set<String>>> mQueries = new HashMap<>();

    public MergedDirectoryQueries() {}

    /**
     * Creates a new instance initialized with the provided directory queries.
     *
     * @param queries collection of initial directory queries
     * @return a populated {@code MergedDirectoryQueries}
     */
    @NonNull
    public static MergedDirectoryQueries from(@NonNull Collection<DirectoryQuery> queries) {
        MergedDirectoryQueries result = new MergedDirectoryQueries();
        result.addAll(queries);
        return result;
    }

    /** Adds a DirectoryQuery, merging and deduplicating its parameters. */
    public void add(@NonNull DirectoryQuery query) {
        Objects.requireNonNull(query, "query cannot be null");
        Map<String, Set<String>> paramsMap =
                mQueries.computeIfAbsent(query.target(), k -> new LinkedHashMap<>());

        for (QueryParam param : query.queryParams()) {
            paramsMap.computeIfAbsent(param.type(), k -> new HashSet<>()).addAll(param.values());
        }
    }

    /** Direct helper adding criteria for a specific target package and resource. */
    public void add(
            @NonNull String packageName,
            @NonNull PeopleProviderUriType uriType,
            @NonNull String selectionType,
            @NonNull Collection<String> values) {
        if (values.isEmpty()) return;
        mQueries.computeIfAbsent(
                        new DirectoryTarget(packageName, uriType), k -> new LinkedHashMap<>())
                .computeIfAbsent(selectionType, k -> new HashSet<>())
                .addAll(values);
    }

    /** Adds all directory queries in the collection. */
    public void addAll(@NonNull Collection<DirectoryQuery> queries) {
        for (DirectoryQuery query : queries) {
            add(query);
        }
    }

    /** Merges all queries from another {@code MergedDirectoryQueries} into this one. */
    public void addAll(@NonNull MergedDirectoryQueries other) {
        for (Map.Entry<DirectoryTarget, Map<String, Set<String>>> entry :
                other.mQueries.entrySet()) {
            Map<String, Set<String>> targetParams =
                    mQueries.computeIfAbsent(entry.getKey(), k -> new LinkedHashMap<>());
            for (Map.Entry<String, Set<String>> paramEntry : entry.getValue().entrySet()) {
                targetParams
                        .computeIfAbsent(paramEntry.getKey(), k -> new HashSet<>())
                        .addAll(paramEntry.getValue());
            }
        }
    }

    /** Removes the criteria specified in {@code query} from this batch. */
    public void remove(@NonNull DirectoryQuery query) {
        Map<String, Set<String>> paramsMap = mQueries.get(query.target());
        if (paramsMap == null) return;

        for (QueryParam param : query.queryParams()) {
            Set<String> values = paramsMap.get(param.type());
            if (values != null) {
                values.removeAll(param.values());
                if (values.isEmpty()) {
                    paramsMap.remove(param.type());
                }
            }
        }
        if (paramsMap.isEmpty()) {
            mQueries.remove(query.target());
        }
    }

    /** Removes all directory queries in the collection from this batch. */
    public void removeAll(@NonNull Collection<DirectoryQuery> queries) {
        for (DirectoryQuery query : queries) {
            remove(query);
        }
    }

    /** Removes all criteria present in another {@code MergedDirectoryQueries} from this one. */
    public void removeAll(@NonNull MergedDirectoryQueries other) {
        for (Map.Entry<DirectoryTarget, Map<String, Set<String>>> entry :
                other.mQueries.entrySet()) {
            Map<String, Set<String>> paramsMap = mQueries.get(entry.getKey());
            if (paramsMap == null) continue;

            for (Map.Entry<String, Set<String>> paramEntry : entry.getValue().entrySet()) {
                Set<String> values = paramsMap.get(paramEntry.getKey());
                if (values != null) {
                    values.removeAll(paramEntry.getValue());
                    if (values.isEmpty()) {
                        paramsMap.remove(paramEntry.getKey());
                    }
                }
            }
            if (paramsMap.isEmpty()) {
                mQueries.remove(entry.getKey());
            }
        }
    }

    /**
     * Checks whether this structure contains all criteria values represented by the target query.
     */
    public boolean contains(@NonNull DirectoryQuery query) {
        Map<String, Set<String>> paramsMap = mQueries.get(query.target());
        if (paramsMap == null) return query.queryParams().isEmpty();

        for (QueryParam param : query.queryParams()) {
            Set<String> values = paramsMap.get(param.type());
            if (values == null || !values.containsAll(param.values())) {
                return false;
            }
        }
        return true;
    }

    /** Returns {@code true} if no pending query criteria remain. */
    public boolean isEmpty() {
        return mQueries.isEmpty();
    }

    /** Returns the number of distinct directory targets. */
    public int size() {
        return mQueries.size();
    }

    /**
     * Partitions all criteria into executable, size-bounded {@link DirectoryQuery} chunks.
     *
     * @param maxValuesPerChunk Maximum number of search values in a single chunked query.
     */
    @NonNull
    public List<DirectoryQuery> getChunkedQueries(int maxValuesPerChunk) {
        List<DirectoryQuery> chunkedQueries = new ArrayList<>();

        for (Map.Entry<DirectoryTarget, Map<String, Set<String>>> entry : mQueries.entrySet()) {
            DirectoryTarget target = entry.getKey();
            Map<String, Set<String>> paramsMap = entry.getValue();

            for (Map.Entry<String, Set<String>> paramEntry : paramsMap.entrySet()) {
                String type = paramEntry.getKey();
                List<String> values = new ArrayList<>(paramEntry.getValue());

                for (int i = 0; i < values.size(); i += maxValuesPerChunk) {
                    List<String> slice =
                            values.subList(i, Math.min(i + maxValuesPerChunk, values.size()));
                    chunkedQueries.add(
                            new DirectoryQuery(
                                    target,
                                    List.of(new QueryParam(type, Set.copyOf(slice)))));
                }
            }
        }
        return chunkedQueries;
    }
}

