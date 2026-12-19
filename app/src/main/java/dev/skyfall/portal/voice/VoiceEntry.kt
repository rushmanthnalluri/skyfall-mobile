package dev.skyfall.portal.voice

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.ContextCompat
import dev.skyfall.portal.BuildConfig
import dev.skyfall.portal.R
import dev.skyfall.portal.core.StateHub

internal object VoiceShortcut {
    fun enabled(context: Context) = context.packageManager.getComponentEnabledSetting(
        ComponentName(context, VoiceLauncherActivity::class.java)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun set(context: Context, enabled: Boolean) {
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, VoiceLauncherActivity::class.java), state, PackageManager.DONT_KILL_APP)
        if (!enabled) {
            RestartPractice.save(context, null)
            RecoveryCheck(context).invalidateShortcutResults()
        }
    }
}

/** Active only after a visible start. No command text is accepted from external intents. */
internal object Sessions {
    private var active: Session? = null
    fun stop() { active?.close() }
    fun running() = active != null
    fun recover() = active?.recover() == true

    fun launch(context: Context, goal: String?, standby: Boolean = false, onStop: () -> Unit) {
        if (BuildConfig.VOICE_ONLY && goal != null) {
            onStop()
            return
        }
        val bridge = StateHub.accessibilityService
        if (bridge == null || active != null || context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            onStop()
            return
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                RecoveryCheck(bridge).observed(RecoveryCheck.Case.SCREEN_OFF)
                stop()
            }
        }
        try {
            val profile = Profile.load(context)
            ContextCompat.registerReceiver(bridge,receiver,IntentFilter(Intent.ACTION_SCREEN_OFF),ContextCompat.RECEIVER_NOT_EXPORTED)
            active = Session(bridge,profile,goal == null) {
                active = null
                bridge.unregisterReceiver(receiver)
                onStop()
            }
            active?.start(goal, standby)
        } catch (e: Exception) {
            if (active != null) stop() else {
                runCatching { bridge.unregisterReceiver(receiver) }
                onStop()
            }
            context.message("Could not start. Check Accessibility and provider settings.")
        }
    }
}

internal fun Context.message(value: String) = Toast.makeText(this,value,Toast.LENGTH_LONG).show()

class VoiceMicService : Service() {
    private var ownsSession = false
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            if (ownsSession) Sessions.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        val channel = "skyfall_voice"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel,"Voice control",NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this,1,Intent(this,javaClass).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this,channel).setSmallIcon(R.drawable.ic_skyfall_mark)
            .setOngoing(true).setContentTitle("Skyfall voice control")
            .setContentText("Tap to stop this session").setContentIntent(stop).build()
        try {
            startForeground(7523,notification)
            if (!ownsSession) {
                ownsSession = true
                Sessions.launch(this, null, intent?.action == "standby") { ownsSession = false; stopSelf() }
            }
        } catch (e: SecurityException) {
            message("Start voice from the dashboard and allow microphone access.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (ownsSession) Sessions.stop()
        super.onDestroy()
    }
}

class VoiceTile : TileService() {
    @Suppress("DEPRECATION")
    // The PendingIntent overload only exists on API 34 and newer.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this,VoiceStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this,2,intent,PendingIntent.FLAG_IMMUTABLE))
        } else startActivityAndCollapse(intent)
    }
}

class AssistActivity : VoiceStartActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val assistant = Settings.Secure.getString(contentResolver,"assistant").orEmpty()
        if (intent.action != Intent.ACTION_ASSIST || !assistant.startsWith("$packageName/")) finish()
    }
}

/** Opt-in launcher target for Android assistants. No external extras are forwarded. */
class VoiceLauncherActivity : VoiceStartActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (intent.action != Intent.ACTION_MAIN || !VoiceShortcut.enabled(this)) finish()
    }
}

open class VoiceStartActivity : Activity() {
    private var requested = false
    override fun onResume() {
        super.onResume()
        if (isFinishing || requested) return
        val speech = SpeechPreferences.load(this)
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            message("Unlock your phone first.")
        } else if (Sessions.running() && this !is VoiceLauncherActivity) {
            Sessions.stop()
        } else if (!StateHub.isAccessibilityReady() || !Profile.prefs(this).getBoolean("configured",false)) {
            startActivity(Intent(this, dev.skyfall.portal.ui.MainActivity::class.java))
        } else if (!speech.canStart(this)) {
            message(speech.unavailableMessage() + if (BuildConfig.VOICE_ONLY) "" else " Typed tasks remain available.")
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requested = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),1)
            return
        } else if (this is VoiceLauncherActivity && Sessions.running()) {
            // The launcher can restart a muted voice session, never a typed-only task.
            if (Sessions.recover()) moveTaskToBack(true)
        } else {
            runCatching {
                val start = Intent(this, VoiceMicService::class.java)
                if (this is VoiceLauncherActivity) start.action = "standby"
                startForegroundService(start)
            }
                .onSuccess {
                    if (this !is AssistActivity) moveTaskToBack(true)
                }
                .onFailure { message("Microphone unavailable. Start from the dashboard.") }
        }
        finish()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code,permissions,results)
        if (results.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            message(if (BuildConfig.VOICE_ONLY) "Voice needs microphone access."
                else "Voice needs microphone access. You can still type a task.")
            finish()
        } else {
            requested = false
        }
    }
}
