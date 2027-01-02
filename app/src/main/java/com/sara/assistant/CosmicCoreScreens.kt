package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import com.sara.assistant.brain2.*
import com.sara.assistant.connectors.ConnectionsHub
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Clean Frost-White Core Screens matching the user's reference mockups:
 * 1. AI Chat (`chat` — AI & Voice section)
 * 2. Auto Tasks (`tasks` — Studio section)
 * 3. Agent Command Center (`agent` — Settings > Autonomous Agent section)
 */
object CosmicCoreScreens {

    private fun dp(ctx: Context, v: Int) = CosmicDeviceUi.dp(ctx, v)
    private fun tv(ctx: Context, txt: String, sp: Float, col: Int, bold: Boolean = false) =
        CosmicDeviceUi.tv(ctx, txt, sp, col, bold)

    private fun numberedCircle(ctx: Context, n: Int): TextView = tv(ctx, n.toString(), 12f, 0xFF1A6BFF.toInt(), true).apply {
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFFE7F1FF.toInt())
            setStroke(dp(ctx, 1), 0xFFBBD6FC.toInt())
        }
    }

    // ─── 1. AI CHAT (AI & VOICE) ─────────────────────────────────────────────

    fun buildAiChat(
        act: Activity,
        assistantName: String,
        onSendText: (String) -> Boolean,
        onStartVoice: () -> Unit,
        onAttach: () -> Unit,
        onSpeak: (String) -> Unit,
        onNavigate: (String) -> Unit
    ): Pair<View, Pair<LinearLayout, ScrollView>> {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 6))
        }

        val online = CosmicShell.isNetworkOnline(act)
        val engine = if (Llm.hasGeminiKey()) "Gemini" else if (Llm.hasOpenRouterKey()) "OpenRouter" else "Setup Key"

        // Top Pill Divider + Hero Header
        root.addView(CosmicSettingsCenter.settingsPillDivider(act, "AI CHAT", "chat"))
        val hero = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(act, 6), dp(act, 1), dp(act, 6), dp(act, 6))
        }
        hero.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(tv(act, "AI Chat", 26f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
            addView(tv(act, "with $assistantName  •  Roman Urdu • Smart replies • Voice enabled", 10.5f, CosmicTheme.INK_MUTED).apply { gravity = Gravity.CENTER })
        }, LinearLayout.LayoutParams(0, -2, 1f))

        // Right live avatar badge
        val badge = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFCFE0FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 6), dp(act, 4), dp(act, 9), dp(act, 4))
            elevation = dp(act, 2).toFloat()
            isClickable = true
            isFocusable = true
            contentDescription = "Open Character & Voice"
            cosmicPress()
            setOnClickListener { onNavigate("set_char") }
        }
        badge.addView(ImageView(act).apply {
            setImageResource(R.drawable.face)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(act, 1), 0xFF4CE8FF.toInt()) }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }, LinearLayout.LayoutParams(dp(act, 28), dp(act, 28)).apply { marginEnd = dp(act, 6) })
        badge.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(act, assistantName, 11f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "${if (online) "● Online" else "● Offline"} • $engine", 9f, if (online) 0xFF147E44.toInt() else 0xFFB86B09.toInt(), true))
        })
        hero.addView(badge, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(act, 6) })
        root.addView(hero)

        // Scrollable chat bubbles host
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 4), dp(act, 4), dp(act, 4), dp(act, 6))
        }
        scroll.addView(box)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        populateChatBubbles(act, box, scroll, assistantName, onSpeak)

        // Quick suggestion chips
        val quickRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(act, 2), dp(act, 3), dp(act, 2), dp(act, 5))
        }
        val chips = listOf(
            "Plan banao" to "Aaj ka mera schedule aur plan banao",
            "Urdu mein samjhao" to "Mujhe asaan Urdu mein samjhao",
            "Voice reply" to "Mujhe voice mein mukhtasar jawab do"
        )
        for ((lbl, prompt) in chips) {
            quickRow.addView(tv(act, lbl, 10.5f, CosmicTheme.INK_DARK, true).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(act, 48)
                background = CosmicTheme.whiteCard(act, 14, 0xFFD0E2FC.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 10), dp(act, 4), dp(act, 10), dp(act, 4))
                isClickable = true
                isFocusable = true
                contentDescription = lbl
                cosmicPress()
                setOnClickListener { onSendText(prompt) }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(act, 2), 0, dp(act, 2), 0) })
        }
        quickRow.addView(tv(act, "Clear", 10.5f, 0xFFC52838.toInt(), true).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(act, 48)
            background = CosmicTheme.pillChip(act, 0xFFFFF1F2.toInt(), 0xFFF7C9CE.toInt(), 14)
            setPadding(dp(act, 12), dp(act, 4), dp(act, 12), dp(act, 4))
            isClickable = true
            isFocusable = true
            contentDescription = "Clear Chat"
            cosmicPress()
            setOnClickListener {
                Brain.msgs.clear()
                populateChatBubbles(act, box, scroll, assistantName, onSpeak)
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(act, 3) })
        root.addView(quickRow)

        // Bottom Frost-White Composer Bar
        val composer = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 24, 0xFFC6DCFA.toInt(), 0xFFFFFFFF.toInt())
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 4))
            elevation = dp(act, 3).toFloat()
        }
        val attachBtn = FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            contentDescription = "Attach file or image"
            isClickable = true
            isFocusable = true
            cosmicPress()
            addView(IconView(act, "plus", CosmicTheme.INK_MUTED), FrameLayout.LayoutParams(dp(act, 18), dp(act, 18), Gravity.CENTER))
            setOnClickListener { onAttach() }
        }
        composer.addView(attachBtn)

        val inputEt = EditText(act).apply {
            hint = "Type message to $assistantName..."
            setHintTextColor(CosmicTheme.INK_MUTED)
            setTextColor(CosmicTheme.INK_DARK)
            textSize = 12.5f
            background = null
            maxLines = 3
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(act, 6), dp(act, 8), dp(act, 6), dp(act, 8))
            tag = "ai_chat_input"
        }
        val sendNow = {
            val txt = inputEt.text.toString().trim()
            if (txt.isNotEmpty()) {
                inputEt.setText("")
                onSendText(txt)
            }
        }
        inputEt.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) { sendNow(); true } else false
        }
        composer.addView(inputEt, LinearLayout.LayoutParams(0, -2, 1f))

        val micBtn = FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            contentDescription = "Start voice"
            isClickable = true
            isFocusable = true
            cosmicPress()
            addView(IconView(act, "mic", if (Brain.active) 0xFF1A6BFF.toInt() else CosmicTheme.INK_MUTED), FrameLayout.LayoutParams(dp(act, 18), dp(act, 18), Gravity.CENTER))
            setOnClickListener { onStartVoice() }
        }
        composer.addView(micBtn)

        val sendBtn = FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            contentDescription = "Send message"
            isClickable = true
            isFocusable = true
            tag = "ai_chat_send_btn"
            cosmicPress()
            background = CosmicTheme.blueButton(act, 20)
            addView(IconView(act, "send", Color.WHITE), FrameLayout.LayoutParams(dp(act, 17), dp(act, 17), Gravity.CENTER))
            setOnClickListener { sendNow() }
        }
        composer.addView(sendBtn, LinearLayout.LayoutParams(dp(act, 48), dp(act, 48)))
        root.addView(composer)

        return root to (box to scroll)
    }

    fun populateChatBubbles(
        ctx: Context,
        box: LinearLayout,
        scroll: ScrollView?,
        assistantName: String,
        onSpeak: (String) -> Unit
    ) {
        box.removeAllViews()
        val timeFmt = SimpleDateFormat("hh:mm a", Locale.getDefault())
        val nowStr = timeFmt.format(Date())

        val items = if (Brain.msgs.isEmpty()) {
            listOf(Triple(false, "Assalam-o-Alaikum! Main $assistantName hoon, aapki AI assistant.\nBataiye, main aapki kya madad kar sakti hoon aaj?", nowStr))
        } else {
            Brain.msgs.map { Triple(it.r == "u", it.t, nowStr) }
        }

        for ((isUser, text, stamp) in items) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (isUser) Gravity.END else Gravity.START
                setPadding(dp(ctx, 2), dp(ctx, 3), dp(ctx, 2), dp(ctx, 4))
            }
            if (!isUser) {
                row.addView(ImageView(ctx).apply {
                    setImageResource(R.drawable.face)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(ctx, 1), 0xFFBBD6FC.toInt()) }
                    outlineProvider = ViewOutlineProvider.BACKGROUND
                    clipToOutline = true
                }, LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)).apply { marginEnd = dp(ctx, 7) })
            }

            val bubbleCard = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = if (isUser) CosmicTheme.blueButton(ctx, 16) else CosmicTheme.whiteCard(ctx, 16, 0xFFD5E4FB.toInt(), 0xFFFFFFFF.toInt())
                setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 6))
                elevation = dp(ctx, 1).toFloat()
            }
            bubbleCard.addView(tv(ctx, text, 12.2f, if (isUser) Color.WHITE else CosmicTheme.INK_DARK).apply {
                setTextIsSelectable(true)
            })
            val foot = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(ctx, 3), 0, 0)
            }
            foot.addView(tv(ctx, stamp, 9f, if (isUser) 0xFFD9ECFF.toInt() else CosmicTheme.INK_MUTED))
            if (!isUser) {
                foot.addView(tv(ctx, "Copy", 9.2f, 0xFF1A6BFF.toInt(), true).apply {
                    setPadding(dp(ctx, 10), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText(assistantName, text))
                        Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
                    }
                })
                foot.addView(tv(ctx, "Speak", 9.2f, 0xFF1A6BFF.toInt(), true).apply {
                    setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onSpeak(text) }
                })
            }
            bubbleCard.addView(foot)
            row.addView(bubbleCard, LinearLayout.LayoutParams(-2, -2).apply {
                if (isUser) marginStart = dp(ctx, 46) else marginEnd = dp(ctx, 36)
            })
            box.addView(row)
        }
        scroll?.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    // ─── 2. AUTO TASKS (STUDIO) ──────────────────────────────────────────────

    fun buildAutoTasks(
        act: Activity,
        onOpenTaskView: (Long) -> Unit,
        onStartVoice: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 10))
        }

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "STUDIO", "cube"))
        col.addView(tv(act, "Auto Tasks", 26f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "Auto Tasks  •  Plan  •  Execute  •  Verify", 11f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 8))
        })

        // Task Input Bar
        val taskEt = EditText(act).apply {
            hint = "Describe your task... e.g. Create a YouTube channel and upload a TikTok video"
            setHintTextColor(CosmicTheme.INK_MUTED)
            setTextColor(CosmicTheme.INK_DARK)
            textSize = 12f
            background = null
            maxLines = 3
            setPadding(dp(act, 6), dp(act, 8), dp(act, 6), dp(act, 8))
            tag = "auto_tasks_input"
        }
        val inputCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFC5DCF9.toInt(), 0xFFFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 4), dp(act, 6), dp(act, 4))
            elevation = dp(act, 2).toFloat()
        }
        inputCard.addView(IconView(act, "sparkle", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 17), dp(act, 17)).apply { marginEnd = dp(act, 6) })
        inputCard.addView(taskEt, LinearLayout.LayoutParams(0, -2, 1f))
        inputCard.addView(FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            isClickable = true
            isFocusable = true
            contentDescription = "Voice task input"
            addView(IconView(act, "mic", CosmicTheme.INK_MUTED), FrameLayout.LayoutParams(dp(act, 17), dp(act, 17), Gravity.CENTER))
            setOnClickListener { onStartVoice() }
        })
        col.addView(inputCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        // Try Example Pills
        val templates = listOf(
            Triple("YouTube channel", "Create channel, branding & first setup", "YouTube par ek naya channel banao jis ka naam stories ke hisaab se achha ho. Logo aur banner khud bana kar lagao, description bhi likho."),
            Triple("TikTok upload", "Prepare video, caption & publish", "TikTok kholo aur meri gallery ki sabse nayi video upload karo. Achha caption aur hashtags khud likho."),
            Triple("CapCut install", "Download, install & configure editor", "CapCut (na ho to Play Store se install karke) mein meri sabse nayi video kholo, auto captions aur ek achha filter lagao, phir export karo.")
        )
        val tryRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tryRow.addView(tv(act, "TRY:", 9.5f, CosmicTheme.INK_MUTED, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 5) })
        for ((lbl, _, full) in templates) {
            tryRow.addView(tv(act, lbl, 10f, CosmicTheme.INK_DARK, true).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(act, 48)
                background = CosmicTheme.whiteCard(act, 12, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 8), dp(act, 4), dp(act, 8), dp(act, 4))
                isClickable = true
                isFocusable = true
                cosmicPress()
                setOnClickListener { taskEt.setText(full) }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(act, 2), 0, dp(act, 2), 0) })
        }
        col.addView(tryRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        // Live running task banner (if active)
        val curTask = Tasks.current
        if (Tasks.running && curTask != null) {
            val runCard = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = CosmicTheme.whiteCard(act, 14, 0xFF8CC5FF.toInt(), 0xFFF0F7FF.toInt())
                setPadding(dp(act, 12), dp(act, 9), dp(act, 12), dp(act, 9))
            }
            val prog = Tasks.planProgress(curTask)
            runCard.addView(tv(act, "Running: ${curTask.goal.take(64)}", 12.5f, 0xFF1A6BFF.toInt(), true))
            val lastStep = synchronized(curTask.steps) { curTask.steps.lastOrNull() ?: "Preparing plan..." }
            runCard.addView(tv(act, "${if (prog.isNotBlank()) "$prog • " else ""}${lastStep.take(90)}", 10.5f, CosmicTheme.INK_DARK).apply {
                setPadding(0, dp(act, 2), 0, dp(act, 6))
            })
            val rr = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            rr.addView(CosmicDeviceUi.primaryBlueButton(act, "eye", "Open Progress") { onOpenTaskView(curTask.id) },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 5) })
            rr.addView(CosmicDeviceUi.softOutlineButton(act, if (curTask.status == "paused") "play" else "clock", if (curTask.status == "paused") "Resume" else "Pause") {
                if (curTask.status == "paused") Tasks.resume() else Tasks.pause()
                onRefresh()
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 5) })
            rr.addView(CosmicDeviceUi.softOutlineButton(act, "power", "Stop") {
                Tasks.stop(); onRefresh()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            runCard.addView(rr)
            col.addView(runCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })
        }

        // Numbered Example Cards (1, 2, 3)
        templates.forEachIndexed { idx, (title, sub, fullPrompt) ->
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(act, 52)
                background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 10), dp(act, 7), dp(act, 10), dp(act, 7))
                elevation = dp(act, 1).toFloat()
                isClickable = true
                isFocusable = true
                cosmicPress()
                setOnClickListener {
                    AlertDialog.Builder(act)
                        .setTitle(title)
                        .setMessage(fullPrompt)
                        .setPositiveButton("Start Task") { _, _ ->
                            Toast.makeText(act, Tasks.start(act, fullPrompt), Toast.LENGTH_SHORT).show()
                            onRefresh()
                        }
                        .setNeutralButton("Edit First") { _, _ -> taskEt.setText(fullPrompt) }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            row.addView(numberedCircle(act, idx + 1), LinearLayout.LayoutParams(dp(act, 28), dp(act, 28)).apply { marginEnd = dp(act, 9) })
            row.addView(CosmicDeviceUi.iconTile(act, if (idx == 0) "play" else if (idx == 1) "star" else "bolt", if (idx == 0) 0xFFFDE9EE.toInt() else 0xFFEAF3FF.toInt(), if (idx == 0) 0xFFE24A68.toInt() else 0xFF1A6BFF.toInt(), 30),
                LinearLayout.LayoutParams(dp(act, 30), dp(act, 30)).apply { marginEnd = dp(act, 9) })
            row.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, title, 12.5f, CosmicTheme.INK_DARK, true))
                addView(tv(act, sub, 10f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(
                CosmicDeviceUi.badgePill(
                    act,
                    if (idx == 0) "✓ Ready" else "NEW",
                    if (idx == 0) 0xFFDCF7E9.toInt() else 0xFFE6F0FF.toInt(),
                    if (idx == 0) 0xFF9EE0BC.toInt() else 0xFFBBD6FC.toInt(),
                    if (idx == 0) 0xFF147E44.toInt() else 0xFF1A6BFF.toInt()
                ),
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) }
            )
            row.addView(IconView(act, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)))
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 5) })
        }

        // Side-by-side Plan & Verify cards
        val pvRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val planCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8))
            addView(tv(act, "Plan", 12.5f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "✓ Understand task & requirements\n✓ Prepare files, apps & permissions\n✓ Execute steps automatically\n○ Verify result & report", 10f, CosmicTheme.INK_MUTED).apply {
                setPadding(0, dp(act, 4), 0, 0)
            })
        }
        val verifyCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8))
            addView(tv(act, "Verify", 12.5f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "Sensitive actions (WhatsApp, calls, install, Termux) ask Sentinel Approval first. Tasks produce summary & step logs.", 10f, CosmicTheme.INK_MUTED).apply {
                setPadding(0, dp(act, 4), 0, 4)
            })
            addView(tv(act, "✓ Auto-verify enabled", 10f, 0xFF147E44.toInt(), true))
        }
        pvRow.addView(planCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 4) })
        pvRow.addView(verifyCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(act, 4) })
        col.addView(pvRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Start Task glowing blue CTA
        col.addView(CosmicDeviceUi.primaryBlueButton(act, "play", "Start Task  →", testTag = "auto_tasks_start_btn") {
            val g = taskEt.text.toString().trim()
            if (g.isEmpty()) Toast.makeText(act, "Please describe a task first", Toast.LENGTH_SHORT).show()
            else {
                Toast.makeText(act, Tasks.start(act, g), Toast.LENGTH_SHORT).show()
                taskEt.setText("")
                onRefresh()
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Recent Task History (if any)
        val hist = Tasks.history().take(5)
        if (hist.isNotEmpty()) {
            val hCard = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8))
            }
            hCard.addView(tv(act, "Recent Task History", 12.5f, CosmicTheme.INK_DARK, true))
            for (t in hist) {
                val r = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(act, 48)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onOpenTaskView(t.id) }
                }
                r.addView(tv(act, "${t.goal.take(48)}\n${t.status} • ${Tasks.planProgress(t)}", 10.5f, CosmicTheme.INK_DARK), LinearLayout.LayoutParams(0, -2, 1f))
                r.addView(IconView(act, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 13), dp(act, 13)))
                hCard.addView(r)
            }
            col.addView(hCard)
        }

        scroll.addView(col)
        return scroll
    }

    // ─── 3. AGENT COMMAND CENTER (SETTINGS › AUTONOMOUS AGENT) ───────────────

    fun buildAgentCommandCenter(
        act: Activity,
        onNavigate: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 10))
        }

        val snap = AiraBrain2.snapshot()
        val running = snap.state == AgentState.UNDERSTANDING || snap.state == AgentState.THINKING ||
            snap.state == AgentState.PLANNING || snap.state == AgentState.EXECUTING || snap.state == AgentState.VERIFYING
        val memCount = try { StructuredMemoryLayer.count() } catch (_: Throwable) { 0 } + LearningMemory.totalLearnedCount()
        val connOk = try { ConnectionsHub.connectedCount() } catch (_: Throwable) { 0 }
        val perms = try { AiraSelfAwareness.inspectPermissions(act) } catch (_: Throwable) { PermissionSnapshot() }
        val caps = try { AiraSelfAwareness.evaluateCapabilities(act) } catch (_: Throwable) { emptyList() }
        val capsOk = caps.count { it.state == CapabilityState.AVAILABLE || it.state == CapabilityState.AVAILABLE_WITH_LIMITATIONS }
        val awarenessPct = if (caps.isEmpty()) 50 else ((capsOk * 100) / caps.size).coerceIn(10, 100)

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "AIRA 2.0", "brain") { onNavigate("set_agent") })
        col.addView(tv(act, "Agent Command Center", 24f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "Set your goal. AIRA plans, executes & learns.", 11f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 7))
        })

        // Status strip
        val statusStrip = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 12, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6))
        }
        statusStrip.addView(tv(act, "STATUS\n${if (running) snap.state.label else if (Llm.hasAnyKey()) "● Active • Learning" else "Setup Key"}", 10f, if (running) 0xFF1A6BFF.toInt() else 0xFF147E44.toInt(), true), LinearLayout.LayoutParams(0, -2, 1f))
        statusStrip.addView(tv(act, "MODE\n${Sentinel.mode().shortLabel}", 10f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        statusStrip.addView(tv(act, "MEMORY\n$memCount items • Synced", 10f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(statusStrip, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        // Goal Input + Run AIRA CTA
        val goalEt = EditText(act).apply {
            hint = "Enter your goal for AIRA...\ne.g. Organize my files, summarize emails & plan my day"
            setHintTextColor(CosmicTheme.INK_MUTED)
            setTextColor(CosmicTheme.INK_DARK)
            textSize = 12f
            background = null
            maxLines = 3
            setPadding(dp(act, 6), dp(act, 6), dp(act, 6), dp(act, 6))
            tag = "agent_goal_input"
        }
        val goalCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 16, 0xFFBBD6FC.toInt(), 0xFFFFFFFF.toInt())
            setPadding(dp(act, 8), dp(act, 6), dp(act, 8), dp(act, 6))
            elevation = dp(act, 2).toFloat()
        }
        goalCard.addView(CosmicDeviceUi.iconTile(act, "compass", 0xFFE6F0FF.toInt(), 0xFF1A6BFF.toInt(), 34), LinearLayout.LayoutParams(dp(act, 34), dp(act, 34)).apply { marginEnd = dp(act, 8) })
        goalCard.addView(goalEt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 6) })
        goalCard.addView(CosmicDeviceUi.primaryBlueButton(act, if (running) "stop" else "play", if (running) "Stop" else "Run AIRA", testTag = "agent_run_btn") {
            if (running) {
                AiraBrain2.get(act).requestStop()
                Toast.makeText(act, "AIRA stopping…", Toast.LENGTH_SHORT).show()
                onRefresh()
            } else {
                val g = goalEt.text.toString().trim()
                if (g.isEmpty()) Toast.makeText(act, "Please enter a goal first", Toast.LENGTH_SHORT).show()
                else if (!Llm.hasAnyKey() && !AiraBrain2.isSelfAwarenessQuery(g)) Toast.makeText(act, "Please add an AI API key in Settings", Toast.LENGTH_SHORT).show()
                else {
                    goalEt.setText("")
                    Toast.makeText(act, "AIRA 2.0 started…", Toast.LENGTH_SHORT).show()
                    AiraBrain2.runAsync(act, g) { act.runOnUiThread { onRefresh() } }
                    onRefresh()
                }
            }
        })
        col.addView(goalCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        if (snap.statusMessage.isNotBlank() && snap.state != AgentState.IDLE) {
            col.addView(tv(act, "${snap.state.label}: ${snap.statusMessage.take(120)}", 10.5f, 0xFF1A6BFF.toInt(), true).apply {
                setPadding(dp(act, 6), dp(act, 1), dp(act, 6), dp(act, 6))
            })
        }

        // Pending Sentinel approval banner if waiting
        Sentinel.pending?.let { p ->
            val pCard = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(act, 12, 0xFFF7C97E.toInt(), 0xFFFFF8EC.toInt())
                setPadding(dp(act, 10), dp(act, 7), dp(act, 10), dp(act, 7))
                isClickable = true
                isFocusable = true
                setOnClickListener { Sentinel.showPendingIfAny(act) }
            }
            pCard.addView(tv(act, "Approval Waiting: ${p.tool} — Tap to review", 11f, 0xFFB45309.toInt(), true), LinearLayout.LayoutParams(0, -2, 1f))
            pCard.addView(IconView(act, "chev", 0xFFB45309.toInt()), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)))
            col.addView(pCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })
        }

        // 3x2 Grid of Live Agent Cards
        data class AC(val ic: String, val bg: Int, val tint: Int, val title: String, val desc: String, val badge: String, val dest: String)
        val gridCards = listOf(
            AC("brain", 0xFFEDE6FF.toInt(), 0xFF6B42E8.toInt(), "AIRA Brain", "Memory, reasoning & context", "✓ Active", "learning_memory"),
            AC("chat", 0xFFE3EEFF.toInt(), 0xFF1A6BFF.toInt(), "Chat", "Talk to AIRA in natural language", "✓ Ready", "chat"),
            AC("sparkle", 0xFFEDE6FF.toInt(), 0xFF6B42E8.toInt(), "Proactive Brain", "Smart actions before you ask", if (ProactiveBrain.masterOn()) "ON" else "Paused", "proactive_brain"),
            AC("bell", 0xFFFFF2DC.toInt(), 0xFFD97706.toInt(), "Notifications", "Alerts, reminders & quiet focus", if (ProactiveBrain.notifAutoOn()) "✓ On" else "Off", "jarvis_listen"),
            AC("bolt", 0xFFE3EEFF.toInt(), 0xFF1A6BFF.toInt(), "AI Engine", Llm.activeEngineSummary().take(34), if (Llm.hasAnyKey()) "✓ Optimized" else "Setup", "set_ai"),
            AC("globe", 0xFFE1F9EC.toInt(), 0xFF149E62.toInt(), "Connectors", "Apps, tools & integrations", "$connOk/5 Linked", "connections")
        )
        val grid = GridLayout(act).apply { columnCount = 3; rowCount = 2 }
        gridCards.forEachIndexed { idx, ac ->
            val card = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 9), dp(act, 8), dp(act, 9), dp(act, 7))
                elevation = dp(act, 1).toFloat()
                isClickable = true
                isFocusable = true
                cosmicPress()
                setOnClickListener { onNavigate(ac.dest) }
            }
            val top = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(CosmicDeviceUi.iconTile(act, ac.ic, ac.bg, ac.tint, 30), LinearLayout.LayoutParams(dp(act, 30), dp(act, 30)).apply { marginEnd = dp(act, 7) })
            top.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, ac.title, 11.5f, CosmicTheme.INK_DARK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                addView(tv(act, ac.desc, 9f, CosmicTheme.INK_MUTED).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(top, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })
            val foot = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            foot.addView(CosmicDeviceUi.badgePill(act, ac.badge, 0xFFEAF3FF.toInt(), 0xFFCFE0FA.toInt(), 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(-2, -2))
            foot.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
            foot.addView(IconView(act, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 12), dp(act, 12)))
            card.addView(foot)
            grid.addView(card, GridLayout.LayoutParams(GridLayout.spec(idx / 3), GridLayout.spec(idx % 3, 1f)).apply {
                width = 0
                setMargins(dp(act, 3), dp(act, 3), dp(act, 3), dp(act, 3))
            })
        }
        col.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        // Bottom Self Awareness Card
        val saCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 12), dp(act, 9), dp(act, 12), dp(act, 9))
            elevation = dp(act, 2).toFloat()
            isClickable = true
            isFocusable = true
            cosmicPress()
            setOnClickListener {
                AlertDialog.Builder(act)
                    .setTitle("AIRA System Report")
                    .setMessage(AiraSelfAwareness.systemReport(act))
                    .setPositiveButton("Close", null)
                    .show()
            }
        }
        saCard.addView(CosmicDeviceUi.iconTile(act, "eye", 0xFFEDE6FF.toInt(), 0xFF6B42E8.toInt(), 36), LinearLayout.LayoutParams(dp(act, 36), dp(act, 36)).apply { marginEnd = dp(act, 10) })
        saCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(act, "Self Awareness  •  $capsOk/${caps.size} caps • ${perms.missingList().size} missing perms", 12f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "AIRA reflects, adapts & monitors its own health", 9.5f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 8) })
        val pWrap = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        pWrap.addView(tv(act, "Level $awarenessPct%", 10f, CosmicTheme.INK_DARK, true))
        pWrap.addView(ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = awarenessPct
            progressTintList = android.content.res.ColorStateList.valueOf(0xFF1A6BFF.toInt())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFFDCEBFF.toInt())
        }, LinearLayout.LayoutParams(dp(act, 88), dp(act, 6)).apply { topMargin = dp(act, 3) })
        saCard.addView(pWrap)
        col.addView(saCard)

        scroll.addView(col)
        return scroll
    }
}
