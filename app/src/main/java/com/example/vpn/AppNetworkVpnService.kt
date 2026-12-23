package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AppRuleEntity
import com.example.data.DeviceNetworkState
import com.example.data.NetSwitchDatabase
import com.example.data.NetworkMonitor
import com.example.data.RulesRepository
import com.example.data.TrafficEventEntity
import com.example.security.KgAgentBlocker
import com.example.security.KgAgentQuotaManager
import com.example.security.KgAgentQuotaSnapshot
import com.example.security.SecurityManager
import com.example.tile.NetSwitchTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class AppNetworkVpnService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var quotaMonitorJob: Job? = null
    private var standbyHealthJob: Job? = null
    private val quotaTriggerLock = Any()

    private var tunInterface: ParcelFileDescriptor? = null
    private var forwarder: TunPacketForwarder? = null
    private var lastSignature: String? = null
    private val reloadTrigger = MutableStateFlow(0)
    @Volatile
    private var intentionalStop = false
    private var packageReceiverRegistered = false
    private var standbyReceiverRegistered = false
    @Volatile
    private var cachedInstalledPackages: Set<String> = emptySet()
    @Volatile
    private var cachedSystemPackages: Set<String> = emptySet()

    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var rulesRepository: RulesRepository
    private lateinit var kgQuotaManager: KgAgentQuotaManager

    private val standbyHealthReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intentionalStop || !EnforcementPrefs.isShieldDesired(this@AppNetworkVpnService)) return
            EnforcementPrefs.recordWatchdogHeartbeat(this@AppNetworkVpnService)
            EnforcementPrefs.scheduleWatchdog(this@AppNetworkVpnService)
            if (tunInterface == null || forwarder?.isHealthy() != true) {
                VpnStatusManager.recordSelfHeal()
                lastSignature = null
                reloadTrigger.value += 1
            }
        }
    }

    private val packageChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_PACKAGE_ADDED ||
                action == Intent.ACTION_PACKAGE_REPLACED ||
                action == Intent.ACTION_PACKAGE_REMOVED
            ) {
                val pkg = intent.data?.schemeSpecificPart
                val customHardBlocked = EnforcementPrefs.getCustomHardBlockedPackages(this@AppNetworkVpnService)
                if (!pkg.isNullOrBlank() && KgAgentBlocker.isHardBlockedPackage(pkg, customHardBlocked)) {
                    serviceScope.launch {
                        if (EnforcementPrefs.isKgAgentHardBlockEnabled(this@AppNetworkVpnService)) {
                            rulesRepository.ensureKgAgentHardBlockRules(emptyList(), customHardBlocked)
                        }
                    }
                }
                lastSignature = null
                serviceScope.launch {
                    refreshInstalledPackageCache()
                    reloadTrigger.value += 1
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        networkMonitor = NetworkMonitor.getInstance(this)
        networkMonitor.start()
        val db = NetSwitchDatabase.getInstance(this)
        rulesRepository = RulesRepository(db.appRuleDao(), db.trafficEventDao())
        kgQuotaManager = KgAgentQuotaManager(this)
        KgAgentQuotaManager.ensureAlertChannel(this)
        VpnStatusManager.updateKgAgentQuota(kgQuotaManager.snapshot())
        refreshInstalledPackageCache()
        createNotificationChannel()
        registerPackageReceiver()
        registerStandbyHealthReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRouter(userInitiated = true)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH_NOTIFICATION) {
            if (VpnStatusManager.state.value.isRunning) {
                val rt = VpnStatusManager.state.value
                val count = rt.wifiOnlyCount + rt.mobileOnlyCount + rt.blockedCount
                updateNotification(
                    if (count == 0) "Ready — KG Agent blocked" else "$count custom rules active • Continuous guard",
                )
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_RELOAD_RULES) {
            lastSignature = null
            reloadTrigger.value += 1
            return START_STICKY
        }
        if (intent == null && !EnforcementPrefs.isShieldDesired(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        intentionalStop = false
        EnforcementPrefs.setShieldDesired(this, true)
        EnforcementPrefs.scheduleWatchdog(this)
        EnforcementPrefs.recordWatchdogHeartbeat(this)

        startForegroundCompat("Starting continuous firewall guard...")
        VpnStatusManager.updateServiceRunning(running = true, error = null)
        requestTileRefresh()

        if (monitorJob == null) {
            val db = NetSwitchDatabase.getInstance(this)
            monitorJob = serviceScope.launch {
                if (EnforcementPrefs.isKgAgentHardBlockEnabled(this@AppNetworkVpnService)) {
                    val customHardBlocked = EnforcementPrefs.getCustomHardBlockedPackages(this@AppNetworkVpnService)
                    rulesRepository.ensureKgAgentHardBlockRules(emptyList(), customHardBlocked)
                }
                combine(
                    db.appRuleDao().observeAllRules(),
                    networkMonitor.state,
                    reloadTrigger,
                ) { rules, netState, _ ->
                    rules to netState
                }.collectLatest { (rules, netState) ->
                    reconfigureTunnel(rules, netState)
                }
            }
        } else {
            lastSignature = null
            reloadTrigger.value += 1
        }
        startQuotaMonitorIfNeeded()
        startStandbyHealthMonitorIfNeeded()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!intentionalStop && EnforcementPrefs.isShieldDesired(this)) {
            EnforcementPrefs.scheduleFastRecovery(this)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onRevoke() {
        stopRouter(userInitiated = true)
        super.onRevoke()
    }

    override fun onDestroy() {
        unregisterPackageReceiver()
        unregisterStandbyHealthReceiver()
        teardownTunnel()
        monitorJob?.cancel()
        monitorJob = null
        quotaMonitorJob?.cancel()
        quotaMonitorJob = null
        standbyHealthJob?.cancel()
        standbyHealthJob = null
        serviceScope.cancel()
        VpnStatusManager.updateServiceRunning(running = false)
        requestTileRefresh()
        if (!intentionalStop && EnforcementPrefs.isShieldDesired(this)) {
            EnforcementPrefs.scheduleFastRecovery(this)
        }
        super.onDestroy()
    }

    private fun stopRouter(userInitiated: Boolean) {
        intentionalStop = true
        if (userInitiated) {
            EnforcementPrefs.setShieldDesired(this, false)
            EnforcementPrefs.cancelWatchdog(this)
        }
        quotaMonitorJob?.cancel()
        quotaMonitorJob = null
        standbyHealthJob?.cancel()
        standbyHealthJob = null
        teardownTunnel()
        VpnStatusManager.updateServiceRunning(running = false)
        requestTileRefresh()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun reconfigureTunnel(
        rules: List<AppRuleEntity>,
        netState: DeviceNetworkState,
    ) {
        if (cachedInstalledPackages.isEmpty()) {
            refreshInstalledPackageCache()
        }
        val forceBlockKgAgent = EnforcementPrefs.isKgAgentHardBlockEnabled(this)
        val customHardBlocked = EnforcementPrefs.getCustomHardBlockedPackages(this)
        val isWhitelistMode = EnforcementPrefs.isWhitelistMode(this)
        val blockUnlistedSystemOnMobile = EnforcementPrefs.isBlockUnlistedSystemOnMobileEnabled(this)
        val capturedTargets = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = netState,
            forceBlockKgAgent = forceBlockKgAgent,
            customHardBlockedPackages = customHardBlocked,
            isWhitelistMode = isWhitelistMode,
            installedPackages = cachedInstalledPackages,
            systemPackages = cachedSystemPackages,
            blockUnlistedSystemOnMobile = blockUnlistedSystemOnMobile,
        )
        val cellularAvailable = netState.cellularNetworkHandle != null
        VpnStatusManager.updateRuleSummary(
            rules = rules,
            capturedCount = capturedTargets.size,
            cellularAvailable = cellularAvailable,
        )

        val signature = buildString {
            append(forceBlockKgAgent).append('|')
            append(isWhitelistMode).append('|')
            append(blockUnlistedSystemOnMobile).append('|')
            append(customHardBlocked.sorted().joinToString(",")).append('|')
            append(netState.wifiConnected).append('|')
            append(netState.cellularNetworkHandle?.toString() ?: "none").append('|')
            capturedTargets.forEach {
                append(it.packageName)
                    .append(':')
                    .append(it.disposition.name)
                    .append(':')
                    .append(it.allowLan)
                    .append(':')
                    .append(it.isHardBlockedKgAgent)
                    .append(';')
            }
        }
        if (signature == lastSignature && tunInterface != null && forwarder?.isHealthy() == true) {
            applyUnderlyingNetworks(netState)
            return
        }
        lastSignature = signature

        teardownTunnel()

        var established: ParcelFileDescriptor? = null
        var attempt = 0
        while (established == null && attempt < 3 && !intentionalStop) {
            val builder = createTunnelBuilder(capturedTargets, includeIpv6 = true)
            established = try {
                builder.establish()
            } catch (_: Exception) {
                null
            }
            if (established == null) {
                val ipv4Builder = createTunnelBuilder(capturedTargets, includeIpv6 = false)
                established = try {
                    ipv4Builder.establish()
                } catch (e: Exception) {
                    VpnStatusManager.updateServiceRunning(running = false, error = e.message)
                    null
                }
            }
            if (established == null) {
                attempt++
                if (attempt < 3) delay(700L * attempt)
            }
        }

        if (established == null) {
            val needsAuth = VpnService.prepare(this) != null
            VpnStatusManager.updateServiceRunning(
                running = false,
                error = if (needsAuth) "VPN authorization required" else "Tunnel busy — retrying",
            )
            if (needsAuth) {
                stopSelf()
            } else if (!intentionalStop && EnforcementPrefs.isShieldDesired(this)) {
                EnforcementPrefs.scheduleFastRecovery(this)
            }
            return
        }

        tunInterface = established
        VpnStatusManager.updateServiceRunning(running = true, error = null)
        applyUnderlyingNetworks(netState)
        val newForwarder = TunPacketForwarder(
            vpnService = this,
            tunFd = established,
            capturedTargets = capturedTargets,
            cellularNetwork = netState.cellularNetworkHandle,
            onEvent = { event ->
                serviceScope.launch {
                    rulesRepository.recordTrafficEvent(event)
                }
            },
            onReaderDied = {
                if (!intentionalStop && EnforcementPrefs.isShieldDesired(this@AppNetworkVpnService)) {
                    serviceScope.launch {
                        VpnStatusManager.recordSelfHeal()
                        delay(500L)
                        lastSignature = null
                        reloadTrigger.value += 1
                    }
                }
            },
            onKgAgentPacketBlocked = { pkg, bytes ->
                if (networkMonitor.state.value.isOnline) {
                    serviceScope.launch {
                        val snap = kgQuotaManager.recordBlockedBytes(bytes)
                        VpnStatusManager.updateKgAgentQuota(snap)
                        evaluateKgQuotaEnforcement(snap, triggerPackage = pkg)
                    }
                }
            },
            isOnlineProvider = { networkMonitor.state.value.isOnline },
        )
        forwarder = newForwarder
        newForwarder.start()

        val summary = buildNotificationSummary(rules, capturedTargets.size, forceBlockKgAgent)
        updateNotification(summary)
    }

    private fun createTunnelBuilder(
        capturedTargets: List<CapturedAppTarget>,
        includeIpv6: Boolean,
    ): Builder {
        // Note: intentionally omit allowBypass() so apps cannot call bindProcessToNetwork()
        // to circumvent firewall rules. Only explicit user BYPASS_VPN toggles exclude an app.
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(1500)
            .addAddress("10.215.173.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        if (includeIpv6) {
            builder
                .addAddress("fd10:215:173::1", 126)
                .addRoute("::", 0)
                .addDnsServer("2606:4700:4700::1111")
                .addDnsServer("2001:4860:4860::8888")
        }

        var addedCount = 0
        for (target in capturedTargets) {
            try {
                packageManager.getPackageInfo(target.packageName, 0)
                builder.addAllowedApplication(target.packageName)
                addedCount++
            } catch (_: PackageManager.NameNotFoundException) {
            }
        }
        if (addedCount == 0) {
            // Keep tunnel idle without intercepting unrelated apps
            runCatching { builder.addAllowedApplication(packageName) }
        }
        return builder
    }

    private fun registerPackageReceiver() {
        if (packageReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(
            this,
            packageChangeReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        packageReceiverRegistered = true
    }

    private fun unregisterPackageReceiver() {
        if (!packageReceiverRegistered) return
        runCatching { unregisterReceiver(packageChangeReceiver) }
        packageReceiverRegistered = false
    }

    private fun registerStandbyHealthReceiver() {
        if (standbyReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            }
        }
        ContextCompat.registerReceiver(
            this,
            standbyHealthReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        standbyReceiverRegistered = true
    }

    private fun unregisterStandbyHealthReceiver() {
        if (!standbyReceiverRegistered) return
        runCatching { unregisterReceiver(standbyHealthReceiver) }
        standbyReceiverRegistered = false
    }

    private fun applyUnderlyingNetworks(netState: DeviceNetworkState) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            val active = listOfNotNull(netState.wifiNetworkHandle, netState.cellularNetworkHandle)
            runCatching {
                setUnderlyingNetworks(if (active.isEmpty()) null else active.toTypedArray())
            }
        }
    }

    private fun refreshInstalledPackageCache() {
        runCatching {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                PackageManager.MATCH_UNINSTALLED_PACKAGES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_UNINSTALLED_PACKAGES
            }
            val all = packageManager.getInstalledApplications(flags)
                .filter { it.packageName != packageName }
            cachedInstalledPackages = all.map { it.packageName }.toSet()
            cachedSystemPackages = all.filter {
                (it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0 ||
                    it.uid < android.os.Process.FIRST_APPLICATION_UID
            }.map { it.packageName }.toSet()
        }
    }

    private fun startStandbyHealthMonitorIfNeeded() {
        if (standbyHealthJob?.isActive == true) return
        standbyHealthJob = serviceScope.launch {
            while (!intentionalStop) {
                delay(STANDBY_HEALTH_INTERVAL_MS)
                if (!EnforcementPrefs.isShieldDesired(this@AppNetworkVpnService)) continue
                EnforcementPrefs.recordWatchdogHeartbeat(this@AppNetworkVpnService)
                EnforcementPrefs.scheduleWatchdog(this@AppNetworkVpnService)
                if (tunInterface == null || forwarder?.isHealthy() != true) {
                    VpnStatusManager.recordSelfHeal()
                    lastSignature = null
                    reloadTrigger.value += 1
                }
            }
        }
    }

    private fun teardownTunnel() {
        forwarder?.stop()
        forwarder = null
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    private fun startQuotaMonitorIfNeeded() {
        if (quotaMonitorJob?.isActive == true) return
        quotaMonitorJob = serviceScope.launch {
            while (true) {
                runCatching {
                    val online = networkMonitor.state.value.isOnline
                    val snap = kgQuotaManager.sampleInstalledKgAgentTraffic(recordDelta = online)
                    VpnStatusManager.updateKgAgentQuota(snap)
                    if (online) {
                        evaluateKgQuotaEnforcement(snap, triggerPackage = null)
                    }
                }
                delay(QUOTA_SAMPLE_INTERVAL_MS)
            }
        }
    }

    private suspend fun evaluateKgQuotaEnforcement(
        snapshot: KgAgentQuotaSnapshot,
        triggerPackage: String?,
    ) {
        val now = System.currentTimeMillis()
        val updatedSnapshot: KgAgentQuotaSnapshot?
        val installedKg: List<String>
        synchronized(quotaTriggerLock) {
            val latest = kgQuotaManager.snapshot(now)
            if (!KgAgentQuotaManager.shouldTriggerAutoStop(
                    limitBytes = latest.dailyLimitBytes,
                    osDeltaBytes = latest.todayOsDeltaBytes,
                    blockedBytes = latest.todayBlockedBytes,
                    lastKillMs = latest.lastKillTimestampMs,
                    nowMs = now,
                )
            ) {
                return
            }
            installedKg = KgAgentQuotaManager.findInstalledKgAgentPackages(
                context = this,
                extraCandidates = listOfNotNull(triggerPackage),
            )
            KgAgentQuotaManager.killBackgroundProcesses(this, installedKg)
            updatedSnapshot = kgQuotaManager.recordAutoKill(now)
        }

        val finalSnap = updatedSnapshot ?: snapshot
        VpnStatusManager.updateKgAgentQuota(finalSnap)

        if (EnforcementPrefs.isKgAgentHardBlockEnabled(this)) {
            val customHardBlocked = EnforcementPrefs.getCustomHardBlockedPackages(this)
            rulesRepository.ensureKgAgentHardBlockRules(emptyList(), customHardBlocked)
        }

        val targetPkg = installedKg.firstOrNull()
        KgAgentQuotaManager.postLimitExceededNotification(
            context = this,
            targetPkg = targetPkg,
            osDeltaBytes = finalSnap.todayOsDeltaBytes,
            blockedBytes = finalSnap.todayBlockedBytes,
            limitBytes = finalSnap.dailyLimitBytes,
        )

        rulesRepository.recordTrafficEvent(
            TrafficEventEntity(
                packageName = targetPkg ?: KgAgentBlocker.CANONICAL_PACKAGES.first(),
                appName = targetPkg?.let { KgAgentBlocker.displayNameFor(it) } ?: "KG Agent",
                action = KgAgentQuotaManager.ACTION_KG_LIMIT_AUTO_STOP,
                protocol = "QUOTA",
                destination = "Daily limit ${KgAgentQuotaManager.formatLimitLabel(finalSnap.dailyLimitBytes)}",
                bytes = finalSnap.peakTrackedBytes,
                timestamp = now,
            ),
        )
    }

    private fun startForegroundCompat(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotificationSummary(
        rules: List<AppRuleEntity>,
        enforcedNow: Int,
        kgAgentBlocked: Boolean,
    ): String {
        val customCount = rules.size
        val kgSuffix = if (kgAgentBlocked) " • KG Agent blocked" else ""
        return if (customCount == 0) {
            "Ready — continuous guard$kgSuffix"
        } else {
            "$customCount rule${if (customCount == 1) "" else "s"} • $enforcedNow active$kgSuffix"
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hasFirewallPassword = SecurityManager(this).hasFirewallPassword()
        val pausePending = if (hasFirewallPassword) {
            val unlockPauseIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_REQUEST_PAUSE_VPN, true)
            }
            PendingIntent.getActivity(
                this,
                102,
                unlockPauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            val stopIntent = Intent(this, AppNetworkVpnService::class.java).apply {
                action = ACTION_STOP
            }
            PendingIntent.getService(
                this,
                101,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_netswitch)
            .setContentTitle(getString(R.string.vpn_notification_title))
            .setContentText(contentText)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.vpn_action_stop), pausePending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.vpn_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.vpn_notification_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun requestTileRefresh() {
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, NetSwitchTileService::class.java),
            )
        }
    }

    companion object {
        const val CHANNEL_ID = "netswitch_vpn_channel"
        const val NOTIFICATION_ID = 4201
        const val ACTION_START = "com.example.vpn.ACTION_START"
        const val ACTION_STOP = "com.example.vpn.ACTION_STOP"
        const val ACTION_REFRESH_NOTIFICATION = "com.example.vpn.ACTION_REFRESH_NOTIFICATION"
        const val ACTION_RELOAD_RULES = "com.example.vpn.ACTION_RELOAD_RULES"
        private const val QUOTA_SAMPLE_INTERVAL_MS = 15_000L
        private const val STANDBY_HEALTH_INTERVAL_MS = 60_000L

        fun startService(context: Context) {
            EnforcementPrefs.setShieldDesired(context, true)
            val intent = Intent(context, AppNetworkVpnService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopService(context: Context) {
            EnforcementPrefs.setShieldDesired(context, false)
            EnforcementPrefs.cancelWatchdog(context)
            val intent = Intent(context, AppNetworkVpnService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun reloadRulesIfRunning(context: Context) {
            if (!VpnStatusManager.state.value.isRunning) return
            val intent = Intent(context, AppNetworkVpnService::class.java).apply {
                action = ACTION_RELOAD_RULES
            }
            runCatching { context.startService(intent) }
        }

        fun refreshNotificationIfRunning(context: Context) {
            if (!VpnStatusManager.state.value.isRunning) return
            val intent = Intent(context, AppNetworkVpnService::class.java).apply {
                action = ACTION_REFRESH_NOTIFICATION
            }
            runCatching { context.startService(intent) }
        }
    }
}
