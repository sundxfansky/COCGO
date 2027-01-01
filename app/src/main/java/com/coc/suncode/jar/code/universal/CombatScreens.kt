package com.coc.suncode.jar.code.universal

import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.jar.code.universal.recognizer.TextRecognizer
import com.coc.suncode.jar.code.universal.recognizer.hasLootCounters

// Keep the classifiers in the shared runtime so entry recovery never depends
// on loading an attack plugin. No classifier below sends input.
// The lobby editor and green search confirmation share all three capacity counters.
// Distinguish both from battle and from a partially animated overlay before using any button.
internal fun hasArmyHeader(frame: CaptureResult) = validVillageFrame(frame) && with(frame) {
    near(1221, 52, 0xff8e96) && near(1238, 60, 0xffffff) && near(1249, 55, 0xe67c81) &&
        near(415, 82, 0xebeceb) && near(771, 71, 0xffffff) && near(404, 138, 0x82563f)
}

internal fun hasArmyConfirm(frame: CaptureResult) = hasArmyHeader(frame) && with(frame) {
    near(1056, 631, 0xc3ef91) && near(1083, 653, 0x90d940) &&
        near(1200, 628, 0xc4ef93) && near(1231, 649, 0x90d940) && near(1148, 659, 0x85c93b)
}

internal fun troopDrawer(f: CaptureResult): Boolean = validVillageFrame(f) && with(f) {
    near(25, 386, 0x746a60) && near(33, 401, 0x302a29) && near(228, 429, 0x403533) &&
        near(828, 384, 0x6a6158) && near(1131, 385, 0x6b635a) && near(945, 433, 0x403533)
}

internal enum class ResultButton { HOME, REWARD }

// The banner finishes before the button fades in. A banner alone is read-only.
internal fun settledRibbon(f: CaptureResult, allowFade: Boolean = false) = validVillageFrame(f) && with(f) {
    near(351, 230, 0xc28d1f) && near(402, 203, 0xffeb6f) &&
        near(519, 222, 0xeed577) && near(661, 240, 0xd8aa25) &&
        ((near(757, 220, 0xecc85f) && near(831, 229, 0xefd66a)) ||
            (allowFade && near(757, 220, 0xf0d47c) && near(831, 229, 0xfeea70)))
}

internal fun resultCandidate(f: CaptureResult): ResultButton? {
    if (!settledRibbon(f)) return null
    with(f) {
        if (near(563, 606, 0xb0e34a) && near(574, 639, 0x6cbb1f) &&
            near(711, 601, 0xddf883) && near(696, 642, 0x6cbb1f) &&
            near(596, 610, 0xd3f371)) return ResultButton.HOME
        if (near(533, 603, 0xb9e484) && near(543, 637, 0x82cb2b) &&
            near(726, 599, 0xb9e484) && near(743, 642, 0x7ec929) &&
            near(553, 616, 0xffc43e)) return ResultButton.REWARD
    }
    return null
}

private suspend fun label(f: CaptureResult, left: Int, top: Int, right: Int, bottom: Int, expected: String) =
    TextRecognizer.readLine(f, left, top, right, bottom).replace(Regex("\\s"), "") == expected

internal suspend fun resultButton(f: CaptureResult): ResultButton? {
    if (battlePhase(f) != Phase.RESULT) return null
    val button = resultCandidate(f) ?: return null
    return when (button) {
        ResultButton.HOME -> button.takeIf { label(f, 604, 598, 676, 643, "回营") }
        ResultButton.REWARD -> button.takeIf { label(f, 576, 605, 653, 637, "领取奖励") }
    }
}

internal enum class RewardScreen(val x: Int, val y: Int) {
    SCROLL(647, 372), CARD(665, 626), CHEST(638, 354), ITEM(630, 618)
}

internal data class RewardStep(val screen: RewardScreen, val left: Int = 0)

// Read only complete sequences of dark (used) then illuminated symbols. The
// next input requires a changed count. Never tap a bare progress animation.
private fun remaining(lights: List<Boolean?>): Int? {
    val count = lights.count { it == true }
    if (count == 0 || lights.any { it == null }) return null
    return count.takeIf { lights.drop(lights.size - count).all { it == true } }
}

