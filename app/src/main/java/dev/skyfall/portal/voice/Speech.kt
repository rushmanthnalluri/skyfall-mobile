package dev.skyfall.portal.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** Half duplex. Never feed a synthesized confirmation prompt back to recognition. */
internal class Speech(
    private val context: Context,
    private val received: (String) -> Unit,
    private val error: (String) -> Unit,
    private val micInterrupted: () -> Unit = {},
    private val listening: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var generation = 0
    private var failures = 0
    private var enabled = false
    private var closed = false
    private var ready = false
    private var speaking = false
    private var waiting: String? = null
    private val tts = TextToSpeech(context) { result ->
        handler.post {
            if (!closed) {
                ready = true
                if (result != TextToSpeech.SUCCESS) {
                    waiting = null
                    android.widget.Toast.makeText(context, "Speech output unavailable. Check Android text to speech.",
                        android.widget.Toast.LENGTH_LONG).show()
                    resume(generation.toString())
                } else waiting?.let { say(it) }
            }
        }
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) = Unit
            override fun onDone(id: String) { handler.post { resume(id) } }
            @Deprecated("Required by UtteranceProgressListener")
            override fun onError(id: String) { handler.post { resume(id) } }
        })
    }

    fun enable(on: Boolean) {
        enabled = on
        failures = 0
        if (!on) {
            pause()
            speaking = false
            waiting = null
            tts.stop()
        } else schedule(300)
    }

    private fun pause() {
        generation++
        recognizer?.destroy()
        recognizer = null
    }

    fun say(text: String) {
        if (closed) return
        pause()
        speaking = true
        if (!ready) {
            waiting = text
            val id = generation.toString()
            handler.postDelayed({ if (!ready && id == generation.toString()) {
                waiting = null
                resume(id)
            } },4000)
            return
        }
        waiting = null
        val id = generation.toString()
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR) resume(id)
        handler.postDelayed({ if (speaking && generation.toString() == id) { tts.stop(); resume(id) } },60000)
    }

    private fun resume(id: String) {
        if (id != generation.toString() || closed) return
        speaking = false
        schedule(400)
    }

    private fun schedule(delay: Long) {
        val token = generation
        handler.postDelayed({
            if (token == generation && enabled && !closed && !speaking && recognizer == null) listen()
        },delay)
    }

    private fun listen() {
        val turn = ++generation
        val listener = object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { if (turn == generation) listening() }
            override fun onResults(results: Bundle?) {
                if (turn != generation) return
                val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                pause()
                failures = 0
                if (!phrase.isNullOrBlank()) received(phrase)
                schedule(400)
            }
            override fun onError(code: Int) {
                if (turn != generation) return
                pause()
                if (code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || code == SpeechRecognizer.ERROR_NO_MATCH) {
                    failures = 0
                } else if (code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                    code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                    code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                    val guidance = when (code) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            "Microphone access denied. Check microphone permissions in Android settings."
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
                            "Your speech service does not support US English. Choose a compatible speech service."
                        else -> "US English speech recognition is unavailable. Install the US English speech pack."
                    }
                    error(guidance)
                    return
                } else {
                    // The phone can temporarily lose network or microphone access. Retry only
                    // while the user-started session is active, without extending its idle timer.
                    if (code == SpeechRecognizer.ERROR_AUDIO || code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                        micInterrupted()
                    }
                    failures = (failures + 1).coerceAtMost(5)
                }
                schedule(if (failures == 0) 500L else 1000L shl (failures - 1))
            }
            override fun onBeginningOfSpeech() = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(type: Int, params: Bundle?) = Unit
            override fun onPartialResults(results: Bundle?) = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
        }
        runCatching {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer!!.setRecognitionListener(listener)
            // Some platform engines stop sending callbacks when another app takes the mic.
            handler.postDelayed({
                if (turn == generation) listener.onError(SpeechRecognizer.ERROR_CLIENT)
            }, 45_000)
            recognizer!!.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE,"en-US")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1)
            })
        }.onFailure { listener.onError(SpeechRecognizer.ERROR_CLIENT) }
    }

    fun close() {
        closed = true
        pause()
        handler.removeCallbacksAndMessages(null)
        tts.stop()
        tts.shutdown()
    }
}
