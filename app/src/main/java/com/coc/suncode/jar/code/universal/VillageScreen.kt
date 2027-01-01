package com.coc.suncode.jar.code.universal

import com.coc.suncode.core.system.screencapture.ScreenCaptureManager.CaptureResult
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.colorschema.VillageControls
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.smalltools.baseOnFrame
import kotlin.math.abs

/** A popup can leave the worker and hammer visible. Classify the overlay before trusting either. */
internal enum class VillageScreen(val base: BaseType? = null) {
    INVALID, LOADING, DIALOG, WELCOME, SKIN_PROMO, CARD_PROMO, STAR_BONUS, BUILDINGS, RESEARCH, EQUIPMENT, PETS, PANEL,
    PROFILE, SETTINGS, MORE_SETTINGS, ARMY, GOLD_INFO, ELIXIR_INFO, DARK_INFO, BATTLE, FIND_MATCH, UNKNOWN,
    ARMY_EDITOR, ARMY_CONFIRM, TROOP_DRAWER, SETTLEMENT, REWARD, HOME, MAIN(BaseType.Main), BUILDER(BaseType.Builder);

    val home get() = base != null || this == HOME
    val panel get() = this == BUILDINGS || this == RESEARCH || this == EQUIPMENT || this == PETS
    val settingsWindow get() = this == PROFILE || this == SETTINGS || this == MORE_SETTINGS
    val resourceInfo get() = this == GOLD_INFO || this == ELIXIR_INFO || this == DARK_INFO
    val earnedReward get() = this == STAR_BONUS || this == REWARD
    val launchOverlay get() = this == SKIN_PROMO || this == CARD_PROMO || this == WELCOME || earnedReward
    val canDismiss get() = panel || settingsWindow || resourceInfo || this == FIND_MATCH || launchOverlay
}

// All coordinates in this recognizer are for the 1280×720 game viewport, outside the launcher.
internal fun validVillageFrame(f: CaptureResult): Boolean =
    f.width == 1280 && f.height == 720 && f.pixelStride == 4 &&
        f.rowStride >= 4 * f.width && f.buffer.limit() >= (f.height - 1L) * f.rowStride + f.width * 4L

internal fun CaptureResult.near(x: Int, y: Int, color: Int, tolerance: Int = 18): Boolean {
    val start = y * rowStride + x * pixelStride
    return (0..2).all { channel ->
        val actual = buffer.get(start + channel).toInt() and 255
        abs(actual - (color shr (16 - 8 * channel) and 255)) <= tolerance
    }
}

// The checked map and the builder axes share the same yellow frame. Require both the
// parchment and either the green check or the red banner, as well as the main village without an overlay.
internal fun checkedMainMap(f: CaptureResult, screen: VillageScreen): Boolean =
    screen == VillageScreen.MAIN && validVillageFrame(f) &&
        f.near(25, 597, 0xfccb0d) && f.near(31, 639, 0xffd01d) &&
        f.near(125, 594, 0xfacb0d) && f.near(142, 678, 0xfcba0f) &&
        f.near(40, 691, 0xfcb60f) && f.near(131, 691, 0xfcb60f) &&
        f.near(45, 636, 0xfcf0d3) && f.near(58, 636, 0xfff6db) &&
        ((f.near(87, 626, 0x91d436) && f.near(91, 615, 0xaae250)) ||
            (f.near(80, 597, 0xffdb42) && f.near(80, 610, 0xbc4e26) &&
                f.near(91, 615, 0xf36337) && f.near(87, 626, 0xffc230) &&
                f.near(90, 633, 0x9e3e20) && f.near(75, 631, 0x963c22))) &&
        f.near(97, 651, 0xf9ebca) && f.near(111, 639, 0xf6eacd)

// This is only a hint for OCR. A flat dark background is never enough to authorize a tap.
internal fun hasIdleDialogBackground(f: CaptureResult): Boolean = validVillageFrame(f) && with(f) {
    near(270, 240, 0x1d2024, 3) && near(979, 254, 0x1d2024, 3) &&
        near(290, 374, 0x1d2024, 3) && near(1005, 419, 0x1d2024, 3) &&
        near(335, 488, 0x1d2024, 3) && near(964, 483, 0x1d2024, 3) &&
        !near(235, 240, 0x1d2024, 3) && !near(1050, 255, 0x1d2024, 3)
}

