package com.example.privacy

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Detects companion Tor (Orbot) and Purple I2P / i2pd apps on the device and builds
 * safe launch or store intents without requesting extra permissions.
 */
object ProxyAppDetector {
    val TOR_PACKAGES = listOf(
        "org.torproject.android",
    )

    val I2P_PACKAGES = listOf(
        "org.purplei2p.i2pd",
        "net.i2p.android",
        "net.i2p.android.router",
    )

    const val ORBOT_PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=org.torproject.android"
    const val I2PD_PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=org.purplei2p.i2pd"

    fun findInstalledPackage(context: Context, candidates: List<String>): String? {
        val pm = context.packageManager
        for (pkg in candidates) {
            val installed = runCatching {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, android.content.pm.PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
            }.isSuccess
            if (installed) return pkg
        }
        return null
    }

    fun buildLaunchIntent(context: Context, packageName: String): Intent? =
        runCatching {
            context.packageManager.getLaunchIntentForPackage(packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }.getOrNull()

    fun buildOrbotStartIntent(context: Context): Intent =
        Intent("org.torproject.android.intent.action.START").apply {
            setPackage("org.torproject.android")
            putExtra("org.torproject.android.intent.extra.PACKAGE_NAME", context.packageName)
        }

    fun buildOpenUrlIntent(url: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}
