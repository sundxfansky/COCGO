package com.coc.suncode.jar.code.universal

import com.coc.suncode.jar.code.colorschema.ColorSchema
import android.graphics.Bitmap
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.cancellation.CancellationException
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.waitForPlay
import com.coc.suncode.core.qq.QqAuthorizationManager
import com.coc.suncode.core.util.fileactions.LogHelper.logAndRestart
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.smalltools.checkReconnections
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.code.universal.smalltools.killGame
import com.coc.suncode.jar.code.universal.smalltools.runGame
import com.coc.suncode.jar.code.universal.tutorial.AllTutorials
import com.coc.suncode.jar.ui.schema.Schema
import kotlinx.coroutines.delay


/**
 * Waits for the game to enter the main screen within a specified timeout.
 * Returns true if successful, false if it times out.
 */
suspend fun enterMainScreen(isDoubleCheck: Boolean = false): Boolean =
    awaitMainScreen(isDoubleCheck, recoverGame = true)

internal suspend fun awaitSwitchedGame(): Boolean = awaitMainScreen(isDoubleCheck = true, recoverGame = false)

private suspend fun awaitMainScreen(isDoubleCheck: Boolean, recoverGame: Boolean): Boolean {
    // 1. Initialize the start time
    val startTime = System.currentTimeMillis()
    // 2. Get the timeout duration from GlobalVars (assumed to be in seconds)
    // We multiply by 1000 to compare milliseconds to milliseconds
    val timeoutSeconds = GlobalVars.configStates["enter_game_timer"]?.value?.toIntOrNull() ?: logAndRestart("enter main game error, can not get game timer")
    val timeoutMillis = timeoutSeconds * 1000L
    var mainBaseTutorialElements = 0
    // Counter to throttle clickRightBottom to roughly every 5 seconds
    var clickRightBottomCounter = 20
    // Counts consecutive passes where we're neither on the home page nor matched/tapped
    // any known popup schema, i.e. an unrecognized screen is blocking progress.
    var stuckPasses = 0
    GlobalVars.absorbEdge = 0
    while (System.currentTimeMillis() - startTime < timeoutMillis) {
        // Do not steal focus from the companion or send game-coordinate taps to its authorization UI.
        if (InGamesVars.currentGameVersion == GameVersion.CN &&
            GlobalVars.configStates["${Schema.ACCOUNT_SETTINGS.START_METHOD.key}${InGamesVars.currentAccountNumber}"]?.value == "2" &&
            QqAuthorizationManager.isToolAtFront()
        ) {
            delay(500)
            continue
        }
        // 3. Insert your logic to check if the main screen is actually visible
        if (!isGameAtFront()) {
            if (recoverGame) runGame()
        } else {
            if (isInHomePage()) {
                if (!isDoubleCheck) {
                    ShowMessage("已进入主界面")
                    return true
                }
                if (InGamesVars.currentGameVersion == GameVersion.CN) delay(1500)
                else delay(800)
                if (isInHomePage()) {
                    return true
                }
            }
            if (!checkReconnections()) return false
            ShowMessage("账号${InGamesVars.currentAccountNumber}，倒计时${((timeoutMillis - System.currentTimeMillis() + startTime) / 1000).toInt()}秒")
            val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult
                ?: logAndRestart("failed to take screenshot at close advertisement")
            // Rotation can briefly return a portrait settings frame after the game gains focus.
            if (frame.width < frame.height) {
                delay(200)
                continue
            }
            // Both update choices look like ordinary confirmations. Never tap either one automatically.
            if (InGamesVars.currentGameVersion == GameVersion.CN &&
                findMultiColors(schema = gameUpdateDialog, byteBuffer = frame, increment = 1) != null) {
                GlobalVars.isAutoRunEnabled = false
                GlobalVars.isPlaying.value = false
                ShowMessage("检测到国服游戏更新提示，辅助已暂停，请先处理游戏更新", isChecking = false)
                if (!recoverGame || GlobalVars.isSwitchingAccount) return false
                waitForPlay()
                continue
            }
            val matchedAdOrPopup = closeAdvertisements(frame)

            // Click right bottom roughly every 5 seconds
            if (clickRightBottomCounter++ >= 4) {
                clickRightBottom(5)
                clickRightBottomCounter = 0
            }

            val inTutorial = AllTutorials.checkIsInTutorial(mainBaseTutorialElements)
            if (inTutorial) mainBaseTutorialElements++

            // Diagnose unrecognized screens: not home, nothing matched/tapped, not a known
            // tutorial step. Logging every few passes (not every pass) avoids spamming while
            // still surfacing a screen no current schema covers, e.g. a new reward/dialog page.
            if (!matchedAdOrPopup && !inTutorial) {
                stuckPasses++
                if (stuckPasses % 5 == 0) {
                    ShowMessage.record("账号${InGamesVars.currentAccountNumber}，连续${stuckPasses}次未识别到主界面或已知弹窗，当前画面可能未被任何颜色方案覆盖")
                    dumpUnrecognizedScreen(stuckPasses)
                }
            } else {
                stuckPasses = 0
            }
        }
        // 4. Wait before checking again to save CPU cycles
        delay(1000)
    }

    // Return false if the loop finishes without finding the main screen
    if (recoverGame) killGame()
    return false
}

