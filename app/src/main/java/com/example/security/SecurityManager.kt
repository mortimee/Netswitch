package com.example.security

import android.content.Context
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom

class SecurityManager(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isInstallUnlocked(): Boolean {
        return prefs.getBoolean(KEY_INSTALL_UNLOCKED, false)
    }

    fun tryUnlockInstallation(code: String): Boolean {
        if (!verifyActivationCode(code)) {
            return false
        }
        prefs.edit().putBoolean(KEY_INSTALL_UNLOCKED, true).commit()
        return true
    }

    fun hasFirewallPassword(): Boolean {
        val salt = prefs.getString(KEY_FIREWALL_SALT, null)
        val hash = prefs.getString(KEY_FIREWALL_HASH, null)
        return !salt.isNullOrEmpty() && !hash.isNullOrEmpty()
    }

    fun setFirewallPassword(password: String) {
        require(password.length >= MIN_FIREWALL_PASSWORD_LENGTH) {
            "Password must be at least $MIN_FIREWALL_PASSWORD_LENGTH characters."
        }
        val saltHex = generateSaltHex()
        val hashHex = hashWithSalt(saltHex, password)
        prefs.edit()
            .putString(KEY_FIREWALL_SALT, saltHex)
            .putString(KEY_FIREWALL_HASH, hashHex)
            .commit()
    }

    fun verifyFirewallPassword(input: String): Boolean {
        val salt = prefs.getString(KEY_FIREWALL_SALT, null) ?: return false
        val expectedHash = prefs.getString(KEY_FIREWALL_HASH, null) ?: return false
        if (salt.isEmpty() || expectedHash.isEmpty()) return false
        return verifySaltedHash(salt, expectedHash, input)
    }

    fun clearFirewallPassword() {
        prefs.edit()
            .remove(KEY_FIREWALL_SALT)
            .remove(KEY_FIREWALL_HASH)
            .commit()
    }

    companion object {
        const val PREFS_NAME = "netswitch_security_prefs"
        const val MIN_FIREWALL_PASSWORD_LENGTH = 4

        private const val KEY_INSTALL_UNLOCKED = "install_unlocked"
        private const val KEY_FIREWALL_SALT = "firewall_password_salt"
        private const val KEY_FIREWALL_HASH = "firewall_password_hash"

        private const val ACTIVATION_SALT = "netswitch-install-salt"
        private const val ACTIVATION_CODE_HASH =
            "3de1222ef65dd07adb40c4510fced0b5d6b421afeab365403986b3accf844367"

        private val secureRandom = SecureRandom()

        fun verifyActivationCode(input: String): Boolean {
            val normalized = input.trim()
            if (normalized.isEmpty()) return false
            return verifySaltedHash(ACTIVATION_SALT, ACTIVATION_CODE_HASH, normalized)
        }

        fun generateSaltHex(byteCount: Int = 16): String {
            val bytes = ByteArray(byteCount)
            secureRandom.nextBytes(bytes)
            return bytes.toHexString()
        }

        fun hashWithSalt(salt: String, secret: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val payload = "$salt:$secret".toByteArray(StandardCharsets.UTF_8)
            return digest.digest(payload).toHexString()
        }

        fun verifySaltedHash(salt: String, expectedHashHex: String, input: String): Boolean {
            val candidateHex = hashWithSalt(salt, input)
            val candidateBytes = candidateHex.lowercase().toByteArray(StandardCharsets.UTF_8)
            val expectedBytes = expectedHashHex.lowercase().toByteArray(StandardCharsets.UTF_8)
            return MessageDigest.isEqual(candidateBytes, expectedBytes)
        }

        private fun ByteArray.toHexString(): String {
            val hexChars = CharArray(size * 2)
            val digits = "0123456789abcdef"
            for (i in indices) {
                val value = this[i].toInt() and 0xFF
                hexChars[i * 2] = digits[value ushr 4]
                hexChars[i * 2 + 1] = digits[value and 0x0F]
            }
            return String(hexChars)
        }
    }
}
