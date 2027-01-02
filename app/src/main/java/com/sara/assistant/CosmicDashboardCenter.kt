package com.sara.assistant

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.sara.assistant.CosmicTheme.cosmicPress
import kotlin.math.abs
import kotlin.math.sin

/**
 * Center Cosmic Hologram canvas matching Dashboard_final:
 * Cosmic starfield & nebula, concentric glowing orbital pedestal rings, the REAL AIRA hologram
 * character extracted cleanly from R.drawable.ultron_dashboard (with smooth flowing hair mesh warp
 * and motionless face), rising cyan/gold particles, and live audio-reactive waveform.
 */
class CosmicHologramView(ctx: Context) : View(ctx) {

    companion object {
        // Exact crop bounds in 1536x864 dashboard artwork around the AIRA hologram character
        private const val ART_W = 1536f
        private const val ART_H = 864f
        private const val CROP_L = 338f
        private const val CROP_T = 114f
        private const val CROP_R = 928f
        private const val CROP_B = 704f

        @Volatile private var cachedHologram: Bitmap? = null
        @Volatile private var loadingHologram = false

        fun releaseCache() {
            cachedHologram = null
        }

        private fun extractAiraHologram(appCtx: Context): Bitmap? {
            val opts = BitmapFactory.Options().apply { inScaled = false }
            val full = BitmapFactory.decodeResource(appCtx.resources, R.drawable.ultron_dashboard, opts)
                ?: return null
            val sx = full.width / ART_W
            val sy = full.height / ART_H
            val x0 = (CROP_L * sx).toInt().coerceIn(0, full.width - 2)
            val y0 = (CROP_T * sy).toInt().coerceIn(0, full.height - 2)
            val cw = ((CROP_R - CROP_L) * sx).toInt().coerceIn(2, full.width - x0)
            val ch = ((CROP_B - CROP_T) * sy).toInt().coerceIn(2, full.height - y0)

            val pixels = IntArray(cw * ch)
            full.getPixels(pixels, 0, cw, x0, y0, cw, ch)
            try { full.recycle() } catch (_: Throwable) { }

            val invSx = 1f / sx
            val invSy = 1f / sy
            for (row in 0 until ch) {
                val oy = CROP_T + row * invSy
                val ny = row / ch.toFloat()
                // Smooth top & bottom edge feathering so there is no rectangular seam
                val topFade = ((ny - 0.01f) / 0.08f).coerceIn(0f, 1f)
                val botFade = ((0.99f - ny) / 0.08f).coerceIn(0f, 1f)
                val edgeY = minOf(topFade, botFade)
                val rowOff = row * cw

                for (col in 0 until cw) {
                    val ox = CROP_L + col * invSx
                    val nx = col / cw.toFloat()
                    val leftFade = ((nx - 0.01f) / 0.07f).coerceIn(0f, 1f)
                    val rightFade = ((0.99f - nx) / 0.09f).coerceIn(0f, 1f)
                    val edgeMask = edgeY * minOf(leftFade, rightFade)
                    if (edgeMask <= 0.01f) {
                        pixels[rowOff + col] = 0
                        continue
                    }

                    // Cleanly remove the old baked red "Ready to help you" box at right (ox >= 836, oy in 290..508)
                    val cardMask = if (ox > 834f && oy in 290f..508f) {
                        ((846f - ox) / 14f).coerceIn(0f, 1f)
                    } else 1f
                    if (cardMask <= 0.01f) {
                        pixels[rowOff + col] = 0
                        continue
                    }

                    // Cleanly clear where the old bottom mic ring overlapped bottom pedestal center
                    val micCutMask = if (ox in 620f..766f && oy > 668f) {
                        ((686f - oy) / 18f).coerceIn(0f, 1f)
                    } else 1f
                    if (micCutMask <= 0.01f) {
                        pixels[rowOff + col] = 0
                        continue
                    }

                    val px = pixels[rowOff + col]
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF

                    // Suppress red HUD borders/accents while keeping glowing cyan/blue/white AIRA pixels
                    val warmth = (r - b).coerceAtLeast(0)
                    val redKill = (1f - ((warmth - 8) / 26f)).coerceIn(0f, 1f)
                    val cyanLum = maxOf(b, (g * 0.65f + b * 0.35f).toInt())
                    val lumAlpha = ((cyanLum - 12) / 170f).coerceIn(0f, 1f)
                    val a = (lumAlpha * redKill * edgeMask * cardMask * micCutMask * 255f).toInt().coerceIn(0, 255)

                    if (a <= 2) {
                        pixels[rowOff + col] = 0
                    } else {
                        val outR = minOf(r, ((g + b) * 0.46f).toInt()).coerceIn(0, 255)
                        val outG = g.coerceIn(0, 255)
                        val outB = b.coerceIn(0, 255)
                        pixels[rowOff + col] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
                    }
                }
            }

            return Bitmap.createBitmap(pixels, cw, ch, Bitmap.Config.ARGB_8888)
        }
    }

