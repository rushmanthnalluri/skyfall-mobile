package dev.skyfall.portal.voice

import dev.skyfall.portal.model.UiNodeElement

/** Suggestions only. No actions, external inference, or readback of field contents. */
internal object ContextualHelp {
    private val messageApps = setOf("com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms")
    private val safeLabels = setOf("search", "timer", "alarm", "stopwatch", "clock", "world clock",
        "inbox", "drafts", "notes", "settings", "back")

    fun describe(screen: Screen): String {
        val controls = screen.controls.filter { it.visibleToUser && it.enabled && !it.password }
        val labels = controls.filterNot(UiNodeElement::editable).map { normalize(it.label()) }
        val matchCounts = screen.controls.groupingBy { normalize(it.label()) }.eachCount()
        val choices = labels.filter { it in safeLabels && matchCounts[it] == 1 }
            .take(2).map { "tap $it" }
        val messages = screen.pkg in messageApps
        val focused = controls.any { it.editable && it.focused }
        return buildString {
            if (messages) append("You're in Messages. ")
            if (focused) {
                append("A text field is focused. Say dictate to edit a draft or recover saved draft. ")
                if (messages) append("Review the draft before sending. ")
            } else if (controls.any(UiNodeElement::editable)) {
                append("There is a text field. Say read screen to find it, then tap its number. ")
            }
            if (choices.isNotEmpty()) append("You can say ").append(choices.joinToString(" or ")).append(". ")
            if (controls.isEmpty()) {
                append("No interactive controls are available. Say read text, go back, or open another app.")
            } else {
                append("Say read screen for numbered controls, or go back.")
            }
        }
    }
}
