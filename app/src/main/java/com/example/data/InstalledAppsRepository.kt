package com.example.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.TrafficStats
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class AppCategory(val label: String) {
    STREAMING("Streaming & Media"),
    SOCIAL("Social"),
    MESSAGING("Messaging"),
    FINANCE("Finance & Work"),
    SAMSUNG("Samsung Apps"),
    BROWSER("Browsers"),
    SYSTEM("System Service"),
    UTILITY("Apps"),
}

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val uid: Int,
    val versionName: String,
    val isSystemApp: Boolean,
    val isSamsungApp: Boolean,
    val hasLaunchIntent: Boolean,
    val category: AppCategory,
    val rxBytes: Long,
    val txBytes: Long,
) {
    val totalBytes: Long
        get() = rxBytes + txBytes
}

class InstalledAppsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager
    private val iconCache = ConcurrentHashMap<String, ImageBitmap>()

    suspend fun loadInstalledApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launcherPackages = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()

        val allApps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        val seenPackages = HashSet<String>()
        val result = ArrayList<InstalledAppInfo>(allApps.size)

        for (appInfo in allApps) {
            val pkg = appInfo.packageName ?: continue
            if (pkg == appContext.packageName) continue
            if (!seenPackages.add(pkg)) continue

            val hasLauncher = pkg in launcherPackages || pm.getLaunchIntentForPackage(pkg) != null
            val pkgInfo = runCatching {
                pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            }.getOrNull()

            val usesInternet = pkgInfo?.requestedPermissions?.contains(Manifest.permission.INTERNET) == true ||
                pm.checkPermission(Manifest.permission.INTERNET, pkg) == PackageManager.PERMISSION_GRANTED

            // Include launchable apps and all network-capable system/background apps
            if (!hasLauncher && !usesInternet) continue

            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() } ?: pkg
            val uid = appInfo.uid
            val rx = TrafficStats.getUidRxBytes(uid).let {
                if (it == TrafficStats.UNSUPPORTED.toLong() || it < 0) 0L else it
            }
            val tx = TrafficStats.getUidTxBytes(uid).let {
                if (it == TrafficStats.UNSUPPORTED.toLong() || it < 0) 0L else it
            }
            val isSys = (appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
            val isSamsung = pkg.startsWith("com.samsung.") || pkg.startsWith("com.sec.")

            result.add(
                InstalledAppInfo(
                    packageName = pkg,
                    appName = label,
                    uid = uid,
                    versionName = pkgInfo?.versionName ?: "1.0",
                    isSystemApp = isSys,
                    isSamsungApp = isSamsung,
                    hasLaunchIntent = hasLauncher,
                    category = inferCategory(pkg, label, isSamsung, isSys, hasLauncher),
                    rxBytes = rx,
                    txBytes = tx,
                ),
            )
        }

        result.sortedWith(
            compareBy<InstalledAppInfo> { !it.hasLaunchIntent }
                .thenBy { it.appName.lowercase() },
        )
    }

    fun getAppIconBitmap(packageName: String): ImageBitmap? {
        iconCache[packageName]?.let { return it }
        val drawable = runCatching { pm.getApplicationIcon(packageName) }.getOrNull() ?: return null
        val bitmap = drawableToBitmap(drawable, sizePx = 96).asImageBitmap()
        iconCache[packageName] = bitmap
        return bitmap
    }

    fun getLaunchIntent(packageName: String): Intent? {
        return pm.getLaunchIntentForPackage(packageName)
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return Bitmap.createScaledBitmap(drawable.bitmap, sizePx, sizePx, true)
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    private fun inferCategory(
        pkg: String,
        label: String,
        isSamsung: Boolean,
        isSystem: Boolean,
        hasLauncher: Boolean,
    ): AppCategory {
        val hay = "${pkg.lowercase()} ${label.lowercase()}"
        return when {
            hay.contains("youtube") || hay.contains("netflix") || hay.contains("spotify") ||
                hay.contains("twitch") || hay.contains("primevideo") || hay.contains("disney") ||
                hay.contains("tiktok") || hay.contains("music") -> AppCategory.STREAMING

            hay.contains("whatsapp") || hay.contains("telegram") || hay.contains("signal") ||
                hay.contains("messenger") || hay.contains("discord") || hay.contains("slack") ||
                hay.contains("messages") -> AppCategory.MESSAGING

            hay.contains("instagram") || hay.contains("facebook") || hay.contains("twitter") ||
                hay.contains("x.android") || hay.contains("reddit") || hay.contains("snapchat") ||
                hay.contains("threads") -> AppCategory.SOCIAL

            hay.contains("chrome") || hay.contains("sbrowser") || hay.contains("firefox") ||
                hay.contains("opera") || hay.contains("edge") || hay.contains("brave") -> AppCategory.BROWSER

            hay.contains("bank") || hay.contains("pay") || hay.contains("wallet") ||
                hay.contains("outlook") || hay.contains("teams") || hay.contains("gmail") ||
                hay.contains("spay") -> AppCategory.FINANCE

            isSamsung -> AppCategory.SAMSUNG
            isSystem && !hasLauncher -> AppCategory.SYSTEM
            isSystem -> AppCategory.SYSTEM
            else -> AppCategory.UTILITY
        }
    }
}
