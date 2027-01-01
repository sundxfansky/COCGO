package com.coc.suncode.jar.code.universal.buildings.upgrade

import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.recognizer.TextRecognizer
import com.coc.suncode.jar.code.universal.smalltools.baseOnFrame
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.code.universal.validVillageFrame
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.yolo.YoloDetector
import kotlinx.coroutines.delay

// Sample the control and both independent price readers on the same immutable screenshot.
internal suspend fun instantBuildQuote(frame: CaptureResult): BuildQuote? {
    if (!validVillageFrame(frame) || villageScreen(frame) !in setOf(VillageScreen.MAIN, VillageScreen.UNKNOWN) ||
        baseOnFrame(frame) != BaseType.Main) return null
    val point = listOf(MyColors.UpgradeGemIcon, MyColors.UpgradeGemIcon2, MyColors.UpgradeGemIcon3)
        .firstNotNullOfOrNull { findMultiColors(it, byteBuffer = frame, increment = 1) } ?: return null
    val left = point.x - 80
    val right = point.x + 72
    val top = point.y - 45
    val label = TextRecognizer.readLine(frame, left, top, right, point.y)
    if (!label.trim().matches(Regex("[1-9][0-9]*"))) return null
    val digits = TextRecognizer.onFrame(frame, left, top, right, point.y, emptyList<Int>()) { crop ->
        if (!YoloDetector.loadWeights("numbers")) return@onFrame emptyList()
        try {
            val found = YoloDetector.detect(crop, clearWeightsAfter = false)
            if (found.any { !it.score.isFinite() || it.score < 0.5f }) return@onFrame emptyList()
            found.sortedBy { it.boundingBox.centerX() }.map { it.classIndex }
        } finally {
            YoloDetector.clearWeights()
        }
    }
    val cost = verifiedGemCost(digits, label) ?: return null
    return BuildQuote(cost, point.x, point.y)
}

internal suspend fun instantBuildPrompt(frame: CaptureResult): Int? {
    if (!validVillageFrame(frame) || villageScreen(frame) != VillageScreen.UNKNOWN) return null
    val button = findMultiColors(MyColors.MiddleGreenConfirm, byteBuffer = frame, increment = 1) ?: return null
    // The known button pattern covers a rectangle of 158 by 38 pixels, anchored at the first sample.
    if (638 !in button.x..button.x + 157 || 456 !in button.y..button.y + 37) return null
    val lines = TextRecognizer.readLines(frame, 298, 185, 980, 423)
    return finishPromptCost(lines.joinToString("") { it.text })
}

private suspend fun captureFrame() = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult

// Preserve the previous public helper signature for dynamically loaded callers.
suspend fun detectInstantBuildCost(): Int? = captureFrame()?.let { instantBuildQuote(it)?.cost }

internal suspend fun tryInstantBuild(): InstantResult {
    val result = guardedInstantBuild(::buildLimit,
        foreground = { GlobalVars.isPlaying.value && !GlobalVars.isSwitchingAccount && isGameAtFront() },
        quote = { captureFrame()?.let { instantBuildQuote(it) } },
        open = { TouchActions.tap(it.x, it.y, isJitter = false, delayTime = 500) },
        confirmation = { captureFrame()?.let { instantBuildPrompt(it) } },
        submit = { TouchActions.tap(638, 456, isJitter = false, delayTime = 500) },
        settle = { delay(180) })
    ShowMessage.record("VillageCheck stage=instant_build result=$result")
    if (result == InstantResult.REVIEW) {
        GlobalVars.isAutoRunEnabled = false
        GlobalVars.isPlaying.value = false
        ShowMessage("宝石确认页或价格未能复核，已暂停。请检查画面并手动返回村庄。", isChecking = false)
    }
    return result
}
