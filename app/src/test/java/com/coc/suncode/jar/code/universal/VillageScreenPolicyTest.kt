package com.coc.suncode.jar.code.universal

import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.buildingListLayout
import com.coc.suncode.jar.code.universal.buildings.RowPrice
import com.coc.suncode.jar.code.universal.buildings.sideRowPrice
import com.coc.suncode.jar.code.universal.buildings.DetectedBuilding
import com.coc.suncode.jar.code.universal.buildings.sameBuildingPage
import com.coc.suncode.jar.code.universal.buildings.sideBuildingName
import com.coc.suncode.jar.code.universal.smalltools.safePortalPoint
import com.coc.suncode.jar.code.universal.smalltools.portalY
import com.coc.suncode.jar.code.universal.smalltools.VillageMove
import com.coc.suncode.jar.code.mainbase.attack.parseCapacity
import com.coc.suncode.jar.code.mainbase.attack.portraitTexture
import com.coc.suncode.jar.code.universal.smalltools.villageMove
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class VillageScreenPolicyTest {
    @Test fun promotionRequiresArtworkAndAnIntactCloseButton() {
        val data = ByteBuffer.allocate(5120 * 720)
        val frame = CaptureResult(data, 1280, 720, 4, 5120)
        fun paint(x: Int, y: Int, color: Int) {
            repeat(3) { data.put(y * 5120 + 4 * x + it, (color shr (16 - 8 * it)).toByte()) }
        }
        paint(1082, 72, 0xa96336)
        paint(1091, 61, 0xfbfaf7)
        paint(1125, 92, 0xf0eeec)
        paint(1107, 76, 0xffffff)
        paint(1117, 67, 0xa67047)
        paint(1106, 102, 0xc58239)
        assertFalse(skinPromo(frame))
        assertFalse(cardPromo(frame))
        paint(520, 582, 0xffdf94)
        paint(720, 610, 0xfbbe39)
        paint(454, 533, 0x523584)
        paint(788, 535, 0x523584)
        paint(545, 382, 0x55c3f6)
        paint(435, 470, 0xffe8bb)
        paint(706, 472, 0xecc6fd)
        paint(846, 450, 0xe4b1ff)
        assertTrue(cardPromo(frame))
        assertFalse(skinPromo(frame))
        paint(846, 450, 0)
        assertFalse(cardPromo(frame))
        paint(636, 216, 0x23f0fe)
        paint(646, 531, 0x23f0fe)
        paint(624, 312, 0x22effe)
        paint(1063, 377, 0x6bddb4)
        paint(234, 462, 0x3c356f)
        paint(734, 594, 0x243e7d)
        assertTrue(skinPromo(frame))
        paint(1107, 76, 0)
        assertFalse(skinPromo(frame))
        assertFalse(VillageScreen.LOADING.canDismiss)
    }

    @Test fun fadingResultButtonDoesNotAuthorizeReturn() {
        val stride = 5184
        val data = ByteBuffer.allocate(stride * 720)
        val f = CaptureResult(data, 1280, 720, 4, stride)
        fun paint(x: Int, y: Int, color: Int) {
            repeat(3) { data.put(y * stride + 4 * x + it, (color shr (16 - 8 * it)).toByte()) }
        }
        paint(351, 230, 0xbf8c1e)
        paint(402, 203, 0xffed6e)
        paint(519, 222, 0xefd474)
        paint(757, 220, 0xf0d47c)
        paint(831, 229, 0xfeea70)
        assertFalse(settledRibbon(f, allowFade = true))
        paint(661, 240, 0xd8ab25)
        assertTrue(settledRibbon(f, allowFade = true))
        assertFalse(settledRibbon(f))
        assertEquals(null, resultCandidate(f))
        assertEquals(Phase.OTHER, battlePhase(f))
    }

    @Test fun bonusNeedsStarsCurrenciesAndTheGiftButton() {
        val stride = 5184
        val data = ByteBuffer.allocate(stride * 720)
        val f = CaptureResult(data, 1280, 720, 4, stride)
        fun paint(x: Int, y: Int, color: Int) {
            repeat(3) { data.put(y * stride + 4 * x + it, (color shr (16 - 8 * it)).toByte()) }
        }
        paint(561, 545, 0xbeea8c)
        paint(712, 550, 0xbae886)
        paint(716, 580, 0x8bd43a)
        assertFalse(starBonus(f))
        paint(218, 213, 0x935b1f)
        paint(1063, 226, 0xf8d979)
        paint(285, 302, 0x654336)
        paint(968, 303, 0x664436)
        for (x in intArrayOf(398, 522, 640, 760, 884)) paint(x, 228, 0xffffff)
        assertFalse(starBonus(f))
        paint(382, 393, 0xffd00d)
        paint(595, 391, 0xff3fff)
        paint(799, 391, 0x695570)
        paint(453, 485, 0x7fdaf6)
        paint(603, 485, 0xb25cd4)
        paint(753, 485, 0xecc00a)
        assertTrue(starBonus(f))
        paint(640, 228, 0)
        assertFalse(starBonus(f))
        paint(640, 228, 0xffffff)
        paint(716, 580, 0)
        assertFalse(starBonus(f))
        data.limit(stride * 719)
        assertFalse(starBonus(f))
    }

    @Test fun boatBehindTheCurrencyHudIsNeverTappable() {
        assertFalse(safePortalPoint(1152, 177))
        assertEquals(223, portalY(1152, 189, true))
        assertEquals(251, portalY(1154, 217, true))
        assertEquals(null, portalY(1152, 120, true))
        assertEquals(30, portalY(935, 42, true))
        assertEquals(484, portalY(352, 464, false))
        assertFalse(safePortalPoint(1075, 138))
        assertFalse(safePortalPoint(1210, 376))
        assertFalse(safePortalPoint(990, 35))
        assertTrue(safePortalPoint(935, 30))
        assertTrue(safePortalPoint(958, 60))
        assertTrue(safePortalPoint(352, 484))
        assertTrue(safePortalPoint(903, 247))
    }

    @Test fun capacitiesNeedBothNumbersAndValidBounds() {
        assertTrue(parseCapacity("352/352", 600)?.full == true)
        assertTrue(parseCapacity(" 10 / 11 ", 30)?.full == false)
        assertTrue(parseCapacity("0/3", 9)?.full == false)
        for (bad in listOf("0/0", "33/32", "12", "3|3", "/3", "01/01", "3/3x", "11/11")) {
            assertEquals(null, parseCapacity(bad, 9))
        }
    }

    @Test fun greyRenderedTroopPortraitSurvivesButAUniformTileFails() {
        val stride = 1280 * 4
        fun image(rendered: Boolean): CaptureResult {
            val data = ByteBuffer.allocate(stride * 720)
            for (offset in 0 until stride * 720 step 4) {
                data.put(offset, 50)
                data.put(offset + 1, 50)
                data.put(offset + 2, 50)
                data.put(offset + 3, 255.toByte())
            }
            if (rendered) for (y in 0 until 46) for (x in 0 until 64) {
                val shade = if ((x / 4 + y / 4) % 2 == 0) 32 else 168
                val offset = y * stride + 4 * x
                data.put(offset, shade.toByte())
                data.put(offset + 1, shade.toByte())
                data.put(offset + 2, shade.toByte())
            }
            return CaptureResult(data, 1280, 720, 4, stride)
        }
        assertTrue(portraitTexture(image(true), 0, 0, 20))
        assertFalse(portraitTexture(image(false), 0, 0, 12))
    }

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
        paint(80, 597, 0xffdb42)
        paint(80, 610, 0xbc4e26)
        paint(91, 615, 0xf36337)
        paint(87, 626, 0xffc230)
        paint(90, 633, 0x9e3e20)
        paint(75, 631, 0x963c22)
        for (scene in VillageScreen.entries) {
            assertEquals(scene == VillageScreen.MAIN, checkedMainMap(frame, scene))
        }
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
