package com.coc.suncode.jar.code.mainbase.attack

import com.coc.suncode.jar.code.universal.battlePhase
import com.coc.suncode.jar.code.universal.Phase
import com.coc.suncode.jar.code.universal.resultButton
import com.coc.suncode.jar.code.universal.hasArmyConfirm
import com.coc.suncode.jar.code.mainbase.others.deployOthers
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.delayWithMultiplier
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.GameVersion
import com.coc.suncode.jar.code.universal.BattleResult
import com.coc.suncode.jar.code.universal.BattleAccess
import com.coc.suncode.jar.code.universal.BattleRoute
import com.coc.suncode.jar.code.universal.TrainingGuard
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.battleResult
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.enterMainScreen
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.killGame
import com.coc.suncode.jar.code.universal.smalltools.runGame
import com.coc.suncode.jar.ui.schema.Schema
import kotlinx.coroutines.delay
import kotlin.coroutines.coroutineContext
import android.os.SystemClock
import com.coc.suncode.jar.code.universal.recognizer.findButtonByText

suspend fun mainBaseAttack(): Boolean {
    if (!getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.AUTO_ATTACK.key) || !TrainingGuard.ready(BaseType.Main)) return true
    val gate = BattleAccess(BattleRoute.NORMAL)
    if (!gate.present()) return false
    // Skip post-battle logic if no battle was started (e.g. cooldown, timeout, insufficient gold)
    val battleStarted = searchOpponentsAndDeployTroops()
    if (!gate.present()) return false
    if (!battleStarted) {
        attackEvent("stage=main_search action=no_battle")
        if (coroutineContext[AttackTrace] != null) return false
        if (InGamesVars.currentGameVersion == GameVersion.CN) {
            val frame = gate.freshFrame() ?: return false
            if (battlePhase(frame) != Phase.OTHER || villageScreen(frame) !in
                setOf(VillageScreen.MAIN, VillageScreen.ARMY) && !hasArmyConfirm(frame)) return false
        }
        return enterMainScreen()
    }
    val maxDurationMs = 3 * 60 * 1000L // Maximum battle wait time: 3 minutes
    val startTime = SystemClock.elapsedRealtime()
    val isRestartGame = getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.RESTART_GAME.key)
    if (isRestartGame) {
        ShowMessage("部署完成，准备重启游戏")
        killGame()
        delayWithMultiplier(1000)
        runGame()
    } else if (InGamesVars.currentGameVersion == GameVersion.CN) {
        return waitForOrdinaryResult(gate)
    } else {
        val speedUpEnabled = getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.SPEED_UP_BATTLE.key)
        // The speed toggle only appears later in the battle (e.g. once the opponent's defenses
        // are mostly cleared), not right after deployment, so this is polled every pass alongside
        // the end-battle check rather than attempted once up front.
        var speedUpTapsRemaining = if (speedUpEnabled) 2 else 0
        var unknownPasses = 0
        var snapshotAt = 0L
        while (true) {
            if (!gate.present()) return false
            val elapsed = SystemClock.elapsedRealtime() - startTime

            // Force exit if battle has exceeded the maximum allowed duration
            if (elapsed >= maxDurationMs) {
                attackEvent("stage=main_result action=timeout")
                return false
            }

            // Show remaining minutes with 1 decimal place
            val remainingMinutes = (maxDurationMs - elapsed) / 60000.0

            ShowMessage("账号${InGamesVars.currentAccountNumber}，对战中，${"%.1f".format(remainingMinutes)}分钟后强制退出对战")
            // Reward selection can cover the battle controls while the fight is still active.
            if (findMultiColorsUntil(schemas = MyColors.BattleRewardSchemas, duration = 100) != null) {
                if (coroutineContext[AttackTrace] != null || !gate.present()) return false
                TouchActions.tap(390, 340, delayTime = 2500)
                continue
            }
            val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return false
            val scene = villageScreen(frame)
            if (scene !in setOf(VillageScreen.MAIN, VillageScreen.UNKNOWN, VillageScreen.BATTLE, VillageScreen.SETTLEMENT)) return false
            suspend fun returnHome() = findButtonByText(412, 486, 876, 711, "回营")
                ?: findButtonByText(412, 486, 876, 711, "返回村庄")
            val back = findMultiColors(MyColors.MainBackToCamp, byteBuffer = frame, increment = 1)
                ?: if (scene == VillageScreen.UNKNOWN || scene == VillageScreen.SETTLEMENT) returnHome() else null
            val ongoing = scene == VillageScreen.BATTLE || listOf(MyColors.EndBattle, MyColors.EndBattle2).any {
                findMultiColors(it, byteBuffer = frame, increment = 1) != null
            }
            when (battleResult(scene == VillageScreen.MAIN, back != null, ongoing)) {
                BattleResult.HOME -> break
                BattleResult.RETURN -> {
                    attackEvent("stage=main_result action=settlement")
                    val current = findMultiColors(MyColors.MainBackToCamp, increment = 1) ?: returnHome() ?: continue
                    if (back != current || !gate.present()) return false
                    TouchActions.tap(current.x, current.y, isJitter = false, delayTime = 1500)
                    break
                }
                BattleResult.WAIT -> {
                    if (++unknownPasses == 1) attackEvent("stage=main_result action=waiting")
                    if (unknownPasses >= 10) {
                        ShowMessage.record("VillageCheck stage=main_result action=stop_unknown")
                        return false
                    }
                    delay(500)
                    continue
                }
                BattleResult.ACTIVE -> unknownPasses = 0
            }

            if (elapsed >= snapshotAt && coroutineContext[AttackTrace] != null) {
                snapshotAt = elapsed + 15_000
                attackEvent("stage=main_result action=during")
            }
            if (speedUpTapsRemaining > 0) {
                val speedButton = findMultiColors(schema = MyColors.SpeedUpButton)
                if (speedButton != null && gate.present()) {
                    TouchActions.tap(speedButton.x, speedButton.y, delayTime = 500)
                    speedUpTapsRemaining--
                }
            }

            if (gate.present()) deployOthers(repetitionTime = 1)
            delay(500)
        }
    }
    return enterMainScreen(isRestartGame)
}

