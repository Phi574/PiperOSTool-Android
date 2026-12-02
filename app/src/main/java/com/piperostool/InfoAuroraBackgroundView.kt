package com.piperostool

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.sin

/** Lightweight animated aurora used as the shared background across app screens. */
class InfoAuroraBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    private data class Blob(
        val color: Int,
        val phase: Float,
        val x: Float,
        val y: Float,
        val radius: Float,
        val motionX: Float,
        val motionY: Float,
        val speed: Float
    )

    private val blobs = listOf(
        Blob(Color.rgb(37, 91, 248), 0.1f, 0.15f, 0.18f, 0.38f, 0.25f, 0.19f, 0.42f),
        Blob(Color.rgb(145, 72, 245), 1.7f, 0.82f, 0.19f, 0.42f, 0.23f, 0.22f, 0.37f),
        Blob(Color.rgb(25, 191, 205), 2.8f, 0.50f, 0.52f, 0.36f, 0.29f, 0.24f, 0.49f),
        Blob(Color.rgb(224, 67, 165), 4.1f, 0.18f, 0.81f, 0.40f, 0.26f, 0.19f, 0.44f),
        Blob(Color.rgb(250, 141, 70), 5.2f, 0.84f, 0.78f, 0.39f, 0.23f, 0.23f, 0.40f)
    )
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaders = arrayOfNulls<RadialGradient>(5)
    private val radii = FloatArray(5)
    private val choreographer by lazy(LazyThreadSafetyMode.NONE) { Choreographer.getInstance() }
    private var attached = false
    private var frameScheduled = false
    private var animationActive = true
    private var startedAtNanos = PROCESS_ANIMATION_ORIGIN_NANOS
    private var darkProgress = PiperModernUi.themeProgress(context)

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_HARDWARE, null)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        scheduleFrame()
    }

    override fun onDetachedFromWindow() {
        attached = false
        removeFrameCallback()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isShown) scheduleFrame() else removeFrameCallback()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && animationActive) scheduleFrame() else removeFrameCallback()
    }

    fun setAnimationActive(active: Boolean) {
        animationActive = active
        if (active && visibility == VISIBLE && isShown) scheduleFrame() else removeFrameCallback()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) {
            shaders.fill(null)
            return
        }
        val dimension = maxOf(w, h).toFloat()
        blobs.forEachIndexed { index, blob ->
            val radius = dimension * blob.radius
            radii[index] = radius
            shaders[index] = RadialGradient(
                0f,
                0f,
                radius,
                intArrayOf(blob.color, ColorUtils.setAlphaComponent(blob.color, 0)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    private fun scheduleFrame() {
        if (!attached || !animationActive || frameScheduled || !isShown) return
        frameScheduled = true
        choreographer.postFrameCallback(this)
    }

    private fun removeFrameCallback() {
        if (!frameScheduled) return
        choreographer.removeFrameCallback(this)
        frameScheduled = false
    }

    override fun doFrame(frameTimeNanos: Long) {
        frameScheduled = false
        if (!attached || !animationActive || visibility != VISIBLE || !isShown) return
        darkProgress = PiperModernUi.themeProgress(context)
        invalidate()
        scheduleFrame()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val dark = darkProgress.coerceIn(0f, 1f)
        canvas.drawColor(ColorUtils.blendARGB(Color.rgb(247, 247, 251), Color.rgb(5, 7, 20), dark))
        if (width <= 0 || height <= 0) return

        val elapsed = ((System.nanoTime() - startedAtNanos).coerceAtLeast(0L) / 1_000_000_000f)
        // Raise the color layer opacity so the aurora stays vivid over the base wash.
        val baseAlpha = (150f + 48f * dark).toInt()
        if (shaders.all { it == null }) return
        blobs.forEachIndexed { index, blob ->
            val phase = elapsed * blob.speed + blob.phase
            val centerX = width * (blob.x + blob.motionX * sin(phase))
            val centerY = height * (blob.y + blob.motionY * cos(phase * 0.79f))
            val radius = radii[index]
            paint.alpha = baseAlpha
            paint.shader = shaders[index] ?: return@forEachIndexed
            canvas.save()
            canvas.translate(centerX, centerY)
            canvas.drawCircle(0f, 0f, radius, paint)
            canvas.restore()
        }
        paint.shader = null
        paint.alpha = 255
    }

    private companion object {
        val PROCESS_ANIMATION_ORIGIN_NANOS = System.nanoTime()
    }
}
