package dev.skyfall.portal.voice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AdvancedRecoveryCheckTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private var uptime = 4000L
    private var wall = 50000L
    private var boot = 7

    private fun check() = RecoveryCheck(context, { uptime }, { wall }, { boot })

    @Before fun reset() { Profile.prefs(context).edit().clear().commit() }

    @Test fun eachTerminalEventRequiresRealOrderAcrossSessions() {
        for (case in listOf(RecoveryCheck.Case.MUTE, RecoveryCheck.Case.STOP, RecoveryCheck.Case.IDLE, RecoveryCheck.Case.SCREEN_OFF)) {
            check().begin(case)
            assertFalse(check().reopenedFromShortcut())
            assertTrue(check().observed(case))
            assertFalse(check().wokeByVoice())
            assertNull(check().report(noTouch = true))
            assertTrue(check().reopenedFromShortcut())
            assertNull(check().report(noTouch = true))
            assertTrue(check().wokeByVoice())
            assertNull(check().report(noTouch = true))
            assertFalse(check().clockOpened("clock", "clock", "clock"))
            assertFalse(check().clockOpened(null, "clock", "clock"))
            assertFalse(check().clockOpened("home", "clock", "other"))
            assertTrue(check().clockOpened("home", "clock", "clock"))
            assertEquals(case, check().report(noTouch = true))
            assertEquals(RecoveryCheck.Result.NO_TOUCH_REPORTED, RecoveryCheck.result(context, case))
            assertNull(check().report(noTouch = true))
        }
    }

    @Test fun assistedRouteCanBeReportedButCannotBeRecordedAsNoTouch() {
        val case = RecoveryCheck.Case.SCREEN_OFF
        check().begin(case)
        assertNull(check().report(noTouch = false))
        assertTrue(check().observed(case))
        assertTrue(check().assistedOnly())
        assertFalse(check().reopenedFromShortcut())
        assertNull(check().report(noTouch = true))
        assertEquals(case, check().report(noTouch = false))
        assertEquals(RecoveryCheck.Result.HELP_REPORTED, RecoveryCheck.result(context, case))
        check().invalidateShortcutResults()
        assertNull(RecoveryCheck.result(context, case))
    }

    @Test fun microphoneCaseRequiresAnInterruptionAndReturnToRecognition() {
        val case = RecoveryCheck.Case.MIC
        check().begin(case)
        assertFalse(check().micReady())
        assertTrue(check().observed(case))
        assertFalse(check().reopenedFromShortcut())
        assertTrue(check().micReady())
        assertFalse(check().micReady())
        assertEquals(case, check().report(noTouch = true))
    }

    @Test fun unexpectedStopExpiredAttemptOrRebootCannotProduceResult() {
        val case = RecoveryCheck.Case.IDLE
        check().begin(case)
        assertFalse(check().observed(RecoveryCheck.Case.SCREEN_OFF))
        assertFalse(check().observed(case))
        check().begin(case)
        uptime += 10 * 60_000L + 1
        wall += 10 * 60_000L + 1
        assertFalse(check().observed(case))
        check().begin(case)
        boot++
        assertFalse(check().observed(case))
        assertNull(RecoveryCheck.result(context, case))
    }

    private fun independent(case: RecoveryCheck.Case) {
        check().begin(case)
        assertTrue(check().observed(case))
        assertTrue(check().reopenedFromShortcut())
        assertTrue(check().wokeByVoice())
        assertTrue(check().clockOpened("home", "clock", "clock"))
        assertEquals(case, check().report(true))
    }

    @Test fun setupRequiresTwoConsecutiveReturnsForEachCaseAndTheClockLesson() {
        VoiceShortcut.set(context, true)
        val mute = RecoveryCheck.Case.MUTE
        independent(mute)
        check().begin(mute)
        check().observed(mute)
        check().report(false)
        assertEquals(0, check().count(mute))
        for (case in RecoveryCheck.Case.entries.filterNot { it == RecoveryCheck.Case.MIC }) {
            assertEquals(case, check().next())
            independent(case)
            assertEquals(case, check().next())
            independent(case)
        }
        assertFalse(check().passed())
        Profile.prefs(context).edit().putBoolean("verifiedClockTab", true).apply()
        assertTrue(check().passed())
        android.provider.Settings.Secure.putString(context.contentResolver, "assistant", "new/Assistant")
        assertFalse(check().passed())
        assertEquals(0, check().count(mute))
    }

    @Test fun abandonedSecondCheckBreaksTheStreak() {
        val case = RecoveryCheck.Case.STOP
        independent(case)
        check().begin(case)
        check().observed(case)
        uptime += 601000
        assertFalse(check().reopenedFromShortcut())
        assertEquals(0, check().count(case))
    }
}
