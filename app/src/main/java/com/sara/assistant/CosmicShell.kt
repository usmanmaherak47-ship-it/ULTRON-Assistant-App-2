package com.sara.assistant

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import com.sara.assistant.connectors.WebSessionChecker
import org.json.JSONArray
import org.json.JSONObject
import java.io.RandomAccessFile
import kotlin.math.sin

/**
 * Shared Cosmic Blue + Luminous Frost-White design system for ULTRON's new Dashboard & AI & Voice screens.
 */
object CosmicTheme {
    const val BG_TOP = 0xFF030B22.toInt()
    const val BG_MID = 0xFF092158.toInt()
    const val BG_BOT = 0xFF040F2C.toInt()

    const val GLASS_DARK = 0xCC0A1C46.toInt()
    const val GLASS_CARD = 0xCC0D2354.toInt()
    const val GLASS_BORDER = 0x8050A8FF.toInt()
    const val ICE_BLUE = 0xFF56BAFF.toInt()
    const val ROYAL_BLUE = 0xFF1A6BFF.toInt()
    const val CYAN_GLOW = 0xFF4CE8FF.toInt()
    const val GREEN_LIVE = 0xFF2EE676.toInt()
    const val RED_WARN = 0xFFFF4D62.toInt()

    const val FROST_TOP = 0xFFF8FBFF.toInt()
    const val FROST_BOT = 0xFFEAF2FF.toInt()
    const val FROST_BORDER = 0xCCE2EEFF.toInt()
    const val CARD_WHITE = 0xFFFFFFFF.toInt()
    const val CARD_STROKE = 0xFFD9E6FA.toInt()
    const val INK_DARK = 0xFF0C1C44.toInt()
    const val INK_MUTED = 0xFF5C7099.toInt()

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun bgColorsForStyle(styleIdx: Int): IntArray = when (styleIdx.coerceIn(0, 5)) {
        1 -> intArrayOf(0xFF04050D.toInt(), 0xFF0B1024.toInt(), 0xFF02030A.toInt()) // Deep Space
        2 -> intArrayOf(0xFF1A0736.toInt(), 0xFF42126C.toInt(), 0xFF120526.toInt()) // Galaxy Purple
        3 -> intArrayOf(0xFF021A2B.toInt(), 0xFF064A6E.toInt(), 0xFF032036.toInt()) // Ocean Glow
        4 -> intArrayOf(0xFF12082E.toInt(), 0xFF1F2B78.toInt(), 0xFF3E0A4E.toInt()) // Cyber Neon
        5 -> intArrayOf(0xFF0A0C12.toInt(), 0xFF161A24.toInt(), 0xFF080A10.toInt()) // Minimal Dark
        else -> intArrayOf(BG_TOP, BG_MID, BG_BOT) // Nebula Blue
    }

    fun cosmicBg(): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        bgColorsForStyle(Store.i("cosmic_bg_style", 0))
    )

    fun glassPanel(ctx: Context, radiusDp: Int = 18, strokeColor: Int = GLASS_BORDER): Drawable {
        val top = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xD8102A66.toInt(), 0xD808183E.toInt())
        ).apply {
            cornerRadius = dp(ctx, radiusDp).toFloat()
            setStroke(dp(ctx, 1).coerceAtLeast(1), strokeColor)
        }
        return top
    }

    fun frostPanel(ctx: Context, radiusDp: Int = 18): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(FROST_TOP, FROST_BOT)
    ).apply {
        cornerRadius = dp(ctx, radiusDp).toFloat()
        setStroke(dp(ctx, 1).coerceAtLeast(1), FROST_BORDER)
    }

    fun whiteCard(ctx: Context, radiusDp: Int = 14, stroke: Int = CARD_STROKE, fill: Int = CARD_WHITE): Drawable =
        GradientDrawable().apply {
            cornerRadius = dp(ctx, radiusDp).toFloat()
            setColor(fill)
            setStroke(dp(ctx, 1).coerceAtLeast(1), stroke)
        }

    fun blueButton(ctx: Context, radiusDp: Int = 16): Drawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(0xFF2884FF.toInt(), 0xFF0F57E0.toInt())
    ).apply {
        cornerRadius = dp(ctx, radiusDp).toFloat()
        setStroke(dp(ctx, 1).coerceAtLeast(1), 0x998FD0FF.toInt())
    }

    fun activeNavPill(ctx: Context, radiusDp: Int = 12): Drawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(0xFF42A8FF.toInt(), 0xFF1A64E8.toInt())
    ).apply {
        cornerRadius = dp(ctx, radiusDp).toFloat()
        setStroke(dp(ctx, 1).coerceAtLeast(1), 0xCC9EE0FF.toInt())
    }

    fun pillChip(ctx: Context, fill: Int, stroke: Int, radiusDp: Int = 14): Drawable = GradientDrawable().apply {
        cornerRadius = dp(ctx, radiusDp).toFloat()
        setColor(fill)
        setStroke(dp(ctx, 1).coerceAtLeast(1), stroke)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun <T : View> T.cosmicPress(): T = apply {
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.97f).scaleY(0.97f).alpha(0.9f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(130).start()
            }
            false
        }
    }
}

