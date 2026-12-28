package com.example

import com.example.security.SecurityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityManagerTest {

    @Test
    fun verifyActivationCode_acceptsExactCode() {
        assertTrue(SecurityManager.verifyActivationCode("57006584"))
        assertTrue(SecurityManager.verifyActivationCode("  57006584  "))
    }

    @Test
    fun verifyActivationCode_rejectsWrongCodes() {
        assertFalse(SecurityManager.verifyActivationCode(""))
        assertFalse(SecurityManager.verifyActivationCode("57006583"))
        assertFalse(SecurityManager.verifyActivationCode("57006585"))
        assertFalse(SecurityManager.verifyActivationCode("00000000"))
        assertFalse(SecurityManager.verifyActivationCode("570065841"))
    }

    @Test
    fun generateSaltHex_producesUnique32CharHexSalts() {
        val saltA = SecurityManager.generateSaltHex()
        val saltB = SecurityManager.generateSaltHex()

        assertEquals(32, saltA.length)
        assertEquals(32, saltB.length)
        assertNotEquals(saltA, saltB)
    }

    @Test
    fun saltedFirewallPasswordHash_verifiesMatchingAndRejectsMismatch() {
        val salt = SecurityManager.generateSaltHex()
        val hash = SecurityManager.hashWithSalt(salt, "MyGuard#42")

        assertTrue(hash.startsWith("pbkdf2_sha256$"))
        assertTrue(SecurityManager.verifySaltedHash(salt, hash, "MyGuard#42"))
        assertFalse(SecurityManager.verifySaltedHash(salt, hash, "myguard#42"))
        assertFalse(SecurityManager.verifySaltedHash(salt, hash, "WrongPass"))
        assertFalse(SecurityManager.verifySaltedHash(salt, hash, ""))

        val differentSalt = SecurityManager.generateSaltHex()
        assertFalse(SecurityManager.verifySaltedHash(differentSalt, hash, "MyGuard#42"))
    }

    @Test
    fun legacySha256Hash_remainsBackwardCompatibleForSeamlessUpgrade() {
        val salt = SecurityManager.generateSaltHex()
        val legacyHash = SecurityManager.hashLegacySha256(salt, "Legacy#123")

        assertFalse(legacyHash.startsWith("pbkdf2_sha256$"))
        assertTrue(SecurityManager.verifySaltedHash(salt, legacyHash, "Legacy#123"))
        assertFalse(SecurityManager.verifySaltedHash(salt, legacyHash, "Wrong#123"))
    }
}
