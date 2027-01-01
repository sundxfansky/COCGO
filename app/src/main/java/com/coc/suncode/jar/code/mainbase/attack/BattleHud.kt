package com.coc.suncode.jar.code.mainbase.attack

import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.jar.code.universal.near
import com.coc.suncode.jar.code.universal.validVillageFrame
import kotlin.math.abs

internal enum class CardType(val edge: Int) {
    TROOP(0x4b668f), MIXED(0x4e6937), MACHINE(0x3c798f), HERO(0x403e8b), SPELL(0x5d58ab)
}

internal data class ArmyCard(val x: Int, val type: CardType) {
    val unit get() = type == CardType.TROOP || type == CardType.MIXED
}

// Discover ordinary cards by their lower bevels and quantity markers instead of
// assuming the account has a particular army. Ignore clipped cards, donated
// units, machine selectors and unrelated controls above the bar.
internal fun battleCards(f: CaptureResult): List<ArmyCard> {
    if (!validVillageFrame(f)) return emptyList()
    val result = mutableListOf<ArmyCard>()
    for (type in CardType.entries) {
        var x = 0
        while (x < f.width) {
            if (!f.near(x, 708, type.edge, 9)) { x++; continue }
            val first = x
            while (x < f.width && f.near(x, 708, type.edge, 9)) x++
            val center = (first + x - 1) / 2
            if (x - first !in 43..84 || center !in 46..1233) continue
            val card = ArmyCard(center, type)
            if (card.unit || type == CardType.SPELL) {
                val marker = (center + 5..center + 39 step 2).sumOf { u ->
                    (598..616 step 2).count { v -> f.near(u, v, 0xffffff, 23) }
                }
                if (marker < 20) continue
            }
            result += card
        }
    }
    val sorted = result.sortedBy { it.x }
    return if (sorted.zipWithNext().any { (a, b) -> abs(a.x - b.x) < 90 }) emptyList() else sorted
}

internal fun selectedCard(f: CaptureResult, x: Int): Boolean {
    if (!validVillageFrame(f) || x !in 46..1233) return false
    // The selected card grows and has a solid white lower border.
    fun whiteEdge(y: Int) = (-32..32 step 4).count { f.near(x + it, y, 0xffffff, 12) } >= 14
    return (706..710).any(::whiteEdge) && (587..592).any { y ->
        (-30..12 step 3).count { f.near(x + it, y, 0xffffff, 12) } >= 12
    }
}

internal fun spentCard(f: CaptureResult, x: Int): Boolean {
    if (!validVillageFrame(f) || x !in 46..1233 || selectedCard(f, x)) return false
    var grey = 0
    var dark = 0
    for (px in x - 30..x + 30 step 3) for (y in 625..679 step 3) {
        val i = y * f.rowStride + 4 * px
        val r = f.buffer.get(i).toInt() and 255
        val g = f.buffer.get(i + 1).toInt() and 255
        val b = f.buffer.get(i + 2).toInt() and 255
        if (maxOf(r, g, b) - minOf(r, g, b) <= 12) grey++
        if (r in 21..132) dark++
    }
    return grey >= 350 && dark >= 255
}
