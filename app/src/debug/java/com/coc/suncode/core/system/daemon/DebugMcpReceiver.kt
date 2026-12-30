package com.coc.suncode.core.system.daemon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import com.coc.suncode.core.data.cloud.CloudSyncManager
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.hotupdate.HotUpdateManager
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.core.ui.floatingwindows.RuntimeControls
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.statehelper.AppStateManager
import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Return one bounded reply through the ordered ADB broadcast, without a network listener. */
class DebugMcpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!isOrderedBroadcast || intent.action != "com.coc.suncode.DEBUG_MCP") return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val result = try {
                    withTimeout(6_000) { execute(context.applicationContext, intent) }
                } catch (error: Exception) {
                    ShowMessage.record("调试请求失败", throwable = error)
                    JsonObject().apply { addProperty("error", error.message?.take(300) ?: "调试请求失败") }
                }
                // Keep Unicode and multiline messages intact through am's text output.
                pending.resultData = Base64.encodeToString(result.toString().toByteArray(), Base64.NO_WRAP)
                pending.resultCode = 1
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun execute(context: Context, intent: Intent): JsonObject {
        when (intent.getStringExtra("op")) {
            "logs" -> {
                val count = intent.getIntExtra("lines", 50).coerceIn(1, 200)
                val lines = ShowMessage.logLines.value.takeLast(count)
                return JsonObject().apply {
                    addProperty("logs", lines.joinToString("\n") { it.line.take(2000) }.takeLast(16000))
                }
            }
            "start" -> RuntimeControls.start(context)
            "pause" -> RuntimeControls.pause()
            "status" -> Unit
            else -> error("未知调试操作")
        }
        // Only export operational fields. Never expose preferences, tokens or config payloads.
        return RuntimeControls.status().apply {
            addProperty("mode", AppStateManager.currentMode.name)
            addProperty("jobActive", BotRuntime.job?.isActive == true)
            addProperty("configLoaded", GlobalVars.isConfigLoaded)
            addProperty("pluginLoaded", GlobalVars.pluginUI != null)
            addProperty("canRun", HotUpdateManager.canRun)
            addProperty("switching", GlobalVars.isSwitchingAccount || RuntimeControls.isSwitchingAccount)
            addProperty("syncStatus", CloudSyncManager.status)
            addProperty("syncVersion", CloudSyncManager.remoteVersion)
            addProperty("deviceId", CloudSyncManager.connection(context).get("deviceId").asString)
        }
    }
}
