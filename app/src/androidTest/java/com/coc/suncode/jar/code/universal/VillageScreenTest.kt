package com.coc.suncode.jar.code.universal

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.data.websocket.ServerActions
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.jar.code.colorschema.ColorSchema
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.buildings.upgrade.instantBuildPrompt
import com.coc.suncode.jar.code.universal.buildings.upgrade.instantBuildQuote
import com.coc.suncode.jar.code.colorschema.VillageControls
import com.coc.suncode.jar.code.mainbase.attack.isArmyEditor
import com.coc.suncode.jar.code.mainbase.attack.mainArmyEntry
import com.coc.suncode.jar.code.universal.buildings.WorkerAndResearch
import com.coc.suncode.jar.code.universal.buildings.walls.resourceLevels
import com.coc.suncode.jar.code.universal.recognizer.villageResources
import com.coc.suncode.jar.code.universal.buildings.detectBuildingListOnFrame
import com.coc.suncode.jar.code.universal.buildings.readResearchRows
import com.coc.suncode.jar.code.universal.buildings.researchCandidate
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.ocr.PpOcrEngine
import com.coc.suncode.jar.code.universal.smalltools.baseOnFrame
import com.coc.suncode.jar.code.universal.smalltools.connectionPrompt
import com.coc.suncode.jar.code.universal.recognizer.TextRecognizer
import com.coc.suncode.jar.code.universal.recognizer.findButtonByText
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer

