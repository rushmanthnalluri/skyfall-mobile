package dev.skyfall.portal.input

import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

/**
 * Pure helper for safely replacing or appending text in an Android InputConnection.
 */
object InputConnectionHelper {

    fun writeText(
        connection: InputConnection?,
        text: String,
        clearFirst: Boolean,
    ): Boolean {
        if (connection == null) return false
        connection.beginBatchEdit()
        return try {
            if (clearFirst) {
                clear(connection)
            }
            connection.commitText(text, 1)
        } finally {
            connection.endBatchEdit()
        }
    }

    fun clear(connection: InputConnection?): Boolean {
        if (connection == null) return false
        val extracted = runCatching {
            connection.getExtractedText(ExtractedTextRequest(), 0)
        }.getOrNull()
        if (extracted != null && extracted.text != null) {
            val totalLen = extracted.text.length
            if (totalLen > 0) {
                connection.setSelection(0, totalLen)
                connection.commitText("", 0)
                return true
            }
        }
        val before = connection.getTextBeforeCursor(4096, 0)?.length ?: 0
        val after = connection.getTextAfterCursor(4096, 0)?.length ?: 0
        return if (before > 0 || after > 0) {
            connection.deleteSurroundingText(before, after)
        } else {
            true
        }
    }
}
