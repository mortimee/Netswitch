package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.InstalledAppsRepository
import com.example.data.NetworkMode
import com.example.ui.AppNetworkItem
import com.example.ui.theme.LocalNetSwitchColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailBottomSheet(
    item: AppNetworkItem,
    appsRepository: InstalledAppsRepository,
    onSelectMode: (NetworkMode) -> Unit,
    onLaunchApp: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    val launchableMember = item.info.memberPackages.firstOrNull { it.hasLaunchIntent }
        ?: if (item.info.hasLaunchIntent) item.info.memberPackages.firstOrNull() else null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIconThumbnail(
                    packageName = item.info.packageName,
                    appName = item.info.appName,
                    appsRepository = appsRepository,
                    modifier = Modifier.size(56.dp),
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.info.appName,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (item.info.isSharedUidGroup) {
                            "${item.info.memberPackages.size} packages sharing UID ${item.info.uid}"
                        } else {
                            item.info.packageName
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "UID ${item.info.uid} • v${item.info.versionName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = "Downloaded",
                    value = formatBytesCompact(item.info.rxBytes),
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "Uploaded",
                    value = formatBytesCompact(item.info.txBytes),
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "Total",
                    value = formatBytesCompact(item.info.totalBytes),
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = if (item.info.isSharedUidGroup) {
                    "Shared UID Network Policy (Applies to all ${item.info.memberPackages.size} packages)"
                } else {
                    "Network Routing Policy"
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(8.dp))

            NetworkModeSegmentedBar(
                selectedMode = item.mode,
                packageName = "${item.info.uid}_sheet",
                onSelectMode = onSelectMode,
            )

            Spacer(modifier = Modifier.height(12.dp))

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = when (item.mode) {
                        NetworkMode.AUTO ->
                            "Auto mode lets Android/One UI pick the default active network (usually Wi-Fi when connected, otherwise Mobile Data)."
                        NetworkMode.WIFI_ONLY ->
                            "Wi-Fi Only permits connections exclusively over Wi-Fi. If Wi-Fi drops, NetSwitch blocks this UID so it never uses Mobile Data."
                        NetworkMode.MOBILE_ONLY ->
                            "Mobile Data Only binds this UID's sockets directly to your cellular radio — even while Wi-Fi is active. If Mobile Data is off, Wi-Fi fallback is blocked."
                        NetworkMode.BLOCKED ->
                            "Offline mode blocks all Wi-Fi and Mobile Data packets for this UID until you switch it back."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }

            if (item.info.memberPackages.size > 1) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Packages in UID ${item.info.uid}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(6.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(item.info.memberPackages, key = { it.packageName }) { member ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = member.appName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = member.packageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = buildString {
                                        if (!member.isEnabled) append("Disabled")
                                        else if (member.isSamsungApp) append("One UI")
                                        else if (member.isSystemApp) append("System")
                                        else append("User")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (!member.isEnabled) {
                                        semantic.autoAccent
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (launchableMember != null) {
                Button(
                    onClick = { onLaunchApp(launchableMember.packageName) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("launch_app_button"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "Open ${launchableMember.appName}",
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Open ${launchableMember.appName}",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            } else {
                Text(
                    text = "Background system UID (no launcher screen)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
