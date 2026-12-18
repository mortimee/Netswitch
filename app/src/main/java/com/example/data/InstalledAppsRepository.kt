package com.example.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.TrafficStats
import android.os.Build
import android.os.Process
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

data class MemberPackageInfo(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val isSystemApp: Boolean,
    val isSamsungApp: Boolean,
    val hasLaunchIntent: Boolean,
    val isEnabled: Boolean,
    val hasInternetPermission: Boolean,
)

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
    val memberPackages: List<MemberPackageInfo> = emptyList(),
) {
    val totalBytes: Long
        get() = rxBytes + txBytes

    val isSharedUidGroup: Boolean
        get() = memberPackages.size > 1

    val allPackageNames: List<String>
        get() = if (memberPackages.isEmpty()) listOf(packageName) else memberPackages.map { it.packageName }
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

        val flags = PackageManager.MATCH_UNINSTALLED_PACKAGES or
            PackageManager.MATCH_DISABLED_COMPONENTS or
            PackageManager.GET_PERMISSIONS

        val allPackages: List<PackageInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(flags)
        }

        val membersByUid = LinkedHashMap<Int, MutableList<MemberPackageInfo>>()
        val seenPackages = HashSet<String>(allPackages.size)

        for (pkgInfo in allPackages) {
            val pkg = pkgInfo.packageName ?: continue
            if (pkg == appContext.packageName) continue
            if (!seenPackages.add(pkg)) continue

            val appInfo = pkgInfo.applicationInfo ?: continue
            val uid = appInfo.uid
            val hasLauncher = pkg in launcherPackages || pm.getLaunchIntentForPackage(pkg) != null
            val usesInternet = pkgInfo.requestedPermissions?.contains(Manifest.permission.INTERNET) == true ||
                pm.checkPermission(Manifest.permission.INTERNET, pkg) == PackageManager.PERMISSION_GRANTED
            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() } ?: pkg
            val isSys = (appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0 ||
                uid < Process.FIRST_APPLICATION_UID
            val isSamsung = pkg.startsWith("com.samsung.") ||
                pkg.startsWith("com.sec.") ||
                pkg.startsWith("com.wssyncmldm") ||
                pkg.startsWith("com.knox.")

            val member = MemberPackageInfo(
                packageName = pkg,
                appName = label,
                versionName = pkgInfo.versionName ?: "1.0",
                isSystemApp = isSys,
                isSamsungApp = isSamsung,
                hasLaunchIntent = hasLauncher,
                isEnabled = appInfo.enabled,
                hasInternetPermission = usesInternet,
            )

            membersByUid.getOrPut(uid) { mutableListOf() }.add(member)
        }

        val groupedResult = ArrayList<InstalledAppInfo>(membersByUid.size)
        for ((uid, rawMembers) in membersByUid) {
            val sortedMembers = rawMembers.sortedWith(
                compareBy<MemberPackageInfo> { !it.hasLaunchIntent }
                    .thenBy { it.packageName != "android" }
                    .thenBy { !it.isEnabled }
                    .thenBy { it.appName.lowercase() },
            )
            val primary = pickPrimaryMember(uid, sortedMembers)
            val groupName = resolveUidGroupDisplayName(uid, primary, sortedMembers.size)

            val rx = TrafficStats.getUidRxBytes(uid).let {
                if (it == TrafficStats.UNSUPPORTED.toLong() || it < 0) 0L else it
            }
            val tx = TrafficStats.getUidTxBytes(uid).let {
                if (it == TrafficStats.UNSUPPORTED.toLong() || it < 0) 0L else it
            }

            val anySystem = sortedMembers.any { it.isSystemApp } || uid < Process.FIRST_APPLICATION_UID
            val anySamsung = sortedMembers.any { it.isSamsungApp }
            val anyLaunchable = sortedMembers.any { it.hasLaunchIntent }

            groupedResult.add(
                InstalledAppInfo(
                    packageName = primary.packageName,
                    appName = groupName,
                    uid = uid,
                    versionName = primary.versionName,
                    isSystemApp = anySystem,
                    isSamsungApp = anySamsung,
                    hasLaunchIntent = anyLaunchable,
                    category = inferCategory(
                        pkg = primary.packageName,
                        label = groupName,
                        isSamsung = anySamsung,
                        isSystem = anySystem,
                    ),
                    rxBytes = rx,
                    txBytes = tx,
                    memberPackages = sortedMembers,
                ),
            )
        }

        groupedResult.sortedWith(
            compareBy<InstalledAppInfo> { !it.hasLaunchIntent }
                .thenBy { it.uid }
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

    private fun pickPrimaryMember(
        uid: Int,
        sortedMembers: List<MemberPackageInfo>,
    ): MemberPackageInfo {
        if (uid == Process.SYSTEM_UID) {
            sortedMembers.firstOrNull { it.packageName == "android" }?.let { return it }
        }
        return sortedMembers.firstOrNull { it.hasLaunchIntent } ?: sortedMembers.first()
    }

    private fun resolveUidGroupDisplayName(
        uid: Int,
        primary: MemberPackageInfo,
        count: Int,
    ): String {
        return when (uid) {
            Process.SYSTEM_UID -> "Android System"
            Process.PHONE_UID -> "Phone & Radio Services"
            1002 -> "Bluetooth System"
            1010 -> "Wi-Fi Subsystem"
            1013 -> "Media Server"
            1027 -> "NFC Service"
            2000 -> "ADB / Shell"
            else -> if (count > 1) "${primary.appName} (+${count - 1})" else primary.appName
        }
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
            isSystem -> AppCategory.SYSTEM
            else -> AppCategory.UTILITY
        }
    }
}
