package com.coc.suncode.jar.code.mainbase.attack

import com.coc.suncode.jar.code.universal.hasArmyConfirm
import com.coc.suncode.jar.code.mainbase.others.mainBaseDeployTroops
import com.coc.suncode.jar.code.universal.GameVersion
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.deployConfirmed
import com.coc.suncode.jar.code.universal.BattleAccess
import com.coc.suncode.jar.code.universal.BattleRoute
import com.coc.suncode.jar.code.universal.sameBattleTarget
import com.coc.suncode.jar.code.universal.readOpponentLoot
import android.os.SystemClock
import android.graphics.Point
import kotlin.coroutines.coroutineContext
import com.coc.suncode.jar.code.universal.adjustedRequirement
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.delayWithMultiplier
import com.coc.suncode.core.util.fileactions.LogHelper.logAndRestart
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.jar.code.universal.enterMainScreen
import com.coc.suncode.jar.code.universal.recognizer.findButtonByText
import com.coc.suncode.jar.code.universal.recognizer.recognizeResourcesOrNull
import com.coc.suncode.jar.code.universal.recognizer.Resources
import com.coc.suncode.jar.code.universal.matchesOpponent
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.walls.readResourceLevels
import com.coc.suncode.jar.code.universal.smalltools.StorageKeys
import com.coc.suncode.jar.code.universal.smalltools.checkReconnections
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.getConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.readMemory
import com.coc.suncode.jar.code.universal.smalltools.writeMemory
import com.coc.suncode.jar.ui.schema.Schema

// Timeout constants
private const val SEARCH_TIMEOUT_MS = 8 * 60 * 1000L
private const val TUTORIAL_TIMEOUT_MS = 3 * 60 * 1000L

// X-coordinate thresholds for detecting full storage bars on screen
private const val DARK_ELIXIR_FULL_X_THRESHOLD = 1080

