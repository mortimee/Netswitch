package com.example

import com.example.profile.ProfileManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileManagerTest {

    @Test
    fun isIsolatedProfile_distinguishesMainVsSecondaryOrManaged() {
        assertFalse(ProfileManager.isIsolatedProfile(isSystemUser = true, isManagedProfile = false))
        assertTrue(ProfileManager.isIsolatedProfile(isSystemUser = false, isManagedProfile = false))
        assertTrue(ProfileManager.isIsolatedProfile(isSystemUser = true, isManagedProfile = true))
        assertTrue(ProfileManager.isIsolatedProfile(isSystemUser = false, isManagedProfile = true))
    }

    @Test
    fun classifyActiveProfileLabel_returnsAccurateLabels() {
        assertEquals(
            "Main Profile",
            ProfileManager.classifyActiveProfileLabel(
                isSystemUser = true,
                isManagedProfile = false,
                hasSecureFolderPackage = true,
            ),
        )
        assertEquals(
            "Secure Folder Profile",
            ProfileManager.classifyActiveProfileLabel(
                isSystemUser = false,
                isManagedProfile = false,
                hasSecureFolderPackage = true,
            ),
        )
        assertEquals(
            "Secondary Profile",
            ProfileManager.classifyActiveProfileLabel(
                isSystemUser = false,
                isManagedProfile = false,
                hasSecureFolderPackage = false,
            ),
        )
        assertEquals(
            "Work / Managed Profile",
            ProfileManager.classifyActiveProfileLabel(
                isSystemUser = false,
                isManagedProfile = true,
                hasSecureFolderPackage = true,
            ),
        )
    }

    @Test
    fun buildIsolatedBadgeText_returnsExpectedBadge() {
        assertEquals(
            "MAIN PROFILE",
            ProfileManager.buildIsolatedBadgeText(
                isRunningInsideIsolated = false,
                isManagedProfile = false,
            ),
        )
        assertEquals(
            "SECURE FOLDER",
            ProfileManager.buildIsolatedBadgeText(
                isRunningInsideIsolated = true,
                isManagedProfile = false,
            ),
        )
        assertEquals(
            "WORK PROFILE",
            ProfileManager.buildIsolatedBadgeText(
                isRunningInsideIsolated = true,
                isManagedProfile = true,
            ),
        )
    }
}
