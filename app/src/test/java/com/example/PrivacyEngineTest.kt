package com.example

import com.example.data.AppRuleEntity
import com.example.data.DeviceNetworkState
import com.example.data.NetworkMode
import com.example.data.RulesBackupManager
import com.example.data.RulesBackupPayload
import com.example.data.RulesBackupPrivacySettings
import com.example.privacy.DnsQueryOutcome
import com.example.privacy.DohDnsResolver
import com.example.privacy.DomainBlocklistMatcher
import com.example.privacy.LeakBlockReason
import com.example.privacy.LeakGuard
import com.example.privacy.PrivacyStatusManager
import com.example.privacy.PrivacyValidators
import com.example.privacy.Socks5ProxyClient
import com.example.privacy.TorBootstrapParser
import com.example.vpn.CaptureDisposition
import com.example.vpn.VpnStatusManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class PrivacyEngineTest {

    @Test
    fun validateDohUrl_acceptsHttpsOnlyAndRejectsInvalidInputs() {
        assertNull(PrivacyValidators.validateDohUrl("https://1.1.1.1/dns-query"))
        assertNull(PrivacyValidators.validateDohUrl("https://dns.quad9.net/dns-query"))
        assertNotNull(PrivacyValidators.validateDohUrl("http://1.1.1.1/dns-query"))
        assertNotNull(PrivacyValidators.validateDohUrl(""))
        assertNotNull(PrivacyValidators.validateDohUrl("not-a-url"))
        assertNotNull(PrivacyValidators.validateDohUrl("https:///dns-query"))
    }

    @Test
    fun validateProxyEndpoint_validatesHostAndPortRange() {
        assertEquals("127.0.0.1" to 9050, PrivacyValidators.validateProxyEndpoint("127.0.0.1", "9050"))
        assertEquals("127.0.0.1" to 4447, PrivacyValidators.validateProxyEndpoint(" 127.0.0.1 ", " 4447 "))
        assertNull(PrivacyValidators.validateProxyEndpoint("", "9050"))
        assertNull(PrivacyValidators.validateProxyEndpoint("bad host", "9050"))
        assertNull(PrivacyValidators.validateProxyEndpoint("127.0.0.1", "0"))
        assertNull(PrivacyValidators.validateProxyEndpoint("127.0.0.1", "70000"))
        assertNull(PrivacyValidators.validateProxyEndpoint("127.0.0.1", "abc"))
    }

    @Test
    fun dohBuildTestQuery_andCacheKey_workOnStandardWireFormat() {
        val query = DohDnsResolver.buildTestQuery("example.com", txId = 0xBEEF)
        assertEquals(0xBE, query[0].toInt() and 0xFF)
        assertEquals(0xEF, query[1].toInt() and 0xFF)
        assertEquals(1, query[5].toInt() and 0xFF) // QDCOUNT = 1

        val key1 = DohDnsResolver.buildCacheKey("https://1.1.1.1/dns-query", query)
        val queryDifferentTx = DohDnsResolver.buildTestQuery("example.com", txId = 0x1234)
        val key2 = DohDnsResolver.buildCacheKey("https://1.1.1.1/dns-query", queryDifferentTx)
        assertNotNull(key1)
        assertEquals(key1, key2)
    }

    @Test
    fun dohParseSummary_andExtractMinTtl_parseAnswerSection() {
        val q = DohDnsResolver.buildTestQuery("example.com", txId = 0x1111)
        // Build response with 1 answer pointing back to offset 12 (0xC00C), A record, TTL=120s
        val resp = ByteArray(q.size + 16)
        System.arraycopy(q, 0, resp, 0, q.size)
        resp[2] = 0x81.toByte() // QR=1, RD=1
        resp[3] = 0x80.toByte() // RA=1, RCODE=0
        resp[6] = 0x00
        resp[7] = 0x01 // ANCOUNT = 1
        var o = q.size
        resp[o++] = 0xC0.toByte()
        resp[o++] = 0x0C
        resp[o++] = 0x00; resp[o++] = 0x01 // TYPE A
        resp[o++] = 0x00; resp[o++] = 0x01 // CLASS IN
        resp[o++] = 0x00; resp[o++] = 0x00; resp[o++] = 0x00; resp[o++] = 120 // TTL = 120
        resp[o++] = 0x00; resp[o++] = 0x04 // RDLENGTH = 4
        resp[o++] = 93.toByte(); resp[o++] = 184.toByte(); resp[o++] = 216.toByte(); resp[o] = 34.toByte()

        val summary = DohDnsResolver.parseDnsResponseSummary(resp)
        assertEquals(0, summary.rcode)
        assertEquals(1, summary.questionCount)
        assertEquals(1, summary.answerCount)
        assertEquals(120L, DohDnsResolver.extractMinTtlSeconds(resp))
    }

    @Test
    fun socks5BuildConnectRequest_encodesIpv4AndIpv6Properly() {
        val v4 = InetAddress.getByName("1.1.1.1").address
        val reqV4 = Socks5ProxyClient.buildConnectRequest(v4, 443)
        assertNotNull(reqV4)
        assertEquals(10, reqV4!!.size)
        assertArrayEquals(
            byteArrayOf(0x05, 0x01, 0x00, 0x01, 1, 1, 1, 1, 0x01, 0xBB.toByte()),
            reqV4,
        )

        val v6 = InetAddress.getByName("2606:4700:4700::1111").address
        val reqV6 = Socks5ProxyClient.buildConnectRequest(v6, 80)
        assertNotNull(reqV6)
        assertEquals(22, reqV6!!.size)
        assertEquals(0x04, reqV6[3].toInt() and 0xFF)
        assertEquals(80, ((reqV6[20].toInt() and 0xFF) shl 8) or (reqV6[21].toInt() and 0xFF))

        assertNull(Socks5ProxyClient.buildConnectRequest(v4, 0))
    }

    @Test
    fun socks5Probe_succeedsAgainstRealLocalLoopbackSocks5Server() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val port = server.localPort
            val worker = thread {
                runCatching {
                    server.accept().use { client ->
                        val greeting = ByteArray(3)
                        val n = client.getInputStream().read(greeting)
                        if (n == 3 && greeting[0].toInt() == 0x05) {
                            client.getOutputStream().write(byteArrayOf(0x05, 0x00))
                            client.getOutputStream().flush()
                        }
                    }
                }
            }
            val result = Socks5ProxyClient.probeSocks5("127.0.0.1", port, timeoutMs = 1_500)
            worker.join(2_000)
            assertTrue(result.reachable)
        }
    }

    @Test
    fun enforcePrivacyEngine_capturesNonBypassedAppsWithoutWeakeningBlocks() {
        val rules = listOf(
            AppRuleEntity(
                packageName = "com.example.blocked",
                appName = "Blocked",
                mode = NetworkMode.BLOCKED.storageKey,
            ),
            AppRuleEntity(
                packageName = "com.example.bypass",
                appName = "Bypass",
                mode = NetworkMode.AUTO.storageKey,
                bypassVpn = true,
            ),
        )
        val installed = setOf("com.example.blocked", "com.example.bypass", "com.example.browser")
        val captured = VpnStatusManager.computeCapturedTargets(
            rules = rules,
            networkState = DeviceNetworkState(wifiConnected = true, mobileConnected = true),
            forceBlockKgAgent = false,
            installedPackages = installed,
            enforcePrivacyEngine = true,
        ).associateBy { it.packageName }

        assertEquals(CaptureDisposition.BLOCK_OFFLINE, captured["com.example.blocked"]?.disposition)
        assertEquals(CaptureDisposition.FORWARD_DEFAULT, captured["com.example.browser"]?.disposition)
        assertNull(captured["com.example.bypass"])
    }

    @Test
    fun normalizeDomain_handlesWildcardsAndRejectsInvalidInputs() {
        assertEquals("doubleclick.net", PrivacyValidators.normalizeDomain("DoubleClick.NET."))
        assertEquals("tracker.example.com", PrivacyValidators.normalizeDomain(" *.tracker.example.com "))
        assertNull(PrivacyValidators.normalizeDomain(""))
        assertNull(PrivacyValidators.normalizeDomain("localhost"))
        assertNull(PrivacyValidators.normalizeDomain("1.2.3.4"))
        assertNull(PrivacyValidators.normalizeDomain("bad domain.com"))
    }

    @Test
    fun domainBlocklistMatcher_matchesExactAndSubdomainsOnly() {
        val matcher = DomainBlocklistMatcher(listOf("doubleclick.net", "*.analytics.samsung.com"))
        assertEquals(2, matcher.size)
        assertTrue(matcher.isBlocked("doubleclick.net"))
        assertTrue(matcher.isBlocked("ad.doubleclick.net."))
        assertTrue(matcher.isBlocked("sub.analytics.samsung.com"))
        assertFalse(matcher.isBlocked("mydoubleclick.net"))
        assertFalse(matcher.isBlocked("samsung.com"))
    }

    @Test
    fun dohExtractDomain_andBuildErrorResponse_preserveTxIdAndQuestion() {
        val query = DohDnsResolver.buildTestQuery("Stats.DoubleClick.NET", txId = 0x42AF)
        assertEquals("stats.doubleclick.net", DohDnsResolver.extractQueriedDomain(query))

        val nx = DohDnsResolver.buildErrorResponse(query, DohDnsResolver.RCODE_NXDOMAIN)
        assertNotNull(nx)
        assertEquals(query.size, nx!!.size)
        assertEquals(0x42, nx[0].toInt() and 0xFF)
        assertEquals(0xAF, nx[1].toInt() and 0xFF)
        assertEquals(0x81, nx[2].toInt() and 0xFF) // QR=1, RD=1
        assertEquals(DohDnsResolver.RCODE_NXDOMAIN, DohDnsResolver.parseDnsResponseSummary(nx).rcode)
        assertEquals(0, DohDnsResolver.parseDnsResponseSummary(nx).answerCount)

        val sf = DohDnsResolver.buildErrorResponse(query, DohDnsResolver.RCODE_SERVFAIL)
        assertNotNull(sf)
        assertEquals(DohDnsResolver.RCODE_SERVFAIL, DohDnsResolver.parseDnsResponseSummary(sf!!).rcode)
    }

    @Test
    fun dohResolver_returnsInstantNxdomainForBlockedDomainWithoutNetwork() {
        val beforeBlocked = PrivacyStatusManager.state.value.dnsBlockedCount
        val resolver = DohDnsResolver(
            dohUrlProvider = { "https://invalid.local/dns-query" },
            domainBlocklistMatcher = DomainBlocklistMatcher(listOf("doubleclick.net")),
        )
        val blockedQuery = DohDnsResolver.buildTestQuery("pixel.doubleclick.net", txId = 0x9988)
        val reply = resolver.resolve(blockedQuery)
        assertNotNull(reply)
        assertEquals(0x99, reply!![0].toInt() and 0xFF)
        assertEquals(0x88, reply[1].toInt() and 0xFF)
        assertEquals(DohDnsResolver.RCODE_NXDOMAIN, DohDnsResolver.parseDnsResponseSummary(reply).rcode)
        assertEquals(beforeBlocked + 1L, PrivacyStatusManager.state.value.dnsBlockedCount)
    }

    @Test
    fun rulesBackup_roundTripsPrivacySettingsAndStaysBackwardCompatible() {
        val payload = RulesBackupPayload(
            exportedAtMs = 1_700_000_000_000L,
            privacy = RulesBackupPrivacySettings(
                torEnabled = true,
                dnsEnabled = true,
                i2pEnabled = false,
                dnsProviderId = "quad9",
                customDohUrl = "https://dns.example.org/dns-query",
                dnsStrictMode = true,
                proxyStrictMode = true,
                blockedDomains = listOf(" DoubleClick.net ", "analytics.samsung.com", "doubleclick.net"),
                torHost = "127.0.0.1",
                torPort = 9050,
                i2pHost = "127.0.0.1",
                i2pPort = 4447,
            ),
        )
        val encoded = RulesBackupManager.encode(payload)
        val decoded = RulesBackupManager.decode(encoded).getOrThrow()
        assertNotNull(decoded.privacy)
        val p = decoded.privacy!!
        assertTrue(p.torEnabled)
        assertTrue(p.dnsEnabled)
        assertFalse(p.i2pEnabled)
        assertEquals("quad9", p.dnsProviderId)
        assertEquals("https://dns.example.org/dns-query", p.customDohUrl)
        assertTrue(p.dnsStrictMode)
        assertTrue(p.proxyStrictMode)
        assertEquals(listOf("analytics.samsung.com", "doubleclick.net"), p.blockedDomains)

        val legacyEncoded = RulesBackupManager.encode(RulesBackupPayload(exportedAtMs = 1_700_000_000_000L, privacy = null))
        val legacyDecoded = RulesBackupManager.decode(legacyEncoded).getOrThrow()
        assertNull(legacyDecoded.privacy)

        val disabledLeakPayload = payload.copy(
            privacy = payload.privacy!!.copy(blockLeakBypasses = false),
        )
        val disabledLeakDecoded = RulesBackupManager.decode(RulesBackupManager.encode(disabledLeakPayload)).getOrThrow()
        assertFalse(disabledLeakDecoded.privacy!!.blockLeakBypasses)

        val legacyPrivacyJson = encoded.replace("    \"blockLeakBypasses\": true,\n", "")
        val legacyPrivacyDecoded = RulesBackupManager.decode(legacyPrivacyJson).getOrThrow()
        assertTrue(legacyPrivacyDecoded.privacy!!.blockLeakBypasses)

        val externalTorPayload = payload.copy(
            privacy = payload.privacy.copy(torUseBuiltIn = false),
        )
        val externalTorDecoded = RulesBackupManager.decode(RulesBackupManager.encode(externalTorPayload)).getOrThrow()
        assertFalse(externalTorDecoded.privacy!!.torUseBuiltIn)

        val legacyTorJson = encoded.replace("    \"torUseBuiltIn\": true,\n", "")
        val legacyTorDecoded = RulesBackupManager.decode(legacyTorJson).getOrThrow()
        assertTrue(legacyTorDecoded.privacy!!.torUseBuiltIn)
    }

    @Test
    fun torBootstrapParser_parsesProgressAndSummarySafely() {
        val mid = TorBootstrapParser.parse(
            """NOTICE BOOTSTRAP PROGRESS=50 TAG=loading_descriptors SUMMARY="Loading relay descriptors"""",
        )
        assertNotNull(mid)
        assertEquals(50, mid!!.percent)
        assertEquals("Loading relay descriptors", mid.summary)

        val done = TorBootstrapParser.parse("""250-status/bootstrap-phase=NOTICE BOOTSTRAP PROGRESS=100 TAG=done SUMMARY="Done"""")
        assertNotNull(done)
        assertEquals(100, done!!.percent)
        assertEquals("Done", done.summary)

        val noSummary = TorBootstrapParser.parse("NOTICE BOOTSTRAP PROGRESS=15 TAG=handshake")
        assertNotNull(noSummary)
        assertEquals(15, noSummary!!.percent)
        assertEquals("", noSummary.summary)

        assertNull(TorBootstrapParser.parse(null))
        assertNull(TorBootstrapParser.parse(""))
        assertNull(TorBootstrapParser.parse("NOTICE NO_PROGRESS_HERE"))
    }

    @Test
    fun leakGuard_blocksDotTcp53QuicAndNonDnsUdpWithoutTouchingLanOrPort53() {
        assertEquals(LeakBlockReason.DNS_TCP_BYPASS, LeakGuard.evaluateTcpLeak(53, isLan = false, blockDnsBypass = true))
        assertEquals(LeakBlockReason.DOT_BYPASS, LeakGuard.evaluateTcpLeak(853, isLan = false, blockDnsBypass = true))
        assertEquals(LeakBlockReason.NONE, LeakGuard.evaluateTcpLeak(443, isLan = false, blockDnsBypass = true))
        assertEquals(LeakBlockReason.NONE, LeakGuard.evaluateTcpLeak(853, isLan = true, blockDnsBypass = true))
        assertEquals(LeakBlockReason.NONE, LeakGuard.evaluateTcpLeak(853, isLan = false, blockDnsBypass = false))

        assertEquals(
            LeakBlockReason.QUIC_BYPASS,
            LeakGuard.evaluateUdpLeak(443, isLan = false, blockDnsBypass = true, blockNonDnsUdpForProxy = false),
        )
        assertEquals(
            LeakBlockReason.NON_DNS_UDP_PROXY_LEAK,
            LeakGuard.evaluateUdpLeak(123, isLan = false, blockDnsBypass = false, blockNonDnsUdpForProxy = true),
        )
        assertEquals(
            LeakBlockReason.NONE,
            LeakGuard.evaluateUdpLeak(53, isLan = false, blockDnsBypass = true, blockNonDnsUdpForProxy = true),
        )
        assertEquals(
            LeakBlockReason.NONE,
            LeakGuard.evaluateUdpLeak(443, isLan = true, blockDnsBypass = true, blockNonDnsUdpForProxy = true),
        )
    }

    @Test
    fun dnsLog_recordsNewestFirstBoundsSizeAndCapturesBlockedDohLookups() {
        PrivacyStatusManager.clearDnsLog()
        assertTrue(PrivacyStatusManager.dnsLog.value.isEmpty())

        val resolver = DohDnsResolver(
            dohUrlProvider = { "https://invalid.local/dns-query" },
            domainBlocklistMatcher = DomainBlocklistMatcher(listOf("tracker.test")),
        )
        resolver.resolve(DohDnsResolver.buildTestQuery("api.tracker.test", txId = 0x2222), appName = "Browser")

        val afterBlocked = PrivacyStatusManager.dnsLog.value
        assertEquals(1, afterBlocked.size)
        assertEquals("api.tracker.test", afterBlocked.first().domain)
        assertEquals("Browser", afterBlocked.first().appName)
        assertEquals(DnsQueryOutcome.BLOCKED, afterBlocked.first().outcome)

        repeat(160) { idx ->
            PrivacyStatusManager.recordDnsLog("host$idx.example.com", "App", DnsQueryOutcome.ALLOWED, latencyMs = 15L)
        }
        val capped = PrivacyStatusManager.dnsLog.value
        assertEquals(150, capped.size)
        assertEquals("host159.example.com", capped.first().domain)

        PrivacyStatusManager.clearDnsLog()
        assertTrue(PrivacyStatusManager.dnsLog.value.isEmpty())
    }

    @Test
    fun ipPacketParser_segmentsTcpPayloadWithOffsetAndClampsInvalidBounds() {
        val src = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
        val dst = byteArrayOf(1, 1, 1, 1)
        val fullPayload = ByteArray(3500) { idx -> (idx and 0xFF).toByte() }

        val chunk1 = com.example.vpn.IpPacketParser.buildTcpPacket(
            srcIp = src,
            dstIp = dst,
            srcPort = 443,
            dstPort = 51234,
            seqNum = 100L,
            ackNum = 1L,
            flags = com.example.vpn.IpPacketParser.TCP_ACK or com.example.vpn.IpPacketParser.TCP_PSH,
            payload = fullPayload,
            payloadLength = com.example.vpn.IpPacketParser.MAX_TCP_SEGMENT_PAYLOAD,
            payloadOffset = 0,
        )
        val chunk2 = com.example.vpn.IpPacketParser.buildTcpPacket(
            srcIp = src,
            dstIp = dst,
            srcPort = 443,
            dstPort = 51234,
            seqNum = 100L + com.example.vpn.IpPacketParser.MAX_TCP_SEGMENT_PAYLOAD,
            ackNum = 1L,
            flags = com.example.vpn.IpPacketParser.TCP_ACK or com.example.vpn.IpPacketParser.TCP_PSH,
            payload = fullPayload,
            payloadLength = com.example.vpn.IpPacketParser.MAX_TCP_SEGMENT_PAYLOAD,
            payloadOffset = com.example.vpn.IpPacketParser.MAX_TCP_SEGMENT_PAYLOAD,
        )
        // Both segments must stay well under the 1500-byte TUN MTU
        assertTrue(chunk1.size <= 1500)
        assertTrue(chunk2.size <= 1500)

        val p1 = com.example.vpn.IpPacketParser.parse(chunk1, chunk1.size)!!
        val p2 = com.example.vpn.IpPacketParser.parse(chunk2, chunk2.size)!!
        assertEquals(com.example.vpn.IpPacketParser.MAX_TCP_SEGMENT_PAYLOAD, p1.payloadLength)
        assertArrayEquals(
            fullPayload.copyOfRange(0, com.example.vpn.IpPacketParser.MAX_TCP_SEGMENT_PAYLOAD),
            com.example.vpn.IpPacketParser.copyPayload(chunk1, p1),
        )
        assertArrayEquals(
            fullPayload.copyOfRange(
                com.example.vpn.IpPacketParser.MAX_TCP_SEGMENT_PAYLOAD,
                com.example.vpn.IpPacketParser.MAX_TCP_SEGMENT_PAYLOAD * 2,
            ),
            com.example.vpn.IpPacketParser.copyPayload(chunk2, p2),
        )

        // Mismatched/truncated buffer must safely return empty instead of throwing
        assertEquals(0, com.example.vpn.IpPacketParser.copyPayload(ByteArray(10), p1).size)

        // Oversized payloadLength / payloadOffset must clamp safely without crashing
        val clamped = com.example.vpn.IpPacketParser.buildTcpPacket(
            srcIp = src,
            dstIp = dst,
            srcPort = 443,
            dstPort = 51234,
            seqNum = 1L,
            ackNum = 1L,
            flags = com.example.vpn.IpPacketParser.TCP_ACK,
            payload = ByteArray(10),
            payloadLength = 9999,
            payloadOffset = 50,
        )
        assertEquals(40, clamped.size)
    }
}
