package dev.skyfall.portal.voice

import dev.skyfall.portal.model.NodeCategory
import dev.skyfall.portal.model.UiBounds
import dev.skyfall.portal.model.UiNodeElement
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextualHelpTest {
    private fun control(text: String, editable: Boolean = false, focused: Boolean = false) =
        UiNodeElement(0, "View", "com.google.android.apps.messaging", "id", text, "", "", UiBounds(0,0,100,100),
            true,false,false,false,editable,false,true,focused,false,true,true,NodeCategory.CLICKABLE)
    private fun help(vararg nodes: UiNodeElement) =
        ContextualHelp.describe(Screen("com.google.android.apps.messaging", 1, nodes.toList(), listOf("private contents")))

    @Test fun offersDraftHelpWithoutReadingPrivateTextOrSuggestingSend() {
        val text = help(control("private message body", editable = true, focused = true), control("Send"))
        assertTrue(text.contains("Messages"))
        assertTrue(text.contains("recover saved draft"))
        assertFalse(text.contains("private"))
        assertFalse(text.contains("tap send"))
    }

    @Test fun suggestsOnlyAnExposedUniqueSafeLabel() {
        assertTrue(help(control("Search")).contains("tap search"))
        assertFalse(help(control("Search"), control("Search")).contains("tap search"))
        assertFalse(help(control("Search").copy(enabled = false)).contains("tap search"))
        assertFalse(help(control("Search"), control("Search").copy(enabled = false)).contains("tap search"))
        assertTrue(help().contains("No interactive controls"))
    }
}
