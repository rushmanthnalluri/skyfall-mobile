package dev.skyfall.portal.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import dev.skyfall.portal.model.NodeCategory
import dev.skyfall.portal.model.UiNodeElement

/**
 * Custom lightweight HUD canvas rendering color-coded element bounding boxes and
 * indexed numeric pills across interactive Android UI nodes.
 */
class OverlayCanvasView(context: Context) : View(context) {

    @Volatile
    private var elements: List<UiNodeElement> = emptyList()

    @Volatile
    private var showBadges: Boolean = true

    @Volatile
    private var verticalOffsetPx: Int = 0

    private val density = context.resources.displayMetrics.density

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B111E")
        textSize = 11f * density
        typeface = Typeface.MONOSPACE.let { Typeface.create(it, Typeface.BOLD) }
    }

    private val boxRect = RectF()
    private val pillRect = RectF()

    fun update(
        newElements: List<UiNodeElement>,
        showIndexBadges: Boolean,
        offsetPx: Int,
    ) {
        elements = newElements
        showBadges = showIndexBadges
        verticalOffsetPx = offsetPx
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val snapshot = elements
        if (snapshot.isEmpty()) return

        val cornerRadius = 6f * density
        val badgePadH = 5f * density
        val badgeHeight = 16f * density
        val offset = verticalOffsetPx.toFloat()

        for (node in snapshot) {
            val idx = node.index ?: continue
            val color = colorForCategory(node.category)

            boxRect.set(
                node.bounds.left.toFloat(),
                node.bounds.top.toFloat() + offset,
                node.bounds.right.toFloat(),
                node.bounds.bottom.toFloat() + offset,
            )

            fillPaint.color = Color.argb(24, Color.red(color), Color.green(color), Color.blue(color))
            strokePaint.color = Color.argb(220, Color.red(color), Color.green(color), Color.blue(color))

            canvas.drawRoundRect(boxRect, cornerRadius, cornerRadius, fillPaint)
            canvas.drawRoundRect(boxRect, cornerRadius, cornerRadius, strokePaint)

            if (showBadges) {
                val label = idx.toString()
                val textWidth = badgeTextPaint.measureText(label)
                val pillW = textWidth + badgePadH * 2f
                val pillLeft = boxRect.left.coerceIn(0f, (width - pillW).coerceAtLeast(0f))
                val pillTop = (boxRect.top - badgeHeight * 0.5f).coerceIn(0f, (height - badgeHeight).coerceAtLeast(0f))

                pillRect.set(pillLeft, pillTop, pillLeft + pillW, pillTop + badgeHeight)
                badgeBgPaint.color = color
                canvas.drawRoundRect(pillRect, 4f * density, 4f * density, badgeBgPaint)

                val baseline = pillTop + badgeHeight * 0.74f
                canvas.drawText(label, pillLeft + badgePadH, baseline, badgeTextPaint)
            }
        }
    }

    private fun colorForCategory(category: NodeCategory): Int = when (category) {
        NodeCategory.CLICKABLE -> Color.parseColor("#38BDF8")
        NodeCategory.EDITABLE -> Color.parseColor("#FBBF24")
        NodeCategory.SCROLLABLE -> Color.parseColor("#A78BFA")
        NodeCategory.CHECKABLE -> Color.parseColor("#34D399")
        NodeCategory.FOCUSABLE -> Color.parseColor("#60A5FA")
        NodeCategory.TEXT -> Color.parseColor("#94A3B8")
    }
}
