package com.example.vpn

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
    val bytesRoutedMobile: Long = 0L,
    val cellularBoundAvailable: Boolean = false,
    val lastHealTimestampMs: Long = 0L,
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
        _state.update {
            it.copy(
                isRunning = running,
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
        _state.update { it.copy(lastHealTimestampMs = timestampMs) }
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

    fun incrementBlockedPacket(isKgAgent: Boolean = false) {
        _state.update {
            it.copy(
                packetsBlocked = it.packetsBlocked + 1L,
                kgAgentPacketsBlocked = if (isKgAgent) it.kgAgentPacketsBlocked + 1L else it.kgAgentPacketsBlocked,
            )
        }
    }

    fun addMobileRoutedBytes(bytes: Long) {
        if (bytes <= 0L) return
        _state.update { it.copy(bytesRoutedMobile = it.bytesRoutedMobile + bytes) }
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
    ): List<CapturedAppTarget> {
        val targets = mutableListOf<CapturedAppTarget>()
        val seenPackages = HashSet<String>()
        val ruledPackages = HashSet<String>()
        val normalizedCustom = KgAgentBlocker.normalizeCustomPackages(customHardBlockedPackages)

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
            if (rule.bypassVpn) continue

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
                        networkState.cellularNetworkHandle == null && !networkState.mobileConnected -> {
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

        // InviZible Pro-style default-deny Whitelist mode: any unlisted installed app is blocked
        if (isWhitelistMode && installedPackages.isNotEmpty()) {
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

        return targets
    }
}
