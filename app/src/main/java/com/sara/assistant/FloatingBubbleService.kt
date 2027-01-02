package com.sara.assistant

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs

/**
 * Draggable Floating Quick Orb / Pill Capsule: kisi bhi app ke upar ek tap se
 * ULTRON / AIRA voice session kholne ke liye, with live Pill vs Orb shape, size & color customization.
 */
class FloatingBubbleService : Service() {
    companion object {
        const val EXTRA_START_VOICE = "ultron_start_voice"
        @Volatile var running = false

        fun shape(): String = try { Store.s("bubble_shape", "orb").ifBlank { "orb" } } catch (_: Throwable) { "orb" }
        fun sizeLabel(): String = try { Store.s("bubble_size", "Medium").ifBlank { "Medium" } } catch (_: Throwable) { "Medium" }
        fun accentTheme(): String = try { Store.s("bubble_theme", "Crimson").ifBlank { "Crimson" } } catch (_: Throwable) { "Crimson" }

        fun start(ctx: Context): String {
            if (!Settings.canDrawOverlays(ctx)) {
                return "Overlay permission ON karo (Display over other apps)."
            }
            return try {
                ctx.startService(Intent(ctx, FloatingBubbleService::class.java))
                "Floating ${if (shape() == "pill") "Pill" else "Orb"} ON ho gaya!"
            } catch (e: Throwable) {
                "Bubble start nahi hua: ${e.message}"
            }
        }

        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, FloatingBubbleService::class.java)) } catch (_: Throwable) { }
        }

        /** Re-applies shape, size, or theme immediately when running. */
        fun refreshIfRunning(ctx: Context) {
            if (!running) return
            stop(ctx)
            start(ctx)
        }
    }

    private var bubble: View? = null
    private var wm: WindowManager? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val d = resources.displayMetrics.density
        val currentShape = shape()
        val isPill = currentShape == "pill"
        val isCircle = currentShape == "circle"
        val baseDp = when (sizeLabel()) {
            "Compact" -> 46f
            "Large" -> 64f
            else -> 54f
        }
        val wPx = ((if (isPill) baseDp * 2.35f else baseDp) * d).toInt()
        val hPx = (baseDp * d).toInt()
        val windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager ?: run { stopSelf(); return }
        wm = windowManager
        val params = WindowManager.LayoutParams(
            wPx, hPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (16 * d).toInt()
            y = (220 * d).toInt()
        }

        val view = OrbOrPillView(this, isPill, isCircle)
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - touchX).toInt()
                    val dy = (ev.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    params.x = (startX + dx).coerceAtLeast(0)
                    params.y = (startY + dy).coerceAtLeast(0)
                    try { windowManager.updateViewLayout(view, params) } catch (_: Throwable) { }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val open = Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            putExtra(EXTRA_START_VOICE, true)
                        }
                        try { startActivity(open) } catch (_: Throwable) { }
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(view, params)
            bubble = view
            running = true
        } catch (_: Throwable) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        bubble?.let { v ->
            try { wm?.removeView(v) } catch (_: Throwable) { }
        }
        bubble = null
        running = false
        super.onDestroy()
    }

    private class OrbOrPillView(
        ctx: Context,
        private val isPill: Boolean,
        private val isCircle: Boolean
    ) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = 0xFFFFFFFF.toInt()
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        private val rect = RectF()

        override fun onDraw(c: Canvas) {
            val active = Brain.active
            val theme = accentTheme()
            val (idleBg, idleStroke) = when (theme) {
                "Emerald" -> 0xEE04281E.toInt() to 0xFF10B981.toInt()
                "Obsidian" -> 0xEE121218.toInt() to 0xFF9CA3AF.toInt()
                "Cosmic" -> 0xEE071E48.toInt() to 0xFF4BA8FF.toInt()
                else -> 0xEE2B0308.toInt() to 0xFFFF1E2D.toInt()
            }
            val bgColor = if (active) 0xEE065F46.toInt() else idleBg
            val strokeColor = if (active) 0xFF34D399.toInt() else idleStroke

            if (isPill) {
                val pad = 4f
                rect.set(pad, pad, width - pad, height - pad)
                val rad = rect.height() / 2f
                if (rad <= 2f) return
                fill.color = bgColor
                c.drawRoundRect(rect, rad, rad, fill)
                stroke.strokeWidth = maxOf(2.5f, rect.height() * 0.08f)
                stroke.color = strokeColor
                c.drawRoundRect(rect, rad, rad, stroke)

                dot.color = if (active) 0xFF34D399.toInt() else strokeColor
                c.drawCircle(rect.left + rad * 0.78f, rect.centerY(), rad * 0.22f, dot)

                txt.textAlign = Paint.Align.LEFT
                txt.textSize = rect.height() * 0.34f
                val label = if (active) "AIRA • LIVE" else "ULTRON • MIC"
                c.drawText(label, rect.left + rad * 1.18f, rect.centerY() + txt.textSize * 0.35f, txt)
                txt.textAlign = Paint.Align.CENTER
            } else if (isCircle) {
                val cx = width / 2f
                val cy = height / 2f
                val r = minOf(width, height) / 2f - 4f
                if (r <= 2f) return
                fill.color = 0x55081A38
                c.drawCircle(cx, cy, r, fill)
                stroke.strokeWidth = r * 0.18f
                stroke.color = strokeColor
                c.drawCircle(cx, cy, r - stroke.strokeWidth / 2f, stroke)
                stroke.strokeWidth = r * 0.06f
                stroke.color = 0xAAFFFFFF.toInt()
                c.drawCircle(cx, cy, r * 0.62f, stroke)
            } else {
                val cx = width / 2f
                val cy = height / 2f
                val r = minOf(width, height) / 2f - 4f
                if (r <= 2f) return
                fill.color = bgColor
                c.drawCircle(cx, cy, r, fill)
                stroke.strokeWidth = r * 0.14f
                stroke.color = strokeColor
                c.drawCircle(cx, cy, r - stroke.strokeWidth / 2f, stroke)
                txt.textSize = r * 0.86f
                c.drawText(if (active) "●" else "U", cx, cy + txt.textSize * 0.34f, txt)
            }
            if (active) postInvalidateDelayed(500L)
        }
    }
}
