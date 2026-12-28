package com.nayoncodex.orbitunnel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Big circular connect button with orbit ring (matches the design mockup). */
class OrbitButton(context: Context) : View(context) {
    private var state: TunnelState = TunnelState.DISCONNECTED
    private var angle = 0f
    private val handler = Handler(Looper.getMainLooper())
    private val animator = object : Runnable {
        override fun run() {
            angle = (angle + 1.2f) % 360f
            invalidate()
            if (state == TunnelState.CONNECTING || state == TunnelState.CONNECTED) {
                handler.postDelayed(this, 33)
            }
        }
    }

    fun setState(newState: TunnelState) {
        val wasAnimating = state == TunnelState.CONNECTING || state == TunnelState.CONNECTED
        state = newState
        val shouldAnimate = newState == TunnelState.CONNECTING || newState == TunnelState.CONNECTED
        if (shouldAnimate && !wasAnimating) handler.post(animator)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(animator)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) / 2f - dp(26)

        val accent = when (state) {
            TunnelState.CONNECTED -> Color.parseColor(Pal.accent)
            TunnelState.CONNECTING, TunnelState.DISCONNECTING -> Color.parseColor("#FFC857")
            TunnelState.ERROR -> Color.parseColor("#FF7A90")
            TunnelState.DISCONNECTED -> Color.parseColor(Pal.dim)
        }
        val violet = Color.parseColor(Pal.violet)

        // glow
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(18).toFloat()
            color = accent
            alpha = 36
        }
        canvas.drawCircle(cx, cy, radius, glow)

        // orbit ellipse (rotated)
        val orbit = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
            color = violet
            alpha = 170
        }
        canvas.save()
        canvas.rotate(-22f, cx, cy)
        canvas.drawOval(
            RectF(cx - radius - dp(22), cy - radius * 0.42f, cx + radius + dp(22), cy + radius * 0.42f),
            orbit
        )
        canvas.restore()

        // satellite dots on the orbit
        for ((offset, color) in listOf(0f to Color.parseColor(Pal.cyan), 180f to violet)) {
            val t = Math.toRadians((angle + offset).toDouble())
            val ex = (radius + dp(22)) * cos(t)
            val ey = radius * 0.42 * sin(t)
            val rot = Math.toRadians(-22.0)
            val x = cx + (ex * cos(rot) - ey * sin(rot)).toFloat()
            val y = cy + (ex * sin(rot) + ey * cos(rot)).toFloat()
            val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            canvas.drawCircle(x, y, dp(8).toFloat(), dot)
            dot.color = Color.WHITE
            canvas.drawCircle(x, y, dp(3).toFloat(), dot)
        }

        // main ring (two arcs: teal + violet)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(5).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        val rect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        ring.color = accent
        canvas.drawArc(rect, -90f, 200f, false, ring)
        ring.color = violet
        canvas.drawArc(rect, 110f, 160f, false, ring)

        // inner disc
        val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(Pal.bgMid)
            alpha = 235
        }
        canvas.drawCircle(cx, cy, radius - dp(8), disc)

        // power icon
        val power = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(5).toFloat()
            strokeCap = Paint.Cap.ROUND
            color = Color.WHITE
        }
        val pr = radius * 0.24f
        val powerCy = cy - radius * 0.38f
        canvas.drawArc(
            RectF(cx - pr, powerCy - pr, cx + pr, powerCy + pr),
            -55f, 290f, false, power
        )
        canvas.drawLine(cx, powerCy - pr - dp(8), cx, powerCy + dp(2), power)

        // status text
        val title = when (state) {
            TunnelState.CONNECTED -> "CONNECTED"
            TunnelState.CONNECTING -> "CONNECTING"
            TunnelState.DISCONNECTING -> "STOPPING"
            TunnelState.ERROR -> "ERROR"
            TunnelState.DISCONNECTED -> "DISCONNECTED"
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Pal.current.textColor
            textSize = dp(21).toFloat()
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(title, cx, cy + radius * 0.16f, titlePaint)

        val sub = when (state) {
            TunnelState.CONNECTED -> "বন্ধ করতে ট্যাপ করুন"
            TunnelState.CONNECTING -> "অপেক্ষা করুন…"
            TunnelState.DISCONNECTING -> "বন্ধ হচ্ছে…"
            TunnelState.ERROR -> "আবার চেষ্টা করতে ট্যাপ করুন"
            TunnelState.DISCONNECTED -> "কানেক্ট করতে ট্যাপ করুন"
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(Pal.muted)
            textSize = dp(14).toFloat()
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(sub, cx, cy + radius * 0.16f + dp(26), subPaint)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

/** Tiny sparkline for speed history. */
class SparkView(context: Context, private val lineColor: Int) : View(context) {
    private val points = ArrayDeque<Float>()

    fun push(value: Float) {
        points.addLast(value)
        while (points.size > 30) points.removeFirst()
        invalidate()
    }

    fun clear() {
        points.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (points.size < 2) return
        val max = (points.maxOrNull() ?: 1f).coerceAtLeast(1f)
        val stepX = width.toFloat() / 29f
        val path = Path()
        points.forEachIndexed { index, value ->
            val x = index * stepX
            val y = height - (value / max) * (height - 6f) - 3f
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            alpha = 40
            style = Paint.Style.FILL
        }
        val fillPath = Path(path).apply {
            lineTo((points.size - 1) * stepX, height.toFloat())
            lineTo(0f, height.toFloat())
            close()
        }
        canvas.drawPath(fillPath, fill)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.STROKE
            strokeWidth = 3f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawPath(path, stroke)
    }
}
