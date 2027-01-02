package com.sara.assistant

import android.animation.ObjectAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Minimal Obsidian Control for ULTRON Settings (Version 5).
 * Tight, gap-free obsidian cards, live Agent/API/Phone/Sentinel status strip,
 * smooth staggered & spring animations, live search, and floating update bar.
 */
object SettingsObsidian {

    val BG_BASE = 0xFF0E0E11.toInt()
    val CARD_FILL = 0xFF17171B.toInt()
    val CARD_STROKE = 0xFF2C2C34.toInt()
    val PILL_FILL = 0xFF1C1C22.toInt()
    val PILL_STROKE = 0xFF34343D.toInt()
    val ICON_BG = 0xFF3A1117.toInt()
    val ICON_TINT = 0xFFE8505E.toInt()
    val CRIMSON = 0xFFA81E2B.toInt()
    val CRIMSON_STROKE = 0xFFCF3A48.toInt()
    val TEXT_PRIMARY = 0xFFF5F5F7.toInt()
    val TEXT_MUTED = 0xFF9696A2.toInt()
    val DOT_IDLE = 0xFF6B6B76.toInt()
    val DOT_ACTIVE = 0xFF38E66E.toInt()
    val DOT_ACCENT = 0xFFE04A56.toInt()
    val DIVIDER = 0x26FFFFFF

