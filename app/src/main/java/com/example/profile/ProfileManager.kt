package com.example.profile

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.UserManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class FirewallProfileScope(val label: String) {
    MAIN_PROFILE("Main Profile"),
    SECURE_FOLDER("Secure Folder"),
}

data class AndroidProfileStatus(
    val isRunningInsideIsolatedProfile: Boolean = false,
    val activeProfileLabel: String = "Main Profile",
    val otherProfilesCount: Int = 0,
    val isSecureFolderInstalled: Boolean = false,
    val crossProfileAppsCount: Int = 0,
)

data class CrossProfileAppEntry(
    val packageName: String,
    val appName: String,
    val profileLabel: String,
    val profileKey: String,
    val iconBitmap: ImageBitmap? = null,
)

/**
 * Detects Android user profiles (Personal / Work Profile / Samsung Secure Folder) using
 * public [UserManager] and [LauncherApps] APIs. Because Android strictly isolates each
 * user profile's [android.net.VpnService] scope, Secure Folder traffic can only be
 * intercepted by a NetSwitch instance added inside Secure Folder itself.
 */
class ProfileManager(context: Context) {
    private val appContext = context.applicationContext
    private val pm = appContext.packageManager
    private val userManager = appContext.getSystemService(Context.USER_SERVICE) as? UserManager
    private val launcherApps = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps

    fun isSecureFolderPackageInstalled(): Boolean {
        return runCatching { pm.getApplicationInfo(SECURE_FOLDER_PACKAGE, 0) }.isSuccess
    }

    fun loadProfileStatus(crossProfileCount: Int = 0): AndroidProfileStatus {
        val isSystemUser = runCatching { userManager?.isSystemUser ?: true }.getOrDefault(true)
        val isManagedProfile = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { userManager?.isManagedProfile ?: false }.getOrDefault(false)
        } else {
            false
        }
        val myHandle = Process.myUserHandle()
        val otherProfiles = runCatching {
            val fromLauncher = launcherApps?.profiles.orEmpty()
            val fromUserManager = userManager?.userProfiles.orEmpty()
            (fromLauncher + fromUserManager).distinct().count { it != myHandle }
        }.getOrDefault(0)

        val isolated = isIsolatedProfile(
            isSystemUser = isSystemUser,
            isManagedProfile = isManagedProfile,
        )
        val secureFolderInstalled = isSecureFolderPackageInstalled()

        return AndroidProfileStatus(
            isRunningInsideIsolatedProfile = isolated,
            activeProfileLabel = classifyActiveProfileLabel(
                isSystemUser = isSystemUser,
                isManagedProfile = isManagedProfile,
                hasSecureFolderPackage = secureFolderInstalled,
            ),
            otherProfilesCount = otherProfiles,
            isSecureFolderInstalled = secureFolderInstalled,
            crossProfileAppsCount = crossProfileCount,
        )
    }

    suspend fun loadCrossProfileApps(): List<CrossProfileAppEntry> = withContext(Dispatchers.IO) {
        val la = launcherApps ?: return@withContext emptyList()
        val myHandle = Process.myUserHandle()
        val secureFolderInstalled = isSecureFolderPackageInstalled()
        val result = ArrayList<CrossProfileAppEntry>()
        val seenKeys = HashSet<String>()

        val profiles = runCatching { la.profiles }.getOrDefault(emptyList())
        for (profile in profiles) {
            if (profile == myHandle) continue
            val serial = runCatching { userManager?.getSerialNumberForUser(profile) ?: profile.hashCode().toLong() }
                .getOrDefault(profile.hashCode().toLong())
            val profileLabel = if (secureFolderInstalled) "Secure Folder / Work" else "Work Profile"
            val activities = runCatching { la.getActivityList(null, profile) }.getOrDefault(emptyList())
            for (activity in activities) {
                val pkg = activity.applicationInfo?.packageName ?: continue
                if (pkg == appContext.packageName) continue
                val key = "${serial}_$pkg"
                if (!seenKeys.add(key)) continue
                val label = runCatching { activity.label?.toString() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: pkg
                val icon = runCatching {
                    val drawable = activity.getBadgedIcon(0)
                    drawableToBitmap(drawable, sizePx = 96).asImageBitmap()
                }.getOrNull()
                result.add(
                    CrossProfileAppEntry(
                        packageName = pkg,
                        appName = label,
                        profileLabel = profileLabel,
                        profileKey = key,
                        iconBitmap = icon,
                    ),
                )
            }
        }

        result.sortedBy { it.appName.lowercase() }
    }

    fun buildOpenSecureFolderIntent(): Intent? {
        return pm.getLaunchIntentForPackage(SECURE_FOLDER_PACKAGE)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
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

    companion object {
        const val SECURE_FOLDER_PACKAGE = "com.samsung.knox.securefolder"

        fun isIsolatedProfile(
            isSystemUser: Boolean,
            isManagedProfile: Boolean,
        ): Boolean = !isSystemUser || isManagedProfile

        fun classifyActiveProfileLabel(
            isSystemUser: Boolean,
            isManagedProfile: Boolean,
            hasSecureFolderPackage: Boolean,
        ): String = when {
            isManagedProfile -> "Work / Managed Profile"
            !isSystemUser && hasSecureFolderPackage -> "Secure Folder Profile"
            !isSystemUser -> "Secondary Profile"
            else -> "Main Profile"
        }

        fun buildIsolatedBadgeText(
            isRunningInsideIsolated: Boolean,
            isManagedProfile: Boolean,
        ): String = when {
            isManagedProfile -> "WORK PROFILE"
            isRunningInsideIsolated -> "SECURE FOLDER"
            else -> "MAIN PROFILE"
        }
    }
}
