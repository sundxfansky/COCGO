package com.coc.suncode.jar.code.universal

import com.coc.suncode.jar.code.universal.buildings.walls.ResourcesPercentage
import com.coc.suncode.jar.code.universal.recognizer.Resources
import com.coc.suncode.jar.code.universal.buildings.BaseType

enum class BuilderMode { STOP, GOLD, CART }

// A successful return to the village is not proof that the training editor worked.
// The feature boundary is Boolean, so carry this separate fact only for the current world pass.
internal object TrainingGuard {
    @Volatile private var blocked: BaseType? = null
    fun reset() { blocked = null }
    fun unavailable(world: BaseType) { blocked = world }
    fun ready(world: BaseType) = blocked != world
}

// Re-evaluate the settings and the foreground after a potentially slow OCR or transition.
internal suspend fun deployConfirmed(
    battleVisible: Boolean,
    enabled: () -> Boolean,
    foreground: suspend () -> Boolean,
    deploy: suspend () -> Unit
): Boolean {
    if (!battleVisible || !enabled() || !foreground() || !enabled()) return false
    deploy()
    return true
}

internal enum class BattleResult { HOME, RETURN, ACTIVE, WAIT }

// A failed read is not a reason to spend gold searching for a different opponent.
internal suspend fun readOpponentLoot(
    current: suspend () -> Boolean, read: suspend () -> Resources?, settle: suspend () -> Unit
): Resources? {
    if (!current()) return null
    val first = read()
    if (first != null) return if (current()) first else null
    settle()
    if (!current()) return null
    val second = read() ?: return null
    return if (current()) second else null
}

internal fun battleResult(
    home: Boolean, returnButton: Boolean, active: Boolean
): BattleResult = when {
    home -> BattleResult.HOME
    active && returnButton -> BattleResult.WAIT
    returnButton -> BattleResult.RETURN
    active -> BattleResult.ACTIVE
    else -> BattleResult.WAIT
}

internal fun adjustedRequirement(target: Int, observed: Int, count: Int, remembered: Boolean): Int {
    if (target <= 0 || observed < 0 || count < 1) return target
    val prior = if (remembered) count.toLong() else count - 1L
    return ((target * prior + observed) / (prior + 1L)).toInt()
}

fun builderMode(
    enabled: Boolean, levels: ResourcesPercentage?, stopIfFull: Boolean, trophy: Boolean, cart: Boolean
): BuilderMode = when {
    !enabled || levels == null || levels.gold !in 0..100 || levels.elixir !in 0..100 -> BuilderMode.STOP
    stopIfFull && levels.gold >= 96 && levels.elixir >= 96 -> BuilderMode.STOP
    trophy -> BuilderMode.GOLD
    cart || levels.gold >= 96 -> BuilderMode.CART
    else -> BuilderMode.GOLD
}

suspend fun runBuilderRounds(
    count: Int,
    decide: suspend () -> BuilderMode,
    battle: suspend (BuilderMode, Int, Int) -> Boolean,
    collect: suspend () -> Boolean
): Boolean {
    if (count <= 0) return true
    repeat(count) { i ->
        val mode = decide()
        if (mode == BuilderMode.STOP) return true
        if (!battle(mode, i + 1, count)) return false
        if ((i + 1) % 5 == 0 && !collect()) return false
    }
    return true
}

suspend fun runBuilderTraining(
    enabled: Boolean, due: suspend () -> Boolean, train: suspend () -> Boolean,
    recover: suspend () -> Boolean, completed: suspend () -> Unit, unavailable: () -> Unit = {}
): Boolean {
    if (!enabled || !due()) return true
    val trained = train()
    if (!recover()) return false
    if (trained) completed() else unavailable()
    return true
}

fun matchesOpponent(target: Resources, loot: Resources?, dynamic: Boolean, samples: Int): Boolean {
    if (target.gold < 0 || target.elixir < 0 || target.darkElixir < 0) return false
    if (!dynamic && target == Resources()) return true
    if (loot == null || (dynamic && samples < 3)) return false
    return loot.gold >= target.gold && loot.elixir >= target.elixir && loot.darkElixir >= target.darkElixir
}

fun needsDonationFarming(
    automatic: Boolean, inProgress: Boolean, levels: ResourcesPercentage?, dark: Int?, low: Int, high: Int
): Boolean {
    if (!automatic || levels == null || low !in 1..100 || high !in low..100 ||
        levels.elixir !in 0..100 || (dark != null && dark !in 0..100)) return false
    val threshold = if (inProgress) high else low
    return levels.elixir < threshold || (dark != null && dark < threshold)
}
