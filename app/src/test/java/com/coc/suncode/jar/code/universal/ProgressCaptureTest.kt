package com.coc.suncode.jar.code.universal

import com.coc.suncode.jar.code.universal.smalltools.progressStart
import com.coc.suncode.jar.code.universal.smalltools.storeProgress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressCaptureTest {
    @Test fun disabledProgressDoesNotTouchStorage() = runBlocking {
        assertEquals(3, progressStart(3..7, false) { error("unexpected read") })
        assertTrue(storeProgress(5, false) { error("unexpected write") })
    }

    @Test fun enabledProgressHonorsAccountBoundsAndWriteFailure() = runBlocking {
        assertEquals(6, progressStart(3..7, true) { "6" })
        for (invalid in listOf("1", "8", "", "x")) {
            assertEquals(3, progressStart(3..7, true) { invalid })
        }
        assertTrue(storeProgress(6, true) { it == "6" })
        assertFalse(storeProgress(6, true) { false })
        assertFalse(storeProgress(-1, true) { error("invalid number") })
    }

    @Test fun screenshotOptInIsExplicitAndBounded() {
        for (off in listOf("0", "", "true", "invalid")) {
            assertEquals(null, debugImageSlot(off, 5))
        }
        for (pass in -5..1000) {
            val slot = debugImageSlot("1", pass)
            if (pass < 5 || pass % 5 != 0) assertEquals(null, slot)
            else assertTrue(slot != null && slot in 0..5)
        }
        assertEquals(0, debugImageSlot("1", 35))
    }
}
