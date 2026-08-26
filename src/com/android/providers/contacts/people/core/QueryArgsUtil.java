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
import android.provider.PeopleContractInternal.SubQuery;
import android.provider.PeopleContractInternal.UriType;

import com.android.providers.contacts.util.NeededForTesting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Collectors;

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
     * Unpacks a {@code queryArgs} Bundle into a map from target package name to its list of {@link
     * QueryParam}s by leveraging {@link SubQuery#fromQueryArgsBundle}. Preserves the original order
     * of packages in the Bundle.
     *
     * @param queryArgs The Bundle containing the query arguments.
     * @return Map of package name to list of query parameters.
     * @throws IllegalArgumentException if {@code queryArgs} is null or contains invalid subqueries.
     */
    @NeededForTesting
    @NonNull
    public static Map<String, List<QueryParam>> unpackQueryArgs(@NonNull Bundle queryArgs) {
        List<SubQuery> subQueries = SubQuery.fromQueryArgsBundle(queryArgs, UriType.PERSON);
        return subQueriesToMap(subQueries);
    }

    /**
     * Packs a map of package names to lists of {@link QueryParam}s into a {@code queryArgs} Bundle
     * using {@link SubQuery#toQueryArgsBundle}.
     *
     * @param queryParamsByPkg Map of package name to list of query parameters.
     * @return A {@code queryArgs} Bundle containing sub-queries.
     */
    @NeededForTesting
    @NonNull
    public static Bundle packQueryArgs(@NonNull Map<String, List<QueryParam>> queryParamsByPkg) {
        Objects.requireNonNull(queryParamsByPkg, "queryParamsByPkg cannot be null");
        List<SubQuery> subQueries = new ArrayList<>();
        for (Map.Entry<String, List<QueryParam>> entry : queryParamsByPkg.entrySet()) {
            String pkg = entry.getKey();
            List<QueryParam> params = entry.getValue();
            if (pkg == null || params == null) {
                continue;
            }
            for (QueryParam param : params) {
                if (param != null) {
                    subQueries.add(new SubQuery(pkg, param.type(), List.copyOf(param.values())));
                }
            }
        }
        return SubQuery.toQueryArgsBundle(subQueries);
    }

    /**
     * Processes {@code queryArgs} and returns a list of {@link DirectoryQuery} objects for packages
     * satisfying {@code isPackageValid}. Returns an empty list if no package satisfies {@code
     * isPackageValid}.
     *
     * @param queryArgs The Bundle containing the query arguments.
     * @param uriType The URI type to validate query selection parameters against.
     * @param isPackageValid Predicate to filter target directory packages.
     * @return Non-null list of matching directory queries (empty if no targets match).
     * @throws IllegalArgumentException if {@code queryArgs} is null or contains malformed
     *     subqueries.
     */
    @NeededForTesting
    @NonNull
    public static List<DirectoryQuery> extractDirectoryQueries(
            @Nullable Bundle queryArgs,
            @NonNull PeopleProviderUriType uriType,
            @NonNull Predicate<String> isPackageValid) {
        Objects.requireNonNull(uriType, "uriType cannot be null");
        Objects.requireNonNull(isPackageValid, "isPackageValid cannot be null");

        List<SubQuery> subQueries = SubQuery.fromQueryArgsBundle(queryArgs, uriType.toInternal());

        Map<String, List<QueryParam>> queryParamsByPkg = subQueriesToMap(subQueries);
        List<DirectoryQuery> result = new ArrayList<>();
        for (Map.Entry<String, List<QueryParam>> entry : queryParamsByPkg.entrySet()) {
            String pkg = entry.getKey();
            if (isPackageValid.test(pkg)) {
                result.add(DirectoryQuery.of(pkg, uriType, entry.getValue()));
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Extracts a single {@link DirectoryQuery} from {@code queryArgs} targeting exactly one
     * package that satisfies {@code isPackageValid}.
     *
     * @param queryArgs The Bundle containing the query arguments.
     * @param uriType The URI type to validate query selection parameters against.
     * @param isPackageValid Predicate to filter target directory packages.
     * @return The single matching directory query.
     * @throws IllegalArgumentException if {@code queryArgs} is null, contains malformed
     *     subqueries, does not target any valid directory package, or targets multiple directory
     *     packages.
     */
    @NeededForTesting
    @NonNull
    public static DirectoryQuery extractSingleDirectoryQuery(
            @Nullable Bundle queryArgs,
            @NonNull PeopleProviderUriType uriType,
            @NonNull Predicate<String> isPackageValid) {
        List<DirectoryQuery> queries = extractDirectoryQueries(queryArgs, uriType, isPackageValid);
        if (queries.isEmpty()) {
            throw new IllegalArgumentException(
                    "Query arguments did not resolve to any valid directory package");
        }
        if (queries.size() > 1) {
            throw new IllegalArgumentException(
                    "Query arguments must target exactly one directory, but found "
                            + queries.size());
        }
        return queries.get(0);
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
        List<Bundle> queries =
                queryArgs.getParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, Bundle.class);
        if (queries == null || queries.isEmpty()) {
            return "Bundle({queries: []})";
        }

        return queries.stream()
                .filter(Objects::nonNull)
                .map(
                        q ->
                                String.format(
                                        "{package: \"%s\", type: \"%s\", values: %s}",
                                        q.getString(PeopleContract.QUERY_ARG_PACKAGE),
                                        q.getString(PeopleContract.QUERY_ARG_SELECTION_TYPE),
                                        Arrays.toString(
                                                q.getStringArray(
                                                        PeopleContract.QUERY_ARG_SELECTION_VALUE))))
                .collect(Collectors.joining(", ", "Bundle({queries: [", "]})"));
    }

    private static Map<String, List<QueryParam>> subQueriesToMap(List<SubQuery> subQueries) {
        Map<String, List<QueryParam>> map = new LinkedHashMap<>();
        for (SubQuery sq : subQueries) {
            map.computeIfAbsent(sq.packageName(), k -> new ArrayList<>())
                    .add(QueryParam.of(sq.selectionType(), sq.selectionValues()));
        }
        return map;
    }
}