// There are four tabs in the main village and two double-width tabs in the builder village.
// An unrecognized sheet with only a matching X must neither be scanned nor dismissed.
private fun selectedTab(f: CaptureResult): Int {
    if (!validVillageFrame(f)) return 0
    var mask = 0
    for (x in intArrayOf(977, 1057, 1152, 1248)) {
        mask = (mask shl 1) or when {
            f.near(x, 708, 0x9f8a7c, 13) -> 1
            f.near(x, 708, 0x746258, 13) -> 0
            else -> return 0
        }
    }
    return mask
}

internal fun panelBase(f: CaptureResult): BaseType? = when (selectedTab(f)) {
    0b1000, 0b0100, 0b0010, 0b0001 -> BaseType.Main
    0b1100, 0b0011 -> BaseType.Builder
    else -> null
}

internal fun upgradeTab(f: CaptureResult): VillageScreen {
    if (!validVillageFrame(f)) return VillageScreen.INVALID
    return when (selectedTab(f)) {
        0b1000, 0b1100 -> VillageScreen.BUILDINGS
        0b0100, 0b0011 -> VillageScreen.RESEARCH
        0b0010 -> VillageScreen.EQUIPMENT
        0b0001 -> VillageScreen.PETS
        else -> VillageScreen.PANEL
    }
}

internal fun hasSettingsClose(f: CaptureResult): Boolean = validVillageFrame(f) &&
    f.near(1130, 43, 0xfb7f82) && f.near(1119, 60, 0xfcfcfc) && f.near(1101, 48, 0xf45257)

// Distinguish the scrolling inset from the normal settings page underneath the same tab strip.
internal fun hasMoreSettingsList(f: CaptureResult): Boolean = hasSettingsClose(f) &&
    f.near(163, 56, 0x797165) && f.near(383, 54, 0x797165) &&
    f.near(1035, 50, 0xe7e9e1) && f.near(1004, 36, 0xe7e9e1) &&
    f.near(175, 111, 0xe7e9e1) && f.near(195, 639, 0xe7e9e1) &&
    f.near(1041, 180, 0xd2d2d2, 8) && f.near(260, 358, 0xd2d2d2, 8) &&
    f.near(1042, 611, 0xd2d2d2, 8)

internal fun resourceInfo(f: CaptureResult): VillageScreen? {
    if (!validVillageFrame(f)) return null
    // Builder popovers have a split white top border. The main village uses a two-tone sheet.
    for ((top, type) in listOf(60 to VillageScreen.GOLD_INFO, 114 to VillageScreen.ELIXIR_INFO)) {
        if (intArrayOf(1004, 1020, 1050, 1220, 1247, 1253).all { f.near(it, top, 0xe3e5e6, 9) } &&
            !f.near(1140, top, 0xe3e5e6) && !f.near(1050, top + 1, 0xe3e5e6)) return type
    }
    for ((top, type) in listOf(59 to VillageScreen.GOLD_INFO, 108 to VillageScreen.ELIXIR_INFO,
        157 to VillageScreen.DARK_INFO)) {
        if (type == VillageScreen.DARK_INFO) {
            if (intArrayOf(1012, 1052, 1080).all {
                f.near(it, top, 0xd1cdc0, 9) && f.near(it, top + 31, 0xd1cdc0, 9) &&
                    f.near(it, top + 88, 0xb8a99a, 9)
            } && f.near(934, 175, 0x312032) && f.near(934, 202, 0xfece42)) return type
            continue
        }
        if (intArrayOf(980, 1012, 1052).all {
            f.near(it, top, 0xd1cdc0, 9) && f.near(it, top + 31, 0xd1cdc0, 9) &&
                f.near(it, top + 88, 0xb8a99a, 9)
        }) return type
    }
    return null
}

