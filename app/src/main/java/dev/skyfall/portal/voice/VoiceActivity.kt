package dev.skyfall.portal.voice

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import androidx.core.content.edit
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import dev.skyfall.portal.BuildConfig
import dev.skyfall.portal.R
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.databinding.ActivityVoiceBinding

class VoiceActivity : AppCompatActivity() {
    private lateinit var ui: ActivityVoiceBinding
    private var selected = 0
    private var saved: Profile? = null
    private var speechPractice: Speech? = null
    private val practiceHandler = Handler(Looper.getMainLooper())
    private val practiceTimeout = Runnable {
        stopSpeechPractice()
        ui.speechStatus.setText(R.string.speech_practice_timeout)
    }


    private val permissions = listOf(
        Communication.CONTACTS to Manifest.permission.READ_CONTACTS,
        Communication.CALLS to Manifest.permission.CALL_PHONE,
        Communication.MESSAGES to Manifest.permission.SEND_SMS,
    )

    private fun permissionToggles() = listOf(ui.voiceContacts, ui.voiceCalls, ui.voiceMessages)

    private fun setupHandsFree() {
        val prefs = Profile.prefs(this)
        ui.voiceLauncher.isChecked = VoiceShortcut.enabled(this)
        ui.voiceLauncher.setOnClickListener { VoiceShortcut.set(this, ui.voiceLauncher.isChecked) }
        ui.voiceAwake.isChecked = prefs.getBoolean("voiceAwake", false)
        ui.voiceAwake.setOnClickListener { prefs.edit { putBoolean("voiceAwake", ui.voiceAwake.isChecked) } }
        val store = RecoverableDraftStore(applicationContext)
        ui.voiceDraft.isChecked = store.enabled
        ui.voiceDraft.setOnClickListener {
            val enabled = ui.voiceDraft.isChecked
            ui.voiceDraft.isEnabled = false
            Thread {
                val updated = runCatching { store.setEnabled(enabled) }.getOrDefault(false)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        ui.voiceDraft.isChecked = store.enabled
                        ui.voiceDraft.isEnabled = true
                        if (!updated) message(getString(R.string.voice_draft_error))
                    }
                }
            }.start()
        }
        permissionToggles().forEachIndexed { index, toggle ->
            val (key, permission) = permissions[index]
            toggle.setOnClickListener {
                if (toggle.isChecked && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                    toggle.isChecked = false
                    requestPermissions(arrayOf(permission), 200 + index)
                } else prefs.edit { putBoolean(key, toggle.isChecked) }
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, names, grants)
        if (code == MIC_PRACTICE_REQUEST) {
            if (grants.firstOrNull() == PackageManager.PERMISSION_GRANTED) startSpeechPractice()
            else ui.speechStatus.setText(R.string.speech_practice_permission)
            return
        }
        val (key, permission) = permissions.getOrNull(code - 200) ?: return
        val granted = names.firstOrNull() == permission && grants.firstOrNull() == PackageManager.PERMISSION_GRANTED
        Profile.prefs(this).edit { putBoolean(key, granted) }
        if (!granted) message("Permission declined. You can still use numbers, drafts and the dialer.")
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ui = ActivityVoiceBinding.inflate(layoutInflater)
        setContentView(ui.root)
        if (BuildConfig.VOICE_ONLY) {
            ui.providerSection.isVisible = false
            ui.voiceCalls.isVisible = false
            ui.voiceMessages.isVisible = false
        }
        setupHandsFree()
        setupSpeechPreferences()
        ViewCompat.setOnApplyWindowInsetsListener(ui.root) { view, insets ->
            val b = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime(),
            )
            view.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        saved = runCatching { Profile.load(this) }.onFailure {
            message("Could not decrypt the key. Enter it again.")
        }.getOrNull()
        selected = saved?.provider() ?: 0
        ui.provider.adapter = ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,Profile.NAMES)
        ui.provider.setSelection(selected)
        ui.model.setText(saved?.model())
        ui.steps.setText((saved?.steps() ?: 8).toString())
        ui.vision.isChecked = saved?.vision() == true
        ui.endpoint.setText(saved?.endpoint())
        ui.key.hint = if (saved?.key().isNullOrEmpty()) "API key" else "Saved key · blank keeps it"
        options()
        ui.provider.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position == selected) return
                selected = position
                ui.key.setText("")
                ui.key.hint = "API key"
                ui.vision.isChecked = false
                ui.model.setText(Profile.MODELS[position])
                options()
            }
        }
        ui.bridge.setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                .onFailure { message(getString(R.string.home_access_open_failed)) }
        }
        ui.assistant.setOnClickListener {
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val roles = getSystemService(android.app.role.RoleManager::class.java)
                    val role = android.app.role.RoleManager.ROLE_ASSISTANT
                    if (roles.isRoleAvailable(role) && !roles.isRoleHeld(role)) {
                        startActivity(roles.createRequestRoleIntent(role))
                        return@runCatching
                    }
                }
                startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            }
                .onFailure { message("Choose Skyfall under Default apps, Digital assistant.") }
        }
        ui.save.setOnClickListener { if (save()) message("Settings saved.") }
        ui.startVoice.setOnClickListener {
            stopSpeechPractice()
            if (Sessions.running()) {
                Sessions.stop()
                refresh()
            } else if (BuildConfig.VOICE_ONLY || save()) {
                if (StateHub.isAccessibilityReady() && BuildConfig.VOICE_ONLY) {
                    Profile.prefs(this).edit { putBoolean("configured", true) }
                }
                startActivity(Intent(this,VoiceStartActivity::class.java))
            }
        }
        ui.runTask.setOnClickListener {
            stopSpeechPractice()
            val goal = ui.goal.text.toString().trim()
            when {
                Sessions.running() -> message("Stop the active session first.")
                !StateHub.isAccessibilityReady() -> message("Enable Skyfall in Accessibility first.")
                goal.isEmpty() -> ui.goal.error = "Enter your request."
                selected == 0 -> message("Select an AI provider to run a task.")
                save() -> {
                    Sessions.launch(this,goal) {}
                    if (Sessions.running()) moveTaskToBack(true)
                }
            }
        }
        ui.clear.setOnClickListener {
            if (Sessions.running()) message("Stop the session before clearing history.")
            else {
                Profile.prefs(this).edit { remove("runs") }
                refresh()
            }
        }
    }

    private fun setupSpeechPreferences() {
        val prefs = SpeechPreferences.load(this)
        ui.speechLocale.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, SpeechLocale.entries.map { it.label },
        )
        ui.speechLocale.setSelection(prefs.locale.ordinal)
        ui.speechLocalOnly.isChecked = prefs.onDeviceOnly
        ui.speechReadAlias.setText(prefs.readAlias)
        ui.speechTextAlias.setText(prefs.textAlias)
        ui.speechHelpAlias.setText(prefs.helpAlias)
        ui.speechSave.setOnClickListener {
            stopSpeechPractice()
            saveSpeechPreferences()?.let { config ->
                ui.speechStatus.text = if (config.canStart(this)) getString(R.string.speech_saved)
                    else config.unavailableMessage()
            }
        }
        ui.speechPractice.setOnClickListener {
            if (speechPractice != null) {
                stopSpeechPractice()
                ui.speechStatus.setText(R.string.speech_practice_stopped)
            } else startSpeechPractice()
        }
    }

    private fun saveSpeechPreferences(): SpeechPreferences? {
        val next = SpeechPreferences(
            locale = SpeechLocale.entries.getOrElse(ui.speechLocale.selectedItemPosition) { SpeechLocale.US },
            onDeviceOnly = ui.speechLocalOnly.isChecked,
            readAlias = ui.speechReadAlias.text.toString().trim(),
            textAlias = ui.speechTextAlias.text.toString().trim(),
            helpAlias = ui.speechHelpAlias.text.toString().trim(),
        )
        return try {
            next.save(this)
            next
        } catch (e: IllegalArgumentException) {
            ui.speechStatus.text = e.message
            null
        }
    }

    private fun startSpeechPractice() {
        if (Sessions.running()) {
            ui.speechStatus.setText(R.string.speech_practice_stop_active)
            return
        }
        val prefs = saveSpeechPreferences() ?: return
        if (!prefs.canStart(this)) {
            ui.speechStatus.text = prefs.unavailableMessage()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_PRACTICE_REQUEST)
            return
        }
        ui.speechPractice.setText(R.string.speech_practice_stop)
        ui.speechStatus.setText(R.string.speech_practice_starting)
        speechPractice = Speech(this, { heard ->
            val command = prefs.expandAlias(heard)
            stopSpeechPractice()
            ui.speechStatus.text = getString(R.string.speech_practice_heard, heard.take(160), command.take(160))
        }, { reason ->
            stopSpeechPractice()
            ui.speechStatus.text = reason
        }) {
            ui.speechStatus.setText(R.string.speech_practice_listening)
        }.also { it.enable(true) }
        practiceHandler.postDelayed(practiceTimeout, 15_000)
    }

    private fun stopSpeechPractice() {
        practiceHandler.removeCallbacks(practiceTimeout)
        speechPractice?.close()
        speechPractice = null
        ui.speechPractice.setText(R.string.speech_try)
    }

    override fun onStop() {
        val practising = speechPractice != null
        stopSpeechPractice()
        if (practising) ui.speechStatus.setText(R.string.speech_practice_stopped)
        super.onStop()
    }

    private companion object {
        const val MIC_PRACTICE_REQUEST = 240
    }

    private fun options() {
        ui.options.isVisible = selected != 0
        ui.endpoint.isVisible = selected == 3
        ui.runTask.isEnabled = selected != 0
    }

    private fun save(): Boolean = try {
        val url = if (selected == 3) ui.endpoint.text.toString().trim() else ""
        val previous = saved?.takeIf { it.provider() == selected && it.endpoint() == url }
        val key = if (selected == 0) "" else ui.key.text.toString().trim().ifEmpty { previous?.key().orEmpty() }
        val limit = if (selected == 0) 8 else ui.steps.text.toString().toIntOrNull() ?: 0
        val next = Profile(selected,ui.model.text.toString().trim(),url,key,limit,ui.vision.isChecked)
        next.save(this)
        saved = next
        ui.key.setText("")
        ui.key.hint = if (key.isEmpty()) "API key" else "Saved key · blank keeps it"
        true
    } catch (e: Exception) {
        message(if (e is IllegalArgumentException) e.message ?: "Check settings." else "Unable to secure your key.")
        false
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        permissionToggles().forEachIndexed { index, toggle ->
            val (key, permission) = permissions[index]
            toggle.isChecked = Communication.allowed(this, key, permission)
        }
        ui.bridge.isVisible = !StateHub.isAccessibilityReady()
        ui.startVoice.isEnabled = StateHub.isAccessibilityReady()
        ui.startVoice.text = if (Sessions.running()) "Stop session" else "Start voice"
        ui.history.text = Trajectory(this).render().ifBlank { "Your last 30 runs appear here." }
    }
}
