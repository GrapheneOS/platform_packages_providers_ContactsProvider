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
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.provider.PeopleContract;
import android.provider.PeopleContractInternal.UriType;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.stream.Stream;

/** Models for People Directory query results. */
public final class PeopleModels {
    private static final String TAG = "PeopleModels";

    /** Projection for querying a Person from a People Directory. */
    public static final String[] PERSON_PROJECTION = UriType.PERSON.getProjection();

    /** Projection for querying a Group from a People Directory. */
    public static final String[] GROUP_PROJECTION = UriType.GROUP.getProjection();

    /** Projection for querying Directories. */
    public static final String[] DIRECTORY_PROJECTION = UriType.DIRECTORIES.getProjection();

    /** Client default projection for querying Persons from PeopleProvider. */
    public static final String[] CLIENT_PERSON_PROJECTION =
            Stream.concat(Arrays.stream(PERSON_PROJECTION), Arrays.stream(DIRECTORY_PROJECTION))
                    .toArray(String[]::new);

    /** Client default projection for querying Groups from PeopleProvider. */
    public static final String[] CLIENT_GROUP_PROJECTION =
            Stream.concat(Arrays.stream(GROUP_PROJECTION), Arrays.stream(DIRECTORY_PROJECTION))
                    .toArray(String[]::new);

    /** Represents a Person retrieved from a People Directory. */
    public record Person(
            @NonNull String lookupKey,
            @Nullable String photoUri,
            @Nullable String displayName,
            int capability,
            boolean isKnown,
            @NonNull String selectionValue,
            @NonNull String selectionType,
            @NonNull String packageName,
            @NonNull String directoryAuthority) {}

    /** Represents a Group retrieved from a People Directory. */
    public record Group(
            @NonNull String lookupKey,
            @Nullable String displayName,
            @NonNull String selectionValue,
            @NonNull String selectionType,
            @NonNull String packageName,
            @NonNull String directoryAuthority) {}

    /** Base interface for People Directory query results. */
    public sealed interface PeopleQueryResult permits PersonQueryResult, GroupQueryResult {}

    /** Query result containing a list of Persons. */
    public record PersonQueryResult(@NonNull List<Person> persons) implements PeopleQueryResult {}

    /** Query result containing a list of Groups. */
    public record GroupQueryResult(@NonNull List<Group> groups) implements PeopleQueryResult {}

