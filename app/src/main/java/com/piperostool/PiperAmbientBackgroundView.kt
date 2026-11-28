package com.piperostool

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.os.SystemClock
import androidx.core.graphics.ColorUtils

/** A quiet, slowly moving color wash used behind the modern interface. */
class PiperAmbientBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private var animationStart = 0L
    private val animationTick = object : Runnable {
        override fun run() {
            val elapsed = (SystemClock.elapsedRealtime() - animationStart) % CYCLE_DURATION_MS
            val normalized = elapsed.toFloat() / HALF_CYCLE_MS
            phase = if (normalized <= 1f) normalized else 2f - normalized
            invalidate()
            postDelayed(this, FRAME_DELAY_MS)
        }
    }

    var darkProgress: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimation()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(animationTick)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) startAnimation() else removeCallbacks(animationTick)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && isAttachedToWindow) startAnimation() else removeCallbacks(animationTick)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val width = width.toFloat().coerceAtLeast(1f)
        val height = height.toFloat().coerceAtLeast(1f)
        canvas.drawColor(ColorUtils.blendARGB(LIGHT_BASE, DARK_BASE, darkProgress))

        val radius = maxOf(width, height) * 1.08f
        drawWash(
            canvas,
            width * (-0.10f + phase * 0.24f),
            height * (0.02f + phase * 0.12f),
            radius,
            ColorUtils.blendARGB(LIGHT_GREY, DARK_BLUE, darkProgress)
        )
        drawWash(
            canvas,
            width * (1.08f - phase * 0.18f),
            height * (0.72f + phase * 0.18f),
            radius * 0.92f,
            ColorUtils.blendARGB(LIGHT_WHITE, DARK_LIGHT_BLUE, darkProgress)
        )
    }

    private fun drawWash(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        paint.shader = RadialGradient(
            x,
            y,
            radius,
            intArrayOf(color, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
    }

    private fun startAnimation() {
        removeCallbacks(animationTick)
        if (animationStart == 0L) animationStart = SystemClock.elapsedRealtime()
        post(animationTick)
    }

    private companion object {
        val LIGHT_BASE = Color.rgb(250, 251, 252)
        val LIGHT_GREY = Color.argb(92, 222, 229, 233)
        val LIGHT_WHITE = Color.argb(85, 255, 255, 255)
        val DARK_BASE = Color.rgb(7, 25, 41)
        val DARK_BLUE = Color.argb(92, 21, 65, 103)
        val DARK_LIGHT_BLUE = Color.argb(68, 77, 153, 208)
        const val HALF_CYCLE_MS = 18_000L
        const val CYCLE_DURATION_MS = HALF_CYCLE_MS * 2L
        const val FRAME_DELAY_MS = 750L
    }
}
