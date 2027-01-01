package com.coc.suncode.jar.code.mainbase.league

import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.jar.code.universal.colors.findMultiColorsUntil
import com.coc.suncode.jar.code.universal.enterMainScreen
import com.coc.suncode.jar.code.universal.smalltools.StorageKeys
import com.coc.suncode.jar.code.universal.smalltools.checkMemoryFile
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.getConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.code.universal.smalltools.writeMemory
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.ui.schema.Schema

// Reject a size that cannot be selected on the configured layout, including bad legacy values.
internal fun registrationColumn(size: String, hasEleven: Boolean): Int? = when (size) {
    "0", "11" -> if (hasEleven) 179 else null
    "1", "15" -> if (hasEleven) 504 else 179
    "2", "30" -> if (hasEleven) 865 else 504
    else -> null
}

internal data class LeagueChoice(val size: String, val hasEleven: Boolean, val x: Int)

internal fun configuredLeagueChoice(): LeagueChoice? {
    if (!getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.ENABLED.key) ||
        !getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.START_LEAGUE_SETTINGS.key)) return null
    val size = getConfigRuntime(Schema.MAIN_BASE_SETTINGS.START_CLAN_LEAGUE_SIZE.key)
    val hasEleven = when (getConfigRuntime(Schema.MAIN_BASE_SETTINGS.START_CLAN_LEAGUE_NEW_SIZE.key)) {
        "0" -> false
        "1" -> true
        else -> return null
    }
    return registrationColumn(size, hasEleven)?.let { LeagueChoice(size, hasEleven, it) }
}

suspend fun startClanLeague(): Boolean {
    // 1. Check if START_CLAN_LEAGUE config is enabled
    if (!getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.START_LEAGUE_SETTINGS.key)) {
        return true
    }

    val choice = configuredLeagueChoice() ?: run {
        ShowMessage.record("VillageCheck stage=league_registration action=skip_layout")
        ShowMessage("所选联赛人数与已开放人数不匹配，已跳过报名")
        return true
    }
    val account = InGamesVars.currentAccountNumber
    suspend fun current() = isGameAtFront() && account == InGamesVars.currentAccountNumber &&
        configuredLeagueChoice() == choice && isInLeagueRegistrationPeriod()
    // 2. Check if within registration period
    if (!isInLeagueRegistrationPeriod()) {
        ShowMessage("当前不在联赛报名期，跳过开启联赛")
        return true
    }

    // 3. Cooldown check (once per day, 1440 minutes)
    val storageKey = StorageKeys.withAccountNumber(StorageKeys.START_CLAN_LEAGUE, InGamesVars.currentAccountNumber)
    if (!checkMemoryFile(storageKey, 1440)) {
        ShowMessage("今日已检测开启部落联赛，暂不重复执行")
        return true
    }

    if (!openLeaguePage()) return enterMainScreen()
    findMultiColorsUntil(schemas = listOf(MyColors.ClanWarEndButton), duration = 800)?.let {
        TouchActions.tap(it.x, it.y)
    }

    val start = findMultiColorsUntil(schemas = listOf(MyColors.StartClanLeagueButton), duration = 3000)
        ?: return enterMainScreen()
    if (!current()) return false
    TouchActions.tap(start.x, start.y)
    val confirmSchemas = listOf(MyColors.ConfirmClanLeagueRegistration)
    if (findMultiColorsUntil(schemas = confirmSchemas, duration = 2000) == null) return enterMainScreen()

    if (!current()) return false
    TouchActions.tap(choice.x, 504)

    val confirm = findMultiColorsUntil(schemas = confirmSchemas, duration = 2000) ?: return enterMainScreen()
    if (!current()) return false
    TouchActions.tap(confirm.x, confirm.y, delayTime = 500)
    val submitted = findMultiColorsUntil(schemas = confirmSchemas, duration = 300) == null
    val returned = enterMainScreen()
    if (submitted && returned) {
        writeMemory(storageKey, (System.currentTimeMillis() / 60_000).toString())
        ShowMessage("已提交部落联赛报名")
    }
    return returned
}
