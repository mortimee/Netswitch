package com.example

import com.example.security.KgAgentQuotaManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class KgAgentQuotaManagerTest {

    @Test
    fun dateKeyFor_formatsYearMonthDay() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 22, 14, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals("2026-12-22", KgAgentQuotaManager.dateKeyFor(cal.timeInMillis))
    }

    @Test
    fun computePositiveDelta_handlesBaselineNormalAndReboot() {
        // First observation has no baseline -> zero delta
        assertEquals(0L, KgAgentQuotaManager.computePositiveDelta(previousSample = -1L, currentSample = 50_000L))
        // Normal increment
        assertEquals(12_345L, KgAgentQuotaManager.computePositiveDelta(previousSample = 50_000L, currentSample = 62_345L))
        // Device reboot resets counter to smaller number -> zero delta
        assertEquals(0L, KgAgentQuotaManager.computePositiveDelta(previousSample = 62_345L, currentSample = 1_200L))
        // Invalid/unsupported current sample
        assertEquals(0L, KgAgentQuotaManager.computePositiveDelta(previousSample = 10_000L, currentSample = -1L))
    }

    @Test
    fun isLimitExceeded_handlesOffZeroAndThresholds() {
        // Off (-1) never triggers
        assertFalse(
            KgAgentQuotaManager.isLimitExceeded(
                limitBytes = KgAgentQuotaManager.LIMIT_OFF,
                osDeltaBytes = 10_000_000L,
                blockedBytes = 10_000_000L,
            ),
        )
        // 0 KB triggers on any single byte
        assertFalse(KgAgentQuotaManager.isLimitExceeded(limitBytes = 0L, osDeltaBytes = 0L, blockedBytes = 0L))
        assertTrue(KgAgentQuotaManager.isLimitExceeded(limitBytes = 0L, osDeltaBytes = 1L, blockedBytes = 0L))
        assertTrue(KgAgentQuotaManager.isLimitExceeded(limitBytes = 0L, osDeltaBytes = 0L, blockedBytes = 64L))

        // 100 KB threshold
        val limit = 100L * 1024L
        assertFalse(KgAgentQuotaManager.isLimitExceeded(limitBytes = limit, osDeltaBytes = limit - 1L, blockedBytes = limit - 1L))
        assertTrue(KgAgentQuotaManager.isLimitExceeded(limitBytes = limit, osDeltaBytes = limit, blockedBytes = 0L))
        assertTrue(KgAgentQuotaManager.isLimitExceeded(limitBytes = limit, osDeltaBytes = 0L, blockedBytes = limit + 10L))
    }

    @Test
    fun shouldTriggerAutoStop_respectsCooldown() {
        val limit = 100L * 1024L
        val now = 1_000_000L
        // First trigger fires immediately when exceeded
        assertTrue(
            KgAgentQuotaManager.shouldTriggerAutoStop(
                limitBytes = limit,
                osDeltaBytes = limit,
                blockedBytes = 0L,
                lastKillMs = 0L,
                nowMs = now,
            ),
        )
        // Suppressed within 60s cooldown
        assertFalse(
            KgAgentQuotaManager.shouldTriggerAutoStop(
                limitBytes = limit,
                osDeltaBytes = limit,
                blockedBytes = 0L,
                lastKillMs = now - 30_000L,
                nowMs = now,
            ),
        )
        // Fires again once cooldown elapses
        assertTrue(
            KgAgentQuotaManager.shouldTriggerAutoStop(
                limitBytes = limit,
                osDeltaBytes = limit,
                blockedBytes = 0L,
                lastKillMs = now - 60_000L,
                nowMs = now,
            ),
        )
    }

    @Test
    fun formatLimitLabel_and_progressFraction() {
        assertEquals("Off", KgAgentQuotaManager.formatLimitLabel(KgAgentQuotaManager.LIMIT_OFF))
        assertEquals("0 KB", KgAgentQuotaManager.formatLimitLabel(0L))
        assertEquals("100 KB", KgAgentQuotaManager.formatLimitLabel(100L * 1024L))
        assertEquals("1 MB", KgAgentQuotaManager.formatLimitLabel(1024L * 1024L))
        assertEquals("5 MB", KgAgentQuotaManager.formatLimitLabel(5L * 1024L * 1024L))

        assertEquals(0f, KgAgentQuotaManager.computeProgressFraction(-1L, 5000L, 5000L), 0.001f)
        assertEquals(0.5f, KgAgentQuotaManager.computeProgressFraction(1000L, 500L, 200L), 0.001f)
        assertEquals(1f, KgAgentQuotaManager.computeProgressFraction(1000L, 2000L, 0L), 0.001f)
        assertEquals(1f, KgAgentQuotaManager.computeProgressFraction(0L, 0L, 1L), 0.001f)
    }
}
