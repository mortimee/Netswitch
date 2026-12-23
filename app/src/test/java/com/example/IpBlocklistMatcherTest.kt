package com.example

import com.example.security.IpBlocklistMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class IpBlocklistMatcherTest {

    @Test
    fun ipv4ExactAndCidrMatching_worksAccurately() {
        val matcher = IpBlocklistMatcher(listOf("198.51.100.42", "104.16.0.0/12"))
        assertEquals(2, matcher.size)
        assertTrue(matcher.isBlocked("198.51.100.42"))
        assertFalse(matcher.isBlocked("198.51.100.43"))
        assertTrue(matcher.isBlocked("104.16.0.1"))
        assertTrue(matcher.isBlocked("104.31.255.254"))
        assertFalse(matcher.isBlocked("104.32.0.1"))
        assertTrue(matcher.isBlocked(InetAddress.getByName("104.20.5.9").address))
    }

    @Test
    fun ipv6ExactAndCidrMatching_worksAccurately() {
        val matcher = IpBlocklistMatcher(listOf("2001:db8::/32", "2606:4700:4700::1111"))
        assertEquals(2, matcher.size)
        assertTrue(matcher.isBlocked("2001:db8:abcd::1"))
        assertFalse(matcher.isBlocked("2001:db9::1"))
        assertTrue(matcher.isBlocked("2606:4700:4700::1111"))
        assertFalse(matcher.isBlocked("2606:4700:4700::1001"))
    }

    @Test
    fun normalizeEntry_masksHostBitsAndRejectsInvalidInputs() {
        assertEquals("104.16.0.0/12", IpBlocklistMatcher.normalizeEntry("104.20.5.1/12"))
        assertEquals("1.1.1.1", IpBlocklistMatcher.normalizeEntry(" 1.1.1.1 "))
        assertEquals("2001:db8::/32", IpBlocklistMatcher.normalizeEntry("2001:0DB8:0001::5/32"))
        assertNull(IpBlocklistMatcher.normalizeEntry("not-an-ip"))
        assertNull(IpBlocklistMatcher.normalizeEntry("999.1.1.1"))
        assertNull(IpBlocklistMatcher.normalizeEntry("10.0.0.0/33"))
        assertNull(IpBlocklistMatcher.normalizeEntry("2001:db8::/129"))
        assertNull(IpBlocklistMatcher.normalizeEntry("example.com"))
    }

    @Test
    fun emptyMatcher_blocksNothing() {
        val matcher = IpBlocklistMatcher(emptyList())
        assertTrue(matcher.isEmpty())
        assertFalse(matcher.isBlocked("1.1.1.1"))
        assertFalse(matcher.isBlocked("2606:4700:4700::1111"))
    }
}
