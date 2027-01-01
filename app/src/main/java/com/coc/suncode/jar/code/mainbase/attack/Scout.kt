package com.coc.suncode.jar.code.mainbase.attack

import com.coc.suncode.jar.code.universal.battlePhase
import com.coc.suncode.jar.code.universal.Phase
import android.os.SystemClock
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.universal.BattleAccess
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.recognizer.Resources
import com.coc.suncode.jar.code.universal.recognizer.opponentCounters
import com.coc.suncode.jar.code.universal.villageScreen
import kotlinx.coroutines.delay

internal suspend fun BattleAccess.freshFrame(): CaptureResult? {
    if (!present()) return null
    val frame = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult ?: return null
    return frame.takeIf { present() }
}

// A scout times out into a *real* battle. Never return early on a budget
// limit, uncertain amount or unrecognized card without attempting this exit.
// Require the Next control on two frames. Never surrender an ongoing fight.
private suspend fun BattleAccess.leaveScout(): Boolean {
    val first = freshFrame() ?: return false
    if (battlePhase(first) != Phase.SCOUT) return false
    delay(125)
    if (battlePhase(freshFrame() ?: return false) != Phase.SCOUT || !present()) return false
    TouchActions.tap(92, 538, isJitter = false, delayTime = 450)
    attackEvent("stage=main_search action=leave_scout stableFrames=2")
    val end = SystemClock.elapsedRealtime() + 24_000
    var stable = 0
    while (SystemClock.elapsedRealtime() < end) {
        val f = freshFrame() ?: return false
        if (battlePhase(f) in setOf(Phase.FIGHT, Phase.RESULT)) return false
        val screen = villageScreen(f)
        if (screen == VillageScreen.DIALOG) {
            attackEvent("stage=main_search action=exit_dialog tapped=false")
            return false
        }
        stable = if (screen == VillageScreen.MAIN) stable + 1 else 0
        if (stable == 2) {
            attackEvent("stage=main_search action=search_return stableFrames=2")
            return true
        }
        delay(275)
    }
    return false
}

// This branch is entered only after the ordinary green army confirmation.
// The CN layout already offers unit deployment, with no second Attack CTA.
internal suspend fun scoutAndDeploy(
    gate: BattleAccess,
    deadline: Long,
    maxOpponents: Int,
    exitOnly: Boolean,
    requireDark: Boolean,
    decide: suspend (Resources, Int) -> Boolean
): Boolean {
    var submitted = 1
    var previous: Resources? = null
    var changed = true
    var opened = SystemClock.elapsedRealtime()
    suspend fun abort(reason: String): Boolean {
        attackEvent("stage=main_search action=$reason count=$submitted")
        if (!gate.leaveScout()) attackEvent("stage=main_search action=exit_unverified tapped=false")
        return false
    }
    while (gate.present()) {
        val f = gate.freshFrame() ?: return false
        val phase = battlePhase(f)
        val now = SystemClock.elapsedRealtime()
        if (phase != Phase.SCOUT) {
            if (phase != Phase.OTHER || villageScreen(f) in setOf(VillageScreen.DIALOG, VillageScreen.MAIN)) {
                attackEvent("stage=main_search action=unexpected_scene tapped=false")
                return false
            }
            // A cloud transition must precede another debit when two villages
            // have identical amounts. Never bill the same stable frame twice.
            changed = true
            if (now - opened >= 25_000L) return abort("timeout")
            delay(220)
            continue
        }
        if (now >= deadline || now - opened > 19_000L) return abort("timeout")
        val loot = opponentCounters(f, requireDark)
        if (!changed && loot == previous) {
            if (now - opened >= 4_000) return abort("same_scout")
            delay(150)
            continue
        }
        if (loot == null) {
            if (now - opened >= 9_000) return abort("stop_unconfirmed_loot")
            delay(220)
            continue
        }
        delay(160)
        val second = gate.freshFrame() ?: return false
        if (battlePhase(second) != Phase.SCOUT || opponentCounters(second, requireDark) != loot) {
            if (SystemClock.elapsedRealtime() - opened > 10_000) return abort("stop_unconfirmed_loot")
            continue
        }
        val accepted = decide(loot, submitted)
        if (exitOnly || (!accepted && submitted >= maxOpponents)) return abort("budget")
        if (SystemClock.elapsedRealtime() >= minOf(deadline, opened + 19_000)) return abort("timeout")
        val current = gate.freshFrame() ?: return false
        if (battlePhase(current) != Phase.SCOUT || opponentCounters(current, requireDark) != loot) {
            return abort("changed_scout")
        }
        if (accepted) {
            val cards = battleCards(current)
            if (cards.none { it.unit } || cards != battleCards(second)) return abort("missing_cards")
            val started = deployFromScout(gate, cards, loot, requireDark, minOf(deadline, opened + 23_000))
            if (!started) return abort("no_deployment")
            return true
        }
        if (!gate.present()) return false
        TouchActions.tap(1171, 497, isJitter = false, delayTime = 350)
        previous = loot
        changed = false
        opened = SystemClock.elapsedRealtime()
        submitted++
        attackEvent("stage=main_search action=next count=$submitted")
    }
    return false
}
