package com.coc.suncode.jar.code.mainbase.attack

import com.coc.suncode.jar.code.universal.hasArmyConfirm
import android.graphics.Point
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.delayWithMultiplier
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.colorschema.VillageControls
import com.coc.suncode.jar.code.universal.GameVersion
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.TrainingGuard
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.checkedMainMap
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.code.universal.enterMainScreen
import com.coc.suncode.jar.code.universal.smalltools.StorageKeys
import com.coc.suncode.jar.code.universal.smalltools.checkMemoryFile
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.writeMemory
import com.coc.suncode.jar.ui.schema.Schema
import kotlinx.coroutines.delay
import kotlin.coroutines.coroutineContext

// The builder's crossed axes also match TrainTroopsGlobal. Use the same frame for
// both the world check and button lookup. Direct training shortcuts never start a search.
internal suspend fun mainArmyEntry(frame: CaptureResult, training: Boolean): Point? {
    val screen = villageScreen(frame)
    if (screen != VillageScreen.MAIN) return null
    if (checkedMainMap(frame, screen)) return Point(83, 631)
    if (training) {
        for (schema in listOf(MyColors.TrainTroops, MyColors.TrainTroops2)) {
            findMultiColors(schema, byteBuffer = frame, increment = 1)?.let { return it }
        }
    }
    for (schema in listOf(VillageControls.battleEntry, MyColors.TrainTroopsGlobal)) {
        findMultiColors(schema, byteBuffer = frame, increment = 1)?.let { return it }
    }
    return null
}

internal suspend fun confirmedArmyEntry(training: Boolean, enabled: () -> Boolean): Point? {
    suspend fun read(): Point? {
        if (!enabled() || !isGameAtFront()) return null
        val frame = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult ?: return null
        return mainArmyEntry(frame, training)
    }
    val first = read() ?: return null
    delay(170)
    val second = read() ?: return null
    if (first != second || !isGameAtFront() || !enabled()) return null
    return second
}

// Research sheets and their sliding animation can look like AttackInTrainingPage.
// The actual editor needs an independent control in addition to the bottom bar.
internal suspend fun isArmyEditor(frame: CaptureResult): Boolean {
    if (villageScreen(frame) !in setOf(VillageScreen.UNKNOWN, VillageScreen.ARMY_EDITOR) || hasArmyConfirm(frame)) return false
    val bars = listOf(MyColors.TrainingPageGlobal, MyColors.AttackInTrainingPage,
        MyColors.AttackInTrainingPage2, MyColors.AttackInTrainingPage3)
    val controls = listOf(MyColors.DeleteAll1, MyColors.DeleteAll2, MyColors.DeleteAll3)
    return bars.any { findMultiColors(it, byteBuffer = frame, increment = 1) != null } &&
        controls.any { findMultiColors(it, byteBuffer = frame, increment = 1) != null }
}

