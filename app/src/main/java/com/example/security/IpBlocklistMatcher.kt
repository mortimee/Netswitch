package com.example.security

import java.net.InetAddress

/**
 * Pure Kotlin IPv4/IPv6 address and CIDR prefix blocklist matcher.
 * Supports exact IPs (e.g. "1.2.3.4", "2001:db8::1") and CIDR ranges
 * (e.g. "104.16.0.0/12", "2606:4700::/32").
 */
class IpBlocklistMatcher(entries: Collection<String>) {
    private data class CidrRule(
        val networkBytes: ByteArray,
        val prefixLength: Int,
    ) {
        fun matches(candidate: ByteArray): Boolean {
            if (candidate.size != networkBytes.size) return false
            val fullBytes = prefixLength / 8
            for (i in 0 until fullBytes) {
                if (candidate[i] != networkBytes[i]) return false
            }
            val remBits = prefixLength % 8
            if (remBits > 0) {
                val mask = (0xFF shl (8 - remBits)) and 0xFF
                if ((candidate[fullBytes].toInt() and mask) != (networkBytes[fullBytes].toInt() and mask)) {
                    return false
                }
            }
            return true
        }
    }

    private val rules: List<CidrRule> = entries.mapNotNull(::parseRule)

    val size: Int get() = rules.size

    fun isEmpty(): Boolean = rules.isEmpty()

    fun isBlocked(ipBytes: ByteArray): Boolean {
        if (rules.isEmpty()) return false
        for (rule in rules) {
            if (rule.matches(ipBytes)) return true
        }
        return false
    }

    fun isBlocked(ipLiteral: String): Boolean {
        val bytes = parseLiteralIp(ipLiteral) ?: return false
        return isBlocked(bytes)
    }

    companion object {
        fun normalizeEntry(raw: String): String? {
            val cleaned = raw.trim().lowercase()
            if (cleaned.isEmpty()) return null
            val parsed = parseRule(cleaned) ?: return null
            val maxPrefix = parsed.networkBytes.size * 8
            val canonicalIp = formatIp(parsed.networkBytes)
            return if (parsed.prefixLength == maxPrefix) {
                canonicalIp
            } else {
                "$canonicalIp/${parsed.prefixLength}"
            }
        }

        fun normalizeEntries(rawEntries: Collection<String>): List<String> =
            rawEntries.mapNotNull(::normalizeEntry)
                .distinct()
                .sorted()

        fun isValidEntry(raw: String): Boolean = parseRule(raw.trim()) != null

        private fun parseRule(raw: String): CidrRule? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val slashIdx = trimmed.indexOf('/')
            val ipPart = if (slashIdx >= 0) trimmed.substring(0, slashIdx).trim() else trimmed
            val bytes = parseLiteralIp(ipPart) ?: return null
            val maxPrefix = bytes.size * 8
            val prefixLen = if (slashIdx >= 0) {
                val prefixStr = trimmed.substring(slashIdx + 1).trim()
                val parsedPrefix = prefixStr.toIntOrNull() ?: return null
                if (parsedPrefix !in 0..maxPrefix) return null
                parsedPrefix
            } else {
                maxPrefix
            }
            return CidrRule(maskBytes(bytes, prefixLen), prefixLen)
        }

        private fun maskBytes(source: ByteArray, prefixLength: Int): ByteArray {
            val out = source.copyOf()
            val fullBytes = prefixLength / 8
            val remBits = prefixLength % 8
            if (fullBytes < out.size) {
                if (remBits > 0) {
                    val mask = (0xFF shl (8 - remBits)) and 0xFF
                    out[fullBytes] = (out[fullBytes].toInt() and mask).toByte()
                    for (i in (fullBytes + 1) until out.size) out[i] = 0
                } else {
                    for (i in fullBytes until out.size) out[i] = 0
                }
            }
            return out
        }

        private fun formatIp(bytes: ByteArray): String {
            if (bytes.size == 16) {
                val groups = IntArray(8) { i ->
                    ((bytes[i * 2].toInt() and 0xFF) shl 8) or (bytes[i * 2 + 1].toInt() and 0xFF)
                }
                var bestStart = -1
                var bestLen = 0
                var curStart = -1
                var curLen = 0
                for (i in groups.indices) {
                    if (groups[i] == 0) {
                        if (curStart == -1) curStart = i
                        curLen++
                        if (curLen > bestLen) {
                            bestStart = curStart
                            bestLen = curLen
                        }
                    } else {
                        curStart = -1
                        curLen = 0
                    }
                }
                if (bestLen < 2) {
                    return groups.joinToString(":") { it.toString(16) }
                }
                val before = groups.take(bestStart).joinToString(":") { it.toString(16) }
                val after = groups.drop(bestStart + bestLen).joinToString(":") { it.toString(16) }
                return when {
                    before.isEmpty() && after.isEmpty() -> "::"
                    before.isEmpty() -> "::$after"
                    after.isEmpty() -> "$before::"
                    else -> "$before::$after"
                }
            }
            return runCatching { InetAddress.getByAddress(bytes).hostAddress.orEmpty() }
                .getOrDefault("")
                .substringBefore('%')
        }

        /**
         * Parses literal IPv4 or IPv6 addresses without performing DNS lookups.
         */
        private fun parseLiteralIp(text: String): ByteArray? {
            if (text.isEmpty()) return null
            val stripped = text.trim().removePrefix("[").removeSuffix("]").substringBefore('%')
            if (stripped.isEmpty()) return null
            return if (stripped.contains(':')) {
                parseIpv6Literal(stripped)
            } else {
                parseIpv4Literal(stripped)
            }
        }

        private fun parseIpv4Literal(text: String): ByteArray? {
            val parts = text.split('.')
            if (parts.size != 4) return null
            val out = ByteArray(4)
            for (i in 0 until 4) {
                val part = parts[i]
                if (part.isEmpty() || !part.all(Char::isDigit)) return null
                val value = part.toIntOrNull() ?: return null
                if (value !in 0..255) return null
                out[i] = value.toByte()
            }
            return out
        }

        private fun parseIpv6Literal(text: String): ByteArray? {
            // Only allow hex digits, colons, and dots (for IPv4-mapped IPv6)
            if (!text.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
                return null
            }
            // Reject triple colons or multiple :: compressions
            if (text.contains(":::")) return null
            val doubleColonCount = text.split("::").size - 1
            if (doubleColonCount > 1) return null
            return runCatching {
                val addr = InetAddress.getByName(text).address
                if (addr.size == 16) addr else null
            }.getOrNull()
        }
    }
}
