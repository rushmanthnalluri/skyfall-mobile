package dev.skyfall.portal.voice

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit

/** Stores event milestones, never audio, transcripts, or the source of a launcher input. */
internal class RecoveryCheck(
    private val context: Context,
    private val uptime: () -> Long = SystemClock::elapsedRealtime,
    private val wallTime: () -> Long = System::currentTimeMillis,
    private val bootCount: () -> Int = {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    },
) {
    enum class Case(val spokenName: String) {
        MUTE("mute"), STOP("stop"), IDLE("idle timeout"), SCREEN_OFF("screen off"), MIC("microphone interruption"),
    }
    enum class Result { NO_TOUCH_REPORTED, HELP_REPORTED }
    private enum class Phase { ARMED, OBSERVED, REOPENED, AWAITING_CLOCK, AWAITING_REPORT, ASSISTED_ONLY }
    private data class Attempt(val case: Case, val phase: Phase, val start: Long, val wall: Long, val boot: Int)

    private val prefs = Profile.prefs(context)

    // Older results did not include a successful Clock launch and cannot qualify for setup.
    private fun configuration(): String {
        fun setting(key: String) = runCatching { Settings.Secure.getString(context.contentResolver, key) }.getOrNull()
        val speech = SpeechPreferences.load(context)
        return listOf(android.os.Build.FINGERPRINT, setting("assistant"), setting("voice_interaction_service"),
            setting("voice_recognition_service"), speech.locale.tag, speech.onDeviceOnly).joinToString("|")
    }

    private fun checkConfiguration() {
        val key = configuration()
        if (prefs.getString(CONFIG_KEY, null) != key) {
            prefs.edit {
                putString(CONFIG_KEY, key)
                remove(PENDING_KEY)
                Case.entries.forEach {
                    remove(resultKey(it))
                    remove(countKey(it))
                }
            }
        }
    }

    init { checkConfiguration() }

    fun count(case: Case) = prefs.getInt(countKey(case), 0)
    fun next() = Case.entries.firstOrNull { it != Case.MIC && count(it) < 2 }
    fun passed(): Boolean {
        checkConfiguration()
        return read()?.case.let { it == null || it == Case.MIC } && VoiceShortcut.enabled(context) &&
            next() == null && prefs.getBoolean("verifiedClockTab", false)
    }

    fun hint(): String {
        if (passed()) return "Setup checks complete. Keep a backup ready."
        if (!VoiceShortcut.enabled(context)) return "Keep a backup ready. Enable the Skyfall Voice shortcut to check recovery."
        val case = next() ?: return "Say open Clock to try the Clock lesson."
        return "Say check recovery to practice ${case.spokenName}. Keep a backup ready."
    }

    fun begin(case: Case): String {
        checkConfiguration()
        cancel()
        write(Attempt(case, Phase.ARMED, uptime(), wallTime(), bootCount()))
        val step = when (case) {
            Case.MUTE -> "When ready, say mute."
            Case.STOP -> "If ready, say stop."
            Case.IDLE -> "Stay silent for five minutes. Skyfall will keep the screen on for this check. Wait for the session to end."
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

    fun wokeByVoice(): Boolean = advance(Phase.REOPENED, Phase.AWAITING_CLOCK) { it != Case.MIC }

    fun waitingForClock() = read()?.phase == Phase.AWAITING_CLOCK

    fun clockOpened(previous: String?, launched: String?, foreground: String?): Boolean {
        if (previous.isNullOrBlank() || launched.isNullOrBlank() || previous == launched || foreground != launched) return false
        return advance(Phase.AWAITING_CLOCK, Phase.AWAITING_REPORT) { it != Case.MIC }
    }

    fun micReady(): Boolean = advance(Phase.OBSERVED, Phase.AWAITING_REPORT) { it == Case.MIC }

    // A user can report needing help after opening Skyfall through an alternate method.
    fun assistedOnly(): Boolean {
        val attempt = read() ?: return false
        if (attempt.phase == Phase.ARMED) return false
        prefs.edit {
            remove(countKey(attempt.case))
            remove(resultKey(attempt.case))
        }
        write(attempt.copy(phase = Phase.ASSISTED_ONLY))
        return true
    }

    fun report(noTouch: Boolean): Case? {
        checkConfiguration()
        val current = read() ?: return null
        if (current.phase == Phase.ARMED || (noTouch && current.phase != Phase.AWAITING_REPORT)) return null
        prefs.edit {
            remove(PENDING_KEY)
            putInt(countKey(current.case), if (noTouch) (count(current.case) + 1).coerceAtMost(2) else 0)
            putString(resultKey(current.case), if (noTouch) Result.NO_TOUCH_REPORTED.name else Result.HELP_REPORTED.name)
        }
        return current.case
    }

    fun active(): Boolean = read() != null

    fun cancel() {
        val raw = prefs.getString(PENDING_KEY, null) ?: return
        val case = Case.entries.firstOrNull { it.name == raw.substringBefore(':') }
        prefs.edit {
            remove(PENDING_KEY)
            if (case != null) {
                remove(countKey(case))
                remove(resultKey(case))
            }
        }
    }

    fun invalidateShortcutResults() {
        prefs.edit {
            remove(PENDING_KEY)
            Case.entries.filterNot { it == Case.MIC }.forEach {
                remove(resultKey(it))
                remove(countKey(it))
            }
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
        private const val CONFIG_KEY = "recoveryConfiguration"
        private const val PENDING_KEY = "clockRecoveryPending"
        private const val RESULT_PREFIX = "clockRecovery."
        private const val TTL_MS = 10 * 60_000L
        const val REPORT_PROMPT = "If your assistant reopened Skyfall without touch or help, say no touch used. Otherwise say I used help."
        const val MIC_PROMPT = "Listening again. Say report recovery no touch or report recovery needed help."
        const val ASSISTED_PROMPT = "If you used touch or help to restart, say report recovery needed help."

        private fun countKey(case: Case) = RESULT_PREFIX + "count." + case.name
        private fun resultKey(case: Case) = RESULT_PREFIX + case.name
        fun isDashboardKey(key: String?) = key == "verifiedClockTab" || key == PENDING_KEY || key?.startsWith(RESULT_PREFIX) == true

        fun result(context: Context, case: Case): Result? = result(Profile.prefs(context), case)
        private fun result(prefs: SharedPreferences, case: Case): Result? =
            Result.entries.firstOrNull { it.name == prefs.getString(resultKey(case), null) }

        fun caseFor(command: String): Case? = when (command) {
            "practice restart", "practice restart mute" -> Case.MUTE
            "practice restart stop", "practice stop recovery" -> Case.STOP
            "practice restart idle", "practice idle recovery" -> Case.IDLE
            "practice restart screen off", "practice screen off recovery" -> Case.SCREEN_OFF
            "practice restart microphone", "practice microphone recovery" -> Case.MIC
            else -> null
        }
    }
}
