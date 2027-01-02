package com.sara.assistant

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.Formatter
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import com.sara.assistant.connectors.WebSessionChecker
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shared state + worker runner for the Cosmic Workspace Browser Agent so live steps and results
 * stay intact even across re-renders.
 */
object WorkspaceBrowserAgent {
    data class StepItem(val icon: String, val title: String, val detail: String, val state: String)

    @Volatile var running = false
    @Volatile var currentPrompt = "Search latest AI news on Google and summarize top results"
    @Volatile var resultText = "Enter a task above and tap Run Task — AIRA will browse live in the Web Browser panel and summarize the page."
    @Volatile var sources: List<String> = emptyList()
    @Volatile var statusBadge = "Ready"
    @Volatile var stopFlag = false

    @Volatile var steps: List<StepItem> = listOf(
        StepItem("globe", "Open / Search", "Waiting for task...", "pending"),
        StepItem("search", "Inspect Page", "Navigate & inspect links", "pending"),
        StepItem("doc", "Read Content", "Extract page text", "pending"),
        StepItem("sparkle", "Summarize", "Synthesize key findings", "pending")
    )

    private val main = Handler(Looper.getMainLooper())
    @Volatile var listener: (() -> Unit)? = null

    private fun notifyUi() {
        main.post { try { listener?.invoke() } catch (_: Throwable) { } }
    }

    private fun extractHost(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try { (Uri.parse(url).host ?: "").removePrefix("www.") } catch (_: Throwable) { "" }
    }

    fun stop() {
        stopFlag = true
        running = false
        statusBadge = "Stopped"
        WebAgent.note("Stopped")
        steps = steps.map { if (it.state == "running") it.copy(state = "error", detail = "Stopped by user") else it }
        notifyUi()
    }

    fun runTask(ctx: Context, rawTask: String) {
        val task = rawTask.trim()
        if (task.isEmpty()) {
            Toast.makeText(ctx, "Pehle task likhein", Toast.LENGTH_SHORT).show()
            return
        }
        if (running) stop()
        currentPrompt = task
        stopFlag = false
        running = true
        statusBadge = "Live"
        resultText = "AIRA is browsing and collecting live information..."
        sources = emptyList()

        val urlMatch = Regex("https?://\\S+|\\b([a-zA-Z0-9-]+\\.(?:com|org|net|io|ai|dev|pk|edu)(?:/\\S*)?)").find(task)
        val hasDirectUrl = urlMatch != null && !task.contains("google", true)
        val targetQuery = task.replace(Regex("^(search|summarize|compare|extract data:?|find)\\s*", RegexOption.IGNORE_CASE), "").trim().ifBlank { task }

        val s1Title = if (hasDirectUrl) "Open site" else "Search Google"
        val s1Sub = if (hasDirectUrl) (urlMatch?.value ?: task) else targetQuery.take(46)
        steps = listOf(
            StepItem("globe", s1Title, s1Sub, "running"),
            StepItem("search", "Inspect & Scroll", "Preparing live browser page...", "pending"),
            StepItem("doc", "Read", "Extract & summarize content", "pending"),
            StepItem("sparkle", "AI Analysis", "Waiting for extracted page text...", "pending")
        )
        notifyUi()

        Thread {
            try {
                // Step 1: Open URL or Google Search in live WebAgent
                val visited = LinkedHashSet<String>()
                if (hasDirectUrl && urlMatch != null) {
                    WebAgent.exec("browser_open", JSONObject().put("url", urlMatch.value))
                } else {
                    WebAgent.exec("browser_search", JSONObject().put("query", targetQuery))
                }
                if (stopFlag) return@Thread
                extractHost(WebAgent.web?.url).takeIf { it.isNotBlank() }?.let { visited.add(it) }

                steps = listOf(
                    steps[0].copy(state = "done"),
                    steps[1].copy(state = "running", detail = "Checking visible links & scrolling..."),
                    steps[2],
                    steps[3]
                )
                notifyUi()

                // Step 2: Inspect links and scroll/click if cursor mode enabled
                val linksOut = WebAgent.exec("browser_links", JSONObject())
                if (stopFlag) return@Thread
                if (Store.b("browser_cursor", true)) {
                    WebAgent.exec("browser_scroll", JSONObject().put("direction", "down"))
                }
                // Try opening first non-google search result link if searching
                val firstResultUrl = linksOut.lineSequence()
                    .mapNotNull { line -> line.substringAfter(" -> ", "").trim().takeIf { it.startsWith("http") } }
                    .firstOrNull { u -> !u.contains("google.com") && !u.contains("accounts.google") && !u.contains("policies.google") }
                if (!hasDirectUrl && firstResultUrl != null && (task.contains("open", true) || task.contains("top result", true) || task.contains("summarize", true))) {
                    steps = listOf(
                        steps[0],
                        steps[1].copy(detail = "Opening ${extractHost(firstResultUrl).ifBlank { "top result" }}..."),
                        steps[2],
                        steps[3]
                    )
                    notifyUi()
                    WebAgent.exec("browser_open", JSONObject().put("url", firstResultUrl))
                    extractHost(firstResultUrl).takeIf { it.isNotBlank() }?.let { visited.add(it) }
                }
                if (stopFlag) return@Thread

                steps = listOf(
                    steps[0],
                    steps[1].copy(state = "done", detail = "Visited ${visited.firstOrNull() ?: "page"}"),
                    steps[2].copy(state = "running", detail = "Reading visible content..."),
                    steps[3]
                )
                notifyUi()

                // Step 3: Read page content
                val readOut = WebAgent.exec("browser_read", JSONObject())
                if (stopFlag) return@Thread
                val cleanBody = readOut.lines().drop(1).joinToString("\n").trim()
                val errLine = WebAgent.lastError
                if (cleanBody.isBlank() && !errLine.isNullOrBlank()) {
                    steps = listOf(
                        steps[0],
                        steps[1],
                        steps[2].copy(state = "error", detail = errLine.take(60)),
                        steps[3].copy(state = "error", detail = "Could not load page")
                    )
                    resultText = "Page load nahi ho saka: $errLine"
                    sources = visited.toList()
                    running = false
                    statusBadge = "Error"
                    notifyUi()
                    return@Thread
                }

                steps = listOf(
                    steps[0],
                    steps[1],
                    steps[2].copy(state = "done", detail = "Extracted ${cleanBody.length} chars"),
                    steps[3].copy(state = "running", detail = "Synthesizing answer with AIRA...")
                )
                notifyUi()

                // Step 4: Synthesize using real LLM (honest fallback if API key is missing)
                val finalAnswer = if (Llm.hasAnyKey()) {
                    val sys = "You are AIRA inside ULTRON Workspace Browser Agent. Answer the user's task strictly using the extracted webpage text below. Be concise, accurate, and mention concrete facts found on the page."
                    val prompt = "USER TASK: $task\nSOURCE URLS: ${visited.joinToString(", ")}\n\nEXTRACTED PAGE TEXT:\n${cleanBody.take(3600)}"
                    Llm.ask(sys, listOf("user" to prompt), maxTokens = 900)
                        ?: "Extracted page text:\n\n${cleanBody.take(900)}\n\n(AI summary unavailable: ${Llm.lastError.ifBlank { "check network/API key" }})"
                } else {
                    "Extracted live content from ${visited.joinToString(", ").ifBlank { "webpage" }}:\n\n${cleanBody.take(1000)}\n\n(Tip: Add a Gemini or OpenRouter API key in Settings → AI & Accounts for automatic AI summarization.)"
                }
                if (stopFlag) return@Thread

                steps = listOf(
                    steps[0],
                    steps[1],
                    steps[2],
                    steps[3].copy(state = "done", detail = "Complete")
                )
                resultText = finalAnswer.trim()
                sources = visited.toList()
                statusBadge = "Live"
                running = false
                Memory.journal("browser_agent", "$task -> ${resultText.take(120)}")
                ActivityLog.url("browser_agent: $task")
                notifyUi()
            } catch (e: Throwable) {
                if (!stopFlag) {
                    steps = steps.map { if (it.state == "running") it.copy(state = "error", detail = e.message ?: "Error") else it }
                    resultText = "Browser Agent error: ${e.message ?: e.javaClass.simpleName}"
                    statusBadge = "Error"
                    running = false
                    notifyUi()
                }
            }
        }.start()
    }
}

