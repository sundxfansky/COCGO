package com.coc.suncode.core.system.display

import com.coc.suncode.core.ui.web.hasRunnableAccount
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplaySessionTest {
    private var physical = "1080x2400"
    private var dpi = "420"
    private var size: String? = null
    private var density: String? = null
    private var backup: String? = null
    private var reject: String? = null
    private val changes = mutableListOf<String>()

    private fun newSession() = DisplaySession(shell = { command ->
        if (command == "wm size && wm density") {
            listOfNotNull("Physical size: $physical", size?.let { "Override size: $it" },
                "Physical density: $dpi", density?.let { "Override density: $it" }).joinToString("\n")
        } else {
            assertNotNull(backup)
            changes += command
            val value = command.substringAfterLast(' ').takeUnless { it == "reset" }
            if (command != reject) {
                if (command.startsWith("wm size ")) size = value else density = value
            }
            ""
        }
    }, readJournal = { backup }, writeJournal = { backup = it })

    @Test fun matchingEmulatorIsUntouched() = runBlocking {
        physical = "720x1280"
        dpi = "300"
        assertFalse(newSession().prepare())
        assertTrue(changes.isEmpty())
        assertNull(backup)
    }

    @Test fun matchingPhysicalDefaultsMayHideBothTemporaryOverrides() = runBlocking {
        physical = "720x1280"
        dpi = "300"
        size = "900x1600"
        density = "360"
        newSession().prepare()
        size = null
        density = null
        assertTrue(newSession().restore())
        assertEquals("900x1600", size)
        assertEquals("360", density)
    }

    @Test fun coldStartRecoversExactOverrides() = runBlocking {
        physical = "1920x1080"
        size = "1600x900"
        density = "320"
        assertTrue(newSession().prepare())
        assertEquals("1280x720", size)
        assertEquals("300", density)
        assertTrue(newSession().restore())
        assertEquals("1600x900", size)
        assertEquals("320", density)
        assertNull(backup)
    }

    @Test fun partialFailureRestoresOnlyChangedSetting() = runBlocking {
        reject = "wm density 300"
        assertTrue(runCatching { newSession().prepare() }.isFailure)
        assertTrue(newSession().restore())
        assertEquals(listOf("wm size 720x1280", "wm density 300", "wm size reset"), changes)
        assertNull(backup)
    }

    @Test fun failedRestoreRetainsBackupAndRespectsManualChanges() = runBlocking {
        newSession().prepare()
        density = "380"
        reject = "wm size reset"
        assertTrue(runCatching { newSession().restore() }.isFailure)
        assertNotNull(backup)
        reject = null
        assertTrue(newSession().restore())
        assertEquals("380", density)
        assertNull(size)
        assertNull(backup)
    }

    @Test fun malformedOutputCannotBecomeAShellCommand() {
        assertTrue(runCatching { DisplayState.parse("Physical size: 720x1280\nPhysical density: 300\nOverride density: invalid") }.isFailure)
        assertTrue(runCatching { DisplayState.parse("Permission denied") }.isFailure)
    }

    @Test fun onlyConfiguredAccountsOrBatchCanStart() {
        val config = mutableMapOf("account_count" to "2", "isopen3" to "1")
        assertFalse(hasRunnableAccount(config::get))
        config["isopen2"] = "1"
        assertTrue(hasRunnableAccount(config::get))
        config.clear()
        config["batch_create_account"] = "1"
        assertTrue(hasRunnableAccount(config::get))
    }
}
