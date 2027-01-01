package com.coc.suncode.jar.code.universal

import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.data.websocket.ServerActions
import com.coc.suncode.core.system.input.RootTouchClient
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.core.util.basic.RunShell
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.interfaces.FeatureResult
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.colorschema.VillageControls
import com.coc.suncode.jar.code.mainbase.attack.DRAWER_SAMPLE_SIZE
import com.coc.suncode.jar.code.mainbase.attack.visibleArmyIcons
import com.coc.suncode.jar.code.mainbase.attack.visibleDrawerIcons
import com.coc.suncode.jar.code.mainbase.attack.AttackTrace
import com.coc.suncode.jar.code.mainbase.attack.armyLoad
import com.coc.suncode.jar.code.mainbase.attack.confirmedArmyEntry
import com.coc.suncode.jar.code.mainbase.attack.isArmyEditor
import com.coc.suncode.jar.code.mainbase.others.zoomSmallMainBase
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.PanelAccess
import com.coc.suncode.jar.code.universal.buildings.WorkerAndResearch
import com.coc.suncode.jar.code.universal.buildings.detectBuildingListOnFrame
import com.coc.suncode.jar.code.universal.buildings.readResearchRows
import com.coc.suncode.jar.code.universal.buildings.RowPrice
import com.coc.suncode.jar.code.universal.buildings.walls.readResourceLevels
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.ocr.PpOcrEngine
import com.coc.suncode.jar.code.universal.recognizer.findButtonByText
import com.coc.suncode.jar.code.universal.recognizer.recognizeResourcesOrNull
import com.coc.suncode.jar.code.universal.smalltools.ConnectionPrompt
import com.coc.suncode.jar.code.universal.smalltools.IsolatedProgress
import com.coc.suncode.jar.code.universal.smalltools.connectionPrompt
import com.coc.suncode.jar.code.universal.smalltools.enterBuilderBase
import com.coc.suncode.jar.code.universal.smalltools.enterMainBase
import com.coc.suncode.jar.code.universal.smalltools.findExportButton
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.code.universal.smalltools.killGame
import com.coc.suncode.jar.code.universal.smalltools.openGameExportSettings
import com.coc.suncode.jar.code.universal.smalltools.runGame
import com.coc.suncode.jar.features.FeatureRuntime
import com.coc.suncode.jar.ui.schema.ConfigManager
import com.coc.suncode.loadjar.features.FeatureStore
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// The only game entry exposed by the local MCP adapter. Never run from a normal test sweep.
@RunWith(AndroidJUnit4::class)
class SingleFeatureTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = runner.targetContext
    private val started = SystemClock.elapsedRealtime()
    private lateinit var folder: File
    private var count = 0

    private fun note(message: String) {
        val line = "$message elapsedMs=" + (SystemClock.elapsedRealtime() - started)
        ShowMessage.record("VillageQA $line")
        runner.sendStatus(2, Bundle().apply { putString("diag", line) })
    }

    private suspend fun capture(): CaptureResult {
        check(BotRuntime.job == null && isGameAtFront())
        return requireNotNull(ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult)
            .also { check(validVillageFrame(it) && isGameAtFront()) }
    }

    private suspend fun snap(label: String) = snap(label, capture())

    // Store only this game's verified foreground in the debuggable host's private cache.
    private suspend fun snap(label: String, frame: CaptureResult): VillageScreen {
        check(label.matches(Regex("[a-z_]{1,36}")) && count < 80)
        val screen = villageScreen(frame)
        val id = (++count).toString().padStart(2, '0') + "_" + label
        val bitmap = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        try {
            val bytes = frame.buffer.duplicate().apply { rewind() }
            check(frame.rowStride == frame.width * 4)
            bitmap.copyPixelsFromBuffer(bytes)
            File(folder, "$id.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        val detail = when {
            hasArmyConfirm(frame) -> "CONFIRM"
            hasArmyHeader(frame) -> "EDITOR"
            troopDrawer(frame) -> "DRAWER"
            else -> battlePhase(frame).name
        }
        note("frame=$id screen=$screen detail=$detail")
        return screen
    }

    private suspend fun gamePid(): Int {
        val pid = RunShell.runAndGetFirst("pidof " + GameVersion.CN.packageName + " || echo 0")
        return pid.trim().toInt().also { check(it >= 0) }
    }

    private suspend fun coldStart() {
        val old = gamePid()
        note("stage=start oldGame=$old hostPid=" + Process.myPid())
        if (old != 0) {
            suspend fun safeToRestart(frame: CaptureResult): Boolean {
                val scene = villageScreen(frame)
                return scene.base != null || scene.panel || scene.settingsWindow || scene.resourceInfo ||
                    scene in setOf(VillageScreen.WELCOME, VillageScreen.ARMY) ||
                    (scene == VillageScreen.DIALOG && connectionPrompt(frame) == ConnectionPrompt.IDLE) ||
                    hasArmyConfirm(frame) || isArmyEditor(frame)
            }
            var frame = capture()
            snap("before", frame)
            // A WebView test can briefly background a loading game. Do not
            // terminate that process or send input based on the splash screen.
            if (villageScreen(frame) == VillageScreen.LOADING) {
                withTimeout(40_000) {
                    while (villageScreen(frame) == VillageScreen.LOADING) {
                        delay(550)
                        check(gamePid() == old)
                        frame = capture()
                    }
                }
                snap("resumed", frame)
            }
            // Recover the original live popup before any restart can hide it.
            if (villageScreen(frame).launchOverlay) {
                val deadline = SystemClock.elapsedRealtime() + 60_000
                var last: EntryPopup? = null
                var stable = 0
                while (stable < 3 && SystemClock.elapsedRealtime() < deadline) {
                    val current = capture()
                    val scene = villageScreen(current)
                    stable = if (scene == VillageScreen.MAIN) stable + 1 else 0
                    if (scene.launchOverlay) {
                        val popup = requireNotNull(overlayPopup(current, scene))
                        if (popup != last) {
                            snap(popup.action, current)
                            check(dismissVillageOverlay(scene, deadline))
                            note("stage=recover action=${popup.action} count=${popup.marker.coerceAtLeast(0)}")
                            last = popup
                        }
                    }
                    delay(420)
                }
                check(stable == 3 && snap("overlay_recovered") == VillageScreen.MAIN)
            } else check(safeToRestart(frame))
            delay(250)
            check(safeToRestart(capture()) && old == gamePid() && isGameAtFront())
            killGame()
            check(gamePid() == 0)
        }
        runGame()
        // Some emulator launches stay entirely black. Only retry our own untouched
        // newly started process once. A logo, an unrelated app or a dialog disarms it.
        val owner = gamePid()
        val start = SystemClock.elapsedRealtime()
        var mayRetry = owner > 0 && owner != old
        fun black(f: CaptureResult): Boolean {
            if (!validVillageFrame(f)) return false
            for (y in 0 until f.height step 6) for (x in 0 until f.width step 6) {
                if (!f.near(x, y, 0, 1)) return false
            }
            return true
        }
        withTimeout(110_000) {
            var last: VillageScreen? = null
            var dismissed: EntryPopup? = null
            var stable = 0
            while (stable < 2) {
                delay(550)
                if (!isGameAtFront()) { stable = 0; mayRetry = false; continue }
                val frame = ScreenCaptureManager.capture(asBitmap = false) as? CaptureResult ?: continue
                if (!validVillageFrame(frame) || !isGameAtFront()) { stable = 0; mayRetry = false; continue }
                val screen = villageScreen(frame)
                if (screen != last && count < 9) snap("launch", frame)
                if (mayRetry && (screen != VillageScreen.LOADING || !black(frame))) mayRetry = false
                if (mayRetry && SystemClock.elapsedRealtime() - start >= 35_000) {
                    mayRetry = false
                    snap("black", frame)
                    check(owner == gamePid() && black(capture()) && isGameAtFront())
                    note("stage=start action=retry_black gamePid=$owner")
                    killGame()
                    check(gamePid() == 0)
                    runGame()
                    check(gamePid() != owner)
                    last = null
                    continue
                }
                if (screen.launchOverlay && screen == last) {
                    val popup = requireNotNull(overlayPopup(frame, screen))
                    if (popup != dismissed) {
                        snap(popup.action, frame)
                        check(dismissVillageOverlay(screen, SystemClock.elapsedRealtime() + 8_000))
                        note("stage=recover action=${popup.action} count=${popup.marker.coerceAtLeast(0)}")
                        dismissed = popup
                    }
                }
                check(screen != VillageScreen.BATTLE)
                stable = if (screen.base == null) 0 else if (screen == last) stable + 1 else 1
                last = screen
            }
        }
        val fresh = gamePid()
        check(fresh > 0 && fresh != old)
        note("stage=cold_start gamePid=$fresh stableFrames=2")
        check(enterMainBase())
        check(snap("ready") == VillageScreen.MAIN)
    }

    @Test fun debugOne() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val id = args.getString("diagnosticId")
        assumeTrue(id != null)
        require(UUID.fromString(id).toString() == id)
        val mode = requireNotNull(args.getString("diagnosticCase"))
        require(mode in setOf("village_tour", "village_overlays", "main_home", "main_counters", "main_buildings", "main_research", "main_settings",
            "main_menu", "main_icons", "main_confirm", "main_train", "main_battle", "main_battle_fixed", "main_search_exit", "focus_guard", "switch_village",
            "builder_counters", "builder_buildings", "builder_research"))
        val paid = mode in setOf("main_battle", "main_battle_fixed", "main_search_exit")
        require((args.getString("battle") == "one") == paid)
        check(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        check(GlobalVars.pluginUI == null && GlobalVars.serverActions == null && !GlobalVars.isPlaying.value)
        check(BotRuntime.job == null && !GlobalVars.isSwitchingAccount)
        folder = File(context.cacheDir, "case-$id")
        check(folder.mkdir())
        val version = InGamesVars.currentGameVersion
        val account = InGamesVars.currentAccountNumber
        val visible = ShowMessage.isLogWindowVisible()
        val previous = GlobalVars.configStates.toMap()
        val actions = ServerActions()
        val parent = this
        val stop = launch(Dispatchers.IO) {
            while (isActive) {
                if (File(folder, "stop").exists()) {
                    note("stage=stop action=cancelled")
                    parent.cancel("Stopped by MCP")
                    break
                }
                delay(150)
            }
        }
        try {
            ShowMessage.init(context)
            ScreenCaptureManager.init(context)
            PpOcrEngine.initialize(context)
            ShowMessage.setLogOverlayVisible(true)
            check(actions.awaitReady())
            GlobalVars.serverActions = actions
            InGamesVars.currentGameVersion = GameVersion.CN
            InGamesVars.currentAccountNumber = 1
            ConfigManager.initializeAllConfigs(actions)
            for (key in listOf("restart_game_c1", "auto_start", "builder_base_enabled_c1",
                "auto_update", "record_progress", "runtime_screenshot", "play_league_c1", "play_tournament_c1")) {
                GlobalVars.configStates[key]?.value = "0"
            }
            if (mode == "main_battle_fixed") {
                // Use the profile's absolute thresholds for this one diagnostic only.
                requireNotNull(GlobalVars.configStates["dynamic_adjustment_c1"]).value = "0"
            }
            GlobalVars.configStates["enter_game_timer"]?.value = "30"
            GlobalVars.configStates["after_kick_option"]?.value = "1"
            TouchActions.selectTargetPackage(GameVersion.CN.packageName)
            GlobalVars.isPlaying.value = true
            withContext(IsolatedProgress()) {
                withTimeout(if (paid) 540_000L else 210_000L) {
                    coldStart()
                    runCase(mode)
                    check(enterMainBase())
                    check(snap("end") == VillageScreen.MAIN)
                    check(BotRuntime.job == null)
                    note("stage=finished action=$mode finished=true runtimeJob=false")
                }
            }
        } catch (e: Exception) {
            if (isActive) runCatching { snap("failed") }
            throw e
        } finally {
            stop.cancel()
            TouchActions.releaseAllPointers()
            RootTouchClient.close()
            GlobalVars.isPlaying.value = false
            GlobalVars.configStates.clear()
            GlobalVars.configStates.putAll(previous)
            InGamesVars.currentGameVersion = version
            InGamesVars.currentAccountNumber = account
            ShowMessage.setLogOverlayVisible(visible)
            GlobalVars.serverActions = null
            actions.close()
        }
    }

    private suspend fun runCase(mode: String) {
        // Exercise transitions without resetting the game's remembered tab between checks.
        if (mode == "village_tour") {
            for (step in listOf("main_counters", "main_buildings", "main_research", "main_settings",
                    "focus_guard", "builder_counters", "builder_buildings", "builder_research")) {
                note("stage=tour action=$step")
                runCase(step)
                check(snap("checkpoint").base == if (step.startsWith("builder_")) BaseType.Builder else BaseType.Main)
            }
            return
        }
        if (mode == "village_overlays") {
            for ((y, expected) in listOf(36 to VillageScreen.GOLD_INFO, 87 to VillageScreen.ELIXIR_INFO,
                    134 to VillageScreen.DARK_INFO)) {
                repeat(2) { check(villageScreen(capture()) == VillageScreen.MAIN) }
                TouchActions.tap(1152, y, isJitter = false, delayTime = 620)
                val info = capture()
                check(snap("info", info) == expected && overlayPopup(info, expected)?.base == BaseType.Main)
                check(enterMainBase() && snap("dismissed") == VillageScreen.MAIN)
            }
            for ((x, expected) in listOf(1152 to VillageScreen.EQUIPMENT, 1248 to VillageScreen.PETS)) {
                check(WorkerAndResearch.openBuildings(BaseType.Main))
                repeat(2) {
                    val panel = capture()
                    check(villageScreen(panel) == VillageScreen.BUILDINGS && panelBase(panel) == BaseType.Main)
                }
                TouchActions.tap(x, 681, isJitter = false, delayTime = 600)
                val panel = capture()
                check(snap("extra", panel) == expected && panelBase(panel) == BaseType.Main)
                check(detectBuildingListOnFrame(panel, true).buildings.isEmpty())
                check(readResearchRows(panel, BaseType.Main).isEmpty())
                check(enterMainBase() && snap("dismissed") == VillageScreen.MAIN)
            }
            return
        }
        val builder = mode.startsWith("builder_") || mode == "switch_village"
        val world = if (builder) BaseType.Builder else BaseType.Main
        if (builder) {
            check(enterBuilderBase(false))
            check(snap("builder") == VillageScreen.BUILDER)
        }
        when (mode) {
            "main_home", "switch_village" -> check(villageScreen(capture()).base == world)
            "main_counters", "builder_counters" -> {
                val bars = requireNotNull(readResourceLevels(world))
                val loot = requireNotNull(recognizeResourcesOrNull())
                check(loot.gold > 0 && loot.elixir > 0 && (!builder || loot.darkElixir == 0))
                val worker = WorkerAndResearch.detectWorkerNumber(world)
                val research = WorkerAndResearch.detectResearch(world)
                check(worker.total > 0 && worker.available in 0..worker.total)
                note("stage=counters gold=${loot.gold} elixir=${loot.elixir} dark=${loot.darkElixir} workers=${worker.available}/${worker.total} labFree=$research " +
                    "goldPct=${bars.displayGold()} elixirPct=${bars.displayElixir()}")
                check(snap("counters").base == world)
            }
            "main_buildings", "builder_buildings", "main_research", "builder_research" -> {
                val tab = if (mode.endsWith("buildings")) VillageScreen.BUILDINGS else VillageScreen.RESEARCH
                if (tab == VillageScreen.BUILDINGS) check(WorkerAndResearch.openBuildings(world))
                else check(WorkerAndResearch.openSidePanel(world, tab) == PanelAccess.READY)
                val panel = capture()
                check(snap("panel", panel) == tab && panelBase(panel) == world)
                // Count actual prices separately from filtered, actionable rows. No list taps.
                val prices = mutableListOf<RowPrice>()
                val buildings = detectBuildingListOnFrame(panel, true) { _, price -> prices += price }.buildings
                val research = readResearchRows(panel, world)
                if (tab == VillageScreen.RESEARCH) {
                    check(buildings.isEmpty() && prices.isEmpty())
                    prices.addAll(research.map { it.price })
                } else {
                    check(research.isEmpty())
                }
                val available = prices.count { it == RowPrice.AVAILABLE }
                val red = prices.count { it == RowPrice.INSUFFICIENT }
                val unknown = prices.count { it == RowPrice.UNCONFIRMED }
                check(buildings.size <= available && isGameAtFront() && villageScreen(capture()) == tab)
                note("stage=panel target=$tab rows=${buildings.size} rowTap=false total=${prices.size} " +
                    "available=$available insufficient=$red unconfirmed=$unknown researchRows=${research.size} " +
                    "knownLevels=${research.count { it.level != null }}")
                check(if (builder) enterBuilderBase(false) else enterMainBase())
                check(snap("dismissed").base == world)
            }
            "main_settings" -> {
                val layout = requireNotNull(openGameExportSettings(GameVersion.CN))
                check(snap("settings") == VillageScreen.MORE_SETTINGS)
                val button = requireNotNull(findExportButton(GameVersion.CN, layout))
                check(button.x in 780..1090 && button.y in 160..620)
                note("stage=settings action=located tapped=false")
                check(awaitSwitchedGame())
            }
            "focus_guard" -> {
                InGamesVars.currentGameVersion = GameVersion.GLOBAL
                try {
                    check(!isGameAtFront() && !enterMainBase() && !enterBuilderBase(false))
                    note("stage=guard action=stop_background touches=0")
                } finally {
                    InGamesVars.currentGameVersion = GameVersion.CN
                }
            }
            else -> attackCase(mode)
        }
    }

    private suspend fun attackCase(mode: String) {
        val gate = BattleAccess(BattleRoute.NORMAL)
        check(GlobalVars.configStates["batch_create_account"]?.value == "0" && gate.present())
        check(FeatureStore(context).installed("main_attack") == null)
        FeatureRuntime.initialize(context, emptyMap())
        check(FeatureRuntime.isEnabled("main_attack"))
        if (mode in setOf("main_menu", "main_confirm", "main_icons")) {
            zoomSmallMainBase()
            delay(600)
            val entry = requireNotNull(confirmedArmyEntry(false, gate::enabled))
            check(gate.present() && entry.x in 15..157 && entry.y in 575..710)
            TouchActions.tap(entry.x, entry.y, isJitter = false, delayTime = 850)
            check(snap("army_menu") == VillageScreen.ARMY)
            suspend fun search() = findButtonByText(MyColors.SearchOpponents, "搜索对手")
                ?: findMultiColors(MyColors.SearchOpponents)
            val p = requireNotNull(search())
            check(p.x in 55..337 && p.y in 480..578 && p == search() && gate.present())
            if (mode == "main_icons") {
                val edit = requireNotNull(findMultiColors(VillageControls.editArmy, increment = 1))
                check(edit == findMultiColors(VillageControls.editArmy, increment = 1) && gate.present())
                TouchActions.tap(edit.x, edit.y, isJitter = false, delayTime = 900)
                val editor = capture()
                snap("roster", editor)
                val load = requireNotNull(armyLoad(editor))
                check(isArmyEditor(editor) && !hasArmyConfirm(editor))
                var stableIcons = 0
                var verifiedRoster = editor
                for (attempt in 1..8) {
                    delay(220)
                    verifiedRoster = capture()
                    stableIcons = if (isArmyEditor(verifiedRoster) && armyLoad(verifiedRoster) == load &&
                        visibleArmyIcons(verifiedRoster, load)) stableIcons + 1 else 0
                    if (stableIcons >= 2) break
                }
                snap("roster_stable", verifiedRoster)
                note("stage=roster $load icons=" + (stableIcons >= 2))
                check(stableIcons >= 2 && gate.present())
                TouchActions.tap(1136, 261, isJitter = false, delayTime = 850)
                var drawer = capture()
                var found = 0
                var stableDrawer = 0
                for (attempt in 1..8) {
                    delay(220)
                    drawer = capture()
                    found = visibleDrawerIcons(drawer)
                    stableDrawer = if (troopDrawer(drawer) && found == DRAWER_SAMPLE_SIZE) stableDrawer + 1 else 0
                    if (stableDrawer >= 2) break
                }
                snap("drawer", drawer)
                note("stage=drawer count=$found total=$DRAWER_SAMPLE_SIZE icons=" + (stableDrawer >= 2))
                check(troopDrawer(drawer) && troopDrawer(capture()) && gate.present())
                TouchActions.tap(216, 142, isJitter = false, delayTime = 750)
                val restored = capture()
                check(isArmyEditor(restored) && armyLoad(restored) == load && gate.present())
                TouchActions.tap(1237, 64, isJitter = false, delayTime = 650)
                check(stableIcons >= 2 && stableDrawer >= 2 && found == DRAWER_SAMPLE_SIZE)
            } else if (mode == "main_confirm") {
                TouchActions.tap(p.x, p.y, isJitter = false, delayTime = 850)
                val frame = capture()
                snap("confirmation", frame)
                check(hasArmyConfirm(frame) && !isArmyEditor(frame))
                val load = requireNotNull(armyLoad(frame))
                note("stage=confirm $load icons=${visibleArmyIcons(frame, load)} tapped=false")
                delay(180)
                val next = capture()
                check(hasArmyConfirm(next) && armyLoad(next) == load && visibleArmyIcons(frame, load) &&
                    visibleArmyIcons(next, load) && gate.present())
                TouchActions.tap(1237, 64, isJitter = false, delayTime = 650)
            }
            if (villageScreen(capture()) == VillageScreen.ARMY) {
                check(gate.present())
                TouchActions.tap(1220, 275, isJitter = false, delayTime = 650)
            }
            return
        }
        check(!getBooleanConfigRuntime("manual_training"))
        check(!getBooleanConfigRuntime("restart_game"))
        val exit = mode == "main_search_exit"
        val battle = mode == "main_battle" || mode == "main_battle_fixed"
        val actions = mutableListOf<String>()
        val trace = AttackTrace(when {
            exit || mode == "main_battle_fixed" -> 1
            battle -> 8
            else -> 0
        }, exitOnly = exit) { message ->
            val action = message.substringAfter("action=").substringBefore(' ')
            actions += action
            note(message)
            if (action.startsWith("reward_") || action in setOf("open_editor", "keep_full", "unreadable", "confirm_army", "opponent",
                    "battle", "deployed", "settlement", "stop_unconfirmed_loot", "budget", "missing_attack", "stack_used",
                    "stop_unknown", "unexpected_scene", "changed_scout", "same_scout", "exit_unverified", "stop_unconfirmed_army",
                    "timeout", "no_battle", "waiting", "during", "scout", "deploy_check", "unit_used", "partial", "menu",
                    "leave_scout", "search_return", "stop_reward_unknown", "exit_dialog", "missing_cards", "missing_icons", "no_deployment", "selected", "returned")) snap(action)
        }
        withContext(trace) {
            check(runWorldSteps(BaseType.Main, feature = { it == "main_attack" && FeatureRuntime.isEnabled(it) },
                trace = { if ("step=main_attack." in it) note(it) }) { step ->
                when (step.id) {
                    "core.enter_main" -> enterMainBase()
                    "core.zoom" -> { zoomSmallMainBase(); delay(650); true }
                    "main_attack.train" -> {
                        check(gate.present())
                        val ok = FeatureRuntime.execute(step.feature, step.action) == FeatureResult.SUCCESS
                        ok && TrainingGuard.ready(BaseType.Main) && snap("trained") == VillageScreen.MAIN
                    }
                    "main_attack.attack" -> {
                        if (!battle && !exit) {
                            note("stage=guard action=intercepted touches=0")
                            true
                        } else {
                            check(gate.present() && "keep_full" in actions)
                            val result = FeatureRuntime.execute(step.feature, step.action)
                            if (exit) "search_return" in actions && "battle" !in actions
                            else result == FeatureResult.SUCCESS
                        }
                    }
                    else -> error("Unexpected feature")
                }
            })
        }
        check("keep_full" in actions)
        if (exit) {
            check(actions.count { it == "opponent" } == 1 && actions.count { it == "leave_scout" } == 1)
            check("search_return" in actions && actions.none { it in setOf("next", "battle", "unit_used") })
        }
        if (battle) {
            check("returned" in actions)
            check(actions.count { it == "battle" } == 1)
            check("deployed" in actions && "settlement" in actions && "unit_used" in actions)
        }
    }
}
