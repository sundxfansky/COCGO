package com.coc.suncode.core.ui.web

import android.os.Environment
import android.os.Process
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.data.websocket.ServerActions
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.jar.ui.EnterMainCode
import com.coc.suncode.statehelper.AppMode
import com.coc.suncode.statehelper.AppStateManager
import com.google.gson.JsonObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Real editor, config adapter and file transport. No launcher, game service or runtime actions. */
@RunWith(AndroidJUnit4::class)
class IsolatedEditorTest {
    @Test fun editorRoundTrip() {
        val args = InstrumentationRegistry.getArguments()
        val id = args.getString("editorRun")
        assumeTrue("Requires an explicit per-run ID and a UI driver", id != null)
        require(id == UUID.fromString(id).toString())
        val phase = args.getString("editorPhase")
        require(phase in setOf("write", "reload", "check", "matrix"))
        val dir = "${Environment.getExternalStorageDirectory().path}/sunFiles/.settings-qa-$id/"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val done = File(context.cacheDir, "done-$id-$phase")
        val blocked = AtomicInteger()
        val saves = AtomicInteger()
        val actions = ServerActions(baseDir = dir)
        val previous = GlobalVars.serverActions
        check(previous == null && GlobalVars.pluginUI == null)
        check(!GlobalVars.isAutoRunEnabled && !GlobalVars.isPlaying.value)
        try {
            runBlocking {
                check(actions.awaitReady()) { "Missing local file backend" }
                if (phase == "write" || phase == "matrix") {
                    check(actions.configJson.size() == 0)
                    val fixture = JsonObject().apply {
                        addProperty("qa_run_id", id)
                        addProperty("qa_extra", "保留这项 · 123")
                        addProperty("account_count", "2")
                        addProperty("account_profiles_version", "1")
                        addProperty("isopen1", "0")
                        addProperty("isopen2", "0")
                        addProperty("batch_create_account", "0")
                        addProperty("auto_start", "1")
                        addProperty("record_progress", "1")
                        addProperty("delay_multiplier", "1")
                        addProperty("enter_game_timer", "80")
                        if (phase == "matrix") addProperty("after_kick_option", "0")
                    }
                    check(actions.persistConfig(fixture))
                }
                check(actions.getValue("qa_run_id") == id)
                assertEquals("保留这项 · 123", actions.getValue("qa_extra"))
            }
            GlobalVars.serverActions = actions
            val controller = EnterMainCode().createWebSettingsController(context)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val session = WebSettingsSession(activity, controller) { error("Unexpected close") }
                    activity.setContent {
                        SettingsWebPanel(
                            modifier = Modifier.fillMaxSize().systemBarsPadding(),
                            surface = "activity"
                        ) { method, params ->
                            when (method) {
                                "getStartupState" -> JsonObject().apply { addProperty("ready", true) }
                                "getSettingsControls", "getState", "getVersion" -> session.request(method, params)
                                "saveConfig" -> {
                                    val config = params.getAsJsonObject("config")
                                    require(config.get("qa_run_id").asString == id)
                                    require(config.get("isopen1").asString == "0" && config.get("isopen2").asString == "0")
                                    require(config.get("account_count").asString == "2")
                                    session.request(method, params).also { saves.incrementAndGet() }
                                }
                                else -> {
                                    blocked.incrementAndGet()
                                    throw SettingsRequestException(403, "此操作未在隔离设置测试中启用")
                                }
                            }
                        }
                    }
                }
                Log.i("EditorCheck", "ready phase=$phase pid=${Process.myPid()}")
                // The driver marks completion after physical taps, screen captures and disk checks.
                runBlocking {
                    withTimeout(if (phase == "matrix") 7_200_000L else 2_700_000L) {
                        while (!done.isFile) {
                            assertFalse(GlobalVars.isAutoRunEnabled || GlobalVars.isPlaying.value)
                            check(AppStateManager.currentMode == AppMode.Main && BotRuntime.job == null)
                            delay(250)
                        }
                    }
                }
                assertEquals(0, blocked.get())
                if (phase != "check") assertTrue(saves.get() > 0)
                assertEquals("保留这项 · 123", actions.getValue("qa_extra"))
                assertEquals(if (phase == "write") "93" else "80", actions.getValue("enter_game_timer"))
                assertEquals(if (phase == "write") "1.5" else "1", actions.getValue("delay_multiplier"))
                assertEquals(if (phase == "write") "0" else "1", actions.getValue("record_progress"))
                assertEquals("0", actions.getValue("isopen1"))
                assertEquals("0", actions.getValue("isopen2"))
                println("phase=$phase pid=${Process.myPid()} saves=${saves.get()} blocked=${blocked.get()} botStarted=false")
            }
            // Delete only the two exact paths created by this UUID-bound check after cold verification.
            if (phase == "check" || phase == "matrix") runBlocking {
                for (file in listOf(dir + "sun_config.json", dir)) {
                    check(actions.sendActionSync(mapOf("actionType" to "file_action",
                        "subAction" to "delete", "path" to file))?.get("status")?.asString == "success")
                }
            }
        } finally {
            done.delete()
            actions.close()
            GlobalVars.serverActions = previous
        }
    }
}
