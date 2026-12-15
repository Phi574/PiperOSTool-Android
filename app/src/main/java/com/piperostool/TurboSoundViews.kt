package com.piperostool

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.roundToInt

private fun Context.tdp(v: Float) = v * resources.displayMetrics.density

/** A draggable EQ band. Values are stored in tenths of a decibel. */
internal class TurboBandView(context: Context, private val changed: (Int, Boolean) -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var value = 0
        set(v) { field = v.coerceIn(-150, 150); invalidate() }
    var frequency = 0f
        set(v) { field = v; invalidate() }
    private val top get() = context.tdp(28f)
    private val bottom get() = height - context.tdp(27f)
    init { isFocusable = true; isClickable = true }

    override fun onDraw(canvas: Canvas) {
        val c = width / 2f
        val accent = PiperModernUi.accentColor(context)
        val half = (width * .29f).coerceAtMost(context.tdp(13f))
        val y = bottom - (bottom - top) * (value + 150) / 300f
        paint.shader = null
        paint.color = PiperModernUi.textColor(context)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = context.tdp(9.5f)
        canvas.drawText(String.format(Locale.getDefault(), "%+.1f", value / 10f), c, context.tdp(16f), paint)
        paint.color = if (PiperModernUi.isDark(context)) 0xff353841.toInt() else 0xffd9dce5.toInt()
        canvas.drawRoundRect(c-half, top, c+half, bottom, half*.55f, half*.55f, paint)
        if (y < bottom) {
            paint.shader = LinearGradient(0f, bottom, 0f, top, accent, 0xff49c8c5.toInt(), Shader.TileMode.CLAMP)
            paint.color = Color.WHITE
            canvas.drawRoundRect(c-half, y, c+half, bottom, half*.55f, half*.55f, paint)
            paint.shader = null
        }
        paint.color = accent
        canvas.drawCircle(c, y, (half*.86f).coerceAtLeast(context.tdp(5f)), paint)
        paint.color = Color.WHITE
        canvas.drawCircle(c, y, (half*.42f).coerceAtLeast(context.tdp(2.5f)), paint)
        paint.color = PiperModernUi.secondaryTextColor(context)
        paint.textSize = context.tdp(9f)
        val label = if (frequency >= 1000) {
            val k = frequency / 1000
            if (k == k.toInt().toFloat()) k.toInt().toString() + "k" else String.format(Locale.US, "%.1fk", k)
        } else frequency.toInt().toString()
        canvas.drawText(label, c, height-context.tdp(8f), paint)
    }

    private fun move(y: Float, finished: Boolean) {
        val v = ((bottom-y) / (bottom-top).coerceAtLeast(1f) * 300 - 150).roundToInt().coerceIn(-150, 150)
        if (v != value || finished) {
            value = v
            contentDescription = frequency.toInt().toString() + " Hz, " + (value / 10f) + " dB"
            changed(v, finished)
        }
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent.requestDisallowInterceptTouchEvent(true); move(event.y, false) }
            MotionEvent.ACTION_MOVE -> move(event.y, false)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                move(event.y, true); parent.requestDisallowInterceptTouchEvent(false); performClick()
            }
            else -> return super.onTouchEvent(event)
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            value += if (keyCode == KeyEvent.KEYCODE_DPAD_UP) 5 else -5
            changed(value, true)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

internal class TurboCurveView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Path()
    private val area = Path()
    var values = FloatArray(10)
        set(v) { field = v.copyOf(); invalidate() }
    override fun onDraw(c: Canvas) {
        val l = context.tdp(10f); val r = width - l
        val t = context.tdp(12f); val b = height - t
        p.color = PiperModernUi.borderColor(context); p.strokeWidth = context.tdp(1f)
        for (i in 0..4) { val y = t+(b-t)*i/4; c.drawLine(l,y,r,y,p) }
        val points = FloatArray(10) { i -> (t+b)/2 - values.getOrElse(i){0f}.coerceIn(-15f,15f)/30*(b-t) }
        line.reset(); line.moveTo(l,points[0])
        for (i in 1..9) {
            val x0 = l+(r-l)*(i-1)/9; val x1 = l+(r-l)*i/9
            val mid = (x0+x1)/2
            line.cubicTo(mid, points[i-1], mid, points[i], x1, points[i])
        }
        area.set(line); area.lineTo(r,b); area.lineTo(l,b); area.close()
        val a = PiperModernUi.accentColor(context)
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f,t,0f,b,Color.argb(90,Color.red(a),Color.green(a),Color.blue(a)),
            Color.argb(5,Color.red(a),Color.green(a),Color.blue(a)),Shader.TileMode.CLAMP)
        c.drawPath(area,p)
        p.style = Paint.Style.STROKE; p.strokeWidth = context.tdp(2.5f)
        p.strokeCap = Paint.Cap.ROUND
        p.shader = LinearGradient(l,0f,r,0f,a,0xff49c8c5.toInt(),Shader.TileMode.CLAMP)
        c.drawPath(line,p)
        p.shader = null; p.style = Paint.Style.FILL
    }
}

internal class TurboSpectrumView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var levels = FloatArray(32)
        set(v) { field = v; invalidate() }
    override fun onDraw(c: Canvas) {
        val a = PiperModernUi.accentColor(context)
        p.color = PiperModernUi.borderColor(context)
        for (i in 1..4) c.drawLine(0f,height*i/5f,width.toFloat(),height*i/5f,p)
        val gap = context.tdp(2f)
        val bar = (width - gap * (levels.size + 1)) / levels.size
        if (bar <= 0) return
        p.shader = LinearGradient(0f,height.toFloat(),0f,0f,a,0xff49c8c5.toInt(),Shader.TileMode.CLAMP)
        p.color = Color.WHITE
        levels.forEachIndexed { i, v ->
            val x = gap + i * (bar + gap)
            c.drawRoundRect(x,height*(1-v.coerceIn(0f,1f)),x+bar,height.toFloat(),bar/2,bar/2,p)
        }
        p.shader = null
    }
}
