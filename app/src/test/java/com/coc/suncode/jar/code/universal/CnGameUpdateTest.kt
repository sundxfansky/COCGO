package com.coc.suncode.jar.code.universal

import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.jar.code.universal.CnGameUpdate.Screen
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CnGameUpdateTest {
    // RGB samples from the real prompt and in-progress frames; simulate padded rows.
    private val stride = 1280 * 4 + 64
    private val frame = CaptureResult(ByteBuffer.allocate(stride * 720), 1280, 720, 4, stride)

    private fun pixel(x: Int, y: Int, rgb: Int) {
        frame.buffer.putInt(y * stride + x * 4, (rgb shl 8) or 255)
    }

    @Test
    fun distinguishesConfirmationFromDisabledButtonsAndUnrelatedFrames() {
        pixel(304, 62, 0x5e5451)
        pixel(200, 130, 0xd0cbc5)
        pixel(1040, 320, 0xd0cbc5)
        pixel(635, 605, 0xd0cbc5)
        pixel(252, 470, 0x4b4a49)
        pixel(1024, 480, 0xd94aeb)
        pixel(260, 610, 0xc2e26a)
        pixel(995, 615, 0xb8de60)
        pixel(260, 646, 0x5ea624)
        pixel(1030, 645, 0x61aa23)
        assertNull(CnGameUpdate.detect(frame))
        pixel(350, 470, 0xdea3e4)
        pixel(910, 490, 0xb031c2)
        assertEquals(Screen.CONFIRM, CnGameUpdate.detect(frame))
        assertNull(CnGameUpdate.detect(frame.copy(width = 720, height = 1280)))
        pixel(260, 610, 0xcbcbcb)
        pixel(995, 615, 0xc5c5c5)
        pixel(260, 646, 0x828282)
        pixel(1030, 645, 0x858585)
        pixel(1024, 480, 0x363533)
        assertEquals(Screen.DOWNLOADING, CnGameUpdate.detect(frame))
        pixel(304, 62, 0x000000)
        assertNull(CnGameUpdate.detect(frame))
    }

    @Test
    fun acceptsOnlyANewerCompleteGameArchiveName() {
        val name = "600396619_1001137_19.101.0.0_20261224214144_1019300495_apkupdate.apk"
        assertTrue(CnGameUpdate.newer(name, "19.100.1"))
        assertTrue(CnGameUpdate.newer(name, "19.99.9"))
        assertFalse(CnGameUpdate.newer(name, "19.101.0"))
        assertFalse(CnGameUpdate.newer(name, "20.1.1"))
        for (bad in listOf("$name.mottd", "../$name", "$name;id", "other.apk")) {
            assertFalse(CnGameUpdate.newer(bad, "19.100.1"))
        }
    }
}
