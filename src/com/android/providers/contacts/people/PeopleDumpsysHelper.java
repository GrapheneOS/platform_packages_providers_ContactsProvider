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

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.provider.PeopleContract;
import android.util.IndentingPrintWriter;

import com.android.providers.contacts.people.core.DirectoryQuery;
import com.android.providers.contacts.people.core.PeopleModels;
import com.android.providers.contacts.people.core.PeopleModels.Group;
import com.android.providers.contacts.people.core.PeopleModels.GroupQueryResult;
import com.android.providers.contacts.people.core.PeopleModels.PeopleQueryResult;
import com.android.providers.contacts.people.core.PeopleModels.Person;
import com.android.providers.contacts.people.core.PeopleModels.PersonQueryResult;
import com.android.providers.contacts.people.core.PeopleProviderUriType;
import com.android.providers.contacts.people.core.QueryParam;
import com.android.providers.contacts.people.core.SinglePeopleDirectoryQuerier;
import com.android.providers.contacts.people.directory.PeopleDirectoryInfo;
import com.android.providers.contacts.people.directory.PeopleDirectoryManager;
import com.android.providers.contacts.people.maintenance.PeopleMaintenanceOrchestrator;
import com.android.providers.contacts.util.NeededForTesting;

import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;

/** Helper class for dumping People Provider internal diagnostics and supporting CLI commands. */
@NeededForTesting
public class PeopleDumpsysHelper {
    private final Context mContext;
    private final PeopleDirectoryManager mDirectoryManager;
    private final SinglePeopleDirectoryQuerier mQuerier;
    private final PeopleMaintenanceOrchestrator mOrchestrator;
    private final Executor mExecutor;

    public PeopleDumpsysHelper(
            @NonNull Context context,
            @NonNull PeopleDirectoryManager directoryManager,
            @NonNull SinglePeopleDirectoryQuerier querier,
            @NonNull PeopleMaintenanceOrchestrator orchestrator,
            @NonNull Executor executor) {
        mContext = context;
        mDirectoryManager = directoryManager;
        mQuerier = querier;
        mOrchestrator = orchestrator;
        mExecutor = executor;
    }

    /** Dumps People Provider internal state for bug reports and dumpsys. */
    public void dump(FileDescriptor fd, PrintWriter writer, String[] args) {
        IndentingPrintWriter ipw = new IndentingPrintWriter(writer, "  ");
        ipw.println("PEOPLE PROVIDER (com.android.people):");
        inIndent(
                ipw,
                () -> {
                    if (args == null || args.length == 0) {
                        dumpRegisteredDirectories(ipw);
                        return;
                    }

                    String command = args[0];
                    switch (command) {
                        case "--help", "-h", "help" -> dumpHelp(ipw);
                        case "--query-persons", "query-persons" ->
                                handleQueryCommand(ipw, PeopleProviderUriType.PERSON, args);
                        case "--query-groups", "query-groups" ->
                                handleQueryCommand(ipw, PeopleProviderUriType.GROUP, args);
                        case "--sync", "sync" -> handleSyncCommand(ipw, args);
                        default -> {
                            ipw.println("Unknown argument: " + command);
                            dumpHelp(ipw);
                        }
                    }
                });
    }

    private void handleSyncCommand(IndentingPrintWriter ipw, String[] args) {
        String targetPackage = args.length > 1 ? args[1] : null;
        if (targetPackage != null) {
            PeopleDirectoryInfo dir =
                    mDirectoryManager.getDirectoryInfoByPackageName(targetPackage);
            if (dir == null) {
                ipw.printf("Package '%s' is not a registered People Directory.\n", targetPackage);
                return;
            }
            ipw.printf("Triggering package sync for %s (Job 202 equivalent)...\n", targetPackage);
            mExecutor.execute(() -> mOrchestrator.requestPackageSync(targetPackage, true));
            ipw.println("Package sync enqueued.");
        } else {
            ipw.println("Triggering global sync (Job 201 equivalent)...");
            mExecutor.execute(mOrchestrator::requestGlobalSync);
            ipw.println("Global sync enqueued.");
        }
    }

