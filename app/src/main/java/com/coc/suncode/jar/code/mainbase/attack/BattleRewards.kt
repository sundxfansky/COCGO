package com.coc.suncode.jar.code.mainbase.attack

import com.coc.suncode.jar.code.universal.rewardStep
import com.coc.suncode.jar.code.universal.RewardStep
import com.coc.suncode.jar.code.universal.resultButton
import com.coc.suncode.jar.code.universal.ResultButton
import android.os.SystemClock
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.universal.BattleAccess
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.dismissVillageOverlay
import kotlinx.coroutines.delay

// This routine is reachable only from a twice-verified settlement for the
// current match. No shop, reroll, inventory or generic confirmation actions.
internal suspend fun finishOrdinaryResult(gate: BattleAccess, button: ResultButton): Boolean {
    attackEvent("stage=main_result action=settlement")
    delay(240)
    val current = gate.freshFrame() ?: return false
    if (resultButton(current) != button || !gate.present()) return false
    TouchActions.tap(641, 618, isJitter = false, delayTime = 1_000)
    val end = SystemClock.elapsedRealtime() + 95_000
    var main = 0
    var homeSince = 0L
    var acknowledged = false
    var last: RewardStep? = null
    var steps = 0
    var changed = SystemClock.elapsedRealtime()
    while (SystemClock.elapsedRealtime() < end) {
        val f = gate.freshFrame() ?: return false
        val scene = villageScreen(f)
        main = if (scene == VillageScreen.MAIN) main + 1 else 0
        if (main == 1) homeSince = SystemClock.elapsedRealtime()
        // Do not finish during a transient home frame before a delayed bonus.
        if (main >= 2 && SystemClock.elapsedRealtime() - homeSince >= 3500L) {
            attackEvent("stage=main_result action=returned stableFrames=$main")
            return true
        }
        if (scene == VillageScreen.STAR_BONUS) {
            if (acknowledged || !gate.present()) return false
            attackEvent("stage=main_result action=reward_star")
            if (!gate.present() || !dismissVillageOverlay(scene, end)) return false
            acknowledged = true
            changed = SystemClock.elapsedRealtime()
            continue
        }
        if ((button == ResultButton.REWARD || acknowledged) && scene == VillageScreen.REWARD && steps < 16) {
            val step = rewardStep(f)
            if (step != null && step != last) {
                val action = step.screen
                attackEvent("stage=main_result action=reward_${action.name.lowercase()} count=${step.left}")
                delay(220)
                if (rewardStep(gate.freshFrame() ?: return false) != step) continue
                if (!gate.present()) return false
                TouchActions.tap(action.x, action.y, isJitter = false, delayTime = 620)
                last = step
                changed = SystemClock.elapsedRealtime()
                steps++
            }
        }
        if (SystemClock.elapsedRealtime() - changed > 26_000) break
        delay(420)
    }
    attackEvent("stage=main_result action=stop_reward_unknown tapped=false")
    return false
}
