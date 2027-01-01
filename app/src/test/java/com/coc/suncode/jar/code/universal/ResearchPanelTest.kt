package com.coc.suncode.jar.code.universal

import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.ResearchRow
import com.coc.suncode.jar.code.universal.buildings.RowPrice
import com.coc.suncode.jar.code.universal.buildings.researchCandidate
import com.coc.suncode.jar.code.universal.buildings.researchName
import com.coc.suncode.jar.code.universal.buildings.validatedBadge
import org.junit.Assert.assertEquals
import org.junit.Test

class ResearchPanelTest {
    @Test fun leadingStemIsNeverSilentlyDropped() {
        assertEquals(null, validatedBadge(listOf(7, 7), true))
        assertEquals(17, validatedBadge(listOf(7, 7, 17), true))
        assertEquals(null, validatedBadge(listOf(7, 18, 17), true))
        assertEquals(3, validatedBadge(listOf(3, 3, 3), false))
        assertEquals(null, validatedBadge(listOf(3, 6, 6, 3), false))
    }

    @Test fun exactNamesAndWorldAreRequired() {
        assertEquals("骷髅气球", researchName(BaseType.Builder, "骷髅 气球"))
        assertEquals("骷髅气球", researchName(BaseType.Builder, "骷體气球"))
        assertEquals(null, researchName(BaseType.Main, "骷髅气球"))
        assertEquals(null, researchName(BaseType.Builder, "骷髅"))
        assertEquals(null, researchName(BaseType.Main, "建议升级"))
        assertEquals("夜世界炸弹兵", researchName(BaseType.Builder, "炸弹兵"))
    }

    @Test fun chooseOnlyOneAffordableEnabledRowWithVerifiedLevel() {
        val a = ResearchRow("野蛮人", 120, RowPrice.AVAILABLE, 5)
        val b = ResearchRow("法师", 180, RowPrice.AVAILABLE, 8)
        val order = listOf(b.name, a.name)
        assertEquals(null, researchCandidate(listOf(a,b), emptyList()) { true })
        assertEquals(b, researchCandidate(listOf(a,b), order) { true })
        assertEquals(a, researchCandidate(listOf(a,b), order) { (it.level ?: 99) < 8 })
        for (invalid in listOf(b.copy(top = 623), b.copy(price = RowPrice.INSUFFICIENT),
            b.copy(price = RowPrice.UNCONFIRMED))) {
            assertEquals(a, researchCandidate(listOf(a,invalid), order) { true })
        }
        assertEquals(a, researchCandidate(listOf(b,a,b), order) { true })
    }
}
