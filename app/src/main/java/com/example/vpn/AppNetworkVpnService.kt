package com.example.vpn

import android.Manifest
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
import com.example.data.ActiveTransport
import com.example.data.AppRuleEntity
import com.example.data.DeviceNetworkState
import com.example.data.NetSwitchDatabase
import com.example.data.NetworkMode
import com.example.data.NetworkMonitor
import com.example.data.RulesRepository
import com.example.data.TrafficEventEntity
import com.example.privacy.DohDnsResolver
import com.example.privacy.DomainBlocklistMatcher
import com.example.privacy.EmbeddedTorController
import com.example.privacy.ModuleStatus
import com.example.privacy.PrivacyConfig
import com.example.privacy.PrivacyStatusManager
import com.example.privacy.PrivacyValidators
import com.example.privacy.ProxyAppDetector
import com.example.privacy.Socks5ProxyClient
import com.example.security.IpBlocklistMatcher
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AppNetworkVpnService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var quotaMonitorJob: Job? = null
    private var standbyHealthJob: Job? = null
    private val quotaTriggerLock = Any()
    private val tunnelLock = Any()

    @Volatile
    private var tunInterface: ParcelFileDescriptor? = null
    @Volatile
    private var forwarder: TunPacketForwarder? = null
    @Volatile
    private var lastSignature: String? = null
    @Volatile
    private var lastPrivacyProbeSignature: String? = null
    private val reloadTrigger = MutableStateFlow(0)
    @Volatile
    private var intentionalStop = false
    private var packageReceiverRegistered = false
    private var standbyReceiverRegistered = false
    private var screenOffDebounceJob: Job? = null
    @Volatile
    private var isScreenInteractive = true
    @Volatile
    private var cachedInstalledPackages: Set<String> = emptySet()
    @Volatile
    private var cachedSystemPackages: Set<String> = emptySet()
    @Volatile
    private var verifiedTorProxy: SocksProxyTarget? = null
    @Volatile
    private var verifiedI2pProxy: SocksProxyTarget? = null
    private var proxyProbeJob: Job? = null

    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var rulesRepository: RulesRepository
    private lateinit var kgQuotaManager: KgAgentQuotaManager

    private val standbyHealthReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (intentionalStop || !EnforcementPrefs.isShieldDesired(this@AppNetworkVpnService)) return
            when (action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    if (EnforcementPrefs.isScreenOffLockdownEnabled(this@AppNetworkVpnService)) {
                        screenOffDebounceJob?.cancel()
                        screenOffDebounceJob = serviceScope.launch {
                            delay(SCREEN_OFF_DEBOUNCE_MS)
                            if (!isScreenInteractive) {
                                lastSignature = null
                                reloadTrigger.update { it + 1 }
                            }
                        }
                    }
                    return
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenOffDebounceJob?.cancel()
                    val wasOff = !isScreenInteractive
                    isScreenInteractive = true
                    if (wasOff && EnforcementPrefs.isScreenOffLockdownEnabled(this@AppNetworkVpnService)) {
                        lastSignature = null
                        reloadTrigger.update { it + 1 }
                    }
                }
            }
            val now = System.currentTimeMillis()
            EnforcementPrefs.recordWatchdogHeartbeat(this@AppNetworkVpnService, now)
            VpnStatusManager.updateWatchdogHeartbeat(now)
            EnforcementPrefs.scheduleWatchdog(this@AppNetworkVpnService)
            if (tunInterface == null || forwarder?.isHealthy() != true) {
                VpnStatusManager.recordSelfHeal(now)
                lastSignature = null
                reloadTrigger.update { it + 1 }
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
                val isReplacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                val customHardBlocked = EnforcementPrefs.getCustomHardBlockedPackages(this@AppNetworkVpnService)
                if (!pkg.isNullOrBlank() && KgAgentBlocker.isHardBlockedPackage(pkg, customHardBlocked)) {
                    serviceScope.launch {
                        runCatching {
                            if (EnforcementPrefs.isKgAgentHardBlockEnabled(this@AppNetworkVpnService)) {
                                rulesRepository.ensureKgAgentHardBlockRules(emptyList(), customHardBlocked)
                            }
                        }
                    }
                } else if (action == Intent.ACTION_PACKAGE_ADDED &&
                    !isReplacing &&
                    !pkg.isNullOrBlank() &&
                    pkg != packageName &&
                    EnforcementPrefs.isAutoBlockNewAppsEnabled(this@AppNetworkVpnService)
                ) {
                    serviceScope.launch {
                        runCatching { autoBlockNewlyInstalledApp(pkg) }
                    }
                }
                lastSignature = null
                serviceScope.launch {
                    refreshInstalledPackageCache()
                    reloadTrigger.update { it + 1 }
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
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        isScreenInteractive = pm?.isInteractive ?: true
        VpnStatusManager.updateWatchdogHeartbeat(EnforcementPrefs.getLastWatchdogHeartbeat(this))
        serviceScope.launch { refreshInstalledPackageCache() }
        createNotificationChannel()
        registerPackageReceiver()
        registerStandbyHealthReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRouter(userInitiated = true)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH_NOTIFICATION && monitorJob != null) {
            if (VpnStatusManager.state.value.isRunning) {
                val rt = VpnStatusManager.state.value
                val count = rt.wifiOnlyCount + rt.mobileOnlyCount + rt.blockedCount
                updateNotification(
                    if (count == 0) "Ready — KG Agent blocked" else "$count custom rules active • Continuous guard",
                )
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_RELOAD_RULES && monitorJob != null) {
            lastSignature = null
            reloadTrigger.update { it + 1 }
            return START_STICKY
        }
        if (intent == null && !EnforcementPrefs.isShieldDesired(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        intentionalStop = false
        EnforcementPrefs.setShieldDesired(this, true)
        EnforcementPrefs.scheduleWatchdog(this)
        val now = System.currentTimeMillis()
        EnforcementPrefs.recordWatchdogHeartbeat(this, now)
        VpnStatusManager.updateWatchdogHeartbeat(now)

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
                    try {
                        reconfigureTunnel(rules, netState)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        VpnStatusManager.updateServiceRunning(
                            running = tunInterface != null,
                            error = e.message ?: "Tunnel reconfiguration error — retrying",
                        )
                        if (!intentionalStop && EnforcementPrefs.isShieldDesired(this@AppNetworkVpnService)) {
                            EnforcementPrefs.scheduleFastRecovery(this@AppNetworkVpnService)
                        }
                    }
                }
            }
        } else {
            lastSignature = null
            reloadTrigger.update { it + 1 }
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
        val wasIntentional = intentionalStop
        intentionalStop = true
        unregisterPackageReceiver()
        unregisterStandbyHealthReceiver()
        teardownTunnel()
        monitorJob?.cancel()
        monitorJob = null
        quotaMonitorJob?.cancel()
        quotaMonitorJob = null
        standbyHealthJob?.cancel()
        standbyHealthJob = null
        screenOffDebounceJob?.cancel()
        screenOffDebounceJob = null
        proxyProbeJob?.cancel()
        proxyProbeJob = null
        lastPrivacyProbeSignature = null
        verifiedTorProxy = null
        verifiedI2pProxy = null
        EmbeddedTorController.stop()
        serviceScope.cancel()
        PrivacyStatusManager.markServiceStopped()
        VpnStatusManager.updateServiceRunning(running = false)
        requestTileRefresh()
        if (!wasIntentional && EnforcementPrefs.isShieldDesired(this)) {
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
        proxyProbeJob?.cancel()
        proxyProbeJob = null
        lastPrivacyProbeSignature = null
        verifiedTorProxy = null
        verifiedI2pProxy = null
        EmbeddedTorController.stop()
        teardownTunnel()
        PrivacyStatusManager.markServiceStopped()
        VpnStatusManager.updateServiceRunning(running = false)
        requestTileRefresh()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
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
        val panicFreezeActive = EnforcementPrefs.isPanicFreezeActive(this)
        val panicFreezeExcluded = EnforcementPrefs.getPanicFreezeExcludedPackages(this)
        val screenOffLockdownEnabled = EnforcementPrefs.isScreenOffLockdownEnabled(this)
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        isScreenInteractive = pm?.isInteractive ?: isScreenInteractive
        val screenOffActive = screenOffLockdownEnabled && !isScreenInteractive
        val blockedIpEntries = EnforcementPrefs.getBlockedIpEntries(this)
        val ipMatcher = IpBlocklistMatcher(blockedIpEntries)
        val privacyConfig = EnforcementPrefs.getPrivacyConfig(this)
        val validDohUrl = privacyConfig.dnsEnabled && PrivacyValidators.validateDohUrl(privacyConfig.activeDohUrl) == null
        updatePrivacyStatusAndProbe(privacyConfig)
        val hardBlockedSet = if (forceBlockKgAgent) {
            KgAgentBlocker.CANONICAL_PACKAGES + customHardBlocked
        } else {
            emptySet()
        }
        val hardBlockedLower = hardBlockedSet.map { it.trim().lowercase() }.toSet()
        val effectivePanicExcluded = panicFreezeExcluded.filterNot { pkg ->
            val rule = rules.firstOrNull { it.packageName.equals(pkg, ignoreCase = true) }
            pkg.trim().lowercase() in hardBlockedLower ||
                (forceBlockKgAgent && KgAgentBlocker.isHardBlocked(pkg, rule?.appName.orEmpty(), customHardBlocked))
        }.toSet()
        VpnStatusManager.updatePowerGuardFlags(
            panicFreezeActive = panicFreezeActive,
            screenOffLockdownActive = screenOffActive,
            panicFreezeExcludedCount = effectivePanicExcluded.size,
        )

        val excludedProxyPackages = buildExcludedProxyPackages(privacyConfig)
        val filteredInstalled = if (excludedProxyPackages.isEmpty()) {
            cachedInstalledPackages
        } else {
            cachedInstalledPackages - excludedProxyPackages
        }

        val enforcePrivacyEngine = validDohUrl || privacyConfig.torEnabled || privacyConfig.i2pEnabled
        val blockSystemOnMobileActive = blockUnlistedSystemOnMobile && !netState.wifiConnected
        val useDisallowedMode = VpnStatusManager.shouldUseDisallowedCaptureMode(
            isWhitelistMode = isWhitelistMode,
            panicFreezeActive = panicFreezeActive,
            screenOffLockdownActive = screenOffActive,
            enforceIpBlocklist = !ipMatcher.isEmpty(),
            enforcePrivacyEngine = enforcePrivacyEngine,
            enforceBlockUnlistedSystemOnMobile = blockSystemOnMobileActive,
        )
        val bypassedPackages = if (panicFreezeActive) {
            if (!enforcePrivacyEngine && ipMatcher.isEmpty()) {
                effectivePanicExcluded
            } else {
                // Keep privacy/IP-blocklist enforcement active on excluded apps unless they explicitly bypass VPN
                val excludedLower = effectivePanicExcluded.map { it.lowercase() }.toSet()
                rules.filter { rule ->
                    rule.bypassVpn && rule.packageName.lowercase() in excludedLower
                }.map { it.packageName }.toSet()
            }
        } else {
            rules.filter { rule ->
                rule.bypassVpn &&
                    !(forceBlockKgAgent && KgAgentBlocker.isHardBlocked(rule.packageName, rule.appName, customHardBlocked)) &&
                    rule.packageName !in hardBlockedSet
            }.map { it.packageName }.toSet()
        }

        val capturedTargets = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = netState,
            forceBlockKgAgent = forceBlockKgAgent,
            customHardBlockedPackages = customHardBlocked,
            isWhitelistMode = isWhitelistMode,
            installedPackages = filteredInstalled,
            systemPackages = cachedSystemPackages,
            blockUnlistedSystemOnMobile = blockUnlistedSystemOnMobile,
            panicFreezeActive = panicFreezeActive,
            panicFreezeExcludedPackages = effectivePanicExcluded,
            screenOffLockdown = screenOffLockdownEnabled,
            isScreenOff = !isScreenInteractive,
            enforceIpBlocklist = !ipMatcher.isEmpty(),
            enforcePrivacyEngine = enforcePrivacyEngine,
        ).filterNot { it.packageName in excludedProxyPackages }
        val cellularAvailable = netState.cellularNetworkHandle != null
        VpnStatusManager.updateRuleSummary(
            rules = rules,
            capturedCount = capturedTargets.size,
            cellularAvailable = cellularAvailable,
        )

        val signature = buildString {
            append(useDisallowedMode).append('|')
            append(bypassedPackages.sorted().joinToString(",")).append('|')
            append(excludedProxyPackages.sorted().joinToString(",")).append('|')
            append(effectivePanicExcluded.sorted().joinToString(",")).append('|')
            append(forceBlockKgAgent).append('|')
            append(isWhitelistMode).append('|')
            append(blockUnlistedSystemOnMobile).append('|')
            append(panicFreezeActive).append('|')
            append(screenOffActive).append('|')
            append(privacyConfig.dnsEnabled).append('|')
            append(privacyConfig.dnsStrictMode).append('|')
            append(privacyConfig.proxyStrictMode).append('|')
            append(privacyConfig.blockLeakBypasses).append('|')
            append(privacyConfig.blockedDomains.sorted().joinToString(",")).append('|')
            append(privacyConfig.activeDohUrl).append('|')
            append(privacyConfig.torEnabled).append('|')
            append(privacyConfig.torUseBuiltIn).append('|')
            append(privacyConfig.torHost).append(':').append(privacyConfig.torPort).append('|')
            append(privacyConfig.i2pEnabled).append('|')
            append(privacyConfig.i2pHost).append(':').append(privacyConfig.i2pPort).append('|')
            append(blockedIpEntries.sorted().joinToString(",")).append('|')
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

        // Seamless TUN handoff: establish the replacement tunnel while the previous one
        // stays active so system apps never get an unguarded bypass window during reloads
        // or 24h carrier IP renewals.
        var established: ParcelFileDescriptor? = null
        var attempt = 0
        var ipv6FallbackUsed = false
        while (established == null && attempt < 3 && !intentionalStop) {
            val builder = createTunnelBuilder(
                capturedTargets = capturedTargets,
                includeIpv6 = true,
                useDisallowedMode = useDisallowedMode,
                excludedProxyPackages = excludedProxyPackages,
                bypassedPackages = bypassedPackages,
            )
            established = try {
                builder.establish()
            } catch (_: Exception) {
                null
            }
            // Only fall back to IPv4-only on the final attempt so transient errors never silently drop IPv6 filtering
            if (established == null && attempt == 2) {
                val ipv4Builder = createTunnelBuilder(
                    capturedTargets = capturedTargets,
                    includeIpv6 = false,
                    useDisallowedMode = useDisallowedMode,
                    excludedProxyPackages = excludedProxyPackages,
                    bypassedPackages = bypassedPackages,
                )
                established = try {
                    ipv4Builder.establish().also {
                        if (it != null) ipv6FallbackUsed = true
                    }
                } catch (e: Exception) {
                    VpnStatusManager.updateServiceRunning(running = tunInterface != null, error = e.message)
                    null
                }
            }
            if (established == null) {
                attempt++
                if (attempt < 3) delay(500L * attempt)
            }
        }

        if (established == null) {
            val needsAuth = VpnService.prepare(this) != null
            val stillRunning = !needsAuth && tunInterface != null && forwarder?.isHealthy() == true
            if (!stillRunning) {
                teardownTunnel()
            }
            lastSignature = null
            VpnStatusManager.updateServiceRunning(
                running = stillRunning,
                error = if (needsAuth) "VPN authorization required" else "Tunnel busy — retrying",
            )
            if (needsAuth) {
                stopSelf()
            } else if (!intentionalStop && EnforcementPrefs.isShieldDesired(this)) {
                EnforcementPrefs.scheduleFastRecovery(this)
            }
            return
        }
        val previousForwarder: TunPacketForwarder?
        val previousTun: ParcelFileDescriptor?
        synchronized(tunnelLock) {
            if (intentionalStop) {
                runCatching { established.close() }
                return
            }
            previousForwarder = forwarder
            forwarder = null
            previousTun = tunInterface
            tunInterface = established
        }
        previousForwarder?.stop()
        runCatching { previousTun?.close() }
        VpnStatusManager.updateServiceRunning(
            running = true,
            error = if (ipv6FallbackUsed) "IPv4-only fallback active (device refused IPv6 route)" else null,
        )
        applyUnderlyingNetworks(netState)
        val domainMatcher = DomainBlocklistMatcher(privacyConfig.blockedDomains)
        val dohResolver = if (validDohUrl || (privacyConfig.dnsEnabled && !domainMatcher.isEmpty)) {
            DohDnsResolver(
                dohUrlProvider = { EnforcementPrefs.getPrivacyConfig(this@AppNetworkVpnService).activeDohUrl },
                activeNetworkProvider = {
                    val ns = networkMonitor.state.value
                    if (ns.activeDefaultTransport == ActiveTransport.CELLULAR) {
                        ns.cellularNetworkHandle ?: ns.wifiNetworkHandle
                    } else {
                        ns.wifiNetworkHandle ?: ns.cellularNetworkHandle
                    }
                },
                domainBlocklistMatcher = domainMatcher,
            )
        } else {
            null
        }
        val proxyProvider: (() -> SocksProxyTarget?)? = if (privacyConfig.torEnabled || privacyConfig.i2pEnabled) {
            {
                when {
                    privacyConfig.torEnabled && verifiedTorProxy != null -> verifiedTorProxy
                    privacyConfig.i2pEnabled && verifiedI2pProxy != null -> verifiedI2pProxy
                    else -> null
                }
            }
        } else {
            null
        }
        val killSwitchProvider: () -> Boolean = {
            privacyConfig.proxyStrictMode && (privacyConfig.torEnabled || privacyConfig.i2pEnabled)
        }
        val blockDnsBypassActive = privacyConfig.blockLeakBypasses &&
            (dohResolver != null || privacyConfig.torEnabled || privacyConfig.i2pEnabled)
        val nonDnsUdpBlockedProvider: () -> Boolean = {
            privacyConfig.blockLeakBypasses && (privacyConfig.torEnabled || privacyConfig.i2pEnabled)
        }

        val newForwarder = try {
            TunPacketForwarder(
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
                            reloadTrigger.update { it + 1 }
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
                ipBlocklistMatcher = ipMatcher,
                dohDnsResolver = dohResolver,
                dnsStrictMode = privacyConfig.dnsStrictMode,
                blockDnsBypass = blockDnsBypassActive,
                socksProxyProvider = proxyProvider,
                isProxyKillSwitchBlocking = killSwitchProvider,
                isNonDnsUdpProxyLeakBlocked = nonDnsUdpBlockedProvider,
                captureAllByDefault = useDisallowedMode,
                defaultDenyUnknownPackages = panicFreezeActive || isWhitelistMode || screenOffActive,
                customHardBlockedPackages = if (forceBlockKgAgent) customHardBlocked else emptySet(),
                systemPackages = cachedSystemPackages,
                blockUnlistedSystemOnMobile = blockSystemOnMobileActive,
            )
        } catch (e: Exception) {
            teardownTunnel()
            lastSignature = null
            VpnStatusManager.updateServiceRunning(
                running = false,
                error = e.message ?: "Packet engine failed to start — retrying",
            )
            if (!intentionalStop && EnforcementPrefs.isShieldDesired(this)) {
                EnforcementPrefs.scheduleFastRecovery(this)
            }
            return
        }
        val started = synchronized(tunnelLock) {
            if (intentionalStop || tunInterface !== established) {
                newForwarder.stop()
                false
            } else {
                forwarder = newForwarder
                newForwarder.start()
                true
            }
        }
        if (!started) return

        val summary = buildNotificationSummary(
            rules = rules,
            enforcedNow = capturedTargets.size,
            kgAgentBlocked = forceBlockKgAgent,
            panicFreeze = panicFreezeActive,
            panicExcludedCount = effectivePanicExcluded.size,
            screenOffActive = screenOffActive,
            blockedIpCount = ipMatcher.size,
        )
        updateNotification(summary)
    }

    private fun buildExcludedProxyPackages(config: PrivacyConfig): Set<String> {
        val excluded = HashSet<String>()
        excluded.add(packageName)
        // Only exclude external Orbot when built-in Tor is turned off
        if (config.torEnabled && !config.torUseBuiltIn) excluded.addAll(ProxyAppDetector.TOR_PACKAGES)
        if (config.i2pEnabled) excluded.addAll(ProxyAppDetector.I2P_PACKAGES)
        return excluded
    }

    private fun updatePrivacyStatusAndProbe(config: PrivacyConfig) {
        val probeSig = buildString {
            append(config.dnsEnabled).append('|')
            append(config.dnsProvider.id).append('|')
            append(config.activeDohUrl).append('|')
            append(config.torEnabled).append('|')
            append(config.torUseBuiltIn).append('|')
            append(config.torHost).append(':').append(config.torPort).append('|')
            append(config.i2pEnabled).append('|')
            append(config.i2pHost).append(':').append(config.i2pPort)
        }
        val torPkg = ProxyAppDetector.findInstalledPackage(this, ProxyAppDetector.TOR_PACKAGES)
        val i2pPkg = ProxyAppDetector.findInstalledPackage(this, ProxyAppDetector.I2P_PACKAGES)
        val dohError = if (config.dnsEnabled) PrivacyValidators.validateDohUrl(config.activeDohUrl) else null

        if (probeSig == lastPrivacyProbeSignature) {
            PrivacyStatusManager.update {
                it.copy(
                    dnsStatus = when {
                        !config.dnsEnabled -> ModuleStatus.STOPPED
                        dohError != null -> ModuleStatus.ERROR
                        else -> ModuleStatus.ACTIVE
                    },
                    dnsStatusDetail = when {
                        !config.dnsEnabled -> "Stopped"
                        dohError != null -> dohError
                        else -> "Active · ${config.dnsProvider.displayName}"
                    },
                    torAppInstalled = torPkg != null,
                    torAppPackage = torPkg,
                    i2pAppInstalled = i2pPkg != null,
                    i2pAppPackage = i2pPkg,
                )
            }
            if (config.torEnabled && config.torUseBuiltIn && !EmbeddedTorController.isRunning()) {
                EmbeddedTorController.start(
                    context = this,
                    onReady = { host, port ->
                        verifiedTorProxy = SocksProxyTarget(host, port, isTor = true)
                    },
                    onStopped = {
                        verifiedTorProxy = null
                    },
                )
            }
            return
        }
        lastPrivacyProbeSignature = probeSig

        PrivacyStatusManager.update {
            it.copy(
                dnsStatus = when {
                    !config.dnsEnabled -> ModuleStatus.STOPPED
                    dohError != null -> ModuleStatus.ERROR
                    else -> ModuleStatus.ACTIVE
                },
                dnsStatusDetail = when {
                    !config.dnsEnabled -> "Stopped"
                    dohError != null -> dohError
                    else -> "Active · ${config.dnsProvider.displayName}"
                },
                torAppInstalled = torPkg != null,
                torAppPackage = torPkg,
                torStatus = when {
                    !config.torEnabled -> ModuleStatus.STOPPED
                    config.torUseBuiltIn && verifiedTorProxy != null -> ModuleStatus.ACTIVE
                    config.torUseBuiltIn -> ModuleStatus.CHECKING
                    else -> ModuleStatus.CHECKING
                },
                torStatusDetail = when {
                    !config.torEnabled -> "Stopped"
                    config.torUseBuiltIn && verifiedTorProxy != null ->
                        "Active · Built-in Tor (${verifiedTorProxy?.host}:${verifiedTorProxy?.port})"
                    config.torUseBuiltIn -> if (it.torBootstrapPercent in 1..99) {
                        it.torStatusDetail
                    } else {
                        "Starting built-in Tor..."
                    }
                    else -> "Checking ${config.torHost}:${config.torPort}..."
                },
                i2pAppInstalled = i2pPkg != null,
                i2pAppPackage = i2pPkg,
                i2pStatus = if (!config.i2pEnabled) ModuleStatus.STOPPED else ModuleStatus.CHECKING,
                i2pStatusDetail = if (!config.i2pEnabled) "Stopped" else "Checking ${config.i2pHost}:${config.i2pPort}...",
            )
        }

        if (config.torEnabled && config.torUseBuiltIn) {
            EmbeddedTorController.start(
                context = this,
                onReady = { host, port ->
                    verifiedTorProxy = SocksProxyTarget(host, port, isTor = true)
                },
                onStopped = {
                    verifiedTorProxy = null
                },
            )
        } else {
            EmbeddedTorController.stop()
            if (!config.torEnabled) {
                verifiedTorProxy = null
            }
        }

        proxyProbeJob?.cancel()
        if ((!config.torEnabled || config.torUseBuiltIn) && !config.i2pEnabled) {
            if (!config.i2pEnabled) verifiedI2pProxy = null
            return
        }

        proxyProbeJob = serviceScope.launch {
            if (config.torEnabled && !config.torUseBuiltIn) {
                val res = Socks5ProxyClient.probeSocks5(config.torHost, config.torPort)
                verifiedTorProxy = if (res.reachable) SocksProxyTarget(config.torHost, config.torPort, isTor = true) else null
                PrivacyStatusManager.update {
                    it.copy(
                        torStatus = if (res.reachable) ModuleStatus.ACTIVE else ModuleStatus.UNAVAILABLE,
                        torStatusDetail = if (res.reachable) {
                            "Active · ${config.torHost}:${config.torPort} (${res.latencyMs} ms)"
                        } else {
                            "Proxy not detected (${config.torHost}:${config.torPort})"
                        },
                        torLastLatencyMs = if (res.reachable) res.latencyMs else 0L,
                    )
                }
            } else if (!config.torEnabled) {
                verifiedTorProxy = null
            }

            if (config.i2pEnabled) {
                val res = Socks5ProxyClient.probeSocks5(config.i2pHost, config.i2pPort)
                verifiedI2pProxy = if (res.reachable) SocksProxyTarget(config.i2pHost, config.i2pPort, isTor = false) else null
                PrivacyStatusManager.update {
                    it.copy(
                        i2pStatus = if (res.reachable) ModuleStatus.ACTIVE else ModuleStatus.UNAVAILABLE,
                        i2pStatusDetail = if (res.reachable) {
                            "Active · ${config.i2pHost}:${config.i2pPort} (${res.latencyMs} ms)"
                        } else {
                            "Proxy not detected (${config.i2pHost}:${config.i2pPort})"
                        },
                        i2pLastLatencyMs = if (res.reachable) res.latencyMs else 0L,
                    )
                }
            } else {
                verifiedI2pProxy = null
            }
        }
    }

    private fun createTunnelBuilder(
        capturedTargets: List<CapturedAppTarget>,
        includeIpv6: Boolean,
        useDisallowedMode: Boolean,
        excludedProxyPackages: Set<String>,
        bypassedPackages: Set<String>,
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

        if (useDisallowedMode) {
            // Capture 100% of apps (including newly installed, hidden, system & shared-UID packages)
            // except NetSwitch itself, active external proxy apps, and explicit user bypasses.
            val disallowed = LinkedHashSet<String>()
            disallowed.add(packageName)
            disallowed.addAll(excludedProxyPackages)
            disallowed.addAll(bypassedPackages)
            for (pkg in disallowed) {
                runCatching { builder.addDisallowedApplication(pkg) }
            }
            return builder
        }

        var addedCount = 0
        for (target in capturedTargets) {
            if (target.packageName == packageName) continue
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    packageManager.getPackageInfo(target.packageName, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    packageManager.getPackageInfo(target.packageName, 0)
                }
                builder.addAllowedApplication(target.packageName)
                addedCount++
            } catch (_: Exception) {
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
            addAction(Intent.ACTION_SCREEN_OFF)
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
        forwarder?.updateCellularNetwork(netState.cellularNetworkHandle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            runCatching {
                setUnderlyingNetworks(VpnStatusManager.orderUnderlyingNetworks(netState))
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
            val installedApps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getInstalledApplications(flags)
            }
            val all = installedApps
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
            var tick = 0
            while (!intentionalStop) {
                delay(STANDBY_HEALTH_INTERVAL_MS)
                tick++
                if (!EnforcementPrefs.isShieldDesired(this@AppNetworkVpnService)) continue
                val now = System.currentTimeMillis()
                EnforcementPrefs.recordWatchdogHeartbeat(this@AppNetworkVpnService, now)
                VpnStatusManager.updateWatchdogHeartbeat(now)
                EnforcementPrefs.scheduleWatchdog(this@AppNetworkVpnService, forceAlarm = false)
                // Revalidate network handles every minute to catch stale 24h lease drops
                networkMonitor.refresh()
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                val actualInteractive = pm?.isInteractive ?: isScreenInteractive
                val screenStateDrifted = actualInteractive != isScreenInteractive
                if (screenStateDrifted) {
                    isScreenInteractive = actualInteractive
                }
                val packageCacheDue = tick % 60 == 0
                val packagesChanged = if (packageCacheDue) {
                    val prevInstalled = cachedInstalledPackages
                    val prevSystem = cachedSystemPackages
                    refreshInstalledPackageCache()
                    prevInstalled != cachedInstalledPackages || prevSystem != cachedSystemPackages
                } else {
                    false
                }
                val unhealthy = tunInterface == null || forwarder?.isHealthy() != true
                if (unhealthy || (screenStateDrifted && EnforcementPrefs.isScreenOffLockdownEnabled(this@AppNetworkVpnService)) || packagesChanged) {
                    if (unhealthy) {
                        VpnStatusManager.recordSelfHeal(now)
                    }
                    lastSignature = null
                    reloadTrigger.update { it + 1 }
                }
            }
        }
    }

    private suspend fun autoBlockNewlyInstalledApp(pkg: String) {
        val appInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(pkg, 0)
            }
        }.getOrNull() ?: return
        val label = runCatching { packageManager.getApplicationLabel(appInfo).toString() }
            .getOrDefault(pkg)
            .ifBlank { pkg }
        rulesRepository.upsertRule(
            AppRuleEntity(
                packageName = pkg,
                appName = label,
                mode = NetworkMode.BLOCKED.storageKey,
                updatedAt = System.currentTimeMillis(),
                uid = appInfo.uid,
                allowLan = false,
                allowWifi = false,
                allowData = false,
                bypassVpn = false,
            ),
        )
        postNewAppBlockedNotification(pkg, label)
    }

    private fun postNewAppBlockedNotification(pkg: String, label: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                this,
                pkg.hashCode(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_netswitch)
                .setContentTitle("New app blocked: $label")
                .setContentText("Blocked until you allow it inside NetSwitch.")
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm.notify(NEW_APP_NOTIFY_BASE + (pkg.hashCode() and 0x0FFF), notification)
        }
    }

    private fun teardownTunnel() {
        val oldForwarder: TunPacketForwarder?
        val oldTun: ParcelFileDescriptor?
        synchronized(tunnelLock) {
            oldForwarder = forwarder
            forwarder = null
            oldTun = tunInterface
            tunInterface = null
        }
        oldForwarder?.stop()
        runCatching { oldTun?.close() }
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
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.isSuccess
        if (!started) {
            runCatching { startForeground(NOTIFICATION_ID, notification) }
                .onFailure { err ->
                    VpnStatusManager.updateServiceRunning(running = false, error = err.message)
                    stopSelf()
                }
        }
    }

    private fun buildNotificationSummary(
        rules: List<AppRuleEntity>,
        enforcedNow: Int,
        kgAgentBlocked: Boolean,
        panicFreeze: Boolean = false,
        panicExcludedCount: Int = 0,
        screenOffActive: Boolean = false,
        blockedIpCount: Int = 0,
    ): String {
        if (panicFreeze) {
            return if (panicExcludedCount > 0) {
                "PANIC FREEZE active • $panicExcludedCount app${if (panicExcludedCount == 1) "" else "s"} excluded"
            } else {
                "PANIC FREEZE active • All apps blocked"
            }
        }
        if (screenOffActive) return "Screen-Off Lockdown active • $enforcedNow guarded"
        val customCount = rules.size
        val ipSuffix = if (blockedIpCount > 0) " • $blockedIpCount IP rule${if (blockedIpCount == 1) "" else "s"}" else ""
        val kgSuffix = if (kgAgentBlocked) " • KG Agent blocked" else ""
        return if (customCount == 0) {
            "Ready — continuous guard$ipSuffix$kgSuffix"
        } else {
            "$customCount rule${if (customCount == 1) "" else "s"} • $enforcedNow active$ipSuffix$kgSuffix"
        }
    }

    private fun updateNotification(text: String) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(text))
        }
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
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            runCatching { nm.createNotificationChannel(channel) }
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
        private const val NEW_APP_NOTIFY_BASE = 5100
        const val ACTION_START = "com.example.vpn.ACTION_START"
        const val ACTION_STOP = "com.example.vpn.ACTION_STOP"
        const val ACTION_REFRESH_NOTIFICATION = "com.example.vpn.ACTION_REFRESH_NOTIFICATION"
        const val ACTION_RELOAD_RULES = "com.example.vpn.ACTION_RELOAD_RULES"
        private const val QUOTA_SAMPLE_INTERVAL_MS = 15_000L
        private const val STANDBY_HEALTH_INTERVAL_MS = 60_000L
        private const val SCREEN_OFF_DEBOUNCE_MS = 3_000L

        fun startService(context: Context) {
            EnforcementPrefs.setShieldDesired(context, true)
            val intent = Intent(context, AppNetworkVpnService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { err ->
                VpnStatusManager.updateServiceRunning(
                    running = false,
                    error = err.message ?: "Background start restricted — open app to resume",
                )
            }
        }

        fun stopService(context: Context) {
            EnforcementPrefs.setShieldDesired(context, false)
            EnforcementPrefs.cancelWatchdog(context)
            val intent = Intent(context, AppNetworkVpnService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                VpnStatusManager.updateServiceRunning(running = false)
            }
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
