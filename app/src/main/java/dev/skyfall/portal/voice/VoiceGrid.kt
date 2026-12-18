package dev.skyfall.portal.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import dev.skyfall.portal.model.UiBounds

/** An explicit voice-only fallback for editors that draw controls on a canvas. */
internal fun UiBounds.cell(number: Int): UiBounds {
    require(number in 1..9)
    val row = (number-1)/3
    val column = (number-1)%3
    return UiBounds(left+width*column/3,top+height*row/3,
        left+width*(column+1)/3,top+height*(row+1)/3)
}

internal class VoiceGrid(context: Context) : View(context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private var full = UiBounds(0,0,0,0)
    private var area: UiBounds? = null
    private var attached = false
    private val offset = IntArray(2)

    fun show() {
        area = null
        if (!attached) {
            val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            wm.addView(this,WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags,PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START })
            attached = true
        }
        invalidate()
    }

    fun hide() {
        if (attached) runCatching { wm.removeViewImmediate(this) }
        attached = false
        area = null
    }

    fun gesture(step: Step): GridGesture? {
        val from = select(step.target ?: return null, false) ?: return null
        val to = if (step.op == Op.DRAG) select(step.value.toInt(), false) ?: return null else null
        return GridGesture(from, to)
    }

    fun select(id: Int, zoom: Boolean): UiBounds? {
        if (!attached || width == 0 || height == 0 || id !in 1..9) return null
        val cell = (area ?: full).cell(id)
        if (zoom) {
            if (minOf(cell.width,cell.height) < 48) return null
            area = cell
            invalidate()
        }
        getLocationOnScreen(offset)
        return UiBounds(cell.left+offset[0],cell.top+offset[1],cell.right+offset[0],cell.bottom+offset[1])
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        full = UiBounds(0,0,w,h)
        area = null
    }

    override fun onDraw(canvas: Canvas) {
        val region = area ?: full
        val radius = minOf(resources.displayMetrics.density*16f,minOf(region.width,region.height)/7f)
        for (i in 1..9) {
            val cell = region.cell(i)
            val x = cell.centerX.toFloat()
            val y = cell.centerY.toFloat()
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = 3f
            pen.color = Color.CYAN
            canvas.drawRect(cell.left.toFloat(),cell.top.toFloat(),cell.right.toFloat(),cell.bottom.toFloat(),pen)
            pen.style = Paint.Style.FILL
            pen.color = Color.rgb(15,23,42)
            canvas.drawCircle(x,y,radius,pen)
            pen.color = Color.WHITE
            pen.textSize = radius*1.2f
            pen.textAlign = Paint.Align.CENTER
            canvas.drawText(i.toString(),x,y+radius*.42f,pen)
        }
    }
}

internal data class GridGesture(val from: UiBounds, val to: UiBounds?) {
    fun description(step: Step) = when (step.op) {
        Op.DRAG -> "Drag from cell ${step.target} to cell ${step.value}"
        Op.DOUBLE -> "Double tap cell ${step.target}"
        Op.HOLD -> "Long press cell ${step.target}"
        Op.PINCH_IN -> "Pinch in at cell ${step.target}"
        Op.PINCH_OUT -> "Pinch out at cell ${step.target}"
        else -> "Touch cell ${step.target}"
    }
}
