package dev.skyfall.portal.voice

import android.content.Context
import androidx.core.content.edit

/** The launcher cannot tell whether it was opened by an assistant, a tap or another input. */
internal class RestartPractice {
    private enum class Phase { IDLE, READY_TO_MUTE, MUTED, REOPENED, AWAITING_REPORT }
    private var phase = Phase.IDLE

    enum class Result { NO_TOUCH_REPORTED, HELP_USED }

    fun begin() { phase = Phase.READY_TO_MUTE }
    fun active(): Boolean = phase != Phase.IDLE
    fun cancel() { phase = Phase.IDLE }

    fun mutedByVoice(): Boolean {
        if (phase != Phase.READY_TO_MUTE) return false
        phase = Phase.MUTED
        return true
    }

    fun reopenedFromShortcut() {
        if (phase == Phase.MUTED) phase = Phase.REOPENED
    }

    fun wakeByVoice(): Boolean {
        if (phase != Phase.REOPENED) return false
        phase = Phase.AWAITING_REPORT
        return true
    }

    fun resultAfterWake(result: Result): Result? {
        if (phase != Phase.AWAITING_REPORT) return null
        cancel()
        return result
    }

    companion object {
        const val RESULT_KEY = "muteRestartPracticeResult"

        fun result(context: Context): Result? =
            Result.entries.firstOrNull { it.name == Profile.prefs(context).getString(RESULT_KEY, null) }

        fun save(context: Context, result: Result?) {
            Profile.prefs(context).edit { putString(RESULT_KEY, result?.name) }
        }
    }
}
