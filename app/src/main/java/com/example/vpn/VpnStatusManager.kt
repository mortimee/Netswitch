package com.example.vpn

import android.net.Network
import com.example.data.ActiveTransport
import com.example.data.AppRuleEntity
import com.example.data.DeviceNetworkState
import com.example.data.NetworkMode
import com.example.security.KgAgentBlocker
import com.example.security.KgAgentQuotaSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class CaptureDisposition {
    BLOCK_OFFLINE,
    BLOCK_WRONG_NETWORK,
    BLOCK_LAN_ONLY,
    FORWARD_CELLULAR,
    FORWARD_DEFAULT,
}

data class CapturedAppTarget(
    val packageName: String,
    val appName: String,
    val mode: NetworkMode,
    val disposition: CaptureDisposition,
    val allowLan: Boolean = true,
    val isHardBlockedKgAgent: Boolean = false,
)

data class VpnRuntimeState(
    val isRunning: Boolean = false,
    val wifiOnlyCount: Int = 0,
    val mobileOnlyCount: Int = 0,
    val blockedCount: Int = 0,
    val capturedAppsCount: Int = 0,
    val packetsBlocked: Long = 0L,
    val kgAgentPacketsBlocked: Long = 0L,
    val ipBlocklistHits: Long = 0L,
    val bytesRoutedMobile: Long = 0L,
    val cellularBoundAvailable: Boolean = false,
    val tunnelStartedAtMs: Long = 0L,
    val selfHealCount: Int = 0,
    val lastHealTimestampMs: Long = 0L,
    val lastWatchdogHeartbeatMs: Long = 0L,
    val panicFreezeActive: Boolean = false,
    val panicFreezeExcludedCount: Int = 0,
    val screenOffLockdownActive: Boolean = false,
    val activeDisplayHz: Float = 60f,
    val kgAgentQuota: KgAgentQuotaSnapshot = KgAgentQuotaSnapshot(),
    val lastError: String? = null,
)

object VpnStatusManager {
    private val _state = MutableStateFlow(VpnRuntimeState())
    val state: StateFlow<VpnRuntimeState> = _state.asStateFlow()