suspend fun searchOpponentsAndDeployTroops(): Boolean {
    val gate = BattleAccess(BattleRoute.NORMAL)
    val trace = coroutineContext[AttackTrace]
    val cn = InGamesVars.currentGameVersion == GameVersion.CN
    if (trace != null && (!cn || trace.maxOpponents <= 0)) return false
    if (!gate.present()) return false

    var targetGold = getConfigRuntime(Schema.MAIN_BASE_SETTINGS.GOLD_REQUIREMENT.key).toIntOrNull() ?: logAndRestart("${Schema.MAIN_BASE_SETTINGS.GOLD_REQUIREMENT.displayName} 必须是数字，请检查配置")
    var targetElixir = getConfigRuntime(Schema.MAIN_BASE_SETTINGS.ELIXIR_REQUIREMENT.key).toIntOrNull() ?: logAndRestart("${Schema.MAIN_BASE_SETTINGS.ELIXIR_REQUIREMENT.displayName} 必须是数字，请检查配置")
    var targetDarkElixir = getConfigRuntime(Schema.MAIN_BASE_SETTINGS.DARK_ELIXIR_REQUIREMENT.key).toIntOrNull() ?: logAndRestart("${Schema.MAIN_BASE_SETTINGS.DARK_ELIXIR_REQUIREMENT.displayName} 必须是数字，请检查配置")

    if (minOf(targetGold, targetElixir, targetDarkElixir) < 0) return false
    val darkElixirIcon = findMultiColors(schema = MyColors.DarkElixirIcon, increment = 1)
    if (darkElixirIcon == null) {
        ShowMessage("账号${InGamesVars.currentAccountNumber}，暂未解锁暗黑重油")
        targetDarkElixir = 0
    }
    val isDynamicAdjust = getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.DYNAMIC_ADJUSTMENT.key)
    // Pre-compute per-account memory keys for dynamic adjustment
    val goldKey = StorageKeys.withAccountNumber(StorageKeys.DYNAMIC_GOLD, InGamesVars.currentAccountNumber)
    val elixirKey = StorageKeys.withAccountNumber(StorageKeys.DYNAMIC_ELIXIR, InGamesVars.currentAccountNumber)
    val darkElixirKey = StorageKeys.withAccountNumber(StorageKeys.DYNAMIC_DARK_ELIXIR, InGamesVars.currentAccountNumber)

    // Track whether each target was restored from memory (affects running average formula)
    var goldFromMemory = false
    var elixirFromMemory = false
    var darkElixirFromMemory = false

    // If dynamic adjustment is on, try to restore previously saved thresholds from memory.
    // This lets the bot resume from the last session's average instead of restarting from config values.
    if (isDynamicAdjust) {
        // Only overwrite if the storage is not already marked as full (target > 0)
        readMemory(goldKey).toIntOrNull()?.let {
            if (targetGold > 0 && it > 0) {
                targetGold = it; goldFromMemory = true
            }
        }
        readMemory(elixirKey).toIntOrNull()?.let {
            if (targetElixir > 0 && it > 0) {
                targetElixir = it; elixirFromMemory = true
            }
        }
        readMemory(darkElixirKey).toIntOrNull()?.let {
            if (targetDarkElixir > 0 && it > 0) {
                targetDarkElixir = it; darkElixirFromMemory = true
            }
        }
    }
    val levels = readResourceLevels(BaseType.Main) ?: return false
    attackEvent("stage=main_search action=resources dynamic=$isDynamicAdjust")
    val goldFull = levels.gold >= 98
    val elixirFull = levels.elixir >= 98
    if (goldFull) targetGold = 0
    if (elixirFull) targetElixir = 0
    val darkElixirPercentage = findMultiColors(schema = MyColors.DarkElixirColor)
    val darkFull = darkElixirPercentage != null && darkElixirPercentage.x < DARK_ELIXIR_FULL_X_THRESHOLD
    if (darkFull) {
        targetDarkElixir = 0
    }
    // Combine resource-full status into a single message
    val fullResources = mutableListOf<String>()
    if (goldFull) fullResources.add("金币")
    if (elixirFull) fullResources.add("圣水")
    if (darkFull) fullResources.add("黑油")
    if (fullResources.isNotEmpty()) {
        ShowMessage("账号${InGamesVars.currentAccountNumber}，${fullResources.joinToString("、")}已满")
    }
    if (getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.STOP_BATTLE_AFTER_FULL_RESOURCES.key)) {
        if (goldFull && elixirFull && (darkFull || darkElixirIcon == null)) return false
    }
    suspend fun consider(res: Resources?, count: Int): Boolean {
        // Keep the legacy outlier limits for unstructured OCR only. Verified
        // CN counters can legitimately exceed two million and 12,000 dark.
        if (isDynamicAdjust && res != null) {
            targetGold = adjustedRequirement(targetGold, if (cn) res.gold else minOf(res.gold, 2_000_000), count, goldFromMemory)
            targetElixir = adjustedRequirement(targetElixir, if (cn) res.elixir else minOf(res.elixir, 2_000_000), count, elixirFromMemory)
            targetDarkElixir = adjustedRequirement(targetDarkElixir, if (cn) res.darkElixir else minOf(res.darkElixir, 12_000), count, darkElixirFromMemory)
        }
        val target = Resources(targetGold, targetElixir, targetDarkElixir)
        val accept = matchesOpponent(target, res, isDynamicAdjust, count)
        if (res != null) ShowMessage("搜索第 $count 位，对手 ${res.gold} 金、${res.elixir} 水、${res.darkElixir} 黑油\n" +
            "目标 $targetGold 金、$targetElixir 水、$targetDarkElixir 黑油")
        val counters = if (res == null) "" else " gold=${res.gold} elixir=${res.elixir} dark=${res.darkElixir}"
        attackEvent("stage=main_search action=opponent count=$count met=$accept dynamic=$isDynamicAdjust" +
            "$counters targetGold=$targetGold targetElixir=$targetElixir targetDark=$targetDarkElixir")
        return accept
    }
    suspend fun remember() {
        if (!isDynamicAdjust) return
        writeMemory(goldKey, targetGold.toString())
        writeMemory(elixirKey, targetElixir.toString())
        writeMemory(darkElixirKey, targetDarkElixir.toString())
    }
    var searchTimes = 0
    var battleStarted = false
    // The legacy search loop and CN confirmation share only the entry steps.
    var searchStarted = false
    var requestedArmy = false
    var lastScene: VillageScreen? = null
    var openedAt = 0L
    var submitted = 0
    val limit = trace?.maxOpponents ?: Int.MAX_VALUE
    val deadline = SystemClock.elapsedRealtime() + SEARCH_TIMEOUT_MS
    fun enabled() = gate.enabled() && SystemClock.elapsedRealtime() < deadline
    suspend fun active() = gate.present() && SystemClock.elapsedRealtime() < deadline
    suspend fun next(): Point? {
        val point = findMultiColorsUntil(schemas = listOf(MyColors.NextOpponent, MyColors.NextOpponent2),
            duration = 0, increment = 1)
        return point ?: if (cn && searchStarted) findButtonByText(1025, 425, 1278, 590, "下一个") else null
    }
    suspend fun openArmy() = findButtonByText(MyColors.SearchOpponents, "搜索对手")
        ?: findMultiColors(schema = MyColors.SearchOpponents)
    suspend fun attack(delay: Int) = findButtonByText(MyColors.AttackButton, "进攻")
        ?: findMultiColorsUntil(schemas = listOf(MyColors.AttackButton), duration = delay, increment = 1)
    while (SystemClock.elapsedRealtime() < deadline) {
        if (!active()) return false
        val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return false
        val scene = villageScreen(frame)
        if (scene != lastScene) {
            attackEvent("stage=main_search action=observe screen=$scene")
            lastScene = scene
        }
        if (trace != null && openedAt != 0L && SystemClock.elapsedRealtime() - openedAt > 35_000L) {
            attackEvent("stage=main_search action=timeout")
            return false
        }
        if (cn && requestedArmy && SystemClock.elapsedRealtime() - openedAt > 18_000) {
            attackEvent("stage=main_search action=stop_unconfirmed_army tapped=false")
            return false
        }
        if (scene == VillageScreen.DIALOG && trace != null) return false
        if (scene == VillageScreen.DIALOG) {
            if (!checkReconnections(deadline) { searchStarted = false }) return false
            continue
        }
        if (scene != VillageScreen.MAIN && scene != VillageScreen.UNKNOWN && scene != VillageScreen.ARMY &&
            !(cn && requestedArmy && scene == VillageScreen.ARMY_CONFIRM) &&
            !(scene == VillageScreen.BATTLE && searchStarted && next() != null)) {
            ShowMessage.record("VillageCheck stage=main_search screen=$scene action=stop")
            return false
        }
        if (scene == VillageScreen.MAIN) {
            if (trace != null && (submitted > 0 || requestedArmy)) return false
            searchStarted = false
            requestedArmy = false
            val entry = confirmedArmyEntry(false, ::enabled)
            if (entry == null) {
                ShowMessage.record("VillageCheck stage=main_search action=stop_unconfirmed_entry")
                return false
            }
            attackEvent("stage=main_search action=open_menu stableFrames=2")
            openedAt = SystemClock.elapsedRealtime()
            TouchActions.tap(entry.x, entry.y, delayTime = 500)
            continue
        }
        // Detect attack cooldown screen; abort search so mainBaseAttack() can skip battle logic
        val battlePage = findMultiColors(MyColors.BattlePage)
        if (battlePage != null) {
            val waitForBattle = findMultiColors(schema = MyColors.WaitForBattle)
            if (waitForBattle != null) {
                ShowMessage("账号${InGamesVars.currentAccountNumber}，进攻需等待冷却")
                if (!getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.WAIT_FOR_BATTLE.key)) return false
                delayWithMultiplier(1000)
                continue
            }
        }
        val villagerSpeaking = findMultiColors(schema = MyColors.SpeakingVillager)
        val setBaseIcon = findMultiColors(schema = MyColors.SetBaseIcon)
        if (villagerSpeaking != null || setBaseIcon != null) {
            if (trace != null || !active() || !mainBaseBattleTutorial()) return false
            continue
        }
        val insufficientGold = findMultiColors(schema = MyColors.InsufficientGold)
        if (insufficientGold != null) {
            ShowMessage("账号${InGamesVars.currentAccountNumber}，搜索金币不足，停止搜索")
            break
        }
        if (!checkReconnections()) return false
        if (findMultiColorsUntil(
                schemas = listOf(MyColors.CanNotAttack, MyColors.CanNotAttack2, MyColors.CanNotAttack3), duration = 0
            ) != null) return false
        val nextOpponent = next()
        if (nextOpponent != null) {
            if (cn && !searchStarted) return false
            searchTimes++
            delayWithMultiplier(200)
            val skipResourceCheck = !isDynamicAdjust && targetGold == 0 && targetElixir == 0 && targetDarkElixir == 0
            suspend fun sameOpponent() = sameBattleTarget(nextOpponent, ::active, ::next)
            val res = if (skipResourceCheck) null else readOpponentLoot(
                ::sameOpponent, { recognizeResourcesOrNull(true) }, { delayWithMultiplier(350) })
            if (!skipResourceCheck && res == null) {
                attackEvent("stage=main_search action=stop_unconfirmed_loot tapped=false")
                ShowMessage("未确认对手资源或搜索画面已变化，停止本轮搜索")
                return false
            }
            if (!sameOpponent()) return false

            if (consider(res, searchTimes)) {
                remember()
                // The global preparation screen can start the battle on the first deployment.
                if (InGamesVars.currentGameVersion == GameVersion.GLOBAL &&
                    findMultiColorsUntil(schemas = listOf(MyColors.EndBattle, MyColors.EndBattle2), duration = 100) != null
                ) {
                    return deployConfirmed(true, ::enabled, ::active, ::mainBaseDeployTroops)
                }
                // The attack button is only actionable after the resource decision. Clicking it
                // before reading the opponent screen transitions into battle and hides NextOpponent,
                // which previously left the search loop running until its timeout.
                // Try OCR text match first so a reskin (e.g. festive event UI) that only
                // changes colors doesn't break detection; fall back to color matching.
                val attackButton = attack(2000)
                if (attackButton == null) {
                    attackEvent("stage=main_search action=missing_attack")
                    return false
                } else {
                    ShowMessage("账号${InGamesVars.currentAccountNumber}，目标资源符合条件，点击进攻")
                    if (!sameBattleTarget(attackButton, ::active) { attack(0) } || !sameOpponent()) return false
                    TouchActions.tap(attackButton.x, attackButton.y, delayTime = 500)
                    attackEvent("stage=main_deploy action=deploy_check")
                    val battlePage = findButtonByText(MyColors.EndBattle, "结束战斗")
                        ?: findMultiColorsUntil(
                            schemas = listOf(MyColors.EndBattle, MyColors.EndBattle2),
                            duration = 5000,
                            increment = 1
                        )
                    battleStarted = deployConfirmed(battlePage != null, ::enabled, ::active, ::mainBaseDeployTroops)
                    if (!battleStarted) {
                        ShowMessage.record("VillageCheck stage=main_deploy action=blocked")
                        ShowMessage("战斗画面、前台或进攻开关未确认，已停止下兵")
                        return false
                    }
                    break
                }
            } else {
                if (submitted >= limit) {
                    attackEvent("stage=main_search action=budget count=$submitted")
                    return false
                }
                if (!sameOpponent()) return false
                submitted++
                openedAt = SystemClock.elapsedRealtime()
                attackEvent("stage=main_search action=next count=$submitted")
                ShowMessage("账号${InGamesVars.currentAccountNumber}，目标资源不足，点击下一位")
                TouchActions.tap(nextOpponent.x, nextOpponent.y, delayTime = 2000)
            }
        } else if (!searchStarted) {
            // SearchOpponents opens the army panel; the green AttackButton on that
            // panel is the confirmation that actually starts opponent matching.
            val searchOpponents = if (cn && scene != VillageScreen.ARMY) null else openArmy()
            if (searchOpponents != null) {
                if (cn && (requestedArmy || searchOpponents.x !in 55..337 || searchOpponents.y !in 480..578)) return false
                if (!sameBattleTarget(searchOpponents, ::active, ::openArmy)) return false
                ShowMessage("账号${InGamesVars.currentAccountNumber}，打开军队面板")
                requestedArmy = true
                openedAt = SystemClock.elapsedRealtime()
                attackEvent("stage=main_search action=menu")
                TouchActions.tap(searchOpponents.x, searchOpponents.y, delayTime = 700)
            } else {
                // The brown editor button has the same OCR label as the green confirmation.
                // A payment must follow the ordinary search entry and a fresh confirmation, once.
                suspend fun confirmation(): Point? {
                    if (!cn) return attack(1000)
                    if (!requestedArmy || submitted >= limit) return null
                    val panel = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return null
                    if (!hasArmyConfirm(panel)) return null
                    val load = armyLoad(panel)
                    if (load == null || !visibleArmyIcons(panel, load) || (!load.full && (trace != null ||
                            !getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.MANUAL_TRAINING.key)))) return null
                    return Point(1140, 643)
                }
                val attackButton = confirmation()
                if (attackButton != null) {
                    // Do not confuse a newly visible opponent's attack button with army confirmation.
                    attackEvent("stage=main_search action=confirm_army")
                    if (next() != null || !sameBattleTarget(attackButton, ::active, ::confirmation)) return false
                    submitted++
                    openedAt = SystemClock.elapsedRealtime()
                    ShowMessage("账号${InGamesVars.currentAccountNumber}，已点击军队面板进攻，开始搜索")
                    TouchActions.tap(attackButton.x, attackButton.y, delayTime = 500)
                    if (cn) {
                        val started = scoutAndDeploy(gate, deadline, limit, trace?.exitOnly == true,
                            darkElixirIcon != null || targetDarkElixir > 0, ::consider)
                        if (started) remember()
                        return started
                    }
                    searchStarted = true
                }
            }
        }
        val remainingMinutes = (deadline - SystemClock.elapsedRealtime()) / 60000.0
        ShowMessage("账号${InGamesVars.currentAccountNumber}，搜索中... ${"%.1f".format(remainingMinutes)}分钟后强制退出")
        delayWithMultiplier(100)
    }
    return battleStarted
}

