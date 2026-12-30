package com.coc.suncode.core.data.websocket

import android.os.Environment
import androidx.compose.runtime.mutableStateOf
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.display.DisplayState
import com.coc.suncode.core.system.display.GameDisplay
import com.coc.suncode.core.util.basic.ServerShell
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt in on a test emulator only. Exercise the real host Root pipe, never the game. */
class DisplayRecoveryTest {
    @Test fun restoresAfterFailure() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("testDisplay") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previous = GlobalVars.serverActions
        val key = "auto_adjust_display"
        val saved = GlobalVars.configStates.put(key, mutableStateOf("1"))
        val directory = "${Environment.getExternalStorageDirectory().path}/sunFiles/.display-test-${UUID.randomUUID()}/"
        val actions = ServerActions(baseDir = directory)
        suspend fun state() = DisplayState.parse(ServerShell.exec("wm size && wm density").out.joinToString("\n"))
        try {
            assertTrue(actions.awaitReady())
            GlobalVars.serverActions = actions
            val before = state()
            val failure = runCatching {
                GameDisplay.duringGame(context) {
                    assertTrue(state().ready)
                    error("simulated bot failure")
                }
            }.exceptionOrNull()
            assertEquals("simulated bot failure", failure?.message)
            assertEquals(before, state())
            GlobalVars.configStates[key]?.value = "0"
            GameDisplay.duringGame(context) { assertEquals(before, state()) }
        } finally {
            GlobalVars.serverActions = previous
            if (saved == null) GlobalVars.configStates.remove(key) else GlobalVars.configStates[key] = saved
            for (path in listOf(directory + "sun_config.json", directory)) {
                actions.sendActionSync(mapOf("actionType" to "file_action", "subAction" to "delete", "path" to path))
            }
            actions.close()
        }
    }
}
