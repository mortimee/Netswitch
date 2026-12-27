package com.example

import com.example.data.AppRuleEntity
import com.example.data.DeviceNetworkState
import com.example.data.NetworkMode
import com.example.privacy.DohDnsResolver
import com.example.privacy.PrivacyValidators
import com.example.privacy.Socks5ProxyClient
import com.example.vpn.CaptureDisposition
import com.example.vpn.VpnStatusManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
}
