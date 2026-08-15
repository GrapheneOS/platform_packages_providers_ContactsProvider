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
package com.android.providers.contacts.people.core;

import static com.google.common.truth.Truth.assertThat;

import android.provider.PeopleContract;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class MergedDirectoryQueriesTest {

    private static final String PKG_1 = "pkg1";
    private static final String PKG_2 = "pkg2";
    private static final PeopleProviderUriType URI_PERSON = PeopleProviderUriType.PERSON;
    private static final PeopleProviderUriType URI_GROUP = PeopleProviderUriType.GROUP;

    private static final String TYPE_LOOKUP =
            PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY;
    private static final String TYPE_PHONE = PeopleContract.Persons.Query.SELECTION_TYPE_PHONE;

    private DirectoryQuery createQuery(
            String pkg, PeopleProviderUriType uriType, String type, String... values) {
        return DirectoryQuery.of(pkg, uriType, List.of(QueryParam.of(type, values)));
    }

    @Test
    public void isEmpty_returnsCorrectSizeAndState() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        assertThat(targets.isEmpty()).isTrue();
        assertThat(targets.size()).isEqualTo(0);

        targets.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"));
        assertThat(targets.isEmpty()).isFalse();
        assertThat(targets.size()).isEqualTo(1);
    }

    @Test
    public void add_containsAddedQuery() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        DirectoryQuery query1 = createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1", "val2");

        targets.add(query1);

        assertThat(targets.contains(query1)).isTrue();
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"))).isTrue();
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val2"))).isTrue();
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val3"))).isFalse();

        // Different type
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_PHONE, "val1"))).isFalse();
        // Different package
        assertThat(targets.contains(createQuery(PKG_2, URI_PERSON, TYPE_LOOKUP, "val1"))).isFalse();
        // Different uriType
        assertThat(targets.contains(createQuery(PKG_1, URI_GROUP, TYPE_LOOKUP, "val1"))).isFalse();
    }

    @Test
    public void add_deduplicatesQueryValues() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        targets.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"));
        targets.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1", "val2"));

        assertThat(targets.size()).isEqualTo(1); // Still 1 target (PKG_1, URI_PERSON)

        DirectoryQuery expected = createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1", "val2");
        assertThat(targets.contains(expected)).isTrue();
    }

    @Test
    public void addAll_withCollection_addsAllQueries() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        DirectoryQuery query1 = createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1");
        DirectoryQuery query2 = createQuery(PKG_2, URI_PERSON, TYPE_LOOKUP, "val2");

        targets.addAll(List.of(query1, query2));

        assertThat(targets.size()).isEqualTo(2);
        assertThat(targets.contains(query1)).isTrue();
        assertThat(targets.contains(query2)).isTrue();
    }

    @Test
    public void addAll_withMergedDirectoryQueries_mergesQueries() {
        MergedDirectoryQueries targets1 = new MergedDirectoryQueries();
        targets1.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"));

        MergedDirectoryQueries targets2 = new MergedDirectoryQueries();
        targets2.add(createQuery(PKG_2, URI_PERSON, TYPE_LOOKUP, "val2"));

        targets1.addAll(targets2);

        assertThat(targets1.size()).isEqualTo(2);
        assertThat(targets1.contains(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"))).isTrue();
        assertThat(targets1.contains(createQuery(PKG_2, URI_PERSON, TYPE_LOOKUP, "val2"))).isTrue();
    }

    @Test
    public void remove_removesQuery() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        targets.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1", "val2"));

        targets.remove(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"));

        assertThat(targets.size()).isEqualTo(1);
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"))).isFalse();
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val2"))).isTrue();

        targets.remove(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val2"));
        assertThat(targets.isEmpty()).isTrue();
    }

    @Test
    public void removeAll_withCollection_removesQueries() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        DirectoryQuery query1 = createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1");
        DirectoryQuery query2 = createQuery(PKG_2, URI_PERSON, TYPE_LOOKUP, "val2");
        targets.addAll(List.of(query1, query2));

        targets.removeAll(List.of(query1));

        assertThat(targets.size()).isEqualTo(1);
        assertThat(targets.contains(query1)).isFalse();
        assertThat(targets.contains(query2)).isTrue();
    }

    @Test
    public void removeAll_withMergedDirectoryQueries_removesQueries() {
        MergedDirectoryQueries targets1 = new MergedDirectoryQueries();
        targets1.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"));
        targets1.add(createQuery(PKG_2, URI_PERSON, TYPE_LOOKUP, "val2"));

        MergedDirectoryQueries targets2 = new MergedDirectoryQueries();
        targets2.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"));

        targets1.removeAll(targets2);

        assertThat(targets1.size()).isEqualTo(1);
        assertThat(targets1.contains(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1")))
                .isFalse();
        assertThat(targets1.contains(createQuery(PKG_2, URI_PERSON, TYPE_LOOKUP, "val2")))
                .isTrue();
    }

    @Test
    public void add_withParams_addsQueryWithValues() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        targets.add(PKG_1, URI_PERSON, TYPE_LOOKUP, List.of("val1", "val2"));

        DirectoryQuery expected = createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1", "val2");
        assertThat(targets.contains(expected)).isTrue();
    }

    @Test
    public void getChunkedQueries_noChunkingNeeded() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        targets.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1", "val2"));

        List<DirectoryQuery> chunked = targets.getChunkedQueries(5);

        assertThat(chunked).hasSize(1);
        DirectoryQuery q = chunked.get(0);
        assertThat(q.getPackageName()).isEqualTo(PKG_1);
        assertThat(q.uriType()).isEqualTo(URI_PERSON);

        List<QueryParam> params = q.queryParams();
        assertThat(params).hasSize(1);
        assertThat(params.get(0).type()).isEqualTo(TYPE_LOOKUP);
        assertThat(params.get(0).values()).containsExactly("val1", "val2");
    }

    @Test
    public void getChunkedQueries_chunkingApplied() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        targets.add(createQuery(
                PKG_1, URI_PERSON, TYPE_LOOKUP, "val1", "val2", "val3", "val4", "val5"));

        List<DirectoryQuery> chunked = targets.getChunkedQueries(2);

        // 5 values, chunk size 2 -> should be 3 chunks (2, 2, 1)
        assertThat(chunked).hasSize(3);

        int totalValues = 0;
        for (DirectoryQuery q : chunked) {
            assertThat(q.getPackageName()).isEqualTo(PKG_1);
            assertThat(q.uriType()).isEqualTo(URI_PERSON);
            List<QueryParam> params = q.queryParams();
            assertThat(params).hasSize(1);
            assertThat(params.get(0).type()).isEqualTo(TYPE_LOOKUP);
            assertThat(params.get(0).values().size()).isAtMost(2);
            totalValues += params.get(0).values().size();
        }
        assertThat(totalValues).isEqualTo(5);
    }

    @Test
    public void add_multipleParamsSameKey_mergesValues() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        targets.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"));
        targets.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val2"));

        assertThat(targets.size()).isEqualTo(1);
        DirectoryQuery expected = createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1", "val2");
        assertThat(targets.contains(expected)).isTrue();
    }

    @Test
    public void add_multipleParamsDifferentKeys_storesSeparately() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();
        targets.add(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"));
        targets.add(createQuery(PKG_1, URI_PERSON, TYPE_PHONE, "val2"));
        targets.add(createQuery(PKG_2, URI_PERSON, TYPE_LOOKUP, "val3"));

        // 2 DirectoryTargets: (PKG_1, URI_PERSON) and (PKG_2, URI_PERSON)
        assertThat(targets.size()).isEqualTo(2);
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"))).isTrue();
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_PHONE, "val2"))).isTrue();
        assertThat(targets.contains(createQuery(PKG_2, URI_PERSON, TYPE_LOOKUP, "val3"))).isTrue();
    }

    @Test
    public void add_queryWithMultipleParams_mergesAll() {
        MergedDirectoryQueries targets = new MergedDirectoryQueries();

        QueryParam param1 = QueryParam.of(TYPE_LOOKUP, "val1");
        QueryParam param2 = QueryParam.of(TYPE_PHONE, "val2");
        DirectoryQuery query = DirectoryQuery.of(PKG_1, URI_PERSON, List.of(param1, param2));

        targets.add(query);

        assertThat(targets.size()).isEqualTo(1);
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"))).isTrue();
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_PHONE, "val2"))).isTrue();
    }

    @Test
    public void from_directoryQueryCollection_createsPopulatedTargets() {
        DirectoryQuery query1 = createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1");
        DirectoryQuery query2 = createQuery(PKG_2, URI_PERSON, TYPE_PHONE, "val2");

        MergedDirectoryQueries targets = MergedDirectoryQueries.from(List.of(query1, query2));

        assertThat(targets.size()).isEqualTo(2);
        assertThat(targets.contains(createQuery(PKG_1, URI_PERSON, TYPE_LOOKUP, "val1"))).isTrue();
        assertThat(targets.contains(createQuery(PKG_2, URI_PERSON, TYPE_PHONE, "val2"))).isTrue();
    }
}

