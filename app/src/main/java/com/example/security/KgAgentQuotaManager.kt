package com.example.security

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import java.util.Calendar
import java.util.Locale
import kotlin.math.max

data class KgAgentQuotaSnapshot(
    val dateKey: String = "",
    val dailyLimitBytes: Long = KgAgentQuotaManager.DEFAULT_DAILY_LIMIT_BYTES,
    val todayOsDeltaBytes: Long = 0L,
    val todayBlockedBytes: Long = 0L,
    val killsToday: Int = 0,
    val lastKillTimestampMs: Long = 0L,
    val isExceeded: Boolean = false,
) {
    val peakTrackedBytes: Long
        get() = max(todayOsDeltaBytes, todayBlockedBytes)

    val progressFraction: Float
        get() = KgAgentQuotaManager.computeProgressFraction(
            limitBytes = dailyLimitBytes,
            osDeltaBytes = todayOsDeltaBytes,
            blockedBytes = todayBlockedBytes,
        )
}

/**
 * Tracks daily KG Agent / Knox Guard background network activity (both OS UID TrafficStats
 * deltas and intercepted TUN packet bytes), automatically kills cached background processes
 * via [ActivityManager.killBackgroundProcesses] when the configured daily threshold is
 * exceeded, and notifies the user with a one-tap shortcut to Android App Info for manual
 * Force Stop & native Background Data restriction.
 */
