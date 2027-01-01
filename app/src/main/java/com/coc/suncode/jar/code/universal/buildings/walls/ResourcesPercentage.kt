package com.coc.suncode.jar.code.universal.buildings.walls

import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.validVillageFrame
import com.coc.suncode.jar.code.universal.resourceInfo
import kotlin.math.roundToInt

// Shared by attack, donation and upgrade plugins.
data class ResourcesPercentage(
    val gold: Int = 0, val elixir: Int = 0
) {
    // The icon covers the last few pixels. Use a lower bound for threshold arithmetic, and
    // preserve the distinction between "unmeasurably low" and a confirmed empty storage in logs.
    fun displayGold() = if (gold == 0) "below_visible" else gold.toString()
    fun displayElixir() = if (elixir == 0) "below_visible" else elixir.toString()
}

// 100% resource bar position (x coordinate) and 0% position
private const val RESOURCE_FULL_X = 1012
private const val RESOURCE_EMPTY_X = 1261

/**
 * Calculate the resource percentage based on the x coordinate of the resource bar.
 * Linear interpolation: x=1012 -> 100%, x=1268 -> 0%.
 */
private fun calculatePercentage(x: Int): Int {
    return ((RESOURCE_EMPTY_X - x) * 100.0 / (RESOURCE_EMPTY_X - RESOURCE_FULL_X)).roundToInt().coerceIn(0, 100)
}

// Estimate only the visible fill. At very low values the resource icon can cover the whole bar.
// A covered sliver is a lower bound of zero, never evidence that storage is full.
internal fun villageBars(frame: ScreenCaptureManager.CaptureResult, base: BaseType): ResourcesPercentage? {
    if (!validVillageFrame(frame) || resourceInfo(frame) != null) return null
    fun matches(x: Int, y: Int, gold: Boolean): Boolean {
        val offset = y * frame.rowStride + x * 4
        val r = frame.buffer.get(offset).toInt() and 255
        val g = frame.buffer.get(offset + 1).toInt() and 255
        val b = frame.buffer.get(offset + 2).toInt() and 255
        if (gold) return r in 220..255 && g in 175..235 && b <= 55
        return if (base == BaseType.Builder) r in 110..158 && g in 20..74 && b >= 223
            else r in 175..242 && g in 20..84 && b in 175..242
    }
    fun fill(gold: Boolean): Int {
        val y = if (gold) 50 else 100
        var run = 0
        // Require a contiguous band at the bottom of the bar, below the text.
        for (x in 999..1225) {
            run = if (matches(x, y, gold) && matches(x, y + 1, gold)) run + 1 else 0
            if (run >= 6) return ((1246 - (x - run + 1)) * 100.0 / 247).roundToInt().coerceIn(0, 100)
        }
        return 0
    }
    return ResourcesPercentage(fill(true), fill(false))
}

internal suspend fun resourceLevels(frame: ScreenCaptureManager.CaptureResult, currentBase: BaseType): ResourcesPercentage? {
    if (!validVillageFrame(frame)) return null
    val scene = villageScreen(frame)
    if (scene.base != currentBase) return null
    if (findMultiColors(MyColors.MainBaseBuildingUpgradeEntryGlobal, byteBuffer = frame, increment = 1) != null)
        return villageBars(frame, currentBase)
    val goldSchema = if (currentBase == BaseType.Builder) MyColors.BuilderBaseGold else MyColors.GoldColor
    val elixirSchema = if (currentBase == BaseType.Builder) MyColors.BuilderBaseExiler else MyColors.ElixirColor

    // Calculate gold percentage
    val goldPosition = findMultiColors(schema = goldSchema, byteBuffer = frame, increment = 1)
    val goldPercent = if (goldPosition != null) calculatePercentage(goldPosition.x) else 0

    // Calculate elixir percentage
    val elixirPosition = findMultiColors(schema = elixirSchema, byteBuffer = frame, increment = 1)
    val elixirPercent = if (elixirPosition != null) calculatePercentage(elixirPosition.x) else 0

    return ResourcesPercentage(gold = goldPercent, elixir = elixirPercent)
}

suspend fun readResourceLevels(currentBase: BaseType): ResourcesPercentage? {
    val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return null
    val levels = resourceLevels(frame, currentBase)
    ShowMessage.record("VillageCheck stage=bars base=$currentBase gold=${levels?.displayGold()} elixir=${levels?.displayElixir()}")
    return levels
}

suspend fun calculateResourcesPercentage(currentBase: BaseType): ResourcesPercentage =
    readResourceLevels(currentBase) ?: ResourcesPercentage()
