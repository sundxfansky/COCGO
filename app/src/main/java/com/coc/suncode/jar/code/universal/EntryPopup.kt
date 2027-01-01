package com.coc.suncode.jar.code.universal

import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.jar.code.colorschema.ColorSchema
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.smalltools.baseOnFrame

internal data class EntryPoint(val x: Int, val y: Int, val waitMs: Int = 500)
internal data class EntryPopup(
    val screen: VillageScreen, val action: String, val points: List<EntryPoint>,
    val base: BaseType? = null, val marker: Int = -1
)

// A cached decision never grants permission for a second gesture. Both the screen and the target
// must still match, including a change from "claim" to "close" after an account setting changes.
internal suspend fun applyPopup(
    expected: EntryPopup, active: suspend () -> Boolean,
    observe: suspend () -> EntryPopup?, tap: suspend (EntryPoint) -> Unit
): Int {
    var sent = 0
    for (point in expected.points) {
        if (point.x !in 0..1279 || point.y !in 0..719 || !active() || observe() != expected || !active()) break
        tap(point)
        sent++
    }
    return sent
}

internal fun dailyAction(main: Boolean, claim: Boolean, x: Int, y: Int): EntryPopup {
    val allowed = main && claim
    return EntryPopup(VillageScreen.UNKNOWN, if (allowed) "claim_daily" else "close_daily",
        listOf(if (allowed) EntryPoint(622, 492, 2000) else EntryPoint(x, y)))
}

// Only an independently identified close control can dismiss these screens.
internal suspend fun overlayPopup(frame: CaptureResult, screen: VillageScreen): EntryPopup? {
    if (!validVillageFrame(frame) || !screen.canDismiss) return null
    fun single(action: String, point: EntryPoint, base: BaseType? = null) =
        EntryPopup(screen, action, listOf(point), base)
    return when {
        screen.earnedReward -> {
            if (GlobalVars.isSwitchingAccount || !GlobalVars.isPlaying.value ||
                InGamesVars.currentGameVersion != GameVersion.CN) return null
            if (screen == VillageScreen.STAR_BONUS) {
                if (!starBonus(frame)) return null
                return single("star_bonus", EntryPoint(644, 564, 950), BaseType.Main)
            }
            // The remaining attempts are part of the identity rechecked before each tap.
            val reward = rewardStep(frame) ?: return null
            val button = reward.screen
            EntryPopup(screen, "reward_" + button.name.lowercase(),
                listOf(EntryPoint(button.x, button.y, 1350)), BaseType.Main, reward.left)
        }
        screen == VillageScreen.FIND_MATCH -> single("close_search_panel", EntryPoint(1090, 130))
        screen.resourceInfo -> {
            val base = baseOnFrame(frame) ?: return null
            if (base == BaseType.Builder && screen == VillageScreen.DARK_INFO) return null
            val point = if (base == BaseType.Builder) EntryPoint(1152, if (screen == VillageScreen.GOLD_INFO) 36 else 87)
                else EntryPoint(953, 12)
            single("close_info", point, base)
        }
        screen.settingsWindow && hasSettingsClose(frame) -> single("close_settings", EntryPoint(1119, 60))
        screen == VillageScreen.CARD_PROMO -> {
            if (InGamesVars.currentGameVersion != GameVersion.CN || !cardPromo(frame)) return null
            single("close_card_promo", EntryPoint(1107, 76, 850))
        }
        screen == VillageScreen.SKIN_PROMO -> {
            if (InGamesVars.currentGameVersion != GameVersion.CN || !skinPromo(frame)) return null
            single("close_skin_promo", EntryPoint(1107, 76, 850))
        }
        screen == VillageScreen.WELCOME -> single("dismiss", EntryPoint(652, 601, 650))
        screen.panel -> {
            val close = findMultiColors(MyColors.NewUpgradeList, byteBuffer = frame, increment = 1) ?: return null
            single("close_panel", EntryPoint(close.x, close.y, 450))
        }
        else -> null
    }
}

private val legacySchemas by lazy {
    listOf(MyColors.ExclusiveGift, MyColors.MorePointCoupon, MyColors.CNAd, MyColors.ClanChat,
        MyColors.OldShopButton, MyColors.NewShopButton, MyColors.CNProsperity, MyColors.MagicalItem,
        MyColors.CNPuppetAd, MyColors.CNBackFromAwards, MyColors.CollectChest, MyColors.EditModeWrench,
        MyColors.ChestRewardContinue, MyColors.ClanLeagueReturnCamp, MyColors.CNCultivationAd,
        MyColors.TencentQinglongAd, MyColors.TencentOrangeCross)
}

// No home, transition, battle, connection prompt or already classified sheet may enter this branch.
internal suspend fun legacyPopup(
    frame: CaptureResult, main: Boolean, daily: Boolean, builder: Boolean
): EntryPopup? {
    if (!validVillageFrame(frame) || promoClose(frame) || villageScreen(frame) != VillageScreen.UNKNOWN) return null
    suspend fun match(schema: ColorSchema) = findMultiColors(schema, byteBuffer = frame, increment = 1)
    fun plan(action: String, vararg points: EntryPoint) =
        EntryPopup(VillageScreen.UNKNOWN, action, points.toList())

    // These screens can contain a destructive choice. Do not commit or discard a layout for the player.
    if (match(MyColors.CancelEditMode) != null) return plan("review_edit")
    match(MyColors.DailyLoginReward)?.let { return dailyAction(main, daily, it.x, it.y) }
    if (match(MyColors.ReturnAwards) != null) {
        val close = EntryPoint(1077, 101)
        if (!main || !daily) return plan("close_return", close)
        return plan("claim_return", EntryPoint(257, 297), EntryPoint(464, 307), EntryPoint(662, 305),
            EntryPoint(267, 512), EntryPoint(466, 511), EntryPoint(654, 515), EntryPoint(882, 513), close)
    }
    for ((index, schema) in legacySchemas.withIndex()) {
        val point = match(schema) ?: continue
        if (schema == MyColors.CollectChest && (!main || !daily)) return plan("review_chest")
        return EntryPopup(VillageScreen.UNKNOWN, "close_known_popup",
            listOf(EntryPoint(point.x, point.y, 1000)), marker = index)
    }
    if (main) match(MyColors.UpgradeTHArrow)?.let {
        return plan("tutorial_hint", EntryPoint(it.x + 50, it.y + 100))
    }
    if (builder && match(MyColors.CollectElixirCartTutorial) != null) {
        return plan("cart_tutorial", EntryPoint(644, 377), EntryPoint(946, 601, 300))
    }
    if (match(MyColors.TencentChildProtection) != null) return plan("close_notice", EntryPoint(1011, 87))
    if (match(MyColors.TrainingPageGlobal) != null) {
        // The bottom bar alone also appears on non-army pages.
        val independent = listOf(MyColors.DeleteAll1, MyColors.DeleteAll2, MyColors.DeleteAll3, MyColors.EditArmyButton)
        if (independent.any { match(it) != null }) return plan("close_training", EntryPoint(1232, 65, 300))
    }
    if (match(MyColors.TrainingPage) != null) {
        return plan("close_training_tab", EntryPoint(219, 139, 1000), EntryPoint(1232, 65, 300))
    }
    if (MyColors.BattleRewardSchemas.any { match(it) != null }) {
        if (!main) return plan("review_reward")
        return plan("battle_reward", EntryPoint(920, 365, 1000))
    }
    return null
}
