package com.coc.suncode.jar.code.builderbase.attack

import android.graphics.Point
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.delayWithMultiplier
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.core.util.touchactions.TouchActions.pinchIn
import com.coc.suncode.core.util.touchactions.TouchActions.swipe
import com.coc.suncode.jar.features.FeatureRuntime
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.jar.code.colorschema.ColorSchema
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.walls.readResourceLevels
import com.coc.suncode.jar.code.universal.BuilderMode
import com.coc.suncode.jar.code.universal.BattleAccess
import com.coc.suncode.jar.code.universal.BattleRoute
import com.coc.suncode.jar.code.universal.sameBattleTarget
import com.coc.suncode.jar.code.universal.builderMode
import com.coc.suncode.jar.code.universal.runBuilderRounds
import com.coc.suncode.jar.code.universal.runBuilderTraining
import com.coc.suncode.jar.code.universal.TrainingGuard
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.clickRightBottom
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.jar.code.universal.enterMainScreen
import com.coc.suncode.jar.code.universal.smalltools.StorageKeys
import com.coc.suncode.jar.code.universal.smalltools.checkMemoryFile
import com.coc.suncode.jar.code.universal.smalltools.checkReconnections
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.getConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.writeMemory
import com.coc.suncode.jar.code.universal.smalltools.enterBuilderBase
import com.coc.suncode.jar.ui.schema.Schema
import kotlin.random.Random

// Shared helper to prepend account number to all log messages
private fun accountLog(msg: String) = ShowMessage("账号${InGamesVars.currentAccountNumber}，$msg")

// Elevated from local nested function to private top-level for reusability
private suspend fun tapRepeat(x: Int, y: Int, times: Int = 12) {
    repeat(times) {
        TouchActions.tap(x, y, delayTime = 80)
    }
}

private fun farmingEnabled(): Boolean = getBooleanConfigRuntime(Schema.BUILDER_BASE_SETTINGS.ENABLED.key) &&
    getBooleanConfigRuntime(Schema.BUILDER_BASE_SETTINGS.BUILDER_BASE_FARMING.key)

private suspend fun currentMode(): BuilderMode {
    if (!farmingEnabled()) return BuilderMode.STOP
    val levels = readResourceLevels(BaseType.Builder)
    val mode = builderMode(true, levels,
        getBooleanConfigRuntime(Schema.BUILDER_BASE_SETTINGS.STOP_WHEN_RESOURCE_FULL.key),
        getBooleanConfigRuntime(Schema.BUILDER_BASE_SETTINGS.TROPHY_PUSHING_MODE.key),
        getBooleanConfigRuntime(Schema.BUILDER_BASE_SETTINGS.ELIXIR_CART_FARMING.key))
    ShowMessage.record("VillageCheck stage=builder_mode result=$mode")
    return mode
}

suspend fun builderBaseAttack(): Boolean {
    if (!farmingEnabled() || !TrainingGuard.ready(BaseType.Builder)) return true
    val battleTimes = getConfigRuntime(Schema.BUILDER_BASE_SETTINGS.SWITCH_ACCOUNT_AFTER_BATTLES.key)
        .toIntOrNull()?.takeIf { it > 0 } ?: return true
    val gate = BattleAccess(BattleRoute.BUILDER)
    if (!runBuilderRounds(battleTimes, { if (gate.present()) currentMode() else BuilderMode.STOP },
            { mode, index, total -> realAttack(mode, index, total, gate) }) {
            gate.present() && enterMainScreen() && FeatureRuntime.run("collection", "resources")
        }) return false
    return gate.present() && enterMainScreen()
}

