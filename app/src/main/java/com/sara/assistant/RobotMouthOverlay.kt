package com.sara.assistant

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.sin

/** Audio-reactive mechanical lower-face overlay for the ULTRON helmet. */
class RobotMouthOverlay {
    private val cavity = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF0080206.toInt() }
    private val metal = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private val jaw = Path()
    private var openness = 0f

    /** amp/zcr are measured from the PCM frames currently being played by AudioTrack. */
    fun draw(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        unit: Float,
        ampValue: Float,
        zcrValue: Float,
        time: Float,
        enabled: Boolean
    ) {
        val u = unit.coerceAtLeast(0.1f)
        val amp = ampValue.coerceIn(0f, 1f)
        val zcr = zcrValue.coerceIn(0f, 1f)
        val target = if (enabled && amp > 0.020f) ((amp - 0.016f) / 0.20f).coerceIn(0f, 1f) else 0f
        openness += (target - openness) * if (target > openness) 0.58f else 0.22f

        val half = 36f * u
        val drop = (2.0f + openness * 22.0f) * u
        val cavityRect = RectF(cx - half, cy - 5f * u, cx + half, cy + 6f * u + drop)
        canvas.drawRoundRect(cavityRect, 5f * u, 5f * u, cavity)

        // Red inner illumination pulses in time with the output audio envelope.
        for (i in 0..8) {
            val phase = time * 21f + i * 0.78f + zcr * 3.4f
            val motion = 0.25f + 0.75f * abs(sin(phase))
            val h = (1.6f + openness * 9.5f * motion) * u
            val x = cx + (i - 4) * 7.4f * u
            light.color = if (enabled) 0xFFFF263E.toInt() else 0xAAFF263E.toInt()
            light.alpha = (95 + amp * 145f).toInt().coerceIn(65, 235)
            canvas.drawRoundRect(RectF(x - 1.2f * u, cy - h, x + 1.2f * u, cy + h), 1.4f * u, 1.4f * u, light)
        }

        // Movable metallic mandible: the opening below it changes with live PCM amplitude.
        jaw.reset()
        jaw.moveTo(cx - half * 0.98f, cy + 1f * u)
        jaw.cubicTo(cx - half * 0.91f, cy + 8f * u + drop,
            cx - half * 0.54f, cy + 15f * u + drop,
            cx, cy + 16.5f * u + drop)
        jaw.cubicTo(cx + half * 0.54f, cy + 15f * u + drop,
            cx + half * 0.91f, cy + 8f * u + drop,
            cx + half * 0.98f, cy + 1f * u)
        jaw.close()
        metal.shader = LinearGradient(cx, cy, cx, cy + 19f * u + drop,
            intArrayOf(0xFFCBD2DB.toInt(), 0xFF555D68.toInt(), 0xFF171A21.toInt()),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(jaw, metal)
        metal.shader = null
        edge.color = 0xFFFF3448.toInt()
        edge.alpha = (125 + openness * 100f).toInt().coerceIn(100, 225)
        edge.strokeWidth = 1.15f * u
        canvas.drawPath(jaw, edge)

        // Two small hinge pins make the movement read as a robotic jaw, not a flat equalizer.
        val hingeY = cy + 3f * u + drop * 0.55f
        for (side in -1..1 step 2) {
            val hx = cx + side * half * 0.93f
            light.color = 0xFFFF4656.toInt()
            canvas.drawCircle(hx, hingeY, 2.7f * u, light)
            edge.color = 0xFF20232A.toInt()
            edge.alpha = 255
            edge.strokeWidth = 1.1f * u
            canvas.drawCircle(hx, hingeY, 2.7f * u, edge)
        }
    }
}
