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
    KERNEL("Kernel / Special"),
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
    val isSpecialKernelEntry: Boolean = false,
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

    private data class SpecialKernelSpec(
        val uid: Int,
        val title: String,
        val syntheticPackage: String,
        val descriptionPackages: List<String>,
    )

    private val specialKernelSpecs = listOf(
        SpecialKernelSpec(
            uid = 0,
            title = "Kernel / Root",
            syntheticPackage = "kernel.root.system",
            descriptionPackages = listOf("kernel", "root (Linux kernel / init)"),
        ),
        SpecialKernelSpec(
            uid = 1021,
            title = "GPS / Location",
            syntheticPackage = "gps.location.system",
            descriptionPackages = listOf("com.android.location.fused", "gnss.service"),
        ),
        SpecialKernelSpec(
            uid = 1051,
            title = "DNS Resolver",
            syntheticPackage = "dns.resolver.system",
            descriptionPackages = listOf("netd", "dnsresolver"),
        ),
        SpecialKernelSpec(
            uid = 1052,
            title = "Tethering / Hotspot",
            syntheticPackage = "tethering.hotspot.system",
            descriptionPackages = listOf("tethering", "dhcp / dnsmasq"),
        ),
    )

    suspend fun loadInstalledApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launcherPackages = runCatching {
            pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        }.getOrDefault(emptySet())

        val flags = PackageManager.MATCH_UNINSTALLED_PACKAGES or
            PackageManager.MATCH_DISABLED_COMPONENTS or
            PackageManager.GET_PERMISSIONS

        val allPackages: List<PackageInfo> = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(flags)
            }
        }.getOrElse {
            // Fallback without GET_PERMISSIONS to avoid TransactionTooLargeException on heavy devices
            val lightFlags = PackageManager.MATCH_UNINSTALLED_PACKAGES
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(lightFlags.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstalledPackages(lightFlags)
                }
            }.getOrDefault(emptyList())
        }

        val membersByUid = LinkedHashMap<Int, MutableList<MemberPackageInfo>>()
        val seenPackages = HashSet<String>(allPackages.size)

        for (pkgInfo in allPackages) {
            val pkg = pkgInfo.packageName
            if (pkg.isEmpty() || pkg == appContext.packageName) continue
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

        val specialEntries = ArrayList<InstalledAppInfo>(specialKernelSpecs.size)
        val specialUidSet = specialKernelSpecs.map { it.uid }.toSet()

        // Prepend virtual Kernel / System UIDs (merging real packages if a UID like 1021 exists on-device)
        for (spec in specialKernelSpecs) {
            val realMembers = membersByUid.remove(spec.uid).orEmpty()
            val mergedMembers = if (realMembers.isNotEmpty()) {
                realMembers.sortedBy { it.appName.lowercase() }
            } else {
                spec.descriptionPackages.map { name ->
                    MemberPackageInfo(
                        packageName = name,
                        appName = spec.title,
                        versionName = "system",
                        isSystemApp = true,
                        isSamsungApp = false,
                        hasLaunchIntent = false,
                        isEnabled = true,
                        hasInternetPermission = true,
                    )
                }
            }
            val rx = TrafficStats.getUidRxBytes(spec.uid).let {
                if (it == TrafficStats.UNSUPPORTED.toLong() || it < 0) 0L else it
            }
            val tx = TrafficStats.getUidTxBytes(spec.uid).let {
                if (it == TrafficStats.UNSUPPORTED.toLong() || it < 0) 0L else it
            }
            specialEntries.add(
                InstalledAppInfo(
                    packageName = realMembers.firstOrNull()?.packageName ?: spec.syntheticPackage,
                    appName = if (realMembers.size > 1) "${spec.title} (${realMembers.size})" else spec.title,
                    uid = spec.uid,
                    versionName = "kernel",
                    isSystemApp = true,
                    isSamsungApp = realMembers.any { it.isSamsungApp },
                    hasLaunchIntent = false,
                    category = AppCategory.KERNEL,
                    rxBytes = rx,
                    txBytes = tx,
                    memberPackages = mergedMembers,
                    isSpecialKernelEntry = true,
                ),
            )
        }

        val groupedResult = ArrayList<InstalledAppInfo>(membersByUid.size + specialEntries.size)
        groupedResult.addAll(specialEntries)

        for ((uid, rawMembers) in membersByUid) {
            if (uid in specialUidSet) continue
            val sortedMembers = rawMembers.sortedWith(
                compareBy<MemberPackageInfo> { !it.hasLaunchIntent }
                    .thenBy { it.packageName != "android" }
                    .thenBy { !it.isEnabled }
                    .thenBy { it.appName.lowercase() },
            )
            val primary = pickPrimaryMember(sortedMembers)
            val groupName = AppGroupLoader.resolveGroupTitle(
                uid = uid,
                count = sortedMembers.size,
                fallbackLabel = primary.appName,
            )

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
                    isSpecialKernelEntry = false,
                ),
            )
        }

        groupedResult.sortedWith(
            compareBy<InstalledAppInfo> { !it.isSpecialKernelEntry }
                .thenBy { if (it.isSpecialKernelEntry) it.uid else Int.MAX_VALUE }
                .thenBy { it.isSystemApp }
                .thenBy { it.appName.lowercase() },
        )
    }

    suspend fun refreshTrafficStats(current: List<InstalledAppInfo>): List<InstalledAppInfo> =
        withContext(Dispatchers.IO) {
            if (current.isEmpty()) return@withContext current
            var changed = false
            val updated = current.map { app ->
                val rx = TrafficStats.getUidRxBytes(app.uid).let {
                    if (it == TrafficStats.UNSUPPORTED.toLong() || it < 0) 0L else it
                }
                val tx = TrafficStats.getUidTxBytes(app.uid).let {
                    if (it == TrafficStats.UNSUPPORTED.toLong() || it < 0) 0L else it
                }
                if (rx != app.rxBytes || tx != app.txBytes) {
                    changed = true
                    app.copy(rxBytes = rx, txBytes = tx)
                } else {
                    app
                }
            }
            if (changed) updated else current
        }

    fun getAppIconBitmap(packageName: String): ImageBitmap? {
        iconCache[packageName]?.let { return it }
        val drawable = runCatching { pm.getApplicationIcon(packageName) }.getOrNull() ?: return null
        val bitmap = runCatching { drawableToBitmap(drawable, sizePx = 96).asImageBitmap() }.getOrNull() ?: return null
        iconCache[packageName] = bitmap
        return bitmap
    }

    fun getLaunchIntent(packageName: String): Intent? {
        return runCatching { pm.getLaunchIntentForPackage(packageName) }.getOrNull()
    }

    private fun pickPrimaryMember(
        sortedMembers: List<MemberPackageInfo>,
    ): MemberPackageInfo {
        return sortedMembers.firstOrNull { it.packageName == "android" }
            ?: sortedMembers.firstOrNull { it.hasLaunchIntent }
            ?: sortedMembers.first()
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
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
