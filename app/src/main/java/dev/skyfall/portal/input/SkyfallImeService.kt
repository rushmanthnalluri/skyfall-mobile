package dev.skyfall.portal.input

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import dev.skyfall.portal.R
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Custom InputMethodService providing reliable Unicode/UTF-8 text entry,
 * Android keycode injection, and clipboard read/write access when selected.
 */
class SkyfallImeService : InputMethodService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        isImeWindowVisible = false
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val view = layoutInflater.inflate(R.layout.keyboard_view, null)
        view.findViewById<Button>(R.id.btnSwitchIme)?.setOnClickListener {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showInputMethodPicker()
        }
        return view
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        isImeWindowVisible = true
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        isImeWindowVisible = false
        super.onFinishInputView(finishingInput)
    }

    fun inputBase64Text(base64Text: String, clearFirst: Boolean): Boolean {
        val decoded = String(Base64.decode(base64Text, Base64.DEFAULT), StandardCharsets.UTF_8)
        return inputPlainText(decoded, clearFirst)
    }

    fun inputPlainText(text: String, clearFirst: Boolean): Boolean {
        return runOnMainSync {
            InputConnectionHelper.writeText(currentInputConnection, text, clearFirst)
        }
    }

    fun clearFocusedInput(): Boolean {
        return runOnMainSync {
            InputConnectionHelper.clear(currentInputConnection)
        }
    }

    fun sendKey(keyCode: Int): Boolean {
        return runOnMainSync {
            val ic = currentInputConnection ?: return@runOnMainSync false
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
            val up = KeyEvent(now, now + 10, KeyEvent.ACTION_UP, keyCode, 0)
            ic.sendKeyEvent(down) && ic.sendKeyEvent(up)
        }
    }

    fun readClipboardText(): String? {
        return runOnMainSyncResult {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        }
    }

    fun writeClipboardText(text: String): Boolean {
        return runOnMainSync {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runOnMainSync false
            cm.setPrimaryClip(ClipData.newPlainText("Skyfall", text))
            true
        }
    }

    private fun runOnMainSync(action: () -> Boolean): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return action()
        }
        var result = false
        val latch = CountDownLatch(1)
        mainHandler.post {
            result = runCatching(action).getOrDefault(false)
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        return result
    }

    private fun <T> runOnMainSyncResult(action: () -> T?): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return action()
        }
        var result: T? = null
        val latch = CountDownLatch(1)
        mainHandler.post {
            result = runCatching(action).getOrNull()
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        return result
    }

    companion object {
        @Volatile
        var activeInstance: SkyfallImeService? = null
            private set

        @Volatile
        var isImeWindowVisible: Boolean = false
            private set
    }
}
