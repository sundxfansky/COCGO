package com.coc.suncode.jar.code.universal

import android.os.SystemClock
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.core.util.basic.ServerShell
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.waitForPlay
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.code.universal.smalltools.runGame
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Tencent's full APK updater. Never send game coordinates to Android's installer. */
internal object CnGameUpdate {
    enum class Screen { CONFIRM, DOWNLOADING }

    private val pkg get() = GameVersion.CN.packageName
    private val directory get() = "/sdcard/Android/data/$pkg/files"
    private val namePattern = Regex("""[0-9]+_[0-9]+_([0-9]+\.[0-9]+\.[0-9]+)(?:\.[0-9]+)?_[0-9]+_[0-9]+_apkupdate\.apk""")

    fun detect(frame: CaptureResult): Screen? {
        if (frame.width != 1280 || frame.height != 720 || frame.pixelStride < 3) return null
        fun near(x: Int, y: Int, rgb: Int): Boolean {
            val offset = y * frame.rowStride + x * frame.pixelStride
            if (offset < 0 || offset + 2 >= frame.buffer.limit()) return false
            return (0..2).all { channel ->
                val actual = frame.buffer.get(offset + channel).toInt() and 255
                abs(actual - ((rgb shr (16 - channel * 8)) and 255)) <= 22
            }
        }
        // Frame, panel, progress track and both buttons must match the same screen.
        if (!near(304, 62, 0x5e5451) || !near(200, 130, 0xd0cbc5) ||
            !near(1040, 320, 0xd0cbc5) || !near(635, 605, 0xd0cbc5) ||
            !near(252, 470, 0x4b4a49) || !near(1024, 480, 0x363533) && !near(1024, 480, 0xd94aeb)
        ) return null
        return when {
            near(260, 610, 0xc2e26a) && near(995, 615, 0xb8de60) &&
                near(260, 646, 0x5ea624) && near(1030, 645, 0x61aa23) &&
                near(350, 470, 0xdea3e4) && near(910, 490, 0xb031c2) -> Screen.CONFIRM
            near(260, 610, 0xcbcbcb) && near(995, 615, 0xc5c5c5) &&
                near(260, 646, 0x828282) && near(1030, 645, 0x858585) -> Screen.DOWNLOADING
            else -> null
        }
    }

    internal fun newer(name: String, installed: String): Boolean {
        val version = namePattern.matchEntire(name)?.groupValues?.get(1) ?: return false
        val old = installed.split('.')
        for ((index, part) in version.split('.').withIndex()) {
            val before = old.getOrNull(index)?.toIntOrNull() ?: return false
            val after = part.toIntOrNull() ?: return false
            if (before != after) return after > before
        }
        return false
    }

    private suspend fun version(): String = ServerShell.exec(
        "dumpsys package $pkg | grep -m1 'versionName='"
    ).out.first().substringAfter("versionName=", "").trim().also { check(it.isNotBlank()) { "无法读取国服版本" } }

    // The game can hand off to Android before the script starts or while it is paused.
    suspend fun pendingInstall(): Boolean {
        val top = ServerShell.exec("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'").out.firstOrNull().orEmpty()
        if (!top.contains("com.google.android.packageinstaller/") &&
            !top.contains("com.android.packageinstaller/")) return false
        val current = version()
        return ServerShell.exec("cd $directory && ls *_apkupdate.apk 2>/dev/null").out.any { newer(it, current) }
    }

