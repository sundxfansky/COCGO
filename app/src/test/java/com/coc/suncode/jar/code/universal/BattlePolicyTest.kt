package com.coc.suncode.jar.code.universal

import com.coc.suncode.jar.code.universal.buildings.*
import com.coc.suncode.jar.code.universal.buildings.walls.ResourcesPercentage
import com.coc.suncode.jar.code.universal.recognizer.Resources
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BattlePolicyTest {
    @Test fun retestMissingLootOnceOnTheSameOpponent() = runBlocking {
        val loot = Resources(450, 196, 2)
        for (first in listOf(true, false)) for (second in listOf(true, false)) {
            var reads = 0
            var waits = 0
            val hit = readOpponentLoot({ true }, {
                if (if (++reads == 1) first else second) loot else null
            }, { waits++ })
            assertEquals(if (first || second) loot else null, hit)
            assertEquals(if (first) 1 else 2, reads)
            assertEquals(if (first) 0 else 1, waits)
        }
    }

    @Test fun rejectLootAfterFocusOrOpponentChanges() = runBlocking {
        for (fail in 1..3) {
            var checks = 0
            var reads = 0
            val hit = readOpponentLoot({ ++checks != fail }, {
                if (++reads == 1) null else Resources(10, 20, 1)
            }, {})
            assertNull(hit)
            assertEquals(fail - 1, reads)
        }
    }

    @Test fun changedButtonOrPermissionInvalidatesSearch() = runBlocking {
        for (target in listOf(8, 9, null)) for (mask in 0..3) {
            var reads = 0
            val ok = sameBattleTarget(8, { mask and (1 shl reads++) != 0 }) { target }
            assertEquals(mask == 3 && target == 8, ok)
        }
    }

    @Test fun deploymentNeedsFreshEvidenceAndBothGates() = runBlocking {
        for (mask in 0..15) {
            var reads = 0
            var taps = 0
            val valid = deployConfirmed(mask and 1 != 0, {
                mask and (if (reads++ == 0) 2 else 8) != 0
            }, { mask and 4 != 0 }) { taps++ }
            assertEquals(mask == 15, valid)
            assertEquals(if (mask == 15) 1 else 0, taps)
        }
    }

    @Test fun noBlindTapOnResultTransitions() {
        for (mask in 0..7) {
            assertEquals(when {
                mask and 1 != 0 -> BattleResult.HOME
                mask == 2 -> BattleResult.RETURN
                mask == 4 -> BattleResult.ACTIVE
                else -> BattleResult.WAIT
            }, battleResult(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0))
        }
    }

    @Test fun dynamicAverageDoesNotOverflowOrEnableDisabledResources() {
        assertEquals(0, adjustedRequirement(0, 2000000, 5, false))
        assertEquals(10, adjustedRequirement(7, 10, 1, false))
        assertEquals(8, adjustedRequirement(7, 10, 1, true))
        assertEquals(1999999, adjustedRequirement(2000000, 1999999, 2048, true))
        assertEquals(Int.MAX_VALUE, adjustedRequirement(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, true))
    }

    @Test fun builderSettingsAndFullStorage() {
        val partial = ResourcesPercentage(17, 100)
        val full = ResourcesPercentage(96, 96)
        assertEquals(BuilderMode.STOP, builderMode(false, partial, false, true, true))
        assertEquals(BuilderMode.STOP, builderMode(true, null, false, false, false))
        assertEquals(BuilderMode.STOP, builderMode(true, full, true, true, false))
        assertEquals(BuilderMode.GOLD, builderMode(true, partial, true, false, false))
        assertEquals(BuilderMode.CART, builderMode(true, partial, true, false, true))
        assertEquals(BuilderMode.GOLD, builderMode(true, partial, true, true, true))
        assertEquals(BuilderMode.CART, builderMode(true, full, false, false, false))
        assertEquals(BuilderMode.CART, builderMode(true, ResourcesPercentage(100, 95), true, false, false))
        assertEquals(BuilderMode.GOLD, builderMode(true, ResourcesPercentage(95, 96), true, false, false))
    }

    @Test fun roundCountStopAndCollectionFailure() = runBlocking {
        val events = mutableListOf<Int>()
        suspend fun run(count: Int, stop: Int = Int.MAX_VALUE, battleOK: Boolean = true, collectOK: Boolean = true): Boolean {
            events.clear()
            var index = 0
            return runBuilderRounds(count, { if (++index > stop) BuilderMode.STOP else BuilderMode.GOLD },
                { _, i, total -> assertEquals(count, total); events.add(i); battleOK },
                { events.add(-1); collectOK })
        }
        assertTrue(run(-1))
        assertTrue(events.isEmpty())
        assertTrue(run(0))
        assertTrue(events.isEmpty())
        assertTrue(run(6))
        assertEquals(listOf(1, 2, 3, 4, 5, -1, 6), events)
        assertTrue(run(9, stop = 2))
        assertEquals(listOf(1, 2), events)
        assertFalse(run(7, collectOK = false))
        assertEquals(listOf(1, 2, 3, 4, 5, -1), events)
        assertFalse(run(7, battleOK = false))
        assertEquals(listOf(1), events)
    }

    @Test fun trainingIsNeverMarkedCompleteOnFailure() = runBlocking {
        for (mask in 0..15) {
            val enabled = mask and 1 != 0
            val due = mask and 2 != 0
            val success = mask and 4 != 0
            val recovered = mask and 8 != 0
            val events = mutableListOf<String>()
            val ok = runBuilderTraining(enabled, { events.add("due"); due },
                { events.add("train"); success }, { events.add("home"); recovered }, { events.add("stamp") })
            assertEquals(!enabled || !due || recovered, ok)
            assertEquals(enabled, "due" in events)
            assertEquals(enabled && due, "train" in events)
            assertEquals(enabled && due, "home" in events)
            assertEquals(mask == 15, "stamp" in events)
        }
    }

    @Test fun noFalseMatchesOnFailedOcrOrSmallTargets() {
        val goal = Resources(1, 2, 3)
        assertFalse(matchesOpponent(goal, null, false, 1))
        assertTrue(matchesOpponent(Resources(), null, false, 1))
        for (n in 1..9) assertFalse(matchesOpponent(Resources(n), Resources(), false, 10))
        for (below in listOf(Resources(0, 2, 3), Resources(1, 1, 3), Resources(1, 2, 2)))
            assertFalse(matchesOpponent(goal, below, false, 3))
        assertFalse(matchesOpponent(goal, goal, true, 2))
        assertTrue(matchesOpponent(goal, goal, true, 3))
        assertFalse(matchesOpponent(Resources(-1, 2, 3), goal, false, 3))
    }

    @Test fun donationDoesNotOverrideDisabledAttackOrMissingImage() {
        for (active in listOf(true, false)) {
            assertFalse(needsDonationFarming(false, active, ResourcesPercentage(0, 24), null, 25, 80))
            assertFalse(needsDonationFarming(true, active, null, 0, 25, 80))
            assertFalse(needsDonationFarming(true, active, ResourcesPercentage(0, 24), 1, 80, 25))
            assertTrue(needsDonationFarming(true, active, ResourcesPercentage(0, 24), null, 25, 80))
            assertTrue(needsDonationFarming(true, active, ResourcesPercentage(0, 100), 24, 25, 80))
            assertEquals(active, needsDonationFarming(true, active, ResourcesPercentage(0, 25), 79, 25, 80))
            assertFalse(needsDonationFarming(true, active, ResourcesPercentage(0, 80), 80, 25, 80))
        }
    }

    @Test fun wallBudgetUsesTheCorrectWorldAndNeverRoundsUp() {
        assertEquals("upgrade_wall_threshold", wallThresholdKey(BaseType.Main).key)
        assertEquals("builder_base_upgrade_wall_threshold", wallThresholdKey(BaseType.Builder).key)
        assertEquals(0, wallsWithinBudget(1000, 100, 85, 151))
        assertEquals(1, wallsWithinBudget(1000, 100, 85, 150))
        assertEquals(0, wallsWithinBudget(1000, 85, 85, 1))
        assertEquals(0, wallsWithinBudget(1000, 95, 85, 0))
        assertEquals(0, wallsWithinBudget(1000, 0, 85, 10))
        assertEquals(10, wallsWithinBudget(Int.MAX_VALUE, 100, 25, 1))
        for (pct in 1..100) for (threshold in 25..100) for (cost in listOf(1, 101, 345_678, 10_000_000)) {
            val amount = 1_000_000 * pct
            val walls = wallsWithinBudget(amount, pct, threshold, cost)
            assertTrue(walls in 0..10)
            assertTrue(walls == 0 || amount - walls * cost >= 1_000_000 * threshold)
        }
    }

    @Test fun lastWorkerReservedForWallsOnly() {
        for (saved in listOf(true, false)) for (wall in listOf(true, false)) {
            assertFalse(workerCanBuild(WorkerInfo(0, 6), saved, wall))
            assertFalse(workerCanBuild(WorkerInfo(0, 0), saved, wall))
            assertFalse(workerCanBuild(WorkerInfo(2, 1), saved, wall))
            assertEquals(!saved || wall, workerCanBuild(WorkerInfo(1, 3), saved, wall))
            assertTrue(workerCanBuild(WorkerInfo(2, 3), saved, wall))
        }
    }
}
