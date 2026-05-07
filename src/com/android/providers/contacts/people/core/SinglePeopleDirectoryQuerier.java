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
import android.content.Context;

import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.util.Log;
import android.provider.PeopleContract;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.core.PeopleCacheRepository;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import com.android.providers.contacts.util.NeededForTesting;
import java.util.Collections;
import com.google.common.collect.ImmutableList;

/**
 * Handles querying a single People Directory, fulfilling the contract defined by PeopleContract.
 * This class manages cache lookups and falls back to querying the remote directory on cache misses,
 * subsequently updating the local cache with retrieved results.
 */
@NeededForTesting
public class SinglePeopleDirectoryQuerier {
    private static final String TAG = "SinglePeopleDirectoryQ";

    // The projections are hardcoded because we need to cache all supported fields
    // for a given directory type, regardless of the requested projection.
    private enum QueryType {
        PERSON(PeopleModels.PERSON_PROJECTION) {
            @Override
            Cursor getFromCache(PeopleCacheRepository repo, String pkg, String type, String val) {
                return repo.getPersonsFromCache(pkg, type, val);
            }

            @Override
            void cacheResult(PeopleCacheRepository repo, String pkg, Cursor cursor) {
                repo.cachePersonsQueryResult(pkg, cursor);
            }

            @Override
            void evict(PeopleCacheRepository repo, String pkg, String type, List<String> values) {
                repo.evictPersons(pkg, type, values);
            }

            @Override
            boolean isValidSelectionType(String type) {
                return PeopleContract.Persons.Query.SELECTION_TYPE_PHONE.equals(type)
                        || PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL.equals(type)
                        || PeopleContract.Persons.Query.SELECTION_TYPE_GROUP_LOOKUP_KEY.equals(type)
                        || PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY.equals(type);
            }
        },
        GROUP(PeopleModels.GROUP_PROJECTION) {
            @Override
            Cursor getFromCache(PeopleCacheRepository repo, String pkg, String type, String val) {
                return repo.getGroupsFromCache(pkg, type, val);
            }

            @Override
            void cacheResult(PeopleCacheRepository repo, String pkg, Cursor cursor) {
                repo.cacheGroupsQueryResult(pkg, cursor);
            }

            @Override
            void evict(PeopleCacheRepository repo, String pkg, String type, List<String> values) {
                repo.evictGroups(pkg, type, values);
            }

            @Override
            boolean isValidSelectionType(String type) {
                return PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY.equals(type);
            }
        };

        final ImmutableList<String> projection;

        QueryType(String[] projection) {
            this.projection = ImmutableList.copyOf(projection);
        }

        abstract Cursor getFromCache(
                PeopleCacheRepository repo, String pkg, String type, String val);

        abstract void cacheResult(PeopleCacheRepository repo, String pkg, Cursor cursor);

        abstract void evict(
                PeopleCacheRepository repo, String pkg, String type, List<String> values);

        abstract boolean isValidSelectionType(String selectionType);

        void validateQueryArgs(@Nullable Bundle queryArgs) {
            if (queryArgs == null) {
                throw new IllegalArgumentException("Query args cannot be null");
            }
            ArrayList<Bundle> queries =
                    queryArgs.getParcelableArrayList(
                            PeopleContract.QUERY_ARG_QUERIES, Bundle.class);
            if (queries == null) {
                throw new IllegalArgumentException("No queries found for " + queryArgs);
            }

            for (Bundle q : queries) {
                String selectionType = q.getString(PeopleContract.QUERY_ARG_SELECTION_TYPE);
                if (!isValidSelectionType(selectionType)) {
                    throw new IllegalArgumentException("Invalid selection type: " + selectionType);
                }
            }
        }

        String[] getProjections() {
            return projection.toArray(new String[0]);
        }
    }

    private final Context mContext;
    private final PeopleCacheRepository mCacheRepository;

    @NeededForTesting
    public SinglePeopleDirectoryQuerier(
            @NonNull Context context, @NonNull PeopleCacheRepository cacheRepository) {
        mContext = context.getApplicationContext();
        mCacheRepository = cacheRepository;
    }

    private QueryType matchUri(@NonNull Uri uri) {
        String path = uri.getPath();
        if (path == null) return null;

        if (path.startsWith("/persons")) {
            return QueryType.PERSON;
        } else if (path.startsWith("/groups")) {
            return QueryType.GROUP;
        } else {
            return null;
        }
    }

