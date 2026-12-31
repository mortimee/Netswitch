package com.example.data

/**
 * Portable, versioned snapshot of NetSwitch firewall rules and standby settings.
 * Passwords and auth state are intentionally excluded so backups remain safe to store.
 */
data class RulesBackupSettings(
    val isWhitelistMode: Boolean = false,
    val blockUnlistedSystemOnMobile: Boolean = true,
    val kgAgentHardBlockEnabled: Boolean = true,
    val autoRestartOnBootEnabled: Boolean = true,
    val kgAgentDailyLimitBytes: Long = 0L,
    val screenOffLockdownEnabled: Boolean = false,
    val autoBlockNewAppsEnabled: Boolean = true,
)

data class RulesBackupPrivacySettings(
    val torEnabled: Boolean = false,
    val dnsEnabled: Boolean = false,
    val i2pEnabled: Boolean = false,
    val dnsProviderId: String = "cloudflare",
    val customDohUrl: String = "",
    val dnsStrictMode: Boolean = false,
    val proxyStrictMode: Boolean = false,
    val blockLeakBypasses: Boolean = true,
    val blockedDomains: List<String> = emptyList(),
    val torUseBuiltIn: Boolean = true,
    val torHost: String = "127.0.0.1",
    val torPort: Int = 9050,
    val i2pHost: String = "127.0.0.1",
    val i2pPort: Int = 4447,
)

data class RulesBackupPayload(
    val version: Int = RulesBackupManager.CURRENT_VERSION,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val settings: RulesBackupSettings = RulesBackupSettings(),
    val customHardBlockedPackages: List<String> = emptyList(),
    val blockedIpEntries: List<String> = emptyList(),
    val panicFreezeExcludedPackages: List<String> = emptyList(),
    val rules: List<AppRuleEntity> = emptyList(),
    val privacy: RulesBackupPrivacySettings? = null,
)

/**
 * Pure Kotlin JSON encoder/decoder for [RulesBackupPayload] with strict validation
 * and zero Android framework dependencies so it runs cleanly in JVM unit tests.
 */
object RulesBackupManager {
    const val FORMAT_ID = "netswitch_rules_backup"
    const val CURRENT_VERSION = 1
    const val MAX_BACKUP_BYTES = 5 * 1024 * 1024

    fun encode(payload: RulesBackupPayload): String {
        val sb = StringBuilder(2048)
        sb.append("{\n")
        sb.append("  \"format\": \"").append(escapeJson(FORMAT_ID)).append("\",\n")
        sb.append("  \"version\": ").append(payload.version).append(",\n")
        sb.append("  \"exportedAtMs\": ").append(payload.exportedAtMs).append(",\n")

        sb.append("  \"settings\": {\n")
        sb.append("    \"isWhitelistMode\": ").append(payload.settings.isWhitelistMode).append(",\n")
        sb.append("    \"blockUnlistedSystemOnMobile\": ").append(payload.settings.blockUnlistedSystemOnMobile).append(",\n")
        sb.append("    \"kgAgentHardBlockEnabled\": ").append(payload.settings.kgAgentHardBlockEnabled).append(",\n")
        sb.append("    \"autoRestartOnBootEnabled\": ").append(payload.settings.autoRestartOnBootEnabled).append(",\n")
        sb.append("    \"kgAgentDailyLimitBytes\": ").append(payload.settings.kgAgentDailyLimitBytes).append(",\n")
        sb.append("    \"screenOffLockdownEnabled\": ").append(payload.settings.screenOffLockdownEnabled).append(",\n")
        sb.append("    \"autoBlockNewAppsEnabled\": ").append(payload.settings.autoBlockNewAppsEnabled).append("\n")
        sb.append("  },\n")

        val uniqueCustom = payload.customHardBlockedPackages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }

