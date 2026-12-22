package com.example.vpn

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock

/**
 * Persists continuous background enforcement preferences (auto-resume on boot,
 * watchdog recovery, KG Agent hard-block) and schedules lightweight watchdog checks.
 */
object EnforcementPrefs {
    private const val PREFS_NAME = "netswitch_firewall_prefs"
    private const val KEY_SHIELD_DESIRED = "shield_desired_enabled"
    private const val KEY_KG_AGENT_HARD_BLOCK = "kg_agent_hard_block_enabled"
    private const val KEY_CUSTOM_HARD_BLOCKED = "custom_hard_blocked_packages"
    private const val KEY_AUTO_RESTART_BOOT = "auto_restart_on_boot"
    private const val KEY_LAST_WATCHDOG_CHECK_MS = "last_watchdog_check_ms"

    private const val WATCHDOG_INTERVAL_MS = 15 * 60 * 1000L
    private const val FAST_RECOVERY_DELAY_MS = 1_500L
    private const val WATCHDOG_REQUEST_CODE = 7101
    private const val RECOVERY_REQUEST_CODE = 7102

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isShieldDesired(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHIELD_DESIRED, false)

    fun setShieldDesired(context: Context, desired: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHIELD_DESIRED, desired).commit()
    }

    fun isKgAgentHardBlockEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_KG_AGENT_HARD_BLOCK, true)

    fun setKgAgentHardBlockEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_KG_AGENT_HARD_BLOCK, enabled).commit()
    }

    fun getCustomHardBlockedPackages(context: Context): Set<String> {
        val raw = prefs(context).getStringSet(KEY_CUSTOM_HARD_BLOCKED, emptySet()).orEmpty()
        return raw.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()
    }

    fun setCustomHardBlockedPackages(context: Context, packages: Set<String>) {
        val cleaned = packages.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toHashSet()
        prefs(context).edit().putStringSet(KEY_CUSTOM_HARD_BLOCKED, cleaned).commit()
    }

    fun addCustomHardBlockedPackage(context: Context, packageName: String): Set<String> {
        val normalized = packageName.trim()
        if (normalized.isEmpty()) return getCustomHardBlockedPackages(context)
        val updated = HashSet(getCustomHardBlockedPackages(context))
        updated.add(normalized)
        prefs(context).edit().putStringSet(KEY_CUSTOM_HARD_BLOCKED, updated).commit()
        return updated
    }

    fun addCustomHardBlockedPackages(context: Context, packageNames: Collection<String>): Set<String> {
        val updated = HashSet(getCustomHardBlockedPackages(context))
        for (pkg in packageNames) {
            val trimmed = pkg.trim()
            if (trimmed.isNotEmpty()) updated.add(trimmed)
        }
        prefs(context).edit().putStringSet(KEY_CUSTOM_HARD_BLOCKED, updated).commit()
        return updated
    }

    fun removeCustomHardBlockedPackage(context: Context, packageName: String): Set<String> {
        val normalized = packageName.trim().lowercase()
        val updated = getCustomHardBlockedPackages(context)
            .filterNot { it.lowercase() == normalized }
            .toHashSet()
        prefs(context).edit().putStringSet(KEY_CUSTOM_HARD_BLOCKED, updated).commit()
        return updated
    }

    fun isAutoRestartOnBootEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_RESTART_BOOT, true)

    fun setAutoRestartOnBootEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_RESTART_BOOT, enabled).commit()
    }

    fun recordWatchdogHeartbeat(context: Context, timestampMs: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_LAST_WATCHDOG_CHECK_MS, timestampMs).apply()
    }

    fun getLastWatchdogHeartbeat(context: Context): Long =
        prefs(context).getLong(KEY_LAST_WATCHDOG_CHECK_MS, 0L)

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun scheduleWatchdog(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pending = buildWatchdogPendingIntent(appContext, WATCHDOG_REQUEST_CODE)
        val triggerAt = SystemClock.elapsedRealtime() + WATCHDOG_INTERVAL_MS
        runCatching {
            am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAt,
                WATCHDOG_INTERVAL_MS,
                pending,
            )
        }
    }

    fun scheduleFastRecovery(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pending = buildWatchdogPendingIntent(appContext, RECOVERY_REQUEST_CODE)
        val triggerAt = SystemClock.elapsedRealtime() + FAST_RECOVERY_DELAY_MS
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            }
        }
    }

    fun cancelWatchdog(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { am.cancel(buildWatchdogPendingIntent(appContext, WATCHDOG_REQUEST_CODE)) }
        runCatching { am.cancel(buildWatchdogPendingIntent(appContext, RECOVERY_REQUEST_CODE)) }
    }

    fun ensureVpnRunningIfDesired(context: Context) {
        val appContext = context.applicationContext
        recordWatchdogHeartbeat(appContext)
        if (!isShieldDesired(appContext)) return
        if (VpnStatusManager.state.value.isRunning) return
        if (VpnService.prepare(appContext) != null) return
        AppNetworkVpnService.startService(appContext)
    }

    private fun buildWatchdogPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, VpnWatchdogReceiver::class.java).apply {
            action = VpnWatchdogReceiver.ACTION_WATCHDOG_CHECK
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
