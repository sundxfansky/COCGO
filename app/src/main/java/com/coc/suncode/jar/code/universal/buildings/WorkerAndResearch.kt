package com.coc.suncode.jar.code.universal.buildings

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.bugreporter.BugReporter
import com.coc.suncode.jar.code.colorschema.ColorSchema
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.jar.code.universal.enterMainScreen
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.panelBase
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.core.util.touchactions.TouchActions
import kotlinx.coroutines.delay
import com.coc.suncode.jar.code.universal.recognizer.TextRecognizer

/**
 * Data class representing the worker information (available/total).
 */
data class WorkerInfo(val available: Int, val total: Int)

enum class BaseType {
    Builder, Main
}

internal enum class PanelAccess { READY, CLASSIC, STOP }

/**
 * Unified worker and research detection logic for both Main Base and Builder Base.
 * Dispatches on [BaseType] to handle base-specific differences (color schemas, goblin checks, messages).
 */
object WorkerAndResearch {
    // The old crop included the icon above the slash. "1/1" then became "171" on the CN client.
    // Require a real separator: a number alone or a reversed fraction must never imply an idle lab.
    internal fun parseLabCounter(text: String): WorkerInfo? {
        val value = text.filterNot { it.isWhitespace() }.replace('／', '/')
            .replace('O', '0').replace('o', '0').replace('I', '1').replace('l', '1')
        return when (value) {
            "0/1" -> WorkerInfo(0, 1)
            "1/1" -> WorkerInfo(1, 1)
            else -> null
        }
    }

    internal suspend fun readLabCounter(
        read: suspend (Int, Int, Int, Int) -> String
    ): WorkerInfo? = parseLabCounter(read(1204, 544, 1256, 569))
        ?: parseLabCounter(read(1199, 543, 1259, 569))

    // A shared hammer or a stale frame from a different village cannot identify the requested world.
    private suspend fun currentVillage(baseType: BaseType): ScreenCaptureManager.CaptureResult? {
        val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return null
        val scene = villageScreen(frame)
        if (scene.base != baseType) {
            ShowMessage.record("VillageCheck stage=counter expected=$baseType screen=$scene action=skip")
            return null
        }
        return frame
    }

    // Detect the current layout first so legacy global accounts can still use the top bar.
    internal suspend fun openBuildings(baseType: BaseType): Boolean {
        when (openSidePanel(baseType, VillageScreen.BUILDINGS)) {
            PanelAccess.READY -> return true
            PanelAccess.STOP -> return false
            PanelAccess.CLASSIC -> Unit
        }
        val frame = currentVillage(baseType) ?: return false
        val oldIcons = when (baseType) {
            BaseType.Main -> MyColors.MainBaseWorkerSchemas
            BaseType.Builder -> MyColors.BuilderBaseWorkerSchemas
        }
        val worker = oldIcons.firstNotNullOfOrNull { findMultiColors(it, byteBuffer = frame, increment = 1) } ?: return false
        if (!isGameAtFront()) return false
        TouchActions.tap(worker.x, worker.y, delayTime = 500)
        // Classic OCR independently confirms the list before a row can be used.
        return isGameAtFront()
    }

