package com.coc.suncode.jar.code.universal

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.system.screencapture.ScreenCaptureManager
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.jar.code.colorschema.ColorSchema
import com.coc.suncode.jar.code.colorschema.MyColors
import com.coc.suncode.jar.code.colorschema.VillageControls
import com.coc.suncode.jar.code.universal.buildings.BaseType
import com.coc.suncode.jar.code.universal.buildings.WorkerAndResearch
import com.coc.suncode.jar.code.universal.buildings.WorkerInfo
import com.coc.suncode.jar.code.universal.colors.findMultiColors
import com.coc.suncode.jar.code.universal.smalltools.baseOnFrame
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class BaseDetectionTest {
    private fun raw(bitmap: Bitmap): ScreenCaptureManager.CaptureResult {
        val bytes = ByteBuffer.allocateDirect(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(bytes)
        bytes.rewind()
        return ScreenCaptureManager.CaptureResult(bytes, bitmap.width, bitmap.height, 4, bitmap.rowBytes)
    }

    private fun Bitmap.stamp(schema: ColorSchema, x: Int, y: Int) {
        setPixel(x, y, schema.mainColor)
        schema.offsets?.filterNotNull()?.forEach { setPixel(x + it.dx, y + it.dy, it.color) }
    }

    private fun detect(block: suspend () -> Unit) = runBlocking {
        val wasPlaying = GlobalVars.isPlaying.value
        val wasVisible = ShowMessage.isLogWindowVisible()
        try {
            GlobalVars.isPlaying.value = true
            ShowMessage.setLogOverlayVisible(true)
            block()
        } finally {
            GlobalVars.isPlaying.value = wasPlaying
            ShowMessage.setLogOverlayVisible(wasVisible)
        }
    }

    @Test fun sharedHammerIsNotProofOfMainBase() = detect {
        // Exercise the production native matcher even on CI devices without a game installation.
        val frame = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        try {
            assertNull(baseOnFrame(raw(frame)))
            frame.stamp(MyColors.MainBaseBuildingUpgradeEntryGlobal, 1148, 607)
            assertNotNull(findMultiColors(MyColors.MainBaseBuildingUpgradeEntryGlobal, byteBuffer = raw(frame)))
            assertNull(baseOnFrame(raw(frame)))
            frame.stamp(MyColors.NewBuilderBaseWorker, 1162, 532)
            assertEquals(BaseType.Builder, baseOnFrame(raw(frame)))
            frame.eraseColor(0)
            frame.stamp(MyColors.MainBaseWorker6, 1162, 532)
            assertEquals(BaseType.Main, baseOnFrame(raw(frame)))
            frame.eraseColor(0)
            frame.stamp(MyColors.MainBaseWorker, 600, 34)
            assertEquals(BaseType.Main, baseOnFrame(raw(frame)))
            frame.eraseColor(0)
            frame.stamp(MyColors.BuilderBaseWorker, 600, 34)
            assertEquals(BaseType.Builder, baseOnFrame(raw(frame)))
        } finally {
            frame.recycle()
        }
    }

    // Optional offline replay of private device screenshots. Never bundle account data in test assets.
    @Test fun replayDeviceFrames() = detect {
        assumeTrue(InstrumentationRegistry.getArguments().getString("baseReplay") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for ((name, expected) in listOf("builder" to BaseType.Builder, "main" to BaseType.Main,
            "battle" to null, "attack-dialog" to null)) {
            val bitmap = requireNotNull(BitmapFactory.decodeFile(File(context.cacheDir, "base-replay/$name.png").path))
            try {
                val frame = raw(bitmap)
                assertEquals(name, expected, baseOnFrame(frame))
                val toMain = findMultiColors(VillageControls.sailToMain, byteBuffer = frame)
                val toBuilder = findMultiColors(VillageControls.sailToBuilder, byteBuffer = frame)
                assertEquals("$name night sail", expected == BaseType.Builder, toMain != null)
                assertEquals("$name day sail", expected == BaseType.Main, toBuilder != null)
                if (expected == null) continue
                assertNotNull(name, findMultiColors(MyColors.MainBaseBuildingUpgradeEntryGlobal, byteBuffer = frame))
                assertEquals(WorkerInfo(1, 3), WorkerAndResearch.parseWorkerInfo("1/3"))
                assertEquals(WorkerInfo(0, 1), WorkerAndResearch.parseWorkerInfo("0/1"))
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test fun settledMainBoatPatternMatchesLiveReplay() = detect {
        assumeTrue(InstrumentationRegistry.getArguments().getString("sailReplay") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = requireNotNull(BitmapFactory.decodeFile(File(context.cacheDir, "base-replay/main-settled.png").path))
        try {
            val frame = raw(bitmap)
            assertEquals(BaseType.Main, baseOnFrame(frame))
            assertNull(findMultiColors(VillageControls.sailToBuilder, byteBuffer = frame, increment = 1))
            val boat = findMultiColors(VillageControls.sailToBuilderSettled, byteBuffer = frame, increment = 1)
            assertNotNull("settled main-village boat was not detected", boat)
            assertTrue("boat anchor outside reference area: $boat", boat!!.x in 300..320 && boat.y in 470..510)
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun builderBoatAtTopEdgeMatchesLiveReplay() = detect {
        assumeTrue(InstrumentationRegistry.getArguments().getString("sailReplay") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = requireNotNull(BitmapFactory.decodeFile(File(context.cacheDir, "base-replay/builder-top.png").path))
        try {
            val frame = raw(bitmap)
            assertEquals(BaseType.Builder, baseOnFrame(frame))
            val boat = findMultiColors(VillageControls.sailToMain, byteBuffer = frame, increment = 1)
            assertNotNull("top-edge builder boat was not detected", boat)
            assertTrue("boat anchor outside live sample area: $boat", boat!!.x in 900..960 && boat.y in 30..80)
        } finally {
            bitmap.recycle()
        }
    }
}