    /**
     * Converts a Cursor containing Person data into a List of Person objects.
     *
     * @param cursor The cursor to convert.
     * @param packageName The package name of the directory provider.
     * @param directoryAuthority The authority of the directory provider.
     * @return A list of Person objects.
     */
    @NonNull
    public static List<Person> cursorToPersons(
            @NonNull Cursor cursor,
            @NonNull String packageName,
            @NonNull String directoryAuthority) {
        validateRequiredColumns(
                cursor,
                PeopleContract.Persons.LOOKUP_KEY,

                PeopleContract.QUERY_ARG_SELECTION_VALUE,
                PeopleContract.QUERY_ARG_SELECTION_TYPE);

        List<Person> list = new ArrayList<>();
        int lookupKeyIdx = cursor.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY);
        int photoUriIdx = cursor.getColumnIndex(PeopleContract.Persons.PHOTO_URI);
        int displayNameIdx = cursor.getColumnIndex(PeopleContract.Persons.DISPLAY_NAME);
        int capabilityIdx = cursor.getColumnIndex(PeopleContract.Persons.CAPABILITY);
        int isKnownIdx = cursor.getColumnIndex(PeopleContract.Persons.IS_KNOWN);
        int valueIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE);
        int typeIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE);

        int initialPosition = cursor.getPosition();
        cursor.moveToPosition(-1);
        try {
            while (cursor.moveToNext()) {
                if (cursor.isNull(lookupKeyIdx)) {
                    // If code reaches here, it means there is a cache hit for a query with an empty
                    // result, we can skip this row.
                    continue;
                }
                if (cursor.isNull(valueIdx) || cursor.isNull(typeIdx)) {
                    Log.e(
                            TAG,
                            "Required column (selection value/type) is null in cursor row for"
                                    + " Person in package "
                                    + packageName
                                    + ", skipping row.");
                    continue;
                }

                String lookupKey = cursor.getString(lookupKeyIdx);
                String photoUri = sanitizePhotoUri(getStringOrNull(cursor, photoUriIdx));
                String displayName = getStringOrNull(cursor, displayNameIdx);
                int capability = getIntOrDefault(cursor, capabilityIdx, 0);
                boolean isKnown = getBooleanOrDefault(cursor, isKnownIdx, false);
                String value = cursor.getString(valueIdx);
                String type = cursor.getString(typeIdx);

                list.add(
                        new Person(
                                lookupKey,
                                photoUri,
                                displayName,
                                capability,
                                isKnown,
                                value,
                                type,
                                packageName,
                                directoryAuthority));
            }
        } finally {
            cursor.moveToPosition(initialPosition);
        }
        return list;
    }

    /**
     * Converts a Cursor containing Group data into a List of Group objects.
     *
     * @param cursor The cursor to convert.
     * @param packageName The package name of the directory provider.
     * @param directoryAuthority The authority of the directory provider.
     * @return A list of Group objects.
     */
    @NonNull
    public static List<Group> cursorToGroups(
            @NonNull Cursor cursor,
            @NonNull String packageName,
            @NonNull String directoryAuthority) {
        validateRequiredColumns(
                cursor,
                PeopleContract.Groups.LOOKUP_KEY,
                PeopleContract.QUERY_ARG_SELECTION_VALUE,
                PeopleContract.QUERY_ARG_SELECTION_TYPE);

        List<Group> list = new ArrayList<>();
        int lookupKeyIdx = cursor.getColumnIndex(PeopleContract.Groups.LOOKUP_KEY);
        int displayNameIdx = cursor.getColumnIndex(PeopleContract.Groups.DISPLAY_NAME);
        int valueIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE);
        int typeIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE);

        int initialPosition = cursor.getPosition();
        cursor.moveToPosition(-1);
        try {
            while (cursor.moveToNext()) {
                if (cursor.isNull(lookupKeyIdx)) {
                    // If code reaches here, it means there is a cache hit for a query with an empty
                    // result, we can skip this row.
                    continue;
                }
                if (cursor.isNull(valueIdx) || cursor.isNull(typeIdx)) {
                    Log.e(
                            TAG,
                            "Required column (selection value/type) is null in cursor row for Group"
                                    + " in package "
                                    + packageName
                                    + ", skipping row.");
                    continue;
                }

                String lookupKey = cursor.getString(lookupKeyIdx);
                String displayName = getStringOrNull(cursor, displayNameIdx);
                String value = cursor.getString(valueIdx);
                String type = cursor.getString(typeIdx);

                list.add(
                        new Group(
                                lookupKey,
                                displayName,
                                value,
                                type,
                                packageName,
                                directoryAuthority));
            }
        } finally {
            cursor.moveToPosition(initialPosition);
        }
        return list;
    }

    /**
     * Converts a List of Person objects into a MatrixCursor based on the requested projection.
     *
     * @param persons The list of persons to convert.
     * @param projection The requested projection. If null, CLIENT_PERSON_PROJECTION is used.
     * @return A MatrixCursor containing the person data.
     */
    @NonNull
    public static MatrixCursor convertPersonsToCursor(
            @Nullable List<Person> persons, @Nullable String[] projection) {
        return convertToCursor(
                persons,
                projection,
                CLIENT_PERSON_PROJECTION,
                (person, column) ->
                        switch (column) {
                            case PeopleContract.Persons.LOOKUP_KEY -> person.lookupKey();
                            case PeopleContract.Persons.PHOTO_URI -> person.photoUri();
                            case PeopleContract.Persons.DISPLAY_NAME -> person.displayName();
                            case PeopleContract.Persons.CAPABILITY -> person.capability();
                            case PeopleContract.Persons.IS_KNOWN -> person.isKnown() ? 1 : 0;
                            case PeopleContract.QUERY_ARG_SELECTION_VALUE ->
                                    person.selectionValue();
                            case PeopleContract.QUERY_ARG_SELECTION_TYPE -> person.selectionType();
                            case PeopleContract.Directory.DIRECTORY_AUTHORITY ->
                                    person.directoryAuthority();
                            case PeopleContract.Directory.PACKAGE_NAME -> person.packageName();
                            default -> null;
                        });
    }

    /**
     * Converts a List of Group objects into a MatrixCursor based on the requested projection.
     *
     * @param groups The list of groups to convert.
     * @param projection The requested projection. If null, CLIENT_GROUP_PROJECTION is used.
     * @return A MatrixCursor containing the group data.
     */
    @NonNull
    public static MatrixCursor convertGroupsToCursor(
            @Nullable List<Group> groups, @Nullable String[] projection) {
        return convertToCursor(
                groups,
                projection,
                CLIENT_GROUP_PROJECTION,
                (group, column) ->
                        switch (column) {
                            case PeopleContract.Groups.LOOKUP_KEY -> group.lookupKey();
                            case PeopleContract.Groups.DISPLAY_NAME -> group.displayName();
                            case PeopleContract.QUERY_ARG_SELECTION_VALUE -> group.selectionValue();
                            case PeopleContract.QUERY_ARG_SELECTION_TYPE -> group.selectionType();
                            case PeopleContract.Directory.DIRECTORY_AUTHORITY ->
                                    group.directoryAuthority();
                            case PeopleContract.Directory.PACKAGE_NAME -> group.packageName();
                            default -> null;
                        });
    }

    @NonNull
    private static <T> MatrixCursor convertToCursor(
            @Nullable List<T> items,
            @Nullable String[] projection,
            @NonNull String[] defaultProjection,
            @NonNull BiFunction<T, String, Object> columnMapper) {
        String[] actualProjection = Objects.requireNonNullElse(projection, defaultProjection);
        MatrixCursor cursor = new MatrixCursor(actualProjection);
        if (items != null) {
            for (T item : items) {
                Object[] row = new Object[actualProjection.length];
                Arrays.setAll(row, i -> columnMapper.apply(item, actualProjection[i]));
                cursor.addRow(row);
            }
        }
        return cursor;
    }

    private static void validateRequiredColumns(
            @NonNull Cursor cursor, @NonNull String... requiredColumns) {
        for (String column : requiredColumns) {
            if (cursor.getColumnIndex(column) == -1) {
                Log.e(TAG, "Missing required column in cursor: " + column);
                throw new IllegalArgumentException("Missing required column: " + column);
            }
        }
    }

    @Nullable
    private static String getStringOrNull(@NonNull Cursor cursor, int columnIndex) {
        return (columnIndex == -1 || cursor.isNull(columnIndex))
                ? null
                : cursor.getString(columnIndex);
    }

    private static int getIntOrDefault(@NonNull Cursor cursor, int columnIndex, int defaultValue) {
        return (columnIndex == -1 || cursor.isNull(columnIndex))
                ? defaultValue
                : cursor.getInt(columnIndex);
    }

    private static boolean getBooleanOrDefault(
            @NonNull Cursor cursor, int columnIndex, boolean defaultValue) {
        return (columnIndex == -1 || cursor.isNull(columnIndex))
                ? defaultValue
                : cursor.getInt(columnIndex) != 0;
    }

    @Nullable
    private static String sanitizePhotoUri(@Nullable String photoUri) {
        if (photoUri != null) {
            try {
                if ("content".equalsIgnoreCase(Uri.parse(photoUri).getScheme())) {
                    Log.w(TAG, "Rejecting photo_uri with content:// scheme: " + photoUri);
                    return null;
                }
            } catch (Exception e) {
                Log.w(TAG, "Rejecting unparsable photo_uri: " + photoUri, e);
                return null;
            }
        }
        return photoUri;
    }
}
