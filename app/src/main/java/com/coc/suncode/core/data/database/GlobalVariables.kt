package com.coc.suncode.core.data.database

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.coc.suncode.core.data.websocket.ServerActions
import com.coc.suncode.interfaces.MainCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import java.util.concurrent.ConcurrentHashMap

object GlobalVars {
    // Package replacement can briefly expose the launcher underneath the Android installer.
    @Volatile var isInstallingGame = false

    // --- Volatile fields (no Compose reactivity, thread-safe reads/writes) ---
    // A new plugin must invalidate the currently composed UI after a successful reload.
    var pluginUI by mutableStateOf<MainCode?>(null)

    @Volatile
    var isConfigLoaded: Boolean = false

    @Volatile
    var defaultInputMethod: String? = null

    @Volatile
    var isSwitchingAccount: Boolean = false

    @Volatile
    var absorbEdge: Int = 0 // 1: Left, 0: Right

    @Volatile
    var absorbYPercentage: Int = 50 // Percentage of Y axis

    @Volatile
    var updateWindowPosition: Boolean = false

    @Volatile
    var isAdPlaying: Boolean = false
    // Advertising and account-gated flows are disabled in this build.
    var isShowAd: Boolean = false

    // Hot update signal: JAR emits a CompletableDeferred so it can await completion
    val updateCheckSignal = MutableSharedFlow<CompletableDeferred<Unit>>(extraBufferCapacity = 1)

    // --- Compose-reactive fields (observed by UI for recomposition) ---
    // Keep the host/plugin ABI while the implementation executes actions inside this app.
    var serverActions by mutableStateOf<ServerActions?>(null)
    // Loading a settings screen is never a request to play.
    var isAutoRunEnabled by mutableStateOf(false)
    var autoRunTimer by mutableIntStateOf(60)
    var isPlaying = mutableStateOf(false)

    // --- Thread-safe map for concurrent access from UI and background threads ---
    val configStates: MutableMap<String, MutableState<String>> = ConcurrentHashMap()
}
