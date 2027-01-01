package com.coc.suncode.jar.code.universal.buildings

import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.panelBase
import com.coc.suncode.jar.code.universal.recognizer.TextRecognizer
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.ui.schema.details.BuilderBaseTroops
import com.coc.suncode.jar.ui.schema.details.MainBaseTroopsAndSpells
import kotlinx.coroutines.delay
import kotlin.math.abs

internal data class ResearchRow(
    val name: String, val top: Int, val price: RowPrice, val level: Int?
)

internal fun researchCandidate(
    rows: List<ResearchRow>, ordered: List<String>, levelAllowed: (ResearchRow) -> Boolean
): ResearchRow? = ordered.firstNotNullOfOrNull { name ->
    rows.singleOrNull { it.name == name }?.takeIf {
        it.top in 52..600 && it.price == RowPrice.AVAILABLE && levelAllowed(it)
    }
}

internal fun researchName(base: BaseType, raw: String): String? {
    val clean = raw.filterNot { it.isWhitespace() }
    val defs = if (base == BaseType.Builder) BuilderBaseTroops.all else MainBaseTroopsAndSpells.all
    val title = if (base == BaseType.Builder) when (clean) {
        "炸弹兵" -> "夜世界炸弹兵"
        "龙宝" -> "夜世界龙宝"
        "骷體气球" -> "骷髅气球"
        else -> clean
    } else clean
    // Never try a nearest match across worlds or interpret a timer as a troop.
    return defs.singleOrNull { it.displayName == title }?.displayName
}

// A thin leading '1' can disappear during OCR. Accept a two-digit reading only when
// the left stem is visible, and never guess the missing digit from the item name.
internal fun validatedBadge(votes: List<Int>, leadingOne: Boolean): Int? {
    val counts = votes.groupingBy { it }.eachCount()
    if (leadingOne) {
        val double = counts.keys.singleOrNull { it in 10..19 } ?: return null
        if (counts.keys.any { it != double && it != double % 10 }) return null
        return double.takeIf { votes.size >= 2 }
    }
    return counts.filterValues { it >= 2 }.keys.singleOrNull()
}

private suspend fun readBadge(frame: CaptureResult, top: Int): Int? {
    fun white(x: Int, y: Int): Boolean {
        val pos = y * frame.rowStride + 4 * x
        return (0..2).all { (frame.buffer.get(pos + it).toInt() and 255) >= 173 }
    }
    val ys = (top + 24..top + 33).filter { y -> (951..959).any { x -> white(x, y) } }
    if (ys.size !in 4..9) return null
    val mid = (ys.first() + ys.last() + 1) / 2
    val stem = ys.count { white(952, it) } >= 5 && ys.count { white(953, it) } <= 1
    val votes = listOf(948 to 6, 946 to 6, 948 to 8, 944 to 8, 948 to 5).mapNotNull { (l, dy) ->
        val label = TextRecognizer.readLine(frame, l, mid - dy, 1910 - l, mid + dy - 1).trim()
        label.toIntOrNull()?.takeIf { it in 1..30 }
    }
    return validatedBadge(votes, stem)
}

internal suspend fun readResearchRows(frame: CaptureResult, base: BaseType): List<ResearchRow> {
    if (villageScreen(frame) != VillageScreen.RESEARCH || panelBase(frame) != base) return emptyList()
    return TextRecognizer.readLines(frame, 991, 46, 1135, 640).mapNotNull { line ->
        val top = line.position?.top?.plus(46) ?: return@mapNotNull null
        val name = researchName(base, line.text) ?: return@mapNotNull null
        val price = sideRowPrice(frame, top)
        // Read only the black badge. A larger crop includes the unit's artwork and can turn 3 into 6.
        val level = if (price == RowPrice.AVAILABLE && top in 52..605) {
            readBadge(frame, top)
        } else null
        ResearchRow(name, top, price, level)
    }
}

// The sidebar and legacy research grid have different actions. The legacy confirm coordinates
// must never be replayed on the sidebar. Hold an unknown confirmation for manual review.
internal suspend fun inspectSideResearch(
    base: BaseType, ordered: List<String>, levelAllowed: (ResearchRow) -> Boolean
): ResearchRow? {
    suspend fun read(): List<ResearchRow> {
        if (!isGameAtFront()) return emptyList()
        val frame = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult ?: return emptyList()
        return readResearchRows(frame, base)
    }
    val rows = read()
    val first = researchCandidate(rows, ordered, levelAllowed)
    if (first == null) {
        ShowMessage.record("VillageCheck stage=research_list base=$base rows=${rows.size} enabled=${ordered.size} action=skip")
        return null
    }
    delay(180)
    val second = researchCandidate(read(), ordered, levelAllowed)
    if (second == null || first.name != second.name || abs(first.top - second.top) > 3 ||
        first.level != second.level || !isGameAtFront()) return null
    ShowMessage.record("VillageCheck stage=research_list base=$base rows=${rows.size} target=${second.name} y=${second.top} action=manual")
    return second
}
