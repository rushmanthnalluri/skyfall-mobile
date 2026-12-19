package dev.skyfall.portal.voice

import dev.skyfall.portal.model.UiNodeElement

/** Voice numbers refer only to the controls announced on the last spoken page. */
internal class SpokenTargets {
    private var pkg = ""
    private var window = -1
    private var announced = emptyMap<Int, UiNodeElement>()

    fun announce(screen: Screen, page: Int) {
        pkg = screen.pkg
        window = screen.window
        announced = screen.controls.drop(page * 6).take(6)
            .filter { it.enabled && it.visibleToUser }.mapNotNull { node -> node.index?.let { it to node } }.toMap()
    }

    fun matches(screen: Screen, number: Int): Boolean {
        if (screen.pkg != pkg || screen.window != window) return false
        val before = announced[number] ?: return false
        val now = screen.controls.singleOrNull { it.index == number } ?: return false
        return before.sameTapTarget(now)
    }

    fun clear() { announced = emptyMap() }
}

internal fun UiNodeElement.sameTapTarget(other: UiNodeElement): Boolean =
    enabled && visibleToUser && !password && other.enabled && other.visibleToUser && !other.password &&
        packageName == other.packageName && resourceId == other.resourceId && className == other.className &&
        bounds == other.bounds && category == other.category && label() == other.label() &&
        checked == other.checked && selected == other.selected