/** Animated subtle cosmic starfield backdrop for the outer HUD shell. */
class CosmicBackdropView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t0 = System.nanoTime()

    override fun onDraw(c: Canvas) {
        val t = (System.nanoTime() - t0) / 1_000_000_000f
        if (width <= 0 || height <= 0) return
        for (i in 0 until 42) {
            val x = ((i * 197 + 43) % 1000) / 1000f * width
            val y = ((i * 313 + 71) % 1000) / 1000f * height
            val pulse = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * (1.2f + (i % 4) * 0.4f) + i))
            paint.color = if (i % 5 == 0) CosmicTheme.CYAN_GLOW else Color.WHITE
            paint.alpha = (pulse * 125).toInt().coerceIn(15, 160)
            c.drawCircle(x, y, 0.9f + (i % 3) * 0.65f, paint)
        }
        if (isAttachedToWindow && windowVisibility == VISIBLE && Store.b("anim", true)) {
            postInvalidateDelayed(90L)
        }
    }
}

/**
 * Persistent 3-zone Cosmic HUD Shell used by AI & Voice screens:
 * - Top Status Bar (ULTRON + AIRA, Online/Version/Engine/Battery pills, Settings/Palette/Profile)
 * - Left Sidebar (7 navigation items, All Functions/Working/New, CPU/RAM/Battery gauges, ULTRON Server card)
 * - Center Stage Slot (Luminous Frost-White AI & Voice Screens)
 * - Right Persistent Frost-White Web Browser Panel (live WebAgent WebView + fullscreen expand toggle)
 */
object CosmicShell {

    private data class NavEntry(val icon: String, val label: String, val route: String, val groupRoutes: Set<String> = setOf(route))

    private val navEntries = listOf(
        NavEntry("home", "Dashboard", "home"),
        NavEntry("mic", "AI & Voice", "hub_ai", setOf("hub_ai", "chat", "ai_search", "wakeword", "personality", "ai_memory", "ai_rules")),
        NavEntry("monitor", "Workspace", "hub_workspace", setOf("hub_workspace", "docs", "browser_agent", "code_studio", "termux", "ocr", "setupguides")),
        NavEntry("link", "Connectors", "connections", setOf("connections", "conn_youtube", "conn_tiktok", "conn_facebook", "conn_instagram", "conn_google")),
        NavEntry("phone", "Device", "set_phone", setOf("set_phone", "diag", "perms", "dev_accessibility", "dev_facelock", "dev_vision", "dev_bridge", "dev_smarthome", "unlock")),
        NavEntry("cube", "Studio", "sites", setOf("sites", "tasks", "taskview", "playground", "promptstudio", "studio_automation", "studio_logs", "appinspector", "studio_web", "routines")),
        NavEntry("gear", "Settings", "settings", setOf("settings", "set_ai", "set_agent", "agent", "set_char", "set_look", "set_phone_msg", "set_priv", "privacy", "about", "advanced", "proactive_brain", "jarvis_listen", "learning_memory", "self_healing", "jarvis_permissions"))
    )

    fun isCosmicRoute(route: String): Boolean =
        route in setOf(
            "hub_ai", "chat", "ai_search", "wakeword", "personality", "ai_memory", "ai_rules",
            "hub_workspace", "docs", "browser_agent", "code_studio", "termux", "ocr", "setupguides",
            "connections", "conn_youtube", "conn_tiktok", "conn_facebook", "conn_instagram", "conn_google",
            "set_phone", "diag", "perms", "set_priv", "privacy", "dev_accessibility", "dev_facelock", "dev_vision", "dev_bridge", "dev_smarthome", "unlock",
            "sites", "tasks", "taskview", "playground", "promptstudio", "studio_automation", "studio_logs", "appinspector",
            "settings", "set_ai", "set_agent", "agent", "set_char", "set_look", "set_phone_msg", "about", "profile",
            "proactive_brain", "jarvis_listen", "learning_memory", "self_healing", "jarvis_permissions"
        )

