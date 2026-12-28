package com.example

import com.example.data.AppRuleEntity
import com.example.data.NetworkMode
import com.example.data.RulesBackupManager
import com.example.data.RulesBackupPayload
import com.example.data.RulesBackupSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesBackupManagerTest {

    @Test
    fun encodeAndDecode_roundTripsAllSettingsCustomPackagesAndEscapedRuleFields() {
        val original = RulesBackupPayload(
            exportedAtMs = 1_766_474_000_000L,
            settings = RulesBackupSettings(
                isWhitelistMode = true,
                blockUnlistedSystemOnMobile = false,
                kgAgentHardBlockEnabled = true,
                autoRestartOnBootEnabled = true,
                kgAgentDailyLimitBytes = 512L * 1024L,
                screenOffLockdownEnabled = true,
                autoBlockNewAppsEnabled = false,
            ),
            customHardBlockedPackages = listOf(
                "com.example.tracker",
                "com.example.TRACKER",
                "com.samsung.telemetry",
            ),
            blockedIpEntries = listOf("104.16.0.0/12", "198.51.100.42", "198.51.100.42"),
            rules = listOf(
                AppRuleEntity(
                    packageName = "com.example.quoted",
                    appName = "App \"Pro\" \\ Beta\nLine2",
                    mode = NetworkMode.WIFI_ONLY.storageKey,
                    isPinned = true,
                    updatedAt = 1_766_470_000_000L,
                    uid = 10234,
                    allowLan = false,
                    allowWifi = true,
                    allowData = false,
                    bypassVpn = false,
                ),
                AppRuleEntity(
                    packageName = "com.example.bypass",
                    appName = "Trusted Banking",
                    mode = NetworkMode.AUTO.storageKey,
                    isPinned = false,
                    updatedAt = 1_766_471_000_000L,
                    uid = 10250,
                    allowLan = true,
                    allowWifi = true,
                    allowData = true,
                    bypassVpn = true,
                ),
            ),
        )

        val encoded = RulesBackupManager.encode(original)
        val decoded = RulesBackupManager.decode(encoded).getOrThrow()

        assertEquals(RulesBackupManager.CURRENT_VERSION, decoded.version)
        assertEquals(original.exportedAtMs, decoded.exportedAtMs)
        assertEquals(original.settings, decoded.settings)
        assertEquals(listOf("com.example.tracker", "com.samsung.telemetry"), decoded.customHardBlockedPackages)
        assertEquals(listOf("104.16.0.0/12", "198.51.100.42"), decoded.blockedIpEntries)
        assertEquals(2, decoded.rules.size)

        val byPkg = decoded.rules.associateBy { it.packageName }
        val quoted = byPkg.getValue("com.example.quoted")
        assertEquals("App \"Pro\" \\ Beta\nLine2", quoted.appName)
        assertEquals(NetworkMode.WIFI_ONLY.storageKey, quoted.mode)
        assertEquals(true, quoted.isPinned)
        assertEquals(10234, quoted.uid)
        assertEquals(false, quoted.allowLan)
        assertEquals(true, quoted.allowWifi)
        assertEquals(false, quoted.allowData)
        assertEquals(false, quoted.bypassVpn)

        val bypass = byPkg.getValue("com.example.bypass")
        assertEquals(true, bypass.bypassVpn)
        assertEquals(NetworkMode.AUTO.storageKey, bypass.mode)
    }

    @Test
    fun decode_rejectsWrongFormatUnsupportedVersionAndMalformedJson() {
        assertTrue(RulesBackupManager.decode("{not json").isFailure)
        assertTrue(
            RulesBackupManager.decode("""{"format":"other_app","version":1,"rules":[]}""").isFailure,
        )
        assertTrue(
            RulesBackupManager.decode("""{"format":"netswitch_rules_backup","version":99,"rules":[]}""").isFailure,
        )
        assertTrue(
            RulesBackupManager.decode("""{"format":"netswitch_rules_backup","version":1,"rules":["bad"]}""").isFailure,
        )
    }

    @Test
    fun decode_handlesEmptyRulesAndMissingOptionalFields() {
        val minimal = """{"format":"netswitch_rules_backup","version":1}"""
        val decoded = RulesBackupManager.decode(minimal).getOrThrow()
        assertEquals(false, decoded.settings.isWhitelistMode)
        assertEquals(true, decoded.settings.blockUnlistedSystemOnMobile)
        assertEquals(true, decoded.settings.kgAgentHardBlockEnabled)
        assertEquals(true, decoded.settings.autoRestartOnBootEnabled)
        assertTrue(decoded.customHardBlockedPackages.isEmpty())
        assertTrue(decoded.rules.isEmpty())
    }

    @Test
    fun decode_sanitizesUnknownModeAndDeduplicatesRules() {
        val json = """
            {
              "format": "netswitch_rules_backup",
              "version": 1,
              "rules": [
                {"packageName": "com.example.dup", "mode": "unknown_mode", "allowWifi": false, "allowData": false},
                {"packageName": "com.example.dup", "mode": "wifi_only", "allowWifi": true, "allowData": false},
                {"packageName": "   "}
              ]
            }
        """.trimIndent()

        val decoded = RulesBackupManager.decode(json).getOrThrow()
        assertEquals(1, decoded.rules.size)
        assertEquals("com.example.dup", decoded.rules.first().packageName)
        assertEquals(NetworkMode.BLOCKED.storageKey, decoded.rules.first().mode)
        assertEquals(false, decoded.rules.first().allowWifi)
        assertEquals(false, decoded.rules.first().allowData)
    }

    @Test
    fun decode_rejectsDeepNestingAndSanitizesUntrustedPrivacyAndPackageFields() {
        val deeplyNested = "[".repeat(40) + "]".repeat(40)
        assertTrue(
            RulesBackupManager.decode("""{"format":"netswitch_rules_backup","version":1,"rules":$deeplyNested}""").isFailure,
        )

        val json = """
            {
              "format": "netswitch_rules_backup",
              "version": 1,
              "rules": [
                {"packageName": "bad/pkg\\name", "mode": "blocked"},
                {"packageName": "com.example.good", "mode": "wifi_only"}
              ],
              "privacy": {
                "dnsEnabled": true,
                "customDohUrl": "http://insecure.example.com/dns-query",
                "torHost": "bad host name",
                "torPort": 99999,
                "i2pHost": "   ",
                "i2pPort": 0
              }
            }
        """.trimIndent()
        val decoded = RulesBackupManager.decode(json).getOrThrow()
        assertEquals(1, decoded.rules.size)
        assertEquals("com.example.good", decoded.rules.first().packageName)
        val p = decoded.privacy!!
        assertEquals("", p.customDohUrl)
        assertEquals("127.0.0.1", p.torHost)
        assertEquals(65535, p.torPort)
        assertEquals("127.0.0.1", p.i2pHost)
        assertEquals(1, p.i2pPort)
    }
}
