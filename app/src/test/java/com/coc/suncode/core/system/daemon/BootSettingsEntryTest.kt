package com.coc.suncode.core.system.daemon

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootSettingsEntryTest {
    @Test fun launcherAndServiceRecoveryStayInSettings() {
        assertFalse(isFreshBootEntry("com.coc.suncode.MainActivity", restored = false, fromHistory = false))
        assertFalse(isFreshBootEntry(null, restored = false, fromHistory = false))
    }

    @Test fun onlyFreshBootMayCountDown() {
        assertTrue(isFreshBootEntry(BOOT_SETTINGS_ENTRY, restored = false, fromHistory = false))
        assertFalse(isFreshBootEntry(BOOT_SETTINGS_ENTRY, restored = true, fromHistory = false))
        assertFalse(isFreshBootEntry(BOOT_SETTINGS_ENTRY, restored = false, fromHistory = true))
    }
}
