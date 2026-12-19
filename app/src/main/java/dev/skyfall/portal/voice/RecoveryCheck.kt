package dev.skyfall.portal.voice

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit

/** Stores event milestones, never audio, transcripts, or the source of a launcher input. */
internal class RecoveryCheck(
    context: Context,
    private val uptime: () -> Long = SystemClock::elapsedRealtime,
    private val wallTime: () -> Long = System::currentTimeMillis,
    private val bootCount: () -> Int = {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    },
) {
    enum class Case(val spokenName: String) {
        STOP("stop"), IDLE("idle timeout"), SCREEN_OFF("screen off"), MIC("microphone interruption"),
    }
    enum class Result { NO_TOUCH_REPORTED, HELP_REPORTED }
    private enum class Phase { ARMED, OBSERVED, REOPENED, AWAITING_REPORT }
    private data class Attempt(val case: Case, val phase: Phase, val start: Long, val wall: Long, val boot: Int)

    private val prefs = Profile.prefs(context)

    fun begin(case: Case): String {
        write(Attempt(case, Phase.ARMED, uptime(), wallTime(), bootCount()))
        val step = when (case) {
            Case.STOP -> "If ready, say stop."
            Case.IDLE -> "Leave the unlocked phone alone for five minutes. If its screen turns off first, restart and try the screen off check instead."
            Case.SCREEN_OFF -> "When ready, turn the screen off using your usual access method. Then wake and unlock your phone normally. Skyfall cannot unlock it."
            Case.MIC -> "If the recognizer reports that the microphone is busy or interrupted, wait for it to listen again. If safe, use your usual access method to switch briefly to another microphone app. This check cannot tell which app used the mic."
        }
        val recovery = if (case == Case.MIC) {
            "After recognition returns, report whether you needed help. If this check does not detect an interruption, it will not record a result."
        } else {
            "Once the phone is unlocked, ask your assistant to open Skyfall Voice, then say Skyfall wake up."
        }
        return "Keep a backup way to control the phone ready. $step $recovery Say cancel to stop practicing."
    }

    fun observed(case: Case): Boolean {
        val current = read() ?: return false
        if (current.phase != Phase.ARMED) return false
        if (current.case != case) {
            // A mismatch on a terminal event means this attempt cannot be completed.
            if (case != Case.MIC) cancel()
            return false
        }
        write(current.copy(phase = Phase.OBSERVED))
        return true
    }

    fun reopenedFromShortcut(): Boolean = advance(Phase.OBSERVED, Phase.REOPENED) { it != Case.MIC }

    fun wokeByVoice(): Boolean = advance(Phase.REOPENED, Phase.AWAITING_REPORT) { it != Case.MIC }

    fun micReady(): Boolean = advance(Phase.OBSERVED, Phase.AWAITING_REPORT) { it == Case.MIC }

    // A user can report needing help after opening Skyfall through an alternate method.
    fun awaitingAssistedReport(): Boolean = read()?.let { it.phase != Phase.ARMED } == true

    fun report(noTouch: Boolean): Case? {
        val current = read() ?: return null
        if (current.phase == Phase.ARMED || (noTouch && current.phase != Phase.AWAITING_REPORT)) return null
        prefs.edit {
            remove(PENDING_KEY)
            putString(resultKey(current.case), if (noTouch) Result.NO_TOUCH_REPORTED.name else Result.HELP_REPORTED.name)
        }
        return current.case
    }

    fun active(): Boolean = read() != null

    fun cancel() {
        if (prefs.contains(PENDING_KEY)) prefs.edit { remove(PENDING_KEY) }
    }

    fun invalidateShortcutResults() {
        prefs.edit {
            remove(PENDING_KEY)
            Case.entries.filterNot { it == Case.MIC }.forEach { remove(resultKey(it)) }
        }
    }

    private fun advance(from: Phase, to: Phase, accept: (Case) -> Boolean): Boolean {
        val current = read() ?: return false
        if (current.phase != from || !accept(current.case)) return false
        write(current.copy(phase = to))
        return true
    }

    private fun read(): Attempt? {
        val raw = prefs.getString(PENDING_KEY, null) ?: return null
        val attempt = runCatching {
            val (case, phase, start, wall, boot) = raw.split(':')
            Attempt(Case.valueOf(case), Phase.valueOf(phase), start.toLong(), wall.toLong(), boot.toInt())
        }.getOrNull()
        if (attempt == null || attempt.boot != bootCount() ||
            uptime() - attempt.start !in 0..TTL_MS || wallTime() - attempt.wall !in 0..TTL_MS) {
            cancel()
            return null
        }
        return attempt
    }

    private fun write(attempt: Attempt) {
        prefs.edit {
            putString(PENDING_KEY, listOf(attempt.case.name, attempt.phase.name, attempt.start, attempt.wall, attempt.boot).joinToString(":"))
        }
    }

    companion object {
        private const val PENDING_KEY = "advancedRecoveryPending"
        private const val RESULT_PREFIX = "advancedRecoveryResult."
        private const val TTL_MS = 10 * 60_000L
        const val REPORT_PROMPT = "Say report recovery no touch if you recovered without touch or help, or report recovery needed help if you needed either."
        const val ASSISTED_PROMPT = "If you used touch or help to restart, say report recovery needed help."

        private fun resultKey(case: Case) = RESULT_PREFIX + case.name
        fun isDashboardKey(key: String?) = key?.startsWith(RESULT_PREFIX) == true

        fun result(context: Context, case: Case): Result? = result(Profile.prefs(context), case)
        private fun result(prefs: SharedPreferences, case: Case): Result? =
            Result.entries.firstOrNull { it.name == prefs.getString(resultKey(case), null) }

        fun caseFor(command: String): Case? = when (command) {
            "practice restart stop", "practice stop recovery" -> Case.STOP
            "practice restart idle", "practice idle recovery" -> Case.IDLE
            "practice restart screen off", "practice screen off recovery" -> Case.SCREEN_OFF
            "practice restart microphone", "practice microphone recovery" -> Case.MIC
            else -> null
        }
    }
}
