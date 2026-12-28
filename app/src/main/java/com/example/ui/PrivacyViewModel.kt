package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.privacy.DnsProvider
import com.example.privacy.DnsQueryLogEntry
import com.example.privacy.DohDnsResolver
import com.example.privacy.EmbeddedTorController
import com.example.privacy.ModuleStatus
import com.example.privacy.PrivacyConfig
import com.example.privacy.PrivacyRuntimeState
import com.example.privacy.PrivacyStatusManager
import com.example.privacy.PrivacyTab
import com.example.privacy.PrivacyValidators
import com.example.privacy.ProxyAppDetector
import com.example.privacy.Socks5ProxyClient
import com.example.vpn.AppNetworkVpnService
import com.example.vpn.EnforcementPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PrivacyUiState(
    val selectedTab: PrivacyTab = PrivacyTab.MAIN,
    val config: PrivacyConfig = PrivacyConfig(),
    val runtime: PrivacyRuntimeState = PrivacyRuntimeState(),
    val dnsLog: List<DnsQueryLogEntry> = emptyList(),
    val message: String? = null,
)

class PrivacyViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val _config = MutableStateFlow(EnforcementPrefs.getPrivacyConfig(appContext))
    private val _selectedTab = MutableStateFlow(PrivacyTab.MAIN)
    private val _message = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow(
        PrivacyUiState(
            selectedTab = _selectedTab.value,
            config = _config.value,
            runtime = PrivacyStatusManager.state.value,
            dnsLog = PrivacyStatusManager.dnsLog.value,
        ),
    )
    val uiState: StateFlow<PrivacyUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            PrivacyStatusManager.state.collect { rt ->
                _uiState.update { it.copy(runtime = rt) }
            }
        }
        viewModelScope.launch {
            PrivacyStatusManager.dnsLog.collect { entries ->
                _uiState.update { it.copy(dnsLog = entries) }
            }
        }
        viewModelScope.launch {
            PrivacyStatusManager.configSyncToken.collect {
                val latest = EnforcementPrefs.getPrivacyConfig(appContext)
                _config.value = latest
                _uiState.update { it.copy(config = latest) }
            }
        }
        refreshInstalledCompanionApps()
    }

    fun selectTab(tab: PrivacyTab) {
        _selectedTab.value = tab
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == PrivacyTab.TOR || tab == PrivacyTab.I2P || tab == PrivacyTab.MAIN) {
            refreshInstalledCompanionApps()
        }
    }

    fun clearMessage() {
        _message.value = null
        _uiState.update { it.copy(message = null) }
    }

    fun setTorEnabled(enabled: Boolean) {
        updateConfig { it.copy(torEnabled = enabled) }
        if (enabled && !_config.value.torUseBuiltIn) probeTorProxy()
    }

    fun setTorUseBuiltIn(useBuiltIn: Boolean) {
        updateConfig { it.copy(torUseBuiltIn = useBuiltIn) }
        if (!useBuiltIn && _config.value.torEnabled) {
            probeTorProxy()
        }
    }

    fun requestNewTorIdentity() {
        EmbeddedTorController.requestNewIdentity { _, msg ->
            postMessage(msg)
        }
    }

    fun setDnsEnabled(enabled: Boolean) {
        updateConfig { it.copy(dnsEnabled = enabled) }
    }

    fun setI2pEnabled(enabled: Boolean) {
        updateConfig { it.copy(i2pEnabled = enabled) }
        if (enabled) probeI2pProxy()
    }

    fun setDnsStrictMode(enabled: Boolean) {
        updateConfig { it.copy(dnsStrictMode = enabled) }
    }

    fun setProxyStrictMode(enabled: Boolean) {
        updateConfig { it.copy(proxyStrictMode = enabled) }
    }

    fun setBlockLeakBypasses(enabled: Boolean) {
        updateConfig { it.copy(blockLeakBypasses = enabled) }
    }

    fun clearDnsLog() {
        PrivacyStatusManager.clearDnsLog()
    }

    fun addBlockedDomain(rawDomain: String): String? {
        val normalized = PrivacyValidators.normalizeDomain(rawDomain)
            ?: return "Enter a valid domain (e.g. ads.example.com or *.tracker.net)."
        if (normalized in _config.value.blockedDomains) {
            return "$normalized is already blocked."
        }
        updateConfig { it.copy(blockedDomains = it.blockedDomains + normalized) }
        return null
    }

    fun removeBlockedDomain(domain: String) {
        val normalized = domain.trim().lowercase()
        updateConfig { it.copy(blockedDomains = it.blockedDomains - normalized) }
    }

    fun addPresetBlockedDomains(label: String, domains: Collection<String>) {
        val normalized = domains.mapNotNull { PrivacyValidators.normalizeDomain(it) }.toSet()
        if (normalized.isEmpty()) return
        val beforeSize = _config.value.blockedDomains.size
        updateConfig { it.copy(blockedDomains = it.blockedDomains + normalized) }
        val added = _config.value.blockedDomains.size - beforeSize
        postMessage(
            if (added > 0) "Added $added $label domains." else "$label domains are already blocked.",
        )
    }

    fun selectDnsProvider(provider: DnsProvider) {
        updateConfig { it.copy(dnsProvider = provider) }
    }

    fun saveCustomDohUrl(rawUrl: String): String? {
        val error = PrivacyValidators.validateDohUrl(rawUrl)
        if (error != null) return error
        updateConfig {
            it.copy(
                dnsProvider = DnsProvider.CUSTOM,
                customDohUrl = rawUrl.trim(),
            )
        }
        postMessage("Custom DoH resolver saved.")
        return null
    }

    fun saveTorEndpoint(hostRaw: String, portRaw: String): Boolean {
        val parsed = PrivacyValidators.validateProxyEndpoint(hostRaw, portRaw)
        if (parsed == null) {
            postMessage("Enter a valid Tor host and port (1–65535).")
            return false
        }
        updateConfig { it.copy(torHost = parsed.first, torPort = parsed.second) }
        probeTorProxy()
        return true
    }

    fun saveI2pEndpoint(hostRaw: String, portRaw: String): Boolean {
        val parsed = PrivacyValidators.validateProxyEndpoint(hostRaw, portRaw)
        if (parsed == null) {
            postMessage("Enter a valid I2P host and port (1–65535).")
            return false
        }
        updateConfig { it.copy(i2pHost = parsed.first, i2pPort = parsed.second) }
        probeI2pProxy()
        return true
    }

    fun testDohResolver() {
        val targetUrl = _config.value.activeDohUrl
        val validationError = PrivacyValidators.validateDohUrl(targetUrl)
        if (validationError != null) {
            PrivacyStatusManager.update { it.copy(dnsLastTestMessage = validationError) }
            return
        }
        PrivacyStatusManager.update {
            it.copy(isTestingDns = true, dnsLastTestMessage = "Testing $targetUrl...")
        }
        viewModelScope.launch(Dispatchers.IO) {
            val resolver = DohDnsResolver(dohUrlProvider = { targetUrl })
            val result = resolver.testResolver(targetUrl)
            PrivacyStatusManager.update {
                it.copy(
                    isTestingDns = false,
                    dnsLastLatencyMs = if (result.success) result.latencyMs else it.dnsLastLatencyMs,
                    dnsLastTestMessage = result.message,
                )
            }
        }
    }

    fun probeTorProxy() {
        val cfg = _config.value
        val host = if (cfg.torUseBuiltIn) PrivacyConfig.DEFAULT_LOCAL_HOST else cfg.torHost
        val port = if (cfg.torUseBuiltIn) (EmbeddedTorController.currentSocksPort() ?: cfg.torPort) else cfg.torPort
        PrivacyStatusManager.update {
            it.copy(
                isProbingTor = true,
                torStatus = ModuleStatus.CHECKING,
                torStatusDetail = "Checking $host:$port...",
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = Socks5ProxyClient.probeSocks5(host, port)
            PrivacyStatusManager.update {
                it.copy(
                    isProbingTor = false,
                    torStatus = when {
                        res.reachable -> ModuleStatus.ACTIVE
                        cfg.torEnabled -> ModuleStatus.UNAVAILABLE
                        else -> ModuleStatus.STOPPED
                    },
                    torStatusDetail = if (res.reachable && cfg.torUseBuiltIn) {
                        "Active · Built-in Tor ($host:$port)"
                    } else {
                        res.message
                    },
                    torLastLatencyMs = if (res.reachable) res.latencyMs else 0L,
                )
            }
            if (res.reachable) {
                AppNetworkVpnService.reloadRulesIfRunning(appContext)
            }
        }
    }

    fun probeI2pProxy() {
        val cfg = _config.value
        PrivacyStatusManager.update {
            it.copy(
                isProbingI2p = true,
                i2pStatus = ModuleStatus.CHECKING,
                i2pStatusDetail = "Checking ${cfg.i2pHost}:${cfg.i2pPort}...",
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = Socks5ProxyClient.probeSocks5(cfg.i2pHost, cfg.i2pPort)
            PrivacyStatusManager.update {
                it.copy(
                    isProbingI2p = false,
                    i2pStatus = when {
                        res.reachable -> ModuleStatus.ACTIVE
                        cfg.i2pEnabled -> ModuleStatus.UNAVAILABLE
                        else -> ModuleStatus.STOPPED
                    },
                    i2pStatusDetail = res.message,
                    i2pLastLatencyMs = if (res.reachable) res.latencyMs else 0L,
                )
            }
            if (res.reachable) {
                AppNetworkVpnService.reloadRulesIfRunning(appContext)
            }
        }
    }

    fun refreshInstalledCompanionApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val torPkg = ProxyAppDetector.findInstalledPackage(appContext, ProxyAppDetector.TOR_PACKAGES)
            val i2pPkg = ProxyAppDetector.findInstalledPackage(appContext, ProxyAppDetector.I2P_PACKAGES)
            PrivacyStatusManager.update {
                it.copy(
                    torAppInstalled = torPkg != null,
                    torAppPackage = torPkg,
                    i2pAppInstalled = i2pPkg != null,
                    i2pAppPackage = i2pPkg,
                )
            }
        }
    }

    fun openOrGetTorApp() {
        val pkg = _uiState.value.runtime.torAppPackage
            ?: ProxyAppDetector.findInstalledPackage(appContext, ProxyAppDetector.TOR_PACKAGES)
        if (pkg != null) {
            runCatching { appContext.sendBroadcast(ProxyAppDetector.buildOrbotStartIntent(appContext)) }
            val launch = ProxyAppDetector.buildLaunchIntent(appContext, pkg)
            if (launch != null) {
                runCatching { appContext.startActivity(launch) }
            }
        } else {
            runCatching {
                appContext.startActivity(ProxyAppDetector.buildOpenUrlIntent(ProxyAppDetector.ORBOT_PLAY_STORE_URL))
            }
        }
    }

    fun openOrGetI2pApp() {
        val pkg = _uiState.value.runtime.i2pAppPackage
            ?: ProxyAppDetector.findInstalledPackage(appContext, ProxyAppDetector.I2P_PACKAGES)
        if (pkg != null) {
            val launch = ProxyAppDetector.buildLaunchIntent(appContext, pkg)
            if (launch != null) {
                runCatching { appContext.startActivity(launch) }
            }
        } else {
            runCatching {
                appContext.startActivity(ProxyAppDetector.buildOpenUrlIntent(ProxyAppDetector.I2PD_PLAY_STORE_URL))
            }
        }
    }

    private fun updateConfig(transform: (PrivacyConfig) -> PrivacyConfig) {
        val updated = transform(_config.value)
        _config.value = updated
        EnforcementPrefs.savePrivacyConfig(appContext, updated)
        _uiState.update { it.copy(config = updated) }
        AppNetworkVpnService.reloadRulesIfRunning(appContext)
    }

    private fun postMessage(text: String) {
        _message.value = text
        _uiState.update { it.copy(message = text) }
    }
}
