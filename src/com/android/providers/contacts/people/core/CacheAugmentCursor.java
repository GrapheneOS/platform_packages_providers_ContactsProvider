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
import android.database.CursorWrapper;
import android.provider.PeopleContract;

/**
 * A {@link CursorWrapper} that augments a backing cursor with dynamic selection metadata.
 *
 * <p>This class is used to satisfy the PeopleProvider contract for People queries when serving
 * results from the cache. The client expects every returned row to contain the {@link
 * PeopleContract#QUERY_ARG_SELECTION_TYPE} and {@link PeopleContract#QUERY_ARG_SELECTION_VALUE}
 * columns, indicating which specific query triggered that result (e.g., a lookup by phone number or
 * email). This wrapper dynamically injects them into the cursor stream based on the parameters
 * provided at creation time.
 *
 * <h3>Behavior:</h3>
 *
 * <ul>
 *   <li><b>Augmented Columns</b>: Requests for {@link PeopleContract#QUERY_ARG_SELECTION_TYPE} or
 *       {@link PeopleContract#QUERY_ARG_SELECTION_VALUE} are intercepted, and the wrapper returns
 *       the fixed {@code selectionType} or {@code selectionValue} provided in the constructor.
 *   <li><b>Mapped Columns</b>: Requests for columns present in the backing cursor are delegated
 *       directly to it.
 *   <li><b>Missing Columns</b>: Requests for columns specified in the projection but missing from
 *       both the backing cursor and the augmented set are answered with {@code null} or default
 *       values, preventing crashes and maintaining projection integrity.
 * </ul>
 *
 * <p>The cursor maintains its own column mapping based on the provided projection array, ensuring
 * that rows match the expected order regardless of the underlying cursor's structure.
 */
class CacheAugmentCursor extends CursorWrapper {
    private final String mSelectionType;
    private final String mSelectionValue;
    private final String[] mProjection;
    private final int[] mColumnMapping;
    private final int mBaseColumnCount;

    public CacheAugmentCursor(
            @NonNull Cursor cursor,
            @NonNull String selectionType,
            @NonNull String selectionValue,
            @NonNull String[] projection) {
        super(cursor);
        mSelectionType = selectionType;
        mSelectionValue = selectionValue;
        mProjection = projection;

        mBaseColumnCount = cursor.getColumnCount();
        mColumnMapping = new int[projection.length];
        for (int i = 0; i < projection.length; i++) {
            String column = projection[i];
            mColumnMapping[i] =
                    switch (column) {
                        case PeopleContract.QUERY_ARG_SELECTION_TYPE -> mBaseColumnCount;
                        case PeopleContract.QUERY_ARG_SELECTION_VALUE -> mBaseColumnCount + 1;
                        default -> {
                            int idx = cursor.getColumnIndex(column);
                            yield (idx != -1) ? idx : mBaseColumnCount + 2;
                        }
                    };
        }
    }

    @Override
    public int getColumnIndex(@NonNull String columnName) {
        for (int i = 0; i < mProjection.length; i++) {
            if (mProjection[i].equals(columnName)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public String getColumnName(int columnIndex) {
        return mProjection[columnIndex];
    }

    @Override
    public String[] getColumnNames() {
        return mProjection;
    }

    @Override
    public int getColumnCount() {
        return mProjection.length;
    }

    @Override
    public String getString(int columnIndex) {
        int mapping = mColumnMapping[columnIndex];
        if (mapping < mBaseColumnCount) {
            return super.getString(mapping);
        }
        if (mapping == mBaseColumnCount) {
            return mSelectionType;
        }
        if (mapping == mBaseColumnCount + 1) {
            return mSelectionValue;
        }
        return null;
    }

    @Override
    public int getType(int columnIndex) {
        int mapping = mColumnMapping[columnIndex];
        if (mapping < mBaseColumnCount) {
            return super.getType(mapping);
        }
        if (mapping == mBaseColumnCount || mapping == mBaseColumnCount + 1) {
            return Cursor.FIELD_TYPE_STRING;
        }
        return Cursor.FIELD_TYPE_NULL;
    }

    @Override
    public long getLong(int columnIndex) {
        int mapping = mColumnMapping[columnIndex];
        if (mapping < mBaseColumnCount) {
            return super.getLong(mapping);
        }
        return 0;
    }

    @Override
    public double getDouble(int columnIndex) {
        int mapping = mColumnMapping[columnIndex];
        if (mapping < mBaseColumnCount) {
            return super.getDouble(mapping);
        }
        return 0.0;
    }

    @Override
    public byte[] getBlob(int columnIndex) {
        int mapping = mColumnMapping[columnIndex];
        if (mapping < mBaseColumnCount) {
            return super.getBlob(mapping);
        }
        return null;
    }

    @Override
    public boolean isNull(int columnIndex) {
        int mapping = mColumnMapping[columnIndex];
        if (mapping < mBaseColumnCount) {
            return super.isNull(mapping);
        }
        if (mapping == mBaseColumnCount || mapping == mBaseColumnCount + 1) {
            return false;
        }
        return true;
    }
}
