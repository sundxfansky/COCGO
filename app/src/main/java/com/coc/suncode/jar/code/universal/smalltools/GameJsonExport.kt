package com.coc.suncode.jar.code.universal.smalltools

import android.graphics.Point
import android.os.Build
import android.os.Environment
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
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.jar.code.universal.enterMainScreen
import com.coc.suncode.jar.code.universal.isInHomePage
import com.coc.suncode.jar.code.universal.recognizer.findButtonByText
import com.coc.suncode.jar.ui.schema.Schema
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.GsonBuilder
import com.google.gson.Strictness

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
    if (!openGameExportSettings(version)) {
        ShowMessage("未找到游戏设置入口")
        return finish()
    }

    // Settings order varies by version. A guessed position can toggle unrelated options.
    val copyButton = findExportButton(version) ?: run {
        ShowMessage("未识别到复制按钮，已取消本次导出")
        return finish()
    }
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

private suspend fun openGameExportSettings(version: GameVersion): Boolean {
    val tabbed = version == GameVersion.CN && findMultiColorsUntil(
        schemas = listOf(MyColors.MainBaseWorker6, MyColors.MainBaseBuildingUpgradeEntryGlobal), duration = 350
    ) != null
    if (tabbed) {
        TouchActions.tap(70, 80, delayTime = 500)
        if (findMultiColorsUntil(schemas = listOf(VillageControls.profileTabs), duration = 1200) == null) return false
        TouchActions.tap(1010, 60, delayTime = 450)
        val more = findMultiColorsUntil(schemas = listOf(VillageControls.moreSettings), duration = 1200) ?: return false
        TouchActions.tap(more.x + 82, more.y + 12, delayTime = 450)
        return true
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
        return false
    } else {
        TouchActions.tap(1010, 60, delayTime = 400)
    }
    if (version == GameVersion.CN) TouchActions.tap(630, 610, delayTime = 400)
    else TouchActions.tap(640, 635, delayTime = 400)
    return true
}

private suspend fun findExportButton(version: GameVersion): Point? {
    val label = if (version == GameVersion.CN) "复制" else "Copy"
    repeat(5) {
        if (!isGameAtFront()) return null
        TouchActions.swipe(630, 560, 630, 155, delayTime = 350)
        delayWithMultiplier(600)
        findButtonByText(780, 160, 1090, 620, label)?.let { return it }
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
