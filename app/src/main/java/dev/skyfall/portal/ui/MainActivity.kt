package dev.skyfall.portal.ui

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import dev.skyfall.portal.BuildConfig
import dev.skyfall.portal.R
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.databinding.ActivityWelcomeBinding
import dev.skyfall.portal.service.ServerLifecycleManager
import dev.skyfall.portal.voice.Profile
import dev.skyfall.portal.voice.RecoveryCheck
import dev.skyfall.portal.voice.SpeechPreferences
import dev.skyfall.portal.voice.Sessions
import dev.skyfall.portal.voice.VoiceActivity
import dev.skyfall.portal.voice.VoiceShortcut
import dev.skyfall.portal.voice.VoiceStartActivity

/** The first voice session needs only Accessibility and microphone access. */
class MainActivity : AppCompatActivity() {
    private lateinit var ui: ActivityWelcomeBinding
    private val restartListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (RecoveryCheck.isDashboardKey(key)) refreshRestartStatus()
    }
    private val micGranted get() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    private val micSettings get() = !micGranted && Profile.prefs(this).getBoolean("micDenied", false) &&
        !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Profile.prefs(this).edit().putBoolean("micDenied", !granted).apply()
        if (granted) begin() else refresh()
    }
    private val accessibility = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (StateHub.isAccessibilityReady()) advance() else refresh()
    }
    private val appSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (micGranted) advance() else refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConfigStore.init(this)
        ui = ActivityWelcomeBinding.inflate(layoutInflater)
        setContentView(ui.root)
        ViewCompat.setAccessibilityHeading(ui.heading, true)
        ViewCompat.setOnApplyWindowInsetsListener(ui.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ui.tryVoice.setOnClickListener {
            if (Sessions.running()) {
                Sessions.stop()
                refresh()
            } else advance()
        }
        ui.shortcut.setOnClickListener {
            VoiceShortcut.set(this, ui.shortcut.isChecked)
            refresh()
        }
        ui.options.setOnClickListener { startActivity(Intent(this, VoiceActivity::class.java)) }
        ui.developer.isVisible = !BuildConfig.VOICE_ONLY
        if (!BuildConfig.VOICE_ONLY) ui.developer.setOnClickListener {
            if (ConfigStore.developerMode) openDeveloper() else AlertDialog.Builder(this)
                .setTitle(R.string.developer_open).setMessage(R.string.developer_explain)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.developer_enable) { _, _ ->
                    ConfigStore.developerMode = true
                    ServerLifecycleManager.syncLocalServers(this)
                    openDeveloper()
                }.show()
        }
    }

    private fun openDeveloper() = startActivity(Intent(this, DeveloperActivity::class.java))

    private fun advance() {
        val speech = SpeechPreferences.load(this)
        when {
            !StateHub.isAccessibilityReady() -> AlertDialog.Builder(this)
                .setTitle(R.string.home_access_title).setMessage(R.string.home_access_help)
                .setNeutralButton(R.string.home_access_blocked) { _, _ ->
                    AlertDialog.Builder(this).setTitle(R.string.home_access_blocked)
                        .setMessage(R.string.home_access_blocked_help)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.home_open_access) { _, _ ->
                    runCatching { accessibility.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        .onFailure {
                            ui.setupHelp.setText(R.string.home_access_open_failed)
                            ui.setupHelp.isVisible = true
                        }
                }.show()
            !speech.canStart(this) -> {
                ui.setupHelp.text = speech.unavailableMessage()
                ui.setupHelp.isVisible = true
            }
            micSettings -> runCatching { appSettings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"))) }.onFailure {
                ui.setupHelp.setText(R.string.home_mic_denied)
                ui.setupHelp.isVisible = true
            }
            !micGranted -> permission.launch(Manifest.permission.RECORD_AUDIO)
            else -> begin()
        }
    }

    private fun begin() {
        if (Sessions.running() || !StateHub.isAccessibilityReady() || !micGranted) return
        val speech = SpeechPreferences.load(this)
        if (!speech.canStart(this)) {
            ui.setupHelp.text = speech.unavailableMessage()
            ui.setupHelp.isVisible = true
            return
        }
        Profile.prefs(this).edit().putBoolean("configured", true).apply()
        startActivity(Intent(this, VoiceStartActivity::class.java))
    }

    override fun onStart() {
        super.onStart()
        Profile.prefs(this).registerOnSharedPreferenceChangeListener(restartListener)
    }

    override fun onStop() {
        Profile.prefs(this).unregisterOnSharedPreferenceChangeListener(restartListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refreshRestartStatus() {
        val check = RecoveryCheck(this)
        ui.restartStatus.setText(when {
            !VoiceShortcut.enabled(this) -> R.string.home_restart_off
            check.passed() && micGranted && StateHub.isAccessibilityReady() &&
                SpeechPreferences.load(this).canStart(this) -> R.string.home_restart_reported
            else -> R.string.home_restart_pending
        })
        val lines = listOf(
            RecoveryCheck.Case.MUTE to R.string.home_recovery_case_mute,
            RecoveryCheck.Case.STOP to R.string.home_recovery_case_stop,
            RecoveryCheck.Case.IDLE to R.string.home_recovery_case_idle,
            RecoveryCheck.Case.SCREEN_OFF to R.string.home_recovery_case_screen_off,
            RecoveryCheck.Case.MIC to R.string.home_recovery_case_mic,
        ).map { (case, label) ->
            val result = when (RecoveryCheck.result(this, case)) {
                RecoveryCheck.Result.NO_TOUCH_REPORTED -> R.string.home_recovery_result_no_touch
                RecoveryCheck.Result.HELP_REPORTED -> R.string.home_recovery_result_assisted
                null -> R.string.home_recovery_result_unverified
            }
            val detail = if (case == RecoveryCheck.Case.MIC) getString(result)
                else getString(R.string.home_recovery_count, getString(result), check.count(case))
            getString(R.string.home_recovery_result_line, getString(label), detail)
        }
        val lesson = if (Profile.prefs(this).getBoolean("verifiedClockTab", false)) R.string.home_clock_done
            else R.string.home_clock_pending
        ui.advancedRecoveryStatus.text = (listOf(getString(lesson)) + lines).joinToString("\n")
    }

    private fun refresh() {
        ui.shortcut.isChecked = VoiceShortcut.enabled(this)
        refreshRestartStatus()
        ui.developer.setText(if (ConfigStore.developerMode) R.string.developer_active else R.string.developer_open)
        ui.tryVoice.setText(when {
            Sessions.running() -> R.string.home_stop
            !StateHub.isAccessibilityReady() -> R.string.home_bridge
            micSettings -> R.string.home_mic_settings
            !micGranted -> R.string.home_mic
            else -> R.string.home_start
        })
        val speech = SpeechPreferences.load(this)
        val guidance = when {
            Sessions.running() -> null
            StateHub.isAccessibilityReady() && !speech.canStart(this) -> speech.unavailableMessage()
            !micGranted && Profile.prefs(this).getBoolean("micDenied", false) -> getString(R.string.home_mic_denied)
            else -> null
        }
        ui.setupHelp.text = guidance.orEmpty()
        ui.setupHelp.isVisible = guidance != null
    }
}
