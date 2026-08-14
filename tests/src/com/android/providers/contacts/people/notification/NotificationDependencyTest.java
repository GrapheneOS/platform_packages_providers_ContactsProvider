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
import static org.junit.Assert.assertNotEquals;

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
}
