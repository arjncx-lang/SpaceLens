package com.simple.storage

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * Horizontal vintage cartoon ink-outlined glass vial progress bar with specular shine.
 */
class VintageVialBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var progressFraction = 0f
    private var fillColor = Color.parseColor("#2D7A6F")

    private val density = resources.displayMetrics.density
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F5F1EA")
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 255, 255, 255)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
        color = Color.parseColor("#1A1A1A")
    }
    private val rect = RectF()
    private val fillRect = RectF()

    fun setVialProgress(progressOutOf1000: Int, color: Int) {
        progressFraction = (progressOutOf1000 / 1000f).coerceIn(0f, 1f)
        fillColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val inset = borderPaint.strokeWidth * 0.5f
        rect.set(inset, inset, w - inset, h - inset)
        val r = h * 0.5f

        canvas.drawRoundRect(rect, r, r, bgPaint)

        if (progressFraction > 0.01f) {
            val fw = ((w - 2 * inset) * progressFraction).coerceAtLeast(h * 0.7f).coerceAtMost(w - 2 * inset)
            fillRect.set(inset, inset, inset + fw, h - inset)
            fillPaint.color = fillColor
            canvas.drawRoundRect(fillRect, r, r, fillPaint)
        }

        // Specular cartoon glass highlight along upper edge
        val shineTop = inset + h * 0.22f
        val shineBottom = inset + h * 0.42f
        if (shineBottom > shineTop) {
            canvas.drawRoundRect(
                inset + 4f * density,
                shineTop,
                w - inset - 4f * density,
                shineBottom,
                2f * density,
                2f * density,
                shinePaint
            )
        }

        canvas.drawRoundRect(rect, r, r, borderPaint)
    }
}
