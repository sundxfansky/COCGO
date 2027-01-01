package com.coc.suncode.jar.code.universal

import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.buildingListLayout
import com.coc.suncode.jar.code.universal.buildings.RowPrice
import com.coc.suncode.jar.code.universal.buildings.sideRowPrice
import com.coc.suncode.jar.code.universal.buildings.DetectedBuilding
import com.coc.suncode.jar.code.universal.buildings.sameBuildingPage
import com.coc.suncode.jar.code.universal.buildings.sideBuildingName
import com.coc.suncode.jar.code.universal.smalltools.VillageMove
import com.coc.suncode.jar.code.universal.smalltools.villageMove
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class VillageScreenPolicyTest {
    @Test fun checkedMapRejectsAxesOverlaysAndTruncatedFrames() {
        val stride = 5184
        val data = ByteBuffer.allocate(stride * 720)
        val frame = CaptureResult(data, 1280, 720, 4, stride)
        fun paint(x: Int, y: Int, color: Int) {
            repeat(3) { data.put(y * stride + 4 * x + it, (color shr (16 - 8 * it)).toByte()) }
        }
        paint(25, 597, 0xfccb0d)
        paint(31, 639, 0xffd01d)
        paint(125, 594, 0xfacb0d)
        paint(142, 678, 0xfcba0f)
        paint(40, 691, 0xfcb60f)
        paint(131, 691, 0xfcb60f)
        assertFalse(checkedMainMap(frame, VillageScreen.MAIN))
        paint(45, 636, 0xfcf0d3)
        paint(58, 636, 0xfff6db)
        paint(87, 626, 0x91d436)
        paint(91, 615, 0xaae250)
        paint(97, 651, 0xf9ebca)
        paint(111, 639, 0xf6eacd)
        for (scene in VillageScreen.entries) {
            assertEquals(scene == VillageScreen.MAIN, checkedMainMap(frame, scene))
        }
        paint(87, 626, 0x8b6a46)
        assertFalse(checkedMainMap(frame, VillageScreen.MAIN))
        data.limit(64)
        assertFalse(checkedMainMap(frame, VillageScreen.MAIN))
    }

    @Test fun loadingBlocksTapsAndChecksTheEntireViewport() {
        val frame = CaptureResult(ByteBuffer.allocate(1280 * 720 * 4), 1280, 720, 4, 5120)
        assertTrue(loadingFrame(frame))
        frame.buffer.put(380 * 5120 + 890 * 4, 100)
        assertFalse(loadingFrame(frame))
        assertFalse(loadingFrame(CaptureResult(ByteBuffer.allocate(20), 1280, 720, 4, 5120)))
        assertFalse(loadingFrame(CaptureResult(frame.buffer, 720, 1280, 4, 2880)))
        assertTrue(VillageScreen.DARK_INFO.resourceInfo)
        assertFalse(VillageScreen.DARK_INFO.home)
        assertFalse(VillageScreen.LOADING.canDismiss)
    }

    @Test fun nameRecognitionAndListBounce() {
        for ((raw, expected) in listOf("金扩x2" to "金矿", "地窗" to "地雷", "巨型地盂" to "巨型地雷",
            "隐开形弹煲X4" to "隐形弹簧", "地雷×2" to "地雷", "防空火炮" to "防空火炮")) {
            assertEquals(expected, sideBuildingName(raw))
        }
        assertEquals(null, sideBuildingName("新未知"))
        assertEquals(null, sideBuildingName("未激活"))
        val row = DetectedBuilding("金矿", 996, 74)
        assertTrue(sameBuildingPage(listOf(row), listOf(row.copy(y = 76))))
        assertFalse(sameBuildingPage(listOf(row), listOf(row.copy(y = 102))))
        assertFalse(sameBuildingPage(listOf(row), listOf(row.copy(name = "地雷"))))
        assertFalse(sameBuildingPage(emptyList(), emptyList()))
    }

    @Test fun classifyAllTabCombinationsWithRowPadding() {
        val stride = 5184
        val data = ByteBuffer.allocate(stride * 720)
        val frame = CaptureResult(data, 1280, 720, 4, stride)
        for (mask in 0..15) {
            listOf(977, 1057, 1152, 1248).forEachIndexed { index, x ->
                val color = if (mask and (8 shr index) != 0) 0x9c877a else 0x75635a
                repeat(3) { data.put(stride * 708 + x * 4 + it, (color shr (16 - 8 * it)).toByte()) }
            }
            val tab = upgradeTab(frame)
            assertEquals(when (mask) {
                8, 4, 2, 1 -> BaseType.Main
                12, 3 -> BaseType.Builder
                else -> null
            }, panelBase(frame))
            assertEquals(when (mask) {
                8, 12 -> VillageScreen.BUILDINGS
                4, 3 -> VillageScreen.RESEARCH
                2 -> VillageScreen.EQUIPMENT
                1 -> VillageScreen.PETS
                else -> VillageScreen.PANEL
            }, tab)
            assertEquals(tab == VillageScreen.BUILDINGS, buildingListLayout(tab) == true)
            assertEquals(tab != VillageScreen.PANEL, tab.panel)
        }
        data.put(stride * 708 + 1152 * 4, 0)
        assertEquals(VillageScreen.PANEL, upgradeTab(frame))
    }

    @Test fun nonBuildingTabsBlockGesturesAndOcr() {
        for (screen in VillageScreen.entries) {
            if (screen != VillageScreen.BUILDINGS)
                assertEquals(null, buildingListLayout(screen))
            if (screen.canDismiss) assertEquals(VillageMove.CLOSE_PANEL, villageMove(screen, BaseType.Main, true, true))
            if (screen == VillageScreen.PANEL || screen == VillageScreen.BATTLE)
                assertEquals(VillageMove.WAIT, villageMove(screen, BaseType.Main, true, true))
        }
    }

    @Test fun priceMustBelongToTheSameRowAndIncludeThePriceLine() {
        val stride = 5184
        val data = ByteBuffer.allocate(stride * 720)
        val frame = CaptureResult(data, 1280, 720, 4, stride)
        fun strip(x: Int, y: Int, color: Int) {
            for (dy in 0..8) for (dx in 0..20) repeat(3) { channel ->
                data.put(stride * (y + dy) + (x + dx) * 4 + channel, (color shr (16 - 8 * channel)).toByte())
            }
        }
        strip(1170, 101, 0xffffff)
        strip(1118, 117, 0x9c775a)
        assertEquals(RowPrice.UNCONFIRMED, sideRowPrice(frame, 100))
        strip(1170, 117, 0xff7b72)
        assertEquals(RowPrice.INSUFFICIENT, sideRowPrice(frame, 100))
        strip(1170, 117, 0xff887f)
        assertEquals(RowPrice.INSUFFICIENT, sideRowPrice(frame, 100))
        strip(1170, 117, 0xffffff)
        assertEquals(RowPrice.AVAILABLE, sideRowPrice(frame, 100))
        assertEquals(RowPrice.UNCONFIRMED, sideRowPrice(frame, 1010))
        assertEquals(RowPrice.UNCONFIRMED, sideRowPrice(frame, 63))
        assertEquals(false, buildingListLayout(VillageScreen.UNKNOWN, classicConfirmed = true))
    }

    @Test fun invalidFramesAreRejectedBeforeNativeCalls() {
        val bytes = ByteBuffer.allocate(1280 * 720 * 4)
        assertFalse(validVillageFrame(CaptureResult(bytes, 720, 1280, 4, 2880)))
        assertFalse(validVillageFrame(CaptureResult(bytes, 1280, 720, 3, 5120)))
        assertFalse(validVillageFrame(CaptureResult(bytes, 1280, 720, 4, 4960)))
        assertFalse(validVillageFrame(CaptureResult(bytes, 1280, 720, 4, 5124)))
        assertFalse(validVillageFrame(CaptureResult(bytes, 1280, 720, 4, Int.MAX_VALUE)))
        assertTrue(validVillageFrame(CaptureResult(bytes, 1280, 720, 4, 5120)))
        assertFalse(hasIdleDialogBackground(CaptureResult(bytes, 1280, 720, 4, 5120)))
    }

    @Test fun onlyConfirmedSourceVillagesCanGenerateBoatActions() {
        for (screen in VillageScreen.entries) for (target in BaseType.entries)
            for (boat in listOf(false, true)) for (modern in listOf(false, true)) {
                val result = villageMove(screen, target, boat, modern)
                if (screen.base == null) {
                    assertTrue(result in listOf(VillageMove.WAIT, VillageMove.CLOSE_PANEL, VillageMove.RECONNECT))
                    if (screen == VillageScreen.UNKNOWN || screen == VillageScreen.INVALID) assertEquals(VillageMove.WAIT, result)
                } else if (screen.base == target) assertEquals(VillageMove.ARRIVED, result)
                else if (boat) assertEquals(VillageMove.SAIL, result)
                else assertEquals(if (modern) VillageMove.REFRAME else VillageMove.LEGACY, result)
            }
    }
}
