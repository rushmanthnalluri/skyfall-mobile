package dev.skyfall.portal.installer

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import dev.skyfall.portal.config.ConfigStore
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Downloads single or split APKs from URLs and installs them through Android's PackageInstaller Session API.
 */
object ApkInstallManager {

    private val httpClient = OkHttpClient.Builder()
        .followSslRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val sessionCounter = AtomicInteger(1000)
    internal val pendingLatches = ConcurrentHashMap<Int, Pair<CountDownLatch, ResultHolder>>()

    class ResultHolder(
        @Volatile var status: Int = PackageInstaller.STATUS_FAILURE,
        @Volatile var message: String = "",
    )

    fun installFromUrls(context: Context, urls: List<String>): JSONObject {
        val downloads = validateDownloads(urls)
        if (!context.packageManager.canRequestPackageInstalls()) {
            throw IllegalStateException("Install unknown apps permission is not granted to Skyfall")
        }

        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(
                if (mayRequestAutoAccept(downloads, ConfigStore.autoAcceptInstall)) {
                    PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                } else {
                    PackageInstaller.SessionParams.USER_ACTION_REQUIRED
                },
            )
        }

        val sessionId = installer.createSession(params)
        val latch = CountDownLatch(1)
        val holder = ResultHolder()
        pendingLatches[sessionId] = latch to holder

        var committed = false
        try {
            installer.openSession(sessionId).use { session ->
                downloads.forEachIndexed { idx, url ->
                    val req = Request.Builder().url(url).get().build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("Failed downloading APK[$idx]: HTTP ${resp.code}")
                        }
                        val body = resp.body ?: throw IllegalStateException("Empty APK body at index $idx")
                        val splitName = "split_$idx.apk"
                        val contentLen = body.contentLength()
                        session.openWrite(splitName, 0, contentLen).use { out ->
                            copyStream(body.byteStream(), out)
                            session.fsync(out)
                        }
                    }
                }

                val callbackIntent = Intent(context, ApkInstallResultReceiver::class.java).apply {
                    putExtra(EXTRA_SESSION_ID, sessionId)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pi = PendingIntent.getBroadcast(
                    context,
                    sessionCounter.incrementAndGet(),
                    callbackIntent,
                    flags,
                )
                session.commit(pi.intentSender)
                committed = true
            }

            check(latch.await(90, TimeUnit.SECONDS)) { "Timed out awaiting Android install result for session $sessionId" }
            if (holder.status == PackageInstaller.STATUS_SUCCESS) {
                return JSONObject().apply {
                    put("installed", true)
                    put("urls", JSONArray(urls))
                    put("sessionId", sessionId)
                    put("apkCount", urls.size)
                }
            }
            if (holder.status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                return JSONObject().apply {
                    put("installed", false)
                    put("pendingUserAction", true)
                    put("sessionId", sessionId)
                    put("apkCount", urls.size)
                }
            }
            throw IllegalStateException("APK install failed (status=${holder.status}): ${holder.message}")
        } finally {
            pendingLatches.remove(sessionId)
            if (!committed) runCatching { installer.abandonSession(sessionId) }
        }
    }

    internal fun mayRequestAutoAccept(downloads: List<HttpUrl>, enabled: Boolean) =
        enabled && downloads.isNotEmpty() && downloads.all { it.isHttps }

    internal fun validateDownloads(urls: List<String>): List<HttpUrl> {
        require(urls.isNotEmpty()) { "At least one APK URL is required" }
        return urls.mapIndexed { index, raw ->
            val url = runCatching { raw.toHttpUrl() }.getOrNull()
            require(url != null && url.username.isEmpty() && url.password.isEmpty()) {
                "Invalid APK URL at index $index"
            }
            url
        }
    }

    private fun copyStream(input: InputStream, out: java.io.OutputStream) {
        val buf = ByteArray(32 * 1024)
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            out.write(buf, 0, read)
        }
    }

    const val EXTRA_SESSION_ID = "skyfall_install_session_id"
}

class ApkInstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val sessionId = intent.getIntExtra(
            PackageInstaller.EXTRA_SESSION_ID,
            intent.getIntExtra(ApkInstallManager.EXTRA_SESSION_ID, -1),
        )

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            if (confirmIntent != null) {
                confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirmIntent) }
            }
        }

        val entry = ApkInstallManager.pendingLatches[sessionId] ?: return
        entry.second.status = status
        entry.second.message = message
        entry.first.countDown()
    }
}
