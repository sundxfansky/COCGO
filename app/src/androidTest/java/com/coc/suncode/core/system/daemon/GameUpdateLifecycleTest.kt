package com.coc.suncode.core.system.daemon

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.coc.suncode.MainActivity
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.statehelper.AppMode
import com.coc.suncode.statehelper.AppStateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GameUpdateLifecycleTest {
    @Test
    fun installerExposingLauncherDoesNotCancelPlayback() {
        val mode = AppStateManager.currentMode
        val loaded = GlobalVars.isConfigLoaded
        val playing = GlobalVars.isPlaying.value
        try {
            // Reproduce the launcher being recreated twice while Android replaces the package.
            GlobalVars.isConfigLoaded = true
            GlobalVars.isPlaying.value = true
            GlobalVars.isInstallingGame = true
            AppStateManager.setMode(AppMode.Run)
            repeat(2) {
                ActivityScenario.launch(MainActivity::class.java).use {
                    assertEquals(Lifecycle.State.DESTROYED, it.state)
                }
                assertEquals(AppMode.Run, AppStateManager.currentMode)
                assertTrue(GlobalVars.isPlaying.value)
            }
        } finally {
            GlobalVars.isInstallingGame = false
            GlobalVars.isPlaying.value = playing
            GlobalVars.isConfigLoaded = loaded
            AppStateManager.setMode(mode)
        }
    }
}
