package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.privacy.DnsProvider
import com.example.privacy.DomainBlocklistPresets
import com.example.privacy.ModuleStatus
import com.example.privacy.PrivacyConfig
import com.example.privacy.PrivacyRuntimeState
import com.example.privacy.PrivacyTab
import com.example.ui.PrivacyUiState
import com.example.ui.SecurityUiState
import com.example.ui.theme.LocalNetSwitchColors

@Composable
fun PrivacySuiteScreen(
    uiState: PrivacyUiState,
    securityState: SecurityUiState,
    isVpnRunning: Boolean,
    onSelectTab: (PrivacyTab) -> Unit,
    onToggleVpn: () -> Unit,
    onFirewallLockClick: () -> Unit,
    onOpenFirewallTab: () -> Unit,
    onSetTorEnabled: (Boolean) -> Unit,
    onSetTorUseBuiltIn: (Boolean) -> Unit,
    onRequestNewTorIdentity: () -> Unit,
    onSetDnsEnabled: (Boolean) -> Unit,
    onSetI2pEnabled: (Boolean) -> Unit,
    onSetDnsStrictMode: (Boolean) -> Unit,
    onSetProxyStrictMode: (Boolean) -> Unit,
    onSetBlockLeakBypasses: (Boolean) -> Unit,
    onClearDnsLog: () -> Unit,
    onAddBlockedDomain: (String) -> String?,
    onRemoveBlockedDomain: (String) -> Unit,
    onAddPresetDomains: (String, Collection<String>) -> Unit,
    onSelectDnsProvider: (DnsProvider) -> Unit,
    onSaveCustomDohUrl: (String) -> String?,
    onTestDohResolver: () -> Unit,
    onSaveTorEndpoint: (String, String) -> Boolean,
    onProbeTorProxy: () -> Unit,
    onOpenOrGetTorApp: () -> Unit,
    onSaveI2pEndpoint: (String, String) -> Boolean,
    onProbeI2pProxy: () -> Unit,
    onOpenOrGetI2pApp: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalNetSwitchColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // InviZible Pro-style action bar (Shield, Key, Lock) in crisp white theme
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 820.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "InviZible Suite",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onOpenFirewallTab,
                        modifier = Modifier.testTag("privacy_toolbar_firewall"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = "Open Firewall rules",
                            tint = semantic.allowGreen,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(
                        onClick = onToggleVpn,
                        modifier = Modifier.testTag("privacy_toolbar_vpn"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.VpnKey,
                            contentDescription = if (isVpnRunning) "Stop VPN shield" else "Start VPN shield",
                            tint = if (isVpnRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(
                        onClick = onFirewallLockClick,
                        modifier = Modifier.testTag("privacy_toolbar_lock"),
                    ) {
                        Icon(
                            imageVector = if (securityState.hasFirewallPassword && securityState.isFirewallLocked) {
                                Icons.Default.Lock
                            } else {
                                Icons.Default.LockOpen
                            },
                            contentDescription = "Firewall lock",
                            tint = if (securityState.hasFirewallPassword && securityState.isFirewallLocked) {
                                semantic.bypassOrange
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                // 4 sub-tabs: MAIN, DNS, TOR, I2P
                Row(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    PrivacyTab.entries.forEach { tab ->
                        val selected = uiState.selectedTab == tab
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clickable { onSelectTab(tab) }
                                .padding(top = 12.dp)
                                .testTag("privacy_tab_${tab.name.lowercase()}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom,
                        ) {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(bottom = 10.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    ),
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        if (uiState.message != null) {
            Surface(
                onClick = onDismissMessage,
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 820.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = uiState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            when (uiState.selectedTab) {
                PrivacyTab.MAIN -> PrivacyMainTab(
                    config = uiState.config,
                    runtime = uiState.runtime,
                    isVpnRunning = isVpnRunning,
                    onSetTorEnabled = onSetTorEnabled,
                    onSetDnsEnabled = onSetDnsEnabled,
                    onSetI2pEnabled = onSetI2pEnabled,
                    onToggleVpn = onToggleVpn,
                    onSelectTab = onSelectTab,
                )
                PrivacyTab.DNS -> PrivacyDnsTab(
                    config = uiState.config,
                    runtime = uiState.runtime,
                    dnsLog = uiState.dnsLog,
                    onSetDnsEnabled = onSetDnsEnabled,
                    onSetDnsStrictMode = onSetDnsStrictMode,
                    onSetBlockLeakBypasses = onSetBlockLeakBypasses,
                    onClearDnsLog = onClearDnsLog,
                    onAddBlockedDomain = onAddBlockedDomain,
                    onRemoveBlockedDomain = onRemoveBlockedDomain,
                    onAddPresetDomains = onAddPresetDomains,
                    onSelectDnsProvider = onSelectDnsProvider,
                    onSaveCustomDohUrl = onSaveCustomDohUrl,
                    onTestDohResolver = onTestDohResolver,
                )
                PrivacyTab.TOR -> PrivacyProxyTab(
                    title = "Hide IP with TOR",
                    description = if (uiState.config.torUseBuiltIn) {
                        "Runs NetSwitch's bundled native Tor daemon directly inside the app—no Orbot or companion app required. Never simulates Tor connectivity."
                    } else {
                        "Routes non-LAN TCP connections through an external local Tor SOCKS5 proxy (such as Orbot). Never simulates Tor connectivity."
                    },
                    enabled = uiState.config.torEnabled,
                    proxyStrictMode = uiState.config.proxyStrictMode,
                    blockLeakBypasses = uiState.config.blockLeakBypasses,
                    host = uiState.config.torHost,
                    port = uiState.config.torPort,
                    status = uiState.runtime.torStatus,
                    statusDetail = uiState.runtime.torStatusDetail,
                    appInstalled = uiState.runtime.torAppInstalled,
                    installedLabel = "Orbot is installed",
                    missingLabel = "Orbot not installed",
                    installActionLabel = if (uiState.runtime.torAppInstalled) "Open / Start Orbot" else "Get Orbot",
                    proxiedConnections = uiState.runtime.torProxiedConnections,
                    proxyErrors = uiState.runtime.torProxyErrors,
                    killSwitchDrops = uiState.runtime.proxyKillSwitchDrops + uiState.runtime.leakBypassDrops,
                    latencyMs = uiState.runtime.torLastLatencyMs,
                    isProbing = uiState.runtime.isProbingTor,
                    testTagPrefix = "tor",
                    icon = Icons.Default.VpnLock,
                    useBuiltInTor = uiState.config.torUseBuiltIn,
                    bootstrapPercent = uiState.runtime.torBootstrapPercent,
                    bootstrapSummary = uiState.runtime.torBootstrapSummary,
                    isBuiltInRunning = uiState.runtime.isTorBuiltInRunning,
                    onToggleUseBuiltIn = onSetTorUseBuiltIn,
                    onRequestNewIdentity = onRequestNewTorIdentity,
                    onToggleEnabled = onSetTorEnabled,
                    onToggleStrictMode = onSetProxyStrictMode,
                    onToggleBlockLeakBypasses = onSetBlockLeakBypasses,
                    onSaveEndpoint = onSaveTorEndpoint,
                    onProbe = onProbeTorProxy,
                    onOpenOrGetApp = onOpenOrGetTorApp,
                )
                PrivacyTab.I2P -> PrivacyProxyTab(
                    title = "Purple I2P Network",
                    description = "Routes non-LAN TCP connections through a real local Purple I2P / i2pd SOCKS5 proxy (default 127.0.0.1:4447). Never fakes I2P routing.",
                    enabled = uiState.config.i2pEnabled,
                    proxyStrictMode = uiState.config.proxyStrictMode,
                    blockLeakBypasses = uiState.config.blockLeakBypasses,
                    host = uiState.config.i2pHost,
                    port = uiState.config.i2pPort,
                    status = uiState.runtime.i2pStatus,
                    statusDetail = uiState.runtime.i2pStatusDetail,
                    appInstalled = uiState.runtime.i2pAppInstalled,
                    installedLabel = "Purple I2P app detected",
                    missingLabel = "Purple I2P not installed",
                    installActionLabel = if (uiState.runtime.i2pAppInstalled) "Open Purple I2P" else "Get Purple I2P",
                    proxiedConnections = uiState.runtime.i2pProxiedConnections,
                    proxyErrors = uiState.runtime.i2pProxyErrors,
                    killSwitchDrops = uiState.runtime.proxyKillSwitchDrops + uiState.runtime.leakBypassDrops,
                    latencyMs = uiState.runtime.i2pLastLatencyMs,
                    isProbing = uiState.runtime.isProbingI2p,
                    testTagPrefix = "i2p",
                    icon = Icons.Default.Hub,
                    onToggleEnabled = onSetI2pEnabled,
                    onToggleStrictMode = onSetProxyStrictMode,
                    onToggleBlockLeakBypasses = onSetBlockLeakBypasses,
                    onSaveEndpoint = onSaveI2pEndpoint,
                    onProbe = onProbeI2pProxy,
                    onOpenOrGetApp = onOpenOrGetI2pApp,
                )
            }
        }
    }
}

@Composable
private fun PrivacyMainTab(
    config: PrivacyConfig,
    runtime: PrivacyRuntimeState,
    isVpnRunning: Boolean,
    onSetTorEnabled: (Boolean) -> Unit,
    onSetDnsEnabled: (Boolean) -> Unit,
    onSetI2pEnabled: (Boolean) -> Unit,
    onToggleVpn: () -> Unit,
    onSelectTab: (PrivacyTab) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 640.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Top checkboxes card (matches InviZible Pro screenshot)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("privacy_main_options_card"),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                PrivacyCheckRow(
                    checked = config.torEnabled,
                    label = "Hide IP with TOR",
                    testTag = "privacy_check_tor",
                    onCheckedChange = onSetTorEnabled,
                )
                PrivacyCheckRow(
                    checked = config.dnsEnabled,
                    label = "Defend with DNSCrypt / DoH",
                    testTag = "privacy_check_dns",
                    onCheckedChange = onSetDnsEnabled,
                )
                PrivacyCheckRow(
                    checked = config.i2pEnabled,
                    label = "Access to I2P network with Purple I2P",
                    testTag = "privacy_check_i2p",
                    onCheckedChange = onSetI2pEnabled,
                )
            }
        }

        // Large central tactile START / STOP circular button
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val primary = MaterialTheme.colorScheme.primary
            val outerRingColor = if (isVpnRunning) primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant
            val midRingColor = if (isVpnRunning) primary.copy(alpha = 0.30f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
            val buttonBrush = if (isVpnRunning) {
                Brush.radialGradient(
                    colors = listOf(primary, Color(0xFF0D47A1)),
                )
            } else {
                Brush.radialGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.surfaceVariant,
                        MaterialTheme.colorScheme.surface,
                    ),
                )
            }

            Box(
                modifier = Modifier
                    .size(214.dp)
                    .clip(CircleShape)
                    .background(outerRingColor)
                    .border(2.dp, midRingColor, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(182.dp)
                        .shadow(if (isVpnRunning) 10.dp else 4.dp, CircleShape)
                        .clip(CircleShape)
                        .background(buttonBrush)
                        .border(
                            width = 2.dp,
                            color = if (isVpnRunning) Color.White.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outline,
                            shape = CircleShape,
                        )
                        .clickable { onToggleVpn() }
                        .testTag("privacy_start_stop_button"),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (isVpnRunning) "STOP" else "START",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp,
                            color = if (isVpnRunning) Color.White else primary,
                        )
                        if (isVpnRunning) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "SHIELD ACTIVE",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }
        }

        // Bottom 3-row status card (matches Tor Stopped / DNSCrypt Stopped / I2P Stopped)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("privacy_main_status_card"),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                StatusLine(
                    label = formatStatusLine("Tor", config.torEnabled, isVpnRunning, runtime.torStatus, runtime.torStatusDetail),
                    status = if (isVpnRunning) runtime.torStatus else ModuleStatus.STOPPED,
                    onClick = { onSelectTab(PrivacyTab.TOR) },
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                StatusLine(
                    label = formatStatusLine("DNSCrypt / DoH", config.dnsEnabled, isVpnRunning, runtime.dnsStatus, runtime.dnsStatusDetail),
                    status = if (isVpnRunning) runtime.dnsStatus else ModuleStatus.STOPPED,
                    onClick = { onSelectTab(PrivacyTab.DNS) },
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                StatusLine(
                    label = formatStatusLine("I2P", config.i2pEnabled, isVpnRunning, runtime.i2pStatus, runtime.i2pStatusDetail),
                    status = if (isVpnRunning) runtime.i2pStatus else ModuleStatus.STOPPED,
                    onClick = { onSelectTab(PrivacyTab.I2P) },
                )
            }
        }
    }
}

@Composable
private fun PrivacyCheckRow(
    checked: Boolean,
    label: String,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 8.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colorScheme.primary,
                uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun StatusLine(
    label: String,
    status: ModuleStatus,
    onClick: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    val textColor = when (status) {
        ModuleStatus.ACTIVE -> semantic.allowGreen
        ModuleStatus.CHECKING -> MaterialTheme.colorScheme.primary
        ModuleStatus.UNAVAILABLE -> semantic.bypassOrange
        ModuleStatus.ERROR -> semantic.blockRed
        ModuleStatus.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

private fun formatStatusLine(
    name: String,
    enabled: Boolean,
    isVpnRunning: Boolean,
    status: ModuleStatus,
    detail: String,
): String {
    if (!isVpnRunning || !enabled) return "$name Stopped"
    return when (status) {
        ModuleStatus.STOPPED -> "$name Stopped"
        ModuleStatus.CHECKING -> if (detail.startsWith("Bootstrapping")) "$name · $detail" else "$name Checking..."
        ModuleStatus.ACTIVE -> "$name Active · ${detail.removePrefix("Active · ")}"
        ModuleStatus.UNAVAILABLE -> "$name · Proxy not detected"
        ModuleStatus.ERROR -> "$name Error"
    }
}

@Composable
private fun PrivacyDnsTab(
    config: PrivacyConfig,
    runtime: PrivacyRuntimeState,
    dnsLog: List<com.example.privacy.DnsQueryLogEntry>,
    onSetDnsEnabled: (Boolean) -> Unit,
    onSetDnsStrictMode: (Boolean) -> Unit,
    onSetBlockLeakBypasses: (Boolean) -> Unit,
    onClearDnsLog: () -> Unit,
    onAddBlockedDomain: (String) -> String?,
    onRemoveBlockedDomain: (String) -> Unit,
    onAddPresetDomains: (String, Collection<String>) -> Unit,
    onSelectDnsProvider: (DnsProvider) -> Unit,
    onSaveCustomDohUrl: (String) -> String?,
    onTestDohResolver: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    var customUrlText by remember(config.customDohUrl) { mutableStateOf(config.customDohUrl) }
    var customError by remember { mutableStateOf<String?>(null) }
    var domainInput by remember { mutableStateOf("") }
    var domainError by remember { mutableStateOf<String?>(null) }
    val sortedDomains = remember(config.blockedDomains) {
        config.blockedDomains.sorted()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 760.dp),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "dns_header") {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(42.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Dns,
                                    contentDescription = "Encrypted DNS",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Encrypted DNS (DoH)",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = runtime.dnsStatusDetail,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (config.dnsEnabled) semantic.allowGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = config.dnsEnabled,
                            onCheckedChange = onSetDnsEnabled,
                            modifier = Modifier.testTag("dns_enable_switch"),
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Built-in RFC 8484 DNS-over-HTTPS engine encrypts UDP port 53 queries over TLS inside the VPN tunnel—delivering DNSCrypt-level privacy with zero external binaries.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MiniStatChip("Queries", runtime.dnsQueriesForwarded.toString(), Modifier.weight(1f))
                        MiniStatChip("Blocked", runtime.dnsBlockedCount.toString(), Modifier.weight(1f))
                        MiniStatChip("Cached", runtime.dnsCacheHits.toString(), Modifier.weight(1f))
                        MiniStatChip(
                            "Latency",
                            if (runtime.dnsLastLatencyMs > 0L) "${runtime.dnsLastLatencyMs} ms" else "—",
                            Modifier.weight(1f),
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Strict Encrypted DNS (Fail-Closed)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Returns SERVFAIL instead of falling back to unencrypted plain UDP DNS if DoH times out.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = config.dnsStrictMode,
                            onCheckedChange = onSetDnsStrictMode,
                            modifier = Modifier.testTag("dns_strict_mode_switch"),
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Block DoT, TCP-53 & QUIC Leaks",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Closes port 853, TCP port 53, and UDP 443 (${runtime.leakBypassDrops} blocked) so apps cannot bypass DoH.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = config.blockLeakBypasses,
                            onCheckedChange = onSetBlockLeakBypasses,
                            modifier = Modifier.testTag("dns_block_leaks_switch"),
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onTestDohResolver,
                        enabled = !runtime.isTestingDns,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("dns_test_resolver_button"),
                    ) {
                        if (runtime.isTestingDns) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(text = if (runtime.isTestingDns) "Testing Resolver..." else "Test Resolver Live")
                    }
                    if (runtime.dnsLastTestMessage != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = runtime.dnsLastTestMessage,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item(key = "dns_providers") {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Resolver Provider",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    DnsProvider.entries.forEach { provider ->
                        val selected = config.dnsProvider == provider
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectDnsProvider(provider) }
                                .padding(vertical = 8.dp, horizontal = 4.dp)
                                .testTag("dns_provider_${provider.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = null,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = provider.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = provider.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    if (config.dnsProvider == DnsProvider.CUSTOM) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = customUrlText,
                            onValueChange = {
                                customUrlText = it
                                customError = null
                            },
                            label = { Text("Custom HTTPS DoH URL") },
                            placeholder = { Text("https://dns.example.com/dns-query") },
                            isError = customError != null,
                            supportingText = customError?.let { msg -> { Text(msg) } },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("dns_custom_url_input"),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { customError = onSaveCustomDohUrl(customUrlText) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("dns_save_custom_url_button"),
                        ) {
                            Text("Save Custom Resolver")
                        }
                    }
                }
            }
        }
        item(key = "dns_domain_blocklist") {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.testTag("dns_domain_blocklist_card"),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Domain & Tracker Blocklist (${sortedDomains.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Blocks exact domains and all subdomains locally with instant NXDOMAIN before leaving your device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = { onAddPresetDomains("Samsung Telemetry", DomainBlocklistPresets.SAMSUNG_TELEMETRY) },
                            label = { Text("+ Samsung Telemetry") },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("dns_preset_samsung"),
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onAddPresetDomains("Ad Networks", DomainBlocklistPresets.AD_NETWORKS) },
                            label = { Text("+ Ad Networks") },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("dns_preset_ads"),
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onAddPresetDomains("Social Trackers", DomainBlocklistPresets.SOCIAL_TRACKERS) },
                            label = { Text("+ Social Trackers") },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("dns_preset_social"),
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = domainInput,
                            onValueChange = {
                                domainInput = it
                                domainError = null
                            },
                            label = { Text("Block domain") },
                            placeholder = { Text("tracker.example.com") },
                            isError = domainError != null,
                            supportingText = domainError?.let { msg -> { Text(msg) } },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dns_block_domain_input"),
                        )
                        Button(
                            onClick = {
                                val err = onAddBlockedDomain(domainInput)
                                if (err == null) domainInput = "" else domainError = err
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .height(52.dp)
                                .testTag("dns_add_domain_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Add blocked domain",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (sortedDomains.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        sortedDomains.forEach { domain ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = domain,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = { onRemoveBlockedDomain(domain) },
                                        modifier = Modifier.testTag("dns_remove_domain_$domain"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove $domain",
                                            tint = semantic.blockRed,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        item(key = "dns_live_log") {
            DnsQueryLogCard(
                entries = dnsLog,
                blockedDomains = config.blockedDomains,
                onAddBlockedDomain = onAddBlockedDomain,
                onRemoveBlockedDomain = onRemoveBlockedDomain,
                onClearLog = onClearDnsLog,
            )
        }
    }
}

@Composable
private fun PrivacyProxyTab(
    title: String,
    description: String,
    enabled: Boolean,
    proxyStrictMode: Boolean,
    blockLeakBypasses: Boolean,
    host: String,
    port: Int,
    status: ModuleStatus,
    statusDetail: String,
    appInstalled: Boolean,
    installedLabel: String,
    missingLabel: String,
    installActionLabel: String,
    proxiedConnections: Long,
    proxyErrors: Long,
    killSwitchDrops: Long,
    latencyMs: Long,
    isProbing: Boolean,
    testTagPrefix: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    useBuiltInTor: Boolean? = null,
    bootstrapPercent: Int = 0,
    bootstrapSummary: String = "",
    isBuiltInRunning: Boolean = false,
    onToggleUseBuiltIn: ((Boolean) -> Unit)? = null,
    onRequestNewIdentity: (() -> Unit)? = null,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleStrictMode: (Boolean) -> Unit,
    onToggleBlockLeakBypasses: (Boolean) -> Unit,
    onSaveEndpoint: (String, String) -> Boolean,
    onProbe: () -> Unit,
    onOpenOrGetApp: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    var hostInput by remember(host) { mutableStateOf(host) }
    var portInput by remember(port) { mutableStateOf(port.toString()) }

    LaunchedEffect(host, port) {
        hostInput = host
        portInput = port.toString()
    }

    val statusColor = when (status) {
        ModuleStatus.ACTIVE -> semantic.allowGreen
        ModuleStatus.CHECKING -> MaterialTheme.colorScheme.primary
        ModuleStatus.UNAVAILABLE -> semantic.bypassOrange
        ModuleStatus.ERROR -> semantic.blockRed
        ModuleStatus.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 760.dp),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "${testTagPrefix}_status_card") {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = statusColor.copy(alpha = 0.14f),
                            modifier = Modifier.size(42.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = title,
                                    tint = statusColor,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = statusDetail,
                                style = MaterialTheme.typography.bodySmall,
                                color = statusColor,
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = onToggleEnabled,
                            modifier = Modifier.testTag("${testTagPrefix}_enable_switch"),
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MiniStatChip("Proxied", proxiedConnections.toString(), Modifier.weight(1f))
                        MiniStatChip("Drops", killSwitchDrops.toString(), Modifier.weight(1f))
                        MiniStatChip("Errors", proxyErrors.toString(), Modifier.weight(1f))
                        MiniStatChip(
                            "Latency",
                            if (latencyMs > 0L) "${latencyMs} ms" else "—",
                            Modifier.weight(1f),
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Strict Kill Switch (Fail-Closed)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Drops non-LAN TCP with RST whenever Tor/I2P proxy stops instead of leaking your real IP.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = proxyStrictMode,
                            onCheckedChange = onToggleStrictMode,
                            modifier = Modifier.testTag("${testTagPrefix}_strict_mode_switch"),
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Block Non-DNS UDP & QUIC Leaks",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Rejects non-LAN UDP (except port 53) since SOCKS5 proxies only carry TCP.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = blockLeakBypasses,
                            onCheckedChange = onToggleBlockLeakBypasses,
                            modifier = Modifier.testTag("${testTagPrefix}_block_leaks_switch"),
                        )
                    }
                }
            }
        }

        if (onToggleUseBuiltIn != null && useBuiltInTor != null) {
            item(key = "${testTagPrefix}_builtin_card") {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Built-in Tor (Recommended)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Bundled native Tor daemon inside NetSwitch—no Orbot needed. Turn off to use an external proxy.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = useBuiltInTor,
                                onCheckedChange = onToggleUseBuiltIn,
                                modifier = Modifier.testTag("${testTagPrefix}_use_builtin_switch"),
                            )
                        }

                        if (useBuiltInTor && isBuiltInRunning && bootstrapPercent < 100) {
                            Spacer(modifier = Modifier.height(12.dp))
                            LinearProgressIndicator(
                                progress = { (bootstrapPercent.coerceIn(0, 100)) / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .testTag("${testTagPrefix}_bootstrap_progress"),
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            val detailText = if (bootstrapSummary.isNotBlank()) {
                                "Bootstrapping Tor $bootstrapPercent% · $bootstrapSummary"
                            } else {
                                "Bootstrapping Tor $bootstrapPercent%…"
                            }
                            Text(
                                text = detailText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        if (useBuiltInTor && enabled && onRequestNewIdentity != null) {
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = onRequestNewIdentity,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("${testTagPrefix}_new_identity_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "New Tor Identity",
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(text = "New Tor Identity")
                            }
                        }
                    }
                }
            }
        }

        if (useBuiltInTor != true) {
            item(key = "${testTagPrefix}_companion_card") {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (appInstalled) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                            contentDescription = if (appInstalled) installedLabel else missingLabel,
                            tint = if (appInstalled) semantic.allowGreen else semantic.bypassOrange,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (appInstalled) installedLabel else missingLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onOpenOrGetApp,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("${testTagPrefix}_companion_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.OpenInNew,
                            contentDescription = installActionLabel,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = installActionLabel)
                    }
                }
            }
        }

        item(key = "${testTagPrefix}_endpoint_card") {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Local SOCKS5 Proxy Endpoint",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = hostInput,
                            onValueChange = { hostInput = it },
                            label = { Text("Host") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(2f)
                                .testTag("${testTagPrefix}_host_input"),
                        )
                        OutlinedTextField(
                            value = portInput,
                            onValueChange = { portInput = it.filter(Char::isDigit) },
                            label = { Text("Port") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("${testTagPrefix}_port_input"),
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = { onSaveEndpoint(hostInput, portInput) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("${testTagPrefix}_save_endpoint_button"),
                        ) {
                            Text("Save & Check")
                        }
                        Button(
                            onClick = onProbe,
                            enabled = !isProbing,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("${testTagPrefix}_probe_button"),
                        ) {
                            if (isProbing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Check proxy",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isProbing) "Checking..." else "Check Proxy")
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun MiniStatChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
