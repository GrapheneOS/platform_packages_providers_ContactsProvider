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
import android.os.Bundle;
import android.provider.PeopleContract;

import androidx.test.filters.SmallTest;
import androidx.test.runner.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;

@SmallTest
@RunWith(AndroidJUnit4.class)
public class NotificationDependencyTest {

    @Test
    public void testEqualsAndHashCode() {
        Uri uri1 = Uri.parse("content://com.test/data");
        Bundle bundle1 = createTestBundle("type1", new String[] {"val1"});
        NotificationDependency dep1 = new NotificationDependency(uri1, bundle1);

        Uri uri2 = Uri.parse("content://com.test/data");
        Bundle bundle2 = createTestBundle("type1", new String[] {"val1"});
        NotificationDependency dep2 = new NotificationDependency(uri2, bundle2);

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    @Test
    public void testEqualsAndHashCode_differentUri() {
        Uri uri1 = Uri.parse("content://com.test/data1");
        Bundle bundle1 = createTestBundle("type1", new String[] {"val1"});
        NotificationDependency dep1 = new NotificationDependency(uri1, bundle1);

        Uri uri2 = Uri.parse("content://com.test/data2");
        Bundle bundle2 = createTestBundle("type1", new String[] {"val1"});
        NotificationDependency dep2 = new NotificationDependency(uri2, bundle2);

        assertNotEquals(dep1, dep2);
    }

    @Test
    public void testEqualsAndHashCode_differentBundle() {
        Uri uri = Uri.parse("content://com.test/data");
        Bundle bundle1 = createTestBundle("type1", new String[] {"val1"});
        NotificationDependency dep1 = new NotificationDependency(uri, bundle1);

        Bundle bundle2 = createTestBundle("type2", new String[] {"val2"});
        NotificationDependency dep2 = new NotificationDependency(uri, bundle2);

        assertNotEquals(dep1, dep2);
    }

    @Test
    public void testEqualsAndHashCode_nullBundle() {
        Uri uri = Uri.parse("content://com.test/data");
        NotificationDependency dep1 = new NotificationDependency(uri, null);
        NotificationDependency dep2 = new NotificationDependency(uri, null);

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    @Test
    public void testEqualsAndHashCode_sameQueryDifferentValueOrder() {
        Uri uri = Uri.parse("content://com.test/data");
        Bundle bundle1 = createTestBundle("type1", new String[] {"val1", "val2"});
        NotificationDependency dep1 = new NotificationDependency(uri, bundle1);

        Bundle bundle2 = createTestBundle("type1", new String[] {"val2", "val1"});
        NotificationDependency dep2 = new NotificationDependency(uri, bundle2);

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    @Test
    public void testEqualsAndHashCode_sameBundleDifferentQueryOrder() {
        Uri uri = Uri.parse("content://com.test/data");

        Bundle query1 = new Bundle();
        query1.putString(PeopleContract.QUERY_ARG_SELECTION_TYPE, "type1");
        query1.putStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE, new String[] {"val1"});

        Bundle query2 = new Bundle();
        query2.putString(PeopleContract.QUERY_ARG_SELECTION_TYPE, "type2");
        query2.putStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE, new String[] {"val2"});

        ArrayList<Bundle> queries1 = new ArrayList<>();
        queries1.add(query1);
        queries1.add(query2);

        Bundle bundle1 = new Bundle();
        bundle1.putParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, queries1);

        ArrayList<Bundle> queries2 = new ArrayList<>();
        queries2.add(query2);
        queries2.add(query1);

        Bundle bundle2 = new Bundle();
        bundle2.putParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, queries2);

        NotificationDependency dep1 = new NotificationDependency(uri, bundle1);
        NotificationDependency dep2 = new NotificationDependency(uri, bundle2);

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    @Test
    public void testEqualsAndHashCode_nullSelectionValues() {
        Uri uri = Uri.parse("content://com.test/data");
        Bundle bundle1 = createTestBundle("type1", null);
        NotificationDependency dep1 = new NotificationDependency(uri, bundle1);

        Bundle bundle2 = createTestBundle("type1", null);
        NotificationDependency dep2 = new NotificationDependency(uri, bundle2);

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    @Test
    public void testEqualsAndHashCode_emptyQueriesVsNoQueries() {
        Uri uri = Uri.parse("content://com.test/data");

        Bundle bundle1 = new Bundle();
        bundle1.putParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, new ArrayList<>());
        NotificationDependency dep1 = new NotificationDependency(uri, bundle1);

        Bundle bundle2 = new Bundle();
        // No queries key
        NotificationDependency dep2 = new NotificationDependency(uri, bundle2);

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    @Test
    public void testEqualsAndHashCode_nullSelectionValueInArray() {
        Uri uri = Uri.parse("content://com.test/data");
        Bundle bundle1 = createTestBundle("type1", new String[] {"val1", null});
        NotificationDependency dep1 = new NotificationDependency(uri, bundle1);

        Bundle bundle2 = createTestBundle("type1", new String[] {null, "val1"});
        NotificationDependency dep2 = new NotificationDependency(uri, bundle2);

        assertEquals(dep1, dep2);
        assertEquals(dep1.hashCode(), dep2.hashCode());
    }

    private Bundle createTestBundle(String type, String[] values) {
        Bundle query = new Bundle();
        query.putString(PeopleContract.QUERY_ARG_SELECTION_TYPE, type);
        query.putStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE, values);

        ArrayList<Bundle> queries = new ArrayList<>();
        queries.add(query);

        Bundle bundle = new Bundle();
        bundle.putParcelableArrayList(PeopleContract.QUERY_ARG_QUERIES, queries);
        return bundle;
    }
}
