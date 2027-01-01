package com.coc.suncode.jar.code.universal

import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.data.websocket.ServerActions
import com.coc.suncode.core.system.input.RootTouchClient
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.universal.ocr.PpOcrEngine
import com.coc.suncode.jar.code.universal.smalltools.ConnectionPrompt
import com.coc.suncode.jar.code.universal.smalltools.checkReconnections
import com.coc.suncode.jar.code.universal.smalltools.connectionPrompt
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.code.universal.smalltools.enterMainBase
import com.coc.suncode.jar.code.universal.smalltools.enterBuilderBase
import com.coc.suncode.jar.code.universal.smalltools.openGameExportSettings
import com.coc.suncode.jar.code.universal.smalltools.findExportButton
import com.coc.suncode.jar.code.universal.smalltools.ExportLayout
import com.coc.suncode.jar.code.universal.buildings.detectBuildingList
import com.coc.suncode.jar.code.universal.buildings.iterateBuilderBaseBuildingUpgradeList
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.WorkerAndResearch
import com.coc.suncode.jar.code.universal.buildings.PanelAccess
import com.coc.suncode.jar.code.universal.buildings.inspectSideResearch
import com.coc.suncode.jar.ui.schema.details.BuilderBaseTroops
import com.coc.suncode.jar.ui.schema.details.MainBaseTroopsAndSpells
import com.coc.suncode.jar.code.universal.buildings.walls.readResourceLevels
import com.coc.suncode.jar.code.universal.buildings.workerCanBuild
import com.coc.suncode.jar.code.universal.recognizer.recognizeResourcesOrNull
import com.coc.suncode.jar.ui.schema.ConfigManager
import com.coc.suncode.jar.ui.schema.Schema
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit opt-in only. No account switching, bot loop, tutorial or battle actions are involved. */
@RunWith(AndroidJUnit4::class)
class VillageRecoveryTest {
    // Explicit, foreground-only opt-in. Never load a real account or start the play loop.
    @Test fun navigateOrReadCounters() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val target = args.getString("villageStep")
        assumeTrue("Requires a known CN village", target in setOf("Main", "Builder", "counters", "dismiss", "exportLocator",
            "readPanel", "closeSettings", "scanPanel", "planner", "openBuildings", "openResearch", "resumeMain", "otherVersion"))
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        check(GlobalVars.pluginUI == null && GlobalVars.serverActions == null && !GlobalVars.isPlaying.value)
        check(BotRuntime.job == null)
        val version = InGamesVars.currentGameVersion
        val visible = ShowMessage.isLogWindowVisible()
        val actions = ServerActions()
        val previous = GlobalVars.configStates.toMap()
        try {
            ShowMessage.init(context)
            ScreenCaptureManager.init(context)
            PpOcrEngine.initialize(context)
            ShowMessage.setLogOverlayVisible(true)
            check(actions.awaitReady())
            GlobalVars.serverActions = actions
            InGamesVars.currentGameVersion = GameVersion.CN
            GlobalVars.configStates["after_kick_option"] = mutableStateOf("1")
            GlobalVars.configStates["delay_multiplier"] = mutableStateOf("1")
            GlobalVars.configStates["enter_game_timer"] = mutableStateOf("10")
            TouchActions.selectTargetPackage(GameVersion.CN.packageName)
            GlobalVars.isPlaying.value = true
            suspend fun scene(): VillageScreen {
                check(isGameAtFront() && BotRuntime.job == null && GlobalVars.pluginUI == null)
                return villageScreen(requireNotNull(ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult))
            }
            fun report(text: String) {
                ShowMessage.record("VillageQA $text")
                runner.sendStatus(2, Bundle().apply { putString("step", text) })
            }
            val before = scene()
            report("before=$before request=$target")
            delay(750)
            assertEquals(before, scene())
            when (target) {
                "otherVersion" -> {
                    // Only change the in-memory expected package. Never launch or log in to the other edition.
                    check(before.base == BaseType.Main)
                    InGamesVars.currentGameVersion = GameVersion.GLOBAL
                    try {
                        check(!isGameAtFront())
                        check(!enterMainBase())
                        check(!enterBuilderBase(false))
                        report("expected=GLOBAL actual=CN action=stop_background touches=0")
                    } finally {
                        InGamesVars.currentGameVersion = GameVersion.CN
                    }
                    assertEquals(before, scene())
                }
                "resumeMain" -> {
                    check(before == VillageScreen.DIALOG)
                    val prompt = connectionPrompt(requireNotNull(ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult))
                    check(prompt == ConnectionPrompt.IDLE)
                    check(enterMainBase())
                    assertEquals(BaseType.Main, scene().base)
                }
                "openBuildings", "openResearch" -> {
                    val base = requireNotNull(before.base)
                    val requested = if (target == "openResearch") VillageScreen.RESEARCH else VillageScreen.BUILDINGS
                    if (requested == VillageScreen.BUILDINGS) check(WorkerAndResearch.openBuildings(base))
                    else assertEquals(PanelAccess.READY, WorkerAndResearch.openSidePanel(base, requested))
                    assertEquals(requested, scene())
                    report("world=$base tab=$requested rowTap=false")
                    if (requested == VillageScreen.RESEARCH) {
                        val catalog = if (base == BaseType.Builder) BuilderBaseTroops.all else MainBaseTroopsAndSpells.all
                        val candidate = inspectSideResearch(base, catalog.map { it.displayName }) { true }
                        report("sample=${candidate?.name} y=${candidate?.top} confirm=false")
                        check(inspectSideResearch(base, emptyList()) { true } == null)
                    }
                    delay(1150)
                    assertEquals(requested, scene())
                    check(if (base == BaseType.Main) enterMainBase() else enterBuilderBase(false))
                    assertEquals(before, scene())
                }
                "Main", "Builder" -> {
                    val expected = BaseType.valueOf(target)
                    check(before.base != null && before.base != expected)
                    check(if (expected == BaseType.Main) enterMainBase() else enterBuilderBase(false))
                    assertEquals(expected, scene().base)
                }
                "dismiss" -> {
                    check(before.panel)
                    check(enterMainBase())
                    assertEquals(BaseType.Main, scene().base)
                }
                "readPanel" -> {
                    check(before.panel)
                    val names = detectBuildingList(excludeNewBuildings = true).buildings
                    report("tab=$before candidates=${names.size} drag=false")
                    if (before != VillageScreen.BUILDINGS) check(names.isEmpty())
                    assertEquals(before, scene())
                }
                "planner" -> {
                    val world = requireNotNull(before.base)
                    val previousNumber = InGamesVars.currentAccountNumber
                    try {
                        InGamesVars.currentAccountNumber = 1
                        val levels = requireNotNull(readResourceLevels(world))
                        val counts = requireNotNull(recognizeResourcesOrNull())
                        check(counts.gold > 0 && counts.elixir > 0)
                        if (world == BaseType.Builder) check(counts.darkElixir == 0)
                        report("goldPct=${levels.displayGold()} elixirPct=${levels.displayElixir()} counters=readable")
                        val workers = WorkerAndResearch.detectWorkerNumber(world)
                        val lab = WorkerAndResearch.detectResearch(world)
                        check(workers.total > 0)
                        val builder = world == BaseType.Builder
                        val key = if (builder) "builder_base_enabled" else "main_base_enabled"
                        val attack = if (builder) "builder_base_farming" else "auto_attack"
                        val keepOne = if (builder) "builder_base_save_worker" else "save_worker"
                        val label = if (builder) "builder_attack" else "main_attack"
                        val cases = listOf("disabled", "attack_off", "manual", "train_failed", "on", "plugin_off", "interrupted")
                        for (case in cases) {
                            val data = mapOf("account_count" to "1", "account_profiles_version" to "1", "isopen1" to "0",
                                "batch_create_account" to "0", "${key}_c1" to if (case == "disabled") "0" else "1",
                                "${attack}_c1" to if (case == "attack_off") "0" else "1",
                                "${keepOne}_c1" to if (case == "manual") "1" else "0",
                                "manual_training_c1" to if (case == "manual") "1" else "0")
                            ConfigManager.initializeFrom(data::get)
                            val calls = mutableListOf<String>()
                            val ok = runWorldSteps(world, feature = { case != "plugin_off" || it != label }) { step ->
                                calls += step.id
                                if (case == "train_failed" && step.id == "$label.train") TrainingGuard.unavailable(world)
                                case != "interrupted" || step.id != "$label.train"
                            }
                            val expect = case in setOf("manual", "on", "train_failed", "interrupted")
                            assertEquals(case != "interrupted", ok)
                            assertEquals(case == "disabled", calls.isEmpty())
                            assertEquals(expect && (builder || case != "manual"), "$label.train" in calls)
                            assertEquals(expect && ok && case != "train_failed", "$label.attack" in calls)
                            if (case == "train_failed") check("$label.tournament" !in calls)
                            val build = workerCanBuild(workers, getBooleanConfigRuntime(keepOne), false)
                            report("world=$world case=$case training=${"$label.train" in calls} attack=${"$label.attack" in calls} workerGate=$build labFree=$lab intercepted=${calls.size} touches=0")
                            assertEquals(before, scene())
                        }
                    } finally {
                        InGamesVars.currentAccountNumber = previousNumber
                    }
                }
                "scanPanel" -> {
                    check(before == VillageScreen.BUILDINGS)
                    var page = 0
                    iterateBuilderBaseBuildingUpgradeList(excludeNewBuildings = true) {
                        assertEquals(before, scene())
                        report("page=${++page} count=${it.buildings.size} positions=${it.buildings.joinToString(",") { row -> row.y.toString() }} upgrade=false")
                        false
                    }
                    check(page in 1..12)
                    assertEquals(before, scene())
                }
                "exportLocator" -> {
                    check(before == VillageScreen.MAIN)
                    val layout = requireNotNull(openGameExportSettings(GameVersion.CN))
                    assertEquals(ExportLayout.TABBED, layout)
                    assertEquals(VillageScreen.MORE_SETTINGS, scene())
                    val point = requireNotNull(findExportButton(GameVersion.CN, layout))
                    check(point.x in 780..1090 && point.y in 160..620)
                    report("located=${point.x},${point.y} copy=false clipboard=false")
                    assertEquals(VillageScreen.MORE_SETTINGS, scene())
                }
                "closeSettings" -> {
                    check(before.settingsWindow || before.resourceInfo)
                    check(awaitSwitchedGame())
                    if (before.settingsWindow) assertEquals(BaseType.Main, scene().base)
                    else check(scene().base != null)
                }
                else -> {
                    val world = requireNotNull(before.base)
                    val worker = WorkerAndResearch.detectWorkerNumber(world)
                    check(worker.total > 0)
                    assertEquals(before, scene())
                    val research = WorkerAndResearch.detectResearch(world)
                    report("workers=${worker.available}/${worker.total} researchAvailable=$research")
                    assertEquals(before, scene())
                }
            }
            report("after=${scene()} finished=true runtimeJob=false")
            GlobalVars.isPlaying.value = false
            delay(args.getString("readLogsMs")?.toLongOrNull()?.coerceIn(0L, 60_000L) ?: 0L)
        } finally {
            TouchActions.releaseAllPointers()
            RootTouchClient.close()
            GlobalVars.isPlaying.value = false
            GlobalVars.configStates.clear()
            GlobalVars.configStates.putAll(previous)
            InGamesVars.currentGameVersion = version
            ShowMessage.setLogOverlayVisible(visible)
            GlobalVars.serverActions = null
            actions.close()
        }
    }

    @Test fun reloadIdleOnceAndObserve() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Requires an existing idle-disconnect notice", args.getString("recoverIdle") == "once")
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        check(GlobalVars.pluginUI == null && GlobalVars.serverActions == null && !GlobalVars.isPlaying.value)
        check(BotRuntime.job == null)
        val version = InGamesVars.currentGameVersion
        val visible = ShowMessage.isLogWindowVisible()
        val actions = ServerActions()
        val previous = GlobalVars.configStates.toMap()
        try {
            ShowMessage.init(context)
            ScreenCaptureManager.init(context)
            PpOcrEngine.initialize(context)
            ShowMessage.setLogOverlayVisible(true)
            check(actions.awaitReady())
            GlobalVars.serverActions = actions
            InGamesVars.currentGameVersion = GameVersion.CN
            GlobalVars.configStates["after_kick_option"] = mutableStateOf("1")
            GlobalVars.configStates["delay_multiplier"] = mutableStateOf("1")
            TouchActions.selectTargetPackage(GameVersion.CN.packageName)
            GlobalVars.isPlaying.value = true
            suspend fun capture(): ScreenCaptureManager.CaptureResult {
                check(isGameAtFront() && BotRuntime.job == null && GlobalVars.pluginUI == null)
                return requireNotNull(ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult)
            }
            fun report(text: String) {
                ShowMessage.record("VillageQA $text")
                runner.sendStatus(2, Bundle().apply { putString("step", text) })
            }
            val frame = capture()
            assertEquals(VillageScreen.DIALOG, villageScreen(frame))
            assertEquals(ConnectionPrompt.IDLE, connectionPrompt(frame))
            report("before=DIALOG prompt=IDLE after_kick_option=1")
            delay(1750)
            assertEquals(ConnectionPrompt.IDLE, connectionPrompt(capture()))
            var invalidations = 0
            check(checkReconnections { invalidations++ })
            assertEquals(1, invalidations)
            report("previousFrameInvalidated=$invalidations")
            val started = SystemClock.elapsedRealtime()
            var last: VillageScreen? = null
            var stable = 0
            while (SystemClock.elapsedRealtime() - started < 70_000L) {
                delay(550)
                val screen = villageScreen(capture())
                if (last != screen) report("recovery=$screen elapsedMs=${SystemClock.elapsedRealtime() - started}")
                stable = if (screen.base == null) 0 else if (last == screen) stable + 1 else 1
                last = screen
                if (stable >= 2) break
            }
            check(stable >= 2) { "No stable village after one recovery request, last=$last" }
            report("after=$last stableFrames=$stable runtimeJob=false")
            GlobalVars.isPlaying.value = false
            delay(args.getString("readLogsMs")?.toLongOrNull()?.coerceIn(0L, 60_000L) ?: 0L)
        } finally {
            TouchActions.releaseAllPointers()
            RootTouchClient.close()
            GlobalVars.isPlaying.value = false
            GlobalVars.configStates.clear()
            GlobalVars.configStates.putAll(previous)
            InGamesVars.currentGameVersion = version
            ShowMessage.setLogOverlayVisible(visible)
            GlobalVars.serverActions = null
            actions.close()
        }
    }
}
