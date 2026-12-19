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
        for (case in listOf(RecoveryCheck.Case.STOP, RecoveryCheck.Case.IDLE, RecoveryCheck.Case.SCREEN_OFF)) {
            check().begin(case)
            assertFalse(check().reopenedFromShortcut())
            assertTrue(check().observed(case))
            assertFalse(check().wokeByVoice())
            assertNull(check().report(noTouch = true))
            assertTrue(check().reopenedFromShortcut())
            assertNull(check().report(noTouch = true))
            assertTrue(check().wokeByVoice())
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
        assertTrue(check().awaitingAssistedReport())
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
}
