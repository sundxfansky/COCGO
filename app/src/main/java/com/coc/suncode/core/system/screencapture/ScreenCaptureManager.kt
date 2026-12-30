package com.coc.suncode.core.system.screencapture

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.activity.result.ActivityResultLauncher
import androidx.core.graphics.createBitmap
import com.coc.suncode.core.util.basic.ShowMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.coc.suncode.core.util.fileactions.LogHelper
import com.coc.suncode.core.ui.floatingwindows.LogOverlayCaptureGuard


object ScreenCaptureManager {
    private const val FIRST_FRAME_TIMEOUT_MILLIS = 1_000L
    private const val NEXT_FRAME_TIMEOUT_MILLIS = 100L
    private const val RETRY_FRAME_TIMEOUT_MILLIS = 1_000L
    private const val CACHE_MAX_AGE_MILLIS = 3_000L

    private var mediaProjectionManager: MediaProjectionManager? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    // Cache for static screen strategy
    private var cachedBitmap: Bitmap? = null
    private var cachedCaptureResult: CaptureResult? = null
    private var lastFrameTimestamp: Long = 0

    /** Serializes ImageReader callbacks with teardown to avoid closing an in-flight Image. */
    private val resourceLock = Any()
    private var resourceGeneration = 0L

    // Skip MediaProjection and go straight to shell screencap after first failure
    @Volatile private var useShellFallback = false

    // --- New: Dedicated background thread for handling screenshots ---
    private var handlerThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    private var screenWidth = 0
    private var screenHeight = 0
    private var screenDensity = 0
    private var displayDensity = 0
    private var appContext: Context? = null

    private val captureMutex = Mutex()

