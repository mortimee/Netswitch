package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.DeviceNetworkState
import com.example.data.FirewallRuleFlags
import com.example.data.InstalledAppInfo
import com.example.data.InstalledAppsRepository
import com.example.data.NetSwitchDatabase
import com.example.data.NetworkMode
import com.example.data.NetworkMonitor
import com.example.data.RoutingPreset
import com.example.data.RulesBackupManager
import com.example.data.RulesBackupPayload
import com.example.data.RulesBackupPrivacySettings
import com.example.data.RulesBackupSettings
import com.example.data.RulesRepository
import com.example.data.TrafficEventEntity
import com.example.privacy.DnsProvider
import com.example.privacy.PrivacyConfig
import com.example.privacy.PrivacyStatusManager
import com.example.privacy.PrivacyValidators
import java.io.ByteArrayOutputStream
import com.example.profile.AndroidProfileStatus
import com.example.profile.CrossProfileAppEntry
import com.example.profile.FirewallProfileScope
import com.example.profile.ProfileManager
import com.example.security.IpBlocklistMatcher
import com.example.security.KgAgentBlocker
import com.example.security.KgAgentQuotaManager
import com.example.security.SecurityManager
import com.example.vpn.AppNetworkVpnService
import com.example.vpn.EnforcementPrefs
import com.example.vpn.VpnRuntimeState
import com.example.vpn.VpnStatusManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppFilterTab(val label: String) {
    ALL("All"),
    USER_APPS("User Apps"),
    SYSTEM_APPS("System Apps"),
    SHARED_UIDS("Shared UIDs"),
    WIFI_ONLY("Wi-Fi Only"),
    MOBILE_ONLY("Mobile Only"),
    BLOCKED("Blocked"),
    AUTO("Auto"),
}

enum class AppSortOrder(val label: String) {
    RULE_PRIORITY("Active Rules First"),
    MOST_DATA("Highest Data Usage"),
    UID_ASC("UID Order"),
    ALPHABETICAL("A – Z"),
}

data class AppNetworkItem(
    val info: InstalledAppInfo,
    val mode: NetworkMode,
    val allowLan: Boolean = true,
    val allowWifi: Boolean = true,
    val allowData: Boolean = true,
    val bypassVpn: Boolean = false,
    val isKgAgentHardBlocked: Boolean = false,
    val effectiveStatusText: String = "",
    val matchedMemberHint: String? = null,
) {
    val flags: FirewallRuleFlags
        get() = FirewallRuleFlags(
            allowLan = allowLan,
            allowWifi = allowWifi,
            allowData = allowData,
            bypassVpn = bypassVpn,
        )
}

data class AppsUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val apps: List<AppNetworkItem> = emptyList(),
    val allApps: List<AppNetworkItem> = emptyList(),
    val totalInstalledCount: Int = 0,
    val totalPackageCount: Int = 0,
    val userAppsCount: Int = 0,
    val systemAppsCount: Int = 0,
    val sharedUidCount: Int = 0,
    val customRuleCount: Int = 0,
    val wifiOnlyCount: Int = 0,
    val mobileOnlyCount: Int = 0,
    val blockedCount: Int = 0,
    val bypassCount: Int = 0,
    val detectedKgAgentCount: Int = 0,
    val kgAgentHardBlockEnabled: Boolean = true,
    val customHardBlockedPackages: Set<String> = emptySet(),
    val autoRestartOnBootEnabled: Boolean = true,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val isWhitelistMode: Boolean = false,
    val blockUnlistedSystemOnMobile: Boolean = true,
    val screenOffLockdownEnabled: Boolean = false,
    val autoBlockNewAppsEnabled: Boolean = true,
    val panicFreezeActive: Boolean = false,
    val panicFreezeExcludedPackages: Set<String> = emptySet(),
    val blockedIpEntries: Set<String> = emptySet(),
    val showSystemApps: Boolean = true,
    val searchQuery: String = "",
    val selectedFilter: AppFilterTab = AppFilterTab.ALL,
    val sortOrder: AppSortOrder = AppSortOrder.RULE_PRIORITY,
    val deviceNetworkState: DeviceNetworkState = DeviceNetworkState(),
    val vpnState: VpnRuntimeState = VpnRuntimeState(),
    val selectedProfileScope: FirewallProfileScope = FirewallProfileScope.MAIN_PROFILE,
    val profileStatus: AndroidProfileStatus = AndroidProfileStatus(),
    val crossProfileApps: List<CrossProfileAppEntry> = emptyList(),
    val statusBannerMessage: String? = null,
)

