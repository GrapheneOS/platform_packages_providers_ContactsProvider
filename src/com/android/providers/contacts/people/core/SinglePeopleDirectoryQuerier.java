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
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.util.NeededForTesting;

import com.google.common.collect.ImmutableList;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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
            PeopleModels.PeopleQueryResult getFromCache(
                    PeopleCacheDao dao,
                    String pkg,
                    String authority,
                    List<QueryParam> queryParams) {
                return dao.getPersonsFromCache(pkg, authority, queryParams)
                        .map(PeopleModels.PersonQueryResult::new)
                        .orElse(null);
            }

            @Override
            PeopleModels.PeopleQueryResult cacheResult(
                    PeopleCacheDao dao,
                    String pkg,
                    String authority,
                    Cursor cursor,
                    List<QueryParam> queryParams) {
                List<PeopleModels.Person> persons =
                        PeopleModels.cursorToPersons(cursor, pkg, authority);
                dao.cachePersonsQueryResult(pkg, persons, queryParams);
                return new PeopleModels.PersonQueryResult(persons);
            }

            @Override
            void evict(PeopleCacheDao dao, String pkg, String type, List<String> values) {
                dao.evictPersons(pkg, type, values);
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
            PeopleModels.PeopleQueryResult getFromCache(
                    PeopleCacheDao dao,
                    String pkg,
                    String authority,
                    List<QueryParam> queryParams) {
                return dao.getGroupsFromCache(pkg, authority, queryParams)
                        .map(PeopleModels.GroupQueryResult::new)
                        .orElse(null);
            }

            @Override
            PeopleModels.PeopleQueryResult cacheResult(
                    PeopleCacheDao dao,
                    String pkg,
                    String authority,
                    Cursor cursor,
                    List<QueryParam> queryParams) {
                List<PeopleModels.Group> groups =
                        PeopleModels.cursorToGroups(cursor, pkg, authority);
                dao.cacheGroupsQueryResult(pkg, groups, queryParams);
                return new PeopleModels.GroupQueryResult(groups);
            }

            @Override
            void evict(PeopleCacheDao dao, String pkg, String type, List<String> values) {
                dao.evictGroups(pkg, type, values);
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

        abstract PeopleModels.PeopleQueryResult getFromCache(
                PeopleCacheDao dao, String pkg, String authority, List<QueryParam> queryParams);

        abstract PeopleModels.PeopleQueryResult cacheResult(
                PeopleCacheDao dao,
                String pkg,
                String authority,
                Cursor cursor,
                List<QueryParam> queryParams);

        abstract void evict(PeopleCacheDao dao, String pkg, String type, List<String> values);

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
    private final PeopleCacheDao mCacheDao;

    @NeededForTesting
    public SinglePeopleDirectoryQuerier(
            @NonNull Context context, @NonNull PeopleCacheDao cacheDao) {
        mContext = context;
        mCacheDao = cacheDao;
    }

    private QueryType matchUri(@NonNull Uri uri) {
        PeopleProviderUriType type = PeopleProviderUriType.matchUri(uri);
        if (type == null) return null;
        return switch (type) {
            case PERSON -> QueryType.PERSON;
            case GROUP -> QueryType.GROUP;
            default -> null;
        };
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

        PeopleModels.PeopleQueryResult cachedResult = queryCached(directory, uri, queryArgs, type);
        if (cachedResult != null) {
            return cachedResult;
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

    /** Queries the given URI using ONLY cached results. Returns null on a cache miss. */
    @NeededForTesting
    public @Nullable PeopleModels.PeopleQueryResult queryCachedOnly(
            @NonNull PeopleDirectoryInfo directory, @NonNull Uri uri, @Nullable Bundle queryArgs) {
        QueryType type = matchUri(uri);
        if (type == null) {
            if (Log.isLoggable(TAG, Log.ERROR)) {
                Log.e(TAG, "Unsupported URI: " + uri);
            }
            throw new IllegalArgumentException("Unsupported URI: " + uri);
        }
        type.validateQueryArgs(queryArgs);

        return queryCached(directory, uri, queryArgs, type);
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
            type.evict(mCacheDao, directory.packageName, param.type(), param.values());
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
        List<QueryParam> unpackedQueries = unpackQueries(queryArgs);
        try (Cursor result =
                mContext.getContentResolver()
                        .query(uri, type.getProjections(), queryArgs, cancellationSignal)) {

            if (result != null) {
                return type.cacheResult(
                        mCacheDao, packageName, directory.authority, result, unpackedQueries);
            } else {
                return type == QueryType.PERSON
                        ? new PeopleModels.PersonQueryResult(new ArrayList<>())
                        : new PeopleModels.GroupQueryResult(new ArrayList<>());
            }
        }
    }

    @Nullable
    private PeopleModels.PeopleQueryResult queryCached(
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
            // Return an empty result to mean empty valid result.
            return type == QueryType.PERSON
                    ? new PeopleModels.PersonQueryResult(new ArrayList<>())
                    : new PeopleModels.GroupQueryResult(new ArrayList<>());
        }
        return type.getFromCache(
                mCacheDao, directory.packageName, directory.authority, unpackedQueries);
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
}
