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
import android.os.Bundle;
import android.provider.PeopleContract;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Utility class for operations related to the `queryArgs` Bundle that People Provider receives from
 * its `query` function.
 *
 * <p>For definition of the `queryArgs` Bundle, see {@link PeopleContract.Persons.Query} and {@link
 * PeopleContract.Groups.Query}. The `queryArgs` Bundle can be split into separate app-specific
 * ones, each of which could be sent to a specific People Directory.
 */
@NeededForTesting
public final class QueryArgsUtil {
    private QueryArgsUtil() {}

    /**
     * Processes the top-level queryArgs and matches them with available directories. Returns a list
     * of DirectoryQuery objects respecting the original package order. Returns null if the
     * {@code queryArgs} is invalid (including cases of no queries found or no directories match,
     * therefore empty list would not be returned).
     */
    @NeededForTesting
    @Nullable
    public static List<DirectoryQuery> extractDirectoryQueries(
            @Nullable Bundle queryArgs,
            @NonNull PeopleProviderUriType uriType,
            @NonNull Function<List<String>, List<PeopleDirectoryInfo>> directoryLookup) {

        List<Bundle> queries = extractQueries(queryArgs);
        if (queries == null || queries.isEmpty()) {
            return null;
        }

        // Group query parameters by package name, preserving package insertion order
        Map<String, List<QueryParam>> groupedParamsByPkg = new LinkedHashMap<>();
        for (Bundle b : queries) {
            if (b == null) continue;
            String pkg = b.getString(PeopleContract.QUERY_ARG_PACKAGE);
            String type = b.getString(PeopleContract.QUERY_ARG_SELECTION_TYPE);
            String[] values = b.getStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE);
            if (pkg != null && type != null && values != null) {
                groupedParamsByPkg
                        .computeIfAbsent(pkg, k -> new ArrayList<>())
                        .add(QueryParam.of(type, Arrays.asList(values)));
            }
        }

        if (groupedParamsByPkg.isEmpty()) {
            return null;
        }

        List<String> packageNames = new ArrayList<>(groupedParamsByPkg.keySet());
        List<PeopleDirectoryInfo> matchedDirs = directoryLookup.apply(packageNames);

        if (matchedDirs == null || matchedDirs.isEmpty()) {
            return null;
        }

        // Group matched dirs by package for quick lookup (1:1 mapping)
        Map<String, PeopleDirectoryInfo> dirsByPkg = new HashMap<>();
        for (PeopleDirectoryInfo dir : matchedDirs) {
            dirsByPkg.put(dir.packageName(), dir);
        }

        List<DirectoryQuery> result = new ArrayList<>();

        // Iterate in the order of packages in groupedParamsByPkg (original order)
        for (Map.Entry<String, List<QueryParam>> entry : groupedParamsByPkg.entrySet()) {
            String pkg = entry.getKey();
            List<QueryParam> params = entry.getValue();

            PeopleDirectoryInfo dir = dirsByPkg.get(pkg);
            if (dir != null && !params.isEmpty()) {
                result.add(DirectoryQuery.of(pkg, uriType, params));
            }
        }

