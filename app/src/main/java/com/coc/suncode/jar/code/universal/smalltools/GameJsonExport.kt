package com.coc.suncode.jar.code.universal.smalltools

import android.graphics.Point
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.data.cloud.CloudSyncManager
import com.coc.suncode.core.util.basic.ClipboardHelper
import com.coc.suncode.core.util.basic.ClipboardText
import com.coc.suncode.core.util.basic.RunShell
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.delayWithMultiplier
import com.coc.suncode.core.util.fileactions.FileHelper
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.colorschema.VillageControls
import com.coc.suncode.jar.code.universal.GameVersion
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.jar.code.universal.enterMainScreen
import com.coc.suncode.jar.code.universal.isInHomePage
import com.coc.suncode.jar.code.universal.recognizer.findButtonByText
import com.coc.suncode.jar.ui.schema.Schema
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.GsonBuilder
import com.google.gson.Strictness
import kotlinx.coroutines.delay

private const val TOWN_HALL_ID = 1000001
private val gameJsonParser = GsonBuilder().setStrictness(Strictness.STRICT).create()

/** Refreshes after a switch or once per day when enabled for ordinary logins. */
suspend fun exportGameJson(): Boolean = exportGameJson(afterSwitch = false)

// The playback loop only needs a usable village screen. Quick switch must also report stale data.
internal suspend fun exportGameJson(afterSwitch: Boolean, requireSnapshot: Boolean = false): Boolean {
    suspend fun finish(saved: Boolean = false): Boolean {
        val home = closeGameExportSettings(recoverGame = !requireSnapshot)
        return home && (saved || !requireSnapshot)
    }
    if (!afterSwitch && !getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.EXPORT_GAME_JSON.key)) return true
    val supported = try {
        ClipboardHelper.isAvailable()
    } catch (_: NoClassDefFoundError) {
        false
    }
    if (!supported) {
        ShowMessage("导出游戏 JSON 需要更新宿主 APK")
        return !requireSnapshot
    }
    val version = InGamesVars.currentGameVersion
    val account = InGamesVars.currentAccountNumber
    if (version == GameVersion.PRIVATE || account !in 1..10_000) return !requireSnapshot
    val key = StorageKeys.withAccountNumber("${StorageKeys.GAME_JSON_EXPORT}_${version.id}_", account)
    if (!afterSwitch && !checkMemoryFile(key, 1440)) return true
    if (!isGameAtFront() || !enterMainBase()) return false

    val previous = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) ClipboardHelper.readClipboard()?.text else null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O && !enterMainScreen()) return false
    ShowMessage("账号$account，正在导出游戏数据")
    val layout = openGameExportSettings(version)
    if (layout == null) {
        ShowMessage("未找到游戏设置入口")
        return finish()
    }

    // Settings order varies by version. A guessed position can toggle unrelated options.
    val copyButton = findExportButton(version, layout) ?: run {
        ShowMessage("未识别到复制按钮，已取消本次导出")
        return finish()
    }
    if (!isGameAtFront() || (layout == ExportLayout.TABBED && !onExportList())) return finish()
    val copyStartedAt = System.currentTimeMillis()
    TouchActions.tap(copyButton.x, copyButton.y, delayTime = 650)
    val clipboard = ClipboardHelper.readClipboard()
    val export = freshGameJson(clipboard, copyStartedAt, previous)
    var saved = false
    if (export != null) {
        val region = version.name.lowercase()
        val path = "${Environment.getExternalStorageDirectory().path}/sunFiles/exports/game-$region-$account.json"
        export.addProperty("gamePackage", version.packageName)
        val timestamp = exportTimestamp(export) ?: (copyStartedAt / 1000).also {
            export.addProperty("timestamp", it)
        }
        val savedTimestamp = try {
            FileHelper.readJson(path)?.let(::exportTimestamp)
        } catch (_: JsonParseException) {
            null
        }
        if (savedTimestamp != null && timestamp <= savedTimestamp) {
            saved = true
            ShowMessage("账号$account，已有同一时间或更新的村庄数据")
        } else if (FileHelper.writeJson(path, export.toString())) {
            saved = true
            try {
                CloudSyncManager.queueVillageExport(region, account)
            } catch (_: NoSuchMethodError) {
                // Older hosts can still save the export locally.
            }
            writeMemory(key, (System.currentTimeMillis() / 60_000).toString())
            ShowMessage("游戏数据已导出到 $path")
        } else {
            ShowMessage("账号$account，游戏数据写入失败")
        }
    } else {
        ShowMessage("账号$account，未读取到本次复制的游戏 JSON")
    }
    return finish(saved)
}

private suspend fun closeGameExportSettings(recoverGame: Boolean): Boolean {
    // Android Back closes nested game settings, whose close buttons vary by version.
    for (attempt in 1..3) {
        if (isInHomePage()) return true
        if (!isGameAtFront()) break
        RunShell.runNoOutput("input keyevent KEYCODE_BACK")
        delayWithMultiplier(350)
    }
    return if (recoverGame) enterMainScreen() else isGameAtFront() && isInHomePage()
}

