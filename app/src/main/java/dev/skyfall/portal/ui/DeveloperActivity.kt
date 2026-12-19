package dev.skyfall.portal.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import dev.skyfall.portal.BuildConfig
import dev.skyfall.portal.R
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.databinding.ActivityMainBinding
import dev.skyfall.portal.events.SkyfallNotificationListener
import dev.skyfall.portal.service.ServerLifecycleManager
import dev.skyfall.portal.transport.ReverseUplinkService
import dev.skyfall.portal.streaming.WebRtcStreamManager
import dev.skyfall.portal.streaming.KeepAwakeManager
import org.json.JSONObject

class DeveloperActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var tokenRevealed = false

    private val configListener: () -> Unit = {
        runOnUiThread { refreshUi() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConfigStore.init(this)
        if (!ConfigStore.developerMode) {
            finish()
            return
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.txtSubtitle.text = getString(R.string.developer_header, BuildConfig.VERSION_NAME)
        setupInteractions()
        ServerLifecycleManager.syncLocalServers(this)
    }

    override fun onResume() {
        super.onResume()
        if (!ConfigStore.developerMode) {
            finish()
            return
        }
        binding.btnPrepareShare.post(shareStatus)
        ConfigStore.addChangeListener(configListener)
        refreshUi()
    }

    override fun onPause() {
        if (::binding.isInitialized) binding.btnPrepareShare.removeCallbacks(shareStatus)
        ConfigStore.removeChangeListener(configListener)
        super.onPause()
    }

    private val shareStatus = object : Runnable {
        override fun run() {
            val sharing = WebRtcStreamManager.isSharing()
            val label = getString(if (sharing) R.string.stop_sharing else R.string.prepare_sharing)
            if (binding.btnPrepareShare.text != label) binding.btnPrepareShare.text = label
            binding.btnPrepareShare.postDelayed(this, 1000)
        }
    }

    private fun setupInteractions() {
        binding.disableDeveloper.setOnClickListener {
            ConfigStore.developerMode = false
            ReverseUplinkService.stop(this)
            WebRtcStreamManager.stopSharing()
            KeepAwakeManager.release()
            ServerLifecycleManager.syncLocalServers(this)
            finish()
        }
        binding.btnOpenSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.btnOpenTriggers.setOnClickListener {
            startActivity(Intent(this, TriggerRulesActivity::class.java))
        }
        binding.btnOpenDeepLinks.setOnClickListener {
            startActivity(Intent(this, DeepLinkLabActivity::class.java))
        }

        binding.switchOverlay.setOnCheckedChangeListener { _, isChecked ->
            if (ConfigStore.overlayEnabled != isChecked) {
                ConfigStore.overlayEnabled = isChecked
                StateHub.refreshOverlay(this)
            }
        }

        binding.btnToggleToken.setOnClickListener {
            tokenRevealed = !tokenRevealed
            renderToken()
        }

        binding.btnCopyToken.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Skyfall Bearer Token", ConfigStore.authToken))
            Toast.makeText(this, "Bearer token copied", Toast.LENGTH_SHORT).show()
        }

        binding.btnRotateToken.setOnClickListener {
            ConfigStore.rotateAuthToken()
            tokenRevealed = true
            renderToken()
            Toast.makeText(this, "Bearer token rotated", Toast.LENGTH_SHORT).show()
        }

        binding.btnPrepareShare.setOnClickListener {
            when {
                WebRtcStreamManager.isSharing() -> WebRtcStreamManager.stopSharing()
                !ConfigStore.autoAcceptScreenShare -> Toast.makeText(this, R.string.share_opt_in, Toast.LENGTH_LONG).show()
                !ReverseUplinkService.isConnected -> Toast.makeText(this, R.string.share_connect, Toast.LENGTH_LONG).show()
                else -> {
                    binding.btnPrepareShare.isEnabled = false
                    Thread({
                        val approved = runCatching { WebRtcStreamManager.prepareShare(applicationContext) }.isSuccess
                        runOnUiThread {
                            if (!isDestroyed) {
                                binding.btnPrepareShare.isEnabled = true
                                Toast.makeText(this, if (approved) R.string.share_ready else R.string.share_failed,
                                    Toast.LENGTH_LONG).show()
                            }
                        }
                    }, "SkyfallShareRequest").start()
                }
            }
        }
        binding.btnConfigureUplink.setOnClickListener {
            showReverseUplinkDialog()
        }

        binding.btnShowQr.setOnClickListener {
            showPairingQrDialog()
        }

        binding.rowAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.rowOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName"),
            )
            startActivity(intent)
        }

        binding.rowIme.setOnClickListener {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            if (!isSkyfallImeEnabled(imm)) {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            } else {
                imm.showInputMethodPicker()
            }
        }

        binding.rowNotifications.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        binding.rowBattery.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName"),
            )
            runCatching { startActivity(intent) }.onFailure {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        binding.rowInstall.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName"),
                    ),
                )
            }
        }
    }

    private fun refreshUi() {
        val a11yReady = StateHub.isAccessibilityReady()
        val noA11y = ConfigStore.noAccessibilityMode

        binding.txtBridgeStatus.text = when {
            a11yReady -> "Accessibility Bridge Active"
            noA11y -> "No-Accessibility Server Mode Active"
            else -> "Accessibility Bridge Inactive"
        }

        val dotColor = when {
            a11yReady -> R.color.skyfall_success
            noA11y -> R.color.skyfall_warning
            else -> R.color.skyfall_error
        }
        binding.viewStatusDot.background.setTint(ContextCompat.getColor(this, dotColor))

        binding.switchOverlay.isChecked = ConfigStore.overlayEnabled

        val httpTag = if (ConfigStore.httpServerEnabled) "HTTP :${ConfigStore.httpPort}" else "HTTP off"
        val wsTag = if (ConfigStore.wsServerEnabled) "WS :${ConfigStore.wsPort}" else "WS off"
        binding.txtEndpointSummary.text = "$httpTag  •  $wsTag  •  ADB content://$packageName/"

        binding.txtReverseStatus.text = "Reverse Uplink: ${ReverseUplinkService.connectionStateLabel}"
        binding.txtDeviceId.text = "Device ID: ${ConfigStore.deviceId}"
        renderToken()
        refreshCapabilityBadges()
    }

    private fun renderToken() {
        val tok = ConfigStore.authToken
        binding.txtAuthToken.text = if (tokenRevealed) tok else "skf_••••••••••••••••••••"
        binding.btnToggleToken.text = if (tokenRevealed) "Hide" else "Show"
    }

    private fun refreshCapabilityBadges() {
        val a11yOk = StateHub.isAccessibilityReady()
        setBadge(binding.badgeA11y, a11yOk)

        val overlayOk = Settings.canDrawOverlays(this)
        setBadge(binding.badgeOverlay, overlayOk)

        val imeOk = StateHub.isSkyfallImeSelected(this)
        setBadge(binding.badgeIme, imeOk)

        val notifOk = SkyfallNotificationListener.isConnected
        setBadge(binding.badgeNotif, notifOk)

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryOk = pm?.isIgnoringBatteryOptimizations(packageName) == true
        setBadge(binding.badgeBattery, batteryOk)

        val installOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            packageManager.canRequestPackageInstalls()
        } else {
            true
        }
        setBadge(binding.badgeInstall, installOk)
    }

    private fun setBadge(view: TextView, ready: Boolean) {
        view.text = if (ready) "Ready" else "Setup"
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (ready) R.color.skyfall_success else R.color.skyfall_warning,
            ),
        )
    }

    private fun isSkyfallImeEnabled(imm: InputMethodManager): Boolean {
        return imm.enabledInputMethodList.any { it.packageName == packageName }
    }

    private fun showReverseUplinkDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val urlInput = EditText(this).apply {
            hint = "ws://10.0.2.2:8765/ws/{deviceId}"
            setText(ConfigStore.reverseUrl)
        }
        val tokenInput = EditText(this).apply {
            hint = "Bearer Token (optional)"
            setText(ConfigStore.reverseToken)
        }
        val keyInput = EditText(this).apply {
            hint = "Device Key (optional)"
            setText(ConfigStore.reverseServiceKey)
        }
        container.addView(urlInput)
        container.addView(tokenInput)
        container.addView(keyInput)

        AlertDialog.Builder(this)
            .setTitle("Reverse Cloud Uplink")
            .setView(container)
            .setPositiveButton(if (ConfigStore.reverseEnabled) "Reconnect" else "Connect") { _, _ ->
                ConfigStore.reverseUrl = urlInput.text.toString()
                ConfigStore.reverseToken = tokenInput.text.toString()
                ConfigStore.reverseServiceKey = keyInput.text.toString()
                ConfigStore.reverseEnabled = true
                ReverseUplinkService.start(this)
                refreshUi()
            }
            .setNeutralButton("Disconnect") { _, _ ->
                ConfigStore.reverseEnabled = false
                ReverseUplinkService.stop(this)
                refreshUi()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPairingQrDialog() {
        val payload = JSONObject().apply {
            put("app", "skyfall")
            put("deviceId", ConfigStore.deviceId)
            put("token", ConfigStore.authToken)
            put("httpPort", ConfigStore.httpPort)
            put("wsPort", ConfigStore.wsPort)
            put("reverseUrl", ConfigStore.reverseUrl)
        }.toString()

        val qrBitmap = generateQrBitmap(payload, 520)
        val imageView = ImageView(this).apply {
            setImageBitmap(qrBitmap)
            setPadding(36, 36, 36, 16)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        AlertDialog.Builder(this)
            .setTitle("Pair with Skyfall Studio")
            .setMessage("Scan with Skyfall Companion or copy the local token for ADB/LAN access.")
            .setView(imageView)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun generateQrBitmap(text: String, sizePx: Int): Bitmap {
        val matrix = MultiFormatWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        return bmp
    }
}
