package com.example.privacy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.URI

enum class PrivacyTab(val label: String) {
    MAIN("MAIN"),
    DNS("DNS"),
    TOR("TOR"),
    I2P("I2P"),
}

enum class DnsProvider(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val dohUrl: String,
) {
    CLOUDFLARE(
        id = "cloudflare",
        displayName = "Cloudflare",
        subtitle = "Fast encrypted DNS-over-HTTPS (1.1.1.1)",
        dohUrl = "https://1.1.1.1/dns-query",
    ),
    CLOUDFLARE_SECURITY(
        id = "cloudflare_security",
        displayName = "Cloudflare Security",
        subtitle = "Blocks malware & phishing domains",
        dohUrl = "https://security.cloudflare-dns.com/dns-query",
    ),
    QUAD9(
        id = "quad9",
        displayName = "Quad9",
        subtitle = "Non-profit malware blocking DoH (9.9.9.9)",
        dohUrl = "https://dns.quad9.net/dns-query",
    ),
    ADGUARD(
        id = "adguard",
        displayName = "AdGuard DNS",
        subtitle = "Blocks ads, trackers & phishing",
        dohUrl = "https://dns.adguard-dns.com/dns-query",
    ),
    CUSTOM(
        id = "custom",
        displayName = "Custom DoH",
        subtitle = "Use your own HTTPS RFC 8484 resolver URL",
        dohUrl = "",
    );

    companion object {
        fun fromId(id: String?): DnsProvider =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CLOUDFLARE
    }
}

enum class ModuleStatus {
    STOPPED,
    CHECKING,
    ACTIVE,
    UNAVAILABLE,
    ERROR,
}

data class PrivacyConfig(
    val torEnabled: Boolean = false,
    val dnsEnabled: Boolean = false,
    val i2pEnabled: Boolean = false,
    val dnsProvider: DnsProvider = DnsProvider.CLOUDFLARE,
    val customDohUrl: String = "",
    val dnsStrictMode: Boolean = false,
    val proxyStrictMode: Boolean = false,
    val blockedDomains: Set<String> = emptySet(),
    val torHost: String = DEFAULT_LOCAL_HOST,
    val torPort: Int = DEFAULT_TOR_SOCKS_PORT,
    val i2pHost: String = DEFAULT_LOCAL_HOST,
    val i2pPort: Int = DEFAULT_I2P_SOCKS_PORT,
) {
    val activeDohUrl: String
        get() = if (dnsProvider == DnsProvider.CUSTOM) customDohUrl.trim() else dnsProvider.dohUrl

    val anyModuleEnabled: Boolean
        get() = torEnabled || dnsEnabled || i2pEnabled

    companion object {
        const val DEFAULT_LOCAL_HOST = "127.0.0.1"
        const val DEFAULT_TOR_SOCKS_PORT = 9050
        const val DEFAULT_I2P_SOCKS_PORT = 4447
    }
}

data class PrivacyRuntimeState(
    val dnsStatus: ModuleStatus = ModuleStatus.STOPPED,
    val dnsStatusDetail: String = "Stopped",
    val dnsQueriesForwarded: Long = 0L,
    val dnsBlockedCount: Long = 0L,
    val dnsCacheHits: Long = 0L,
    val dnsErrors: Long = 0L,
    val dnsLastLatencyMs: Long = 0L,
    val dnsLastTestMessage: String? = null,
    val isTestingDns: Boolean = false,
    val torStatus: ModuleStatus = ModuleStatus.STOPPED,
    val torStatusDetail: String = "Stopped",
    val torProxiedConnections: Long = 0L,
    val torProxyErrors: Long = 0L,
    val torLastLatencyMs: Long = 0L,
    val torAppInstalled: Boolean = false,
    val torAppPackage: String? = null,
    val isProbingTor: Boolean = false,
    val i2pStatus: ModuleStatus = ModuleStatus.STOPPED,
    val i2pStatusDetail: String = "Stopped",
    val i2pProxiedConnections: Long = 0L,
    val i2pProxyErrors: Long = 0L,
    val i2pLastLatencyMs: Long = 0L,
    val i2pAppInstalled: Boolean = false,
    val i2pAppPackage: String? = null,
    val isProbingI2p: Boolean = false,
    val proxyKillSwitchDrops: Long = 0L,
)

object PrivacyStatusManager {
    private val _state = MutableStateFlow(PrivacyRuntimeState())
    val state: StateFlow<PrivacyRuntimeState> = _state.asStateFlow()

    private val _configSyncToken = MutableStateFlow(0L)
    val configSyncToken: StateFlow<Long> = _configSyncToken.asStateFlow()

