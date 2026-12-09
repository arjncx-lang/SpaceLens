package com.simple.storage

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import kotlin.math.sin

/**
 * Vintage cartoon round glass potion bottle with animated sloshing liquid and rising bubbles.
 * Pauses its wave animator on stopWave() / detach so background battery usage is zero.
 */
class CartoonBottleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var bottleBitmap: Bitmap? = null
    private var level = 0.25f // 0f..1f
    private var liquidColor = Color.parseColor("#2D7A6F")
    private var liquidHighlightColor = Color.parseColor("#4CA699")

    private var wavePhase = 0f
    private var waveAnimator: ValueAnimator? = null
    private var levelAnimator: ValueAnimator? = null

    private val clipPath = Path()
    private val wavePath = Path()
    private val liquidPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val topLiquidPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 255, 255, 255)
    }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val destRect = RectF()
    private val bellyRect = RectF()

    init {
        bottleBitmap = BitmapFactory.decodeResource(resources, R.drawable.bottle_frame)
    }

    private var isScanning = false

    fun setScanning(scanning: Boolean) {
        if (isScanning == scanning) return
        isScanning = scanning
        if (scanning) {
            startWave()
            animate().rotation(-4f).setDuration(320L).withEndAction {
                if (isScanning) rockBottle(4f)
            }.start()
        } else {
            animate().cancel()
            animate().rotation(0f).setDuration(260L).start()
        }
    }

    private fun rockBottle(targetDeg: Float) {
        if (!isScanning) return
        animate().rotation(targetDeg).setDuration(420L).withEndAction {
            if (isScanning) rockBottle(-targetDeg)
        }.start()
    }

    fun setProgress(fraction: Float, isRam: Boolean = false, animate: Boolean = true) {
        val clamped = fraction.coerceIn(0.05f, 0.96f)
        when {
            clamped >= 0.80f -> {
                // High / danger only -> terracotta red
                liquidColor = Color.parseColor("#C05621")
                liquidHighlightColor = Color.parseColor("#E07A47")
            }
            clamped >= 0.62f -> {
                liquidColor = Color.parseColor("#D97706")
                liquidHighlightColor = Color.parseColor("#F59E0B")
            }
            isRam -> {
                // Healthy RAM -> calm classic blue
                liquidColor = Color.parseColor("#2563EB")
                liquidHighlightColor = Color.parseColor("#60A5FA")
            }
            else -> {
                // Healthy storage -> calm sage green
                liquidColor = Color.parseColor("#2D7A6F")
                liquidHighlightColor = Color.parseColor("#4CA699")
            }
        }

        if (animate) {
            levelAnimator?.cancel()
            levelAnimator = ValueAnimator.ofFloat(level, clamped).apply {
                duration = 650L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    level = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            level = clamped
            invalidate()
        }
    }

    fun startWave() {
        if (waveAnimator?.isRunning == true) return
        waveAnimator = ValueAnimator.ofFloat(0f, (2.0 * Math.PI).toFloat()).apply {
            duration = 2400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                wavePhase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopWave() {
        isScanning = false
        animate().cancel()
        rotation = 0f
        waveAnimator?.cancel()
        waveAnimator = null
        levelAnimator?.cancel()
        levelAnimator = null
    }

    override fun onDetachedFromWindow() {
        stopWave()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Fit 240x280 bottle cleanly centered
        val aspect = 240f / 280f
        val drawH = h
        val drawW = drawH * aspect
        val left = (w - drawW) * 0.5f
        destRect.set(left, 0f, left + drawW, drawH)

        // Round belly interior bounds calibrated to bottle_frame.webp
        val bellyLeft = left + drawW * 0.13f
        val bellyRight = left + drawW * 0.87f
        val bellyTop = drawH * 0.42f
        val bellyBottom = drawH * 0.94f
        bellyRect.set(bellyLeft, bellyTop, bellyRight, bellyBottom)

        clipPath.reset()
        clipPath.addOval(bellyRect, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        val surfaceY = bellyBottom - (bellyBottom - bellyTop) * level
        val amp = (drawH * 0.026f)

        // Back wave (lighter highlight)
        wavePath.reset()
        wavePath.moveTo(bellyLeft, bellyBottom + 4f)
        var x = bellyLeft
        while (x <= bellyRight + 4f) {
            val nx = (x - bellyLeft) / (bellyRight - bellyLeft)
            val wy = surfaceY + sin(nx * 4.5f + wavePhase + 1.3f) * amp
            wavePath.lineTo(x, wy - 2f)
            x += 4f
        }
        wavePath.lineTo(bellyRight + 4f, bellyBottom + 4f)
        wavePath.close()
        topLiquidPaint.color = liquidHighlightColor
        canvas.drawPath(wavePath, topLiquidPaint)

        // Front wave (main potion body)
        wavePath.reset()
        wavePath.moveTo(bellyLeft, bellyBottom + 4f)
        x = bellyLeft
        while (x <= bellyRight + 4f) {
            val nx = (x - bellyLeft) / (bellyRight - bellyLeft)
            val wy = surfaceY + sin(nx * 5.0f - wavePhase) * amp
            wavePath.lineTo(x, wy)
            x += 4f
        }
        wavePath.lineTo(bellyRight + 4f, bellyBottom + 4f)
        wavePath.close()
        liquidPaint.color = liquidColor
        canvas.drawPath(wavePath, liquidPaint)

        // Rising tiny cartoon bubbles inside the liquid
        val liqHeight = (bellyBottom - surfaceY).coerceAtLeast(10f)
        val t = wavePhase / (2f * Math.PI.toFloat())
        for (i in 0..3) {
            val bProg = (t + i * 0.25f) % 1f
            val bx = bellyLeft + (bellyRight - bellyLeft) * (0.28f + i * 0.15f) + sin(bProg * 6f + i) * 3f
            val by = bellyBottom - bProg * liqHeight * 0.85f
            if (by > surfaceY + 4f) {
                canvas.drawCircle(bx, by, (2.2f + (i % 2) * 1.1f) * resources.displayMetrics.density * 0.5f, bubblePaint)
            }
        }

        canvas.restore()

        bottleBitmap?.let { bmp ->
            canvas.drawBitmap(bmp, null, destRect, bmpPaint)
        }
    }
}
