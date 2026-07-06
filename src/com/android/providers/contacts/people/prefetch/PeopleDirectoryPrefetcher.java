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
package com.android.providers.contacts.people.prefetch;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.provider.PeopleContract;
import android.util.Log;

import com.android.providers.contacts.people.core.PeopleCacheRepository;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.util.NeededForTesting;

import java.util.ArrayList;
import java.util.List;

/**
 * Helper class to prefetch people directory data into the local contacts provider cache.
 *
 * <p>Performs chunked queries against call logs and contacts to identify frequently contacted
 * persons and groups, then issues refresh queries to the underlying directory provider.
 */
@NeededForTesting
public class PeopleDirectoryPrefetcher {
    private static final String TAG = "PeopleDirectoryPrefetch";
    private static final int CHUNK_SIZE = 200;
    private static final long CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000L; // 30 days

    private final Context mContext;
    private final SinglePeopleDirectoryQuerier mSingleDirectoryQuerier;
    private final CallLogsReader mCallLogReader;
    private final ContactsReader mContactsReader;
    private final PeopleCacheRepository mCacheRepository;

    /**
     * @param context The application context.
     * @param singleDirectoryQuerier Querier for executing directory refresh queries.
     * @param callLogReader Reader for identifying lookup keys from recent call logs.
     * @param contactsReader Reader for identifying phones and emails from local contacts.
     * @param cacheRepository Repository for checking cache coverage and managing entries.
     */
    public PeopleDirectoryPrefetcher(
            @NonNull Context context,
            @NonNull SinglePeopleDirectoryQuerier singleDirectoryQuerier,
            @NonNull CallLogsReader callLogReader,
            @NonNull ContactsReader contactsReader,
            @NonNull PeopleCacheRepository cacheRepository) {
        mContext = context;
        mSingleDirectoryQuerier = singleDirectoryQuerier;
        mCallLogReader = callLogReader;
        mContactsReader = contactsReader;
        mCacheRepository = cacheRepository;
    }

    /**
     * Initiates prefetching for the specified people directory.
     *
     * <p>Reads lookup keys, phones, and emails in chunks, then requests directory refreshes for
     * those identifiers.
     *
     * @param directory The directory to prefetch.
     */
    public void prefetchDirectory(@NonNull final PeopleDirectoryInfo directory) {
        String packageName = directory.packageName;
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Starting prefetch for " + packageName);
        }

        try {
            mCallLogReader.readLookupKeys(
                    CHUNK_SIZE,
                    chunk -> {
                        List<String> personKeys = new ArrayList<>();
                        List<String> groupKeys = new ArrayList<>();
                        for (CallLogsReader.LookupItem item : chunk) {
                            if (!directory.packageName.equals(item.packageName())) {
                                continue;
                            }
                            if (item.type() == CallLogsReader.LookupType.PERSON) {
                                personKeys.add(item.lookupKey());
                            } else if (item.type() == CallLogsReader.LookupType.GROUP) {
                                groupKeys.add(item.lookupKey());
                            }
                        }
                        if (!personKeys.isEmpty()) {
                            List<String> filteredPersons =
                                    mCacheRepository.filterUncoveredOrExpiredPersonQueryValues(
                                            directory.packageName,
                                            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                                            personKeys,
                                            CACHE_TTL_MS);
                            prefetchPersons(
                                    directory,
                                    PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY,
                                    filteredPersons);
                        }
                        if (!groupKeys.isEmpty()) {
                            List<String> filteredGroups =
                                    mCacheRepository.filterUncoveredOrExpiredGroupQueryValues(
                                            directory.packageName,
                                            PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                            groupKeys,
                                            CACHE_TTL_MS);
                            prefetchGroups(
                                    directory,
                                    PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY,
                                    filteredGroups);
                        }
                    });

            mContactsReader.readPhones(
                    CHUNK_SIZE,
                    chunk -> {
                        List<String> filtered =
                                mCacheRepository.filterUncoveredOrExpiredPersonQueryValues(
                                        directory.packageName,
                                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                                        chunk,
                                        CACHE_TTL_MS);
                        prefetchPersons(
                                directory,
                                PeopleContract.Persons.Query.SELECTION_TYPE_PHONE,
                                filtered);
                    });

            mContactsReader.readEmails(
                    CHUNK_SIZE,
                    chunk -> {
                        List<String> filtered =
                                mCacheRepository.filterUncoveredOrExpiredPersonQueryValues(
                                        directory.packageName,
                                        PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL,
                                        chunk,
                                        CACHE_TTL_MS);
                        prefetchPersons(
                                directory,
                                PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL,
                                filtered);
                    });
        } catch (RuntimeException e) {
            Log.e(TAG, "Aborting prefetch for " + packageName, e);
        }
    }

    private void prefetchPersons(
            @NonNull final PeopleDirectoryInfo directory,
            @NonNull final String selectionType,
            @Nullable final List<String> selectionValues) {
        if (selectionValues == null || selectionValues.isEmpty()) return;
        Uri uri =
                PeopleContract.Persons.CONTENT_URI
                        .buildUpon()
                        .authority(directory.authority)
                        .build();
        PeopleContract.Persons.Query.Builder builder = new PeopleContract.Persons.Query.Builder();
        switch (selectionType) {
            case PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY:
                builder.addLookupQuery(directory.packageName, selectionValues);
                break;
            case PeopleContract.Persons.Query.SELECTION_TYPE_PHONE:
                builder.addPhoneQuery(directory.packageName, selectionValues);
                break;
            case PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL:
                builder.addEmailQuery(directory.packageName, selectionValues);
                break;
            default:
                throw new IllegalStateException("Unexpected selection type: " + selectionType);
        }
        Bundle queryArgs = builder.build();
        prefetch(directory, uri, queryArgs, selectionType, selectionValues.size());
    }

    private void prefetchGroups(
            @NonNull final PeopleDirectoryInfo directory,
            @NonNull final String selectionType,
            @Nullable final List<String> selectionValues) {
        if (selectionValues == null || selectionValues.isEmpty()) return;

        Uri uri =
                PeopleContract.Groups.CONTENT_URI
                        .buildUpon()
                        .authority(directory.authority)
                        .build();
        PeopleContract.Groups.Query.Builder builder = new PeopleContract.Groups.Query.Builder();
        switch (selectionType) {
            case PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY:
                builder.addLookupQuery(directory.packageName, selectionValues);
                break;
            default:
                throw new IllegalStateException("Unexpected selection type: " + selectionType);
        }
        Bundle queryArgs = builder.build();
        prefetch(directory, uri, queryArgs, selectionType, selectionValues.size());
    }

    private void prefetch(
            @NonNull final PeopleDirectoryInfo directory,
            @NonNull final Uri uri,
            @NonNull final Bundle queryArgs,
            @NonNull final String selectionType,
            final int size) {
        try {
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "Prefetching chunk of size " + size + " for " + selectionType);
            }
            mSingleDirectoryQuerier.queryForRefresh(directory, uri, queryArgs, null);
        } catch (Exception e) {
            Log.e(
                    TAG,
                    "Error prefetching chunk for "
                            + selectionType
                            + ". Aborting directory prefetch.",
                    e);
            throw new RuntimeException("Prefetch aborted", e);
        }
    }
}
