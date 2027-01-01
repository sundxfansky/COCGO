package com.coc.suncode.jar.code.universal

import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.features.FeatureRuntime
import com.coc.suncode.jar.ui.schema.SettingDef
import com.coc.suncode.jar.ui.schema.details.BuilderBaseSettings as Builder
import com.coc.suncode.jar.ui.schema.details.MainBaseSettings as Main

// Core gates are checked before loading a plug-in. An older installed plug-in must also respect
// the user's world, training and attack switches. Re-read each gate just before dispatch.
internal data class WorldStep(
    val feature: String,
    val action: String,
    val anyOf: List<SettingDef> = emptyList(),
    val unless: SettingDef? = null
) {
    val id get() = "$feature.$action"
}

private fun step(feature: String, action: String, vararg gates: SettingDef, unless: SettingDef? = null) =
    WorldStep(feature, action, gates.toList(), unless)

internal val mainSteps = listOf(
    step("core", "enter_main"),
    step("collection", "achievements", Main.CLAIM_ACHIEVEMENT_GEMS),
    step("collection", "commission", Main.CLAIM_VILLAGER_COMMISSIONS),
    step("core", "zoom"),
    step("main_attack", "train", Main.AUTO_ATTACK, unless = Main.MANUAL_TRAINING),
    step("main_attack", "attack", Main.AUTO_ATTACK),
    step("main_attack", "tournament", Main.PLAY_TOURNAMENT),
    step("clan", "capital", Main.CLAIM_CAPITAL_GOLD, Main.DONATE_CAPITAL_GOLD, Main.START_RAID, Main.PLAY_RAID),
    step("clan", "league", Main.PLAY_LEAGUE, Main.START_LEAGUE_SETTINGS, Main.PLAY_LEAGUE_DONATION,
        Main.DISTRIBUTE_CLAN_LEAGUE_REWARDS, Main.BUY_BUILDER_POTION_WITH_LEAGUE_MEDAL,
        Main.BUY_RESEARCH_POTION_WITH_LEAGUE_MEDAL),
    step("obstacles", "main", Main.REMOVE_OBSTACLES),
    step("clan", "join", Main.AUTO_JOIN_CLAN),
    step("clan", "request", Main.REQUEST_REINFORCEMENT_SETTING),
    step("clan", "donate", Main.DONATION_SETTING),
    step("upgrade", "main_walls", Main.WALL_UPGRADE_SETTINGS),
    step("upgrade", "main_buildings", Main.BUILD_SETTING),
    step("main_research", "research", Main.RESEARCH_SETTING),
    step("heroes", "place"),
    step("tutorial", "check"),
    step("heroes", "upgrade", Main.UPGRADE_WERA_GEAR, Main.UPGRADE_ALL_GEAR, Main.UPGRADE_PETS)
)

internal val builderSteps = listOf(
    step("core", "enter_builder"),
    step("collection", "resources"),
    step("core", "check_builder"),
    step("collection", "otto"),
    step("obstacles", "builder", Builder.BUILDER_BASE_REMOVE_OBSTACLES),
    step("core", "check_builder"),
    step("upgrade", "builder_walls", Builder.BUILDER_BASE_WALL_UPGRADE_SETTINGS),
    step("upgrade", "builder_buildings", Builder.BUILDER_BASE_BUILD_SETTING),
    step("builder_research", "research", Builder.BUILDER_BASE_RESEARCH),
    step("core", "check_builder"),
    step("builder_attack", "train", Builder.BUILDER_BASE_FARMING),
    step("builder_attack", "attack", Builder.BUILDER_BASE_FARMING)
)

internal suspend fun runWorldSteps(
    world: BaseType,
    setting: (String) -> Boolean = ::getBooleanConfigRuntime,
    feature: (String) -> Boolean = FeatureRuntime::isEnabled,
    trace: (String) -> Unit = { ShowMessage.record("PlannerQA $it") },
    dispatch: suspend (WorldStep) -> Boolean
): Boolean {
    val builder = world == BaseType.Builder
    val master = if (builder) Builder.ENABLED else Main.ENABLED
    val steps = if (builder) builderSteps else mainSteps
    TrainingGuard.reset()
    for (step in steps) {
        if (!setting(master.key)) {
            trace("world=$world action=skip_world")
            return true
        }
        val reason = when {
            step.action in setOf("attack", "tournament") && !TrainingGuard.ready(world) -> "skip_training"
            step.anyOf.isNotEmpty() && step.anyOf.none { setting(it.key) } -> "skip_setting"
            step.unless?.let { setting(it.key) } == true -> "skip_manual"
            step.feature != "core" && !feature(step.feature) -> "skip_plugin"
            else -> null
        }
        if (reason != null) {
            trace("world=$world step=${step.id} action=$reason")
            continue
        }
        trace("world=$world step=${step.id} action=dispatch")
        if (!dispatch(step)) {
            // A village without an unlocked builder base can still proceed to its main village.
            val optional = builder && step.id == "core.enter_builder"
            trace("world=$world step=${step.id} action=" + if (optional) "skip_unavailable" else "stop_failed")
            return optional
        }
    }
    trace("world=$world action=complete")
    return true
}