    // The two villages share the hammer. The highlighted tab geometry identifies which panel opened.
    internal suspend fun openSidePanel(baseType: BaseType, requested: VillageScreen): PanelAccess {
        require(requested == VillageScreen.BUILDINGS || requested == VillageScreen.RESEARCH)
        val home = currentVillage(baseType) ?: return PanelAccess.STOP
        if (findMultiColors(MyColors.MainBaseBuildingUpgradeEntryGlobal, byteBuffer = home, increment = 1) == null) {
            val marker = if (baseType == BaseType.Main) MyColors.MainBaseWorker6 else MyColors.NewBuilderBaseWorker
            return if (findMultiColors(marker, byteBuffer = home, increment = 1) != null) PanelAccess.STOP else PanelAccess.CLASSIC
        }
        if (!isGameAtFront()) return PanelAccess.STOP
        TouchActions.tap(1200, 619, isJitter = false, delayTime = 500)
        suspend fun confirmedTab(): VillageScreen? {
            if (!isGameAtFront()) return null
            val f = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return null
            val tab = villageScreen(f)
            return tab.takeIf { it.panel && panelBase(f) == baseType }
        }
        val initial = confirmedTab() ?: return PanelAccess.STOP
        if (initial != requested) {
            val x = when {
                requested == VillageScreen.BUILDINGS -> 973
                baseType == BaseType.Main -> 1062
                else -> 1192
            }
            if (confirmedTab() != initial || !isGameAtFront()) return PanelAccess.STOP
            TouchActions.tap(x, 681, isJitter = false, delayTime = 500)
        }
        delay(150)
        val result = confirmedTab()
        ShowMessage.record("VillageCheck stage=panel base=$baseType initial=$initial target=$requested result=$result")
        return if (result == requested) PanelAccess.READY else PanelAccess.STOP
    }


    /**
     * Detects the number of workers for the given base type.
     * @return A [WorkerInfo] object. If detection fails, returns (0, 0).
     */
    suspend fun detectWorkerNumber(baseType: BaseType): WorkerInfo {
        // Must double-check to wait for a little bit, otherwise the detection will fail.
        if (!enterMainScreen(true)) return WorkerInfo(0, 0)
        val frame = currentVillage(baseType) ?: return WorkerInfo(0, 0)
        val icon = if (baseType == BaseType.Main) MyColors.MainBaseWorker6 else MyColors.NewBuilderBaseWorker
        if (findMultiColors(icon, byteBuffer = frame, increment = 1) != null) return detectBottomWorkers(baseType, frame)
        // The regular counter does not include the goblin worker.
        if (baseType == BaseType.Main && listOf(MyColors.GoblinWorker, MyColors.GoblinWorker2).any { findMultiColors(it) != null }) {
            return WorkerInfo(0, 6)
        }

        val workerSchemas = when (baseType) {
            BaseType.Builder -> MyColors.BuilderBaseWorkerSchemas
            BaseType.Main -> MyColors.MainBaseWorkerSchemas
        }
        val baseName = when (baseType) {
            BaseType.Builder -> "夜世界"; BaseType.Main -> "主世界"
        }
        val bugTag = when (baseType) {
            BaseType.Builder -> "Builder_Base_Worker"; BaseType.Main -> "Main_Base_Worker"
        }

        val worker = findMultiColorsUntil(schemas = workerSchemas, duration = 200)
        if (worker != null) {
            // Define the crop region for the worker number text
            val startX = (worker.x - 50).coerceAtLeast(0)
            val startY = 0
            val endX = (worker.x + 250).coerceAtMost(1280)
            val endY = 70

            val results = TextRecognizer.recognize(startX, startY, endX, endY, useChinese = false, applyPreprocess = true, threshold = 240)

            // Sort by x-axis position to ensure left-to-right reading order
            val combinedText = results.sortedBy { it.position?.left ?: 0 }.joinToString("") { it.text }
            val workerInfo = parseWorkerInfo(combinedText)
            if (workerInfo != WorkerInfo(0, 0)) return workerInfo
            // Fallback: OCR failed, use color-based pattern matching on the preprocessed bitmap
            return detectWorkerByColorMatch(startX, startY, endX, endY)
        }
        ShowMessage("未检测到${baseName}工人，已将错误截图保存到/sdcard/sunFiles/bugReporter\n请反馈给作者")
        BugReporter.takeScreenshot("${bugTag}_Not_Detected")
        return WorkerInfo(0, 0)
    }

