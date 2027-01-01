package com.coc.suncode.jar.code.mainbase.attack

import com.coc.suncode.jar.code.mainbase.others.deployOthers
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.delayWithMultiplier
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.BattleResult
import com.coc.suncode.jar.code.universal.BattleAccess
import com.coc.suncode.jar.code.universal.BattleRoute
import com.coc.suncode.jar.code.universal.TrainingGuard
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.battleResult
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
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

suspend fun mainBaseAttack(): Boolean {
    if (!getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.AUTO_ATTACK.key) || !TrainingGuard.ready(BaseType.Main)) return true
    val gate = BattleAccess(BattleRoute.NORMAL)
    if (!gate.present()) return false
    // Skip post-battle logic if no battle was started (e.g. cooldown, timeout, insufficient gold)
    val battleStarted = searchOpponentsAndDeployTroops()
    if (!gate.present()) return false
    if (!battleStarted) return enterMainScreen()
    val maxDurationMs = 3 * 60 * 1000L // Maximum battle wait time: 3 minutes
    val startTime = System.currentTimeMillis()
    val isRestartGame = getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.RESTART_GAME.key)
    if (isRestartGame) {
        ShowMessage("部署完成，准备重启游戏")
        killGame()
        delayWithMultiplier(1000)
        runGame()
    } else {
        val speedUpEnabled = getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.SPEED_UP_BATTLE.key)
        // The speed toggle only appears later in the battle (e.g. once the opponent's defenses
        // are mostly cleared), not right after deployment, so this is polled every pass alongside
        // the end-battle check rather than attempted once up front.
        var speedUpTapsRemaining = if (speedUpEnabled) 2 else 0
        var unknownPasses = 0
        while (true) {
            if (!gate.present()) return false
            val elapsed = System.currentTimeMillis() - startTime

            // Force exit if battle has exceeded the maximum allowed duration
            if (elapsed >= maxDurationMs) {
                killGame()
                break
            }

            // Show remaining minutes with 1 decimal place
            val remainingMinutes = (maxDurationMs - elapsed) / 60000.0

            ShowMessage("账号${InGamesVars.currentAccountNumber}，对战中，${"%.1f".format(remainingMinutes)}分钟后强制退出对战")
            // Reward selection can cover the battle controls while the fight is still active.
            if (findMultiColorsUntil(schemas = MyColors.BattleRewardSchemas, duration = 100) != null) {
                TouchActions.tap(390, 340, delayTime = 2500)
                continue
            }
            val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return false
            val scene = villageScreen(frame)
            if (scene !in setOf(VillageScreen.MAIN, VillageScreen.UNKNOWN, VillageScreen.BATTLE)) return false
            val back = findMultiColors(MyColors.MainBackToCamp, byteBuffer = frame, increment = 1)
            val ongoing = scene == VillageScreen.BATTLE || listOf(MyColors.EndBattle, MyColors.EndBattle2).any {
                findMultiColors(it, byteBuffer = frame, increment = 1) != null
            }
            when (battleResult(scene == VillageScreen.MAIN, back != null, ongoing)) {
                BattleResult.HOME -> break
                BattleResult.RETURN -> {
                    val current = findMultiColors(MyColors.MainBackToCamp, increment = 1) ?: continue
                    if (!isGameAtFront()) return false
                    TouchActions.tap(current.x, current.y, isJitter = false, delayTime = 1500)
                    break
                }
                BattleResult.WAIT -> {
                    if (++unknownPasses >= 10) {
                        ShowMessage.record("VillageCheck stage=main_result action=stop_unknown")
                        return false
                    }
                    delay(500)
                    continue
                }
                BattleResult.ACTIVE -> unknownPasses = 0
            }

            if (speedUpTapsRemaining > 0) {
                val speedButton = findMultiColors(schema = MyColors.SpeedUpButton)
                if (speedButton != null) {
                    TouchActions.tap(speedButton.x, speedButton.y, delayTime = 500)
                    speedUpTapsRemaining--
                }
            }

            deployOthers(repetitionTime = 1)
            delay(500)
        }
    }
    return enterMainScreen(isRestartGame)
}