private suspend fun realAttack(mode: BuilderMode, battleNumber: Int, battleTimes: Int, gate: BattleAccess): Boolean {
    val startTime = System.currentTimeMillis()
    // Track first detection of SwitchTroopButton for shorter initial delay
    var isFirstSwitchTroop = true
    while (true) {
        val elapsed = System.currentTimeMillis() - startTime
        if (elapsed > 8 * 60 * 1000L) {
            accountLog("战斗超过8分钟，本轮未确认完成，停止对战")
            return false
        }
        val remainingMin = (8 * 60 * 1000L - elapsed) / 60000.0
        accountLog("对战中，第${battleNumber}/${battleTimes}局\n剩余等待时间 ${"%.1f".format(remainingMin)} 分钟")

        // Capture a single screenshot and reuse it for all state checks in this iteration
        if (!gate.present()) return false
        val capturedScreen = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult
            ?: return false
        val scene = villageScreen(capturedScreen)
        if (scene == VillageScreen.DIALOG) {
            if (!checkReconnections()) return false
            continue
        }
        if (scene !in setOf(VillageScreen.BUILDER, VillageScreen.UNKNOWN, VillageScreen.ARMY,
                VillageScreen.FIND_MATCH, VillageScreen.BATTLE)) {
            ShowMessage.record("VillageCheck stage=builder_match screen=$scene action=stop")
            return false
        }

        val trainTroopButton = findMultiColors(byteBuffer = capturedScreen, schema = MyColors.TrainTroops)
        if (trainTroopButton != null && scene == VillageScreen.BUILDER) {
            if (!gate.present()) return false
            TouchActions.tap(85, 640, delayTime = 800)
            continue // State matched, skip remaining checks
        }
        if (!checkReconnections()) return false
        val builderBaseStarBonus = findMultiColors(byteBuffer = capturedScreen, schema = MyColors.BuilderBaseStarBonus)
        if (builderBaseStarBonus != null) {
            TouchActions.tap(builderBaseStarBonus.x + 10, builderBaseStarBonus.y + 10, delayTime = 200)
            continue
        }
        suspend fun attackEntry(frame: ScreenCaptureManager.CaptureResult) = when (scene) {
            VillageScreen.BUILDER -> findMultiColors(MyColors.AttackNow2, byteBuffer = frame, increment = 1)
            VillageScreen.FIND_MATCH, VillageScreen.ARMY -> findMultiColors(MyColors.AttackNow, byteBuffer = frame, increment = 1)
            else -> null
        }
        val attackNow = attackEntry(capturedScreen)
        if (attackNow != null) {
            if (!gate.present()) return false
            val fresh = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return false
            if (villageScreen(fresh) != scene) continue
            val point = attackEntry(fresh) ?: continue
            if (point != attackNow) continue
            if (!gate.present()) return false
            TouchActions.tap(point.x, point.y, delayTime = 200)
            val warning = findMultiColorsUntil(schemas = listOf(MyColors.TrainTroopsWarning), duration = 500)
            if (warning != null) {
                clickRightBottom(2)
                if (!builderBaseTrainTroops()) return false
            }
            continue
        }
        val search = findMultiColors(byteBuffer = capturedScreen, schema = MyColors.CancelAttackSearch)
        if (search != null) {
            if (!waitLoop(gate)) return false
            continue
        }
        val builderBaseEndBattle = findMultiColors(byteBuffer = capturedScreen, schema = MyColors.BuilderBackToCamp)
        if (builderBaseEndBattle != null) {
            TouchActions.tap(builderBaseEndBattle.x, builderBaseEndBattle.y, delayTime = 200)
            break
        }

        // A matching troop icon alone may be on the editor, a menu or a transition.
        val confirmedBattle = scene == VillageScreen.BATTLE ||
            (scene == VillageScreen.UNKNOWN && findMultiColors(MyColors.ExitBattleButton, byteBuffer = capturedScreen, increment = 1) != null)
        if (!confirmedBattle) {
            delayWithMultiplier(350)
            continue
        }
        val switchTroopButton = findMultiColorsUntil(schemas = listOf(MyColors.TroopsWithSkills, MyColors.TroopsWithOutSkills), duration = 200, byteBuffer = capturedScreen)
        if (switchTroopButton != null) {
            // Use shorter delay on first detection, normal delay afterward
            if (isFirstSwitchTroop) {
                delayWithMultiplier(500)
                isFirstSwitchTroop = false
            } else {
                accountLog("已进入第二区域")
                delayWithMultiplier(2000)
            }
            if (!gate.present()) return false
            val latest = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return false
            val current = villageScreen(latest)
            if (current != VillageScreen.BATTLE && (current != VillageScreen.UNKNOWN ||
                    findMultiColors(MyColors.ExitBattleButton, byteBuffer = latest, increment = 1) == null)) continue
            if (!gate.present()) return false
            when (mode) {
                BuilderMode.GOLD -> normalBattle()
                BuilderMode.CART -> deployAndExit(gate)
                BuilderMode.STOP -> return false
            }
            continue
        }

        val machineSkills = findMultiColors(byteBuffer = capturedScreen, schema = MyColors.MachineSkills)

        if (machineSkills != null) {
            if (!gate.present()) return false
            TouchActions.tap(machineSkills.x, machineSkills.y + 100, delayTime = 200)
        }
        delayWithMultiplier(1000)
    }
    return enterMainScreen() && enterBuilderBase(false)
}

