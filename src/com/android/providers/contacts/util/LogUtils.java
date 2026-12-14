/*
 * Copyright (C) 2020 The Android Open Source Project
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

import static com.android.providers.contacts.flags.Flags.logCallMethod;

import android.os.SystemClock;
import android.provider.ContactsContract;
import android.text.TextUtils;

import com.android.providers.contacts.ContactsProvider2;

import com.google.common.annotations.VisibleForTesting;

public class LogUtils {

    public interface ResultType {
        int SUCCESS =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__RESULT_TYPE__SUCCESS;
        int FAIL = ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__RESULT_TYPE__FAIL;
        int ILLEGAL_ARGUMENT =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__RESULT_TYPE__ILLEGAL_ARGUMENT;
        int UNSUPPORTED_OPERATION =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__RESULT_TYPE__UNSUPPORTED_OPERATION;
        int INVALID_ACCOUNT =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__RESULT_TYPE__INCORRECT_ACCOUNT;
    }

    public interface ApiType {
        int QUERY = ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__API_TYPE__QUERY;
        int INSERT = ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__API_TYPE__INSERT;
        int UPDATE = ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__API_TYPE__UPDATE;
        int DELETE = ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__API_TYPE__DELETE;
        int CALL = ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__API_TYPE__CALL;
        int GAL_CALL =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__API_TYPE__GAL_CALL;
    }

    public interface TaskType {
        int DANGLING_CONTACTS_CLEANUP_TASK =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__TASK_TYPE__DANGLING_CONTACTS_CLEANUP_TASK;
    }

    public interface MethodCall {
        int UNKNOWN_METHOD =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__METHOD_CALLED__UNKNOWN_METHOD;
        int ADD_SIM_ACCOUNTS =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__METHOD_CALLED__ADD_SIM_ACCOUNTS;
        int REMOVE_SIM_ACCOUNTS =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__METHOD_CALLED__REMOVE_SIM_ACCOUNTS;
        int GET_SIM_ACCOUNTS =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__METHOD_CALLED__GET_SIM_ACCOUNTS;
        int SET_DEFAULT_ACCOUNT_FOR_NEW_CONTACTS =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__METHOD_CALLED__SET_DEFAULT_ACCOUNT_FOR_NEW_CONTACTS;
        int GET_DEFAULT_ACCOUNT_FOR_NEW_CONTACTS =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__METHOD_CALLED__GET_DEFAULT_ACCOUNT_FOR_NEW_CONTACTS;
        int MOVE_LOCAL_CONTACTS_TO_DEFAULT_ACCOUNT =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__METHOD_CALLED__MOVE_LOCAL_CONTACTS_TO_DEFAULT_ACCOUNT;
        int MOVE_SIM_CONTACTS_TO_DEFAULT_ACCOUNT =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__METHOD_CALLED__MOVE_SIM_CONTACTS_TO_DEFAULT_ACCOUNT;
        int GET_ELIGIBLE_CLOUD_ACCOUNTS =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__METHOD_CALLED__GET_ELIGIBLE_CLOUD_ACCOUNTS;
    }

    public interface CallerType {
        int CALLER_IS_SYNC_ADAPTER =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__CALLER_TYPE__CALLER_IS_SYNC_ADAPTER;
        int CALLER_IS_NOT_SYNC_ADAPTER =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__CALLER_TYPE__CALLER_IS_NOT_SYNC_ADAPTER;
    }

    public interface AccountDataOrigin {
        int UNSPECIFIED =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__ACCOUNT_DATA_ORIGIN__ACCOUNT_DATA_ORIGIN_UNSPECIFIED;
        int LOCAL =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__ACCOUNT_DATA_ORIGIN__ACCOUNT_DATA_ORIGIN_LOCAL;
        int CLOUD =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__ACCOUNT_DATA_ORIGIN__ACCOUNT_DATA_ORIGIN_CLOUD;
        int SIM_ADN =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__ACCOUNT_DATA_ORIGIN__ACCOUNT_DATA_ORIGIN_SIM_ADN;
        int SIM_FDN =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__ACCOUNT_DATA_ORIGIN__ACCOUNT_DATA_ORIGIN_SIM_FDN;
        int SIM_SDN =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__ACCOUNT_DATA_ORIGIN__ACCOUNT_DATA_ORIGIN_SIM_SDN;
    }

    public interface CallerAccountTypeOwnership {
        int UNSPECIFIED =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__CALLER_ACCOUNT_TYPE_OWNERSHIP__CALLER_ACCOUNT_TYPE_OWNERSHIP_UNSPECIFIED;
        int OWNED =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__CALLER_ACCOUNT_TYPE_OWNERSHIP__CALLER_ACCOUNT_TYPE_OWNERSHIP_OWNED;
        int NOT_OWNED =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__CALLER_ACCOUNT_TYPE_OWNERSHIP__CALLER_ACCOUNT_TYPE_OWNERSHIP_NOT_OWNED;
    }

    public interface AccountSyncMode {
        int UNSPECIFIED =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__ACCOUNT_SYNC_MODE__ACCOUNT_SYNC_MODE_UNSPECIFIED;
        int DOWN_ONLY =
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__ACCOUNT_SYNC_MODE__ACCOUNT_SYNC_MODE_DOWN_ONLY;
        int BIDIRECTIONAL =
                ContactsProviderStatsLog
                        .CONTACTS_PROVIDER_STATUS_REPORTED__ACCOUNT_SYNC_MODE__ACCOUNT_SYNC_MODE_BIDIRECTIONAL;
    }

    public interface OperationContext {
        int UNSPECIFIED =
                ContactsProviderStatsLog
                        .CONTACTS_PROVIDER_STATUS_REPORTED__OPERATION_CONTEXT__OPERATION_CONTEXT_UNSPECIFIED;
        int INDIVIDUAL =
                ContactsProviderStatsLog
                        .CONTACTS_PROVIDER_STATUS_REPORTED__OPERATION_CONTEXT__OPERATION_CONTEXT_INDIVIDUAL;
        int BATCH =
                ContactsProviderStatsLog
                        .CONTACTS_PROVIDER_STATUS_REPORTED__OPERATION_CONTEXT__OPERATION_CONTEXT_BATCH;
        int BULK =
                ContactsProviderStatsLog
                        .CONTACTS_PROVIDER_STATUS_REPORTED__OPERATION_CONTEXT__OPERATION_CONTEXT_BULK;
    }

    /**
     * AutoCloseable scope that tracks the thread-local current operation's context (e.g.,
     * individual, batch, or bulk) for logging. The framework delegates the batch and bulk operation
     * calls to the standard insert/update/delete/call methods.
     */
    public static class OperationContextScope implements AutoCloseable {
        private static final ThreadLocal<Integer> sOperationContextHolder =
                ThreadLocal.withInitial(() -> OperationContext.INDIVIDUAL);

        private final int mPrevContext;

        private OperationContextScope(int newContext) {
            mPrevContext = sOperationContextHolder.get();
            sOperationContextHolder.set(newContext);
        }

        public static OperationContextScope set(int operationContext) {
            return new OperationContextScope(operationContext);
        }

        public static int get() {
            return sOperationContextHolder.get();
        }

        @Override
        public void close() {
            if (mPrevContext == OperationContext.INDIVIDUAL) {
                sOperationContextHolder.remove();
            } else {
                sOperationContextHolder.set(mPrevContext);
            }
        }
    }

    public static OperationContextScope withOperationContext(int operationContext) {
        return OperationContextScope.set(operationContext);
    }

    public static int getOperationContext() {
        return OperationContextScope.get();
    }

    private static ContactsProviderStatsLog sLogWriter = new ContactsProviderStatsLog();

    private static volatile boolean sLoggingEnabled = true;

    @VisibleForTesting
    public static void setContactsProviderStatsLogForTesting(ContactsProviderStatsLog logWriter) {
        sLogWriter = logWriter;
    }

    /**
     * Maps ContactsProvider2 UriMatcher routing IDs to StatsD MIME type enums.
     *
     * This covers URIs explicitly targeting Phones, Emails, Structured Postals, and Photos.
     * It does not inspect selectionArguments or projections for generic URIs (e.g., /data,
     * /entities) to determine if a specific MIME type was requested, defaulting them to
     * GENERIC_DATA for simplicity.
     */
    public static int getMimeTypeEnumFromUriMatch(int match) {
        return switch (match) {
            case ContactsProvider2.PHONES,
                    ContactsProvider2.PHONES_ID,
                    ContactsProvider2.PHONES_FILTER,
                    ContactsProvider2.PHONES_ENTERPRISE,
                    ContactsProvider2.PHONES_FILTER_ENTERPRISE,
                    ContactsProvider2.PHONE_LOOKUP,
                    ContactsProvider2.PHONE_LOOKUP_ENTERPRISE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_PHONE;
            case ContactsProvider2.EMAILS,
                    ContactsProvider2.EMAILS_ID,
                    ContactsProvider2.EMAILS_FILTER,
                    ContactsProvider2.EMAILS_FILTER_ENTERPRISE,
                    ContactsProvider2.EMAILS_LOOKUP,
                    ContactsProvider2.EMAILS_LOOKUP_ENTERPRISE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_EMAIL;
            case ContactsProvider2.POSTALS, ContactsProvider2.POSTALS_ID ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_STRUCTURED_POSTAL;
            case ContactsProvider2.CONTACTS_ID_PHOTO,
                    ContactsProvider2.CONTACTS_ID_PHOTO_CORP,
                    ContactsProvider2.CONTACTS_LOOKUP_PHOTO,
                    ContactsProvider2.CONTACTS_LOOKUP_ID_PHOTO,
                    ContactsProvider2.CONTACTS_ID_DISPLAY_PHOTO,
                    ContactsProvider2.CONTACTS_ID_DISPLAY_PHOTO_CORP,
                    ContactsProvider2.CONTACTS_LOOKUP_DISPLAY_PHOTO,
                    ContactsProvider2.CONTACTS_LOOKUP_ID_DISPLAY_PHOTO,
                    ContactsProvider2.RAW_CONTACTS_ID_DISPLAY_PHOTO,
                    ContactsProvider2.DISPLAY_PHOTO_ID,
                    ContactsProvider2.PROFILE_PHOTO,
                    ContactsProvider2.PROFILE_DISPLAY_PHOTO ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_PHOTO;
            case ContactsProvider2.DATA,
                    ContactsProvider2.DATA_ID,
                    ContactsProvider2.PROFILE_DATA,
                    ContactsProvider2.PROFILE_DATA_ID,
                    ContactsProvider2.CONTACTS_ID_DATA,
                    ContactsProvider2.CONTACTS_LOOKUP_DATA,
                    ContactsProvider2.CONTACTS_LOOKUP_ID_DATA,
                    ContactsProvider2.RAW_CONTACTS_ID_DATA,
                    ContactsProvider2.PROFILE_RAW_CONTACTS_ID_DATA,
                    ContactsProvider2.RAW_CONTACT_ENTITIES,
                    ContactsProvider2.RAW_CONTACT_ENTITIES_CORP,
                    ContactsProvider2.RAW_CONTACT_ID_ENTITY,
                    ContactsProvider2.PROFILE_RAW_CONTACT_ENTITIES,
                    ContactsProvider2.PROFILE_RAW_CONTACTS_ID_ENTITIES,
                    ContactsProvider2.PROFILE_ENTITIES,
                    ContactsProvider2.CONTACTS_ID_ENTITIES,
                    ContactsProvider2.CONTACTS_LOOKUP_ENTITIES,
                    ContactsProvider2.CONTACTS_LOOKUP_ID_ENTITIES ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_GENERIC_DATA;
            default ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_UNSPECIFIED;
        };
    }

    /**
     * Maps database MIME type strings to StatsD enums. Unrecognized or third-party custom types are
     * mapped to CUSTOM_OTHER.
     */
    public static int getMimeTypeEnum(String mimeType) {
        if (TextUtils.isEmpty(mimeType)) {
            return ContactsProviderStatsLog
                    .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_UNSPECIFIED;
        }
        return switch (mimeType) {
            case ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_EMAIL;
            case ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_PHONE;
            case ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_STRUCTURED_NAME;
            case ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_ORGANIZATION;
            case ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_NICKNAME;
            case ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_NOTE;
            case ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_STRUCTURED_POSTAL;
            case ContactsContract.CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_GROUP_MEMBERSHIP;
            case ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_PHOTO;
            case ContactsContract.CommonDataKinds.Im.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_IM;
            case ContactsContract.CommonDataKinds.SipAddress.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_SIP_ADDRESS;
            case ContactsContract.CommonDataKinds.Identity.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_IDENTITY;
            case ContactsContract.CommonDataKinds.Relation.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_RELATION;
            case ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_EVENT;
            case ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_WEBSITE;
            default ->
                    ContactsProviderStatsLog
                            .CONTACTS_PROVIDER_STATUS_REPORTED__MIME_TYPE__MIME_TYPE_CUSTOM_OTHER;
        };
    }

    /**
     * Sets whether events are logged in this process. Logging is disabled in processes of apps
     * that have Contact Scopes enabled, see ClientScopedContactsProvider: events of their queries
     * would be reported by the app.
     */
    public static void setLoggingEnabled(boolean enabled) {
        sLoggingEnabled = enabled;
    }

    public static void log(LogFields logFields) {
        if (!sLoggingEnabled) {
            return;
        }
        sLogWriter.write(
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED,
                logFields.getApiType(),
                logFields.getUriType(),
                logFields.getCallerType(),
                logFields.getResultType(),
                logFields.getResultCount(),
                getLatencyMicros(logFields.getStartNanos()),
                logFields.getTaskType(),
                logCallMethod() ? logFields.getMethodCalled() : 0,
                logFields.getUid(),
                logFields.getAccountType(),
                logFields.getAccountDataOrigin(),
                logFields.getDefaultAccountState(),
                logFields.getCallerAccountTypeOwnership(),
                logFields.getAccountSyncMode(),
                logFields.getOperationContext(),
                logFields.getMimeTypes());
    }

    private static long getLatencyMicros(long startNanos) {
        return (SystemClock.elapsedRealtimeNanos() - startNanos) / 1000;
    }
}
