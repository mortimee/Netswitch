package com.example

import com.example.data.AppRuleEntity
import com.example.data.DeviceNetworkState
import com.example.data.NetworkMode
import com.example.vpn.CaptureDisposition
import com.example.vpn.IpPacketParser
import com.example.vpn.VpnStatusManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
}