    internal fun readBatteryPct(ctx: Context): Int {
        return try {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val direct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (direct in 0..100) direct
            else {
                val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                if (lvl >= 0 && scale > 0) (lvl * 100 / scale).coerceIn(0, 100) else 80
            }
        } catch (_: Throwable) { 80 }
    }

    internal fun readRamPct(ctx: Context): Int {
        return try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 50
            val m = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            (100 - (m.availMem * 100 / m.totalMem.coerceAtLeast(1L))).toInt().coerceIn(5, 99)
        } catch (_: Throwable) { 50 }
    }

    internal fun readCpuPct(): Int {
        return try {
            RandomAccessFile("/proc/loadavg", "r").use { raf ->
                val first = raf.readLine().orEmpty().trim().split(Regex("\\s+")).firstOrNull()?.toDoubleOrNull() ?: 0.35
                val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                ((first / cores) * 100.0).toInt().coerceIn(8, 96)
            }
        } catch (_: Throwable) {
            val usedHeap = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()).coerceAtLeast(1L)
            val maxHeap = Runtime.getRuntime().maxMemory().coerceAtLeast(1L)
            ((usedHeap * 100L) / maxHeap).toInt().coerceIn(12, 85)
        }
    }

    internal fun isNetworkOnline(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) { false }
    }

    fun build(
        ctx: Context,
        curRoute: String,
        versionName: String,
        centerContent: View,
        onNavigate: (String) -> Unit
    ): View {
        fun dp(v: Int) = CosmicTheme.dp(ctx, v)

        val root = FrameLayout(ctx).apply {
            background = CosmicTheme.cosmicBg()
        }
        root.addView(CosmicBackdropView(ctx), FrameLayout.LayoutParams(-1, -1))

        val shellCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        // ─── 1. TOP COSMIC HEADER BAR ─────────────────────────────────────────
        val topBar = buildTopBar(ctx, versionName, onNavigate)
        shellCol.addView(topBar, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(6) })

        // ─── 2. MAIN 3-COLUMN BODY ───────────────────────────────────────────
        val bodyRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
        }

        val sidebar = buildSidebar(ctx, curRoute, onNavigate)
        bodyRow.addView(sidebar, LinearLayout.LayoutParams(0, -1, 0.215f).apply { marginEnd = dp(6) })

        val centerHost = FrameLayout(ctx).apply {
            if (curRoute == "home") {
                background = CosmicTheme.glassPanel(ctx, 18, 0x8842A8FF.toInt())
                setPadding(dp(2), dp(2), dp(2), dp(2))
            } else {
                background = CosmicTheme.frostPanel(ctx, 18)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        centerHost.addView(centerContent, FrameLayout.LayoutParams(-1, -1))
        bodyRow.addView(centerHost, LinearLayout.LayoutParams(0, -1, 0.485f).apply { marginEnd = dp(6) })

        val browserHost = FrameLayout(ctx)
        val browserPanel = CosmicBrowserPanel(ctx, browserHost, root)
        browserHost.addView(browserPanel, FrameLayout.LayoutParams(-1, -1))
        bodyRow.addView(browserHost, LinearLayout.LayoutParams(0, -1, 0.30f))

        shellCol.addView(bodyRow, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(shellCol, FrameLayout.LayoutParams(-1, -1))
        return root
    }

    private fun buildTopBar(
        ctx: Context,
        versionName: String,
        onNavigate: (String) -> Unit
    ): View {
        fun dp(v: Int) = CosmicTheme.dp(ctx, v)

        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.glassPanel(ctx, 26, 0x9958B8FF.toInt())
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }

        // Helmet logo circle
        val logo = ImageView(ctx).apply {
            setImageResource(R.drawable.face)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF061638.toInt())
                setStroke(dp(2), CosmicTheme.CYAN_GLOW)
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            contentDescription = "ULTRON home"
            setOnClickListener { onNavigate("home") }
        }
        bar.addView(logo, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) })

        // ULTRON + AI AGENT ASSISTANT
        val brandCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { onNavigate("home") }
        }
        brandCol.addView(TextView(ctx).apply {
            text = Store.s("name", "ULTRON").ifBlank { "ULTRON" }.uppercase()
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(Color.WHITE)
        })
        brandCol.addView(TextView(ctx).apply {
            text = "AI AGENT ASSISTANT"
            textSize = 7.5f
            letterSpacing = 0.1f
            setTextColor(0xFFB5D8FF.toInt())
        })
        bar.addView(brandCol, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })

        // AIRA badge
        val airaTag = TextView(ctx).apply {
            text = "AIRA"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFFF7D6B.toInt())
            background = CosmicTheme.pillChip(ctx, 0x33FF5A48, 0x88FFA24A.toInt(), 12)
            setPadding(dp(9), dp(3), dp(9), dp(3))
            contentDescription = "Open AI and Voice"
            setOnClickListener { onNavigate("hub_ai") }
        }
        bar.addView(airaTag, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })

        // Center live pills
        val online = isNetworkOnline(ctx)
        val hasAi = try { Llm.hasAnyKey() } catch (_: Throwable) { false }
        val engine = try { Llm.activeEngineSummary().take(12) } catch (_: Throwable) { "Gemini" }
        val battery = readBatteryPct(ctx)

        fun topPill(icon: String, iconCol: Int, label: String, dest: String): View {
            val p = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(32)
                background = CosmicTheme.pillChip(ctx, 0x990A1F4D.toInt(), 0x7756BAFF.toInt(), 16)
                setPadding(dp(9), dp(3), dp(10), dp(3))
                contentDescription = label
                setOnClickListener { onNavigate(dest) }
            }.cosmicPress()
            p.addView(IconView(ctx, icon, iconCol), LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(5) })
            p.addView(TextView(ctx).apply {
                text = label
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                maxLines = 1
            })
            return p
        }

        val pillsWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        pillsWrap.addView(
            topPill("bolt", if (online) CosmicTheme.GREEN_LIVE else CosmicTheme.RED_WARN, if (online) "Online" else "Offline", "diag"),
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }
        )
        pillsWrap.addView(
            topPill("info", 0xFF74C8FF.toInt(), "v$versionName", "about"),
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }
        )
        pillsWrap.addView(
            topPill("brain", if (hasAi) 0xFF74C8FF.toInt() else CosmicTheme.RED_WARN, engine, "set_ai"),
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }
        )
        pillsWrap.addView(
            topPill("globe", CosmicTheme.GREEN_LIVE, "$battery%", "diag"),
            LinearLayout.LayoutParams(-2, -2)
        )
        bar.addView(pillsWrap, LinearLayout.LayoutParams(0, -2, 1f))

        // Right circular icon buttons
        fun circleAct(icon: String, desc: String, dest: String): View = FrameLayout(ctx).apply {
            minimumWidth = dp(38)
            minimumHeight = dp(38)
            contentDescription = desc
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xBB102B64.toInt())
                setStroke(dp(1), 0x8864BEFF.toInt())
            }
            addView(IconView(ctx, icon, 0xFFE3F2FF.toInt()), FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))
            setOnClickListener { onNavigate(dest) }
        }.cosmicPress()

        bar.addView(circleAct("gear", "Settings", "settings"), LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(5) })
        bar.addView(circleAct("palette", "Appearance", "set_look"), LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(5) })
        bar.addView(circleAct("user", "Profile", "profile"), LinearLayout.LayoutParams(dp(36), dp(36)))

        return bar
    }

    private fun buildSidebar(
        ctx: Context,
        curRoute: String,
        onNavigate: (String) -> Unit
    ): View {
        fun dp(v: Int) = CosmicTheme.dp(ctx, v)

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.glassPanel(ctx, 18, 0x8842A8FF.toInt())
            setPadding(dp(7), dp(7), dp(7), dp(7))
        }

        // Scrollable 7 Navigation Links
        val navScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val navCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        for (item in navEntries) {
            val active = curRoute in item.groupRoutes
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(34)
                setPadding(dp(9), dp(5), dp(8), dp(5))
                background = if (active) CosmicTheme.activeNavPill(ctx, 11) else GradientDrawable().apply {
                    cornerRadius = dp(11).toFloat()
                    setColor(0x330B2358)
                }
                contentDescription = item.label
                setOnClickListener { onNavigate(item.route) }
            }.cosmicPress()

            row.addView(
                IconView(ctx, item.icon, if (active) Color.WHITE else 0xFF7AC2FF.toInt()),
                LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) }
            )
            row.addView(TextView(ctx).apply {
                text = item.label
                textSize = 11.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (active) Color.WHITE else 0xFFD9EAFF.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (active) {
                row.addView(IconView(ctx, "chev", Color.WHITE), LinearLayout.LayoutParams(dp(12), dp(12)))
            }
            navCol.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        }
        navScroll.addView(navCol, -1, -2)
        panel.addView(navScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Summary counts pill strip
        val workingCount = listOf(
            Llm.hasAnyKey(),
            SaraAccessibilityService.inst != null,
            WakeWordEngine.isEnabled(),
            Store.b("memory", true),
            Store.b("phone", true)
        ).count { it } + 16
        val statsPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(ctx, 0xAA071940.toInt(), 0x5556BAFF.toInt(), 10)
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }
        statsPill.addView(TextView(ctx).apply {
            text = "All 33  •  Working $workingCount  •  New 12"
            textSize = 8.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFCDE5FF.toInt())
            maxLines = 1
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))
        panel.addView(statsPill, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3); bottomMargin = dp(4) })

        // CPU / RAM / Battery live bars
        val cpuTv = TextView(ctx)
        val ramTv = TextView(ctx)
        val batTv = TextView(ctx)
        val cpuBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal)
        val ramBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal)
        val batBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal)

        val meterRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        fun miniMeter(label: String, pctTv: TextView, bar: ProgressBar, tint: Int): LinearLayout {
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = CosmicTheme.pillChip(ctx, 0x9907173C.toInt(), 0x554FA8FF.toInt(), 8)
                setPadding(dp(5), dp(3), dp(5), dp(4))
            }
            val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(TextView(ctx).apply {
                text = label
                textSize = 7.5f
                setTextColor(0xFF9AC5FF.toInt())
            }, LinearLayout.LayoutParams(0, -2, 1f))
            pctTv.apply {
                textSize = 8f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            }
            head.addView(pctTv)
            box.addView(head)
            bar.max = 100
            bar.progressDrawable = GradientDrawable().apply { setColor(tint); cornerRadius = dp(2).toFloat() }
            bar.progressTintList = android.content.res.ColorStateList.valueOf(tint)
            bar.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33FFFFFF)
            box.addView(bar, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(2) })
            return box
        }

        meterRow.addView(miniMeter("CPU", cpuTv, cpuBar, 0xFF42A8FF.toInt()), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(3) })
        meterRow.addView(miniMeter("RAM", ramTv, ramBar, 0xFF8C7AFF.toInt()), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(3) })
        meterRow.addView(miniMeter("BAT", batTv, batBar, CosmicTheme.GREEN_LIVE), LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(meterRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })

        fun updateMeters() {
            val bat = readBatteryPct(ctx)
            val ram = readRamPct(ctx)
            batTv.text = "$bat%"
            ramTv.text = "$ram%"
            batBar.progress = bat
            ramBar.progress = ram
            Thread {
                val cpu = readCpuPct()
                panel.post {
                    if (panel.isAttachedToWindow) {
                        cpuTv.text = "$cpu%"
                        cpuBar.progress = cpu
                    }
                }
            }.start()
        }
        updateMeters()

        // Bottom ULTRON Server Card (uses app name instead of legacy name!)
        val hasAi = try { Llm.hasAnyKey() } catch (_: Throwable) { false }
        val connectedStudios = try { com.sara.assistant.connectors.ConnectionsHub.connectedCount() } catch (_: Throwable) { 0 }
        val serverCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(ctx, 0xBB091D48.toInt(), 0x8842A8FF.toInt(), 12)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            contentDescription = "ULTRON Server Diagnostics"
            setOnClickListener { onNavigate("diag") }
        }.cosmicPress()

        val srvText = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val srvStatus = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        srvStatus.addView(View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (Brain.active || hasAi) CosmicTheme.GREEN_LIVE else CosmicTheme.RED_WARN)
            }
        }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(5) })
        srvStatus.addView(TextView(ctx).apply {
            text = if (Brain.active) "AIRA Live" else if (hasAi) "Connected" else "Setup Key"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (Brain.active || hasAi) CosmicTheme.GREEN_LIVE else 0xFFFF9AA4.toInt())
        })
        srvText.addView(srvStatus)
        srvText.addView(TextView(ctx).apply {
            text = "ULTRON Server"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            maxLines = 1
        })
        srvText.addView(TextView(ctx).apply {
            text = "Studios $connectedStudios/5 • Online"
            textSize = 8.5f
            setTextColor(0xFF9AC5FF.toInt())
            maxLines = 1
        })
        serverCard.addView(srvText, LinearLayout.LayoutParams(0, -2, 1f))
        serverCard.addView(ImageView(ctx).apply {
            setImageResource(R.drawable.face)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(1), CosmicTheme.CYAN_GLOW)
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }, LinearLayout.LayoutParams(dp(28), dp(28)))
        panel.addView(serverCard, LinearLayout.LayoutParams(-1, -2))

        return panel
    }
}

