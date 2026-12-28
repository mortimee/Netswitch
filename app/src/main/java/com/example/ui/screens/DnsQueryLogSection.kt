package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.privacy.DnsQueryLogEntry
import com.example.privacy.DnsQueryOutcome
import com.example.privacy.DomainBlocklistMatcher
import com.example.ui.theme.LocalNetSwitchColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class DnsLogFilter(val label: String) {
    ALL("All"),
    BLOCKED("Blocked"),
    ALLOWED("Allowed"),
}

@Composable
fun DnsQueryLogCard(
    entries: List<DnsQueryLogEntry>,
    blockedDomains: Set<String>,
    onAddBlockedDomain: (String) -> String?,
    onRemoveBlockedDomain: (String) -> Unit,
    onClearLog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalNetSwitchColors.current
    var selectedFilter by remember { mutableStateOf(DnsLogFilter.ALL) }
    val blockMatcher = remember(blockedDomains) { DomainBlocklistMatcher(blockedDomains) }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val filteredEntries = remember(entries, selectedFilter) {
        when (selectedFilter) {
            DnsLogFilter.ALL -> entries
            DnsLogFilter.BLOCKED -> entries.filter { it.outcome == DnsQueryOutcome.BLOCKED }
            DnsLogFilter.ALLOWED -> entries.filter {
                it.outcome == DnsQueryOutcome.ALLOWED || it.outcome == DnsQueryOutcome.CACHED
            }
        }.take(40)
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .testTag("dns_live_log_card"),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Live DNS Query Log (${entries.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Tap the block icon on any domain to stop future lookups immediately.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (entries.isNotEmpty()) {
                    TextButton(
                        onClick = onClearLog,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("dns_log_clear_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Clear DNS log",
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DnsLogFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter.label) },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("dns_log_filter_${filter.name.lowercase()}"),
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (filteredEntries.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = "No DNS queries yet",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(26.dp),
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (entries.isEmpty()) {
                                "No DNS queries captured yet"
                            } else {
                                "No ${selectedFilter.label.lowercase()} queries in log"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Start the VPN shield with Encrypted DNS enabled to inspect domains live.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    filteredEntries.forEach { entry ->
                        val isExactBlocked = entry.domain in blockedDomains
                        val isCoveredByRule = blockMatcher.isBlocked(entry.domain)
                        val outcomeColor = when (entry.outcome) {
                            DnsQueryOutcome.BLOCKED -> semantic.blockRed
                            DnsQueryOutcome.ERROR -> semantic.bypassOrange
                            DnsQueryOutcome.CACHED -> MaterialTheme.colorScheme.primary
                            DnsQueryOutcome.ALLOWED -> semantic.allowGreen
                        }
                        val outcomeLabel = when (entry.outcome) {
                            DnsQueryOutcome.BLOCKED -> "BLOCKED"
                            DnsQueryOutcome.ERROR -> "ERROR"
                            DnsQueryOutcome.CACHED -> "CACHED"
                            DnsQueryOutcome.ALLOWED -> "ALLOWED"
                        }
                        val timestampText = remember(entry.timestampMs) {
                            timeFormat.format(Date(entry.timestampMs))
                        }
                        val latencyText = if (entry.latencyMs > 0L) " · ${entry.latencyMs} ms" else ""

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("dns_log_entry_${entry.id}"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(outcomeColor),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.domain,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "$outcomeLabel · ${entry.appName}$latencyText · $timestampText",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = outcomeColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isExactBlocked) {
                                    IconButton(
                                        onClick = { onRemoveBlockedDomain(entry.domain) },
                                        modifier = Modifier.testTag("dns_log_unblock_${entry.domain}"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Unblock ${entry.domain}",
                                            tint = semantic.allowGreen,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                } else if (!isCoveredByRule) {
                                    IconButton(
                                        onClick = { onAddBlockedDomain(entry.domain) },
                                        modifier = Modifier.testTag("dns_log_block_${entry.domain}"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Block,
                                            contentDescription = "Block ${entry.domain}",
                                            tint = semantic.blockRed,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "Rule",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = semantic.blockRed,
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
