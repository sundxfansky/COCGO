package com.coc.suncode.jar.code.universal

import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.ui.floatingwindows.BotRuntime
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.jar.code.mainbase.attack.battleCards
import com.coc.suncode.jar.code.mainbase.attack.selectedCard
import com.coc.suncode.jar.code.mainbase.attack.spentCard
import com.coc.suncode.jar.code.mainbase.attack.armyLoad
import com.coc.suncode.jar.code.mainbase.attack.visibleArmyIcons
import com.coc.suncode.jar.code.mainbase.attack.visibleDrawerIcons
import com.coc.suncode.jar.code.universal.ocr.PpOcrEngine
import com.coc.suncode.jar.code.universal.recognizer.opponentCounters
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// Private, opt-in frame replay. No Root backend, network connection or input
// injection is needed. Emit only classifications and numeric observations.
@RunWith(AndroidJUnit4::class)
class AttackReplayTest {
    @Test fun observe() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val folder = args.getString("framesDir")
        assumeTrue("Private capture set required", folder?.startsWith("qa-scenes-") == true)
        val id = requireNotNull(folder).removePrefix("qa-scenes-")
        require(UUID.fromString(id).toString() == id)
        val names = requireNotNull(args.getString("frames")).split(',')
        require(names.size in 1..80 && names.distinct().size == names.size)
        require(names.all { it.matches(Regex("[A-Za-z0-9_-]{1,48}")) })
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val root = File(context.cacheDir.canonicalFile, folder)
        require(root.canonicalFile == root && root.isDirectory)
        val version = InGamesVars.currentGameVersion
        check(!GlobalVars.isPlaying.value && GlobalVars.serverActions == null &&
            GlobalVars.pluginUI == null && BotRuntime.job == null)
        try {
            ShowMessage.init(context)
            InGamesVars.currentGameVersion = GameVersion.CN
            ScreenCaptureManager.init(context)
            PpOcrEngine.initialize(context)
            GlobalVars.isPlaying.value = true
            val buffer = ByteBuffer.allocateDirect(1280 * 720 * 4)
            for (name in names) {
                val file = File(root, "$name.png")
                require(file.canonicalFile == file && file.length() in 1..5_000_000L)
                val header = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, header)
                require(header.outWidth == 1280 && header.outHeight == 720 && header.outMimeType == "image/png")
                val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path))
                try {
                    buffer.clear()
                    bitmap.copyPixelsToBuffer(buffer)
                    buffer.rewind()
                    val f = ScreenCaptureManager.CaptureResult(buffer, 1280, 720, 4, bitmap.rowBytes)
                    val screen = villageScreen(f)
                    val phase = battlePhase(f)
                    val loot = opponentCounters(f)
                    val cards = battleCards(f)
                    val available = cards.joinToString(",") { "${it.type}@${it.x}" }
                    val spent = (59..460 step 97).filter { spentCard(f, it) }.joinToString(",")
                    val selected = (50..1230 step 4).firstOrNull { selectedCard(f, it) }
                    val home = resultButton(f)
                    val reward = rewardStep(f)
                    // Inspect the proposed action without injecting input on the device.
                    val popup = if (screen.launchOverlay) requireNotNull(overlayPopup(f, screen)) else null
                    val point = popup?.points?.singleOrNull()
                    if (screen == VillageScreen.SKIN_PROMO || screen == VillageScreen.CARD_PROMO) {
                        check(point?.x == 1107 && point.y == 76 && popup?.action?.startsWith("close_") == true)
                    }
                    val numbers = loot?.let { "${it.gold},${it.elixir},${it.darkElixir}" }
                    val line = "name=$name pid=${Process.myPid()} screen=$screen phase=$phase loot=$numbers " +
                        "header=${hasArmyHeader(f)} confirm=${hasArmyConfirm(f)} icons=${visibleArmyIcons(f, armyLoad(f))} " +
                        "drawer=${troopDrawer(f)} visible=${visibleDrawerIcons(f)} back=$home reward=${reward?.screen} left=${reward?.left} " +
                        "popup=${popup?.action} x=${point?.x} y=${point?.y} selected=$selected spent=$spent cards=$available"
                    runner.sendStatus(2, Bundle().apply { putString("replay", line) })
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            GlobalVars.isPlaying.value = false
            InGamesVars.currentGameVersion = version
        }
    }
}
