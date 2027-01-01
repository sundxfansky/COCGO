package com.coc.suncode.jar.code.mainbase.attack

import com.coc.suncode.jar.code.universal.troopDrawer
import com.coc.suncode.jar.code.universal.hasArmyHeader
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.jar.code.universal.near
import com.coc.suncode.jar.code.universal.recognizer.TextRecognizer
import com.coc.suncode.jar.code.universal.validVillageFrame

internal data class Capacity(val used: Int, val total: Int) {
    val full get() = used == total
    override fun toString() = "$used/$total"
}

internal fun parseCapacity(line: String, maximum: Int): Capacity? {
    val parts = Regex("""\s*(0|[1-9]\d{0,2})\s*/\s*([1-9]\d{0,2})\s*""").matchEntire(line) ?: return null
    val (used, total) = parts.destructured
    return Capacity(used.toInt(), total.toInt()).takeIf { it.used <= it.total && it.total <= maximum }
}

internal data class ArmyLoad(val troops: Capacity, val spells: Capacity, val siege: Capacity) {
    val full get() = troops.full && spells.full && siege.full
    override fun toString() = "troops=$troops spells=$spells siege=$siege"
}

internal suspend fun armyLoad(frame: CaptureResult): ArmyLoad? {
    if (!hasArmyHeader(frame)) return null
    return ArmyLoad(
        parseCapacity(TextRecognizer.readLine(frame, 573, 151, 674, 185), 600) ?: return null,
        parseCapacity(TextRecognizer.readLine(frame, 587, 332, 654, 363), 30) ?: return null,
        parseCapacity(TextRecognizer.readLine(frame, 1036, 331, 1088, 363), 9) ?: return null
    )
}

// Grey disabled cards still have textured portraits. Uniform placeholder tiles do not.
internal fun portraitTexture(f: CaptureResult, x: Int, y: Int, minimumDeviation: Int): Boolean {
    if (!validVillageFrame(f) || x !in 0..f.width - 64 || y !in 0..f.height - 46 || minimumDeviation !in 1..255) return false
    var sum = 0L
    var squared = 0L
    var count = 0
    for (j in y until y + 46 step 2) for (i in x until x + 64 step 2) {
        val offset = j * f.rowStride + i * 4
        val value = ((f.buffer.get(offset).toInt() and 255) * 3 +
            (f.buffer.get(offset + 1).toInt() and 255) * 6 +
            (f.buffer.get(offset + 2).toInt() and 255)) / 10
        sum += value
        squared += value * value
        count++
    }
    return squared * count - sum * sum > minimumDeviation.toLong() * minimumDeviation * count * count
}

private fun cardHasQuantity(f: CaptureResult, left: Int, top: Int): Boolean {
    var white = 0
    for (y in top + 2..top + 26 step 2) for (x in left + 3..left + 39 step 2) {
        if (f.near(x, y, 0xffffff, 18)) white++
    }
    return white >= 8
}

private fun cardRowVisible(
    f: CaptureResult,
    columns: List<Int>,
    top: Int,
    required: Boolean,
    minimumDeviation: Int = 20
): Boolean {
    val cards = columns.filter { cardHasQuantity(f, it, top) }
    return (!required || cards.isNotEmpty()) &&
        cards.all { portraitTexture(f, it + 11, top + 24, minimumDeviation) }
}

internal fun visibleArmyIcons(f: CaptureResult, expected: ArmyLoad? = null): Boolean {
    if (!hasArmyHeader(f)) return false
    return cardRowVisible(f, (0..5).map { 561 + it * 103 }, 194, expected?.troops?.used != 0) &&
        cardRowVisible(f, listOf(561, 664, 767, 870), 372, (expected?.spells?.used ?: 0) > 0) &&
        cardRowVisible(f, listOf(1017, 1120), 372, (expected?.siege?.used ?: 0) > 0)
}

// The first twelve tiles are squads. Inspect the six fully visible elixir
// units independently. Missing textures can affect only the latter section.
internal const val DRAWER_SAMPLE_SIZE = 18

internal fun visibleDrawerIcons(f: CaptureResult): Int {
    if (!troopDrawer(f)) return 0
    val squads = listOf(440, 570).sumOf { top ->
        listOf(45, 168, 292, 416, 540, 664).count { left ->
            portraitTexture(f, left + 15, top + 18, 10)
        }
    }
    val units = listOf(467, 596).sumOf { y ->
        listOf(839, 964, 1089).count { x -> portraitTexture(f, x, y, 20) }
    }
    return squads + units
}