    /** Subtle matte-obsidian surface with soft deep-crimson top glow. */
    fun obsidianBg(): Drawable {
        val base = GradientDrawable().apply { setColor(BG_BASE) }
        val glow = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.5f, 0.0f)
            gradientRadius = 860f
            colors = intArrayOf(0x5552101A, 0x202A0A10, 0x000E0E11)
        }
        return LayerDrawable(arrayOf(base, glow))
    }

    fun cardBg(fill: Int = CARD_FILL, stroke: Int = CARD_STROKE, radiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = radiusPx
            setColor(fill)
            setStroke(1.coerceAtLeast((radiusPx * 0.06f).toInt()), stroke)
        }

    fun isSettingsRoute(route: String): Boolean =
        route == "settings" ||
            route == "set_ai" ||
            route == "set_char" ||
            route == "set_look" ||
            route == "set_phone" ||
            route == "set_priv" ||
            route == "about" ||
            route == "features" ||
            route == "explore" ||
            route == "tasks" ||
            route == "taskview" ||
            route == "agent" ||
            route == "diag" ||
            route == "hub_ai" ||
            route == "hub_workspace" ||
            route == "playground" ||
            route == "promptstudio" ||
            route == "appinspector" ||
            route == "setupguides"

    private data class CardSpec(
        val icon: String,
        val title: String,
        val sub: String,
        val dotColor: Int,
        val dest: String,
        val keywords: String
    )

    private data class StatusChip(
        val label: String,
        val dotColor: Int,
        val pulse: Boolean,
        val dest: String
    )

    private data class SearchEntry(
        val icon: String,
        val title: String,
        val section: String,
        val sub: String,
        val dest: String,
        val keywords: String
    )

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun <T : View> T.obsidianPress(): T = apply {
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.975f).scaleY(0.975f).alpha(0.9f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140).setInterpolator(OvershootInterpolator(1.2f)).start()
            }
            false
        }
    }

    private fun pulseDot(dot: View) {
        ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.35f, 1f).apply {
            duration = 2000L
            repeatCount = ObjectAnimator.INFINITE
            start()
        }
    }

    fun build(
        ctx: Context,
        releaseLabel: String,
        @Suppress("UNUSED_PARAMETER") versionName: String,
        channelShort: String,
        onBack: () -> Unit,
        onNavigate: (String) -> Unit,
        onCheckUpdate: () -> Unit,
        onAutoUpdateChanged: (Boolean) -> Unit
    ): View {
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val landscape = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val anyKeySaved = Llm.hasAnyKey()
        val engineSummary = Llm.activeEngineSummary()
        val agentReady = anyKeySaved && Store.b("agent_chat", true)
        val accOn = SaraAccessibilityService.inst != null
        val privLocked = Privacy.locked()
        val memoryOn = Store.b("memory", true)
        val themeName = Store.s("theme", "Dark")
        val lastStatus = Store.s("lastUpdStatus")
        val updateReady = lastStatus.startsWith("Ready:", ignoreCase = true)

        val cards = listOf(
            CardSpec(
                icon = "brain",
                title = "AI & APIs",
                sub = if (anyKeySaved) "$engineSummary • Auto-Fallback" else "Setup Gemini or OpenRouter key",
                dotColor = if (anyKeySaved) DOT_ACTIVE else DOT_ACCENT,
                dest = "set_ai",
                keywords = "ai gemini api key openrouter model fallback language urdu english hindi hinglish reply style connection test"
            ),
            CardSpec(
                icon = "bolt",
                title = "Autonomous Agent",
                sub = if (AgentCore.running) "Running goal now…" else if (agentReady) "Chat Agent ON • ReAct loop" else "Open Agent Command Center",
                dotColor = if (AgentCore.running) DOT_ACCENT else if (agentReady) DOT_ACTIVE else DOT_IDLE,
                dest = "agent",
                keywords = "agent autonomous react loop tool calling plan verify run goal command center"
            ),
            CardSpec(
                icon = "user",
                title = "Character & Voice",
                sub = "Avatar, voice, pitch & profile",
                dotColor = if (memoryOn) DOT_ACTIVE else DOT_IDLE,
                dest = "set_char",
                keywords = "character avatar voice pitch name profile memory"
            ),
            CardSpec(
                icon = "palette",
                title = "Appearance",
                sub = "$themeName theme & motion effects",
                dotColor = DOT_IDLE,
                dest = "set_look",
                keywords = "appearance theme dark light background animation style particles edge glow display"
            ),
            CardSpec(
                icon = "access",
                title = "Phone & Messaging",
                sub = if (accOn) "Accessibility ON • WhatsApp" else "Accessibility, WhatsApp & Tasks",
                dotColor = if (accOn) DOT_ACTIVE else DOT_IDLE,
                dest = "set_phone",
                keywords = "phone accessibility gmail browser cookies whatsapp message reading auto tasks lock screen"
            ),
            CardSpec(
                icon = "shield",
                title = "Privacy & Security",
                sub = if (privLocked) "Privacy Lock ON" else "Sentinel: ${Sentinel.statusSummary()}",
                dotColor = if (privLocked || Sentinel.pending != null) DOT_ACCENT else DOT_ACTIVE,
                dest = "set_priv",
                keywords = "privacy lock sentinel policy gate read only always ask strict approval log protected apps permissions security data"
            )
        )

        val statusChips = listOf(
            StatusChip("API: $engineSummary", if (anyKeySaved) DOT_ACTIVE else DOT_ACCENT, !anyKeySaved, "set_ai"),
            StatusChip(if (AgentCore.running) "Agent: LIVE" else if (agentReady) "Agent: ON" else "Agent: OFF", if (AgentCore.running) DOT_ACCENT else if (agentReady) DOT_ACTIVE else DOT_IDLE, AgentCore.running, "agent"),
            StatusChip(if (accOn) "Control: ON" else "Control: OFF", if (accOn) DOT_ACTIVE else DOT_IDLE, false, "set_phone"),
            StatusChip("Sentinel: ${Sentinel.mode().shortLabel}", if (Sentinel.pending != null) DOT_ACCENT else DOT_ACTIVE, Sentinel.pending != null, "set_priv")
        )

        val searchIndex = listOf(
            SearchEntry("brain", "Gemini API Key", "AI & APIs", if (Llm.hasGeminiKey()) "Saved" else "Needs setup", "set_ai", "gemini api key paste test"),
            SearchEntry("globe", "OpenRouter API Key", "AI & APIs", if (Llm.hasOpenRouterKey()) "Saved" else "Optional backup", "set_ai", "openrouter key model backup fallback"),
            SearchEntry("bolt", "Test All AI APIs", "Diagnostics", "Gemini REST + Live + OpenRouter", "diag", "connection test api health internet diagnostic"),
            SearchEntry("globe", "Connectors", "Connectors", "Google, YouTube, Facebook, Instagram, TikTok", "connections", "connections connectors google gmail drive calendar youtube facebook instagram tiktok workstation cloud grounding oauth"),
            SearchEntry("bolt", "Autonomous Agent", "Agent Center", if (agentReady) "Ready ($engineSummary)" else "Needs key", "agent", "agent autonomous goal react tool calling"),
            SearchEntry("play", "Auto Tasks", "Phone & Messaging", "Screen Plan → Verify", "tasks", "auto tasks plan verify screen"),
            SearchEntry("brain", "Language", "AI & APIs", "${Store.s("lang", "Urdu")} • Lock ON", "set_ai", "language urdu english hindi hinglish lock"),
            SearchEntry("user", "Character & Library", "Character & Voice", "Add, adjust & saved avatars", "set_char", "character avatar adjust library"),
            SearchEntry("user", "Voice & Pitch", "Character & Voice", "${Store.s("voice", "Aoede")} • ${Store.i("pitch", 100)}%", "set_char", "voice awaaz pitch"),
            SearchEntry("palette", "Display & Theme", "Appearance", "$themeName • ${Store.s("animMode", "Particles")}", "set_look", "theme dark light display"),
            SearchEntry("palette", "Animations & Edge Glow", "Appearance", if (Store.b("anim", true)) "ON" else "OFF", "set_look", "background animation particles edge glow"),
            SearchEntry("access", "Accessibility Service", "Phone & Messaging", if (accOn) "Connected" else "Off", "set_phone", "accessibility phone control screen"),
            SearchEntry("chat", "WhatsApp Assistant", "Phone & Messaging", Store.s("waauto", "Off"), "wa", "whatsapp assistant message reading auto reply"),
            SearchEntry("shield", "Sentinel Policy Gate", "Privacy & Security", Sentinel.statusSummary(), "set_priv", "sentinel approval deny mode read only strict sensitive write"),
            SearchEntry("shield", "Activity Log", "Privacy & Security", "${Privacy.entries().size} entries", "privlog", "activity log history"),
            SearchEntry("shield", "Permissions", "Privacy & Security", "Mic, camera, battery", "perms", "permissions battery mic camera notification"),
            SearchEntry("brain", "AI Playground & Agent Builder", "AI & Voice", "Custom agents & direct test sandbox", "playground", "playground agent builder custom specialist sandbox"),
            SearchEntry("sparkle", "Prompt Studio & Plugins", "AI & Voice", "Prompt templates & toggleable plugins", "promptstudio", "prompt studio plugins templates rules"),
            SearchEntry("mic", "Hey AIRA Wake Word", "AI & Voice", "Hands-free offline wake phrase", "wakeword", "wake word hey aira ultron offline whisper voice"),
            SearchEntry("sparkle", "Personality Pill Orb", "AI & Voice", "Avatar Presence, Pill/Orb/Circle, Mood & Speed", "personality", "personality pill orb circle mood voice speed avatar"),
            SearchEntry("brain", "Memory & Response Style", "AI & Voice", "Long-term memory, style, language & storage", "ai_memory", "memory response style language storage facts"),
            SearchEntry("shield", "AI Rules", "AI & Voice", "Ask before sending/deleting & active rules", "ai_rules", "ai rules safety sentinel limit ask before sending deleting"),
            SearchEntry("search", "SK App Inspector", "Workspace", "Inspect installed packages, SDK & permissions", "appinspector", "sk app inspector package permissions apk"),
            SearchEntry("play", "Setup Videos & Guides", "Workspace", "Interactive walkthroughs & tutorial videos", "setupguides", "setup video guide walkthrough tutorial help"),
            SearchEntry("bolt", "Pill/Orb Bubble Overlay", "AI & Voice", "Floating shape, size & Cosmic accent", "quickhub", "pill orb circle bubble overlay floating"),
            SearchEntry("info", "About & Updates", "Updates", "$releaseLabel • $channelShort", "about", "about version update check channel beta stable github")
        )

        val animEnabled = Store.b("anim", true)
        val easeOut = DecelerateInterpolator(1.6f)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = obsidianBg()
            setPadding(dp(if (landscape) 18 else 14), dp(if (landscape) 8 else 12), dp(if (landscape) 18 else 14), dp(if (landscape) 8 else 12))
        }

        // ---------- Header ----------
        val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val backBtn = FrameLayout(ctx).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = "Back"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(PILL_FILL)
                setStroke(dp(1), PILL_STROKE)
            }
            addView(IconView(ctx, "back", TEXT_PRIMARY), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { onBack() }
        }.obsidianPress()
        headerRow.addView(backBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        val titleView = TextView(ctx).apply {
            text = "Settings"
            textSize = if (landscape) 20f else 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(TEXT_PRIMARY)
            setPadding(dp(12), 0, dp(8), 0)
        }
        headerRow.addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))

        val badgePill = TextView(ctx).apply {
            text = "$releaseLabel • $channelShort"
            textSize = if (landscape) 11f else 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (updateReady) Color.WHITE else 0xFFD8D0D3.toInt())
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(14), dp(4), dp(14), dp(4))
            contentDescription = "$releaseLabel on $channelShort. Tap for About & Updates."
            background = cardBg(if (updateReady) 0xFF3E131B.toInt() else 0xFF23191D.toInt(), if (updateReady) CRIMSON_STROKE else 0xFF473038.toInt(), dp(24).toFloat())
            setOnClickListener { onNavigate("about") }
        }.obsidianPress()
        headerRow.addView(badgePill, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = if (landscape) dp(8) else 0 })

        // Search pill
        val searchBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(12), 0, dp(6), 0)
            background = cardBg(0xFF1A1A20.toInt(), PILL_STROKE, dp(24).toFloat())
        }
        searchBox.addView(IconView(ctx, "search", TEXT_MUTED), LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) })
        val searchInput = EditText(ctx).apply {
            hint = "Search settings…"
            setHintTextColor(0xFF777783.toInt())
            setTextColor(TEXT_PRIMARY)
            textSize = 13f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(0, dp(6), 0, dp(6))
            contentDescription = "Search settings"
            setOnFocusChangeListener { _, focused ->
                searchBox.background = cardBg(0xFF1F1F26.toInt(), if (focused) CRIMSON_STROKE else PILL_STROKE, dp(24).toFloat())
            }
        }
        searchBox.addView(searchInput, LinearLayout.LayoutParams(0, -2, 1f))
        val clearBtn = TextView(ctx).apply {
            text = "×"
            textSize = 18f
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            visibility = View.GONE
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = "Clear search"
            setOnClickListener { searchInput.setText("") }
        }
        searchBox.addView(clearBtn, LinearLayout.LayoutParams(dp(40), dp(40)))

        if (landscape) {
            headerRow.addView(searchBox, LinearLayout.LayoutParams(dp(195), -2))
            root.addView(headerRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        } else {
            root.addView(headerRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            root.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        // ---------- Compact Live Status Strip ----------
        val stripRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val stripScroll = android.widget.HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        statusChips.forEachIndexed { idx, chip ->
            val pill = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(36)
                setPadding(dp(11), dp(5), dp(11), dp(5))
                background = cardBg(0xFF151519.toInt(), 0xFF2B2B34.toInt(), dp(18).toFloat())
                contentDescription = chip.label
                setOnClickListener { onNavigate(chip.dest) }
            }.obsidianPress()
            val dot = View(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(chip.dotColor) }
            }
            pill.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) })
            if (animEnabled && chip.pulse) pulseDot(dot)
            pill.addView(TextView(ctx).apply {
                text = chip.label
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(TEXT_PRIMARY)
                maxLines = 1
            })
            stripRow.addView(pill, LinearLayout.LayoutParams(-2, -2).apply {
                marginEnd = if (idx < statusChips.lastIndex) dp(8) else 0
            })
        }
        stripScroll.addView(stripRow, -2, -2)
        root.addView(stripScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (landscape) 8 else 10) })

        if (animEnabled) {
            headerRow.alpha = 0f
            headerRow.translationY = -dp(6).toFloat()
            headerRow.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(easeOut).start()
            stripScroll.alpha = 0f
            stripScroll.animate().alpha(1f).setDuration(220).setStartDelay(50L).start()
        }

        // ---------- Content Area (Snug, Gap-Free Cards or Search Results) ----------
        val contentHost = FrameLayout(ctx)
        root.addView(contentHost, LinearLayout.LayoutParams(-1, 0, 1f))

        fun buildCard(spec: CardSpec): View {
            val card = FrameLayout(ctx).apply {
                background = cardBg(CARD_FILL, CARD_STROKE, dp(16).toFloat())
                setPadding(dp(if (landscape) 12 else 14), dp(if (landscape) 10 else 12), dp(if (landscape) 12 else 14), dp(if (landscape) 10 else 12))
                minimumHeight = dp(if (landscape) 74 else 70)
                isClickable = true
                isFocusable = true
                contentDescription = "${spec.title}. ${spec.sub}"
                setOnClickListener { onNavigate(spec.dest) }
            }.obsidianPress()

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val iconCircle = FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ICON_BG)
                    setStroke(dp(1), 0x44CF3A48)
                }
                addView(IconView(ctx, spec.icon, ICON_TINT), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            }
            val iconSize = dp(if (landscape) 40 else 42)
            row.addView(iconCircle, LinearLayout.LayoutParams(iconSize, iconSize).apply { marginEnd = dp(11) })

            val labels = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(ctx).apply {
                text = spec.title
                textSize = if (landscape) 14f else 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(TEXT_PRIMARY)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            labels.addView(TextView(ctx).apply {
                text = spec.sub
                textSize = if (landscape) 11f else 12f
                setTextColor(TEXT_MUTED)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })

            val tail = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dot = View(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(spec.dotColor) }
            }
            tail.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) })
            if (animEnabled && spec.dotColor == DOT_ACCENT) pulseDot(dot)
            tail.addView(TextView(ctx).apply {
                text = "›"
                textSize = 18f
                setTextColor(TEXT_MUTED)
            })
            row.addView(tail, LinearLayout.LayoutParams(-2, -2))

            card.addView(row, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
            return card
        }

        fun renderCards() {
            contentHost.removeAllViews()
            if (landscape) {
                val wrap = ScrollView(ctx).apply {
                    isVerticalScrollBarEnabled = false
                    isFillViewport = true
                }
                val centerBox = FrameLayout(ctx)
                val grid = GridLayout(ctx).apply {
                    columnCount = 3
                    rowCount = 2
                    useDefaultMargins = false
                }
                cards.forEachIndexed { idx, spec ->
                    val cardView = buildCard(spec)
                    if (animEnabled) {
                        cardView.alpha = 0f
                        cardView.translationY = dp(12).toFloat()
                        cardView.scaleX = 0.96f
                        cardView.scaleY = 0.96f
                        cardView.animate()
                            .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                            .setDuration(240)
                            .setStartDelay(idx * 36L)
                            .setInterpolator(easeOut)
                            .start()
                    }
                    val lp = GridLayout.LayoutParams(
                        GridLayout.spec(idx / 3),
                        GridLayout.spec(idx % 3, 1f)
                    ).apply {
                        width = 0
                        height = dp(82)
                        setMargins(dp(5), dp(5), dp(5), dp(5))
                    }
                    grid.addView(cardView, lp)
                }
                centerBox.addView(grid, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
                wrap.addView(centerBox, -1, -2)
                contentHost.addView(wrap, FrameLayout.LayoutParams(-1, -1))
            } else {
                val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
                val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                cards.forEachIndexed { idx, spec ->
                    val cardView = buildCard(spec)
                    if (animEnabled) {
                        cardView.alpha = 0f
                        cardView.translationY = dp(10).toFloat()
                        cardView.animate()
                            .alpha(1f).translationY(0f)
                            .setDuration(220)
                            .setStartDelay(idx * 34L)
                            .setInterpolator(easeOut)
                            .start()
                    }
                    col.addView(cardView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                }
                scroll.addView(col, -1, -2)
                contentHost.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            }
        }

        fun renderSearch(rawQuery: String) {
            val q = rawQuery.trim().lowercase()
            clearBtn.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
            if (q.isEmpty()) {
                renderCards()
                return
            }
            contentHost.removeAllViews()
            val hits = searchIndex.filter {
                it.title.lowercase().contains(q) ||
                    it.section.lowercase().contains(q) ||
                    it.sub.lowercase().contains(q) ||
                    it.keywords.contains(q)
            }
            val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(2), dp(2), dp(2), dp(4))
            }
            if (hits.isEmpty()) {
                col.addView(TextView(ctx).apply {
                    text = "No settings found for \"$rawQuery\""
                    textSize = 14f
                    setTextColor(TEXT_MUTED)
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(24), dp(16), dp(24))
                    background = cardBg(CARD_FILL, CARD_STROKE, dp(16).toFloat())
                }, LinearLayout.LayoutParams(-1, -2))
            } else {
                hits.forEach { item ->
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(52)
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        background = cardBg(CARD_FILL, CARD_STROKE, dp(14).toFloat())
                        contentDescription = "${item.title} in ${item.section}"
                        setOnClickListener { onNavigate(item.dest) }
                    }.obsidianPress()
                    val iconCircle = FrameLayout(ctx).apply {
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ICON_BG) }
                        addView(IconView(ctx, item.icon, ICON_TINT), FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))
                    }
                    row.addView(iconCircle, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) })
                    val txt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    txt.addView(TextView(ctx).apply {
                        text = item.title
                        textSize = 13.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(TEXT_PRIMARY)
                    })
                    txt.addView(TextView(ctx).apply {
                        text = "${item.section}  •  ${item.sub}"
                        textSize = 11f
                        setTextColor(TEXT_MUTED)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    row.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
                    row.addView(TextView(ctx).apply {
                        text = "›"
                        textSize = 18f
                        setTextColor(TEXT_MUTED)
                    })
                    col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
                }
            }
            scroll.addView(col, -1, -2)
            contentHost.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderSearch(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        renderCards()

        // ---------- Floating Bottom Update Bar ----------
        val barWrap = FrameLayout(ctx)
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg(0xFF1A1A20.toInt(), 0xFF32323B.toInt(), dp(30).toFloat())
            elevation = dp(6).toFloat()
            setPadding(dp(16), dp(3), dp(5), dp(3))
        }
        bar.addView(TextView(ctx).apply {
            text = "Auto Update"
            textSize = if (landscape) 12f else 12.5f
            setTextColor(TEXT_PRIMARY)
            setPadding(0, 0, dp(8), 0)
        })

        var autoOn = Store.b("autoupd", true)
        val autoPill = TextView(ctx).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minimumWidth = dp(52)
            minimumHeight = dp(48)
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        fun styleAutoPill() {
            autoPill.text = if (autoOn) "ON" else "OFF"
            autoPill.setTextColor(if (autoOn) Color.WHITE else TEXT_MUTED)
            autoPill.background = if (autoOn) {
                cardBg(0xFF1F2B23.toInt(), 0xFF38E66E.toInt(), dp(20).toFloat())
            } else {
                cardBg(0xFF23232A.toInt(), 0xFF454552.toInt(), dp(20).toFloat())
            }
            autoPill.contentDescription = if (autoOn) "Auto Update ON" else "Auto Update OFF"
        }
        styleAutoPill()
        autoPill.setOnClickListener {
            autoOn = !autoOn
            Store.put("autoupd", autoOn)
            styleAutoPill()
            onAutoUpdateChanged(autoOn)
        }
        bar.addView(autoPill, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })

        val checkBtn = TextView(ctx).apply {
            text = if (updateReady) "Install Update" else "Check for Updates"
            textSize = if (landscape) 12.5f else 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(18), dp(4), dp(18), dp(4))
            contentDescription = "Check GitHub for ULTRON updates"
            background = cardBg(CRIMSON, CRIMSON_STROKE, dp(24).toFloat())
            setOnClickListener { onCheckUpdate() }
        }.obsidianPress()
        bar.addView(checkBtn, LinearLayout.LayoutParams(-2, -2))

        val aboutBtn = FrameLayout(ctx).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = "About and Updates"
            addView(IconView(ctx, "info", TEXT_MUTED), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { onNavigate("about") }
        }.obsidianPress()
        bar.addView(aboutBtn, LinearLayout.LayoutParams(dp(44), dp(48)).apply { marginStart = dp(4) })

        barWrap.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        root.addView(barWrap, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (landscape) 6 else 10) })
        if (animEnabled) {
            barWrap.alpha = 0f
            barWrap.translationY = dp(14).toFloat()
            barWrap.animate().alpha(1f).translationY(0f).setDuration(240).setStartDelay(110L).setInterpolator(easeOut).start()
        }

        return root
    }
}
