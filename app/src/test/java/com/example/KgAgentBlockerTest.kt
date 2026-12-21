package com.example

import com.example.data.AppRuleEntity
import com.example.data.DeviceNetworkState
import com.example.data.NetworkMode
import com.example.security.KgAgentBlocker
import com.example.vpn.CaptureDisposition
import com.example.vpn.VpnStatusManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KgAgentBlockerTest {

    @Test
    fun isKgAgent_matchesCanonicalPackagesAndLabels() {
        assertTrue(KgAgentBlocker.isKgAgentPackage("com.samsung.android.kgclient"))
        assertTrue(KgAgentBlocker.isKgAgentPackage("com.samsung.android.app.knoxguard"))
        assertTrue(KgAgentBlocker.isKgAgentPackage("com.samsung.kgclient"))
        assertTrue(KgAgentBlocker.isKgAgent("com.example.custom", "KG Agent"))
        assertTrue(KgAgentBlocker.isKgAgent("com.example.custom", "Knox Guard Service"))
        assertTrue(KgAgentBlocker.isKgAgent("com.vendor.kg_agent", "System Helper"))

        assertFalse(KgAgentBlocker.isKgAgent("com.android.chrome", "Chrome"))
        assertFalse(KgAgentBlocker.isKgAgent("com.samsung.android.messaging", "Messages"))
        assertFalse(KgAgentBlocker.isKgAgent("com.samsung.knox.securefolder", "Secure Folder"))
    }

    @Test
    fun computeCapturedTargets_injectsCanonicalKgAgentEvenWhenRulesEmpty() {
        val targets = VpnStatusManager.computeCapturedTargets(
            rules = emptyList(),
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = true,
        )

        val kgClient = targets.firstOrNull { it.packageName == "com.samsung.android.kgclient" }
        assertTrue(kgClient != null)
        assertEquals(CaptureDisposition.BLOCK_OFFLINE, kgClient!!.disposition)
        assertFalse(kgClient.allowLan)
        assertTrue(kgClient.isHardBlockedKgAgent)
    }

    @Test
    fun computeCapturedTargets_overridesBypassAndAllowForKgAgent() {
        val kgRuleAllowAllBypass = AppRuleEntity(
            packageName = "com.samsung.android.kgclient",
            appName = "KG Agent",
            mode = NetworkMode.AUTO.storageKey,
            updatedAt = 0L,
            uid = 10299,
            allowLan = true,
            allowWifi = true,
            allowData = true,
            bypassVpn = true,
        )

        val targets = VpnStatusManager.computeCapturedTargets(
            rules = listOf(kgRuleAllowAllBypass),
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = true,
        )

        val kgMatches = targets.filter { it.packageName == "com.samsung.android.kgclient" }
        assertEquals(1, kgMatches.size)
        val kg = kgMatches.first()
        assertEquals(CaptureDisposition.BLOCK_OFFLINE, kg.disposition)
        assertEquals(NetworkMode.BLOCKED, kg.mode)
        assertFalse(kg.allowLan)
        assertTrue(kg.isHardBlockedKgAgent)
    }

    @Test
    fun computeCapturedTargets_respectsForceBlockDisabled() {
        val targets = VpnStatusManager.computeCapturedTargets(
            rules = emptyList(),
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
        )
        assertTrue(targets.isEmpty())
    }
}
