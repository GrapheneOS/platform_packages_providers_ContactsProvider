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

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** A mock ContentProvider for testing People Directory queries. */
public class FakePeopleDirectory extends ContentProvider {
    public sealed interface Behavior permits Normal, ThrowException, Sleep, ReturnNull {}

    public record Normal() implements Behavior {}

    public record ThrowException(RuntimeException exception) implements Behavior {}

    public record Sleep(long sleepMs) implements Behavior {}

    public record ReturnNull() implements Behavior {}

    public volatile int queryCount = 0;
    public MatrixCursor resultCursor;
    public Uri lastUri;
    public String[] lastProjection;
    public Bundle lastQueryArgs;
    public Behavior behavior = new Normal();

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(
            Uri uri, String[] projection, Bundle queryArgs, CancellationSignal cancellationSignal) {
        queryCount++;
        lastUri = uri;
        lastProjection = projection;
        lastQueryArgs = queryArgs;

        return switch (behavior) {
            case Sleep sleep -> {
                CountDownLatch latch = new CountDownLatch(1);
                try {
                    latch.await(sleep.sleepMs(), TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                yield resultCursor;
            }
            case ThrowException throwEx -> {
                if (throwEx.exception() != null) throw throwEx.exception();
                throw new RuntimeException("Simulated failure");
            }
            case ReturnNull returnNull -> null;
            case Normal normal -> resultCursor;
        };
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Cursor query(
            Uri uri,
            String[] projection,
            String selection,
            String[] selectionArgs,
            String sortOrder) {
        throw new UnsupportedOperationException(
                "Only Bundle-based query with queryArgs is supported.");
    }

    /** Resets the state of the mock provider. */
    public void reset() {
        queryCount = 0;
        resultCursor = null;
        lastUri = null;
        lastProjection = null;
        lastQueryArgs = null;
        behavior = new Normal();
    }
}
