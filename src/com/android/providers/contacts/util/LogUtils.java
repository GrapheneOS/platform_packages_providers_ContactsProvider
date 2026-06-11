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
                ContactsProviderStatsLog.CONTACTS_PROVIDER_STATUS_REPORTED__ACCOUNT_SYNC_MODE__ACCOUNT_SYNC_MODE_BIDIRECTIONAL;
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

    @VisibleForTesting
    public static void setContactsProviderStatsLogForTesting(ContactsProviderStatsLog logWriter) {
        sLogWriter = logWriter;
    }

    public static void log(LogFields logFields) {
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
                new int[0]); // TODO(b/519524866) Log mime type.
    }

    private static long getLatencyMicros(long startNanos) {
        return (SystemClock.elapsedRealtimeNanos() - startNanos) / 1000;
    }
}