// Saves a screenshot so an unrecognized screen (no matching color schema) can be inspected
// after the fact instead of needing to reproduce it live.
// Uses the app's private storage: scoped storage on modern Android rejects direct writes to
// a non-default top-level directory like /sdcard/sun_debug from a regular File/FileOutputStream.
private suspend fun dumpUnrecognizedScreen(stuckPasses: Int) {
    try {
        val context = ScreenCaptureManager.getContext() ?: return
        val bitmap = ScreenCaptureManager.capture(asBitmap = true) as? Bitmap ?: return
        try {
            val dir = File(context.filesDir, "sun_debug")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "unrecognized_screen_${stuckPasses}_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            ShowMessage.record("调试：未识别画面截图已保存到 ${file.absolutePath}")
        } finally {
            bitmap.recycle()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ShowMessage.record("调试：未识别画面截图保存失败", throwable = e)
    }
}


suspend fun clickRightBottom(times: Int, delayTime: Int = 50) {
    repeat(times) {
        TouchActions.tap(1279, 100, false, delayTime)
    }
}


// CN 1280x720: neutral panel, purple download bar and two separate green buttons.
private val gameUpdateDialog = ColorSchema.parse(
    198, 128, 203, 133, "C5CBD0",
    "840|190|C5CBD0,150|340|E4A3DE,710|360|C231B0,590|345|E3A0DC," +
        "60|480|6AE2C2,795|485|60DEB8,435|475|C5CBD0,60|516|24A65E,830|515|23AA61",
    0, 0.9
)

// Returns true if any known popup/dialog/button schema was matched and tapped this pass,
// so callers can detect "stuck" screens where no candidate schema covers what's on screen.
private suspend fun closeAdvertisements(frame: ScreenCaptureManager.CaptureResult): Boolean {
    var screenBuffer = frame
    var matchedAny = false

    // 2. Define the schemas to check against
    val homeSchemas = listOf(
        MyColors.ExclusiveGift,
        MyColors.MorePointCoupon,
        MyColors.GreenConfirm,
        MyColors.CNAd,
        MyColors.ClanChat,
        MyColors.OldShopButton,
        MyColors.NewShopButton,
        MyColors.CNProsperity,
        MyColors.MagicalItem,
        MyColors.CNPuppetAd,
        MyColors.CNBackFromAwards,
        MyColors.CollectChest,
        MyColors.EditModeWrench,
        MyColors.MiddleGreenButton,
        MyColors.ChestRewardContinue,
        MyColors.ClanLeagueReturnCamp,
        MyColors.CNCultivationAd,
        MyColors.TencentQinglongAd,
        MyColors.NewUpgradeList,
        MyColors.TencentOrangeCross,
    )

    // 3. Iterate through schemas
    homeSchemas.forEach { schema ->
        // Check if the current schema exists on the current screenBuffer
        val point = findMultiColors(byteBuffer = screenBuffer, schema = schema, increment = 1)

        if (point != null) {
            matchedAny = true
            // If found, perform the tap
            TouchActions.tap(point.x, point.y, delayTime = 1000)
            // 4. Retake the screenBuffer so the next schema check uses the updated screen
            screenBuffer = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return@forEach // Use return@forEach to skip to next if capture fails
        }
    }
    // Reuse screenBuffer for remaining checks; refresh after each tap
    findMultiColors(byteBuffer = screenBuffer, schema = MyColors.UpgradeTHArrow, increment = 1)?.let {
        matchedAny = true
        TouchActions.tap(it.x + 50, it.y + 100, delayTime = 500)
        screenBuffer = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: logAndRestart("failed to take screenshot at close advertisement")
    }
    findMultiColors(byteBuffer = screenBuffer, schema = MyColors.CollectElixirCartTutorial, increment = 1)?.let {
        matchedAny = true
        TouchActions.tap(644, 377)
        repeat(10) {
            TouchActions.tap(946, 601, delayTime = 300)
        }

    }
    findMultiColors(byteBuffer = screenBuffer, schema = MyColors.TencentChildProtection, increment = 1)?.let {
        matchedAny = true
        TouchActions.tap(1011, 87, delayTime = 500)
        screenBuffer = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: logAndRestart("failed to take screenshot at close advertisement")
    }
    findMultiColors(byteBuffer = screenBuffer, schema = MyColors.DailyLoginReward, increment = 1)?.let {
        matchedAny = true
        // A disabled main world may dismiss this entry popup but must not claim its rewards.
        if (getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.ENABLED.key) &&
            getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.CLAIM_DAILY_REWARD.key)) {
            TouchActions.tap(622, 492, delayTime = 2000)
        } else {
            TouchActions.tap(it.x, it.y)
        }
        screenBuffer = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: logAndRestart("failed to take screenshot at close advertisement")
    }
    findMultiColors(byteBuffer = screenBuffer, schema = MyColors.ReturnAwards, increment = 1)?.let {
        matchedAny = true
        // Define the coordinate pairs in order of execution
        val tapPoints = listOf(
            257 to 297, 464 to 307, 662 to 305, 267 to 512, 466 to 511, 654 to 515, 882 to 513, 1077 to 101
        )

        // Iterate through points to reduce code redundancy
        tapPoints.forEach { (x, y) ->
            TouchActions.tap(x, y, delayTime = 100)
        }
        screenBuffer = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: logAndRestart("failed to take screenshot at close advertisement")
    }
    findMultiColors(byteBuffer = screenBuffer, schema = MyColors.CancelEditMode, increment = 1)?.let {
        matchedAny = true
        TouchActions.tap(it.x, it.y, delayTime = 500)
        TouchActions.tap(788, 464)
        screenBuffer = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: logAndRestart("failed to take screenshot at close advertisement")
    }
    if (findMultiColors(byteBuffer = screenBuffer, schema = MyColors.TrainingPageGlobal, increment = 1) != null) {
        matchedAny = true
        TouchActions.tap(1232, 65, delayTime = 300)
        return matchedAny
    }
    findMultiColors(byteBuffer = screenBuffer, schema = MyColors.TrainingPage, increment = 1)?.let {
        matchedAny = true
        TouchActions.tap(219, 139, delayTime = 1000)//close training tap
        TouchActions.tap(1232, 65, delayTime = 300)//close training page
    }
    if (MyColors.BattleRewardSchemas.any { findMultiColors(schema = it) != null }) {
        TouchActions.tap(920, 365, delayTime = 1000)
        matchedAny = true
    }
    return matchedAny
}

suspend fun isInHomePage(): Boolean {
    val screen = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult
        ?: return false

    suspend fun matches(schema: ColorSchema): Boolean =
        findMultiColors(byteBuffer = screen, schema = schema, increment = 1) != null

    // The global layout no longer puts the worker indicator next to the old train button.
    if (matches(MyColors.Trophy) && matches(MyColors.BuildingHammer)) return true

    val navigation = listOf(MyColors.TrainTroops, MyColors.ShopButton, MyColors.ShopButton2)
    if (navigation.none { matches(it) }) return false
    val workerSchemas = MyColors.MainBaseWorkerSchemas + MyColors.BuilderBaseWorkerSchemas + listOf(
        MyColors.GoblinWorker, MyColors.GoblinWorker2, MyColors.GoblinResearcher,
        MyColors.MainBaseBuildingUpgradeEntryGlobal, MyColors.MainBaseWorker6, MyColors.NewBuilderBaseWorker
    )
    return workerSchemas.any { matches(it) }
}
