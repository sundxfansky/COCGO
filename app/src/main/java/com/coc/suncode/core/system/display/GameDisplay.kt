package com.coc.suncode.core.system.display

import android.content.Context
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.util.basic.ServerShell
import com.coc.suncode.core.util.basic.ShowMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 'wm size' is expressed in the display's natural orientation, even in a landscape game. */
internal data class DisplayState(
    val physicalSize: String,
    val physicalDensity: String,
    val size: String?,
    val density: String?
) {
    val targetSize: String
        get() = if (physicalSize.substringBefore('x').toInt() > physicalSize.substringAfter('x').toInt())
            "1280x720" else "720x1280"
    val ready get() = (size ?: physicalSize) == targetSize && (density ?: physicalDensity) == TARGET_DENSITY

    companion object {
        const val TARGET_DENSITY = "300"
        fun parse(output: String): DisplayState {
            // Reject malformed or ambiguous output before changing a system-wide setting.
            fun read(label: String, pattern: String): String? {
                val lines = output.lineSequence().map { it.trim() }.filter { it.startsWith("$label:") }.toList()
                if (lines.isEmpty()) return null
                val value = lines.singleOrNull()?.substringAfter(':')?.trim()
                check(value != null && value.matches(Regex(pattern))) { "无法确认设备显示参数：$label" }
                return value
            }
            val size = "[1-9][0-9]{1,4}x[1-9][0-9]{1,4}"
            val dpi = "[1-9][0-9]{1,3}"
            return DisplayState(
                checkNotNull(read("Physical size", size)) { "未读取到屏幕分辨率" },
                checkNotNull(read("Physical density", dpi)) { "未读取到屏幕密度" },
                read("Override size", size), read("Override density", dpi)
            )
        }
    }
}

/** The journal records the raw, validated wm output before the first write. */
internal class DisplaySession(
    private val shell: suspend (String) -> String,
    private val readJournal: () -> String?,
    private val writeJournal: (String?) -> Unit
) {
    private suspend fun read() = shell("wm size && wm density")

    suspend fun prepare(): Boolean {
        restore()
        val snapshot = read()
        val before = DisplayState.parse(snapshot)
        if (before.ready) return false
        writeJournal(snapshot)
        if ((before.size ?: before.physicalSize) != before.targetSize) shell("wm size ${before.targetSize}")
        if ((before.density ?: before.physicalDensity) != DisplayState.TARGET_DENSITY) {
            shell("wm density ${DisplayState.TARGET_DENSITY}")
        }
        check(DisplayState.parse(read()).ready) { "分辨率或 DPI 调整未生效，已取消启动" }
        return true
    }

    suspend fun restore(): Boolean {
        val before = readJournal()?.let(DisplayState::parse) ?: return false
        val now = DisplayState.parse(read())
        // Preserve later manual changes, and reset only overrides created by this session.
        // Android omits the override line if our target equals the physical default.
        val size = (before.size ?: before.physicalSize) != before.targetSize &&
            (now.size ?: now.physicalSize) == before.targetSize
        val density = (before.density ?: before.physicalDensity) != DisplayState.TARGET_DENSITY &&
            (now.density ?: now.physicalDensity) == DisplayState.TARGET_DENSITY
        if (size) shell("wm size ${before.size ?: "reset"}")
        if (density) shell("wm density ${before.density ?: "reset"}")
        if (size || density) {
            val after = DisplayState.parse(read())
            check((!size || after.size == before.size) && (!density || after.density == before.density)) {
                "原显示设置尚未恢复，将在下次启动时重试"
            }
        }
        writeJournal(null)
        return true
    }
}

/** One owner for playback, quick switching, normal exit and recovery after process death. */
internal object GameDisplay {
    private val mutex = Mutex()
    private var active = false

    private fun session(context: Context): DisplaySession {
        val prefs = context.getSharedPreferences("display_recovery", Context.MODE_PRIVATE)
        return DisplaySession(
            shell = { command ->
                val result = ServerShell.exec(command)
                check(result.isSuccess) { "Root 无法执行 $command" }
                result.out.joinToString("\n")
            },
            readJournal = { prefs.getString("previous", null) },
            writeJournal = { check(prefs.edit().putString("previous", it).commit()) { "无法保存显示恢复记录" } }
        )
    }

    suspend fun restore(context: Context, force: Boolean = false) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (active && !force) return@withLock
            try {
                if (session(context).restore()) ShowMessage.record("已恢复原分辨率和 DPI")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ShowMessage.record("恢复显示设置失败，下次启动将重试：${error.message}", throwable = error)
            } finally {
                active = false
            }
        }
    }

    suspend fun <T> duringGame(context: Context, block: suspend () -> T): T {
        if (GlobalVars.configStates["auto_adjust_display"]?.value != "1") return block()
        val app = context.applicationContext
        var owned = false
        try {
            val changed = withContext(Dispatchers.IO) {
                mutex.withLock {
                    check(!active) { "显示设置正在使用中" }
                    active = true
                    owned = true
                    session(app).prepare()
                }
            }
            if (changed) {
                ShowMessage.record("已调整游戏显示为 1280×720，300 DPI")
                delay(700)
            }
            return block()
        } finally {
            if (owned) withContext(NonCancellable) { restore(app, force = true) }
        }
    }
}