// These frames are never actionable. Treat black capture buffers and splash logos as a wait,
// not a home page, tutorial, or a confirmation dialog.
internal fun loadingFrame(f: CaptureResult): Boolean {
    if (!validVillageFrame(f)) return false
    // Faded scout buttons behind the returning clouds are never actionable.
    if (f.near(25, 525, 0xefced1, 20) && f.near(37, 551, 0xe4bdbf, 20) &&
        f.near(143, 530, 0xf5cfd1, 20) && f.near(153, 548, 0xe7b6b8, 20) &&
        f.near(1144, 482, 0xece1c1, 20) && f.near(1258, 505, 0xf2ecd6, 20) &&
        f.near(1164, 554, 0xecd0bd, 20) && f.near(1229, 548, 0xebd6cb, 20)) return true
    if (f.near(592, 82, 0xc4becf) && f.near(736, 195, 0x8888a5) &&
        f.near(740, 373, 0x29214d) && f.near(1020, 292, 0xa9aee0) &&
        f.near(985, 54, 0x2d3a56) && f.near(1175, 18, 0x2e3747)) return true
    return intArrayOf(75, 190, 370, 890, 1080, 1210).all { x ->
        intArrayOf(160, 260, 380, 490).all { y -> f.near(x, y, 0, 8) }
    }
}

// The already-earned CN star bonus arrives after the first home frames. Match the
// five stars, all six currency icons, the wooden border and the single gift button.
internal fun starBonus(f: CaptureResult): Boolean = validVillageFrame(f) && with(f) {
    near(218, 213, 0x935b1f) && near(1063, 226, 0xf8d979) &&
        near(285, 302, 0x654336) && near(968, 303, 0x664436) &&
        intArrayOf(398, 522, 640, 760, 884).all { near(it, 228, 0xffffff, 12) } &&
        near(382, 393, 0xffd00d, 30) && near(595, 391, 0xff3fff, 30) && near(799, 391, 0x695570, 30) &&
        near(453, 485, 0x7fdaf6, 30) && near(603, 485, 0xb25cd4, 30) && near(753, 485, 0xecc00a, 30) &&
        near(561, 545, 0xbeea8c) && near(712, 550, 0xbae886) && near(716, 580, 0x8bd43a)
}

// The CN skin promotion first paints a dark scrim over the village. The
// scrim alone is a wait state, never permission to tap a corner.
internal fun dimmedVillage(f: CaptureResult) = validVillageFrame(f) && with(f) {
    near(25, 597, 0x322803, 4) && near(45, 636, 0x33302a, 4) &&
        near(1155, 590, 0x322903, 4) && near(1190, 626, 0x23272c, 5) &&
        near(1244, 45, 0x332803, 4) && near(1249, 84, 0x331833, 5) &&
        near(1078, 187, 0x333333, 4) && near(1078, 239, 0x333333, 4)
}

internal fun promoClose(f: CaptureResult) = validVillageFrame(f) && with(f) {
    near(1082, 72, 0xa96336) && near(1091, 61, 0xfbfaf7) &&
        near(1125, 92, 0xf0eeec) && near(1107, 76, 0xffffff) &&
        near(1117, 67, 0xa67047) && near(1106, 102, 0xc58239)
}

// The same close control is reused on consecutive campaigns. Recheck the
// distinct artwork as part of the popup identity before every dismissal.
internal fun cardPromo(f: CaptureResult) = promoClose(f) && with(f) {
    near(520, 582, 0xffdf94) && near(720, 610, 0xfbbe39) &&
        near(454, 533, 0x523584) && near(788, 535, 0x523584) &&
        near(545, 382, 0x55c3f6) && near(435, 470, 0xffe8bb) &&
        near(706, 472, 0xecc6fd) && near(846, 450, 0xe4b1ff)
}

internal fun skinPromo(f: CaptureResult) = promoClose(f) && with(f) {
    near(636, 216, 0x23f0fe) && near(646, 531, 0x23f0fe) &&
        near(624, 312, 0x22effe) && near(1063, 377, 0x6bddb4) &&
        near(234, 462, 0x3c356f) && near(734, 594, 0x243e7d)
}

