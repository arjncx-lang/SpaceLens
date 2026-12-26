package com.simple.storage

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Battery-safe one-shot confetti/sparkle burst overlay.
 * Stays GONE with zero draw/CPU cost when idle; runs a single 850ms ValueAnimator on demand.
 */
class SparkleBurstView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private data class Particle(
        val angle: Float,
        val distance: Float,
        val radius: Float,
        val color: Int
    )

    private val palette = intArrayOf(
        Color.parseColor("#34D399"),
        Color.parseColor("#60A5FA"),
        Color.parseColor("#FBBF24"),
        Color.parseColor("#F472B6"),
        Color.parseColor("#A78BFA"),
        Color.parseColor("#FB923C")
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var particles: List<Particle> = emptyList()
    private var progress = 0f
    private var animator: ValueAnimator? = null

    fun burst() {
        if (width == 0 || height == 0) return
        animator?.cancel()
        val dp = resources.displayMetrics.density
        particles = List(22) { i ->
            val baseAngle = (i / 22f) * (2f * Math.PI.toFloat())
            val jitter = (Random.nextFloat() - 0.5f) * 0.35f
            Particle(
                angle = baseAngle + jitter,
                distance = (70f + Random.nextFloat() * 110f) * dp,
                radius = (3.5f + Random.nextFloat() * 3.5f) * dp,
                color = palette[i % palette.size]
            )
        }
        progress = 0f
        visibility = VISIBLE
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 820L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    visibility = GONE
                }
            })
            start()
        }
    }

    fun cancelBurst() {
        animator?.cancel()
        animator = null
        visibility = GONE
    }

    override fun onDraw(canvas: Canvas) {
        if (particles.isEmpty()) return
        val cx = width * 0.5f
        val cy = height * 0.20f
        val alpha = ((1f - progress) * 255).toInt().coerceIn(0, 255)
        val drop = progress * progress * 36f * resources.displayMetrics.density
        for (p in particles) {
            val d = p.distance * progress
            val x = cx + cos(p.angle) * d
            val y = cy + sin(p.angle) * d + drop
            paint.color = p.color
            paint.alpha = alpha
            canvas.drawCircle(x, y, p.radius * (1f - progress * 0.35f), paint)
        }
    }
}
