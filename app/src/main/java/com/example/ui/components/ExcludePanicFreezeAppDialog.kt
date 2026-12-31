package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.InstalledAppsRepository
import com.example.security.KgAgentBlocker
import com.example.ui.AppNetworkItem
import com.example.ui.theme.LocalNetSwitchColors

@Composable
fun ExcludePanicFreezeAppDialog(
    apps: List<AppNetworkItem>,
    excludedPackages: Set<String>,
    customHardBlockedPackages: Set<String>,
    kgAgentHardBlockEnabled: Boolean,
    appsRepository: InstalledAppsRepository,
    onAddPackages: (packageNames: Collection<String>, displayLabel: String?) -> Unit,
    onRemovePackage: (packageName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    var searchQuery by remember { mutableStateOf("") }
    var userAppsOnly by remember { mutableStateOf(true) }
    val excludedLower = remember(excludedPackages) {
        excludedPackages.mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }.toSet()
    }
    val normalizedCustom = remember(customHardBlockedPackages) {
        KgAgentBlocker.normalizeCustomPackages(customHardBlockedPackages)
    }

    val filteredApps = remember(apps, searchQuery, userAppsOnly) {
        val q = searchQuery.trim()
        apps.filter { item ->
            !item.info.isSpecialKernelEntry &&
                (!userAppsOnly || !item.info.isSystemApp) &&
                (
                    q.isEmpty() ||
                        item.info.appName.contains(q, ignoreCase = true) ||
                        item.info.packageName.contains(q, ignoreCase = true) ||
                        item.info.uid.toString().contains(q) ||
                        item.info.memberPackages.any { member ->
                            member.appName.contains(q, ignoreCase = true) ||
                                member.packageName.contains(q, ignoreCase = true)
                        }
                    )
        }.sortedWith(
            compareBy<AppNetworkItem> { it.info.isSystemApp }
                .thenBy { item -> item.info.allPackageNames.none { it.trim().lowercase() in excludedLower } }
                .thenBy { it.info.appName.lowercase() },
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 640.dp)
                .testTag("exclude_panic_freeze_dialog"),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Exclude Apps from Panic Freeze",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (excludedPackages.isEmpty()) {
                                "Selected apps stay online even when Panic Freeze is active."
                            } else {
                                "${excludedPackages.size} excluded • Hard-blocked KG Agent stays frozen."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_panic_exclude_dialog_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close dialog",
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    FilterChip(
                        selected = userAppsOnly,
                        onClick = { userAppsOnly = true },
                        label = { Text("User Apps") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = semantic.allowGreen.copy(alpha = 0.18f),
                            selectedLabelColor = semantic.allowGreen,
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("panic_exclude_filter_user_chip"),
                    )
                    FilterChip(
                        selected = !userAppsOnly,
                        onClick = { userAppsOnly = false },
                        label = { Text("All Apps") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("panic_exclude_filter_all_chip"),
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = if (userAppsOnly) {
                                "Search user apps or packages..."
                            } else {
                                "Search installed apps, packages, or UID..."
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search apps",
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("panic_exclude_search_input"),
                )

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (filteredApps.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "No matching apps",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (searchQuery.isBlank() && userAppsOnly) {
                                "No user apps found. Switch to All Apps to browse."
                            } else {
                                "No apps match \"$searchQuery\"."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(filteredApps, key = { it.info.uid }) { item ->
                            val allPkgNames = item.info.allPackageNames
                            val isHardBlocked = kgAgentHardBlockEnabled && (
                                item.isKgAgentHardBlocked ||
                                    KgAgentBlocker.isHardBlocked(
                                        item.info.packageName,
                                        item.info.appName,
                                        normalizedCustom,
                                    ) ||
                                    item.info.memberPackages.any { member ->
                                        KgAgentBlocker.isHardBlocked(
                                            member.packageName,
                                            member.appName,
                                            normalizedCustom,
                                        )
                                    }
                                )
                            val isExcluded = !isHardBlocked &&
                                allPkgNames.any { it.trim().lowercase() in excludedLower }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIconThumbnail(
                                    packageName = item.info.packageName,
                                    appName = item.info.appName,
                                    appsRepository = appsRepository,
                                    modifier = Modifier.size(34.dp),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.info.appName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = when {
                                            isHardBlocked -> semantic.blockRed
                                            isExcluded -> semantic.allowGreen
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${item.info.packageName} • UID ${item.info.uid}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                when {
                                    isHardBlocked -> {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = semantic.blockRed.copy(alpha = 0.14f),
                                        ) {
                                            Text(
                                                text = "Hard-blocked",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = semantic.blockRed,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                    isExcluded -> {
                                        TextButton(
                                            onClick = {
                                                allPkgNames.forEach { pkg -> onRemovePackage(pkg) }
                                            },
                                            modifier = Modifier
                                                .height(48.dp)
                                                .testTag("panic_exclude_remove_${item.info.uid}"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "Excluded from Panic Freeze",
                                                tint = semantic.allowGreen,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "Remove",
                                                color = semantic.allowGreen,
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        }
                                    }
                                    else -> {
                                        TextButton(
                                            onClick = {
                                                onAddPackages(allPkgNames, item.info.appName)
                                            },
                                            modifier = Modifier
                                                .height(48.dp)
                                                .testTag("panic_exclude_add_${item.info.uid}"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Add,
                                                contentDescription = "Exclude from Panic Freeze",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Text(
                                                text = "Exclude",
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                thickness = 0.5.dp,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("done_panic_exclude_dialog_button"),
                    ) {
                        Text("Done")
                    }
                }
            }
        }
    }
}
