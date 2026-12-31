package com.cleo.cleos.summon

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import com.cleo.cleos.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** One consent, one virtual display, one frame. No bitmap or grant goes through disk. */
class ScreenFrameService : Service() {
    companion object {
        // Service and owner run on the same main looper. Avoid putting pixels in a Binder parcel.
        private var waiting: CompletableDeferred<Bitmap?>? = null
        suspend fun take(context: Context, grant: Intent): Bitmap? {
            if (waiting != null) return null
            val result = CompletableDeferred<Bitmap?>()
            waiting = result
            val service = Intent(context, ScreenFrameService::class.java)
            try {
                context.startForegroundService(service.putExtra("grant", grant))
                return withTimeoutOrNull(9_000) { result.await() }
            } finally {
                waiting = null
                if (!result.isCompleted) context.stopService(service)
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var result: CompletableDeferred<Bitmap?>? = null
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() = finish(null)
    }
    override fun onBind(intent: Intent?) = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        result = waiting
        try {
            val channel = "screen-once"
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "单次看屏幕", NotificationManager.IMPORTANCE_LOW))
            val notice = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_summon)
                .setContentTitle("正在获取一张屏幕画面").setContentText("预览确认后才会分享")
                .setOngoing(true).build()
            startForeground(48219, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val grant = intent?.getParcelableExtra<Intent>("grant")
            if (grant == null || result == null) finish(null)
            else {
                val session = requireNotNull(getSystemService(MediaProjectionManager::class.java)
                    .getMediaProjection(Activity.RESULT_OK, grant))
                projection = session
                session.registerCallback(callback, handler)
                handler.postDelayed({ finish(null) }, 6500)
                // Let the system consent sheet and IME leave before creating the display.
                handler.postDelayed({ runCatching { capture(session) }.onFailure { finish(null) } }, 550)
            }
        } catch (_: Exception) { finish(null) }
        return START_NOT_STICKY
    }

    private fun capture(session: MediaProjection) {
        val metrics = resources.displayMetrics
        val bounds = if (Build.VERSION.SDK_INT >= 30)
            getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds else null
        val w = bounds?.width() ?: metrics.widthPixels
        val h = bounds?.height() ?: metrics.heightPixels
        val scale = minOf(1f, 1600f / maxOf(w, h))
        val width = (w * scale).roundToInt().coerceAtLeast(1)
        val height = (h * scale).roundToInt().coerceAtLeast(1)
        val source = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader = source
        source.setOnImageAvailableListener({ frames ->
            if (reader !== frames) return@setOnImageAvailableListener
            val bitmap = runCatching {
                check(!getSystemService(KeyguardManager::class.java).isKeyguardLocked)
                val image = frames.acquireLatestImage() ?: return@setOnImageAvailableListener
                image.use {
                    val plane = it.planes.first()
                    check(plane.pixelStride == 4 && plane.rowStride >= 4 * width)
                    val buffer = plane.buffer
                    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    if (plane.rowStride == width * 4) output.copyPixelsFromBuffer(buffer)
                    else {
                        val packed = java.nio.ByteBuffer.allocate(width * height * 4)
                        repeat(height) { row ->
                            val at = row * plane.rowStride
                            buffer.limit(at + width * 4)
                            buffer.position(at)
                            packed.put(buffer)
                        }
                        packed.flip()
                        output.copyPixelsFromBuffer(packed)
                    }
                    output.setHasAlpha(false)
                    output
                }
            }.getOrNull()
            finish(bitmap)
        }, handler)
        display = requireNotNull(session.createVirtualDisplay("Cleos single frame", width, height,
            metrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, source.surface, null, handler))
    }

    private fun release() {
        handler.removeCallbacksAndMessages(null)
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.unregisterCallback(callback) }
        runCatching { projection?.stop() }
        display = null
        reader = null
        projection = null
    }

    private fun finish(bitmap: Bitmap?) {
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        result?.complete(bitmap)
        result = null
    }

    override fun onDestroy() {
        release()
        result?.complete(null)
        super.onDestroy()
    }
}
