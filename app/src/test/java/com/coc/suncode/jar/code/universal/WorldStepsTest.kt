package com.coc.suncode.jar.code.universal

import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.WorkerAndResearch
import com.coc.suncode.jar.code.universal.buildings.WorkerInfo
import com.coc.suncode.jar.ui.schema.details.MainBaseSettings as Main
import com.coc.suncode.jar.ui.schema.details.BuilderBaseSettings as Builder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WorldStepsTest {
    private fun plan(
        world: BaseType, off: Set<String> = emptySet(), pluginsOff: Set<String> = emptySet(), fail: Int = -1
    ): Pair<Boolean, List<String>> = runBlocking {
        val calls = mutableListOf<String>()
        val result = runWorldSteps(world, { it !in off }, { it !in pluginsOff }, {}) {
            calls.add(it.id)
            calls.lastIndex != fail
        }
        result to calls
    }

    @Test fun disabledWorldNeverTouchesAModuleOrOpensAGame() {
        assertTrue(plan(BaseType.Builder, setOf(Builder.ENABLED.key)).second.isEmpty())
        assertTrue(plan(BaseType.Main, setOf(Main.ENABLED.key)).second.isEmpty())
        assertFalse(plan(BaseType.Builder).second.contains("collection.achievements"))
        assertTrue(plan(BaseType.Main).second.contains("collection.achievements"))
    }

    @Test fun switchCombinations() {
        val noAttack = plan(BaseType.Main, setOf(Main.AUTO_ATTACK.key, Main.MANUAL_TRAINING.key)).second
        assertFalse(noAttack.contains("main_attack.train"))
        assertFalse(noAttack.contains("main_attack.attack"))
        assertTrue(noAttack.contains("main_attack.tournament"))
        assertFalse(plan(BaseType.Main).second.contains("main_attack.train"))
        assertTrue(plan(BaseType.Main).second.contains("main_attack.attack"))
        val noNight = plan(BaseType.Builder, setOf(Builder.BUILDER_BASE_FARMING.key)).second
        assertFalse(noNight.any { it.startsWith("builder_attack.") })
        assertTrue(noNight.contains("builder_research.research"))
    }

    @Test fun everyGateAndEveryPluginIsEnforced() {
        for ((world, steps) in listOf(BaseType.Main to mainSteps, BaseType.Builder to builderSteps)) {
            for (step in steps) {
                val off = step.anyOf.map { it.key }.toSet()
                if (off.isNotEmpty()) assertFalse(step.id, step.id in plan(world, off).second)
                for (gate in step.anyOf) {
                    val otherOff = (off - gate.key) + listOfNotNull(step.unless?.key)
                    assertTrue(gate.key, step.id in plan(world, otherOff).second)
                }
                if (step.feature != "core") assertFalse(step.id in plan(world, setOf(Main.MANUAL_TRAINING.key), setOf(step.feature)).second)
            }
        }
    }

    @Test fun stopAtEveryFailureWithoutDispatchingLaterActions() {
        for ((world, steps) in listOf(BaseType.Main to mainSteps, BaseType.Builder to builderSteps)) {
            val off = setOf(Main.MANUAL_TRAINING.key)
            assertEquals(steps.map { it.id }, plan(world, off).second)
            for (i in steps.indices) {
                val (result, called) = plan(world, off, fail = i)
                assertEquals(steps.take(i + 1).map { it.id }, called)
                assertEquals(world == BaseType.Builder && steps[i].id == "core.enter_builder", result)
            }
        }
    }

    @Test fun settingsAreRecheckedBetweenActions() = runBlocking {
        var playing = true
        var calls = 0
        assertTrue(runWorldSteps(BaseType.Builder, { playing }, { true }, {}) {
            calls++
            playing = false
            true
        })
        assertEquals(1, calls)
    }

    @Test fun recoveredTrainingFailureBlocksBattleForOnePassOnly() = runBlocking {
        for (world in BaseType.entries) {
            val calls = mutableListOf<String>()
            assertTrue(runWorldSteps(world, { it != Main.MANUAL_TRAINING.key }, { true }, {}) {
                calls += it.action
                if (it.action == "train") TrainingGuard.unavailable(world)
                true
            })
            assertTrue("train" in calls)
            assertFalse("attack" in calls || "tournament" in calls)
            assertTrue(TrainingGuard.ready(if (world == BaseType.Main) BaseType.Builder else BaseType.Main))
            assertTrue(plan(world, setOf(Main.MANUAL_TRAINING.key)).second.any { it.endsWith(".attack") })
        }
    }

    @Test fun invalidWorkerCountsDoNotAuthorizeBuilding() {
        for (text in listOf("12/53", "3/1", "1/0", "1/22", "0/0", "not 1/3", "1/3 0/1", "171", "")) {
            assertEquals(text, WorkerInfo(0, 0), WorkerAndResearch.parseWorkerInfo(text))
        }
        assertEquals(WorkerInfo(1, 3), WorkerAndResearch.parseWorkerInfo("I ／ 3"))
    }
}