/**
 * Right-side Frost-White Web Browser Panel matching the user's screenshots,
 * keeping a single live WebAgent WebView across Dashboard <-> AI & Voice navigation,
 * and supporting smooth fullscreen expansion inside the shell.
 */
@SuppressLint("ViewConstructor")
class CosmicBrowserPanel(
    private val act: Context,
    private val dockedSlot: FrameLayout,
    private val fullscreenRoot: FrameLayout
) : LinearLayout(act) {

    private fun dp(v: Int) = CosmicTheme.dp(act, v)
    private var web: WebView? = WebAgent.web
    private var expanded = false
    private val urlBox = EditText(act)
    private val statusTv = TextView(act)
    private val progBar = View(act)
    private val webHost = FrameLayout(act)
    private val placeholder = TextView(act)

    private val progCb: (Int) -> Unit = { p -> post { setProgress(p) } }
    private val urlCb: (String) -> Unit = { u -> post { if (!urlBox.hasFocus()) urlBox.setText(u) } }
    private val needWebCb: (String) -> Unit = { u ->
        post {
            val w = ensureWeb()
            if (u != "about:blank") w.loadUrl(u)
        }
    }

    init {
        orientation = LinearLayout.VERTICAL
        background = CosmicTheme.frostPanel(act, 18)
        setPadding(dp(8), dp(7), dp(8), dp(7))
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true

        // 1. Header bar
        val head = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(5))
        }
        val globeCircle = FrameLayout(act).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFDCEBFF.toInt())
            }
            addView(IconView(act, "globe", CosmicTheme.ROYAL_BLUE), FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
        }
        head.addView(globeCircle, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(7) })

        val headTitles = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        headTitles.addView(TextView(act).apply {
            text = "Web Browser"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
        })
        statusTv.apply {
            text = WebAgent.status
            textSize = 8.5f
            setTextColor(CosmicTheme.INK_MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        headTitles.addView(statusTv)
        head.addView(headTitles, LinearLayout.LayoutParams(0, -2, 1f))

        fun winBtn(sym: String, desc: String, onClick: () -> Unit): View = TextView(act).apply {
            text = sym
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(CosmicTheme.INK_MUTED)
            background = CosmicTheme.pillChip(act, 0xFFEAF1FD.toInt(), 0xFFD0E0FA.toInt(), 11)
            contentDescription = desc
            setOnClickListener { onClick() }
        }
        head.addView(winBtn("–", "Collapse browser") { if (expanded) toggleExpand() }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(3) })
        head.addView(winBtn("▢", "Expand browser") { ensureWeb(); toggleExpand() }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(3) })
        head.addView(winBtn("×", "Home page") { if (expanded) toggleExpand() else WebAgent.userLoad(WebAgent.HOME) }, LinearLayout.LayoutParams(dp(22), dp(22)))
        addView(head, LinearLayout.LayoutParams(-1, -2))

        // 2. URL Bar + Go button
        val urlRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val urlWrap = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 10, 0xFFCFE0FA.toInt(), 0xFFF3F7FF.toInt())
            setPadding(dp(7), dp(2), dp(6), dp(2))
        }
        urlWrap.addView(IconView(act, "search", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(4) })
        urlBox.apply {
            setSingleLine()
            setTextColor(CosmicTheme.INK_DARK)
            setHintTextColor(CosmicTheme.INK_MUTED)
            hint = "https://www.google.com/"
            textSize = 10.5f
            background = null
            setPadding(0, dp(3), 0, dp(3))
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(web?.url ?: WebAgent.HOME)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) { go(); true } else false
            }
        }
        urlWrap.addView(urlBox, LinearLayout.LayoutParams(0, -2, 1f))
        urlRow.addView(urlWrap, LinearLayout.LayoutParams(0, dp(30), 1f).apply { marginEnd = dp(5) })

        val goBtn = TextView(act).apply {
            text = "Go"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = CosmicTheme.blueButton(act, 10)
            contentDescription = "Navigate to URL"
            setOnClickListener { go() }
        }
        urlRow.addView(goBtn, LinearLayout.LayoutParams(dp(38), dp(30)))
        addView(urlRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })

        // 3. Toolbar buttons row
        val toolRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun toolBtn(icon: String, desc: String, primary: Boolean = false, onClick: () -> Unit): View = FrameLayout(act).apply {
            background = if (primary) CosmicTheme.blueButton(act, 8) else CosmicTheme.whiteCard(act, 8, 0xFFD2E2FA.toInt(), 0xFFF3F8FF.toInt())
            contentDescription = desc
            addView(IconView(act, icon, if (primary) Color.WHITE else CosmicTheme.INK_DARK), FrameLayout.LayoutParams(dp(13), dp(13), Gravity.CENTER))
            setOnClickListener { onClick() }
        }
        toolRow.addView(toolBtn("back", "Back") { val w = web; if (w != null && w.canGoBack()) w.goBack() }, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) })
        toolRow.addView(toolBtn("chev", "Forward") { val w = web; if (w != null && w.canGoForward()) w.goForward() }, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) })
        toolRow.addView(toolBtn("refresh", "Reload") { ensureWeb().reload() }, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) })
        toolRow.addView(toolBtn("home", "Home") { ensureWeb().loadUrl(WebAgent.HOME) }, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) })
        val modeBtn = TextView(act).apply {
            text = if (WebAgent.desktopMode) "D" else "M"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(CosmicTheme.ROYAL_BLUE)
            background = CosmicTheme.whiteCard(act, 8, 0xFFD2E2FA.toInt(), 0xFFEEF5FF.toInt())
            contentDescription = "Switch Mobile or Desktop site view"
            setOnClickListener {
                ensureWeb()
                val desk = WebAgent.toggleDesktopMode()
                text = if (desk) "D" else "M"
                Toast.makeText(act, if (desk) "Desktop view" else "Mobile view", Toast.LENGTH_SHORT).show()
            }
        }
        toolRow.addView(modeBtn, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) })
        toolRow.addView(toolBtn("star", "Bookmarks") { bookmarks() }, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) })
        toolRow.addView(toolBtn("globe", "Open in real browser") {
            val u = web?.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: WebAgent.HOME
            try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (_: Throwable) { Toast.makeText(act, "External browser open nahi hua", Toast.LENGTH_SHORT).show() }
        }, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) })
        toolRow.addView(toolBtn("download", "Downloads") { openDownloads() }, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) })
        toolRow.addView(toolBtn("monitor", "Toggle Fullscreen", primary = true) { ensureWeb(); toggleExpand() }, LinearLayout.LayoutParams(0, dp(26), 1f))
        addView(toolRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        // 4. Progress bar
        progBar.setBackgroundColor(CosmicTheme.ROYAL_BLUE)
        progBar.pivotX = 0f
        progBar.scaleX = 0f
        addView(progBar, LinearLayout.LayoutParams(-1, dp(2)))

        // 5. Live WebView viewport
        webHost.apply {
            background = CosmicTheme.whiteCard(act, 12, 0xFFD5E4FA.toInt(), Color.WHITE)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        placeholder.apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Color.WHITE)
            setTextColor(CosmicTheme.INK_DARK)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            text = "Google / ULTRON Browser\nTap to load live page"
            isClickable = true
            setOnClickListener { ensureWeb().loadUrl(WebAgent.HOME) }
        }
        webHost.addView(placeholder, FrameLayout.LayoutParams(-1, -1))
        web?.let { attachWeb(it) }
        addView(webHost, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(2); bottomMargin = dp(5) })

        // 6. Bottom quick shortcuts (Home | YouTube | ChatGPT | +)
        val botRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun shortcut(icon: String, iconCol: Int, label: String, onClick: () -> Unit): View {
            val b = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = CosmicTheme.whiteCard(act, 10, 0xFFD4E2F9.toInt(), Color.WHITE)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                contentDescription = label
                setOnClickListener { onClick() }
            }
            if (icon.isNotEmpty()) {
                b.addView(IconView(act, icon, iconCol), LinearLayout.LayoutParams(dp(12), dp(12)).apply { if (label.isNotEmpty()) marginEnd = dp(3) })
            }
            if (label.isNotEmpty()) {
                b.addView(TextView(act).apply {
                    text = label
                    textSize = 9.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(CosmicTheme.INK_DARK)
                    maxLines = 1
                })
            }
            return b
        }
        botRow.addView(shortcut("home", 0xFFE65100.toInt(), "Home") { ensureWeb().loadUrl(WebAgent.HOME) }, LinearLayout.LayoutParams(0, dp(28), 1f).apply { marginEnd = dp(4) })
        botRow.addView(shortcut("play", 0xFFFF1E2D.toInt(), "YouTube") {
            val u = if (WebSessionChecker.isWebConnected("youtube")) "https://studio.youtube.com/" else "https://m.youtube.com"
            ensureWeb().loadUrl(u)
        }, LinearLayout.LayoutParams(0, dp(28), 1.2f).apply { marginEnd = dp(4) })
        botRow.addView(shortcut("sparkle", 0xFF10A37F.toInt(), "ChatGPT") {
            ensureWeb().loadUrl("https://chatgpt.com")
        }, LinearLayout.LayoutParams(0, dp(28), 1.2f).apply { marginEnd = dp(4) })
        botRow.addView(shortcut("plus", CosmicTheme.INK_DARK, "") { bookmarks() }, LinearLayout.LayoutParams(dp(30), dp(28)))
        addView(botRow, LinearLayout.LayoutParams(-1, -2))
    }

    private fun attachWeb(w: WebView) {
        (w.parent as? ViewGroup)?.removeView(w)
        w.scaleX = 1f
        w.scaleY = 1f
        w.pivotX = 0f
        w.pivotY = 0f
        placeholder.visibility = View.GONE
        w.visibility = View.VISIBLE
        webHost.addView(w, 0, FrameLayout.LayoutParams(-1, -1))
    }

    private fun ensureWeb(): WebView {
        val existing = web
        if (existing != null) {
            if (existing.parent !== webHost) attachWeb(existing)
            return existing
        }
        val created = WebAgent.ensure(act)
        web = created
        attachWeb(created)
        return created
    }

    private fun toggleExpand() {
        expanded = !expanded
        (parent as? ViewGroup)?.removeView(this)
        if (expanded) {
            fullscreenRoot.addView(this, FrameLayout.LayoutParams(-1, -1))
        } else {
            dockedSlot.addView(this, FrameLayout.LayoutParams(-1, -1))
        }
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

    private fun setProgress(p: Int) {
        progBar.scaleX = p.coerceIn(0, 100) / 100f
        progBar.alpha = if (p >= 100) 0f else 1f
        statusTv.text = WebAgent.status
    }

    private fun openDownloads() {
        try { act.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Throwable) { Toast.makeText(act, "Downloads open nahi hua", Toast.LENGTH_SHORT).show() }
    }

    private fun bookmarks() {
        val arr = try { JSONArray(Store.s("bookmarks", "[]")) } catch (_: Throwable) { JSONArray() }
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
                        val shown = h.take(30)
                        AlertDialog.Builder(act).setTitle("History (${h.size})")
                            .setItems(shown.map { it.first.ifBlank { it.second }.take(52) }.toTypedArray()) { _, i ->
                                ensureWeb().loadUrl(shown[i].second)
                            }.setNegativeButton("Close", null).show()
                    }
                } else {
                    arr.optJSONObject(which - 2)?.optString("u")?.let { ensureWeb().loadUrl(it) }
                }
            }
            .setNegativeButton("Close", null).show()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        WebAgent.onProgress = progCb
        WebAgent.onUrl = urlCb
        WebAgent.onNeedWeb = needWebCb
        web?.url?.let { if (!urlBox.hasFocus()) urlBox.setText(it) }
        setProgress(WebAgent.progress)
    }

    override fun onDetachedFromWindow() {
        if (WebAgent.onProgress === progCb) WebAgent.onProgress = null
        if (WebAgent.onUrl === urlCb) WebAgent.onUrl = null
        if (WebAgent.onNeedWeb === needWebCb) WebAgent.onNeedWeb = null
        super.onDetachedFromWindow()
    }
}
