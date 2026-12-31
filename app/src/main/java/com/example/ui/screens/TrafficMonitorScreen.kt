package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.PauseCircleFilled
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.InstalledAppsRepository
import com.example.data.TrafficEventEntity
import com.example.ui.AppNetworkItem
import com.example.ui.components.ExcludePanicFreezeAppDialog
import com.example.ui.components.formatBytesCompact
import com.example.ui.components.formatTimeShort
import com.example.ui.theme.LocalNetSwitchColors
import com.example.vpn.VpnRuntimeState

@Composable
fun TrafficMonitorScreen(
    vpnState: VpnRuntimeState,
    events: List<TrafficEventEntity>,
    onClearLogs: () -> Unit,
    onTogglePanicFreeze: () -> Unit = {},
    allApps: List<AppNetworkItem> = emptyList(),
    panicFreezeExcludedPackages: Set<String> = emptySet(),
    customHardBlockedPackages: Set<String> = emptySet(),
    kgAgentHardBlockEnabled: Boolean = true,
    appsRepository: InstalledAppsRepository? = null,
    onAddPanicFreezeExcluded: (Collection<String>, String?) -> Unit = { _, _ -> },
    onRemovePanicFreezeExcluded: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val semantic = LocalNetSwitchColors.current
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showExcludeDialog by remember { mutableStateOf(false) }
    LaunchedEffect(vpnState.isRunning) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 820.dp),
        ) {
            item(key = "monitor_header") {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Live Traffic Guard",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = "Real-time per-app packets routed or blocked",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (events.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onClearLogs,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("clear_logs_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = "Clear traffic logs",
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Clear")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TelemetrySummaryCard(
                            title = "Packets Blocked",
                            value = vpnState.packetsBlocked.toString(),
                            accent = semantic.blockedAccent,
                            modifier = Modifier.weight(1f),
                        )
                        TelemetrySummaryCard(
                            title = "KG Blocked",
                            value = vpnState.kgAgentPacketsBlocked.toString(),
                            accent = semantic.blockRed,
                            modifier = Modifier.weight(1f),
                        )
                        TelemetrySummaryCard(
                            title = "Mobile Routed",
                            value = formatBytesCompact(vpnState.bytesRoutedMobile),
                            accent = semantic.mobileAccent,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    StandbyHealthStrip(
                        vpnState = vpnState,
                        nowMs = nowMs,
                        allApps = allApps,
                        excludedPackages = panicFreezeExcludedPackages,
                        showExcludeButton = appsRepository != null,
                        onTogglePanicFreeze = onTogglePanicFreeze,
                        onOpenExcludeDialog = { showExcludeDialog = true },
                        onRemoveExcluded = onRemovePanicFreezeExcluded,
                    )
                }
            }

            if (events.isEmpty()) {
                item(key = "empty_logs") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Default.MonitorHeart,
                                contentDescription = "No traffic events",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(44.dp),
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.empty_logs_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.empty_logs_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(events, key = { it.id }) { event ->
                    TrafficEventRow(event = event)
                }
            }
        }
    }

    if (showExcludeDialog && appsRepository != null) {
        ExcludePanicFreezeAppDialog(
            apps = allApps,
            excludedPackages = panicFreezeExcludedPackages,
            customHardBlockedPackages = customHardBlockedPackages,
            kgAgentHardBlockEnabled = kgAgentHardBlockEnabled,
            appsRepository = appsRepository,
            onAddPackages = onAddPanicFreezeExcluded,
            onRemovePackage = onRemovePanicFreezeExcluded,
            onDismiss = { showExcludeDialog = false },
        )
    }
}

@Composable
private fun TelemetrySummaryCard(
    title: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                color = accent,
            )
        }
    }
}

