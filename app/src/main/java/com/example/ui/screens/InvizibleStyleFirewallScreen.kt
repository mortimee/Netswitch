package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.ImportExport
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.InstalledAppsRepository
import com.example.data.NetworkMode
import com.example.profile.CrossProfileAppEntry
import com.example.profile.FirewallProfileScope
import com.example.ui.AppNetworkItem
import com.example.ui.AppsUiState
import com.example.ui.SecurityUiState
import com.example.ui.components.AppDetailBottomSheet
import com.example.ui.components.AppIconThumbnail
import com.example.ui.theme.LocalNetSwitchColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvizibleStyleFirewallScreen(
    uiState: AppsUiState,
    securityState: SecurityUiState,
    appsRepository: InstalledAppsRepository,
    onToggleShield: () -> Unit,
    onToggleWhitelistMode: (Boolean) -> Unit,
    onToggleShowSystemApps: () -> Unit,
    onFirewallLockClick: () -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onToggleLan: (AppNetworkItem) -> Unit,
    onToggleWifi: (AppNetworkItem) -> Unit,
    onToggleData: (AppNetworkItem) -> Unit,
    onToggleBypassVpn: (AppNetworkItem) -> Unit,
    onSetAppMode: (AppNetworkItem, NetworkMode) -> Unit,
    onRefresh: () -> Unit,
    onLaunchApp: (String) -> Unit,
    onDismissBanner: () -> Unit,
    onSelectProfileScope: (FirewallProfileScope) -> Unit = {},
    onOpenSecureFolder: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val semantic = LocalNetSwitchColors.current
    var selectedDetailUid by remember { mutableStateOf<Int?>(null) }

    val selectedDetailItem = remember(selectedDetailUid, uiState.apps) {
        selectedDetailUid?.let { uid -> uiState.apps.firstOrNull { it.info.uid == uid } }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 960.dp),
        ) {
            // InviZible Pro-style Firewall Header Surface
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Title + WHITELIST/BLACKLIST toggle + System Apps toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Firewall",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (uiState.profileStatus.isRunningInsideIsolatedProfile) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = semantic.kernelBlue.copy(alpha = 0.18f),
                                    ) {
                                        Text(
                                            text = "SECURE FOLDER",
                                            color = semantic.kernelBlue,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "${uiState.apps.size} entries • ${uiState.customRuleCount} custom rules",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        FilterChip(
                            selected = uiState.isWhitelistMode,
                            onClick = { onToggleWhitelistMode(!uiState.isWhitelistMode) },
                            label = {
                                Text(
                                    text = if (uiState.isWhitelistMode) "WHITELIST" else "BLACKLIST",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = semantic.allowGreen.copy(alpha = 0.2f),
                                selectedLabelColor = semantic.allowGreen,
                            ),
                            modifier = Modifier.testTag("whitelist_blacklist_chip"),
                        )

                        Spacer(modifier = Modifier.width(4.dp))

                        IconButton(
                            onClick = onFirewallLockClick,
                            modifier = Modifier.testTag("firewall_lock_button"),
                        ) {
                            Icon(
                                imageVector = if (securityState.hasFirewallPassword && securityState.isFirewallLocked) {
                                    Icons.Default.Lock
                                } else {
                                    Icons.Default.LockOpen
                                },
                                contentDescription = when {
                                    !securityState.hasFirewallPassword -> "Set firewall password"
                                    securityState.isFirewallLocked -> "Unlock firewall"
                                    else -> "Lock firewall"
                                },
                                tint = when {
                                    !securityState.hasFirewallPassword -> MaterialTheme.colorScheme.onSurfaceVariant
                                    securityState.isFirewallLocked -> semantic.bypassOrange
                                    else -> semantic.allowGreen
                                },
                            )
                        }

                        IconButton(
                            onClick = onToggleShowSystemApps,
                            modifier = Modifier.testTag("toggle_system_apps_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Android,
                                contentDescription = if (uiState.showSystemApps) "Hide system apps" else "Show system apps",
                                tint = if (uiState.showSystemApps) semantic.allowGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // Compact Live Shield Bar (Wi-Fi / Mobile status + Activate/Pause VPN)
                    CompactShieldBar(
                        uiState = uiState,
                        onToggleShield = onToggleShield,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )

                    AnimatedVisibility(visible = securityState.hasFirewallPassword && securityState.isFirewallLocked) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = semantic.bypassOrange.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, semantic.bypassOrange.copy(alpha = 0.45f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = stringResource(R.string.firewall_locked_title),
                                    tint = semantic.bypassOrange,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.firewall_lock_banner),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = onFirewallLockClick,
                                    modifier = Modifier.testTag("firewall_banner_unlock_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.unlock_action),
                                        color = semantic.bypassOrange,
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = uiState.statusBannerMessage != null) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Info,
                                    contentDescription = "Rule notice",
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = uiState.statusBannerMessage.orEmpty(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = onDismissBanner) {
                                    Text("OK")
                                }
                            }
                        }
                    }

                    // Profile Scope Selector (Main Profile vs Secure Folder / Work Profile)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = uiState.selectedProfileScope == FirewallProfileScope.MAIN_PROFILE,
                            onClick = { onSelectProfileScope(FirewallProfileScope.MAIN_PROFILE) },
                            label = {
                                Text(
                                    text = if (uiState.profileStatus.isRunningInsideIsolatedProfile) {
                                        "This Profile"
                                    } else {
                                        "Main Profile"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("profile_scope_main"),
                        )
                        val crossCount = uiState.crossProfileApps.size
                        FilterChip(
                            selected = uiState.selectedProfileScope == FirewallProfileScope.SECURE_FOLDER,
                            onClick = { onSelectProfileScope(FirewallProfileScope.SECURE_FOLDER) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.FolderSpecial,
                                    contentDescription = "Secure Folder profile",
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = {
                                Text(
                                    text = if (crossCount > 0) "Secure Folder ($crossCount)" else "Secure Folder",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = semantic.kernelBlue.copy(alpha = 0.2f),
                                selectedLabelColor = semantic.kernelBlue,
                                selectedLeadingIconColor = semantic.kernelBlue,
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("profile_scope_secure_folder"),
                        )
                    }

                    // Search Bar
                    OutlinedTextField(
                        value = uiState.searchQuery,
                        onValueChange = onSearchQueryChanged,
                        placeholder = {
                            Text(
                                text = stringResource(R.string.search_apps_hint),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = "Search apps",
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        trailingIcon = {
                            if (uiState.searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { onSearchQueryChanged("") },
                                    modifier = Modifier.testTag("clear_search_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear search",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = semantic.allowGreen,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            focusedContainerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("search_apps_input"),
                    )

                    // Column Headers matching InviZible Pro (aligned with 48.dp touch targets)
                    if (uiState.selectedProfileScope == FirewallProfileScope.MAIN_PROFILE ||
                        uiState.profileStatus.isRunningInsideIsolatedProfile
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "APP / UID",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            ColumnHeaderLabel("LAN")
                            ColumnHeaderLabel("WIFI")
                            ColumnHeaderLabel("DATA")
                            ColumnHeaderLabel("VPN")
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
                }
            }

            val showCrossProfileView = uiState.selectedProfileScope == FirewallProfileScope.SECURE_FOLDER &&
                !uiState.profileStatus.isRunningInsideIsolatedProfile

            if (showCrossProfileView) {
                val filteredCrossApps = remember(uiState.crossProfileApps, uiState.searchQuery) {
                    val q = uiState.searchQuery.trim()
                    if (q.isEmpty()) uiState.crossProfileApps
                    else uiState.crossProfileApps.filter {
                        it.appName.contains(q, ignoreCase = true) ||
                            it.packageName.contains(q, ignoreCase = true)
                    }
                }
                SecureFolderCrossProfileList(
                    apps = filteredCrossApps,
                    isSecureFolderInstalled = uiState.profileStatus.isSecureFolderInstalled,
                    otherProfilesCount = uiState.profileStatus.otherProfilesCount,
                    onOpenSecureFolder = onOpenSecureFolder,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (uiState.isLoading && uiState.apps.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = semantic.allowGreen)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Loading all apps, UIDs & kernel entries...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (uiState.apps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.WifiFind,
                            contentDescription = "No apps matched",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(44.dp),
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.empty_apps_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.empty_apps_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                PullToRefreshBox(
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        if (uiState.profileStatus.isRunningInsideIsolatedProfile) {
                            item(key = "isolated_active_banner") {
                                Surface(
                                    color = semantic.kernelBlue.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, semantic.kernelBlue.copy(alpha = 0.4f)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = "Isolated profile active (${uiState.profileStatus.activeProfileLabel}) — rules and VPN tunnel here are completely separate from your main profile.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }
                        }
                        items(uiState.apps, key = { it.info.uid }) { item ->
                            InvizibleExactRow(
                                item = item,
                                appsRepository = appsRepository,
                                onToggleLan = { onToggleLan(item) },
                                onToggleWifi = { onToggleWifi(item) },
                                onToggleData = { onToggleData(item) },
                                onToggleBypass = { onToggleBypassVpn(item) },
                                onOpenDetails = { selectedDetailUid = item.info.uid },
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                                thickness = 0.5.dp,
                            )
                        }
                    }
                }
            }
        }
    }

    if (selectedDetailItem != null) {
        AppDetailBottomSheet(
            item = selectedDetailItem,
            appsRepository = appsRepository,
            onSelectMode = { mode -> onSetAppMode(selectedDetailItem, mode) },
            onLaunchApp = onLaunchApp,
            onDismiss = { selectedDetailUid = null },
        )
    }
}

@Composable
private fun ColumnHeaderLabel(label: String) {
    Text(
        text = label,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        modifier = Modifier.width(48.dp),
    )
}

@Composable
private fun CompactShieldBar(
    uiState: AppsUiState,
    onToggleShield: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalNetSwitchColors.current
    val isRunning = uiState.vpnState.isRunning
    val net = uiState.deviceNetworkState

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (isRunning) {
            semantic.allowGreen.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (isRunning) {
                semantic.allowGreen.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = "Firewall shield",
                tint = if (isRunning) semantic.allowGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                val hzLabel = "${uiState.vpnState.activeDisplayHz.toInt()} Hz"
                Text(
                    text = if (isRunning) "Shield Active • IPv4+IPv6 • $hzLabel" else "Shield Paused • $hzLabel",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(active = net.wifiConnected, color = semantic.wifiAccent)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (net.wifiConnected) "Wi-Fi" else "No Wi-Fi",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusDot(active = net.mobileConnected, color = semantic.allowGreen)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (net.mobileConnected) net.mobileLabel else "No Data",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = onToggleShield,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRunning) semantic.allowGreen else MaterialTheme.colorScheme.primary,
                    contentColor = Color.White,
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("vpn_toggle_button"),
            ) {
                Icon(
                    imageVector = if (isRunning) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isRunning) "Pause shield" else "Activate shield",
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (isRunning) "Pause" else "Activate",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun StatusDot(active: Boolean, color: Color) {
    Box(
        modifier = Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(if (active) color else MaterialTheme.colorScheme.outline),
    )
}

@Composable
private fun InvizibleExactRow(
    item: AppNetworkItem,
    appsRepository: InstalledAppsRepository,
    onToggleLan: () -> Unit,
    onToggleWifi: () -> Unit,
    onToggleData: () -> Unit,
    onToggleBypass: () -> Unit,
    onOpenDetails: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    var expanded by rememberSaveable(item.info.uid) { mutableStateOf(false) }
    val hasDrawerContent = item.info.memberPackages.isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .clickable {
                if (hasDrawerContent) expanded = !expanded else onOpenDetails()
            }
            .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
            .testTag("app_card_uid_${item.info.uid}"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // App or Special Kernel Icon
            if (item.info.isSpecialKernelEntry) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Icon(
                        imageVector = Icons.Default.Memory,
                        contentDescription = item.info.appName,
                        tint = semantic.systemAmber,
                        modifier = Modifier.size(22.dp),
                    )
                }
            } else {
                AppIconThumbnail(
                    packageName = item.info.packageName,
                    appName = item.info.appName,
                    appsRepository = appsRepository,
                    modifier = Modifier.size(38.dp),
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            // App Name + UID Subtitle
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.info.appName,
                    color = when {
                        item.isKgAgentHardBlocked -> semantic.blockRed
                        item.info.isSpecialKernelEntry -> semantic.kernelBlue
                        item.info.isSystemApp -> semantic.systemAmber
                        else -> MaterialTheme.colorScheme.onBackground
                    },
                    fontSize = 13.5.sp,
                    fontWeight = if (item.isKgAgentHardBlocked) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "UID ${item.info.uid}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                    if (item.isKgAgentHardBlocked) {
                        Text(
                            text = " • HARD BLOCKED",
                            color = semantic.blockRed,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    } else if (item.info.memberPackages.size > 1) {
                        Text(
                            text = " • ${item.info.memberPackages.size} apps",
                            color = semantic.kernelBlue,
                            fontSize = 11.sp,
                        )
                    }
                }
                if (item.matchedMemberHint != null) {
                    Text(
                        text = "Matched: ${item.matchedMemberHint}",
                        color = semantic.kernelBlue,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 4 Square-Box Toggle Buttons (Exact InviZible Pro Style with 48.dp touch targets)
            InvizibleStateBox(
                icon = Icons.Default.Lan,
                contentDescription = "Toggle LAN for ${item.info.appName}",
                isActive = item.allowLan,
                activeColor = semantic.allowGreen,
                inactiveColor = semantic.blockRed,
                testTag = "toggle_lan_${item.info.uid}",
                onClick = onToggleLan,
            )
            InvizibleStateBox(
                icon = Icons.Default.Wifi,
                contentDescription = "Toggle Wi-Fi for ${item.info.appName}",
                isActive = item.allowWifi,
                activeColor = semantic.allowGreen,
                inactiveColor = semantic.blockRed,
                testTag = "toggle_wifi_${item.info.uid}",
                onClick = onToggleWifi,
            )
            InvizibleStateBox(
                icon = Icons.Default.ImportExport,
                contentDescription = "Toggle Mobile Data for ${item.info.appName}",
                isActive = item.allowData,
                activeColor = semantic.allowGreen,
                inactiveColor = semantic.blockRed,
                testTag = "toggle_data_${item.info.uid}",
                onClick = onToggleData,
            )
            InvizibleStateBox(
                icon = Icons.Default.VpnKey,
                contentDescription = "Toggle VPN bypass for ${item.info.appName}",
                isActive = item.bypassVpn,
                activeColor = semantic.bypassOrange,
                inactiveColor = semantic.bypassInactive,
                testTag = "toggle_bypass_${item.info.uid}",
                onClick = onToggleBypass,
            )
        }

        // Expandable Package Drawer (Identical to InviZible Pro UID expansion)
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 48.dp, end = 6.dp, top = 4.dp, bottom = 6.dp)
                    .background(
                        MaterialTheme.colorScheme.surface,
                        RoundedCornerShape(6.dp),
                    )
                    .border(
                        0.5.dp,
                        MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(6.dp),
                    )
                    .padding(8.dp),
            ) {
                item.info.memberPackages.forEach { member ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "• ${member.packageName}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!member.isEnabled) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Disabled",
                                color = semantic.bypassOrange,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
                if (item.info.isSpecialKernelEntry) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Built-in system UID entry (enforced on device where Android VPN API allows package binding).",
                        color = semantic.kernelBlue.copy(alpha = 0.85f),
                        fontSize = 10.sp,
                    )
                }
                TextButton(
                    onClick = onOpenDetails,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Text(
                        text = "Inspect data usage & details",
                        fontSize = 11.sp,
                        color = semantic.kernelBlue,
                    )
                }
            }
        }
    }
}

@Composable
private fun InvizibleStateBox(
    icon: ImageVector,
    contentDescription: String,
    isActive: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    val boxColor = if (isActive) activeColor else inactiveColor
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(boxColor.copy(alpha = 0.16f))
                .border(1.dp, boxColor.copy(alpha = 0.72f), RoundedCornerShape(5.dp)),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = boxColor,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun SecureFolderCrossProfileList(
    apps: List<CrossProfileAppEntry>,
    isSecureFolderInstalled: Boolean,
    otherProfilesCount: Int,
    onOpenSecureFolder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalNetSwitchColors.current

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "secure_folder_info") {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.kernelBlue.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("secure_folder_info_card"),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.FolderSpecial,
                            contentDescription = "Secure Folder profile",
                            tint = semantic.kernelBlue,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Secure Folder / Work Profile",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Android strictly isolates each profile's VPN tunnel. To give Secure Folder apps their own firewall rules and VPN, open Secure Folder, tap + (Add apps), and add NetSwitch inside it. That second instance runs as its own independent profile.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Profiles visible to OS: $otherProfilesCount • Visible cross-profile apps: ${apps.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (isSecureFolderInstalled) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = onOpenSecureFolder,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = semantic.kernelBlue,
                                contentColor = Color.White,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("open_secure_folder_button"),
                        ) {
                            Text(
                                text = "Open Secure Folder",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }

        if (apps.isEmpty()) {
            item(key = "no_cross_profile_apps") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Profile apps hidden by Android",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(32.dp),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "No cross-profile apps exposed",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "For privacy, Samsung Secure Folder hides its apps from the main profile when locked or isolated. Add NetSwitch inside Secure Folder to see and firewall all Secure Folder apps directly.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        } else {
            items(apps, key = { it.profileKey }) { entry ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (entry.iconBitmap != null) {
                            Image(
                                bitmap = entry.iconBitmap,
                                contentDescription = entry.appName,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                        } else {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(semantic.kernelBlue.copy(alpha = 0.14f)),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderSpecial,
                                    contentDescription = entry.appName,
                                    tint = semantic.kernelBlue,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.appName,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = entry.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = semantic.kernelBlue.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = "In profile",
                                style = MaterialTheme.typography.labelSmall,
                                color = semantic.kernelBlue,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

