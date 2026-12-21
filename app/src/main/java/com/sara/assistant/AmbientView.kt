package com.sara.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.sin

/**
 * Settings, Memory, Tasks jaisi saari screens ke peeche halki chalti hui ULTRON animation:
 * behti hui laal lehren, oopar uthte zarre aur saans leti hui roshni. Touch nahi leti.
 */
class AmbientView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val t0 = System.nanoTime()
    private val d = resources.displayMetrics.density

    override fun onDraw(c: Canvas) {
        if (!Store.b("anim", true)) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = (System.nanoTime() - t0) / 1e9f
        val speaking = Brain.active

        // Neeche se saans leti hui roshni
        val breathe = 0.55f + 0.45f * sin(t * (if (speaking) 2.4f else 1.1f))
        p.shader = RadialGradient(w * 0.5f, h * 1.05f, w * 0.62f,
            intArrayOf(((60 + 70 * breathe).toInt() shl 24) or 0x00FF1824, 0x00FF1824),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        // Teen behti hui lehren
        for (k in 0..2) {
            path.reset()
            val base = h * (0.80f + k * 0.07f)
            var x = 0f
            var first = true
            while (x <= w) {
                val ph = x / w * 8f + t * (1.2f + k * 0.5f) + k * 1.4f
                val y = base + sin(ph) * (5f + k * 3f) * d * (if (speaking) 1.7f else 1f)
                if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
                x += 9f * d
            }
            line.shader = LinearGradient(0f, 0f, w, 0f,
                intArrayOf(0x00FF2438, 0x88FF2438.toInt(), 0x00FF2438), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            line.alpha = 60 + k * 28
            line.strokeWidth = (1.2f + k * 0.5f) * d
            c.drawPath(path, line)
            line.shader = null
        }

        // Oopar uthte zarre
        for (i in 0 until 16) {
            val speed = 0.035f + (i % 5) * 0.012f
            val pp = (t * speed + i * 0.137f) % 1f
            val x = w * ((i * 0.6180339f) % 1f) + sin(t * 0.8f + i) * 8f * d
            val y = h * (1.02f - pp * 1.04f)
            p.color = 0xFFFF4252.toInt()
            p.alpha = (sin(pp * Math.PI.toFloat()) * 150f).toInt().coerceIn(0, 150)
            c.drawCircle(x, y, (1.1f + (i % 3) * 0.6f) * d, p)
        }

        // Oopar ki patli chalti hui roshni
        val sweep = ((t * 0.18f) % 1f) * (w + 160f * d) - 80f * d
        p.shader = LinearGradient(sweep - 80f * d, 0f, sweep + 80f * d, 0f,
            intArrayOf(0x00FF2438, 0xCCFF2438.toInt(), 0x00FF2438), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, 1.6f * d, p)
        p.shader = null

        postInvalidateDelayed(if (speaking) 33L else 45L)
    }
}
