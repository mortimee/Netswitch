package com.example.data

import com.example.security.KgAgentBlocker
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
    SECURE_FOLDER_STRICT(
        id = "secure_folder_strict",
        title = "Secure Folder Isolation",
        subtitle = "Blocks non-essential apps in this profile and limits messaging & browsers to Wi-Fi Only.",
    ),
    RESET_AUTO(
        id = "reset_auto",
        title = "Reset All to Auto",
        subtitle = "Restores every installed app and UID group back to default system network switching.",
    ),
}

data class FirewallRuleFlags(
    val allowLan: Boolean = true,
    val allowWifi: Boolean = true,
    val allowData: Boolean = true,
    val bypassVpn: Boolean = false,
) {
    val effectiveMode: NetworkMode
        get() = AppRuleEntity.computeMode(
            allowWifi = allowWifi,
            allowData = allowData,
            bypassVpn = bypassVpn,
        )

    fun isDefaultAllowAll(): Boolean = allowLan && allowWifi && allowData && !bypassVpn
}

class RulesRepository(
    private val appRuleDao: AppRuleDao,
    private val trafficEventDao: TrafficEventDao,
) {
    val ruleEntitiesByPackage: Flow<Map<String, AppRuleEntity>> =
        appRuleDao.observeAllRules().map { list ->
            list.associateBy { it.packageName }
        }

    val rulesByPackage: Flow<Map<String, NetworkMode>> =
        appRuleDao.observeAllRules().map { list ->
            list.associate { it.packageName to it.networkMode }
        }

    val recentTrafficEvents: Flow<List<TrafficEventEntity>> =
        trafficEventDao.observeRecentEvents()

    suspend fun setGroupFlags(
        app: InstalledAppInfo,
        flags: FirewallRuleFlags,
    ) {
        val packages = app.allPackageNames
        if (flags.isDefaultAllowAll()) {
            if (packages.size == 1) {
                appRuleDao.deleteRule(packages.first())
            } else {
                packages.chunked(500).forEach { chunk ->
                    appRuleDao.deleteRules(chunk)
                }
            }
            return
        }

        val now = System.currentTimeMillis()
        val computedMode = flags.effectiveMode
        val entities = if (app.memberPackages.isNotEmpty()) {
            app.memberPackages.map { member ->
                AppRuleEntity(
                    packageName = member.packageName,
                    appName = member.appName,
                    mode = computedMode.storageKey,
                    updatedAt = now,
                    uid = app.uid,
                    allowLan = flags.allowLan,
                    allowWifi = flags.allowWifi,
                    allowData = flags.allowData,
                    bypassVpn = flags.bypassVpn,
                )
            }
        } else {
            listOf(
                AppRuleEntity(
                    packageName = app.packageName,
                    appName = app.appName,
                    mode = computedMode.storageKey,
                    updatedAt = now,
                    uid = app.uid,
                    allowLan = flags.allowLan,
                    allowWifi = flags.allowWifi,
                    allowData = flags.allowData,
                    bypassVpn = flags.bypassVpn,
                ),
            )
        }
        appRuleDao.upsertRules(entities)
    }

    suspend fun setGroupMode(
        app: InstalledAppInfo,
        mode: NetworkMode,
    ) {
        val (wifi, data, bypass) = AppRuleEntity.flagsForMode(mode)
        setGroupFlags(
            app = app,
            flags = FirewallRuleFlags(
                allowLan = mode != NetworkMode.BLOCKED,
                allowWifi = wifi,
                allowData = data,
                bypassVpn = bypass,
            ),
        )
    }

    suspend fun ensureKgAgentHardBlockRules(
        apps: List<InstalledAppInfo>,
        customPackages: Set<String> = emptySet(),
    ): Int {
        val now = System.currentTimeMillis()
        val normalizedCustom = KgAgentBlocker.normalizeCustomPackages(customPackages)
        val rulesByPkg = LinkedHashMap<String, AppRuleEntity>()
        for (rule in KgAgentBlocker.canonicalHardBlockRules(now)) {
            rulesByPkg[rule.packageName] = rule
        }
        for (rawPkg in customPackages) {
            val pkg = rawPkg.trim()
            if (pkg.isNotEmpty() && pkg !in rulesByPkg) {
                rulesByPkg[pkg] = KgAgentBlocker.createHardBlockRule(
                    packageName = pkg,
                    appName = if (KgAgentBlocker.isKgAgentPackage(pkg)) {
                        KgAgentBlocker.displayNameFor(pkg)
                    } else {
                        pkg
                    },
                    uid = -1,
                    nowMs = now,
                )
            }
        }
        for (app in apps) {
            if (app.memberPackages.isNotEmpty()) {
                for (member in app.memberPackages) {
                    if (KgAgentBlocker.isHardBlocked(member.packageName, member.appName, normalizedCustom)) {
                        rulesByPkg[member.packageName] = KgAgentBlocker.createHardBlockRule(
                            packageName = member.packageName,
                            appName = member.appName,
                            uid = app.uid,
                            nowMs = now,
                        )
                    }
                }
            } else if (KgAgentBlocker.isHardBlocked(app.packageName, app.appName, normalizedCustom)) {
                rulesByPkg[app.packageName] = KgAgentBlocker.createHardBlockRule(
                    packageName = app.packageName,
                    appName = app.appName,
                    uid = app.uid,
                    nowMs = now,
                )
            }
        }
        val rules = rulesByPkg.values.toList()
        if (rules.isNotEmpty()) {
            appRuleDao.upsertRules(rules)
        }
        return rules.size
    }

    suspend fun removeRuleForPackage(packageName: String) {
        appRuleDao.deleteRule(packageName)
    }

    suspend fun getAllRules(): List<AppRuleEntity> = appRuleDao.getAllRulesOnce()

    suspend fun upsertRule(rule: AppRuleEntity) {
        appRuleDao.upsertRule(rule)
    }

    suspend fun replaceAllRules(rules: List<AppRuleEntity>) {
        appRuleDao.replaceAllRules(rules)
    }

    suspend fun applyPreset(
        preset: RoutingPreset,
        apps: List<InstalledAppInfo>,
        preserveKgAgentBlock: Boolean = true,
        customHardBlockedPackages: Set<String> = emptySet(),
    ): Int {
        if (preset == RoutingPreset.RESET_AUTO) {
            appRuleDao.clearAllRules()
            if (preserveKgAgentBlock) {
                ensureKgAgentHardBlockRules(apps, customHardBlockedPackages)
            }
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
                RoutingPreset.SECURE_FOLDER_STRICT -> when (app.category) {
                    AppCategory.MESSAGING, AppCategory.BROWSER -> NetworkMode.WIFI_ONLY
                    AppCategory.STREAMING, AppCategory.SOCIAL, AppCategory.UTILITY,
                    AppCategory.SAMSUNG, AppCategory.FINANCE -> NetworkMode.BLOCKED
                    AppCategory.SYSTEM, AppCategory.KERNEL -> null
                }
                RoutingPreset.RESET_AUTO -> null
            }

            if (targetMode != null) {
                matchedGroupCount++
                val (wifi, data, bypass) = AppRuleEntity.flagsForMode(targetMode)
                val lan = targetMode != NetworkMode.BLOCKED
                if (app.memberPackages.isNotEmpty()) {
                    for (member in app.memberPackages) {
                        updatedRules.add(
                            AppRuleEntity(
                                packageName = member.packageName,
                                appName = member.appName,
                                mode = targetMode.storageKey,
                                updatedAt = now,
                                uid = app.uid,
                                allowLan = lan,
                                allowWifi = wifi,
                                allowData = data,
                                bypassVpn = bypass,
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
                            uid = app.uid,
                            allowLan = lan,
                            allowWifi = wifi,
                            allowData = data,
                            bypassVpn = bypass,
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
        if (event.action == "BLOCKED_KG_AGENT" || event.action == "BLOCKED_LAN") return
        if (event.action.startsWith("BLOCKED_") && KgAgentBlocker.isKgAgent(event.packageName, event.appName)) return
        trafficEventDao.insertEvent(event)
        trafficEventDao.trimOldEvents()
    }

    suspend fun purgeSuppressedBlockedEvents() {
        trafficEventDao.purgeSuppressedBlockedEvents()
    }

    suspend fun clearTrafficEvents() {
        trafficEventDao.clearEvents()
    }
}