    private suspend fun detectBottomWorkers(baseType: BaseType, frame: ScreenCaptureManager.CaptureResult): WorkerInfo {
        // Both villages show workers on the left and the lab on the right on the current layout.
        val workers = parseWorkerInfo(TextRecognizer.readLine(frame, 1134, 541, 1194, 569))
        if (workers.total > 0) return workers
        val retry = parseWorkerInfo(TextRecognizer.readLine(frame, 1129, 541, 1194, 569))
        if (retry.total > 0) return retry
        if (findMultiColors(MyColors.MainBaseBuildingUpgradeEntryGlobal, byteBuffer = frame, increment = 1) != null) {
            ShowMessage.record("VillageCheck stage=worker base=$baseType count=unknown action=skip")
            return WorkerInfo(0, 0)
        }
        // The older layout has just one counter. Do not trust it if it looks like the lab.
        val results = TextRecognizer.readLine(frame, 1186, 531, 1247, 572)
        val recognized = parseWorkerInfo(results)
        // A 0/1 or 1/1 in the right column may be the lab. Do not start a build on that evidence.
        if (recognized.total == 1) return WorkerInfo(0, 0)
        if (recognized.total > 0) return recognized

        // The Builder Base counter may show a single available-worker digit.
        if (baseType == BaseType.Builder) {
            return detectWorkerByColorMatch(1186, 531, 1247, 572, useGlobalDigit = true)
        }
        return WorkerInfo(0, 0)
    }

    /**
     * Detects if research is available for the given base type.
     * @return true if research is available, false otherwise.
     */
    suspend fun detectResearch(baseType: BaseType): Boolean {
        // Must double-check to wait for a little bit, otherwise the detection will fail.
        if (!enterMainScreen(true)) return false
        val baseName = when (baseType) {
            BaseType.Builder -> "夜世界"; BaseType.Main -> "主世界"
        }
        val bugTag = when (baseType) {
            BaseType.Builder -> "Builder_Base_Research"; BaseType.Main -> "Main_Base_Research"
        }

        val frame = currentVillage(baseType) ?: return false
        val workerIcon = if (baseType == BaseType.Main) MyColors.MainBaseWorker6 else MyColors.NewBuilderBaseWorker
        if (findMultiColors(workerIcon, byteBuffer = frame, increment = 1) != null) {
            val lab = readLabCounter { l, t, r, b -> TextRecognizer.readLine(frame, l, t, r, b) }
            ShowMessage.record("VillageCheck stage=research base=$baseType lab=" +
                (lab?.let { "${it.available}/${it.total}" } ?: "unknown"))
            // On the two-counter layout, never read the old top bar as a substitute for a missing lab.
            return lab?.available == 1
        }

        // MainBase-only: goblin researcher pre-check
        if (baseType == BaseType.Main && findMultiColors(schema = MyColors.GoblinResearcher) != null) {
            ShowMessage("检测到哥布林研究人员，无法进行研究")
            return false
        }

        // Detect research icon and count researchers
        // Fallback to ResearchIcon2 if ResearchIcon is not found
        val research = findMultiColors(schema = MyColors.ResearchIcon)
            ?: findMultiColors(schema = MyColors.ResearchIcon2)
        if (research != null) {
            // Define the crop region for the researcher number text
            val startX = (research.x - 100).coerceAtLeast(0)
            val startY = 0
            val endX = (research.x + 200).coerceAtMost(1280)
            val endY = 70

            val results = TextRecognizer.recognize(startX, startY, endX, endY, useChinese = false, applyPreprocess = true, threshold = 240)
            // Sort by x-axis position to ensure left-to-right reading order
            val combinedText = results.sortedBy { it.position?.left ?: 0 }.joinToString("") { it.text }
            val researcherInfo = parseWorkerInfo(combinedText)
            if (researcherInfo != WorkerInfo(0, 0)) {
                ShowMessage("${baseName}研究数量：${researcherInfo.available}/${researcherInfo.total}")
                return researcherInfo.available > 0
            }

            // Fallback: OCR failed, use color-based pattern matching
            val fallback = detectWorkerByColorMatch(startX, startY, endX, endY)
            if (fallback != WorkerInfo(0, 0)) {
                ShowMessage("${baseName}研究数量：${fallback.available}/${fallback.total}")
                return fallback.available > 0
            }
            ShowMessage("${baseName}研究数量：0/0")
            return false
        }
        ShowMessage("未检测到${baseName}研究，已将错误截图保存到/sdcard/sunFiles/bugReporter\n请反馈给作者")
        BugReporter.takeScreenshot("${bugTag}_Not_Detected")
        return false
    }

