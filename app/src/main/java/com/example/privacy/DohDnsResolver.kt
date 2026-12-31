package com.example.privacy

import android.net.Network
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection

data class DohTestResult(
    val success: Boolean,
    val latencyMs: Long,
    val message: String,
)

/**
 * Pure Kotlin RFC 8484 DNS-over-HTTPS (DoH) resolver with a bounded TTL-aware cache.
 * Runs over TLS directly via [activeNetworkProvider] so encrypted DNS queries never loop
 * back through the local VPN TUN interface.
 */
class DohDnsResolver(
    private val dohUrlProvider: () -> String,
    private val activeNetworkProvider: () -> Network? = { null },
    private val domainBlocklistMatcher: DomainBlocklistMatcher = DomainBlocklistMatcher(emptyList()),
    private val connectTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
) {
    private data class CacheEntry(
        val body: ByteArray,
        val expiresAtMs: Long,
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    fun resolve(queryPacket: ByteArray, appName: String = ""): ByteArray? {
        if (queryPacket.size < DNS_HEADER_SIZE) return null

        val queriedDomain = extractQueriedDomain(queryPacket)

        // Block matching domains immediately with NXDOMAIN before touching cache or network
        if (!domainBlocklistMatcher.isEmpty && domainBlocklistMatcher.isBlocked(queriedDomain)) {
            PrivacyStatusManager.recordDnsBlocked()
            if (queriedDomain != null) {
                PrivacyStatusManager.recordDnsLog(
                    domain = queriedDomain,
                    appName = appName,
                    outcome = DnsQueryOutcome.BLOCKED,
                    latencyMs = 0L,
                )
            }
            return buildErrorResponse(queryPacket, RCODE_NXDOMAIN)
        }

        val urlString = dohUrlProvider().trim()
        if (PrivacyValidators.validateDohUrl(urlString) != null) return null

        val txId0 = queryPacket[0]
        val txId1 = queryPacket[1]
        val cacheKey = buildCacheKey(urlString, queryPacket)
        val now = System.currentTimeMillis()

        if (cacheKey != null) {
            cache[cacheKey]?.let { entry ->
                if (entry.expiresAtMs > now && entry.body.size >= DNS_HEADER_SIZE) {
                    val reply = entry.body.copyOf()
                    reply[0] = txId0
                    reply[1] = txId1
                    PrivacyStatusManager.recordDnsSuccess(latencyMs = 0L, cacheHit = true)
                    if (queriedDomain != null) {
                        PrivacyStatusManager.recordDnsLog(
                            domain = queriedDomain,
                            appName = appName,
                            outcome = DnsQueryOutcome.CACHED,
                            latencyMs = 0L,
                        )
                    }
                    return reply
                } else {
                    cache.remove(cacheKey)
                }
            }
        }

        // RFC 8484 recommends zeroing transaction ID in HTTP requests for cache friendliness
        val requestBody = queryPacket.copyOf()
        requestBody[0] = 0
        requestBody[1] = 0

        val startedMs = System.currentTimeMillis()
        val responseBody = executeDohPost(urlString, requestBody)
        val latencyMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)

        if (responseBody == null || responseBody.size < DNS_HEADER_SIZE) {
            PrivacyStatusManager.recordDnsError()
            if (queriedDomain != null) {
                PrivacyStatusManager.recordDnsLog(
                    domain = queriedDomain,
                    appName = appName,
                    outcome = DnsQueryOutcome.ERROR,
                    latencyMs = latencyMs,
                )
            }
            return null
        }

        if (cacheKey != null) {
            val ttlSec = extractMinTtlSeconds(responseBody).coerceIn(MIN_CACHE_TTL_SEC, MAX_CACHE_TTL_SEC)
            if (cache.size >= MAX_CACHE_ENTRIES) {
                pruneExpiredOrOverflow(now)
            }
            cache[cacheKey] = CacheEntry(
                body = responseBody.copyOf(),
                expiresAtMs = now + (ttlSec * 1000L),
            )
        }

        val reply = responseBody.copyOf()
        reply[0] = txId0
        reply[1] = txId1
        PrivacyStatusManager.recordDnsSuccess(latencyMs = latencyMs, cacheHit = false)
        if (queriedDomain != null) {
            PrivacyStatusManager.recordDnsLog(
                domain = queriedDomain,
                appName = appName,
                outcome = DnsQueryOutcome.ALLOWED,
                latencyMs = latencyMs,
            )
        }
        return reply
    }

    fun clearCache() {
        cache.clear()
    }

    fun testResolver(dohUrl: String, domain: String = "example.com"): DohTestResult {
        val validationError = PrivacyValidators.validateDohUrl(dohUrl)
        if (validationError != null) {
            return DohTestResult(success = false, latencyMs = 0L, message = validationError)
        }
        val query = buildTestQuery(domain)
        val startedMs = System.currentTimeMillis()
        val response = executeDohPost(dohUrl.trim(), query)
        val latencyMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
        if (response == null || response.size < DNS_HEADER_SIZE) {
            return DohTestResult(
                success = false,
                latencyMs = latencyMs,
                message = "No valid DNS response from resolver (${latencyMs} ms).",
            )
        }
        val summary = parseDnsResponseSummary(response)
        return DohTestResult(
            success = summary.rcode == 0,
            latencyMs = latencyMs,
            message = if (summary.rcode == 0) {
                "Verified over HTTPS · ${summary.answerCount} answer${if (summary.answerCount == 1) "" else "s"} in ${latencyMs} ms"
            } else {
                "Resolver returned RCODE ${summary.rcode} in ${latencyMs} ms"
            },
        )
    }

    private fun executeDohPost(urlString: String, dnsPayload: ByteArray): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            val activeNet = activeNetworkProvider()
            val opened = if (activeNet != null) {
                runCatching { activeNet.openConnection(url) }.getOrNull() ?: url.openConnection()
            } else {
                url.openConnection()
            }
            connection = (opened as? HttpsURLConnection) ?: return null
            connection.requestMethod = "POST"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.doInput = true
            connection.doOutput = true
            connection.useCaches = false
            connection.setRequestProperty("Content-Type", DOH_MEDIA_TYPE)
            connection.setRequestProperty("Accept", DOH_MEDIA_TYPE)
            connection.setFixedLengthStreamingMode(dnsPayload.size)
            connection.outputStream.use { out ->
                out.write(dnsPayload)
                out.flush()
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                runCatching { connection.errorStream?.close() }
                return null
            }
            connection.inputStream.use { input ->
                val out = ByteArrayOutputStream(512)
                val buf = ByteArray(1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_DNS_RESPONSE_BYTES) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun pruneExpiredOrOverflow(nowMs: Long) {
        cache.entries.removeIf { it.value.expiresAtMs <= nowMs }
        if (cache.size >= MAX_CACHE_ENTRIES) {
            val toDrop = cache.keys.take(MAX_CACHE_ENTRIES / 4)
            toDrop.forEach { cache.remove(it) }
        }
    }

    companion object {
        const val DNS_PORT = 53
        const val RCODE_SERVFAIL = 2
        const val RCODE_NXDOMAIN = 3
        private const val DOH_MEDIA_TYPE = "application/dns-message"
        private const val DNS_HEADER_SIZE = 12
        private const val MAX_DNS_RESPONSE_BYTES = 4096
        private const val DEFAULT_TIMEOUT_MS = 4_000
        private const val MIN_CACHE_TTL_SEC = 10L
        private const val MAX_CACHE_TTL_SEC = 300L
        private const val MAX_CACHE_ENTRIES = 256

        data class DnsResponseSummary(
            val rcode: Int,
            val questionCount: Int,
            val answerCount: Int,
        )

        /**
         * Builds a standard DNS wire-format A-record query with recursion desired (RD=1).
         */
        fun buildTestQuery(domain: String, txId: Int = 0x1234): ByteArray {
            val out = ByteArrayOutputStream(64)
            // Header: ID, Flags (RD=1), QDCOUNT=1, AN/NS/AR=0
            out.write((txId ushr 8) and 0xFF)
            out.write(txId and 0xFF)
            out.write(0x01)
            out.write(0x00)
            out.write(0x00)
            out.write(0x01)
            repeat(6) { out.write(0x00) }
            val labels = domain.trim().trimEnd('.').lowercase(Locale.US).split('.')
            for (label in labels) {
                val bytes = label.toByteArray(Charsets.US_ASCII)
                if (bytes.isEmpty() || bytes.size > 63) continue
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0x00)
            // QTYPE = A (1), QCLASS = IN (1)
            out.write(0x00)
            out.write(0x01)
            out.write(0x00)
            out.write(0x01)
            return out.toByteArray()
        }

        fun extractQueriedDomain(queryPacket: ByteArray): String? {
            if (queryPacket.size < DNS_HEADER_SIZE + 5) return null
            val qdCount = ((queryPacket[4].toInt() and 0xFF) shl 8) or (queryPacket[5].toInt() and 0xFF)
            if (qdCount < 1) return null
            var offset = DNS_HEADER_SIZE
            val labels = ArrayList<String>(4)
            var jumps = 0
            while (offset < queryPacket.size && jumps < 64) {
                val len = queryPacket[offset].toInt() and 0xFF
                if (len == 0) {
                    return if (labels.isEmpty()) null else labels.joinToString(".")
                }
                if ((len and 0xC0) == 0xC0) {
                    if (offset + 1 >= queryPacket.size) return null
                    offset = ((len and 0x3F) shl 8) or (queryPacket[offset + 1].toInt() and 0xFF)
                    jumps++
                    continue
                }
                if (offset + 1 + len > queryPacket.size) return null
                labels.add(String(queryPacket, offset + 1, len, Charsets.US_ASCII).lowercase(Locale.US))
                offset += 1 + len
                jumps++
            }
            return null
        }

        /**
         * Builds an RFC 1035 DNS error response (e.g. NXDOMAIN=3 or SERVFAIL=2) preserving the
         * transaction ID and question section so clients fail immediately without hanging.
         */
        fun buildErrorResponse(queryPacket: ByteArray, rcode: Int): ByteArray? {
            if (queryPacket.size < DNS_HEADER_SIZE) return null
            val qdCount = ((queryPacket[4].toInt() and 0xFF) shl 8) or (queryPacket[5].toInt() and 0xFF)
            var qEnd = DNS_HEADER_SIZE
            repeat(qdCount) {
                qEnd = skipDnsName(queryPacket, qEnd) ?: return null
                qEnd += 4
                if (qEnd > queryPacket.size) return null
            }
            val resp = queryPacket.copyOfRange(0, qEnd)
            val rd = queryPacket[2].toInt() and 0x01
            resp[2] = (0x80 or rd).toByte() // QR=1, preserve RD
            resp[3] = (0x80 or (rcode and 0x0F)).toByte() // RA=1, RCODE
            resp[6] = 0; resp[7] = 0 // ANCOUNT = 0
            resp[8] = 0; resp[9] = 0 // NSCOUNT = 0
            resp[10] = 0; resp[11] = 0 // ARCOUNT = 0
            return resp
        }

        fun parseDnsResponseSummary(packet: ByteArray): DnsResponseSummary {
            if (packet.size < DNS_HEADER_SIZE) {
                return DnsResponseSummary(rcode = -1, questionCount = 0, answerCount = 0)
            }
            val rcode = packet[3].toInt() and 0x0F
            val qdCount = ((packet[4].toInt() and 0xFF) shl 8) or (packet[5].toInt() and 0xFF)
            val anCount = ((packet[6].toInt() and 0xFF) shl 8) or (packet[7].toInt() and 0xFF)
            return DnsResponseSummary(rcode = rcode, questionCount = qdCount, answerCount = anCount)
        }

        fun buildCacheKey(url: String, queryPacket: ByteArray): String? {
            if (queryPacket.size < DNS_HEADER_SIZE + 5) return null
            val qdCount = ((queryPacket[4].toInt() and 0xFF) shl 8) or (queryPacket[5].toInt() and 0xFF)
            if (qdCount != 1) return null
            val end = skipDnsName(queryPacket, DNS_HEADER_SIZE) ?: return null
            if (end + 4 > queryPacket.size) return null
            val sb = StringBuilder(queryPacket.size * 2)
            sb.append(url).append('|')
            for (i in DNS_HEADER_SIZE until (end + 4)) {
                val b = queryPacket[i].toInt() and 0xFF
                sb.append(HEX_CHARS[b ushr 4])
                sb.append(HEX_CHARS[b and 0x0F])
            }
            return sb.toString()
        }

        fun extractMinTtlSeconds(response: ByteArray): Long {
            if (response.size < DNS_HEADER_SIZE) return MIN_CACHE_TTL_SEC
            val qdCount = ((response[4].toInt() and 0xFF) shl 8) or (response[5].toInt() and 0xFF)
            val anCount = ((response[6].toInt() and 0xFF) shl 8) or (response[7].toInt() and 0xFF)
            if (anCount == 0) return MIN_CACHE_TTL_SEC

            var offset = DNS_HEADER_SIZE
            repeat(qdCount) {
                offset = skipDnsName(response, offset) ?: return MIN_CACHE_TTL_SEC
                offset += 4
                if (offset > response.size) return MIN_CACHE_TTL_SEC
            }

            var minTtl = Long.MAX_VALUE
            repeat(anCount) {
                offset = skipDnsName(response, offset) ?: return if (minTtl == Long.MAX_VALUE) MIN_CACHE_TTL_SEC else minTtl
                if (offset + 10 > response.size) return if (minTtl == Long.MAX_VALUE) MIN_CACHE_TTL_SEC else minTtl
                val ttl = ((response[offset + 4].toLong() and 0xFFL) shl 24) or
                    ((response[offset + 5].toLong() and 0xFFL) shl 16) or
                    ((response[offset + 6].toLong() and 0xFFL) shl 8) or
                    (response[offset + 7].toLong() and 0xFFL)
                val rdLen = ((response[offset + 8].toInt() and 0xFF) shl 8) or (response[offset + 9].toInt() and 0xFF)
                if (ttl < minTtl) minTtl = ttl
                offset += 10 + rdLen
                if (offset > response.size) return if (minTtl == Long.MAX_VALUE) MIN_CACHE_TTL_SEC else minTtl
            }
            return if (minTtl == Long.MAX_VALUE) MIN_CACHE_TTL_SEC else minTtl
        }

        private fun skipDnsName(packet: ByteArray, startOffset: Int): Int? {
            if (startOffset < 0) return null
            var offset = startOffset
            var jumps = 0
            while (offset < packet.size && jumps < 64) {
                val len = packet[offset].toInt() and 0xFF
                if (len == 0) return offset + 1
                if ((len and 0xC0) == 0xC0) {
                    return if (offset + 2 <= packet.size) offset + 2 else null
                }
                if (len > 63 || offset + 1 + len > packet.size) return null
                offset += 1 + len
                jumps++
            }
            return null
        }

        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}
