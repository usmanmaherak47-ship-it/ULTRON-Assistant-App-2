package com.sara.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import kotlin.math.abs
import kotlin.math.sin

/**
 * Luminous Frost-White AI & Voice Suite rendered inside CosmicShell's Center Stage:
 * 1. AI & Voice Main (AI_Voice_main)
 * 2. Search in Settings (ai_search)
 * 3. Hey AIRA Wake Word (wakeword)
 * 4. Personality Setup (Personality_setup — Pill / Orb / Circle, Mood, Voice, Speed, Preview)
 * 5. AI Rules Setup (AI_Rules_setup — Send / Delete / Unsafe gates, Active Rules, + Add Rule)
 * 6. Memory & Response Style (Memory_setup — Long-term, Learn Prefs, Style, Language, Real Storage & Items)
 */
object CosmicAiVoiceCenter {

    private fun dp(ctx: Context, v: Int) = CosmicTheme.dp(ctx, v)

    private fun tv(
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

    private fun blueNewPill(ctx: Context, text: String = "NEW"): TextView = TextView(ctx).apply {
        this.text = text
        textSize = 9.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        background = CosmicTheme.blueButton(ctx, 12)
        setPadding(dp(ctx, 9), dp(ctx, 3), dp(ctx, 9), dp(ctx, 3))
    }

    private fun greenCheckCircle(ctx: Context): View = FrameLayout(ctx).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFF1EC973.toInt())
        }
        addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12), Gravity.CENTER))
    }

    private fun breadcrumb(ctx: Context, section: String, page: String, onBack: () -> Unit): View {
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 28)
            contentDescription = "Back to $section"
            setOnClickListener { onBack() }
        }.cosmicPress()
        r.addView(IconView(ctx, "back", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
        r.addView(tv(ctx, "$section  ›  ", 10.5f, CosmicTheme.INK_MUTED, true))
        r.addView(tv(ctx, page, 10.5f, CosmicTheme.ROYAL_BLUE, true))
        return r
    }

    private fun statusToggleSwitch(ctx: Context, checked: Boolean, onChange: (Boolean) -> Unit): View {
        var on = checked
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumWidth = dp(ctx, 64)
            minimumHeight = dp(ctx, 32)
            setPadding(dp(ctx, 9), dp(ctx, 3), dp(ctx, 5), dp(ctx, 3))
        }
        val txt = TextView(ctx).apply {
            textSize = 10.5f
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
            box.background = if (on) {
                CosmicTheme.blueButton(ctx, 16)
            } else {
                CosmicTheme.pillChip(ctx, 0xFFE3EBF8.toInt(), 0xFFC8D7F0.toInt(), 16)
            }
        }
        style()
        box.addView(txt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 4) })
        box.addView(knob, LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)))
        box.setOnClickListener {
            on = !on
            style()
            onChange(on)
        }
        return box
    }

    // ─── 1. AI & VOICE MAIN SCREEN (AI_Voice_main) ─────────────────────────────

    fun buildMain(
        ctx: Context,
        onNavigate: (String) -> Unit,
        onToggleVoice: () -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(ctx, 6), dp(ctx, 4), dp(ctx, 6), dp(ctx, 8))
        }

        // Top pill badge "AI & VOICE"
        val topPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFCEE0FC.toInt(), 0xFFF3F8FF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 3), dp(ctx, 10), dp(ctx, 3))
        }
        topPill.addView(IconView(ctx, "mic", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12)).apply { marginEnd = dp(ctx, 5) })
        topPill.addView(tv(ctx, "AI & VOICE", 9.5f, CosmicTheme.INK_MUTED, true))
        col.addView(topPill, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(ctx, 5) })

        // Decorative mini waveform bar
        col.addView(IconView(ctx, "wave", 0xFF42A8FF.toInt()), LinearLayout.LayoutParams(dp(ctx, 64), dp(ctx, 16)).apply { bottomMargin = dp(ctx, 2) })

        // Heading "AI & Voice" (Voice in bright Royal Blue)
        val spanTitle = SpannableString("AI & Voice").apply {
            setSpan(ForegroundColorSpan(CosmicTheme.ROYAL_BLUE), 5, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        col.addView(TextView(ctx).apply {
            text = spanTitle
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
        })
        col.addView(tv(ctx, "Choose a function.", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(ctx, 10) })

        val wakeOn = WakeWordEngine.isEnabled()
        val bubbleShape = FloatingBubbleService.shape().replaceFirstChar { it.uppercase() }
        val rulesCount = AiVoiceStore.loadRuleCards().count { it.enabled }

        data class MenuRow(
            val icon: String,
            val iconBg: Int,
            val iconCol: Int,
            val title: String,
            val sub: String,
            val pillText: String?,
            val checkDone: Boolean,
            val dest: String
        )

        val rows = listOf(
            MenuRow(
                "search", 0xFFE3EEFF.toInt(), CosmicTheme.ROYAL_BLUE,
                "Search in Settings",
                "Search across all assistant settings instantly.",
                null, true, "ai_search"
            ),
            MenuRow(
                "mic", 0xFFE2F0FF.toInt(), 0xFF0077FF.toInt(),
                "Hey AIRA Wake Word",
                if (wakeOn) "Active phrase: \"${WakeWordEngine.wakePhrase()}\"" else "Activate hands-free with your wake phrase.",
                if (wakeOn) "ON" else "NEW", false, "wakeword"
            ),
            MenuRow(
                "sparkle", 0xFFE7EBFF.toInt(), 0xFF4F46E5.toInt(),
                "Personality Pill Orb",
                "Shape: $bubbleShape • Mood: ${AiVoiceStore.currentMood()} • Voice: ${Store.s("voice", "Aoede")}",
                "NEW", false, "personality"
            ),
            MenuRow(
                "brain", 0xFFE3F2FF.toInt(), 0xFF0284C7.toInt(),
                "Memory & Response Style",
                "Control what AIRA remembers and how it replies (${Store.s("style", "Short")}).",
                null, true, "ai_memory"
            ),
            MenuRow(
                "shield", 0xFFE5F6EF.toInt(), 0xFF059669.toInt(),
                "AI Rules",
                "$rulesCount active rule(s) • Permissions, limits and behaviour.",
                null, true, "ai_rules"
            )
        )

        for (item in rows) {
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(ctx, 50)
                background = CosmicTheme.whiteCard(ctx, 14)
                setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7))
                elevation = dp(ctx, 2).toFloat()
                contentDescription = "${item.title}. ${item.sub}"
                setOnClickListener { onNavigate(item.dest) }
            }.cosmicPress()

            val icBox = FrameLayout(ctx).apply {
                background = CosmicTheme.pillChip(ctx, item.iconBg, 0x3342A8FF, 11)
                addView(IconView(ctx, item.icon, item.iconCol), FrameLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18), Gravity.CENTER))
            }
            card.addView(icBox, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)).apply { marginEnd = dp(ctx, 10) })

            val txtCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            txtCol.addView(tv(ctx, item.title, 13f, CosmicTheme.INK_DARK, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            txtCol.addView(tv(ctx, item.sub, 10f, CosmicTheme.INK_MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(txtCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })

            if (item.pillText != null) {
                val p = blueNewPill(ctx, item.pillText)
                if (item.pillText == "ON") {
                    p.background = CosmicTheme.pillChip(ctx, 0xFF1EC973.toInt(), 0xFF16A34A.toInt(), 12)
                }
                card.addView(p, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 8) })
            } else if (item.checkDone) {
                card.addView(greenCheckCircle(ctx), LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)).apply { marginEnd = dp(ctx, 8) })
            }
            card.addView(IconView(ctx, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)))
            col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })
        }

        // Compact quick row at bottom for Voice Live & Floating Bubble
        val quickRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(ctx, 2), 0, 0)
        }
        val voiceBtn = TextView(ctx).apply {
            text = if (Brain.active) "● Stop Live Voice" else "🎙 Start Live Voice"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = if (Brain.active) CosmicTheme.pillChip(ctx, 0xFF16A34A.toInt(), 0xFF22C55E.toInt(), 14) else CosmicTheme.blueButton(ctx, 14)
            setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            setOnClickListener { onToggleVoice() }
        }.cosmicPress()
        val bubbleBtn = TextView(ctx).apply {
            text = "Floating Orb / Pill"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.ROYAL_BLUE)
            gravity = Gravity.CENTER
            background = CosmicTheme.whiteCard(ctx, 14, CosmicTheme.ROYAL_BLUE, Color.WHITE)
            setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            setOnClickListener { onNavigate("quickhub") }
        }.cosmicPress()

        quickRow.addView(voiceBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 8) })
        quickRow.addView(bubbleBtn, LinearLayout.LayoutParams(-2, -2))
        col.addView(quickRow)

        scroll.addView(col, -1, -2)
        return scroll
    }

    // ─── 2. SEARCH IN SETTINGS ─────────────────────────────────────────────────

    fun buildSearch(
        ctx: Context,
        onBack: () -> Unit,
        onNavigate: (String) -> Unit
    ): View {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        root.addView(breadcrumb(ctx, "AI & Voice", "Search in Settings", onBack), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })
        root.addView(tv(ctx, "Search in Settings", 20f, CosmicTheme.INK_DARK, true))
        root.addView(tv(ctx, "Jump to any AI, voice, connector, or phone setting.", 11f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        val searchBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFF9AC5FF.toInt(), Color.WHITE)
            setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
        }
        searchBox.addView(IconView(ctx, "search", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)).apply { marginEnd = dp(ctx, 8) })
        val input = EditText(ctx).apply {
            hint = "Search wake word, personality, rules, memory, keys..."
            setHintTextColor(CosmicTheme.INK_MUTED)
            setTextColor(CosmicTheme.INK_DARK)
            textSize = 12f
            isSingleLine = true
            background = null
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        searchBox.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(searchBox, LinearLayout.LayoutParams(-1, dp(ctx, 42)).apply { bottomMargin = dp(ctx, 8) })

        data class Entry(val title: String, val sub: String, val dest: String, val kw: String)
        val all = listOf(
            Entry("Hey AIRA Wake Word", "Hands-free offline wake phrase", "wakeword", "wake word hey aira ultron offline whisper mic"),
            Entry("Personality Pill Orb", "Shape, Mood, Voice style & animation speed", "personality", "personality pill orb circle mood voice speed avatar"),
            Entry("Memory & Response Style", "Long-term memory, style, language & storage", "ai_memory", "memory facts style urdu english storage clear"),
            Entry("AI Rules", "Send/delete approvals & custom safety rules", "ai_rules", "rules safety sentinel block approval confirm"),
            Entry("Gemini & OpenRouter API Keys", "AI engine, primary model & auto-fallback", "set_ai", "gemini openrouter api key model fallback"),
            Entry("Connectors", "YouTube Studio, Facebook Studio, Instagram, TikTok, Google", "connections", "youtube facebook instagram tiktok google studio connect"),
            Entry("Floating Bubble Overlay", "Start/stop system floating Pill/Orb", "quickhub", "floating bubble overlay widget"),
            Entry("Accessibility & Phone Control", "Screen reading, gestures & WhatsApp assistant", "set_phone", "accessibility phone control whatsapp permissions"),
            Entry("Diagnostics & Server", "API health, crash report & ULTRON Server", "diag", "diagnostics server test internet battery")
        )

        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val resultsCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(resultsCol, -1, -2)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun render(q: String) {
            resultsCol.removeAllViews()
            val query = q.trim().lowercase()
            val matches = if (query.isEmpty()) all else all.filter {
                it.title.lowercase().contains(query) || it.sub.lowercase().contains(query) || it.kw.contains(query)
            }
            if (matches.isEmpty()) {
                resultsCol.addView(tv(ctx, "No settings match \"$q\"", 12f, CosmicTheme.INK_MUTED).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(ctx, 12), dp(ctx, 20), dp(ctx, 12), dp(ctx, 20))
                })
                return
            }
            for (m in matches) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = CosmicTheme.whiteCard(ctx, 12)
                    setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
                    setOnClickListener { onNavigate(m.dest) }
                }.cosmicPress()
                val textCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                textCol.addView(tv(ctx, m.title, 12.5f, CosmicTheme.INK_DARK, true))
                textCol.addView(tv(ctx, m.sub, 10f, CosmicTheme.INK_MUTED))
                row.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(IconView(ctx, "chev", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)))
                resultsCol.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })
            }
        }
        render("")
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = render(s?.toString().orEmpty())
            override fun afterTextChanged(s: Editable?) = Unit
        })
        return root
    }

    // ─── 3. HEY AIRA WAKE WORD SETUP ───────────────────────────────────────────

    fun buildWakeWord(
        ctx: Context,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        col.addView(breadcrumb(ctx, "AI & Voice", "Hey AIRA Wake Word", onBack), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })

        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(tv(ctx, "Hey AIRA Wake Word", 20f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        val wakeOn = WakeWordEngine.isEnabled()
        head.addView(blueNewPill(ctx, if (wakeOn) "ACTIVE" else "HANDS-FREE"))
        col.addView(head)
        col.addView(tv(ctx, "Offline Android SpeechRecognizer loop — 100% free & battery-safe.", 10.5f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Master Wake Word Card
        val masterCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14)
            setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9))
        }
        val mTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        mTxt.addView(tv(ctx, "Enable Wake Word", 13f, CosmicTheme.INK_DARK, true))
        mTxt.addView(tv(ctx, "Engine status: ${WakeWordEngine.statusText}", 10f, CosmicTheme.INK_MUTED))
        masterCard.addView(mTxt, LinearLayout.LayoutParams(0, -2, 1f))
        masterCard.addView(statusToggleSwitch(ctx, wakeOn) { next ->
            if (next && ctx is Activity && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ctx.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
                Toast.makeText(ctx, "Mic permission allow karein", Toast.LENGTH_SHORT).show()
                onRefresh()
            } else {
                WakeWordEngine.setEnabled(ctx, next)
                Toast.makeText(ctx, if (next) "Wake Word ON (${WakeWordEngine.wakePhrase()})" else "Wake Word OFF", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        })
        col.addView(masterCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Offline Whisper Card
        val offlineOn = WakeWordEngine.preferOffline()
        val offCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14)
            setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9))
        }
        val oTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        oTxt.addView(tv(ctx, "Prefer Offline Recognition", 13f, CosmicTheme.INK_DARK, true))
        oTxt.addView(tv(ctx, "Uses on-device speech pack without internet latency.", 10f, CosmicTheme.INK_MUTED))
        offCard.addView(oTxt, LinearLayout.LayoutParams(0, -2, 1f))
        offCard.addView(statusToggleSwitch(ctx, offlineOn) { next ->
            Store.put("offline_whisper_on", next)
            if (WakeWordEngine.isEnabled()) {
                WakeWordEngine.stopLoop()
                WakeWordEngine.startLoop(ctx)
            }
            Toast.makeText(ctx, if (next) "Offline speech preferred" else "Auto hybrid recognition", Toast.LENGTH_SHORT).show()
        })
        col.addView(offCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Wake Phrase Editor Card
        val phraseCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14)
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
        }
        phraseCard.addView(tv(ctx, "Custom Wake Phrase", 13f, CosmicTheme.INK_DARK, true))
        val phraseEt = EditText(ctx).apply {
            setText(WakeWordEngine.wakePhrase())
            hint = "e.g. Hey AIRA"
            setTextColor(CosmicTheme.INK_DARK)
            setHintTextColor(CosmicTheme.INK_MUTED)
            textSize = 13f
            isSingleLine = true
            background = CosmicTheme.whiteCard(ctx, 10, 0xFFBCD4F8.toInt(), 0xFFF5F9FF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7))
        }
        phraseCard.addView(phraseEt, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(ctx, 6); bottomMargin = dp(ctx, 7) })

        val chipRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Hey AIRA", "Hey ULTRON", "AIRA suno").forEachIndexed { idx, preset ->
            val chip = tv(ctx, preset, 10.5f, CosmicTheme.ROYAL_BLUE, true).apply {
                gravity = Gravity.CENTER
                background = CosmicTheme.whiteCard(ctx, 10, 0xFF9AC5FF.toInt(), 0xFFEBF4FF.toInt())
                setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 8), dp(ctx, 5))
                setOnClickListener { phraseEt.setText(preset) }
            }
            chipRow.addView(chip, LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx < 2) marginEnd = dp(ctx, 6) })
        }
        phraseCard.addView(chipRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        val btnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val saveBtn = TextView(ctx).apply {
            text = "✓  Save Phrase"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = CosmicTheme.blueButton(ctx, 14)
            setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
            setOnClickListener {
                val p = phraseEt.text.toString().trim().ifBlank { "Hey AIRA" }
                Store.put("wake_phrase", p)
                if (WakeWordEngine.isEnabled()) {
                    WakeWordEngine.stopLoop()
                    WakeWordEngine.startLoop(ctx)
                }
                Toast.makeText(ctx, "Saved: $p", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        }.cosmicPress()
        val testBtn = TextView(ctx).apply {
            text = "Test One-Shot Mic"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFC5D8F8.toInt(), 0xFFF3F8FF.toInt())
            setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
            setOnClickListener {
                Toast.makeText(ctx, "Bolein… sun raha hoon", Toast.LENGTH_SHORT).show()
                WakeWordEngine.listenOnceOffline(
                    ctx,
                    onResult = { res -> Toast.makeText(ctx, "Heard: $res", Toast.LENGTH_LONG).show() },
                    onError = { err -> Toast.makeText(ctx, err, Toast.LENGTH_SHORT).show() }
                )
            }
        }.cosmicPress()
        btnRow.addView(saveBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })
        btnRow.addView(testBtn, LinearLayout.LayoutParams(0, -2, 1f))
        phraseCard.addView(btnRow)
        col.addView(phraseCard)

        scroll.addView(col, -1, -2)
        return scroll
    }

    // ─── 4. PERSONALITY SETUP (Personality_setup) ──────────────────────────────

    fun buildPersonality(
        ctx: Context,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        var presence = AiVoiceStore.avatarPresence()
        var shape = FloatingBubbleService.shape()
        var mood = AiVoiceStore.currentMood()
        var voice = Store.s("voice", "Aoede").ifBlank { "Aoede" }
        var speed = AiVoiceStore.animSpeed()

        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        col.addView(breadcrumb(ctx, "AI & Voice", "Personality", onBack))

        // Header row: Personality NEW + Avatar Presence toggle
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 2), 0, dp(ctx, 6))
        }
        val titleBlock = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val tLine = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tLine.addView(tv(ctx, "Personality", 21f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 7) })
        tLine.addView(blueNewPill(ctx, "NEW"))
        titleBlock.addView(tLine)
        titleBlock.addView(tv(ctx, "Pill and Orb shape", 10.5f, CosmicTheme.INK_MUTED))
        header.addView(titleBlock, LinearLayout.LayoutParams(0, -2, 1f))

        val presLabel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(0, 0, dp(ctx, 7), 0)
        }
        presLabel.addView(tv(ctx, "Avatar Presence", 10.5f, CosmicTheme.INK_DARK, true))
        presLabel.addView(tv(ctx, "Show personality avatar", 8.5f, CosmicTheme.INK_MUTED))
        header.addView(presLabel)
        header.addView(statusToggleSwitch(ctx, presence) { presence = it })
        col.addView(header)

        // Top 2-column Grid: Shape (left) & Mood (right)
        val topGrid = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

        // Shape Card
        val shapeCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14)
            setPadding(dp(ctx, 9), dp(ctx, 8), dp(ctx, 9), dp(ctx, 8))
        }
        shapeCard.addView(tv(ctx, "Shape", 12f, CosmicTheme.INK_DARK, true))
        shapeCard.addView(tv(ctx, "Choose your avatar form", 9f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        val shapeRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val shapeBoxes = LinkedHashMap<String, LinearLayout>()
        val shapeTitles = listOf("pill" to "Pill", "orb" to "Orb", "circle" to "Circle")

        class PreviewWaveView(c: Context) : View(c) {
            private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
            private val glowP = Paint(Paint.ANTI_ALIAS_FLAG)
            private val r = RectF()
            private val startNs = System.nanoTime()

            override fun onDraw(canvas: Canvas) {
                if (width <= 0 || height <= 0) return
                val spd = AiVoiceStore.speedMultiplier(speed)
                val t = ((System.nanoTime() - startNs) / 1_000_000_000f) * spd
                val midY = height * 0.54f
                val bars = 38
                for (i in 0 until bars) {
                    val q = i / (bars - 1f)
                    val bx = width * 0.08f + width * 0.84f * q
                    val env = (0.18f + 0.82f * (1f - abs(q - 0.5f) * 1.9f)).coerceIn(0.1f, 1f)
                    val wave = abs(sin(t * 5.8f + i * 0.5f))
                    val bh = 3f + wave * height * 0.36f * env
                    lineP.color = 0xFF2384FF.toInt()
                    lineP.alpha = 180
                    lineP.strokeWidth = 3.2f
                    canvas.drawLine(bx, midY - bh, bx, midY + bh, lineP)
                }
                val cx = width * 0.5f
                val cy = height * 0.72f
                when (shape) {
                    "pill" -> {
                        r.set(cx - dp(ctx, 24), cy - dp(ctx, 8), cx + dp(ctx, 24), cy + dp(ctx, 8))
                        glowP.shader = LinearGradient(r.left, r.top, r.right, r.bottom, 0xFF66D8FF.toInt(), 0xFF1A64E8.toInt(), Shader.TileMode.CLAMP)
                        canvas.drawRoundRect(r, dp(ctx, 8).toFloat(), dp(ctx, 8).toFloat(), glowP)
                        glowP.shader = null
                    }
                    "circle" -> {
                        lineP.style = Paint.Style.STROKE
                        lineP.strokeWidth = 4f
                        lineP.color = 0xFF39A8FF.toInt()
                        canvas.drawCircle(cx, cy, dp(ctx, 10).toFloat(), lineP)
                        lineP.style = Paint.Style.FILL
                    }
                    else -> {
                        glowP.color = 0xFF2F9BFF.toInt()
                        canvas.drawCircle(cx, cy, dp(ctx, 10).toFloat(), glowP)
                    }
                }
                if (isAttachedToWindow && windowVisibility == VISIBLE) postInvalidateDelayed(40L)
            }
        }
        val previewWave = PreviewWaveView(ctx)

        fun styleShapes() {
            for ((key, box) in shapeBoxes) {
                val sel = key == shape
                box.background = CosmicTheme.whiteCard(
                    ctx, 11,
                    if (sel) CosmicTheme.ROYAL_BLUE else 0xFFD4E2F9.toInt(),
                    if (sel) 0xFFE8F3FF.toInt() else 0xFFF7FAFF.toInt()
                )
            }
            previewWave.invalidate()
        }

        for ((key, label) in shapeTitles) {
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(ctx, 4), dp(ctx, 6), dp(ctx, 4), dp(ctx, 6))
                setOnClickListener { shape = key; styleShapes() }
            }.cosmicPress()
            val glyph = View(ctx).apply {
                background = when (key) {
                    "pill" -> CosmicTheme.blueButton(ctx, 10)
                    "circle" -> GradientDrawable().apply {
                        this.shape = GradientDrawable.OVAL
                        setColor(0x00000000)
                        setStroke(dp(ctx, 3), CosmicTheme.ROYAL_BLUE)
                    }
                    else -> GradientDrawable().apply {
                        this.shape = GradientDrawable.OVAL
                        setColor(0xFF2584FF.toInt())
                    }
                }
            }
            val gw = if (key == "pill") dp(ctx, 34) else dp(ctx, 24)
            val gh = if (key == "pill") dp(ctx, 16) else dp(ctx, 24)
            cell.addView(FrameLayout(ctx).apply {
                addView(glyph, FrameLayout.LayoutParams(gw, gh, Gravity.CENTER))
            }, LinearLayout.LayoutParams(-1, dp(ctx, 28)))
            cell.addView(tv(ctx, label, 9.5f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(ctx, 4) })
            shapeBoxes[key] = cell
            shapeRow.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { if (key != "circle") marginEnd = dp(ctx, 5) })
        }
        shapeCard.addView(shapeRow)
        topGrid.addView(shapeCard, LinearLayout.LayoutParams(0, -1, 0.44f).apply { marginEnd = dp(ctx, 7) })

        // Mood Card
        val moodCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14)
            setPadding(dp(ctx, 9), dp(ctx, 8), dp(ctx, 9), dp(ctx, 8))
        }
        moodCard.addView(tv(ctx, "Mood", 12f, CosmicTheme.INK_DARK, true))
        moodCard.addView(tv(ctx, "Set the tone of AIRA", 9f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        val moodRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val moodBoxes = LinkedHashMap<String, LinearLayout>()

        fun styleMoods() {
            for ((id, box) in moodBoxes) {
                val sel = id == mood
                box.background = CosmicTheme.whiteCard(
                    ctx, 11,
                    if (sel) CosmicTheme.ROYAL_BLUE else 0xFFD4E2F9.toInt(),
                    if (sel) 0xFFE8F3FF.toInt() else 0xFFF7FAFF.toInt()
                )
            }
        }

        val moodIcons = mapOf("Friendly" to "smile", "Calm" to "moon", "Energetic" to "bolt", "Professional" to "star")
        val moodCols = mapOf("Friendly" to 0xFFF59E0B.toInt(), "Calm" to 0xFF6366F1.toInt(), "Energetic" to 0xFFF97316.toInt(), "Professional" to 0xFF0284C7.toInt())
        AiVoiceStore.moods.forEachIndexed { idx, m ->
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(ctx, 3), dp(ctx, 5), dp(ctx, 3), dp(ctx, 5))
                setOnClickListener { mood = m.id; styleMoods() }
            }.cosmicPress()
            cell.addView(IconView(ctx, moodIcons[m.id] ?: "smile", moodCols[m.id] ?: CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 19), dp(ctx, 19)).apply { bottomMargin = dp(ctx, 3) })
            cell.addView(tv(ctx, m.title, 9f, CosmicTheme.INK_DARK, true).apply { maxLines = 1 })
            cell.addView(tv(ctx, m.sub, 7.2f, CosmicTheme.INK_MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            moodBoxes[m.id] = cell
            moodRow.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx < AiVoiceStore.moods.lastIndex) marginEnd = dp(ctx, 4) })
        }
        moodCard.addView(moodRow)
        topGrid.addView(moodCard, LinearLayout.LayoutParams(0, -1, 0.56f))
        col.addView(topGrid, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        styleShapes()
        styleMoods()

        // Row 2: Voice Style & Animation Speed
        val midRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

        val voiceCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14)
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
        }
        val vTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        vTxt.addView(tv(ctx, "Voice Style", 11.5f, CosmicTheme.INK_DARK, true))
        vTxt.addView(tv(ctx, "How AIRA sounds", 8.5f, CosmicTheme.INK_MUTED))
        voiceCard.addView(vTxt, LinearLayout.LayoutParams(0, -2, 1f))

        val voicePick = TextView(ctx).apply {
            text = "$voice ▾"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            background = CosmicTheme.whiteCard(ctx, 10, 0xFFBCD4F8.toInt(), 0xFFF2F7FF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5))
            setOnClickListener {
                val voices = arrayOf("Aoede", "Zephyr", "Puck", "Charon", "Kore", "Fenrir", "Leda", "Orus")
                AlertDialog.Builder(ctx).setTitle("Select AIRA Voice")
                    .setItems(voices) { _, i ->
                        voice = voices[i]
                        text = "$voice ▾"
                    }.show()
            }
        }.cosmicPress()
        voiceCard.addView(voicePick)
        midRow.addView(voiceCard, LinearLayout.LayoutParams(0, -1, 0.45f).apply { marginEnd = dp(ctx, 7) })

        val speedCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14)
            setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 6))
        }
        val spHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        spHead.addView(tv(ctx, "Animation Speed", 11.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        val speedBadge = tv(ctx, AiVoiceStore.speedLabel(speed), 9.5f, CosmicTheme.ROYAL_BLUE, true).apply {
            background = CosmicTheme.pillChip(ctx, 0xFFE6F1FF.toInt(), 0xFFB8D6FF.toInt(), 8)
            setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2))
        }
        spHead.addView(speedBadge)
        speedCard.addView(spHead)
        val seek = SeekBar(ctx).apply {
            max = 100
            progress = speed
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    speed = p
                    speedBadge.text = AiVoiceStore.speedLabel(p)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        speedCard.addView(seek, LinearLayout.LayoutParams(-1, dp(ctx, 22)))
        midRow.addView(speedCard, LinearLayout.LayoutParams(0, -1, 0.55f))
        col.addView(midRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Preview Wave Card
        val prevCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14)
            setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 6))
        }
        val prevHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        prevHead.addView(tv(ctx, "Preview", 11.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        prevHead.addView(tv(ctx, "● Listening...", 9.5f, 0xFF16A34A.toInt(), true))
        prevCard.addView(prevHead)
        prevCard.addView(previewWave, LinearLayout.LayoutParams(-1, dp(ctx, 56)))
        col.addView(prevCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Bottom Buttons: Save + Reset to Default
        val bot = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val saveBtn = TextView(ctx).apply {
            text = "✓  Save"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = CosmicTheme.blueButton(ctx, 16)
            setPadding(dp(ctx, 24), dp(ctx, 8), dp(ctx, 24), dp(ctx, 8))
            setOnClickListener {
                AiVoiceStore.savePersonality(presence, shape, mood, voice, speed)
                FloatingBubbleService.refreshIfRunning(ctx)
                Toast.makeText(ctx, "Personality saved! ($shape • $mood • $voice)", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        }.cosmicPress()
        val resetBtn = TextView(ctx).apply {
            text = "↻  Reset to Default"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
            background = CosmicTheme.whiteCard(ctx, 16, 0xFFC5D8F8.toInt(), 0xFFF3F8FF.toInt())
            setPadding(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), dp(ctx, 8))
            setOnClickListener {
                AiVoiceStore.resetPersonalityDefaults()
                FloatingBubbleService.refreshIfRunning(ctx)
                Toast.makeText(ctx, "Personality reset to defaults", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        }.cosmicPress()
        bot.addView(saveBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 10) })
        bot.addView(resetBtn, LinearLayout.LayoutParams(-2, -2))
        col.addView(bot)

        scroll.addView(col, -1, -2)
        return scroll
    }

    // ─── 5. AI RULES SETUP (AI_Rules_setup) ────────────────────────────────────

    fun buildAiRules(
        ctx: Context,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        col.addView(breadcrumb(ctx, "AI & Voice", "AI Rules", onBack))

        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 2), 0, dp(ctx, 6))
        }
        val hTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(tv(ctx, "AI Rules", 21f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 7) })
        titleRow.addView(FrameLayout(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CosmicTheme.ROYAL_BLUE) }
            addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20)))
        hTxt.addView(titleRow)
        hTxt.addView(tv(ctx, "Safety and behaviour limits", 10.5f, CosmicTheme.INK_MUTED))
        head.addView(hTxt, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(FrameLayout(ctx).apply {
            background = CosmicTheme.pillChip(ctx, 0xFFE3F0FF.toInt(), 0xFF9AC5FF.toInt(), 14)
            addView(IconView(ctx, "shield", CosmicTheme.ROYAL_BLUE), FrameLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 42), dp(ctx, 42)))
        col.addView(head)

        fun bigToggleCard(
            icon: String,
            title: String,
            sub: String,
            checked: Boolean,
            onToggle: (Boolean) -> Unit
        ): View {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(ctx, 13)
                setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7))
            }
            val ic = FrameLayout(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CosmicTheme.ROYAL_BLUE) }
                addView(IconView(ctx, icon, Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15), Gravity.CENTER))
            }
            row.addView(ic, LinearLayout.LayoutParams(dp(ctx, 30), dp(ctx, 30)).apply { marginEnd = dp(ctx, 9) })
            val txt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            txt.addView(tv(ctx, title, 12.5f, CosmicTheme.INK_DARK, true))
            txt.addView(tv(ctx, sub, 9.5f, CosmicTheme.INK_MUTED))
            row.addView(txt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })
            row.addView(statusToggleSwitch(ctx, checked, onToggle))
            return row
        }

        col.addView(bigToggleCard(
            "send", "Ask before sending", "Confirm before emails, messages or posts",
            AiVoiceStore.askBeforeSending()
        ) { AiVoiceStore.setAskBeforeSending(it) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        col.addView(bigToggleCard(
            "trash", "Ask before deleting", "Confirm before removing files, chats or data",
            AiVoiceStore.askBeforeDeleting()
        ) { AiVoiceStore.setAskBeforeDeleting(it) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        col.addView(bigToggleCard(
            "shield", "Block unsafe actions", "Automatically block harmful or restricted actions",
            AiVoiceStore.blockUnsafeActions()
        ) { AiVoiceStore.setBlockUnsafeActions(it) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // ACTIVE RULES Grid
        val cards = AiVoiceStore.loadRuleCards()
        val enabledCount = cards.count { it.enabled }
        val activeHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        activeHead.addView(tv(ctx, "ACTIVE RULES", 10f, CosmicTheme.INK_MUTED, true), LinearLayout.LayoutParams(0, -2, 1f))
        activeHead.addView(tv(ctx, "$enabledCount rules enabled", 10f, CosmicTheme.ROYAL_BLUE, true))
        col.addView(activeHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 5) })

        for (i in cards.indices step 2) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (j in i until minOf(i + 2, cards.size)) {
                val cItem = cards[j]
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = CosmicTheme.whiteCard(ctx, 12)
                    setPadding(dp(ctx, 8), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7))
                    setOnClickListener {
                        AiVoiceStore.toggleRuleCard(cItem.id)
                        onRefresh()
                    }
                    setOnLongClickListener {
                        if (!cItem.builtIn) {
                            AlertDialog.Builder(ctx).setTitle(cItem.title)
                                .setMessage("Delete this custom rule?")
                                .setPositiveButton("Delete") { _, _ -> AiVoiceStore.deleteCustomRuleCard(cItem.id); onRefresh() }
                                .setNegativeButton("Cancel", null).show()
                        }
                        true
                    }
                }.cosmicPress()
                val tCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                tCol.addView(tv(ctx, cItem.title, 10.5f, CosmicTheme.INK_DARK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                tCol.addView(tv(ctx, cItem.desc, 8.5f, CosmicTheme.INK_MUTED).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                card.addView(tCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 5) })
                card.addView(tv(ctx, if (cItem.enabled) "● Enabled" else "○ Off", 8.5f, if (cItem.enabled) 0xFF16A34A.toInt() else CosmicTheme.INK_MUTED, true).apply {
                    background = CosmicTheme.pillChip(ctx, if (cItem.enabled) 0xFFE6FAEF.toInt() else 0xFFF1F5FB.toInt(), if (cItem.enabled) 0xFF9DE6C0.toInt() else 0xFFD0DCEB.toInt(), 9)
                    setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2))
                })
                row.addView(card, LinearLayout.LayoutParams(0, -1, 1f).apply { if (j == i) marginEnd = dp(ctx, 6) })
            }
            if (i + 1 >= cards.size) row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })
        }

        // Bottom Add Rule + Reset buttons
        val bot = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(ctx, 2), 0, 0) }
        val addBtn = TextView(ctx).apply {
            text = "+  Add Rule"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = CosmicTheme.blueButton(ctx, 16)
            setPadding(dp(ctx, 18), dp(ctx, 8), dp(ctx, 18), dp(ctx, 8))
            setOnClickListener {
                val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), 0) }
                val titleEt = EditText(ctx).apply { hint = "Rule title (e.g. Urdu Priority)" }
                val descEt = EditText(ctx).apply { hint = "Instruction (e.g. Always reply concisely in Urdu)" }
                box.addView(titleEt)
                box.addView(descEt)
                AlertDialog.Builder(ctx).setTitle("Add AI Rule").setView(box)
                    .setPositiveButton("Add") { _, _ ->
                        val t = titleEt.text.toString().trim()
                        if (t.isNotBlank()) {
                            AiVoiceStore.addCustomRuleCard(t, descEt.text.toString())
                            Toast.makeText(ctx, "Rule added to AI prompt!", Toast.LENGTH_SHORT).show()
                            onRefresh()
                        }
                    }.setNegativeButton("Cancel", null).show()
            }
        }.cosmicPress()
        val resetBtn = TextView(ctx).apply {
            text = "↻  Reset to Default"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
            background = CosmicTheme.whiteCard(ctx, 16, 0xFFC5D8F8.toInt(), 0xFFF3F8FF.toInt())
            setPadding(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), dp(ctx, 8))
            setOnClickListener {
                AiVoiceStore.resetRulesDefaults()
                Toast.makeText(ctx, "AI Rules reset to defaults", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        }.cosmicPress()
        bot.addView(addBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 10) })
        bot.addView(resetBtn, LinearLayout.LayoutParams(-2, -2))
        col.addView(bot)

        scroll.addView(col, -1, -2)
        return scroll
    }

    // ─── 6. MEMORY & RESPONSE STYLE (Memory_setup) ─────────────────────────────

    fun buildMemory(
        ctx: Context,
        onBack: () -> Unit,
        onNavigate: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        val pillHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        pillHead.addView(breadcrumb(ctx, "AI & Voice", "Memory", onBack), LinearLayout.LayoutParams(0, -2, 1f))
        pillHead.addView(tv(ctx, "MEMORY & PERSONALITY", 8.5f, CosmicTheme.ROYAL_BLUE, true).apply {
            background = CosmicTheme.pillChip(ctx, 0xFFE6F0FF.toInt(), 0xFFC2DCFF.toInt(), 10)
            setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 8), dp(ctx, 2))
        })
        col.addView(pillHead)

        col.addView(tv(ctx, "Memory", 21f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(ctx, "How AIRA remembers and replies.", 10.5f, CosmicTheme.INK_MUTED).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Long-term Memory toggle card
        val memOn = Store.b("memory", true)
        val ltCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13)
            setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7))
        }
        ltCard.addView(FrameLayout(ctx).apply {
            background = CosmicTheme.pillChip(ctx, 0xFFE5F0FF.toInt(), 0xFFC5DDFF.toInt(), 10)
            addView(IconView(ctx, "brain", CosmicTheme.ROYAL_BLUE), FrameLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)).apply { marginEnd = dp(ctx, 9) })
        val ltTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        ltTxt.addView(tv(ctx, "Long-term Memory", 12.5f, CosmicTheme.INK_DARK, true))
        ltTxt.addView(tv(ctx, "Remember conversations & preferences across sessions", 9.5f, CosmicTheme.INK_MUTED))
        ltCard.addView(ltTxt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })
        ltCard.addView(statusToggleSwitch(ctx, memOn) { Store.put("memory", it) })
        col.addView(ltCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        // Row 2: Learn Preferences (left) & Response Style (right)
        val r2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

        val lpCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13)
            setPadding(dp(ctx, 9), dp(ctx, 7), dp(ctx, 9), dp(ctx, 7))
        }
        val lpTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        lpTxt.addView(tv(ctx, "Learn Preferences", 11.5f, CosmicTheme.INK_DARK, true))
        lpTxt.addView(tv(ctx, "Adapt to your habits & style", 8.5f, CosmicTheme.INK_MUTED))
        lpCard.addView(lpTxt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })
        lpCard.addView(statusToggleSwitch(ctx, AiVoiceStore.learnPreferences()) { AiVoiceStore.setLearnPreferences(it) })
        r2.addView(lpCard, LinearLayout.LayoutParams(0, -1, 0.43f).apply { marginEnd = dp(ctx, 6) })

        val curStyle = Store.s("style", "Short").ifBlank { "Short" }
        val stCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13)
            setPadding(dp(ctx, 9), dp(ctx, 6), dp(ctx, 9), dp(ctx, 6))
        }
        val stHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        stHead.addView(tv(ctx, "Response Style", 11.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        val stBadge = tv(ctx, "✓ Selected: $curStyle", 8.5f, CosmicTheme.ROYAL_BLUE, true).apply {
            background = CosmicTheme.pillChip(ctx, 0xFFE6F0FF.toInt(), 0xFFC5DDFF.toInt(), 8)
            setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2))
        }
        stHead.addView(stBadge)
        stCard.addView(stHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })

        val chipRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val styleChips = LinkedHashMap<String, TextView>()
        fun styleStyleChips(active: String) {
            stBadge.text = "✓ Selected: $active"
            for ((k, tvChip) in styleChips) {
                val sel = k == active
                tvChip.setTextColor(if (sel) Color.WHITE else CosmicTheme.INK_DARK)
                tvChip.background = if (sel) CosmicTheme.blueButton(ctx, 9) else CosmicTheme.whiteCard(ctx, 9, 0xFFD2E2FA.toInt(), 0xFFF3F8FF.toInt())
            }
        }
        AiVoiceStore.responseStyles.forEachIndexed { idx, sName ->
            val ch = tv(ctx, sName, 9f, CosmicTheme.INK_DARK, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4))
                setOnClickListener { Store.put("style", sName); styleStyleChips(sName) }
            }
            styleChips[sName] = ch
            chipRow.addView(ch, LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx < AiVoiceStore.responseStyles.lastIndex) marginEnd = dp(ctx, 4) })
        }
        styleStyleChips(curStyle)
        stCard.addView(chipRow)
        r2.addView(stCard, LinearLayout.LayoutParams(0, -1, 0.57f))
        col.addView(r2, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        // Row 3: Language (left) & Real Storage usage (right)
        val r3 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

        val langCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13)
            setPadding(dp(ctx, 9), dp(ctx, 7), dp(ctx, 9), dp(ctx, 7))
        }
        val lTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        lTxt.addView(tv(ctx, "Language", 11.5f, CosmicTheme.INK_DARK, true))
        lTxt.addView(tv(ctx, "Preferred response", 8.5f, CosmicTheme.INK_MUTED))
        langCard.addView(lTxt, LinearLayout.LayoutParams(0, -2, 1f))
        val curLang = Store.s("lang", "Urdu").ifBlank { "Urdu" }
        val langPick = TextView(ctx).apply {
            text = "$curLang ▾"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            background = CosmicTheme.whiteCard(ctx, 9, 0xFFBCD4F8.toInt(), 0xFFF2F7FF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5))
            setOnClickListener {
                val opts = AiVoiceStore.languages.toTypedArray()
                AlertDialog.Builder(ctx).setTitle("Response Language")
                    .setItems(opts) { _, i ->
                        Store.put("lang", opts[i])
                        text = "${opts[i]} ▾"
                    }.show()
            }
        }
        langCard.addView(langPick)
        r3.addView(langCard, LinearLayout.LayoutParams(0, -1, 0.43f).apply { marginEnd = dp(ctx, 6) })

        val usedBytes = try { Store.bytes() } catch (_: Throwable) { 0L }
        val itemsCount = try { Store.facts().size + Store.chatCount() + Mind.notes().size } catch (_: Throwable) { 0 }
        val stoCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13)
            setPadding(dp(ctx, 9), dp(ctx, 6), dp(ctx, 9), dp(ctx, 6))
        }
        val stoHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        stoHead.addView(tv(ctx, "Storage", 11.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        stoHead.addView(tv(ctx, "${AiVoiceStore.formatStorageSize(usedBytes)} of 100 MB", 10f, CosmicTheme.INK_DARK, true))
        stoCard.addView(stoHead)
        val stoBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = AiVoiceStore.storageProgressPercent(usedBytes)
            progressTintList = android.content.res.ColorStateList.valueOf(CosmicTheme.ROYAL_BLUE)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE1EBFA.toInt())
        }
        stoCard.addView(stoBar, LinearLayout.LayoutParams(-1, dp(ctx, 5)).apply { topMargin = dp(ctx, 3); bottomMargin = dp(ctx, 2) })
        val stoSub = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        stoSub.addView(tv(ctx, "$itemsCount items saved", 8.5f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(0, -2, 1f))
        stoSub.addView(tv(ctx, "Optimized", 8.5f, 0xFF16A34A.toInt(), true))
        stoCard.addView(stoSub)
        r3.addView(stoCard, LinearLayout.LayoutParams(0, -1, 0.57f))
        col.addView(r3, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        // Real Saved Memory Items Card
        val facts = try { Store.facts() } catch (_: Throwable) { emptyList() }
        val memCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13)
            setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7))
        }
        val mHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        mHead.addView(tv(ctx, "Memory Items", 11.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        mHead.addView(tv(ctx, "${facts.size} items  •  ", 9.5f, CosmicTheme.INK_MUTED))
        mHead.addView(tv(ctx, "+ Add", 9.5f, CosmicTheme.ROYAL_BLUE, true).apply {
            setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2))
            setOnClickListener {
                val et = EditText(ctx).apply { hint = "Kya yaad rakhun? (e.g. Mera channel name...)" }
                AlertDialog.Builder(ctx).setTitle("Add Memory").setView(et)
                    .setPositiveButton("Save") { _, _ ->
                        val v = et.text.toString().trim()
                        if (v.isNotBlank()) { Store.addFact(v); onRefresh() }
                    }.setNegativeButton("Cancel", null).show()
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 4) })
        mHead.addView(tv(ctx, "View All ›", 9.5f, CosmicTheme.ROYAL_BLUE, true).apply {
            setOnClickListener { onNavigate("memory") }
        })
        memCard.addView(mHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })

        if (facts.isEmpty()) {
            memCard.addView(tv(ctx, "Abhi koi saved memory item nahi hai. '+ Add' se add karein ya chat mein AIRA ko batayein.", 9.5f, CosmicTheme.INK_MUTED))
        } else {
            val previewFacts = facts.reversed().take(4)
            previewFacts.forEachIndexed { idx, factText ->
                val actualIdx = facts.lastIndex - idx
                val itemRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = CosmicTheme.whiteCard(ctx, 9, 0xFFE3ECFA.toInt(), 0xFFF7FAFF.toInt())
                    setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 6), dp(ctx, 5))
                }
                itemRow.addView(IconView(ctx, "star", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 7) })
                itemRow.addView(tv(ctx, factText, 10f, CosmicTheme.INK_DARK, false).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                itemRow.addView(FrameLayout(ctx).apply {
                    minimumWidth = dp(ctx, 28)
                    minimumHeight = dp(ctx, 24)
                    contentDescription = "Delete memory item"
                    addView(IconView(ctx, "trash", CosmicTheme.RED_WARN), FrameLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13), Gravity.CENTER))
                    setOnClickListener { Store.delFact(actualIdx); onRefresh() }
                })
                memCard.addView(itemRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })
            }
        }
        col.addView(memCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Bottom Clear Memory + Reset buttons
        val bot = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val clearBtn = TextView(ctx).apply {
            text = "🗑  Clear Memory"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFDC2626.toInt())
            gravity = Gravity.CENTER
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFFECACA.toInt(), 0xFFFEF2F2.toInt())
            setPadding(dp(ctx, 16), dp(ctx, 7), dp(ctx, 16), dp(ctx, 7))
            setOnClickListener {
                AlertDialog.Builder(ctx).setMessage("Saari yaaddasht, chats aur memory items delete kar dein?")
                    .setPositiveButton("Haan") { _, _ ->
                        Store.clearMemory()
                        Brain.msgs.clear()
                        Toast.makeText(ctx, "Memory cleared", Toast.LENGTH_SHORT).show()
                        onRefresh()
                    }.setNegativeButton("Nahi", null).show()
            }
        }.cosmicPress()
        val resetBtn = TextView(ctx).apply {
            text = "↻  Reset to Default"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFC5D8F8.toInt(), 0xFFF3F8FF.toInt())
            setPadding(dp(ctx, 16), dp(ctx, 7), dp(ctx, 16), dp(ctx, 7))
            setOnClickListener {
                AiVoiceStore.resetMemoryPreferencesDefaults()
                Toast.makeText(ctx, "Memory preferences reset", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        }.cosmicPress()
        bot.addView(clearBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 10) })
        bot.addView(resetBtn, LinearLayout.LayoutParams(-2, -2))
        col.addView(bot)

        scroll.addView(col, -1, -2)
        return scroll
    }
}
