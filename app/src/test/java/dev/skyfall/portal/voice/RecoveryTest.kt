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
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import androidx.core.view.descendants
import androidx.test.core.app.ApplicationProvider
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.service.SkyfallAccessibilityService
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.robolectric.shadows.ShadowTextToSpeech
import org.robolectric.shadows.ShadowWindowManagerImpl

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

    private fun withVoice(test: (Application) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val recognition = ComponentName("test.speech", "test.speech.Service")
        shadowOf(app.packageManager).apply {
            addServiceIfNotPresent(recognition)
            addIntentFilterForService(recognition, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        }
        Profile.prefs(app).edit().putBoolean("configured", true).apply()
        RecoveryCheck(app).invalidateShortcutResults()
        VoiceShortcut.set(app, true)
        val bridge = Robolectric.buildService(SkyfallAccessibilityService::class.java).create()
        StateHub.accessibilityService = bridge.get()
        try {
            Sessions.launch(app, null) {}
            assertTrue(Sessions.running())
            shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(0)
            main.idleFor(Duration.ofSeconds(6))
            test(app)
        } finally {
            Sessions.stop()
            StateHub.accessibilityService = null
            bridge.destroy()
        }
    }

    @Test fun fatalErrorsExplainRecoveryWithoutRestartingRecognition() = withVoice {
        for ((code, reason) in mapOf(
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS to "Microphone access denied",
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED to "does not support US English",
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE to "Install the US English speech pack",
        )) {
            val recognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            shadowOf(recognizer).triggerOnError(code)
            main.idleFor(Duration.ofSeconds(65))
            val said = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText
            assertTrue(said, said.contains(reason) && said.contains("open Skyfall Voice"))
            assertTrue(shadowOf(recognizer).isDestroyed)
            assertSame(recognizer, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            assertTrue(Sessions.recover())
            main.idleFor(Duration.ofSeconds(6))
            speak("Skyfall wake up")
        }
    }

    @Test fun mutePracticeRecordsResultOnlyAfterShortcutAndSpokenWake() = withVoice { app ->
        val launch = Intent(app, VoiceLauncherActivity::class.java).setAction(Intent.ACTION_MAIN)
        speak("no touch used")
        assertNull(RecoveryCheck.result(app, RecoveryCheck.Case.MUTE))
        speak("practice restart")
        speak("no touch used")
        assertNull(RecoveryCheck.result(app, RecoveryCheck.Case.MUTE))
        speak("practice restart")
        speak("mute")
        assertTrue(shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).isDestroyed)
        Robolectric.buildActivity(VoiceLauncherActivity::class.java, launch).setup()
        main.idleFor(Duration.ofSeconds(6))
        speak("no touch used")
        assertNull(RecoveryCheck.result(app, RecoveryCheck.Case.MUTE))
        speak("Skyfall wake up")
        assertNull(RecoveryCheck.result(app, RecoveryCheck.Case.MUTE))
        speak("no touch used")
        assertNull(RecoveryCheck.result(app, RecoveryCheck.Case.MUTE))
        assertTrue(RecoveryCheck(app).waitingForClock())
        assertTrue(RecoveryCheck(app).clockOpened("home", "clock", "clock"))
        speak("no touch used")
        assertEquals(1, RecoveryCheck(app).count(RecoveryCheck.Case.MUTE))

        speak("practice restart")
        speak("mute")
        Robolectric.buildActivity(VoiceLauncherActivity::class.java, launch).setup()
        main.idleFor(Duration.ofSeconds(6))
        speak("Skyfall wake up")
        speak("I used help")
        assertEquals(RecoveryCheck.Result.HELP_REPORTED, RecoveryCheck.result(app, RecoveryCheck.Case.MUTE))
        VoiceShortcut.set(app, false)
        assertNull(RecoveryCheck.result(app, RecoveryCheck.Case.MUTE))
    }

    @Test fun interruptedPracticeCannotBeCompletedByARegularWake() = withVoice { app ->
        speak("practice restart")
        speak("pause")
        speak("Skyfall wake up")
        speak("no touch used")
        assertNull(RecoveryCheck.result(app, RecoveryCheck.Case.MUTE))
        speak("practice restart")
        speak("mute")
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        main.idle()
        assertFalse(Sessions.running())
        Sessions.launch(app, null, standby = true) {}
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(0)
        main.idleFor(Duration.ofSeconds(6))
        speak("Skyfall wake up")
        speak("no touch used")
        assertNull(RecoveryCheck.result(app, RecoveryCheck.Case.MUTE))
    }

    @Test fun shortcutReopensMutedSessionInStandbyAndScreenOffClosesIt() = withVoice { app ->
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
    }

    @Test fun resumeButtonDisqualifiesTheAttempt() = withVoice { app ->
        val check = RecoveryCheck(app)
        speak("check recovery")
        speak("mute")
        assertTrue(check.active())
        val wm = StateHub.accessibilityService!!.getSystemService(WindowManager::class.java)
        val roots = Shadow.extract<ShadowWindowManagerImpl>(wm).views
        val buttons = roots.filterIsInstance<ViewGroup>().flatMap { it.descendants.toList() }.filterIsInstance<Button>()
        buttons.single { it.text == "Resume" }.performClick()
        main.idleFor(Duration.ofSeconds(6))
        assertFalse(check.active())
        assertEquals(0, check.count(RecoveryCheck.Case.MUTE))
    }

    @Test fun stopIdleAndScreenOffCanOnlyContinueThroughTheShortcut() = withVoice { app ->
        val check = RecoveryCheck(app)
        for (cause in listOf("stop", "idle", "screen off")) {
            speak("practice restart $cause")
            when (cause) {
                "stop" -> speak("stop")
                "idle" -> main.idleFor(Duration.ofSeconds(301))
                else -> {
                    app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
                    main.idle()
                }
            }
            assertFalse(Sessions.running())
            assertTrue(check.active())
            Sessions.launch(app, null, standby = true) {}
            shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(0)
            main.idleFor(Duration.ofSeconds(6))
            speak("Skyfall wake up")
            assertTrue(check.waitingForClock())
            speak("I used help")
            assertFalse(check.active())
        }
    }

    @Test fun dashboardRestartCanOnlyReportHelp() = withVoice { app ->
        speak("practice restart stop")
        speak("stop")
        Sessions.launch(app, null) {}
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(0)
        main.idleFor(Duration.ofSeconds(6))
        speak("no touch used")
        assertNull(RecoveryCheck.result(app, RecoveryCheck.Case.STOP))
        speak("I used help")
        assertEquals(RecoveryCheck.Result.HELP_REPORTED, RecoveryCheck.result(app, RecoveryCheck.Case.STOP))
    }
}
