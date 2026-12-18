package dev.skyfall.portal.voice

import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSpeechRecognizer

@RunWith(RobolectricTestRunner::class)
class SpeechTest {
    @Test fun transientFailureRetriesAndMuteStopsRecognition() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val main = shadowOf(Looper.getMainLooper())
        val commands = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val speech = Speech(context, { commands.add(it) }, { errors.add(it) }) {}
        try {
            speech.enable(true)
            main.idleFor(Duration.ofMillis(350))
            val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            shadowOf(first).triggerOnError(SpeechRecognizer.ERROR_NETWORK)
            assertTrue(shadowOf(first).isDestroyed)
            main.idleFor(Duration.ofMillis(1100))
            val second = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            assertNotSame(first, second)
            shadowOf(second).triggerOnResults(Bundle().apply {
                putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("read screen"))
            })
            assertEquals(listOf("read screen"), commands)
            speech.enable(false)
            main.idleFor(Duration.ofSeconds(3))
            assertSame(second, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            assertTrue(errors.isEmpty())
        } finally {
            speech.close()
        }
    }
}
