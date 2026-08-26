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
package com.android.providers.contacts.people.directory;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.util.Log;
import android.provider.PeopleContract;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import com.android.providers.contacts.people.core.PeopleCacheDao;
import com.android.providers.contacts.people.core.PeopleModels;

import com.android.providers.contacts.util.NeededForTesting;
import android.annotation.Nullable;
import android.annotation.NonNull;
import java.util.HashSet;
import java.util.Set;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Manager for People Directories.
 *
 * <p>This is the front-facing layer that should be used to interact with the rest of the app,
 * instead of {@link PeopleDirectoryDao}.
 */
@NeededForTesting
public class PeopleDirectoryManager {
    private static final String TAG = "PeopleDirectoryManager";

    private final Context mContext;
    private final PeopleDirectoryDao mPeopleDirectoryDao;
    private final PeopleCacheDao mPeopleCacheDao;

    private volatile DirectoryInfoCache mCache = null;
    private final Object mLock = new Object();

    /** Creates a new instance of {@link PeopleDirectoryManager}. */
    @NeededForTesting
    public PeopleDirectoryManager(
            @NonNull Context context,
            @NonNull PeopleCacheDao cacheDao) {
        mContext = context;
        mPeopleDirectoryDao = new PeopleDirectoryDao(new PeopleDirectoryDbHelper(context));
        mPeopleCacheDao = cacheDao;
    }

