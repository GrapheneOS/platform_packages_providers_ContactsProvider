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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.provider.PeopleContract;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class PeopleCacheBatchHelperTest {

    @Test
    public void testChunkParams_emptyList() {
        List<List<QueryParam>> result = PeopleCacheBatchHelper.chunkParams(Collections.emptyList(), 500);
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testChunkParams_fitsInSingleChunk() {
        QueryParam p1 = new QueryParam("type1", Arrays.asList("v1", "v2"));
        QueryParam p2 = new QueryParam("type2", Arrays.asList("v3"));

        List<List<QueryParam>> chunks = PeopleCacheBatchHelper.chunkParams(Arrays.asList(p1, p2), 5);
        assertEquals(1, chunks.size());
        assertEquals(2, chunks.get(0).size());
    }

    @Test
    public void testChunkParams_splitsAcrossChunks() {
        QueryParam p1 = new QueryParam("type1", Arrays.asList("v1", "v2", "v3"));
        QueryParam p2 = new QueryParam("type2", Arrays.asList("v4", "v5"));

        List<List<QueryParam>> chunks = PeopleCacheBatchHelper.chunkParams(Arrays.asList(p1, p2), 2);
        // With grouped packing and limit 2:
        // Chunk 1: type1[v1, v2]
        // Chunk 2: type1[v3], type2[v4]
        // Chunk 3: type2[v5]
        // Total chunks should be 3
        assertEquals(3, chunks.size());
    }

    @Test
    public void testChunkParams_mergesDuplicateTypes() {
        List<QueryParam> params = new ArrayList<>();
        params.add(new QueryParam(PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, Arrays.asList("123")));
        params.add(new QueryParam(PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL, Arrays.asList("a@b.com")));
        params.add(new QueryParam(PeopleContract.Persons.Query.SELECTION_TYPE_PHONE, Arrays.asList("456")));

        List<List<QueryParam>> chunks = PeopleCacheBatchHelper.chunkParams(params, 10);

        assertEquals(1, chunks.size());
        List<QueryParam> chunk = chunks.get(0);

        assertEquals(2, chunk.size());

        boolean foundPhone = false;
        boolean foundEmail = false;

        for (QueryParam p : chunk) {
            if (PeopleContract.Persons.Query.SELECTION_TYPE_PHONE.equals(p.type())) {
                foundPhone = true;
                assertEquals(2, p.values().size());
                assertTrue(p.values().contains("123"));
                assertTrue(p.values().contains("456"));
            } else if (PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL.equals(p.type())) {
                foundEmail = true;
                assertEquals(1, p.values().size());
                assertTrue(p.values().contains("a@b.com"));
            }
        }
        assertTrue(foundPhone);
        assertTrue(foundEmail);
    }
}