    /**
     * Fallback detection: use findMultiColors on a preprocessed (binarized) bitmap
     * to match BinarySlash and BinaryOne patterns when OCR fails.
     */
    private suspend fun detectWorkerByColorMatch(
        startX: Int, startY: Int, endX: Int, endY: Int, useGlobalDigit: Boolean = false
    ): WorkerInfo {
        val screenBuffer = ScreenCaptureManager.capture(asBitmap = true) as? Bitmap
            ?: return WorkerInfo(0, 0)

        try {
            if (startX < 0 || startY < 0 || endX > screenBuffer.width || endY > screenBuffer.height) {
                return WorkerInfo(0, 0)
            }
            val crop = Bitmap.createBitmap(screenBuffer, startX, startY, endX - startX, endY - startY)
            val preprocessed = TextRecognizer.preprocess(crop, if (useGlobalDigit) 235 else 240, true)
            try {
                if (useGlobalDigit) {
                    val one = ColorSchema.rescope(MyColors.BinaryOne3, 0, 0, crop.width, crop.height)
                    return if (findMultiColors(bitmap = preprocessed, schema = one, increment = 1) != null) WorkerInfo(1, 2) else WorkerInfo(0, 0)
                }
                return matchWorkerFraction(preprocessed)
            } finally {
                preprocessed.recycle()
                if (crop !== screenBuffer) crop.recycle()
            }
        } finally {
            screenBuffer.recycle()
        }
    }

    private suspend fun matchWorkerFraction(preprocessed: Bitmap): WorkerInfo {
        val cropWidth = preprocessed.width
        val cropHeight = preprocessed.height
        // Step 1: find the slash character "/" in the preprocessed bitmap
        val slashSchema = ColorSchema.rescope(MyColors.BinarySlash, 0, 0, cropWidth, cropHeight)
        val slashPoint = findMultiColors(bitmap = preprocessed, schema = slashSchema)
            ?: return WorkerInfo(0, 0)
        val zeroSchema = ColorSchema.rescope(MyColors.BinaryZero, 0, 0, slashPoint.x, cropHeight)
        val zeroPoint = findMultiColors(bitmap = preprocessed, schema = zeroSchema)
        if (zeroPoint != null) return WorkerInfo(0, 0)
        // Step 2: find the digit "1" to the left of the slash
        val oneSchema = ColorSchema.rescope(MyColors.BinaryOne, 0, 0, slashPoint.x, cropHeight)
        val onePoint = findMultiColors(bitmap = preprocessed, schema = oneSchema)
        if (onePoint != null) {
            return WorkerInfo(1, 1)
        }

        return WorkerInfo(0, 0)
    }

    /**
     * Parses the recognized text into WorkerInfo.
     */
    internal fun parseWorkerInfo(text: String): WorkerInfo {
        // Clean text and handle common OCR misrecognitions
        val cleaned = text.replace(" ", "").replace("o", "0").replace("O", "0").replace("I", "1").replace("l", "1")
            .replace("Z", "2").replace("z", "2").replace("S", "5").replace("s", "5").replace("G", "6")

        // Refuse reversed fractions, large numbers and stray text instead of fabricating a free worker.
        val match = Regex("""([0-9])/([1-9])""").matchEntire(cleaned.replace('／', '/').trim())
            ?: return WorkerInfo(0, 0)
        val available = match.groupValues[1].toInt()
        val total = match.groupValues[2].toInt()
        return if (available <= total) WorkerInfo(available, total) else WorkerInfo(0, 0)
    }
}
