package com.coc.suncode.core.data.cloud

import android.content.Context
import android.content.SharedPreferences
import com.coc.suncode.core.data.websocket.ServerActions
import com.coc.suncode.core.data.village.CocVillageExports
import com.coc.suncode.core.qq.QqAuthorizationManager
import com.coc.suncode.core.ui.floatingwindows.RuntimeControls
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.exit.AppExitHelper
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.UUID
import kotlin.coroutines.resumeWithException

/** Checks only the remote version until a different configuration needs to be downloaded. */
class CloudConfigSync(
    private val context: Context,
    private val endpoint: String,
    private val token: String,
    private val deviceId: String,
    private val deviceName: String,
    private val renameDevice: Boolean,
    private val actions: ServerActions,
    private val versions: SharedPreferences,
    private val onRegisteredName: (String) -> Unit,
    private val applyConfig: suspend (JsonObject, Long) -> Boolean,
    private val onStatus: (String, String, Long?) -> Unit
) {
    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private var job: Job? = null
    private var authorizationJob: Job? = null
    private var controlJob: Job? = null
    private var villageJob: Job? = null
    private val villageWakeup = Channel<Unit>(Channel.CONFLATED)
    private val villageQueuePrefix = "village_" + CloudConfigPolicy.digest("$endpoint:$token:$deviceId") + "_"

    internal suspend fun publishVillage(slot: CocVillageExports.Slot, snapshot: JsonObject) {
        // Registration is idempotent and can race the first configuration poll after enabling sync.
        getJson("/devices", "POST", JsonObject().apply {
            addProperty("id", deviceId)
            addProperty("name", deviceName)
        })
        getJson("/devices/$deviceId/villages/${slot.region}/${slot.account}", "PUT", snapshot)
    }

    internal fun queueVillage(slot: CocVillageExports.Slot) {
        // Persist references to local files so retries survive a process restart.
        val key = "$villageQueuePrefix${slot.region}/${slot.account}"
        synchronized(villageQueueLock) {
            versions.edit().putString(key, UUID.randomUUID().toString()).apply()
        }
        villageWakeup.trySend(Unit)
    }

    private suspend fun publishQueuedVillages() {
        villageWakeup.trySend(Unit)
        for (wakeup in villageWakeup) {
            val queued = synchronized(villageQueueLock) {
                versions.all.filterKeys { it.startsWith(villageQueuePrefix) }
            }
            var retry = false
            for ((key, revision) in queued) {
                val slot = key.removePrefix(villageQueuePrefix).split('/')
                try {
                    val source = CocVillageExports.Slot(slot[0], slot[1].toInt())
                    CocVillageExports.read(source)?.let { publishVillage(source, it) }
                    synchronized(villageQueueLock) {
                        // Keep a new export that arrived while the first upload was running.
                        if (versions.getString(key, null) == revision) versions.edit().remove(key).apply()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    retry = true
                }
            }
            if (retry) {
                delay(5_000L)
                villageWakeup.trySend(Unit)
            }
        }
    }

    fun start(scope: CoroutineScope) {
        if (endpoint.isBlank() || token.isBlank() || job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            val key = "web_v2_" + CloudConfigPolicy.digest("$endpoint:$token:$deviceId")
            var acknowledged = versions.getLong(key, -1L)
            // A cached revision applies only to the exact disk snapshot that was successfully persisted.
            if (versions.getString("${key}_snapshot", "") != CloudConfigPolicy.fingerprint(actions.configJson)) acknowledged = -1L
            val poller = CloudConfigPoller(
                deviceId, deviceName, renameDevice, acknowledged,
                request = ::getJson,
                apply = { config, version -> withContext(Dispatchers.Main.immediate) { applyConfig(config, version) } },
                acknowledge = { version, config ->
                    // Persist metadata only after the host root backend confirms its atomic write.
                    versions.edit().putLong(key, version).putString("${key}_snapshot", CloudConfigPolicy.fingerprint(config)).apply()
                },
                registeredName = { name -> withContext(Dispatchers.Main.immediate) { onRegisteredName(name) } }
            )
            while (isActive) {
                try {
                    val result = poller.checkOnce()
                    withContext(Dispatchers.Main.immediate) { onStatus(result.status, result.message, result.version) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    val detail = error.message ?: "云端配置同步失败"
                    withContext(Dispatchers.Main.immediate) { onStatus("error", detail, poller.appliedVersion()) }
                    ShowMessage("云端配置同步失败: $detail", isChecking = false)
                }
                delay(30_000)
            }
        }
        authorizationJob = scope.launch(Dispatchers.IO) { pollAuthorization() }
        controlJob = scope.launch(Dispatchers.IO) { pollControls() }
        villageJob = scope.launch(Dispatchers.IO) { publishQueuedVillages() }
    }

    private suspend fun pollControls() {
        val path = "/devices/$deviceId/control/agent"
        while (currentCoroutineContext().isActive) {
            val interval = try {
                val response = getJson(path, "POST", RuntimeControls.status())
                response.getAsJsonObject("command")?.let { handleControl(path, it) }
                3_000L
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Fail independently so earlier servers can still sync settings and authorization.
                10_000L
            }
            delay(interval)
        }
    }

    private suspend fun handleControl(path: String, command: JsonObject) {
        val id = command.get("id").asString
        val action = command.get("action").asString
        val failure = try {
            when (action) {
                "start" -> RuntimeControls.start(context)
                "pause" -> RuntimeControls.pause()
                "end" -> RuntimeControls.prepareExit()
                "switch" -> RuntimeControls.switchAccount(command.get("account").asInt, context)
                else -> error("不支持的设备操作")
            }
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ShowMessage.record("远端设备操作失败：${error.message}", throwable = error)
            error.message ?: "设备操作失败，请查看设备日志"
        }
        val result = JsonObject().apply {
            addProperty("id", id)
            addProperty("status", if (failure == null) "completed" else "failed")
            if (failure != null) addProperty("message", failure.take(100))
            add("runtime", RuntimeControls.status())
        }
        // Report completion before an exit tears down the network connection and the process.
        try {
            getJson(path, "PUT", result)
        } catch (_: IOException) {
            delay(500)
            getJson(path, "PUT", result)
        }
        if (action == "end" && failure == null) {
            withContext(Dispatchers.Main.immediate) { AppExitHelper.exitApplication(context) }
        }
    }

    private suspend fun pollAuthorization() {
        val path = "/devices/$deviceId/qq-authorization/agent"
        while (currentCoroutineContext().isActive) {
            val interval = try {
                val command = getJson(path, "POST", JsonObject())
                val id = command.get("id")?.asString
                if (id != null) {
                    val slot = command.get("slot").asInt
                    val timeout = command.get("remainingSeconds").asLong.coerceIn(1L, 300L) * 1000L
                    fun update(status: String, qr: String? = null) = JsonObject().apply {
                        addProperty("id", id)
                        addProperty("status", status)
                        if (qr != null) addProperty("qr", qr)
                    }
                    val completed = try {
                        QqAuthorizationManager.authorizeFromCloud(context, slot, timeout) { qr ->
                            getJson(path, "PUT", update("scan", qr))
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        ShowMessage.record("远端 QQ 授权失败：${error.javaClass.simpleName}")
                        false
                    }
                    getJson(path, "PUT", update(if (completed) "completed" else "failed"))
                }
                5_000L
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Older servers and devices that have not registered yet can still sync settings.
                30_000L
            }
            delay(interval)
        }
    }

    private suspend fun getJson(path: String, method: String = "GET", payload: JsonObject? = null): JsonObject {
        val request = Request.Builder().url(endpoint.trimEnd('/') + path)
            .header("Authorization", "Bearer $token").header("Cache-Control", "no-cache")
            .method(method, payload?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        return client.newCall(request).awaitResponse().use { response ->
            if (response.code == 401) throw IOException("云端会话已到期或注销，请更新 Token")
            if (!response.isSuccessful) throw IOException("云端请求失败（${response.code}）")
            val body = response.body
            if (body.contentLength() > MAX_CONFIG_BYTES) throw IOException("云端配置超过大小限制")
            val source = body.source()
            source.request(MAX_CONFIG_BYTES + 1)
            if (source.buffer.size > MAX_CONFIG_BYTES) throw IOException("云端配置超过大小限制")
            JsonParser.parseString(source.readUtf8()).asJsonObject
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        authorizationJob?.cancel()
        authorizationJob = null
        controlJob?.cancel()
        controlJob = null
        villageJob?.cancel()
        villageJob = null
    }

    private companion object {
        const val MAX_CONFIG_BYTES = 8 * 1024 * 1024L
        val villageQueueLock = Any()
    }
}

/** Cancel the underlying socket when its owning sync job is stopped. */
internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { _, cancelledResponse, _ -> cancelledResponse.close() }
        }
    })
}
