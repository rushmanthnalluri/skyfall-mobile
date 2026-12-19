package dev.skyfall.portal.ui

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import dev.skyfall.portal.R
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.service.ServerLifecycleManager
import dev.skyfall.portal.voice.VoiceShortcut
import dev.skyfall.portal.voice.RecoveryCheck
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WelcomeTest {
    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ConfigStore.initForTesting(context.getSharedPreferences("welcome", 0))
        ConfigStore.resetToDefaults()
    }

    @Test fun firstRunNeedsNoPairingOrProvider() {
        val home = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals("Try voice control", home.findViewById<TextView>(R.id.heading).text.toString())
        assertTrue(home.findViewById<Button>(R.id.tryVoice).text.contains("accessibility"))
        assertTrue(home.findViewById<TextView>(R.id.micPrivacy).text.contains("online"))
        assertNull(home.findViewById<View>(R.id.txtAuthToken))
        assertNull(home.findViewById<View>(R.id.runTask))
        assertFalse(ConfigStore.developerMode)
        assertFalse(ServerLifecycleManager.isHttpRunning())
        assertFalse(ServerLifecycleManager.isWsRunning())
        val shortcut = home.findViewById<CompoundButton>(R.id.shortcut)
        val status = home.findViewById<TextView>(R.id.restartStatus)
        assertTrue(status.text.contains("Setup incomplete"))
        shortcut.performClick()
        assertTrue(VoiceShortcut.enabled(home))
        assertTrue(status.text.contains("check recovery"))
        val results = home.findViewById<TextView>(R.id.advancedRecoveryStatus)
        val check = RecoveryCheck(home)
        check.begin(RecoveryCheck.Case.MUTE)
        check.observed(RecoveryCheck.Case.MUTE)
        check.report(false)
        assertTrue(results.text.contains("needing touch or help"))
        assertTrue(status.text.contains("Backup access needed"))
        assertTrue(results.text.contains("0 of 2"))
        shortcut.performClick()
        assertTrue(status.text.contains("Setup incomplete"))
        assertFalse(VoiceShortcut.enabled(home))
        home.finish()
    }

    @Test fun disabledDeveloperModeSuppressesSavedServerAndBootFlags() {
        ConfigStore.httpServerEnabled = true
        ConfigStore.wsServerEnabled = true
        ConfigStore.reverseEnabled = true
        ConfigStore.noAccessibilityMode = true
        ConfigStore.reconnectAfterRestart = true
        assertFalse(ConfigStore.httpServerEnabled)
        assertFalse(ConfigStore.wsServerEnabled)
        assertFalse(ConfigStore.reverseEnabled)
        assertFalse(ConfigStore.noAccessibilityMode)
        assertFalse(ConfigStore.reconnectAfterRestart)
        ConfigStore.developerMode = true
        assertTrue(ConfigStore.httpServerEnabled)
        val before = ConfigStore.authToken
        ConfigStore.developerMode = false
        assertNotEquals(before, ConfigStore.authToken)
        ConfigStore.developerMode = true
        assertFalse(ConfigStore.reverseEnabled)
        assertFalse(ConfigStore.noAccessibilityMode)
    }
}