        return result.isEmpty() ? null : result;
    }

    /**
     * Extracts the unique target package name from a `queryArgs` Bundle that is expected to contain
     * exactly one subquery request.
     *
     * @param queryArgs The Bundle containing the query arguments.
     * @return The resolved target directory package name.
     * @throws IllegalArgumentException if the validation checks fail (e.g., if queryArgs contains
     *     more or less than one subquery, or if the target package is missing).
     */
    @NeededForTesting
    @NonNull
    public static String extractSingleQueryTargetPackage(@NonNull Bundle queryArgs) {
        Objects.requireNonNull(queryArgs, "Query arguments bundle cannot be null");
        List<Bundle> queries = extractQueries(queryArgs);
        if (queries == null || queries.size() != 1) {
            throw new IllegalArgumentException(
                    "Query request lists cannot be empty and must contain exactly one subquery");
        }

        Bundle firstQuery = queries.get(0);
        String targetPackage = firstQuery.getString(PeopleContract.QUERY_ARG_PACKAGE);
        if (targetPackage == null || targetPackage.isEmpty()) {
            throw new IllegalArgumentException("Target package name missing in query arguments");
        }
        return targetPackage;
    }

    @Nullable
    private static List<Bundle> extractQueries(@Nullable Bundle queryArgs) {
        if (queryArgs == null) return null;
        return queryArgs.getParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, Bundle.class);
    }

    /**
     * Returns a debug string representation of the query arguments contained within the provided
     * Bundle.
     */
    @NeededForTesting
    @NonNull
    public static String debugString(@Nullable Bundle queryArgs) {
        if (queryArgs == null) {
            return "null";
        }
        List<Bundle> queries = extractQueries(queryArgs);
        if (queries == null || queries.isEmpty()) {
            return "Bundle({queries: []})";
        }

        StringBuilder sb = new StringBuilder("Bundle({queries: [");
        for (int i = 0; i < queries.size(); i++) {
            Bundle q = queries.get(i);
            sb.append("{package: \"")
                    .append(q.getString(PeopleContract.QUERY_ARG_PACKAGE))
                    .append("\", ");
            sb.append("type: \"")
                    .append(q.getString(PeopleContract.QUERY_ARG_SELECTION_TYPE))
                    .append("\", ");
            sb.append("values: ")
                    .append(
                            Arrays.toString(
                                    q.getStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE)))
                    .append("}");
            if (i < queries.size() - 1) {
                sb.append(", ");
            }
        }
        sb.append("]})");
        return sb.toString();
    }

    /** Returns a debug string representation of a DirectoryQuery. */
    @NeededForTesting
    @NonNull
    public static String debugString(@Nullable DirectoryQuery query) {
        if (query == null) return "null";
        return "DirectoryQuery(package="
                + query.getPackageName()
                + ", uriType="
                + query.uriType()
                + ", params="
                + query.queryParams()
                + ")";
    }

    /** Returns a debug string representation of a list of DirectoryQueries. */
    @NeededForTesting
    @NonNull
    public static String debugString(@Nullable List<DirectoryQuery> queries) {
        if (queries == null) return "null";
        return queries.stream().map(QueryArgsUtil::debugString).toList().toString();
    }

    /** Unpacks a queryArgs Bundle into a list of QueryParam records. */
    @NeededForTesting
    @NonNull
    public static List<QueryParam> unpackQueries(@Nullable Bundle queryArgs) {
        List<QueryParam> result = new ArrayList<>();
        if (queryArgs == null) return result;
        ArrayList<Bundle> queries =
                queryArgs.getParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, Bundle.class);
        if (queries == null) return result;

        for (Bundle queryBundle : queries) {
            if (queryBundle == null) {
                continue;
            }
            String type = queryBundle.getString(PeopleContract.QUERY_ARG_SELECTION_TYPE);
            String[] values = queryBundle.getStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE);
            if (type != null && values != null) {
                result.add(QueryParam.of(type, Arrays.asList(values)));
            }
        }
        return result;
    }

    /** Packs a list of QueryParam records into a queryArgs Bundle. */
    @NeededForTesting
    @NonNull
    public static Bundle packQueries(@NonNull List<QueryParam> params) {
        ArrayList<Bundle> queryList = new ArrayList<>(params.size());
        for (QueryParam param : params) {
            Bundle b = new Bundle();
            b.putString(PeopleContract.QUERY_ARG_SELECTION_TYPE, param.type());
            b.putStringArray(
                    PeopleContract.QUERY_ARG_SELECTION_VALUE,
                    param.values().toArray(new String[0]));
            queryList.add(b);
        }
        Bundle queryArgs = new Bundle();
        queryArgs.putParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, queryList);
        return queryArgs;
    }
}