    private void handleQueryCommand(
            IndentingPrintWriter ipw, PeopleProviderUriType uriType, String[] args) {
        if (args.length <= 2) {
            String cmd =
                    uriType == PeopleProviderUriType.PERSON ? "--query-persons" : "--query-groups";
            ipw.println(
                    "Error: "
                            + cmd
                            + " requires <selection_type> and <selection_values> arguments.");
            return;
        }

        String selectionType = args[1];
        List<String> selectionValues = parseCsvValues(args[2]);
        String targetPackage = args.length > 3 ? args[3] : null;

        dumpQuery(ipw, uriType, selectionType, selectionValues, targetPackage);
    }

    private void dumpRegisteredDirectories(IndentingPrintWriter ipw) {
        ipw.println("People Directory discovery:");
        inIndent(
                ipw,
                () -> {
                    List<PeopleDirectoryInfo> dirs = mDirectoryManager.getAllDirectoryInfos();
                    ipw.printf("Total registered directories: %d\n", dirs.size());
                    inIndent(
                            ipw,
                            () -> {
                                if (dirs.isEmpty()) {
                                    ipw.println("(none)");
                                } else {
                                    for (PeopleDirectoryInfo dir : dirs) {
                                        ipw.println(formatDirectory(dir));
                                    }
                                }
                            });
                });
    }

    private void dumpQuery(
            IndentingPrintWriter ipw,
            PeopleProviderUriType uriType,
            String selectionType,
            List<String> selectionValues,
            @Nullable String targetPackage) {
        ipw.printf(
                "Query results for %s (type=%s, values=%s%s):\n",
                uriType == PeopleProviderUriType.PERSON ? "Persons" : "Groups",
                selectionType,
                selectionValues,
                targetPackage != null ? ", package=" + targetPackage : "");
        inIndent(
                ipw,
                () -> {
                    List<PeopleDirectoryInfo> targetDirs = resolveTargetDirectories(targetPackage);
                    if (targetPackage != null && targetDirs.isEmpty()) {
                        ipw.printf(
                                "Package '%s' is not a registered People Directory.\n",
                                targetPackage);
                        return;
                    }

                    List<String> formattedResults = new ArrayList<>();
                    try {
                        String normalizedType = normalizeSelectionType(uriType, selectionType);
                        QueryParam queryParam = QueryParam.of(normalizedType, selectionValues);
                        for (PeopleDirectoryInfo dir : targetDirs) {
                            formattedResults.addAll(queryDirectory(dir, uriType, queryParam));
                        }
                    } catch (IllegalArgumentException e) {
                        ipw.printf("Query error: %s\n", e.getMessage());
                        return;
                    }

                    if (formattedResults.isEmpty()) {
                        ipw.println("(no matching cache entries found)");
                    } else {
                        ipw.printf("Found %d matching entry/entries:\n", formattedResults.size());
                        inIndent(
                                ipw,
                                () -> {
                                    for (String line : formattedResults) {
                                        ipw.println(line);
                                    }
                                });
                    }
                });
    }

    /** Executes cached query against a single directory and returns formatted record strings. */
    private List<String> queryDirectory(
            PeopleDirectoryInfo dir, PeopleProviderUriType uriType, QueryParam param) {
        DirectoryQuery query = DirectoryQuery.of(dir.packageName(), uriType, List.of(param));
        PeopleQueryResult result = mQuerier.queryCachedOnly(query);
        List<String> records = new ArrayList<>();

        if (result instanceof PersonQueryResult pResult) {
            for (Person p : pResult.persons()) {
                records.add(formatPerson(p));
            }
        } else if (result instanceof GroupQueryResult gResult) {
            for (Group g : gResult.groups()) {
                records.add(formatGroup(g));
            }
        }
        return records;
    }

    /** Resolves target directory list based on an optional package filter. */
    private List<PeopleDirectoryInfo> resolveTargetDirectories(@Nullable String targetPackage) {
        if (targetPackage == null) {
            return mDirectoryManager.getAllDirectoryInfos();
        }
        PeopleDirectoryInfo dir = mDirectoryManager.getDirectoryInfoByPackageName(targetPackage);
        return dir != null ? List.of(dir) : List.of();
    }

