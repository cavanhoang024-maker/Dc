package com.example.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Low-latency MediaProjection screen capture service with dynamic resolution scaling
 * (480p -> 720p -> 1080p Full HD -> 1080p+ High-Bitrate) controlled live by Master A.
 */
class ScreenStreamService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var lastFrameSentMs = 0L
    private var windowStartMs = System.currentTimeMillis()
    private var framesInWindow = 0
    private var bytesInWindow = 0L
    private var currentCaptureLongEdge = 1920
    private var currentWidth = 720
    private var currentHeight = 1280
    private val outputStream = ByteArrayOutputStream(256 * 1024)
    private var enhancePaint: Paint? = null
    private var scratchRawBmp: Bitmap? = null
    private var scratchCropBmp: Bitmap? = null
    private var scratchCropCanvas: Canvas? = null
    private var scratchEnhancedBmp: Bitmap? = null
    private var scratchEnhancedCanvas: Canvas? = null
    @Volatile private var isReconfiguring = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        captureThread = HandlerThread("HydroLinkCapture").apply { start() }
        captureHandler = Handler(captureThread!!.looper)

        val cm = ColorMatrix().apply { setSaturation(1.08f) }
        enhancePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }

        scope.launch {
            NodeRuntimeState.stopStreamRequests.collectLatest {
                stopCaptureAndSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCaptureAndSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || dataIntent == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val cfg = NodeRuntimeState.status.value.qualityConfig
        startForegroundMediaProjection(buildNotification(cfg.resolutionBadge, cfg.targetFps))

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection?.stop()
        projection = mpm.getMediaProjection(resultCode, dataIntent)?.also { mp ->
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopCaptureAndSelf()
                }
            }, captureHandler)
        }

        currentCaptureLongEdge = cfg.maxLongEdge
        setupVirtualDisplay(currentCaptureLongEdge)
        NodeRuntimeState.updateStatus { it.copy(screenSharingActive = true) }

        return START_NOT_STICKY
    }

    private fun setupVirtualDisplay(maxLongEdge: Int) {
        virtualDisplay?.release()
        imageReader?.close()

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay?.getRealMetrics(metrics)
        val rawW = metrics.widthPixels.coerceAtLeast(720)
        val rawH = metrics.heightPixels.coerceAtLeast(1280)
        val density = metrics.densityDpi.coerceAtLeast(160)

        val longEdge = max(rawW, rawH).toFloat()
        val scale = (maxLongEdge / longEdge).coerceAtMost(1.0f)
        val targetW = ((rawW * scale).roundToInt() / 2) * 2
        val targetH = ((rawH * scale).roundToInt() / 2) * 2
        currentWidth = targetW.coerceAtLeast(360)
        currentHeight = targetH.coerceAtLeast(640)

        val reader = ImageReader.newInstance(currentWidth, currentHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            handleFrameAvailable(r)
        }, captureHandler)

        virtualDisplay = projection?.createVirtualDisplay(
            "HydroLinkDisplay",
            currentWidth,
            currentHeight,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler
        )
        isReconfiguring = false
        NodeRuntimeState.updateStatus {
            it.copy(
                lastTelemetry = it.lastTelemetry.copy(
                    screenWidth = currentWidth,
                    screenHeight = currentHeight
                )
            )
        }
    }

    private fun handleFrameAvailable(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return

        try {
            val status = NodeRuntimeState.status.value
            val cfg = status.qualityConfig

            // Check live resolution switch requested by Master A or ABR engine
            if (kotlin.math.abs(cfg.maxLongEdge - currentCaptureLongEdge) >= 240) {
                if (!isReconfiguring) {
                    isReconfiguring = true
                    currentCaptureLongEdge = cfg.maxLongEdge
                    captureHandler?.post { setupVirtualDisplay(currentCaptureLongEdge) }
                }
                return
            }

            if (status.connectedMasters <= 0) return

            val now = System.currentTimeMillis()
            val minIntervalMs = (1000L / cfg.targetFps.coerceIn(10, 60))
            if (now - lastFrameSentMs < minIntervalMs) return
            lastFrameSentMs = now

            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val paddedWidth = image.width + rowPadding / pixelStride
            val imgW = image.width
            val imgH = image.height

            // Reuse scratch Bitmaps to avoid ~30MB/frame GC churn & gaming lag
            val rawBmp = scratchRawBmp?.takeIf { !it.isRecycled && it.width == paddedWidth && it.height == imgH }
                ?: Bitmap.createBitmap(paddedWidth, imgH, Bitmap.Config.ARGB_8888).also {
                    scratchRawBmp?.recycle()
                    scratchRawBmp = it
                }
            buffer.rewind()
            rawBmp.copyPixelsFromBuffer(buffer)

            val cropped: Bitmap = if (paddedWidth != imgW) {
                val dst = scratchCropBmp?.takeIf { !it.isRecycled && it.width == imgW && it.height == imgH }
                    ?: Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888).also {
                        scratchCropBmp?.recycle()
                        scratchCropBmp = it
                        scratchCropCanvas = Canvas(it)
                    }
                val srcRect = android.graphics.Rect(0, 0, imgW, imgH)
                scratchCropCanvas?.drawBitmap(rawBmp, srcRect, srcRect, null)
                dst
            } else rawBmp

            val finalBmp: Bitmap = if (cfg.sharpenHd) {
                val dst = scratchEnhancedBmp?.takeIf { !it.isRecycled && it.width == imgW && it.height == imgH }
                    ?: Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888).also {
                        scratchEnhancedBmp?.recycle()
                        scratchEnhancedBmp = it
                        scratchEnhancedCanvas = Canvas(it)
                    }
                scratchEnhancedCanvas?.drawBitmap(cropped, 0f, 0f, enhancePaint)
                dst
            } else cropped

            outputStream.reset()
            finalBmp.compress(Bitmap.CompressFormat.JPEG, cfg.jpegQuality.coerceIn(40, 96), outputStream)
            val bytes = outputStream.toByteArray()

            NodeRuntimeState.emitFrame(
                EncodedFrame(
                    width = imgW,
                    height = imgH,
                    jpegBytes = bytes,
                    timestampMs = now
                )
            )

            framesInWindow++
            bytesInWindow += bytes.size
            val elapsed = now - windowStartMs
            if (elapsed >= 1000L) {
                val fps = ((framesInWindow * 1000L) / elapsed).toInt()
                val kbps = ((bytesInWindow * 8L) / elapsed).toInt()
                framesInWindow = 0
                bytesInWindow = 0L
                windowStartMs = now
                NodeRuntimeState.updateStatus {
                    it.copy(actualFps = fps, encodedKbps = kbps)
                }
            }
        } catch (e: Exception) {
            NodeRuntimeState.updateStatus {
                it.copy(lastCommandNote = "Lỗi quay màn hình HD: ${e.message ?: "Không xác định"}")
            }
        } finally {
            image.close()
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_stream_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_stream_channel_desc)
                setShowBadge(false)
            }
            (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(resBadge: String, fps: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this, 1, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.notif_stream_active_title))
            .setContentText(getString(R.string.notif_stream_active_text, resBadge, fps))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pending)
            .build()
    }

    private fun startForegroundMediaProjection(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopCaptureAndSelf() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        projection?.stop()
        projection = null
        scratchEnhancedBmp?.recycle()
        scratchEnhancedBmp = null
        scratchEnhancedCanvas = null
        scratchCropBmp?.recycle()
        scratchCropBmp = null
        scratchCropCanvas = null
        scratchRawBmp?.recycle()
        scratchRawBmp = null
        isReconfiguring = false
        NodeRuntimeState.updateStatus {
            it.copy(screenSharingActive = false, actualFps = 0, encodedKbps = 0)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopCaptureAndSelf()
        captureThread?.quitSafely()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "hydrolink_stream_hd"
        private const val NOTIFICATION_ID = 2408
        const val ACTION_STOP = "com.example.hydrolink.STREAM_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenStreamService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
