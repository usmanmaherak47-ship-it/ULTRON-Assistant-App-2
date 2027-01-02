package com.sara.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator

/**
 * Lightweight Accessibility-Overlay mouse arrow cursor & click ripple.
 * Glides smoothly to wherever AIRA clicks, taps, types, or swipes on screen
 * so the user can visually follow every real-time action like a computer pointer.
 * Never intercepts touches (FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE).
 */
class AiraCursorOverlay(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: CursorCanvas? = null
    private var attached = false
    private val hideRun = Runnable { view?.animate()?.alpha(0f)?.setDuration(260)?.start() }

    private fun ensureAttached(): CursorCanvas? {
        if (attached && view != null) return view
        return try {
            val v = CursorCanvas(ctx)
            v.alpha = 0f
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            wm.addView(v, lp)
            view = v
            attached = true
            v
        } catch (_: Throwable) {
            null
        }
    }

    /** Smoothly glides pointer to (x, y) and triggers an expanding click ring. */
    fun showClick(x: Float, y: Float, typing: Boolean = false) {
        main.post {
            val v = ensureAttached() ?: return@post
            main.removeCallbacks(hideRun)
            if (v.alpha < 1f) v.animate().alpha(1f).setDuration(110).start()
            v.moveTo(x, y, ripple = true, typing = typing)
            main.postDelayed(hideRun, 2400L)
        }
    }

    /** Glides pointer smoothly along a swipe path from (x1, y1) to (x2, y2). */
    fun showSwipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        main.post {
            val v = ensureAttached() ?: return@post
            main.removeCallbacks(hideRun)
            if (v.alpha < 1f) v.animate().alpha(1f).setDuration(100).start()
            v.swipeLine(x1, y1, x2, y2)
            main.postDelayed(hideRun, 2000L)
        }
    }

    fun destroy() {
        main.removeCallbacks(hideRun)
        main.post {
            val v = view
            view = null
            if (attached && v != null) {
                try { wm.removeView(v) } catch (_: Throwable) { }
            }
            attached = false
        }
    }

    private class CursorCanvas(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private var cx = 300f
        private var cy = 300f
        private var rippleR = 0f
        private var rippleAlpha = 0f
        private var isTyping = false
        private var moveAnim: ValueAnimator? = null
        private var ripAnim: ValueAnimator? = null

        private val arrowPath = Path()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF2438.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * d
            strokeJoin = Paint.Join.ROUND
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55FF2438
            style = Paint.Style.FILL
        }
        private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF2438.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2.1f * d
        }
        private val typingDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF4ADE80.toInt()
            style = Paint.Style.FILL
        }

        fun moveTo(tx: Float, ty: Float, ripple: Boolean, typing: Boolean) {
            isTyping = typing
            moveAnim?.cancel()
            val sx = cx
            val sy = cy
            moveAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 140L
                interpolator = DecelerateInterpolator()
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    cx = sx + (tx - sx) * f
                    cy = sy + (ty - sy) * f
                    invalidate()
                }
                start()
            }
            if (ripple) startRipple()
        }

        fun swipeLine(x1: Float, y1: Float, x2: Float, y2: Float) {
            isTyping = false
            cx = x1; cy = y1
            moveAnim?.cancel()
            moveAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 220L
                interpolator = DecelerateInterpolator()
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    cx = x1 + (x2 - x1) * f
                    cy = y1 + (y2 - y1) * f
                    invalidate()
                }
                start()
            }
            startRipple()
        }

        private fun startRipple() {
            ripAnim?.cancel()
            ripAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 380L
                interpolator = DecelerateInterpolator()
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    rippleR = (4f + 22f * f) * d
                    rippleAlpha = (1f - f)
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // Click ripple ring
            if (rippleAlpha > 0.02f) {
                ripplePaint.color = if (isTyping) 0xFF4ADE80.toInt() else 0xFFFF2438.toInt()
                ripplePaint.alpha = (rippleAlpha * 230).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, rippleR, ripplePaint)
                glowPaint.color = if (isTyping) 0x334ADE80 else 0x33FF2438
                glowPaint.alpha = (rippleAlpha * 110).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, rippleR * 0.52f, glowPaint)
            }

            // Sleek compact mouse arrow pointer anchored right at tip (cx, cy)
            val s = d * 0.72f
            arrowPath.reset()
            arrowPath.moveTo(cx, cy)
            arrowPath.lineTo(cx, cy + 21f * s)
            arrowPath.lineTo(cx + 5.5f * s, cy + 16f * s)
            arrowPath.lineTo(cx + 10f * s, cy + 24f * s)
            arrowPath.lineTo(cx + 13.5f * s, cy + 22f * s)
            arrowPath.lineTo(cx + 9f * s, cy + 14.5f * s)
            arrowPath.lineTo(cx + 16f * s, cy + 14f * s)
            arrowPath.close()

            canvas.drawPath(arrowPath, fillPaint)
            canvas.drawPath(arrowPath, strokePaint)

            if (isTyping) {
                canvas.drawCircle(cx + 16f * s, cy + 4f * s, 2.6f * d, typingDotPaint)
            }
        }
    }
}
