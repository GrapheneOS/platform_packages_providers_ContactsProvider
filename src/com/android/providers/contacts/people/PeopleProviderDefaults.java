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
package com.android.providers.contacts.people;

import android.provider.DeviceConfig;

import java.util.concurrent.TimeUnit;

/** Default configuration values for PeopleProvider. */
public final class PeopleProviderDefaults {
    private PeopleProviderDefaults() {}

    // =========================================================================
    // Threading & Execution
    // =========================================================================

    /** Core and max pool size for the query thread pool executor. */
    public static final int QUERY_EXECUTOR_POOL_SIZE = 4;

    /** Keep-alive time in seconds for idle threads in the query thread pool executor. */
    public static final long QUERY_EXECUTOR_KEEP_ALIVE_SECONDS = 60L;

    // =========================================================================
    // Data Batching & Caching Limits
    // =========================================================================

    /** Time-to-live for cached people data. */
    public static final long CACHE_TTL_MS = TimeUnit.DAYS.toMillis(30);

    /** Maximum capacity for the notification URI LRU cache. */
    public static final int MAX_NOTIFICATION_URIS = 500;

    /** Chunk size for reading contacts and call logs from databases. */
    public static final int DATABASE_READ_CHUNK_SIZE = 200;

    /** Maximum number of values allowed in a single Binder transaction chunk. */
    public static final int MAX_BINDER_TRANSACTION_CHUNK_SIZE = 500;

    // =========================================================================
    // Maintenance Policy & Rate Limiting
    // =========================================================================

    /** Cooldown period before allowing another package refresh. */
    public static final long REFRESH_COOLDOWN_MS = TimeUnit.MINUTES.toMillis(15);

    /** Debounce delay for targeted sync requests. */
    public static final long TARGETED_SYNC_DEBOUNCE_DELAY_MS = 500L;

    // =========================================================================
    // DeviceConfig Overridable Properties
    // =========================================================================

    /** Default fallback debounce delay for directory discovery on package changes. */
    public static final long DISCOVER_DIRECTORIES_DEBOUNCE_DELAY_MS = 30000L;

    /** Default fallback debounce delay for database change notifications. */
    public static final long CONTENT_CHANGES_DEBOUNCE_DELAY_MS = 1000L;

    /** Key for DeviceConfig property controlling directory discovery debounce. */
    public static final String KEY_DISCOVER_DIRECTORIES_DEBOUNCE_DELAY_MS =
            "discover_directories_debounce_delay_ms";

    /** Key for DeviceConfig property controlling content changes debounce. */
    public static final String KEY_CONTENT_CHANGES_DEBOUNCE_DELAY_MS =
            "content_changes_debounce_delay_ms";

    /** Returns the debounce delay for directory discovery on package changes. */
    public static long getDiscoverDirectoriesDebounceDelayMs() {
        return DeviceConfig.getLong(
                DeviceConfig.NAMESPACE_CONTACTS_PROVIDER,
                KEY_DISCOVER_DIRECTORIES_DEBOUNCE_DELAY_MS,
                DISCOVER_DIRECTORIES_DEBOUNCE_DELAY_MS);
    }

    /** Returns the debounce delay for database change notifications. */
    public static long getContentChangesDebounceMs() {
        return DeviceConfig.getLong(
                DeviceConfig.NAMESPACE_CONTACTS_PROVIDER,
                KEY_CONTENT_CHANGES_DEBOUNCE_DELAY_MS,
                CONTENT_CHANGES_DEBOUNCE_DELAY_MS);
    }
}
