package dev.skyfall.portal.voice

import android.content.Context
import android.speech.RecognizerIntent
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import dev.skyfall.portal.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class SpeechPreferencesTest {
    @Test fun defaultsAndLanguageRequest() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val defaults = SpeechPreferences.load(app)
        assertEquals("en-US", defaults.locale.tag)
        assertFalse(defaults.onDeviceOnly)
        val india = SpeechPreferences(SpeechLocale.INDIA, true)
        assertEquals("en-IN", india.intent().getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        assertTrue(india.installedExactly(listOf("en_IN")))
        assertFalse(india.installedExactly(listOf("en-US", "en")))
    }

    @Test fun familiarPhrasesMatchExactlyAndCannotReplaceCommands() {
        val prefs = SpeechPreferences(readAlias = "What is here", textAlias = "Read it out", helpAlias = "నా సహాయం")
        prefs.validate()
        assertEquals("read screen", prefs.expandAlias(" what   is here? "))
        assertEquals("read text", prefs.expandAlias("Read it out"))
        assertEquals("help", prefs.expandAlias("నా సహాయం"))
        assertEquals("What is here please", prefs.expandAlias("What is here please"))
        assertTrue(runCatching { SpeechPreferences(readAlias = "stop").validate() }.isFailure)
        assertTrue(runCatching { SpeechPreferences(readAlias = "Open maps").validate() }.isFailure)
        assertTrue(runCatching { SpeechPreferences(readAlias = "look", textAlias = "LOOK").validate() }.isFailure)
    }

    @Config(sdk = [32])
    @Test fun settingsPersistAndUnavailableOnDevicePracticeDoesNotRecord() {
        val activity = Robolectric.buildActivity(VoiceActivity::class.java).setup().get()
        activity.findViewById<Spinner>(R.id.speech_locale).setSelection(SpeechLocale.INDIA.ordinal)
        activity.findViewById<CompoundButton>(R.id.speech_local_only).isChecked = true
        activity.findViewById<EditText>(R.id.speech_read_alias).setText("tell me the controls")
        activity.findViewById<Button>(R.id.speech_practice).performClick()

        val saved = SpeechPreferences.load(activity)
        assertEquals(SpeechLocale.INDIA, saved.locale)
        assertTrue(saved.onDeviceOnly)
        assertFalse(saved.canStart(activity))
        assertEquals("read screen", saved.expandAlias("tell me the controls"))
        assertTrue(activity.findViewById<TextView>(R.id.speech_status).text.contains("No audio was recorded"))
        activity.finish()
    }
}
