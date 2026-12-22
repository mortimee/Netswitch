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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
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
fun AddHardBlockAppDialog(
    apps: List<AppNetworkItem>,
    customHardBlockedPackages: Set<String>,
    appsRepository: InstalledAppsRepository,
    onAddPackages: (packageNames: Collection<String>, displayLabel: String?) -> Unit,
    onRemovePackage: (packageName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val semantic = LocalNetSwitchColors.current
    var searchQuery by remember { mutableStateOf("") }
    var manualPackage by remember { mutableStateOf("") }
    val normalizedCustom = remember(customHardBlockedPackages) {
        KgAgentBlocker.normalizeCustomPackages(customHardBlockedPackages)
    }

    val filteredApps = remember(apps, searchQuery) {
        val q = searchQuery.trim()
        apps.filter { item ->
            !item.info.isSpecialKernelEntry && (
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
                .testTag("add_hard_block_dialog"),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Add Apps to Hard Block",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Blocked on Wi-Fi, Data, LAN & VPN bypass — even after Reset.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_hard_block_dialog_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close dialog",
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Manual package name input (supports e.g. com.samsung.android.knox.sandbox)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = manualPackage,
                        onValueChange = { manualPackage = it },
                        placeholder = {
                            Text(
                                text = "Package name (e.g. com.example.app)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("manual_hard_block_package_input"),
                    )
                    Button(
                        onClick = {
                            val trimmed = manualPackage.trim()
                            if (trimmed.isNotEmpty()) {
                                onAddPackages(listOf(trimmed), trimmed)
                                manualPackage = ""
                            }
                        },
                        enabled = manualPackage.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = semantic.blockRed,
                            contentColor = Color.White,
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("manual_hard_block_add_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add package",
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add")
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = "Search installed apps, packages, or UID...",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search installed apps",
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
                        .testTag("hard_block_picker_search_input"),
                )

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(filteredApps, key = { it.info.uid }) { item ->
                        val isBuiltInKg = KgAgentBlocker.isKgAgent(item.info.packageName, item.info.appName) ||
                            item.info.memberPackages.any { KgAgentBlocker.isKgAgent(it.packageName, it.appName) }
                        val allPkgNames = item.info.allPackageNames
                        val isInCustom = allPkgNames.any { it.trim().lowercase() in normalizedCustom }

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
                                    color = if (isBuiltInKg || isInCustom) {
                                        semantic.blockRed
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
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
                                isBuiltInKg -> {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = semantic.blockRed.copy(alpha = 0.14f),
                                    ) {
                                        Text(
                                            text = "Built-in",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = semantic.blockRed,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                                isInCustom -> {
                                    TextButton(
                                        onClick = {
                                            allPkgNames.forEach { pkg -> onRemovePackage(pkg) }
                                        },
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("hard_block_picker_remove_${item.info.uid}"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Added to hard block",
                                            tint = semantic.blockRed,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Remove",
                                            color = semantic.blockRed,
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
                                            .testTag("hard_block_picker_add_${item.info.uid}"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = "Add to hard block",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Text(
                                            text = "Add",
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

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("done_hard_block_dialog_button"),
                    ) {
                        Text("Done")
                    }
                }
            }
        }
    }
}