data class SecurityUiState(
    val isInstallUnlocked: Boolean = false,
    val hasFirewallPassword: Boolean = false,
    val isFirewallLocked: Boolean = false,
    val showUnlockDialog: Boolean = false,
    val showManagePasswordDialog: Boolean = false,
    val activationError: String? = null,
    val unlockError: String? = null,
    val passwordDialogError: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val db = NetSwitchDatabase.getInstance(application)
    val appsRepository = InstalledAppsRepository(application)
    private val rulesRepository = RulesRepository(db.appRuleDao(), db.trafficEventDao())
    private val networkMonitor = NetworkMonitor.getInstance(application)
    private val securityManager = SecurityManager(application)
    private val kgQuotaManager = KgAgentQuotaManager(application)
    private val profileManager = ProfileManager(application)

    private var pendingProtectedAction: (() -> Unit)? = null
    private val _securityState = MutableStateFlow(
        run {
            val hasPassword = securityManager.hasFirewallPassword()
            SecurityUiState(
                isInstallUnlocked = securityManager.isInstallUnlocked(),
                hasFirewallPassword = hasPassword,
                isFirewallLocked = hasPassword,
            )
        },
    )
    val securityState: StateFlow<SecurityUiState> = _securityState.asStateFlow()

    private val installedAppsFlow = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val isLoadingFlow = MutableStateFlow(true)
    private val isRefreshingFlow = MutableStateFlow(false)
    private val searchQueryFlow = MutableStateFlow("")
    private val selectedFilterFlow = MutableStateFlow(AppFilterTab.ALL)
    private val sortOrderFlow = MutableStateFlow(AppSortOrder.RULE_PRIORITY)
    private val isWhitelistModeFlow = MutableStateFlow(EnforcementPrefs.isWhitelistMode(application))
    private val blockSystemMobileFlow = MutableStateFlow(EnforcementPrefs.isBlockUnlistedSystemOnMobileEnabled(application))
    private val screenOffLockdownFlow = MutableStateFlow(EnforcementPrefs.isScreenOffLockdownEnabled(application))
    private val autoBlockNewAppsFlow = MutableStateFlow(EnforcementPrefs.isAutoBlockNewAppsEnabled(application))
    private val panicFreezeFlow = MutableStateFlow(EnforcementPrefs.isPanicFreezeActive(application))
    private val panicFreezeExcludedFlow = MutableStateFlow(EnforcementPrefs.getPanicFreezeExcludedPackages(application))
    private val blockedIpEntriesFlow = MutableStateFlow(EnforcementPrefs.getBlockedIpEntries(application))
    private val showSystemAppsFlow = MutableStateFlow(prefs.getBoolean(KEY_SHOW_SYSTEM, true))
    private val bannerMessageFlow = MutableStateFlow<String?>(null)
    private val kgAgentHardBlockFlow = MutableStateFlow(EnforcementPrefs.isKgAgentHardBlockEnabled(application))
    private val customHardBlockedFlow = MutableStateFlow(EnforcementPrefs.getCustomHardBlockedPackages(application))
    private val autoRestartBootFlow = MutableStateFlow(EnforcementPrefs.isAutoRestartOnBootEnabled(application))
    private val batteryUnrestrictedFlow = MutableStateFlow(EnforcementPrefs.isIgnoringBatteryOptimizations(application))
    private val selectedProfileScopeFlow = MutableStateFlow(FirewallProfileScope.MAIN_PROFILE)
    private val profileStatusFlow = MutableStateFlow(profileManager.loadProfileStatus())
    private val crossProfileAppsFlow = MutableStateFlow<List<CrossProfileAppEntry>>(emptyList())

    private data class PowerGuardUiParams(
        val screenOffLockdown: Boolean,
        val autoBlockNewApps: Boolean,
        val panicFreeze: Boolean,
        val panicFreezeExcluded: Set<String>,
        val blockedIps: Set<String>,
    )

    private val powerGuardParamsFlow = combine(
        screenOffLockdownFlow,
        autoBlockNewAppsFlow,
        panicFreezeFlow,
        panicFreezeExcludedFlow,
        blockedIpEntriesFlow,
    ) { screenOff, autoNew, panic, panicExcluded, blockedIps ->
        PowerGuardUiParams(screenOff, autoNew, panic, panicExcluded, blockedIps)
    }

    private data class ProfileUiParams(
        val selectedScope: FirewallProfileScope,
        val status: AndroidProfileStatus,
        val crossApps: List<CrossProfileAppEntry>,
        val customHardBlocked: Set<String>,
        val blockSystemMobile: Boolean,
        val powerGuards: PowerGuardUiParams,
    )

    private val profileUiParamsFlow = combine(
        selectedProfileScopeFlow,
        profileStatusFlow,
        crossProfileAppsFlow,
        combine(customHardBlockedFlow, blockSystemMobileFlow) { c, b -> c to b },
        powerGuardParamsFlow,
    ) { scope, status, apps, (customBlocked, blockSysMobile), powerGuards ->
        ProfileUiParams(scope, status, apps, customBlocked, blockSysMobile, powerGuards)
    }

    private data class EnforcementUiParams(
        val kgHardBlock: Boolean,
        val autoRestartBoot: Boolean,
        val batteryUnrestricted: Boolean,
        val isRefreshing: Boolean,
        val profile: ProfileUiParams,
    )

    private val enforcementParamsFlow = combine(
        kgAgentHardBlockFlow,
        autoRestartBootFlow,
        batteryUnrestrictedFlow,
        isRefreshingFlow,
        profileUiParamsFlow,
    ) { kgHardBlock, autoBoot, batteryOk, refreshing, profile ->
        EnforcementUiParams(kgHardBlock, autoBoot, batteryOk, refreshing, profile)
    }

    private data class FilterParams(
        val query: String,
        val filter: AppFilterTab,
        val sort: AppSortOrder,
        val isWhitelist: Boolean,
        val showSystem: Boolean,
        val banner: String?,
        val enforcement: EnforcementUiParams,
    )

    private val filterParamsFlow = combine(
        searchQueryFlow,
        selectedFilterFlow,
        sortOrderFlow,
        combine(isWhitelistModeFlow, showSystemAppsFlow, bannerMessageFlow) { wl, sys, banner ->
            Triple(wl, sys, banner)
        },
        enforcementParamsFlow,
    ) { query, filter, sort, (wl, sys, banner), enforcement ->
        FilterParams(query, filter, sort, wl, sys, banner, enforcement)
    }

    val uiState: StateFlow<AppsUiState> = combine(
        isLoadingFlow,
        installedAppsFlow,
        rulesRepository.ruleEntitiesByPackage,
        filterParamsFlow,
        combine(networkMonitor.state, VpnStatusManager.state) { net, vpn -> net to vpn },
    ) { loading, installed, ruleEntities, params, (netState, vpnState) ->
        val queryTrimmed = params.query.trim()
        val kgHardBlockOn = params.enforcement.kgHardBlock
        val customHardBlocked = params.enforcement.profile.customHardBlocked
        val normalizedCustom = KgAgentBlocker.normalizeCustomPackages(customHardBlocked)

        val items = installed.map { app ->
            val entity = app.allPackageNames.asSequence()
                .mapNotNull { ruleEntities[it] }
                .firstOrNull()

            val isKgEntry = KgAgentBlocker.isHardBlocked(app.packageName, app.appName, normalizedCustom) ||
                app.memberPackages.any { KgAgentBlocker.isHardBlocked(it.packageName, it.appName, normalizedCustom) }
            val hardBlockedKg = kgHardBlockOn && isKgEntry

            val allowLan = if (hardBlockedKg) false else (entity?.allowLan ?: true)
            val allowWifi = if (hardBlockedKg) false else (entity?.allowWifi ?: true)
            val allowData = if (hardBlockedKg) false else (entity?.allowData ?: true)
            val bypassVpn = if (hardBlockedKg) false else (entity?.bypassVpn ?: false)
            val mode = if (hardBlockedKg) NetworkMode.BLOCKED else (entity?.networkMode ?: NetworkMode.AUTO)

            val matchedHint = if (queryTrimmed.isNotEmpty() && app.isSharedUidGroup) {
                app.memberPackages.firstOrNull { member ->
                    member.appName.contains(queryTrimmed, ignoreCase = true) ||
                        member.packageName.contains(queryTrimmed, ignoreCase = true)
                }?.let { "${it.appName} (${it.packageName})" }
            } else {
                null
            }

            AppNetworkItem(
                info = app,
                mode = mode,
                allowLan = allowLan,
                allowWifi = allowWifi,
                allowData = allowData,
                bypassVpn = bypassVpn,
                isKgAgentHardBlocked = hardBlockedKg,
                effectiveStatusText = if (hardBlockedKg) {
                    "Hard-Blocked • No Data / Wi-Fi / LAN"
                } else {
                    resolveEffectiveStatus(mode, allowLan, bypassVpn, netState, vpnState.isRunning)
                },
                matchedMemberHint = matchedHint,
            )
        }

        val totalPkgCount = installed.sumOf { it.allPackageNames.size }
        val userCount = items.count { !it.info.isSystemApp }
        val systemCount = items.count { it.info.isSystemApp }
        val sharedCount = items.count { it.info.isSharedUidGroup }
        val wifiCount = items.count { !it.bypassVpn && it.allowWifi && !it.allowData }
        val mobileCount = items.count { !it.bypassVpn && !it.allowWifi && it.allowData }
        val blockedCount = items.count { !it.bypassVpn && !it.allowWifi && !it.allowData }
        val bypassCount = items.count { it.bypassVpn }
        val customCount = items.count { !it.flags.isDefaultAllowAll() }
        val detectedKgCount = items.count {
            KgAgentBlocker.isKgAgent(it.info.packageName, it.info.appName) ||
                it.info.memberPackages.any { m -> KgAgentBlocker.isKgAgent(m.packageName, m.appName) }
        }

        val filtered = items.filter { item ->
            val matchesSystem = params.showSystem || !item.info.isSystemApp || item.isKgAgentHardBlocked
            val matchesQuery = queryTrimmed.isEmpty() ||
                item.info.appName.contains(queryTrimmed, ignoreCase = true) ||
                item.info.packageName.contains(queryTrimmed, ignoreCase = true) ||
                item.info.uid.toString().contains(queryTrimmed) ||
                "uid ${item.info.uid}".contains(queryTrimmed, ignoreCase = true) ||
                item.info.memberPackages.any { member ->
                    member.appName.contains(queryTrimmed, ignoreCase = true) ||
                        member.packageName.contains(queryTrimmed, ignoreCase = true)
                }

            val matchesTab = when (params.filter) {
                AppFilterTab.ALL -> true
                AppFilterTab.USER_APPS -> !item.info.isSystemApp
                AppFilterTab.SYSTEM_APPS -> item.info.isSystemApp
                AppFilterTab.SHARED_UIDS -> item.info.isSharedUidGroup
                AppFilterTab.WIFI_ONLY -> item.mode == NetworkMode.WIFI_ONLY
                AppFilterTab.MOBILE_ONLY -> item.mode == NetworkMode.MOBILE_ONLY
                AppFilterTab.BLOCKED -> item.mode == NetworkMode.BLOCKED
                AppFilterTab.AUTO -> item.mode == NetworkMode.AUTO
            }
            matchesSystem && matchesQuery && matchesTab
        }

        // Pin Kernel/System entries, then hard-blocked KG Agent entries at top for instant visibility
        val sorted = filtered.sortedWith(
            compareBy<AppNetworkItem> { !it.info.isSpecialKernelEntry }
                .thenBy { !it.isKgAgentHardBlocked }
                .thenBy { if (it.info.isSpecialKernelEntry) it.info.uid else Int.MAX_VALUE }
                .thenBy { it.info.isSystemApp }
                .thenBy { it.info.appName.lowercase() },
        )

        AppsUiState(
            isLoading = loading,
            isRefreshing = params.enforcement.isRefreshing,
            apps = sorted,
            allApps = items,
            totalInstalledCount = items.size,
            totalPackageCount = totalPkgCount,
            userAppsCount = userCount,
            systemAppsCount = systemCount,
            sharedUidCount = sharedCount,
            customRuleCount = customCount,
            wifiOnlyCount = wifiCount,
            mobileOnlyCount = mobileCount,
            blockedCount = blockedCount,
            bypassCount = bypassCount,
            detectedKgAgentCount = detectedKgCount,
            kgAgentHardBlockEnabled = params.enforcement.kgHardBlock,
            customHardBlockedPackages = customHardBlocked,
            autoRestartOnBootEnabled = params.enforcement.autoRestartBoot,
            isIgnoringBatteryOptimizations = params.enforcement.batteryUnrestricted,
            isWhitelistMode = params.isWhitelist,
            blockUnlistedSystemOnMobile = params.enforcement.profile.blockSystemMobile,
            screenOffLockdownEnabled = params.enforcement.profile.powerGuards.screenOffLockdown,
            autoBlockNewAppsEnabled = params.enforcement.profile.powerGuards.autoBlockNewApps,
            panicFreezeActive = params.enforcement.profile.powerGuards.panicFreeze,
            panicFreezeExcludedPackages = params.enforcement.profile.powerGuards.panicFreezeExcluded,
            blockedIpEntries = params.enforcement.profile.powerGuards.blockedIps,
            showSystemApps = params.showSystem,
            searchQuery = params.query,
            selectedFilter = params.filter,
            sortOrder = params.sort,
            deviceNetworkState = netState,
            vpnState = vpnState,
            selectedProfileScope = params.enforcement.profile.selectedScope,
            profileStatus = params.enforcement.profile.status,
            crossProfileApps = params.enforcement.profile.crossApps,
            statusBannerMessage = params.banner,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AppsUiState(),
    )

    val trafficEvents: StateFlow<List<TrafficEventEntity>> =
        rulesRepository.recentTrafficEvents.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList(),
        )

    private var liveRefreshJob: kotlinx.coroutines.Job? = null

    init {
        networkMonitor.start()
        VpnStatusManager.updateKgAgentQuota(kgQuotaManager.snapshot())
        VpnStatusManager.updateWatchdogHeartbeat(EnforcementPrefs.getLastWatchdogHeartbeat(application))
        VpnStatusManager.updatePowerGuardFlags(
            panicFreezeActive = panicFreezeFlow.value,
            screenOffLockdownActive = false,
            panicFreezeExcludedCount = panicFreezeExcludedFlow.value.size,
        )
        viewModelScope.launch {
            rulesRepository.purgeSuppressedBlockedEvents()
        }
        if (EnforcementPrefs.isShieldDesired(application)) {
            EnforcementPrefs.ensureVpnRunningIfDesired(application)
        }
        refreshInstalledApps()
    }

    fun startLiveStatsPolling() {
        if (liveRefreshJob?.isActive == true) return
        liveRefreshJob = viewModelScope.launch {
            var tickCount = 0
            while (isActive) {
                delay(1_500L)
                tickCount++
                val current = installedAppsFlow.value
                if (current.isNotEmpty()) {
                    val updated = appsRepository.refreshTrafficStats(current)
                    if (updated !== current) {
                        installedAppsFlow.value = updated
                    }
                }
                if (tickCount % 4 == 0) {
                    val kgCandidates = installedAppsFlow.value
                        .flatMap { it.allPackageNames }
                        .filter { KgAgentBlocker.isKgAgentPackage(it) }
                    VpnStatusManager.updateKgAgentQuota(
                        kgQuotaManager.sampleInstalledKgAgentTraffic(
                            candidatePackages = kgCandidates,
                            recordDelta = networkMonitor.state.value.isOnline,
                        ),
                    )
                } else {
                    VpnStatusManager.updateKgAgentQuota(kgQuotaManager.snapshot())
                }
                batteryUnrestrictedFlow.value = EnforcementPrefs.isIgnoringBatteryOptimizations(getApplication())
            }
        }
    }

    fun stopLiveStatsPolling() {
        liveRefreshJob?.cancel()
        liveRefreshJob = null
    }

    fun refreshBatteryOptimizationState() {
        batteryUnrestrictedFlow.value = EnforcementPrefs.isIgnoringBatteryOptimizations(getApplication())
    }

    fun refreshInstalledApps(isPullRefresh: Boolean = false) {
        viewModelScope.launch {
            if (isPullRefresh) {
                isRefreshingFlow.value = true
            } else {
                isLoadingFlow.value = true
            }
            try {
                val loaded = runCatching { appsRepository.loadInstalledApps() }.getOrDefault(installedAppsFlow.value)
                installedAppsFlow.value = loaded
                val crossApps = runCatching { profileManager.loadCrossProfileApps() }.getOrDefault(emptyList())
                val status = runCatching { profileManager.loadProfileStatus(crossProfileCount = crossApps.size) }
                    .getOrDefault(profileStatusFlow.value)
                crossProfileAppsFlow.value = crossApps
                profileStatusFlow.value = status
                if (status.isRunningInsideIsolatedProfile) {
                    selectedProfileScopeFlow.value = FirewallProfileScope.SECURE_FOLDER
                }
                if (EnforcementPrefs.isKgAgentHardBlockEnabled(getApplication())) {
                    rulesRepository.ensureKgAgentHardBlockRules(loaded, customHardBlockedFlow.value)
                    AppNetworkVpnService.reloadRulesIfRunning(getApplication())
                }
                batteryUnrestrictedFlow.value = EnforcementPrefs.isIgnoringBatteryOptimizations(getApplication())
            } finally {
                isLoadingFlow.value = false
                isRefreshingFlow.value = false
            }
        }
    }

    fun selectProfileScope(scope: FirewallProfileScope) {
        selectedProfileScopeFlow.value = scope
    }

    fun openSecureFolderApp() {
        val intent = profileManager.buildOpenSecureFolderIntent()
        if (intent != null) {
            runCatching { getApplication<Application>().startActivity(intent) }
                .onFailure {
                    bannerMessageFlow.value = "Could not launch Samsung Secure Folder."
                }
        } else {
            bannerMessageFlow.value = "Samsung Secure Folder is not installed on this device."
        }
    }

    fun onSearchQueryChanged(query: String) {
        searchQueryFlow.value = query
    }

    fun onFilterSelected(tab: AppFilterTab) {
        selectedFilterFlow.value = tab
    }

    fun onSortOrderSelected(order: AppSortOrder) {
        sortOrderFlow.value = order
    }

    fun submitActivationCode(code: String) {
        if (securityManager.tryUnlockInstallation(code)) {
            _securityState.update {
                it.copy(isInstallUnlocked = true, activationError = null)
            }
        } else {
            _securityState.update {
                it.copy(activationError = "Incorrect activation password. Please try again.")
            }
        }
    }

    fun clearActivationError() {
        _securityState.update { it.copy(activationError = null) }
    }

    fun runProtectedAction(action: () -> Unit) {
        val current = _securityState.value
        if (current.hasFirewallPassword && current.isFirewallLocked) {
            pendingProtectedAction = action
            _securityState.update { it.copy(showUnlockDialog = true, unlockError = null) }
        } else {
            action()
        }
    }

    fun openUnlockDialog() {
        if (_securityState.value.hasFirewallPassword && _securityState.value.isFirewallLocked) {
            _securityState.update { it.copy(showUnlockDialog = true, unlockError = null) }
        }
    }

    fun dismissUnlockDialog() {
        pendingProtectedAction = null
        _securityState.update { it.copy(showUnlockDialog = false, unlockError = null) }
    }

    fun clearUnlockError() {
        _securityState.update { it.copy(unlockError = null) }
    }

    fun submitUnlockPassword(password: String) {
        if (securityManager.verifyFirewallPassword(password)) {
            val pending = pendingProtectedAction
            pendingProtectedAction = null
            _securityState.update {
                it.copy(
                    isFirewallLocked = false,
                    showUnlockDialog = false,
                    unlockError = null,
                )
            }
            pending?.invoke()
        } else {
            _securityState.update {
                it.copy(unlockError = "Incorrect firewall password.")
            }
        }
    }

    fun lockFirewallNow() {
        pendingProtectedAction = null
        _securityState.update { state ->
            if (!state.hasFirewallPassword) {
                state
            } else {
                state.copy(
                    isFirewallLocked = true,
                    showUnlockDialog = false,
                    unlockError = null,
                )
            }
        }
    }

    fun openManagePasswordDialog() {
        _securityState.update {
            it.copy(showManagePasswordDialog = true, passwordDialogError = null)
        }
    }

    fun dismissManagePasswordDialog() {
        _securityState.update {
            it.copy(showManagePasswordDialog = false, passwordDialogError = null)
        }
    }

    fun clearPasswordDialogError() {
        _securityState.update { it.copy(passwordDialogError = null) }
    }

    fun setFirewallPassword(newPassword: String) {
        if (newPassword.length < SecurityManager.MIN_FIREWALL_PASSWORD_LENGTH) {
            _securityState.update {
                it.copy(passwordDialogError = "Password must be at least ${SecurityManager.MIN_FIREWALL_PASSWORD_LENGTH} characters.")
            }
            return
        }
        securityManager.setFirewallPassword(newPassword)
        _securityState.update {
            it.copy(
                hasFirewallPassword = true,
                isFirewallLocked = false,
                showManagePasswordDialog = false,
                passwordDialogError = null,
            )
        }
        AppNetworkVpnService.refreshNotificationIfRunning(getApplication())
        bannerMessageFlow.value = "Firewall password enabled. It will lock automatically when you leave the app."
    }

    fun changeFirewallPassword(currentPassword: String, newPassword: String) {
        if (!securityManager.verifyFirewallPassword(currentPassword)) {
            _securityState.update {
                it.copy(passwordDialogError = "Current password is incorrect.")
            }
            return
        }
        if (newPassword.length < SecurityManager.MIN_FIREWALL_PASSWORD_LENGTH) {
            _securityState.update {
                it.copy(passwordDialogError = "New password must be at least ${SecurityManager.MIN_FIREWALL_PASSWORD_LENGTH} characters.")
            }
            return
        }
        securityManager.setFirewallPassword(newPassword)
        _securityState.update {
            it.copy(
                hasFirewallPassword = true,
                isFirewallLocked = false,
                showManagePasswordDialog = false,
                passwordDialogError = null,
            )
        }
        AppNetworkVpnService.refreshNotificationIfRunning(getApplication())
        bannerMessageFlow.value = "Firewall password updated."
    }

    fun removeFirewallPassword(currentPassword: String) {
        if (!securityManager.verifyFirewallPassword(currentPassword)) {
            _securityState.update {
                it.copy(passwordDialogError = "Current password is incorrect.")
            }
            return
        }
        securityManager.clearFirewallPassword()
        pendingProtectedAction = null
        _securityState.update {
            it.copy(
                hasFirewallPassword = false,
                isFirewallLocked = false,
                showManagePasswordDialog = false,
                showUnlockDialog = false,
                passwordDialogError = null,
                unlockError = null,
            )
        }
        AppNetworkVpnService.refreshNotificationIfRunning(getApplication())
        bannerMessageFlow.value = "Firewall password removed."
    }

    fun onToggleWhitelistMode(enabled: Boolean) {
        runProtectedAction {
            EnforcementPrefs.setWhitelistMode(getApplication(), enabled)
            isWhitelistModeFlow.value = enabled
            AppNetworkVpnService.reloadRulesIfRunning(getApplication())
            bannerMessageFlow.value = if (enabled) {
                "Whitelist mode active — unlisted apps are blocked in the VPN tunnel unless explicitly allowed."
            } else {
                "Blacklist mode active — only blocked rules and enabled system guards are intercepted."
            }
        }
    }

    fun toggleBlockUnlistedSystemOnMobile(enabled: Boolean) {
        runProtectedAction {
            EnforcementPrefs.setBlockUnlistedSystemOnMobileEnabled(getApplication(), enabled)
            blockSystemMobileFlow.value = enabled
            AppNetworkVpnService.reloadRulesIfRunning(getApplication())
            bannerMessageFlow.value = if (enabled) {
                "Unlisted system apps will be blocked on mobile data during standby."
            } else {
                "Unlisted system apps allowed on mobile data unless individually blocked."
            }
        }
    }

    fun toggleScreenOffLockdown(enabled: Boolean) {
        runProtectedAction {
            EnforcementPrefs.setScreenOffLockdownEnabled(getApplication(), enabled)
            screenOffLockdownFlow.value = enabled
            AppNetworkVpnService.reloadRulesIfRunning(getApplication())
            bannerMessageFlow.value = if (enabled) {
                "Screen-Off Lockdown enabled — unlisted apps freeze 3s after screen turns off."
            } else {
                "Screen-Off Lockdown disabled."
            }
        }
    }

    fun toggleAutoBlockNewApps(enabled: Boolean) {
        runProtectedAction {
            EnforcementPrefs.setAutoBlockNewAppsEnabled(getApplication(), enabled)
            autoBlockNewAppsFlow.value = enabled
            bannerMessageFlow.value = if (enabled) {
                "Newly installed apps will be blocked automatically until you approve them."
            } else {
                "Auto-block for newly installed apps disabled."
            }
        }
    }

    fun togglePanicFreeze() {
        val next = !panicFreezeFlow.value
        val apply: () -> Unit = {
            val app = getApplication<Application>()
            EnforcementPrefs.setPanicFreezeActive(app, next)
            panicFreezeFlow.value = next
            val excludedCount = panicFreezeExcludedFlow.value.size
            VpnStatusManager.updatePowerGuardFlags(
                panicFreezeActive = next,
                screenOffLockdownActive = VpnStatusManager.state.value.screenOffLockdownActive,
                panicFreezeExcludedCount = excludedCount,
            )
            AppNetworkVpnService.reloadRulesIfRunning(app)
            bannerMessageFlow.value = if (next) {
                if (excludedCount > 0) {
                    "PANIC FREEZE active — all apps blocked except $excludedCount excluded app${if (excludedCount == 1) "" else "s"}."
                } else {
                    "PANIC FREEZE active — all apps blocked until you unfreeze."
                }
            } else {
                "Panic Freeze lifted — your saved rules are active again."
            }
        }
        // Activating an emergency freeze is always instant; lifting it respects password lock
        if (next) apply() else runProtectedAction(apply)
    }

    fun addPanicFreezeExcludedPackages(
        packageNames: Collection<String>,
        displayLabel: String? = null,
    ) {
        val app = getApplication<Application>()
        val forceBlockKg = EnforcementPrefs.isKgAgentHardBlockEnabled(app)
        val customHardBlocked = EnforcementPrefs.getCustomHardBlockedPackages(app)
        val cleaned = packageNames
            .mapNotNull { it.trim().takeIf(String::isNotEmpty) }
            .filterNot { pkg ->
                forceBlockKg && KgAgentBlocker.isHardBlocked(pkg, "", customHardBlocked)
            }
        if (cleaned.isEmpty()) {
            bannerMessageFlow.value = "Hard-blocked KG Agent apps cannot be excluded from Panic Freeze."
            return
        }
        runProtectedAction {
            val updated = EnforcementPrefs.addPanicFreezeExcludedPackages(app, cleaned)
            panicFreezeExcludedFlow.value = updated
            VpnStatusManager.updatePowerGuardFlags(
                panicFreezeActive = panicFreezeFlow.value,
                screenOffLockdownActive = VpnStatusManager.state.value.screenOffLockdownActive,
                panicFreezeExcludedCount = updated.size,
            )
            AppNetworkVpnService.reloadRulesIfRunning(app)
            val label = displayLabel?.takeIf { it.isNotBlank() } ?: cleaned.first()
            bannerMessageFlow.value = if (cleaned.size > 1) {
                "Excluded ${cleaned.size} packages from $label during Panic Freeze."
            } else {
                "Excluded $label from Panic Freeze."
            }
        }
    }

    fun removePanicFreezeExcludedPackage(packageName: String) {
        runProtectedAction {
            val app = getApplication<Application>()
            val updated = EnforcementPrefs.removePanicFreezeExcludedPackage(app, packageName)
            panicFreezeExcludedFlow.value = updated
            VpnStatusManager.updatePowerGuardFlags(
                panicFreezeActive = panicFreezeFlow.value,
                screenOffLockdownActive = VpnStatusManager.state.value.screenOffLockdownActive,
                panicFreezeExcludedCount = updated.size,
            )
            AppNetworkVpnService.reloadRulesIfRunning(app)
            bannerMessageFlow.value = "Removed $packageName from Panic Freeze exclusions."
        }
    }

    fun addBlockedIpEntry(raw: String): String? {
        val normalized = IpBlocklistMatcher.normalizeEntry(raw)
            ?: return "Enter a valid IPv4/IPv6 address or CIDR (e.g. 104.16.0.0/12)."
        runProtectedAction {
            val updated = EnforcementPrefs.addBlockedIpEntry(getApplication(), normalized)
            blockedIpEntriesFlow.value = updated
            AppNetworkVpnService.reloadRulesIfRunning(getApplication())
            bannerMessageFlow.value = "Blocked $normalized across all non-bypassed apps."
        }
        return null
    }

    fun removeBlockedIpEntry(entry: String) {
        runProtectedAction {
            val updated = EnforcementPrefs.removeBlockedIpEntry(getApplication(), entry)
            blockedIpEntriesFlow.value = updated
            AppNetworkVpnService.reloadRulesIfRunning(getApplication())
            bannerMessageFlow.value = "Removed $entry from IP blocklist."
        }
    }

    fun onToggleShowSystemApps() {
        val next = !showSystemAppsFlow.value
        showSystemAppsFlow.value = next
        prefs.edit().putBoolean(KEY_SHOW_SYSTEM, next).apply()
    }

    fun toggleKgAgentHardBlock(enabled: Boolean) {
        runProtectedAction {
            EnforcementPrefs.setKgAgentHardBlockEnabled(getApplication(), enabled)
            kgAgentHardBlockFlow.value = enabled
            viewModelScope.launch {
                if (enabled) {
                    rulesRepository.ensureKgAgentHardBlockRules(
                        installedAppsFlow.value,
                        customHardBlockedFlow.value,
                    )
                    bannerMessageFlow.value = "Hard-block enabled on Wi-Fi, Mobile Data, LAN & VPN bypass."
                } else {
                    bannerMessageFlow.value = "Hard-block disabled."
                }
                AppNetworkVpnService.reloadRulesIfRunning(getApplication())
            }
        }
    }

    fun addCustomHardBlockedPackages(
        packageNames: Collection<String>,
        displayLabel: String? = null,
    ) {
        val cleaned = packageNames.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
        if (cleaned.isEmpty()) return
        runProtectedAction {
            val updated = EnforcementPrefs.addCustomHardBlockedPackages(getApplication(), cleaned)
            customHardBlockedFlow.value = updated
            viewModelScope.launch {
                if (EnforcementPrefs.isKgAgentHardBlockEnabled(getApplication())) {
                    rulesRepository.ensureKgAgentHardBlockRules(installedAppsFlow.value, updated)
                }
                AppNetworkVpnService.reloadRulesIfRunning(getApplication())
                val name = displayLabel?.takeIf { it.isNotBlank() } ?: cleaned.first()
                bannerMessageFlow.value = if (cleaned.size > 1) {
                    "Added ${cleaned.size} packages from $name to Hard Block."
                } else {
                    "Added $name to Hard Block."
                }
            }
        }
    }

    fun removeCustomHardBlockedPackage(packageName: String) {
        runProtectedAction {
            val updated = EnforcementPrefs.removeCustomHardBlockedPackage(getApplication(), packageName)
            customHardBlockedFlow.value = updated
            viewModelScope.launch {
                rulesRepository.removeRuleForPackage(packageName)
                AppNetworkVpnService.reloadRulesIfRunning(getApplication())
                bannerMessageFlow.value = "Removed $packageName from Hard Block."
            }
        }
    }

    fun toggleAutoRestartOnBoot(enabled: Boolean) {
        runProtectedAction {
            EnforcementPrefs.setAutoRestartOnBootEnabled(getApplication(), enabled)
            autoRestartBootFlow.value = enabled
            bannerMessageFlow.value = if (enabled) {
                "Auto-resume on boot and app update enabled."
            } else {
                "Auto-resume on boot disabled."
            }
        }
    }

    fun setKgAgentDailyLimit(limitBytes: Long) {
        runProtectedAction {
            val snap = kgQuotaManager.setDailyLimitBytes(limitBytes)
            VpnStatusManager.updateKgAgentQuota(snap)
            val label = KgAgentQuotaManager.formatLimitLabel(limitBytes)
            bannerMessageFlow.value = if (limitBytes == KgAgentQuotaManager.LIMIT_OFF) {
                "KG Agent daily auto-kill limit turned off (packets remain hard-blocked)."
            } else {
                "KG Agent daily background limit set to $label."
            }
            AppNetworkVpnService.reloadRulesIfRunning(getApplication())
        }
    }

    fun resetKgAgentDailyQuota() {
        runProtectedAction {
            val snap = kgQuotaManager.resetToday()
            VpnStatusManager.updateKgAgentQuota(snap)
            bannerMessageFlow.value = "Today's KG Agent usage counters reset."
        }
    }

    fun killKgAgentBackgroundNow() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val extra = installedAppsFlow.value
                .flatMap { it.allPackageNames }
                .filter { KgAgentBlocker.isKgAgentPackage(it) }
            val installedKg = KgAgentQuotaManager.findInstalledKgAgentPackages(app, extra)
            val invoked = KgAgentQuotaManager.killBackgroundProcesses(app, installedKg)
            val snap = kgQuotaManager.recordAutoKill()
            VpnStatusManager.updateKgAgentQuota(snap)
            val targetPkg = installedKg.firstOrNull()
            rulesRepository.recordTrafficEvent(
                TrafficEventEntity(
                    packageName = targetPkg ?: KgAgentBlocker.CANONICAL_PACKAGES.first(),
                    appName = targetPkg?.let { KgAgentBlocker.displayNameFor(it) } ?: "KG Agent",
                    action = KgAgentQuotaManager.ACTION_KG_LIMIT_AUTO_STOP,
                    protocol = "MANUAL",
                    destination = "Background processes killed ($invoked)",
                    bytes = snap.peakTrackedBytes,
                    timestamp = System.currentTimeMillis(),
                ),
            )
            bannerMessageFlow.value = if (targetPkg != null) {
                "Killed cached KG Agent background processes. Use App Info to tap Force Stop if still active."
            } else {
                "Sent kill signal to canonical KG Agent packages (none currently detected installed)."
            }
        }
    }

    fun resolveKgAgentAppInfoPackage(): String? {
        val fromLoaded = installedAppsFlow.value
            .flatMap { app ->
                app.memberPackages.filter {
                    KgAgentBlocker.isKgAgent(it.packageName, it.appName)
                }.map { it.packageName }
            }
            .firstOrNull()
        if (fromLoaded != null) return fromLoaded
        val detected = KgAgentQuotaManager.findInstalledKgAgentPackage(getApplication())
        if (detected == null) {
            bannerMessageFlow.value = "No KG Agent / Knox Guard package is installed on this device."
        }
        return detected
    }

    fun toggleLan(item: AppNetworkItem) {
        if (guardKgAgentHardBlock(item)) return
        runProtectedAction {
            updateFlags(item, item.flags.copy(allowLan = !item.allowLan))
        }
    }

    fun toggleWifi(item: AppNetworkItem) {
        if (guardKgAgentHardBlock(item)) return
        runProtectedAction {
            updateFlags(item, item.flags.copy(allowWifi = !item.allowWifi))
        }
    }

    fun toggleData(item: AppNetworkItem) {
        if (guardKgAgentHardBlock(item)) return
        runProtectedAction {
            updateFlags(item, item.flags.copy(allowData = !item.allowData))
        }
    }

    fun toggleBypassVpn(item: AppNetworkItem) {
        if (guardKgAgentHardBlock(item)) return
        runProtectedAction {
            updateFlags(item, item.flags.copy(bypassVpn = !item.bypassVpn))
        }
    }

    private fun guardKgAgentHardBlock(item: AppNetworkItem): Boolean {
        if (item.isKgAgentHardBlocked) {
            bannerMessageFlow.value = "KG Agent is hard-blocked on all networks. Manage this in Profiles."
            return true
        }
        return false
    }

    private fun updateFlags(item: AppNetworkItem, newFlags: FirewallRuleFlags) {
        viewModelScope.launch {
            rulesRepository.setGroupFlags(item.info, newFlags)
            if (!VpnStatusManager.state.value.isRunning && !newFlags.isDefaultAllowAll()) {
                bannerMessageFlow.value = "Rule saved for ${item.info.appName}. Tap Activate to enforce."
            }
        }
    }

    fun setAppNetworkMode(app: InstalledAppInfo, mode: NetworkMode) {
        val normalizedCustom = KgAgentBlocker.normalizeCustomPackages(customHardBlockedFlow.value)
        val isHardBlocked = KgAgentBlocker.isHardBlocked(app.packageName, app.appName, normalizedCustom) ||
            app.memberPackages.any { KgAgentBlocker.isHardBlocked(it.packageName, it.appName, normalizedCustom) }
        if (kgAgentHardBlockFlow.value && isHardBlocked) {
            bannerMessageFlow.value = "This app is hard-blocked on all networks. Manage this list in Profiles."
            return
        }
        runProtectedAction {
            viewModelScope.launch {
                rulesRepository.setGroupMode(app, mode)
                if (!VpnStatusManager.state.value.isRunning && mode != NetworkMode.AUTO) {
                    bannerMessageFlow.value = "Rule saved for ${app.appName}. Tap Activate to enforce."
                }
            }
        }
    }

    fun applyPreset(preset: RoutingPreset) {
        runProtectedAction {
            viewModelScope.launch {
                val preserveKg = kgAgentHardBlockFlow.value
                val count = rulesRepository.applyPreset(
                    preset = preset,
                    apps = installedAppsFlow.value,
                    preserveKgAgentBlock = preserveKg,
                    customHardBlockedPackages = customHardBlockedFlow.value,
                )
                AppNetworkVpnService.reloadRulesIfRunning(getApplication())
                bannerMessageFlow.value = when (preset) {
                    RoutingPreset.RESET_AUTO -> if (preserveKg) {
                        "All apps restored to Auto (KG Agent stays hard-blocked)."
                    } else {
                        "All apps and UID groups restored to default Allow."
                    }
                    else -> "${preset.title} applied to $count apps/UID groups."
                }
            }
        }
    }

    fun clearBannerMessage() {
        bannerMessageFlow.value = null
    }

    fun clearTrafficLogs() {
        runProtectedAction {
            viewModelScope.launch {
                rulesRepository.clearTrafficEvents()
            }
        }
    }

    fun exportRulesToUri(uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val rules = rulesRepository.getAllRules()
                    val customHardBlocked = EnforcementPrefs.getCustomHardBlockedPackages(app)
                        .sortedBy { it.lowercase() }
                    val blockedIps = EnforcementPrefs.getBlockedIpEntries(app)
                        .sorted()
                    val panicExcluded = EnforcementPrefs.getPanicFreezeExcludedPackages(app)
                        .sortedBy { it.lowercase() }
                    val payload = RulesBackupPayload(
                        exportedAtMs = System.currentTimeMillis(),
                        settings = RulesBackupSettings(
                            isWhitelistMode = EnforcementPrefs.isWhitelistMode(app),
                            blockUnlistedSystemOnMobile = EnforcementPrefs.isBlockUnlistedSystemOnMobileEnabled(app),
                            kgAgentHardBlockEnabled = EnforcementPrefs.isKgAgentHardBlockEnabled(app),
                            autoRestartOnBootEnabled = EnforcementPrefs.isAutoRestartOnBootEnabled(app),
                            kgAgentDailyLimitBytes = kgQuotaManager.snapshot().dailyLimitBytes,
                            screenOffLockdownEnabled = EnforcementPrefs.isScreenOffLockdownEnabled(app),
                            autoBlockNewAppsEnabled = EnforcementPrefs.isAutoBlockNewAppsEnabled(app),
                        ),
                        customHardBlockedPackages = customHardBlocked,
                        blockedIpEntries = blockedIps,
                        panicFreezeExcludedPackages = panicExcluded,
                        rules = rules,
                        privacy = EnforcementPrefs.getPrivacyConfig(app).let { p ->
                            RulesBackupPrivacySettings(
                                torEnabled = p.torEnabled,
                                dnsEnabled = p.dnsEnabled,
                                i2pEnabled = p.i2pEnabled,
                                dnsProviderId = p.dnsProvider.id,
                                customDohUrl = p.customDohUrl,
                                dnsStrictMode = p.dnsStrictMode,
                                proxyStrictMode = p.proxyStrictMode,
                                blockLeakBypasses = p.blockLeakBypasses,
                                blockedDomains = p.blockedDomains.sorted(),
                                torUseBuiltIn = p.torUseBuiltIn,
                                torHost = p.torHost,
                                torPort = p.torPort,
                                i2pHost = p.i2pHost,
                                i2pPort = p.i2pPort,
                            )
                        },
                    )
                    val json = RulesBackupManager.encode(payload)
                    val output = app.contentResolver.openOutputStream(uri, "wt")
                        ?: app.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open backup destination.")
                    output.use { stream ->
                        stream.write(json.toByteArray(Charsets.UTF_8))
                        stream.flush()
                    }
                    payload.rules.size to payload.customHardBlockedPackages.size
                }
            }
            result.onSuccess { (ruleCount, customCount) ->
                bannerMessageFlow.value =
                    "Backup saved ($ruleCount rules, $customCount custom hard-blocked apps)."
            }.onFailure { err ->
                bannerMessageFlow.value =
                    "Backup failed: ${err.message ?: "Unable to write file."}"
            }
        }
    }

    fun importRulesFromUri(uri: Uri) {
        runProtectedAction {
            viewModelScope.launch {
                val app = getApplication<Application>()
                val parsedResult = withContext(Dispatchers.IO) {
                    runCatching {
                        val rawJson = readTextWithSizeLimit(app, uri, RulesBackupManager.MAX_BACKUP_BYTES)
                        RulesBackupManager.decode(rawJson).getOrThrow()
                    }
                }
                val payload = parsedResult.getOrElse { err ->
                    bannerMessageFlow.value =
                        "Restore failed: ${err.message ?: "Invalid backup file."}"
                    return@launch
                }

                val customSet = payload.customHardBlockedPackages.toSet()
                val normalizedIpSet = IpBlocklistMatcher.normalizeEntries(payload.blockedIpEntries).toSet()
                val panicExcludedSet = payload.panicFreezeExcludedPackages.toSet()
                var restoredDomainCount = 0
                val applyResult = withContext(Dispatchers.IO) {
                    runCatching {
                        // Commit atomic SQLite rule replacement FIRST so preferences are never left half-applied on DB error
                        rulesRepository.replaceAllRules(payload.rules)
                        if (payload.settings.kgAgentHardBlockEnabled) {
                            rulesRepository.ensureKgAgentHardBlockRules(
                                installedAppsFlow.value,
                                customSet,
                            )
                        }

                        EnforcementPrefs.setWhitelistMode(app, payload.settings.isWhitelistMode)
                        EnforcementPrefs.setBlockUnlistedSystemOnMobileEnabled(
                            app,
                            payload.settings.blockUnlistedSystemOnMobile,
                        )
                        EnforcementPrefs.setKgAgentHardBlockEnabled(
                            app,
                            payload.settings.kgAgentHardBlockEnabled,
                        )
                        EnforcementPrefs.setAutoRestartOnBootEnabled(
                            app,
                            payload.settings.autoRestartOnBootEnabled,
                        )
                        EnforcementPrefs.setScreenOffLockdownEnabled(
                            app,
                            payload.settings.screenOffLockdownEnabled,
                        )
                        EnforcementPrefs.setAutoBlockNewAppsEnabled(
                            app,
                            payload.settings.autoBlockNewAppsEnabled,
                        )
                        EnforcementPrefs.setCustomHardBlockedPackages(app, customSet)
                        EnforcementPrefs.setBlockedIpEntries(app, normalizedIpSet)
                        EnforcementPrefs.setPanicFreezeExcludedPackages(app, panicExcludedSet)
                        payload.privacy?.let { p ->
                            val cleanedDomains = p.blockedDomains
                                .mapNotNull { PrivacyValidators.normalizeDomain(it) }
                                .toSet()
                            restoredDomainCount = cleanedDomains.size
                            val safeDohUrl = if (PrivacyValidators.validateDohUrl(p.customDohUrl) == null) {
                                p.customDohUrl.trim()
                            } else {
                                ""
                            }
                            val safeTor = PrivacyValidators.validateProxyEndpoint(p.torHost, p.torPort.toString())
                                ?: (PrivacyConfig.DEFAULT_LOCAL_HOST to PrivacyConfig.DEFAULT_TOR_SOCKS_PORT)
                            val safeI2p = PrivacyValidators.validateProxyEndpoint(p.i2pHost, p.i2pPort.toString())
                                ?: (PrivacyConfig.DEFAULT_LOCAL_HOST to PrivacyConfig.DEFAULT_I2P_SOCKS_PORT)
                            EnforcementPrefs.savePrivacyConfig(
                                app,
                                PrivacyConfig(
                                    torEnabled = p.torEnabled,
                                    dnsEnabled = p.dnsEnabled,
                                    i2pEnabled = p.i2pEnabled,
                                    dnsProvider = DnsProvider.fromId(p.dnsProviderId),
                                    customDohUrl = safeDohUrl,
                                    dnsStrictMode = p.dnsStrictMode,
                                    proxyStrictMode = p.proxyStrictMode,
                                    blockLeakBypasses = p.blockLeakBypasses,
                                    blockedDomains = cleanedDomains,
                                    torUseBuiltIn = p.torUseBuiltIn,
                                    torHost = safeTor.first,
                                    torPort = safeTor.second,
                                    i2pHost = safeI2p.first,
                                    i2pPort = safeI2p.second,
                                ),
                            )
                        }

                        val quotaSnap = kgQuotaManager.setDailyLimitBytes(payload.settings.kgAgentDailyLimitBytes)
                        VpnStatusManager.updateKgAgentQuota(quotaSnap)
                    }
                }

                applyResult.onFailure { err ->
                    bannerMessageFlow.value =
                        "Restore failed: ${err.message ?: "Unable to apply backup safely."}"
                    return@launch
                }

                isWhitelistModeFlow.value = payload.settings.isWhitelistMode
                blockSystemMobileFlow.value = payload.settings.blockUnlistedSystemOnMobile
                kgAgentHardBlockFlow.value = payload.settings.kgAgentHardBlockEnabled
                autoRestartBootFlow.value = payload.settings.autoRestartOnBootEnabled
                screenOffLockdownFlow.value = payload.settings.screenOffLockdownEnabled
                autoBlockNewAppsFlow.value = payload.settings.autoBlockNewAppsEnabled
                customHardBlockedFlow.value = customSet
                blockedIpEntriesFlow.value = normalizedIpSet
                panicFreezeExcludedFlow.value = panicExcludedSet
                VpnStatusManager.updatePowerGuardFlags(
                    panicFreezeActive = panicFreezeFlow.value,
                    screenOffLockdownActive = VpnStatusManager.state.value.screenOffLockdownActive,
                    panicFreezeExcludedCount = panicExcludedSet.size,
                )
                if (payload.privacy != null) {
                    PrivacyStatusManager.notifyConfigRestored()
                }

                AppNetworkVpnService.reloadRulesIfRunning(app)
                val privacySuffix = if (payload.privacy != null) " & $restoredDomainCount DNS rules" else ""
                bannerMessageFlow.value =
                    "Restored ${payload.rules.size} rules, ${customSet.size} hard-blocked apps, ${normalizedIpSet.size} IP rules$privacySuffix."
            }
        }
    }

    private fun readTextWithSizeLimit(context: Context, uri: Uri, maxBytes: Int): String {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not open selected backup file.")
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("Backup file is too large (max 5 MB).")
                }
                out.write(buffer, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    fun prepareVpnIntent(): Intent? {
        return VpnService.prepare(getApplication())
    }

    fun startVpnRouter() {
        AppNetworkVpnService.startService(getApplication())
        bannerMessageFlow.value = null
    }

    fun stopVpnRouter() {
        runProtectedAction {
            AppNetworkVpnService.stopService(getApplication())
        }
    }

    fun launchTargetApp(packageName: String) {
        val intent = appsRepository.getLaunchIntent(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return
        runCatching { getApplication<Application>().startActivity(intent) }
    }

    private fun resolveEffectiveStatus(
        mode: NetworkMode,
        allowLan: Boolean,
        bypassVpn: Boolean,
        net: DeviceNetworkState,
        vpnRunning: Boolean,
    ): String {
        if (bypassVpn) return "Bypassing VPN"
        if (!vpnRunning && (mode != NetworkMode.AUTO || !allowLan)) {
            return "Rule saved • Shield paused"
        }
        if (mode == NetworkMode.AUTO && !allowLan) return "LAN Blocked • Internet Auto"
        return when (mode) {
            NetworkMode.AUTO -> when {
                net.wifiConnected -> "Allowed on Wi-Fi"
                net.mobileConnected -> "Allowed on Mobile Data"
                else -> "Allowed (Auto)"
            }
            NetworkMode.WIFI_ONLY -> if (net.wifiConnected) "Wi-Fi Only" else "Blocked (No Wi-Fi)"
            NetworkMode.MOBILE_ONLY -> if (net.mobileConnected) "Mobile Data Only" else "Blocked (No Mobile)"
            NetworkMode.BLOCKED -> if (allowLan) "LAN Only (Internet Blocked)" else "Blocked Offline"
        }
    }

    companion object {
        private const val PREFS_NAME = "netswitch_firewall_prefs"
        private const val KEY_WHITELIST_MODE = "is_whitelist_mode"
        private const val KEY_SHOW_SYSTEM = "show_system_apps"
    }
}