@Composable
private fun TrafficEventRow(event: TrafficEventEntity) {
    val semantic = LocalNetSwitchColors.current
    val isRouted = event.action.startsWith("ROUTED_")
    val accent = when (event.action) {
        "ROUTED_MOBILE" -> semantic.mobileAccent
        "ROUTED_LAN", "ROUTED_INTERNET" -> semantic.allowGreen
        "BLOCKED_LAN" -> semantic.bypassOrange
        "BLOCKED_KG_AGENT", "KG_LIMIT_AUTO_STOP", "BLOCKED_IP_RULE" -> semantic.blockRed
        else -> semantic.blockedAccent
    }
    val badgeText = when (event.action) {
        "ROUTED_MOBILE" -> "MOBILE RADIO"
        "ROUTED_LAN" -> "LAN ALLOWED"
        "ROUTED_INTERNET" -> "INTERNET ALLOWED"
        "BLOCKED_LAN" -> "LAN BLOCKED"
        "BLOCKED_KG_AGENT" -> "KG AGENT BLOCKED"
        "KG_LIMIT_AUTO_STOP" -> "AUTO-STOP TRIGGERED"
        "BLOCKED_IP_RULE" -> "IP BLOCKED"
        "BLOCKED_MOBILE_LEAK" -> "MOBILE BLOCKED"
        "BLOCKED_WIFI_LEAK" -> "WI-FI BLOCKED"
        else -> "OFFLINE BLOCKED"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.16f),
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isRouted) Icons.Default.SignalCellularAlt else Icons.Default.Block,
                        contentDescription = badgeText,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = event.appName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${event.protocol} → ${event.destination}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = accent.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelMedium,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "${formatTimeShort(event.timestamp)} • ${formatBytesCompact(event.bytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StandbyHealthStrip(
    vpnState: VpnRuntimeState,
    nowMs: Long,
    allApps: List<AppNetworkItem>,
    excludedPackages: Set<String>,
    showExcludeButton: Boolean,
    onTogglePanicFreeze: () -> Unit,
    onOpenExcludeDialog: () -> Unit,
    onRemoveExcluded: (String) -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    val sortedExcluded = remember(excludedPackages) {
        excludedPackages.sortedBy { it.lowercase() }
    }
    val uptimeLabel = if (vpnState.isRunning && vpnState.tunnelStartedAtMs > 0L) {
        formatDurationCompact((nowMs - vpnState.tunnelStartedAtMs).coerceAtLeast(0L))
    } else {
        "Off"
    }
    val heartbeatLabel = if (vpnState.lastWatchdogHeartbeatMs > 0L) {
        formatTimeShort(vpnState.lastWatchdogHeartbeatMs)
    } else {
        "Pending"
    }
    val accent = when {
        vpnState.panicFreezeActive -> semantic.blockRed
        vpnState.screenOffLockdownActive -> semantic.bypassOrange
        vpnState.isRunning -> semantic.allowGreen
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("standby_health_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = "Standby health status",
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when {
                            vpnState.panicFreezeActive && vpnState.panicFreezeExcludedCount > 0 ->
                                "PANIC FREEZE (${vpnState.panicFreezeExcludedCount} EXCLUDED)"
                            vpnState.panicFreezeActive -> "PANIC FREEZE ACTIVE"
                            vpnState.screenOffLockdownActive -> "Screen-Off Lockdown"
                            else -> "Standby Health"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                    )
                }
                Button(
                    onClick = onTogglePanicFreeze,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (vpnState.panicFreezeActive) {
                            semantic.allowGreen
                        } else {
                            semantic.blockRed.copy(alpha = 0.16f)
                        },
                        contentColor = if (vpnState.panicFreezeActive) Color.White else semantic.blockRed,
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("monitor_panic_freeze_button"),
                ) {
                    Icon(
                        imageVector = if (vpnState.panicFreezeActive) {
                            Icons.Default.PlayArrow
                        } else {
                            Icons.Default.PauseCircleFilled
                        },
                        contentDescription = if (vpnState.panicFreezeActive) "Unfreeze all apps" else "Panic freeze all apps",
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (vpnState.panicFreezeActive) "Unfreeze" else "Freeze All",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HealthMetricPill("Uptime", uptimeLabel, Modifier.weight(1f))
                HealthMetricPill("Self-Heals", vpnState.selfHealCount.toString(), Modifier.weight(1f))
                HealthMetricPill("Watchdog", heartbeatLabel, Modifier.weight(1f))
                HealthMetricPill("IP Hits", vpnState.ipBlocklistHits.toString(), Modifier.weight(1f))
            }

            if (showExcludeButton) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                if (sortedExcluded.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        sortedExcluded.forEach { pkg ->
                            val resolvedLabel = remember(pkg, allApps) {
                                allApps.firstOrNull { app ->
                                    app.info.packageName.equals(pkg, ignoreCase = true) ||
                                        app.info.memberPackages.any { it.packageName.equals(pkg, ignoreCase = true) }
                                }?.let { app ->
                                    app.info.memberPackages.firstOrNull {
                                        it.packageName.equals(pkg, ignoreCase = true)
                                    }?.appName ?: app.info.appName
                                } ?: pkg
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = semantic.allowGreen.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, semantic.allowGreen.copy(alpha = 0.4f)),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(start = 10.dp),
                                ) {
                                    Text(
                                        text = resolvedLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    IconButton(
                                        onClick = { onRemoveExcluded(pkg) },
                                        modifier = Modifier.testTag("monitor_remove_panic_exclude_$pkg"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove $resolvedLabel from Panic Freeze exclusions",
                                            tint = semantic.allowGreen,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOpenExcludeDialog,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, semantic.allowGreen.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("monitor_panic_exclude_apps_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Exclude user apps from Panic Freeze",
                        tint = semantic.allowGreen,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (sortedExcluded.isNotEmpty()) {
                            "Exclude User Apps (${sortedExcluded.size} excluded)"
                        } else {
                            "Exclude User Apps"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = semantic.allowGreen,
                    )
                }
            }
        }
    }
}

@Composable
private fun HealthMetricPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun formatDurationCompact(durationMs: Long): String {
    val totalMinutes = durationMs / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L -> "${hours}h ${minutes}m"
        totalMinutes > 0L -> "${totalMinutes}m"
        else -> "<1m"
    }
}