internal enum class ExportLayout { CLASSIC, TABBED }

private suspend fun onExportList(): Boolean {
    val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return false
    return villageScreen(frame) == VillageScreen.MORE_SETTINGS
}

private suspend fun awaitExportPage(vararg pages: VillageScreen): VillageScreen? {
    val deadline = SystemClock.elapsedRealtime() + 2500L
    while (SystemClock.elapsedRealtime() < deadline) {
        if (!isGameAtFront()) return null
        val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult
        val page = frame?.let { villageScreen(it) }
        if (page != null && page in pages) {
            ShowMessage.record("VillageCheck stage=export screen=$page")
            return page
        }
        if (page == VillageScreen.DIALOG) return null
        delay(150)
    }
    return null
}

internal suspend fun openGameExportSettings(version: GameVersion): ExportLayout? {
    if (!isGameAtFront()) return null
    val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: return null
    val home = villageScreen(frame)
    if (!home.home || home == VillageScreen.BUILDER) return null
    val tabbed = version == GameVersion.CN &&
        listOf(MyColors.MainBaseWorker6, MyColors.MainBaseBuildingUpgradeEntryGlobal).any {
            findMultiColors(it, byteBuffer = frame, increment = 1) != null
        }
    if (tabbed) {
        TouchActions.tap(70, 80, isJitter = false, delayTime = 500)
        // The game can remember either the profile tab or settings from the previous visit.
        var page = awaitExportPage(VillageScreen.PROFILE, VillageScreen.SETTINGS, VillageScreen.MORE_SETTINGS)
            ?: return null
        if (page == VillageScreen.PROFILE && isGameAtFront()) {
            TouchActions.tap(1010, 60, isJitter = false, delayTime = 450)
            page = awaitExportPage(VillageScreen.SETTINGS, VillageScreen.MORE_SETTINGS) ?: return null
        }
        if (page == VillageScreen.SETTINGS) {
            val more = findMultiColors(VillageControls.moreSettings, increment = 1) ?: return null
            if (!isGameAtFront()) return null
            TouchActions.tap(more.x + 82, more.y + 12, isJitter = false, delayTime = 450)
            page = awaitExportPage(VillageScreen.MORE_SETTINGS) ?: return null
        }
        return ExportLayout.TABBED.takeIf { page == VillageScreen.MORE_SETTINGS }
    }
    if (version == GameVersion.CN) {
        TouchActions.tap(1230, 450)
    } else {
        TouchActions.tap(70, 80)
    }
    val settings = findMultiColorsUntil(schemas = listOf(MyColors.GameSettings), duration = 700, increment = 1)
    if (settings != null) {
        TouchActions.tap(settings.x, settings.y, delayTime = 400)
    } else if (version == GameVersion.CN) {
        return null
    } else {
        TouchActions.tap(1010, 60, delayTime = 400)
    }
    if (version == GameVersion.CN) TouchActions.tap(630, 610, delayTime = 400)
    else TouchActions.tap(640, 635, delayTime = 400)
    return ExportLayout.CLASSIC
}

internal suspend fun findExportButton(version: GameVersion, layout: ExportLayout): Point? {
    val label = if (version == GameVersion.CN) "复制" else "Copy"
    repeat(6) { index ->
        if (!isGameAtFront() || (layout == ExportLayout.TABBED && !onExportList())) return null
        findButtonByText(780, 160, 1090, 620, label)?.let {
            ShowMessage.record("VillageCheck stage=export action=located scrolls=$index x=${it.x} y=${it.y}")
            return it
        }
        if (index == 5 || !isGameAtFront() || (layout == ExportLayout.TABBED && !onExportList())) return null
        TouchActions.swipe(630, 560, 630, 155, delayTime = 350)
        delayWithMultiplier(600)
    }
    return null
}

internal fun freshGameJson(clipboard: ClipboardText?, copyStartedAt: Long, previous: String?): JsonObject? {
    if (clipboard == null) return null
    val timestamp = clipboard.timestampMillis
    val fresh = if (timestamp != null) timestamp >= copyStartedAt else clipboard.text != previous
    if (!fresh) return null
    return try {
        val parsed = gameJsonParser.fromJson(clipboard.text, JsonObject::class.java) ?: return null
        val buildings = parsed.get("buildings")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        // Require a genuine game export before replacing a previously saved snapshot.
        parsed.takeIf {
            buildings.any { entry ->
                if (!entry.isJsonObject) return@any false
                val building = entry.asJsonObject
                positiveInteger(building, "data") == TOWN_HALL_ID && positiveInteger(building, "lvl") != null
            }
        }
    } catch (_: JsonParseException) {
        null
    }
}

private fun positiveInteger(json: JsonObject, key: String): Int? =
    json.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()?.takeIf { it > 0 }

private fun exportTimestamp(json: JsonObject): Long? =
    json.get("timestamp")?.takeIf { it.isJsonPrimitive }?.asString?.toLongOrNull()
        ?.takeIf { it in 1_420_070_400L..4_102_444_800L }