    private var hologramBmp: Bitmap? = cachedHologram

    init {
        if (hologramBmp == null && !loadingHologram) {
            loadingHologram = true
            val appCtx = ctx.applicationContext
            Thread {
                val bmp = try { extractAiraHologram(appCtx) } catch (_: Throwable) { null }
                if (bmp != null) cachedHologram = bmp
                loadingHologram = false
                post {
                    hologramBmp = bmp ?: cachedHologram
                    invalidate()
                }
            }.start()
        }
    }

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val oval = RectF()
    private val mouthFrame = FloatArray(2)
    private val t0 = System.nanoTime()
    private var ampSm = 0f

    // Hair-wave mesh (same gentle motion on left/lower hair as UltronDashboardView, face completely fixed)
    private val meshW = 16
    private val meshH = 14
    private val verts = FloatArray((meshW + 1) * (meshH + 1) * 2)

    private fun blob(x: Float, y: Float, cx: Float, cy: Float, rx: Float, ry: Float): Float {
        val dx = (x - cx) / rx
        val dy = (y - cy) / ry
        val d = 1f - dx * dx - dy * dy
        return if (d <= 0f) 0f else d * d * (3f - 2f * d)
    }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val speedMul = AiVoiceStore.speedMultiplier(AiVoiceStore.animSpeed())
        val t = ((System.nanoTime() - t0) / 1_000_000_000f) * speedMul

        Brain.mouth(mouthFrame)
        val amp = mouthFrame[0].coerceIn(0f, 1f)
        ampSm += (amp - ampSm) * (if (amp > ampSm) 0.5f else 0.14f)
        val liveAnim = Store.b("anim", true)
        val presence = AiVoiceStore.avatarPresence()
        val shape = FloatingBubbleService.shape()

