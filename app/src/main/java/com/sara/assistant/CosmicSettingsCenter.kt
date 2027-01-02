package com.sara.assistant

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cosmic Frost-White Settings Center (Part 1):
 * 1. Settings Main (`settings`) — live search, status pills, 3×2 grid, bottom update bar
 * 2. AI and APIs (`set_ai`) — Gemini/OpenRouter/Custom API key cards, eye toggle, Copy/Test, fallback
 * 3. Autonomous Agent Settings (`set_agent`) — Agent Chat, Model, Language, Reply Style, 4-step pipeline
 */
object CosmicSettingsCenter {

    private fun dp(ctx: Context, v: Int) = CosmicDeviceUi.dp(ctx, v)
    private fun tv(ctx: Context, txt: String, sp: Float, col: Int, bold: Boolean = false) =
        CosmicDeviceUi.tv(ctx, txt, sp, col, bold)

    internal fun settingsPillDivider(
        ctx: Context,
        label: String,
        icon: String = "gear",
        onBack: (() -> Unit)? = null
    ): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 20), 0, dp(ctx, 20), dp(ctx, 2))
        }
        row.addView(View(ctx).apply { setBackgroundColor(0xFFC9DBF5.toInt()) }, LinearLayout.LayoutParams(0, dp(ctx, 1).coerceAtLeast(1), 1f))
        val pill = CosmicDeviceUi.badgePill(
            ctx,
            label,
            0xFFEBF3FF.toInt(),
            0xFFBBD6FC.toInt(),
            0xFF1A6BFF.toInt(),
            leadingIcon = icon
        ).apply {
            if (onBack != null) {
                minimumHeight = dp(ctx, 48)
                isClickable = true
                isFocusable = true
                contentDescription = "Back to Settings"
                cosmicPress()
                setOnClickListener { onBack() }
            }
        }
        row.addView(pill, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = dp(ctx, 10)
            marginEnd = dp(ctx, 10)
        })
        row.addView(View(ctx).apply { setBackgroundColor(0xFFC9DBF5.toInt()) }, LinearLayout.LayoutParams(0, dp(ctx, 1).coerceAtLeast(1), 1f))
        return row
    }

    private fun maskKey(raw: String): String {
        val k = raw.trim()
        if (k.isEmpty()) return "Not configured • Tap to add key"
        if (k.length <= 10) return "••••••••••"
        val head = k.take(6)
        val tail = k.takeLast(4)
        return "$head••••••••••••••$tail"
    }

    private class MiniFlowArrowView(ctx: Context) : View(ctx) {
        private var phase = 0f
        private var anim: ValueAnimator? = null
        private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val chevP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val pth = Path()

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            anim?.cancel()
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1800L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            anim = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cy = h / 2f
            lineP.strokeWidth = h * 0.24f
            lineP.color = 0x2644A6FF
            c.drawLine(0f, cy, w, cy, lineP)

            lineP.strokeWidth = h * 0.08f
            lineP.shader = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(0xFF4CA5FF.toInt(), 0xFF7B6CFF.toInt(), 0xFF28C8C8.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
            c.drawLine(0f, cy, w, cy, lineP)
            lineP.shader = null

            val px = w * (0.20f + 0.60f * phase)
            val sz = minOf(w * 0.20f, h * 0.24f)
            chevP.strokeWidth = h * 0.09f
            chevP.color = 0xFF2B7CFF.toInt()
            pth.reset()
            pth.moveTo(px - sz * 0.6f, cy - sz * 0.6f)
            pth.lineTo(px + sz * 0.25f, cy)
            pth.lineTo(px - sz * 0.6f, cy + sz * 0.6f)
            c.drawPath(pth, chevP)
        }
    }

    // ─── 1. SETTINGS MAIN (3×2 GRID + SEARCH + UPDATE BAR) ───────────────────

    private data class SettingsSearchItem(
        val icon: String,
        val title: String,
        val section: String,
        val sub: String,
        val dest: String,
        val keywords: String
    )

    fun buildMain(
        act: Activity,
        releaseLabel: String,
        versionName: String,
        channelShort: String,
        onNavigate: (String) -> Unit,
        onCheckUpdate: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 8))
        }

        col.addView(settingsPillDivider(act, "SETTINGS"))
        col.addView(tv(act, "Settings", 28f, CosmicTheme.INK_DARK, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, 0)
        })
        col.addView(tv(act, "Manage APIs, agent, voice, appearance and security", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 8))
        })

        // Live state metrics
        val customCount = loadCustomApis().size
        val connectedApis = (if (Llm.hasGeminiKey()) 1 else 0) + (if (Llm.hasOpenRouterKey()) 1 else 0) + customCount
        val agentOn = Store.b("agent_chat", true) && Llm.hasAnyKey()
        val voiceName = Store.s("voice", "Aoede").ifBlank { "Aoede" }
        val themeName = Store.s("theme", "Dark").ifBlank { "Dark" }
        val accOn = SaraAccessibilityService.inst != null
        val privLocked = Privacy.locked()
        val lastStatus = Store.s("lastUpdStatus").trim()
        val updateReady = lastStatus.startsWith("Ready:", true)
        val lastTs = Store.s("lastUpdCheck").toLongOrNull() ?: 0L
        val lastCheckedStr = if (lastTs > 0L) {
            SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(lastTs))
        } else "Not checked yet"

        // Search Bar
        val searchEt = EditText(act).apply {
            hint = "Search settings..."
            setHintTextColor(CosmicTheme.INK_MUTED)
            setTextColor(CosmicTheme.INK_DARK)
            textSize = 12.5f
            setSingleLine(true)
            background = null
            setPadding(dp(act, 6), dp(act, 6), dp(act, 6), dp(act, 6))
        }
        val searchShell = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(act, 48)
            background = CosmicTheme.whiteCard(act, 22, 0xFFCFDFF7.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 12), 0, dp(act, 10), 0)
            elevation = dp(act, 2).toFloat()
        }
        searchShell.addView(IconView(act, "search", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 17), dp(act, 17)).apply { marginEnd = dp(act, 6) })
        searchShell.addView(searchEt, LinearLayout.LayoutParams(0, -2, 1f))
        searchShell.addView(tv(act, "Ctrl  K", 9.5f, CosmicTheme.INK_MUTED, true).apply {
            background = CosmicTheme.pillChip(act, 0xFFF2F6FC.toInt(), 0xFFD5E2F5.toInt(), 7)
            setPadding(dp(act, 8), dp(act, 3), dp(act, 8), dp(act, 3))
        })
        col.addView(searchShell, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        // 3 Live Status Pills Row
        val pillsRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 7))
        }
        fun statusChip(icon: String, label: String, tint: Int, dest: String) = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(act, 48)
            background = CosmicTheme.pillChip(act, 0xFAFFFFFF.toInt(), 0xFFD0E0F7.toInt(), 18)
            setPadding(dp(act, 12), dp(act, 6), dp(act, 14), dp(act, 6))
            elevation = dp(act, 1).toFloat()
            isClickable = true
            isFocusable = true
            contentDescription = label
            cosmicPress()
            addView(IconView(act, icon, tint), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 6) })
            addView(tv(act, label, 11.5f, CosmicTheme.INK_DARK, true))
            setOnClickListener { onNavigate(dest) }
        }
        pillsRow.addView(statusChip("code", "API  •  $connectedApis", if (connectedApis > 0) 0xFF149A67.toInt() else 0xFFE2444F.toInt(), "set_ai"), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 8) })
        pillsRow.addView(statusChip("user", if (AgentCore.running) "Agent Live" else "Agent Control", if (agentOn) 0xFF1A6BFF.toInt() else CosmicTheme.INK_MUTED, "set_agent"), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 8) })
        pillsRow.addView(statusChip("shield", if (privLocked) "Locked" else "Sentinel", if (privLocked) 0xFFE2444F.toInt() else 0xFF149A67.toInt(), "set_priv"), LinearLayout.LayoutParams(-2, -2))
        col.addView(pillsRow)

        val contentHost = FrameLayout(act)
        col.addView(contentHost, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        // 3×2 Grid Cards
        data class HubCard(
            val icon: String,
            val tileBg: Int,
            val iconTint: Int,
            val title: String,
            val desc: String,
            val pillText: String,
            val pillFill: Int,
            val pillTextColor: Int,
            val pillDot: Int?,
            val dest: String,
            val isAppearanceSwatches: Boolean = false
        )

        val cards = listOf(
            HubCard(
                "code", 0xFFE3EEFF.toInt(), 0xFF1A6BFF.toInt(),
                "AI APIs", "Keys, models & providers",
                if (connectedApis > 0) "✓ $connectedApis Connected" else "Setup Needed",
                if (connectedApis > 0) 0xFFDCF7E9.toInt() else 0xFFFDEBEB.toInt(),
                if (connectedApis > 0) 0xFF147E44.toInt() else 0xFFC52838.toInt(),
                null, "set_ai"
            ),
            HubCard(
                "cpu", 0xFFEDE6FF.toInt(), 0xFF6B42E8.toInt(),
                "Autonomous Agent", "Permissions, tasks & limits",
                if (AgentCore.running) "Running" else if (agentOn) "Enabled" else "Ready",
                if (agentOn) 0xFFDCF7E9.toInt() else 0xFFEDF2FA.toInt(),
                if (agentOn) 0xFF147E44.toInt() else 0xFF4A5D80.toInt(),
                if (agentOn) 0xFF22C55E.toInt() else 0xFF8CA0C4.toInt(), "set_agent"
            ),
            HubCard(
                "wave", 0xFFFDE9EE.toInt(), 0xFFE24A68.toInt(),
                "Character Voice", "Voice, tone & language",
                "$voiceName • Natural",
                0xFFEAF3FF.toInt(), 0xFF1A6BFF.toInt(), null, "set_char"
            ),
            HubCard(
                "palette", 0xFFE6F0FF.toInt(), 0xFF1A6BFF.toInt(),
                "Appearance", "Theme, layout & effects",
                themeName,
                0xFFEEF4FC.toInt(), CosmicTheme.INK_DARK, null, "set_look",
                isAppearanceSwatches = true
            ),
            HubCard(
                "chat", 0xFFE1F9EC.toInt(), 0xFF149E62.toInt(),
                "Phone Messaging", "SMS, calls & notifications",
                if (accOn) "✓ Linked" else "Configure",
                if (accOn) 0xFFDCF7E9.toInt() else 0xFFFFF2DC.toInt(),
                if (accOn) 0xFF147E44.toInt() else 0xFFB86B09.toInt(),
                null, "set_phone_msg"
            ),
            HubCard(
                "shield", 0xFFE5EEFF.toInt(), 0xFF1E5EE0.toInt(),
                "Privacy & Security", "Data, access & Sentinel",
                if (privLocked) "Locked" else "Protected",
                if (privLocked) 0xFFFDEBEB.toInt() else 0xFFDFF7EA.toInt(),
                if (privLocked) 0xFFC52838.toInt() else 0xFF147E44.toInt(),
                if (privLocked) 0xFFE2444F.toInt() else 0xFF149A67.toInt(), "set_priv"
            )
        )

        val searchIndex = listOf(
            SettingsSearchItem("code", "AI and APIs", "Settings", "Gemini, OpenRouter & custom keys", "set_ai", "ai api gemini openrouter key model fallback"),
            SettingsSearchItem("cpu", "Autonomous Agent", "Agent Center", "Agent chat, model, language & reply style", "set_agent", "agent autonomous command center language style"),
            SettingsSearchItem("bolt", "Agent Command Center", "Agent Center", "Run real goals & ReAct loop", "agent", "command center goal plan tools verify"),
            SettingsSearchItem("wave", "Character & Voice", "Settings", "Avatar library, zoom, voice & pitch", "set_char", "character avatar voice pitch profile memory"),
            SettingsSearchItem("palette", "Appearance", "Settings", "Dark/Light/Auto theme & 6 backgrounds", "set_look", "theme background dark light animation edge glow"),
            SettingsSearchItem("chat", "Phone & Messaging", "Settings", "Accessibility, WhatsApp, Smart Reply & Face Lock", "set_phone_msg", "phone messaging whatsapp sms face lock accessibility auto tasks"),
            SettingsSearchItem("shield", "Privacy & Security", "Device", "Privacy lock, Sentinel gate & protected apps", "set_priv", "privacy security sentinel lock permissions"),
            SettingsSearchItem("info", "About & Updates", "Updates", "$releaseLabel • $channelShort", "about", "about update version channel beta stable github"),
            SettingsSearchItem("gear", "Diagnostics", "System", "Test APIs & view connection status", "diag", "diagnostics test api health"),
            SettingsSearchItem("sliders", "Advanced Settings", "Hidden", "Models, reconnect, barge-in & reset", "advanced", "advanced coder model reconnect reset data"),
            SettingsSearchItem("mic", "Wake Word", "AI & Voice", "Hey AIRA hands-free phrase", "wakeword", "wake word hey aira"),
            SettingsSearchItem("shield", "Permissions", "Device", "Microphone, camera, overlay & battery", "perms", "permissions mic camera battery"),
            SettingsSearchItem("brain", "Proactive Brain", "Jarvis", "Battery care, alerts, reminders & morning briefing", "proactive_brain", "proactive brain jarvis battery morning briefing reminder auto"),
            SettingsSearchItem("mic", "Always Listening & Focus", "Jarvis", "Offline Hey AIRA & video/call quiet mode", "jarvis_listen", "always listening focus quiet video youtube queued alerts"),
            SettingsSearchItem("brain", "Learning Memory", "Jarvis", "Learned apps, wake hour, suggestions & habits", "learning_memory", "learning memory habits apps edit delete suggestions"),
            SettingsSearchItem("shield", "Self Healing", "Jarvis", "Error scan, auto provider fallback & offline queue", "self_healing", "self healing errors fallback offline queue sync"),
            SettingsSearchItem("lock", "Permission System", "Jarvis", "Auto vs ask rules, approvals & when/what/why log", "jarvis_permissions", "permission system sentinel approval audit log"),
            SettingsSearchItem("bridge", "PC-Phone Bridge", "Device", "Clipboard sync, notification mirror & remote PC controls", "dev_bridge", "pc phone bridge clipboard mirror remote share")
        )

        fun renderGrid() {
            contentHost.removeAllViews()
            val grid = GridLayout(act).apply {
                columnCount = 3
                rowCount = 2
                useDefaultMargins = false
            }
            cards.forEachIndexed { idx, spec ->
                val card = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                    setPadding(dp(act, 10), dp(act, 9), dp(act, 10), dp(act, 8))
                    elevation = dp(act, 2).toFloat()
                    isClickable = true
                    isFocusable = true
                    contentDescription = "${spec.title}: ${spec.desc}"
                    tag = "settings_card_${spec.dest}"
                    cosmicPress()
                    setOnClickListener { onNavigate(spec.dest) }
                }
                val top = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(CosmicDeviceUi.iconTile(act, spec.icon, spec.tileBg, spec.iconTint, 34), LinearLayout.LayoutParams(dp(act, 34), dp(act, 34)).apply { marginEnd = dp(act, 8) })
                top.addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(act, spec.title, 12f, CosmicTheme.INK_DARK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    addView(tv(act, spec.desc, 9.2f, CosmicTheme.INK_MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(top, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

                val foot = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                if (spec.isAppearanceSwatches) {
                    val sw = listOf(0xFF0C1C44.toInt(), 0xFF3E6CE8.toInt(), 0xFFD8E6FA.toInt())
                    for (sc in sw) {
                        foot.addView(View(act).apply {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(sc)
                                setStroke(1, 0x448096B8)
                            }
                        }, LinearLayout.LayoutParams(dp(act, 11), dp(act, 11)).apply { marginEnd = dp(act, 3) })
                    }
                    foot.addView(tv(act, "  ${spec.pillText}", 10f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
                } else {
                    foot.addView(
                        CosmicDeviceUi.badgePill(act, spec.pillText, spec.pillFill, spec.pillFill, spec.pillTextColor, dotColor = spec.pillDot),
                        LinearLayout.LayoutParams(-2, -2)
                    )
                    foot.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
                }
                foot.addView(IconView(act, "chev", 0xFF7B90B5.toInt()), LinearLayout.LayoutParams(dp(act, 13), dp(act, 13)))
                card.addView(foot)

                val lp = GridLayout.LayoutParams(
                    GridLayout.spec(idx / 3),
                    GridLayout.spec(idx % 3, 1f)
                ).apply {
                    width = 0
                    setMargins(dp(act, 3), dp(act, 3), dp(act, 3), dp(act, 3))
                }
                grid.addView(card, lp)
            }
            contentHost.addView(grid, FrameLayout.LayoutParams(-1, -2))
        }

        fun renderSearch(raw: String) {
            val q = raw.trim().lowercase()
            if (q.isEmpty()) { renderGrid(); return }
            contentHost.removeAllViews()
            val hits = searchIndex.filter {
                it.title.lowercase().contains(q) || it.section.lowercase().contains(q) || it.sub.lowercase().contains(q) || it.keywords.contains(q)
            }
            val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            if (hits.isEmpty()) {
                list.addView(tv(act, "No settings match \"$raw\"", 12f, CosmicTheme.INK_MUTED).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(act, 12), dp(act, 20), dp(act, 12), dp(act, 20))
                    background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                })
            } else {
                for (h in hits) {
                    val row = LinearLayout(act).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(act, 48)
                        background = CosmicTheme.whiteCard(act, 12, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                        setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6))
                        isClickable = true
                        isFocusable = true
                        cosmicPress()
                        setOnClickListener { onNavigate(h.dest) }
                    }
                    row.addView(CosmicDeviceUi.iconTile(act, h.icon, 0xFFEAF2FF.toInt(), 0xFF1A6BFF.toInt(), 30), LinearLayout.LayoutParams(dp(act, 30), dp(act, 30)).apply { marginEnd = dp(act, 9) })
                    row.addView(LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(tv(act, h.title, 12f, CosmicTheme.INK_DARK, true))
                        addView(tv(act, "${h.section} • ${h.sub}", 9.5f, CosmicTheme.INK_MUTED))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    row.addView(IconView(act, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)))
                    list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 5) })
                }
            }
            contentHost.addView(list, FrameLayout.LayoutParams(-1, -2))
        }

        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = renderSearch(s?.toString().orEmpty())
            override fun afterTextChanged(s: Editable?) = Unit
        })
        renderGrid()

        // Jarvis Intelligence Quick Access Row (Proactive Brain, Focus & Listen, Learning, Healing, Perms, Bridge)
        val jarvisBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD0E2FC.toInt(), 0xF8FFFFFF.toInt())
            setPadding(dp(act, 8), dp(act, 5), dp(act, 8), dp(act, 5))
            elevation = dp(act, 1).toFloat()
        }
        val jItems = listOf(
            Triple("brain", "Proactive", "proactive_brain"),
            Triple("mic", "Focus", "jarvis_listen"),
            Triple("star", "Memory", "learning_memory"),
            Triple("bolt", "Healing", "self_healing"),
            Triple("lock", "Perms", "jarvis_permissions"),
            Triple("bridge", "Bridge", "dev_bridge")
        )
        for ((ic, lbl, dest) in jItems) {
            jarvisBar.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(act, 48)
                background = CosmicTheme.pillChip(act, 0xFFF2F7FF.toInt(), 0xFFCFE0FA.toInt(), 11)
                setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 4))
                isClickable = true
                isFocusable = true
                contentDescription = lbl
                cosmicPress()
                addView(IconView(act, ic, 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 13), dp(act, 13)).apply { marginEnd = dp(act, 4) })
                addView(tv(act, lbl, 9.8f, CosmicTheme.INK_DARK, true).apply { maxLines = 1 })
                setOnClickListener { onNavigate(dest) }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(act, 2), 0, dp(act, 2), 0) })
        }
        col.addView(jarvisBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        // Bottom Update Bar
        val updBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 16, 0xFFCFE0FA.toInt(), 0xF8FFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 7), dp(act, 10), dp(act, 7))
            elevation = dp(act, 2).toFloat()
        }
        val leftUpd = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(act, 48)
            isClickable = true
            isFocusable = true
            contentDescription = "Open About and Updates"
            setOnClickListener { onNavigate("about") }
        }
        leftUpd.addView(CosmicDeviceUi.iconTile(act, "sparkle", 0xFFDCEBFF.toInt(), 0xFF1A6BFF.toInt(), 32), LinearLayout.LayoutParams(dp(act, 32), dp(act, 32)).apply { marginEnd = dp(act, 9) })
        leftUpd.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(act, if (updateReady) "Update ready to install" else "You're up to date", 12f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "v$versionName ($channelShort) • $lastCheckedStr", 9.5f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        updBar.addView(leftUpd, LinearLayout.LayoutParams(0, -2, 1f))

        val autoUpdOn = Store.b("autoupd", true)
        val autoWrap = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(act, 6), 0, dp(act, 8), 0)
        }
        autoWrap.addView(tv(act, "Auto Update", 10f, CosmicTheme.INK_MUTED, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 5) })
        autoWrap.addView(CosmicDeviceUi.toggleSwitch(act, autoUpdOn, large = false) { next ->
            Store.put("autoupd", next)
            Toast.makeText(act, if (next) "Auto Update enabled" else "Auto Update paused", Toast.LENGTH_SHORT).show()
        })
        updBar.addView(autoWrap)

        updBar.addView(CosmicDeviceUi.primaryBlueButton(act, "refresh", "Install Update", testTag = "settings_check_upd_btn") {
            onCheckUpdate()
        })
        col.addView(updBar)

        scroll.addView(col)
        return scroll
    }

    // ─── 2. AI AND APIS ───────────────────────────────────────────────────────

    private data class CustomApi(val name: String, val endpoint: String, val key: String)

    private fun loadCustomApis(): MutableList<CustomApi> {
        val out = ArrayList<CustomApi>()
        try {
            val a = JSONArray(Store.s("custom_apis_json", "[]"))
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                out.add(CustomApi(o.optString("name"), o.optString("endpoint"), o.optString("key")))
            }
        } catch (_: Throwable) { }
        return out
    }

    private fun saveCustomApis(list: List<CustomApi>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("endpoint", it.endpoint).put("key", it.key)) }
        Store.put("custom_apis_json", a.toString())
    }

    @Volatile private var showGeminiPlain = false
    @Volatile private var showOrPlain = false

    fun buildAiApis(
        act: Activity,
        onBack: () -> Unit,
        onEditGemini: () -> Unit,
        onEditOpenRouter: () -> Unit,
        onTestGemini: () -> Unit,
        onTestOpenRouter: () -> Unit,
        onBrowseModels: () -> Unit,
        onTestAll: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 8))
        }

        col.addView(settingsPillDivider(act, "SETTINGS › AI & APIS", "sparkle", onBack))
        col.addView(tv(act, "AI and APIs", 26f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        val customApis = loadCustomApis()
        val providerTotal = 2 + customApis.size
        col.addView(tv(act, "$providerTotal providers • keys, engine and fallback", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 8))
        })

        fun providerCard(
            icon: String,
            iconBg: Int,
            iconTint: Int,
            name: String,
            subtitle: String,
            rawKey: String,
            connected: Boolean,
            plainVisible: Boolean,
            onToggleEye: () -> Unit,
            onEdit: () -> Unit,
            onTest: () -> Unit,
            onExtra: (() -> Unit)? = null
        ): LinearLayout {
            val card = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = CosmicTheme.whiteCard(act, 15, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 12), dp(act, 9), dp(act, 12), dp(act, 9))
                elevation = dp(act, 2).toFloat()
            }
            val head = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setOnClickListener { onEdit() }
            }
            head.addView(CosmicDeviceUi.iconTile(act, icon, iconBg, iconTint, 36), LinearLayout.LayoutParams(dp(act, 36), dp(act, 36)).apply { marginEnd = dp(act, 10) })
            head.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, name, 14.5f, CosmicTheme.INK_DARK, true))
                addView(tv(act, subtitle, 10.5f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (onExtra != null) {
                head.addView(CosmicStudioCenter.smallOutlineBtn(act, "grid", "Models") { onExtra() }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) })
            }
            head.addView(CosmicDeviceUi.badgePill(
                act,
                if (connected) "✓ Connected" else "Setup Needed",
                if (connected) 0xFFDFF7EA.toInt() else 0xFFFFF2DC.toInt(),
                if (connected) 0xFF9EE0BC.toInt() else 0xFFF2C87B.toInt(),
                if (connected) 0xFF147E44.toInt() else 0xFFB86B09.toInt()
            ))
            card.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

            val keyRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val keyBox = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(act, 48)
                background = CosmicTheme.pillChip(act, 0xFFF4F8FF.toInt(), 0xFFD2E2F8.toInt(), 11)
                setPadding(dp(act, 10), 0, dp(act, 4), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener { onEdit() }
            }
            keyBox.addView(IconView(act, "key", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 6) })
            keyBox.addView(tv(act, if (plainVisible && rawKey.isNotBlank()) rawKey else maskKey(rawKey), 11f, CosmicTheme.INK_DARK).apply {
                typeface = Typeface.MONOSPACE
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }, LinearLayout.LayoutParams(0, -2, 1f))
            keyBox.addView(FrameLayout(act).apply {
                minimumWidth = dp(act, 48)
                minimumHeight = dp(act, 48)
                isClickable = true
                isFocusable = true
                contentDescription = if (plainVisible) "Hide key" else "Reveal key"
                addView(IconView(act, "eye", if (plainVisible) 0xFF1A6BFF.toInt() else CosmicTheme.INK_MUTED), FrameLayout.LayoutParams(dp(act, 16), dp(act, 16), Gravity.CENTER))
                setOnClickListener { onToggleEye() }
            })
            keyRow.addView(keyBox, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 6) })

            keyRow.addView(CosmicStudioCenter.smallOutlineBtn(act, "copy", "Copy") {
                if (rawKey.isBlank()) Toast.makeText(act, "No key saved yet", Toast.LENGTH_SHORT).show()
                else {
                    (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("api_key", rawKey))
                    Toast.makeText(act, "$name key copied", Toast.LENGTH_SHORT).show()
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) })

            keyRow.addView(CosmicDeviceUi.primaryBlueButton(act, "play", "Test", testTag = "test_${name.lowercase()}_btn") {
                onTest()
            })
            card.addView(keyRow)
            return card
        }

        val gemKey = Store.s("key")
        col.addView(providerCard(
            "sparkle", 0xFFE3F0FF.toInt(), 0xFF1A6BFF.toInt(),
            "Gemini", "Google AI • Default",
            gemKey, Llm.hasGeminiKey(), showGeminiPlain,
            { showGeminiPlain = !showGeminiPlain; onRefresh() },
            onEditGemini, onTestGemini
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        val orKey = Store.s("or_key")
        col.addView(providerCard(
            "globe", 0xFFFDE8EA.toInt(), 0xFFD93644.toInt(),
            "OpenRouter", "Multi-model gateway • ${Store.s("or_model", Llm.DEFAULT_OR_MODEL).substringAfterLast('/')}",
            orKey, Llm.hasOpenRouterKey(), showOrPlain,
            { showOrPlain = !showOrPlain; onRefresh() },
            onEditOpenRouter, onTestOpenRouter, onBrowseModels
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        for ((idx, cApi) in customApis.withIndex()) {
            val cCard = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(act, 13, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 10), dp(act, 6), dp(act, 6), dp(act, 6))
            }
            cCard.addView(CosmicDeviceUi.iconTile(act, "code", 0xFFEEF3FF.toInt(), 0xFF1A6BFF.toInt(), 30), LinearLayout.LayoutParams(dp(act, 30), dp(act, 30)).apply { marginEnd = dp(act, 8) })
            cCard.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, cApi.name, 12f, CosmicTheme.INK_DARK, true))
                addView(tv(act, "${cApi.endpoint} • ${maskKey(cApi.key).take(18)}", 9.5f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            cCard.addView(FrameLayout(act).apply {
                minimumWidth = dp(act, 48)
                minimumHeight = dp(act, 48)
                isClickable = true
                isFocusable = true
                contentDescription = "Remove ${cApi.name}"
                addView(IconView(act, "trash", 0xFFD94A5A.toInt()), FrameLayout.LayoutParams(dp(act, 15), dp(act, 15), Gravity.CENTER))
                setOnClickListener {
                    val m = loadCustomApis()
                    if (idx in m.indices) { m.removeAt(idx); saveCustomApis(m) }
                    onRefresh()
                }
            })
            col.addView(cCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })
        }

        // Dashed "+ Add New API" card
        val addBox = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(act, 56)
            background = GradientDrawable().apply {
                cornerRadius = dp(act, 15).toFloat()
                setColor(0xF0F4F8FF.toInt())
                setStroke(dp(act, 2), 0xFF8FB8F8.toInt(), dp(act, 6).toFloat(), dp(act, 4).toFloat())
            }
            setPadding(dp(act, 14), dp(act, 8), dp(act, 14), dp(act, 8))
            isClickable = true
            isFocusable = true
            contentDescription = "Add New API Provider"
            cosmicPress()
            setOnClickListener {
                showAddCustomApiDialog(act, onRefresh)
            }
        }
        addBox.addView(FrameLayout(act).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF1A7BFF.toInt()) }
            addView(IconView(act, "plus", Color.WHITE), FrameLayout.LayoutParams(dp(act, 16), dp(act, 16), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(act, 32), dp(act, 32)).apply { marginEnd = dp(act, 12) })
        addBox.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(act, "Add New API", 14.5f, 0xFF1468FF.toInt(), true))
            addView(tv(act, "Add another provider key (OpenAI-compatible)", 10f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(addBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Bottom Controls Row: Primary Engine | Auto Fallback | Test All
        val curEngine = Store.s("chatProvider", "Auto").ifBlank { "Auto" }
        val fallbackOn = Store.b("auto_fallback", true)
        val foot = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val engCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 13, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6))
            isClickable = true
            isFocusable = true
            cosmicPress()
            setOnClickListener {
                val opts = arrayOf("Auto", "Gemini", "OpenRouter")
                AlertDialog.Builder(act).setTitle("Primary Engine")
                    .setSingleChoiceItems(opts, opts.indexOfFirst { it.equals(curEngine, true) }.coerceAtLeast(0)) { d, w ->
                        Store.put("chatProvider", opts[w])
                        d.dismiss()
                        onRefresh()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
        engCard.addView(tv(act, "Primary Engine", 9f, CosmicTheme.INK_MUTED, true))
        engCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(IconView(act, "cpu", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 5) })
            addView(tv(act, curEngine, 12.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(tv(act, "▾", 12f, CosmicTheme.INK_MUTED, true))
        })
        foot.addView(engCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 8) })

        val fbCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 13, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 4), dp(act, 6), dp(act, 4))
        }
        fbCard.addView(tv(act, "Auto Fallback", 11f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        fbCard.addView(CosmicDeviceUi.toggleSwitch(act, on = fallbackOn) { next ->
            Store.put("auto_fallback", next)
            onRefresh()
        })
        foot.addView(fbCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 8) })

        foot.addView(CosmicDeviceUi.primaryBlueButton(act, "bolt", "Test All", testTag = "test_all_apis_btn") {
            onTestAll()
        })
        col.addView(foot)

        scroll.addView(col)
        return scroll
    }

    private fun showAddCustomApiDialog(act: Activity, onSaved: () -> Unit) {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 16), dp(act, 8), dp(act, 16), 0)
        }
        val nameIn = EditText(act).apply { hint = "Provider Name (e.g. Groq, DeepSeek)" }
        val urlIn = EditText(act).apply { hint = "Base URL (https://api.groq.com/openai/v1)" }
        val keyIn = EditText(act).apply { hint = "API Key" }
        box.addView(nameIn); box.addView(urlIn); box.addView(keyIn)
        AlertDialog.Builder(act).setTitle("Add Custom API Provider").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val nm = nameIn.text.toString().trim()
                val k = keyIn.text.toString().trim()
                if (nm.isEmpty() || k.isEmpty()) {
                    Toast.makeText(act, "Name and API key required", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val list = loadCustomApis()
                list.add(CustomApi(nm, urlIn.text.toString().trim().ifBlank { "https://api.openai.com/v1" }, k))
                saveCustomApis(list)
                Toast.makeText(act, "Added $nm", Toast.LENGTH_SHORT).show()
                onSaved()
            }.setNegativeButton("Cancel", null).show()
    }

    // ─── 3. AUTONOMOUS AGENT (SETTINGS CONFIG) ───────────────────────────────

    fun buildAgentSettings(
        act: Activity,
        onBack: () -> Unit,
        onOpenCommandCenter: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 8))
        }

        col.addView(settingsPillDivider(act, "SETTINGS › AGENT CENTER", "gear", onBack))
        col.addView(tv(act, "Autonomous Agent", 26f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "Configure how AIRA thinks, responds and acts on your behalf", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 8))
        })

        fun rowCard(icon: String, title: String, sub: String, right: View): LinearLayout {
            return LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 11), dp(act, 6), dp(act, 10), dp(act, 6))
                elevation = dp(act, 2).toFloat()
                addView(CosmicDeviceUi.iconTile(act, icon, 0xFFEAF2FF.toInt(), 0xFF1A6BFF.toInt(), 32), LinearLayout.LayoutParams(dp(act, 32), dp(act, 32)).apply { marginEnd = dp(act, 10) })
                addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(act, title, 13f, CosmicTheme.INK_DARK, true))
                    addView(tv(act, sub, 9.8f, CosmicTheme.INK_MUTED))
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 8) })
                addView(right)
            }
        }

        // Row 1: Agent Chat Toggle
        val chatOn = Store.b("agent_chat", true)
        col.addView(rowCard(
            "chat", "Agent Chat", "Enable conversational AI assistance",
            CosmicDeviceUi.toggleSwitch(act, on = chatOn) { next ->
                Store.put("agent_chat", next)
                onRefresh()
            }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        // Row 2: Model Selector
        val curEngine = Store.s("chatProvider", "Gemini").ifBlank { "Gemini" }
        val modelPill = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(act, 48)
            background = CosmicTheme.pillChip(act, 0xFFF2F7FF.toInt(), 0xFFC5DAF8.toInt(), 12)
            setPadding(dp(act, 12), dp(act, 5), dp(act, 12), dp(act, 5))
            isClickable = true
            isFocusable = true
            cosmicPress()
            addView(IconView(act, "sparkle", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 6) })
            addView(tv(act, "$curEngine • ${Llm.activeEngineSummary().take(18)}", 11.5f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "  ▾", 11f, CosmicTheme.INK_MUTED, true))
            setOnClickListener {
                val opts = arrayOf("Auto", "Gemini", "OpenRouter")
                AlertDialog.Builder(act).setTitle("Choose AI Engine")
                    .setSingleChoiceItems(opts, opts.indexOfFirst { it.equals(curEngine, true) }.coerceAtLeast(0)) { d, w ->
                        Store.put("chatProvider", opts[w])
                        d.dismiss()
                        onRefresh()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
        col.addView(rowCard("cpu", "Model", "Choose the AI engine for responses", modelPill), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        // Helper for 4-way segmented selector
        fun segmented(options: List<String>, active: String, onPick: (String) -> Unit): LinearLayout {
            return LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.pillChip(act, 0xFFF2F6FC.toInt(), 0xFFD4E2F6.toInt(), 12)
                setPadding(dp(act, 3), dp(act, 2), dp(act, 3), dp(act, 2))
                for (opt in options) {
                    val sel = opt.equals(active, true)
                    addView(tv(act, opt, 10.5f, if (sel) Color.WHITE else CosmicTheme.INK_DARK, sel).apply {
                        gravity = Gravity.CENTER
                        minimumHeight = dp(act, 48)
                        setPadding(dp(act, 10), dp(act, 4), dp(act, 10), dp(act, 4))
                        background = if (sel) CosmicTheme.blueButton(act, 10) else null
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { onPick(opt) }
                    })
                }
            }
        }

        // Row 3: Language
        val curLang = Store.s("lang", "Urdu").ifBlank { "Urdu" }
        col.addView(rowCard(
            "globe", "Language", "Select your preferred language for chat & voice",
            segmented(listOf("Urdu", "Hinglish", "Hindi", "English"), curLang) { chosen ->
                Store.put("lang", chosen)
                onRefresh()
            }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        // Row 4: Reply Style
        val curStyle = Store.s("style", "Balanced").ifBlank { "Balanced" }
        col.addView(rowCard(
            "sliders", "Reply Style", "Control tone and depth of answers",
            segmented(listOf("Concise", "Balanced", "Creative", "Detailed"), curStyle) { chosen ->
                Store.put("style", chosen)
                onRefresh()
            }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 9) })

        // 4-step Visual Pipeline Diagram (Goal → Plan → Tools → Verify)
        val pipeWrap = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 15, 0xFFD4E4FA.toInt(), 0xE8FFFFFF.toInt())
            setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10))
        }
        val stages = listOf(
            Triple("compass", "Goal", "Understand"),
            Triple("doc", "Plan", "Break down"),
            Triple("sliders", "Tools", "Use capabilities"),
            Triple("shield", "Verify", "Check results")
        )
        stages.forEachIndexed { idx, (ic, title, sub) ->
            pipeWrap.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(FrameLayout(act).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(0xFF4CA8FF.toInt(), 0xFF1A6BFF.toInt())
                    ).apply {
                        shape = GradientDrawable.OVAL
                        setStroke(dp(act, 2), 0x88A0DCFF.toInt())
                    }
                    addView(IconView(act, ic, Color.WHITE), FrameLayout.LayoutParams(dp(act, 18), dp(act, 18), Gravity.CENTER))
                }, LinearLayout.LayoutParams(dp(act, 38), dp(act, 38)).apply { bottomMargin = dp(act, 3) })
                addView(tv(act, title, 11.5f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
                addView(tv(act, sub, 9f, CosmicTheme.INK_MUTED).apply { gravity = Gravity.CENTER })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (idx < stages.lastIndex) {
                pipeWrap.addView(MiniFlowArrowView(act), LinearLayout.LayoutParams(dp(act, 28), dp(act, 24)))
            }
        }
        col.addView(pipeWrap, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 9) })

        // Bottom full-width button
        col.addView(CosmicDeviceUi.primaryBlueButton(act, "grid", "Open Command Center  →", testTag = "open_command_center_btn") {
            onOpenCommandCenter()
        }, LinearLayout.LayoutParams(-1, -2))

        scroll.addView(col)
        return scroll
    }
}
