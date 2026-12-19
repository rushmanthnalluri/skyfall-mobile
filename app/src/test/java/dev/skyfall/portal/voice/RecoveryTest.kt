package dev.skyfall.portal.voice

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.service.SkyfallAccessibilityService
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class RecoveryTest {
    private val main get() = shadowOf(Looper.getMainLooper())
    private fun speak(phrase: String) {
        val mic = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertFalse("mic unavailable before $phrase", mic.isDestroyed)
        mic.triggerOnResults(Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(phrase))
        })
        main.idleFor(Duration.ofSeconds(6))
    }

    @Test fun shortcutReopensMutedSessionInStandbyAndScreenOffClosesIt() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val recognition = ComponentName("test.speech", "test.speech.Service")
        shadowOf(app.packageManager).apply {
            addServiceIfNotPresent(recognition)
            addIntentFilterForService(recognition, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        }
        Profile.prefs(app).edit().putBoolean("configured", true).apply()
        VoiceShortcut.set(app, true)
        val bridge = Robolectric.buildService(SkyfallAccessibilityService::class.java).create()
        StateHub.accessibilityService = bridge.get()
        try {
            Sessions.launch(app, null) {}
            assertTrue(Sessions.running())
            main.idleFor(Duration.ofSeconds(6))
            speak("mute")
            assertTrue(shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).isDestroyed)
            val launch = Intent(app, VoiceLauncherActivity::class.java).setAction(Intent.ACTION_MAIN)
            Robolectric.buildActivity(VoiceLauncherActivity::class.java, launch).setup()
            main.idleFor(Duration.ofSeconds(6))
            speak("Skyfall wake up")
            speak("pause")
            speak("Skyfall wake up")
            assertTrue(Sessions.running())
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            main.idle()
            assertFalse(Sessions.running())
            assertTrue(shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).isDestroyed)
            Robolectric.buildActivity(VoiceLauncherActivity::class.java, launch).setup()
            val start = shadowOf(app).nextStartedService
            assertEquals(VoiceMicService::class.java.name, start.component!!.className)
            assertEquals("standby", start.action)
        } finally {
            Sessions.stop()
            StateHub.accessibilityService = null
            bridge.destroy()
        }
    }
}
