package dev.skyfall.portal.voice

/** The tutorial suggests commands only. A spoken number still needs a fresh screen lookup. */
internal class FirstSession(private var complete: Boolean) {
    private var opened = false
    private var readWindow: Pair<String, Int>? = null

    fun welcome() = if (complete) "Skyfall ready. Say help for commands."
        else "Skyfall ready. Try saying open Clock. Say help for more commands."

    fun dispatched(step: Step, screen: Screen?): String {
        if (complete) return "Done."
        if (step.op == Op.APP) {
            opened = true
            readWindow = null
            return "App opened. Say read screen to hear the numbered controls."
        }
        if (step.op == Op.TAP && step.target != null && screen != null &&
            readWindow == (screen.pkg to screen.window)) {
            complete = true
            return "Tap sent. Check the result with read screen. Say stop to finish."
        }
        return "Done."
    }

    fun afterReading(screen: Screen): String {
        if (complete || !opened || screen.controls.isEmpty()) return ""
        readWindow = screen.pkg to screen.window
        return " Say tap and a number you heard, for example a tab like Timer."
    }

    fun finished() = complete
}
