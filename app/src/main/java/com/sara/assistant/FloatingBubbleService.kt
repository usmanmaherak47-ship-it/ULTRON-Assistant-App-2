package com.sara.assistant

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs

/** Draggable Floating Quick Bubble: kisi bhi app ke upar ek tap se ULTRON voice session kholne ke liye. */
class FloatingBubbleService : Service() {
    companion object {
        const val EXTRA_START_VOICE = "ultron_start_voice"
        @Volatile var running = false

        fun start(ctx: Context): String {
            if (!Settings.canDrawOverlays(ctx)) {
                return "Overlay permission ON karo (Display over other apps)."
            }
            return try {
                ctx.startService(Intent(ctx, FloatingBubbleService::class.java))
                "Floating Quick Bubble ON ho gaya!"
            } catch (e: Throwable) {
                "Bubble start nahi hua: ${e.message}"
            }
        }

        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, FloatingBubbleService::class.java)) } catch (_: Throwable) { }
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
        val size = (54f * d).toInt()
        val windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager ?: run { stopSelf(); return }
        wm = windowManager
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (16 * d).toInt()
            y = (220 * d).toInt()
        }

        val view = OrbView(this)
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

    private class OrbView(ctx: Context) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = 0xFFFFFFFF.toInt()
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) / 2f - 4f
            if (r <= 2f) return
            val active = Brain.active
            fill.color = if (active) 0xEE065F46.toInt() else 0xEE2B0308.toInt()
            c.drawCircle(cx, cy, r, fill)
            stroke.strokeWidth = r * 0.14f
            stroke.color = if (active) 0xFF34D399.toInt() else 0xFFFF1E2D.toInt()
            c.drawCircle(cx, cy, r - stroke.strokeWidth / 2f, stroke)
            txt.textSize = r * 0.86f
            c.drawText("U", cx, cy + txt.textSize * 0.34f, txt)
            if (active) postInvalidateDelayed(500L)
        }
    }
}
