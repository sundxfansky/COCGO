package com.coc.suncode.core.system.daemon

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.util.Base64
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.data.websocket.ServerActions
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.core.ui.floatingwindows.ControlWindowService
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.interfaces.MainCode
import com.coc.suncode.statehelper.AppMode
import com.coc.suncode.statehelper.AppStateManager
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DebugMcpReceiverTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun request(op: String): JsonObject {
        // Exercise the actual shell permission, manifest, receiver and am response format.
        val command = "am broadcast --user current -a com.coc.suncode.DEBUG_MCP " +
            "-n com.coc.suncode/.core.system.daemon.DebugMcpReceiver --es op $op"
        val descriptor = instrumentation.uiAutomation.executeShellCommand(command)
        val output = ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        val data = output.substringAfter("result=1, data=\"").substringBefore('"')
        return JsonParser.parseString(String(Base64.decode(data, Base64.DEFAULT))).asJsonObject
    }

    @Test
    fun diagnosticsAreBoundedAndDoNotExposeCredentials() {
        ShowMessage.record("MCP 测试\n第二行")
        assertTrue(request("logs").get("logs").asString.contains("MCP 测试\n第二行"))
        val state = request("status")
        assertTrue(state.has("jobActive"))
        assertFalse(state.has("token"))
        assertFalse(state.has("config"))
        assertTrue(request("unknown").has("error"))
    }

    @Test
    fun playbackUsesHostControlsWithAnInertPlugin() {
        val context = instrumentation.targetContext
        assumeTrue(Settings.canDrawOverlays(context) && GlobalVars.pluginUI == null && BotRuntime.job == null)
        val loaded = GlobalVars.isConfigLoaded
        val playing = GlobalVars.isPlaying.value
        val auto = GlobalVars.isAutoRunEnabled
        val mode = AppStateManager.currentMode
        val ime = GlobalVars.defaultInputMethod
        try {
            assertTrue(request("start").has("error"))
            GlobalVars.defaultInputMethod = null
            GlobalVars.isConfigLoaded = true
            GlobalVars.pluginUI = object : MainCode {
                @Composable override fun ShowMainUI(context: Context, onClose: () -> Unit) = Unit
                override fun refreshConfigs(actions: ServerActions) = Unit
                override suspend fun runBot() = awaitCancellation()
            }
            val started = request("start")
            assertEquals("Run", started.get("mode").asString)
            assertTrue(started.get("playing").asBoolean)
            compose.waitUntil(5000) { BotRuntime.job?.isActive == true }
            assertFalse(request("pause").get("playing").asBoolean)
            assertFalse(GlobalVars.isAutoRunEnabled)
        } finally {
            AppStateManager.setMode(mode)
            context.stopService(Intent(context, ControlWindowService::class.java))
            runBlocking { BotRuntime.stop() }
            GlobalVars.pluginUI = null
            GlobalVars.isConfigLoaded = loaded
            GlobalVars.isPlaying.value = playing
            GlobalVars.isAutoRunEnabled = auto
            GlobalVars.defaultInputMethod = ime
        }
    }
}
