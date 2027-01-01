package com.coc.suncode.core.ui.web

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.MainActivity
import com.coc.suncode.core.data.cloud.CloudSyncManager
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.data.websocket.ServerActions
import com.coc.suncode.core.system.daemon.BOOT_SETTINGS_ENTRY
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.core.ui.floatingwindows.ControlWindowService
import com.coc.suncode.core.ui.floatingwindows.UIWindowService
import com.coc.suncode.interfaces.MainCode
import com.coc.suncode.jar.ui.EnterMainCode
import com.coc.suncode.statehelper.AppMode
import com.coc.suncode.statehelper.AppStateManager
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ManualEntryTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()

    @Test fun launcherIsPublicButBootEntryIsPrivate() {
        val context = runner.targetContext
        val pm = context.packageManager
        val launch = requireNotNull(pm.getLaunchIntentForPackage(context.packageName))
        assertEquals(MainActivity::class.java.name, launch.component?.className)
        val entry = pm.getActivityInfo(ComponentName(context, BOOT_SETTINGS_ENTRY), 0)
        assertFalse(entry.exported)
        assertEquals(MainActivity::class.java.name, entry.targetActivity)
    }

    // Opt in only on a dedicated emulator: the real entry point requests the usual host permissions.
    @Test fun keepManualLaunchIdlePastDeadline() {
        val id = InstrumentationRegistry.getArguments().getString("manualRun")
        assumeTrue("Needs a screen observer and explicit run id", id != null)
        require(id == UUID.fromString(id).toString())
        val context = runner.targetContext
        val prefs = context.getSharedPreferences("cloud", Context.MODE_PRIVATE)
        check(!prefs.getBoolean("enabled", prefs.contains("token")))
        check(GlobalVars.pluginUI == null && GlobalVars.serverActions == null)
        check(BotRuntime.job == null && !GlobalVars.isPlaying.value)
        val dir = "${Environment.getExternalStorageDirectory().path}/sunFiles/.settings-qa-$id/"
        val actions = ServerActions(baseDir = dir)
        val done = File(context.cacheDir, "done-$id-manual")
        val runs = AtomicInteger()
        val editor = EnterMainCode()
        // Even a regression in the launcher must never enter gameplay.
        val local = object : MainCode by editor, WebSettingsProvider by editor {
            override suspend fun runBot() { runs.incrementAndGet() }
        }
        try {
            runBlocking {
                check(actions.awaitReady() && actions.configJson.size() == 0)
                check(actions.persistConfig(JsonObject().apply {
                    addProperty("qa_run_id", id)
                    addProperty("qa_extra", "保留这项 · 123")
                    addProperty("auto_start", "1")
                    addProperty("batch_create_account", "0")
                    addProperty("account_count", "2")
                    addProperty("account_profiles_version", "1")
                    addProperty("isopen1", "0")
                    addProperty("isopen2", "0")
                    addProperty("enter_game_timer", "80")
                }))
            }
            GlobalVars.serverActions = actions
            GlobalVars.pluginUI = local
            local.refreshConfigs(actions)
            check(GlobalVars.isConfigLoaded && actions.getValue("auto_start") == "1")
            val launch = requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
            check(launch.component?.className == MainActivity::class.java.name)
            ActivityScenario.launch<MainActivity>(launch).use { scenario ->
                fun verify() {
                    assertTrue(GlobalVars.serverActions === actions && GlobalVars.pluginUI === local)
                    assertFalse(GlobalVars.isAutoRunEnabled || GlobalVars.isPlaying.value || CloudSyncManager.remoteEnabled)
                    assertEquals(60, GlobalVars.autoRunTimer)
                    assertEquals(0, runs.get())
                    assertTrue(BotRuntime.job == null && AppStateManager.currentMode == AppMode.Main)
                }
                val start = SystemClock.elapsedRealtime()
                var last = -1L
                while (!done.isFile) {
                    val elapsed = (SystemClock.elapsedRealtime() - start) / 1000L
                    require(elapsed < 360L)
                    verify()
                    if (elapsed / 10 > last) {
                        last = elapsed / 10
                        runner.sendStatus(2, Bundle().apply {
                            putString("manual", "seconds=$elapsed autoRun=false timer=60 playing=false job=null runs=0")
                        })
                    }
                    SystemClock.sleep(200)
                }
                verify()
                assertTrue(SystemClock.elapsedRealtime() - start >= 65_000L)
                scenario.onActivity { assertFalse(it.bootCountdownAllowed) }
                assertEquals("1", actions.getValue("auto_start"))
                assertEquals("0", actions.getValue("isopen1"))
                assertEquals("0", actions.getValue("isopen2"))
            }
        } finally {
            done.delete()
            context.stopService(Intent(context, ControlWindowService::class.java))
            context.stopService(Intent(context, UIWindowService::class.java))
            try {
                if (actions.getValue("qa_run_id") == id) runBlocking {
                    for (file in listOf(dir + "sun_config.json", dir)) {
                        check(actions.sendActionSync(mapOf("actionType" to "file_action",
                            "subAction" to "delete", "path" to file))?.get("status")?.asString == "success")
                    }
                }
            } finally {
                actions.close()
                GlobalVars.serverActions = null
                GlobalVars.pluginUI = null
                GlobalVars.isConfigLoaded = false
                GlobalVars.configStates.clear()
            }
        }
    }
}
