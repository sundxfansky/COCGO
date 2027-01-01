package com.coc.suncode.jar.code.universal

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class EntryPopupTest {
    private val first = EntryPoint(12, 14)
    private val second = EntryPoint(55, 71)
    private val plan = EntryPopup(VillageScreen.UNKNOWN, "cart_tutorial", listOf(first, second))

    @Test fun dailyRequiresBothTheWorldAndTheFlag() {
        for (mask in 0..3) {
            val popup = dailyAction(mask and 1 == 1, mask and 2 == 2, 1040, 160)
            assertEquals(if (mask == 3) "claim_daily" else "close_daily", popup.action)
            assertEquals(if (mask == 3) EntryPoint(622, 492, 2000) else EntryPoint(1040, 160), popup.points.single())
        }
    }

    @Test fun staleOrChangedControlsNeverReceiveTheNextGesture() = runBlocking {
        for (replacement in listOf(null, plan.copy(screen = VillageScreen.DIALOG),
                plan.copy(marker = 2), plan.copy(action = "review_edit"), plan.copy(points = listOf(second)))) {
            for (allowFirst in listOf(false, true)) {
                val taps = mutableListOf<EntryPoint>()
                val count = applyPopup(plan, { true }, { if (allowFirst && taps.isEmpty()) plan else replacement }) {
                    taps.add(it)
                }
                assertEquals(if (allowFirst) 1 else 0, count)
                assertEquals(if (allowFirst) listOf(first) else emptyList(), taps)
            }
        }
    }

    @Test fun timeAndForegroundAreCheckedBeforeAndAfterRecognition() = runBlocking {
        for (fail in 1..5) {
            var check = 0
            val taps = mutableListOf<EntryPoint>()
            val sent = applyPopup(plan, { ++check != fail }, { plan }) { taps.add(it) }
            assertEquals((fail - 1) / 2, sent)
            assertEquals(plan.points.take(sent), taps)
        }
    }

    @Test fun pausedReviewOrInvalidCoordinatesNeverTap() = runBlocking {
        val invalid = listOf(EntryPoint(-1, 3), EntryPoint(1280, 300), EntryPoint(2, -1), EntryPoint(4, 720))
        for (taps in invalid.map { listOf(it) } + listOf(emptyList())) {
            val candidate = plan.copy(points = taps)
            val sent = applyPopup(candidate, { true }, { candidate }) { error("Unexpected tap") }
            assertEquals(0, sent)
        }
    }

    @Test fun disablingDailyWhileThePopupIsOpenInvalidatesTheClaim() = runBlocking {
        val claim = dailyAction(true, true, 1040, 160)
        val close = dailyAction(true, false, 1040, 160)
        assertEquals(0, applyPopup(claim, { true }, { close }) { error("Stale reward action") })
    }
}
