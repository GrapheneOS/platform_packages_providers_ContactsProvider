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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.android.providers.contacts.util.NeededForTesting;

/** Helper utility class for batched operations within the people cache layer. */
@NeededForTesting
class PeopleCacheBatchHelper {

    /** Partitions query parameters into chunks to fit SQLite parameter limits. */
    @NonNull
    public static List<List<QueryParam>> chunkParams(@NonNull List<QueryParam> params, int limit) {
        // 1. Group values by type to avoid duplicate queries per type
        Map<String, List<String>> grouped = new HashMap<>();
        for (QueryParam param : params) {
            grouped.computeIfAbsent(param.type(), k -> new ArrayList<>()).addAll(param.values());
        }

        List<List<QueryParam>> chunks = new ArrayList<>();
        List<QueryParam> currentChunk = new ArrayList<>();
        int currentSize = 0;

        // 2. Chunk the grouped values while packing across types to fill chunks up to the limit
        for (Map.Entry<String, List<String>> entry : grouped.entrySet()) {
            String type = entry.getKey();
            List<String> values = entry.getValue();

            int start = 0;
            while (start < values.size()) {
                int end = Math.min(start + (limit - currentSize), values.size());
                currentChunk.add(new QueryParam(type, values.subList(start, end)));
                currentSize += (end - start);

                if (currentSize == limit) {
                    chunks.add(currentChunk);
                    currentChunk = new ArrayList<>();
                    currentSize = 0;
                }
                start = end;
            }
        }
        if (!currentChunk.isEmpty()) {
            chunks.add(currentChunk);
        }
        return chunks;
    }
}
