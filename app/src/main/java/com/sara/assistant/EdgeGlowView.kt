package com.sara.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import kotlin.math.sin

/** Red edge glow remains subtly alive at idle and reacts more strongly to live voice audio. */
class EdgeGlowView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mf = FloatArray(2)
    private var amp = 0f
    private val t0 = System.nanoTime()
    private val d = resources.displayMetrics.density

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = (System.nanoTime() - t0) / 1e9f
        val active = Brain.active
        Brain.mouth(mf)
        val target = if (active) {
            if (Brain.ready) (0.18f + (mf[0] * 3.2f).coerceIn(0f, 0.78f)) else 0.14f
        } else {
            0.045f + 0.035f * (0.5f + 0.5f * sin(t * 1.15f))
        }
        amp += (target - amp) * if (active) 0.18f else 0.07f
        val pulse = 0.78f + 0.22f * sin(t * if (active) 3.1f else 1.5f)
        val a = (amp * pulse * 205f).toInt().coerceIn(5, 230)
        val col = (a shl 24) or 0x00FF1824
        val none = 0x00FF1824
        val e = (if (active) 14f else 7f) * d + amp * 24f * d
        p.shader = LinearGradient(0f, 0f, e, 0f, col, none, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, e, h, p)
        p.shader = LinearGradient(w, 0f, w - e, 0f, col, none, Shader.TileMode.CLAMP); c.drawRect(w - e, 0f, w, h, p)
        p.shader = LinearGradient(0f, 0f, 0f, e, col, none, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, e, p)
        p.shader = LinearGradient(0f, h, 0f, h - e, col, none, Shader.TileMode.CLAMP); c.drawRect(0f, h - e, w, h, p)
        p.shader = null
        postInvalidateDelayed(if (active) 32L else 90L)
    }
}