/** Instrumented read-only probe. The driver supplies either private frames or the foreground game. */
@RunWith(AndroidJUnit4::class)
class VillageScreenTest {
    @Test fun observeFrames() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val keys = args.getString("frames")
        assumeTrue("No private test images requested", !keys.isNullOrBlank())
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val folder = args.getString("framesDir") ?: "base-replay"
        require(folder.matches(Regex("base-replay|qa-scenes-[a-f0-9-]{36}")))
        val list = requireNotNull(keys).split(",")
        require(list.size <= 90 && list.all { it.matches(Regex("[A-Za-z0-9_-]{1,48}")) })
        val version = InGamesVars.currentGameVersion
        val visible = ShowMessage.isLogWindowVisible()
        val playing = GlobalVars.isPlaying.value
        check(!playing && GlobalVars.pluginUI == null && BotRuntime.job == null && GlobalVars.serverActions == null)
        // The production foreground guard uses the host's private Root transport.
        val backend = if (list.any { it.startsWith("live_") }) ServerActions() else null
        try {
            if (backend != null) {
                check(backend.awaitReady())
                GlobalVars.serverActions = backend
            }
            ShowMessage.init(context)
            ShowMessage.setLogOverlayVisible(true)
            InGamesVars.currentGameVersion = GameVersion.CN
            ScreenCaptureManager.init(context)
            PpOcrEngine.initialize(context)
            // The native color matcher shares the pause gate with the runner. No service is started.
            GlobalVars.isPlaying.value = true
            for (name in list) {
                val live = name.startsWith("live_")
                val start = SystemClock.elapsedRealtime()
                if (live) check(isGameAtFront())
                val bitmap = requireNotNull(if (live) ScreenCaptureManager.capture() as? Bitmap else
                    BitmapFactory.decodeFile(File(context.cacheDir, "$folder/$name.png").path)) { name }
                try {
                    require(bitmap.width == 1280 && bitmap.height == 720) { "Check rotation first" }
                    val bytes = ByteBuffer.allocateDirect(bitmap.byteCount)
                    bitmap.copyPixelsToBuffer(bytes)
                    bytes.rewind()
                    val frame = ScreenCaptureManager.CaptureResult(bytes, bitmap.width, bitmap.height, 4, bitmap.rowBytes)
                    suspend fun match(schema: ColorSchema) = findMultiColors(schema, byteBuffer = frame, increment = 1)
                    val home = isHomeFrame(frame)
                    val base = baseOnFrame(frame)
                    val scene = villageScreen(frame)
                    val notice = connectionPrompt(frame)
                    val flags = listOf(
                        "main" to MyColors.MainBaseWorker6, "builder" to MyColors.NewBuilderBaseWorker,
                        "darkElixir" to MyColors.DarkElixirIcon,
                        "hammer" to MyColors.MainBaseBuildingUpgradeEntryGlobal, "attack" to VillageControls.battleEntry,
                        "panel" to MyColors.NewUpgradeList, "confirm" to MyColors.GreenConfirm,
                        "research1" to MyColors.ResearchIcon, "research2" to MyColors.ResearchIcon2,
                        "white" to MyColors.WhiteNumberColor, "train" to MyColors.AttackInTrainingPage,
                        "trainButton" to MyColors.TrainTroops, "now" to MyColors.AttackNow, "now2" to MyColors.AttackNow2,
                        "trainAlt" to MyColors.TrainTroops2, "trainGlobal" to MyColors.TrainTroopsGlobal,
                        "builderExit" to MyColors.ExitBattleButton, "mainReturn" to MyColors.MainBackToCamp,
                        "battleEnd" to MyColors.EndBattle, "battleEnd2" to MyColors.EndBattle2,
                        "battleSkill" to MyColors.TroopsWithSkills, "battleNoSkill" to MyColors.TroopsWithOutSkills,
                        "battleReturn" to MyColors.BuilderBackToCamp, "cancelSearch" to MyColors.CancelAttackSearch,
                        "middle" to MyColors.MiddleGreenButton, "profile" to VillageControls.profileTabs,
                        "settings" to VillageControls.moreSettings, "training" to VillageControls.editArmy,
                        "dark" to VillageControls.darkDialog, "toMain" to VillageControls.sailToMain,
                        "toBuilder" to VillageControls.sailToBuilder, "settled" to VillageControls.sailToBuilderSettled
                    ).filter { match(it.second) != null }.joinToString(",") { it.first }
                    // Restrict OCR and logs to the two numeric counters. Never log user-supplied text.
                    fun counter(left: Int, top: Int, right: Int, bottom: Int): String {
                        val text = PpOcrEngine.recognizeRegion(bitmap, left, top, right, bottom).text
                        val info = WorkerAndResearch.parseWorkerInfo(text)
                        return "${info.available}/${info.total}"
                    }
                    val workers = if (base != null) counter(1134, 541, 1194, 569) else "-"
                    val lab = if (base != null) WorkerAndResearch.readLabCounter { x, y, right, bottom ->
                        TextRecognizer.readLine(frame, x, y, right, bottom)
                    }?.let { "${it.available}/${it.total}" } ?: "unknown" else "-"
                    if (args.getString("digits") == "true" && base != null) {
                        val samples = listOf(1199, 1201, 1204, 1206, 1208).flatMap { left ->
                            listOf(541, 543, 544).flatMap { top ->
                                listOf(566, 569, 571).map { bottom ->
                                    val result = PpOcrEngine.recognizeRegion(bitmap, left, top, 2460 - left, bottom)
                                    "${left}_${top}_$bottom=" + result.text.take(8).map {
                                        if (it in "0123456789/／Il|oO") it else '_'
                                    }.joinToString("")
                                }
                            }
                        }
                        runner.sendStatus(2, Bundle().apply { putString("digits", name + " " + samples.joinToString(" ")) })
                    }
                    val elapsed = SystemClock.elapsedRealtime() - start
                    val copy = if (live && name == "live_copy") {
                        findButtonByText(780, 160, 1090, 620, "复制")?.let { "${it.x},${it.y}" } ?: "missing"
                    } else "-"
                    val entry = mainArmyEntry(frame, true)
                    val search = mainArmyEntry(frame, false)
                    val editor = isArmyEditor(frame)
                    if (scene != VillageScreen.MAIN) check(entry == null && search == null)
                    if (scene != VillageScreen.UNKNOWN) check(!editor)
                    if (args.getString("excludeGemControls") == "true") {
                        check(!live && instantBuildQuote(frame) == null && instantBuildPrompt(frame) == null) {
                            "Unexpected gem control in negative frame $name"
                        }
                        runner.sendStatus(2, Bundle().apply { putString("noGem", name) })
                    }
                    if (args.getString("recoveryPlan") == "true") {
                        check(!live)
                        val close = overlayPopup(frame, scene)
                        val oldPopup = legacyPopup(frame, main = true, daily = true, builder = true)
                        val disabledPopup = legacyPopup(frame, main = false, daily = false, builder = false)
                        check(oldPopup == null && disabledPopup == null) { "Unexpected legacy match at $name" }
                        check(close == null || scene.canDismiss && close.points.size == 1)
                        val single = close?.points?.single()
                        val coordinates = single?.let { "${it.x},${it.y}" } ?: "-"
                        var stable = 0
                        var switched = 0
                        if (close != null) {
                            check(applyPopup(close, { true }, { close }) { stable++ } == 1)
                            check(applyPopup(close, { true }, { null }) { switched++ } == 0)
                            val moved = close.copy(points = listOf(close.points.single().let { it.copy(x = it.x - 1) }))
                            check(applyPopup(close, { true }, { moved }) { switched++ } == 0)
                            check(applyPopup(close, { false }, { close }) { switched++ } == 0)
                        }
                        check(switched == 0)
                        val text = "id=$name scene=$scene action=${close?.action ?: "wait"} point=$coordinates " +
                            "stable=$stable changed=$switched legacy=none touches=0"
                        runner.sendStatus(2, Bundle().apply { putString("recoveryPlan", text) })
                    }
                    val army = entry?.let { "${it.x},${it.y}" } ?: "-"
                    val message = "VillageQA id=$name home=$home base=$base scene=$scene prompt=$notice flags=$flags workers=$workers lab=$lab copy=$copy army=$army search=${search != null} editor=$editor elapsedMs=$elapsed"
                    ShowMessage.record(message)
                    runner.sendStatus(2, Bundle().apply { putString("observation", message) })
                    if (args.getString("resources") == "true") {
                        val levels = base?.let { resourceLevels(frame, it) }
                        val resources = villageResources(frame)
                        if (!scene.home) check(resources == null && levels == null)
                        runner.sendStatus(2, Bundle().apply { putString("bars", "$name $levels $resources") })
                    }

                    if (args.getString("researchRows") == "true") {
                        val world = panelBase(frame)
                        val items = world?.let { readResearchRows(frame, it) }.orEmpty()
                        if (scene != VillageScreen.RESEARCH) check(items.isEmpty())
                        check(researchCandidate(items, emptyList()) { true } == null)
                        val first = researchCandidate(items, items.map { it.name }) { true }
                        val short = items.joinToString(",") { "${it.name}:${it.top}:${it.price}:${it.level}" }
                        runner.sendStatus(2, Bundle().apply { putString("researchRows", "$name $world $short first=${first?.name}") })
                    }
                    if (args.getString("rows") == "true") {
                        val rows = arrayListOf<String>()
                        val found = detectBuildingListOnFrame(frame, true) { y, price -> rows += "$y-$price" }
                        val short = found.buildings.joinToString(",") { "${it.y}" }
                        runner.sendStatus(2, Bundle().apply { putString("rows", "$name ${rows.joinToString(",")} accepted=$short") })
                        if (scene != VillageScreen.BUILDINGS) check(found.buildings.isEmpty())
                    }
                    check(home == scene.home) { "Inconsistent home and scene for $name" }
                    if (scene.home && scene.base != null) check(base == scene.base)
                    if (scene == VillageScreen.DIALOG) check(!home)
                    args.getString("expected")?.split(",")?.let { expected ->
                        check(expected.size == list.size)
                        check(scene.name == expected[list.indexOf(name)]) { "Unexpected scene $scene at $name" }
                    }
                    check(BotRuntime.job == null && GlobalVars.pluginUI == null)
                    if (live) check(isGameAtFront())
                } finally {
                    bitmap.recycle()
                }
            }
            GlobalVars.isPlaying.value = false
            // Leave time for the project's read-only MCP device_logs request.
            delay(args.getString("readLogsMs")?.toLongOrNull()?.coerceIn(0L, 60_000L) ?: 0L)
        } finally {
            GlobalVars.isPlaying.value = playing
            GlobalVars.serverActions = null
            backend?.close()
            InGamesVars.currentGameVersion = version
            ShowMessage.setLogOverlayVisible(visible)
        }
    }
}
