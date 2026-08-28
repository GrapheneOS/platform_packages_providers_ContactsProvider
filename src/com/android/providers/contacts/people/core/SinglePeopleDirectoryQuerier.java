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
import android.content.pm.Flags;
import android.content.pm.PackageManager;
import android.content.pm.PackageManager.NameNotFoundException;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.providers.contacts.people.core.PeopleModels.Group;
import com.android.providers.contacts.people.core.PeopleModels.GroupQueryResult;
import com.android.providers.contacts.people.core.PeopleModels.PeopleQueryResult;
import com.android.providers.contacts.people.core.PeopleModels.Person;
import com.android.providers.contacts.people.core.PeopleModels.PersonQueryResult;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.List;
import java.util.Map;

/**
 * Handles querying a single People Directory, fulfilling the contract defined by PeopleContract.
 * This class manages cache lookups and falls back to querying the remote directory on cache misses,
 * subsequently updating the local cache with retrieved results.
 */
@NeededForTesting
public class SinglePeopleDirectoryQuerier {
    private static final String TAG = "SinglePeopleDirectoryQ";

    private final Context mContext;
    private final PeopleDirectoryManager mDirectoryManager;
    private final PeopleCacheDao mCacheDao;

    @NeededForTesting
    public SinglePeopleDirectoryQuerier(
            @NonNull Context context,
            @NonNull PeopleDirectoryManager directoryManager,
            @NonNull PeopleCacheDao cacheDao) {
        mContext = context;
        mDirectoryManager = directoryManager;
        mCacheDao = cacheDao;
    }

    /** Resolves the authority for a given package name using {@link PeopleDirectoryManager}. */
    @Nullable
    public String resolveAuthority(@NonNull String packageName) {
        PeopleDirectoryInfo info = mDirectoryManager.getDirectoryInfoByPackageName(packageName);
        return info != null ? info.authority() : null;
    }

    /**
     * Queries using ONLY cached results. Returns null on a cache miss.
     *
     * @param query The directory query to execute.
     */
    @NeededForTesting
    public @Nullable PeopleModels.PeopleQueryResult queryCachedOnly(@NonNull DirectoryQuery query) {
        String authority = validateAndResolveAuthority(query);
        if (authority == null) {
            return emptyResult(query.uriType());
        }
        return readFromCache(
                query.uriType(), query.getPackageName(), authority, query.queryParams());
    }

    /**
     * Queries the remote directory to refresh the cache and returns the retrieved results.
     *
     * @param query The directory query to refresh.
     * @param cancellationSignal Optional cancellation signal.
     */
    @NeededForTesting
    public PeopleModels.PeopleQueryResult queryForRefresh(
            @NonNull DirectoryQuery query, @Nullable CancellationSignal cancellationSignal) {
        String authority = validateAndResolveAuthority(query);
        if (authority == null) {
            return emptyResult(query.uriType());
        }
        if (isPackageStopped(query.getPackageName())) {
            Log.w(TAG, "Package " + query.getPackageName() + " is in stopped state");
            return emptyResult(query.uriType());
        }

        return queryRemoteAndCache(query, authority, cancellationSignal);
    }

    @Nullable
    private String validateAndResolveAuthority(@NonNull DirectoryQuery query) {
        validateQueryParams(query.uriType(), query.queryParams());

        if (query.queryParams().isEmpty()) {
            Log.w(TAG, "No queries found when querying " + query.getPackageName());
            return null;
        }
        String authority = resolveAuthority(query.getPackageName());
        if (authority == null) {
            Log.w(TAG, "Directory not found for package: " + query.getPackageName());
            return null;
        }
        return authority;
    }

    private boolean isPackageStopped(@NonNull String packageName) {
        try {
            return Flags.stayStopped()
                    && mContext.getPackageManager().isPackageStopped(packageName);
        } catch (NameNotFoundException | UnsupportedOperationException e) {
            Log.w(TAG, "Failed to check if package is stopped: " + packageName, e);
            return false;
        }
    }

