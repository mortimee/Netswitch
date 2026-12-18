package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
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
import com.example.data.RulesRepository
import com.example.data.TrafficEventEntity
import com.example.security.SecurityManager
import com.example.vpn.AppNetworkVpnService
import com.example.vpn.VpnRuntimeState
import com.example.vpn.VpnStatusManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    val apps: List<AppNetworkItem> = emptyList(),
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
    val isWhitelistMode: Boolean = false,
    val showSystemApps: Boolean = true,
    val searchQuery: String = "",
    val selectedFilter: AppFilterTab = AppFilterTab.ALL,
    val sortOrder: AppSortOrder = AppSortOrder.RULE_PRIORITY,
    val deviceNetworkState: DeviceNetworkState = DeviceNetworkState(),
    val vpnState: VpnRuntimeState = VpnRuntimeState(),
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
    private val searchQueryFlow = MutableStateFlow("")
    private val selectedFilterFlow = MutableStateFlow(AppFilterTab.ALL)
    private val sortOrderFlow = MutableStateFlow(AppSortOrder.RULE_PRIORITY)
    private val isWhitelistModeFlow = MutableStateFlow(prefs.getBoolean(KEY_WHITELIST_MODE, false))
    private val showSystemAppsFlow = MutableStateFlow(prefs.getBoolean(KEY_SHOW_SYSTEM, true))
    private val bannerMessageFlow = MutableStateFlow<String?>(null)

    private data class FilterParams(
        val query: String,
        val filter: AppFilterTab,
        val sort: AppSortOrder,
        val isWhitelist: Boolean,
        val showSystem: Boolean,
        val banner: String?,
    )

    private val filterParamsFlow = combine(
        searchQueryFlow,
        selectedFilterFlow,
        sortOrderFlow,
        isWhitelistModeFlow,
        combine(showSystemAppsFlow, bannerMessageFlow) { showSys, banner -> showSys to banner },
    ) { query, filter, sort, isWhitelist, (showSys, banner) ->
        FilterParams(query, filter, sort, isWhitelist, showSys, banner)
    }

    val uiState: StateFlow<AppsUiState> = combine(
        isLoadingFlow,
        installedAppsFlow,
        rulesRepository.ruleEntitiesByPackage,
        filterParamsFlow,
        combine(networkMonitor.state, VpnStatusManager.state) { net, vpn -> net to vpn },
    ) { loading, installed, ruleEntities, params, (netState, vpnState) ->
        val queryTrimmed = params.query.trim()
        val items = installed.map { app ->
            val entity = app.allPackageNames.asSequence()
                .mapNotNull { ruleEntities[it] }
                .firstOrNull()

            val allowLan = entity?.allowLan ?: true
            val allowWifi = entity?.allowWifi ?: true
            val allowData = entity?.allowData ?: true
            val bypassVpn = entity?.bypassVpn ?: false
            val mode = entity?.networkMode ?: NetworkMode.AUTO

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
                effectiveStatusText = resolveEffectiveStatus(mode, allowLan, bypassVpn, netState, vpnState.isRunning),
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

        val filtered = items.filter { item ->
            val matchesSystem = params.showSystem || !item.info.isSystemApp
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

        // Always keep special Kernel/System rows pinned at the top like InviZible Pro
        val sorted = filtered.sortedWith(
            compareBy<AppNetworkItem> { !it.info.isSpecialKernelEntry }
                .thenBy { if (it.info.isSpecialKernelEntry) it.info.uid else Int.MAX_VALUE }
                .thenBy { it.info.isSystemApp }
                .thenBy { it.info.appName.lowercase() },
        )

        AppsUiState(
            isLoading = loading,
            apps = sorted,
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
            isWhitelistMode = params.isWhitelist,
            showSystemApps = params.showSystem,
            searchQuery = params.query,
            selectedFilter = params.filter,
            sortOrder = params.sort,
            deviceNetworkState = netState,
            vpnState = vpnState,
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

    init {
        networkMonitor.start()
        refreshInstalledApps()
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            isLoadingFlow.value = true
            installedAppsFlow.value = appsRepository.loadInstalledApps()
            isLoadingFlow.value = false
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
            isWhitelistModeFlow.value = enabled
            prefs.edit().putBoolean(KEY_WHITELIST_MODE, enabled).apply()
            bannerMessageFlow.value = if (enabled) {
                "Whitelist mode selected — allow only the apps you turn green."
            } else {
                "Blacklist mode selected — block only the apps you turn red."
            }
        }
    }

    fun onToggleShowSystemApps() {
        val next = !showSystemAppsFlow.value
        showSystemAppsFlow.value = next
        prefs.edit().putBoolean(KEY_SHOW_SYSTEM, next).apply()
    }

    fun toggleLan(item: AppNetworkItem) {
        runProtectedAction {
            updateFlags(item, item.flags.copy(allowLan = !item.allowLan))
        }
    }

    fun toggleWifi(item: AppNetworkItem) {
        runProtectedAction {
            updateFlags(item, item.flags.copy(allowWifi = !item.allowWifi))
        }
    }

    fun toggleData(item: AppNetworkItem) {
        runProtectedAction {
            updateFlags(item, item.flags.copy(allowData = !item.allowData))
        }
    }

    fun toggleBypassVpn(item: AppNetworkItem) {
        runProtectedAction {
            updateFlags(item, item.flags.copy(bypassVpn = !item.bypassVpn))
        }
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
                val count = rulesRepository.applyPreset(preset, installedAppsFlow.value)
                bannerMessageFlow.value = when (preset) {
                    RoutingPreset.RESET_AUTO -> "All apps and UID groups restored to default Allow."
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