    /**
     * Queries the given URI and queryArgs.
     *
     * <p>The URI should be one that has the authority of a People Directory.
     *
     * <p>First, it will try to use cached results. If there is a cache miss, it will query the
     * directory and update the cache with the results.
     */
    @NeededForTesting
    public PeopleModels.PeopleQueryResult query(
            @NonNull PeopleDirectoryInfo directory,
            @NonNull Uri uri,
            @Nullable Bundle queryArgs,
            @Nullable CancellationSignal cancellationSignal) {
        QueryType type = matchUri(uri);
        if (type == null) {
            if (Log.isLoggable(TAG, Log.ERROR)) {
                Log.e(TAG, "Unsupported URI: " + uri);
            }
            throw new IllegalArgumentException("Unsupported URI: " + uri);
        }
        type.validateQueryArgs(queryArgs);

        List<Cursor> cachedCursors = queryCached(directory, uri, queryArgs, type);
        if (cachedCursors != null) {
            try {
                if (type == QueryType.PERSON) {
                    List<PeopleModels.Person> allPersons =
                            cachedCursors.stream()
                                    .flatMap(
                                            c ->
                                                    PeopleModels.cursorToPersons(
                                                            c,
                                                            directory.packageName,
                                                            directory.authority)
                                                            .stream())
                                    .collect(java.util.stream.Collectors.toList());
                    return new PeopleModels.PersonQueryResult(allPersons);
                } else {
                    List<PeopleModels.Group> allGroups =
                            cachedCursors.stream()
                                    .flatMap(
                                            c ->
                                                    PeopleModels.cursorToGroups(
                                                            c,
                                                            directory.packageName,
                                                            directory.authority)
                                                            .stream())
                                    .collect(java.util.stream.Collectors.toList());
                    return new PeopleModels.GroupQueryResult(allGroups);
                }
            } finally {
                for (Cursor c : cachedCursors) {
                    c.close();
                }
            }
        }

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                    TAG,
                    "Cache miss, querying directory: "
                            + directory.authority
                            + ", "
                            + uri
                            + ", "
                            + queryArgs);
        }
        return queryUncached(directory, uri, queryArgs, cancellationSignal, type);
    }

    /**
     * Evicts the cache before querying the directory which will update the cache again.
     *
     * <p>URI and queryArgs have to be the People Directory URI and query args, not the platform
     * URI.
     */
    @NeededForTesting
    public PeopleModels.PeopleQueryResult queryForRefresh(
            @NonNull PeopleDirectoryInfo directory,
            @NonNull Uri uri,
            @Nullable Bundle queryArgs,
            @Nullable CancellationSignal cancellationSignal) {
        QueryType type = matchUri(uri);
        if (type == null) {
            if (Log.isLoggable(TAG, Log.ERROR)) {
                Log.e(TAG, "Unsupported URI: " + uri);
            }
            throw new IllegalArgumentException("Unsupported URI: " + uri);
        }

        List<QueryParam> unpackedQueries = unpackQueries(queryArgs);
        if (unpackedQueries.isEmpty()) {
            Log.w(
                    TAG,
                    "No queries found for "
                            + queryArgs
                            + " when querying "
                            + directory.authority
                            + ", "
                            + uri);
            return type == QueryType.PERSON
                    ? new PeopleModels.PersonQueryResult(new ArrayList<>())
                    : new PeopleModels.GroupQueryResult(new ArrayList<>());
        }

        for (QueryParam param : unpackedQueries) {
            type.evict(mCacheRepository, directory.packageName, param.type, param.values);
        }
        return queryUncached(directory, uri, queryArgs, cancellationSignal, type);
    }

    private PeopleModels.PeopleQueryResult queryUncached(
            @NonNull PeopleDirectoryInfo directory,
            @NonNull Uri uri,
            @Nullable Bundle queryArgs,
            @Nullable CancellationSignal cancellationSignal,
            @NonNull QueryType type) {
        String packageName = directory.packageName;

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Querying directory URI: " + uri + ", queryArgs: " + queryArgs);
        }
        try (Cursor result =
                mContext.getContentResolver()
                        .query(uri, type.getProjections(), queryArgs, cancellationSignal)) {

            if (result != null) {
                type.cacheResult(mCacheRepository, packageName, result);
                if (type == QueryType.PERSON) {
                    return new PeopleModels.PersonQueryResult(
                            PeopleModels.cursorToPersons(result, packageName, directory.authority));
                } else {
                    return new PeopleModels.GroupQueryResult(
                            PeopleModels.cursorToGroups(result, packageName, directory.authority));
                }
            } else {
                return type == QueryType.PERSON
                        ? new PeopleModels.PersonQueryResult(new ArrayList<>())
                        : new PeopleModels.GroupQueryResult(new ArrayList<>());
            }
        }
    }

    @Nullable
    private List<Cursor> queryCached(
            @NonNull PeopleDirectoryInfo directory,
            @NonNull Uri uri,
            @Nullable Bundle queryArgs,
            @NonNull QueryType type) {
        List<QueryParam> unpackedQueries = unpackQueries(queryArgs);
        if (unpackedQueries.isEmpty()) {
            Log.w(
                    TAG,
                    "No queries found for "
                            + queryArgs
                            + " when querying "
                            + directory.authority
                            + ", "
                            + uri);
            // Returning empty list to indicate empty valid result (not cache miss)
            return new ArrayList<>();
        }

        List<Cursor> cachedCursors = new ArrayList<>();
        for (QueryParam param : unpackedQueries) {
            for (String value : param.values) {
                Cursor cached =
                        type.getFromCache(
                                mCacheRepository, directory.packageName, param.type, value);
                if (cached != null) {
                    cached =
                            new CacheAugmentCursor(
                                    cached, param.type, value, type.getProjections());
                }
                if (cached != null && cached.getCount() > 0) {
                    cachedCursors.add(cached);
                } else {
                    // Returning null to indicate a cache miss
                    for (Cursor c : cachedCursors) {
                        c.close();
                    }
                    return null;
                }
            }
        }
        return cachedCursors;
    }

    @NonNull
    private List<QueryParam> unpackQueries(@Nullable Bundle queryArgs) {
        List<QueryParam> result = new ArrayList<>();
        if (queryArgs == null) return result;
        ArrayList<Bundle> queries =
                queryArgs.getParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, Bundle.class);
        if (queries == null) return result;

        for (Bundle queryBundle : queries) {
            String type = queryBundle.getString(PeopleContract.QUERY_ARG_SELECTION_TYPE);
            String[] values = queryBundle.getStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE);
            if (type != null && values != null) {
                result.add(new QueryParam(type, Arrays.asList(values)));
            }
        }
        return result;
    }

    private static class QueryParam {
        final String type;
        final List<String> values;

        QueryParam(String type, List<String> values) {
            this.type = type;
            this.values = values;
        }
    }
}
