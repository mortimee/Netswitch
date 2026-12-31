package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PauseCircleFilled
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.InstalledAppsRepository
import com.example.ui.AppsUiState
import com.example.ui.theme.LocalNetSwitchColors

@Composable
fun PowerGuardsCard(
    uiState: AppsUiState,
    appsRepository: InstalledAppsRepository? = null,
    onTogglePanicFreeze: () -> Unit,
    onAddPanicFreezeExcluded: (Collection<String>, String?) -> Unit = { _, _ -> },
    onRemovePanicFreezeExcluded: (String) -> Unit = {},
    onToggleScreenOffLockdown: (Boolean) -> Unit,
    onToggleAutoBlockNewApps: (Boolean) -> Unit,
    onAddBlockedIp: (String) -> String?,
    onRemoveBlockedIp: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalNetSwitchColors.current
    val panicActive = uiState.panicFreezeActive
    val excludedPackages = remember(uiState.panicFreezeExcludedPackages) {
        uiState.panicFreezeExcludedPackages.sortedBy { it.lowercase() }
    }
    var showExcludeDialog by remember { mutableStateOf(false) }
    val appSourceList = remember(uiState.allApps, uiState.apps) {
        uiState.allApps.ifEmpty { uiState.apps }
    }
    val ipEntries = remember(uiState.blockedIpEntries) {
        uiState.blockedIpEntries.sorted()
    }
    var ipInput by remember { mutableStateOf("") }
    var ipError by remember { mutableStateOf<String?>(null) }

    val submitIp: () -> Unit = {
        val err = onAddBlockedIp(ipInput)
        if (err == null) {
            ipInput = ""
            ipError = null
        } else {
            ipError = err
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("power_guards_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (panicActive) semantic.blockRed else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = (if (panicActive) semantic.blockRed else MaterialTheme.colorScheme.primary).copy(alpha = 0.16f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = "Advanced firewall power guards",
                            tint = if (panicActive) semantic.blockRed else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Power Guards",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (panicActive) {
                            if (excludedPackages.isNotEmpty()) {
                                "PANIC FREEZE ACTIVE — ${excludedPackages.size} app${if (excludedPackages.size == 1) "" else "s"} excluded"
                            } else {
                                "PANIC FREEZE ACTIVE — All apps blocked"
                            }
                        } else {
                            "Panic freeze • Screen-off lockdown • IP/CIDR firewall"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (panicActive) semantic.blockRed else MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 1. One-Tap Panic Freeze
            if (panicActive) {
                Button(
                    onClick = onTogglePanicFreeze,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = semantic.allowGreen,
                        contentColor = Color.White,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("panic_freeze_toggle_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Resume saved rules",
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Unfreeze & Restore Saved Rules",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            } else {
                Button(
                    onClick = onTogglePanicFreeze,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = semantic.blockRed.copy(alpha = 0.16f),
                        contentColor = semantic.blockRed,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("panic_freeze_toggle_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.PauseCircleFilled,
                        contentDescription = "Freeze all apps",
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (excludedPackages.isNotEmpty()) {
                            "Panic Freeze (Except ${excludedPackages.size})"
                        } else {
                            "Panic Freeze All Apps"
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Instantly freezes apps across Wi-Fi, Mobile Data, and LAN without erasing your saved rules. Excluded user apps stay online.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (excludedPackages.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    excludedPackages.forEach { pkg ->
                        val resolvedLabel = remember(pkg, appSourceList) {
                            appSourceList.firstOrNull { app ->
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
                            border = BorderStroke(1.dp, semantic.allowGreen.copy(alpha = 0.35f)),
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
                                    onClick = { onRemovePanicFreezeExcluded(pkg) },
                                    modifier = Modifier.testTag("remove_panic_exclude_$pkg"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove $pkg from Panic Freeze exclusions",
                                        tint = semantic.allowGreen,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (appsRepository != null) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showExcludeDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("panic_freeze_exclude_apps_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Exclude user apps from Panic Freeze",
                        tint = semantic.allowGreen,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (excludedPackages.isNotEmpty()) {
                            "Exclude User Apps (${excludedPackages.size} excluded)"
                        } else {
                            "Exclude User Apps"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = semantic.allowGreen,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(10.dp))

            // 2. Screen-Off Standby Lockdown
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Bedtime,
                    contentDescription = "Screen-off lockdown",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Screen-Off Standby Lockdown",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Blocks all unlisted apps 3 seconds after the screen turns off, then releases instantly on wake.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.screenOffLockdownEnabled,
                    onCheckedChange = onToggleScreenOffLockdown,
                    modifier = Modifier.testTag("screen_off_lockdown_switch"),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(10.dp))

            // 3. Auto-Block Newly Installed Apps
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.NewReleases,
                    contentDescription = "Auto-block newly installed apps",
                    tint = semantic.bypassOrange,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-Block Newly Installed Apps",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Stops new apps from contacting any server on first launch until you allow them.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.autoBlockNewAppsEnabled,
                    onCheckedChange = onToggleAutoBlockNewApps,
                    modifier = Modifier.testTag("auto_block_new_apps_switch"),
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(12.dp))

            // 4. Custom IP / CIDR Blocklist
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.PublicOff,
                        contentDescription = "IP and CIDR blocklist",
                        tint = semantic.blockRed,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "IP / CIDR Server Blocklist",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = "${ipEntries.size} active • ${uiState.vpnState.ipBlocklistHits} hits",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Block exact IPv4/IPv6 servers or CIDR ranges across all non-bypassed apps with instant TCP RST / ICMP rejects.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = ipInput,
                    onValueChange = {
                        ipInput = it
                        if (ipError != null) ipError = null
                    },
                    placeholder = {
                        Text(
                            text = "e.g. 104.16.0.0/12 or 2001:db8::/32",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    isError = ipError != null,
                    supportingText = ipError?.let { msg ->
                        { Text(text = msg, style = MaterialTheme.typography.labelSmall) }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitIp() }),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ip_blocklist_input"),
                )
                OutlinedButton(
                    onClick = submitIp,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .height(56.dp)
                        .testTag("add_ip_block_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add blocked IP or CIDR",
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Block")
                }
            }

            if (ipEntries.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ipEntries.forEach { entry ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, semantic.blockRed.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = entry,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 8.dp),
                                )
                                IconButton(
                                    onClick = { onRemoveBlockedIp(entry) },
                                    modifier = Modifier.testTag("remove_ip_block_$entry"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove $entry from IP blocklist",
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

    if (showExcludeDialog && appsRepository != null) {
        ExcludePanicFreezeAppDialog(
            apps = appSourceList,
            excludedPackages = uiState.panicFreezeExcludedPackages,
            customHardBlockedPackages = uiState.customHardBlockedPackages,
            kgAgentHardBlockEnabled = uiState.kgAgentHardBlockEnabled,
            appsRepository = appsRepository,
            onAddPackages = onAddPanicFreezeExcluded,
            onRemovePackage = onRemovePanicFreezeExcluded,
            onDismiss = { showExcludeDialog = false },
        )
    }
}
