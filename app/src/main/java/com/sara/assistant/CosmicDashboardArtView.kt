package com.sara.assistant

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.connectors.ConnectionsHub
import com.sara.assistant.connectors.WebSessionChecker
import org.json.JSONArray
import org.json.JSONObject
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 100% faithful Cosmic Blue ULTRON Dashboard rendering R.drawable.ultron_dashboard_blue
 * on a 1536x864 normalized artboard with:
 * - Fluid water-like mesh wave animation on AIRA's glowing hair, drapery, and pedestal rings (face & cards anchored still)
 * - Live Top Status Pills (Online/Offline, vVersion, Gemini/OpenRouter, Battery %)
 * - Live Left Sidebar (7 navigation links + Working count + CPU/RAM/Battery gauges + ULTRON Server card)
 * - Interactive "Ready to help you" card (Plan Tasks, Execute, Report) & glowing Mic Orb + audio waveform
 * - Traveling cyan cosmic edge highlights and floating cyan/gold stardust
 */
@SuppressLint("ViewConstructor")
class CosmicDashboardArtView(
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
                    BitmapFactory.decodeResource(appCtx.resources, R.drawable.ultron_dashboard_blue)
                } catch (_: Throwable) { null }
                if (bmp != null) cachedArtwork = bmp
                loadingArtwork = false
                post {
                    artwork = bmp ?: cachedArtwork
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
        typeface = Typeface.DEFAULT_BOLD
    }
    private val borderPath = Path()
    private val seg = Path()
    private val pm = PathMeasure()
    private val dst = RectF()
    private val tmp = RectF()
    private val mouthFrame = FloatArray(2)
    private val t0 = System.nanoTime()
    private var downX = 0f
    private var downY = 0f
    private var validDown = false
    private var micPressed = false
    private var pressedId = ""
    private var ampSm = 0f
    private var statsAt = 0L

    @Volatile private var ramPct = 52
    @Volatile private var cpuPct = 36
    @Volatile private var batPct = 75
    @Volatile private var isOnline = true

    private val version = Updater.currentVersion(context)

    private data class Hit(val l: Float, val t: Float, val r: Float, val b: Float, val action: String, val highlight: Boolean = true)

    // Coordinates on normalized 1536 x 864 canvas matching Dashboard_final_535d783f.webp
    private val hits = listOf(
        // Top header logo, AIRA badge, 4 status pills, 3 right icon buttons
        Hit(14f, 12f, 430f, 106f, "home", false),
        Hit(450f, 30f, 570f, 86f, "hub_ai", true),
        Hit(596f, 32f, 734f, 84f, "diag", true),
        Hit(746f, 32f, 888f, 84f, "about", true),
        Hit(902f, 32f, 1044f, 84f, "set_ai", true),
        Hit(1056f, 32f, 1196f, 84f, "diag", true),
        Hit(1292f, 20f, 1364f, 94f, "settings", true),
        Hit(1370f, 20f, 1442f, 94f, "set_look", true),
        Hit(1446f, 20f, 1520f, 94f, "profile", true),

        // Left sidebar 7 nav links
        Hit(20f, 136f, 304f, 196f, "home", true),
        Hit(20f, 198f, 304f, 253f, "hub_ai", true),
        Hit(20f, 255f, 304f, 311f, "hub_workspace", true),
        Hit(20f, 313f, 304f, 369f, "connections", true),
        Hit(20f, 371f, 304f, 427f, "set_phone", true),
        Hit(20f, 429f, 304f, 485f, "sites", true),
        Hit(20f, 487f, 304f, 545f, "settings", true),

        // Bottom-left ULTRON Server card
        Hit(18f, 676f, 308f, 834f, "diag", true),

        // Center "Ready to help you" 3 action rows
        Hit(860f, 428f, 1038f, 474f, "agent", true),
        Hit(860f, 475f, 1038f, 518f, "tasks", true),
        Hit(860f, 519f, 1038f, 574f, "activity", true),

        // Center glowing Mic Orb
        Hit(624f, 718f, 754f, 836f, "mic", false)
    )

    private fun sx(x: Float): Float = x * width / 1536f
    private fun sy(y: Float): Float = y * height / 864f
    private fun unit(): Float = minOf(width / 1536f, height / 864f).coerceAtLeast(0.35f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(0xFF030B22.toInt())
        val speedMul = AiVoiceStore.speedMultiplier(AiVoiceStore.animSpeed())
        val t = ((System.nanoTime() - t0) / 1_000_000_000f) * speedMul

        Brain.mouth(mouthFrame)
        val amp = mouthFrame[0].coerceIn(0f, 1f)
        ampSm += (amp - ampSm) * (if (amp > ampSm) 0.5f else 0.14f)
        val live = Store.b("anim", true)
        val u = unit()

        refreshSystemStats()

        val image = artwork ?: cachedArtwork?.also { artwork = it }
        if (image != null && !image.isRecycled && width > 0 && height > 0) {
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(image, null, dst, paint)
            if (live) drawWaterHairMesh(canvas, image, t)
            drawLiveTopAndSidebarData(canvas, t, u)
        } else {
            label.color = Color.WHITE
            label.textSize = (width * 0.05f).coerceAtLeast(24f)
            canvas.drawText("ULTRON", width / 2f, height / 2f, label)
        }

        if (live) {
            drawParticles(canvas, t, u)
            drawBorders(canvas, t, u)
        }
        drawInteractionFeedback(canvas, t, u)
        drawVoiceAndWave(canvas, t, u)

        val nextMs = if (Brain.active || micPressed || WebAgent.busy() || ampSm > 0.02f) 33L else 50L
        if (isAttachedToWindow && windowVisibility == VISIBLE && (live || Brain.active || micPressed || WebAgent.busy())) {
            postInvalidateDelayed(nextMs)
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) invalidate()
    }

    override fun onDetachedFromWindow() {
        centerPatch = null
        super.onDetachedFromWindow()
    }

    private fun refreshSystemStats() {
        val now = System.currentTimeMillis()
        if (now - statsAt < 4000L) return
        statsAt = now
        val appCtx = context.applicationContext
        Thread {
            try {
                val bm = appCtx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val bDirect = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                batPct = if (bDirect in 0..100) bDirect else {
                    val i = appCtx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                    val sc = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                    if (lvl >= 0 && sc > 0) (lvl * 100 / sc).coerceIn(0, 100) else batPct
                }
            } catch (_: Throwable) { }

            try {
                val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                if (am != null) {
                    val m = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                    ramPct = (100 - (m.availMem * 100 / m.totalMem.coerceAtLeast(1L))).toInt().coerceIn(5, 99)
                }
            } catch (_: Throwable) { }

            try {
                cpuPct = RandomAccessFile("/proc/loadavg", "r").use { raf ->
                    val first = raf.readLine().orEmpty().trim().split(Regex("\\s+")).firstOrNull()?.toDoubleOrNull() ?: 0.35
                    val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                    ((first / cores) * 100.0).toInt().coerceIn(8, 96)
                }
            } catch (_: Throwable) {
                val used = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()).coerceAtLeast(1L)
                val max = Runtime.getRuntime().maxMemory().coerceAtLeast(1L)
                cpuPct = ((used * 100L) / max).toInt().coerceIn(12, 85)
            }

            try {
                val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val net = cm?.activeNetwork
                val caps = if (net != null) cm.getNetworkCapabilities(net) else null
                isOnline = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            } catch (_: Throwable) {
                isOnline = true
            }
        }.start()
    }

    // ─── Water-like Flowing Hair & Drapery Mesh (Face & Floating Card Anchored Still) ───────

    private val meshW = 24
    private val meshH = 20
    private val verts = FloatArray((meshW + 1) * (meshH + 1) * 2)
    private val hairRect = Rect(336, 128, 956, 718)
    private var centerPatch: Bitmap? = null

    private fun blob(x: Float, y: Float, cx: Float, cy: Float, rx: Float, ry: Float): Float {
        val dx = (x - cx) / rx
        val dy = (y - cy) / ry
        val d = 1f - dx * dx - dy * dy
        return if (d <= 0f) 0f else d * d * (3f - 2f * d)
    }

    private fun drawWaterHairMesh(c: Canvas, image: Bitmap, t: Float) {
        val bx = image.width / 1536f
        val by = image.height / 864f
        val patch = centerPatch ?: try {
            val left = (hairRect.left * bx).toInt().coerceIn(0, (image.width - 1).coerceAtLeast(0))
            val top = (hairRect.top * by).toInt().coerceIn(0, (image.height - 1).coerceAtLeast(0))
            val cw = (hairRect.width() * bx).toInt().coerceIn(1, (image.width - left).coerceAtLeast(1))
            val ch = (hairRect.height() * by).toInt().coerceIn(1, (image.height - top).coerceAtLeast(1))
            Bitmap.createBitmap(image, left, top, cw, ch).also { centerPatch = it }
        } catch (_: Throwable) { return }

        var k = 0
        val voiceBoost = 1f + ampSm * 0.45f
        for (j in 0..meshH) {
            val y = hairRect.top + hairRect.height() * j / meshH.toFloat()
            for (i in 0..meshW) {
                val x = hairRect.left + hairRect.width() * i / meshW.toFloat()

                // Flowing hair strands (left cascade, upper crown, lower flowing ribbons) + water pedestal ripple
                val wHair = maxOf(
                    blob(x, y, 520f, 330f, 180f, 210f),
                    blob(x, y, 650f, 185f, 125f, 70f) * 0.7f,
                    blob(x, y, 585f, 525f, 220f, 130f) * 0.85f
                )
                val wPedestal = blob(x, y, 645f, 678f, 240f, 40f) * 0.48f
                var w = maxOf(wHair, wPedestal)

                // Keep faceless luminous head & "Ready to help you" floating card 100% still and unwarped
                w *= 1f - blob(x, y, 725f, 286f, 94f, 128f)
                w *= 1f - blob(x, y, 918f, 456f, 118f, 150f)
                if (i == 0 || j == 0 || i == meshW || j == meshH) w = 0f

                // Multi-harmonic fluid wave ("pani ki tarah lehar")
                val wave1 = sin(t * 1.45f - y * 0.022f + x * 0.008f)
                val wave2 = cos(t * 2.35f - x * 0.026f + y * 0.014f)
                val dx = w * (7.2f * wave1 + 3.0f * wave2) * voiceBoost
                val dy = w * (3.4f * sin(t * 1.15f - x * 0.018f - y * 0.011f) + 1.4f * wave2) * voiceBoost

                verts[k++] = sx(x + dx)
                verts[k++] = sy(y + dy)
            }
        }
        c.drawBitmapMesh(patch, meshW, meshH, verts, 0, null, 0, paint)
    }

    // ─── Live Data Overlays Matching Cosmic Blue Glass Aesthetic ─────────────

    private fun drawLiveTopAndSidebarData(c: Canvas, t: Float, u: Float) {
        // 1. Top Bar Pill Values (Online/Offline, App Version, AI Engine, Live Battery)
        if (!isOnline) {
            // Paint offline indicator cleanly over "Online"
            fill.color = 0xFF0A1D4B.toInt()
            c.drawRoundRect(sx(604f), sy(40f), sx(724f), sy(75f), 14f * u, 14f * u, fill)
            fill.color = 0xFFFF4D62.toInt()
            c.drawCircle(sx(626f), sy(58f), 5.5f * u, fill)
            label.color = 0xFFFFB4BE.toInt()
            label.textSize = 15.5f * u
            c.drawText("Offline", sx(676f), sy(64f), label)
        }

        // App Version pill (replaces baked v1.0.15.5)
        drawCosmicPillPatch(c, 752f, 39f, 882f, 76f, u)
        fill.color = 0xFF4CE8FF.toInt()
        c.drawCircle(sx(772f), sy(58f), 4f * u, fill)
        label.color = Color.WHITE
        label.textSize = 14.5f * u
        c.drawText("v$version".take(10), sx(826f), sy(63f), label)

        // Engine pill (Gemini / OpenRouter / Auto)
        val engineName = try { Llm.activeEngineSummary().take(10) } catch (_: Throwable) { "Gemini" }
        val hasKey = try { Llm.hasAnyKey() } catch (_: Throwable) { false }
        drawCosmicPillPatch(c, 908f, 39f, 1036f, 76f, u)
        fill.color = if (hasKey) 0xFF42A8FF.toInt() else 0xFFFF5266.toInt()
        c.drawCircle(sx(928f), sy(58f), 4.5f * u, fill)
        label.color = Color.WHITE
        label.textSize = 14.5f * u
        c.drawText(engineName, sx(982f), sy(63f), label)

        // Top Battery pill (replaces baked 67%)
        drawCosmicPillPatch(c, 1062f, 39f, 1184f, 76f, u)
        fill.color = 0xFF2EE676.toInt()
        c.drawCircle(sx(1086f), sy(58f), 5f * u, fill)
        label.color = Color.WHITE
        label.textSize = 15f * u
        c.drawText("$batPct%", sx(1138f), sy(63f), label)

        // 2. Sidebar Live Stats Row ("All Functions 33 • Working X • New 12")
        val workingCount = 16 + listOf(
            hasKey,
            SaraAccessibilityService.inst != null,
            WakeWordEngine.isEnabled(),
            Store.b("memory", true),
            Store.b("phone", true)
        ).count { it }
        drawCosmicBoxPatch(c, 22f, 558f, 302f, 588f, 10f * u, 0xFF0A1D4B.toInt(), 0x554FA8FF)
        label.textSize = 11.5f * u
        label.color = 0xFFDCEBFF.toInt()
        c.drawText("All Functions  33   •   Working  $workingCount   •   New  12", sx(162f), sy(578f), label)

        // 3. Live CPU / RAM / Battery Mini Gauges (replaces baked 42% / 58% / 67%)
        drawMiniMeter(c, 21f, 597f, 108f, 665f, "CPU", cpuPct, 0xFF42A8FF.toInt(), u)
        drawMiniMeter(c, 115f, 597f, 203f, 665f, "RAM", ramPct, 0xFF8C7AFF.toInt(), u)
        drawMiniMeter(c, 210f, 597f, 302f, 665f, "Battery", batPct, 0xFF2EE676.toInt(), u)

        // 4. Bottom-Left ULTRON Server Card (cleanly replaces "Mehar Jarvis Server", keeps cute robot!)
        val connectedStudios = try { ConnectionsHub.connectedCount() } catch (_: Throwable) { 0 }
        tmp.set(sx(24f), sy(684f), sx(212f), sy(822f))
        fill.shader = LinearGradient(
            tmp.left, tmp.top, tmp.left, tmp.bottom,
            0xFF0D2861.toInt(), 0xFF07163B.toInt(), Shader.TileMode.CLAMP
        )
        c.drawRoundRect(tmp, 12f * u, 12f * u, fill)
        fill.shader = null

        val livePulse = 0.55f + 0.45f * sin(t * 3.5f)
        fill.color = if (Brain.active || hasKey) 0xFF2EE676.toInt() else 0xFFFF5266.toInt()
        fill.alpha = (165 + 90 * livePulse).toInt().coerceIn(0, 255)
        c.drawCircle(sx(40f), sy(712f), 5.5f * u, fill)
        fill.alpha = 255

        label.textAlign = Paint.Align.LEFT
        label.color = if (Brain.active || hasKey) 0xFF4ADE80.toInt() else 0xFFFF8E9B.toInt()
        label.textSize = 14.5f * u
        c.drawText(if (Brain.active) "AIRA Live" else if (hasKey) "Connected" else "Setup Key", sx(54f), sy(718f), label)

        label.color = Color.WHITE
        label.textSize = 17.5f * u
        c.drawText("ULTRON Server", sx(34f), sy(756f), label)

        label.color = 0xFF9AC8FF.toInt()
        label.textSize = 13.5f * u
        c.drawText("Online • $connectedStudios/5", sx(34f), sy(792f), label)
        label.textAlign = Paint.Align.CENTER

        // Subtle live indicator on "Ready to help you" when Brain is listening
        if (Brain.active) {
            tmp.set(sx(906f), sy(356f), sx(1024f), sy(388f))
            fill.color = 0xFFF2F7FF.toInt()
            c.drawRoundRect(tmp, 8f * u, 8f * u, fill)
            label.color = 0xFF0F4EC8.toInt()
            label.textSize = 13.5f * u
            c.drawText("AIRA Listening", sx(965f), sy(377f), label)
        }
    }

    private fun drawCosmicPillPatch(c: Canvas, l: Float, t: Float, r: Float, b: Float, u: Float) {
        tmp.set(sx(l), sy(t), sx(r), sy(b))
        fill.shader = LinearGradient(
            tmp.left, tmp.top, tmp.left, tmp.bottom,
            0xFF0E2C6D.toInt(), 0xFF071A46.toInt(), Shader.TileMode.CLAMP
        )
        c.drawRoundRect(tmp, 18f * u, 18f * u, fill)
        fill.shader = null
        line.color = 0x8856BAFF.toInt()
        line.strokeWidth = 1.2f * u
        c.drawRoundRect(tmp, 18f * u, 18f * u, line)
    }

    private fun drawCosmicBoxPatch(c: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float, col: Int, stroke: Int) {
        tmp.set(sx(l), sy(t), sx(r), sy(b))
        fill.color = col
        c.drawRoundRect(tmp, rad, rad, fill)
        line.color = stroke
        line.strokeWidth = 1f
        c.drawRoundRect(tmp, rad, rad, line)
    }

    private fun drawMiniMeter(
        c: Canvas, l: Float, t: Float, r: Float, b: Float,
        title: String, pct: Int, barColor: Int, u: Float
    ) {
        tmp.set(sx(l), sy(t), sx(r), sy(b))
        fill.shader = LinearGradient(
            tmp.left, tmp.top, tmp.left, tmp.bottom,
            0xFF0D2762.toInt(), 0xFF071840.toInt(), Shader.TileMode.CLAMP
        )
        c.drawRoundRect(tmp, 10f * u, 10f * u, fill)
        fill.shader = null
        line.color = 0x664FA8FF.toInt()
        line.strokeWidth = 1f * u
        c.drawRoundRect(tmp, 10f * u, 10f * u, line)

        label.textAlign = Paint.Align.LEFT
        label.color = 0xFF9AC8FF.toInt()
        label.textSize = 10f * u
        c.drawText(title, sx(l + 10f), sy(t + 20f), label)

        label.color = Color.WHITE
        label.textSize = 13.5f * u
        c.drawText("$pct%", sx(l + 10f), sy(t + 39f), label)
        label.textAlign = Paint.Align.CENTER

        val barL = sx(l + 10f)
        val barR = sx(r - 10f)
        val barT = sy(t + 47f)
        val barB = sy(t + 54f)
        tmp.set(barL, barT, barR, barB)
        fill.color = 0x33FFFFFF
        c.drawRoundRect(tmp, 3f * u, 3f * u, fill)
        tmp.right = barL + (barR - barL) * (pct.coerceIn(4, 100) / 100f)
        fill.color = barColor
        c.drawRoundRect(tmp, 3f * u, 3f * u, fill)
    }

    // ─── Particles, Traveling Light Borders, Interactive Glow, Voice Wave ──

    private fun drawParticles(c: Canvas, t: Float, u: Float) {
        for (i in 0 until 32) {
            val p = (t * (0.045f + (i % 5) * 0.009f) + i * 0.618f) % 1f
            val x = 355f + (i * 149 % 580) + 10f * sin(t * 0.85f + i)
            val y = 695f - p * 545f
            fill.color = if (i % 4 == 0) 0xFFFFC16B.toInt() else 0xFF7AF2FF.toInt()
            fill.alpha = (sin(p * 3.14159f) * (85f + ampSm * 155f)).toInt().coerceIn(0, 235)
            c.drawCircle(sx(x), sy(y), (1.1f + (i % 3) * 0.65f) * u, fill)
        }
        fill.alpha = 255
    }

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
            line.color = 0xFF42C8FF.toInt()
            line.alpha = 30 + s * 40
            line.strokeWidth = (4.2f - s * 0.3f) * u
            c.drawPath(seg, line)
            line.color = 0xFFE0FAFF.toInt()
            line.alpha = 65 + s * 45
            line.strokeWidth = 1.4f * u
            c.drawPath(seg, line)
        }
        line.alpha = 255
    }

    private fun drawBorders(c: Canvas, t: Float, u: Float) {
        val boost = if (Brain.active) 1.55f else 1f
        tmp.set(sx(14f), sy(12f), sx(1208f), sy(106f)); runLight(c, tmp, 44f * u, t, 0.09f * boost, 0.00f, u)
        tmp.set(sx(12f), sy(122f), sx(314f), sy(840f)); runLight(c, tmp, 22f * u, t, 0.11f * boost, 0.28f, u)
        tmp.set(sx(325f), sy(122f), sx(1052f), sy(840f)); runLight(c, tmp, 22f * u, t, 0.10f * boost, 0.55f, u)
        tmp.set(sx(1064f), sy(122f), sx(1524f), sy(840f)); runLight(c, tmp, 22f * u, t, 0.11f * boost, 0.80f, u)
    }

    private fun drawInteractionFeedback(c: Canvas, t: Float, u: Float) {
        // Active voice green dot on AI & Voice sidebar item
        if (Brain.active) {
            val pulse = 0.55f + 0.45f * sin(t * 5f)
            fill.color = 0xFF2EE676.toInt()
            fill.alpha = (165 + 90 * pulse).toInt().coerceIn(0, 255)
            c.drawCircle(sx(286f), sy(226f), 5.5f * u, fill)
            fill.alpha = 255
        }
        // Pressed touch glow over clicked item
        if (pressedId.isNotEmpty()) {
            val h = hits.firstOrNull { it.action == pressedId && it.highlight }
            if (h != null) {
                tmp.set(sx(h.l), sy(h.t), sx(h.r), sy(h.b))
                fill.color = 0x4442C8FF
                c.drawRoundRect(tmp, 14f * u, 14f * u, fill)
                line.color = 0xCC70EFFF.toInt()
                line.strokeWidth = 2f * u
                c.drawRoundRect(tmp, 14f * u, 14f * u, line)
            }
        }
    }

    private fun drawVoiceAndWave(c: Canvas, t: Float, u: Float) {
        val amp = ampSm.coerceIn(0f, 1f)
        val active = Brain.active
        val speaking = Store.b("lip", true) && mouthFrame[0] > 0.025f
        val micX = sx(688f)
        val micY = sy(776f)

        val idlePulse = 0.45f + 0.20f * (0.5f + 0.5f * sin(t * 1.8f))
        val pulse = if (active || micPressed) 0.55f + 0.45f * (0.5f + 0.5f * sin(t * 4.2f)) else idlePulse
        for (ring in 0..2) {
            line.color = if (active) 0xFF38E66E.toInt() else 0xFF56BAFF.toInt()
            line.alpha = if (active || micPressed) 115 + ring * 38 else 40 + ring * 15
            line.strokeWidth = (1.2f + ring * 0.4f) * u
            val radius = (52f + ring * 12f + pulse * (4f + ring * 2f)) * u
            c.drawCircle(micX, micY, radius, line)
        }
        if (active) {
            for (k in 0..1) {
                val p = (t * 0.72f + k * 0.5f) % 1f
                line.color = 0xFF42F59B.toInt()
                line.alpha = ((1f - p) * 165f).toInt().coerceIn(0, 255)
                line.strokeWidth = 1.8f * u
                c.drawCircle(micX, micY, (55f + p * 46f) * u, line)
            }
        }

        // Dynamic live waveform flanking the glowing Mic Orb
        if (active || amp > 0.02f) {
            val mid = sy(778f)
            val x0 = sx(356f)
            val x1 = sx(1020f)
            val count = 66
            for (i in 0 until count) {
                val q = i / (count - 1f)
                val x = x0 + (x1 - x0) * q
                if (abs(x - micX) < sx(68f)) continue
                val phase = t * 8.5f + i * 0.54f
                val env = (0.20f + 0.80f * (1f - abs(q - 0.5f) * 1.85f)).coerceIn(0.12f, 1f)
                val movement = abs(sin(phase)) * (0.38f + amp * 0.62f)
                val h = (2.2f + movement * (9f + amp * 26f) * env) * u
                line.color = if (speaking) 0xFF66EEFF.toInt() else 0xFF38E66E.toInt()
                line.alpha = 225
                line.strokeWidth = 2.0f * u
                c.drawLine(x, mid - h, x, mid + h, line)
            }
        }
        line.alpha = 255

        if (active || micPressed) {
            label.color = if (speaking) 0xFF8FF4FF.toInt() else 0xFF4ADE80.toInt()
            label.textSize = 13f * u
            val state = when {
                speaking -> "AIRA SPEAKING"
                Brain.ready -> "AIRA LISTENING"
                else -> "CONNECTING TO AIRA"
            }
            c.drawText(state, micX, sy(705f), label)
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
                micPressed = validDown && artX in 624f..754f && artY in 718f..836f
                pressedId = if (validDown) {
                    hits.firstOrNull { artX >= it.l && artX <= it.r && artY >= it.t && artY <= it.b }?.action.orEmpty()
                } else ""
                if (micPressed || pressedId.isNotEmpty()) invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val clickLike = abs(event.x - downX) < 42f * resources.displayMetrics.density &&
                    abs(event.y - downY) < 42f * resources.displayMetrics.density
                if (validDown && clickLike && event.x >= 0f && event.y >= 0f && event.x <= width && event.y <= height) {
                    val hit = hits.firstOrNull { artX >= it.l && artX <= it.r && artY >= it.t && artY <= it.b }
                    if (hit != null) onAction(hit.action)
                    else if (artX in 340f..830f && artY in 135f..680f) onAction("chat")
                }
                micPressed = false
                pressedId = ""
                invalidate()
                validDown = false
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                micPressed = false
                pressedId = ""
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

/**
 * Interactive Web Browser overlay aligned precisely onto the right Frost-White panel
 * of R.drawable.ultron_dashboard_blue (1536x864 normalized artboard).
 */
@SuppressLint("ViewConstructor")
class CosmicBrowserOverlay(private val act: Context) : FrameLayout(act) {
    private val dn = resources.displayMetrics.density
    private fun dp(v: Float) = (v * dn).toInt()
    private var web: WebView? = WebAgent.web
    private val placeholder = TextView(act)
    private val statusLabel = TextView(act)
    private val urlBox = EditText(act)
    private val prog = View(act)
    private val spots = LinkedHashMap<String, TextView>()
    private val labels = HashMap<String, String>()
    private var expanded = false
    private val virtualZoom = 2.1f

    private val progCb: (Int) -> Unit = { p -> post { setProgress(p) } }
    private val urlCb: (String) -> Unit = { u -> post { if (!urlBox.hasFocus()) urlBox.setText(u) } }
    private val needWebCb: (String) -> Unit = { u -> post { ensureWeb().loadUrl(u) } }

    private fun ensureWeb(): WebView {
        val existing = web
        if (existing != null) {
            if (existing.parent !== this) {
                (existing.parent as? ViewGroup)?.removeView(existing)
                addView(existing, 0, LayoutParams(10, 10))
            }
            placeholder.visibility = View.GONE
            existing.visibility = View.VISIBLE
            relayout()
            return existing
        }
        val created = WebAgent.ensure(act)
        web = created
        (created.parent as? ViewGroup)?.removeView(created)
        addView(created, 0, LayoutParams(10, 10))
        placeholder.visibility = View.GONE
        created.visibility = View.VISIBLE
        relayout()
        return created
    }

    private fun hot(id: String, label: String, click: () -> Unit) {
        val t = TextView(act).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            isClickable = true
            contentDescription = label
            setOnClickListener { click() }
        }
        spots[id] = t
        labels[id] = label
        addView(t, LayoutParams(10, 10))
    }

    private fun pressBg(): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply {
            setColor(0x441A6BFF)
            cornerRadius = dp(9f).toFloat()
        })
        addState(intArrayOf(), ColorDrawable(0))
    }

    private fun fullBtnBg(): GradientDrawable = GradientDrawable().apply {
        setColor(0xFF1A6BFF.toInt())
        cornerRadius = dp(9f).toFloat()
        setStroke(dp(1f), 0x889ED4FF.toInt())
    }

    init {
        clipChildren = false
        // Transparent click-to-launch over the crisp baked Google viewport until the user starts browsing
        placeholder.apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            contentDescription = "Tap to open live Google browser"
            setOnClickListener { ensureWeb().loadUrl(WebAgent.HOME) }
        }
        addView(placeholder, LayoutParams(10, 10))

        web?.let { w ->
            (w.parent as? ViewGroup)?.removeView(w)
            addView(w, 0, LayoutParams(10, 10))
            placeholder.visibility = View.GONE
        }

        statusLabel.apply {
            text = WebAgent.status
            textSize = 9.5f
            setTextColor(0xFF4B628A.toInt())
            setBackgroundColor(0xFFF3F7FF.toInt())
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        addView(statusLabel, LayoutParams(10, 10))

        urlBox.apply {
            setSingleLine()
            setTextColor(0xFF0C1C44.toInt())
            setHintTextColor(0xFF6B80A4.toInt())
            hint = "https://www.google.com/"
            textSize = 11.5f
            setPadding(dp(4f), 0, dp(4f), 0)
            gravity = Gravity.CENTER_VERTICAL
            background = ColorDrawable(0xFFF2F6FE.toInt())
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(web?.url ?: WebAgent.HOME)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) { go(); true } else false
            }
        }
        addView(urlBox, LayoutParams(10, 10))

        prog.setBackgroundColor(0xFF1A6BFF.toInt())
        prog.pivotX = 0f
        prog.scaleX = 0f
        addView(prog, LayoutParams(10, 10))

        hot("back", "Back") { val w = web; if (w != null && w.canGoBack()) w.goBack() else WebAgent.note("Peeche koi page nahi") }
        hot("fwd", "Next") { val w = web; if (w != null && w.canGoForward()) w.goForward() else WebAgent.note("Aage koi page nahi") }
        hot("reload", "Reload") { val w = ensureWeb(); WebAgent.loading = true; w.reload(); WebAgent.note("Reload") }
        hot("home", "Home") { ensureWeb().loadUrl(WebAgent.HOME) }
        hot("star", "Saved") { bookmarks() }
        hot("dl", "Files") { openDownloads() }
        hot("full", "Full") { ensureWeb(); toggleFull() }
        hot("go", "Go") { go() }
        hot("sh_home", "Home") { ensureWeb().loadUrl(WebAgent.HOME) }
        hot("sh_yt", "YouTube") {
            val u = if (WebSessionChecker.isWebConnected("youtube")) "https://studio.youtube.com/" else "https://m.youtube.com"
            ensureWeb().loadUrl(u)
        }
        hot("sh_gpt", "ChatGPT") { ensureWeb().loadUrl("https://chatgpt.com") }
        hot("sh_plus", "+") { bookmarks() }
        hot("w_min", "–") { if (expanded) toggleFull() }
        hot("w_max", "▢") { ensureWeb(); toggleFull() }
        hot("w_close", "Exit") { if (expanded) toggleFull() else WebAgent.userLoad(WebAgent.HOME) }
    }

    private fun go() {
        val raw = urlBox.text.toString()
        val u = WebAgent.normalize(raw)
        val w = ensureWeb()
        WebAgent.loading = true
        w.loadUrl(u)
        urlBox.clearFocus()
        try {
            (act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(urlBox.windowToken, 0)
        } catch (_: Throwable) { }
        w.requestFocus()
    }

    private fun toggleFull() {
        expanded = !expanded
        relayout()
    }

    private fun setProgress(p: Int) {
        prog.scaleX = p.coerceIn(0, 100) / 100f
        prog.alpha = if (p >= 100) 0f else 1f
        statusLabel.text = WebAgent.status
    }

    private fun openDownloads() {
        try { act.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Throwable) { Toast.makeText(act, "Downloads khul nahi saka", Toast.LENGTH_SHORT).show() }
    }

    private fun readMarks(): JSONArray = try { JSONArray(Store.s("bookmarks", "[]")) } catch (_: Throwable) { JSONArray() }

    private fun bookmarks() {
        val arr = readMarks()
        val titles = ArrayList<String>()
        titles.add("★  Save current page")
        titles.add("🕘  Browser History")
        for (i in 0 until arr.length()) {
            titles.add(arr.optJSONObject(i)?.optString("t").orEmpty().ifBlank { arr.optJSONObject(i)?.optString("u").orEmpty() }.take(48))
        }
        AlertDialog.Builder(act).setTitle("ULTRON Browser - Bookmarks")
            .setItems(titles.toTypedArray()) { _, which ->
                if (which == 0) {
                    val w = web ?: return@setItems
                    val u = w.url ?: return@setItems
                    val n = JSONArray()
                    for (i in 0 until arr.length()) if (arr.optJSONObject(i)?.optString("u") != u) n.put(arr.get(i))
                    n.put(JSONObject().put("t", w.title ?: u).put("u", u))
                    Store.put("bookmarks", n.toString())
                    Toast.makeText(act, "Page saved", Toast.LENGTH_SHORT).show()
                } else if (which == 1) {
                    val h = WebAgent.history()
                    if (h.isEmpty()) Toast.makeText(act, "History empty", Toast.LENGTH_SHORT).show()
                    else {
                        val shown = h.take(40)
                        AlertDialog.Builder(act).setTitle("History (${h.size})")
                            .setItems(shown.map { it.first.ifBlank { it.second }.take(52) }.toTypedArray()) { _, i ->
                                ensureWeb().loadUrl(shown[i].second)
                            }.setNegativeButton("Close", null).show()
                    }
                } else {
                    arr.optJSONObject(which - 2)?.optString("u")?.let { ensureWeb().loadUrl(it) }
                }
            }
            .setNeutralButton("Clear") { _, _ -> Store.put("bookmarks", "[]") }
            .setNegativeButton("Close", null).show()
    }

    private fun place(v: View, x: Int, y: Int, w: Int, h: Int) {
        val lp = LayoutParams(w.coerceAtLeast(1), h.coerceAtLeast(1), Gravity.TOP or Gravity.START)
        lp.leftMargin = x
        lp.topMargin = y
        v.layoutParams = lp
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        relayout()
    }

    private fun relayout() {
        if (width <= 0 || height <= 0) return
        val sx = width / 1536f
        val sy = height / 864f
        fun art(v: View, x1: Float, y1: Float, x2: Float, y2: Float) =
            place(v, (x1 * sx).toInt(), (y1 * sy).toInt(), ((x2 - x1) * sx).toInt(), ((y2 - y1) * sy).toInt())

        if (!expanded) {
            setBackgroundColor(0)
            isClickable = false
            statusLabel.visibility = View.VISIBLE
            art(statusLabel, 1138f, 166f, 1388f, 186f)
            val pw = ((1508f - 1080f) * sx).toInt()
            val ph = ((768f - 308f) * sy).toInt()
            place(placeholder, (1080f * sx).toInt(), (308f * sy).toInt(), pw, ph)
            web?.let { w ->
                place(w, (1080f * sx).toInt(), (308f * sy).toInt(), (pw * virtualZoom).toInt(), (ph * virtualZoom).toInt())
                w.pivotX = 0f; w.pivotY = 0f
                w.scaleX = 1f / virtualZoom; w.scaleY = 1f / virtualZoom
            }
            urlBox.setTextColor(0xFF0C1C44.toInt())
            urlBox.background = ColorDrawable(0xFFF2F6FE.toInt())
            art(urlBox, 1114f, 200f, 1412f, 238f)
            art(prog, 1080f, 304f, 1508f, 308f)

            val r = mapOf(
                "back" to floatArrayOf(1080f, 252f, 1138f, 298f),
                "fwd" to floatArrayOf(1140f, 252f, 1198f, 298f),
                "reload" to floatArrayOf(1200f, 252f, 1258f, 298f),
                "home" to floatArrayOf(1260f, 252f, 1318f, 298f),
                "star" to floatArrayOf(1320f, 252f, 1378f, 298f),
                "dl" to floatArrayOf(1380f, 252f, 1438f, 298f),
                "full" to floatArrayOf(1442f, 252f, 1508f, 298f),
                "go" to floatArrayOf(1424f, 196f, 1510f, 242f),
                "sh_home" to floatArrayOf(1080f, 774f, 1184f, 830f),
                "sh_yt" to floatArrayOf(1188f, 774f, 1312f, 830f),
                "sh_gpt" to floatArrayOf(1316f, 774f, 1450f, 830f),
                "sh_plus" to floatArrayOf(1454f, 774f, 1510f, 830f),
                "w_min" to floatArrayOf(1396f, 134f, 1432f, 170f),
                "w_max" to floatArrayOf(1434f, 134f, 1470f, 170f),
                "w_close" to floatArrayOf(1474f, 134f, 1510f, 170f)
            )
            for ((id, v) in spots) {
                val b = r[id] ?: continue
                art(v, b[0], b[1], b[2], b[3])
                v.visibility = View.VISIBLE
                v.text = ""
                v.background = pressBg()
            }
        } else {
            setBackgroundColor(0xFF030B22.toInt())
            isClickable = true
            statusLabel.visibility = View.GONE
            val tb = dp(46f)
            val m = dp(4f)
            val bw = dp(48f)
            place(placeholder, 0, tb + m, width, height - tb - m)
            web?.let { w ->
                place(w, 0, tb + m, width, height - tb - m)
                w.scaleX = 1f; w.scaleY = 1f
            }
            place(prog, 0, tb, width, dp(2.5f))
            val left = listOf("back", "fwd", "reload", "home")
            var x = m
            for (id in left) { spots[id]?.let { place(it, x, m, bw, tb - m * 2) }; x += bw + m }
            val right = listOf("w_close", "dl", "star", "go")
            var rx = width - m
            for (id in right) { rx -= bw; spots[id]?.let { place(it, rx, m, bw, tb - m * 2) }; rx -= m }
            urlBox.setTextColor(Color.WHITE)
            urlBox.background = ColorDrawable(0xFF0A1D4B.toInt())
            place(urlBox, x + m, m, (rx - x - m).coerceAtLeast(dp(80f)), tb - m * 2)
            for ((id, v) in spots) {
                val visible = id in left || id in right
                v.visibility = if (visible) View.VISIBLE else View.GONE
                if (visible) { v.text = if (id == "w_close") "Exit" else labels[id]; v.background = fullBtnBg() }
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        WebAgent.onProgress = progCb
        WebAgent.onUrl = urlCb
        WebAgent.onNeedWeb = needWebCb
        web?.url?.let { if (!urlBox.hasFocus()) urlBox.setText(it) }
        setProgress(WebAgent.progress)
        post { relayout() }
    }

    override fun onDetachedFromWindow() {
        if (WebAgent.onProgress === progCb) WebAgent.onProgress = null
        if (WebAgent.onUrl === urlCb) WebAgent.onUrl = null
        if (WebAgent.onNeedWeb === needWebCb) WebAgent.onNeedWeb = null
        super.onDetachedFromWindow()
    }
}
