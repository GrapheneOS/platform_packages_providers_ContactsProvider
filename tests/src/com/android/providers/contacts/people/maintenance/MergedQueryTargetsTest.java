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
 * limitations under the License.
 */
package com.android.providers.contacts.people.maintenance;

import android.net.Uri;
import android.os.Bundle;
import android.provider.PeopleContract;
import com.android.providers.contacts.people.core.QueryArgsUtil;
import com.android.providers.contacts.people.core.QueryParam;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.google.common.truth.Truth.assertThat;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class MergedQueryTargetsTest {

    private static final PeopleDirectoryInfo DIR_1 = new PeopleDirectoryInfo(1L, "auth1", "pkg1");
    private static final PeopleDirectoryInfo DIR_2 = new PeopleDirectoryInfo(2L, "auth2", "pkg2");

    private static final Uri URI_1 = Uri.parse("content://auth1/persons");
    private static final Uri URI_2 = Uri.parse("content://auth2/persons");

    private static final String TYPE_LOOKUP =
            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY;
    private static final String TYPE_PHONE = PeopleContract.Persons.Query.SELECTION_TYPE_PHONE;

    private QueryTarget createTarget(
            PeopleDirectoryInfo dir, Uri uri, String type, String... values) {
        QueryParam param = new QueryParam(type, Arrays.asList(values));
        return new QueryTarget(dir, uri, List.of(param));
    }

    @Test
    public void isEmpty_returnsCorrectSizeAndState() {
        MergedQueryTargets targets = new MergedQueryTargets();
        assertThat(targets.isEmpty()).isTrue();
        assertThat(targets.size()).isEqualTo(0);

        targets.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"));
        assertThat(targets.isEmpty()).isFalse();
        assertThat(targets.size()).isEqualTo(1);
    }

    @Test
    public void add_containsAddedTarget() {
        MergedQueryTargets targets = new MergedQueryTargets();
        QueryTarget target1 = createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1", "val2");

        targets.add(target1);

        assertThat(targets.contains(target1)).isTrue();
        assertThat(targets.contains(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"))).isTrue();
        assertThat(targets.contains(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val2"))).isTrue();
        assertThat(targets.contains(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val3"))).isFalse();

        // Different type
        assertThat(targets.contains(createTarget(DIR_1, URI_1, TYPE_PHONE, "val1"))).isFalse();
        // Different Dir (and URI)
        assertThat(targets.contains(createTarget(DIR_2, URI_2, TYPE_LOOKUP, "val1"))).isFalse();
    }

    @Test
    public void add_deduplicatesTargetValues() {
        MergedQueryTargets targets = new MergedQueryTargets();
        targets.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"));
        targets.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1", "val2"));

        assertThat(targets.size()).isEqualTo(1); // Still 1 key (DIR_1, URI_1, TYPE_LOOKUP)

        // Should contain both
        QueryTarget expected = createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1", "val2");
        assertThat(targets.contains(expected)).isTrue();
    }

    @Test
    public void addAll_withCollection_addsAllTargets() {
        MergedQueryTargets targets = new MergedQueryTargets();
        QueryTarget target1 = createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1");
        QueryTarget target2 = createTarget(DIR_2, URI_2, TYPE_LOOKUP, "val2");

        targets.addAll(List.of(target1, target2));

        assertThat(targets.size()).isEqualTo(2);
        assertThat(targets.contains(target1)).isTrue();
        assertThat(targets.contains(target2)).isTrue();
    }

    @Test
    public void addAll_withMergedQueryTargets_mergesTargets() {
        MergedQueryTargets targets1 = new MergedQueryTargets();
        targets1.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"));

        MergedQueryTargets targets2 = new MergedQueryTargets();
        targets2.add(createTarget(DIR_2, URI_2, TYPE_LOOKUP, "val2"));

        targets1.addAll(targets2);

        assertThat(targets1.size()).isEqualTo(2);
        assertThat(targets1.contains(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"))).isTrue();
        assertThat(targets1.contains(createTarget(DIR_2, URI_2, TYPE_LOOKUP, "val2"))).isTrue();
    }

    @Test
    public void remove_removesTarget() {
        MergedQueryTargets targets = new MergedQueryTargets();
        targets.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1", "val2"));

        targets.remove(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"));

        assertThat(targets.size()).isEqualTo(1);
        assertThat(targets.contains(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"))).isFalse();
        assertThat(targets.contains(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val2"))).isTrue();

        // Remove last value should remove the key
        targets.remove(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val2"));
        assertThat(targets.isEmpty()).isTrue();
    }

    @Test
    public void removeAll_withCollection_removesTargets() {
        MergedQueryTargets targets = new MergedQueryTargets();
        QueryTarget target1 = createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1");
        QueryTarget target2 = createTarget(DIR_2, URI_2, TYPE_LOOKUP, "val2");
        targets.addAll(List.of(target1, target2));

        targets.removeAll(List.of(target1));

        assertThat(targets.size()).isEqualTo(1);
        assertThat(targets.contains(target1)).isFalse();
        assertThat(targets.contains(target2)).isTrue();
    }

    @Test
    public void removeAll_withMergedQueryTargets_removesTargets() {
        MergedQueryTargets targets1 = new MergedQueryTargets();
        targets1.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"));
        targets1.add(createTarget(DIR_2, URI_2, TYPE_LOOKUP, "val2"));

        MergedQueryTargets targets2 = new MergedQueryTargets();
        targets2.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"));

        targets1.removeAll(targets2);

        assertThat(targets1.size()).isEqualTo(1);
        assertThat(targets1.contains(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"))).isFalse();
        assertThat(targets1.contains(createTarget(DIR_2, URI_2, TYPE_LOOKUP, "val2"))).isTrue();
    }

    @Test
    public void addQueryValues_addsTargetWithValues() {
        MergedQueryTargets targets = new MergedQueryTargets();
        targets.addQueryValues(DIR_1, URI_1, TYPE_LOOKUP, List.of("val1", "val2"));

        QueryTarget expected = createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1", "val2");
        assertThat(targets.contains(expected)).isTrue();
    }

    @Test
    public void getChunkedTargets_noChunkingNeeded() {
        MergedQueryTargets targets = new MergedQueryTargets();
        targets.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1", "val2"));

        List<QueryTarget> chunked = new ArrayList<>();
        targets.getChunkedTargets(5).forEach(chunked::add);

        assertThat(chunked).hasSize(1);
        QueryTarget t = chunked.get(0);
        assertThat(t.directory()).isEqualTo(DIR_1);
        assertThat(t.uri()).isEqualTo(URI_1);

        List<QueryParam> params = QueryArgsUtil.unpackQueries(t.queryArgs());
        assertThat(params).hasSize(1);
        assertThat(params.get(0).type()).isEqualTo(TYPE_LOOKUP);
        assertThat(params.get(0).values()).containsExactly("val1", "val2");
    }

    @Test
    public void getChunkedTargets_chunkingApplied() {
        MergedQueryTargets targets = new MergedQueryTargets();
        targets.add(createTarget(
                DIR_1, URI_1, TYPE_LOOKUP, "val1", "val2", "val3", "val4", "val5"));

        List<QueryTarget> chunked = new ArrayList<>();
        targets.getChunkedTargets(2).forEach(chunked::add);

        // 5 values, chunk size 2 -> should be 3 chunks (2, 2, 1)
        assertThat(chunked).hasSize(3);

        int totalValues = 0;
        for (QueryTarget t : chunked) {
            assertThat(t.directory()).isEqualTo(DIR_1);
            assertThat(t.uri()).isEqualTo(URI_1);
            List<QueryParam> params = QueryArgsUtil.unpackQueries(t.queryArgs());
            assertThat(params).hasSize(1);
            assertThat(params.get(0).type()).isEqualTo(TYPE_LOOKUP);
            assertThat(params.get(0).values().size()).isAtMost(2);
            totalValues += params.get(0).values().size();
        }
        assertThat(totalValues).isEqualTo(5);
    }
    @Test
    public void add_multipleParamsSameKey_mergesValues() {
        MergedQueryTargets targets = new MergedQueryTargets();
        targets.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"));
        targets.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val2"));

        assertThat(targets.size()).isEqualTo(1);
        QueryTarget expected = createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1", "val2");
        assertThat(targets.contains(expected)).isTrue();
    }

    @Test
    public void add_multipleParamsDifferentKeys_storesSeparately() {
        MergedQueryTargets targets = new MergedQueryTargets();
        targets.add(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"));
        targets.add(createTarget(DIR_1, URI_1, TYPE_PHONE, "val2"));
        targets.add(createTarget(DIR_2, URI_2, TYPE_LOOKUP, "val3"));

        assertThat(targets.size()).isEqualTo(3);
        assertThat(targets.contains(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"))).isTrue();
        assertThat(targets.contains(createTarget(DIR_1, URI_1, TYPE_PHONE, "val2"))).isTrue();
        assertThat(targets.contains(createTarget(DIR_2, URI_2, TYPE_LOOKUP, "val3"))).isTrue();
    }

    @Test
    public void add_targetWithMultipleParams_mergesAll() {
        MergedQueryTargets targets = new MergedQueryTargets();

        QueryParam param1 = new QueryParam(TYPE_LOOKUP, List.of("val1"));
        QueryParam param2 = new QueryParam(TYPE_PHONE, List.of("val2"));
        QueryTarget target = new QueryTarget(DIR_1, URI_1, List.of(param1, param2));

        targets.add(target);

        assertThat(targets.size()).isEqualTo(2);
        assertThat(targets.contains(createTarget(DIR_1, URI_1, TYPE_LOOKUP, "val1"))).isTrue();
        assertThat(targets.contains(createTarget(DIR_1, URI_1, TYPE_PHONE, "val2"))).isTrue();
    }
}
