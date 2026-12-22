package com.example.security

import com.example.data.AppRuleEntity
import com.example.data.NetworkMode

/**
 * Policy definitions and helpers for completely isolating Samsung KG Agent / Knox Guard
 * from all network transports (Wi-Fi, Mobile Data, LAN, IPv4, IPv6, and VPN bypass).
 */
object KgAgentBlocker {
    val CANONICAL_PACKAGES: List<String> = listOf(
        "com.samsung.android.kgclient",
        "com.samsung.android.app.knoxguard",
        "com.samsung.kgclient",
    )

    private val PACKAGE_PATTERNS: List<String> = listOf(
        "kgclient",
        "knoxguard",
        "kgagent",
        "kg_agent",
        "kg.agent",
    )

    private val LABEL_PATTERNS: List<String> = listOf(
        "kg agent",
        "kg client",
        "knox guard",
        "knoxguard",
    )

    fun isKgAgentPackage(packageName: String): Boolean {
        val normalized = packageName.trim().lowercase()
        if (normalized.isEmpty()) return false
        if (normalized in CANONICAL_PACKAGES) return true
        return PACKAGE_PATTERNS.any { normalized.contains(it) }
    }

    fun isKgAgent(packageName: String, appLabel: String = ""): Boolean {
        if (isKgAgentPackage(packageName)) return true
        val normalizedLabel = appLabel.trim().lowercase()
        if (normalizedLabel.isEmpty()) return false
        if (normalizedLabel == "kg") return true
        return LABEL_PATTERNS.any { normalizedLabel.contains(it) }
    }

    fun normalizeCustomPackages(packages: Collection<String>): Set<String> =
        packages.mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }.toSet()

    fun isHardBlockedPackage(
        packageName: String,
        customPackages: Set<String> = emptySet(),
    ): Boolean {
        if (isKgAgentPackage(packageName)) return true
        if (customPackages.isEmpty()) return false
        val normalized = packageName.trim().lowercase()
        if (normalized.isEmpty()) return false
        return customPackages.any { it.trim().lowercase() == normalized }
    }

    fun isHardBlocked(
        packageName: String,
        appLabel: String = "",
        customPackages: Set<String> = emptySet(),
    ): Boolean = isKgAgent(packageName, appLabel) || isHardBlockedPackage(packageName, customPackages)

    fun createHardBlockRule(
        packageName: String,
        appName: String,
        uid: Int = -1,
        nowMs: Long = System.currentTimeMillis(),
    ): AppRuleEntity = AppRuleEntity(
        packageName = packageName,
        appName = appName.ifBlank { displayNameFor(packageName) },
        mode = NetworkMode.BLOCKED.storageKey,
        updatedAt = nowMs,
        uid = uid,
        allowLan = false,
        allowWifi = false,
        allowData = false,
        bypassVpn = false,
    )

    fun canonicalHardBlockRules(nowMs: Long = System.currentTimeMillis()): List<AppRuleEntity> =
        CANONICAL_PACKAGES.map { pkg ->
            createHardBlockRule(
                packageName = pkg,
                appName = displayNameFor(pkg),
                uid = -1,
                nowMs = nowMs,
            )
        }

    fun displayNameFor(packageName: String): String = when (packageName.lowercase()) {
        "com.samsung.android.kgclient", "com.samsung.kgclient" -> "KG Agent (Knox Guard)"
        "com.samsung.android.app.knoxguard" -> "Knox Guard"
        else -> "KG Agent"
    }
}