private suspend fun mainBaseBattleTutorial(): Boolean {
    val startTime = System.currentTimeMillis()
    while (System.currentTimeMillis() - startTime < TUTORIAL_TIMEOUT_MS) {
        val villagerSpeaking = findMultiColors(schema = MyColors.SpeakingVillager)
        if (villagerSpeaking != null) {
            TouchActions.tap(villagerSpeaking.x, villagerSpeaking.y, delayTime = 500)
        }
        val setBaseIcon = findMultiColors(schema = MyColors.SetBaseIcon)
        if (setBaseIcon != null) {
            TouchActions.tap(557, 159, delayTime = 500)
        }
        val innerSetBaseIcon = findMultiColors(schema = MyColors.InnerSetBase)
        if (innerSetBaseIcon != null) {
            TouchActions.tap(590, 293, delayTime = 500)
            TouchActions.tap(844, 290, delayTime = 500)
            TouchActions.tap(1085, 283, delayTime = 500)//Try three bases.
            delayWithMultiplier(200)
            TouchActions.tap(593, 591, delayTime = 1200)//Add backups
            TouchActions.swipe(1210, 562, -1000, 559)
            delayWithMultiplier(400)
            TouchActions.tap(150, 494, delayTime = 200)//Furnace
            TouchActions.tap(150, 494, delayTime = 500)
            TouchActions.swipe(86, 562, 2500, 500)
            delayWithMultiplier(400)
            // Repeatedly find and tap the archer training icon
            repeat(15) {
                findMultiColors(schema = MyColors.TrainArcher)?.let { point ->
                    repeat(10) {
                        TouchActions.tap(point.x, point.y)
                    }
                    delayWithMultiplier(200)
                }
            }
            break
        }
        delayWithMultiplier(100)
    }
    return enterMainScreen()
}