    /** Discovers people directories installed on the device and syncs them to the database. */
    public void discoverAndSyncDirectories() {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Starting People Directory discovery");
        }
        Set<String> oldPackages =
                mPeopleDirectoryDao.getDirectoryInfos().stream()
                        .map(PeopleDirectoryInfo::packageName)
                        .collect(Collectors.toSet());
        List<ProviderInfo> peopleDirectories = discoverPeopleDirectories();
        List<String> discoveredPackages =
                peopleDirectories.stream().map(p -> p.packageName).toList();
        Log.i(
                TAG,
                "Discovered "
                        + peopleDirectories.size()
                        + " People Directories: "
                        + discoveredPackages);
        Set<String> removedPackages = new HashSet<>(oldPackages);
        removedPackages.removeAll(discoveredPackages);
        if (!removedPackages.isEmpty()) {
            Log.i(TAG, "Purging cached data for removed packages: " + removedPackages);
            mPeopleCacheDao.deletePackageData(removedPackages);
        }
        mPeopleDirectoryDao.replaceAllDirectories(peopleDirectories);
        synchronized (mLock) {
            mCache = null;
        }
    }

    private List<ProviderInfo> discoverPeopleDirectories() {
        PackageManager packageManager = mContext.getPackageManager();
        List<ProviderInfo> directoryInfoList = new ArrayList<>();

        List<ProviderInfo> providers =
                // UID param is ignored when processName is null.
                packageManager.queryContentProviders(/* processName= */ null, /* uid= */ 0, 0);
        if (providers != null) {
            Map<String, List<ProviderInfo>> providersByPackage = new HashMap<>();
            for (ProviderInfo provider : providers) {
                if (provider.authority == null) {
                    continue;
                }
                if (isPeopleProvider(provider)) {
                    providersByPackage
                            .computeIfAbsent(provider.packageName, k -> new ArrayList<>())
                            .add(provider);
                }
            }

            for (Map.Entry<String, List<ProviderInfo>> entry : providersByPackage.entrySet()) {
                if (entry.getValue().size() == 1) {
                    directoryInfoList.add(entry.getValue().get(0));
                } else {
                    Log.w(
                            TAG,
                            "Skipping People Directory from "
                                    + entry.getKey()
                                    + " because it provides multiple directories");
                }
            }
        }
        return directoryInfoList;
    }

    private boolean isPeopleProvider(ProviderInfo provider) {
        if (provider.packageName != null && provider.name != null) {
            try {
                PackageManager.Property property =
                        mContext.getPackageManager()
                                .getProperty(
                                        PeopleContract.Directory.DIRECTORY_PROPERTY,
                                        new ComponentName(provider.packageName, provider.name));
                return property != null && property.getBoolean();
            } catch (PackageManager.NameNotFoundException e) {
                if (Log.isLoggable(TAG, Log.DEBUG)) {
                    Log.d(TAG, "Property not found for package: " + provider.packageName, e);
                }
                return false;
            }
        }
        return false;
    }

    /**
     * Queries the directories table.
     *
     * @param canAccess Predicate to check if the caller can access a package.
     * @param projection The columns to return.
     * @return A {@link Cursor} containing the query results.
     */
    public Cursor queryDirectoriesTable(Predicate<String> canAccess, String[] projection) {
        // We need all columns because the requested columns may not include package_name,
        // which is necessary for visibility filtering
        Cursor cursor =
                mPeopleDirectoryDao.queryDirectoriesTable(PeopleModels.DIRECTORY_PROJECTION);
        try {
            return filterDirectories(cursor, canAccess, projection);
        } finally {
            cursor.close();
        }
    }

    private Cursor filterDirectories(
            Cursor cursor, Predicate<String> canAccess, String[] projection) {
        String[] resultProjection =
                projection != null ? projection : PeopleModels.DIRECTORY_PROJECTION;
        MatrixCursor result = new MatrixCursor(resultProjection);

        int packageColIdx = cursor.getColumnIndexOrThrow(PeopleContract.Directory.PACKAGE_NAME);
        int authColIdx = cursor.getColumnIndexOrThrow(PeopleContract.Directory.DIRECTORY_AUTHORITY);

        while (cursor.moveToNext()) {
            String packageName = cursor.getString(packageColIdx);
            String authority = cursor.getString(authColIdx);

            if (!canAccess.test(packageName)) {
                continue;
            }

            MatrixCursor.RowBuilder row = result.newRow();
            for (String col : resultProjection) {
                switch (col) {
                    case PeopleContract.Directory.PACKAGE_NAME:
                        row.add(PeopleContract.Directory.PACKAGE_NAME, packageName);
                        break;
                    case PeopleContract.Directory.DIRECTORY_AUTHORITY:
                        row.add(PeopleContract.Directory.DIRECTORY_AUTHORITY, authority);
                        break;
                }
            }
        }
        return result;
    }

    private DirectoryInfoCache getCache() {
        DirectoryInfoCache localCache = mCache;
        if (localCache != null) {
            return localCache;
        }
        synchronized (mLock) {
            localCache = mCache;
            if (localCache == null) {
                List<PeopleDirectoryInfo> dirs = mPeopleDirectoryDao.getDirectoryInfos();
                localCache = new DirectoryInfoCache(dirs);
                mCache = localCache;
            }
            return localCache;
        }
    }

    /**
     * Gets the directory info for a collection of package names.
     *
     * @param packageNames The collection of package names to filter by.
     * @return A list of {@link PeopleDirectoryInfo} matching the given package names.
     */
    public List<PeopleDirectoryInfo> getDirectoryInfosByPackageNames(
            Collection<String> packageNames) {
        List<PeopleDirectoryInfo> result = new ArrayList<>();
        if (packageNames == null) {
            return result;
        }
        DirectoryInfoCache cache = getCache();
        for (String pkg : new HashSet<>(packageNames)) {
            PeopleDirectoryInfo dir = cache.cacheByPackage.get(pkg);
            if (dir != null) {
                result.add(dir);
            }
        }
        return result;
    }

    /**
     * Gets all directory info from the database.
     *
     * @return A list of all {@link PeopleDirectoryInfo} in the database.
     */
    public List<PeopleDirectoryInfo> getAllDirectoryInfos() {
        return getCache().allDirectories;
    }

    /**
     * Gets the directory info for a given authority.
     *
     * @param authority The authority to search for.
     * @return The {@link PeopleDirectoryInfo} matching the given authority, or {@code null} if
     *     not found.
     */
    @Nullable
    public PeopleDirectoryInfo getDirectoryInfoByAuthority(@NonNull String authority) {
        return getCache().cacheByAuthority.get(authority);
    }

    /**
     * Gets the directory info for a given package name.
     *
     * @param packageName The package name to search for.
     * @return The {@link PeopleDirectoryInfo} matching the given package name, or {@code null} if
     *     not found.
     */
    @Nullable
    public PeopleDirectoryInfo getDirectoryInfoByPackageName(@NonNull String packageName) {
        return getCache().cacheByPackage.get(packageName);
    }

    private static class DirectoryInfoCache {
        final List<PeopleDirectoryInfo> allDirectories;
        final Map<String, PeopleDirectoryInfo> cacheByAuthority;
        final Map<String, PeopleDirectoryInfo> cacheByPackage;

        DirectoryInfoCache(List<PeopleDirectoryInfo> dirs) {
            this.allDirectories = List.copyOf(dirs);
            Map<String, PeopleDirectoryInfo> byAuth = new HashMap<>();
            Map<String, PeopleDirectoryInfo> byPkg = new HashMap<>();
            for (PeopleDirectoryInfo dir : dirs) {
                byAuth.put(dir.authority(), dir);
                byPkg.put(dir.packageName(), dir);
            }
            this.cacheByAuthority = byAuth;
            this.cacheByPackage = byPkg;
        }
    }
}