    /** Normalizes user-facing CLI selection type aliases to PeopleContract query constants. */
    private static String normalizeSelectionType(PeopleProviderUriType uriType, String type) {
        if (type == null) {
            return "";
        }
        if (uriType == PeopleProviderUriType.PERSON) {
            return switch (type.toLowerCase()) {
                case "phone", "selection-type-phone" ->
                        PeopleContract.Persons.Query.SELECTION_TYPE_PHONE;
                case "email", "selection-type-email" ->
                        PeopleContract.Persons.Query.SELECTION_TYPE_EMAIL;
                case "lookup_key", "lookup-key", "selection-type-lookup-key" ->
                        PeopleContract.Persons.Query.SELECTION_TYPE_LOOKUP_KEY;
                case "group_lookup_key", "group-lookup-key", "selection-type-group-lookup-key" ->
                        PeopleContract.Persons.Query.SELECTION_TYPE_GROUP_LOOKUP_KEY;
                default -> type;
            };
        } else if (uriType == PeopleProviderUriType.GROUP) {
            return switch (type.toLowerCase()) {
                case "lookup_key", "lookup-key", "selection-type-lookup-key" ->
                        PeopleContract.Groups.Query.SELECTION_TYPE_LOOKUP_KEY;
                default -> type;
            };
        }
        return type;
    }

    /** Splits comma-separated values, trimming whitespace and filtering empty tokens. */
    private static List<String> parseCsvValues(String rawCsv) {
        return Arrays.stream(rawCsv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /** Checks whether a directory provider is exported via PackageManager. */
    private boolean isAuthorityExported(String authority) {
        try {
            ProviderInfo pi = mContext.getPackageManager().resolveContentProvider(authority, 0);
            return pi != null && pi.exported;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Formats directory registration info into a diagnostic line. */
    private String formatDirectory(PeopleDirectoryInfo dir) {
        return String.format(
                "id=%d pkg=%s authority=%s exported=%b",
                dir.id(), dir.packageName(), dir.authority(), isAuthorityExported(dir.authority()));
    }

    /** Formats a cached Person record. */
    private static String formatPerson(Person p) {
        return String.format(
                "pkg=%s lookup=%s name=\"%s\" cap=%d known=%b val=\"%s\"",
                p.packageName(),
                p.lookupKey(),
                p.displayName(),
                p.capability(),
                p.isKnown(),
                p.selectionValue());
    }

    /** Formats a cached Group record. */
    private static String formatGroup(Group g) {
        return String.format(
                "pkg=%s group_lookup=%s title=\"%s\" val=\"%s\"",
                g.packageName(), g.lookupKey(), g.displayName(), g.selectionValue());
    }

    /** Executes an action with 1 level of indentation increased and safely restored. */
    private static void inIndent(IndentingPrintWriter ipw, Runnable action) {
        inIndent(ipw, 1, action);
    }

    /** Executes an action with {@code levels} of indentation increased and safely restored. */
    private static void inIndent(IndentingPrintWriter ipw, int levels, Runnable action) {
        for (int i = 0; i < levels; i++) {
            ipw.increaseIndent();
        }
        try {
            action.run();
        } finally {
            for (int i = 0; i < levels; i++) {
                ipw.decreaseIndent();
            }
        }
    }

    /** Prints a formatted dumpsys option with its description indented underneath. */
    private static void dumpOption(
            IndentingPrintWriter ipw, String option, String... descriptionLines) {
        ipw.println(option);
        inIndent(
                ipw,
                () -> {
                    for (String line : descriptionLines) {
                        ipw.println(line);
                    }
                });
    }

    private void dumpHelp(IndentingPrintWriter ipw) {
        ipw.println("People Provider Dumpsys Commands & Options:");
        inIndent(
                ipw,
                () -> {
                    ipw.println("dumpsys activity provider com.android.people [options]");
                    ipw.println();
                    ipw.println("Options:");
                    inIndent(
                            ipw,
                            () -> {
                                dumpOption(ipw, "(no args)", "Dump registered People Directories.");
                                dumpOption(ipw, "--help, -h", "Show this help text.");
                                dumpOption(
                                        ipw,
                                        "--query-persons <type> <values> [<pkg>]",
                                        "Lookup cached person records.",
                                        "Types: phone, email, lookup_key, group_lookup_key",
                                        "Values: comma-separated list of values");
                                dumpOption(
                                        ipw,
                                        "--query-groups <type> <values> [<pkg>]",
                                        "Lookup cached group records.",
                                        "Types: lookup_key",
                                        "Values: comma-separated list of values");
                                dumpOption(
                                        ipw,
                                        "--sync [<pkg>], --sync-all, --global-sync",
                                        "Enqueue sync for a specific package (Job 202) or all"
                                                + " directories (Job 201).");
                            });
                });
    }
}
