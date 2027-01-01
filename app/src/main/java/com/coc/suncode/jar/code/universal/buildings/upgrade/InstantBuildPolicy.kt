package com.coc.suncode.jar.code.universal.buildings.upgrade

import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.getConfigRuntime
import com.coc.suncode.jar.ui.schema.Schema

internal data class BuildLimit(val account: Int, val exclusive: Int)
internal data class BuildQuote(val cost: Int, val x: Int, val y: Int)
internal enum class InstantResult { SKIP, REVIEW, CONFIRMED }

// This setting only applies to main-village placement. It is distinct from the tutorial toggle.
internal fun buildLimit(): BuildLimit? {
    val main = Schema.MAIN_BASE_SETTINGS
    if (!getBooleanConfigRuntime(main.ENABLED.key) || !getBooleanConfigRuntime(main.BUILD_SETTING.key) ||
        !getBooleanConfigRuntime(main.INSTANT_UPGRADE.key)) return null
    val value = getConfigRuntime(main.INSTANT_UPGRADE_THRESHOLD.key).toIntOrNull() ?: return null
    return if (value > 1) BuildLimit(InGamesVars.currentAccountNumber, value) else null
}

// An empty OCR result has no numeric fallback, even if the configured limit is very large.
internal fun verifiedGemCost(digits: List<Int>, label: String): Int? {
    if (digits.isEmpty() || digits.first() == 0 || digits.any { it !in 0..9 }) return null
    val price = digits.joinToString("")
    if (label.trim() != price) return null
    return price.toIntOrNull()?.takeIf { it > 0 }
}

// Generic green buttons are also used to buy resources and confirm unrelated actions.
internal fun finishPromptCost(message: String): Int? {
    val text = message.filterNot(Char::isWhitespace)
    if (listOf("购买", "不足", "补齐", "取消升级", "道具", "资源", "招募").any { it in text }) return null
    if (listOf("立即完成", "立即结束", "立刻完成", "立即建造").none { it in text }) return null
    val amount = Regex("[0-9]+").findAll(text).singleOrNull()?.value ?: return null
    if (amount.startsWith("0") || !Regex("(?:花费|消耗)" + amount + "(?:颗|个)?宝石").containsMatchIn(text)) return null
    return amount.toIntOrNull()
}

// Require two agreeing observations on each screen. Never confirm a stale quote or replay a tap.
internal suspend fun guardedInstantBuild(
    limit: () -> BuildLimit?, foreground: suspend () -> Boolean,
    quote: suspend () -> BuildQuote?, open: suspend (BuildQuote) -> Unit,
    confirmation: suspend () -> Int?, submit: suspend () -> Unit,
    settle: suspend () -> Unit
): InstantResult {
    val initial = limit() ?: return InstantResult.SKIP
    suspend fun current() = foreground() && initial == limit()
    if (!current()) return InstantResult.SKIP
    val first = quote() ?: return InstantResult.SKIP
    if (first.cost !in 1 until initial.exclusive) return InstantResult.SKIP
    settle()
    if (!current() || quote() != first || !current()) return InstantResult.SKIP
    open(first)
    if (!current() || confirmation() != first.cost) return InstantResult.REVIEW
    settle()
    if (!current() || confirmation() != first.cost || !current()) return InstantResult.REVIEW
    submit()
    return InstantResult.CONFIRMED
}