// Never use the old unconditional deployment sweep while waiting for the
// modern result banner. A coloured rectangle alone does not authorize Return.
private suspend fun waitForOrdinaryResult(gate: BattleAccess): Boolean {
    val deadline = SystemClock.elapsedRealtime() + 215_000L
    var nextEvidence = 0L
    var unknownSince = 0L
    var speed = if (getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.SPEED_UP_BATTLE.key)) 2 else 0
    while (SystemClock.elapsedRealtime() < deadline) {
        val frame = gate.freshFrame() ?: return false
        val now = SystemClock.elapsedRealtime()
        when (battlePhase(frame)) {
            Phase.FIGHT -> {
                unknownSince = 0
                if (now >= nextEvidence) {
                    attackEvent("stage=main_result action=during")
                    nextEvidence = now + 15_000
                }
                if (speed > 0 && getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.SPEED_UP_BATTLE.key)) {
                    val p = findMultiColors(MyColors.SpeedUpButton, byteBuffer = frame, increment = 1)
                    if (p != null && p.x in 1189..1268 && p.y in 368..455) {
                        val next = gate.freshFrame() ?: return false
                        if (battlePhase(next) == Phase.FIGHT &&
                            p == findMultiColors(MyColors.SpeedUpButton, byteBuffer = next, increment = 1) && gate.present()) {
                            TouchActions.tap(p.x, p.y, isJitter = false, delayTime = 750)
                            speed--
                        }
                    }
                }
            }
            Phase.RESULT -> {
                resultButton(frame)?.let { return finishOrdinaryResult(gate, it) }
                if (unknownSince == 0L) unknownSince = now
                if (now - unknownSince >= 15_000) return false
            }
            Phase.SCOUT -> return false
            Phase.OTHER -> {
                if (unknownSince == 0L) {
                    unknownSince = now
                    attackEvent("stage=main_result action=waiting")
                }
                if (now - unknownSince > 18_000) {
                    attackEvent("stage=main_result action=stop_unknown tapped=false")
                    return false
                }
            }
        }
        delay(850)
    }
    attackEvent("stage=main_result action=timeout")
    return false
}
