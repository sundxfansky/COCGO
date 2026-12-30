package com.coc.suncode.jar.code.universal.smalltools

import android.os.Environment
import android.os.SystemClock
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.RunShell
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.fileactions.LogHelper.logAndRestart
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.colorschema.VillageControls
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.recognizer.TextRecognizer
import com.coc.suncode.jar.ui.schema.Schema
import kotlinx.coroutines.delay


suspend fun checkReconnections(): Boolean {
    // Invalidate pending gestures on the old page while the game reconnects.
    var retried = false
    return checkReconnections { retried = true } && !retried
}

// Recheck foreground after OCR. Never apply a game-coordinate touch to a different app.
internal suspend fun retryConnection(
    label: String, inGame: suspend () -> Boolean, tap: suspend (Int, Int) -> Unit
): Boolean {
    if (label.trim() != "重试" || !inGame()) return false
    tap(336, 458)
    return true
}

internal suspend fun checkReconnections(onRetry: () -> Unit): Boolean {
    // 1. Capture the screen and cast safely

    checkPrivacy()

    // 2. Define the schemas to check against
    val homeSchemas = listOf(
        MyColors.Reconnection, MyColors.ReconnectionOnCloudPhone, MyColors.RatingOnCloudPhone
    )
    val screenBuffer = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return true
    // Network interruptions are distinct from another device taking over the account.
    if (findMultiColors(VillageControls.darkDialog, byteBuffer = screenBuffer) != null &&
        retryConnection(TextRecognizer.recognizeSingleLine(300, 438, 376, 476), ::isGameAtFront) { x, y ->
            ShowMessage("连接中断，正在重试")
            TouchActions.tap(x, y, delayTime = 1200)
        }
    ) {
        onRetry()
        return true
    }
    // Inspect every variant; an unmatched pattern must not hide subsequent cloud-phone dialogs.
    for (schema in homeSchemas) {
        if (findMultiColors(byteBuffer = screenBuffer, schema = schema) != null) {
            // Count white pixels in the confirmation area; skip this iteration if insufficient
            val whiteCount = countWhitePixels(screenBuffer, 270, 230, 1010, 430)
            if (whiteCount <= 100) {
                continue
            }
            // Retrieve the configuration state for the specific account
            val configKey = Schema.GLOBAL_SETTINGS.AFTER_KICK_OPTION.key
            val action = GlobalVars.configStates[configKey]?.value?.toInt() ?: logAndRestart("Can not get $configKey")
            // 4. Implement logic based on the action value
            when (action) {
                0 -> {
                    // Action: Tap the "Reload" button
                    TouchActions.tap(379, 458)
                    TouchActions.tap(793, 459)//Rating Notification
                    TouchActions.tap(338, 511)//Tutorial "Confirm" button
                }

                1 -> {
                    val setting = Schema.GLOBAL_SETTINGS.AFTER_KICK_COOLDOWN_MINUTES
                    val minutes = getStaticConfig(setting.key).toIntOrNull()?.coerceAtLeast(0)
                        ?: setting.defaultValue.toString().toInt()
                    val account = InGamesVars.currentAccountNumber
                    InGamesVars.accountCooldownTracker.startCooldown(account, minutes, SystemClock.elapsedRealtime())
                    ShowMessage("账号 $account 被顶号，冷却 $minutes 分钟，准备切换其他账号")
                    // The main loop skips this account until its deadline instead of pausing every account.
                    return false
                }

                2 -> {
                    // Action: Wait/Idle
                    delay(1000)
                }
            }
            return true
        }
    }
    return true
}

/**
 * Counts pixels in the given region where R, G, B are all greater than 235 (white).
 * Uses absolute ByteBuffer.get(index) so it is position-independent.
 */
private fun countWhitePixels(
    screenBuffer: ScreenCaptureManager.CaptureResult, x1: Int, y1: Int, x2: Int, y2: Int
): Int {
    if (x1 < 0 || y1 < 0 || x2 > screenBuffer.width || y2 > screenBuffer.height) return 0
    val buf = screenBuffer.buffer
    val pixelStride = screenBuffer.pixelStride
    val rowStride = screenBuffer.rowStride
    var count = 0
    for (y in y1 until y2) {
        for (x in x1 until x2) {
            val offset = y * rowStride + x * pixelStride
            val r = buf.get(offset).toInt() and 0xFF
            val g = buf.get(offset + 1).toInt() and 0xFF
            val b = buf.get(offset + 2).toInt() and 0xFF
            if (r > 235 && g > 235 && b > 235) count++
        }
    }
    return count
}

private suspend fun checkPrivacy() {
    val point = findMultiColors(schema = MyColors.PrivacyInfo)
    if (point != null) {
        TouchActions.tap(point.x, point.y, delayTime = 200)
        reExtractGameSavings()
    }
}

suspend fun reExtractGameSavings() {
    // 1. Configuration items
    val packageName = "com.supercell.clashofclans"
    val folderName = "sunGlobalGameSave"
    val targetSubDirs = listOf("shared_prefs")

    // 2. Environment path preparation
    val suffix = InGamesVars.currentAccountNumber
    val sdPath = Environment.getExternalStorageDirectory().path

    val gameRootDir = "$sdPath/sunFiles/$folderName"
    val targetSaveDir = "$gameRootDir/$suffix"

    // 3. Core modification: if folder exists, delete it directly for re-extraction
    // Use [ -d ] to check if directory exists, if yes execute rm -rf
    val cleanCmd = "[ -d \"$targetSaveDir\" ] && rm -rf \"$targetSaveDir\""
    RunShell.run(cleanCmd)

    // 4. Create directory structure (need to recreate after rm)
    RunShell.run("mkdir -p \"$targetSaveDir\"")

    // 5. Execute data copy
    targetSubDirs.forEach { dir ->
        val destPath = "$targetSaveDir/$dir"
        // Create target subdirectory
        RunShell.run("mkdir -p \"$destPath\"")

        // 使用 Root 权限从 /data/data/ 复制到 SD 卡
        // 注意：这里拷贝的是内容，建议保留目录权限或结构
        val copyCmd = "cp -r /data/data/$packageName/$dir/* \"$destPath\""
        RunShell.run(copyCmd)
    }
}
