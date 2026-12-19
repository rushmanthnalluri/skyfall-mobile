package dev.skyfall.portal.input

import android.view.inputmethod.ExtractedText
import android.view.inputmethod.InputConnection
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputConnectionHelperTest {
    private fun editor() = mockk<InputConnection>(relaxed = true).also { ic ->
        every { ic.getExtractedText(any(), any()) } returns ExtractedText().apply {
            text = "old value"
            selectionStart = 2
            selectionEnd = 3
            partialStartOffset = -1
        }
        every { ic.finishComposingText() } returns true
        every { ic.setSelection(0, 9) } returns true
    }

    @Test fun `replace commits UTF-8 once without deleting first`() {
        val ic = editor()
        every { ic.commitText("hello 🚀", 1) } returns true
        assertTrue(InputConnectionHelper.writeText(ic, "hello 🚀", clearFirst = true))
        verifyOrder {
            ic.beginBatchEdit()
            ic.finishComposingText()
            ic.setSelection(0, 9)
            ic.commitText("hello 🚀", 1)
            ic.endBatchEdit()
        }
        verify(exactly = 1) { ic.commitText(any(), any()) }
    }

    @Test fun `failed selection leaves original text alone`() {
        val ic = editor()
        every { ic.setSelection(0, 9) } returns false
        assertFalse(InputConnectionHelper.clear(ic))
        verify(exactly = 0) { ic.commitText(any(), any()) }
        verify(exactly = 0) { ic.deleteSurroundingText(any(), any()) }
    }

    @Test fun `unavailable or partial text cannot be replaced`() {
        val ic = editor()
        every { ic.getExtractedText(any(), any()) } returns ExtractedText().apply {
            text = "fragment"
            startOffset = 10
            partialStartOffset = -1
        }
        assertFalse(InputConnectionHelper.writeText(ic, "replacement", clearFirst = true))
        every { ic.getExtractedText(any(), any()) } returns null
        assertFalse(InputConnectionHelper.clear(ic))
        verify(exactly = 0) { ic.commitText(any(), any()) }
    }

    @Test fun `failed replacement restores the prior selection`() {
        val ic = editor()
        every { ic.commitText("replacement", 1) } returns false
        assertFalse(InputConnectionHelper.writeText(ic, "replacement", clearFirst = true))
        verifyOrder {
            ic.setSelection(0, 9)
            ic.commitText("replacement", 1)
            ic.setSelection(2, 3)
            ic.endBatchEdit()
        }
    }

    @Test fun `missing connection reports failure`() {
        assertFalse(InputConnectionHelper.writeText(null, "abc", clearFirst = false))
    }
}
