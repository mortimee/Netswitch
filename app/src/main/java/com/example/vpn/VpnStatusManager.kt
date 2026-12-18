package com.example.vpn

import com.example.data.AppRuleEntity
import com.example.data.DeviceNetworkState
import com.example.data.NetworkMode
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
)

data class VpnRuntimeState(
    val isRunning: Boolean = false,
    val wifiOnlyCount: Int = 0,
    val mobileOnlyCount: Int = 0,
    val blockedCount: Int = 0,
    val capturedAppsCount: Int = 0,
    val packetsBlocked: Long = 0L,
    val bytesRoutedMobile: Long = 0L,
    val cellularBoundAvailable: Boolean = false,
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

    fun incrementBlockedPacket() {
        _state.update { it.copy(packetsBlocked = it.packetsBlocked + 1L) }
    }

    fun addMobileRoutedBytes(bytes: Long) {
        if (bytes <= 0L) return
        _state.update { it.copy(bytesRoutedMobile = it.bytesRoutedMobile + bytes) }
    }

    fun computeCapturedTargets(
        rules: List<AppRuleEntity>,
        networkState: DeviceNetworkState,
    ): List<CapturedAppTarget> {
        val targets = mutableListOf<CapturedAppTarget>()
        for (rule in rules) {
            // Explicit VPN bypass always stays outside the tunnel
            if (rule.bypassVpn) continue

            when (rule.networkMode) {
                NetworkMode.AUTO -> {
                    if (!rule.allowLan) {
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
                NetworkMode.WIFI_ONLY -> {
                    if (!networkState.wifiConnected) {
                        targets.add(
                            CapturedAppTarget(
                                packageName = rule.packageName,
                                appName = rule.appName,
                                mode = NetworkMode.WIFI_ONLY,
                                disposition = CaptureDisposition.BLOCK_WRONG_NETWORK,
                                allowLan = rule.allowLan,
                            ),
                        )
                    } else if (!rule.allowLan) {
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
                        networkState.cellularNetworkHandle == null && !networkState.mobileConnected -> {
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
                        !rule.allowLan -> {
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
                        else -> Unit
                    }
                }
            }
        }
        return targets
    }
}
