package com.coc.suncode.jar.code.universal

import com.coc.suncode.jar.code.universal.recognizer.groupedAmount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpponentCountersTest {
    @Test fun adjacentGlyphsNeedARealGapInTheirStrokes() {
        // Two independent tint passes from the elixir row in a live CN scout.
        for (pair in listOf(
            intArrayOf(28678,31750,32518,16326,4095,1022,254,62,14,1792,4032,4080,4088,3710,3614,3598,32766,32766,32766,16382),
            intArrayOf(28678,31750,32518,32711,8191,2047,510,126,30,3840,4032,4080,4092,3710,3614,3598,32766,32766,32766,32766,3584)
        )) {
            val columns = pair.copyInto(IntArray(141), 4)
            assertEquals(74, groupedAmount(columns))
            columns[13] = 32767
            assertNull(groupedAmount(columns))
            assertNull(groupedAmount(pair))
        }
    }
}
