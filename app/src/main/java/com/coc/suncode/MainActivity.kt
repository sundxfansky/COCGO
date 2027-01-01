package com.coc.suncode

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.ui.floatingwindows.UIWindowService
import com.coc.suncode.core.system.checkpermissions.CheckRootScreen
import com.coc.suncode.core.system.daemon.isFreshBootEntry
import com.coc.suncode.core.system.screencapture.ProjectionPermissionHelper
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.jar.code.universal.yolo.YoloDetector
import com.coc.suncode.jar.code.universal.ocr.PpOcrEngine
import com.coc.suncode.core.util.fileactions.LogHelper
import com.coc.suncode.core.data.cloud.CloudSyncManager
import com.coc.suncode.statehelper.AppMode
import com.coc.suncode.statehelper.AppStateManager
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var projectionPermissionHelper: ProjectionPermissionHelper
    internal var bootCountdownAllowed = false
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Avoid resetting the bot or its Root worker during a package replacement.
        if (GlobalVars.isInstallingGame) {
            finish()
            return
        }
        // Arm once, before the asynchronous permission checks. Early touches must stay cancelled.
        bootCountdownAllowed = isFreshBootEntry(
            intent.component?.className, savedInstanceState != null,
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        )
        GlobalVars.isAutoRunEnabled = bootCountdownAllowed
        GlobalVars.autoRunTimer = 60
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        // Install the in-app log sinks before model extraction so startup failures are visible.
        ShowMessage.init(applicationContext)
        LogHelper.initTimber(this)
        ShowMessage.record("MainActivity.onCreate 开始：package=$packageName")
        Shell.enableVerboseLogging = true
        projectionPermissionHelper = ProjectionPermissionHelper(this)
        System.loadLibrary("rust_logic")
        ScreenCaptureManager.init(this)
        ShowMessage.record("MainActivity.onCreate 完成：ScreenCaptureManager 已初始化")
        // Cloud sync is opt-in: provide CLOUD_CONFIG_URL and CLOUD_CONFIG_TOKEN in app preferences/build integration.
        setContent {
            CheckRootScreen()
        }
        // Model extraction is synchronized and can prepare in parallel with permission checks.
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { YoloDetector.initialize(applicationContext) }
                .onSuccess { ShowMessage.record("YOLO 模型初始化完成") }
                .onFailure { ShowMessage.record("YOLO 模型初始化失败：${it.message}", throwable = it) }
            runCatching { PpOcrEngine.initialize(applicationContext) }
                .onSuccess { ShowMessage.record("OCR 模型初始化完成") }
                .onFailure { ShowMessage.record("OCR 模型初始化失败：${it.message}", throwable = it) }
        }

    }

    fun requestMediaProjection() {
        projectionPermissionHelper.requestMediaProjection()
    }


    override fun onResume() {
        super.onResume()
        if (GlobalVars.isInstallingGame) {
            finish()
            return
        }
        UIWindowService.isActivityVisible = true
        if (!bootCountdownAllowed) GlobalVars.isAutoRunEnabled = false
        if (GlobalVars.isConfigLoaded && AppStateManager.currentMode == AppMode.Run) {
            // Returning to an existing launcher page must pause the active automation session.
            GlobalVars.isPlaying.value = false
            AppStateManager.setMode(AppMode.Main)
            GlobalVars.autoRunTimer = 60
            cancelBootCountdown()
        }
        ShowMessage.record("MainActivity.onResume：启动云同步检查")
        CloudSyncManager.ensureStarted(this)
    }

    private fun cancelBootCountdown() {
        bootCountdownAllowed = false
        GlobalVars.isAutoRunEnabled = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        cancelBootCountdown()
    }

    override fun onStop() {
        // A task restored later must not resume an unattended countdown.
        cancelBootCountdown()
        super.onStop()
    }

    override fun onPause() {
        UIWindowService.isActivityVisible = false
        super.onPause()
    }

    override fun onDestroy() {
        ShowMessage.record("MainActivity.onDestroy")
        super.onDestroy()
    }

    fun restartCloudSync() { CloudSyncManager.restart(this) }
}