    private fun registerProjection(projection: MediaProjection): MediaProjection {
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                synchronized(resourceLock) {
                    // A delayed callback from an old permission session must not tear down
                    // resources already created for its replacement.
                    if (mediaProjection !== projection) return
                    cleanupDisplayResources()
                    mediaProjection = null
                }
                LogHelper.showDebugInfo("capture: MediaProjection stopped; resources invalidated")
            }
        }, backgroundHandler)
        return projection
    }

    /**
     * Initialize the background thread. ImageReader can only work when HandlerThread is ready.
     */
    private fun ensureHandlerThread() = synchronized(resourceLock) {
        if (handlerThread == null || !handlerThread!!.isAlive) {
            handlerThread = HandlerThread("ScreenCapBackground").apply { start() }
            backgroundHandler = Handler(handlerThread!!.looper)
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        mediaProjectionManager =
            context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        updateMetrics()
        ensureHandlerThread() // Start thread during initialization
    }

    fun getContext(): Context? = appContext

    private fun updateMetrics() {
        synchronized(resourceLock) {
            val context = appContext ?: return@synchronized
            val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val metrics = windowManager.currentWindowMetrics
                screenWidth = metrics.bounds.width()
                screenHeight = metrics.bounds.height()
                screenDensity = context.resources.configuration.densityDpi
            } else {
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(metrics)
                screenWidth = metrics.widthPixels
                screenHeight = metrics.heightPixels
                screenDensity = metrics.densityDpi
            }
        }
    }

    /**
     * Request permission or attempt to take screenshot directly.
     */
    suspend fun requestPermission(launcher: ActivityResultLauncher<Intent>) {
        // A projection grant is single-use. Reuse its live display, never its Intent.
        if (synchronized(resourceLock) { mediaProjection != null } &&
            withContext(Dispatchers.IO) { takeScreenshot() }) return

        // Do not launch a consent dialog if the Root grant failed.
        val context = appContext ?: return
        if (!RootProjectionPermission.grant(context)) {
            ShowMessage("Root 屏幕捕获授权失败，请重试", isChecking = false)
            return
        }

        mediaProjectionManager?.let {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Force whole-screen capture on Android 14+, skipping the app-picker dialog
                it.createScreenCaptureIntent(
                    MediaProjectionConfig.createConfigForDefaultDisplay()
                )
            } else {
                it.createScreenCaptureIntent()
            }
            launcher.launch(intent)
        }
    }

    private fun ensureVirtualDisplay(projection: MediaProjection, refresh: Boolean = false): Boolean =
        synchronized(resourceLock) {
            if (mediaProjection !== projection) return false
            val display = virtualDisplay
            val reader = imageReader
            if (!refresh && display != null && reader?.width == screenWidth &&
                reader.height == screenHeight && displayDensity == screenDensity
            ) return true

            try {
                // Android 14+ permits one createVirtualDisplay call per session. Replace only the
                // consumer on rotation or timeout, invalidating callbacks from the previous surface.
                display?.surface = null
                releaseReader()
                val replacement = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
                imageReader = replacement
                if (display == null) {
                    virtualDisplay = checkNotNull(projection.createVirtualDisplay(
                        "ScreenCapture", screenWidth, screenHeight, screenDensity,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, replacement.surface,
                        null, backgroundHandler
                    ))
                } else {
                    display.resize(screenWidth, screenHeight, screenDensity)
                    display.surface = replacement.surface
                    ShowMessage.record("屏幕捕获已调整为 ${screenWidth}×${screenHeight}，密度 $screenDensity")
                }
                displayDensity = screenDensity
                true
            } catch (error: Exception) {
                mediaProjection = null
                cleanupDisplayResources()
                runCatching { projection.stop() }
                ShowMessage.record("屏幕捕获初始化失败：${error.message}", throwable = error)
                false
            }
        }

    fun takeScreenshot(): Boolean {
        updateMetrics()
        ensureHandlerThread()
        val projection = synchronized(resourceLock) { mediaProjection } ?: return false
        return ensureVirtualDisplay(projection)
    }

    fun onPermissionGranted(resultCode: Int, data: Intent) {
        if (resultCode == Activity.RESULT_OK) {
            ensureHandlerThread()
            synchronized(resourceLock) {
                val previous = mediaProjection
                mediaProjection = null
                runCatching { previous?.stop() }
                cleanupDisplayResources()
                mediaProjection = try {
                    mediaProjectionManager?.getMediaProjection(resultCode, data)?.let(::registerProjection)
                } catch (error: SecurityException) {
                    ShowMessage.record("屏幕捕获授权失效：${error.message}", throwable = error)
                    null
                }
                useShellFallback = mediaProjection == null
                if (useShellFallback) return
            }
            LogHelper.showDebugInfo("capture: screen permission granted (API=${Build.VERSION.SDK_INT})")
        } else {
            LogHelper.showDebugInfo("onPermissionGranted: Permission denied (resultCode=$resultCode)")
        }
    }

    private fun cleanupDisplayResources() = synchronized(resourceLock) {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        releaseReader()
    }

    private fun releaseReader() {
        // Invalidate callbacks before releasing native buffers. The callback and this method
        // share resourceLock, so an already-running callback finishes before close() executes.
        resourceGeneration++
        val reader = imageReader
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { reader?.close() }
        imageReader = null

        // Cache references are private; GC releases them once concurrent copies finish.
        cachedBitmap = null
        cachedCaptureResult = null
        lastFrameTimestamp = 0

    }

    fun releaseAll() = synchronized(resourceLock) {
        runCatching { mediaProjection?.stop() }
        cleanupDisplayResources()
        mediaProjection = null
        useShellFallback = false
        // Stop background thread
        handlerThread?.quitSafely()
        handlerThread = null
        backgroundHandler = null
        // Release persistent shell connection
        ShellScreenCapture.release()
    }

    data class CaptureResult(
        val buffer: ByteBuffer,
        val width: Int,
        val height: Int,
        val pixelStride: Int,
        val rowStride: Int
    )

    /**
     * Improved coroutine screenshot method.
     * Tries MediaProjection first; falls back to shell screencap -p on failure.
     */
    suspend fun capture(asBitmap: Boolean = true): Any? = captureMutex.withLock {
        LogOverlayCaptureGuard.withoutLogs { captureWithoutLogs(asBitmap) }
    }

    /** Capture a fresh display frame after the feedback page has been hidden. */
    suspend fun captureFeedbackBitmap(): Bitmap? = captureMutex.withLock {
        LogOverlayCaptureGuard.withoutLogs { captureViaShell(asBitmap = true) as? Bitmap }
    }

    private suspend fun captureWithoutLogs(asBitmap: Boolean): Any? {
        if (LogOverlayCaptureGuard.isLogVisible()) {
            // Projection caches can retain a frame containing logs after the window is hidden.
            return captureViaShell(asBitmap)
        }
        // If MediaProjection already failed, skip directly to shell
        if (useShellFallback) {
            return captureViaShell(asBitmap)
        }

        // Try MediaProjection first
        val projectionResult = try {
            ensureHandlerThread()

            // Internal function: Attempt a complete screenshot process (reuse or create new)
            suspend fun attemptCapture(refresh: Boolean = false): Any? {
                return suspendCancellableCoroutine { cont ->
                    updateMetrics()
                    val readerAndGeneration = synchronized(resourceLock) {
                        val projection = mediaProjection
                        if (projection != null && ensureVirtualDisplay(projection, refresh)) {
                            imageReader?.let { it to resourceGeneration }
                        } else null
                    }
                    if (readerAndGeneration == null) {
                        if (cont.isActive) cont.resume(null)
                        return@suspendCancellableCoroutine
                    }
                    val reader = readerAndGeneration.first
                    val generation = readerAndGeneration.second

                    fun isCurrentReader(): Boolean = synchronized(resourceLock) {
                        generation == resourceGeneration && reader === imageReader
                    }

                    if (!isCurrentReader()) {
                        if (cont.isActive) cont.resume(null)
                        return@suspendCancellableCoroutine
                    }

                    // Helper to process image
                    fun processImage(image: Image) {
                        // The ImageReader may be torn down by MediaProjection.onStop. Keep image
                        // extraction and teardown on the same monitor so a closed Image is never
                        // accessed by a stale callback from the previous generation.
                        synchronized(resourceLock) {
                            var pendingBitmap: Bitmap? = null
                            try {
                                if (generation != resourceGeneration || reader !== imageReader) {
                                    return@synchronized
                                }
                                val plane = image.planes[0]
                                val buffer: ByteBuffer = plane.buffer
                                val pixelStride = plane.pixelStride
                                val rowStride = plane.rowStride
                                // Use this reader's immutable dimensions even if display metrics
                                // change on the activity thread while this frame is being copied.
                                val frameWidth = reader.width
                                val frameHeight = reader.height
                                val rowPadding = rowStride - pixelStride * frameWidth

                                if (asBitmap) {
                                    val bitmap = createBitmap(frameWidth + rowPadding / pixelStride, frameHeight)
                                    pendingBitmap = bitmap
                                    bitmap.copyPixelsFromBuffer(buffer)
                                    val finalBitmap = if (rowPadding == 0) {
                                        bitmap
                                    } else {
                                        Bitmap.createBitmap(bitmap, 0, 0, frameWidth, frameHeight).also {
                                            if (it != bitmap) bitmap.recycle()
                                            pendingBitmap = it
                                        }
                                    }
                                    // Keep a private cache; callers own independent bitmap copies.
                                    cachedCaptureResult = null
                                    cachedBitmap = finalBitmap
                                    pendingBitmap = null
                                    lastFrameTimestamp = SystemClock.elapsedRealtime()

                                    if (cont.isActive) {
                                        val ownedCopy = finalBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                        cont.resume(ownedCopy) { _, abandoned, _ -> abandoned?.recycle() }
                                    }
                                } else {
                                    val capacity = buffer.capacity()
                                    val directCopy = ByteBuffer.allocateDirect(capacity)
                                    buffer.rewind()
                                    directCopy.put(buffer)
                                    directCopy.flip()

                                    val result = CaptureResult(
                                        buffer = directCopy,
                                        width = frameWidth,
                                        height = frameHeight,
                                        pixelStride = pixelStride,
                                        rowStride = rowStride
                                    )

                                    cachedBitmap = null
                                    cachedCaptureResult = result
                                    lastFrameTimestamp = SystemClock.elapsedRealtime()

                                    if (cont.isActive) cont.resume(result)
                                }
                            } catch (e: Exception) {
                                if (pendingBitmap != null && !pendingBitmap!!.isRecycled) {
                                    pendingBitmap!!.recycle()
                                }
                                // Cancellation and teardown can close an Image between the
                                // callback and extraction; treat it as a stale frame quietly.
                                if (generation == resourceGeneration && reader === imageReader) {
                                    LogHelper.showDebugInfo("capture: Error processing current image: ${e.message}")
                                    if (cont.isActive) cont.resume(null)
                                }
                            } finally {
                                runCatching { image.close() }
                            }
                        }
                    }

                    // 1. Try to get existing latest image immediately
                    synchronized(resourceLock) {
                        if (!isCurrentReader()) {
                            if (cont.isActive) cont.resume(null)
                            return@suspendCancellableCoroutine
                        }
                        try {
                            val latestImage = reader.acquireLatestImage()
                            if (latestImage != null) {
                                processImage(latestImage)
                                return@suspendCancellableCoroutine
                            }
                        } catch (error: Exception) {
                            LogHelper.showDebugInfo("capture: ImageReader acquire failed: ${error.message}")
                        }

                        // 2. No image available, wait for new one
                        reader.setOnImageAvailableListener({ availableReader ->
                            val image = synchronized(resourceLock) {
                                if (!isCurrentReader()) null else try {
                                    availableReader.setOnImageAvailableListener(null, null)
                                    availableReader.acquireLatestImage()
                                } catch (error: Exception) {
                                    LogHelper.showDebugInfo("capture: ImageReader callback acquire failed: ${error.message}")
                                    null
                                }
                            }
                            if (image != null) {
                                processImage(image)
                            } else if (cont.isActive) {
                                cont.resume(null)
                            }
                        }, backgroundHandler)
                    }

                    cont.invokeOnCancellation {
                        synchronized(resourceLock) {
                            if (generation == resourceGeneration && reader === imageReader) {
                                reader.setOnImageAvailableListener(null, null)
                            }
                        }
                    }
                }
            }

            // Allow the compositor to produce the first buffer before considering teardown.
            val frameTimeout = synchronized(resourceLock) {
                if (lastFrameTimestamp == 0L) FIRST_FRAME_TIMEOUT_MILLIS else NEXT_FRAME_TIMEOUT_MILLIS
            }
            val result = withTimeoutOrNull(frameTimeout) {
                attemptCapture()
            }

            if (result != null) {
                result
            } else {
                // Both formats share a timestamp, so only serve the format of the latest frame.
                val cached = synchronized(resourceLock) {
                    val age = SystemClock.elapsedRealtime() - lastFrameTimestamp
                    if (age !in 0 until CACHE_MAX_AGE_MILLIS) null
                    else if (asBitmap) cachedBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                    else cachedCaptureResult
                }
                cached ?: withTimeoutOrNull(RETRY_FRAME_TIMEOUT_MILLIS) {
                    attemptCapture(refresh = true)
                }
            }
        } catch (e: CancellationException) {
            // Stopping the script must not permanently switch capture to the shell fallback.
            throw e
        } catch (e: Exception) {
            LogHelper.showDebugInfo("capture: MediaProjection capture failed: ${e.message}")
            null
        }

        if (projectionResult != null) {
            return projectionResult
        }

        // A slow first frame during rotation does not revoke a healthy capture session.
        synchronized(resourceLock) { useShellFallback = mediaProjection == null }
        ShowMessage.record("本次未取得录屏帧，改用 Root 截图")
        return captureViaShell(asBitmap)
    }

    /**
     * Fallback capture method delegating to ShellScreenCapture which maintains a
     * persistent root shell and reads screencap output directly from stdout.
     */
    private suspend fun captureViaShell(asBitmap: Boolean): Any? {
        return ShellScreenCapture.capture(asBitmap)
    }
}

