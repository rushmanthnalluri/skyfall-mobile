package dev.skyfall.portal.input

import android.view.inputmethod.ExtractedText
import android.view.inputmethod.InputConnection
import io.mockk.every
import io.mockk.mockk
import io.mockk.verifyOrder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputConnectionHelperTest {

    @Test
    fun `writeText clears extracted text before committing new UTF-8 string`() {
        val ic = mockk<InputConnection>(relaxed = true)
        every { ic.getExtractedText(any(), any()) } returns ExtractedText().apply { text = "old value" }
        every { ic.commitText("hello 🚀", 1) } returns true

        val ok = InputConnectionHelper.writeText(ic, "hello 🚀", clearFirst = true)
        assertTrue(ok)
        verifyOrder {
            ic.beginBatchEdit()
            ic.setSelection(0, 9)
            ic.commitText("", 0)
            ic.commitText("hello 🚀", 1)
            ic.endBatchEdit()
        }
    }

    @Test
    fun `writeText returns false when InputConnection is null`() {
        assertFalse(InputConnectionHelper.writeText(null, "abc", clearFirst = false))
    }
}