        // Deep cosmic nebula radial background
        bgPaint.shader = RadialGradient(
            w * 0.45f, h * 0.43f, maxOf(w, h) * 0.75f,
            intArrayOf(0xFF1554A6.toInt(), 0xFF0A245C.toInt(), 0xFF030B22.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null

        val cx = w * 0.44f
        val cy = h * 0.42f
        val baseR = minOf(w, h) * 0.34f

        // Outer cosmic rotating portal rings (accent reflects Pill / Orb / Circle setting subtly)
        for (i in 0..3) {
            val rad = baseR * (0.78f + i * 0.18f)
            ringPaint.color = if (i % 2 == 0) 0xFF42C8FF.toInt() else 0xFF7B9EFF.toInt()
            ringPaint.alpha = (55 + (if (Brain.active) 45 else 15) + i * 10).coerceIn(20, 150)
            ringPaint.strokeWidth = (if (shape == "circle") 2.2f else 1.4f) + i * 0.35f
            c.drawCircle(cx, cy, rad, ringPaint)

            oval.set(cx - rad, cy - rad, cx + rad, cy + rad)
            val sweepStart = (t * (14f + i * 8f) * if (i % 2 == 0) 1f else -1f) % 360f
            ringPaint.alpha = 140
            c.drawArc(oval, sweepStart, 65f, false, ringPaint)
            c.drawArc(oval, sweepStart + 180f, 45f, false, ringPaint)
        }

        // Bottom glowing holographic pedestal discs
        val pedY = h * 0.74f
        for (i in 0..3) {
            val rx = baseR * (1.08f - i * 0.19f)
            val ry = rx * 0.21f
            oval.set(cx - rx, pedY - ry, cx + rx, pedY + ry)
            ringPaint.color = if (Brain.active) 0xFF56F0FF.toInt() else 0xFF39A8FF.toInt()
            ringPaint.alpha = (185 - i * 32).coerceIn(40, 210)
            ringPaint.strokeWidth = 2.2f
            c.drawOval(oval, ringPaint)
        }

        // Real AIRA Hologram Character (preserved exact artwork from R.drawable.ultron_dashboard)
        if (presence) {
            glowPaint.shader = RadialGradient(
                cx, cy, baseR * (1.12f + ampSm * 0.24f),
                intArrayOf(0x994BE4FF.toInt(), 0x331B72E8.toInt(), 0x00030B22),
                null,
                Shader.TileMode.CLAMP
            )
            c.drawCircle(cx, cy, baseR * (1.12f + ampSm * 0.24f), glowPaint)
            glowPaint.shader = null

            val bmp = hologramBmp ?: cachedHologram?.also { hologramBmp = it }
            if (bmp != null && !bmp.isRecycled) {
                val cropW = CROP_R - CROP_L
                val cropH = CROP_B - CROP_T
                val targetH = minOf(h * 0.78f, (w * 0.92f) * (cropH / cropW))
                val targetW = targetH * (cropW / cropH)
                // Center AIRA nicely left of the floating status card so both look balanced
                val drawLeft = ((w * 0.44f) - targetW * 0.56f).coerceIn(w * 0.01f, (w - targetW).coerceAtLeast(0f))
                val drawTop = (h * 0.76f) - targetH

                if (liveAnim) {
                    var k = 0
                    for (j in 0..meshH) {
                        val vFrac = j / meshH.toFloat()
                        val oy = CROP_T + cropH * vFrac
                        for (i in 0..meshW) {
                            val uFrac = i / meshW.toFloat()
                            val ox = CROP_L + cropW * uFrac
                            var weight = maxOf(
                                blob(ox, oy, 535f, 330f, 185f, 235f),
                                blob(ox, oy, 660f, 170f, 135f, 75f) * 0.6f,
                                blob(ox, oy, 590f, 500f, 215f, 120f) * 0.8f
                            )
                            // Keep face & torso completely clean and stationary
                            weight *= 1f - blob(ox, oy, 725f, 260f, 95f, 135f)
                            if (i == 0 || j == 0 || i == meshW || j == meshH) weight = 0f

                            val dx = weight * (5.5f * sin(t * 1.25f - oy * 0.019f + ox * 0.006f) +
                                2.2f * sin(t * 2.05f - ox * 0.027f + oy * 0.011f)) * (1f + ampSm * 0.35f)
                            val dy = weight * 2.8f * sin(t * 0.95f - ox * 0.017f - oy * 0.008f)

                            verts[k++] = drawLeft + uFrac * targetW + dx * (targetW / cropW)
                            verts[k++] = drawTop + vFrac * targetH + dy * (targetH / cropH)
                        }
                    }
                    bmpPaint.alpha = (238 + (ampSm * 17f).toInt()).coerceIn(220, 255)
                    c.drawBitmapMesh(bmp, meshW, meshH, verts, 0, null, 0, bmpPaint)
                } else {
                    oval.set(drawLeft, drawTop, drawLeft + targetW, drawTop + targetH)
                    bmpPaint.alpha = 248
                    c.drawBitmap(bmp, null, oval, bmpPaint)
                }
            }
        } else {
            ringPaint.color = 0xAA4BE4FF.toInt()
            ringPaint.strokeWidth = 3f
            c.drawCircle(cx, cy, baseR * (0.35f + ampSm * 0.1f), ringPaint)
        }

        // Floating cyan + warm gold cosmic particles
        for (i in 0 until 28) {
            val p = (t * (0.06f + (i % 4) * 0.015f) + i * 0.37f) % 1f
            val px = w * 0.10f + ((i * 157) % (w * 0.78f).toInt().coerceAtLeast(1)) + sin(t + i) * 8f
            val py = h * 0.78f - p * h * 0.68f
            glowPaint.color = if (i % 4 == 0) 0xFFFFBA66.toInt() else 0xFF7AF2FF.toInt()
            glowPaint.alpha = (sin(p * 3.14159f) * (110f + ampSm * 130f)).toInt().coerceIn(0, 240)
            c.drawCircle(px, py, 1.4f + (i % 3) * 0.8f, glowPaint)
        }

        // Bottom live audio waveform flanking the center Mic Orb
        val midY = h * 0.875f
        val barCount = 56
        val leftStart = w * 0.07f
        val rightEnd = w * 0.93f
        val micGap = minOf(w, h) * 0.13f
        for (i in 0 until barCount) {
            val q = i / (barCount - 1f)
            val bx = leftStart + (rightEnd - leftStart) * q
            if (abs(bx - w * 0.5f) < micGap) continue
            val env = (0.18f + 0.82f * (1f - abs(q - 0.5f) * 1.9f)).coerceIn(0.1f, 1f)
            val wave = abs(sin(t * 6.5f + i * 0.52f)) * (0.35f + ampSm * 0.65f)
            val bh = (2.2f + wave * (9f + ampSm * 26f) * env)
            linePaint.color = if (Brain.active) 0xFF66EEFF.toInt() else 0xFF399FFF.toInt()
            linePaint.alpha = if (Brain.active || ampSm > 0.02f) 225 else 135
            linePaint.strokeWidth = 2.4f
            c.drawLine(bx, midY - bh, bx, midY + bh, linePaint)
        }

        if (Brain.active || ampSm > 0.02f) {
            txtPaint.color = 0xFF8FF4FF.toInt()
            txtPaint.textSize = (h * 0.028f).coerceAtLeast(11f)
            val state = if (mouthFrame[0] > 0.025f) "AIRA SPEAKING" else if (Brain.ready) "AIRA LISTENING" else "CONNECTING TO AIRA"
            c.drawText(state, w * 0.5f, h * 0.72f, txtPaint)
        }

        val delay = if (Brain.active || ampSm > 0.02f) 33L else 60L
        if (isAttachedToWindow && windowVisibility == VISIBLE && (liveAnim || Brain.active)) {
            postInvalidateDelayed(delay)
        }
    }
}

object CosmicDashboardCenter {