private suspend fun deployAndExit(gate: BattleAccess) {
    normalBattle(false)
    val exitButton = findMultiColorsUntil(schemas = listOf(MyColors.ExitBattleButton), duration = 2000)
    if (exitButton != null && sameBattleTarget(exitButton, gate::present) {
            findMultiColors(MyColors.ExitBattleButton)
        }) {
        TouchActions.tap(exitButton.x, exitButton.y, delayTime = 200)
        if (!gate.present()) return
        TouchActions.tap(775, 470, delayTime = 400)//Confirm exit
    }
}

private suspend fun normalBattle(isNormal: Boolean = true) {
    // Define possible deploy positions for each swipe direction
    val deployPositions = listOf(
        Pair(605, 553), Pair(108, 183), Pair(330, 358), Pair(855, 371)
    )

    val alternativeDeployPositions = listOf(
        Pair(663, 205), Pair(1160, 564), Pair(913, 385), Pair(433, 374), Pair(758, 274)
    )

    pinchIn(141, 423, 1052, 352, 638, 365, duration = 200)

    // Choose swipe direction and corresponding deploy positions
    val useRightSwipe = Random.nextBoolean()
    val positions = if (useRightSwipe) deployPositions else alternativeDeployPositions
    delayWithMultiplier(100)
    if (useRightSwipe) {
        swipe(981, 485, 0, 0, delayTime = 120)
    } else {
        swipe(100, 117, 1280, 720, delayTime = 120)
    }

    // Deploy machine and troops to the same random position
    val deployPos = positions.random()
    TouchActions.tap(125, 610, delayTime = 200) // Battle Machine
    TouchActions.tap(deployPos.first, deployPos.second, delayTime = 200) // Deploy the Machine
    if (!isNormal) return
    val generalTroops = findMultiColorsUntil(schemas = listOf(MyColors.TroopsWithSkills, MyColors.TroopsWithOutSkills), duration = 200)
    if (generalTroops != null) {
        ShowMessage("准备点击女巫，点击坐标${generalTroops.x + 1}, 610\n当前部署位置${deployPos.first}, ${deployPos.second}")
        delayWithMultiplier(1500)
        TouchActions.tap(generalTroops.x + 15, 620, delayTime = 200) // Troops
        val nightWitch = findMultiColors(schema = MyColors.NightWitch)
        if (nightWitch != null) {
            TouchActions.touchDown((deployPos.first + Random.nextInt(1, 4)).toFloat(), (deployPos.second + Random.nextInt(1, 4)).toFloat(), 1)
            delayWithMultiplier(4000)
            TouchActions.touchUp(1)
            accountLog("等女巫走一会")
            delayWithMultiplier(Random.nextInt(5000, 10000))
            repeat(6) {
                val skillsPos = findMultiColors(
                    schema = ColorSchema.rescope(
                        MyColors.TroopSkills, MyColors.TroopSkills.x1, MyColors.TroopSkills.y1, MyColors.TroopSkills.x2, MyColors.TroopSkills.y2, direction = Random.nextInt(0, 2)
                    )
                )
                if (skillsPos != null) {
                    TouchActions.tap(skillsPos.x, 620)
                    delayWithMultiplier(Random.nextInt(500, 4000))
                }
            }
        } else {
            attemptLoop@ for (attempt in 0 until 5) {
                // Step 1: Touch down at a random position
                var currentPos = deployPositions.random()
                TouchActions.touchDown(deployPos.first.toFloat(), deployPos.second.toFloat(), 1)
                delayWithMultiplier(600)

                // Steps 2-3: Move smoothly to random positions until barbarian is gone
                var moveCount = 0
                while (true) {
                    val nextPos = deployPositions.random()
                    TouchActions.moveSmoothly(
                        fromX = currentPos.first.toFloat(), fromY = currentPos.second.toFloat(), toX = nextPos.first.toFloat(), toY = nextPos.second.toFloat(), duration = Random.nextInt(200, 500)
                    )
                    currentPos = nextPos
                    moveCount++
                    // Only check barbarian presence every 3 moves to reduce findMultiColors calls
                    if (moveCount % 3 == 0) {
                        val barbarian = findMultiColors(schema = MyColors.BuilderBaseBarbarian)
                        if (barbarian == null) {
                            // Release finger and exit outer loop — barbarian is gone
                            TouchActions.touchUp(1)
                            break@attemptLoop
                        }
                    }
                }
            }
        }
    }
}

