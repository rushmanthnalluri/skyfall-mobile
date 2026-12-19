package dev.skyfall.portal.voice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecoverableDraftStoreTest {
    @Test fun anUnreadableCheckpointIsNotTreatedAsAnEmptySlot() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val marker = File(app.noBackupFilesDir, "voice-draft-enabled")
        val checkpoint = File(app.noBackupFilesDir, "voice-draft-v1")
        val oldBytes = byteArrayOf(1, 2, 3)
        marker.createNewFile()
        checkpoint.writeBytes(oldBytes)
        val store = RecoverableDraftStore(app)
        try {
            assertThrows(VoiceProblem::class.java) { store.load() }
            assertThrows(VoiceProblem::class.java) { store.checkpoint("", "new text") }
            assertArrayEquals(oldBytes, checkpoint.readBytes())
            assertTrue(store.clear())
            assertNull(store.load())
        } finally {
            marker.delete()
            checkpoint.delete()
        }
    }
}