    class Holder(
        val root: FrameLayout,
        val refreshMic: () -> Unit
    )

    fun build(
        ctx: Context,
        onToggleVoice: () -> Unit,
        onNavigate: (String) -> Unit,
        onOpenCamera: () -> Unit
    ): Holder {
        fun dp(v: Int) = CosmicTheme.dp(ctx, v)

        val root = FrameLayout(ctx)
        root.addView(CosmicHologramView(ctx), FrameLayout.LayoutParams(-1, -1))

        // Floating Frosted White "Ready to help you" Status Card on Right
        val statusCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.frostPanel(ctx, 16)
            setPadding(dp(11), dp(10), dp(11), dp(10))
            elevation = dp(6).toFloat()
        }

        val headRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val heartBadge = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFFFE5EB.toInt())
            }
            addView(IconView(ctx, "heart", 0xFFFF3A5C.toInt()), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
        }
        headRow.addView(heartBadge, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(7) })
        val statusTitle = TextView(ctx).apply {
            text = if (Brain.active) "AIRA Listening..." else "Ready to help you"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
        }
        headRow.addView(statusTitle)
        statusCard.addView(headRow)

        fun actionRow(title: String, dest: String): View {
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(30)
                background = CosmicTheme.whiteCard(ctx, 10, 0xFFD6E5FB.toInt(), 0xFFF5F9FF.toInt())
                setPadding(dp(8), dp(4), dp(8), dp(4))
                contentDescription = title
                setOnClickListener { onNavigate(dest) }
            }.cosmicPress()
            val ck = FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(CosmicTheme.ROYAL_BLUE)
                }
                addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(9), dp(9), Gravity.CENTER))
            }
            r.addView(ck, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(7) })
            r.addView(TextView(ctx).apply {
                text = title
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(CosmicTheme.INK_DARK)
            })
            return r
        }

        statusCard.addView(actionRow("Plan Tasks", "agent"), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
        statusCard.addView(actionRow("Execute", "tasks"), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
        statusCard.addView(actionRow("Report", "activity"), LinearLayout.LayoutParams(-1, -2))

        root.addView(
            statusCard,
            FrameLayout.LayoutParams(dp(162), -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = dp(12)
                bottomMargin = dp(24)
            }
        )

        // Bottom Bar: Quick Chat pill (left), Central Blue Mic Orb (center), Camera button (right)
        val chatPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(36)
            background = CosmicTheme.pillChip(ctx, 0xBB0A1F4D.toInt(), 0x8856BAFF.toInt(), 18)
            setPadding(dp(11), dp(4), dp(12), dp(4))
            contentDescription = "Open AI Chat"
            setOnClickListener { onNavigate("chat") }
        }.cosmicPress()
        chatPill.addView(IconView(ctx, "chat", 0xFF8CD3FF.toInt()), LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(5) })
        chatPill.addView(TextView(ctx).apply {
            text = "AI Chat"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        root.addView(
            chatPill,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                marginStart = dp(12)
                bottomMargin = dp(10)
            }
        )

        val camBtn = FrameLayout(ctx).apply {
            minimumWidth = dp(42)
            minimumHeight = dp(42)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xBB0A1F4D.toInt())
                setStroke(dp(1), 0x8856BAFF.toInt())
            }
            contentDescription = "Send Camera Photo to AI"
            addView(IconView(ctx, "camera", 0xFF8CD3FF.toInt()), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { onOpenCamera() }
        }.cosmicPress()
        root.addView(
            camBtn,
            FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(12)
                bottomMargin = dp(10)
            }
        )

        // Central Glowing Blue Mic Orb
        val micContainer = FrameLayout(ctx)
        var activeRingAnim: ObjectAnimator? = null

        fun renderMicButton() {
            activeRingAnim?.cancel()
            activeRingAnim = null
            micContainer.removeAllViews()
            val on = Brain.active
            statusTitle.text = if (on) "AIRA Listening..." else "Ready to help you"

            val ring = View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(3), if (on) CosmicTheme.GREEN_LIVE else 0xAA6ED2FF.toInt())
                }
                alpha = if (on) 0.8f else 0.3f
            }
            micContainer.addView(ring, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))

            val orb = FrameLayout(ctx).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    if (on) intArrayOf(0xFF34D399.toInt(), 0xFF047857.toInt())
                    else intArrayOf(0xFF42B2FF.toInt(), 0xFF1058D8.toInt())
                ).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(2), Color.WHITE)
                }
                elevation = dp(10).toFloat()
                contentDescription = if (on) "Stop voice assistant" else "Start voice assistant"
                setOnClickListener { onToggleVoice() }
            }.cosmicPress()
            orb.addView(
                IconView(ctx, if (on) "wave" else "mic", Color.WHITE),
                FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
            )
            micContainer.addView(orb, FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER))

            if (on) {
                activeRingAnim = ObjectAnimator.ofPropertyValuesHolder(
                    ring,
                    PropertyValuesHolder.ofFloat("scaleX", 1f, 1.45f),
                    PropertyValuesHolder.ofFloat("scaleY", 1f, 1.45f),
                    PropertyValuesHolder.ofFloat("alpha", 0.85f, 0f)
                ).apply {
                    duration = 1200L
                    repeatCount = ObjectAnimator.INFINITE
                    start()
                }
            }
        }
        renderMicButton()

        root.addView(
            micContainer,
            FrameLayout.LayoutParams(dp(80), dp(80), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(6)
            }
        )

        return Holder(root) { renderMicButton() }
    }
}
