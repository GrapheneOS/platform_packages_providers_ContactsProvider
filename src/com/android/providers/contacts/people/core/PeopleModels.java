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
import android.provider.PeopleContract;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

/** Models for People Directory query results. */
public final class PeopleModels {
    private static final String TAG = "PeopleModels";

    /** Projection for querying a Person from a People Directory. */
    public static final String[] PERSON_PROJECTION = {
        PeopleContract.Persons.LOOKUP_KEY,
        PeopleContract.Persons.PHOTO_URI,
        PeopleContract.Persons.DISPLAY_NAME,
        PeopleContract.Persons.CAPABILITY,
        PeopleContract.Persons.IS_KNOWN,
        PeopleContract.QUERY_ARG_SELECTION_VALUE,
        PeopleContract.QUERY_ARG_SELECTION_TYPE
    };

    /** Projection for querying a Group from a People Directory. */
    public static final String[] GROUP_PROJECTION = {
        PeopleContract.Groups.LOOKUP_KEY,
        PeopleContract.Groups.DISPLAY_NAME,
        PeopleContract.QUERY_ARG_SELECTION_VALUE,
        PeopleContract.QUERY_ARG_SELECTION_TYPE
    };

    /** Projection for querying Directories. */
    public static final String[] DIRECTORY_PROJECTION = {
        PeopleContract.Directory.DIRECTORY_AUTHORITY,
        PeopleContract.Directory.PACKAGE_NAME
    };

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
        List<Person> list = new ArrayList<>();
        int lookupKeyIdx = cursor.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY);
        if (lookupKeyIdx == -1) {
            return list;
        }
        int photoUriIdx = cursor.getColumnIndex(PeopleContract.Persons.PHOTO_URI);
        int displayNameIdx = cursor.getColumnIndex(PeopleContract.Persons.DISPLAY_NAME);
        int capabilityIdx = cursor.getColumnIndex(PeopleContract.Persons.CAPABILITY);
        int isKnownIdx = cursor.getColumnIndex(PeopleContract.Persons.IS_KNOWN);
        int valueIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE);
        int typeIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE);

        int initialPosition = cursor.getPosition();
        cursor.moveToPosition(-1);
        while (cursor.moveToNext()) {
            if (cursor.isNull(lookupKeyIdx)) {
                // If code reaches here, it means there is a cache hit for a query with an empty
                // result, we can skip this row.
                continue;
            }
            String lookupKey = cursor.getString(lookupKeyIdx);

            String photoUri =
                    photoUriIdx != -1 && !cursor.isNull(photoUriIdx)
                            ? cursor.getString(photoUriIdx)
                            : null;

            if (valueIdx == -1
                    || cursor.isNull(valueIdx)
                    || typeIdx == -1
                    || cursor.isNull(typeIdx)) {
                Log.e(
                        TAG,
                        "Required column is null or missing in cursor row for Person, skipping.");
                continue;
            }

            String displayName =
                    displayNameIdx != -1 && !cursor.isNull(displayNameIdx)
                            ? cursor.getString(displayNameIdx)
                            : null;
            int capability =
                    capabilityIdx != -1 && !cursor.isNull(capabilityIdx)
                            ? cursor.getInt(capabilityIdx)
                            : 0;
            boolean isKnown =
                    isKnownIdx != -1 && !cursor.isNull(isKnownIdx)
                            ? cursor.getInt(isKnownIdx) != 0
                            : false;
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
        cursor.moveToPosition(initialPosition);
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
        List<Group> list = new ArrayList<>();
        int lookupKeyIdx = cursor.getColumnIndex(PeopleContract.Groups.LOOKUP_KEY);
        if (lookupKeyIdx == -1) {
            return list;
        }
        int displayNameIdx = cursor.getColumnIndex(PeopleContract.Groups.DISPLAY_NAME);
        int valueIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE);
        int typeIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE);

        int initialPosition = cursor.getPosition();
        cursor.moveToPosition(-1);
        while (cursor.moveToNext()) {
            if (cursor.isNull(lookupKeyIdx)) {
                // If code reaches here, it means there is a cache hit for a query with an empty
                // result, we can skip this row.
                continue;
            }
            String lookupKey = cursor.getString(lookupKeyIdx);

            if (valueIdx == -1
                    || cursor.isNull(valueIdx)
                    || typeIdx == -1
                    || cursor.isNull(typeIdx)) {
                Log.e(TAG, "Required column is null or missing in cursor row for Group, skipping.");
                continue;
            }

            String displayName =
                    displayNameIdx != -1 && !cursor.isNull(displayNameIdx)
                            ? cursor.getString(displayNameIdx)
                            : null;
            String value = cursor.getString(valueIdx);
            String type = cursor.getString(typeIdx);

            list.add(
                    new Group(
                            lookupKey, displayName, value, type, packageName, directoryAuthority));
        }
        cursor.moveToPosition(initialPosition);
        return list;
    }

    /**
     * Converts a List of Person objects into a MatrixCursor based on the requested projection.
     *
     * @param persons The list of persons to convert.
     * @param projection The requested projection. If null, standard PERSON_PROJECTION is used.
     * @return A MatrixCursor containing the person data.
     */
    @NonNull
    public static MatrixCursor convertPersonsToCursor(
            @Nullable List<Person> persons, @Nullable String[] projection) {
        String[] actualProjection = projection != null ? projection : PERSON_PROJECTION;
        MatrixCursor cursor = new MatrixCursor(actualProjection);
        if (persons == null) return cursor;
        for (Person p : persons) {
            Object[] row = new Object[actualProjection.length];
            for (int i = 0; i < actualProjection.length; i++) {
                String col = actualProjection[i];
                row[i] =
                        switch (col) {
                            case PeopleContract.Persons.LOOKUP_KEY -> p.lookupKey();
                            case PeopleContract.Persons.PHOTO_URI -> p.photoUri();
                            case PeopleContract.Persons.DISPLAY_NAME -> p.displayName();
                            case PeopleContract.Persons.CAPABILITY -> p.capability();
                            case PeopleContract.Persons.IS_KNOWN -> p.isKnown() ? 1 : 0;
                            case PeopleContract.QUERY_ARG_SELECTION_VALUE -> p.selectionValue();
                            case PeopleContract.QUERY_ARG_SELECTION_TYPE -> p.selectionType();
                            case PeopleContract.Directory.DIRECTORY_AUTHORITY ->
                                    p.directoryAuthority();
                            case PeopleContract.Directory.PACKAGE_NAME -> p.packageName();
                            default -> null;
                        };
            }
            cursor.addRow(row);
        }
        return cursor;
    }

    /**
     * Converts a List of Group objects into a MatrixCursor based on the requested projection.
     *
     * @param groups The list of groups to convert.
     * @param projection The requested projection. If null, standard GROUP_PROJECTION is used.
     * @return A MatrixCursor containing the group data.
     */
    @NonNull
    public static MatrixCursor convertGroupsToCursor(
            @Nullable List<Group> groups, @Nullable String[] projection) {
        String[] actualProjection = projection != null ? projection : GROUP_PROJECTION;
        MatrixCursor cursor = new MatrixCursor(actualProjection);
        if (groups == null) return cursor;
        for (Group g : groups) {
            Object[] row = new Object[actualProjection.length];
            for (int i = 0; i < actualProjection.length; i++) {
                String col = actualProjection[i];
                row[i] =
                        switch (col) {
                            case PeopleContract.Groups.LOOKUP_KEY -> g.lookupKey();
                            case PeopleContract.Groups.DISPLAY_NAME -> g.displayName();
                            case PeopleContract.QUERY_ARG_SELECTION_VALUE -> g.selectionValue();
                            case PeopleContract.QUERY_ARG_SELECTION_TYPE -> g.selectionType();
                            case PeopleContract.Directory.DIRECTORY_AUTHORITY ->
                                    g.directoryAuthority();
                            case PeopleContract.Directory.PACKAGE_NAME -> g.packageName();
                            default -> null;
                        };
            }
            cursor.addRow(row);
        }
        return cursor;
    }
}