class KgAgentQuotaManager(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getDailyLimitBytes(): Long = synchronized(lock) {
        prefs.getLong(KEY_DAILY_LIMIT_BYTES, DEFAULT_DAILY_LIMIT_BYTES)
    }

    fun setDailyLimitBytes(limitBytes: Long, nowMs: Long = System.currentTimeMillis()): KgAgentQuotaSnapshot =
        synchronized(lock) {
            rollOverDayIfNeededLocked(nowMs)
            prefs.edit().putLong(KEY_DAILY_LIMIT_BYTES, limitBytes).apply()
            buildSnapshotLocked(nowMs)
        }

    fun recordBlockedBytes(bytes: Long, nowMs: Long = System.currentTimeMillis()): KgAgentQuotaSnapshot =
        synchronized(lock) {
            rollOverDayIfNeededLocked(nowMs)
            if (bytes > 0L) {
                val updated = prefs.getLong(KEY_TODAY_BLOCKED_BYTES, 0L) + bytes
                prefs.edit().putLong(KEY_TODAY_BLOCKED_BYTES, updated).apply()
            }
            buildSnapshotLocked(nowMs)
        }

    /**
     * Samples current OS UID TrafficStats for all installed KG Agent packages, deduplicating
     * by UID so shared-UID packages are never double-counted. The first observation initializes
     * the baseline with zero delta so historical lifetime bytes are not attributed to today.
     */
    fun sampleInstalledKgAgentTraffic(
        candidatePackages: Collection<String> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        recordDelta: Boolean = true,
    ): KgAgentQuotaSnapshot = synchronized(lock) {
        rollOverDayIfNeededLocked(nowMs)
        val pm = context.packageManager
        val allPackages = (findInstalledKgAgentPackages(context, candidatePackages)).toSet()
        val uids = HashSet<Int>()
        for (pkg in allPackages) {
            val uid = runCatching { pm.getApplicationInfo(pkg, 0).uid }.getOrNull() ?: continue
            if (uid >= 0) uids.add(uid)
        }

        if (uids.isNotEmpty()) {
            var addedDelta = 0L
            val editor = prefs.edit()
            for (uid in uids) {
                val rx = TrafficStats.getUidRxBytes(uid)
                val tx = TrafficStats.getUidTxBytes(uid)
                if (rx == TrafficStats.UNSUPPORTED.toLong() && tx == TrafficStats.UNSUPPORTED.toLong()) {
                    continue
                }
                val safeRx = if (rx > 0L) rx else 0L
                val safeTx = if (tx > 0L) tx else 0L
                val currentTotal = safeRx + safeTx
                val baselineKey = "$KEY_UID_BASELINE_PREFIX$uid"
                val hasBaseline = prefs.contains(baselineKey)
                val previous = if (hasBaseline) prefs.getLong(baselineKey, -1L) else -1L
                if (recordDelta) {
                    addedDelta += computePositiveDelta(previous, currentTotal)
                }
                editor.putLong(baselineKey, currentTotal)
            }
            if (recordDelta && addedDelta > 0L) {
                val updatedOs = prefs.getLong(KEY_TODAY_OS_DELTA_BYTES, 0L) + addedDelta
                editor.putLong(KEY_TODAY_OS_DELTA_BYTES, updatedOs)
            }
            editor.apply()
        }

        buildSnapshotLocked(nowMs)
    }

    fun recordAutoKill(nowMs: Long = System.currentTimeMillis()): KgAgentQuotaSnapshot =
        synchronized(lock) {
            rollOverDayIfNeededLocked(nowMs)
            val kills = prefs.getInt(KEY_KILLS_TODAY, 0) + 1
            prefs.edit()
                .putInt(KEY_KILLS_TODAY, kills)
                .putLong(KEY_LAST_KILL_MS, nowMs)
                .apply()
            buildSnapshotLocked(nowMs)
        }

    fun resetToday(nowMs: Long = System.currentTimeMillis()): KgAgentQuotaSnapshot =
        synchronized(lock) {
            val today = dateKeyFor(nowMs)
            prefs.edit()
                .putString(KEY_DATE_KEY, today)
                .putLong(KEY_TODAY_OS_DELTA_BYTES, 0L)
                .putLong(KEY_TODAY_BLOCKED_BYTES, 0L)
                .putInt(KEY_KILLS_TODAY, 0)
                .putLong(KEY_LAST_KILL_MS, 0L)
                .apply()
            buildSnapshotLocked(nowMs)
        }

    fun snapshot(nowMs: Long = System.currentTimeMillis()): KgAgentQuotaSnapshot =
        synchronized(lock) {
            rollOverDayIfNeededLocked(nowMs)
            buildSnapshotLocked(nowMs)
        }

    private fun rollOverDayIfNeededLocked(nowMs: Long) {
        val today = dateKeyFor(nowMs)
        val storedDay = prefs.getString(KEY_DATE_KEY, null)
        if (storedDay != today) {
            prefs.edit()
                .putString(KEY_DATE_KEY, today)
                .putLong(KEY_TODAY_OS_DELTA_BYTES, 0L)
                .putLong(KEY_TODAY_BLOCKED_BYTES, 0L)
                .putInt(KEY_KILLS_TODAY, 0)
                .putLong(KEY_LAST_KILL_MS, 0L)
                .apply()
        }
    }

    private fun buildSnapshotLocked(nowMs: Long): KgAgentQuotaSnapshot {
        val today = prefs.getString(KEY_DATE_KEY, null) ?: dateKeyFor(nowMs)
        val limit = prefs.getLong(KEY_DAILY_LIMIT_BYTES, DEFAULT_DAILY_LIMIT_BYTES)
        val osDelta = prefs.getLong(KEY_TODAY_OS_DELTA_BYTES, 0L)
        val blocked = prefs.getLong(KEY_TODAY_BLOCKED_BYTES, 0L)
        val kills = prefs.getInt(KEY_KILLS_TODAY, 0)
        val lastKill = prefs.getLong(KEY_LAST_KILL_MS, 0L)
        return KgAgentQuotaSnapshot(
            dateKey = today,
            dailyLimitBytes = limit,
            todayOsDeltaBytes = osDelta,
            todayBlockedBytes = blocked,
            killsToday = kills,
            lastKillTimestampMs = lastKill,
            isExceeded = isLimitExceeded(limit, osDelta, blocked),
        )
    }

    companion object {
        private val lock = Any()

        private const val PREFS_NAME = "netswitch_kg_quota_prefs"
        private const val KEY_DATE_KEY = "quota_date_key"
        private const val KEY_DAILY_LIMIT_BYTES = "daily_limit_bytes"
        private const val KEY_TODAY_OS_DELTA_BYTES = "today_os_delta_bytes"
        private const val KEY_TODAY_BLOCKED_BYTES = "today_blocked_bytes"
        private const val KEY_KILLS_TODAY = "kills_today"
        private const val KEY_LAST_KILL_MS = "last_kill_ms"
        private const val KEY_UID_BASELINE_PREFIX = "uid_baseline_"

        const val ALERT_CHANNEL_ID = "netswitch_kg_alerts"
        const val ALERT_NOTIFICATION_ID = 4209
        const val ACTION_KG_LIMIT_AUTO_STOP = "KG_LIMIT_AUTO_STOP"

        const val LIMIT_OFF = -1L
        const val DEFAULT_DAILY_LIMIT_BYTES = 100L * 1024L // 100 KB
        const val AUTO_STOP_COOLDOWN_MS = 60_000L

        val LIMIT_OPTIONS: List<Long> = listOf(
            0L,
            50L * 1024L,
            100L * 1024L,
            512L * 1024L,
            1024L * 1024L,
            5L * 1024L * 1024L,
            LIMIT_OFF,
        )

        fun dateKeyFor(timestampMs: Long): String {
            val cal = Calendar.getInstance().apply { timeInMillis = timestampMs }
            return String.format(
                Locale.US,
                "%04d-%02d-%02d",
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH),
            )
        }

        fun computePositiveDelta(previousSample: Long, currentSample: Long): Long {
            if (previousSample < 0L || currentSample <= 0L) return 0L
            // Device reboot resets TrafficStats counters to 0; skip negative jump safely
            if (currentSample < previousSample) return 0L
            return currentSample - previousSample
        }

        fun isLimitExceeded(
            limitBytes: Long,
            osDeltaBytes: Long,
            blockedBytes: Long,
        ): Boolean {
            if (limitBytes < 0L) return false
            if (limitBytes == 0L) return osDeltaBytes > 0L || blockedBytes > 0L
            return osDeltaBytes >= limitBytes || blockedBytes >= limitBytes
        }

        fun shouldTriggerAutoStop(
            limitBytes: Long,
            osDeltaBytes: Long,
            blockedBytes: Long,
            lastKillMs: Long,
            nowMs: Long,
            cooldownMs: Long = AUTO_STOP_COOLDOWN_MS,
        ): Boolean {
            if (!isLimitExceeded(limitBytes, osDeltaBytes, blockedBytes)) return false
            if (lastKillMs <= 0L) return true
            return nowMs - lastKillMs >= cooldownMs
        }

        fun computeProgressFraction(
            limitBytes: Long,
            osDeltaBytes: Long,
            blockedBytes: Long,
        ): Float {
            if (limitBytes < 0L) return 0f
            val peak = max(osDeltaBytes, blockedBytes)
            if (limitBytes == 0L) return if (peak > 0L) 1f else 0f
            return (peak.toFloat() / limitBytes.toFloat()).coerceIn(0f, 1f)
        }

        fun formatLimitLabel(limitBytes: Long): String = when {
            limitBytes < 0L -> "Off"
            limitBytes == 0L -> "0 KB"
            limitBytes < 1024L * 1024L -> "${limitBytes / 1024L} KB"
            else -> "${limitBytes / (1024L * 1024L)} MB"
        }

        fun formatBytesShort(bytes: Long): String = when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
            else -> String.format(Locale.US, "%.2f MB", bytes / (1024f * 1024f))
        }

        fun findInstalledKgAgentPackages(
            context: Context,
            extraCandidates: Collection<String> = emptyList(),
        ): List<String> {
            val pm = context.packageManager
            val found = LinkedHashSet<String>()

            for (pkg in KgAgentBlocker.CANONICAL_PACKAGES + extraCandidates) {
                if (pkg.isBlank() || !KgAgentBlocker.isKgAgentPackage(pkg)) continue
                val installed = runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess
                if (installed) {
                    found.add(pkg)
                }
            }

            // Scan installed applications in case OEM renamed KG Agent package
            runCatching {
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    PackageManager.MATCH_UNINSTALLED_PACKAGES
                } else {
                    @Suppress("DEPRECATION")
                    PackageManager.GET_UNINSTALLED_PACKAGES
                }
                val installedList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(flags.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstalledApplications(flags)
                }
                installedList.forEach { info ->
                    val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault("")
                    if (KgAgentBlocker.isKgAgent(info.packageName, label)) {
                        found.add(info.packageName)
                    }
                }
            }

            return found.toList()
        }

        fun findInstalledKgAgentPackage(
            context: Context,
            extraCandidates: Collection<String> = emptyList(),
        ): String? = findInstalledKgAgentPackages(context, extraCandidates).firstOrNull()

        fun killBackgroundProcesses(
            context: Context,
            packages: Collection<String>,
        ): Int {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0
            val targets = (KgAgentBlocker.CANONICAL_PACKAGES + packages).distinct()
            var invoked = 0
            for (pkg in targets) {
                if (pkg.isBlank()) continue
                val ok = runCatching {
                    am.killBackgroundProcesses(pkg)
                    true
                }.getOrDefault(false)
                if (ok) invoked++
            }
            return invoked
        }

        fun buildAppInfoIntent(packageName: String): Intent =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        fun ensureAlertChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    ALERT_CHANNEL_ID,
                    "KG Agent Quota Alerts",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Alerts when KG Agent exceeds its daily background data threshold."
                    enableVibration(true)
                }
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                runCatching { nm.createNotificationChannel(channel) }
            }
        }

        fun postLimitExceededNotification(
            context: Context,
            targetPkg: String?,
            osDeltaBytes: Long,
            blockedBytes: Long,
            limitBytes: Long,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            ensureAlertChannel(context)
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPending = PendingIntent.getActivity(
                context,
                4210,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val settingsPending = targetPkg?.let { pkg ->
                PendingIntent.getActivity(
                    context,
                    4211,
                    buildAppInfoIntent(pkg),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }

            val limitLabel = formatLimitLabel(limitBytes)
            val osLabel = formatBytesShort(osDeltaBytes)
            val blockedLabel = formatBytesShort(blockedBytes)

            val builder = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_netswitch)
                .setContentTitle("KG Agent daily limit exceeded ($limitLabel)")
                .setContentText("Background processes killed. OS: $osLabel • Blocked: $blockedLabel")
                .setStyle(
                    NotificationCompat.BigTextStyle().bigText(
                        "KG Agent crossed your $limitLabel daily guard (OS BG: $osLabel, Blocked attempts: $blockedLabel). " +
                            "NetSwitch killed its cached background processes and kept all packets rejected. " +
                            if (targetPkg != null) {
                                "Tap 'Force Stop in Settings' to restrict it further."
                            } else {
                                "Open Android Settings to force-stop it if installed."
                            },
                    ),
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(settingsPending ?: openAppPending)

            if (settingsPending != null) {
                builder.addAction(0, "Force Stop in Settings", settingsPending)
            }

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            runCatching { nm.notify(ALERT_NOTIFICATION_ID, builder.build()) }
        }
    }
}
