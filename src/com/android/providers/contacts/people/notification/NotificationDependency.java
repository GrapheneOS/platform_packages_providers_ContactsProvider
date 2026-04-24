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

import android.net.Uri;
import android.os.Bundle;
import android.provider.PeopleContract;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Represents a notification dependency on a specific People Directory URI and a set of query
 * arguments.
 *
 * <p>In the context of the People Provider, if a query A to the People Provider is an aggregation
 * of People Directories' queries A1, A2, A3, then when A1, A2, or A3 are notified of changes, the
 * query A should be notified of changes. We call A1, A2, A3 the notification dependencies of A.
 * This class is used to represent the URI and arguments made with queries A1, A2, A3, used as a
 * hash map key, such that the original query A can be found and notified in O(1) time.
 *
 * <p>The implementation normalizes query arguments to ensure that identical queries result in the
 * same hash and equality results, regardless of the original order of the values.
 */
class NotificationDependency {
    final Uri uri;
    final BundleKey bundleKey;

    /** Constructs a new {@link NotificationDependency} from a data URI and a query bundle. */
    NotificationDependency(Uri uri, Bundle bundle) {
        this.uri = uri;
        this.bundleKey = new BundleKey(bundle);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof NotificationDependency)) return false;
        NotificationDependency that = (NotificationDependency) o;
        return Objects.equals(uri, that.uri) && Objects.equals(bundleKey, that.bundleKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(uri, bundleKey);
    }

    @Override
    public String toString() {
        return "NotificationDependency(uri=" + uri + ", bundleKey=" + bundleKey + ")";
    }

    /**
     * Normalizes the selection arguments within a single query bundle.
     *
     * <p>Extracts the selection type and values, storing the values in a set to enable consistent
     * equality comparisons and hashing, regardless of the original order of the values.
     */
    static class QueryKey {
        final String selectionType;
        final Set<String> selectionValues;

        QueryKey(String selectionType, Set<String> selectionValues) {
            this.selectionType = selectionType;
            this.selectionValues = selectionValues;
        }

        static QueryKey fromBundle(Bundle bundle) {
            String type = bundle.getString(PeopleContract.QUERY_ARG_SELECTION_TYPE);
            String[] valuesArr = bundle.getStringArray(PeopleContract.QUERY_ARG_SELECTION_VALUE);
            Set<String> values = new HashSet<>();
            if (valuesArr != null) {
                values.addAll(Arrays.asList(valuesArr));
            }
            return new QueryKey(type, values);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof QueryKey)) return false;
            QueryKey queryKey = (QueryKey) o;
            return Objects.equals(selectionType, queryKey.selectionType)
                    && Objects.equals(selectionValues, queryKey.selectionValues);
        }

        @Override
        public int hashCode() {
            return Objects.hash(selectionType, selectionValues);
        }

        @Override
        public String toString() {
            return "QueryKey(selectionType="
                    + selectionType
                    + ", selectionValues="
                    + selectionValues
                    + ")";
        }
    }

    /**
     * Normalizes a {@link Bundle} containing an array of query bundles.
     *
     * <p>Extracts all query bundles, converts them into {@link QueryKey} instances, and stores them
     * in a set to ensure that bundles with the same queries in different orders are considered
     * equal.
     */
    static class BundleKey {
        private final Set<QueryKey> normalizedQueries;
        private final boolean isBundleNull;

        BundleKey(Bundle bundle) {
            isBundleNull = (bundle == null);
            if (bundle != null) {
                ArrayList<Bundle> queries =
                        bundle.getParcelableArrayList(
                                PeopleContract.QUERY_ARG_QUERIES, Bundle.class);
                Set<QueryKey> keys = new HashSet<>();
                if (queries != null) {
                    for (Bundle b : queries) {
                        if (b != null) {
                            keys.add(QueryKey.fromBundle(b));
                        }
                    }
                }
                normalizedQueries = keys;
            } else {
                normalizedQueries = null;
            }
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof BundleKey)) return false;
            BundleKey bundleKey = (BundleKey) o;
            return isBundleNull == bundleKey.isBundleNull
                    && Objects.equals(normalizedQueries, bundleKey.normalizedQueries);
        }

        @Override
        public int hashCode() {
            return Objects.hash(isBundleNull, normalizedQueries);
        }

        @Override
        public String toString() {
            return "BundleKey(isBundleNull="
                    + isBundleNull
                    + ", queries="
                    + normalizedQueries
                    + ")";
        }
    }
}