        sb.append("  \"customHardBlockedPackages\": [")
        if (uniqueCustom.isNotEmpty()) {
            sb.append("\n")
            uniqueCustom.forEachIndexed { idx, pkg ->
                sb.append("    \"").append(escapeJson(pkg)).append("\"")
                if (idx < uniqueCustom.lastIndex) sb.append(",")
                sb.append("\n")
            }
            sb.append("  ")
        }
        sb.append("],\n")

        val uniqueIps = payload.blockedIpEntries
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()

        sb.append("  \"blockedIpEntries\": [")
        if (uniqueIps.isNotEmpty()) {
            sb.append("\n")
            uniqueIps.forEachIndexed { idx, entry ->
                sb.append("    \"").append(escapeJson(entry)).append("\"")
                if (idx < uniqueIps.lastIndex) sb.append(",")
                sb.append("\n")
            }
            sb.append("  ")
        }
        sb.append("],\n")

        val uniquePanicExcluded = payload.panicFreezeExcludedPackages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }

        sb.append("  \"panicFreezeExcludedPackages\": [")
        if (uniquePanicExcluded.isNotEmpty()) {
            sb.append("\n")
            uniquePanicExcluded.forEachIndexed { idx, pkg ->
                sb.append("    \"").append(escapeJson(pkg)).append("\"")
                if (idx < uniquePanicExcluded.lastIndex) sb.append(",")
                sb.append("\n")
            }
            sb.append("  ")
        }
        sb.append("],\n")

        val sortedRules = payload.rules
            .filter { it.packageName.isNotBlank() }
            .sortedBy { it.packageName.lowercase() }

        sb.append("  \"rules\": [")
        if (sortedRules.isNotEmpty()) {
            sb.append("\n")
            sortedRules.forEachIndexed { idx, rule ->
                sb.append("    {\n")
                sb.append("      \"packageName\": \"").append(escapeJson(rule.packageName.trim())).append("\",\n")
                sb.append("      \"appName\": \"").append(escapeJson(rule.appName)).append("\",\n")
                sb.append("      \"mode\": \"").append(escapeJson(rule.networkMode.storageKey)).append("\",\n")
                sb.append("      \"isPinned\": ").append(rule.isPinned).append(",\n")
                sb.append("      \"updatedAt\": ").append(rule.updatedAt).append(",\n")
                sb.append("      \"uid\": ").append(rule.uid).append(",\n")
                sb.append("      \"allowLan\": ").append(rule.allowLan).append(",\n")
                sb.append("      \"allowWifi\": ").append(rule.allowWifi).append(",\n")
                sb.append("      \"allowData\": ").append(rule.allowData).append(",\n")
                sb.append("      \"bypassVpn\": ").append(rule.bypassVpn).append("\n")
                sb.append("    }")
                if (idx < sortedRules.lastIndex) sb.append(",")
                sb.append("\n")
            }
            sb.append("  ")
        }
        sb.append("]")
        val p = payload.privacy
        if (p != null) {
            sb.append(",\n  \"privacy\": {\n")
            sb.append("    \"torEnabled\": ").append(p.torEnabled).append(",\n")
            sb.append("    \"dnsEnabled\": ").append(p.dnsEnabled).append(",\n")
            sb.append("    \"i2pEnabled\": ").append(p.i2pEnabled).append(",\n")
            sb.append("    \"dnsProviderId\": \"").append(escapeJson(p.dnsProviderId)).append("\",\n")
            sb.append("    \"customDohUrl\": \"").append(escapeJson(p.customDohUrl)).append("\",\n")
            sb.append("    \"dnsStrictMode\": ").append(p.dnsStrictMode).append(",\n")
            sb.append("    \"proxyStrictMode\": ").append(p.proxyStrictMode).append(",\n")
            sb.append("    \"blockLeakBypasses\": ").append(p.blockLeakBypasses).append(",\n")
            sb.append("    \"torUseBuiltIn\": ").append(p.torUseBuiltIn).append(",\n")
            sb.append("    \"torHost\": \"").append(escapeJson(p.torHost)).append("\",\n")
            sb.append("    \"torPort\": ").append(p.torPort).append(",\n")
            sb.append("    \"i2pHost\": \"").append(escapeJson(p.i2pHost)).append("\",\n")
            sb.append("    \"i2pPort\": ").append(p.i2pPort).append(",\n")
            val uniqueDomains = p.blockedDomains
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
            sb.append("    \"blockedDomains\": [")
            if (uniqueDomains.isNotEmpty()) {
                sb.append("\n")
                uniqueDomains.forEachIndexed { idx, domain ->
                    sb.append("      \"").append(escapeJson(domain)).append("\"")
                    if (idx < uniqueDomains.lastIndex) sb.append(",")
                    sb.append("\n")
                }
                sb.append("    ")
            }
            sb.append("]\n")
            sb.append("  }\n")
        } else {
            sb.append("\n")
        }
        sb.append("}\n")
        return sb.toString()
    }

    fun decode(json: String): Result<RulesBackupPayload> = runCatching {
        if (json.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
            throw IllegalArgumentException("Backup file is too large (max 5 MB).")
        }
        val root = MiniJsonParser(json).parseRootObject()

        val format = root["format"] as? String
            ?: throw IllegalArgumentException("Invalid backup file: missing format identifier.")
        if (format != FORMAT_ID) {
            throw IllegalArgumentException("Unsupported backup format: $format.")
        }

        val version = (root["version"] as? Number)?.toInt()
            ?: throw IllegalArgumentException("Invalid backup file: missing version.")
        if (version < 1 || version > CURRENT_VERSION) {
            throw IllegalArgumentException("Unsupported backup version: $version.")
        }

        val exportedAtMs = (root["exportedAtMs"] as? Number)?.toLong() ?: System.currentTimeMillis()

        @Suppress("UNCHECKED_CAST")
        val settingsObj = root["settings"] as? Map<String, Any?> ?: emptyMap()
        val settings = RulesBackupSettings(
            isWhitelistMode = settingsObj["isWhitelistMode"] as? Boolean ?: false,
            blockUnlistedSystemOnMobile = settingsObj["blockUnlistedSystemOnMobile"] as? Boolean ?: true,
            kgAgentHardBlockEnabled = settingsObj["kgAgentHardBlockEnabled"] as? Boolean ?: true,
            autoRestartOnBootEnabled = settingsObj["autoRestartOnBootEnabled"] as? Boolean ?: true,
            kgAgentDailyLimitBytes = ((settingsObj["kgAgentDailyLimitBytes"] as? Number)?.toLong() ?: 0L)
                .coerceAtLeast(0L),
            screenOffLockdownEnabled = settingsObj["screenOffLockdownEnabled"] as? Boolean ?: false,
            autoBlockNewAppsEnabled = settingsObj["autoBlockNewAppsEnabled"] as? Boolean ?: true,
        )

        val customRaw = root["customHardBlockedPackages"] as? List<*> ?: emptyList<Any?>()
        val customPackages = customRaw
            .mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
            .distinctBy { it.lowercase() }

        val ipRaw = root["blockedIpEntries"] as? List<*> ?: emptyList<Any?>()
        val blockedIps = ipRaw
            .mapNotNull { (it as? String)?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }
            .distinct()

        val panicExcludedRaw = root["panicFreezeExcludedPackages"] as? List<*> ?: emptyList<Any?>()
        val panicFreezeExcluded = panicExcludedRaw
            .mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
            .distinctBy { it.lowercase() }

        val rulesRaw = root["rules"] as? List<*> ?: emptyList<Any?>()
        val seenPkgs = HashSet<String>()
        val rules = ArrayList<AppRuleEntity>(rulesRaw.size)
        for (entry in rulesRaw) {
            @Suppress("UNCHECKED_CAST")
            val obj = entry as? Map<String, Any?>
                ?: throw IllegalArgumentException("Invalid backup file: rule entry is malformed.")
            val pkg = (obj["packageName"] as? String)
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it.none { ch -> ch.code < 0x20 || ch == '/' || ch == '\\' } }
                .orEmpty()
            if (pkg.isEmpty() || !seenPkgs.add(pkg)) continue

            val modeKey = (obj["mode"] as? String)?.let { NetworkMode.fromKey(it).storageKey }
                ?: NetworkMode.AUTO.storageKey
            val parsedMode = NetworkMode.fromKey(modeKey)
            val (defaultWifi, defaultData, defaultBypass) = AppRuleEntity.flagsForMode(parsedMode)
            val allowLan = obj["allowLan"] as? Boolean ?: (parsedMode != NetworkMode.BLOCKED)
            val allowWifi = obj["allowWifi"] as? Boolean ?: defaultWifi
            val allowData = obj["allowData"] as? Boolean ?: defaultData
            val bypassVpn = obj["bypassVpn"] as? Boolean ?: defaultBypass
            val appName = (obj["appName"] as? String)?.takeIf { it.isNotBlank() } ?: pkg
            val isPinned = obj["isPinned"] as? Boolean ?: false
            val updatedAt = (obj["updatedAt"] as? Number)?.toLong() ?: exportedAtMs
            val uid = (obj["uid"] as? Number)?.toInt() ?: -1

            rules.add(
                AppRuleEntity(
                    packageName = pkg,
                    appName = appName,
                    mode = AppRuleEntity.computeMode(allowWifi, allowData, bypassVpn).storageKey,
                    isPinned = isPinned,
                    updatedAt = updatedAt,
                    uid = uid,
                    allowLan = allowLan,
                    allowWifi = allowWifi,
                    allowData = allowData,
                    bypassVpn = bypassVpn,
                ),
            )
        }

        @Suppress("UNCHECKED_CAST")
        val privacyObj = root["privacy"] as? Map<String, Any?>
        val privacy = privacyObj?.let { p ->
            val domainsRaw = p["blockedDomains"] as? List<*> ?: emptyList<Any?>()
            val rawCustomDoh = (p["customDohUrl"] as? String)?.trim().orEmpty()
            val safeCustomDoh = if (rawCustomDoh.isEmpty()) {
                ""
            } else {
                val parsedUri = runCatching { java.net.URI(rawCustomDoh) }.getOrNull()
                if (parsedUri != null && parsedUri.scheme.equals("https", ignoreCase = true) && !parsedUri.host.isNullOrBlank()) {
                    rawCustomDoh
                } else {
                    ""
                }
            }
            val safeTorHost = (p["torHost"] as? String)?.trim()?.takeIf { it.isNotEmpty() && !it.any(Char::isWhitespace) }
                ?: "127.0.0.1"
            val safeI2pHost = (p["i2pHost"] as? String)?.trim()?.takeIf { it.isNotEmpty() && !it.any(Char::isWhitespace) }
                ?: "127.0.0.1"
            RulesBackupPrivacySettings(
                torEnabled = p["torEnabled"] as? Boolean ?: false,
                dnsEnabled = p["dnsEnabled"] as? Boolean ?: false,
                i2pEnabled = p["i2pEnabled"] as? Boolean ?: false,
                dnsProviderId = (p["dnsProviderId"] as? String)?.ifBlank { "cloudflare" } ?: "cloudflare",
                customDohUrl = safeCustomDoh,
                dnsStrictMode = p["dnsStrictMode"] as? Boolean ?: false,
                proxyStrictMode = p["proxyStrictMode"] as? Boolean ?: false,
                blockLeakBypasses = p["blockLeakBypasses"] as? Boolean ?: true,
                blockedDomains = domainsRaw
                    .mapNotNull { (it as? String)?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }
                    .distinct(),
                torUseBuiltIn = p["torUseBuiltIn"] as? Boolean ?: true,
                torHost = safeTorHost,
                torPort = ((p["torPort"] as? Number)?.toInt() ?: 9050).coerceIn(1, 65535),
                i2pHost = safeI2pHost,
                i2pPort = ((p["i2pPort"] as? Number)?.toInt() ?: 4447).coerceIn(1, 65535),
            )
        }

        RulesBackupPayload(
            version = version,
            exportedAtMs = exportedAtMs,
            settings = settings,
            customHardBlockedPackages = customPackages,
            blockedIpEntries = blockedIps,
            panicFreezeExcludedPackages = panicFreezeExcluded,
            rules = rules,
            privacy = privacy,
        )
    }

    private fun escapeJson(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format("\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        return sb.toString()
    }

    /**
     * Minimal RFC 8259 recursive-descent JSON parser for backup files.
     */
    private class MiniJsonParser(private val input: String) {
        private var pos = 0
        private var depth = 0

        fun parseRootObject(): Map<String, Any?> {
            skipWhitespace()
            val result = parseObject()
            skipWhitespace()
            if (pos != input.length) {
                throw IllegalArgumentException("Unexpected trailing data at position $pos.")
            }
            return result
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= input.length) throw IllegalArgumentException("Unexpected end of JSON input.")
            return when (input[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected character '${input[pos]}' at position $pos.")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            if (++depth > MAX_NESTING_DEPTH) {
                throw IllegalArgumentException("Invalid backup file: nesting depth exceeded.")
            }
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                depth--
                return map
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') {
                    throw IllegalArgumentException("Expected string key at position $pos.")
                }
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        depth--
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at position $pos.")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            if (++depth > MAX_NESTING_DEPTH) {
                throw IllegalArgumentException("Invalid backup file: nesting depth exceeded.")
            }
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                depth--
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        depth--
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at position $pos.")
                }
            }
        }

        private companion object {
            const val MAX_NESTING_DEPTH = 32
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= input.length) {
                            throw IllegalArgumentException("Unterminated escape sequence.")
                        }
                        val esc = input[pos++]
                        when (esc) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > input.length) {
                                    throw IllegalArgumentException("Incomplete unicode escape at position $pos.")
                                }
                                val hex = input.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid unicode escape '\\u$hex'.")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape character '\\$esc'.")
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) {
                            throw IllegalArgumentException("Unescaped control character in string.")
                        }
                        sb.append(ch)
                    }
                }
            }
            throw IllegalArgumentException("Unterminated string literal.")
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!input.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected '$literal' at position $pos.")
            }
            pos += literal.length
            return value
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            if (pos >= input.length || !input[pos].isDigit()) {
                throw IllegalArgumentException("Invalid number at position $start.")
            }
            if (input[pos] == '0') {
                pos++
            } else {
                while (pos < input.length && input[pos].isDigit()) pos++
            }
            var isFloat = false
            if (peek() == '.') {
                isFloat = true
                pos++
                if (pos >= input.length || !input[pos].isDigit()) {
                    throw IllegalArgumentException("Invalid fraction in number at position $start.")
                }
                while (pos < input.length && input[pos].isDigit()) pos++
            }
            if (peek() == 'e' || peek() == 'E') {
                isFloat = true
                pos++
                if (peek() == '+' || peek() == '-') pos++
                if (pos >= input.length || !input[pos].isDigit()) {
                    throw IllegalArgumentException("Invalid exponent in number at position $start.")
                }
                while (pos < input.length && input[pos].isDigit()) pos++
            }
            val token = input.substring(start, pos)
            return if (isFloat) {
                token.toDoubleOrNull()
                    ?: throw IllegalArgumentException("Invalid floating-point number '$token'.")
            } else {
                token.toLongOrNull()
                    ?: token.toDoubleOrNull()
                    ?: throw IllegalArgumentException("Invalid integer '$token'.")
            }
        }

        private fun skipWhitespace() {
            while (pos < input.length) {
                when (input[pos]) {
                    ' ', '\t', '\n', '\r' -> pos++
                    else -> return
                }
            }
        }

        private fun peek(): Char? = if (pos < input.length) input[pos] else null

        private fun expect(ch: Char) {
            if (pos >= input.length || input[pos] != ch) {
                throw IllegalArgumentException("Expected '$ch' at position $pos.")
            }
            pos++
        }
    }
}
