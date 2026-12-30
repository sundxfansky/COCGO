package com.coc.suncode.loadjar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.daemon.ServerApkInstaller
import com.coc.suncode.core.system.hotupdate.HotUpdateManager
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise the current test asset without publishing it as the next startup version. */
@RunWith(AndroidJUnit4::class)
class DeployPluginTest {
    @Test
    fun copyAndLoadCurrentPlugin() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val directory = File(target.filesDir, "assets").apply { mkdirs() }
        val plugin = File.createTempFile("load-test-", ".jar", directory)
        val previous = GlobalVars.pluginUI
        val loaded = GlobalVars.isConfigLoaded
        val version = HotUpdateManager.activeJar
        try {
            ServerApkInstaller.install(plugin) { instrumentation.context.assets.open("code.jar") }
            assertTrue(Loadjar(target).loadFile(plugin, requireSignature = false))
        } finally {
            GlobalVars.pluginUI = previous
            GlobalVars.isConfigLoaded = loaded
            HotUpdateManager.activeJar = version
            plugin.delete()
        }
    }
}
