package com.coc.suncode.jar.code.universal.tutorial

import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.delayWithMultiplier
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.core.util.fileactions.LogHelper.logAndRestart
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.clickRightBottom
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.jar.code.universal.smalltools.getStaticConfig
import com.coc.suncode.jar.code.universal.smalltools.reExtractGameSavings
import com.coc.suncode.jar.code.universal.smalltools.inputGameText
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.ui.schema.Schema


// Normal accounts may encounter a tutorial too. The creation preference must not apply there.
internal fun creationSpeedupEnabled() = getStaticConfig(Schema.GLOBAL_SETTINGS.BATCH_CREATE_ACCOUNT.key) == "1" &&
    getStaticConfig(Schema.GLOBAL_SETTINGS.CREATE_GEM_BUILD.key) == "1"

suspend fun mainBaseTutorial(): Boolean {
    // Standard schemas that follow a simple "find and tap" pattern
    val prioritySchemas = listOf(
        MyColors.PrivacyInfo,
        MyColors.TutorialGoblinAttack,
        MyColors.VillagerAttack,
        MyColors.TutorialTrain,
        MyColors.AttackGoblin,
        MyColors.TutorialMagicalItem,
        MyColors.TutorialMagicalItemInner,
        MyColors.MainBackToCamp
    )

    val screenBuffer = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: logAndRestart("in isInHomePage, screen capture failed.")

    // 1. Process standard priority schemas (Find -> Tap)
    prioritySchemas.forEach { schema ->
        findMultiColors(byteBuffer = screenBuffer, schema = schema, increment = 1)?.let { point ->
            TouchActions.tap(point.x, point.y, delayTime = 500)
        }
    }

    // Speaking Villager sequence
    findMultiColors(schema = MyColors.SpeakingVillager, increment = 1)?.let {
        delayWithMultiplier(600)
        TouchActions.tap(it.x, it.y, delayTime = 500)
    }
    findMultiColors(schema = MyColors.UpgradeTHArrow, increment = 1)?.let {
        TouchActions.tap(it.x + 50, it.y + 100, delayTime = 500)
        val upgradeHammer = findMultiColorsUntil(schemas = listOf(MyColors.UpgradeHammer), duration = 500, increment = 1)
        if (upgradeHammer != null) {
            TouchActions.tap(720, 570, delayTime = 500)
        } else {
            if (creationSpeedupEnabled() && isGameAtFront()) {
                TouchActions.tap(643, 556) // Use gem to speed up
            }
        }
    }
    findMultiColors(schema = MyColors.BattlePageColor, increment = 1)?.let { clickRightBottom(1) }
    findMultiColors(schema = MyColors.TutorialTrainBarbarian, increment = 1)?.let { value ->
        repeat(20) {
            TouchActions.tap(value.x, value.y, delayTime = 50)
        }
    }
    // Important Notice tap
    findMultiColors(schema = MyColors.ImportantNotice, increment = 1)?.let {
        TouchActions.tap(344, 510, delayTime = 500)
    }
    findMultiColors(schema = MyColors.ImportantNoticeOnCloudPhone, increment = 1)?.let {
        TouchActions.tap(344, 510, delayTime = 500)
    }
    findMultiColors(schema = MyColors.AttackMap, increment = 1)?.let {
        if (findMultiColors(schema = MyColors.TrainTroops, increment = 1) == null && findMultiColors(schema = MyColors.ShopAfterTutorial, increment = 1) == null) {
            TouchActions.tap(it.x, it.y, delayTime = 500)
        }
    }
    // Building logic with Gem speed-up check
    findMultiColors(schema = MyColors.TutorialBuildClick, increment = 1)?.let { point ->
        TouchActions.tap(point.x, point.y, delayTime = 500)
        if (creationSpeedupEnabled() && isGameAtFront()) {
            TouchActions.tap(643, 556) // Use gem to speed up
        }
    }

    // Age Entry Workflow
    findMultiColors(schema = MyColors.EnterAge, increment = 1)?.let {
        val sequence = listOf(640 to 347, 640 to 347, 773 to 546)
        sequence.forEach { (x, y) ->
            TouchActions.tap(x, y, delayTime = 500)
        }
    }

    // Shop Navigation
    findMultiColors(schema = MyColors.TutorialShop, increment = 1)?.let {
        if (findMultiColors(schema = MyColors.TrainTroops, increment = 1) == null && findMultiColors(schema = MyColors.ShopAfterTutorial, increment = 1) == null) {
            TouchActions.tap(1193, 632, delayTime = 1500)
        }
    }

    // Dynamic Offset for Inner Shop
    findMultiColorsUntil(schemas = listOf(MyColors.ShopInnerArrow, MyColors.ShopInnerArrow2, MyColors.ShopInnerArrow3), duration = 100, increment = 1)?.let {
        TouchActions.tap(it.x - 100, it.y + 50, delayTime = 500)

    }

    // Wizard Attack / Blue Troop anti-stuck (Restart App)
    // Check for the multi-color schema before executing the sequence
    findMultiColors(schema = MyColors.TutorialBlueTroop, increment = 1)?.let {
        // Define the tap sequence as a list of pairs (x, y)
        val tapPoints = listOf(
            148 to 650,
            759 to 336,
            840 to 263,
            142 to 173,
            1161 to 168,
            589 to 243,
            735 to 85,
            589 to 243,
            735 to 85,
            589 to 243,
            735 to 85,
            589 to 243,
            735 to 85,
        )
        tapPoints.forEachIndexed { _, (x, y) ->
            TouchActions.tap(x, y, delayTime = 100)
        }
    }
    findMultiColors(schema = MyColors.TutorialUpgradeTownHall, increment = 1)?.let {
        TouchActions.tap(it.x, it.y, delayTime = 500)
        if (creationSpeedupEnabled() && isGameAtFront()) {
            TouchActions.tap(708, 549) // Use gem to speed up
        }
    }

    // Troop Training sequence
    findMultiColors(schema = MyColors.TutorialTrainInner, increment = 1)?.let {
        TouchActions.tap(666, 250, delayTime = 1000)
        repeat(25) {
            TouchActions.tap(96, 490, delayTime = 10)
        }
        repeat(3) {
            TouchActions.tap(1231, 64, delayTime = 50) // Close training page
        }
    }

    // Village Naming Logic
    findMultiColors(schema = MyColors.MyVillageIsCalled, increment = 1)?.let {
        TouchActions.tap(625, 297, delayTime = 200)

        var gameName = getStaticConfig(Schema.GLOBAL_SETTINGS.CREATE_PREFIX.key)
        val addSuffix = getStaticConfig(Schema.GLOBAL_SETTINGS.ADD_SUFFIX_SETTING.key) == "1"

        if (addSuffix) {
            gameName += InGamesVars.currentAccountNumber
        }

        // ASCII names go through `input text`; the custom IME is only used for other characters.
        inputGameText(gameName)
        TouchActions.tap(641, 368, delayTime = 300)
    }

    // Tutorial Conclusion and Cleanup
    findMultiColors(schema = MyColors.TrainTroops, increment = 1)?.let {
        ShowMessage("教程结束，即将进行首尾工作")

        // Worker tap sequence
        TouchActions.tap(598, 43, delayTime = 300)
        repeat(5) {
            TouchActions.tap(649, 672, delayTime = 300)
        }

        // Token/Pass tap sequence
        TouchActions.tap(202, 668, delayTime = 300)
        repeat(10) {
            TouchActions.tap(574, 47, delayTime = 300)
        }
        reExtractGameSavings()
        return true
    }
    findMultiColors(schema = MyColors.ReturnAwards, increment = 1)?.let {
        return true
    }

    return false
}

