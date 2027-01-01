package com.coc.suncode.jar.code.universal.recognizer

import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.jar.code.universal.near
import com.coc.suncode.jar.code.universal.validVillageFrame

// The CN battle UI has a separate left-aligned counter for each resource. A
// general text detector can split a thousands separator into two boxes, or
// return the next row as part of the first one. Require the currency icons.
internal fun hasLootCounters(f: CaptureResult): Boolean = validVillageFrame(f) && with(f) {
    near(40, 101, 0xffe54a) && near(48, 110, 0xf5bb03) &&
        near(41, 145, 0xc61fff) && near(43, 153, 0x7d1595)
}

internal fun opponentCounters(f: CaptureResult, requireDark: Boolean = true): Resources? {
    if (!hasLootCounters(f)) return null
    val dark = f.near(40, 183, 0x332438, 10) && f.near(50, 191, 0x30232c, 10)
    if (requireDark && !dark) return null
    return Resources(
        readAmount(f, 93) ?: return null,
        readAmount(f, 133) ?: return null,
        if (dark) readAmount(f, 176) ?: return null else 0
    )
}

// Width (doubled), then foreground density per cell of a 4 by 5 grid in
// tenths. These are digit statistics for the fixed 720p HUD, independent of
// player names, the number of troops and any particular resource amount.
private val densities = arrayOf(
    intArrayOf(26, 2, 6, 6, 3, 8, 6, 4, 10, 10, 5, 2, 10, 10, 5, 2, 10, 5, 7, 7, 7),
    intArrayOf(8, 6, 6, 6, 6, 10, 10, 10, 10, 10, 10, 10, 10, 5, 10, 10, 10, 0, 9, 7, 6),
    intArrayOf(20, 5, 8, 10, 7, 0, 0, 6, 10, 2, 7, 9, 4, 10, 7, 1, 0, 9, 9, 9, 8),
    intArrayOf(18, 9, 9, 8, 5, 0, 0, 8, 7, 0, 6, 10, 4, 0, 0, 7, 10, 6, 9, 9, 6),
    intArrayOf(22, 0, 4, 6, 6, 1, 9, 6, 9, 7, 5, 4, 9, 8, 9, 9, 10, 0, 0, 4, 7),
    intArrayOf(20, 5, 6, 6, 6, 10, 7, 0, 0, 8, 9, 6, 6, 0, 0, 6, 10, 4, 8, 8, 4),
    intArrayOf(24, 4, 7, 10, 3, 7, 4, 0, 0, 10, 10, 8, 6, 10, 3, 3, 10, 5, 10, 10, 4),
    intArrayOf(18, 6, 8, 8, 7, 0, 2, 10, 7, 0, 7, 8, 0, 4, 10, 3, 0, 9, 6, 0, 0),
    intArrayOf(24, 4, 7, 8, 5, 7, 3, 4, 6, 3, 10, 10, 5, 9, 3, 3, 10, 6, 7, 7, 6),
    intArrayOf(22, 4, 6, 6, 5, 8, 5, 2, 10, 9, 8, 8, 10, 0, 0, 4, 10, 1, 8, 7, 4)
)

private fun digit(columns: IntArray, start: Int, width: Int): Int? {
    if (width !in 4..15) return null
    val features = IntArray(21)
    features[0] = width * 2
    for (row in 0..4) for (col in 0..3) {
        // Integrate partial pixel widths instead of always rounding the
        // narrow stroke at the right edge into the same cell.
        var count = 0
        for (x in 0 until width) {
            val weight = minOf((x + 1) * 4, (col + 1) * width) - maxOf(x * 4, col * width)
            if (weight > 0) count += weight * Integer.bitCount((columns[start + x] shr (row * 3)) and 7)
        }
        features[1 + row * 4 + col] = 10 * count / (width * 3)
    }
    var best = Int.MAX_VALUE
    var second = Int.MAX_VALUE
    var result = -1
    for ((value, pattern) in densities.withIndex()) {
        var error = 0
        for (i in features.indices) {
            val delta = features[i] - pattern[i]
            error += delta * delta
        }
        if (error < best) {
            second = best
            best = error
            result = value
        } else if (error < second) second = error
    }
    return result.takeIf { best <= 135 && second - best >= 35 }
}

private fun readAmount(f: CaptureResult, top: Int): Int? {
    // Restrict each baseline to the currency tint. White scenery and the
    // bright outline of a building must not widen an adjacent digit.
    val tint = when (top) {
        93 -> 0xfffbcc
        133 -> 0xffe8fd
        176 -> 0xf3f3f3
        else -> return null
    }
    val core = IntArray(141)
    val edge = IntArray(141)
    for (x in core.indices) for (dy in 0..14) {
        if (f.near(63 + x, top + dy, tint, 15)) core[x] = core[x] or (1 shl dy)
        if (f.near(63 + x, top + dy, tint, 21)) edge[x] = edge[x] or (1 shl dy)
    }
    val a = groupedAmount(core)
    val b = groupedAmount(edge)
    if (a != null && b != null && a != b) return null
    return a ?: b
}

// Two glyphs can occupy adjacent columns without touching (e.g. the 7 and
// 4 in 503 474). Only split a wide run at a unique disconnected seam. Both
// pieces must pass the normal digit classifier with its original margins.
private fun splitPair(columns: IntArray, start: Int, end: Int): Int? {
    if (end - start !in 16..30) return null
    val seam = (start + 4..end - 4).singleOrNull { x ->
        val prev = columns[x - 1]
        (prev or (prev shl 1) or (prev ushr 1)) and columns[x] == 0
    } ?: return null
    val a = digit(columns, start, seam - start) ?: return null
    val b = digit(columns, seam, end - seam) ?: return null
    return a * 10 + b
}

// Reject truncated, connected or ambiguous digits and malformed groups. Never
// shift values between currencies or replace a failed read with zero.
internal fun groupedAmount(columns: IntArray): Int? {
    if (columns.size != 141) return null
    fun ink(x: Int) = x < columns.size && Integer.bitCount(columns[x]) >= 3
    var x = 0
    var count = 0
    var group = 0
    var value = 0
    while (x < columns.size) {
        val end = x
        while (x < columns.size && !ink(x)) x++
        val gap = x - end
        if (x == columns.size || gap > 13) break
        if (count == 0 && gap > 9) return null
        if (count > 0 && gap >= 6) {
            if (group !in 1..3 || (count > group && group != 3)) return null
            group = 0
        }
        val left = x
        while (ink(x)) x++
        val pair = x - left > 15
        val size = if (pair) 2 else 1
        if (x == columns.size || group + size > 3 || count + size > 7 || (count > 0 && value == 0)) return null
        if (pair) {
            val digits = splitPair(columns, left, x) ?: return null
            if (count == 0 && digits < 10) return null
            value = value * 100 + digits
        } else value = value * 10 + (digit(columns, left, x - left) ?: return null)
        count += size
        group += size
    }
    return value.takeIf { count > 0 && (group == count || group == 3) }
}
