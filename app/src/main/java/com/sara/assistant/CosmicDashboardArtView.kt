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
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Process
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 100% pixel-aligned Cosmic Blue ULTRON Dashboard rendering R.drawable.ultron_dashboard_blue
 * on a 1536x864 normalized artboard with:
 * - Untouched crisp AIRA character (no hair animation or liquid distortion)
 * - 3D Volumetric Cosmic Background Animation strictly behind AIRA & floating card
 * - Pixel-exact Top Pills, Sidebar Working/CPU/RAM/Battery gauges, ULTRON Server card,
 *   Mic Orb + Waveform alignment, and Border Runners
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
    private var scaledArt: Bitmap? = null
    private var scaledW = 0
    private var scaledH = 0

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
                    scaledArt = null
                    prepareScaledArtIfReady()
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
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ring3dPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val seg = Path()
    private val orbitPathFront = Path()
    private val orbitPathBack = Path()
    private val airaOcclusionPath = Path()
    private val centerClipRect = RectF()
    private val borderMeasures = ArrayList<BorderSpec>()
    private val dst = RectF()
    private val tmp = RectF()
    private val ringRect = RectF()
    private val mouthFrame = FloatArray(2)
    private val t0 = System.nanoTime()
    private var downX = 0f
    private var downY = 0f
    private var validDown = false
    private var micPressed = false
    private var pressedId = ""
    private var ampSm = 0f
    private var statsAt = 0L
    private var firstFrameCommitted = false
    private var animLoopScheduled = false
    private var prevCpuMs = -1L
    private var prevWallMs = -1L

    private data class BorderSpec(
        val pm: PathMeasure,
        val len: Float,
        val speed: Float,
        val phase: Float,
        val glowCol: Int,
        val coreCol: Int
    )

    // Pre-allocated gradients (zero allocation in onDraw)
    private val multiRingShader = SweepGradient(
        0f, 0f,
        intArrayOf(0xFF42F0FF.toInt(), 0xFF2878FF.toInt(), 0xFFB25BFF.toInt(), 0xFFFF9F45.toInt(), 0xFF42F0FF.toInt()),
        floatArrayOf(0f, 0.25f, 0.52f, 0.78f, 1f)
    )
    private val cyanVioletShader = SweepGradient(
        0f, 0f,
        intArrayOf(0xFF70F5FF.toInt(), 0xFF1E64FF.toInt(), 0xFFD06AFF.toInt(), 0xFF4AE2FF.toInt(), 0xFF70F5FF.toInt()),
        floatArrayOf(0f, 0.28f, 0.58f, 0.82f, 1f)
    )
    private val warmGoldCyanShader = SweepGradient(
        0f, 0f,
        intArrayOf(0xFFFFB24D.toInt(), 0xFF42E8FF.toInt(), 0xFF9C5CFF.toInt(), 0xFFFF7A45.toInt(), 0xFFFFB24D.toInt()),
        floatArrayOf(0f, 0.26f, 0.54f, 0.80f, 1f)
    )
    private var nebulaCyanShader: RadialGradient? = null
    private var nebulaAmberShader: RadialGradient? = null
    private var nebulaVioletShader: RadialGradient? = null
    private var topPillShader: LinearGradient? = null
    private var meterShader: LinearGradient? = null
    private var serverShader: LinearGradient? = null
    private var dashOuter: DashPathEffect? = null
    private var dashMid: DashPathEffect? = null
    private var dashInner: DashPathEffect? = null
    private var dashPedestal: DashPathEffect? = null

    @Volatile private var ramPct = 52
    @Volatile private var cpuPct = 28
    @Volatile private var batPct = 75
    @Volatile private var isOnline = true
    @Volatile private var engineSummary = "Gemini"
    @Volatile private var hasAiKey = true
    @Volatile private var connectedStudios = 0
    @Volatile private var workingCount = 21

    private val version = Updater.currentVersion(context)

    private data class Hit(val l: Float, val t: Float, val r: Float, val b: Float, val action: String, val highlight: Boolean = true)

    // Coordinates on normalized 1536 x 864 canvas verified directly from ultron_dashboard_blue.webp pixels
    private val hits = listOf(
        // Top header: logo, AIRA badge, 4 status pills, 3 right circular buttons
        Hit(14f, 12f, 430f, 106f, "home", false),
        Hit(450f, 30f, 570f, 86f, "hub_ai", true),
        Hit(596f, 32f, 738f, 84f, "diag", true),
        Hit(746f, 32f, 894f, 84f, "about", true),
        Hit(902f, 32f, 1048f, 84f, "set_ai", true),
        Hit(1056f, 32f, 1200f, 84f, "diag", true),
        Hit(1292f, 20f, 1364f, 94f, "settings", true),
        Hit(1370f, 20f, 1442f, 94f, "set_look", true),
        Hit(1446f, 20f, 1520f, 94f, "profile", true),

        // Left sidebar 7 nav links (exact row centers)
        Hit(20f, 144f, 304f, 206f, "home", true),
        Hit(20f, 208f, 304f, 264f, "hub_ai", true),
        Hit(20f, 268f, 304f, 324f, "hub_workspace", true),
        Hit(20f, 328f, 304f, 384f, "connections", true),
        Hit(20f, 388f, 304f, 444f, "set_phone", true),
        Hit(20f, 448f, 304f, 504f, "sites", true),
        Hit(20f, 508f, 304f, 566f, "settings", true),

        // Bottom-left ULTRON Server card
        Hit(18f, 676f, 306f, 804f, "diag", true),

        // Center "Ready to help you" 3 action rows (verified pixel rows)
        Hit(844f, 372f, 1034f, 406f, "agent", true),
        Hit(844f, 408f, 1034f, 440f, "tasks", true),
        Hit(844f, 442f, 1034f, 478f, "activity", true),

        // Center glowing Mic Orb (exact center 688, 736)
        Hit(634f, 690f, 742f, 782f, "mic", false)
    )

    private fun sx(x: Float): Float = x * width / 1536f
    private fun sy(y: Float): Float = y * height / 864f
    private fun unit(): Float = minOf(width / 1536f, height / 864f).coerceAtLeast(0.35f)

    private fun prepareScaledArtIfReady() {
        val src = artwork ?: cachedArtwork ?: return
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || src.isRecycled) return
        if (scaledArt != null && scaledW == w && scaledH == h) return
        Thread {
            val scaled = try {
                if (src.width == w && src.height == h) src
                else Bitmap.createScaledBitmap(src, w, h, true)
            } catch (_: Throwable) { null }
            if (scaled != null) {
                post {
                    if (width == w && height == h) {
                        scaledArt = scaled
                        scaledW = w
                        scaledH = h
                        invalidate()
                    }
                }
            }
        }.start()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w <= 0 || h <= 0) return
        val u = unit()
        prepareScaledArtIfReady()

        centerClipRect.set(sx(328f), sy(126f), sx(1048f), sy(804f))

        airaOcclusionPath.reset()
        tmp.set(sx(648f), sy(182f), sx(798f), sy(388f))
        airaOcclusionPath.addOval(tmp, Path.Direction.CW)
        tmp.set(sx(452f), sy(196f), sx(676f), sy(388f))
        airaOcclusionPath.addOval(tmp, Path.Direction.CW)
        tmp.set(sx(564f), sy(354f), sx(816f), sy(606f))
        airaOcclusionPath.addOval(tmp, Path.Direction.CW)
        tmp.set(sx(838f), sy(288f), sx(1038f), sy(482f))
        airaOcclusionPath.addRoundRect(tmp, 22f * u, 22f * u, Path.Direction.CW)

        nebulaCyanShader = RadialGradient(
            0f, 0f, 230f * u,
            intArrayOf(0x463CE8FF, 0x202078FF, 0x00030B22),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        nebulaAmberShader = RadialGradient(
            0f, 0f, 195f * u,
            intArrayOf(0x40FFA64D, 0x1CFF5C48, 0x00030B22),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        nebulaVioletShader = RadialGradient(
            0f, 0f, 210f * u,
            intArrayOf(0x42A85CFF, 0x1A5A28CC, 0x00030B22),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )

        topPillShader = LinearGradient(0f, sy(37f), 0f, sy(79f), 0xFF0E2C6D.toInt(), 0xFF071A46.toInt(), Shader.TileMode.CLAMP)
        meterShader = LinearGradient(0f, sy(612f), 0f, sy(667f), 0xFF0D2762.toInt(), 0xFF071840.toInt(), Shader.TileMode.CLAMP)
        serverShader = LinearGradient(0f, sy(684f), 0f, sy(780f), 0xF00B2255.toInt(), 0xF007163B.toInt(), Shader.TileMode.CLAMP)

        dashOuter = DashPathEffect(floatArrayOf(28f * u, 14f * u, 6f * u, 14f * u), 0f)
        dashMid = DashPathEffect(floatArrayOf(46f * u, 18f * u, 12f * u, 16f * u), 0f)
        dashInner = DashPathEffect(floatArrayOf(20f * u, 10f * u, 4f * u, 12f * u), 0f)
        dashPedestal = DashPathEffect(floatArrayOf(64f * u, 20f * u, 14f * u, 18f * u), 0f)

        // Pre-compute panel border PathMeasures (exact panel edges bottom=808)
        borderMeasures.clear()
        fun addBorder(l: Float, t: Float, r: Float, b: Float, rad: Float, speed: Float, phase: Float, glowCol: Int, coreCol: Int) {
            val p = Path()
            tmp.set(sx(l), sy(t), sx(r), sy(b))
            p.addRoundRect(tmp, rad, rad, Path.Direction.CW)
            val pm = PathMeasure(p, false)
            if (pm.length > 1f) borderMeasures.add(BorderSpec(pm, pm.length, speed, phase, glowCol, coreCol))
        }
        addBorder(14f, 12f, 1208f, 106f, 44f * u, 0.09f, 0.00f, 0xFF42C8FF.toInt(), 0xFFE0FAFF.toInt())
        addBorder(12f, 122f, 314f, 808f, 22f * u, 0.11f, 0.25f, 0xFF42C8FF.toInt(), 0xFFE0FAFF.toInt())
        addBorder(12f, 122f, 314f, 808f, 22f * u, 0.11f, 0.75f, 0xFF9F70FF.toInt(), 0xFFFFE6C2.toInt())
        addBorder(325f, 122f, 1052f, 808f, 22f * u, 0.10f, 0.50f, 0xFF42C8FF.toInt(), 0xFFE0FAFF.toInt())
        addBorder(325f, 122f, 1052f, 808f, 22f * u, 0.10f, 0.00f, 0xFFFFAD4A.toInt(), 0xFFFFF2D6.toInt())
        addBorder(1064f, 122f, 1524f, 808f, 22f * u, 0.11f, 0.80f, 0xFF42C8FF.toInt(), 0xFFE0FAFF.toInt())
    }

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

        val image = scaledArt ?: artwork ?: cachedArtwork?.also { artwork = it }
        if (image != null && !image.isRecycled && width > 0 && height > 0) {
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(image, null, dst, paint)

            if (live) {
                draw3DCosmicBackdrop(canvas, t, u)
            }
            drawLiveTopAndSidebarData(canvas, t, u)
        } else {
            label.color = Color.WHITE
            label.textSize = (width * 0.05f).coerceAtLeast(24f)
            canvas.drawText("ULTRON", width / 2f, height / 2f, label)
        }

        if (live) {
            draw3DCosmicSparks(canvas, t, u)
            drawBorders(canvas, t, u)
        }
        drawInteractionFeedback(canvas, t, u)
        drawVoiceAndWave(canvas, t, u)

        // Defer continuous animation loop until after frame 1 commits cleanly (avoids SurfaceSyncGroup 1000ms contention)
        val shouldAnimate = isAttachedToWindow && windowVisibility == VISIBLE && (live || Brain.active || micPressed || WebAgent.busy())
        if (shouldAnimate) {
            val nextMs = if (Brain.active || micPressed || ampSm > 0.02f) 34L else 48L
            if (!firstFrameCommitted) {
                firstFrameCommitted = true
                if (!animLoopScheduled) {
                    animLoopScheduled = true
                    post {
                        animLoopScheduled = false
                        if (isAttachedToWindow) postInvalidateDelayed(90L)
                    }
                }
            } else {
                postInvalidateDelayed(nextMs)
            }
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) invalidate()
    }

    override fun onDetachedFromWindow() {
        scaledArt = null
        scaledW = 0
        scaledH = 0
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
                val curCpu = Process.getElapsedCpuTime()
                val curWall = SystemClock.elapsedRealtime()
                val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                if (prevCpuMs >= 0L && curWall > prevWallMs) {
                    val dCpu = (curCpu - prevCpuMs).coerceAtLeast(0L)
                    val dWall = (curWall - prevWallMs).coerceAtLeast(1L)
                    val util = ((dCpu * 100L) / (dWall * cores)).toInt()
                    val heapPct = (((Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) * 100L) /
                        Runtime.getRuntime().maxMemory().coerceAtLeast(1L)).toInt()
                    cpuPct = maxOf(util, (heapPct / 2 + 12)).coerceIn(14, 94)
                } else {
                    cpuPct = 28
                }
                prevCpuMs = curCpu
                prevWallMs = curWall
            } catch (_: Throwable) { }

            try {
                val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val net = cm?.activeNetwork
                val caps = if (net != null) cm.getNetworkCapabilities(net) else null
                isOnline = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            } catch (_: Throwable) {
                isOnline = true
            }

            try {
                val g = Llm.hasGeminiKey()
                val o = Llm.hasOpenRouterKey()
                hasAiKey = g || o
                engineSummary = when {
                    g && o -> "Gemini+OR"
                    g -> "Gemini"
                    o -> "OpenRouter"
                    else -> "Setup Key"
                }
                connectedStudios = ConnectionsHub.connectedCount()
                workingCount = 16 + listOf(
                    hasAiKey,
                    SaraAccessibilityService.inst != null,
                    WakeWordEngine.isEnabled(),
                    Store.b("memory", true),
                    Store.b("phone", true)
                ).count { it }
            } catch (_: Throwable) { }
        }.start()
    }

    // ─── Layer 2: 3D Cosmic Background Animation Strictly Behind AIRA & Card ──────────────

    private fun draw3DCosmicBackdrop(c: Canvas, t: Float, u: Float) {
        val voiceBoost = 1f + ampSm * 0.85f + if (Brain.active) 0.25f else 0f
        val spinT = t * voiceBoost
        val cx = sx(668f)
        val cy = sy(392f)

        c.save()
        c.clipRect(centerClipRect)
        c.clipOutPath(airaOcclusionPath)

        // A. Volumetric Orbiting Multi-Color Nebula Clouds
        val nebPulse = (140 + (sin(t * 1.4f) * 35f) + ampSm * 75f).toInt().coerceIn(80, 235)
        nebulaCyanShader?.let { sh ->
            c.save()
            c.translate(cx + cos(t * 0.35f) * 90f * u, cy - 45f * u + sin(t * 0.45f) * 45f * u)
            glowFill.shader = sh
            glowFill.alpha = nebPulse
            c.drawCircle(0f, 0f, 230f * u, glowFill)
            c.restore()
        }
        nebulaAmberShader?.let { sh ->
            c.save()
            c.translate(cx + 120f * u + sin(t * 0.42f) * 55f * u, cy + 50f * u + cos(t * 0.38f) * 40f * u)
            glowFill.shader = sh
            glowFill.alpha = nebPulse
            c.drawCircle(0f, 0f, 195f * u, glowFill)
            c.restore()
        }
        nebulaVioletShader?.let { sh ->
            c.save()
            c.translate(cx - 120f * u + cos(t * 0.30f) * 60f * u, cy + 35f * u + sin(t * 0.50f) * 45f * u)
            glowFill.shader = sh
            glowFill.alpha = nebPulse
            c.drawCircle(0f, 0f, 210f * u, glowFill)
            c.restore()
        }
        glowFill.shader = null
        glowFill.alpha = 255

        // B. 3D Parallax Drifting Galaxy Starfield & Twinkling 4-Point Star Flares
        for (i in 0 until 38) {
            val zNorm = ((i * 0.137f + t * 0.045f) % 1f)
            val depth = 0.35f + zNorm * 1.15f
            val baseAngle = i * 2.39996f + t * (0.04f + (i % 4) * 0.015f)
            val radDist = (95f + ((i * 73) % 270)) * u * (0.72f + zNorm * 0.42f)
            val px = cx + cos(baseAngle) * radDist * 1.12f
            val py = cy + sin(baseAngle) * radDist * 0.88f

            val starColor = when (i % 5) {
                0 -> 0xFF70F5FF.toInt()
                1 -> 0xFFFFC168.toInt()
                2 -> 0xFFC888FF.toInt()
                3 -> 0xFF56BAFF.toInt()
                else -> Color.WHITE
            }
            val twinkle = 0.45f + 0.55f * sin(t * (2.1f + (i % 5) * 0.5f) + i)
            val alpha = (sin(zNorm * 3.14159f) * twinkle * (165f + ampSm * 70f)).toInt().coerceIn(0, 240)
            fill.color = starColor
            fill.alpha = alpha
            val radius = (0.9f + (i % 3) * 0.55f) * depth * u
            c.drawCircle(px, py, radius, fill)

            if (i % 6 == 0 && alpha > 90) {
                line.color = starColor
                line.alpha = (alpha * 0.85f).toInt()
                line.strokeWidth = 1.0f * u
                val flare = radius * 3.8f
                c.drawLine(px - flare, py, px + flare, py, line)
                c.drawLine(px, py - flare, px, py + flare, line)
            }
        }
        fill.alpha = 255
        line.alpha = 255

        // C. Planar Counter-Rotating Cosmic Mandala Halo Rings Behind AIRA
        c.save()
        c.translate(cx, cy)
        c.rotate((spinT * 6.5f) % 360f)
        val r1 = 310f * u
        ringPaint.shader = multiRingShader
        ringPaint.pathEffect = dashOuter
        ringPaint.strokeWidth = 2.0f * u
        ringPaint.alpha = (115 + (ampSm * 65f)).toInt().coerceIn(85, 200)
        c.drawCircle(0f, 0f, r1, ringPaint)
        ringPaint.shader = null
        ringPaint.pathEffect = null
        for (k in 0 until 14) {
            val a = k * (3.1415927f * 2f / 14f)
            fill.color = when (k % 3) {
                0 -> 0xFF56EEFF.toInt()
                1 -> 0xFFFFB24D.toInt()
                else -> 0xFFC078FF.toInt()
            }
            fill.alpha = 185
            c.drawCircle(cos(a) * r1, sin(a) * r1, (2.2f + (k % 2) * 1.0f) * u, fill)
        }
        c.restore()

        c.save()
        c.translate(cx, cy)
        c.rotate((-spinT * 11.5f) % 360f)
        val r2 = 252f * u
        ringPaint.shader = warmGoldCyanShader
        ringPaint.pathEffect = dashMid
        ringPaint.strokeWidth = 2.8f * u
        ringPaint.alpha = (135 + (ampSm * 75f)).toInt().coerceIn(100, 225)
        c.drawCircle(0f, 0f, r2, ringPaint)
        ringPaint.shader = cyanVioletShader
        ringPaint.pathEffect = null
        ringPaint.strokeWidth = 1.1f * u
        ringPaint.alpha = 110
        c.drawCircle(0f, 0f, r2 - 8f * u, ringPaint)
        c.restore()

        c.save()
        c.translate(cx, cy)
        c.rotate((spinT * 16.0f) % 360f)
        val r3 = 202f * u
        ringPaint.shader = cyanVioletShader
        ringPaint.pathEffect = dashInner
        ringPaint.strokeWidth = 2.4f * u
        ringPaint.alpha = (140 + (ampSm * 70f)).toInt().coerceIn(100, 220)
        c.drawCircle(0f, 0f, r3, ringPaint)
        ringPaint.shader = null
        ringPaint.pathEffect = null
        ringPaint.strokeWidth = 1.3f * u
        for (k in 0 until 24) {
            val a = k * (3.1415927f * 2f / 24f)
            val ca = cos(a)
            val sa = sin(a)
            ringPaint.color = if (k % 2 == 0) 0xFF5CF0FF.toInt() else 0xFFFFAE52.toInt()
            ringPaint.alpha = if (k % 4 == 0) 190 else 110
            val len = if (k % 4 == 0) 9f * u else 4.5f * u
            c.drawLine(ca * (r3 - len), sa * (r3 - len), ca * (r3 + len), sa * (r3 + len), ringPaint)
        }
        c.restore()

        // D. True 3D Perspective Tilted Gyroscopic Orbital Rings
        draw3DGyroRing(
            c, cx, cy, 278f * u,
            0.56f + 0.08f * sin(t * 0.45f), -0.26f + 0.06f * cos(t * 0.35f), spinT * 0.48f,
            0xFF2878FF.toInt(), 0xFF5CF0FF.toInt(), 0xFFFFC16B.toInt(), u, ampSm
        )
        draw3DGyroRing(
            c, cx, cy, 232f * u,
            -0.64f + 0.09f * cos(t * 0.52f), 0.34f + 0.07f * sin(t * 0.40f), -spinT * 0.62f + 1.2f,
            0xFF7B42E8.toInt(), 0xFFD978FF.toInt(), 0xFF66F4FF.toInt(), u, ampSm
        )
        draw3DGyroRing(
            c, cx, cy, 184f * u,
            0.42f * sin(t * 0.32f + 0.8f) + 0.48f, 0.52f * cos(t * 0.28f), spinT * 0.78f + 2.4f,
            0xFFC86428.toInt(), 0xFFFFB24D.toInt(), 0xFFFFFFFF.toInt(), u, ampSm
        )

        ringPaint.pathEffect = null
        ringPaint.shader = null
        fill.alpha = 255
        c.restore()

        // Pedestal 3D Perspective Holographic Vortex at Base (around y=656..680)
        c.save()
        c.clipRect(centerClipRect)
        val pedCx = sx(688f)
        val pedCy = sy(658f)
        val ellipseSpecs = arrayOf(
            floatArrayOf(302f, 34f, 18f, 0f),
            floatArrayOf(244f, 26f, -26f, 1f),
            floatArrayOf(188f, 19f, 35f, 2f),
            floatArrayOf(134f, 13f, -44f, 3f)
        )
        for (spec in ellipseSpecs) {
            val rx = sx(spec[0])
            val ry = sy(spec[1])
            val angOffset = spinT * spec[2]
            val idx = spec[3].toInt()
            ringRect.set(pedCx - rx, pedCy - ry, pedCx + rx, pedCy + ry)

            ringPaint.shader = null
            ringPaint.pathEffect = dashPedestal
            ringPaint.strokeWidth = (2.2f - idx * 0.25f) * u
            ringPaint.color = when (idx) {
                0 -> 0xFF42E8FF.toInt()
                1 -> 0xFFC86BFF.toInt()
                2 -> 0xFFFFB24D.toInt()
                else -> 0xFF3E8CFF.toInt()
            }
            ringPaint.alpha = (135 + (ampSm * 80f)).toInt().coerceIn(95, 225)
            val startDeg = (angOffset % 360f + 360f) % 360f
            c.drawArc(ringRect, startDeg, 136f, false, ringPaint)
            c.drawArc(ringRect, (startDeg + 185f) % 360f, 100f, false, ringPaint)

            for (dot in 0..1) {
                val rad = Math.toRadians((startDeg + dot * 180f).toDouble())
                val sinR = sin(rad).toFloat()
                val dx = pedCx + (rx * cos(rad)).toFloat()
                val dy = pedCy + (ry * sinR)
                val depthScale = 0.72f + (sinR + 1f) * 0.28f
                fill.color = when ((idx + dot) % 3) {
                    0 -> 0xFF7AF6FF.toInt()
                    1 -> 0xFFFFC16B.toInt()
                    else -> 0xFFD488FF.toInt()
                }
                fill.alpha = (150 + sinR * 70).toInt().coerceIn(75, 235)
                c.drawCircle(dx, dy, 2.8f * depthScale * u, fill)
                fill.alpha = (45 + sinR * 25).toInt().coerceIn(15, 80)
                c.drawCircle(dx, dy, 6.0f * depthScale * u, fill)
            }
        }
        fill.alpha = 255
        ringPaint.pathEffect = null
        ringPaint.shader = null
        c.restore()
    }

    private fun draw3DGyroRing(
        c: Canvas, cx: Float, cy: Float, radius: Float,
        pitchRad: Float, rollRad: Float, spinRad: Float,
        backColor: Int, frontColor: Int, nodeColor: Int,
        u: Float, ampSm: Float
    ) {
        val cp = cos(pitchRad)
        val sp = sin(pitchRad)
        val cr = cos(rollRad)
        val sr = sin(rollRad)
        val camDist = 680f * u
        val steps = 36

        orbitPathBack.reset()
        orbitPathFront.reset()
        var backStarted = false
        var frontStarted = false

        for (i in 0..steps) {
            val theta = (i.toFloat() / steps) * 6.2831855f + spinRad
            val x0 = cos(theta) * radius
            val y0 = sin(theta) * radius
            val y1 = y0 * cp
            val z1 = y0 * sp
            val rx = x0 * cr - y1 * sr
            val ry = x0 * sr + y1 * cr
            val persp = camDist / (camDist + z1)
            val px = cx + rx * persp
            val py = cy + ry * persp

            if (z1 >= 0f) {
                if (!backStarted) { orbitPathBack.moveTo(px, py); backStarted = true }
                else orbitPathBack.lineTo(px, py)
                frontStarted = false
            } else {
                if (!frontStarted) { orbitPathFront.moveTo(px, py); frontStarted = true }
                else orbitPathFront.lineTo(px, py)
                backStarted = false
            }
        }

        ring3dPaint.color = backColor
        ring3dPaint.alpha = (65 + ampSm * 45f).toInt().coerceIn(50, 125)
        ring3dPaint.strokeWidth = 1.3f * u
        c.drawPath(orbitPathBack, ring3dPaint)

        ring3dPaint.color = frontColor
        ring3dPaint.alpha = (145 + ampSm * 75f).toInt().coerceIn(115, 235)
        ring3dPaint.strokeWidth = 2.4f * u
        c.drawPath(orbitPathFront, ring3dPaint)

        for (n in 0 until 3) {
            val theta = spinRad * 1.45f + n * 2.0943951f
            val x0 = cos(theta) * radius
            val y0 = sin(theta) * radius
            val y1 = y0 * cp
            val z1 = y0 * sp
            val rx = x0 * cr - y1 * sr
            val ry = x0 * sr + y1 * cr
            val persp = camDist / (camDist + z1)
            val px = cx + rx * persp
            val py = cy + ry * persp
            val depthGlow = if (z1 < 0f) 1.25f else 0.72f

            fill.color = nodeColor
            fill.alpha = if (z1 < 0f) 225 else 110
            c.drawCircle(px, py, 2.7f * depthGlow * u, fill)
            fill.alpha = if (z1 < 0f) 75 else 30
            c.drawCircle(px, py, 6.0f * depthGlow * u, fill)
        }
        fill.alpha = 255
    }

    // ─── Layer 3: Pixel-Aligned Live Top Bar & Left Sidebar Data Overlays ────────────────

    private fun drawLiveTopAndSidebarData(c: Canvas, t: Float, u: Float) {
        // 1. Top Bar Pills (exact pixel bounds cover 100% of baked pill text)
        if (!isOnline) {
            drawCosmicPillPatch(c, 600f, 37f, 736f, 79f, u)
            fill.color = 0xFFFF4D62.toInt()
            c.drawCircle(sx(626f), sy(58f), 5.5f * u, fill)
            label.color = 0xFFFFB4BE.toInt()
            label.textSize = 15f * u
            c.drawText("Offline", sx(682f), sy(64f), label)
        }

        // App Version pill (covers baked v1.0.15.5 cleanly: 746..894)
        drawCosmicPillPatch(c, 746f, 37f, 894f, 79f, u)
        fill.color = 0xFF4CE8FF.toInt()
        c.drawCircle(sx(770f), sy(58f), 4f * u, fill)
        label.color = Color.WHITE
        label.textSize = 14.5f * u
        c.drawText("v$version".take(10), sx(832f), sy(63f), label)

        // Engine pill (covers baked Gemini cleanly: 902..1048)
        drawCosmicPillPatch(c, 902f, 37f, 1048f, 79f, u)
        fill.color = if (hasAiKey) 0xFF42A8FF.toInt() else 0xFFFF5266.toInt()
        c.drawCircle(sx(926f), sy(58f), 4.5f * u, fill)
        label.color = Color.WHITE
        label.textSize = 13.5f * u
        c.drawText(engineSummary, sx(986f), sy(63f), label)

        // Top Battery pill (covers baked 67% cleanly: 1056..1198)
        drawCosmicPillPatch(c, 1056f, 37f, 1198f, 79f, u)
        fill.color = 0xFF2EE676.toInt()
        c.drawCircle(sx(1084f), sy(58f), 5f * u, fill)
        label.color = Color.WHITE
        label.textSize = 15f * u
        c.drawText("$batPct%", sx(1142f), sy(63f), label)

        // 2. Sidebar Stats Row ("All Functions 33 • Working X • New 12") -> exact y = 574..606
        drawCosmicBoxPatch(c, 19f, 574f, 305f, 606f, 11f * u, 0xFF0A1D4B.toInt(), 0x664FA8FF)
        label.textSize = 11.2f * u
        label.color = 0xFFDCEBFF.toInt()
        c.drawText("All Functions  33   •   Working  $workingCount   •   New  12", sx(162f), sy(594f), label)

        // 3. Live CPU / RAM / Battery Mini Gauges -> exact y = 611..667
        drawMiniMeter(c, 20f, 611f, 110f, 667f, "CPU", cpuPct, 0xFF42A8FF.toInt(), u)
        drawMiniMeter(c, 114f, 611f, 204f, 667f, "RAM", ramPct, 0xFF8C7AFF.toInt(), u)
        drawMiniMeter(c, 208f, 611f, 304f, 667f, "Battery", batPct, 0xFF2EE676.toInt(), u)

        // 4. Bottom-Left ULTRON Server Card (strictly inside [24..198, 684..780], clears robot completely!)
        tmp.set(sx(24f), sy(684f), sx(198f), sy(780f))
        fill.shader = serverShader
        c.drawRoundRect(tmp, 10f * u, 10f * u, fill)
        fill.shader = null

        val livePulse = 0.55f + 0.45f * sin(t * 3.5f)
        fill.color = if (Brain.active || hasAiKey) 0xFF2EE676.toInt() else 0xFFFF5266.toInt()
        fill.alpha = (165 + 90 * livePulse).toInt().coerceIn(0, 255)
        c.drawCircle(sx(40f), sy(705f), 5f * u, fill)
        fill.alpha = 255

        label.textAlign = Paint.Align.LEFT
        label.color = if (Brain.active || hasAiKey) 0xFF4ADE80.toInt() else 0xFFFF8E9B.toInt()
        label.textSize = 13.5f * u
        c.drawText(if (Brain.active) "AIRA Live" else if (hasAiKey) "Connected" else "Setup Key", sx(52f), sy(710f), label)

        label.color = Color.WHITE
        label.textSize = 16.5f * u
        c.drawText("ULTRON Server", sx(33f), sy(740f), label)

        label.color = 0xFF9AC8FF.toInt()
        label.textSize = 13f * u
        c.drawText("Online • $connectedStudios/5", sx(33f), sy(768f), label)
        label.textAlign = Paint.Align.CENTER
    }

    private fun drawCosmicPillPatch(c: Canvas, l: Float, t: Float, r: Float, b: Float, u: Float) {
        tmp.set(sx(l), sy(t), sx(r), sy(b))
        fill.shader = topPillShader
        c.drawRoundRect(tmp, 19f * u, 19f * u, fill)
        fill.shader = null
        line.color = 0x8856BAFF.toInt()
        line.strokeWidth = 1.2f * u
        c.drawRoundRect(tmp, 19f * u, 19f * u, line)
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
        fill.shader = meterShader
        c.drawRoundRect(tmp, 10f * u, 10f * u, fill)
        fill.shader = null
        line.color = 0x664FA8FF.toInt()
        line.strokeWidth = 1f * u
        c.drawRoundRect(tmp, 10f * u, 10f * u, line)

        label.textAlign = Paint.Align.LEFT
        label.color = 0xFF9AC8FF.toInt()
        label.textSize = 9.5f * u
        c.drawText(title, sx(l + 9f), sy(t + 17f), label)

        label.color = Color.WHITE
        label.textSize = 12.8f * u
        c.drawText("$pct%", sx(l + 9f), sy(t + 33f), label)
        label.textAlign = Paint.Align.CENTER

        val barL = sx(l + 9f)
        val barR = sx(r - 9f)
        val barT = sy(t + 40f)
        val barB = sy(t + 46f)
        tmp.set(barL, barT, barR, barB)
        fill.color = 0x33FFFFFF
        c.drawRoundRect(tmp, 3f * u, 3f * u, fill)
        tmp.right = barL + (barR - barL) * (pct.coerceIn(4, 100) / 100f)
        fill.color = barColor
        c.drawRoundRect(tmp, 3f * u, 3f * u, fill)
    }

    // ─── Layer 4: Sparks, Pre-Measured Border Trails, Interactions & Aligned Mic Wave ────

    private fun draw3DCosmicSparks(c: Canvas, t: Float, u: Float) {
        c.save()
        c.clipRect(centerClipRect)
        c.clipOutPath(airaOcclusionPath)
        for (i in 0 until 32) {
            val p = (t * (0.055f + (i % 5) * 0.011f) + i * 0.618f) % 1f
            val spiralAngle = p * 5.2f + i * 1.15f + t * 0.25f
            val spiralRad = (145f + (i % 7) * 28f) * (1.05f - p * 0.25f)
            val x = 668f + cos(spiralAngle) * spiralRad
            val y = 664f - p * 515f
            val zScale = 0.7f + 0.45f * (0.5f + 0.5f * sin(spiralAngle))
            fill.color = when (i % 4) {
                0 -> 0xFFFFC16B.toInt()
                1 -> 0xFFC084FF.toInt()
                2 -> 0xFF56BAFF.toInt()
                else -> 0xFF7AF2FF.toInt()
            }
            fill.alpha = (sin(p * 3.14159f) * (105f + ampSm * 135f) * zScale).toInt().coerceIn(0, 240)
            c.drawCircle(sx(x), sy(y), (1.1f + (i % 3) * 0.55f) * zScale * u, fill)
        }
        fill.alpha = 255
        c.restore()
    }

    private fun drawBorders(c: Canvas, t: Float, u: Float) {
        val boost = if (Brain.active) 1.55f else 1f
        for (b in borderMeasures) {
            val head = ((t * b.speed * boost + b.phase) % 1f) * b.len
            val tail = b.len * 0.14f
            val steps = 5
            for (s in 0 until steps) {
                val a1 = head - tail * (steps - s) / steps
                val b1 = head - tail * (steps - s - 1) / steps
                seg.reset()
                if (a1 < 0f) {
                    b.pm.getSegment(b.len + a1, b.len, seg, true)
                    if (b1 > 0f) b.pm.getSegment(0f, b1, seg, true)
                } else b.pm.getSegment(a1, b1, seg, true)
                line.color = b.glowCol
                line.alpha = 32 + s * 42
                line.strokeWidth = (4.2f - s * 0.3f) * u
                c.drawPath(seg, line)
                line.color = b.coreCol
                line.alpha = 70 + s * 44
                line.strokeWidth = 1.4f * u
                c.drawPath(seg, line)
            }
        }
        line.alpha = 255
    }

    private fun drawInteractionFeedback(c: Canvas, t: Float, u: Float) {
        if (Brain.active) {
            val pulse = 0.55f + 0.45f * sin(t * 5f)
            fill.color = 0xFF2EE676.toInt()
            fill.alpha = (165 + 90 * pulse).toInt().coerceIn(0, 255)
            c.drawCircle(sx(286f), sy(236f), 5.5f * u, fill)
            fill.alpha = 255
        }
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
        // Exact pixel center of baked Mic Orb & horizontal waveform in Dashboard_final_535d783f.webp
        val micX = sx(688f)
        val micY = sy(736f)

        c.save()
        c.clipRect(centerClipRect)

        val idlePulse = 0.45f + 0.20f * (0.5f + 0.5f * sin(t * 1.8f))
        val pulse = if (active || micPressed) 0.55f + 0.45f * (0.5f + 0.5f * sin(t * 4.2f)) else idlePulse
        for (ring in 0..2) {
            line.color = if (active) 0xFF38E66E.toInt() else 0xFF56BAFF.toInt()
            line.alpha = if (active || micPressed) 115 + ring * 38 else 40 + ring * 15
            line.strokeWidth = (1.2f + ring * 0.4f) * u
            val radius = (40f + ring * 10f + pulse * (3f + ring * 1.5f)) * u
            c.drawCircle(micX, micY, radius, line)
        }
        if (active) {
            for (k in 0..1) {
                val p = (t * 0.72f + k * 0.5f) % 1f
                line.color = 0xFF42F59B.toInt()
                line.alpha = ((1f - p) * 165f).toInt().coerceIn(0, 255)
                line.strokeWidth = 1.8f * u
                c.drawCircle(micX, micY, (42f + p * 34f) * u, line)
            }
        }

        // Waveform aligned dead-center along y=738f (matching the baked cyan waveform!)
        if (active || amp > 0.02f) {
            val mid = sy(738f)
            val x0 = sx(350f)
            val x1 = sx(1026f)
            val count = 66
            for (i in 0 until count) {
                val q = i / (count - 1f)
                val x = x0 + (x1 - x0) * q
                if (abs(x - micX) < sx(58f)) continue
                val phase = t * 8.5f + i * 0.54f
                val env = (0.20f + 0.80f * (1f - abs(q - 0.5f) * 1.85f)).coerceIn(0.12f, 1f)
                val movement = abs(sin(phase)) * (0.38f + amp * 0.62f)
                val h = (2.2f + movement * (9f + amp * 24f) * env) * u
                line.color = if (speaking) 0xFF66EEFF.toInt() else 0xFF38E66E.toInt()
                line.alpha = 225
                line.strokeWidth = 2.0f * u
                c.drawLine(x, mid - h, x, mid + h, line)
            }
        }
        line.alpha = 255

        // Clean pill label placed directly ABOVE the Mic Orb (never overlapping icon or "Plan Tasks")
        if (active || micPressed) {
            val state = when {
                speaking -> "AIRA SPEAKING"
                Brain.ready -> "AIRA LISTENING"
                else -> "CONNECTING TO AIRA"
            }
            label.color = if (speaking) 0xFF8FF4FF.toInt() else 0xFF4ADE80.toInt()
            label.textSize = 11.5f * u
            c.drawText(state, micX, sy(686f), label)
        }
        c.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val artX = event.x * 1536f / width.coerceAtLeast(1)
        val artY = event.y * 864f / height.coerceAtLeast(1)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                validDown = downX >= 0f && downY >= 0f && downX <= width && downY <= height
                micPressed = validDown && artX in 634f..742f && artY in 690f..782f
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
                    else if (artX in 340f..830f && artY in 135f..660f) onAction("chat")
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
 * Interactive Web Browser overlay aligned strictly inside the right Frost-White panel
 * of R.drawable.ultron_dashboard_blue (1536x864 normalized artboard), wrapping the live
 * WebView inside a clipped white container so it never spills onto toolbar or bottom shortcuts.
 */
@SuppressLint("ViewConstructor")
class CosmicBrowserOverlay(private val act: Context) : FrameLayout(act) {
    private val dn = resources.displayMetrics.density
    private fun dp(v: Float) = (v * dn).toInt()
    private var web: WebView? = WebAgent.web
    private val webFrame = FrameLayout(act)
    private val placeholder = TextView(act)
    private val statusLabel = TextView(act)
    private val urlBox = EditText(act)
    private val prog = View(act)
    private val spots = LinkedHashMap<String, TextView>()
    private val labels = HashMap<String, String>()
    private var expanded = false
    private var lastW = -1
    private var lastH = -1

    private val progCb: (Int) -> Unit = { p -> post { setProgress(p) } }
    private val urlCb: (String) -> Unit = { u -> post { if (!urlBox.hasFocus()) urlBox.setText(u) } }
    private val needWebCb: (String) -> Unit = { u ->
        post {
            val w = ensureWeb()
            if (u != "about:blank") w.loadUrl(u)
        }
    }

    private fun ensureWeb(): WebView {
        val existing = web
        if (existing != null) {
            if (existing.parent !== webFrame) {
                (existing.parent as? ViewGroup)?.removeView(existing)
                webFrame.addView(existing, 0, LayoutParams(-1, -1))
            }
            placeholder.visibility = View.GONE
            existing.visibility = View.VISIBLE
            return existing
        }
        val created = WebAgent.ensure(act)
        web = created
        (created.parent as? ViewGroup)?.removeView(created)
        webFrame.addView(created, 0, LayoutParams(-1, -1))
        placeholder.visibility = View.GONE
        created.visibility = View.VISIBLE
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

        // Strictly bounded & clipped white viewport container for WebView (zero spill!)
        webFrame.apply {
            clipChildren = true
            clipToPadding = true
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(10f).toFloat()
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        placeholder.apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            contentDescription = "Tap to open live Google browser"
            setOnClickListener { ensureWeb().loadUrl(WebAgent.HOME) }
        }
        webFrame.addView(placeholder, LayoutParams(-1, -1))
        addView(webFrame, LayoutParams(10, 10))

        web?.let { w ->
            (w.parent as? ViewGroup)?.removeView(w)
            webFrame.addView(w, 0, LayoutParams(-1, -1))
            placeholder.visibility = View.GONE
        }

        statusLabel.apply {
            text = WebAgent.status
            textSize = 9.2f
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
            textSize = 11f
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
        val nw = w.coerceAtLeast(1)
        val nh = h.coerceAtLeast(1)
        val existing = v.layoutParams as? LayoutParams
        if (existing != null &&
            existing.leftMargin == x &&
            existing.topMargin == y &&
            existing.width == nw &&
            existing.height == nh
        ) return
        val lp = existing ?: LayoutParams(nw, nh, Gravity.TOP or Gravity.START)
        lp.gravity = Gravity.TOP or Gravity.START
        lp.width = nw
        lp.height = nh
        lp.leftMargin = x
        lp.topMargin = y
        v.layoutParams = lp
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w > 0 && h > 0 && (w != lastW || h != lastH)) {
            lastW = w
            lastH = h
            // Post relayout so we never mutate LayoutParams synchronously inside performLayout()
            post { if (isAttachedToWindow) relayout() }
        }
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
            art(statusLabel, 1136f, 162f, 1390f, 184f)

            // Exact white Google viewport cleanly ABOVE the bottom 4 shortcuts (y=309..754)
            webFrame.background = GradientDrawable().apply {
                setColor(if (web != null) Color.WHITE else Color.TRANSPARENT)
                cornerRadius = dp(10f).toFloat()
            }
            art(webFrame, 1080f, 309f, 1508f, 754f)
            web?.let { w ->
                w.scaleX = 1f
                w.scaleY = 1f
            }

            urlBox.setTextColor(0xFF0C1C44.toInt())
            urlBox.background = ColorDrawable(0xFFF2F6FE.toInt())
            art(urlBox, 1112f, 200f, 1416f, 238f)
            art(prog, 1080f, 303f, 1508f, 307f)

            val r = mapOf(
                "back" to floatArrayOf(1080f, 254f, 1138f, 298f),
                "fwd" to floatArrayOf(1140f, 254f, 1198f, 298f),
                "reload" to floatArrayOf(1200f, 254f, 1258f, 298f),
                "home" to floatArrayOf(1260f, 254f, 1318f, 298f),
                "star" to floatArrayOf(1320f, 254f, 1378f, 298f),
                "dl" to floatArrayOf(1380f, 254f, 1438f, 298f),
                "full" to floatArrayOf(1442f, 254f, 1508f, 298f),
                "go" to floatArrayOf(1428f, 198f, 1510f, 240f),
                // Exact bottom shortcut pills (y=762..802) cleanly below webFrame!
                "sh_home" to floatArrayOf(1080f, 762f, 1182f, 802f),
                "sh_yt" to floatArrayOf(1186f, 762f, 1310f, 802f),
                "sh_gpt" to floatArrayOf(1314f, 762f, 1448f, 802f),
                "sh_plus" to floatArrayOf(1452f, 762f, 1510f, 802f),
                "w_min" to floatArrayOf(1396f, 136f, 1432f, 168f),
                "w_max" to floatArrayOf(1434f, 136f, 1470f, 168f),
                "w_close" to floatArrayOf(1474f, 136f, 1510f, 168f)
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
            webFrame.background = ColorDrawable(Color.WHITE)
            place(webFrame, 0, tb + m, width, height - tb - m)
            web?.let { w ->
                w.scaleX = 1f
                w.scaleY = 1f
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
        post { if (isAttachedToWindow) relayout() }
    }

    override fun onDetachedFromWindow() {
        if (WebAgent.onProgress === progCb) WebAgent.onProgress = null
        if (WebAgent.onUrl === urlCb) WebAgent.onUrl = null
        if (WebAgent.onNeedWeb === needWebCb) WebAgent.onNeedWeb = null
        super.onDetachedFromWindow()
    }
}
