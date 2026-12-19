package dev.skyfall.portal.input

import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

/** Replace a verified selection in one commit, without deleting the old field first. */
object InputConnectionHelper {
    fun writeText(connection: InputConnection?, text: String, clearFirst: Boolean): Boolean {
        if (connection == null) return false
        connection.beginBatchEdit()
        return try {
            if (clearFirst) replace(connection, text) else connection.commitText(text, 1)
        } finally {
            connection.endBatchEdit()
        }
    }

    fun clear(connection: InputConnection?): Boolean = writeText(connection, "", clearFirst = true)

    private fun replace(connection: InputConnection, text: String): Boolean {
        val snapshot = runCatching {
            connection.getExtractedText(ExtractedTextRequest(), 0)
        }.getOrNull() ?: return false
        val original = snapshot.text ?: return false
        if (snapshot.startOffset != 0 || snapshot.partialStartOffset >= 0) return false
        if (snapshot.selectionStart !in 0..original.length || snapshot.selectionEnd !in 0..original.length) return false
        if (original.isEmpty() && text.isEmpty()) return true
        if (!connection.finishComposingText() || !connection.setSelection(0, original.length)) return false
        if (connection.commitText(text, 1)) return true
        connection.setSelection(snapshot.selectionStart, snapshot.selectionEnd)
        return false
    }
}
