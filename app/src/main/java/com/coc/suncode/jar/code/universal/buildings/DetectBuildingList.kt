package com.coc.suncode.jar.code.universal.buildings

import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.validVillageFrame
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.delayWithMultiplier
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.universal.recognizer.TextRecognizer

private typealias Frame = ScreenCaptureManager.CaptureResult

// An X or an unknown screen alone is never enough to start reading or scrolling a list.
internal fun buildingListLayout(screen: VillageScreen, classicConfirmed: Boolean = false): Boolean? = when {
    screen == VillageScreen.BUILDINGS -> true
    screen == VillageScreen.UNKNOWN && classicConfirmed -> false
    else -> null
}

private suspend fun layout(frame: Frame): Boolean? {
    val scene = villageScreen(frame)
    if (scene != VillageScreen.UNKNOWN) return buildingListLayout(scene)
    val lines = TextRecognizer.readLines(frame, 400, 100, 900, 560).map { cleanBuildingName(it.text) }
    return buildingListLayout(scene, "建议升级" in lines ||
        lines.count { it.removePrefix("新") in ALL_BUILDINGS } >= 2)
}

internal enum class RowPrice { AVAILABLE, INSUFFICIENT, UNCONFIRMED }

// On the side list, the price is BELOW the name and the white time is on the upper line.
// Require a brown upgrade row and white price digits. Progress bars have no price.
internal fun sideRowPrice(frame: Frame, nameTop: Int): RowPrice {
    if (!validVillageFrame(frame) ||
        nameTop !in 47..610) return RowPrice.UNCONFIRMED
    val pixels = frame.buffer
    var red = 0
    var white = 0
    var brown = 0
    for (y in nameTop + 11..nameTop + 33) {
        var offset = frame.rowStride * y + 1115 * 4
        for (x in 1115..1249) {
            val r = pixels.get(offset).toInt() and 255
            val g = pixels.get(offset + 1).toInt() and 255
            val b = pixels.get(offset + 2).toInt() and 255
            if (x <= 1140) {
                if (r in 134..192 && g in 95..151 && b in 71..120 && r - g in 27..57 && g - b in 17..46) brown++
            } else if (r >= 225 && g in 98..158 && b in 89..149 && r - g > 82) red++
            else if (r >= 236 && g >= 236 && b >= 236) white++
            offset += 4
        }
    }
    return when {
        red >= 12 -> RowPrice.INSUFFICIENT
        brown >= 120 && white >= 20 -> RowPrice.AVAILABLE
        else -> RowPrice.UNCONFIRMED
    }
}

private suspend fun captureList() =
    ScreenCaptureManager.capture(asBitmap = false) as? Frame

suspend fun detectBuildingList(excludeNewBuildings: Boolean = false): BuildingDetectionResult {
    val frame = captureList() ?: return BuildingDetectionResult(emptyList())
    return detectBuildingListOnFrame(frame, excludeNewBuildings)
}

internal suspend fun detectBuildingListOnFrame(
    screenBuffer: Frame,
    excludeNewBuildings: Boolean = false,
    trace: ((Int, RowPrice) -> Unit)? = null
): BuildingDetectionResult {
    val side = layout(screenBuffer) ?: return BuildingDetectionResult(emptyList())
    return readBuildingRows(screenBuffer, side, excludeNewBuildings, trace)
}

