package com.example.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build

object AppGroupLoader {

    fun loadGroupedApps(
        context: Context,
        blockedUids: Set<Int>,
    ): List<AppUidGroup> {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            PackageManager.MATCH_UNINSTALLED_PACKAGES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_UNINSTALLED_PACKAGES
        }

        val allApps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(flags)
        }
            .filter { it.packageName != context.packageName } // Exclude NetSwitch itself

        // Group all packages by their Linux UID
        val groupedByUid = allApps.groupBy { it.uid }

        return groupedByUid.map { (uid, appsInUid) ->
            // Sort packages alphabetically by display label
            val subPackages = appsInUid.map { appInfo ->
                SubPackageInfo(
                    label = appInfo.loadLabel(pm).toString(),
                    packageName = appInfo.packageName,
                )
            }.sortedBy { it.label.lowercase() }

            // Pick a representative ApplicationInfo for the icon and fallback name
            val primaryApp = pickPrimaryApp(appsInUid, pm)
            val isSystem = appsInUid.any {
                (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    (it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            }

            val groupTitle = resolveGroupTitle(uid, appsInUid.size, primaryApp.loadLabel(pm).toString())

            AppUidGroup(
                uid = uid,
                primaryLabel = groupTitle,
                primaryPackageName = primaryApp.packageName,
                icon = primaryApp.loadIcon(pm),
                isSystem = isSystem,
                packages = subPackages,
                isBlocked = blockedUids.contains(uid),
            )
        }.sortedWith(compareBy({ it.isSystem }, { it.primaryLabel.lowercase() }))
    }

    private fun pickPrimaryApp(apps: List<ApplicationInfo>, pm: PackageManager): ApplicationInfo {
        // Prefer the core "android" package if present (UID 1000), otherwise first launchable app
        return apps.find { it.packageName == "android" }
            ?: apps.find { pm.getLaunchIntentForPackage(it.packageName) != null }
            ?: apps.first()
    }

    internal fun resolveGroupTitle(uid: Int, count: Int, fallbackLabel: String): String {
        val systemName = when (uid) {
            1000 -> "Android System"
            1001 -> "Phone & Messaging Services"
            1002 -> "Bluetooth"
            1013 -> "Media Server"
            1027 -> "NFC Service"
            2000 -> "ADB Shell"
            else -> null
        }

        return when {
            systemName != null -> "$systemName ($count)"
            count > 1 -> "$fallbackLabel (+${count - 1} shared)"
            else -> fallbackLabel
        }
    }
}
