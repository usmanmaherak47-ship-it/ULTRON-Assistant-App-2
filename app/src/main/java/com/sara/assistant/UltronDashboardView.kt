package com.sara.assistant

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * Full-screen ULTRON artboard. Beech mein AIRA hologram: baal mesh-warp se hawa mein behte hain.
 * Chehre par koi feature ya animation nahi.
 */
class UltronDashboardView(
    context: Context,
    private val onAction: (String) -> Unit
) : View(context) {
    companion object {
        @Volatile private var cachedArtwork: Bitmap? = null
        @Volatile private var loadingArtwork = false

        fun releaseCache() {
            cachedArtwork = null
        }
    }

    private var artwork: Bitmap? = cachedArtwork

    init {
        if (artwork == null && !loadingArtwork) {
            loadingArtwork = true
            val appCtx = context.applicationContext
            Thread {
                val bmp = try {
                    BitmapFactory.decodeResource(appCtx.resources, R.drawable.ultron_dashboard)
                } catch (_: Throwable) { null }
                cachedArtwork = bmp
                loadingArtwork = false
                post {
                    artwork = bmp
                    invalidate()
                }
            }.start()
        }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val wave = Path()
    private val borderPath = Path()
    private val seg = Path()
    private val pm = PathMeasure()
    private val dst = RectF()
    private val tmp = RectF()
    private val oval = RectF()
    private val mouthFrame = FloatArray(2)
    private val t0 = System.nanoTime()
    private var downX = 0f
    private var downY = 0f
    private var validDown = false
    private var micPressed = false
    private var ampSm = 0f
    private var statsAt = 0L
    @Volatile private var ramText = ""
    private val version = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "" } catch (_: Throwable) { "" }

    private data class Hit(val left: Float, val top: Float, val right: Float, val bottom: Float, val action: String)

    private var pressedNav = ""

    private data class NavItem(val label: String, val icon: String, val action: String, val active: Boolean = false)

    // 7 spacious main category blocks inside the left sidebar box (no clipping, replaces baked 10-row list).
    private val navItems = listOf(
        NavItem("Dashboard", "home", "home", active = true),
        NavItem("AI & Voice", "mic", "hub_ai"),
        NavItem("Workspace", "grid", "hub_workspace"),
        NavItem("Personalize", "palette", "display"),
        NavItem("Device & Security", "shield", "set_priv"),
        NavItem("Workflow & Studio", "bolt", "tasks"),
        NavItem("Settings", "gear", "settings")
    )

    private fun navRect(idx: Int, out: RectF) {
        val top = 132f + idx * 63.5f
        out.set(sx(24f), sy(top), sx(311f), sy(top + 55f))
    }

    // Coordinates original 1536 x 864 artwork ke hain. Browser panel ke buttons BrowserOverlay sambhalta hai.
    private val hits = listOf(
        Hit(1290f, 26f, 1361f, 92f, "settings"),
        Hit(1366f, 26f, 1435f, 92f, "display"),
        Hit(1442f, 26f, 1512f, 92f, "profile"),
        Hit(630f, 685f, 756f, 805f, "mic"),
        Hit(14f, 600f, 321f, 757f, "diag")
    ) + navItems.mapIndexed { idx, item ->
        val top = 132f + idx * 63.5f
        Hit(18f, top, 316f, top + 55f, item.action)
    }

    private fun sx(x: Float): Float = x * width / 1536f
    private fun sy(y: Float): Float = y * height / 864f
    private fun unit(): Float = minOf(width / 1536f, height / 864f).coerceAtLeast(0.35f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.BLACK)
        val t = (System.nanoTime() - t0) / 1_000_000_000f
        Brain.mouth(mouthFrame)   // awaaz ki taqat: sirf waveform aur zarron ke liye
        val amp = mouthFrame[0].coerceIn(0f, 1f)
        ampSm += (amp - ampSm) * (if (amp > ampSm) 0.5f else 0.14f)
        val live = Store.b("anim", true)
        val u = unit()
        val image = artwork ?: cachedArtwork?.also { artwork = it }
        if (image != null && !image.isRecycled && width > 0 && height > 0) {
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(image, null, dst, paint)
            if (live) drawHair(canvas, image, t, u)
            drawLiveStats(canvas, u)
        } else {
            label.color = Color.WHITE
            label.textSize = (width * 0.06f).coerceAtLeast(24f)
            canvas.drawText("ULTRON", width / 2f, height / 2f, label)
        }

        if (live) {
            drawParticles(canvas, t, u)
            drawBorders(canvas, t, u)
        }
        drawSidebar(canvas, t, u)
        drawServerCard(canvas, t, u)
        drawAgentStatus(canvas, t, u)
        drawVoiceState(canvas, t, u, live)
        val nextMs = if (Brain.active || micPressed || WebAgent.busy()) 33L else 55L
        if (isAttachedToWindow && windowVisibility == VISIBLE && (live || Brain.active || micPressed || WebAgent.busy())) {
            postInvalidateDelayed(nextMs)
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) invalidate()
    }

    override fun onDetachedFromWindow() {
        hair = null
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------------ AIRA hologram
    // Chehra nahi: na aankhein, na honth. Sirf baal hawa mein dheere dheere behte hain.
    private val meshW = 16
    private val meshH = 14
    private val verts = FloatArray((meshW + 1) * (meshH + 1) * 2)
    private val srcRect = android.graphics.Rect(340, 110, 844, 640)
    private var hair: Bitmap? = null

    private fun blob(x: Float, y: Float, cx: Float, cy: Float, rx: Float, ry: Float): Float {
        val dx = (x - cx) / rx
        val dy = (y - cy) / ry
        val d = 1f - dx * dx - dy * dy
        return if (d <= 0f) 0f else d * d * (3f - 2f * d)
    }

    private fun drawHair(c: Canvas, image: Bitmap, t: Float, u: Float) {
        val bx = image.width / 1536f
        val by = image.height / 864f
        val part = hair ?: try {
            val left = (srcRect.left * bx).toInt().coerceIn(0, (image.width - 1).coerceAtLeast(0))
            val top = (srcRect.top * by).toInt().coerceIn(0, (image.height - 1).coerceAtLeast(0))
            val cw = (srcRect.width() * bx).toInt().coerceIn(1, (image.width - left).coerceAtLeast(1))
            val ch = (srcRect.height() * by).toInt().coerceIn(1, (image.height - top).coerceAtLeast(1))
            Bitmap.createBitmap(image, left, top, cw, ch).also { hair = it }
        } catch (_: Throwable) { return }
        var k = 0
        for (j in 0..meshH) {
            val y = srcRect.top + srcRect.height() * j / meshH.toFloat()
            for (i in 0..meshW) {
                val x = srcRect.left + srcRect.width() * i / meshW.toFloat()
                // baal: baayi latein, sar ka upar wala hissa, neeche behti latein
                var w = maxOf(blob(x, y, 535f, 330f, 185f, 235f), blob(x, y, 660f, 170f, 135f, 75f) * 0.6f,
                    blob(x, y, 590f, 500f, 215f, 120f) * 0.8f)
                w *= 1f - blob(x, y, 725f, 260f, 90f, 130f)   // chehra bilkul saakin
                if (i == 0 || j == 0 || i == meshW || j == meshH) w = 0f
                val dx = w * (6.5f * sin(t * 1.25f - y * 0.019f + x * 0.006f) + 2.5f * sin(t * 2.05f - x * 0.027f + y * 0.011f))
                val dy = w * 3.2f * sin(t * 0.95f - x * 0.017f - y * 0.008f)
                verts[k++] = sx(x + dx)
                verts[k++] = sy(y + dy)
            }
        }
        c.drawBitmapMesh(part, meshW, meshH, verts, 0, null, 0, paint)
    }

    /** Hologram ke gird upar uthte cyan zarre; bolte waqt zyada roshan. */
    private fun drawParticles(c: Canvas, t: Float, u: Float) {
        for (i in 0 until 34) {
            val p = (t * (0.035f + (i % 5) * 0.008f) + i * 0.618f) % 1f
            val x = 390f + (i * 137 % 560) + 9f * sin(t * 0.8f + i)
            val y = 650f - p * 500f
            fill.color = 0xFF7FF6FF.toInt()
            fill.alpha = (sin(p * 3.14159f) * (80f + ampSm * 150f)).toInt().coerceIn(0, 230)
            c.drawCircle(sx(x), sy(y), (0.9f + (i % 3) * 0.6f) * u, fill)
        }
    }

    /** Tasveer mein likhe purane version / 64% ki jagah asli values. */
    private fun drawLiveStats(c: Canvas, u: Float) {
        val now = System.currentTimeMillis()
        if (now - statsAt > 5000L) {
            statsAt = now
            val appCtx = context.applicationContext
            Thread {
                val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                if (am != null) {
                    val m = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                    ramText = "${100 - (m.availMem * 100 / m.totalMem.coerceAtLeast(1L))}%"
                }
            }.start()
        }
        pill(c, 789f, 862f, "v$version", u)
        pill(c, 1108f, 1175f, ramText.ifBlank { "--" }, u)
    }

    private fun pill(c: Canvas, l: Float, r: Float, text: String, u: Float) {
        fill.color = 0xFF0B0406.toInt()
        c.drawRect(sx(l), sy(43f), sx(r), sy(70f), fill)
        label.color = Color.WHITE
        label.textSize = 19f * u
        c.drawText(text, sx((l + r) / 2f), sy(63f), label)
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
        tmp.set(sx(14f), sy(10f), sx(1522f), sy(100f)); runLight(c, tmp, 26f * u, t, 0.10f * boost, 0.00f, u)
        tmp.set(sx(14f), sy(120f), sx(321f), sy(590f)); runLight(c, tmp, 20f * u, t, 0.12f * boost, 0.30f, u)
        tmp.set(sx(1038f), sy(118f), sx(1520f), sy(757f)); runLight(c, tmp, 24f * u, t, 0.11f * boost, 0.80f, u)
        tmp.set(sx(14f), sy(600f), sx(321f), sy(757f)); runLight(c, tmp, 18f * u, t, 0.13f * boost, 0.10f, u)
    }

    /** Crisp obsidian-crimson left sidebar with 7 evenly spaced main category blocks (replaces clipped artwork text). */
    private fun drawSidebar(c: Canvas, t: Float, u: Float) {
        // Matte obsidian backing cleanly covers old cramped baked rows inside the sidebar frame.
        tmp.set(sx(18f), sy(124f), sx(317f), sy(586f))
        fill.color = 0xFF0A0608.toInt()
        fill.alpha = 250
        c.drawRoundRect(tmp, 18f * u, 18f * u, fill)
        line.color = 0xFF42151B.toInt()
        line.alpha = 210
        line.strokeWidth = 1.6f * u
        c.drawRoundRect(tmp, 18f * u, 18f * u, line)

        navItems.forEachIndexed { idx, item ->
            navRect(idx, oval)
            val isPressed = pressedNav == item.action
            val rad = 14f * u
            if (item.active) {
                fill.shader = LinearGradient(
                    oval.left, oval.top, oval.right, oval.bottom,
                    0xFFD01628.toInt(), 0xFF8A0E1B.toInt(), Shader.TileMode.CLAMP
                )
                c.drawRoundRect(oval, rad, rad, fill)
                fill.shader = null
                line.color = 0xFFFF6D7A.toInt()
                line.alpha = 220
                line.strokeWidth = 1.6f * u
                c.drawRoundRect(oval, rad, rad, line)
            } else {
                fill.color = if (isPressed) 0xFF2F1217.toInt() else 0xFF141115.toInt()
                fill.alpha = if (isPressed) 250 else 210
                c.drawRoundRect(oval, rad, rad, fill)
                line.color = if (isPressed) 0xFFFF4655.toInt() else 0xFF2D252A.toInt()
                line.alpha = if (isPressed) 220 else 140
                line.strokeWidth = 1.1f * u
                c.drawRoundRect(oval, rad, rad, line)
            }

            // Icon circle
            val icx = oval.left + 26f * u
            val icy = oval.centerY()
            val icColor = if (item.active) Color.WHITE else if (isPressed) 0xFFFF7A85.toInt() else 0xFFE8505E.toInt()
            if (!item.active) {
                fill.color = 0xFF2A1014.toInt()
                fill.alpha = 235
                c.drawCircle(icx, icy, 15.5f * u, fill)
            }
            drawNavIcon(c, item.icon, icx, icy, 8.8f * u, icColor, u)

            // Label (generous room, zero clipping)
            label.textAlign = Paint.Align.LEFT
            label.textSize = if (item.active) 21f * u else 18.5f * u
            label.color = if (item.active) Color.WHITE else 0xFFF2F0F2.toInt()
            label.alpha = 255
            val textX = oval.left + 52f * u
            val textY = icy + (if (item.active) 7f else 6.2f) * u
            c.drawText(item.label, textX, textY, label)

            // Subtle live dot on AI & Voice when active, or right chevron on Dashboard / pressed
            if (item.action == "hub_ai" && Brain.active) {
                val pulse = 0.55f + 0.45f * sin(t * 5f)
                fill.color = 0xFF38E66E.toInt()
                fill.alpha = (160 + 95 * pulse).toInt().coerceIn(0, 255)
                c.drawCircle(oval.right - 18f * u, icy, 4.2f * u, fill)
            } else if (item.active || isPressed) {
                line.color = if (item.active) Color.WHITE else 0xFFFF8892.toInt()
                line.alpha = 230
                line.strokeWidth = 2.2f * u
                val cx = oval.right - 18f * u
                c.drawLine(cx - 4f * u, icy - 5.5f * u, cx + 2.5f * u, icy, line)
                c.drawLine(cx + 2.5f * u, icy, cx - 4f * u, icy + 5.5f * u, line)
            }
            label.textAlign = Paint.Align.CENTER
        }
    }

    /** Replaces legacy bottom-left server badge with live ULTRON Server card (clickable -> Diagnostics). */
    private fun drawServerCard(c: Canvas, t: Float, u: Float) {
        tmp.set(sx(18f), sy(602f), sx(317f), sy(753f))
        val pressed = pressedNav == "diag"
        fill.color = if (pressed) 0xFF220A10.toInt() else 0xFF0A0608.toInt()
        fill.alpha = 252
        c.drawRoundRect(tmp, 18f * u, 18f * u, fill)
        line.color = if (pressed) 0xFFFF4655.toInt() else 0xFF42151B.toInt()
        line.alpha = 220
        line.strokeWidth = 1.6f * u
        c.drawRoundRect(tmp, 18f * u, 18f * u, line)

        val hasAi = try { Llm.hasAnyKey() } catch (_: Throwable) { false }
        val connectedStudios = try { com.sara.assistant.connectors.ConnectionsHub.connectedCount() } catch (_: Throwable) { 0 }
        val livePulse = 0.55f + 0.45f * sin(t * 3.5f)
        val dotColor = if (Brain.active) 0xFF38E66E.toInt() else if (hasAi) 0xFF4ADE80.toInt() else 0xFFFF4655.toInt()

        // Top row: glowing dot + "ULTRON Server" + status pill
        val dotX = tmp.left + 22f * u
        val topY = tmp.top + 32f * u
        fill.color = dotColor
        fill.alpha = (160 + 95 * livePulse).toInt().coerceIn(0, 255)
        c.drawCircle(dotX, topY, 5.5f * u, fill)

        label.textAlign = Paint.Align.LEFT
        label.color = Color.WHITE
        label.alpha = 255
        label.textSize = 20f * u
        c.drawText("ULTRON Server", dotX + 14f * u, topY + 7f * u, label)

        // Subtitle line 1: Engine & Core state
        val engine = try { Llm.activeEngineSummary() } catch (_: Throwable) { "Ready" }
        label.color = if (hasAi) 0xFF4ADE80.toInt() else 0xFFFF8A95.toInt()
        label.textSize = 14.5f * u
        val coreState = if (Brain.active) "AIRA Live • $engine" else if (hasAi) "ONLINE • $engine" else "OFFLINE • Setup AI Key"
        c.drawText(coreState.take(28), tmp.left + 20f * u, tmp.top + 72f * u, label)

        // Divider line
        line.color = 0xFF2B1419.toInt()
        line.alpha = 190
        line.strokeWidth = 1.1f * u
        c.drawLine(tmp.left + 16f * u, tmp.top + 92f * u, tmp.right - 16f * u, tmp.top + 92f * u, line)

        // Bottom metrics row: Studios + Sentinel
        val sentinelTxt = try { Sentinel.mode().shortLabel } catch (_: Throwable) { "Smart" }
        label.color = 0xFFD2C8CC.toInt()
        label.textSize = 14f * u
        c.drawText("Studios: $connectedStudios/5  •  $sentinelTxt", tmp.left + 20f * u, tmp.top + 124f * u, label)

        label.textAlign = Paint.Align.CENTER
    }

    private fun drawNavIcon(c: Canvas, icon: String, cx: Float, cy: Float, r: Float, color: Int, u: Float) {
        line.color = color
        line.alpha = 255
        line.strokeWidth = 2.0f * u
        fill.color = color
        fill.alpha = 255
        when (icon) {
            "home" -> {
                wave.reset()
                wave.moveTo(cx - r, cy + r * 0.1f)
                wave.lineTo(cx, cy - r * 0.9f)
                wave.lineTo(cx + r, cy + r * 0.1f)
                c.drawPath(wave, line)
                c.drawRect(cx - r * 0.58f, cy + r * 0.05f, cx + r * 0.58f, cy + r * 0.85f, line)
            }
            "mic" -> {
                c.drawRoundRect(cx - r * 0.36f, cy - r * 0.88f, cx + r * 0.36f, cy + r * 0.18f, r * 0.36f, r * 0.36f, line)
                c.drawArc(cx - r * 0.72f, cy - r * 0.3f, cx + r * 0.72f, cy + r * 0.62f, 0f, 180f, false, line)
                c.drawLine(cx, cy + r * 0.62f, cx, cy + r * 0.92f, line)
            }
            "grid" -> {
                val g = r * 0.22f
                val s = r * 0.72f
                c.drawRect(cx - s, cy - s, cx - g, cy - g, line)
                c.drawRect(cx + g, cy - s, cx + s, cy - g, line)
                c.drawRect(cx - s, cy + g, cx - g, cy + s, line)
                c.drawRect(cx + g, cy + g, cx + s, cy + s, line)
            }
            "palette" -> {
                c.drawCircle(cx, cy, r * 0.82f, line)
                c.drawCircle(cx - r * 0.3f, cy - r * 0.2f, r * 0.14f, fill)
                c.drawCircle(cx + r * 0.25f, cy - r * 0.25f, r * 0.14f, fill)
                c.drawCircle(cx - r * 0.1f, cy + r * 0.32f, r * 0.14f, fill)
            }
            "shield" -> {
                wave.reset()
                wave.moveTo(cx, cy - r * 0.92f)
                wave.lineTo(cx + r * 0.76f, cy - r * 0.55f)
                wave.lineTo(cx + r * 0.66f, cy + r * 0.22f)
                wave.lineTo(cx, cy + r * 0.92f)
                wave.lineTo(cx - r * 0.66f, cy + r * 0.22f)
                wave.lineTo(cx - r * 0.76f, cy - r * 0.55f)
                wave.close()
                c.drawPath(wave, line)
            }
            "bolt" -> {
                wave.reset()
                wave.moveTo(cx + r * 0.18f, cy - r * 0.92f)
                wave.lineTo(cx - r * 0.52f, cy + r * 0.08f)
                wave.lineTo(cx + r * 0.08f, cy + r * 0.08f)
                wave.lineTo(cx - r * 0.18f, cy + r * 0.92f)
                wave.lineTo(cx + r * 0.52f, cy - r * 0.08f)
                wave.lineTo(cx - r * 0.08f, cy - r * 0.08f)
                wave.close()
                c.drawPath(wave, line)
            }
            else -> {
                c.drawCircle(cx, cy, r * 0.45f, line)
                for (a in 0 until 8) {
                    val ang = a * (Math.PI / 4.0)
                    val x1 = cx + (r * 0.68f * kotlin.math.cos(ang)).toFloat()
                    val y1 = cy + (r * 0.68f * sin(ang)).toFloat()
                    val x2 = cx + (r * 0.92f * kotlin.math.cos(ang)).toFloat()
                    val y2 = cy + (r * 0.92f * sin(ang)).toFloat()
                    c.drawLine(x1, y1, x2, y2, line)
                }
            }
        }
    }

    /** Browser panel ke title ke saath agent ki halat (kya kar raha hai). */
    private fun drawAgentStatus(c: Canvas, t: Float, u: Float) {
        val busy = WebAgent.busy()
        val text = if (busy) WebAgent.status else if (Brain.active) "Agent: sun raha hai" else "Agent: tayyar"
        val x0 = sx(1128f)
        val cy = sy(182f)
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

    /** Microphone state, speaking label aur PCM-driven jabra. */
    private fun drawVoiceState(c: Canvas, t: Float, u: Float, live: Boolean) {
        val amp = ampSm.coerceIn(0f, 1f)
        val zcr = mouthFrame[1].coerceIn(0f, 1f)
        val active = Brain.active
        val speaking = Store.b("lip", true) && mouthFrame[0] > 0.025f
        val micX = sx(693f)
        val micY = sy(742f)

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

        val mid = sy(748f)
        val x0 = sx(350f)
        val x1 = sx(1030f)
        val count = 70
        for (i in 0 until count) {
            val q = i / (count - 1f)
            val phase = t * 8f + i * 0.56f
            val envelope = (0.18f + 0.82f * (1f - abs(q - 0.5f) * 1.8f)).coerceIn(0.12f, 1f)
            val movement = abs(sin(phase)) * (0.36f + amp * 0.64f)
            val h = (1.4f + movement * (7f + amp * 23f) * envelope) * u
            val x = x0 + (x1 - x0) * q
            if (abs(x - micX) < sx(68f)) continue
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
                speaking -> "AIRA SPEAKING"
                Brain.ready -> "AIRA LISTENING"
                else -> "CONNECTING TO AIRA"
            }
            c.drawText(state, micX, sy(668f), label)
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
                micPressed = validDown && artX in 630f..756f && artY in 685f..805f
                pressedNav = if (validDown) {
                    hits.firstOrNull { it.action != "mic" && artX >= it.left && artX <= it.right && artY >= it.top && artY <= it.bottom }?.action.orEmpty()
                } else ""
                if (micPressed || pressedNav.isNotEmpty()) invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val clickLike = abs(event.x - downX) < 42f * resources.displayMetrics.density &&
                    abs(event.y - downY) < 42f * resources.displayMetrics.density
                if (validDown && clickLike && event.x >= 0f && event.y >= 0f && event.x <= width && event.y <= height) {
                    val hit = hits.firstOrNull { artX >= it.left && artX <= it.right && artY >= it.top && artY <= it.bottom }
                    if (hit != null) onAction(hit.action)
                    else if (artX in 340f..840f && artY in 110f..640f) onAction("chat")
                }
                micPressed = false
                pressedNav = ""
                invalidate()
                validDown = false
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                micPressed = false
                pressedNav = ""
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
