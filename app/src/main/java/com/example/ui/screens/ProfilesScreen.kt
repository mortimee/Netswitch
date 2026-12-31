package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DataSaverOn
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.InstalledAppsRepository
import com.example.data.RoutingPreset
import com.example.security.KgAgentQuotaManager
import com.example.ui.AppsUiState
import com.example.ui.SecurityUiState
import com.example.ui.components.AddHardBlockAppDialog
import com.example.ui.components.PowerGuardsCard
import com.example.ui.components.formatTimeShort
import com.example.ui.theme.LocalNetSwitchColors

@Composable
fun ProfilesScreen(
    uiState: AppsUiState,
    securityState: SecurityUiState,
    appsRepository: InstalledAppsRepository? = null,
    onApplyPreset: (RoutingPreset) -> Unit,
    onToggleKgAgentHardBlock: (Boolean) -> Unit,
    onAddCustomHardBlock: (Collection<String>, String?) -> Unit = { _, _ -> },
    onRemoveCustomHardBlock: (String) -> Unit = {},
    onSetKgAgentDailyLimit: (Long) -> Unit,
    onResetKgAgentDailyQuota: () -> Unit,
    onKillKgAgentBackgroundNow: () -> Unit,
    onOpenKgAgentAppInfo: () -> Unit,
    onOpenSecureFolder: () -> Unit = {},
    onViewSecureFolderTab: () -> Unit = {},
    onToggleAutoRestartOnBoot: (Boolean) -> Unit,
    onToggleBlockSystemOnMobile: (Boolean) -> Unit = {},
    onTogglePanicFreeze: () -> Unit = {},
    onAddPanicFreezeExcluded: (Collection<String>, String?) -> Unit = { _, _ -> },
    onRemovePanicFreezeExcluded: (String) -> Unit = {},
    onToggleScreenOffLockdown: (Boolean) -> Unit = {},
    onToggleAutoBlockNewApps: (Boolean) -> Unit = {},
    onAddBlockedIp: (String) -> String? = { null },
    onRemoveBlockedIp: (String) -> Unit = {},
    onOpenBatterySettings: () -> Unit,
    onOpenAlwaysOnVpnSettings: () -> Unit,
    onExportBackup: () -> Unit = {},
    onRestoreBackup: () -> Unit = {},
    onOpenManagePassword: () -> Unit,
    onToggleLock: () -> Unit,
    onDismissBanner: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val semantic = LocalNetSwitchColors.current

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 820.dp),
        ) {
            item(key = "header") {
                Column {
                    Text(
                        text = "One-Tap Routing Profiles",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Batch-configure installed apps between Wi-Fi and Mobile Data instantly without visiting system Settings.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (uiState.statusBannerMessage != null) {
                item(key = "status_banner") {
                    Surface(
                        onClick = onDismissBanner,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profiles_status_banner"),
                    ) {
                        Text(
                            text = uiState.statusBannerMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    }
                }
            }

            items(RoutingPreset.entries, key = { it.id }) { preset ->
                val (icon, accent) = when (preset) {
                    RoutingPreset.DATA_SAVER -> Icons.Default.DataSaverOn to semantic.wifiAccent
                    RoutingPreset.PUBLIC_WIFI_GUARD -> Icons.Default.Security to semantic.mobileAccent
                    RoutingPreset.FOCUS_OFFLINE -> Icons.Default.Block to semantic.blockedAccent
                    RoutingPreset.SECURE_FOLDER_STRICT -> Icons.Default.FolderSpecial to semantic.kernelBlue
                    RoutingPreset.RESET_AUTO -> Icons.Default.AutoAwesome to semantic.autoAccent
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("preset_card_${preset.id}"),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = accent.copy(alpha = 0.16f),
                                modifier = Modifier.size(42.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = preset.title,
                                        tint = accent,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = preset.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Button(
                            onClick = { onApplyPreset(preset) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accent.copy(alpha = 0.18f),
                                contentColor = accent,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("apply_preset_${preset.id}"),
                        ) {
                            Text(
                                text = "Apply ${preset.title}",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }

            item(key = "kg_agent_guard") {
                KgAgentHardBlockCard(
                    uiState = uiState,
                    appsRepository = appsRepository,
                    onToggleKgAgentHardBlock = onToggleKgAgentHardBlock,
                    onAddCustomHardBlock = onAddCustomHardBlock,
                    onRemoveCustomHardBlock = onRemoveCustomHardBlock,
                    onSetKgAgentDailyLimit = onSetKgAgentDailyLimit,
                    onResetKgAgentDailyQuota = onResetKgAgentDailyQuota,
                    onKillKgAgentBackgroundNow = onKillKgAgentBackgroundNow,
                    onOpenKgAgentAppInfo = onOpenKgAgentAppInfo,
                )
            }

            item(key = "secure_folder_profile") {
                SecureFolderProfileCard(
                    uiState = uiState,
                    onOpenSecureFolder = onOpenSecureFolder,
                    onViewSecureFolderTab = onViewSecureFolderTab,
                )
            }

            item(key = "power_guards") {
                PowerGuardsCard(
                    uiState = uiState,
                    appsRepository = appsRepository,
                    onTogglePanicFreeze = onTogglePanicFreeze,
                    onAddPanicFreezeExcluded = onAddPanicFreezeExcluded,
                    onRemovePanicFreezeExcluded = onRemovePanicFreezeExcluded,
                    onToggleScreenOffLockdown = onToggleScreenOffLockdown,
                    onToggleAutoBlockNewApps = onToggleAutoBlockNewApps,
                    onAddBlockedIp = onAddBlockedIp,
                    onRemoveBlockedIp = onRemoveBlockedIp,
                )
            }

            item(key = "continuous_enforcement") {
                ContinuousEnforcementCard(
                    uiState = uiState,
                    onToggleAutoRestartOnBoot = onToggleAutoRestartOnBoot,
                    onToggleBlockSystemOnMobile = onToggleBlockSystemOnMobile,
                    onOpenBatterySettings = onOpenBatterySettings,
                    onOpenAlwaysOnVpnSettings = onOpenAlwaysOnVpnSettings,
                )
            }

            item(key = "backup_restore") {
                BackupRestoreCard(
                    onExportBackup = onExportBackup,
                    onRestoreBackup = onRestoreBackup,
                )
            }

            item(key = "security_settings") {
                SecuritySettingsCard(
                    securityState = securityState,
                    onOpenManagePassword = onOpenManagePassword,
                    onToggleLock = onToggleLock,
                )
            }

            item(key = "quick_panel_tip") {
                QuickPanelIntegrationCard(icon = Icons.Default.Tune)
            }
        }
    }
}

@Composable
private fun KgAgentHardBlockCard(
    uiState: AppsUiState,
    appsRepository: InstalledAppsRepository?,
    onToggleKgAgentHardBlock: (Boolean) -> Unit,
    onAddCustomHardBlock: (Collection<String>, String?) -> Unit,
    onRemoveCustomHardBlock: (String) -> Unit,
    onSetKgAgentDailyLimit: (Long) -> Unit,
    onResetKgAgentDailyQuota: () -> Unit,
    onKillKgAgentBackgroundNow: () -> Unit,
    onOpenKgAgentAppInfo: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    val active = uiState.kgAgentHardBlockEnabled
    val quota = uiState.vpnState.kgAgentQuota
    val customPackages = remember(uiState.customHardBlockedPackages) {
        uiState.customHardBlockedPackages.sortedBy { it.lowercase() }
    }
    var showAddDialog by remember { mutableStateOf(false) }
    val accent = if (active) semantic.blockRed else MaterialTheme.colorScheme.onSurfaceVariant
    val limitLabel = KgAgentQuotaManager.formatLimitLabel(quota.dailyLimitBytes)
    val osText = KgAgentQuotaManager.formatBytesShort(quota.todayOsDeltaBytes)
    val blockedText = KgAgentQuotaManager.formatBytesShort(quota.todayBlockedBytes)
    val progressColor = when {
        quota.isExceeded -> semantic.blockRed
        quota.progressFraction >= 0.7f -> semantic.bypassOrange
        else -> semantic.allowGreen
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("kg_agent_guard_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, if (active) accent.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accent.copy(alpha = 0.16f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Block,
                            contentDescription = "KG Agent hard block",
                            tint = accent,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "KG Agent Total Block",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (active) {
                            "Blocked on Wi-Fi, Data, LAN & VPN bypass"
                        } else {
                            "Hard-block disabled"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = accent,
                    )
                }
                Switch(
                    checked = active,
                    onCheckedChange = onToggleKgAgentHardBlock,
                    modifier = Modifier.testTag("kg_agent_hard_block_switch"),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Blocks Samsung KG Agent / Knox Guard plus any apps you add below with instant TCP RST & ICMP/ICMPv6 rejects — even after Reset All to Auto.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "KG detected: ${uiState.detectedKgAgentCount} • Custom added: ${customPackages.size} • Packets dropped: ${uiState.vpnState.kgAgentPacketsBlocked}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(modifier = Modifier.height(10.dp))
            if (customPackages.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    customPackages.forEach { pkg ->
                        val resolvedLabel = remember(pkg, uiState.apps) {
                            uiState.apps.firstOrNull { app ->
                                app.info.packageName.equals(pkg, ignoreCase = true) ||
                                    app.info.memberPackages.any { it.packageName.equals(pkg, ignoreCase = true) }
                            }?.let { app ->
                                app.info.memberPackages.firstOrNull {
                                    it.packageName.equals(pkg, ignoreCase = true)
                                }?.appName ?: app.info.appName
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, semantic.blockRed.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp, end = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 8.dp),
                                ) {
                                    Text(
                                        text = resolvedLabel ?: pkg,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (resolvedLabel != null && !resolvedLabel.equals(pkg, ignoreCase = true)) {
                                        Text(
                                            text = pkg,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onRemoveCustomHardBlock(pkg) },
                                    modifier = Modifier.testTag("remove_custom_hard_block_$pkg"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove $pkg from hard block",
                                        tint = semantic.blockRed,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (appsRepository != null) {
                OutlinedButton(
                    onClick = { showAddDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("add_custom_hard_block_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add apps to hard block",
                        tint = semantic.blockRed,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Add Apps to Hard Block",
                        style = MaterialTheme.typography.labelMedium,
                        color = semantic.blockRed,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Daily Background Data Limit",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = (if (quota.isExceeded) semantic.blockRed else progressColor).copy(alpha = 0.16f),
                ) {
                    Text(
                        text = if (quota.isExceeded) "LIMIT HIT • $limitLabel" else limitLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = progressColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { quota.progressFraction },
                color = progressColor,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .testTag("kg_agent_quota_progress"),
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Today OS BG: $osText • Blocked attempts: $blockedText",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val lastKillText = if (quota.lastKillTimestampMs > 0L) {
                " • Last: ${formatTimeShort(quota.lastKillTimestampMs)}"
            } else {
                ""
            }
            Text(
                text = "Auto-kills today: ${quota.killsToday}$lastKillText",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                KgAgentQuotaManager.LIMIT_OPTIONS.forEach { optionBytes ->
                    val selected = quota.dailyLimitBytes == optionBytes
                    val optionLabel = KgAgentQuotaManager.formatLimitLabel(optionBytes)
                    FilterChip(
                        selected = selected,
                        onClick = { onSetKgAgentDailyLimit(optionBytes) },
                        label = {
                            Text(
                                text = optionLabel,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = semantic.blockRed.copy(alpha = 0.2f),
                            selectedLabelColor = semantic.blockRed,
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("kg_limit_chip_${optionBytes}"),
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onKillKgAgentBackgroundNow,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = semantic.blockRed.copy(alpha = 0.18f),
                        contentColor = semantic.blockRed,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("kg_kill_bg_now_button"),
                ) {
                    Text(
                        text = "Kill BG Now",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                OutlinedButton(
                    onClick = onResetKgAgentDailyQuota,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("kg_reset_quota_button"),
                ) {
                    Text(
                        text = "Reset Today",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onOpenKgAgentAppInfo,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("kg_open_app_info_button"),
            ) {
                Text(
                    text = "App Info / Force Stop",
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "When the daily limit is exceeded, NetSwitch kills cached background processes and sends an alert. Android does not allow non-root apps to silently run system Force Stop — tap App Info to force-stop and disable native Background Data.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showAddDialog && appsRepository != null) {
        AddHardBlockAppDialog(
            apps = uiState.apps,
            customHardBlockedPackages = uiState.customHardBlockedPackages,
            appsRepository = appsRepository,
            onAddPackages = onAddCustomHardBlock,
            onRemovePackage = onRemoveCustomHardBlock,
            onDismiss = { showAddDialog = false },
        )
    }
}

@Composable
private fun ContinuousEnforcementCard(
    uiState: AppsUiState,
    onToggleAutoRestartOnBoot: (Boolean) -> Unit,
    onToggleBlockSystemOnMobile: (Boolean) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAlwaysOnVpnSettings: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    val batteryOk = uiState.isIgnoringBatteryOptimizations
    val displayHz = uiState.vpnState.activeDisplayHz.toInt()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("continuous_enforcement_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = semantic.allowGreen.copy(alpha = 0.16f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = "Continuous background enforcement",
                            tint = semantic.allowGreen,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Continuous Background Guard",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Watchdog recovery • No VPN bypass allowed",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.allowGreen,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-resume on boot & updates",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Restarts firewall rules automatically after phone reboot.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.autoRestartOnBootEnabled,
                    onCheckedChange = onToggleAutoRestartOnBoot,
                    modifier = Modifier.testTag("auto_restart_boot_switch"),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Block unlisted system apps on mobile data",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Stops background system apps from routing mobile data in standby unless explicitly allowed.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.blockUnlistedSystemOnMobile,
                    onCheckedChange = onToggleBlockSystemOnMobile,
                    modifier = Modifier.testTag("block_system_mobile_switch"),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenBatterySettings,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_battery_settings_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.BatteryChargingFull,
                        contentDescription = "Battery settings",
                        tint = if (batteryOk) semantic.allowGreen else semantic.bypassOrange,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (batteryOk) "Battery OK" else "Fix Battery",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                OutlinedButton(
                    onClick = onOpenAlwaysOnVpnSettings,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_vpn_settings_button"),
                ) {
                    Text(
                        text = "Always-On VPN",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "For 24/7 standby on Samsung One UI, set Battery to Unrestricted (Never sleeping apps) and enable Always-On VPN for NetSwitch.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Speed,
                    contentDescription = "High refresh rate",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Display target 90 Hz • Active: $displayHz Hz • Fast 400 ms packet telemetry",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BackupRestoreCard(
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("backup_restore_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accent.copy(alpha = 0.16f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Restore,
                            contentDescription = "Backup and restore rules",
                            tint = accent,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Backup & Restore Rules",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Export or import your rules as a JSON file",
                        style = MaterialTheme.typography.bodySmall,
                        color = accent,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Includes all per-app rules, hard-blocked apps, IP/CIDR rules, DNS/Tor/I2P settings, blocked domains, whitelist mode, system mobile-data guard, screen-off lockdown, auto-block new apps, boot auto-resume, and daily KG limit. Passwords are excluded.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onExportBackup,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent.copy(alpha = 0.18f),
                        contentColor = accent,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("export_rules_backup_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Upload,
                        contentDescription = "Export backup",
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Export Backup",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                OutlinedButton(
                    onClick = onRestoreBackup,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("restore_rules_backup_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Restore backup",
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Restore Backup",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun SecuritySettingsCard(
    securityState: SecurityUiState,
    onOpenManagePassword: () -> Unit,
    onToggleLock: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    val statusText = when {
        !securityState.hasFirewallPassword -> "No firewall password set"
        securityState.isFirewallLocked -> "Protected • Currently Locked"
        else -> "Protected • Currently Unlocked"
    }
    val statusColor = when {
        !securityState.hasFirewallPassword -> MaterialTheme.colorScheme.onSurfaceVariant
        securityState.isFirewallLocked -> semantic.bypassOrange
        else -> semantic.allowGreen
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("firewall_security_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = statusColor.copy(alpha = 0.16f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (securityState.hasFirewallPassword && securityState.isFirewallLocked) {
                                Icons.Default.Lock
                            } else {
                                Icons.Default.LockOpen
                            },
                            contentDescription = "Firewall password protection",
                            tint = statusColor,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Firewall Password",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Lock your firewall rules, presets, and shield pause button with a custom password. Locks automatically whenever you leave the app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onOpenManagePassword,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = semantic.allowGreen,
                        contentColor = Color.White,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("manage_firewall_password_button"),
                ) {
                    Text(
                        text = if (securityState.hasFirewallPassword) {
                            "Change / Remove"
                        } else {
                            "Set Password"
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                if (securityState.hasFirewallPassword) {
                    OutlinedButton(
                        onClick = onToggleLock,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("profiles_lock_toggle_button"),
                    ) {
                        Text(
                            text = if (securityState.isFirewallLocked) "Unlock" else "Lock Now",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.PhoneAndroid,
                    contentDescription = "Lock screen launch enabled",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Lock screen access enabled — open NetSwitch from the lock screen shortcut or notification without unlocking the phone.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun QuickPanelIntegrationCard(icon: ImageVector) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = "Quick Panel tile",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Samsung One UI Quick Panel Tile",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Swipe down twice from the top of your Galaxy screen, tap Edit buttons, and drag the NetSwitch tile into your Quick Panel to toggle per-app Wi-Fi/Mobile routing from any screen.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SecureFolderProfileCard(
    uiState: AppsUiState,
    onOpenSecureFolder: () -> Unit,
    onViewSecureFolderTab: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    val status = uiState.profileStatus
    val accent = semantic.kernelBlue

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("secure_folder_profile_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accent.copy(alpha = 0.16f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.FolderSpecial,
                            contentDescription = "Secure Folder profile",
                            tint = accent,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Secure Folder / Work Profile",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Active: ${status.activeProfileLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = accent,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (status.isRunningInsideIsolatedProfile) {
                    "This NetSwitch instance is running inside an isolated profile. Its rules, database, and VPN tunnel are completely separate from your main profile."
                } else {
                    "To give Secure Folder apps their own firewall profile and VPN tunnel, open Secure Folder → tap + (Add apps) → add NetSwitch. Android isolates each profile's VPN scope so main-profile rules cannot intercept Secure Folder traffic."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Other profiles detected: ${status.otherProfilesCount} • Visible cross-profile apps: ${status.crossProfileAppsCount}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onViewSecureFolderTab,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent.copy(alpha = 0.18f),
                        contentColor = accent,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("profiles_view_secure_folder_button"),
                ) {
                    Text(
                        text = "View Profile Tab",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (status.isSecureFolderInstalled) {
                    OutlinedButton(
                        onClick = onOpenSecureFolder,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("profiles_open_secure_folder_button"),
                    ) {
                        Text(
                            text = "Open Folder",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

