package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress

/**
 * Clean Frost-White Jarvis Screens (Part 1):
 * 1. Proactive Brain (`proactive_brain`) — individual ON/OFF toggles + morning briefing + action log
 * 2. Always Listening & Focus (`jarvis_listen`) — Hey AIRA Wake Word + busy/video detection + queued alerts
 * 3. Learning Memory (`learning_memory`) — real app usage, wake hours, suggestions, editable habits CRUD
 */
object CosmicJarvisCenter {

    private fun dp(ctx: Context, v: Int) = CosmicDeviceUi.dp(ctx, v)
    private fun tv(ctx: Context, txt: String, sp: Float, col: Int, bold: Boolean = false) =
        CosmicDeviceUi.tv(ctx, txt, sp, col, bold)

    private fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
        setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
        elevation = dp(ctx, 2).toFloat()
    }

    private fun toggleRow(
        ctx: Context,
        icon: String,
        tileBg: Int,
        iconTint: Int,
        title: String,
        desc: String,
        checked: Boolean,
        tagName: String,
        onToggle: (Boolean) -> Unit
    ): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 52)
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
            elevation = dp(ctx, 1).toFloat()
            tag = tagName
        }
        row.addView(
            CosmicDeviceUi.iconTile(ctx, icon, tileBg, iconTint, 34),
            LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)).apply { marginEnd = dp(ctx, 10) }
        )
        row.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(ctx, title, 12.5f, CosmicTheme.INK_DARK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            addView(tv(ctx, desc, 10.5f, CosmicTheme.INK_MUTED).apply { maxLines = 2 })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })
        row.addView(CosmicDeviceUi.toggleSwitch(ctx, checked, large = false, onToggle = onToggle))
        return row
    }

    private fun chipBtn(ctx: Context, label: String, active: Boolean, onClick: () -> Unit): TextView =
        tv(ctx, label, 11f, if (active) 0xFFFFFFFF.toInt() else CosmicTheme.INK_DARK, active).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 48)
            minWidth = dp(ctx, 48)
            background = if (active) CosmicTheme.activeNavPill(ctx, 12) else CosmicTheme.pillChip(ctx, 0xFFF2F6FC.toInt(), 0xFFD5E2F5.toInt(), 12)
            setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            isClickable = true
            isFocusable = true
            contentDescription = label
            cosmicPress()
            setOnClickListener { onClick() }
        }

    // ─── 1. PROACTIVE BRAIN ──────────────────────────────────────────────────

    fun buildProactiveBrain(
        act: Activity,
        onBack: () -> Unit,
        onNavigate: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 10))
        }

        val master = ProactiveBrain.masterOn()
        val busy = ProactiveBrain.isBusyNow()
        val queued = ProactiveBrain.queuedAlerts().size

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "SETTINGS  ›  PROACTIVE BRAIN", "brain", onBack))
        col.addView(tv(act, "Proactive Brain", 25f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "Autonomous background care — acts early without waiting for commands", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 8))
        })

        // Status strip
        val statusRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(act, 8))
        }
        statusRow.addView(
            CosmicDeviceUi.badgePill(
                act,
                if (master && !Privacy.locked()) "Active" else if (Privacy.locked()) "Privacy Locked" else "Paused",
                if (master && !Privacy.locked()) 0xFFDCF7E9.toInt() else 0xFFFDEBEB.toInt(),
                if (master && !Privacy.locked()) 0xFF9EE0BC.toInt() else 0xFFF3B8BE.toInt(),
                if (master && !Privacy.locked()) 0xFF147E44.toInt() else 0xFFC52838.toInt(),
                dotColor = if (master && !Privacy.locked()) 0xFF22C55E.toInt() else 0xFFE2444F.toInt()
            ),
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 8) }
        )
        statusRow.addView(
            CosmicDeviceUi.badgePill(
                act,
                if (busy) "Focus Quiet (${ProactiveBrain.busyReason})" else "Listening Ready",
                0xFFEAF3FF.toInt(), 0xFFBBD6FC.toInt(), 0xFF1A6BFF.toInt()
            ),
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 8) }
        )
        if (queued > 0) {
            statusRow.addView(
                CosmicDeviceUi.badgePill(act, "$queued Queued", 0xFFFFF2DC.toInt(), 0xFFF7D59C.toInt(), 0xFFB86B09.toInt())
            )
        }
        col.addView(statusRow)

        // Master toggle
        col.addView(toggleRow(
            act, "brain", 0xFFE3EEFF.toInt(), 0xFF1A6BFF.toInt(),
            "Proactive Brain Master",
            "Run autonomous checks every minute for battery, tasks, messages & briefing",
            master, "pb_master_toggle"
        ) { on ->
            Store.put("pb_master", on)
            if (on) ProactiveBrain.start(act.applicationContext) else ProactiveBrain.stop()
            onRefresh()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        // Individual behavior toggles
        col.addView(toggleRow(
            act, "bolt", 0xFFFFF2DC.toInt(), 0xFFD97706.toInt(),
            "Low Battery Auto-Care",
            "Alert & recommend Battery Saver when battery ≤ ${ProactiveBrain.batteryThreshold()}%",
            ProactiveBrain.batteryAutoOn(), "pb_battery_toggle"
        ) { on -> Store.put("pb_battery", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "sparkles", 0xFFE6F0FF.toInt(), 0xFF1A6BFF.toInt(),
            "Battery Eco Mode (Pause Animations)",
            "Automatically reduce HUD animations when battery is critically low",
            ProactiveBrain.batteryEcoOn(), "pb_battery_eco_toggle"
        ) { on -> Store.put("pb_battery_eco", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "bell", 0xFFE1F9EC.toInt(), 0xFF149E62.toInt(),
            "Important Message Alerts",
            "Flag urgent WhatsApp, SMS, Mail & OTP messages (queued when busy)",
            ProactiveBrain.notifAutoOn(), "pb_notif_toggle"
        ) { on -> Store.put("pb_notif", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "clock", 0xFFEDE6FF.toInt(), 0xFF6B42E8.toInt(),
            "Proactive Task & Reminder Alerts",
            "Check scheduled Reminders and remind you right on time",
            ProactiveBrain.remindersAutoOn(), "pb_reminders_toggle"
        ) { on -> Store.put("pb_reminders", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "sun", 0xFFFFF4E0.toInt(), 0xFFEA580C.toInt(),
            "Daily Morning Briefing",
            "Summarize weather/network, today's tasks & messages at ${ProactiveBrain.morningHour()}:00 AM",
            ProactiveBrain.morningBriefingOn(), "pb_morning_toggle"
        ) { on -> Store.put("pb_morning", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "mic", 0xFFFDE9EE.toInt(), 0xFFE24A68.toInt(),
            "Busy / Video Quiet Mode",
            "Stay quiet during videos or calls and report queued alerts afterward",
            ProactiveBrain.focusQuietOn(), "pb_focus_toggle"
        ) { on -> Store.put("pb_focus_quiet", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "shield", 0xFFE5EEFF.toInt(), 0xFF1E5EE0.toInt(),
            "Background Auto-Heal",
            "Watch ActivityLog errors and auto-switch API providers or sync offline queue",
            SelfHealingEngine.isAutoHealOn(), "pb_heal_toggle"
        ) { on -> Store.put("pb_auto_heal", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Thresholds Card
        val threshCard = card(act)
        threshCard.addView(tv(act, "Low Battery Threshold & Morning Hour", 12.5f, CosmicTheme.INK_DARK, true))
        val batRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(act, 6), 0, dp(act, 6))
        }
        batRow.addView(tv(act, "Battery alert:", 11f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(0, -2, 1f))
        val curBat = ProactiveBrain.batteryThreshold()
        for (pct in listOf(15, 20, 25, 30)) {
            batRow.addView(chipBtn(act, "$pct%", curBat == pct) {
                Store.put("pb_battery_thresh", pct); onRefresh()
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(act, 5) })
        }
        threshCard.addView(batRow)

        val hrRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hrRow.addView(tv(act, "Briefing hour:", 11f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(0, -2, 1f))
        val curHr = ProactiveBrain.morningHour()
        for (h in listOf(6, 7, 8, 9)) {
            hrRow.addView(chipBtn(act, "${h}AM", curHr == h) {
                Store.put("pb_morning_hour", h); onRefresh()
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(act, 5) })
        }
        threshCard.addView(hrRow)
        col.addView(threshCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Action Buttons
        val btnRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(CosmicDeviceUi.primaryBlueButton(act, "sun", "Run Briefing Now") {
            val report = ProactiveBrain.runMorningBriefing(act.applicationContext, force = true)
            AlertDialog.Builder(act).setTitle("Morning Briefing").setMessage(report)
                .setPositiveButton("OK", null).show()
            onRefresh()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 6) })
        btnRow.addView(CosmicDeviceUi.softOutlineButton(act, "bolt", "Check Now") {
            val res = ProactiveBrain.runCycle(act.applicationContext, manual = true)
            Toast.makeText(act, res.take(120), Toast.LENGTH_SHORT).show()
            onRefresh()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Quick jump links to companion Jarvis screens
        val links = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        links.addView(CosmicDeviceUi.softOutlineButton(act, "mic", "Focus & Listen") { onNavigate("jarvis_listen") },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 4) })
        links.addView(CosmicDeviceUi.softOutlineButton(act, "brain", "Memory") { onNavigate("learning_memory") },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 4) })
        links.addView(CosmicDeviceUi.softOutlineButton(act, "shield", "Heal") { onNavigate("self_healing") },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 4) })
        links.addView(CosmicDeviceUi.softOutlineButton(act, "lock", "Perms") { onNavigate("jarvis_permissions") },
            LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(links, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Last briefing card
        val lastBrief = Store.s("pb_last_briefing")
        if (lastBrief.isNotBlank()) {
            val bCard = card(act)
            bCard.addView(tv(act, "Latest Morning Briefing", 12.5f, CosmicTheme.INK_DARK, true))
            bCard.addView(tv(act, lastBrief, 11f, CosmicTheme.INK_MUTED).apply { setPadding(0, dp(act, 4), 0, 0) })
            col.addView(bCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })
        }

        // Recent autonomous actions log
        val logCard = card(act)
        val hdr = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hdr.addView(tv(act, "Recent Autonomous Actions", 12.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        hdr.addView(CosmicDeviceUi.softOutlineButton(act, "trash", "Clear") {
            ProactiveBrain.clearActionLog(); onRefresh()
        })
        logCard.addView(hdr)
        val entries = ProactiveBrain.actionLog().take(8)
        if (entries.isEmpty()) {
            logCard.addView(tv(act, "No autonomous actions recorded yet.", 11f, CosmicTheme.INK_MUTED).apply { setPadding(0, dp(act, 6), 0, 0) })
        } else {
            for (e in entries) {
                logCard.addView(tv(act, "${ProactiveBrain.stamp(e.ts)}  •  ${e.what}\nWhy: ${e.why}", 10.5f, CosmicTheme.INK_DARK).apply {
                    setPadding(0, dp(act, 6), 0, dp(act, 2))
                })
            }
        }
        col.addView(logCard)
        scroll.addView(col)
        return scroll
    }

    // ─── 2. ALWAYS LISTENING + FOCUS AWARENESS ───────────────────────────────

    fun buildAlwaysListening(
        act: Activity,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 10))
        }

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "PROACTIVE  ›  ALWAYS LISTENING & FOCUS", "mic", onBack))
        col.addView(tv(act, "Always Listening & Focus", 24f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "Offline Hey AIRA Wake Word + smart quiet mode when you watch videos or take calls", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 8))
        })

        col.addView(toggleRow(
            act, "mic", 0xFFE3EEFF.toInt(), 0xFF1A6BFF.toInt(),
            "Hey AIRA Wake Word",
            "Live status: ${WakeWordEngine.statusText} • Phrase: \"${WakeWordEngine.wakePhrase()}\"",
            WakeWordEngine.isEnabled(), "jl_wake_toggle"
        ) { on ->
            WakeWordEngine.setEnabled(act.applicationContext, on)
            onRefresh()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "bolt", 0xFFEDE6FF.toInt(), 0xFF6B42E8.toInt(),
            "Prefer Offline Speech Engine",
            "Use on-device speech recognition so wake word works without internet",
            WakeWordEngine.preferOffline(), "jl_offline_toggle"
        ) { on -> Store.put("offline_whisper_on", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "bell", 0xFFFDE9EE.toInt(), 0xFFE24A68.toInt(),
            "Quiet Mode in Videos & Calls",
            "Foreground: ${ProactiveBrain.currentForegroundPkg.ifBlank { "Waiting for Accessibility event" }}",
            ProactiveBrain.focusQuietOn(), "jl_focus_toggle"
        ) { on -> Store.put("pb_focus_quiet", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Wake phrase & last heard card
        val wwCard = card(act)
        val wwRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        wwRow.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(act, "Wake Word Phrase", 12.5f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "Last heard: ${WakeWordEngine.lastHeard.ifBlank { "Nothing yet" }}", 10.5f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        wwRow.addView(CosmicDeviceUi.softOutlineButton(act, "gear", "Edit Phrase") {
            val et = EditText(act).apply { setText(WakeWordEngine.wakePhrase()) }
            AlertDialog.Builder(act).setTitle("Custom Wake Phrase").setView(et)
                .setPositiveButton("Save") { _, _ ->
                    val p = et.text.toString().trim()
                    if (p.isNotBlank()) Store.put("wake_phrase", p)
                    onRefresh()
                }.setNegativeButton("Cancel", null).show()
        })
        wwCard.addView(wwRow)
        col.addView(wwCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Busy apps list
        val accActive = SaraAccessibilityService.inst != null
        val appsCard = card(act)
        val aHdr = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        aHdr.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(act, "Quiet / Busy Apps (${ProactiveBrain.busyKeywords().size})", 12.5f, CosmicTheme.INK_DARK, true))
            addView(tv(act, if (accActive) "Screen watcher active" else "Enable Accessibility for automatic app detection", 10.5f, if (accActive) 0xFF147E44.toInt() else 0xFFB86B09.toInt()))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        aHdr.addView(CosmicDeviceUi.primaryBlueButton(act, "plus", "Add App") {
            val et = EditText(act).apply { hint = "e.g. youtube, netflix, zoom" }
            AlertDialog.Builder(act).setTitle("Add Quiet / Busy App Keyword").setView(et)
                .setPositiveButton("Add") { _, _ ->
                    ProactiveBrain.addBusyKeyword(et.text.toString())
                    onRefresh()
                }.setNegativeButton("Cancel", null).show()
        })
        appsCard.addView(aHdr)

        val kwWrap = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(act, 6), 0, 0) }
        val kws = ProactiveBrain.busyKeywords()
        kws.chunked(3).forEach { chunk ->
            val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in chunk) {
                r.addView(chipBtn(act, "$k  ×", false) {
                    ProactiveBrain.removeBusyKeyword(k); onRefresh()
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(act, 2), dp(act, 2), dp(act, 2), dp(act, 2)) })
            }
            kwWrap.addView(r)
        }
        appsCard.addView(kwWrap)
        col.addView(appsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Queued alerts waiting for user to finish
        val qCard = card(act)
        val qList = ProactiveBrain.queuedAlerts()
        val qHdr = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        qHdr.addView(tv(act, "Queued Alerts (${qList.size})", 12.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        if (qList.isNotEmpty()) {
            qHdr.addView(CosmicDeviceUi.softOutlineButton(act, "check", "Mark Reported") {
                ProactiveBrain.clearQueuedAlerts(); onRefresh()
            })
        }
        qCard.addView(qHdr)
        if (qList.isEmpty()) {
            qCard.addView(tv(act, "No alerts waiting — you're all caught up.", 11f, CosmicTheme.INK_MUTED).apply { setPadding(0, dp(act, 6), 0, 0) })
        } else {
            for (q in qList) {
                qCard.addView(tv(act, "${ProactiveBrain.stamp(q.ts)} • ${q.title}\n${q.body}", 11f, CosmicTheme.INK_DARK).apply {
                    setPadding(0, dp(act, 6), 0, 0)
                })
            }
        }
        col.addView(qCard)
        scroll.addView(col)
        return scroll
    }

    // ─── 3. LEARNING MEMORY ──────────────────────────────────────────────────

    fun buildLearningMemory(
        act: Activity,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 10))
        }

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "SETTINGS  ›  LEARNING MEMORY", "brain", onBack))
        col.addView(tv(act, "Learning Memory", 24f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "Real habits learned from your usage — edit or delete anything anytime", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 8))
        })

        col.addView(toggleRow(
            act, "brain", 0xFFEDE6FF.toInt(), 0xFF6B42E8.toInt(),
            "Learn My Usage Habits",
            "Track real app frequency, active hours & repeated actions locally on device",
            LearningMemory.isEnabled(), "lm_enable_toggle"
        ) { on -> LearningMemory.setEnabled(on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Insights Summary Card
        val sumCard = card(act)
        val wakeStr = LearningMemory.learnedWakeHour()?.let { LearningMemory.formatHour(it) } ?: "Still learning..."
        val peakStr = LearningMemory.peakActiveHour()?.let { LearningMemory.formatHour(it) } ?: "Still learning..."
        sumCard.addView(tv(act, "Learned Insights", 13f, CosmicTheme.INK_DARK, true))
        sumCard.addView(tv(act, "Typical Wake-up: $wakeStr   •   Peak Active Hour: $peakStr", 11.5f, 0xFF1A6BFF.toInt(), true).apply {
            setPadding(0, dp(act, 4), 0, dp(act, 2))
        })
        sumCard.addView(tv(act, "Style Profile: ${LearningMemory.preferredStyleSummary()}", 11f, CosmicTheme.INK_MUTED))
        col.addView(sumCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Automation Suggestions (from repeated actions >= 3)
        val suggs = LearningMemory.listSuggestions()
        if (suggs.isNotEmpty()) {
            val sCard = card(act)
            sCard.addView(tv(act, "Automation Suggestions", 13f, CosmicTheme.INK_DARK, true))
            for (sg in suggs) {
                val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(act, 6), 0, 0) }
                r.addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(act, sg.action, 11.5f, CosmicTheme.INK_DARK, true))
                    addView(tv(act, "Used ${sg.count}x • ${if (sg.accepted) "Accepted for automation" else "Automate this?"}", 10f, CosmicTheme.INK_MUTED))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (!sg.accepted) {
                    r.addView(CosmicDeviceUi.primaryBlueButton(act, "check", "Automate") {
                        LearningMemory.markSuggestion(sg.id, accepted = true)
                        LearningMemory.upsertHabit(null, "Auto-offer: ${sg.action}", "Repeated ${sg.count} times")
                        onRefresh()
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 4) })
                }
                r.addView(CosmicDeviceUi.softOutlineButton(act, "trash", "Dismiss") {
                    LearningMemory.markSuggestion(sg.id, dismissed = true); onRefresh()
                })
                sCard.addView(r)
            }
            col.addView(sCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })
        }

        // Editable Habits CRUD
        val hCard = card(act)
        val hHdr = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hHdr.addView(tv(act, "Saved Habits & Preferences", 13f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        hHdr.addView(CosmicDeviceUi.primaryBlueButton(act, "plus", "Add") {
            showHabitDialog(act, null, "", "", onRefresh)
        })
        hCard.addView(hHdr)
        val habits = LearningMemory.listHabits()
        if (habits.isEmpty()) {
            hCard.addView(tv(act, "No custom habits saved yet. Tap Add or let ULTRON learn as you use apps.", 11f, CosmicTheme.INK_MUTED).apply {
                setPadding(0, dp(act, 6), 0, 0)
            })
        } else {
            for (h in habits) {
                val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(act, 6), 0, 0) }
                r.addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(act, h.title, 12f, CosmicTheme.INK_DARK, true))
                    addView(tv(act, "${h.value}  •  ${LearningMemory.formatTime(h.updatedMs)}", 10f, CosmicTheme.INK_MUTED))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                r.addView(CosmicDeviceUi.softOutlineButton(act, "gear", "Edit") {
                    showHabitDialog(act, h.id, h.title, h.value, onRefresh)
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 4) })
                r.addView(CosmicDeviceUi.softOutlineButton(act, "trash", "Del") {
                    LearningMemory.deleteHabit(h.id); onRefresh()
                })
                hCard.addView(r)
            }
        }
        col.addView(hCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Top Used Apps (real Accessibility usage counts)
        val appCard = card(act)
        val aHdr = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        aHdr.addView(tv(act, "Most Used Apps (Live)", 13f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        aHdr.addView(CosmicDeviceUi.softOutlineButton(act, "trash", "Reset All") {
            AlertDialog.Builder(act).setTitle("Reset Learning Memory?")
                .setMessage("Delete all learned app counts, hours, suggestions and habits?")
                .setPositiveButton("Reset") { _, _ -> LearningMemory.clearAll(); onRefresh() }
                .setNegativeButton("Cancel", null).show()
        })
        appCard.addView(aHdr)
        val apps = LearningMemory.topApps(10)
        if (apps.isEmpty()) {
            appCard.addView(tv(act, "No foreground app data yet (requires Accessibility Service).", 11f, CosmicTheme.INK_MUTED).apply {
                setPadding(0, dp(act, 6), 0, 0)
            })
        } else {
            for (u in apps) {
                val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(act, 5), 0, 0) }
                r.addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(act, u.pkg.substringAfterLast('.'), 11.5f, CosmicTheme.INK_DARK, true))
                    addView(tv(act, "${u.pkg} • ${u.count} opens • ${LearningMemory.formatTime(u.lastSeenMs)}", 9.5f, CosmicTheme.INK_MUTED))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                r.addView(CosmicDeviceUi.softOutlineButton(act, "trash", "Del") {
                    LearningMemory.deleteAppUsage(u.pkg); onRefresh()
                })
                appCard.addView(r)
            }
        }
        col.addView(appCard)
        scroll.addView(col)
        return scroll
    }

    private fun showHabitDialog(act: Activity, id: String?, curTitle: String, curVal: String, onDone: () -> Unit) {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 16), dp(act, 8), dp(act, 16), 0)
        }
        val tEt = EditText(act).apply { hint = "Habit / preference title"; setText(curTitle) }
        val vEt = EditText(act).apply { hint = "Details (e.g. concise Urdu replies)"; setText(curVal) }
        box.addView(tEt)
        box.addView(vEt)
        AlertDialog.Builder(act)
            .setTitle(if (id == null) "Add Learned Habit" else "Edit Learned Habit")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                LearningMemory.upsertHabit(id, tEt.text.toString(), vEt.text.toString())
                onDone()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