    fun notifyConfigRestored() {
        _configSyncToken.update { it + 1L }
    }

    fun update(transform: (PrivacyRuntimeState) -> PrivacyRuntimeState) {
        _state.update(transform)
    }

    fun recordDnsSuccess(latencyMs: Long, cacheHit: Boolean) {
        _state.update {
            it.copy(
                dnsQueriesForwarded = it.dnsQueriesForwarded + 1L,
                dnsCacheHits = if (cacheHit) it.dnsCacheHits + 1L else it.dnsCacheHits,
                dnsLastLatencyMs = if (cacheHit) it.dnsLastLatencyMs else latencyMs,
            )
        }
    }

    fun recordDnsBlocked() {
        _state.update { it.copy(dnsBlockedCount = it.dnsBlockedCount + 1L) }
    }

    fun recordDnsError() {
        _state.update { it.copy(dnsErrors = it.dnsErrors + 1L) }
    }

    fun recordTorConnection() {
        _state.update { it.copy(torProxiedConnections = it.torProxiedConnections + 1L) }
    }

    fun recordTorError() {
        _state.update { it.copy(torProxyErrors = it.torProxyErrors + 1L) }
    }

    fun recordI2pConnection() {
        _state.update { it.copy(i2pProxiedConnections = it.i2pProxiedConnections + 1L) }
    }

    fun recordI2pError() {
        _state.update { it.copy(i2pProxyErrors = it.i2pProxyErrors + 1L) }
    }

    fun recordProxyKillSwitchDrop() {
        _state.update { it.copy(proxyKillSwitchDrops = it.proxyKillSwitchDrops + 1L) }
    }

    fun markServiceStopped() {
        _state.update {
            it.copy(
                dnsStatus = ModuleStatus.STOPPED,
                dnsStatusDetail = "Stopped",
                torStatus = ModuleStatus.STOPPED,
                torStatusDetail = "Stopped",
                i2pStatus = ModuleStatus.STOPPED,
                i2pStatusDetail = "Stopped",
            )
        }
    }
}

class DomainBlocklistMatcher(entries: Collection<String>) {
    private val normalizedDomains: Set<String> = entries
        .mapNotNull { PrivacyValidators.normalizeDomain(it) }
        .toHashSet()

    val isEmpty: Boolean
        get() = normalizedDomains.isEmpty()

    val size: Int
        get() = normalizedDomains.size

    fun isBlocked(rawDomain: String?): Boolean {
        if (normalizedDomains.isEmpty() || rawDomain.isNullOrBlank()) return false
        var candidate = rawDomain.trim().trimEnd('.').lowercase()
        if (candidate.isEmpty()) return false
        while (true) {
            if (candidate in normalizedDomains) return true
            val dotIdx = candidate.indexOf('.')
            if (dotIdx < 0 || dotIdx == candidate.lastIndex) return false
            candidate = candidate.substring(dotIdx + 1)
        }
    }
}

object DomainBlocklistPresets {
    val SAMSUNG_TELEMETRY = listOf(
        "metrics.samsung.com",
        "analytics.samsung.com",
        "diagmon-serviceapi.samsungcloud.com",
        "dc.samsungcloud.com",
    )

    val AD_NETWORKS = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "app-measurement.com",
    )

    val SOCIAL_TRACKERS = listOf(
        "graph.facebook.com",
        "analytics.tiktok.com",
        "ads-api.twitter.com",
    )
}

object PrivacyValidators {
    private val DOMAIN_LABEL_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")

    fun validateDohUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "Enter a valid HTTPS DoH URL (e.g. https://1.1.1.1/dns-query)."
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return "Invalid URL format."
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return "DoH resolver URL must start with https://"
        }
        val host = uri.host
        if (host.isNullOrBlank()) {
            return "DoH URL must include a valid hostname."
        }
        return null
    }

    fun normalizeDomain(raw: String): String? {
        var cleaned = raw.trim().lowercase()
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("*.")) cleaned = cleaned.removePrefix("*.")
        cleaned = cleaned.trimEnd('.')
        if (cleaned.length > 253 || !cleaned.contains('.')) return null
        val labels = cleaned.split('.')
        if (labels.any { it.isEmpty() || !DOMAIN_LABEL_REGEX.matches(it) }) return null
        // Reject raw IPv4 strings (users should add those to the IP/CIDR blocklist)
        if (labels.all { label -> label.all { it.isDigit() } }) return null
        return cleaned
    }

    fun validateProxyEndpoint(hostRaw: String, portRaw: String): Pair<String, Int>? {
        val host = hostRaw.trim()
        if (host.isEmpty() || host.contains(' ')) return null
        val port = portRaw.trim().toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        return host to port
    }
}