    fun updateServiceRunning(
        running: Boolean,
        error: String? = null,
    ) {
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                isRunning = running,
                tunnelStartedAtMs = when {
                    !running -> 0L
                    it.tunnelStartedAtMs == 0L -> now
                    else -> it.tunnelStartedAtMs
                },
                lastError = error,
            )
        }
    }

    fun updateDisplayRefreshRate(hz: Float) {
        if (hz > 0f) {
            _state.update { it.copy(activeDisplayHz = hz) }
        }
    }

    fun recordSelfHeal(timestampMs: Long = System.currentTimeMillis()) {
        _state.update {
            it.copy(
                selfHealCount = it.selfHealCount + 1,
                lastHealTimestampMs = timestampMs,
            )
        }
    }

    fun updateWatchdogHeartbeat(timestampMs: Long) {
        _state.update { it.copy(lastWatchdogHeartbeatMs = timestampMs) }
    }

    fun updatePowerGuardFlags(
        panicFreezeActive: Boolean,
        screenOffLockdownActive: Boolean,
        panicFreezeExcludedCount: Int = _state.value.panicFreezeExcludedCount,
    ) {
        _state.update {
            it.copy(
                panicFreezeActive = panicFreezeActive,
                panicFreezeExcludedCount = panicFreezeExcludedCount,
                screenOffLockdownActive = screenOffLockdownActive,
            )
        }
    }

    fun updateKgAgentQuota(snapshot: KgAgentQuotaSnapshot) {
        _state.update { it.copy(kgAgentQuota = snapshot) }
    }

    fun updateRuleSummary(
        rules: List<AppRuleEntity>,
        capturedCount: Int,
        cellularAvailable: Boolean,
    ) {
        val wifiOnly = rules.count { !it.bypassVpn && it.networkMode == NetworkMode.WIFI_ONLY }
        val mobileOnly = rules.count { !it.bypassVpn && it.networkMode == NetworkMode.MOBILE_ONLY }
        val blocked = rules.count { !it.bypassVpn && it.networkMode == NetworkMode.BLOCKED }
        _state.update {
            it.copy(
                wifiOnlyCount = wifiOnly,
                mobileOnlyCount = mobileOnly,
                blockedCount = blocked,
                capturedAppsCount = capturedCount,
                cellularBoundAvailable = cellularAvailable,
            )
        }
    }

    fun incrementBlockedPacket(
        isKgAgent: Boolean = false,
        isIpBlocklist: Boolean = false,
    ) {
        _state.update {
            it.copy(
                packetsBlocked = it.packetsBlocked + 1L,
                kgAgentPacketsBlocked = if (isKgAgent) it.kgAgentPacketsBlocked + 1L else it.kgAgentPacketsBlocked,
                ipBlocklistHits = if (isIpBlocklist) it.ipBlocklistHits + 1L else it.ipBlocklistHits,
            )
        }
    }

    fun addMobileRoutedBytes(bytes: Long) {
        if (bytes <= 0L) return
        _state.update { it.copy(bytesRoutedMobile = it.bytesRoutedMobile + bytes) }
    }

    /**
     * Orders real underlying networks with the active default transport FIRST so Android's
     * VpnService switches cleanly between Wi-Fi and mobile data without altering firewall rules.
     */
    fun <T : Any> orderUnderlyingNetworkHandles(
        activeTransport: ActiveTransport,
        wifiHandle: T?,
        cellularHandle: T?,
    ): List<T> = when (activeTransport) {
        ActiveTransport.CELLULAR -> listOfNotNull(cellularHandle, wifiHandle)
        ActiveTransport.WIFI -> listOfNotNull(wifiHandle, cellularHandle)
        else -> listOfNotNull(wifiHandle, cellularHandle)
    }.distinct()

    fun orderUnderlyingNetworks(netState: DeviceNetworkState): Array<Network>? {
        val ordered = orderUnderlyingNetworkHandles(
            activeTransport = netState.activeDefaultTransport,
            wifiHandle = netState.wifiNetworkHandle,
            cellularHandle = netState.cellularNetworkHandle,
        )
        return if (ordered.isEmpty()) null else ordered.toTypedArray()
    }

    /**
     * Uses Android's `addDisallowedApplication` (capture-all-except-bypassed) mode whenever
     * whole-device enforcement is active so newly installed, hidden, system, and shared-UID
     * apps can never slip past `addAllowedApplication` lists or hit binder/UID limits.
     */
    fun shouldUseDisallowedCaptureMode(
        isWhitelistMode: Boolean,
        panicFreezeActive: Boolean,
        screenOffLockdownActive: Boolean,
        enforceIpBlocklist: Boolean,
        enforcePrivacyEngine: Boolean,
        enforceBlockUnlistedSystemOnMobile: Boolean = false,
    ): Boolean = isWhitelistMode ||
        panicFreezeActive ||
        screenOffLockdownActive ||
        enforceIpBlocklist ||
        enforcePrivacyEngine ||
        enforceBlockUnlistedSystemOnMobile

    /**
     * When multiple packages share a single Linux UID (common for Android system UIDs
     * such as 1000/1001), always enforce the strictest disposition so an allowed package
     * sharing a UID can never bypass a blocked or hard-blocked package.
     */
    fun pickStrictestTarget(candidates: List<CapturedAppTarget>): CapturedAppTarget? {
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates.first()
        return candidates.maxByOrNull { target ->
            val rank = when {
                target.isHardBlockedKgAgent -> 100
                target.disposition == CaptureDisposition.BLOCK_OFFLINE -> 80
                target.disposition == CaptureDisposition.BLOCK_WRONG_NETWORK -> 60
                target.disposition == CaptureDisposition.FORWARD_CELLULAR -> 40
                target.disposition == CaptureDisposition.BLOCK_LAN_ONLY -> 20
                else -> 0
            }
            rank + if (!target.allowLan) 5 else 0
        }
    }

    fun computeCapturedTargets(
        rules: List<AppRuleEntity>,
        networkState: DeviceNetworkState,
        forceBlockKgAgent: Boolean = true,
        customHardBlockedPackages: Set<String> = emptySet(),
        isWhitelistMode: Boolean = false,
        installedPackages: Set<String> = emptySet(),
        systemPackages: Set<String> = emptySet(),
        blockUnlistedSystemOnMobile: Boolean = false,
        panicFreezeActive: Boolean = false,
        panicFreezeExcludedPackages: Set<String> = emptySet(),
        screenOffLockdown: Boolean = false,
        isScreenOff: Boolean = false,
        enforceIpBlocklist: Boolean = false,
        enforcePrivacyEngine: Boolean = false,
    ): List<CapturedAppTarget> {
        val targets = mutableListOf<CapturedAppTarget>()
        val seenPackages = HashSet<String>()
        val ruledPackages = HashSet<String>()
        val bypassedPackages = HashSet<String>()
        val normalizedCustom = KgAgentBlocker.normalizeCustomPackages(customHardBlockedPackages)

        // Panic Freeze: temporarily block every installed & ruled app without deleting saved rules,
        // except user apps explicitly excluded from Panic Freeze (hard-blocked KG Agent can never be excluded).
        if (panicFreezeActive) {
            val excludedLower = panicFreezeExcludedPackages
                .mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }
                .toSet()
            val allPkgs = LinkedHashSet<String>()
            allPkgs.addAll(installedPackages)
            rules.forEach { allPkgs.add(it.packageName) }
            if (forceBlockKgAgent) {
                allPkgs.addAll(KgAgentBlocker.CANONICAL_PACKAGES)
                customHardBlockedPackages.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
                    .forEach { allPkgs.add(it) }
            }
            for (pkg in allPkgs) {
                if (seenPackages.add(pkg)) {
                    val rule = rules.firstOrNull { it.packageName == pkg }
                    val isKg = forceBlockKgAgent && KgAgentBlocker.isHardBlocked(
                        pkg,
                        rule?.appName.orEmpty(),
                        normalizedCustom,
                    )
                    val isExcluded = !isKg && pkg.trim().lowercase() in excludedLower
                    if (isExcluded) {
                        if ((enforceIpBlocklist || enforcePrivacyEngine) && rule?.bypassVpn != true) {
                            targets.add(
                                CapturedAppTarget(
                                    packageName = pkg,
                                    appName = rule?.appName?.takeIf { it.isNotBlank() } ?: pkg,
                                    mode = NetworkMode.AUTO,
                                    disposition = CaptureDisposition.FORWARD_DEFAULT,
                                    allowLan = true,
                                    isHardBlockedKgAgent = false,
                                ),
                            )
                        }
                        continue
                    }
                    targets.add(
                        CapturedAppTarget(
                            packageName = pkg,
                            appName = rule?.appName?.takeIf { it.isNotBlank() }
                                ?: if (KgAgentBlocker.isKgAgentPackage(pkg)) KgAgentBlocker.displayNameFor(pkg) else pkg,
                            mode = NetworkMode.BLOCKED,
                            disposition = CaptureDisposition.BLOCK_OFFLINE,
                            allowLan = false,
                            isHardBlockedKgAgent = isKg,
                        ),
                    )
                }
            }
            return targets
        }

        for (rule in rules) {
            ruledPackages.add(rule.packageName)
            val isHardBlocked = forceBlockKgAgent &&
                KgAgentBlocker.isHardBlocked(rule.packageName, rule.appName, normalizedCustom)
            if (isHardBlocked) {
                if (seenPackages.add(rule.packageName)) {
                    val label = rule.appName.ifBlank {
                        if (KgAgentBlocker.isKgAgentPackage(rule.packageName)) {
                            KgAgentBlocker.displayNameFor(rule.packageName)
                        } else {
                            rule.packageName
                        }
                    }
                    targets.add(
                        CapturedAppTarget(
                            packageName = rule.packageName,
                            appName = label,
                            mode = NetworkMode.BLOCKED,
                            disposition = CaptureDisposition.BLOCK_OFFLINE,
                            allowLan = false,
                            isHardBlockedKgAgent = true,
                        ),
                    )
                }
                continue
            }

            // Explicit VPN bypass always stays outside the tunnel (except hard-blocked KG Agent)
            if (rule.bypassVpn) {
                bypassedPackages.add(rule.packageName)
                continue
            }

            when (rule.networkMode) {
                NetworkMode.AUTO -> {
                    if (!rule.allowLan && seenPackages.add(rule.packageName)) {
                        targets.add(
                            CapturedAppTarget(
                                packageName = rule.packageName,
                                appName = rule.appName,
                                mode = NetworkMode.AUTO,
                                disposition = CaptureDisposition.BLOCK_LAN_ONLY,
                                allowLan = false,
                            ),
                        )
                    }
                }
                NetworkMode.BLOCKED -> {
                    if (seenPackages.add(rule.packageName)) {
                        targets.add(
                            CapturedAppTarget(
                                packageName = rule.packageName,
                                appName = rule.appName,
                                mode = NetworkMode.BLOCKED,
                                disposition = CaptureDisposition.BLOCK_OFFLINE,
                                allowLan = rule.allowLan,
                            ),
                        )
                    }
                }
                NetworkMode.WIFI_ONLY -> {
                    if (!networkState.wifiConnected && seenPackages.add(rule.packageName)) {
                        targets.add(
                            CapturedAppTarget(
                                packageName = rule.packageName,
                                appName = rule.appName,
                                mode = NetworkMode.WIFI_ONLY,
                                disposition = CaptureDisposition.BLOCK_WRONG_NETWORK,
                                allowLan = rule.allowLan,
                            ),
                        )
                    } else if (!rule.allowLan && seenPackages.add(rule.packageName)) {
                        targets.add(
                            CapturedAppTarget(
                                packageName = rule.packageName,
                                appName = rule.appName,
                                mode = NetworkMode.WIFI_ONLY,
                                disposition = CaptureDisposition.BLOCK_LAN_ONLY,
                                allowLan = false,
                            ),
                        )
                    }
                }
                NetworkMode.MOBILE_ONLY -> {
                    when {
                        networkState.wifiConnected && networkState.cellularNetworkHandle != null -> {
                            if (seenPackages.add(rule.packageName)) {
                                targets.add(
                                    CapturedAppTarget(
                                        packageName = rule.packageName,
                                        appName = rule.appName,
                                        mode = NetworkMode.MOBILE_ONLY,
                                        disposition = CaptureDisposition.FORWARD_CELLULAR,
                                        allowLan = rule.allowLan,
                                    ),
                                )
                            }
                        }
                        networkState.cellularNetworkHandle == null && (networkState.wifiConnected || !networkState.mobileConnected) -> {
                            if (seenPackages.add(rule.packageName)) {
                                targets.add(
                                    CapturedAppTarget(
                                        packageName = rule.packageName,
                                        appName = rule.appName,
                                        mode = NetworkMode.MOBILE_ONLY,
                                        disposition = CaptureDisposition.BLOCK_WRONG_NETWORK,
                                        allowLan = rule.allowLan,
                                    ),
                                )
                            }
                        }
                        !rule.allowLan -> {
                            if (seenPackages.add(rule.packageName)) {
                                targets.add(
                                    CapturedAppTarget(
                                        packageName = rule.packageName,
                                        appName = rule.appName,
                                        mode = NetworkMode.MOBILE_ONLY,
                                        disposition = CaptureDisposition.BLOCK_LAN_ONLY,
                                        allowLan = false,
                                    ),
                                )
                            }
                        }
                        else -> Unit
                    }
                }
            }
        }

        // Always inject canonical KG Agent & custom hard-blocked packages even if DB rules were cleared
        if (forceBlockKgAgent) {
            for (pkg in KgAgentBlocker.CANONICAL_PACKAGES) {
                if (seenPackages.add(pkg)) {
                    targets.add(
                        CapturedAppTarget(
                            packageName = pkg,
                            appName = KgAgentBlocker.displayNameFor(pkg),
                            mode = NetworkMode.BLOCKED,
                            disposition = CaptureDisposition.BLOCK_OFFLINE,
                            allowLan = false,
                            isHardBlockedKgAgent = true,
                        ),
                    )
                }
            }
            for (rawPkg in customHardBlockedPackages) {
                val pkg = rawPkg.trim()
                if (pkg.isNotEmpty() && seenPackages.add(pkg)) {
                    targets.add(
                        CapturedAppTarget(
                            packageName = pkg,
                            appName = if (KgAgentBlocker.isKgAgentPackage(pkg)) {
                                KgAgentBlocker.displayNameFor(pkg)
                            } else {
                                pkg
                            },
                            mode = NetworkMode.BLOCKED,
                            disposition = CaptureDisposition.BLOCK_OFFLINE,
                            allowLan = false,
                            isHardBlockedKgAgent = true,
                        ),
                    )
                }
            }
        }

        // InviZible Pro-style default-deny Whitelist mode OR Screen-Off Standby Lockdown
        val defaultDenyActive = (isWhitelistMode || (screenOffLockdown && isScreenOff)) && installedPackages.isNotEmpty()
        if (defaultDenyActive) {
            for (pkg in installedPackages) {
                if (pkg in ruledPackages) continue
                if (seenPackages.add(pkg)) {
                    targets.add(
                        CapturedAppTarget(
                            packageName = pkg,
                            appName = pkg,
                            mode = NetworkMode.BLOCKED,
                            disposition = CaptureDisposition.BLOCK_OFFLINE,
                            allowLan = false,
                        ),
                    )
                }
            }
        } else if (blockUnlistedSystemOnMobile && !networkState.wifiConnected && systemPackages.isNotEmpty()) {
            // Prevent unlisted system apps from silently routing mobile data during standby
            for (pkg in systemPackages) {
                if (pkg in ruledPackages) continue
                if (seenPackages.add(pkg)) {
                    targets.add(
                        CapturedAppTarget(
                            packageName = pkg,
                            appName = pkg,
                            mode = NetworkMode.WIFI_ONLY,
                            disposition = CaptureDisposition.BLOCK_WRONG_NETWORK,
                            allowLan = true,
                        ),
                    )
                }
            }
        }

        // Capture remaining non-bypassed installed apps when IP/CIDR blocklist or privacy engine is active
        if ((enforceIpBlocklist || enforcePrivacyEngine) && installedPackages.isNotEmpty()) {
            for (pkg in installedPackages) {
                if (pkg in bypassedPackages) continue
                if (seenPackages.add(pkg)) {
                    targets.add(
                        CapturedAppTarget(
                            packageName = pkg,
                            appName = pkg,
                            mode = NetworkMode.AUTO,
                            disposition = CaptureDisposition.FORWARD_DEFAULT,
                            allowLan = true,
                        ),
                    )
                }
            }
        }

        return targets
    }
}