private suspend fun waitLoop(gate: BattleAccess): Boolean {
    val totalDuration = 15_000L
    val startTime = System.currentTimeMillis()
    var lastPosition: Point

    while (true) {
        val elapsed = System.currentTimeMillis() - startTime
        val remainingMs = totalDuration - elapsed

        if (!gate.present()) return false
        val pos = findMultiColors(schema = MyColors.CancelAttackSearch)
        if (pos != null) lastPosition = pos
        else return true
        if (remainingMs <= 0) break

        val remainingSeconds = remainingMs / 1000.0
        accountLog("搜索中，剩余 ${"%.1f".format(remainingSeconds)} 秒")
        delayWithMultiplier(1000)
    }
    if (sameBattleTarget(lastPosition, gate::present) { findMultiColors(MyColors.CancelAttackSearch) }) {
        TouchActions.tap(lastPosition.x, lastPosition.y, delayTime = 200)
    }
    return gate.enabled()
}

private suspend fun builderBaseTrainTroops(): Boolean {
    if (!farmingEnabled() || !isGameAtFront()) return false
    // Attempt to locate the initial training button
    val trainingButton = findMultiColorsUntil(schemas = listOf(MyColors.TrainTroops), duration = 1500)

    if (trainingButton == null) {
        accountLog("夜世界练兵失败")
        return false
    }

    // Enter training menu
    TouchActions.tap(trainingButton.x, trainingButton.y, delayTime = 400)
    if (!isGameAtFront() || !farmingEnabled()) return false
    val selected = findMultiColorsUntil(schemas = listOf(MyColors.TrainNightWitch), duration = 1000, increment = 1)
    if (selected == null) {
        ShowMessage.record("VillageCheck stage=builder_train action=skip_unconfirmed")
        return false
    }

    // Clear existing troops if the clear button is present
    val cleanTroops = findMultiColorsUntil(schemas = listOf(MyColors.RedCleanButton), duration = 1000)
    if (cleanTroops != null) {
        TouchActions.tap(cleanTroops.x, cleanTroops.y, delayTime = 500)
    }

    // Identify troop type and train
    val trainNightWitch = findMultiColors(schema = MyColors.TrainNightWitch)
    if (trainNightWitch != null) {
        // Train Night Witches based on detected location
        accountLog("练暗夜女巫")
        tapRepeat(trainNightWitch.x, trainNightWitch.y)
    } else {
        return false
    }

    // Close the training interface
    TouchActions.tap(1152, 102, delayTime = 300)
    return true
}

suspend fun builderBaseTrainWithConditions(): Boolean {
    val storageKey = StorageKeys.withAccountNumber(StorageKeys.BUILDER_BASE_TRAIN_TROOPS, InGamesVars.currentAccountNumber)
    return runBuilderTraining(
        enabled = farmingEnabled(),
        due = { checkMemoryFile(storageKey, 1440) && currentMode() != BuilderMode.STOP },
        train = ::builderBaseTrainTroops,
        recover = { enterMainScreen() },
        completed = { writeMemory(storageKey, (System.currentTimeMillis() / 60_000).toString()) },
        unavailable = { TrainingGuard.unavailable(BaseType.Builder) }
    )
}
