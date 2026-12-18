package com.example.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class RoutingPreset(
    val id: String,
    val title: String,
    val subtitle: String,
) {
    DATA_SAVER(
        id = "data_saver",
        title = "Data Saver Shield",
        subtitle = "Restricts streaming, social, and app stores to Wi-Fi Only while keeping messaging & maps on Auto.",
    ),
    PUBLIC_WIFI_GUARD(
        id = "public_wifi_guard",
        title = "Public Wi-Fi Guard",
        subtitle = "Routes banking, finance, and messaging apps exclusively over Mobile Data to avoid untrusted Wi-Fi.",
    ),
    FOCUS_OFFLINE(
        id = "focus_offline",
        title = "Focus Offline",
        subtitle = "Blocks social & streaming apps from all networks while keeping essential work and messaging connected.",
    ),
    RESET_AUTO(
        id = "reset_auto",
        title = "Reset All to Auto",
        subtitle = "Restores every installed app and UID group back to default system network switching.",
    ),
}

class RulesRepository(
    private val appRuleDao: AppRuleDao,
    private val trafficEventDao: TrafficEventDao,
) {
    val rulesByPackage: Flow<Map<String, NetworkMode>> =
        appRuleDao.observeAllRules().map { list ->
            list.associate { it.packageName to it.networkMode }
        }

    val recentTrafficEvents: Flow<List<TrafficEventEntity>> =
        trafficEventDao.observeRecentEvents()

    suspend fun setGroupMode(
        app: InstalledAppInfo,
        mode: NetworkMode,
    ) {
        val packages = app.allPackageNames
        if (mode == NetworkMode.AUTO) {
            if (packages.size == 1) {
                appRuleDao.deleteRule(packages.first())
            } else {
                packages.chunked(500).forEach { chunk ->
                    appRuleDao.deleteRules(chunk)
                }
            }
        } else {
            val now = System.currentTimeMillis()
            val entities = if (app.memberPackages.isNotEmpty()) {
                app.memberPackages.map { member ->
                    AppRuleEntity(
                        packageName = member.packageName,
                        appName = member.appName,
                        mode = mode.storageKey,
                        updatedAt = now,
                    )
                }
            } else {
                listOf(
                    AppRuleEntity(
                        packageName = app.packageName,
                        appName = app.appName,
                        mode = mode.storageKey,
                        updatedAt = now,
                    ),
                )
            }
            appRuleDao.upsertRules(entities)
        }
    }

    suspend fun applyPreset(
        preset: RoutingPreset,
        apps: List<InstalledAppInfo>,
    ): Int {
        if (preset == RoutingPreset.RESET_AUTO) {
            appRuleDao.clearAllRules()
            return apps.size
        }

        val now = System.currentTimeMillis()
        val updatedRules = mutableListOf<AppRuleEntity>()
        var matchedGroupCount = 0

        for (app in apps) {
            val targetMode = when (preset) {
                RoutingPreset.DATA_SAVER -> when (app.category) {
                    AppCategory.STREAMING, AppCategory.SOCIAL -> NetworkMode.WIFI_ONLY
                    else -> null
                }
                RoutingPreset.PUBLIC_WIFI_GUARD -> when (app.category) {
                    AppCategory.FINANCE, AppCategory.MESSAGING -> NetworkMode.MOBILE_ONLY
                    else -> null
                }
                RoutingPreset.FOCUS_OFFLINE -> when (app.category) {
                    AppCategory.STREAMING, AppCategory.SOCIAL -> NetworkMode.BLOCKED
                    else -> null
                }
                RoutingPreset.RESET_AUTO -> null
            }

            if (targetMode != null) {
                matchedGroupCount++
                if (app.memberPackages.isNotEmpty()) {
                    for (member in app.memberPackages) {
                        updatedRules.add(
                            AppRuleEntity(
                                packageName = member.packageName,
                                appName = member.appName,
                                mode = targetMode.storageKey,
                                updatedAt = now,
                            ),
                        )
                    }
                } else {
                    updatedRules.add(
                        AppRuleEntity(
                            packageName = app.packageName,
                            appName = app.appName,
                            mode = targetMode.storageKey,
                            updatedAt = now,
                        ),
                    )
                }
            }
        }

        if (updatedRules.isNotEmpty()) {
            appRuleDao.upsertRules(updatedRules)
        }
        return matchedGroupCount
    }

    suspend fun recordTrafficEvent(event: TrafficEventEntity) {
        trafficEventDao.insertEvent(event)
        trafficEventDao.trimOldEvents()
    }

    suspend fun clearTrafficEvents() {
        trafficEventDao.clearEvents()
    }
}