internal suspend fun rewardStep(f: CaptureResult): RewardStep? {
    if (!validVillageFrame(f)) return null
    with(f) {
        if (near(266, 205, 0x724132) && near(327, 130, 0x976444) &&
            near(1166, 551, 0xf69725) && near(1232, 665, 0xffff2e) &&
            near(451, 364, 0x6d6b83) && near(860, 422, 0x787485) &&
            near(553, 460, 0xf6c223) && near(574, 421, 0xc34628)) {
            val left = remaining(listOf(593, 667, 744).map { x ->
                when {
                    near(x, 609, 0xddf8ff) -> true
                    near(x, 609, 0x19130e, 22) -> false
                    else -> null
                }
            }) ?: return null
            return RewardStep(RewardScreen.SCROLL, left)
        }
        if (near(266, 205, 0x39231b) && near(327, 130, 0x4a3626) &&
            near(1166, 551, 0x7b4c13) && near(1232, 665, 0x808017) &&
            near(589, 614, 0xb4e889) && near(744, 612, 0xb6e88c) &&
            near(584, 641, 0x88d43d) && near(740, 645, 0x87d23c) &&
            label(f, 637, 607, 694, 647, "继续")) return RewardStep(RewardScreen.CARD)
        if (near(157, 425, 0x9e5437) && near(1123, 316, 0xa576cb) &&
            near(939, 503, 0xa8754a) && near(989, 624, 0x8c592a) &&
            near(888, 431, 0xa46f3a) && near(304, 374, 0x362a2c)) {
            // The attempt icons appear before the chest lands on the table.
            // Require the red case itself before spending an attempt.
            val red = (525..740 step 4).sumOf { x ->
                (267..402 step 4).count { y ->
                    val pos = y * rowStride + x * pixelStride
                    val r = buffer.get(pos).toInt() and 255
                    val g = buffer.get(pos + 1).toInt() and 255
                    val b = buffer.get(pos + 2).toInt() and 255
                    r > 96 && r > 2 * g && b < 60
                }
            }
            if (red < 450) return null
            val left = remaining(listOf(548, 605, 663, 718).map { x ->
                when {
                    near(x, 603, 0xb08824, 26) -> true
                    near(x, 603, 0x22160c, 23) -> false
                    else -> null
                }
            }) ?: return null
            return RewardStep(RewardScreen.CHEST, left)
        }
        if (near(1013, 351, 0x9b6d36) && near(878, 419, 0xb48331) &&
            near(215, 412, 0xa97e3f) && near(397, 397, 0xb98733) &&
            near(542, 598, 0xbcea8a) && near(715, 598, 0xbcea8a) &&
            near(541, 635, 0x8bd43a) && near(716, 636, 0x8bd43a) &&
            label(f, 598, 597, 656, 635, "继续")) return RewardStep(RewardScreen.ITEM)
    }
    return null
}

internal enum class Phase { SCOUT, FIGHT, RESULT, OTHER }
// A red button alone can mean surrender, not "end search". The orange Next
// button and loot icons are mandatory before leaving a scout or paying again.
internal fun battlePhase(f: CaptureResult): Phase {
    if (!validVillageFrame(f)) return Phase.OTHER
    with(f) {
        val exit = near(25, 525, 0xfb5a60) && near(37, 551, 0xce0d0e) &&
            near(143, 530, 0xf95c61) && near(153, 548, 0xcf0d0e)
        val back = resultCandidate(f) != null
        if (back && !exit && !hasLootCounters(f)) return Phase.RESULT
        if (!exit || back || !hasLootCounters(f)) return Phase.OTHER
        val next = near(1144, 482, 0xffcb4c) && near(1258, 505, 0xffcb4c) &&
            near(1127, 548, 0xf5711b) && near(1164, 554, 0xf47627) && near(1229, 548, 0xf5721d)
        if (next) return Phase.SCOUT
        // The destruction percentage replaces Next as soon as combat begins.
        val damage = (1211..1259 step 2).sumOf { x ->
            (529..551 step 2).count { y -> near(x, y, 0xffffff, 10) }
        }
        return if (damage > 32 && !near(1144, 482, 0xffcb4c)) Phase.FIGHT else Phase.OTHER
    }
}
