package dev.skyfall.portal.streaming

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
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
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import dev.skyfall.portal.R
import dev.skyfall.portal.SkyfallApp
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.ui.MainActivity
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Foreground MediaProjection host holding screen-capture permission for single-frame
 * screenshots and WebRTC live screen streaming.
 */
class ScreenCaptureService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode == Activity.RESULT_OK && data != null) {
            synchronized(consentLock) {
                projectionResultCode = resultCode
                projectionResultData = data.clone() as Intent
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                activeProjection?.stop()
                activeProjection = mpm?.getMediaProjection(resultCode, data)
                pendingConsentWaiters.forEach { it.countDown() }
                pendingConsentWaiters.clear()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        synchronized(consentLock) {
            activeProjection?.stop()
            activeProjection = null
            projectionResultData = null
        }
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            piFlags,
        )
        return NotificationCompat.Builder(this, SkyfallApp.CHANNEL_CAPTURE)
            .setSmallIcon(R.drawable.ic_skyfall_mark)
            .setContentTitle("Skyfall Screen Bridge")
            .setContentText("Screen capture & WebRTC stream capability active")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 4102
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private val consentLock = Any()
        private val pendingConsentWaiters = mutableListOf<CountDownLatch>()

        @Volatile
        var projectionResultCode: Int = Activity.RESULT_CANCELED
            private set

        @Volatile
        var projectionResultData: Intent? = null
            private set

        @Volatile
        var activeProjection: MediaProjection? = null
            private set

        fun hasProjectionConsent(): Boolean = projectionResultData != null

        fun requestConsentIfNeeded(context: Context, timeoutSec: Long = 20L): Boolean {
            if (hasProjectionConsent()) return true
            val latch = CountDownLatch(1)
            synchronized(consentLock) {
                if (hasProjectionConsent()) return true
                pendingConsentWaiters.add(latch)
            }
            val intent = Intent(context, ScreenCaptureConsentActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return runCatching { latch.await(timeoutSec, TimeUnit.SECONDS) }.getOrDefault(false) &&
                hasProjectionConsent()
        }

        fun notifyConsentCancelled() {
            synchronized(consentLock) {
                pendingConsentWaiters.forEach { it.countDown() }
                pendingConsentWaiters.clear()
            }
        }

        fun captureSingleFramePng(context: Context): ByteArray {
            val proj = activeProjection
                ?: throw IllegalStateException("MediaProjection session is not active")
            val (w, h, d) = StateHub.readDisplayMetrics(context)
            val densityDpi = (d * 160f).toInt().coerceAtLeast(160)
            val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            var vd: VirtualDisplay? = null
            val latch = CountDownLatch(1)
            var pngBytes: ByteArray? = null
            var captureErr: Throwable? = null

            val handler = Handler(Looper.getMainLooper())
            reader.setOnImageAvailableListener({ imgReader ->
                if (pngBytes != null) return@setOnImageAvailableListener
                val image = runCatching { imgReader.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    val plane = image.planes[0]
                    val rowPadding = plane.rowStride - plane.pixelStride * w
                    val fullBmp = Bitmap.createBitmap(
                        w + rowPadding / plane.pixelStride,
                        h,
                        Bitmap.Config.ARGB_8888,
                    )
                    fullBmp.copyPixelsFromBuffer(plane.buffer)
                    val cropped = Bitmap.createBitmap(fullBmp, 0, 0, w, h)
                    fullBmp.recycle()
                    val out = ByteArrayOutputStream()
                    cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
                    cropped.recycle()
                    pngBytes = out.toByteArray()
                } catch (t: Throwable) {
                    captureErr = t
                } finally {
                    image.close()
                    latch.countDown()
                }
            }, handler)

            try {
                vd = proj.createVirtualDisplay(
                    "SkyfallSingleShot",
                    w,
                    h,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface,
                    null,
                    handler,
                )
                latch.await(5, TimeUnit.SECONDS)
            } finally {
                vd?.release()
                reader.close()
            }

            captureErr?.let { throw IllegalStateException("MediaProjection capture failed: ${it.message}", it) }
            return pngBytes ?: throw IllegalStateException("MediaProjection screenshot timed out")
        }
    }
}

class ScreenCaptureConsentActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                val svcIntent = Intent(this, ScreenCaptureService::class.java).apply {
                    putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svcIntent)
                } else {
                    startService(svcIntent)
                }
            } else {
                ScreenCaptureService.notifyConsentCancelled()
            }
        }
        finish()
    }

    companion object {
        private const val REQ_CAPTURE = 9021
    }
}
