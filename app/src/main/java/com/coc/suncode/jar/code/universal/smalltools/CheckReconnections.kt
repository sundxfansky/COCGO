package com.coc.suncode.jar.code.universal.smalltools

import android.os.Environment
import android.os.SystemClock
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.RunShell
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.colorschema.VillageControls
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.GameVersion
import com.coc.suncode.jar.code.universal.hasIdleDialogBackground
import com.coc.suncode.jar.code.universal.validVillageFrame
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

internal enum class ConnectionPrompt { NONE, IDLE, RETRY, TAKEOVER, UNCONFIRMED }
internal enum class ConnectionAction { CONTINUE, RELOAD_IDLE, RETRY, RELOAD_ACCOUNT, COOLDOWN, WAIT }

// A reload label alone can belong to a session opened elsewhere. Require the inactivity text too.
internal fun classifyConnection(title: String, body: String, label: String): ConnectionPrompt {
    fun String.compact() = filterNot { it.isWhitespace() }
    val heading = title.compact().trimEnd('?', '？')
    val reason = body.compact()
    val reload = label.compact() in setOf("重新载入游戏", "重新加载游戏")
    val takeover = listOf("另一台设备", "其他设备", "其它设备", "另一部设备").any {
        it in heading || it in reason
    }
    return when {
        takeover -> ConnectionPrompt.TAKEOVER
        reload && heading == "还在吗" && "太久" in reason && "操作" in reason -> ConnectionPrompt.IDLE
        label.compact() == "重试" -> ConnectionPrompt.RETRY
        else -> ConnectionPrompt.UNCONFIRMED
    }
}

internal fun connectionAction(prompt: ConnectionPrompt, option: String): ConnectionAction = when (prompt) {
    ConnectionPrompt.NONE -> ConnectionAction.CONTINUE
    ConnectionPrompt.IDLE -> ConnectionAction.RELOAD_IDLE
    ConnectionPrompt.RETRY -> ConnectionAction.RETRY
    ConnectionPrompt.UNCONFIRMED -> ConnectionAction.WAIT
    ConnectionPrompt.TAKEOVER -> when (option) {
        "0" -> ConnectionAction.RELOAD_ACCOUNT
        "1" -> ConnectionAction.COOLDOWN
        else -> ConnectionAction.WAIT
    }
}

internal suspend fun connectionPrompt(frame: ScreenCaptureManager.CaptureResult): ConnectionPrompt {
    if (!validVillageFrame(frame)) return ConnectionPrompt.UNCONFIRMED
    if (hasIdleDialogBackground(frame) ||
        findMultiColors(VillageControls.darkDialog, byteBuffer = frame, increment = 1) != null) {
        val title = TextRecognizer.readLine(frame, 298, 241, 452, 293)
        val body = TextRecognizer.readLine(frame, 299, 315, 868, 362)
        val label = TextRecognizer.readLine(frame, 299, 445, 478, 488)
        val prompt = classifyConnection(title, body, label)
        if (prompt != ConnectionPrompt.UNCONFIRMED) return prompt
        // Short retry labels can be lost when recognized with the full reload button width.
        return classifyConnection(title, body, TextRecognizer.readLine(frame, 300, 438, 376, 476))
    }
    val legacy = listOf(MyColors.Reconnection, MyColors.ReconnectionOnCloudPhone)
    if (legacy.any { findMultiColors(byteBuffer = frame, schema = it) != null } &&
        countWhitePixels(frame, 270, 230, 1010, 430) > 100) return ConnectionPrompt.TAKEOVER
    return ConnectionPrompt.NONE
}

// Reject stale UI decisions and issue at most one gesture per confirmed interruption.
internal suspend fun sendConnectionAction(
    prompt: ConnectionPrompt, action: ConnectionAction,
    stillVisible: suspend () -> Boolean, inGame: suspend () -> Boolean, tap: suspend (Int, Int) -> Unit
): Boolean {
    val point = when {
        prompt == ConnectionPrompt.RETRY && action == ConnectionAction.RETRY -> 336 to 458
        prompt == ConnectionPrompt.IDLE && action == ConnectionAction.RELOAD_IDLE -> 380 to 464
        prompt == ConnectionPrompt.TAKEOVER && action == ConnectionAction.RELOAD_ACCOUNT -> 379 to 458
        else -> return false
    }
    if (!stillVisible() || !inGame()) return false
    tap(point.first, point.second)
    return true
}

internal suspend fun checkReconnections(deadline: Long = Long.MAX_VALUE, onRetry: () -> Unit): Boolean {
    val account = InGamesVars.currentAccountNumber
    val switching = GlobalVars.isSwitchingAccount
    fun active() = SystemClock.elapsedRealtime() < deadline && account == InGamesVars.currentAccountNumber &&
        switching == GlobalVars.isSwitchingAccount && (switching || GlobalVars.isPlaying.value)
    if (!active()) return false
    // The privacy flow belongs to the global edition and never runs during a CN reconnect.
    if (InGamesVars.currentGameVersion == GameVersion.GLOBAL) checkPrivacy()
    val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult
        ?: return false
    val prompt = connectionPrompt(frame)
    if (!active()) return false
    if (prompt == ConnectionPrompt.NONE) return true
    val action = connectionAction(prompt, getStaticConfig(Schema.GLOBAL_SETTINGS.AFTER_KICK_OPTION.key))
    ShowMessage.record("VillageCheck stage=connection prompt=$prompt action=$action")
    when (action) {
        ConnectionAction.COOLDOWN -> {
            val setting = Schema.GLOBAL_SETTINGS.AFTER_KICK_COOLDOWN_MINUTES
            val minutes = getStaticConfig(setting.key).toIntOrNull()?.coerceAtLeast(0)
                ?: setting.defaultValue.toString().toInt()
            InGamesVars.accountCooldownTracker.startCooldown(account, minutes, SystemClock.elapsedRealtime())
            ShowMessage("账号 $account 被顶号，冷却 $minutes 分钟，准备切换其他账号")
            return false
        }
        ConnectionAction.WAIT -> delay(1000)
        ConnectionAction.CONTINUE -> return true
        else -> {
            val tapped = sendConnectionAction(prompt, action, {
                val current = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult
                current != null && connectionPrompt(current) == prompt
            }, {
                isGameAtFront() && active() &&
                    connectionAction(prompt, getStaticConfig(Schema.GLOBAL_SETTINGS.AFTER_KICK_OPTION.key)) == action
            }) { x, y ->
                TouchActions.tap(x, y, isJitter = false, delayTime = 1200)
            }
            ShowMessage.record("VillageCheck stage=connection prompt=$prompt tapped=$tapped")
            if (!tapped) delay(300)
        }
    }
    // Suppress all popup and tutorial gestures on the previous screen, also while waiting.
    onRetry()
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
