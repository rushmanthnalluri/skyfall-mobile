package dev.skyfall.portal.voice

import dev.skyfall.portal.model.UiNodeElement

private val clockTabs = setOf("alarm", "alarms", "clock", "world clock", "timer", "timers", "stopwatch", "bedtime")
private fun UiNodeElement.active() = selected || (checkable && checked)

/** A new number alone doesn't prove a tab opened. Match its identity and selection state. */
internal data class ClockTab(val pkg: String, val window: Int, val label: String, val resource: String) {
    fun matches(screen: Screen): Boolean {
        if (screen.pkg != pkg || screen.window != window) return false
        val item = screen.controls.singleOrNull {
            it.visibleToUser && normalize(it.label()) == label && it.resourceId == resource
        }
        return item?.active() == true
    }
}

internal class FirstSession(private var complete: Boolean) {
    private var clock: String? = null
    private var offered: Map<Int, ClockTab> = emptyMap()

    fun welcome() = if (complete) "Skyfall ready. Say help for commands."
        else "Skyfall ready. Try saying open Clock. Say help for more commands."

    fun opened(pkg: String?) {
        clock = pkg
        offered = emptyMap()
    }

    fun afterReading(screen: Screen, page: Int): String {
        offered = emptyMap()
        if (complete || screen.pkg != clock) return ""
        offered = screen.controls.drop(page * 6).take(6).mapNotNull { item ->
            val number = item.index ?: return@mapNotNull null
            val label = normalize(item.label())
            if (label !in clockTabs || !item.enabled || !item.visibleToUser || item.active() ||
                screen.controls.count { normalize(it.label()) == label } != 1) return@mapNotNull null
            number to ClockTab(screen.pkg, screen.window, label, item.resourceId)
        }.toMap()
        val tab = offered.entries.firstOrNull() ?: return " No unselected Clock tab on this page."
        return " To open ${tab.value.label}, say tap ${tab.key}."
    }

    fun target(step: Step, before: Screen?): ClockTab? {
        if (step.op != Op.TAP || before == null || step.target == null) return null
        val tab = offered[step.target] ?: return null
        val item = before.controls.singleOrNull { it.index == step.target } ?: return null
        if (before.pkg != tab.pkg || before.window != tab.window || normalize(item.label()) != tab.label ||
            item.resourceId != tab.resource || item.active() || !item.enabled || !item.visibleToUser) return null
        return tab
    }

    fun verified() {
        complete = true
        opened(null)
    }
}
