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

package com.android.providers.contacts.util;

import static org.junit.Assert.assertEquals;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class LogUtilsTest {

    @Test
    public void testOperationContextScope_nestedScopes_restoresCorrectly() {
        // 1. Base state should always default to INDIVIDUAL
        assertEquals(LogUtils.OperationContext.INDIVIDUAL, LogUtils.getOperationContext());

        // 2. Open an outer BATCH scope
        try (var unusedBatch = LogUtils.withOperationContext(LogUtils.OperationContext.BATCH)) {
            assertEquals(LogUtils.OperationContext.BATCH, LogUtils.getOperationContext());

            // 3. Open an inner BULK scope (simulating a nested operation)
            try (var unusedBulk = LogUtils.withOperationContext(LogUtils.OperationContext.BULK)) {
                assertEquals(LogUtils.OperationContext.BULK, LogUtils.getOperationContext());
            } // The inner scope closes here

            // 4. Verify it cleanly restored to the BATCH state, not the INDIVIDUAL state!
            assertEquals(LogUtils.OperationContext.BATCH, LogUtils.getOperationContext());
        } // The outer scope closes here

        // 5. Verify it cleanly restored back to the default INDIVIDUAL state
        assertEquals(LogUtils.OperationContext.INDIVIDUAL, LogUtils.getOperationContext());
    }
}
