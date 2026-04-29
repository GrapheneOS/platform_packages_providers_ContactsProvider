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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.provider.PeopleContract;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class CacheAugmentCursorTest {

    @Test
    public void testAugmentation() {
        String[] baseProjection = {"name", "phone"};
        MatrixCursor baseCursor = new MatrixCursor(baseProjection);
        baseCursor.addRow(new Object[] {"Alice", "12345"});

        String[] fullProjection = {
            "name",
            "phone",
            PeopleContract.QUERY_ARG_SELECTION_TYPE,
            PeopleContract.QUERY_ARG_SELECTION_VALUE
        };

        CacheAugmentCursor augmentedCursor =
                new CacheAugmentCursor(baseCursor, "phone_type", "12345", fullProjection);

        assertEquals(1, augmentedCursor.getCount());
        assertTrue(augmentedCursor.moveToFirst());

        // Check base columns
        assertEquals("Alice", augmentedCursor.getString(augmentedCursor.getColumnIndex("name")));
        assertEquals("12345", augmentedCursor.getString(augmentedCursor.getColumnIndex("phone")));

        // Check augmented columns
        assertEquals(
                "phone_type",
                augmentedCursor.getString(
                        augmentedCursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE)));
        assertEquals(
                "12345",
                augmentedCursor.getString(
                        augmentedCursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE)));
    }

    @Test
    public void testMissingColumnsInBase() {
        String[] baseProjection = {"name"};
        MatrixCursor baseCursor = new MatrixCursor(baseProjection);
        baseCursor.addRow(new Object[] {"Alice"});

        String[] fullProjection = {
            "name",
            "phone", // Not in base cursor
            PeopleContract.QUERY_ARG_SELECTION_TYPE
        };

        CacheAugmentCursor augmentedCursor =
                new CacheAugmentCursor(baseCursor, "phone_type", "12345", fullProjection);

        assertTrue(augmentedCursor.moveToFirst());

        // Base column exists
        assertEquals("Alice", augmentedCursor.getString(augmentedCursor.getColumnIndex("name")));

        // Missing column returns null
        int phoneIdx = augmentedCursor.getColumnIndex("phone");
        assertTrue(phoneIdx >= 0);
        assertNull(augmentedCursor.getString(phoneIdx));
        assertTrue(augmentedCursor.isNull(phoneIdx));

        // Augmented column exists
        assertEquals(
                "phone_type",
                augmentedCursor.getString(
                        augmentedCursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE)));
    }

    @Test
    public void testProjectionOrdering() {
        String[] baseProjection = {"phone", "name"};
        MatrixCursor baseCursor = new MatrixCursor(baseProjection);
        baseCursor.addRow(new Object[] {"12345", "Alice"});

        String[] fullProjection = {
            PeopleContract.QUERY_ARG_SELECTION_TYPE,
            "name",
            PeopleContract.QUERY_ARG_SELECTION_VALUE,
            "phone"
        };

        CacheAugmentCursor augmentedCursor =
                new CacheAugmentCursor(baseCursor, "type_val", "value_val", fullProjection);

        assertTrue(augmentedCursor.moveToFirst());

        // Check indices match projection order
        assertEquals(0, augmentedCursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE));
        assertEquals(1, augmentedCursor.getColumnIndex("name"));
        assertEquals(2, augmentedCursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE));
        assertEquals(3, augmentedCursor.getColumnIndex("phone"));

        // Check values
        assertEquals("type_val", augmentedCursor.getString(0));
        assertEquals("Alice", augmentedCursor.getString(1));
        assertEquals("value_val", augmentedCursor.getString(2));
        assertEquals("12345", augmentedCursor.getString(3));
    }

    @Test
    public void testGetType() {
        String[] baseProjection = {"name", "age"};
        MatrixCursor baseCursor = new MatrixCursor(baseProjection);
        baseCursor.addRow(new Object[] {"Alice", 30});

        String[] fullProjection = {"name", "age", PeopleContract.QUERY_ARG_SELECTION_TYPE};

        CacheAugmentCursor augmentedCursor =
                new CacheAugmentCursor(baseCursor, "type_val", "value_val", fullProjection);

        assertTrue(augmentedCursor.moveToFirst());

        assertEquals(
                Cursor.FIELD_TYPE_STRING,
                augmentedCursor.getType(augmentedCursor.getColumnIndex("name")));
        assertEquals(
                Cursor.FIELD_TYPE_INTEGER,
                augmentedCursor.getType(augmentedCursor.getColumnIndex("age")));
        assertEquals(
                Cursor.FIELD_TYPE_STRING,
                augmentedCursor.getType(
                        augmentedCursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE)));
    }

    @Test
    public void testEmptyBaseCursor() {
        String[] baseProjection = {"name", "phone"};
        MatrixCursor baseCursor = new MatrixCursor(baseProjection);

        String[] fullProjection = {
            "name",
            "phone",
            PeopleContract.QUERY_ARG_SELECTION_TYPE,
            PeopleContract.QUERY_ARG_SELECTION_VALUE
        };

        CacheAugmentCursor augmentedCursor =
                new CacheAugmentCursor(baseCursor, "phone_type", "12345", fullProjection);

        assertEquals(0, augmentedCursor.getCount());
        assertFalse(augmentedCursor.moveToFirst());

        assertEquals(0, augmentedCursor.getColumnIndex("name"));
        assertEquals(1, augmentedCursor.getColumnIndex("phone"));
        assertEquals(2, augmentedCursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_TYPE));
        assertEquals(3, augmentedCursor.getColumnIndex(PeopleContract.QUERY_ARG_SELECTION_VALUE));
    }
}