/**
 * Cosmic Frost-White Workspace Screens (inside CosmicShell Center Stage):
 * 1. Workspace Main Hub (6 numbered functions matching Workspace_main_6_functions)
 * 2. Documents Q&A (Documents_Q_A_screen)
 * 3. Browser Agent (Browser_Agent_screen)
 * 4. Setup Videos & Guides (Setup_Videos_screen)
 */
object CosmicWorkspaceCenter {

    @Volatile var selectedDocName: String = ""
    @Volatile var docAnswerText: String = "Select a document above or browse to upload a PDF, TXT, CSV, or photo — then ask AIRA anything about its contents."
    @Volatile var docAnswerSource: String = ""
    @Volatile var docProgressPct: Int = 100
    @Volatile var docReadingStatus: String = "Ready"
    @Volatile private var docAsking: Boolean = false
    @Volatile var setupSearchQuery: String = ""

    private fun dp(ctx: Context, v: Int) = CosmicTheme.dp(ctx, v)

    internal fun tv(
        ctx: Context,
        text: String,
        sp: Float,
        color: Int = CosmicTheme.INK_DARK,
        bold: Boolean = false
    ) = TextView(ctx).apply {
        this.text = text
        textSize = sp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    internal fun blueNewPill(ctx: Context, text: String = "NEW"): TextView = TextView(ctx).apply {
        this.text = text
        textSize = 9.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        background = CosmicTheme.blueButton(ctx, 12)
        setPadding(dp(ctx, 9), dp(ctx, 3), dp(ctx, 9), dp(ctx, 3))
    }

    internal fun greenCheckCircle(ctx: Context): View = FrameLayout(ctx).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFF1EC973.toInt())
        }
        addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11), Gravity.CENTER))
    }

    internal fun blueVerifiedCircle(ctx: Context): View = FrameLayout(ctx).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(CosmicTheme.ROYAL_BLUE)
        }
        addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11), Gravity.CENTER))
    }

    internal fun breadcrumb(ctx: Context, section: String, page: String, onBack: () -> Unit): View {
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 48)
            contentDescription = "Back to $section"
            setOnClickListener { onBack() }
        }.cosmicPress()
        r.addView(IconView(ctx, "home", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
        r.addView(tv(ctx, "$section  ›  ", 10.5f, CosmicTheme.INK_MUTED, true))
        r.addView(tv(ctx, page, 10.5f, CosmicTheme.ROYAL_BLUE, true))
        return r
    }

    internal fun statusToggleSwitch(ctx: Context, checked: Boolean, onChange: (Boolean) -> Unit): View {
        var on = checked
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumWidth = dp(ctx, 64)
            minimumHeight = dp(ctx, 48)
            setPadding(dp(ctx, 4), dp(ctx, 8), dp(ctx, 4), dp(ctx, 8))
            contentDescription = if (checked) "Turn off" else "Turn on"
        }
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 4), dp(ctx, 3))
        }
        val txt = TextView(ctx).apply {
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
        }
        val knob = View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }
        fun style() {
            txt.text = if (on) "ON" else "OFF"
            txt.setTextColor(if (on) Color.WHITE else CosmicTheme.INK_MUTED)
            pill.background = if (on) {
                CosmicTheme.blueButton(ctx, 14)
            } else {
                CosmicTheme.pillChip(ctx, 0xFFE3EBF8.toInt(), 0xFFC8D7F0.toInt(), 14)
            }
        }
        style()
        pill.addView(txt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 4) })
        pill.addView(knob, LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)))
        box.addView(pill, LinearLayout.LayoutParams(dp(ctx, 56), dp(ctx, 26)))
        box.setOnClickListener {
            on = !on
            style()
            onChange(on)
        }
        return box
    }

    // ─── 1. WORKSPACE MAIN HUB (Workspace_main_6_functions) ──────────────────────

    private data class WorkspaceFunc(
        val num: Int,
        val icon: String,
        val title: String,
        val sub: String,
        val isNew: Boolean,
        val route: String
    )

    fun buildMain(
        ctx: Context,
        onNavigate: (String) -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 8))
        }

        // Top pill badge "WORKSPACE"
        val topPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFCEE0FC.toInt(), 0xFFF3F8FF.toInt())
            setPadding(dp(ctx, 11), dp(ctx, 3), dp(ctx, 11), dp(ctx, 3))
        }
        topPill.addView(IconView(ctx, "grid", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12)).apply { marginEnd = dp(ctx, 5) })
        topPill.addView(tv(ctx, "WORKSPACE", 9.5f, CosmicTheme.INK_MUTED, true))
        col.addView(topPill, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(ctx, 4) })

        // Heading "Workspace" ("space" in bright Royal Blue)
        val spanTitle = SpannableString("Workspace").apply {
            setSpan(ForegroundColorSpan(CosmicTheme.ROYAL_BLUE), 4, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        col.addView(TextView(ctx).apply {
            text = spanTitle
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
        })
        col.addView(tv(ctx, "6 functions - choose one", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(ctx, 10) })

        val funcs = listOf(
            WorkspaceFunc(1, "doc", "Documents Q&A", "Ask questions across your files", false, "docs"),
            WorkspaceFunc(2, "globe", "Browser Agent", "Automate web tasks for you", false, "browser_agent"),
            WorkspaceFunc(3, "code", "Website Coding", "Build and edit websites with AI", false, "code_studio"),
            WorkspaceFunc(4, "terminal", "Terminal Termux", "Run commands and scripts", false, "termux"),
            WorkspaceFunc(5, "camera", "Photos OCR", "Extract text from images", false, "ocr"),
            WorkspaceFunc(6, "video", "Setup Videos", "Guides, tutorials and walkthroughs", true, "setupguides")
        )

        for (fn in funcs) {
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(ctx, 56)
                background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FA.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
                contentDescription = "${fn.title}: ${fn.sub}"
                setOnClickListener { onNavigate(fn.route) }
            }.cosmicPress()

            // Number circle badge
            val numCircle = FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFFE3EEFF.toInt())
                }
                addView(TextView(ctx).apply {
                    text = fn.num.toString()
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(CosmicTheme.ROYAL_BLUE)
                    gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(-1, -1))
            }
            card.addView(numCircle, LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 26)).apply { marginEnd = dp(ctx, 9) })

            // Icon square
            val iconBox = FrameLayout(ctx).apply {
                background = CosmicTheme.pillChip(ctx, 0xFFF1F6FF.toInt(), 0xFFD9E8FF.toInt(), 9)
                addView(IconView(ctx, fn.icon, CosmicTheme.ROYAL_BLUE), FrameLayout.LayoutParams(dp(ctx, 17), dp(ctx, 17), Gravity.CENTER))
            }
            card.addView(iconBox, LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)).apply { marginEnd = dp(ctx, 10) })

            // Title + Subtitle
            val mid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            mid.addView(tv(ctx, fn.title, 13f, CosmicTheme.INK_DARK, true))
            mid.addView(tv(ctx, fn.sub, 10f, CosmicTheme.INK_MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(mid, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })

            // Right status (Green check or NEW badge) + Chevron
            if (fn.isNew) {
                card.addView(blueNewPill(ctx, "NEW"), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 8) })
            } else {
                card.addView(greenCheckCircle(ctx), LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20)).apply { marginEnd = dp(ctx, 8) })
            }
            card.addView(IconView(ctx, "chev", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)))

            col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })
        }

        scroll.addView(col, -1, -2)
        return scroll
    }

    // ─── 2. DOCUMENTS Q&A SCREEN (Documents_Q_A_screen) ──────────────────────────

    private class PdfScannerGraphicView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val t0 = System.nanoTime()

        override fun onDraw(c: Canvas) {
            if (width <= 0 || height <= 0) return
            val w = width.toFloat()
            val h = height.toFloat()
            rect.set(w * 0.16f, h * 0.08f, w * 0.84f, h * 0.92f)
            p.color = 0xFFEFF6FF.toInt()
            p.style = Paint.Style.FILL
            c.drawRoundRect(rect, w * 0.1f, w * 0.1f, p)
            p.color = 0xFF9EC5FF.toInt()
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2f
            c.drawRoundRect(rect, w * 0.1f, w * 0.1f, p)

            p.style = Paint.Style.FILL
            p.color = 0xFFBAD5FF.toInt()
            for (i in 0..3) {
                val y = h * (0.28f + i * 0.13f)
                c.drawRoundRect(w * 0.27f, y, w * (if (i == 3) 0.56f else 0.72f), y + h * 0.055f, 4f, 4f, p)
            }
            val t = ((System.nanoTime() - t0) / 1_000_000_000f) % 2.4f / 2.4f
            val scanY = h * (0.20f + 0.58f * t)
            beamPaint.shader = LinearGradient(
                0f, scanY - 8f, 0f, scanY + 8f,
                intArrayOf(0x0042A8FF, 0xCC2FE8FF.toInt(), 0x0042A8FF),
                null,
                Shader.TileMode.CLAMP
            )
            c.drawRect(w * 0.04f, scanY - 8f, w * 0.96f, scanY + 8f, beamPaint)
            if (isAttachedToWindow && windowVisibility == VISIBLE && Store.b("anim", true)) {
                postInvalidateDelayed(50L)
            }
        }
    }

    fun buildDocuments(
        ctx: Context,
        onBack: () -> Unit,
        onPickDocument: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val docs = Docs.list(ctx)
        if (selectedDocName.isBlank() || docs.none { it.name == selectedDocName }) {
            selectedDocName = docs.firstOrNull()?.name.orEmpty()
        }
        val activeFile = docs.firstOrNull { it.name == selectedDocName }

        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 8))
        }

        // Top pill + Back
        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(breadcrumb(ctx, "Workspace", "Documents Q&A", onBack), LinearLayout.LayoutParams(0, -2, 1f))
        val tagPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 12, 0xFFCEE0FC.toInt(), 0xFFF3F8FF.toInt())
            setPadding(dp(ctx, 9), dp(ctx, 3), dp(ctx, 9), dp(ctx, 3))
        }
        tagPill.addView(IconView(ctx, "doc", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11)).apply { marginEnd = dp(ctx, 4) })
        tagPill.addView(tv(ctx, "DOCUMENTS Q&A", 8.5f, CosmicTheme.INK_MUTED, true))
        topRow.addView(tagPill)
        col.addView(topRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 2) })

        // Hero Row
        val heroRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heroText = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        heroText.addView(tv(ctx, "Documents", 24f, CosmicTheme.INK_DARK, true))
        heroText.addView(tv(ctx, "Ask anything. Get answers from your files.", 11f, CosmicTheme.INK_MUTED))
        heroRow.addView(heroText, LinearLayout.LayoutParams(0, -2, 1f))
        heroRow.addView(PdfScannerGraphicView(ctx), LinearLayout.LayoutParams(dp(ctx, 56), dp(ctx, 64)))
        col.addView(heroRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Dashed Drop/Browse Upload Zone
        val dropBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(ctx, 10), dp(ctx, 9), dp(ctx, 10), dp(ctx, 9))
            background = GradientDrawable().apply {
                cornerRadius = dp(ctx, 14).toFloat()
                setColor(0xF0F4F8FF.toInt())
                setStroke(dp(ctx, 1).coerceAtLeast(1), 0xFF7CB8FF.toInt(), dp(ctx, 5).toFloat(), dp(ctx, 4).toFloat())
            }
            contentDescription = "Browse and add document"
            setOnClickListener { onPickDocument() }
        }.cosmicPress()

        dropBox.addView(IconView(ctx, "upload", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)).apply { bottomMargin = dp(ctx, 3) })
        val browseSpan = SpannableString("Drop files here or browse").apply {
            setSpan(ForegroundColorSpan(CosmicTheme.ROYAL_BLUE), 19, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(UnderlineSpan(), 19, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        dropBox.addView(TextView(ctx).apply {
            text = browseSpan
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
        })
        dropBox.addView(tv(ctx, "PDF, TXT, CSV, Image supported • Max 15 MB per file", 9.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(ctx, 6) })

        val fmtRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun fmtChip(lbl: String, bg: Int, fg: Int) = TextView(ctx).apply {
            text = lbl
            textSize = 8.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fg)
            background = CosmicTheme.pillChip(ctx, bg, 0x33000000 or fg, 7)
            setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2))
        }
        fmtRow.addView(fmtChip("PDF", 0xFFFFEBEE.toInt(), 0xFFD93025.toInt()), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
        fmtRow.addView(fmtChip("TXT", 0xFFE8F1FF.toInt(), 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
        fmtRow.addView(fmtChip("CSV", 0xFFE6F8EE.toInt(), 0xFF149E53.toInt()), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
        fmtRow.addView(fmtChip("Image", 0xFFF3EBFF.toInt(), 0xFF7E3FF2.toInt()), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 10) })
        fmtRow.addView(tv(ctx, "${docs.size} files indexed ✓", 9.5f, CosmicTheme.ROYAL_BLUE, true))
        dropBox.addView(fmtRow, LinearLayout.LayoutParams(-2, -2))
        col.addView(dropBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Middle 2-Column Split: Left Files List | Right Reading Progress + Ask Bar
        val midRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

        // Left: Your Files card
        val filesCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FA.toInt(), 0xF8FFFFFF.toInt())
            setPadding(dp(ctx, 9), dp(ctx, 8), dp(ctx, 9), dp(ctx, 8))
        }
        val filesHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        filesHead.addView(IconView(ctx, "folder", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
        filesHead.addView(tv(ctx, "Your Files", 11.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        filesHead.addView(TextView(ctx).apply {
            text = "Manage"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.ROYAL_BLUE)
            minimumHeight = dp(ctx, 32)
            gravity = Gravity.CENTER
            setOnClickListener {
                if (docs.isEmpty()) { onPickDocument(); return@setOnClickListener }
                val names = docs.map { "🗑 Delete: ${it.name}" }.toTypedArray()
                AlertDialog.Builder(ctx).setTitle("Manage Documents")
                    .setItems(names) { _, idx ->
                        docs.getOrNull(idx)?.let { f ->
                            f.delete()
                            if (selectedDocName == f.name) selectedDocName = ""
                            onRefresh()
                        }
                    }
                    .setPositiveButton("Add File") { _, _ -> onPickDocument() }
                    .setNegativeButton("Close", null).show()
            }
        })
        filesCard.addView(filesHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        if (docs.isEmpty()) {
            filesCard.addView(tv(ctx, "No documents yet.\nTap Browse above to add PDF, TXT, CSV, or photos.", 10f, CosmicTheme.INK_MUTED).apply {
                setPadding(dp(ctx, 4), dp(ctx, 12), dp(ctx, 4), dp(ctx, 12))
            })
        } else {
            for (f in docs.take(5)) {
                val selected = f.name == selectedDocName
                val ext = f.extension.uppercase().ifBlank { "FILE" }.take(4)
                val (badgeBg, badgeFg) = when (ext) {
                    "PDF" -> 0xFFD93025.toInt() to Color.WHITE
                    "CSV" -> 0xFF149E53.toInt() to Color.WHITE
                    "PNG", "JPG", "JPEG", "WEBP" -> 0xFF7E3FF2.toInt() to Color.WHITE
                    else -> CosmicTheme.ROYAL_BLUE to Color.WHITE
                }
                val itemRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(ctx, 36)
                    background = CosmicTheme.whiteCard(
                        ctx, 10,
                        if (selected) CosmicTheme.ROYAL_BLUE else 0xFFE3ECFB.toInt(),
                        if (selected) 0xFFEBF3FF.toInt() else Color.WHITE
                    )
                    setPadding(dp(ctx, 6), dp(ctx, 5), dp(ctx, 6), dp(ctx, 5))
                    contentDescription = "Select ${f.name}"
                    setOnClickListener {
                        selectedDocName = f.name
                        docReadingStatus = "Ready for Q&A"
                        docProgressPct = 100
                        onRefresh()
                    }
                }
                val extPill = TextView(ctx).apply {
                    text = ext
                    textSize = 7.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(badgeFg)
                    gravity = Gravity.CENTER
                    background = CosmicTheme.pillChip(ctx, badgeBg, badgeBg, 5)
                }
                itemRow.addView(extPill, LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 20)).apply { marginEnd = dp(ctx, 6) })
                val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                info.addView(tv(ctx, f.name, 10f, CosmicTheme.INK_DARK, selected).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                })
                info.addView(tv(ctx, "${Formatter.formatShortFileSize(ctx, f.length())} • Indexed", 8.5f, CosmicTheme.INK_MUTED))
                itemRow.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 4) })
                itemRow.addView(greenCheckCircle(ctx), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)))
                filesCard.addView(itemRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })
            }
        }
        midRow.addView(filesCard, LinearLayout.LayoutParams(0, -2, 0.92f).apply { marginEnd = dp(ctx, 7) })

        // Right: Reading Progress + Ask Bar
        val rightCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        val progCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FA.toInt(), 0xF8FFFFFF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
        }
        val progTop = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        progTop.addView(FrameLayout(ctx).apply {
            background = CosmicTheme.pillChip(ctx, 0xFFE6F0FF.toInt(), 0xFFD0E2FF.toInt(), 8)
            addView(IconView(ctx, "book", CosmicTheme.ROYAL_BLUE), FrameLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 26)).apply { marginEnd = dp(ctx, 7) })
        val progTitles = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        progTitles.addView(tv(ctx, "Reading Progress", 11f, CosmicTheme.INK_DARK, true))
        progTitles.addView(tv(ctx, activeFile?.name ?: "No document selected", 9f, CosmicTheme.INK_MUTED).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        progTop.addView(progTitles, LinearLayout.LayoutParams(0, -2, 1f))
        val pctLabel = tv(ctx, "$docProgressPct%", 15f, CosmicTheme.ROYAL_BLUE, true)
        progTop.addView(pctLabel)
        progCard.addView(progTop, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        val pBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = docProgressPct
            progressTintList = android.content.res.ColorStateList.valueOf(CosmicTheme.ROYAL_BLUE)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE3ECFA.toInt())
        }
        progCard.addView(pBar, LinearLayout.LayoutParams(-1, dp(ctx, 6)).apply { bottomMargin = dp(ctx, 4) })
        val statusSubTv = tv(ctx, if (activeFile != null) "$docProgressPct% • $docReadingStatus" else "Upload a file to begin", 8.5f, CosmicTheme.INK_MUTED)
        progCard.addView(statusSubTv)
        rightCol.addView(progCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Ask bar card
        val askCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FA.toInt(), 0xF8FFFFFF.toInt())
            setPadding(dp(ctx, 8), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7))
        }
        val askRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val qInput = EditText(ctx).apply {
            hint = "Ask about this document..."
            textSize = 10.5f
            setTextColor(CosmicTheme.INK_DARK)
            setHintTextColor(CosmicTheme.INK_MUTED)
            background = null
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        askRow.addView(IconView(ctx, "doc", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
        askRow.addView(qInput, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 5) })

        val answerTvRef = arrayOfNulls<TextView>(1)
        val sourceTvRef = arrayOfNulls<TextView>(1)

        fun submitQuestion(customQ: String? = null) {
            val fName = selectedDocName
            if (fName.isBlank()) {
                Toast.makeText(ctx, "Pehle document add karein", Toast.LENGTH_SHORT).show()
                onPickDocument()
                return
            }
            if (docAsking) return
            val question = (customQ ?: qInput.text.toString()).trim()
            docAsking = true
            docProgressPct = 35
            docReadingStatus = "Reading $fName..."
            pBar.progress = 35
            pctLabel.text = "35%"
            statusSubTv.text = "35% • Reading..."
            answerTvRef[0]?.text = "AIRA is reading $fName and preparing your answer..."

            val appCtx = ctx.applicationContext
            val hd = Handler(Looper.getMainLooper())
            Thread {
                val res = Docs.ask(appCtx, fName, question)
                hd.post {
                    docAsking = false
                    docProgressPct = 100
                    val isErr = res.startsWith("ERR:")
                    docReadingStatus = if (isErr) "Check API key" else "Answered"
                    docAnswerText = res.removePrefix("ERR: ").trim()
                    docAnswerSource = "Source: $fName"
                    pBar.progress = 100
                    pctLabel.text = "100%"
                    statusSubTv.text = "100% • $docReadingStatus"
                    answerTvRef[0]?.text = docAnswerText
                    sourceTvRef[0]?.text = docAnswerSource
                }
            }.start()
        }

        qInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                submitQuestion()
                true
            } else false
        }

        val askBtn = TextView(ctx).apply {
            text = "Ask ✈"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 36)
            background = CosmicTheme.blueButton(ctx, 14)
            setPadding(dp(ctx, 12), dp(ctx, 5), dp(ctx, 12), dp(ctx, 5))
            contentDescription = "Ask document question"
            setOnClickListener { submitQuestion() }
        }.cosmicPress()
        askRow.addView(askBtn)
        askCard.addView(askRow)

        askCard.addView(TextView(ctx).apply {
            text = "✦ Try: \"Summarize key points & numbers\""
            textSize = 9f
            setTextColor(CosmicTheme.ROYAL_BLUE)
            setPadding(dp(ctx, 2), dp(ctx, 4), dp(ctx, 2), 0)
            setOnClickListener {
                qInput.setText("Summarize key points and important details")
                submitQuestion("Summarize key points and important details")
            }
        })
        rightCol.addView(askCard, LinearLayout.LayoutParams(-1, -2))
        midRow.addView(rightCol, LinearLayout.LayoutParams(0, -2, 1.08f))
        col.addView(midRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Bottom AIRA Answer Card
        val ansCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD0E2FF.toInt(), 0xFFF4F8FF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 9), dp(ctx, 10), dp(ctx, 9))
        }
        val airaBadge = FrameLayout(ctx).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF0A245E.toInt(), 0xFF1A6BFF.toInt())
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(ctx, 2), CosmicTheme.CYAN_GLOW)
            }
            addView(tv(ctx, "AIRA", 8f, Color.WHITE, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
        }
        ansCard.addView(airaBadge, LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)).apply { marginEnd = dp(ctx, 9) })

        val ansMid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val ansTv = tv(ctx, docAnswerText, 10.5f, CosmicTheme.INK_DARK, false)
        answerTvRef[0] = ansTv
        ansMid.addView(ansTv)
        val srcTv = tv(ctx, docAnswerSource.ifBlank { if (activeFile != null) "Source: ${activeFile.name}" else "" }, 8.5f, CosmicTheme.INK_MUTED)
        sourceTvRef[0] = srcTv
        ansMid.addView(srcTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(ctx, 3) })
        ansCard.addView(ansMid, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })

        val copyBtn = FrameLayout(ctx).apply {
            minimumWidth = dp(ctx, 48)
            minimumHeight = dp(ctx, 48)
            contentDescription = "Copy answer"
            setOnClickListener {
                OcrTools.writeClipboard(ctx, docAnswerText)
                Toast.makeText(ctx, "Answer copied", Toast.LENGTH_SHORT).show()
            }
        }
        copyBtn.addView(FrameLayout(ctx).apply {
            background = CosmicTheme.whiteCard(ctx, 9, 0xFFD0E2FF.toInt(), Color.WHITE)
            addView(IconView(ctx, "copy", CosmicTheme.INK_DARK), FrameLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14), Gravity.CENTER))
        }, FrameLayout.LayoutParams(dp(ctx, 30), dp(ctx, 30), Gravity.CENTER))
        ansCard.addView(copyBtn)

        col.addView(ansCard, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(col, -1, -2)
        return scroll
    }

    // ─── 3. BROWSER AGENT SCREEN (Browser_Agent_screen) ─────────────────────────

    fun buildBrowserAgent(
        ctx: Context,
        onBack: () -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 8))
        }

        // Top Breadcrumb + Pills
        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(breadcrumb(ctx, "Workspace", "Browser Agent", onBack), LinearLayout.LayoutParams(0, -2, 1f))
        val connPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 12, 0xFFBBEFD2.toInt(), 0xFFF0FFF6.toInt())
            setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 9), dp(ctx, 3))
        }
        connPill.addView(View(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CosmicTheme.GREEN_LIVE) }
        }, LinearLayout.LayoutParams(dp(ctx, 7), dp(ctx, 7)).apply { marginEnd = dp(ctx, 5) })
        connPill.addView(tv(ctx, "Connected", 9f, 0xFF157A43.toInt(), true))
        topRow.addView(connPill, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })

        val verPill = TextView(ctx).apply {
            text = "✦ AIRA Agent"
            textSize = 9f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.ROYAL_BLUE)
            background = CosmicTheme.whiteCard(ctx, 12, 0xFFC5DCFF.toInt(), 0xFFEBF3FF.toInt())
            setPadding(dp(ctx, 9), dp(ctx, 3), dp(ctx, 9), dp(ctx, 3))
        }
        topRow.addView(verPill)
        col.addView(topRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 2) })

        // Header
        val headRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val titleLine = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titleLine.addView(tv(ctx, "Browser Agent", 22f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 8) })
        titleLine.addView(greenCheckCircle(ctx), LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20)))
        titleCol.addView(titleLine)
        titleCol.addView(tv(ctx, "AIRA browses for you.", 11f, CosmicTheme.INK_MUTED))
        headRow.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        headRow.addView(FrameLayout(ctx).apply {
            background = CosmicTheme.whiteCard(ctx, 12, 0xFFD5E4FA.toInt(), 0xFFEFF6FF.toInt())
            addView(IconView(ctx, "globe", CosmicTheme.ROYAL_BLUE), FrameLayout.LayoutParams(dp(ctx, 26), dp(ctx, 26), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)))
        col.addView(headRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Task Input Card
        val taskCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
        }
        val taskHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        taskHead.addView(IconView(ctx, "sliders", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
        taskHead.addView(tv(ctx, "Task", 11.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        taskHead.addView(tv(ctx, "Describe what AIRA should do", 9f, CosmicTheme.INK_MUTED))
        taskCard.addView(taskHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        val inputRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val inputWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 11, 0xFFCFE0FA.toInt(), 0xFFF5F8FF.toInt())
            setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 6), dp(ctx, 3))
        }
        val taskEt = EditText(ctx).apply {
            setText(WorkspaceBrowserAgent.currentPrompt)
            hint = "Search latest AI news on Google and summarize top results"
            textSize = 10.5f
            setTextColor(CosmicTheme.INK_DARK)
            setHintTextColor(CosmicTheme.INK_MUTED)
            background = null
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_GO
        }
        val clearBtn = TextView(ctx).apply {
            text = "×"
            textSize = 15f
            setTextColor(CosmicTheme.INK_MUTED)
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2))
            setOnClickListener { taskEt.setText("") }
        }
        inputWrap.addView(taskEt, LinearLayout.LayoutParams(0, -2, 1f))
        inputWrap.addView(clearBtn)
        inputRow.addView(inputWrap, LinearLayout.LayoutParams(0, dp(ctx, 34), 1f).apply { marginEnd = dp(ctx, 6) })

        val runBtn = TextView(ctx).apply {
            text = "✦ Run Task"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = CosmicTheme.blueButton(ctx, 12)
            setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            setOnClickListener { WorkspaceBrowserAgent.runTask(ctx, taskEt.text.toString()) }
        }.cosmicPress()
        taskEt.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                WorkspaceBrowserAgent.runTask(ctx, taskEt.text.toString())
                true
            } else false
        }
        inputRow.addView(runBtn, LinearLayout.LayoutParams(-2, dp(ctx, 34)))
        taskCard.addView(inputRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        // Quick Action Chips
        val chipRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = listOf(
            "search" to "Search",
            "doc" to "Summarize",
            "grid" to "Compare",
            "code" to "Extract data"
        )
        for ((ic, lbl) in chips) {
            val ch = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.pillChip(ctx, 0xFFF2F6FF.toInt(), 0xFFD9E6FA.toInt(), 9)
                setPadding(dp(ctx, 7), dp(ctx, 3), dp(ctx, 8), dp(ctx, 3))
                setOnClickListener {
                    val starter = when (lbl) {
                        "Search" -> "Search Google for latest AI tools in 2027"
                        "Summarize" -> "Open en.wikipedia.org and summarize today's featured topic"
                        "Compare" -> "Search comparison between Gemini and GPT and summarize pros"
                        else -> "Extract key links and headlines from news.ycombinator.com"
                    }
                    taskEt.setText(starter)
                }
            }
            ch.addView(IconView(ctx, ic, CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11)).apply { marginEnd = dp(ctx, 4) })
            ch.addView(tv(ctx, lbl, 9f, CosmicTheme.INK_DARK, true))
            chipRow.addView(ch, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 6) })
        }
        taskCard.addView(chipRow)
        col.addView(taskCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Steps Card (dynamically updated!)
        val stepsCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
        }
        val stepsHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        stepsHead.addView(IconView(ctx, "sliders", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12)).apply { marginEnd = dp(ctx, 5) })
        stepsHead.addView(tv(ctx, "Steps", 11.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        val stepsCountTv = tv(ctx, "0 of 4 completed", 9f, CosmicTheme.INK_MUTED, true)
        stepsHead.addView(stepsCountTv)
        stepsCard.addView(stepsHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })

        val stepsBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 4
            progressTintList = android.content.res.ColorStateList.valueOf(CosmicTheme.GREEN_LIVE)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE3ECFA.toInt())
        }
        stepsCard.addView(stepsBar, LinearLayout.LayoutParams(-1, dp(ctx, 4)).apply { bottomMargin = dp(ctx, 6) })
        val stepsListCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        stepsCard.addView(stepsListCol)
        col.addView(stepsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Controls Row: Screen Cursor Toggle + Stop Button
        val ctrlRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val cursorCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13, 0xFFD5E4FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
        }
        cursorCard.addView(FrameLayout(ctx).apply {
            background = CosmicTheme.pillChip(ctx, 0xFFEBF3FF.toInt(), 0xFFD0E2FF.toInt(), 9)
            addView(IconView(ctx, "monitor", CosmicTheme.ROYAL_BLUE), FrameLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)).apply { marginEnd = dp(ctx, 8) })
        val curTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        curTxt.addView(tv(ctx, "Screen Cursor", 11f, CosmicTheme.INK_DARK, true))
        curTxt.addView(tv(ctx, "Show AIRA's cursor on web pages", 8.5f, CosmicTheme.INK_MUTED))
        cursorCard.addView(curTxt, LinearLayout.LayoutParams(0, -2, 1f))
        cursorCard.addView(statusToggleSwitch(ctx, Store.b("browser_cursor", true)) { Store.put("browser_cursor", it) })
        ctrlRow.addView(cursorCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })

        val stopBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 48)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFFFF4D5A.toInt(), 0xFFE01F2E.toInt())
            ).apply { cornerRadius = dp(ctx, 18).toFloat() }
            setPadding(dp(ctx, 18), dp(ctx, 8), dp(ctx, 18), dp(ctx, 8))
            contentDescription = "Stop Browser Agent"
            setOnClickListener { WorkspaceBrowserAgent.stop() }
        }.cosmicPress()
        stopBtn.addView(IconView(ctx, "stop", Color.WHITE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 6) })
        stopBtn.addView(tv(ctx, "Stop", 12f, Color.WHITE, true))
        ctrlRow.addView(stopBtn)
        col.addView(ctrlRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Result Card
        val resCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFB8E8DF.toInt(), 0xFFF3FCFA.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
        }
        val resHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        resHead.addView(IconView(ctx, "sparkle", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 6) })
        resHead.addView(tv(ctx, "Result", 11.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 8) })
        val liveBadge = TextView(ctx).apply {
            text = "● ${WorkspaceBrowserAgent.statusBadge}"
            textSize = 8.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF158A48.toInt())
            background = CosmicTheme.pillChip(ctx, 0xFFE2FAEC.toInt(), 0xFFB0EBCB.toInt(), 10)
            setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2))
        }
        resHead.addView(liveBadge)
        resHead.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        resHead.addView(IconView(ctx, "copy", CosmicTheme.INK_DARK).apply {
            contentDescription = "Copy result"
            setPadding(dp(ctx, 6), dp(ctx, 4), dp(ctx, 6), dp(ctx, 4))
            setOnClickListener {
                OcrTools.writeClipboard(ctx, WorkspaceBrowserAgent.resultText)
                Toast.makeText(ctx, "Result copied", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)).apply { marginEnd = dp(ctx, 4) })
        resHead.addView(IconView(ctx, "download", CosmicTheme.INK_DARK).apply {
            contentDescription = "Save result to Documents"
            setPadding(dp(ctx, 6), dp(ctx, 4), dp(ctx, 6), dp(ctx, 4))
            setOnClickListener {
                val fn = "browser_result_${SimpleDateFormat("HHmmss", Locale.US).format(Date())}.txt"
                File(Docs.folder(ctx), fn).writeText(WorkspaceBrowserAgent.resultText, Charsets.UTF_8)
                Toast.makeText(ctx, "Saved to Documents: $fn", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)))
        resCard.addView(resHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 5) })

        val resBodyTv = tv(ctx, WorkspaceBrowserAgent.resultText, 10.5f, CosmicTheme.INK_DARK)
        resCard.addView(resBodyTv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })
        val srcChipsRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        resCard.addView(srcChipsRow)
        col.addView(resCard, LinearLayout.LayoutParams(-1, -2))

        fun bindAgentState() {
            val stList = WorkspaceBrowserAgent.steps
            val done = stList.count { it.state == "done" }
            stepsCountTv.text = "$done of ${stList.size} completed"
            stepsBar.progress = done
            stepsListCol.removeAllViews()
            for (st in stList) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = CosmicTheme.whiteCard(
                        ctx, 10,
                        if (st.state == "running") CosmicTheme.ROYAL_BLUE else 0xFFE6EEFA.toInt(),
                        if (st.state == "running") 0xFFEBF3FF.toInt() else Color.WHITE
                    )
                    setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 8), dp(ctx, 5))
                }
                row.addView(FrameLayout(ctx).apply {
                    background = CosmicTheme.pillChip(ctx, 0xFFEFF5FF.toInt(), 0xFFD4E4FC.toInt(), 10)
                    addView(IconView(ctx, st.icon, CosmicTheme.ROYAL_BLUE), FrameLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12), Gravity.CENTER))
                }, LinearLayout.LayoutParams(dp(ctx, 24), dp(ctx, 24)).apply { marginEnd = dp(ctx, 8) })

                val txtCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                txtCol.addView(tv(ctx, st.title, 10.5f, CosmicTheme.INK_DARK, true))
                txtCol.addView(tv(ctx, st.detail, 9f, CosmicTheme.INK_MUTED).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                row.addView(txtCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })

                when (st.state) {
                    "done" -> row.addView(greenCheckCircle(ctx), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)))
                    "running" -> row.addView(ProgressBar(ctx).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)))
                    "error" -> row.addView(tv(ctx, "!", 11f, CosmicTheme.RED_WARN, true))
                    else -> row.addView(IconView(ctx, "circle", 0xFFB8CCE8.toInt()), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)))
                }
                stepsListCol.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })
            }
            liveBadge.text = "● ${WorkspaceBrowserAgent.statusBadge}"
            resBodyTv.text = WorkspaceBrowserAgent.resultText
            srcChipsRow.removeAllViews()
            for (src in WorkspaceBrowserAgent.sources.take(3)) {
                srcChipsRow.addView(TextView(ctx).apply {
                    text = src
                    textSize = 8.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(CosmicTheme.INK_DARK)
                    background = CosmicTheme.whiteCard(ctx, 8, 0xFFD4E4FC.toInt(), Color.WHITE)
                    setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
            }
        }
        bindAgentState()

        scroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                WorkspaceBrowserAgent.listener = { if (scroll.isAttachedToWindow) bindAgentState() }
                bindAgentState()
            }
            override fun onViewDetachedFromWindow(v: View) {
                WorkspaceBrowserAgent.listener = null
            }
        })

        scroll.addView(col, -1, -2)
        return scroll
    }

    // ─── 4. SETUP VIDEOS SCREEN (Setup_Videos_screen) ──────────────────────────

    private data class VideoGuide(
        val icon: String,
        val title: String,
        val sub: String,
        val duration: String,
        val done: Boolean,
        val statusText: String,
        val bgStart: Int,
        val bgEnd: Int,
        val accent: Int,
        val guideUrl: String,
        val route: String
    )

    fun buildSetupVideos(
        ctx: Context,
        onBack: () -> Unit,
        onNavigate: (String) -> Unit,
        onOpenBrowserUrl: (String) -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 8))
        }

        val topRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(breadcrumb(ctx, "Workspace", "Setup Videos", onBack), LinearLayout.LayoutParams(0, -2, 1f))

        val searchWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD0E0FA.toInt(), 0xFFF3F7FF.toInt())
            setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 8), dp(ctx, 2))
        }
        searchWrap.addView(IconView(ctx, "search", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12)).apply { marginEnd = dp(ctx, 4) })
        val searchEt = EditText(ctx).apply {
            setText(setupSearchQuery)
            hint = "Search tutorials"
            textSize = 9.5f
            setTextColor(CosmicTheme.INK_DARK)
            setHintTextColor(CosmicTheme.INK_MUTED)
            background = null
            setSingleLine()
        }
        searchWrap.addView(searchEt, LinearLayout.LayoutParams(dp(ctx, 115), -2))
        topRow.addView(searchWrap)
        col.addView(topRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 2) })

        // Header
        val headRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val hTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val titleLine = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titleLine.addView(tv(ctx, "Setup Videos", 22f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 8) })
        titleLine.addView(blueNewPill(ctx, "NEW"))
        hTxt.addView(titleLine)
        hTxt.addView(tv(ctx, "Learn step by step • Quick video guides for AIRA", 10.5f, CosmicTheme.INK_MUTED))
        headRow.addView(hTxt, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(headRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        val tiktokDone = WebSessionChecker.isWebConnected("tiktok")
        val ytDone = WebSessionChecker.isWebConnected("youtube")
        val wakeDone = WakeWordEngine.isEnabled()
        val aiAccessDone = Llm.hasAnyKey() && SaraAccessibilityService.inst != null

        val guides = listOf(
            VideoGuide(
                "video", "Connect TikTok", "Link your account to create and publish content.", "02:14",
                tiktokDone, if (tiktokDone) "Completed ✓" else "Ready to Setup",
                0xFF0A1432.toInt(), 0xFF142A68.toInt(), 0xFF3EF2FF.toInt(),
                "https://www.youtube.com/results?search_query=tiktok+creator+studio+setup+guide", "connections"
            ),
            VideoGuide(
                "play", "Connect YouTube", "Connect your channel for uploads and insights.", "03:08",
                ytDone, if (ytDone) "Completed ✓" else "In Progress",
                0xFF190A14.toInt(), 0xFF3E1022.toInt(), 0xFFFF3A4C.toInt(),
                "https://www.youtube.com/results?search_query=youtube+studio+channel+guide", "connections"
            ),
            VideoGuide(
                "mic", "Hey AIRA Setup", "Enable hands-free wake word in minutes.", "01:47",
                wakeDone, if (wakeDone) "Completed ✓" else "Tap to Enable",
                0xFFDCEBFF.toInt(), 0xFFB8D6FF.toInt(), CosmicTheme.ROYAL_BLUE,
                "https://www.youtube.com/results?search_query=android+voice+assistant+wake+word+guide", "wakeword"
            ),
            VideoGuide(
                "access", "AI & Accessibility", "Set up Gemini API & phone control permissions.", "02:36",
                aiAccessDone, if (aiAccessDone) "Completed ✓" else "Not Started",
                0xFF081D46.toInt(), 0xFF0D3878.toInt(), 0xFF4CE8FF.toInt(),
                "https://www.youtube.com/results?search_query=how+to+get+google+gemini+api+key+android+accessibility",
                if (!Llm.hasAnyKey()) "set_ai" else "set_phone"
            )
        )

        val gridContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        fun renderGrid(q: String) {
            gridContainer.removeAllViews()
            val filtered = guides.filter { q.isBlank() || it.title.contains(q, true) || it.sub.contains(q, true) }
            if (filtered.isEmpty()) {
                gridContainer.addView(tv(ctx, "No tutorials matching \"$q\"", 11f, CosmicTheme.INK_MUTED).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(ctx, 20), 0, dp(ctx, 20))
                })
                return
            }
            val rows = filtered.chunked(2)
            for (pair in rows) {
                val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                pair.forEachIndexed { idx, g ->
                    val card = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FA.toInt(), Color.WHITE)
                        setPadding(dp(ctx, 7), dp(ctx, 7), dp(ctx, 7), dp(ctx, 7))
                    }
                    // Thumbnail preview banner with centered Play button + duration
                    val thumb = FrameLayout(ctx).apply {
                        background = GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            intArrayOf(g.bgStart, g.bgEnd)
                        ).apply { cornerRadius = dp(ctx, 10).toFloat() }
                        contentDescription = "Watch ${g.title} video"
                        setOnClickListener { onOpenBrowserUrl(g.guideUrl) }
                    }.cosmicPress()
                    val titleInBanner = tv(ctx, g.title.uppercase(), 10f, if (g.bgStart == 0xFFDCEBFF.toInt()) CosmicTheme.INK_DARK else Color.WHITE, true)
                    thumb.addView(titleInBanner, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.TOP).apply {
                        leftMargin = dp(ctx, 8); topMargin = dp(ctx, 8)
                    })
                    val playCircle = FrameLayout(ctx).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(CosmicTheme.ROYAL_BLUE)
                            setStroke(dp(ctx, 2), Color.WHITE)
                        }
                        addView(IconView(ctx, "play", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15), Gravity.CENTER))
                    }
                    thumb.addView(playCircle, FrameLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32), Gravity.CENTER))
                    val durBadge = TextView(ctx).apply {
                        text = g.duration
                        textSize = 8f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        background = CosmicTheme.pillChip(ctx, 0xAA040C20.toInt(), 0x55FFFFFF, 7)
                        setPadding(dp(ctx, 5), dp(ctx, 1), dp(ctx, 5), dp(ctx, 1))
                    }
                    thumb.addView(durBadge, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.BOTTOM).apply {
                        rightMargin = dp(ctx, 6); bottomMargin = dp(ctx, 5)
                    })
                    card.addView(thumb, LinearLayout.LayoutParams(-1, dp(ctx, 74)).apply { bottomMargin = dp(ctx, 6) })

                    // Card title + description + status action
                    val meta = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setOnClickListener { onNavigate(g.route) }
                    }
                    meta.addView(FrameLayout(ctx).apply {
                        background = CosmicTheme.pillChip(ctx, 0xFFEBF3FF.toInt(), 0xFFD0E2FF.toInt(), 7)
                        addView(IconView(ctx, g.icon, g.accent), FrameLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(dp(ctx, 24), dp(ctx, 24)).apply { marginEnd = dp(ctx, 6) })
                    val txtCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    txtCol.addView(tv(ctx, g.title, 11f, CosmicTheme.INK_DARK, true))
                    txtCol.addView(tv(ctx, g.sub, 8.5f, CosmicTheme.INK_MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    meta.addView(txtCol, LinearLayout.LayoutParams(0, -2, 1f))
                    card.addView(meta, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 5) })

                    val stRow = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setOnClickListener { onNavigate(g.route) }
                    }
                    val pBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = if (g.done) 100 else 35
                        progressTintList = android.content.res.ColorStateList.valueOf(if (g.done) CosmicTheme.GREEN_LIVE else CosmicTheme.ROYAL_BLUE)
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE5EEFA.toInt())
                    }
                    stRow.addView(pBar, LinearLayout.LayoutParams(0, dp(ctx, 4), 1f).apply { marginEnd = dp(ctx, 6) })
                    stRow.addView(tv(ctx, g.statusText, 8.5f, if (g.done) 0xFF158A48.toInt() else CosmicTheme.ROYAL_BLUE, true))
                    card.addView(stRow)

                    r.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (idx == 0 && pair.size == 2) marginEnd = dp(ctx, 6)
                    })
                }
                if (pair.size == 1) r.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                gridContainer.addView(r, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })
            }
        }
        renderGrid(setupSearchQuery)
        searchEt.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                setupSearchQuery = s?.toString().orEmpty()
                renderGrid(setupSearchQuery)
            }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        col.addView(gridContainer)

        // Bottom Setup Checklist Summary Card
        val doneCount = guides.count { it.done }
        val nextGuide = guides.firstOrNull { !it.done } ?: guides.first()
        val footCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD0E2FF.toInt(), 0xFFF5F9FF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
        }
        val countBadge = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFEAF2FF.toInt())
                setStroke(dp(ctx, 2), CosmicTheme.ROYAL_BLUE)
            }
        }
        countBadge.addView(tv(ctx, "$doneCount/4", 10.5f, CosmicTheme.ROYAL_BLUE, true).apply { gravity = Gravity.CENTER })
        footCard.addView(countBadge, LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 38)).apply { marginEnd = dp(ctx, 9) })

        val footMid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        footMid.addView(tv(ctx, "Your Setup Checklist", 11f, CosmicTheme.INK_DARK, true))
        footMid.addView(tv(ctx, if (doneCount == 4) "All setup steps complete!" else "Next: ${nextGuide.title}", 9f, CosmicTheme.INK_MUTED))
        footCard.addView(footMid, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })

        val contBtn = TextView(ctx).apply {
            text = if (doneCount == 4) "Done ✓" else "Continue →"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = CosmicTheme.blueButton(ctx, 14)
            setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            setOnClickListener { onNavigate(nextGuide.route) }
        }.cosmicPress()
        footCard.addView(contBtn)
        col.addView(footCard)

        scroll.addView(col, -1, -2)
        return scroll
    }
}
