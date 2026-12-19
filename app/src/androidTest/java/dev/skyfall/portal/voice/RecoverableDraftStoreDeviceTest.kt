package dev.skyfall.portal.voice

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecoverableDraftStoreDeviceTest {
    @Test fun draftRequiresOptInAndPersistsOnlyAsEncryptedNoBackupCheckpoint() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = RecoverableDraftStore(context)
        val text = "Unsent disposable test draft, 你好"
        try {
            assertTrue(store.setEnabled(false))
            assertFalse(store.enabled)
            assertFalse(store.save(text))
            assertNull(store.load())
            assertTrue(store.setEnabled(true))
            assertTrue(store.save(text))
            assertEquals(text, RecoverableDraftStore(context).load())
            val checkpoint = File(context.noBackupFilesDir, "voice-draft-v1")
            assertTrue(checkpoint.exists())
            assertFalse(checkpoint.readBytes().toString(Charsets.UTF_8).contains(text))
            assertTrue(store.clear())
            assertNull(store.load())
            assertTrue(store.save(text))
            assertTrue(store.setEnabled(false))
            assertFalse(store.enabled)
            assertNull(store.load())
            assertFalse(checkpoint.exists())
        } finally {
            store.setEnabled(false)
        }
    }
}
