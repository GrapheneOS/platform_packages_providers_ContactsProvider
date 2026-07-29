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
package com.android.providers.contacts.people.maintenance;

import android.annotation.NonNull;
import android.net.Uri;
import android.os.Bundle;

import com.android.providers.contacts.people.core.QueryArgsUtil;
import com.android.providers.contacts.people.core.QueryParam;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A utility class to deduplicate and maximally group/chunk multiple {@link QueryTarget}s. Prevents
 * redundant Binder IPCs and provides helper methods to manage maximum transaction sizes.
 */
@NeededForTesting
public class MergedQueryTargets {

    private record QueryKey(
            @NonNull PeopleDirectoryInfo directory,
            @NonNull Uri uri,
            @NonNull String selectionType) {}

    private final Map<QueryKey, Set<String>> mMergedTargets = new HashMap<>();

    /** Constructs an empty {@code MergedQueryTargets}. */
    public MergedQueryTargets() {}

    /**
     * Adds a single {@link QueryTarget} to the merged targets.
     *
     * <p>Unpacks the query arguments and merges/deduplicates the lookup keys.
     *
     * @param target the query target to add
     */
    public void add(@NonNull QueryTarget target) {
        PeopleDirectoryInfo directory = target.directory();
        Uri uri = target.uri();
        if (directory.authority == null) return;

        List<QueryParam> params = target.queryParams();
        for (QueryParam param : params) {
            QueryKey key = new QueryKey(directory, uri, param.type());
            mMergedTargets.computeIfAbsent(key, k -> new HashSet<>()).addAll(param.values());
        }
    }

    /**
     * Adds all {@link QueryTarget}s in the collection to the merged targets.
     *
     * @param targets the collection of query targets to add
     */
    public void addAll(@NonNull Collection<QueryTarget> targets) {
        for (QueryTarget t : targets) add(t);
    }

    /**
     * Merges all targets from another {@link MergedQueryTargets} into this one.
     *
     * @param other the other merged query targets to merge from
     */
    public void addAll(@NonNull MergedQueryTargets other) {
        for (Map.Entry<QueryKey, Set<String>> entry : other.mMergedTargets.entrySet()) {
            mMergedTargets
                    .computeIfAbsent(entry.getKey(), k -> new HashSet<>())
                    .addAll(entry.getValue());
        }
    }

    /**
     * Removes the specified {@link QueryTarget} from the merged targets.
     *
     * @param target the query target to remove
     */
    public void remove(@NonNull QueryTarget target) {
        PeopleDirectoryInfo directory = target.directory();
        Uri uri = target.uri();
        if (directory.authority == null) return;

        List<QueryParam> params = target.queryParams();
        for (QueryParam param : params) {
            QueryKey key = new QueryKey(directory, uri, param.type());
            Set<String> set = mMergedTargets.get(key);
            if (set != null) {
                set.removeAll(param.values());
                if (set.isEmpty()) {
                    mMergedTargets.remove(key);
                }
            }
        }
    }

    /**
     * Removes all {@link QueryTarget}s in the collection from the merged targets.
     *
     * @param targets the collection of query targets to remove
     */
    public void removeAll(@NonNull Collection<QueryTarget> targets) {
        for (QueryTarget t : targets) remove(t);
    }

    /**
     * Removes all targets contained in another {@link MergedQueryTargets} from this one.
     *
     * @param other the other merged query targets to remove
     */
    public void removeAll(@NonNull MergedQueryTargets other) {
        for (Map.Entry<QueryKey, Set<String>> entry : other.mMergedTargets.entrySet()) {
            Set<String> set = mMergedTargets.get(entry.getKey());
            if (set != null) {
                set.removeAll(entry.getValue());
                if (set.isEmpty()) {
                    mMergedTargets.remove(entry.getKey());
                }
            }
        }
    }

    /**
     * Returns whether this structure contains all the lookup keys requested in the target.
     *
     * @param target the query target to check
     * @return {@code true} if all lookup keys in the target are present, {@code false} otherwise
     */
    public boolean contains(@NonNull QueryTarget target) {
        PeopleDirectoryInfo directory = target.directory();
        Uri uri = target.uri();
        if (directory.authority == null) return false;

        List<QueryParam> params = target.queryParams();
        if (params.isEmpty()) return true;

        for (QueryParam param : params) {
            QueryKey key = new QueryKey(directory, uri, param.type());
            Set<String> set = mMergedTargets.get(key);
            if (set == null || !set.containsAll(param.values())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns {@code true} if this structure contains no merged targets.
     *
     * @return {@code true} if empty, {@code false} otherwise
     */
    public boolean isEmpty() {
        return mMergedTargets.isEmpty();
    }

    /**
     * Returns the number of distinct query keys (directory, URI, type combinations) in this
     * structure.
     *
     * @return the number of query keys
     */
    public int size() {
        return mMergedTargets.size();
    }

    /**
     * Directly adds query values for a specific directory, URI, and selection type.
     *
     * @param directory the directory info
     * @param uri the query URI
     * @param selectionType the selection type (e.g., lookup or phone)
     * @param values the values to add
     */
    public void addQueryValues(
            @NonNull PeopleDirectoryInfo directory,
            @NonNull Uri uri,
            @NonNull String selectionType,
            @NonNull Collection<String> values) {
        if (directory.authority == null || values.isEmpty()) return;
        QueryKey key = new QueryKey(directory, uri, selectionType);
        mMergedTargets.computeIfAbsent(key, k -> new HashSet<>()).addAll(values);
    }

    /**
     * Returns the merged targets as an iterable of {@link QueryTarget}s, chunked to ensure no
     * single target exceeds {@code maxValuesPerChunk}.
     *
     * @param maxValuesPerChunk the maximum number of values allowed in a single chunked target
     * @return an iterable of chunked query targets
     */
    public Iterable<QueryTarget> getChunkedTargets(int maxValuesPerChunk) {
        return () ->
                mMergedTargets.entrySet().stream()
                        .flatMap(
                                entry ->
                                        partition(
                                                        new ArrayList<>(entry.getValue()),
                                                        maxValuesPerChunk)
                                                .stream()
                                                .map(
                                                        chunk ->
                                                                createQueryTarget(
                                                                        entry.getKey(), chunk)))
                        .iterator();
    }

    private static QueryTarget createQueryTarget(QueryKey key, List<String> values) {
        QueryParam param = new QueryParam(key.selectionType(), values);
        return new QueryTarget(key.directory(), key.uri(), List.of(param));
    }

    private static <T> List<List<T>> partition(List<T> list, int size) {
        List<List<T>> partitions = new ArrayList<>();
        for (int i = 0; i < list.size(); i += size) {
            partitions.add(list.subList(i, Math.min(i + size, list.size())));
        }
        return partitions;
    }
}
