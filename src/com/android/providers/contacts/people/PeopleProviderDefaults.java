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

    /** Maximum number of values allowed in a single Binder transaction chunk. */
    public static final int MAX_BINDER_TRANSACTION_CHUNK_SIZE = 500;

    /** Cooldown period before allowing another package refresh. */
    public static final long REFRESH_COOLDOWN_MS = TimeUnit.MINUTES.toMillis(15);

    /** Time-to-live for cached people data. */
    public static final long CACHE_TTL_MS = TimeUnit.DAYS.toMillis(30);

    /** Chunk size for reading contacts and call logs. */
    public static final int CHUNK_SIZE = 200;

    /** Debounce delay for targeted sync requests. */
    public static final long TARGETED_SYNC_DEBOUNCE_DELAY_MS = 500L;

    /** Debounce delay for directory discovery on package changes. */
    public static final long DISCOVER_DIRECTORIES_DEBOUNCE_DELAY_MS = 30000L;

    /**
     * Key for DeviceConfig property controlling debounce delay for database change notifications.
     */
    public static final String KEY_CONTENT_CHANGES_DEBOUNCE_DELAY_MS =
            "content_changes_debounce_delay_ms";

    /** Returns the debounce delay for database change notifications. */
    public static long getContentChangesDebounceMs() {
        return DeviceConfig.getLong(
                DeviceConfig.NAMESPACE_CONTACTS_PROVIDER,
                KEY_CONTENT_CHANGES_DEBOUNCE_DELAY_MS,
                1000L);
    }
}