    private static void validateQueryParams(
            @NonNull PeopleProviderUriType uriType, @NonNull List<QueryParam> queryParams) {
        for (QueryParam param : queryParams) {
            boolean valid =
                    switch (uriType) {
                        case PERSON ->
                                switch (param.type()) {
                                    case PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                                            PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL,
                                            PeopleContract.Persons.Query
                                                    .SELECTION_TYPE_GROUP_LOOKUP_KEY,
                                            PeopleContract.Persons.Query
                                                    .SELECTION_TYPE_LOOKUP_KEY ->
                                            true;
                                    default -> false;
                                };
                        case GROUP ->
                                PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY.equals(
                                        param.type());
                        default -> false;
                    };
            if (!valid) {
                throw new IllegalArgumentException("Invalid selection type: " + param.type());
            }
        }
    }

    @Nullable
    private PeopleQueryResult readFromCache(
            @NonNull PeopleProviderUriType uriType,
            @NonNull String packageName,
            @NonNull String authority,
            @NonNull List<QueryParam> params) {
        return switch (uriType) {
            case PERSON ->
                    mCacheDao
                            .getPersonsFromCache(packageName, authority, params)
                            .map(PersonQueryResult::new)
                            .orElse(null);
            case GROUP ->
                    mCacheDao
                            .getGroupsFromCache(packageName, authority, params)
                            .map(GroupQueryResult::new)
                            .orElse(null);
            default -> throw new IllegalArgumentException("Unsupported URI type: " + uriType);
        };
    }

    private PeopleModels.PeopleQueryResult queryRemoteAndCache(
            @NonNull DirectoryQuery query,
            @NonNull String authority,
            @Nullable CancellationSignal cancellationSignal) {
        String packageName = query.getPackageName();
        Uri directoryUri = query.buildDirectoryUri(authority);
        Bundle queryArgs = QueryArgsUtil.packQueryArgs(Map.of(packageName, query.queryParams()));
        PeopleProviderUriType uriType = query.uriType();

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Querying directory URI: " + directoryUri + ", query: " + query);
        }
        try (Cursor cursor =
                mContext.getContentResolver()
                        .query(
                                directoryUri,
                                uriType.getProjection(),
                                queryArgs,
                                cancellationSignal)) {
            if (cursor == null) {
                Log.w(
                        TAG,
                        "Remote directory returned null cursor for package: "
                                + packageName
                                + " at URI: "
                                + directoryUri);
                return emptyResult(uriType);
            }
            return switch (uriType) {
                case PERSON -> {
                    List<Person> persons =
                            PeopleModels.cursorToPersons(cursor, packageName, authority);
                    mCacheDao.cachePersonsQueryResult(packageName, persons, query.queryParams());
                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                        Log.d(
                                TAG,
                                "Retrieved and cached "
                                        + persons.size()
                                        + " persons from "
                                        + packageName);
                    }
                    yield new PersonQueryResult(persons);
                }
                case GROUP -> {
                    List<Group> groups =
                            PeopleModels.cursorToGroups(cursor, packageName, authority);
                    mCacheDao.cacheGroupsQueryResult(packageName, groups, query.queryParams());
                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                        Log.d(
                                TAG,
                                "Retrieved and cached "
                                        + groups.size()
                                        + " groups from "
                                        + packageName);
                    }
                    yield new GroupQueryResult(groups);
                }
                default -> throw new IllegalArgumentException("Unsupported URI type: " + uriType);
            };
        } catch (Exception e) {
            Log.e(
                    TAG,
                    "Failed to query remote directory for package "
                            + packageName
                            + " at URI "
                            + directoryUri,
                    e);
            return emptyResult(uriType);
        }
    }

    private static PeopleQueryResult emptyResult(@NonNull PeopleProviderUriType uriType) {
        return switch (uriType) {
            case PERSON -> new PersonQueryResult(List.of());
            case GROUP -> new GroupQueryResult(List.of());
            default -> throw new IllegalArgumentException("Unsupported URI type: " + uriType);
        };
    }
}
