package com.coc.suncode.jar.code.universal.smalltools

import android.os.SystemClock
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.delayWithMultiplier
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.core.util.touchactions.TouchActions
import com.coc.suncode.jar.code.builderbase.others.zoomSmallBuilderBase
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.mainbase.others.zoomSmallMainBase
import com.coc.suncode.jar.code.universal.VillageScreen
import com.coc.suncode.jar.code.universal.villageScreen
import com.coc.suncode.jar.code.universal.dismissVillageOverlay
import com.coc.suncode.jar.code.universal.pauseUnexpectedBattle
import com.coc.suncode.jar.code.universal.validVillageFrame
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.colorschema.ColorSchema
import com.coc.suncode.jar.code.colorschema.VillageControls
import com.coc.suncode.jar.code.universal.tutorial.AllTutorials
import kotlinx.coroutines.delay
import kotlin.math.abs


// Pure navigation policy should not load Android color resources outside the matcher.
private val classicMainWorkers by lazy {
    MyColors.MainBaseWorkerSchemas + listOf(MyColors.GoblinWorker, MyColors.GoblinWorker2, MyColors.GoblinResearcher)
}

// Both villages use the same hammer. Identify the worker on one frame, even during transitions.
internal suspend fun baseOnFrame(frame: ScreenCaptureManager.CaptureResult): BaseType? {
    if (!validVillageFrame(frame)) return null
    suspend fun matches(schema: ColorSchema) = findMultiColors(schema, byteBuffer = frame, increment = 1) != null
    return when {
        matches(MyColors.NewBuilderBaseWorker) -> BaseType.Builder
        matches(MyColors.MainBaseWorker6) -> BaseType.Main
        MyColors.BuilderBaseWorkerSchemas.any { matches(it) } -> BaseType.Builder
        classicMainWorkers.any { matches(it) } -> BaseType.Main
        else -> null
    }
}

internal enum class VillageMove { WAIT, CLOSE_PANEL, RECONNECT, ARRIVED, SAIL, REFRAME, LEGACY }

internal fun villageMove(
    screen: VillageScreen, target: BaseType, hasSail: Boolean, modern: Boolean
): VillageMove = when {
    screen == VillageScreen.DIALOG -> VillageMove.RECONNECT
    screen.canDismiss -> VillageMove.CLOSE_PANEL
    screen.base == null -> VillageMove.WAIT
    screen.base == target -> VillageMove.ARRIVED
    hasSail -> VillageMove.SAIL
    modern -> VillageMove.REFRAME
    else -> VillageMove.LEGACY
}

// The builder boat can be visible through the translucent gems and vouchers HUD.
// Only the map itself may receive a sailing tap, including classic fallback points.
internal fun safePortalPoint(x: Int, y: Int): Boolean =
    x in 165..1258 && y in 12..610 &&
        !(x >= 980 && y <= 221) && !(x >= 1120 && y >= 300) &&
        !(x < 360 && y < 142) && !(x in 251..737 && y >= 548)

// Prefer the original mast when clear. If only the mast is behind the HUD, use
// the visible lower sail on the same boat. Never clamp a target onto a nearby UI control.
internal fun portalY(x: Int, anchorY: Int, toMain: Boolean): Int? {
    val mast = anchorY + if (toMain) -12 else 20
    if (safePortalPoint(x, mast)) return mast
    val lower = anchorY + 34
    if (toMain && x >= 980 && mast <= 221 && lower in 222..269 && safePortalPoint(x, lower)) return lower
    return null
}

// Keep camera control separate from detection: an unsuccessful match is never a positive boat match.
private suspend fun reframe(target: BaseType, pass: Int) {
    if (target == BaseType.Builder) {
        zoomSmallMainBase()
    } else if (pass % 2 == 0) {
        zoomSmallBuilderBase()
        if (isGameAtFront()) TouchActions.swipe(750, 150, 750, 550)
    } else {
        TouchActions.swipe(870, 300, 625, 350, delayTime = 500)
    }
    delayWithMultiplier(850)
}

// Only classic villages with a positive source-world match may try a legacy portal position.
// Capture another frame between positions; stop immediately on a transition, modal or focus change.
private val classicMainPortal = listOf(317 to 474, 336 to 512, 313 to 568)
private val classicBuilderPortal = (960..1000 step 30).flatMap { x -> (35..210 step 30).map { y -> x to y } } +
    (1000..1050 step 30).flatMap { x -> (250..300 step 50).map { y -> x to y } }

