package com.coc.suncode.jar.code.mainbase.attack

import com.coc.suncode.jar.code.universal.battlePhase
import com.coc.suncode.jar.code.universal.Phase
import android.graphics.Point
import android.os.SystemClock
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.universal.BattleAccess
import com.coc.suncode.jar.code.universal.recognizer.Resources
import com.coc.suncode.jar.code.universal.recognizer.opponentCounters
import kotlin.math.abs
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private suspend fun place(point: Point, duration: Long) {
    // A stationary hold drops a stack without dragging the camera. Always
    // release on cancellation, including a diagnostic stop or profile switch.
    TouchActions.touchDown(point.x.toFloat(), point.y.toFloat(), 1)
    try {
        delay(duration)
    } finally {
        withContext(NonCancellable) { TouchActions.touchUp(1) }
    }
    delay(230)
}

private fun ArmyCard.available(f: CaptureResult) = battleCards(f).any {
    it.type == type && abs(it.x - x) <= 3
}

private suspend fun BattleAccess.select(
    card: ArmyCard, validate: (CaptureResult) -> Boolean
): Boolean {
    val before = freshFrame() ?: return false
    if (!validate(before)) return false
    if (selectedCard(before, card.x)) return true
    if (!card.available(before) || !present()) return false
    // Stay above machine selection/switch buttons at the bottom of the card.
    TouchActions.tap(card.x, 640, isJitter = false, delayTime = 290)
    // The bar animates upward. Do not tap the card again while it is moving:
    // on a deployed hero a second tap can instead activate a skill.
    var stable = 0
    repeat(6) {
        val after = freshFrame() ?: return false
        if (!validate(after)) {
            attackEvent("stage=main_deploy action=selection_changed x=${card.x}")
            return false
        }
        stable = if (selectedCard(after, card.x)) stable + 1 else 0
        if (stable == 2) return true
        delay(135)
    }
    attackEvent("stage=main_deploy action=selection_timeout x=${card.x}")
    return false
}

// Probe the outer edge of the default isometric map. Each probe must still
// show the same selected card and the same qualified opponent. A blocked
// tile leaves the Next button visible, so it cannot count as a deployment.
internal suspend fun deployFromScout(
    gate: BattleAccess,
    initial: List<ArmyCard>,
    loot: Resources,
    requireDark: Boolean,
    cutoff: Long
): Boolean {
    val troops = initial.filter { it.unit }
    val first = troops.firstOrNull() ?: return false
    fun eligible(f: CaptureResult): Boolean = SystemClock.elapsedRealtime() < cutoff &&
        battlePhase(f) == Phase.SCOUT && opponentCounters(f, requireDark) == loot
    attackEvent("stage=main_deploy action=deploy_check count=${troops.size}")
    if (!gate.select(first, ::eligible)) {
        attackEvent("stage=main_deploy action=not_selected x=${first.x}")
        return false
    }
    attackEvent("stage=main_deploy action=selected x=${first.x}")
    var zone: Point? = null
    val edges = listOf(Point(247, 475), Point(201, 464), Point(155, 409), Point(295, 484),
        Point(236, 221), Point(193, 235), Point(982, 188), Point(1041, 248))
    for (point in edges) {
        val frame = gate.freshFrame() ?: return false
        if (!eligible(frame) || !selectedCard(frame, first.x) || !gate.present()) {
            attackEvent("stage=main_deploy action=probe_blocked x=${first.x}")
            return false
        }
        attackEvent("stage=main_deploy action=probe x=${point.x} y=${point.y}")
        place(point, 420)
        var after = gate.freshFrame() ?: return false
        if (battlePhase(after) == Phase.OTHER) {
            delay(230)
            after = gate.freshFrame() ?: return false
        }
        if (battlePhase(after) == Phase.FIGHT) {
            zone = point
            break
        }
        if (!eligible(after)) {
            attackEvent("stage=main_deploy action=probe_changed x=${point.x} y=${point.y}")
            return false
        }
    }
    val edge = zone ?: return false
    attackEvent("stage=main_deploy action=battle x=${edge.x} y=${edge.y}")
    val until = SystemClock.elapsedRealtime() + 75_000
    fun fighting(frame: CaptureResult) = SystemClock.elapsedRealtime() < until && battlePhase(frame) == Phase.FIGHT
    var confirmed = 0
    val exhausted = mutableSetOf<Int>()
    suspend fun evidence(frame: CaptureResult) {
        if (!fighting(frame)) return
        for (card in troops) {
            if (!spentCard(frame, card.x) || !exhausted.add(card.x)) continue
            confirmed++
            attackEvent("stage=main_deploy action=" + (if (confirmed == 1) "unit_used" else "stack_used") +
                " x=${card.x} count=$confirmed")
        }
    }
    suspend fun stack(card: ArmyCard, location: Point) {
        val before = gate.freshFrame() ?: return
        if (!fighting(before)) return
        evidence(before)
        if (spentCard(before, card.x)) return
        if (!gate.select(card, ::fighting)) return
        for (duration in listOf(1_250L, 2_300L, 2_300L, 1_800L)) {
            val live = gate.freshFrame() ?: return
            if (!fighting(live) || !selectedCard(live, card.x) || !gate.present()) return
            place(location, duration)
            val after = gate.freshFrame() ?: return
            evidence(after)
            if (spentCard(after, card.x) || !selectedCard(after, card.x)) return
        }
    }
    // Use only ordinary troops, heroes and spells already on the bar. Never
    // scroll to donations, select reinforcements or touch battle boosters.
    for (card in troops) {
        if (!gate.present() || SystemClock.elapsedRealtime() >= until) break
        stack(card, edge)
    }
    attackEvent("stage=main_deploy action=during count=$confirmed")
    for (hero in initial.filter { it.type == CardType.HERO }) {
        if (!gate.present() || SystemClock.elapsedRealtime() >= until) break
        if (!gate.select(hero, ::fighting)) continue
        val f = gate.freshFrame() ?: break
        if (fighting(f) && selectedCard(f, hero.x) && gate.present()) place(edge, 60)
    }
    // Spells target the approach from the verified entry toward the core.
    for (spell in initial.filter { it.type == CardType.SPELL }) {
        val location = Point((edge.x * 2 + 640) / 3, (edge.y * 2 + 350) / 3)
        if (!gate.present() || SystemClock.elapsedRealtime() >= until) break
        stack(spell, location)
    }
    if (confirmed == 0) {
        gate.freshFrame()?.let { evidence(it) }
    }
    // An ongoing battle must always enter result monitoring, including a
    // partial drop. The diagnostic receipt additionally requires actual use.
    attackEvent("stage=main_deploy action=" + (if (confirmed > 0) "deployed" else "partial") +
        " count=$confirmed total=${troops.size}")
    return true
}
