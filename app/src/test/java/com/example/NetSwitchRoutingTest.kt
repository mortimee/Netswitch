package com.example

import com.example.data.AppRuleEntity
import com.example.data.DeviceNetworkState
import com.example.data.NetworkMode
import com.example.vpn.CaptureDisposition
import com.example.vpn.IpPacketParser
import com.example.vpn.VpnStatusManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class NetSwitchRoutingTest {

    @Test
    fun wifiOnlyApp_isBypassedWhenWifiConnected_andBlockedWhenOnMobile() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.google.android.youtube",
                appName = "YouTube",
                mode = NetworkMode.WIFI_ONLY.storageKey,
            ),
        )

        val wifiOnState = DeviceNetworkState(wifiConnected = true, mobileConnected = true)
        val capturedOnWifi = VpnStatusManager.computeCapturedTargets(rules, wifiOnState, forceBlockKgAgent = false)
        assertTrue(capturedOnWifi.isEmpty())

        val wifiOffState = DeviceNetworkState(wifiConnected = false, mobileConnected = true)
        val capturedOnMobile = VpnStatusManager.computeCapturedTargets(rules, wifiOffState, forceBlockKgAgent = false)
        assertEquals(1, capturedOnMobile.size)
        assertEquals(CaptureDisposition.BLOCK_WRONG_NETWORK, capturedOnMobile.first().disposition)
    }

    @Test
    fun blockedApp_isAlwaysCaptured() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.zhiliaoapp.musically",
                appName = "TikTok",
                mode = NetworkMode.BLOCKED.storageKey,
            ),
        )

        val wifiOnState = DeviceNetworkState(wifiConnected = true, mobileConnected = false)
        val captured = VpnStatusManager.computeCapturedTargets(rules, wifiOnState, forceBlockKgAgent = false)
        assertEquals(1, captured.size)
        assertEquals(CaptureDisposition.BLOCK_OFFLINE, captured.first().disposition)
    }

    @Test
    fun udpPacketBuildAndParse_roundTripsCleanly() {
        val srcIp = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
        val dstIp = byteArrayOf(1, 1, 1, 1)
        val payload = "dns-query".encodeToByteArray()

        val rawPacket = IpPacketParser.buildUdpResponse(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 54321,
            dstPort = 53,
            payload = payload,
            payloadLength = payload.size,
        )

        val parsed = IpPacketParser.parse(rawPacket, rawPacket.size)
        assertNotNull(parsed)
        assertEquals(4, parsed!!.version)
        assertEquals(IpPacketParser.PROTO_UDP, parsed.protocol)
        assertEquals(54321, parsed.srcPort)
        assertEquals(53, parsed.dstPort)
        assertEquals("1.1.1.1", parsed.dstIpString)
        assertEquals(payload.size, parsed.payloadLength)
    }

    @Test
    fun ipv6UdpPacketBuildAndParse_roundTripsCleanly() {
        val srcIp = InetAddress.getByName("fd10:215:173::1").address
        val dstIp = InetAddress.getByName("2606:4700:4700::1111").address
        val payload = "ipv6-dns".encodeToByteArray()

        val rawPacket = IpPacketParser.buildUdpResponse(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 55000,
            dstPort = 53,
            payload = payload,
            payloadLength = payload.size,
        )

        val parsed = IpPacketParser.parse(rawPacket, rawPacket.size)
        assertNotNull(parsed)
        assertEquals(6, parsed!!.version)
        assertTrue(parsed.isIpv6)
        assertEquals(IpPacketParser.PROTO_UDP, parsed.protocol)
        assertEquals(55000, parsed.srcPort)
        assertEquals(53, parsed.dstPort)
        assertArrayEquals(srcIp, parsed.srcIpBytes)
        assertArrayEquals(dstIp, parsed.dstIpBytes)
        assertEquals(payload.size, parsed.payloadLength)
        assertTrue(IpPacketParser.formatEndpoint(parsed.dstIpString, parsed.dstPort).startsWith("["))
    }

    @Test
    fun ipv6TcpSynRstReply_swapsAddressesAndSetsRstAck() {
        val srcIp = InetAddress.getByName("fd10:215:173::1").address
        val dstIp = InetAddress.getByName("2001:4860:4860::8888").address

        val synPacket = IpPacketParser.buildTcpPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 49152,
            dstPort = 443,
            seqNum = 1000L,
            ackNum = 0L,
            flags = IpPacketParser.TCP_SYN,
        )

        val parsedSyn = IpPacketParser.parse(synPacket, synPacket.size)
        assertNotNull(parsedSyn)
        assertEquals(6, parsedSyn!!.version)

        val rstBytes = IpPacketParser.buildTcpRstReply(parsedSyn)
        val parsedRst = IpPacketParser.parse(rstBytes, rstBytes.size)
        assertNotNull(parsedRst)
        assertEquals(6, parsedRst!!.version)
        assertEquals(IpPacketParser.PROTO_TCP, parsedRst.protocol)
        assertEquals(IpPacketParser.TCP_RST or IpPacketParser.TCP_ACK, parsedRst.tcpFlags)
        assertEquals(443, parsedRst.srcPort)
        assertEquals(49152, parsedRst.dstPort)
        assertArrayEquals(dstIp, parsedRst.srcIpBytes)
        assertArrayEquals(srcIp, parsedRst.dstIpBytes)
        assertEquals(1001L, parsedRst.tcpAck)
    }

    @Test
    fun ipv6PacketWithHopByHopExtensionHeader_parsesTcpCleanly() {
        val srcIp = InetAddress.getByName("fd10:215:173::1").address
        val dstIp = InetAddress.getByName("2606:4700:4700::1111").address
        val baseTcp = IpPacketParser.buildTcpPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 40000,
            dstPort = 443,
            seqNum = 42L,
            ackNum = 0L,
            flags = IpPacketParser.TCP_SYN,
        )
        // Insert an 8-byte Hop-by-Hop extension header (next header = TCP, length field = 0 -> 8 bytes)
        val extended = ByteArray(baseTcp.size + 8)
        System.arraycopy(baseTcp, 0, extended, 0, 40)
        // Update IPv6 payload length (+8) and next header (0 = Hop-by-Hop)
        val newPayloadLen = (baseTcp.size - 40) + 8
        extended[4] = ((newPayloadLen ushr 8) and 0xFF).toByte()
        extended[5] = (newPayloadLen and 0xFF).toByte()
        extended[6] = 0.toByte()
        // Extension header bytes at 40..47
        extended[40] = IpPacketParser.PROTO_TCP.toByte()
        extended[41] = 0.toByte()
        // Copy TCP header + payload
        System.arraycopy(baseTcp, 40, extended, 48, baseTcp.size - 40)

        val parsed = IpPacketParser.parse(extended, extended.size)
        assertNotNull(parsed)
        assertEquals(6, parsed!!.version)
        assertEquals(IpPacketParser.PROTO_TCP, parsed.protocol)
        assertEquals(40000, parsed.srcPort)
        assertEquals(443, parsed.dstPort)
        assertEquals(48, parsed.ihlBytes)
    }

    @Test
    fun lanAddressDetection_handlesIpv4AndIpv6PrivateRanges() {
        assertTrue(IpPacketParser.isLanAddress(InetAddress.getByName("192.168.1.1").address))
        assertTrue(IpPacketParser.isLanAddress(InetAddress.getByName("10.0.0.5").address))
        assertTrue(IpPacketParser.isLanAddress(InetAddress.getByName("172.16.4.2").address))
        assertTrue(IpPacketParser.isLanAddress(InetAddress.getByName("fd10:215:173::1").address))
        assertTrue(IpPacketParser.isLanAddress(InetAddress.getByName("fe80::1").address))
        assertTrue(!IpPacketParser.isLanAddress(InetAddress.getByName("1.1.1.1").address))
        assertTrue(!IpPacketParser.isLanAddress(InetAddress.getByName("2606:4700:4700::1111").address))
    }

    @Test
    fun vpnBypassAndLanOnly_computeExpectedDispositions() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.example.bypassed",
                appName = "Bypassed",
                mode = NetworkMode.BLOCKED.storageKey,
                allowWifi = false,
                allowData = false,
                bypassVpn = true,
            ),
            AppRuleEntity(
                packageName = "com.example.nolan",
                appName = "No LAN",
                mode = NetworkMode.AUTO.storageKey,
                allowLan = false,
                allowWifi = true,
                allowData = true,
                bypassVpn = false,
            ),
        )
        val captured = VpnStatusManager.computeCapturedTargets(
            rules,
            DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
        )
        assertEquals(1, captured.size)
        assertEquals("com.example.nolan", captured.first().packageName)
        assertEquals(CaptureDisposition.BLOCK_LAN_ONLY, captured.first().disposition)
    }

    @Test
    fun buildRejectReply_tcpAckProducesRstAndIncomingRstProducesNull() {
        val srcIp = InetAddress.getByName("10.215.173.2").address
        val dstIp = InetAddress.getByName("203.0.113.10").address

        val ackPacket = IpPacketParser.buildTcpPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 51234,
            dstPort = 443,
            seqNum = 500L,
            ackNum = 900L,
            flags = IpPacketParser.TCP_ACK or IpPacketParser.TCP_PSH,
            payload = "hello".encodeToByteArray(),
            payloadLength = 5,
        )
        val parsedAck = IpPacketParser.parse(ackPacket, ackPacket.size)!!
        val rstBytes = IpPacketParser.buildRejectReply(ackPacket, ackPacket.size, parsedAck)
        assertNotNull(rstBytes)
        val parsedRst = IpPacketParser.parse(rstBytes!!, rstBytes.size)!!
        assertEquals(4, parsedRst.version)
        assertEquals(IpPacketParser.PROTO_TCP, parsedRst.protocol)
        assertEquals(IpPacketParser.TCP_RST, parsedRst.tcpFlags)
        assertEquals(900L, parsedRst.tcpSeq)
        assertEquals(0L, parsedRst.tcpAck)
        assertEquals(443, parsedRst.srcPort)
        assertEquals(51234, parsedRst.dstPort)

        // Incoming RST must NOT generate a reply (prevents RST loops)
        val incomingRst = IpPacketParser.buildTcpPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 51234,
            dstPort = 443,
            seqNum = 500L,
            ackNum = 0L,
            flags = IpPacketParser.TCP_RST,
        )
        val parsedIncomingRst = IpPacketParser.parse(incomingRst, incomingRst.size)!!
        assertEquals(null, IpPacketParser.buildRejectReply(incomingRst, incomingRst.size, parsedIncomingRst))
    }

    @Test
    fun buildRejectReply_ipv4UdpProducesValidIcmpv4AdminProhibited() {
        val srcIp = InetAddress.getByName("10.215.173.2").address
        val dstIp = InetAddress.getByName("8.8.8.8").address
        val payload = "kg-check-in".encodeToByteArray()

        val udpBytes = IpPacketParser.buildUdpResponse(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 49999,
            dstPort = 443,
            payload = payload,
            payloadLength = payload.size,
        )
        val parsedUdp = IpPacketParser.parse(udpBytes, udpBytes.size)!!
        val icmp = IpPacketParser.buildRejectReply(udpBytes, udpBytes.size, parsedUdp)
        assertNotNull(icmp)
        icmp!!

        // IPv4 header checks
        assertEquals(0x45, icmp[0].toInt() and 0xFF)
        assertEquals(IpPacketParser.PROTO_ICMP, icmp[9].toInt() and 0xFF)
        assertArrayEquals(dstIp, icmp.copyOfRange(12, 16))
        assertArrayEquals(srcIp, icmp.copyOfRange(16, 20))

        // ICMPv4 header: Type 3, Code 13 (Admin Prohibited)
        assertEquals(IpPacketParser.ICMPV4_TYPE_DEST_UNREACHABLE, icmp[20].toInt() and 0xFF)
        assertEquals(IpPacketParser.ICMPV4_CODE_ADMIN_PROHIBITED, icmp[21].toInt() and 0xFF)
        // Quoted original packet starts at offset 28
        assertArrayEquals(udpBytes, icmp.copyOfRange(28, 28 + udpBytes.size))
        // Ones'-complement checksum over entire ICMP message (including checksum field) must be 0
        assertEquals(0, verifyOnesComplement(icmp, 20, icmp.size - 20))
    }

    @Test
    fun buildRejectReply_ipv6UdpProducesValidIcmpv6AdminProhibitedAndCapsAt1280() {
        val srcIp = InetAddress.getByName("fd10:215:173::2").address
        val dstIp = InetAddress.getByName("2606:4700:4700::1111").address
        // Large payload (> 1280) to verify RFC 4443 MTU cap
        val payload = ByteArray(1400) { (it and 0x7F).toByte() }

        val udpBytes = IpPacketParser.buildUdpResponse(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 52000,
            dstPort = 443,
            payload = payload,
            payloadLength = payload.size,
        )
        val parsedUdp = IpPacketParser.parse(udpBytes, udpBytes.size)!!
        val icmpv6 = IpPacketParser.buildRejectReply(udpBytes, udpBytes.size, parsedUdp)
        assertNotNull(icmpv6)
        icmpv6!!

        assertEquals(1280, icmpv6.size)
        assertEquals(6, (icmpv6[0].toInt() ushr 4) and 0x0F)
        assertEquals(IpPacketParser.PROTO_ICMPV6, icmpv6[6].toInt() and 0xFF)
        assertArrayEquals(dstIp, icmpv6.copyOfRange(8, 24))
        assertArrayEquals(srcIp, icmpv6.copyOfRange(24, 40))

        // ICMPv6 header: Type 1, Code 1 (Admin Prohibited)
        assertEquals(IpPacketParser.ICMPV6_TYPE_DEST_UNREACHABLE, icmpv6[40].toInt() and 0xFF)
        assertEquals(IpPacketParser.ICMPV6_CODE_ADMIN_PROHIBITED, icmpv6[41].toInt() and 0xFF)
        // Quoted original packet prefix matches
        assertArrayEquals(
            udpBytes.copyOfRange(0, 1232),
            icmpv6.copyOfRange(48, 1280),
        )
        // Verify ICMPv6 pseudo-header checksum evaluates to 0
        assertEquals(
            0,
            verifyPseudoHeaderOnesComplement(
                srcIp = dstIp,
                dstIp = srcIp,
                protocol = IpPacketParser.PROTO_ICMPV6,
                packet = icmpv6,
                offset = 40,
                length = icmpv6.size - 40,
            ),
        )
    }

    @Test
    fun buildRejectReply_suppressesMulticastAndBroadcast() {
        val srcV4 = InetAddress.getByName("10.215.173.2").address
        val mcastV4 = InetAddress.getByName("224.0.0.251").address
        val pktV4 = IpPacketParser.buildUdpResponse(srcV4, mcastV4, 5353, 5353, byteArrayOf(1), 1)
        val parsedV4 = IpPacketParser.parse(pktV4, pktV4.size)!!
        assertEquals(null, IpPacketParser.buildRejectReply(pktV4, pktV4.size, parsedV4))

        val srcV6 = InetAddress.getByName("fe80::1").address
        val mcastV6 = InetAddress.getByName("ff02::fb").address
        val pktV6 = IpPacketParser.buildUdpResponse(srcV6, mcastV6, 5353, 5353, byteArrayOf(1), 1)
        val parsedV6 = IpPacketParser.parse(pktV6, pktV6.size)!!
        assertEquals(null, IpPacketParser.buildRejectReply(pktV6, pktV6.size, parsedV6))
    }

    @Test
    fun shouldLogBlockedEvent_suppressesKgAgentAndBlockedLocalPackets() {
        // KG Agent / hard-blocked KG packages must not emit packet log rows
        assertEquals(
            false,
            com.example.vpn.TunPacketForwarder.shouldLogBlockedEvent(
                action = "BLOCKED_KG_AGENT",
                isKgAgent = true,
                isLocalDestination = false,
                packageName = "com.samsung.android.kgclient",
            ),
        )
        assertEquals(
            false,
            com.example.vpn.TunPacketForwarder.shouldLogBlockedEvent(
                action = "BLOCKED_OFFLINE",
                isKgAgent = false,
                isLocalDestination = false,
                packageName = "com.samsung.android.app.knoxguard",
            ),
        )
        // Blocked LAN / local destination packets must not emit packet log rows
        assertEquals(
            false,
            com.example.vpn.TunPacketForwarder.shouldLogBlockedEvent(
                action = "BLOCKED_LAN",
                isKgAgent = false,
                isLocalDestination = true,
                packageName = "com.android.chrome",
            ),
        )
        assertEquals(
            false,
            com.example.vpn.TunPacketForwarder.shouldLogBlockedEvent(
                action = "BLOCKED_OFFLINE",
                isKgAgent = false,
                isLocalDestination = true,
                packageName = "com.example.app",
            ),
        )
        // Offline device must not log blocked packets even for non-KG remote destinations
        assertEquals(
            false,
            com.example.vpn.TunPacketForwarder.shouldLogBlockedEvent(
                action = "BLOCKED_OFFLINE",
                isKgAgent = false,
                isLocalDestination = false,
                packageName = "com.example.app",
                isDeviceOnline = false,
            ),
        )
        assertEquals(false, DeviceNetworkState(wifiConnected = false, mobileConnected = false).isOnline)
        assertEquals(true, DeviceNetworkState(wifiConnected = true, mobileConnected = false).isOnline)
        assertEquals(true, DeviceNetworkState(wifiConnected = false, mobileConnected = true).isOnline)
        // Regular remote blocked packets remain logged while online
        assertEquals(
            true,
            com.example.vpn.TunPacketForwarder.shouldLogBlockedEvent(
                action = "BLOCKED_OFFLINE",
                isKgAgent = false,
                isLocalDestination = false,
                packageName = "com.example.app",
                isDeviceOnline = true,
            ),
        )
    }

    @Test
    fun whitelistMode_blocksUnlistedInstalledApps_andAllowsExplicitRulesAndBypass() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.example.allowed",
                appName = "Allowed App",
                mode = NetworkMode.AUTO.storageKey,
                allowLan = true,
                allowWifi = true,
                allowData = true,
                bypassVpn = false,
            ),
            AppRuleEntity(
                packageName = "com.example.bypassed",
                appName = "Bypassed App",
                mode = NetworkMode.AUTO.storageKey,
                allowLan = true,
                allowWifi = true,
                allowData = true,
                bypassVpn = true,
            ),
        )
        val installed = setOf(
            "com.example.allowed",
            "com.example.bypassed",
            "com.example.unlisted.user",
            "com.android.unlisted.system",
        )
        val captured = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
            isWhitelistMode = true,
            installedPackages = installed,
        )
        val capturedByPkg = captured.associateBy { it.packageName }
        assertEquals(2, capturedByPkg.size)
        assertTrue(!capturedByPkg.containsKey("com.example.allowed"))
        assertTrue(!capturedByPkg.containsKey("com.example.bypassed"))
        assertEquals(CaptureDisposition.BLOCK_OFFLINE, capturedByPkg["com.example.unlisted.user"]?.disposition)
        assertEquals(false, capturedByPkg["com.example.unlisted.user"]?.allowLan)
        assertEquals(CaptureDisposition.BLOCK_OFFLINE, capturedByPkg["com.android.unlisted.system"]?.disposition)
        assertEquals(false, capturedByPkg["com.android.unlisted.system"]?.allowLan)
    }

    @Test
    fun blockUnlistedSystemOnMobile_blocksOnlyUnlistedSystemPackagesWhenOffWifi() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.android.allowed.system",
                appName = "Allowed System",
                mode = NetworkMode.AUTO.storageKey,
                allowLan = true,
                allowWifi = true,
                allowData = true,
                bypassVpn = false,
            ),
        )
        val installed = setOf(
            "com.android.allowed.system",
            "com.android.unlisted.system",
            "com.example.unlisted.user",
        )
        val systemPkgs = setOf(
            "com.android.allowed.system",
            "com.android.unlisted.system",
        )

        val onMobile = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = DeviceNetworkState(wifiConnected = false, mobileConnected = true),
            forceBlockKgAgent = false,
            isWhitelistMode = false,
            installedPackages = installed,
            systemPackages = systemPkgs,
            blockUnlistedSystemOnMobile = true,
        )
        assertEquals(1, onMobile.size)
        assertEquals("com.android.unlisted.system", onMobile.first().packageName)
        assertEquals(CaptureDisposition.BLOCK_WRONG_NETWORK, onMobile.first().disposition)
        assertEquals(true, onMobile.first().allowLan)

        val onWifi = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
            isWhitelistMode = false,
            installedPackages = installed,
            systemPackages = systemPkgs,
            blockUnlistedSystemOnMobile = true,
        )
        assertTrue(onWifi.isEmpty())
    }

    @Test
    fun panicFreeze_blocksAllInstalledAndRuledAppsEvenWithBypass() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.example.bypass",
                appName = "Bypass App",
                mode = NetworkMode.AUTO.storageKey,
                bypassVpn = true,
            ),
        )
        val installed = setOf("com.example.bypass", "com.example.chat")
        val captured = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
            installedPackages = installed,
            panicFreezeActive = true,
        )
        assertEquals(2, captured.size)
        assertTrue(captured.all { it.disposition == CaptureDisposition.BLOCK_OFFLINE && !it.allowLan })
    }

    @Test
    fun panicFreeze_excludesConfiguredUserAppsWhileBlockingOthers() {
        val installed = setOf("com.example.whatsapp", "com.example.chat", "com.example.browser")
        val captured = VpnStatusManager.computeCapturedTargets(
            rules = emptyList(),
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
            installedPackages = installed,
            panicFreezeActive = true,
            panicFreezeExcludedPackages = setOf("COM.EXAMPLE.WHATSAPP"),
        )
        val blockedPkgs = captured.map { it.packageName }.toSet()
        assertEquals(setOf("com.example.chat", "com.example.browser"), blockedPkgs)
        assertTrue(captured.all { it.disposition == CaptureDisposition.BLOCK_OFFLINE && !it.allowLan })
    }

    @Test
    fun panicFreeze_neverExcludesCanonicalOrCustomHardBlockedPackages() {
        val kgPkg = com.example.security.KgAgentBlocker.CANONICAL_PACKAGES.first()
        val customPkg = "com.vendor.spyware"
        val installed = setOf(kgPkg, customPkg, "com.example.safe")
        val captured = VpnStatusManager.computeCapturedTargets(
            rules = emptyList(),
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = true,
            customHardBlockedPackages = setOf(customPkg),
            installedPackages = installed,
            panicFreezeActive = true,
            panicFreezeExcludedPackages = setOf(kgPkg, customPkg, "com.example.safe"),
        )
        val blockedByPkg = captured.associateBy { it.packageName }
        assertFalse(blockedByPkg.containsKey("com.example.safe"))
        assertEquals(CaptureDisposition.BLOCK_OFFLINE, blockedByPkg[kgPkg]?.disposition)
        assertTrue(blockedByPkg[kgPkg]?.isHardBlockedKgAgent == true)
        assertEquals(CaptureDisposition.BLOCK_OFFLINE, blockedByPkg[customPkg]?.disposition)
        assertTrue(blockedByPkg[customPkg]?.isHardBlockedKgAgent == true)
    }

    @Test
    fun panicFreeze_excludedAppsForwardWhenPrivacyEngineOrIpBlocklistActive() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.example.bypassed",
                appName = "Bypassed",
                mode = NetworkMode.AUTO.storageKey,
                bypassVpn = true,
            ),
        )
        val installed = setOf("com.example.safe", "com.example.bypassed", "com.example.frozen")
        val captured = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
            installedPackages = installed,
            panicFreezeActive = true,
            panicFreezeExcludedPackages = setOf("com.example.safe", "com.example.bypassed"),
            enforcePrivacyEngine = true,
        )
        val byPkg = captured.associateBy { it.packageName }
        assertEquals(CaptureDisposition.FORWARD_DEFAULT, byPkg["com.example.safe"]?.disposition)
        assertFalse(byPkg.containsKey("com.example.bypassed"))
        assertEquals(CaptureDisposition.BLOCK_OFFLINE, byPkg["com.example.frozen"]?.disposition)
    }

    @Test
    fun screenOffLockdown_blocksUnlistedAppsOnlyWhenScreenIsOff() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.example.allowed",
                appName = "Allowed",
                mode = NetworkMode.AUTO.storageKey,
            ),
        )
        val installed = setOf("com.example.allowed", "com.example.bg")

        val screenOff = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
            installedPackages = installed,
            screenOffLockdown = true,
            isScreenOff = true,
        )
        assertEquals(1, screenOff.size)
        assertEquals("com.example.bg", screenOff.first().packageName)
        assertEquals(CaptureDisposition.BLOCK_OFFLINE, screenOff.first().disposition)

        val screenOn = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
            installedPackages = installed,
            screenOffLockdown = true,
            isScreenOff = false,
        )
        assertTrue(screenOn.isEmpty())
    }

    @Test
    fun enforceIpBlocklist_capturesUnlistedAppsAsForwardDefaultAndSkipsBypassed() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.example.bypass",
                appName = "Bypass",
                mode = NetworkMode.AUTO.storageKey,
                bypassVpn = true,
            ),
        )
        val installed = setOf("com.example.bypass", "com.example.browser")
        val captured = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
            installedPackages = installed,
            enforceIpBlocklist = true,
        )
        assertEquals(1, captured.size)
        assertEquals("com.example.browser", captured.first().packageName)
        assertEquals(CaptureDisposition.FORWARD_DEFAULT, captured.first().disposition)
    }

    @Test
    fun orderUnderlyingNetworkHandles_putsActiveTransportFirstWithoutDuplicates() {
        val wifiFirst = VpnStatusManager.orderUnderlyingNetworkHandles(
            activeTransport = com.example.data.ActiveTransport.WIFI,
            wifiHandle = "wifi",
            cellularHandle = "cell",
        )
        assertEquals(listOf("wifi", "cell"), wifiFirst)

        val cellFirst = VpnStatusManager.orderUnderlyingNetworkHandles(
            activeTransport = com.example.data.ActiveTransport.CELLULAR,
            wifiHandle = "wifi",
            cellularHandle = "cell",
        )
        assertEquals(listOf("cell", "wifi"), cellFirst)

        val dedup = VpnStatusManager.orderUnderlyingNetworkHandles(
            activeTransport = com.example.data.ActiveTransport.CELLULAR,
            wifiHandle = "same",
            cellularHandle = "same",
        )
        assertEquals(listOf("same"), dedup)

        val empty = VpnStatusManager.orderUnderlyingNetworkHandles(
            activeTransport = com.example.data.ActiveTransport.NONE,
            wifiHandle = null,
            cellularHandle = null,
        )
        assertTrue(empty.isEmpty())
    }

    @Test
    fun isTransientReadError_retriesTransientOnlyAndFailsFastOnClosedFd() {
        assertTrue(
            com.example.vpn.TunPacketForwarder.isTransientReadError(
                java.io.InterruptedIOException("timeout"),
            ),
        )
        assertTrue(
            com.example.vpn.TunPacketForwarder.isTransientReadError(
                java.io.IOException("read failed: EAGAIN (Try again)"),
            ),
        )
        assertTrue(
            com.example.vpn.TunPacketForwarder.isTransientReadError(
                java.io.IOException("ENOBUFS"),
            ),
        )
        assertEquals(
            false,
            com.example.vpn.TunPacketForwarder.isTransientReadError(
                java.io.IOException("read failed: EBADF (Bad file descriptor)"),
            ),
        )
        assertEquals(
            false,
            com.example.vpn.TunPacketForwarder.isTransientReadError(
                java.io.IOException("ENODEV"),
            ),
        )
    }

    @Test
    fun selectPreferredRefreshRate_prefers90HzThenLowestHigherThenHighestLower() {
        assertEquals(90f, MainActivity.selectPreferredRefreshRate(listOf(60f, 90f, 120f)), 0.01f)
        assertEquals(120f, MainActivity.selectPreferredRefreshRate(listOf(60f, 120f)), 0.01f)
        assertEquals(60f, MainActivity.selectPreferredRefreshRate(listOf(60f)), 0.01f)
        assertEquals(60f, MainActivity.selectPreferredRefreshRate(emptyList()), 0.01f)
        assertEquals(89.9f, MainActivity.selectPreferredRefreshRate(listOf(60f, 89.9f, 120f)), 0.01f)
    }

    private fun verifyOnesComplement(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            sum += (((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)).toLong()
            i += 2
        }
        if (i < end) sum += ((data[i].toInt() and 0xFF) shl 8).toLong()
        while ((sum ushr 16) != 0L) sum = (sum and 0xFFFFL) + (sum ushr 16)
        return (sum.inv() and 0xFFFFL).toInt()
    }

    @Test
    fun shouldUseDisallowedCaptureMode_activatesForAllWholeDeviceModes() {
        assertTrue(
            VpnStatusManager.shouldUseDisallowedCaptureMode(
                isWhitelistMode = true,
                panicFreezeActive = false,
                screenOffLockdownActive = false,
                enforceIpBlocklist = false,
                enforcePrivacyEngine = false,
            ),
        )
        assertTrue(
            VpnStatusManager.shouldUseDisallowedCaptureMode(
                isWhitelistMode = false,
                panicFreezeActive = false,
                screenOffLockdownActive = false,
                enforceIpBlocklist = false,
                enforcePrivacyEngine = true,
            ),
        )
        assertTrue(
            VpnStatusManager.shouldUseDisallowedCaptureMode(
                isWhitelistMode = false,
                panicFreezeActive = true,
                screenOffLockdownActive = false,
                enforceIpBlocklist = false,
                enforcePrivacyEngine = false,
            ),
        )
        assertEquals(
            false,
            VpnStatusManager.shouldUseDisallowedCaptureMode(
                isWhitelistMode = false,
                panicFreezeActive = false,
                screenOffLockdownActive = false,
                enforceIpBlocklist = false,
                enforcePrivacyEngine = false,
            ),
        )
        assertTrue(
            VpnStatusManager.shouldUseDisallowedCaptureMode(
                isWhitelistMode = false,
                panicFreezeActive = false,
                screenOffLockdownActive = false,
                enforceIpBlocklist = false,
                enforcePrivacyEngine = false,
                enforceBlockUnlistedSystemOnMobile = true,
            ),
        )
    }

    @Test
    fun pickStrictestTarget_preventsSharedUidSystemBypass() {
        val allowedSystem = com.example.vpn.CapturedAppTarget(
            packageName = "android",
            appName = "Android System",
            mode = NetworkMode.AUTO,
            disposition = CaptureDisposition.FORWARD_DEFAULT,
            allowLan = true,
            isHardBlockedKgAgent = false,
        )
        val blockedMobileSystem = com.example.vpn.CapturedAppTarget(
            packageName = "com.android.system.telemetry",
            appName = "Telemetry",
            mode = NetworkMode.WIFI_ONLY,
            disposition = CaptureDisposition.BLOCK_WRONG_NETWORK,
            allowLan = true,
            isHardBlockedKgAgent = false,
        )
        val offlineSystem = com.example.vpn.CapturedAppTarget(
            packageName = "com.vendor.daemon",
            appName = "Daemon",
            mode = NetworkMode.BLOCKED,
            disposition = CaptureDisposition.BLOCK_OFFLINE,
            allowLan = false,
            isHardBlockedKgAgent = false,
        )
        val kgAgent = com.example.vpn.CapturedAppTarget(
            packageName = "com.samsung.android.kgclient",
            appName = "KG Agent",
            mode = NetworkMode.BLOCKED,
            disposition = CaptureDisposition.BLOCK_OFFLINE,
            allowLan = false,
            isHardBlockedKgAgent = true,
        )

        assertEquals(
            blockedMobileSystem,
            VpnStatusManager.pickStrictestTarget(listOf(allowedSystem, blockedMobileSystem)),
        )
        assertEquals(
            offlineSystem,
            VpnStatusManager.pickStrictestTarget(listOf(allowedSystem, blockedMobileSystem, offlineSystem)),
        )
        assertEquals(
            kgAgent,
            VpnStatusManager.pickStrictestTarget(listOf(allowedSystem, offlineSystem, kgAgent)),
        )
    }

    @Test
    fun mobileOnlyApp_isBlockedFromWifiLeakWhenCellularHandleUnavailable() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.example.mobileonly",
                appName = "MobileApp",
                mode = NetworkMode.MOBILE_ONLY.storageKey,
            ),
        )
        val wifiAndMobileNoHandle = DeviceNetworkState(
            wifiConnected = true,
            mobileConnected = true,
            cellularNetworkHandle = null,
        )
        val captured = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = wifiAndMobileNoHandle,
            forceBlockKgAgent = false,
        )
        assertEquals(1, captured.size)
        assertEquals(CaptureDisposition.BLOCK_WRONG_NETWORK, captured.first().disposition)
    }

    private fun verifyPseudoHeaderOnesComplement(
        srcIp: ByteArray,
        dstIp: ByteArray,
        protocol: Int,
        packet: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        var sum = 0L
        var i = 0
        while (i + 1 < srcIp.size) {
            sum += (((srcIp[i].toInt() and 0xFF) shl 8) or (srcIp[i + 1].toInt() and 0xFF)).toLong()
            i += 2
        }
        i = 0
        while (i + 1 < dstIp.size) {
            sum += (((dstIp[i].toInt() and 0xFF) shl 8) or (dstIp[i + 1].toInt() and 0xFF)).toLong()
            i += 2
        }
        sum += ((length ushr 16) and 0xFFFF).toLong()
        sum += (length and 0xFFFF).toLong()
        sum += protocol.toLong()
        i = 0
        while (i + 1 < length) {
            sum += (((packet[offset + i].toInt() and 0xFF) shl 8) or (packet[offset + i + 1].toInt() and 0xFF)).toLong()
            i += 2
        }
        if (i < length) sum += ((packet[offset + i].toInt() and 0xFF) shl 8).toLong()
        while ((sum ushr 16) != 0L) sum = (sum and 0xFFFFL) + (sum ushr 16)
        return (sum.inv() and 0xFFFFL).toInt()
    }
}