    suspend fun finish(): Boolean = try {
        try {
            update()
            true
        } finally {
            GlobalVars.isInstallingGame = false
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        ShowMessage("国服更新失败，辅助已暂停：${error.message}", isChecking = false)
        false
    }

    private suspend fun makeRoom(size: Long) {
        // Only request eviction of the game's cache, never its data or other apps' files.
        val available = ServerShell.exec("df -k /data | tail -1").out.first().trim()
            .split(Regex("\\s+")).getOrNull(3)?.toLongOrNull() ?: return
        if (available * 1024 >= size + 400L * 1024 * 1024) return
        if (ServerShell.exec("pm help").out.none { it.contains("clear [--user USER_ID] [--cache-only] PACKAGE") }) return
        ShowMessage.record("国服安装空间紧张，仅释放游戏缓存")
        val result = ServerShell.exec("pm clear --cache-only --user current $pkg")
        if (!result.isSuccess) ShowMessage.record("系统未能释放国服游戏缓存")
    }

    private suspend fun update() {
        val before = version()
        val deadline = SystemClock.elapsedRealtime() + 45 * 60_000L
        var confirmations = 0
        var nextTap = 0L
        var lastProgress = -1
        var stable: String? = null
        var attempts = 0
        var installedFile: String? = null
        ShowMessage.record("检测到国服更新，当前版本 $before")
        while (true) {
            waitForPlay()
            check(InGamesVars.currentGameVersion == GameVersion.CN) { "游戏版本已切换" }
            val now = SystemClock.elapsedRealtime()
            check(now < deadline) { "下载超时" }
            if (version() != before) break
            // The .mottd file is sparse and reports the final length from the very first block.
            val files = ServerShell.exec(
                "cd $directory && stat -c '%n %s %b %Y' *_apkupdate.apk* 2>/dev/null"
            ).out.map { it.split(' ') }.filter { it.size == 4 && newer(it[0].removeSuffix(".mottd"), before) }
            val partial = files.firstOrNull { it[0].endsWith(".mottd") }
            val ready = files.singleOrNull { it[0].endsWith(".apk") }
            val marker = ready?.joinToString()
            if (ready != null && partial == null && marker == stable) {
                val size = ready[1].toLong()
                check(size > 0 && attempts++ < 2) { "安装后版本未变化" }
                val path = "$directory/${ready[0]}"
                if (attempts == 1) makeRoom(size)
                waitForPlay()
                installedFile = path
                GlobalVars.isInstallingGame = true
                ShowMessage("国服下载完成，正在安装新版游戏", isChecking = false)
                // Stream the finished file through the host worker. Android enforces the package,
                // existing signer and downgrade checks; never uninstall or clear application data.
                // A FUSE file descriptor cannot always cross Binder. Give pm a pipe instead.
                val result = ServerShell.exec(
                    "test -f '$path' && ! test -L '$path' && cat '$path' | pm install -r --pkg $pkg -S $size"
                )
                if (!result.isSuccess && version() == before) {
                    val detail = result.out.joinToString(" ").take(200)
                    if (attempts >= 2 || !detail.contains("Failed transaction")) error(detail)
                    ShowMessage.record("系统安装服务暂不可用，重试一次")
                }
                delay(1500)
            } else if (partial != null) {
                val percent = (partial[2].toLong() * 51200 / partial[1].toLong().coerceAtLeast(1)).coerceAtMost(99).toInt()
                if (lastProgress < 0 || percent >= lastProgress + 5) {
                    ShowMessage.record("国服更新下载中，已写入约 $percent%")
                    lastProgress = percent
                }
            }
            stable = marker
            if (ready == null && now >= nextTap && (partial == null || now >= nextTap + 15_000) && isGameAtFront()) {
                nextTap = now + 2_000
                val frame = ScreenCaptureManager.capture(false) as? CaptureResult
                if (frame != null && detect(frame) == Screen.CONFIRM) {
                    check(++confirmations <= 3) { "下载未启动" }
                    TouchActions.tap(380, 620, isJitter = false)
                    ShowMessage.record("已确认国服更新下载")
                    nextTap = now + 15_000
                }
            }
            delay(2000)
        }
        val after = version()
        check(after != before) { "未确认版本变更" }
        ShowMessage("国服已更新至 $after，正在重新启动游戏", isChecking = false)
        runGame()
        // Only discard the updater's duplicate if it matches the installed base APK byte for byte.
        installedFile?.let { path ->
            try {
                ServerShell.exec(
                    "base=\$(pm path $pkg | head -1 | cut -d: -f2); " +
                        "cmp -s '$path' \"\$base\" && unlink '$path'"
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ShowMessage.record("国服已更新，安装缓存保留：${error.message}")
            }
        }
    }
}
