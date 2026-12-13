package com.coc.suncode.core.system.hotupdate

import android.content.Context
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.coc.suncode.BuildConfig
import com.coc.suncode.core.data.cloud.CloudConfigPolicy
import com.coc.suncode.core.data.cloud.awaitResponse
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.daemon.ServerApkInstaller
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.core.ui.floatingwindows.RuntimeControls
import com.coc.suncode.core.ui.floatingwindows.UIWindowService
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.loadjar.Loadjar
import com.coc.suncode.statehelper.AppMode
import com.coc.suncode.statehelper.AppStateManager
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.TimeUnit

/** A single process-wide channel survives transitions between the two floating services. */
object HotUpdateManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val client = OkHttpClient.Builder().readTimeout(40, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES).followRedirects(false).followSslRedirects(false).build()
    private var watcher: Job? = null
    private var lastConnectionKey: String? = null
    @Volatile private var current: Connection? = null
    private var minimumJar by mutableStateOf(0L)
    private var minimumApk by mutableStateOf(0L)
    val blocked get() = minimumJar > activeJar || minimumApk > BuildConfig.VERSION_CODE
    var generation by mutableStateOf(0L)
        private set
    var activeJar by mutableStateOf(0L)
    private var replacing by mutableStateOf(false)
    val canRun get() = !replacing && !blocked
    // Both settings surfaces and the shared account switcher can hold references to the old JAR.
    private val canReplaceJar get() = AppStateManager.currentMode == AppMode.Run &&
        !UIWindowService.isSettingsVisible && !RuntimeControls.isSwitchingAccount && !GlobalVars.isSwitchingAccount

    fun initialize(context: Context) {
        // Never depend on which service happened to register the SharedFlow collector first.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            GlobalVars.updateCheckSignal.collect { signal ->
                try {
                    current?.let { connection -> mutex.withLock { connection.refresh(startup = true) } }
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) { ShowMessage("更新检查失败：${error.message}", false) }
                finally { signal.complete(Unit) }
            }
        }
        ApkUpdate.clear(context)
    }

    fun disconnect() {
        current = null
        watcher?.cancel()
        watcher = null
    }

    fun connect(context: Context, endpoint: String, token: String, device: String, name: String, enabled: Boolean) {
        disconnect()
        val trusted = endpoint.startsWith("https://") || endpoint.startsWith("http://127.0.0.1:") || endpoint.startsWith("http://localhost:")
        val prefs = context.getSharedPreferences("update_policy", Context.MODE_PRIVATE)
        if (!enabled || !trusted || token.isBlank()) {
            minimumJar = 0L
            minimumApk = 0L
            ApkUpdate.clear(context)
            if (enabled && !trusted) ShowMessage.record("远程更新仅支持 HTTPS 或本机回环地址")
            return
        }
        val connection = Connection(context, endpoint, token, device, name)
        if (lastConnectionKey != connection.policyKey) ApkUpdate.clear(context)
        lastConnectionKey = connection.policyKey
        minimumApk = prefs.getLong("${connection.policyKey}:apk", 0)
        minimumJar = prefs.getLong("${connection.policyKey}:jar", 0)
        current = connection
        watcher = scope.launch { connection.watch() }
    }

    private class Connection(val context: Context, val endpoint: String, val token: String, val device: String, val name: String) {
        val path = "/devices/$device/updates"
        val policyKey = CloudConfigPolicy.digest("$endpoint:$device:$token")
        @Volatile var status = "已连接"
        @Volatile private var registered = false
        private fun request(route: String) = Request.Builder().url(endpoint + route).header("Authorization", "Bearer $token")

        private suspend fun post(route: String, body: JsonObject): JsonObject {
            val call = client.newCall(request(route).post(body.toString().toRequestBody("application/json".toMediaType())).build())
            return call.awaitResponse().use { response ->
                check(response.code != 401 && response.code != 403) { "请在管理平台为本机重新生成独立设备 Token" }
                check(response.isSuccessful) { "更新服务 HTTP ${response.code}" }
                val source = response.body.source()
                require(!source.request(65537)) { "更新清单过大" }
                JsonParser.parseString(source.readUtf8()).asJsonObject
            }
        }

        private suspend fun manifest(cursor: String = ""): JsonObject {
            if (!registered) {
                post("/devices", JsonObject().apply { addProperty("id", device); addProperty("name", name) })
                registered = true
            }
            return post(path, JsonObject().apply {
                addProperty("cursor", cursor); addProperty("apk", BuildConfig.VERSION_CODE)
                addProperty("jar", activeJar); addProperty("status", status)
            })
        }

        suspend fun watch() = coroutineScope {
            // Keep heartbeats flowing during large APK downloads. Never queue superseded policies.
            val incoming = Channel<JsonObject>(Channel.CONFLATED)
            launch {
                for (response in incoming) {
                    try {
                        mutex.withLock {
                            if (current === this@Connection) applyOffers(response.getAsJsonObject("offers"), false)
                        }
                    } catch (error: CancellationException) { throw error }
                    catch (error: Exception) { ShowMessage.record("更新策略处理失败：${error.message}") }
                }
            }
            var cursor = ""
            while (currentCoroutineContext().isActive && current === this@Connection) {
                try {
                    // Keep the held request outside the lock so startup checks never wait on a heartbeat.
                    val response = manifest(cursor)
                    cursor = response.get("cursor").asString
                    incoming.send(response)
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) {
                    registered = false
                    if (error.message?.contains("Token") == true && status != error.message) {
                        status = error.message.orEmpty()
                        ShowMessage(status, false)
                    }
                    ShowMessage.record("更新通道重连：${error.message}")
                    delay(15_000)
                }
            }
            incoming.close()
        }

        suspend fun refresh(startup: Boolean) {
            if (current !== this) return
            applyOffers(manifest().getAsJsonObject("offers"), startup)
        }

        private suspend fun applyOffers(items: JsonObject, startup: Boolean) {
            if (current !== this) return
            val offers = items.entrySet().associate { it.key to UpdateOffer.parse(it.key, it.value.asJsonObject) }
            val jar = offers["jar"]
            val apk = offers["apk"]
            val minJar = jar?.minimum ?: 0L
            val minApk = apk?.minimum ?: 0L
            val mandatory = minApk > BuildConfig.VERSION_CODE || minJar > activeJar
            withContext(Dispatchers.Main.immediate) {
                if (current !== this@Connection) return@withContext
                if (mandatory && !blocked) ShowMessage("检测到必需更新，自动化已暂停，请在设置中查看更新", false)
                if (minimumApk != minApk || minimumJar != minJar) {
                    context.getSharedPreferences("update_policy", Context.MODE_PRIVATE).edit()
                        .putLong("$policyKey:apk", minApk).putLong("$policyKey:jar", minJar).apply()
                    minimumApk = minApk
                    minimumJar = minJar
                }
                if (blocked && BotRuntime.job != null) BotRuntime.stop()
                if (ApkUpdate.ready != 0L && ApkUpdate.ready != apk?.version) ApkUpdate.clear(context)
            }
            if (current !== this) return
            if (BuildConfig.HOT_UPDATE_PUBLIC_KEY.isBlank()) { status = "宿主未配置更新公钥"; return }
            val mode = GlobalVars.configStates["auto_update"]?.value
            val results = mutableListOf<String>()
            for (offer in listOfNotNull(apk, jar)) {
                val installed = if (offer.kind == "jar") activeJar else BuildConfig.VERSION_CODE.toLong()
                if (offer.kind == "apk" && ApkUpdate.available(context, offer.version)) {
                    results += "APK 等待安装确认"; continue
                }
                if (!offer.needed(installed, mode, startup)) continue
                if (offer.kind == "jar" && !canReplaceJar) {
                    results += "JAR 等待运行界面"; continue
                }
                try {
                    status = "正在下载 ${offer.kind} ${offer.version}"
                    val file = File.createTempFile("release-", if (offer.kind == "apk") ".apk" else ".tmp", context.cacheDir)
                    try {
                        download(offer, file)
                        currentCoroutineContext().ensureActive()
                        if (current !== this) return
                        // Pausing or retargeting a release during a large download cancels activation.
                        val latest = manifest().getAsJsonObject("offers").getAsJsonObject(offer.kind) ?: continue
                        if (UpdateOffer.parse(offer.kind, latest) != offer || current !== this) continue
                        if (offer.kind == "apk") {
                            ApkUpdate.stage(context, file, offer.version)
                            withContext(Dispatchers.Main) { if (current === this@Connection) ApkUpdate.present(context, offer.version) }
                            results += "APK 等待安装确认"
                        } else {
                            if (applyJar(offer, file)) results += "JAR 已更新"
                        }
                    } finally { file.delete() }
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) {
                    results += "${offer.kind} 更新失败"
                    ShowMessage("${offer.kind} 更新失败：${error.message}", false)
                }
            }
            status = results.joinToString("；").ifEmpty { if (blocked) "等待必需更新" else "已连接" }
        }

        private suspend fun download(offer: UpdateOffer, target: File) {
            val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.decode(BuildConfig.HOT_UPDATE_PUBLIC_KEY, Base64.DEFAULT)))
            val verifier = Signature.getInstance("SHA256withRSA").apply {
                initVerify(key); update(offer.name.toByteArray()); update(0.toByte())
            }
            val hash = MessageDigest.getInstance("SHA-256")
            client.newCall(request("$path/${offer.kind}/${offer.version}").build()).awaitResponse().use { response ->
                check(response.isSuccessful) { "下载 HTTP ${response.code}" }
                val buffer = ByteArray(64 * 1024)
                val input = response.body.byteStream()
                var total = 0L
                target.outputStream().use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= offer.size)
                        verifier.update(buffer, 0, count); hash.update(buffer, 0, count); output.write(buffer, 0, count)
                    }
                }
                require(total == offer.size && hash.digest().joinToString("") { "%02x".format(it) } == offer.digest) { "文件校验失败" }
                require(verifier.verify(Base64.decode(offer.signature, Base64.DEFAULT))) { "更新签名无效" }
            }
        }

        private suspend fun applyJar(offer: UpdateOffer, file: File): Boolean = withContext(Dispatchers.Main + NonCancellable) {
            if (current !== this@Connection || !canReplaceJar) return@withContext false
            replacing = true
            try {
                BotRuntime.stop()
                if (current !== this@Connection || !canReplaceJar) return@withContext false
                val directory = File(context.filesDir, "assets").apply { mkdirs() }
                val target = File(directory, offer.name)
                val signature = File(target.path + ".sig")
                ServerApkInstaller.install(signature) { Base64.decode(offer.signature, Base64.DEFAULT).inputStream() }
                ServerApkInstaller.install(target) { file.inputStream() }
                if (!Loadjar(context).loadFile(target, requireSignature = true)) {
                    target.delete(); signature.delete(); error("新版加载失败，保留原版本")
                }
                ShowMessage("核心已更新至 ${offer.version}", false)
                true
            } finally {
                // A generation change also restarts a stopped job if Compose coalesced both barrier writes.
                generation++
                replacing = false
            }
        }
    }
}
