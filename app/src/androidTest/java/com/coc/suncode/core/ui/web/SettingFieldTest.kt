package com.coc.suncode.core.ui.web

import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.jar.ui.pages.single.webConfigSnapshot
import com.coc.suncode.jar.ui.schema.SchemaRegistry
import com.coc.suncode.jar.ui.schema.Scope
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import kotlin.math.abs
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// The actual bundled WebView runs against a two-account memory snapshot.
// This fixture has no game service, Root backend, plugin or real config file.
@RunWith(AndroidJUnit4::class)
class SettingFieldTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val gson = Gson()
    private val start = SystemClock.elapsedRealtime()
    private lateinit var folder: File
    private lateinit var field: String
    private lateinit var probe: String
    private lateinit var scenario: ActivityScenario<ComponentActivity>
    private var index = 0
    private var batch = false
    private var revisionBase = 0
    @Volatile private var revision = 0
    @Volatile private var snapshot = JsonObject()
    private val blocked = AtomicBoolean(false)

    private fun note(event: String) {
        runner.sendStatus(2, Bundle().apply {
            putString("diag", "$event elapsedMs=" + (SystemClock.elapsedRealtime() - start))
        })
    }

    private fun safe() {
        check(GlobalVars.serverActions == null && GlobalVars.pluginUI == null && BotRuntime.job == null)
        check(!GlobalVars.isPlaying.value && !GlobalVars.isAutoRunEnabled && !blocked.get())
        if (File(folder, "stop").exists()) {
            note("stage=stop action=cancelled")
            error("Stopped by MCP")
        }
        check(SystemClock.elapsedRealtime() - start < if (batch) 180_000L else 65_000L)
    }

    private fun web(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            web(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun onWeb(body: (WebView) -> Unit): Boolean {
        var present = false
        scenario.onActivity { activity ->
            val v = web(activity.window.decorView) ?: return@onActivity
            if (!v.isShown || !v.hasWindowFocus() ||
                v.url != "https://appassets.androidplatform.net/assets/settings/index.html?surface=activity") {
                return@onActivity
            }
            present = true
            body(v)
        }
        return present
    }

    private fun query(op: String, argument: Any? = null): JsonObject? {
        safe()
        val response = CompletableFuture<String>()
        val js = "(\n$probe\n)(" + listOf(field, op, argument).joinToString(",") { gson.toJson(it) } + ")"
        if (!onWeb { it.evaluateJavascript(js) { raw -> response.complete(raw ?: "null") } }) return null
        val result = JsonParser.parseString(response.get(4, TimeUnit.SECONDS))
        if (!result.isJsonObject) return null
        return result.asJsonObject.also { check(!it.has("error")) }
    }

    private fun await(op: String, argument: Any? = null, condition: (JsonObject) -> Boolean = { true }): JsonObject {
        val deadline = SystemClock.elapsedRealtime() + if (op == "ready") 20_000L else 5_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val result = query(op, argument)
            if (result != null && condition(result)) return result
            SystemClock.sleep(110)
        }
        note("stage=field action=missing_$op")
        error("Editor did not confirm $op")
    }

    // Deliver real touch events directly to this owned WebView. Sending
    // global input here would risk tapping another app on a focus change.
    private fun tap(op: String, arg: Int? = null) {
        val first = await(op, arg)
        val quick = batch && op in setOf("save", "toggle", "move")
        SystemClock.sleep(if (quick) 32 else 90)
        val target = await(op, arg)
        val px = target.get("x").asFloat
        val py = target.get("y").asFloat
        check(px in 0.005f..0.995f && py in 0.005f..0.995f)
        check(abs(first.get("x").asFloat - px) < 0.05f &&
            abs(first.get("y").asFloat - py) < 0.05f)
        safe()
        val time = SystemClock.uptimeMillis()
        fun pointer(action: Int) {
            check(onWeb { view ->
                val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action,
                    px * view.width, py * view.height, 0)
                try {
                    check(view.dispatchTouchEvent(event))
                } finally {
                    event.recycle()
                }
            })
        }
        pointer(MotionEvent.ACTION_DOWN)
        SystemClock.sleep(if (quick) 24 else 55)
        pointer(MotionEvent.ACTION_UP)
        note("stage=field action=$op")
        SystemClock.sleep(if (quick) 50 else 190)
    }

    private fun snap(name: String) {
        safe()
        check(index < 10)
        SystemClock.sleep(if (batch) 85 else 150)
        val complete = CompletableFuture<Int>()
        lateinit var bitmap: Bitmap
        scenario.onActivity { activity ->
            val view = activity.window.decorView
            check(view.hasWindowFocus() && web(view)?.isShown == true)
            bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(activity.window, bitmap, { status -> complete.complete(status) }, Handler(Looper.getMainLooper()))
        }
        val prefix = if (batch) field + "_" else ""
        val id = prefix + (++index).toString().padStart(2, '0') + "_" + name
        try {
            check(complete.get(4, TimeUnit.SECONDS) == PixelCopy.SUCCESS)
            val sample = mutableSetOf<Int>()
            for (y in 0 until bitmap.height step 20) for (x in 0 until bitmap.width step 20) {
                sample.add(bitmap.getPixel(x, y))
            }
            check(sample.size > 30)
            File(folder, "$id.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        note("frame=$id detail=FIELD")
    }

    // The mock transport deliberately cannot call saveConfig on a real
    // controller or start any game, validation or account workflow.
    @Synchronized private fun request(method: String, params: JsonObject): JsonObject {
        val response = JsonObject()
        when (method) {
            "getStartupState" -> response.addProperty("ready", true)
            "getFeaturePlugins" -> response.add("plugins", JsonArray())
            "getSettingsControls", "getQqAuthorizationStatus" -> response.addProperty("autoRun", false)
            // The tools tab polls this read-only helper. No runtime switches are mocked.
            "getRuntimeControls" -> response.apply {
                addProperty("ready", true)
                addProperty("busy", false)
            }
            "getState", "getVersion", "saveConfig" -> {
                if (method == "saveConfig") {
                    check(params.get("version").asString == revision.toString())
                    check(revision < revisionBase + 2)
                    val next = webConfigSnapshot(params.getAsJsonObject("config"))
                    check(next.get("isopen2").asString == "0")
                    check(next.get("account_count").asString in listOf("2", "3"))
                    snapshot = next
                    revision++
                }
                response.addProperty("readOnly", false)
                response.addProperty("version", revision.toString())
                response.add("connection", JsonObject())
                response.add("sync", JsonObject())
                if (method != "getVersion") response.add("config", snapshot.deepCopy())
            }
            else -> {
                blocked.set(true)
                error("Unsupported isolated action")
            }
        }
        return response
    }

    private fun save(step: Int) {
        val expected = revisionBase + step
        tap("save")
        val deadline = SystemClock.elapsedRealtime() + 5_000L
        while (revision < expected && SystemClock.elapsedRealtime() < deadline) {
            safe()
            SystemClock.sleep(90)
        }
        check(revision == expected)
        SystemClock.sleep(if (batch) 60 else 180)
    }

    private fun navigate(scope: Scope, module: String) {
        await("ready") { it.get("ready").asBoolean }
        note("stage=field action=loaded")
        val sync = field.startsWith("sync_")
        val tools = field in setOf("qq_account_slot", "extract_version", "extract_global", "extract_cn")
        if (tools) {
            tap("tools")
        } else if (scope != Scope.GLOBAL || sync || field == "account_count") {
            tap("accounts")
            if (sync) tap("copy") else if (field != "account_count") {
                tap("detail")
                if (module.startsWith("BUILDER_BASE_")) tap("builder")
            }
        }
    }

    private fun visit(scope: Scope, module: String, storedKey: String) {
        if (revisionBase == 0) navigate(scope, module)
        val info = await("status")
        if (info.get("closed").asBoolean) tap("section")
        fun center() { await("center") { it.get("ok").asBoolean } }
        center()
        val kind = info.get("kind").asString
        val original = info.get("value").asString
        val startValue = snapshot.get(storedKey).asString
        val otherKey = when (scope) {
            Scope.GLOBAL -> null
            Scope.ACCOUNT -> field + "2"
            Scope.PROFILE -> field + "_c2"
        }
        val other = otherKey?.let { snapshot.get(it).asString }
        snap("before")
        if (field == "qq_authorization_slot") {
            check(info.get("disabled").asBoolean && original == "1")
            note("stage=field action=fixed savedToPlayer=false")
            return
        }
        check(!info.get("disabled").asBoolean)
        val direction = if (kind == "rank" && original == "1") 1 else -1
        val edited = when (kind) {
            "toggle" -> if (original == "true") "false" else "true"
            "rank" -> (original.toInt() + direction).toString()
            "option" -> ((original.toInt() + 1) % info.get("count").asInt).toString()
            "input" -> when {
                field == "account_count" -> "3"
                field == "delay_multiplier" -> "1.5"
                original == "2" -> "1"
                else -> "2"
            }
            else -> error("Unsupported field kind")
        }
        check(edited != original)
        fun change(value: String, undo: Boolean) {
            when (kind) {
                "toggle" -> tap("toggle")
                "rank" -> tap("move", if (undo) -direction else direction)
                "option" -> {
                    tap("option")
                    if (!undo) snap("choices")
                    tap("select", value.toInt())
                }
                "input" -> {
                    check(await("write", value).get("ok").asBoolean)
                    if (field == "account_count") tap("update")
                }
            }
            await("status") { it.get("value").asString == value }
            center()
        }
        change(edited, false)
        snap("changed")
        save(1)
        // The visible position is relative to one hero. The saved slot is global.
        val expected = when (kind) {
            "toggle" -> if (edited == "true") "1" else "0"
            "rank" -> (startValue.toInt() + direction).toString()
            else -> edited
        }
        check(snapshot.get(storedKey).asString == expected)
        check(otherKey == null || snapshot.get(otherKey).asString == other)
        change(original, true)
        save(2)
        center()
        snap("restored")
        check(snapshot.get(storedKey).asString == startValue)
        check(otherKey == null || snapshot.get(otherKey).asString == other)
        note("stage=field action=restored savedToPlayer=false count=" + (revision - revisionBase))
    }

    @Test fun singleField() {
        val args = InstrumentationRegistry.getArguments()
        val id = args.getString("diagnosticId")
        assumeTrue("Requires MCP diagnostic ID", id != null)
        require(UUID.fromString(id).toString() == id)
        require(args.getString("diagnosticCase") == "settings_field" && args.getString("battle") == "no")
        val context = runner.targetContext
        require(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        // A direct instrumentation sweep can reuse one isolated WebView for a
        // bounded group of profile fields. The single-key MCP contract is unchanged.
        val fields = requireNotNull(args.getString("settingKey")).split(',')
        require(fields.size in 1..24 && fields.distinct().size == fields.size)
        require(fields.all { it.matches(Regex("[a-z0-9_]{1,64}")) })
        batch = fields.size > 1
        field = fields.first()
        val module = SchemaRegistry.ALL_MODULES.single { it.settings.any { setting -> setting.key == field } }
        if (batch) require(module.scope == Scope.PROFILE && fields.all { key ->
            key != "no_builder_base" && module.settings.any { it.key == key }
        })
        val storedKey = field + when (module.scope) {
            Scope.PROFILE -> "_c1"
            Scope.ACCOUNT -> "1"
            Scope.GLOBAL -> ""
        }
        folder = File(context.cacheDir, "case-$id")
        check(folder.mkdir())
        safe()
        note("stage=start hostPid=" + Process.myPid())
        val values = JsonObject().apply {
            addProperty("account_count", "2")
            addProperty("account_profiles_version", "1")
            addProperty("batch_create_account", "0")
            addProperty("auto_start", "0")
            addProperty("isopen1", "0")
            addProperty("isopen2", "0")
            addProperty("email", "")
            addProperty("password", "")
            addProperty("main_base_enabled_c1", "1")
            addProperty("builder_base_enabled_c1", "1")
            if (field == "extract_global") addProperty("extract_version", "1")
        }
        snapshot = webConfigSnapshot(values)
        val baseline = snapshot.get(storedKey).asString
        check(webConfigSnapshot(snapshot).get(storedKey).asString == baseline)
        if (field in setOf("config_count", "email", "password", "account_profiles_version", "account_config", "no_builder_base")) {
            note("stage=field action=internal savedToPlayer=false")
        } else {
            check(Build.VERSION.SDK_INT >= 26)
            probe = runner.context.assets.open("field-probe.js").bufferedReader().use { it.readText() }
            ActivityScenario.launch(ComponentActivity::class.java).use { ui ->
                scenario = ui
                ui.onActivity { activity ->
                    activity.setContent {
                        SettingsWebPanel(
                            modifier = Modifier.fillMaxSize().systemBarsPadding(),
                            surface = "activity", request = ::request
                        )
                    }
                }
                try {
                    val initial = snapshot.deepCopy()
                    for (key in fields) {
                        field = key
                        index = 0
                        revisionBase = revision
                        if (batch) note("stage=field action=begin key=$key")
                        visit(module.scope, module.name, if (batch) key + "_c1" else storedKey)
                        // Catch collateral changes, including adjacent priorities and other profiles.
                        if (batch) {
                            check(revision == revisionBase + 2 && snapshot == initial)
                            note("stage=field action=verified key=$key")
                        }
                    }
                    field = fields.first()
                } catch (e: Exception) {
                    runCatching { snap("failed") }
                    throw e
                }
            }
        }
        safe()
        check(snapshot.get(storedKey).asString == baseline)
        note("stage=finished action=settings_field finished=true savedToPlayer=false")
    }
}
