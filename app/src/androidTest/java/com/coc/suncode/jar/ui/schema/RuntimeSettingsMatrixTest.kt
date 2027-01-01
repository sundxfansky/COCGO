package com.coc.suncode.jar.ui.schema

import android.os.Bundle
import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.BattleAccess
import com.coc.suncode.jar.code.universal.BattleRoute
import com.coc.suncode.jar.code.universal.deployConfirmed
import com.coc.suncode.jar.code.universal.sameBattleTarget
import com.coc.suncode.jar.code.mainbase.herohall.EquipmentUpgradeMode
import com.coc.suncode.jar.code.mainbase.herohall.equipmentUpgradeMode
import com.coc.suncode.jar.code.mainbase.league.configuredLeagueChoice
import com.coc.suncode.jar.code.mainbase.league.configuredLeagueDonations
import com.coc.suncode.jar.code.universal.buildings.upgrade.BuildLimit
import com.coc.suncode.jar.code.universal.buildings.upgrade.BuildQuote
import com.coc.suncode.jar.code.universal.buildings.upgrade.InstantResult
import com.coc.suncode.jar.code.universal.buildings.upgrade.buildLimit
import com.coc.suncode.jar.code.universal.buildings.upgrade.guardedInstantBuild
import com.coc.suncode.jar.code.universal.tutorial.creationSpeedupEnabled
import com.coc.suncode.jar.code.universal.runWorldSteps
import com.coc.suncode.jar.code.universal.buildings.ALL_BUILDINGS
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.upgrade.getOrderedList
import com.coc.suncode.jar.code.mainbase.research.orderedResearchColors
import com.coc.suncode.jar.code.mainbase.research.MainBaseResearchMaxLevel
import com.coc.suncode.jar.code.mainbase.herohall.orderedEnabledPets
import com.coc.suncode.jar.code.mainbase.herohall.HERO_ENTRIES
import com.coc.suncode.jar.code.mainbase.herohall.orderedEnabledEquipments
import com.coc.suncode.jar.code.builderbase.research.enabledBuilderTroops
import com.coc.suncode.jar.ui.schema.details.BuilderBaseBuildings
import com.coc.suncode.jar.ui.schema.details.BuilderBaseTroops
import com.coc.suncode.jar.ui.schema.details.MainBaseBuildings
import com.coc.suncode.jar.ui.schema.details.MainBaseEquipments
import com.coc.suncode.jar.ui.schema.details.MainBasePets
import com.coc.suncode.jar.ui.schema.details.MainBaseTroopsAndSpells
import com.coc.suncode.jar.ui.schema.details.priorityKey
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.getConfigOrStop
import com.coc.suncode.jar.code.universal.smalltools.getConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.getStaticConfig
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

/** Exercise the same reader, exporter, account binding and runtime accessors as the app, entirely in memory. */
class RuntimeSettingsMatrixTest {
    private val modules = SchemaRegistry.ALL_MODULES
    private val states get() = GlobalVars.configStates

    private fun fixture(run: () -> Unit) {
        check(GlobalVars.serverActions == null && GlobalVars.pluginUI == null && BotRuntime.job == null)
        check(!GlobalVars.isAutoRunEnabled && !GlobalVars.isPlaying.value)
        report("hostPid=" + Process.myPid())
        val previous = states.toMap()
        val number = InGamesVars.currentAccountNumber
        try {
            states.clear()
            run()
        } finally {
            states.clear()
            states.putAll(previous)
            InGamesVars.currentAccountNumber = number
        }
    }