internal suspend fun villageOverlay(f: CaptureResult): VillageScreen? {
    if (!validVillageFrame(f)) return VillageScreen.INVALID
    if (loadingFrame(f)) return VillageScreen.LOADING
    if (skinPromo(f)) return VillageScreen.SKIN_PROMO
    if (cardPromo(f)) return VillageScreen.CARD_PROMO
    if (starBonus(f)) return VillageScreen.STAR_BONUS
    if (troopDrawer(f)) return VillageScreen.TROOP_DRAWER
    if (hasArmyHeader(f)) return if (hasArmyConfirm(f)) VillageScreen.ARMY_CONFIRM else VillageScreen.ARMY_EDITOR
    when (battlePhase(f)) {
        Phase.SCOUT, Phase.FIGHT -> return VillageScreen.BATTLE
        Phase.RESULT -> return VillageScreen.SETTLEMENT
        Phase.OTHER -> Unit
    }
    // During the victory animation the ribbon is already visible but Return
    // has not appeared. This state only blocks input, never authorizes a tap.
    if (settledRibbon(f, allowFade = true)) return VillageScreen.SETTLEMENT
    if (f.near(402, 203, 0xfac83c) && f.near(519, 222, 0xeace61) &&
        f.near(757, 220, 0xedce61) && f.near(831, 229, 0x7f3b00) &&
        f.near(661, 240, 0x873400)) return VillageScreen.SETTLEMENT
    if (rewardStep(f) != null) return VillageScreen.REWARD
    if (hasIdleDialogBackground(f) || findMultiColors(VillageControls.darkDialog, byteBuffer = f, increment = 1) != null) {
        return VillageScreen.DIALOG
    }
    // Both the red banner and the footer surrounding the OK button must be present.
    if (f.near(315, 68, 0xa23021) && f.near(956, 87, 0xad3321) &&
        f.near(222, 155, 0xe7e9e1) && f.near(976, 161, 0xe7e9e1) &&
        f.near(550, 576, 0xe7e9e1) && f.near(760, 612, 0xe7e9e1) &&
        findMultiColors(MyColors.GreenConfirm, byteBuffer = f, increment = 1) != null
    ) return VillageScreen.WELCOME
    // Do not treat the end-battle button as a dialog close button or an invitation to search.
    if (f.near(32, 483, 0xf6222a) && f.near(48, 490, 0xfb5e60) &&
        f.near(128, 490, 0xfa5e63) && f.near(144, 487, 0xfc5e67) &&
        f.near(136, 517, 0xd20d0d) && f.near(30, 517, 0xd30d0d)) return VillageScreen.BATTLE
    if (f.near(1073, 116, 0xf12328) && f.near(1090, 130, 0xffffff) && f.near(1106, 141, 0xf12126) &&
        f.near(945, 121, 0x918684) && f.near(207, 450, 0xd2cdc1) && f.near(756, 558, 0xefe9dc) &&
        findMultiColors(MyColors.AttackNow, byteBuffer = f, increment = 1) != null) return VillageScreen.FIND_MATCH
    if (findMultiColors(MyColors.NewUpgradeList, byteBuffer = f, increment = 1) != null) {
        return upgradeTab(f)
    }
    if (hasMoreSettingsList(f)) return VillageScreen.MORE_SETTINGS
    if (findMultiColors(VillageControls.moreSettings, byteBuffer = f, increment = 1) != null) return VillageScreen.SETTINGS
    if (findMultiColors(VillageControls.profileTabs, byteBuffer = f, increment = 1) != null) return VillageScreen.PROFILE
    if (findMultiColors(VillageControls.editArmy, byteBuffer = f, increment = 1) != null) return VillageScreen.ARMY
    resourceInfo(f)?.let { if (hasHomeMarkers(f)) return it }
    if (promoClose(f)) return VillageScreen.UNKNOWN
    if (dimmedVillage(f)) return VillageScreen.LOADING
    return null
}

internal suspend fun villageScreen(f: CaptureResult): VillageScreen {
    villageOverlay(f)?.let { return it }
    if (!hasHomeMarkers(f)) return VillageScreen.UNKNOWN
    return when (baseOnFrame(f)) {
        BaseType.Main -> VillageScreen.MAIN
        BaseType.Builder -> VillageScreen.BUILDER
        null -> VillageScreen.HOME
    }
}