private suspend fun readBuildingRows(
    screenBuffer: Frame, hasSidePanel: Boolean, excludeNewBuildings: Boolean,
    trace: ((Int, RowPrice) -> Unit)? = null,
    signature: MutableList<DetectedBuilding>? = null
): BuildingDetectionResult {
    val (startX, startY, endX, endY) = if (hasSidePanel) listOf(992, 46, 1140, 640) else listOf(400, 100, 900, 560)
    val results = TextRecognizer.readLines(screenBuffer, startX, startY, endX, endY)
    if (results.isEmpty()) return BuildingDetectionResult(emptyList())

    // Post-process: Check for green indicator (new building marker)
    val processedResults = results.map { item ->
        val pos = item.position ?: return@map item
        val x = pos.left + startX
        val y = pos.top + startY

        val greenCount = countGreenPixelsInArea(screenBuffer, x - 15, y - 3, x, y + 20)
        if (greenCount >20 && !item.text.startsWith("新")) {
            item.copy(text = "新${item.text}")
        } else {
            item
        }
    }

    // If "建议升级" is detected, only keep results below it (greater y)
    val upgradeY = processedResults.mapNotNull { item ->
        val pos = item.position ?: return@mapNotNull null
        val cleaned = if (hasSidePanel) item.text.trim(' ', ':', '：') else cleanBuildingName(item.text)
        if (cleaned == "建议升级") {
            pos.top + startY
        } else null
    }.minOrNull()

    // Filter, clean, and return building names with positions
    // Map results to DetectedBuilding and a flag indicating if it was marked as "New"
    val allBuildings = processedResults.mapNotNull { item ->
        val pos = item.position ?: return@mapNotNull null
        if (!chineseRegex.containsMatchIn(item.text)) return@mapNotNull null

        // Absolute position to the screen
        val x = pos.left + startX
        val y = pos.top + startY
        if (upgradeY != null && y <= upgradeY) return@mapNotNull null

        val cleanedName = if (hasSidePanel) sideBuildingName(item.text) else cleanBuildingName(item.text)
        signature?.add(DetectedBuilding(cleanedName ?: item.text, x, y))
        if (hasSidePanel) {
            val price = sideRowPrice(screenBuffer, y)
            trace?.invoke(y, price)
            if (price != RowPrice.AVAILABLE) return@mapNotNull null
        } else if (countPixelsInArea(screenBuffer, x + 200, y - 20, x + 430, y + 10, 0xFF887F) > 10) {
            return@mapNotNull null
        }

        if (cleanedName == null) return@mapNotNull null
        val isNew = cleanedName.startsWith("新")

        if (isNew || cleanedName in ALL_BUILDINGS) {
            DetectedBuilding(name = cleanedName, x = x, y = y) to isNew
        } else {
            null
        }
    }

    // When excludeNewBuildings is true, filter out new buildings and return only existing ones
    if (excludeNewBuildings) {
        val existingBuildings = allBuildings.filter { !it.second }.map { it.first }
        return BuildingDetectionResult(existingBuildings)
    }

    // Filter to get only the buildings marked as "New"
    val newBuildings = allBuildings.filter { it.second }.map { it.first }

    // If any "New" building is detected, return only those
    if (newBuildings.isNotEmpty()) {
        return BuildingDetectionResult(newBuildings)
    }

    return BuildingDetectionResult(allBuildings.map { it.first })
}

// The list bounces by a pixel after the last swipe. Compare recognized rows before affordability
// filtering, allowing a small position difference without merging two empty result pages.
internal fun sameBuildingPage(previous: List<DetectedBuilding>, current: List<DetectedBuilding>): Boolean =
    previous.isNotEmpty() && previous.size == current.size && previous.indices.all {
        previous[it].name == current[it].name && kotlin.math.abs(previous[it].y - current[it].y) <= 4
    }

/**
 * Iterates through the building upgrade list in either village.
 * Performs swipes and calls [onDetect] for each detection result.
 * If [onDetect] returns true, the iteration stops immediately.
 */
suspend fun iterateBuilderBaseBuildingUpgradeList(
    excludeNewBuildings: Boolean = false,
    onDetect: suspend (BuildingDetectionResult) -> Boolean
) {
    var screen = captureList() ?: return
    val side = layout(screen) ?: return
    val swipeX = if (side) 1070 else 666
    var previous = emptyList<DetectedBuilding>()
    suspend fun samePanel(): Frame? {
        val current = captureList() ?: return null
        return current.takeIf { layout(it) == side }
    }
    repeat(12) { pass ->
        val signature = mutableListOf<DetectedBuilding>()
        val result = readBuildingRows(screen, side, excludeNewBuildings, signature = signature)
        if (sameBuildingPage(previous, signature)) {
            ShowMessage.record("VillageCheck stage=buildings stop=end pages=$pass")
            return
        }
        if (signature.isEmpty()) {
            ShowMessage.record("VillageCheck stage=buildings stop=no_rows")
            return
        }
        val now = samePanel() ?: return
        if (side && result.buildings.any { sideRowPrice(now, it.y) != RowPrice.AVAILABLE }) return
        if (onDetect(result)) return
        previous = signature
        if (pass == 11 || samePanel() == null) return
        TouchActions.swipe(swipeX, 500, swipeX, 120, delayTime = 600)
        delayWithMultiplier(350)
        screen = samePanel() ?: return
    }
}
