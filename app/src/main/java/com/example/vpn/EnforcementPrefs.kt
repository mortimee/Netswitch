package com.example.vpn

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock

/**
 * Persists continuous background enforcement preferences (auto-resume on boot,
 * Doze-resilient watchdog recovery, InviZible Pro whitelist & system mobile-data
 * guards, KG Agent hard-block) and schedules dual AlarmManager + JobScheduler watchdogs.
 */
object EnforcementPrefs {
    private const val PREFS_NAME = "netswitch_firewall_prefs"
    private const val KEY_SHIELD_DESIRED = "shield_desired_enabled"
    private const val KEY_KG_AGENT_HARD_BLOCK = "kg_agent_hard_block_enabled"
    private const val KEY_CUSTOM_HARD_BLOCKED = "custom_hard_blocked_packages"
    private const val KEY_AUTO_RESTART_BOOT = "auto_restart_on_boot"
    private const val KEY_WHITELIST_MODE = "is_whitelist_mode"
    private const val KEY_BLOCK_SYSTEM_MOBILE = "block_unlisted_system_on_mobile"
    private const val KEY_SCREEN_OFF_LOCKDOWN = "screen_off_lockdown_enabled"
    private const val KEY_AUTO_BLOCK_NEW_APPS = "auto_block_new_apps_enabled"
    private const val KEY_PANIC_FREEZE = "panic_freeze_active"
    private const val KEY_BLOCKED_IP_ENTRIES = "blocked_ip_cidr_entries"
    private const val KEY_LAST_WATCHDOG_CHECK_MS = "last_watchdog_check_ms"

    private const val WATCHDOG_INTERVAL_MS = 15 * 60 * 1000L
    private const val FAST_RECOVERY_DELAY_MS = 1_500L
    private const val WATCHDOG_REQUEST_CODE = 7101
    private const val RECOVERY_REQUEST_CODE = 7102
    private const val WATCHDOG_JOB_ID = 7105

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

    fun isWhitelistMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WHITELIST_MODE, false)

    fun setWhitelistMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WHITELIST_MODE, enabled).commit()
    }

    fun isBlockUnlistedSystemOnMobileEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BLOCK_SYSTEM_MOBILE, true)

    fun setBlockUnlistedSystemOnMobileEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BLOCK_SYSTEM_MOBILE, enabled).commit()
    }

    fun isScreenOffLockdownEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCREEN_OFF_LOCKDOWN, false)

    fun setScreenOffLockdownEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SCREEN_OFF_LOCKDOWN, enabled).commit()
    }

    fun isAutoBlockNewAppsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_BLOCK_NEW_APPS, true)

    fun setAutoBlockNewAppsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_BLOCK_NEW_APPS, enabled).commit()
    }

    fun isPanicFreezeActive(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PANIC_FREEZE, false)

    fun setPanicFreezeActive(context: Context, active: Boolean) {
        prefs(context).edit().putBoolean(KEY_PANIC_FREEZE, active).commit()
    }

    fun getBlockedIpEntries(context: Context): Set<String> {
        val raw = prefs(context).getStringSet(KEY_BLOCKED_IP_ENTRIES, emptySet()).orEmpty()
        return raw.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()
    }

    fun setBlockedIpEntries(context: Context, entries: Collection<String>): Set<String> {
        val cleaned = entries.mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }.toHashSet()
        prefs(context).edit().putStringSet(KEY_BLOCKED_IP_ENTRIES, cleaned).commit()
        return cleaned
    }

    fun addBlockedIpEntry(context: Context, entry: String): Set<String> {
        val updated = HashSet(getBlockedIpEntries(context))
        val cleaned = entry.trim().lowercase()
        if (cleaned.isNotEmpty()) updated.add(cleaned)
        prefs(context).edit().putStringSet(KEY_BLOCKED_IP_ENTRIES, updated).commit()
        return updated
    }

    fun removeBlockedIpEntry(context: Context, entry: String): Set<String> {
        val normalized = entry.trim().lowercase()
        val updated = getBlockedIpEntries(context)
            .filterNot { it.lowercase() == normalized }
            .toHashSet()
        prefs(context).edit().putStringSet(KEY_BLOCKED_IP_ENTRIES, updated).commit()
        return updated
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

    /**
     * Schedules both a Doze-resilient chained AlarmManager wakeup and a persisted
     * JobScheduler periodic job so the firewall stays on standby across 17+ hours
     * of deep Doze and process reclamation.
     */
    fun scheduleWatchdog(context: Context) {
        val appContext = context.applicationContext
        scheduleAlarmWatchdog(appContext, WATCHDOG_INTERVAL_MS, WATCHDOG_REQUEST_CODE)
        scheduleJobWatchdog(appContext)
    }

    private fun scheduleAlarmWatchdog(context: Context, delayMs: Long, requestCode: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pending = buildWatchdogPendingIntent(context, requestCode)
        val triggerAt = SystemClock.elapsedRealtime() + delayMs
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            }
        }
    }

    private fun scheduleJobWatchdog(context: Context) {
        val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        runCatching {
            val component = ComponentName(context, VpnWatchdogJobService::class.java)
            val job = JobInfo.Builder(WATCHDOG_JOB_ID, component)
                .setPeriodic(WATCHDOG_INTERVAL_MS)
                .setPersisted(true)
                .build()
            js.schedule(job)
        }
    }

    fun scheduleFastRecovery(context: Context) {
        val appContext = context.applicationContext
        scheduleAlarmWatchdog(appContext, FAST_RECOVERY_DELAY_MS, RECOVERY_REQUEST_CODE)
    }

    fun cancelWatchdog(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (am != null) {
            runCatching { am.cancel(buildWatchdogPendingIntent(appContext, WATCHDOG_REQUEST_CODE)) }
            runCatching { am.cancel(buildWatchdogPendingIntent(appContext, RECOVERY_REQUEST_CODE)) }
        }
        val js = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        runCatching { js?.cancel(WATCHDOG_JOB_ID) }
    }

    fun ensureVpnRunningIfDesired(context: Context) {
        val appContext = context.applicationContext
        recordWatchdogHeartbeat(appContext)
        if (!isShieldDesired(appContext)) return
        scheduleWatchdog(appContext)
        if (VpnStatusManager.state.value.isRunning) return
        val needsAuth = runCatching { VpnService.prepare(appContext) != null }.getOrDefault(true)
        if (needsAuth) return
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