private suspend fun navigateVillage(target: BaseType, isCheck: Boolean): Boolean {
    val deadline = SystemClock.elapsedRealtime() + 30_000L
    val toMain = target == BaseType.Main
    val sourceIcon = if (toMain) MyColors.NewBuilderBaseWorker else MyColors.MainBaseWorker6
    val sail = if (toMain) VillageControls.sailToMain else VillageControls.sailToBuilder
    val legacy = if (toMain) classicBuilderPortal else classicMainPortal
    var pass = 0
    var index = 0
    var lastStep: String? = null
    var arrived = false
    var tappedAt = 0L
    while (SystemClock.elapsedRealtime() < deadline) {
        if (!isGameAtFront()) {
            ShowMessage.record("VillageCheck stage=navigation target=$target action=stop_background")
            return false
        }
        val frame = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult
        if (frame == null) {
            delay(250)
            continue
        }
        val screen = villageScreen(frame)
        if (screen == VillageScreen.BATTLE) {
            ShowMessage.record("VillageCheck stage=navigation screen=BATTLE action=stop")
            pauseUnexpectedBattle()
            return false
        }
        val source = screen.base != null && screen.base != target
        val modern = source && findMultiColors(sourceIcon, byteBuffer = frame, increment = 1) != null
        suspend fun locate(f: ScreenCaptureManager.CaptureResult) =
            findMultiColors(sail, byteBuffer = f, increment = 1)
                ?: if (toMain) findMultiColors(VillageControls.sailToMainSettled, byteBuffer = f, increment = 1)
                else findMultiColors(VillageControls.sailToBuilderSettled, byteBuffer = f, increment = 1)
                    ?: findMultiColors(VillageControls.sailToBuilderSmall, byteBuffer = f, increment = 1)
        val boat = if (source) locate(frame) else null
        val step = villageMove(screen, target, boat != null, modern)
        val trace = "VillageCheck stage=navigation screen=$screen target=$target action=$step"
        if (trace != lastStep) ShowMessage.record(trace)
        lastStep = trace
        if (step != VillageMove.ARRIVED) arrived = false
        if (SystemClock.elapsedRealtime() >= deadline) break
        when (step) {
            VillageMove.ARRIVED -> {
                // Reject a transient match during camera motion or an interrupted village change.
                if (arrived) {
                    ShowMessage(if (toMain) "已进入主世界" else "已进入夜世界")
                    return true
                }
                arrived = true
                delay(150)
            }
            VillageMove.WAIT -> {
                // A known rebuild prompt belongs only to a just-attempted legacy crossing.
                if (isCheck && !toMain && index > 0 && screen == VillageScreen.UNKNOWN) {
                    if (findMultiColors(MyColors.UpgradeToTH6, byteBuffer = frame) != null) return false
                    val rebuild = findMultiColors(MyColors.RebuildBuilderBase, byteBuffer = frame)
                    if (rebuild != null && isGameAtFront()) {
                        TouchActions.tap(rebuild.x, rebuild.y, delayTime = 300)
                        val point = findMultiColors(MyColors.RebuildBoat)
                        if (point != null && isGameAtFront()) {
                            TouchActions.tap(point.x, point.y, delayTime = 500)
                            AllTutorials.allBaseTutorial()
                        }
                    }
                }
                delay(250)
            }
            VillageMove.RECONNECT -> {
                if (!checkReconnections(deadline) { pass = 0; index = 0; tappedAt = 0L }) return false
                delay(300)
            }
            VillageMove.CLOSE_PANEL -> {
                if (!dismissVillageOverlay(screen, deadline)) delay(250)
            }
            VillageMove.SAIL -> {
                if (SystemClock.elapsedRealtime() - tappedAt < 2_000L) {
                    delay(200)
                    continue
                }
                val anchor = requireNotNull(boat)
                val x = anchor.x + if (toMain) 16 else 20
                val y = portalY(x, anchor.y, toMain)
                if (y == null) {
                    ShowMessage.record("VillageCheck stage=navigation target=$target action=avoid_hud sailX=$x sailY=${anchor.y} tapped=false")
                    if (!isGameAtFront()) return false
                    reframe(target, pass++)
                    continue
                }
                delay(180)
                val fresh = ScreenCaptureManager.capture(asBitmap = false) as? ScreenCaptureManager.CaptureResult ?: continue
                if (villageScreen(fresh) != screen) continue
                val confirmed = locate(fresh)
                if (confirmed == null || abs(anchor.x - confirmed.x) > 9 || abs(anchor.y - confirmed.y) > 9) {
                    ShowMessage.record("VillageCheck stage=navigation target=$target action=unstable sailX=$x sailY=$y tapped=false")
                    delay(320)
                    continue
                }
                val newX = confirmed.x + if (toMain) 16 else 20
                val newY = portalY(newX, confirmed.y, toMain) ?: continue
                if (abs(y - newY) > 9) continue
                if (!isGameAtFront() || SystemClock.elapsedRealtime() >= deadline) return false
                ShowMessage.record("VillageCheck stage=navigation target=$target sailX=$newX sailY=$newY stableFrames=2")
                tappedAt = SystemClock.elapsedRealtime()
                TouchActions.tap(newX, newY, isJitter = false, delayTime = 750)
            }
            VillageMove.REFRAME -> {
                if (!isGameAtFront()) return false
                reframe(target, pass++)
            }
            VillageMove.LEGACY -> {
                if (!isGameAtFront()) return false
                if (pass == 0 || index >= legacy.size) {
                    reframe(target, pass++)
                    index = 0
                } else {
                    val (x, y) = legacy[index++]
                    if (!safePortalPoint(x, y)) continue
                    TouchActions.tap(x, y, isJitter = false, delayTime = 400)
                }
            }
        }
    }
    ShowMessage.record("VillageCheck stage=navigation target=$target action=timeout")
    return false
}

suspend fun enterMainBase(): Boolean = navigateVillage(BaseType.Main, isCheck = false)
suspend fun enterBuilderBase(isCheck: Boolean): Boolean = navigateVillage(BaseType.Builder, isCheck)
