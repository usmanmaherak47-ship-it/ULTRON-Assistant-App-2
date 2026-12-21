package com.sara.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Full-screen ULTRON artboard. Zinda character: saans lene jaisa halka zoom, bolte waqt awaaz ke
 * hisaab se zoom in/out, aankhon se laal roshni ki lehren, character ke dono taraf awaaz ki lehren,
 * panels ke kinaron par chalti roshni, scan line aur kabhi kabhi glitch.
 */
class UltronDashboardView(
    context: Context,
    private val onAction: (String) -> Unit
) : View(context) {
    private val artwork: Bitmap? = try {
        BitmapFactory.decodeResource(resources, R.drawable.ultron_dashboard)
    } catch (_: Throwable) { null }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val wave = Path()
    private val borderPath = Path()
    private val seg = Path()
    private val clip = Path()
    private val pm = PathMeasure()
    private val dst = RectF()
    private val tmp = RectF()
    private val oval = RectF()
    private val jaw = RobotMouthOverlay()
    private val mouthFrame = FloatArray(2)
    private val t0 = System.nanoTime()
    private var downX = 0f
    private var downY = 0f
    private var validDown = false
    private var micPressed = false
    private var blinkStart = -1f
    private var nextBlink = 2.2f

    // Zinda character ki halat
    private var zoom = 1f
    private var swayX = 0f
    private var swayY = 0f
    private var ampSm = 0f

    private data class Hit(val left: Float, val top: Float, val right: Float, val bottom: Float, val action: String)

    // Coordinates original 1536 x 864 artwork ke hain. Browser panel ke buttons BrowserOverlay sambhalta hai.
    private val hits = listOf(
        Hit(1300f, 18f, 1395f, 108f, "settings"),
        Hit(1396f, 18f, 1470f, 108f, "display"),
        Hit(1471f, 18f, 1535f, 108f, "profile"),
        Hit(12f, 140f, 305f, 218f, "home"),
        Hit(12f, 220f, 305f, 277f, "voice"),
        Hit(12f, 278f, 305f, 329f, "workspace"),
        Hit(12f, 330f, 305f, 380f, "tools"),
        Hit(12f, 381f, 305f, 428f, "browser"),
        Hit(12f, 429f, 305f, 474f, "scheduler"),
        Hit(12f, 475f, 305f, 521f, "projects"),
        Hit(12f, 522f, 305f, 565f, "files"),
        Hit(12f, 566f, 305f, 609f, "memory"),
        Hit(12f, 610f, 305f, 649f, "integrations"),
        Hit(12f, 650f, 305f, 693f, "settings"),
        Hit(520f, 690f, 690f, 850f, "mic")
    )

    private fun sx(x: Float): Float = x * width / 1536f
    private fun sy(y: Float): Float = y * height / 864f
    private fun unit(): Float = minOf(width / 1536f, height / 864f).coerceAtLeast(0.35f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.BLACK)
        val t = (System.nanoTime() - t0) / 1_000_000_000f
        Brain.mouth(mouthFrame)
        val amp = mouthFrame[0].coerceIn(0f, 1f)
        ampSm += (amp - ampSm) * (if (amp > ampSm) 0.5f else 0.14f)
        val live = Store.b("anim", true)
        val u = unit()
        val image = artwork
        if (image != null && !image.isRecycled && width > 0 && height > 0) {
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(image, null, dst, paint)
            if (live) {
                updateLiving(t, u)
                drawLivingCharacter(canvas, image)
            }
        } else {
            label.color = Color.WHITE
            label.textSize = (width * 0.06f).coerceAtLeast(24f)
            canvas.drawText("ULTRON", width / 2f, height / 2f, label)
        }

        if (live) {
            drawCharacterFx(canvas, t, u)
            drawSideWaves(canvas, t, u)
            drawScan(canvas, t, u)
            drawGlitch(canvas, image, t, u)
            drawBorders(canvas, t, u)
            drawMenuLife(canvas, t, u)
        }
        drawAgentStatus(canvas, t, u)
        drawVoiceState(canvas, t, u, live)
        if (live || Brain.active || micPressed || WebAgent.busy()) postInvalidateDelayed(33L)
    }

    // ------------------------------------------------------------------ zinda character
    private fun updateLiving(t: Float, u: Float) {
        val idle = 1f + 0.008f + 0.007f * sin(t * 0.85f)
        val talk = if (Brain.active) ampSm * 0.085f else 0f
        zoom += ((idle + talk) - zoom) * 0.35f
        zoom = zoom.coerceIn(1f, 1.075f)
        swayX = sin(t * 0.47f) * 2.0f * u * (1f + ampSm * 2.2f)
        swayY = cos(t * 0.39f) * 1.3f * u
    }

    private fun charPivotX() = sx(608f)
    private fun charPivotY() = sy(455f)

    /** Character ka hissa feathered mask ke saath zoom hota hai; kinaron par jhatka nahi dikhta. */
    private fun drawLivingCharacter(c: Canvas, image: Bitmap) {
        val cx = charPivotX()
        val cy = charPivotY()
        tmp.set(cx - sx(218f), cy - sy(218f), cx + sx(218f), cy + sy(235f))
        val layer = c.saveLayer(tmp, null)
        c.save()
        // "Ready to help you" card ko zoom mein shamil nahi karte.
        if (Build.VERSION.SDK_INT >= 26) c.clipOutRect(sx(778f), sy(392f), sx(960f), sy(630f))
        c.translate(swayX, swayY)
        c.scale(zoom, zoom, cx, cy)
        c.drawBitmap(image, null, dst, paint)
        c.restore()
        maskPaint.shader = RadialGradient(cx, cy, maxOf(sx(218f), 1f),
            intArrayOf(-0x1, -0x1, 0x00FFFFFF), floatArrayOf(0f, 0.70f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(tmp, maskPaint)
        maskPaint.shader = null
        c.restoreToCount(layer)
    }

    /** Aankhon ki roshni, palkein, jabra: sab character ke zoom/sway ke saath hilte hain. */
    private fun drawCharacterFx(c: Canvas, t: Float, u: Float) {
        val cx = charPivotX()
        val cy = charPivotY()
        c.save()
        c.translate(swayX, swayY)
        c.scale(zoom, zoom, cx, cy)

        val active = Brain.active
        val energy = if (active) (0.35f + ampSm * 1.6f).coerceIn(0.35f, 1.4f) else 0.32f
        val eyePulse = 0.58f + 0.42f * (0.5f + 0.5f * sin(t * (if (active) 4.2f else 2.7f)))
        val eyes = floatArrayOf(552f, 459f, 668f, 459f)

        for (i in 0..1) {
            drawEyeGlow(c, sx(eyes[i * 2]), sy(eyes[i * 2 + 1]), 46f * u, 19f * u, eyePulse * (0.8f + ampSm * 0.8f))
        }

        // Aankhon se nikalti laal roshni ki lehren: phailti hui ellipses
        val rippleCount = 3
        val speed = if (active) 0.95f else 0.45f
        for (i in 0..1) {
            val ex = sx(eyes[i * 2])
            val ey = sy(eyes[i * 2 + 1])
            for (k in 0 until rippleCount) {
                val p = (t * speed + k / rippleCount.toFloat() + i * 0.17f) % 1f
                val rx = (10f + p * 78f * (0.8f + ampSm * 0.5f)) * u
                val ry = (4f + p * 30f) * u
                line.color = 0xFFFF2A3E.toInt()
                line.alpha = ((1f - p) * (70f + 120f * energy)).toInt().coerceIn(0, 215)
                line.strokeWidth = (1.1f + (1f - p) * 1.4f) * u
                oval.set(ex - rx, ey - ry, ex + rx, ey + ry)
                c.drawOval(oval, line)
            }
        }

        // Teen lehardar roshni ki kirnen har aankh se bahar ki taraf
        for (i in 0..1) {
            val dir = if (i == 0) -1f else 1f
            val ex = sx(eyes[i * 2])
            val ey = sy(eyes[i * 2 + 1])
            val len = (62f + 150f * energy.coerceAtMost(1f)) * u
            for (b in -1..1) {
                wave.reset()
                var first = true
                var d = 0f
                while (d <= len) {
                    val rel = d / len
                    val spread = b * rel * 14f * u
                    val y = ey + spread + sin(rel * 17f - t * (9f + energy * 6f) + b * 1.3f) * (2.2f + ampSm * 9f) * u * (1f - rel * 0.55f)
                    val x = ex + dir * d
                    if (first) { wave.moveTo(x, y); first = false } else wave.lineTo(x, y)
                    d += 5f * u
                }
                line.shader = LinearGradient(ex, ey, ex + dir * len, ey,
                    0xFFFF2438.toInt(), 0x00FF2438, Shader.TileMode.CLAMP)
                line.alpha = if (b == 0) 235 else 150
                line.strokeWidth = (if (b == 0) 2.6f else 1.5f) * u
                c.drawPath(wave, line)
                line.shader = null
            }
        }

        drawEyeBlink(c, t, u, eyes)
        c.restore()

        // Reactor ke arcs aur orbit zarre
        val orbitCx = sx(608f)
        val orbitCy = sy(445f)
        for (i in 0..3) {
            val phase = t * (0.38f + i * 0.055f) + i * 1.7f
            val radius = (202f + i * 16f + 5f * sin(phase)) * u
            line.color = 0xFFFF2438.toInt()
            line.alpha = (22 + 15 * (0.5f + 0.5f * sin(phase)) + ampSm * 45f).toInt().coerceIn(18, 90)
            line.strokeWidth = (1.0f + ampSm * 1.6f) * u
            oval.set(orbitCx - radius, orbitCy - radius * 0.93f, orbitCx + radius, orbitCy + radius * 0.93f)
            c.drawArc(oval, (t * (18f + i * 7f) + i * 85f) % 360f, 74f + i * 9f, false, line)
        }
        for (i in 0 until 22) {
            val a = t * (0.19f + (i % 4) * 0.035f) + i * (Math.PI.toFloat() * 2f / 22f)
            val rx = (245f + (i % 3) * 9f) * u
            val ry = (205f + (i % 5) * 7f) * u
            val px = orbitCx + cos(a.toDouble()).toFloat() * rx
            val py = orbitCy + sin(a) * ry
            val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * (1.4f + (i % 5) * 0.18f) + i))
            fill.color = 0xFFFF4252.toInt()
            fill.alpha = (42f + 110f * twinkle).toInt().coerceIn(30, 165)
            c.drawCircle(px, py, (1.0f + (i % 3) * 0.55f) * u, fill)
        }
    }

    /** Character ke dono taraf peeche ki taraf awaaz jaisi lehren bahar phailti hain. */
    private fun drawSideWaves(c: Canvas, t: Float, u: Float) {
        val cx = sx(608f)
        val cy = sy(455f)
        val active = Brain.active
        val energy = if (active) (0.5f + ampSm * 1.8f).coerceIn(0.5f, 1.6f) else 0.55f
        c.save()
        c.clipRect(sx(324f), sy(238f), sx(776f), sy(690f))
        if (Build.VERSION.SDK_INT >= 26) c.clipOutRect(sx(778f), sy(392f), sx(960f), sy(630f))
        val rings = 5
        for (side in 0..1) {
            val dir = if (side == 0) -1f else 1f
            for (k in 0 until rings) {
                val p = (t * (if (active) 0.34f else 0.20f) + k / rings.toFloat()) % 1f
                val dist = (178f + p * 112f) * u
                val half = (118f - p * 30f) * u
                wave.reset()
                var first = true
                var yy = -half
                val step = 8f * u
                while (yy <= half) {
                    val q = abs(yy) / half
                    val bend = (1f - q * q) * 20f * u
                    val ripple = sin(yy / u * 0.11f - t * (4.2f + energy * 2.4f) + k) * (3f + ampSm * 12f) * u
                    val x = cx + dir * (dist + bend * 0.5f) + ripple
                    val y = cy + yy
                    if (first) { wave.moveTo(x, y); first = false } else wave.lineTo(x, y)
                    yy += step
                }
                line.color = 0xFFFF2A40.toInt()
                line.alpha = ((1f - p) * (50f + 110f * energy)).toInt().coerceIn(0, 190)
                line.strokeWidth = (1.0f + (1f - p) * 1.6f) * u
                c.drawPath(wave, line)
            }
        }
        c.restore()

        // Neeche reactor ke aas paas teen behti hui sound-energy lines
        for (k in 0..2) {
            wave.reset()
            val yBase = sy(680f + k * 11f)
            var x = sx(330f)
            val end = sx(950f)
            val step = (5.5f * u).coerceAtLeast(2f)
            var first = true
            while (x <= end) {
                val rel = (x - sx(330f)) / (end - sx(330f)).coerceAtLeast(1f)
                val phase = rel * 10.2f + t * (2.3f + k * 0.45f) + k * 1.1f
                val envelope = 0.2f + 0.8f * (1f - abs(rel - 0.5f) * 1.55f).coerceIn(0f, 1f)
                val amplitude = (5.5f + ampSm * 25f + 10f * abs(sin(phase))) * envelope * u
                val y = yBase + sin(phase) * amplitude
                if (first) { wave.moveTo(x, y); first = false } else wave.lineTo(x, y)
                x += step
            }
            line.color = 0xFFFF3548.toInt()
            line.alpha = 72 + k * 22
            line.strokeWidth = (1.35f + k * 0.45f) * u
            c.drawPath(wave, line)
        }
    }

    /** Character panel par neeche utarti halki scan-line. */
    private fun drawScan(c: Canvas, t: Float, u: Float) {
        val top = sy(240f)
        val h = sy(445f)
        val y = top + ((t * 0.16f) % 1f) * h
        val band = 18f * u
        c.save()
        c.clipRect(sx(324f), top, sx(776f), top + h)
        fill.shader = LinearGradient(0f, y - band, 0f, y + band,
            intArrayOf(0x00FF2438, 0x38FF4A5A, 0x00FF2438), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(sx(324f), y - band, sx(776f), y + band, fill)
        fill.shader = null
        c.restore()
    }

    /** Har kuch second baad ek lamha ke liye hologram jaisa glitch. */
    private fun drawGlitch(c: Canvas, image: Bitmap?, t: Float, u: Float) {
        if (image == null || image.isRecycled) return
        val period = 6.5f
        val slot = (t / period).toInt()
        val ph = t - slot * period
        if (ph > 0.16f) return
        val rnd = java.util.Random(slot.toLong() * 7919L)
        val top = sy(250f + rnd.nextInt(300))
        val hh = sy(10f + rnd.nextInt(26))
        val dx = (if (rnd.nextBoolean()) 1 else -1) * (5f + rnd.nextInt(7)) * u
        c.save()
        c.clipRect(sx(400f), top, sx(776f), top + hh)
        c.translate(dx, 0f)
        c.drawBitmap(image, null, dst, paint)
        c.restore()
        fill.color = 0x44FF1E2D
        c.drawRect(sx(400f), top, sx(776f), top + hh, fill)
    }

    // ------------------------------------------------------------------ chalti roshni, menu, status
    private fun runLight(c: Canvas, r: RectF, radius: Float, t: Float, speed: Float, phase: Float, u: Float) {
        borderPath.reset()
        borderPath.addRoundRect(r, radius, radius, Path.Direction.CW)
        pm.setPath(borderPath, false)
        val len = pm.length
        if (len <= 1f) return
        val head = ((t * speed + phase) % 1f) * len
        val tail = len * 0.13f
        val steps = 5
        for (s in 0 until steps) {
            val a = head - tail * (steps - s) / steps
            val b = head - tail * (steps - s - 1) / steps
            seg.reset()
            if (a < 0f) {
                pm.getSegment(len + a, len, seg, true)
                if (b > 0f) pm.getSegment(0f, b, seg, true)
            } else pm.getSegment(a, b, seg, true)
            line.color = 0xFFFF3A4C.toInt()
            line.alpha = 30 + s * 40
            line.strokeWidth = (4.4f - s * 0.3f) * u
            c.drawPath(seg, line)
            line.color = 0xFFFFD0D4.toInt()
            line.alpha = 70 + s * 45
            line.strokeWidth = 1.5f * u
            c.drawPath(seg, line)
        }
    }

    private fun drawBorders(c: Canvas, t: Float, u: Float) {
        val boost = if (Brain.active) 1.6f else 1f
        tmp.set(sx(8f), sy(8f), sx(1528f), sy(112f)); runLight(c, tmp, 26f * u, t, 0.10f * boost, 0.00f, u)
        tmp.set(sx(10f), sy(126f), sx(310f), sy(690f)); runLight(c, tmp, 20f * u, t, 0.12f * boost, 0.30f, u)
        tmp.set(sx(315f), sy(124f), sx(964f), sy(816f)); runLight(c, tmp, 24f * u, t, 0.09f * boost, 0.55f, u)
        tmp.set(sx(970f), sy(130f), sx(1520f), sy(818f)); runLight(c, tmp, 24f * u, t, 0.11f * boost, 0.80f, u)
        tmp.set(sx(10f), sy(698f), sx(310f), sy(820f)); runLight(c, tmp, 18f * u, t, 0.13f * boost, 0.10f, u)
    }

    /** Menu ke "Dashboard" button par chamak ki patti aur "Online" ka hara nishan. */
    private fun drawMenuLife(c: Canvas, t: Float, u: Float) {
        val p = (t * 0.33f) % 1f
        c.save()
        tmp.set(sx(20f), sy(146f), sx(298f), sy(208f))
        clip.reset()
        clip.addRoundRect(tmp, 14f * u, 14f * u, Path.Direction.CW)
        c.clipPath(clip)
        val x = tmp.left + (tmp.width() + 120f * u) * p - 60f * u
        fill.shader = LinearGradient(x - 60f * u, 0f, x + 60f * u, 0f,
            intArrayOf(0x00FFFFFF, 0x4CFFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(tmp, fill)
        fill.shader = null
        c.restore()

        val pulse = 0.5f + 0.5f * sin(t * 2.6f)
        glow.shader = RadialGradient(sx(40f), sy(718f), 13f * u,
            intArrayOf(0xAA2BFF6A.toInt(), 0x002BFF6A), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        glow.alpha = (110 + 140 * pulse).toInt()
        c.drawCircle(sx(40f), sy(718f), 13f * u, glow)
        glow.shader = null
    }

    /** Browser panel ke title ke saath agent ki halat (kya kar raha hai). */
    private fun drawAgentStatus(c: Canvas, t: Float, u: Float) {
        val busy = WebAgent.busy()
        val text = if (busy) WebAgent.status else if (Brain.active) "Agent: sun raha hai" else "Agent: tayyar"
        val x0 = sx(1232f)
        val cy = sy(185f)
        val dot = if (busy) 0xFFFF3A4C.toInt() else 0xFF38E66E.toInt()
        val pulse = 0.55f + 0.45f * sin(t * (if (busy) 7f else 2.2f))
        fill.color = dot
        fill.alpha = (120 + 135 * pulse).toInt().coerceIn(0, 255)
        c.drawCircle(x0, cy, 3.6f * u, fill)
        label.textAlign = Paint.Align.LEFT
        label.textSize = 11.5f * u
        label.color = 0xFFFFC8CE.toInt()
        label.alpha = 235
        var s = text
        val maxW = sx(150f)
        while (s.length > 4 && label.measureText(s) > maxW) s = s.dropLast(2)
        if (s.length < text.length) s = s.trimEnd() + "…"
        c.drawText(s, x0 + 8f * u, cy + 4f * u, label)
        label.textAlign = Paint.Align.CENTER
    }

    private fun drawEyeBlink(c: Canvas, t: Float, u: Float, eyes: FloatArray) {
        if (!Store.b("blink", true)) return
        if (blinkStart < 0f && t >= nextBlink) blinkStart = t
        if (blinkStart < 0f) return
        val progress = ((t - blinkStart) / 0.20f).coerceIn(0f, 1f)
        val amount = if (progress < 0.5f) progress * 2f else (1f - progress) * 2f
        val close = amount.coerceIn(0f, 1f)
        if (close > 0.02f) {
            for (i in 0..1) {
                val cx = sx(eyes[i * 2])
                val cy = sy(eyes[i * 2 + 1])
                val rx = 36f * u
                val ry = (2f + close * 13f) * u
                fill.color = 0xFF151820.toInt()
                fill.alpha = (close * 218f).toInt().coerceIn(0, 218)
                oval.set(cx - rx, cy - ry, cx + rx, cy + ry)
                c.drawRoundRect(oval, ry, ry, fill)
                line.color = 0xFFFF3548.toInt()
                line.alpha = (close * 175f).toInt().coerceIn(0, 175)
                line.strokeWidth = 1.2f * u
                c.drawLine(cx - rx * 0.82f, cy, cx + rx * 0.82f, cy, line)
            }
        }
        if (progress >= 1f) {
            blinkStart = -1f
            nextBlink = t + 2.7f + ((System.nanoTime() % 2300L).toFloat() / 1000f)
        }
    }

    private fun drawEyeGlow(c: Canvas, x: Float, y: Float, rx: Float, ry: Float, pulse: Float) {
        glow.shader = RadialGradient(x, y, rx,
            intArrayOf(0x88FF2238.toInt(), 0x30FF1A2E, 0x00FF0018),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP)
        glow.alpha = (150f * pulse).toInt().coerceIn(70, 235)
        oval.set(x - rx, y - ry, x + rx, y + ry)
        c.drawOval(oval, glow)
        glow.shader = null
    }

    /** Microphone state, speaking label aur PCM-driven jabra. */
    private fun drawVoiceState(c: Canvas, t: Float, u: Float, live: Boolean) {
        val amp = ampSm.coerceIn(0f, 1f)
        val zcr = mouthFrame[1].coerceIn(0f, 1f)
        val active = Brain.active
        val speaking = Store.b("lip", true) && mouthFrame[0] > 0.025f
        val micX = sx(615f)
        val micY = sy(760f)

        // Jabra zinda character ke zoom/sway ke saath chalta hai
        c.save()
        if (live) {
            c.translate(swayX, swayY)
            c.scale(zoom, zoom, charPivotX(), charPivotY())
        }
        jaw.draw(c, sx(610f), sy(572f), u, mouthFrame[0].coerceIn(0f, 1f), zcr, t,
            enabled = Store.b("lip", true) && speaking)
        c.restore()

        val idlePulse = 0.45f + 0.20f * (0.5f + 0.5f * sin(t * 1.8f))
        val pulse = if (active || micPressed) 0.55f + 0.45f * (0.5f + 0.5f * sin(t * 4.2f)) else idlePulse
        for (ring in 0..2) {
            line.color = if (active) 0xFFFF3448.toInt() else 0xFFFF4A55.toInt()
            line.alpha = if (active || micPressed) 100 + ring * 35 else 30 + ring * 13
            line.strokeWidth = (1.0f + ring * 0.35f) * u
            val radius = (58f + ring * 13f + pulse * (4f + ring * 2f)) * u
            c.drawCircle(micX, micY, radius, line)
        }
        if (active) {
            // Mic se bahar phailti hui ripple
            for (k in 0..1) {
                val p = (t * 0.7f + k * 0.5f) % 1f
                line.color = 0xFFFF3448.toInt()
                line.alpha = ((1f - p) * 150f).toInt()
                line.strokeWidth = 1.6f * u
                c.drawCircle(micX, micY, (60f + p * 44f) * u, line)
            }
        }

        val mid = sy(760f)
        val x0 = sx(345f)
        val x1 = sx(945f)
        val count = 58
        for (i in 0 until count) {
            val q = i / (count - 1f)
            val phase = t * 8f + i * 0.56f
            val envelope = (0.18f + 0.82f * (1f - abs(q - 0.5f) * 1.8f)).coerceIn(0.12f, 1f)
            val movement = abs(sin(phase)) * (0.36f + amp * 0.64f)
            val h = (1.4f + movement * (7f + amp * 23f) * envelope) * u
            val x = x0 + (x1 - x0) * q
            line.color = 0xFFFF3448.toInt()
            line.alpha = if (active || speaking) 210 else 100
            line.strokeWidth = (1.5f + (i % 3) * 0.25f) * u
            c.drawLine(x, mid - h, x, mid + h, line)
        }

        if (active || micPressed) {
            label.color = if (speaking) 0xFFFFA0A8.toInt() else 0xFFFF5A66.toInt()
            label.alpha = 235
            label.textSize = 12f * u
            val state = when {
                speaking -> "ULTRON SPEAKING"
                Brain.ready -> "ULTRON LISTENING"
                else -> "CONNECTING TO ULTRON"
            }
            c.drawText(state, micX, sy(674f), label)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val artX = event.x * 1536f / width.coerceAtLeast(1)
        val artY = event.y * 864f / height.coerceAtLeast(1)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                validDown = downX >= 0f && downY >= 0f && downX <= width && downY <= height
                micPressed = validDown && artX in 520f..690f && artY in 690f..850f
                if (micPressed) invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val clickLike = abs(event.x - downX) < 42f * resources.displayMetrics.density &&
                    abs(event.y - downY) < 42f * resources.displayMetrics.density
                if (validDown && clickLike && event.x >= 0f && event.y >= 0f && event.x <= width && event.y <= height) {
                    val hit = hits.firstOrNull { artX >= it.left && artX <= it.right && artY >= it.top && artY <= it.bottom }
                    if (hit != null) onAction(hit.action)
                    else if (artX in 315f..955f && artY in 235f..700f) onAction("chat")
                }
                micPressed = false
                invalidate()
                validDown = false
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                micPressed = false
                invalidate()
                validDown = false
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
