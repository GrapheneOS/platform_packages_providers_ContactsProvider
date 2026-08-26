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
package com.android.providers.contacts.people.notification;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.net.Uri;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.contacts.people.core.QueryParam;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class NotificationDependencyTest {

    @Test
    public void testEqualsAndHashCode() {
        Uri uri1 = Uri.parse("content://com.test/data");
        List<QueryParam> params1 = List.of(new QueryParam("type1", List.of("val1")));
        NotificationDependency dep1 = NotificationDependency.of(uri1, params1);

        Uri uri2 = Uri.parse("content://com.test/data");
        List<QueryParam> params2 = List.of(new QueryParam("type1", List.of("val1")));
        NotificationDependency dep2 = NotificationDependency.of(uri2, params2);

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    @Test
    public void testEqualsAndHashCode_differentUri() {
        Uri uri1 = Uri.parse("content://com.test/data1");
        List<QueryParam> params1 = List.of(new QueryParam("type1", List.of("val1")));
        NotificationDependency dep1 = NotificationDependency.of(uri1, params1);

        Uri uri2 = Uri.parse("content://com.test/data2");
        List<QueryParam> params2 = List.of(new QueryParam("type1", List.of("val1")));
        NotificationDependency dep2 = NotificationDependency.of(uri2, params2);

        assertNotEquals(dep1, dep2);
    }

    @Test
    public void testEqualsAndHashCode_differentParams() {
        Uri uri = Uri.parse("content://com.test/data");
        List<QueryParam> params1 = List.of(new QueryParam("type1", List.of("val1")));
        NotificationDependency dep1 = NotificationDependency.of(uri, params1);

        List<QueryParam> params2 = List.of(new QueryParam("type2", List.of("val2")));
        NotificationDependency dep2 = NotificationDependency.of(uri, params2);

        assertNotEquals(dep1, dep2);
    }

    @Test
    public void testEqualsAndHashCode_emptyParams() {
        Uri uri = Uri.parse("content://com.test/data");
        NotificationDependency dep1 = NotificationDependency.of(uri, List.of());
        NotificationDependency dep2 = NotificationDependency.of(uri, List.of());

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    @Test
    public void testEqualsAndHashCode_sameQueryDifferentValueOrder() {
        Uri uri = Uri.parse("content://com.test/data");
        List<QueryParam> params1 = List.of(new QueryParam("type1", List.of("val1", "val2")));
        NotificationDependency dep1 = NotificationDependency.of(uri, params1);

        List<QueryParam> params2 = List.of(new QueryParam("type1", List.of("val2", "val1")));
        NotificationDependency dep2 = NotificationDependency.of(uri, params2);

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    @Test
    public void testEqualsAndHashCode_sameParamsDifferentQueryOrder() {
        Uri uri = Uri.parse("content://com.test/data");

        QueryParam q1 = new QueryParam("type1", List.of("val1"));
        QueryParam q2 = new QueryParam("type2", List.of("val2"));

        NotificationDependency dep1 = NotificationDependency.of(uri, List.of(q1, q2));
        NotificationDependency dep2 = NotificationDependency.of(uri, List.of(q2, q1));

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    @Test
    public void testMatches_sameUriAndExactParams_returnsTrue() {
        Uri uri = Uri.parse("content://com.test/data");
        List<QueryParam> params = List.of(new QueryParam("phone", List.of("+12345")));
        NotificationDependency dep = NotificationDependency.of(uri, params);

        assertTrue(dep.matches(uri, params));
    }

    @Test
    public void testMatches_differentUri_returnsFalse() {
        Uri uri1 = Uri.parse("content://com.test/data1");
        Uri uri2 = Uri.parse("content://com.test/data2");
        List<QueryParam> params = List.of(new QueryParam("phone", List.of("+12345")));
        NotificationDependency dep = NotificationDependency.of(uri1, params);

        assertFalse(dep.matches(uri2, params));
    }

    @Test
    public void testMatches_chunkedSubsetParam_returnsTrue() {
        Uri uri = Uri.parse("content://com.test/data");
        NotificationDependency dep =
                NotificationDependency.of(
                        uri, List.of(new QueryParam("phone", List.of("+12345", "+67890"))));

        // Changed params only has a subset of the registered values
        assertTrue(dep.matches(uri, List.of(new QueryParam("phone", List.of("+12345")))));
    }

    @Test
    public void testMatches_compoundParams_overlappingChunkReturnsTrue() {
        Uri uri = Uri.parse("content://com.test/data");
        NotificationDependency dep =
                NotificationDependency.of(
                        uri,
                        List.of(
                                new QueryParam("phone", List.of("+12345")),
                                new QueryParam("email", List.of("alice@example.com"))));

        // Phone chunk matches
        assertTrue(dep.matches(uri, List.of(new QueryParam("phone", List.of("+12345")))));
        // Email chunk matches
        assertTrue(
                dep.matches(
                        uri, List.of(new QueryParam("email", List.of("alice@example.com")))));
    }

    @Test
    public void testMatches_disjointParams_returnsFalse() {
        Uri uri = Uri.parse("content://com.test/data");
        NotificationDependency dep =
                NotificationDependency.of(
                        uri, List.of(new QueryParam("phone", List.of("+12345"))));

        assertFalse(dep.matches(uri, List.of(new QueryParam("phone", List.of("+99999")))));
        assertFalse(dep.matches(uri, List.of(new QueryParam("email", List.of("+12345")))));
    }

    @Test
    public void testMatches_emptyRegisteredParams_matchesAnyChangeOnUri() {
        Uri uri = Uri.parse("content://com.test/data");
        NotificationDependency dep = NotificationDependency.of(uri, List.of());

        assertTrue(dep.matches(uri, List.of(new QueryParam("phone", List.of("+12345")))));
        assertTrue(dep.matches(uri, List.of()));
    }

    @Test
    public void testMatches_emptyChangedParams_matchesAnyRegisteredParamsOnUri() {
        Uri uri = Uri.parse("content://com.test/data");
        NotificationDependency dep =
                NotificationDependency.of(
                        uri, List.of(new QueryParam("phone", List.of("+12345"))));

        assertTrue(dep.matches(uri, List.of()));
    }
}
