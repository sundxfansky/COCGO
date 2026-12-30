package com.coc.suncode.core.system.screencapture

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.coc.suncode.MainActivity
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.util.basic.ShowMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Uses the actual opt-in Root capture grant without starting gameplay. */
class ProjectionRotationTest {
    @Test fun projectionSurvivesRotation() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("testProjection") == "true")
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            withTimeout(20_000) {
                while (!GlobalVars.isConfigLoaded || !ScreenCaptureManager.takeScreenshot()) delay(250)
            }
            GlobalVars.isAutoRunEnabled = false
            for (orientation in listOf(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)) {
                activity.onActivity { it.requestedOrientation = orientation }
                delay(1800)
                GlobalVars.isAutoRunEnabled = false
                val frame = ScreenCaptureManager.capture(false) as ScreenCaptureManager.CaptureResult
                assertEquals(orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, frame.width > frame.height)
                val bitmap = ScreenCaptureManager.capture(true) as Bitmap
                assertEquals(frame.width, bitmap.width)
                assertEquals(frame.height, bitmap.height)
                bitmap.recycle()
                assertTrue(ScreenCaptureManager.takeScreenshot())
            }
            val lines = ShowMessage.logLines.value.map { it.line }
            assertTrue(lines.any { "屏幕捕获已调整为" in it })
            assertFalse(lines.any { "改用 Root 截图" in it || "Don't re-use" in it })
        }
    }
}
