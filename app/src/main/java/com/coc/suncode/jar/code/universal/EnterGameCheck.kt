package com.coc.suncode.jar.code.universal

import com.coc.suncode.jar.code.colorschema.ColorSchema
import android.graphics.Bitmap
import android.os.SystemClock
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
import com.coc.suncode.jar.code.universal.smalltools.getStaticConfig
import com.coc.suncode.jar.code.universal.buildings.BaseType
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

internal fun pauseUnexpectedBattle() {
    GlobalVars.isAutoRunEnabled = false
    GlobalVars.isPlaying.value = false
    ShowMessage("村庄导航时检测到进行中的战斗，已暂停，请在返回村庄后继续", isChecking = false)
}

private suspend fun awaitMainScreen(isDoubleCheck: Boolean, recoverGame: Boolean): Boolean {
    // 1. Initialize the start time
    var startTime = SystemClock.elapsedRealtime()
    // 2. Get the timeout duration from GlobalVars (assumed to be in seconds)
    // We multiply by 1000 to compare milliseconds to milliseconds
    val timeoutSeconds = GlobalVars.configStates["enter_game_timer"]?.value?.toIntOrNull() ?: logAndRestart("enter main game error, can not get game timer")
    val timeoutMillis = timeoutSeconds * 1000L
    var mainBaseTutorialElements = 0
    // Counts consecutive passes where we're neither on the home page nor matched/tapped
    // any known popup schema, i.e. an unrecognized screen is blocking progress.
    var stuckPasses = 0
    suspend fun updateAndReset(): Boolean {
        if (!CnGameUpdate.finish()) {
            GlobalVars.isAutoRunEnabled = false
            GlobalVars.isPlaying.value = false
            if (!recoverGame || GlobalVars.isSwitchingAccount) return false
            waitForPlay()
        }
        startTime = SystemClock.elapsedRealtime()
        stuckPasses = 0
        return true
    }
    GlobalVars.absorbEdge = 0
    while (SystemClock.elapsedRealtime() - startTime < timeoutMillis) {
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
            if (InGamesVars.currentGameVersion == GameVersion.CN && CnGameUpdate.pendingInstall()) {
                if (!updateAndReset()) return false
                continue
            }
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
            var retried = false
            if (!checkReconnections(startTime + timeoutMillis) { retried = true }) return false
            if (retried) continue
            // Foreground and image checks can outlast the deadline. Never tap after expiry.
            val remaining = timeoutMillis - (SystemClock.elapsedRealtime() - startTime)
            if (remaining <= 0) break
            ShowMessage("账号${InGamesVars.currentAccountNumber}，倒计时${(remaining + 999) / 1000}秒")
            val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult
                ?: logAndRestart("failed to take screenshot at close advertisement")
            // Rotation can briefly return a portrait settings frame after the game gains focus.
            if (!validVillageFrame(frame)) {
                delay(200)
                continue
            }
            if (InGamesVars.currentGameVersion == GameVersion.CN && CnGameUpdate.detect(frame) != null) {
                if (!updateAndReset()) return false
                continue
            }
            // A page transition invalidates old coordinates. Never pulse a fixed corner on unknown screens.
            val overlay = villageOverlay(frame)
            if (overlay == VillageScreen.BATTLE) {
                ShowMessage.record("VillageCheck stage=entry screen=BATTLE action=stop")
                pauseUnexpectedBattle()
                return false
            }
            if (overlay == VillageScreen.DIALOG || overlay == VillageScreen.PANEL || overlay == VillageScreen.LOADING ||
                (overlay?.settingsWindow == true && !hasSettingsClose(frame)) || !isGameAtFront() ||
                SystemClock.elapsedRealtime() - startTime >= timeoutMillis) {
                delay(350)
                continue
            }
            val screen = overlay ?: if (hasHomeMarkers(frame)) continue else VillageScreen.UNKNOWN
            val popup = entryCandidate(frame, screen)
            when (popup?.let { dispatchPopup(it, startTime + timeoutMillis) } ?: PopupResult.NONE) {
                PopupResult.PAUSE -> return false
                PopupResult.HANDLED -> { stuckPasses = 0; delay(300); continue }
                PopupResult.CHANGED -> { delay(250); continue }
                PopupResult.NONE -> if (screen != VillageScreen.UNKNOWN) { delay(350); continue }
            }

            if (!isGameAtFront() || SystemClock.elapsedRealtime() - startTime >= timeoutMillis) continue
            val inTutorial = AllTutorials.checkIsInTutorial(mainBaseTutorialElements)
            if (inTutorial) mainBaseTutorialElements++

            // Diagnose unrecognized screens: not home, nothing matched/tapped, not a known
            // tutorial step. Logging every few passes (not every pass) avoids spamming while
            // still surfacing a screen no current schema covers, e.g. a new reward/dialog page.
            if (!inTutorial) {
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

    // Loading may have finished during the last popup pass or delay.
    if (isGameAtFront() && isInHomePage()) return !isDoubleCheck || isInHomePage()
    if (recoverGame && isGameAtFront()) {
        val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult
        if (frame != null && villageScreen(frame) == VillageScreen.BATTLE) pauseUnexpectedBattle()
        else if (frame != null && validVillageFrame(frame)) killGame()
    }
    return false
}

// Saves a screenshot so an unrecognized screen (no matching color schema) can be inspected
// after the fact instead of needing to reproduce it live.
// Uses the app's private storage: scoped storage on modern Android rejects direct writes to
// a non-default top-level directory like /sdcard/sun_debug from a regular File/FileOutputStream.
internal fun debugImageSlot(option: String, passes: Int): Int? =
    if (option == "1" && passes >= 5 && passes % 5 == 0) (passes / 5 - 1) % 6 else null

private suspend fun dumpUnrecognizedScreen(stuckPasses: Int) {
    val slot = debugImageSlot(getStaticConfig(Schema.GLOBAL_SETTINGS.RUNTIME_SCREENSHOT.key), stuckPasses)
        ?: return
    if (!isGameAtFront()) return
    try {
        val context = ScreenCaptureManager.getContext() ?: return
        val bitmap = ScreenCaptureManager.capture(asBitmap = true) as? Bitmap ?: return
        try {
            val dir = File(context.filesDir, "sun_debug")
            if (!dir.exists()) dir.mkdirs()
            // Keep only six private diagnostic slots. Do not delete unrelated or historical files.
            if (bitmap.width != 1280 || bitmap.height != 720 || !isGameAtFront()) return
            val file = File(dir, "village_unknown_$slot.png")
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


// Navigation and the entry loop share the same dry, replayable popup classifier.
internal suspend fun dismissVillageOverlay(overlay: VillageScreen, deadline: Long): Boolean {
    if (!overlay.canDismiss || !isGameAtFront()) return false
    val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return false
    if (villageOverlay(frame) != overlay) return false
    val popup = overlayPopup(frame, overlay) ?: return false
    return dispatchPopup(popup, deadline) == PopupResult.HANDLED
}

private enum class PopupResult { NONE, CHANGED, HANDLED, PAUSE }

private suspend fun entryCandidate(frame: ScreenCaptureManager.CaptureResult, screen: VillageScreen): EntryPopup? {
    if (screen.canDismiss) return overlayPopup(frame, screen)
    if (screen != VillageScreen.UNKNOWN) return null
    // An account switch may navigate, but must not collect another account's rewards.
    val active = GlobalVars.isPlaying.value && !GlobalVars.isSwitchingAccount &&
        GlobalVars.configStates[Schema.GLOBAL_SETTINGS.BATCH_CREATE_ACCOUNT.key] != null
    return legacyPopup(frame,
        active && getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.ENABLED.key),
        active && getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.CLAIM_DAILY_REWARD.key),
        active && getBooleanConfigRuntime(Schema.BUILDER_BASE_SETTINGS.ENABLED.key))
}

private suspend fun dispatchPopup(popup: EntryPopup, deadline: Long): PopupResult {
    val account = InGamesVars.currentAccountNumber
    val switching = GlobalVars.isSwitchingAccount
    suspend fun active() = isGameAtFront() && SystemClock.elapsedRealtime() < deadline &&
        switching == GlobalVars.isSwitchingAccount && (switching || GlobalVars.isPlaying.value) &&
        InGamesVars.currentAccountNumber == account
    suspend fun observe(): EntryPopup? {
        val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return null
        return entryCandidate(frame, villageScreen(frame))
    }
    delay(150)
    val trace = "VillageCheck stage=entry screen=${popup.screen} action=${popup.action}"
    if (popup.points.isEmpty()) {
        if (!active() || observe() != popup || !active()) return PopupResult.CHANGED
        ShowMessage.record("$trace tapped=false result=REVIEW")
        GlobalVars.isAutoRunEnabled = false
        GlobalVars.isPlaying.value = false
        ShowMessage("检测到编辑或奖励页面，已暂停。请手动处理后再继续。", isChecking = false)
        return PopupResult.PAUSE
    }
    val sent = applyPopup(popup, ::active, ::observe) {
        TouchActions.tap(it.x, it.y, isJitter = false, delayTime = it.waitMs)
    }
    ShowMessage.record("$trace count=$sent tapped=${sent > 0}")
    return if (sent == 0) PopupResult.CHANGED else PopupResult.HANDLED
}

// CN 19.101: require the hammer, both resource add buttons and the battle button together.
private val cnVillage by lazy { ColorSchema.parse(
    1034, 587, 1039, 592, "0ECCFA",
    "10|92|0FB7FC,104|81|10BBFD,34|30|E3D1BE,27|44|DDCAB6,70|58|0D70B7," +
        "-77|-394|2CAC44,-68|-402|FFFFFF,-79|-344|2CAD44,-68|-352|FFFFFF," +
        "-889|-2|0ECEFA,-896|95|0FB7FC,-791|91|0FB8FC,-786|13|0EC8FB",
    0, 0.88
) }

suspend fun isInHomePage(): Boolean {
    val screen = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult
        ?: return false
    return isHomeFrame(screen)
}

// Replay the actual raw-buffer decision offline, including rejection of dialogs and menus.
internal suspend fun isHomeFrame(screen: ScreenCaptureManager.CaptureResult): Boolean =
    villageOverlay(screen) == null && hasHomeMarkers(screen)

internal suspend fun hasHomeMarkers(screen: ScreenCaptureManager.CaptureResult): Boolean {
    suspend fun matches(schema: ColorSchema): Boolean =
        findMultiColors(byteBuffer = screen, schema = schema, increment = 1) != null

    if (screen.width == 1280 && screen.height == 720 && InGamesVars.currentGameVersion == GameVersion.CN &&
        matches(cnVillage)) return true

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
