package com.coc.suncode.jar.code.universal

import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.jar.code.universal.smalltools.getBooleanConfigRuntime
import com.coc.suncode.jar.code.universal.smalltools.isGameAtFront
import com.coc.suncode.jar.ui.schema.Schema

internal enum class BattleRoute { NORMAL, RANKED, LEAGUE, BUILDER }

// A long-running match search must not inherit another account's permissions.
// Keep ranked, league and builder independent of the ordinary attack switch.
internal class BattleAccess(private val route: BattleRoute) {
    private val account = InGamesVars.currentAccountNumber
    private val version = InGamesVars.currentGameVersion
    private val batch = GlobalVars.configStates[Schema.GLOBAL_SETTINGS.BATCH_CREATE_ACCOUNT.key]?.value

    fun allowed(playing: Boolean, switching: Boolean): Boolean {
        if (!playing || switching || account != InGamesVars.currentAccountNumber ||
            version != InGamesVars.currentGameVersion) return false
        val config = GlobalVars.configStates
        if (config[Schema.GLOBAL_SETTINGS.BATCH_CREATE_ACCOUNT.key]?.value != batch) return false
        // Match MainScript: the explicit creation range uses profile 1 instead of the normal list.
        if (batch != "1" && (batch != "0" || config[Schema.ACCOUNT_SETTINGS.ISOPEN.key + account]?.value != "1")) return false
        if (route == BattleRoute.BUILDER) {
            return getBooleanConfigRuntime(Schema.BUILDER_BASE_SETTINGS.ENABLED.key) &&
                getBooleanConfigRuntime(Schema.BUILDER_BASE_SETTINGS.BUILDER_BASE_FARMING.key)
        }
        if (!getBooleanConfigRuntime(Schema.MAIN_BASE_SETTINGS.ENABLED.key)) return false
        val key = when (route) {
            BattleRoute.NORMAL -> Schema.MAIN_BASE_SETTINGS.AUTO_ATTACK.key
            BattleRoute.RANKED -> Schema.MAIN_BASE_SETTINGS.PLAY_TOURNAMENT.key
            BattleRoute.LEAGUE -> Schema.MAIN_BASE_SETTINGS.PLAY_LEAGUE.key
            BattleRoute.BUILDER -> return false
        }
        return getBooleanConfigRuntime(key)
    }

    fun enabled() = allowed(GlobalVars.isPlaying.value, GlobalVars.isSwitchingAccount)

    suspend fun present(): Boolean {
        if (enabled() && isGameAtFront() && enabled()) return true
        ShowMessage.record("VillageCheck stage=battle_access action=blocked result=$route")
        return false
    }
}

// The same action, position and permissions must survive the second recognition pass.
internal suspend fun <T : Any> sameBattleTarget(
    first: T, active: suspend () -> Boolean, locate: suspend () -> T?
): Boolean = active() && locate() == first && active()
