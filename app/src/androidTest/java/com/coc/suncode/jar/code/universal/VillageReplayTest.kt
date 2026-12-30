package com.coc.suncode.jar.code.universal

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.colorschema.VillageControls
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.ocr.PpOcrEngine
import com.coc.suncode.jar.code.universal.smalltools.retryConnection
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Optional offline replay. The private cache fixtures never ship with the app or test APK. */
class VillageReplayTest {
    @Test fun replayVillageControls() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("villageReplay") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wasPlaying = GlobalVars.isPlaying.value
        val wasVisible = ShowMessage.isLogWindowVisible()
        fun frame(name: String): Bitmap = requireNotNull(
            BitmapFactory.decodeFile(File(context.cacheDir, "village-replay/$name.png").path)
        ) { "Missing replay frame: $name" }
        fun raw(bitmap: Bitmap): ScreenCaptureManager.CaptureResult {
            val bytes = ByteBuffer.allocateDirect(bitmap.byteCount)
            bitmap.copyPixelsToBuffer(bytes)
            bytes.rewind()
            return ScreenCaptureManager.CaptureResult(bytes, bitmap.width, bitmap.height, 4, bitmap.rowBytes)
        }
        try {
            GlobalVars.isPlaying.value = true
            ShowMessage.setLogOverlayVisible(true)
            PpOcrEngine.initialize(context)
            val main = frame("village")
            assertTrue("village", isHomeFrame(raw(main)))
            val worker = PpOcrEngine.recognizeRegion(main, 1134, 541, 1194, 569).text
            val lab = PpOcrEngine.recognizeRegion(main, 1199, 543, 1259, 569).text
            val retry = frame("retry")
            val retryText = PpOcrEngine.recognizeRegion(retry, 300, 438, 376, 476).text
            val export = frame("export")
            val copy = Bitmap.createBitmap(export, 780, 160, 310, 460)
            export.recycle()
            val labels = PpOcrEngine.recognize(copy).map { it.text }
            copy.recycle()
            retry.recycle()
            ShowMessage.record("回放工人=$worker，研究=$lab，重试=$retryText，复制按钮=${labels.any { it.contains("复制") }}")
            for (schema in listOf(MyColors.Trophy, MyColors.BuildingHammer, MyColors.MainBaseWorker6,
                MyColors.MainBaseBuildingUpgradeEntryGlobal, VillageControls.battleEntry)) {
                assertNotNull(findMultiColors(schema, bitmap = main))
            }
            for ((name, schema) in listOf(
                "battle" to VillageControls.editArmy, "profile" to VillageControls.profileTabs,
                "settings" to VillageControls.moreSettings, "build" to MyColors.NewUpgradeList,
                "editor" to MyColors.AttackInTrainingPage, "retry" to VillageControls.darkDialog
            )) {
                val bitmap = frame(name)
                assertNotNull(name, findMultiColors(schema, bitmap = bitmap))
                val screen = raw(bitmap)
                assertNotNull(name, findMultiColors(schema, byteBuffer = screen))
                assertTrue(name, !isHomeFrame(screen))
                bitmap.recycle()
            }
            main.recycle()
            val taps = mutableListOf<Pair<Int, Int>>()
            // Use the real OCR result, but collect taps instead of injecting device input.
            assertTrue(retryConnection(retryText, { true }) { x, y -> taps += x to y })
            for (label in listOf("确定", "取消", "重新加载", "")) {
                assertTrue(!retryConnection(label, { true }) { x, y -> taps += x to y })
            }
            assertTrue(!retryConnection(retryText, { false }) { x, y -> taps += x to y })
            assertEquals(listOf(336 to 458), taps)
            assertTrue(labels.any { it.contains("复制") })
            assertTrue(worker.matches(Regex("[0-9]/[1-9]")))
            assertTrue(lab.matches(Regex("[0-9]/[1-9]")))
        } finally {
            GlobalVars.isPlaying.value = wasPlaying
            ShowMessage.setLogOverlayVisible(wasVisible)
        }
    }
}