    private fun report(message: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("matrix", message) })
    }

    private fun load(values: Map<String, String>) {
        states.clear()
        ConfigManager.initializeFrom(values::get)
    }

    @Test fun battleActionsRejectChangedProfilesSettingsAndForeground() = fixture {
        load(mapOf("account_count" to "2", "account_profiles_version" to "1",
            "isopen1" to "0", "isopen2" to "0", "batch_create_account" to "0"))
        InGamesVars.currentAccountNumber = 1
        val fields = listOf("auto_attack", "play_tournament", "play_league", "builder_base_farming",
            "main_base_enabled", "builder_base_enabled")
        val routes = listOf(BattleRoute.NORMAL, BattleRoute.RANKED, BattleRoute.LEAGUE, BattleRoute.BUILDER)
        fun flag(key: String, value: Boolean) { states.getValue(key).value = if (value) "1" else "0" }
        var combinations = 0
        var intercepted = 0
        var denied = 0
        // No job, touch backend, game, or file save is attached. Simulate a running session only
        // as a function argument so the app itself remains paused throughout the matrix.
        flag("isopen1", true)
        flag("isopen2", true)
        fields.forEach { flag(it + "_c2", true) }
        for ((i, route) in routes.withIndex()) {
            val gate = BattleAccess(route)
            for (mask in 0..63) {
                fields.forEachIndexed { j, k -> flag(k + "_c1", mask and (1 shl j) != 0) }
                val expected = mask and (1 shl i) != 0 && mask and (if (i == 3) 32 else 16) != 0
                assertEquals(expected, gate.allowed(true, false))
                assertEquals(false, gate.enabled())
                assertEquals(false, gate.allowed(false, false))
                assertEquals(false, gate.allowed(true, true))
                combinations++
            }
            for (case in listOf("stable", "off", "master", "account", "disabled", "batch", "background", "target", "gone")) {
                val key = fields[i] + "_c1"
                val master = fields[if (i == 3) 5 else 4] + "_c1"
                var checks = 0
                var sent = 0
                val result = runBlocking {
                    val valid = sameBattleTarget(1, { gate.allowed(true, false) }) {
                        when (case) { "target" -> 2; "gone" -> null; else -> 1 }
                    }
                    deployConfirmed(valid, { gate.allowed(true, false) }, {
                        checks++
                        when (case) {
                            "off" -> flag(key, false)
                            "master" -> flag(master, false)
                            "account" -> InGamesVars.currentAccountNumber = 2
                            "disabled" -> flag("isopen1", false)
                            "batch" -> flag("batch_create_account", true)
                        }
                        case != "background"
                    }) { sent++ }
                }
                assertEquals(case == "stable", result)
                assertEquals(if (case == "stable") 1 else 0, sent)
                assertEquals(if (case == "gone" || case == "target") 0 else 1, checks)
                if (result) intercepted++ else denied++
                InGamesVars.currentAccountNumber = 1
                flag("isopen1", true)
                flag("batch_create_account", false)
                flag(master, true)
                flag(key, true)
                report("battle=$route case=$case dispatched=$sent touches=0")
            }
        }
        flag("isopen1", false)
        flag("isopen2", false)
        assertEquals(256, combinations)
        assertEquals(4, intercepted)
        assertEquals(32, denied)
        check(!GlobalVars.isPlaying.value && BotRuntime.job == null)
        report("battleGates=$combinations stable=$intercepted denied=$denied touches=0 savedToPlayer=false")
    }

    // Keep the profile-dependent selectors live and intercept both UI side effects.
    @Test fun spendingNeverUsesAnotherProfilesLimitOrAChangedPrice() = fixture {
        load(mapOf("account_count" to "2", "account_profiles_version" to "1",
            "isopen1" to "0", "isopen2" to "0", "batch_create_account" to "0",
            "main_base_enabled_c2" to "1", "build_setting_c2" to "1",
            "instant_upgrade_c2" to "1", "instant_upgrade_threshold_c2" to "7"))
        InGamesVars.currentAccountNumber = 1
        fun set(key: String, value: String) { states.getValue(key + "_c1").value = value }
        for (mask in 0..7) {
            set("main_base_enabled", (mask and 1).toString())
            set("build_setting", ((mask shr 1) and 1).toString())
            set("instant_upgrade", ((mask shr 2) and 1).toString())
            set("instant_upgrade_threshold", "3")
            assertEquals(if (mask == 7) BuildLimit(1, 3) else null, buildLimit())
        }
        for (bad in listOf("", "3.1", "-1", "0", "1", "2147483648")) {
            set("instant_upgrade_threshold", bad)
            assertEquals(null, buildLimit())
        }
        set("instant_upgrade_threshold", "3")
        for (label in listOf("below", "equal", "above", "missing", "price_changed",
                "no_prompt", "account_changed", "switch_off", "background")) {
            var opened = false
            var submitted = false
            val value = when (label) { "equal" -> 3; "above" -> 4; else -> 2 }
            val result = runBlocking {
                guardedInstantBuild(::buildLimit, foreground = { !opened || label != "background" },
                    quote = { if (label == "missing") null else BuildQuote(value, 600, 540) },
                    open = {
                        opened = true
                        if (label == "account_changed") InGamesVars.currentAccountNumber = 2
                        if (label == "switch_off") set("instant_upgrade", "0")
                    },
                    confirmation = { when (label) { "price_changed" -> 3; "no_prompt" -> null; else -> value } },
                    submit = { submitted = true }, settle = {})
            }
            val expected = when (label) {
                "below" -> InstantResult.CONFIRMED
                "equal", "above", "missing" -> InstantResult.SKIP
                else -> InstantResult.REVIEW
            }
            assertEquals(label, expected, result)
            assertEquals(label, expected != InstantResult.SKIP, opened)
            assertEquals(label, label == "below", submitted)
            if (label == "account_changed") assertEquals(BuildLimit(2, 7), buildLimit())
            InGamesVars.currentAccountNumber = 1
            set("instant_upgrade", "1")
            report("gemCase=$label result=$result wouldOpen=$opened wouldConfirm=$submitted touches=0")
        }
        for (mask in 0..3) {
            states.getValue("batch_create_account").value = (mask and 1).toString()
            states.getValue("create_gem_build").value = (mask shr 1).toString()
            assertEquals(mask == 3, creationSpeedupEnabled())
        }
        report("gemGates=8 invalidLimits=6 tutorialGates=4 touches=0")
    }

    @Test fun secondarySelectorsRespectLeagueLayoutTroopSlotsAndHeroMode() = fixture {
        load(mapOf("account_count" to "2", "account_profiles_version" to "1", "isopen1" to "0",
            "isopen2" to "0", "batch_create_account" to "0", "main_base_enabled_c1" to "1",
            "start_league_settings_c1" to "1", "play_league_donation_c1" to "1"))
        InGamesVars.currentAccountNumber = 1
        fun set(key: String, value: String) { states.getValue(key + "_c1").value = value }
        for (layout in listOf("0", "1", "x")) {
            set("start_clan_league_new_size", layout)
            for (size in listOf("0", "1", "2", "11", "15", "30", "", "3", "invalid")) {
                set("start_clan_league_size", size)
                val want = when (layout) {
                    "0" -> mapOf("1" to 179, "15" to 179, "2" to 504, "30" to 504)
                    "1" -> mapOf("0" to 179, "11" to 179, "1" to 504, "15" to 504, "2" to 865, "30" to 865)
                    else -> emptyMap()
                }
                assertEquals("$layout $size", want[size], configuredLeagueChoice()?.x)
            }
        }
        set("start_clan_league_new_size", "1")
        set("start_clan_league_size", "1")
        set("start_league_settings", "0")
        assertEquals(null, configuredLeagueChoice())
        set("start_league_settings", "1")
        for (slot in 1..3) {
            set("league_donation_troop_$slot", slot.toString())
            set("league_donation_count_$slot", (slot * 2).toString())
        }
        fun troops() = configuredLeagueDonations().map { it.first to it.third }
        val names = listOf("戈仑冰人" to 2, "弓箭手" to 4, "烈焰锅炉" to 6)
        assertEquals(names, troops())
        for (slot in 1..3) {
            val rest = names.filterIndexed { index, _ -> index != slot - 1 }
            for (bad in listOf("0", "-1", "4", "x")) {
                set("league_donation_troop_$slot", bad)
                assertEquals(rest, troops())
            }
            set("league_donation_troop_$slot", slot.toString())
            for (bad in listOf("0", "-1", "x")) {
                set("league_donation_count_$slot", bad)
                assertEquals(rest, troops())
            }
            set("league_donation_count_$slot", "61")
            assertEquals(60, troops()[slot - 1].second)
            set("league_donation_count_$slot", (slot * 2).toString())
        }
        set("play_league_donation", "0")
        assertEquals(emptyList<Pair<String, Int>>(), troops())
        set("play_league_donation", "1")
        set("main_base_enabled", "0")
        assertEquals(null, configuredLeagueChoice())
        assertEquals(emptyList<Pair<String, Int>>(), troops())
        set("main_base_enabled", "1")
        for (mask in 0..7) {
            set("upgrade_all_gear", (mask and 1).toString())
            set("upgrade_equipments_quick", ((mask shr 1) and 1).toString())
            set("upgrade_equipments_by_hero", ((mask shr 2) and 1).toString())
            assertEquals(when (mask) {
                3 -> EquipmentUpgradeMode.QUICK
                5, 7 -> EquipmentUpgradeMode.BY_HERO
                else -> null
            }, equipmentUpgradeMode())
        }
        report("leagueLayouts=27 invalidLayout=blocked leagueSlots=3 invalidDonationInputs=24 equipmentModes=8 touches=0")
    }

    private fun export(): Map<String, String> =
        JsonParser.parseString(SchemaExporter.exportSchemasToJson(accountCount = 2, configCount = 2))
            .asJsonObject.entrySet().associate { it.key to it.value.asString }

    // These selectors are used by the actual feature code. No UI, storage, or gesture is invoked.
    @Test fun eachCatalogSwitchAndPriorityAffectsSelection() = fixture {
        load(mapOf("account_count" to "2", "account_profiles_version" to "1",
            "isopen1" to "0", "isopen2" to "0", "batch_create_account" to "0"))
        InGamesVars.currentAccountNumber = 1
        var switches = 0
        var priorities = 0
        fun checkSet(label: String, items: List<SettingDef>, ranked: Boolean = true, selected: () -> List<String>) {
            val keys = items.map { it.key }
            fun set(key: String, value: String) { states.getValue(key + "_c1").value = value }
            keys.forEach { set(it, "0") }
            assertEquals(label, emptyList<String>(), selected())
            for (key in keys) {
                set(key, "1")
                assertEquals(label + "/" + key, listOf(key), selected())
                set(key, "0")
                switches++
            }
            items.forEachIndexed { i, item ->
                set(item.key, "1")
                if (ranked) {
                    set(priorityKey(item), (items.size - i).toString())
                    priorities++
                }
            }
            assertEquals(label, if (ranked) keys.reversed() else keys, selected())
            report("catalog=$label count=${keys.size} oneHot=pass allOff=pass order=" +
                (if (ranked) "reverse" else "schema") + " keys=" + keys.joinToString(","))
        }
        for ((base, items) in listOf(BaseType.Main to MainBaseBuildings.all, BaseType.Builder to BuilderBaseBuildings.all)) {
            val defs = items.associateBy { it.displayName }
            checkSet("buildings_$base", items) {
                getOrderedList(ALL_BUILDINGS.distinct(), base).map { defs.getValue(it).key }
            }
        }
        val spells = MainBaseTroopsAndSpells.all.associateBy { it.displayName }
        checkSet("main_research", MainBaseTroopsAndSpells.all) {
            orderedResearchColors().map {
                val name = requireNotNull(it.name)
                check(MainBaseResearchMaxLevel.getMaxLevel(name) != null)
                spells.getValue(name).key
            }.distinct()
        }
        checkSet("builder_research", BuilderBaseTroops.all, false) { enabledBuilderTroops().map { it.value.key } }
        checkSet("pets", MainBasePets.all) { orderedEnabledPets().map { it.first.key } }
        val gear = MainBaseEquipments.all.associateBy { it.key }
        assertEquals(gear.keys.sorted(), HERO_ENTRIES.flatMap { hero -> hero.equipments.map { it.first } }.sorted())
        HERO_ENTRIES.forEachIndexed { i, hero ->
            checkSet("equipment_$i", hero.equipments.map { gear.getValue(it.first) }) {
                orderedEnabledEquipments(hero).map { it.first }
            }
        }
        assertEquals(207, switches)
        assertEquals(195, priorities)
        report("catalogSwitches=$switches priorities=$priorities total=${switches + priorities} gestures=0")
    }

    // Independent expected routing table. Select a single switch at a time through the
    // production profile reader. No action, plugin, or input is allowed to run in this test.
    @Test fun profileGatesDispatchOnlyTheExpectedSteps() = fixture {
        load(mapOf("account_count" to "2", "account_profiles_version" to "1",
            "isopen1" to "0", "isopen2" to "0", "batch_create_account" to "0"))
        val groups = mapOf(
            "collection.achievements" to "claim_achievement_gems",
            "collection.commission" to "claim_villager_commissions",
            "main_attack.train,main_attack.attack" to "auto_attack",
            "main_attack.tournament" to "play_tournament",
            "clan.capital" to "claim_capital_gold donate_capital_gold start_raid play_raid",
            "clan.league" to ("play_league start_league_settings play_league_donation " +
                "distribute_clan_league_rewards buy_builder_potion_with_league_medal buy_research_potion_with_league_medal"),
            "obstacles.main" to "remove_obstacles",
            "clan.join" to "auto_join_clan",
            "clan.request" to "request_reinforcement_setting",
            "clan.donate" to "donation_setting",
            "upgrade.main_walls" to "wall_upgrade_settings",
            "upgrade.main_buildings" to "build_setting",
            "main_research.research" to "research_setting",
            "heroes.upgrade" to "upgrade_wear_gear upgrade_all_gear upgrade_pets",
            "obstacles.builder" to "builder_base_remove_obstacles",
            "upgrade.builder_walls" to "builder_base_wall_upgrade_settings",
            "upgrade.builder_buildings" to "builder_base_build_setting",
            "builder_research.research" to "builder_base_research",
            "builder_attack.train,builder_attack.attack" to "builder_base_farming"
        )
        val gates = groups.flatMap { (steps, controls) ->
            controls.split(' ').map { it to steps.split(',') }
        }.toMap()
        val controls = gates.keys + "manual_training"
        val main = BaseType.Main
        val builder = BaseType.Builder
        val baseline = mapOf(
            main to listOf("core.enter_main", "core.zoom", "heroes.place", "tutorial.check"),
            builder to listOf("core.enter_builder", "collection.resources", "core.check_builder",
                "collection.otto", "core.check_builder", "core.check_builder")
        )
        val masters = mapOf(main to "main_base_enabled", builder to "builder_base_enabled")
        val fields = controls + masters.values
        fun set(key: String, account: Int, value: Boolean) {
            states.getValue("${key}_c$account").value = if (value) "1" else "0"
        }
        for (key in fields) for (account in 1..2) set(key, account, false)
        var plans = 0
        fun dispatch(world: BaseType, account: Int, disabled: String? = null): List<String> {
            InGamesVars.currentAccountNumber = account
            val list = mutableListOf<String>()
            check(runBlocking {
                runWorldSteps(world, feature = { it != disabled }, trace = {}) { step ->
                    list.add(step.id)
                    true
                }
            })
            plans++
            return list
        }
        for ((world, master) in masters) {
            val base = baseline.getValue(world)
            val other = if (world == main) builder else main
            set(master, 1, true)
            assertEquals(base, dispatch(world, 1))
            assertEquals(emptyList<String>(), dispatch(world, 2))
            for ((key, expected) in gates) {
                val owner = if (key.startsWith("builder_base_")) builder else main
                if (owner != world) continue
                set(key, 1, true)
                val active = dispatch(world, 1)
                assertEquals(key, base, active.filter { it in base })
                assertEquals(key, expected, active.filterNot { it in base })
                // A disabled module must also lose any unconditional step, such as heroes.place.
                val disabled = expected.first().substringBefore('.')
                assertEquals(key, base.filterNot { it.substringBefore('.') == disabled },
                    dispatch(world, 1, disabled))
                assertEquals(key, emptyList<String>(), dispatch(other, 1))
                set(master, 2, true)
                assertEquals(key, base, dispatch(world, 2))
                set(master, 2, false)
                set(master, 1, false)
                assertEquals(key, emptyList<String>(), dispatch(world, 1))
                set(master, 1, true)
                if (key == "auto_attack") {
                    set("manual_training", 1, true)
                    assertEquals(listOf("main_attack.attack"), dispatch(world, 1).filterNot { it in base })
                    set("manual_training", 1, false)
                }
                set(key, 1, false)
                report("gate=$key world=$world steps=${expected.joinToString(",")} pluginOff=blocked otherProfile=unchanged masterOff=blocked")
            }
            set(master, 1, false)
        }
        check(BotRuntime.job == null && !GlobalVars.isPlaying.value)
        report("routing=${gates.size} manual=1 masters=2 plans=$plans touches=0")
    }

    @Test fun roundTripEveryKeyWithOppositeProfiles() = fixture {
        val all = modules.flatMap { it.settings }
        assertEquals(all.size, all.distinctBy { it.key }.size)
        val baseline = mutableMapOf("account_count" to "2", "account_profiles_version" to "1")
        load(baseline)
        val defaults = export()
        val profileDefs = modules.filter { it.scope == Scope.PROFILE }.flatMap { it.settings }
        for (def in all) {
            assertEquals(def.displayName, Schema.getDisplayName(def.key))
            assertEquals(def.key, def.defaultValue.toString(), Schema.getDefaultValue(def.key))
        }
        for (def in profileDefs) {
            assertEquals(def.key, def.defaultValue.toString(), defaults["${def.key}_c2"])
            assertEquals(def.displayName, Schema.getDisplayName("${def.key}_c2"))
        }
        val sample = defaults.toMutableMap()
        modules.forEach { module ->
            module.settings.forEach { def ->
                val key = def.key
                when (module.scope) {
                    Scope.GLOBAL -> if (key !in setOf("account_count", "account_profiles_version", "config_count", "batch_create_account"))
                        sample[key] = if (sample[key] == "1") "0" else "1"
                    Scope.ACCOUNT -> if (key !in setOf("account_config", "qq_authorization_slot", "isopen")) {
                        sample[key + "1"] = "1"
                        sample[key + "2"] = "2"
                    }
                    Scope.PROFILE -> {
                        sample["${key}_c1"] = "0"
                        sample["${key}_c2"] = "1"
                    }
                }
            }
        }
        sample["isopen1"] = "0"
        sample["isopen2"] = "0"
        sample["batch_create_account"] = "0"
        load(sample)
        val reloaded = export()
        assertEquals(sample.size, reloaded.size)
        for ((key, value) in sample) assertEquals(key, value, reloaded[key])
        load(reloaded)
        modules.forEach { module ->
            for (def in module.settings) {
                val key = def.key
                when (module.scope) {
                    Scope.GLOBAL -> assertEquals(key, sample[key], getStaticConfig(key))
                    Scope.ACCOUNT -> for (id in 1..2) assertEquals(key, sample["$key$id"], getConfigOrStop("$key$id"))
                    Scope.PROFILE -> {
                        assertNotSame(key, states["${key}_c1"], states["${key}_c2"])
                        for (id in 1..2) {
                            InGamesVars.currentAccountNumber = id
                            assertEquals(key, sample["${key}_c$id"], getConfigRuntime(key))
                            assertEquals(key, id == 2, getBooleanConfigRuntime(key))
                        }
                        states.getValue("batch_create_account").value = "1"
                        assertEquals(key, "0", getConfigRuntime(key))
                        states.getValue("batch_create_account").value = "0"
                        val original = states.remove("${key}_c2")!!
                        assertEquals(key, def.defaultValue.toString(), getConfigRuntime(key))
                        states["${key}_c2"] = original
                    }
                }
            }
            report("module=${module.name} count=${module.settings.size} keys=" + module.settings.joinToString(",") { it.key })
        }
        assertEquals(reloaded, export())
        report("roundtrip=${all.size} profiles=${profileDefs.size} slots=${reloaded.size} savedToPlayer=false")
    }

    @Test fun syncWorldIsolationAndAllModuleTypes() = fixture {
        for (both in listOf(false, true)) {
            load(mapOf("account_count" to "2", "account_profiles_version" to "1"))
            modules.filter { it.scope == Scope.PROFILE }.forEach { module ->
                for (def in module.settings) {
                    states.getValue("${def.key}_c1").value = "1"
                    states.getValue("${def.key}_c2").value = "0"
                }
            }
            val before = export()
            assertEquals(1, ConfigManager.syncAccountProfiles(1, 1..2, both))
            val after = export()
            val changed = modules.filter { it.scope == Scope.PROFILE && (both || it.name.startsWith("MAIN_BASE_")) }
                .flatMap { it.settings }.map { "${it.key}_c2" }.toSet()
            assertEquals(changed, after.keys.filter { after[it] != before[it] }.toSet())
            for (key in changed) assertEquals(key, "1", after[key])
            assertEquals(0, ConfigManager.syncAccountProfiles(1, 1..1, both))
            report("sync includeBuilder=$both changed=${changed.size} sourceUnchanged=true")
        }
    }

    @Test fun migrationUsesOneSourceAndDoesNotRepeat() = fixture {
        load(mapOf("account_count" to "2", "account_config1" to "2", "account_config2" to "1",
            "no_builder_base_c2" to "1", "no_builder_base_c1" to "0", "after_kick_wait_minutes" to "19",
            "main_base_enabled_c1" to "0", "main_base_enabled_c2" to "1"))
        assertEquals("0", getStaticConfig("builder_base_enabled_c1"))
        assertEquals("1", getStaticConfig("builder_base_enabled_c2"))
        assertEquals("1", getStaticConfig("main_base_enabled_c1"))
        assertEquals("0", getStaticConfig("main_base_enabled_c2"))
        assertEquals("19", getStaticConfig(Schema.GLOBAL_SETTINGS.AFTER_KICK_COOLDOWN_MINUTES.key))
        val migrated = export()
        load(migrated)
        assertEquals(migrated, export())
        for (value in listOf("0", "-7", "999999999", "invalid", "")) {
            load(mapOf("account_count" to value))
            assertEquals(Schema.GLOBAL_SETTINGS.ACCOUNT_COUNT.defaultValue.toString(), getStaticConfig("account_count"))
        }
        report("migration=pass repeat=stable invalidCounts=5")
    }
}
