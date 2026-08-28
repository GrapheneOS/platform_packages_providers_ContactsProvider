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

import static com.google.common.truth.Truth.assertThat;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.provider.PeopleContract;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleModelsTest {

    private static final String PKG = "com.example.app";
    private static final String AUTHORITY = "com.example.app.people";

    @Test
    public void cursorToPersons_validCursor_returnsPersonsList() {
        MatrixCursor cursor = new MatrixCursor(PeopleModels.PERSON_PROJECTION);
        cursor.addRow(new Object[]{"lookup1", "photo1", "Name 1", 1, 1, "value1", "type1"});
        cursor.addRow(new Object[]{"lookup2", null, "Name 2", 0, 0, "value2", "type2"});

        List<PeopleModels.Person> persons = PeopleModels.cursorToPersons(cursor, PKG, AUTHORITY);

        assertThat(persons).hasSize(2);
        assertThat(persons.get(0)).isEqualTo(new PeopleModels.Person(
                "lookup1", "photo1", "Name 1", 1, true, "value1", "type1", PKG, AUTHORITY));
        assertThat(persons.get(1)).isEqualTo(new PeopleModels.Person(
                "lookup2", null, "Name 2", 0, false, "value2", "type2", PKG, AUTHORITY));
    }

    @Test
    public void cursorToPersons_contentPhotoUri_sanitizedToNull() {
        MatrixCursor cursor = new MatrixCursor(PeopleModels.PERSON_PROJECTION);
        cursor.addRow(
                new Object[]{
                    "lookup1",
                    "content://com.android.contacts/contacts/1/photo",
                    "Name 1",
                    1,
                    1,
                    "value1",
                    "type1"
                });

        List<PeopleModels.Person> persons = PeopleModels.cursorToPersons(cursor, PKG, AUTHORITY);

        assertThat(persons).hasSize(1);
        assertThat(persons.get(0).photoUri()).isNull();
    }

    @Test
    public void cursorToPersons_httpsPhotoUri_preserved() {
        MatrixCursor cursor = new MatrixCursor(PeopleModels.PERSON_PROJECTION);
        cursor.addRow(
                new Object[]{
                    "lookup1",
                    "https://example.com/photos/1.jpg",
                    "Name 1",
                    1,
                    1,
                    "value1",
                    "type1"
                });

        List<PeopleModels.Person> persons = PeopleModels.cursorToPersons(cursor, PKG, AUTHORITY);

        assertThat(persons).hasSize(1);
        assertThat(persons.get(0).photoUri()).isEqualTo("https://example.com/photos/1.jpg");
    }

    @Test
    public void cursorToPersons_optionalColumnsOmitted_returnsPersonsWithDefaults() {
        String[] projection = {
                PeopleContract.Persons.LOOKUP_KEY,
                PeopleContract.QUERY_ARG_SELECTION_VALUE,
                PeopleContract.QUERY_ARG_SELECTION_TYPE
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(new Object[]{"lookup1", "value1", "type1"});

        List<PeopleModels.Person> persons = PeopleModels.cursorToPersons(cursor, PKG, AUTHORITY);

        assertThat(persons).hasSize(1);
        assertThat(persons.get(0)).isEqualTo(new PeopleModels.Person(
                "lookup1", null, null, 0, false, "value1", "type1", PKG, AUTHORITY));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cursorToPersons_missingRequiredColumns_throwsException() {
        // Missing selection value and type
        String[] projection = {
                PeopleContract.Persons.LOOKUP_KEY,
                PeopleContract.Persons.DISPLAY_NAME
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(new Object[]{"lookup1", "Name 1"});

        PeopleModels.cursorToPersons(cursor, PKG, AUTHORITY);
    }

    @Test
    public void cursorToPersons_nullLookupKey_skipsRow() {
        MatrixCursor cursor = new MatrixCursor(PeopleModels.PERSON_PROJECTION);
        cursor.addRow(new Object[]{null, "photo1", "Name 1", 1, 1, "value1", "type1"});

        List<PeopleModels.Person> persons = PeopleModels.cursorToPersons(cursor, PKG, AUTHORITY);
        assertThat(persons).isEmpty();
    }

    @Test(expected = IllegalArgumentException.class)
    public void cursorToPersons_missingLookupKeyColumn_throwsException() {
        String[] projection = { PeopleContract.Persons.DISPLAY_NAME };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(new Object[]{"Name 1"});

        PeopleModels.cursorToPersons(cursor, PKG, AUTHORITY);
    }

    @Test
    public void cursorToPersons_preservesCursorPosition() {
        MatrixCursor cursor = new MatrixCursor(PeopleModels.PERSON_PROJECTION);
        cursor.addRow(new Object[]{"lookup1", "photo1", "Name 1", 1, 1, "value1", "type1"});
        cursor.addRow(new Object[]{"lookup2", null, "Name 2", 0, 0, "value2", "type2"});

        cursor.moveToPosition(1); // Point to second row
        int initialPosition = cursor.getPosition();

        PeopleModels.cursorToPersons(cursor, PKG, AUTHORITY);

        assertThat(cursor.getPosition()).isEqualTo(initialPosition);
    }

    @Test
    public void cursorToGroups_validCursor_returnsGroupsList() {
        MatrixCursor cursor = new MatrixCursor(PeopleModels.GROUP_PROJECTION);
        cursor.addRow(new Object[]{"lookup1", "Group 1", "value1", "type1"});

        List<PeopleModels.Group> groups = PeopleModels.cursorToGroups(cursor, PKG, AUTHORITY);

        assertThat(groups).hasSize(1);
        assertThat(groups.get(0)).isEqualTo(new PeopleModels.Group(
                "lookup1", "Group 1", "value1", "type1", PKG, AUTHORITY));
    }

    @Test
    public void cursorToGroups_optionalColumnsOmitted_returnsGroupsWithDefaults() {
        String[] projection = {
                PeopleContract.Groups.LOOKUP_KEY,
                PeopleContract.QUERY_ARG_SELECTION_VALUE,
                PeopleContract.QUERY_ARG_SELECTION_TYPE
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(new Object[]{"lookup1", "value1", "type1"});

        List<PeopleModels.Group> groups = PeopleModels.cursorToGroups(cursor, PKG, AUTHORITY);

        assertThat(groups).hasSize(1);
        assertThat(groups.get(0)).isEqualTo(new PeopleModels.Group(
                "lookup1", null, "value1", "type1", PKG, AUTHORITY));
    }

    @Test(expected = IllegalArgumentException.class)
    public void cursorToGroups_missingRequiredColumns_throwsException() {
        // Missing selection value and type
        String[] projection = {
                PeopleContract.Groups.LOOKUP_KEY,
                PeopleContract.Groups.DISPLAY_NAME
        };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(new Object[]{"lookup1", "Group 1"});

        PeopleModels.cursorToGroups(cursor, PKG, AUTHORITY);
    }

    @Test
    public void cursorToGroups_nullLookupKey_skipsRow() {
        MatrixCursor cursor = new MatrixCursor(PeopleModels.GROUP_PROJECTION);
        cursor.addRow(new Object[]{null, "Group 1", "value1", "type1"});

        List<PeopleModels.Group> groups = PeopleModels.cursorToGroups(cursor, PKG, AUTHORITY);
        assertThat(groups).isEmpty();
    }

    @Test(expected = IllegalArgumentException.class)
    public void cursorToGroups_missingLookupKeyColumn_throwsException() {
        String[] projection = { PeopleContract.Groups.DISPLAY_NAME };
        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.addRow(new Object[]{"Group 1"});

        PeopleModels.cursorToGroups(cursor, PKG, AUTHORITY);
    }

    @Test
    public void cursorToGroups_preservesCursorPosition() {
        MatrixCursor cursor = new MatrixCursor(PeopleModels.GROUP_PROJECTION);
        cursor.addRow(new Object[]{"lookup1", "Group 1", "value1", "type1"});
        cursor.addRow(new Object[]{"lookup2", "Group 2", "value2", "type2"});

        cursor.moveToPosition(1); // Point to second row
        int initialPosition = cursor.getPosition();

        PeopleModels.cursorToGroups(cursor, PKG, AUTHORITY);

        assertThat(cursor.getPosition()).isEqualTo(initialPosition);
    }

    @Test
    public void convertPersonsToCursor_validList_returnsMatrixCursor() {
        List<PeopleModels.Person> persons = List.of(
                new PeopleModels.Person(
                        "lookup1", "photo1", "Name 1", 1, true, "value1", "type1", PKG, AUTHORITY)
        );

        MatrixCursor cursor = PeopleModels.convertPersonsToCursor(persons, null);

        assertThat(cursor.getCount()).isEqualTo(1);
        assertThat(cursor.getColumnNames())
                .asList()
                .containsExactlyElementsIn(PeopleModels.CLIENT_PERSON_PROJECTION)
                .inOrder();
        assertThat(cursor.moveToFirst()).isTrue();

        int lookupKeyIdx = cursor.getColumnIndex(PeopleContract.Persons.LOOKUP_KEY);
        int photoUriIdx = cursor.getColumnIndex(PeopleContract.Persons.PHOTO_URI);
        int displayNameIdx = cursor.getColumnIndex(PeopleContract.Persons.DISPLAY_NAME);
        int capabilityIdx = cursor.getColumnIndex(PeopleContract.Persons.CAPABILITY);
        int isKnownIdx = cursor.getColumnIndex(PeopleContract.Persons.IS_KNOWN);
        int valueIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE);
        int typeIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE);
        int authIdx = cursor.getColumnIndex(PeopleContract.Directory.DIRECTORY_AUTHORITY);
        int pkgIdx = cursor.getColumnIndex(PeopleContract.Directory.PACKAGE_NAME);

        assertThat(cursor.getString(lookupKeyIdx)).isEqualTo("lookup1");
        assertThat(cursor.getString(photoUriIdx)).isEqualTo("photo1");
        assertThat(cursor.getString(displayNameIdx)).isEqualTo("Name 1");
        assertThat(cursor.getInt(capabilityIdx)).isEqualTo(1);
        assertThat(cursor.getInt(isKnownIdx)).isEqualTo(1);
        assertThat(cursor.getString(valueIdx)).isEqualTo("value1");
        assertThat(cursor.getString(typeIdx)).isEqualTo("type1");
        assertThat(cursor.getString(authIdx)).isEqualTo(AUTHORITY);
        assertThat(cursor.getString(pkgIdx)).isEqualTo(PKG);
    }

    @Test
    public void convertPersonsToCursor_customProjection_returnsRequestedColumns() {
        List<PeopleModels.Person> persons = List.of(
                new PeopleModels.Person(
                        "lookup1", "photo1", "Name 1", 1, true, "value1", "type1", PKG, AUTHORITY)
        );
        String[] projection = {
                PeopleContract.Persons.DISPLAY_NAME,
                PeopleContract.Directory.PACKAGE_NAME
        };

        MatrixCursor cursor = PeopleModels.convertPersonsToCursor(persons, projection);

        assertThat(cursor.getColumnNames())
                .asList()
                .containsExactly((Object[]) projection)
                .inOrder();
        assertThat(cursor.moveToFirst()).isTrue();
        assertThat(cursor.getString(0)).isEqualTo("Name 1");
        assertThat(cursor.getString(1)).isEqualTo(PKG);
    }

    @Test
    public void convertPersonsToCursor_nullList_returnsEmptyCursor() {
        MatrixCursor cursor = PeopleModels.convertPersonsToCursor(null, null);
        assertThat(cursor.getCount()).isEqualTo(0);
        assertThat(cursor.getColumnNames())
                .asList()
                .containsExactlyElementsIn(PeopleModels.CLIENT_PERSON_PROJECTION)
                .inOrder();
    }

    @Test
    public void convertGroupsToCursor_validList_returnsMatrixCursor() {
        List<PeopleModels.Group> groups = List.of(
                new PeopleModels.Group(
                        "lookup1", "Group 1", "value1", "type1", PKG, AUTHORITY)
        );

        MatrixCursor cursor = PeopleModels.convertGroupsToCursor(groups, null);

        assertThat(cursor.getCount()).isEqualTo(1);
        assertThat(cursor.getColumnNames())
                .asList()
                .containsExactlyElementsIn(PeopleModels.CLIENT_GROUP_PROJECTION)
                .inOrder();
        assertThat(cursor.moveToFirst()).isTrue();

        int lookupKeyIdx = cursor.getColumnIndex(PeopleContract.Groups.LOOKUP_KEY);
        int displayNameIdx = cursor.getColumnIndex(PeopleContract.Groups.DISPLAY_NAME);
        int valueIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE);
        int typeIdx = cursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE);
        int authIdx = cursor.getColumnIndex(PeopleContract.Directory.DIRECTORY_AUTHORITY);
        int pkgIdx = cursor.getColumnIndex(PeopleContract.Directory.PACKAGE_NAME);

        assertThat(cursor.getString(lookupKeyIdx)).isEqualTo("lookup1");
        assertThat(cursor.getString(displayNameIdx)).isEqualTo("Group 1");
        assertThat(cursor.getString(valueIdx)).isEqualTo("value1");
        assertThat(cursor.getString(typeIdx)).isEqualTo("type1");
        assertThat(cursor.getString(authIdx)).isEqualTo(AUTHORITY);
        assertThat(cursor.getString(pkgIdx)).isEqualTo(PKG);
    }

    @Test
    public void convertGroupsToCursor_customProjection_returnsRequestedColumns() {
        List<PeopleModels.Group> groups = List.of(
                new PeopleModels.Group(
                        "lookup1", "Group 1", "value1", "type1", PKG, AUTHORITY)
        );
        String[] projection = {
                PeopleContract.Groups.DISPLAY_NAME,
                PeopleContract.Directory.DIRECTORY_AUTHORITY
        };

        MatrixCursor cursor = PeopleModels.convertGroupsToCursor(groups, projection);

        assertThat(cursor.getColumnNames())
                .asList()
                .containsExactly((Object[]) projection)
                .inOrder();
        assertThat(cursor.moveToFirst()).isTrue();
        assertThat(cursor.getString(0)).isEqualTo("Group 1");
        assertThat(cursor.getString(1)).isEqualTo(AUTHORITY);
    }

    @Test
    public void convertGroupsToCursor_nullList_returnsEmptyCursor() {
        MatrixCursor cursor = PeopleModels.convertGroupsToCursor(null, null);
        assertThat(cursor.getCount()).isEqualTo(0);
        assertThat(cursor.getColumnNames())
                .asList()
                .containsExactlyElementsIn(PeopleModels.CLIENT_GROUP_PROJECTION)
                .inOrder();
    }
}
