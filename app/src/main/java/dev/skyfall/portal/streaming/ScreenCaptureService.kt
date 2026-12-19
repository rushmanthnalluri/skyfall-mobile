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

    // The developer manifest declares this service type; Hands-Free removes this service.
    @android.annotation.SuppressLint("ForegroundServiceType")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP_SHARE) {
            WebRtcStreamManager.stopSharing()
            if (!grants.active()) stopSelf(startId)
            return START_NOT_STICKY
        }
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

        // The WebRTC library obtains MediaProjection itself. Redeeming this
        // grant here as well would invalidate it on Android 14 and later.
        val id = intent?.getStringExtra(EXTRA_REQUEST_ID)
        val accepted = grants.complete(id, data?.takeIf { resultCode == Activity.RESULT_OK })
        if (!accepted && !grants.active()) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification {
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            piFlags,
        )
        val stop = PendingIntent.getService(this, NOTIFICATION_ID,
            Intent(this, ScreenCaptureService::class.java).setAction(STOP_SHARE), piFlags)
        return NotificationCompat.Builder(this, SkyfallApp.CHANNEL_CAPTURE)
            .setSmallIcon(R.drawable.ic_skyfall_mark)
            .setContentTitle("Skyfall Screen Bridge")
            .setContentText("Screen capture & WebRTC stream capability active")
            .addAction(R.drawable.ic_skyfall_mark, getString(R.string.stop_sharing), stop)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        private const val STOP_SHARE = "dev.skyfall.portal.STOP_SHARE"
        private const val NOTIFICATION_ID = 4102
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        internal const val EXTRA_REQUEST_ID = "capture_request_id"
        private val grants = ProjectionGate<Intent>()

        class Grant internal constructor(
            val data: Intent,
            private val context: Context,
            private val request: ProjectionGate.Request<Intent>,
        ) : AutoCloseable {
            override fun close() {
                finishRequest(context, request)
            }
        }

        private fun finishRequest(context: Context, request: ProjectionGate.Request<Intent>) {
            context.stopService(Intent(context, ScreenCaptureService::class.java))
            grants.release(request)
        }

        fun requestGrant(context: Context): Grant? {
            check(Looper.myLooper() != Looper.getMainLooper()) { "Capture must run on a worker thread" }
            val app = context.applicationContext
            val request = grants.begin()
            var received = false
            try {
                app.startActivity(Intent(app, ScreenCaptureConsentActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(EXTRA_REQUEST_ID, request.id)
                })
                val data = grants.await(request, 30) ?: return null
                received = true
                return Grant(data, app, request)
            } finally {
                if (!received) finishRequest(app, request)
            }
        }

        fun notifyConsentCancelled(id: String?) { grants.complete(id, null) }

        fun captureSingleFramePng(context: Context): ByteArray {
            val grant = requestGrant(context) ?: error("Screen capture permission was not granted")
            grant.use {
                val manager = context.getSystemService(MediaProjectionManager::class.java)
                val projection = manager.getMediaProjection(Activity.RESULT_OK, grant.data)
                    ?: error("MediaProjection unavailable")
                try {
                    return captureFrame(context, projection)
                } finally {
                    projection.stop()
                }
            }
        }

        private fun captureFrame(context: Context, proj: MediaProjection): ByteArray {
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
                    if (cropped !== fullBmp) fullBmp.recycle()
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

            val callback = object : MediaProjection.Callback() {
                override fun onStop() { latch.countDown() }
            }
            proj.registerCallback(callback, handler)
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
                proj.unregisterCallback(callback)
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
        if (savedInstanceState != null) return
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val id = intent.getStringExtra(ScreenCaptureService.EXTRA_REQUEST_ID)
        if (requestCode == REQ_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                val svcIntent = Intent(this, ScreenCaptureService::class.java).apply {
                    putExtra(ScreenCaptureService.EXTRA_REQUEST_ID, id)
                    putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svcIntent)
                } else {
                    startService(svcIntent)
                }
            } else {
                ScreenCaptureService.notifyConsentCancelled(id)
            }
        }
        finish()
    }

    companion object {
        private const val REQ_CAPTURE = 9021
    }
}
