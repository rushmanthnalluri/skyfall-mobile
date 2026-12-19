package dev.skyfall.portal.voice

import android.content.Context
import androidx.core.view.isVisible
import dev.skyfall.portal.R
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

internal class VoicePill(private val context: Context, private val command: (String) -> Unit) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private fun dp(n: Int) = (context.resources.displayMetrics.density*n).toInt()
    private val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10),dp(6),dp(10),dp(4))
        background = GradientDrawable().apply {
            setColor(Color.rgb(15,23,42))
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1),Color.rgb(56,189,248))
        }
    }
    private val params = WindowManager.LayoutParams(
        minOf(context.resources.displayMetrics.widthPixels - dp(12),dp(420)),
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(6) }
    private val status = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(Color.rgb(186,230,253))
        textSize = 15f
        maxLines = 4
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val editor = EditText(context).apply {
        hint = "Command, confirm or cancel"
        setHintTextColor(Color.LTGRAY)
        setTextColor(Color.WHITE)
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        setOnEditorActionListener { _, _, _ -> submit(); true }
        visibility = View.GONE
    }
    private val row = LinearLayout(context)
    private fun button(title: String, action: () -> Unit) = Button(context).apply {
        isAllCaps = false
        text = title
        textSize = 14f
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.TRANSPARENT)
        setPadding(0,0,0,0)
        setOnClickListener { action() }
        row.addView(this, LinearLayout.LayoutParams(0,dp(48),1f))
    }
    private val mute = button("Mute") { command("toggle mic") }
    private val type = button("Type") { if (editing) submit() else command("keyboard") }
    val editing get() = editor.isVisible

    init {
        button("Move") { command("move") }
        button("Stop") { command("stop") }.setTextColor(Color.rgb(253,164,175))
        root.addView(status)
        root.addView(editor)
        root.addView(row)
        if (Profile.prefs(context).getBoolean("voiceAwake", false)) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        }
        wm.addView(root,params)
    }
    fun recoveryDisplay(loss: RecoveryCheck.Case?) {
        val keepOn = when (loss) {
            RecoveryCheck.Case.IDLE -> true
            RecoveryCheck.Case.SCREEN_OFF -> false
            else -> Profile.prefs(context).getBoolean("voiceAwake", false)
        }
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val flags = if (keepOn) params.flags or flag else params.flags and flag.inv()
        if (params.flags != flags) {
            params.flags = flags
            wm.updateViewLayout(root, params)
        }
    }

    fun show(message: String) { status.text = message }
    fun mic(enabled: Boolean, muted: Boolean) {
        mute.visibility = if (enabled) View.VISIBLE else View.GONE
        mute.text = if (muted) "Resume" else "Mute"
    }
    fun bounds() = Rect().also {
        val xy = IntArray(2)
        root.getLocationOnScreen(xy)
        it.set(xy[0],xy[1],xy[0]+root.width,xy[1]+root.height)
    }
    fun move() {
        params.gravity = (if (params.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.TOP)
            Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
        wm.updateViewLayout(root,params)
    }
    fun keyboard() {
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        editor.visibility = View.VISIBLE
        type.setText(R.string.voice_send)
        wm.updateViewLayout(root,params)
        editor.requestFocus()
        editor.postDelayed({ context.getSystemService(InputMethodManager::class.java).showSoftInput(editor,0) },180)
    }
    fun dismissEditor() {
        if (!editing) return
        editor.setText("")
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(editor.windowToken,0)
        editor.visibility = View.GONE
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        type.setText(R.string.voice_type)
        wm.updateViewLayout(root,params)
    }
    private fun submit() {
        val text = editor.text.toString().trim()
        dismissEditor()
        root.postDelayed({ command(text) },350)
    }
    fun close() { runCatching { wm.removeView(root) } }
}
