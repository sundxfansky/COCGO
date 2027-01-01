package com.coc.suncode.jar.code.universal.buildings.upgrade

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstantBuildPolicyTest {
    @Test fun priceNeedsTwoMatchingPositiveReaders() {
        assertEquals(12, verifiedGemCost(listOf(1, 2), " 12 "))
        assertNull(verifiedGemCost(emptyList(), "9999"))
        assertNull(verifiedGemCost(listOf(0), "0"))
        assertNull(verifiedGemCost(listOf(0, 2), "02"))
        assertNull(verifiedGemCost(listOf(12), "12"))
        assertNull(verifiedGemCost(listOf(1, 2), "2"))
        assertNull(verifiedGemCost(listOf(1), "I"))
        assertNull(verifiedGemCost(List(11) { 9 }, "99999999999"))
    }

    @Test fun promptMustDescribeTheSameTypeOfSpending() {
        assertEquals(2, finishPromptCost("是否花费 2 颗宝石立即完成升级？"))
        assertEquals(23, finishPromptCost("立即完成\n要消耗23个宝石吗？"))
        listOf("", "确定", "购买2宝石", "消耗2宝石", "立即完成", "花费02宝石立即完成",
            "花费 2 宝石购买资源立即完成", "花费 2 宝石立即完成 3 项", "花费 0 宝石立即完成",
            "花费 2.9 宝石立即完成", "立即完成 消耗宝石不足").forEach { assertNull(it, finishPromptCost(it)) }
    }

    private fun runScenario(
        limit: BuildLimit? = BuildLimit(1, 3),
        first: BuildQuote? = BuildQuote(2, 600, 550), second: BuildQuote? = first,
        p1: Int? = 2, p2: Int? = p1, lostAt: Int = -1, changedAt: Int = -1,
        after: BuildLimit? = null
    ): Pair<InstantResult, List<String>> = runBlocking {
        var check = 0
        var quote = 0
        var prompt = 0
        val actions = mutableListOf<String>()
        val result = guardedInstantBuild(
            limit = { if (check == changedAt) after else limit },
            foreground = { ++check != lostAt },
            quote = { if (++quote == 1) first else second },
            open = { actions.add("open") },
            confirmation = { if (++prompt == 1) p1 else p2 },
            submit = { actions.add("submit") },
            settle = {}
        )
        result to actions
    }

    @Test fun thresholdIsExclusiveAndAnUnknownCostCannotOpenTheDialog() {
        val none = InstantResult.SKIP to emptyList<String>()
        for (n in listOf(-1, 0, 3, 4, Int.MAX_VALUE)) {
            assertEquals(none, runScenario(first = BuildQuote(n, 600, 550)))
        }
        assertEquals(none, runScenario(limit = null))
        assertEquals(none, runScenario(first = null, limit = BuildLimit(1, Int.MAX_VALUE)))
        assertEquals(none, runScenario(second = null))
        assertEquals(none, runScenario(second = BuildQuote(2, 601, 550)))
        assertEquals(none, runScenario(second = BuildQuote(1, 600, 550)))
        assertEquals(InstantResult.CONFIRMED to listOf("open", "submit"), runScenario())
    }

    @Test fun missingOrMismatchedPromptBlocksTheFinalTap() {
        val review = InstantResult.REVIEW to listOf("open")
        for (n in listOf(null, 0, 1, 3, 9999)) {
            assertEquals(review, runScenario(p1 = n))
            assertEquals(review, runScenario(p2 = n))
        }
    }

    @Test fun leavingTheGameOrChangingAccountsOrSettingsInvalidatesTheQuote() {
        for (position in 1..6) {
            val expected = if (position <= 3) InstantResult.SKIP to emptyList()
                else InstantResult.REVIEW to listOf("open")
            assertEquals(expected, runScenario(lostAt = position))
            assertEquals(expected, runScenario(changedAt = position))
            assertEquals(expected, runScenario(changedAt = position, after = BuildLimit(2, 3)))
            assertEquals(expected, runScenario(changedAt = position, after = BuildLimit(1, 7)))
        }
    }
}