suspend fun mainBaseTrainTroops(): Boolean {
    val isAttackEnabled = getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.AUTO_ATTACK.key)
    val isManualTrainEnabled = getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.MANUAL_TRAINING.key)
    if (!isAttackEnabled || isManualTrainEnabled) return true
    val storageKey = StorageKeys.withAccountNumber(StorageKeys.MAIN_BASE_TRAIN_TROOPS, InGamesVars.currentAccountNumber)

    if (checkMemoryFile(storageKey, 1440)) {
        suspend fun unavailable(): Boolean {
            GlobalVars.absorbEdge = 0
            TrainingGuard.unavailable(BaseType.Main)
            ShowMessage.record("VillageCheck stage=main_train action=skip_unconfirmed")
            return isGameAtFront() && enterMainScreen()
        }
        ShowMessage("账号${InGamesVars.currentAccountNumber}，准备训练部队")
        GlobalVars.absorbEdge = 1

        fun enabled() = getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.ENABLED.key) &&
            getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.AUTO_ATTACK.key) &&
            !getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.MANUAL_TRAINING.key)
        val entry = confirmedArmyEntry(true, ::enabled)
        if (entry != null) {
            attackEvent("stage=main_train action=open_menu stableFrames=2")
            TouchActions.tap(entry.x, entry.y, delayTime = 500)
        } else {
            ShowMessage("账号${InGamesVars.currentAccountNumber}，训练部队失败")
            return unavailable()
        }

        // The battle panel can lead to either editor layout, independently of the region.
        val menu = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult ?: return unavailable()
        if (villageScreen(menu) !in setOf(VillageScreen.ARMY, VillageScreen.ARMY_EDITOR, VillageScreen.UNKNOWN)) return unavailable()
        val editArmy = findMultiColors(VillageControls.editArmy, byteBuffer = menu, increment = 1)
            ?: findMultiColors(MyColors.EditArmyButton, byteBuffer = menu, increment = 1)
        if (editArmy != null) {
            attackEvent("stage=main_train action=open_editor")
            if (!enabled() || !isGameAtFront()) return unavailable()
            val verified = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult ?: return unavailable()
            if ((findMultiColors(VillageControls.editArmy, byteBuffer = verified, increment = 1)
                    ?: findMultiColors(MyColors.EditArmyButton, byteBuffer = verified, increment = 1)) != editArmy) return unavailable()
            TouchActions.tap(editArmy.x, editArmy.y, delayTime = 800)
        }
        suspend fun editorVisible(): Boolean {
            val frame = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult ?: return false
            return isArmyEditor(frame) && isGameAtFront() && enabled()
        }
        if (!editorVisible()) {
            ShowMessage("账号${InGamesVars.currentAccountNumber}，未找到训练标志")
            return unavailable()
        }
        delay(170)
        if (!editorVisible()) return unavailable()

        suspend fun stableArmy(): ArmyLoad? {
            suspend fun read(): ArmyLoad? {
                val frame = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult ?: return null
                if (!enabled() || !isArmyEditor(frame) || !isGameAtFront()) return null
                return armyLoad(frame)
            }
            val first = read() ?: return null
            delay(180)
            return first.takeIf { read() == first }
        }
        suspend fun awaitArmyIcons(expected: ArmyLoad, active: () -> Boolean): Boolean {
            var stable = 0
            repeat(6) {
                val frame = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult ?: return false
                if (!active() || !isArmyEditor(frame) || !isGameAtFront()) return false
                stable = if (visibleArmyIcons(frame, expected)) stable + 1 else 0
                if (stable >= 2) return armyLoad(frame) == expected
                delay(420)
            }
            return false
        }
        suspend fun closeEditor(ready: Boolean): Boolean {
            GlobalVars.absorbEdge = 0
            if (!ready) TrainingGuard.unavailable(BaseType.Main)
            if (!editorVisible()) return false
            TouchActions.tap(1232, 65, isJitter = false, delayTime = 550)
            val after = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult ?: return false
            if (editArmy != null && villageScreen(after) == VillageScreen.ARMY && enabled() && isGameAtFront()) {
                TouchActions.tap(1220, 275, isJitter = false, delayTime = 550)
            }
            val returned = isGameAtFront() && enterMainScreen()
            if (ready && returned) writeMemory(storageKey, (System.currentTimeMillis() / 60_000).toString())
            return returned
        }
        // Never clear an existing composition. Read back the same editor twice before deciding.
        val load = stableArmy()
        if (load == null && InGamesVars.currentGameVersion == GameVersion.CN) {
            attackEvent("stage=main_train action=unreadable tapped=false")
            return closeEditor(false)
        }
        if (load?.full == true) {
            val icons = InGamesVars.currentGameVersion != GameVersion.CN || awaitArmyIcons(load, ::enabled)
            if (!icons) {
                attackEvent("stage=main_train action=missing_icons tapped=false")
                return closeEditor(false)
            }
            attackEvent("stage=main_train action=keep_full $load icons=$icons stableFrames=2 tapped=false")
            return closeEditor(true)
        }
        if (coroutineContext[AttackTrace] != null) {
            attackEvent("stage=main_train action=partial tapped=false")
            return closeEditor(false)
        }
        if (load?.troops?.full != true) {
            // Train Troops Tab
            TouchActions.tap(1136, 261, delayTime = 800)

            var identifiedTroop = false
            for (i in 1..8) {
                if (!isGameAtFront()) return unavailable()
                // Priority training check
                val dragonPoint = findMultiColorsUntil(schemas = listOf(MyColors.TrainDragon, MyColors.TrainDragon2), duration = 100)
                if (dragonPoint != null) {
                    identifiedTroop = true
                    repeat(25) { TouchActions.tap(dragonPoint.x, dragonPoint.y, delayTime = 40) }
                    break
                }
                findMultiColors(schema = MyColors.TrainGiant)?.let { p ->
                    identifiedTroop = true
                    repeat(5) { TouchActions.tap(p.x, p.y, delayTime = 40) }
                }
                findMultiColors(schema = MyColors.TrainArcher)?.let { p ->
                    identifiedTroop = true
                    repeat(40) { TouchActions.tap(p.x, p.y, delayTime = 40) }
                }
                findMultiColors(schema = MyColors.TrainBarbarian)?.let { p ->
                    identifiedTroop = true
                    repeat(40) { TouchActions.tap(p.x, p.y, delayTime = 40) }
                }

                if (findMultiColors(schema = MyColors.GrayBarbarian) != null) break
                delayWithMultiplier(300)
            }

            if (!identifiedTroop || !isGameAtFront()) return unavailable()
            TouchActions.tap(219, 139, delayTime = 1000)
        }
        if (load?.spells?.full != true) {
            if (!editorVisible()) return unavailable()
            // Spell Tab
            TouchActions.tap(797, 420, delayTime = 1000)
            if (findMultiColorsUntil(schemas = listOf(MyColors.TrainLighteningSpell), duration = 500) != null) {
                // Optimized sequence of taps for lightning spells
                val spellCoords = listOf(351 to 621, 351 to 621, 351 to 621, 220 to 499, 91 to 494, 91 to 494, 91 to 494, 91 to 494)
                for (coord in spellCoords) {
                    TouchActions.tap(coord.first, coord.second, delayTime = 50)
                }
            }

            TouchActions.tap(219, 139, delayTime = 1000)
        }
        if (load?.siege?.full != true) {
            if (!editorVisible()) return unavailable()
            // Siege Machines Tab
            TouchActions.tap(1126, 423, delayTime = 1000)
            if (findMultiColorsUntil(schemas = listOf(MyColors.TrainSiegeMachine), duration = 500) != null) {
                val siegeCoords = listOf(1047 to 543, 610 to 535, 364 to 536, 138 to 541)
                for (coord in siegeCoords) {
                    TouchActions.tap(coord.first, coord.second, delayTime = 50)
                }
            }

            TouchActions.tap(219, 139, delayTime = 1000)
        }
        val ready = load == null || stableArmy()?.full == true
        attackEvent("stage=main_train action=verify result=" + if (ready) "success" else "failed")
        return closeEditor(ready)
    } else {
        ShowMessage("账号${InGamesVars.currentAccountNumber}，该账号今日已练兵")
        return true
    }
}
