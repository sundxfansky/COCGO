package com.coc.suncode.jar.code.universal

import com.coc.suncode.jar.code.universal.buildings.WorkerAndResearch
import com.coc.suncode.jar.code.universal.buildings.WorkerInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LabCounterTest {
    @Test fun acceptsOnlyOneSeatFractions() {
        listOf("1/1", "I / l", " 1／1 ").forEach {
            assertEquals(WorkerInfo(1, 1), WorkerAndResearch.parseLabCounter(it))
        }
        listOf("0/1", "O / 1", "o／1").forEach {
            assertEquals(WorkerInfo(0, 1), WorkerAndResearch.parseLabCounter(it))
        }
        listOf("", "171", "071", "1", "1/0", "3/1", "0/0", "11/1", "1/3", "1/1 ?").forEach {
            assertNull(WorkerAndResearch.parseLabCounter(it))
        }
    }
    @Test fun retriesUnknownAndKeepsBusyResult() = runBlocking {
        val calls = mutableListOf<Int>()
        suspend fun read(first: String) = WorkerAndResearch.readLabCounter { left, _, _, _ ->
            calls.add(left)
            if (left == 1204) first else "1/1"
        }
        assertEquals(WorkerInfo(0, 1), read("0/1"))
        assertEquals(listOf(1204), calls)
        calls.clear()
        assertEquals(WorkerInfo(1, 1), read("171"))
        assertEquals(listOf(1204, 1199), calls)
        assertNull(WorkerAndResearch.readLabCounter { _, _, _, _ -> "17I" })
    }
}
