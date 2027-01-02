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
 * Clean Frost-White Jarvis Screens (Part 2):
 * 1. Self Healing (`self_healing`) — live connectivity, API fallback, error scan, offline sync queue, heal history
 * 2. Permission System (`jarvis_permissions`) — Sentinel tiers, live approvals, and "When / What / Why" action log
 */
object CosmicJarvisTools {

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
        bg: Int,
        tint: Int,
        title: String,
        desc: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 50)
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7))
            elevation = dp(ctx, 1).toFloat()
        }
        row.addView(CosmicDeviceUi.iconTile(ctx, icon, bg, tint, 34), LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)).apply { marginEnd = dp(ctx, 10) })
        row.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(ctx, title, 12.5f, CosmicTheme.INK_DARK, true))
            addView(tv(ctx, desc, 10.5f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })
        row.addView(CosmicDeviceUi.toggleSwitch(ctx, checked, large = false, onToggle = onToggle))
        return row
    }

    private fun modeChip(ctx: Context, label: String, active: Boolean, onClick: () -> Unit): TextView =
        tv(ctx, label, 10.8f, if (active) 0xFFFFFFFF.toInt() else CosmicTheme.INK_DARK, active).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 48)
            background = if (active) CosmicTheme.activeNavPill(ctx, 12) else CosmicTheme.pillChip(ctx, 0xFFF2F6FC.toInt(), 0xFFD5E2F5.toInt(), 12)
            setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
            isClickable = true
            isFocusable = true
            contentDescription = label
            cosmicPress()
            setOnClickListener { onClick() }
        }

    // ─── 1. SELF HEALING ─────────────────────────────────────────────────────

    fun buildSelfHealing(
        act: Activity,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 10))
        }

        val online = CosmicShell.isNetworkOnline(act)
        val errors = SelfHealingEngine.recentErrors(10)
        val queue = SelfHealingEngine.offlineQueue()
        val history = SelfHealingEngine.history()

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "SETTINGS  ›  SELF HEALING", "shield", onBack))
        col.addView(tv(act, "Self Healing", 24f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "Detect real errors, auto-switch backup AI providers, and queue offline work", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 8))
        })

        // Status pills
        val pills = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(act, 8))
        }
        pills.addView(
            CosmicDeviceUi.badgePill(
                act,
                if (online) "Online" else "Offline Mode",
                if (online) 0xFFDCF7E9.toInt() else 0xFFFFF2DC.toInt(),
                if (online) 0xFF9EE0BC.toInt() else 0xFFF7D59C.toInt(),
                if (online) 0xFF147E44.toInt() else 0xFFB86B09.toInt(),
                dotColor = if (online) 0xFF22C55E.toInt() else 0xFFEA580C.toInt()
            ),
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) }
        )
        pills.addView(
            CosmicDeviceUi.badgePill(
                act,
                "${errors.size} Error(s)",
                if (errors.isEmpty()) 0xFFDCF7E9.toInt() else 0xFFFDEBEB.toInt(),
                if (errors.isEmpty()) 0xFF9EE0BC.toInt() else 0xFFF3B8BE.toInt(),
                if (errors.isEmpty()) 0xFF147E44.toInt() else 0xFFC52838.toInt()
            ),
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) }
        )
        pills.addView(
            CosmicDeviceUi.badgePill(act, "${queue.size} Queued", 0xFFEAF3FF.toInt(), 0xFFBBD6FC.toInt(), 0xFF1A6BFF.toInt())
        )
        col.addView(pills)

        col.addView(toggleRow(
            act, "shield", 0xFFE3EEFF.toInt(), 0xFF1A6BFF.toInt(),
            "Automatic Error Healing",
            "Periodically check errors, recover wake word & flush offline queue",
            SelfHealingEngine.isAutoHealOn()
        ) { on -> Store.put("pb_auto_heal", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "bolt", 0xFFEDE6FF.toInt(), 0xFF6B42E8.toInt(),
            "Auto Provider Fallback (Gemini ↔ OpenRouter)",
            "Active provider: ${Store.s("chat_provider", "auto").uppercase()}",
            SelfHealingEngine.isAutoFallbackOn()
        ) { on -> Store.put("auto_fallback", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Action row
        val btns = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(CosmicDeviceUi.primaryBlueButton(act, "bolt", "Scan & Heal Now") {
            val report = SelfHealingEngine.scanAndHeal(act.applicationContext)
            AlertDialog.Builder(act).setTitle("Self-Heal Report").setMessage(report.summary)
                .setPositiveButton("OK", null).show()
            onRefresh()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 6) })
        btns.addView(CosmicDeviceUi.softOutlineButton(act, "send", "Flush Queue") {
            val n = SelfHealingEngine.flushOfflineQueue(act.applicationContext)
            Toast.makeText(act, if (n > 0) "Synced $n item(s)" else if (!online) "Still offline — kept in queue" else "Queue is empty", Toast.LENGTH_SHORT).show()
            onRefresh()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(btns, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Offline sync queue card
        val qCard = card(act)
        val qHdr = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        qHdr.addView(tv(act, "Offline Sync Queue (${queue.size})", 12.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        qHdr.addView(CosmicDeviceUi.softOutlineButton(act, "plus", "Queue Note") {
            val et = EditText(act).apply { hint = "Note to sync when back online" }
            AlertDialog.Builder(act).setTitle("Add Offline Sync Item").setView(et)
                .setPositiveButton("Queue") { _, _ ->
                    SelfHealingEngine.enqueueOffline("note", et.text.toString().trim())
                    onRefresh()
                }.setNegativeButton("Cancel", null).show()
        })
        qCard.addView(qHdr)
        if (queue.isEmpty()) {
            qCard.addView(tv(act, "No pending offline items.", 11f, CosmicTheme.INK_MUTED).apply { setPadding(0, dp(act, 6), 0, 0) })
        } else {
            for (item in queue) {
                val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(act, 5), 0, 0) }
                r.addView(tv(act, "[${item.kind}] ${item.payload}", 10.5f, CosmicTheme.INK_DARK).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(0, -2, 1f))
                r.addView(CosmicDeviceUi.softOutlineButton(act, "trash", "Del") {
                    SelfHealingEngine.removeQueueItem(item.id); onRefresh()
                })
                qCard.addView(r)
            }
        }
        col.addView(qCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Recent real errors card
        val eCard = card(act)
        eCard.addView(tv(act, "Recent ActivityLog Errors (${errors.size})", 12.5f, CosmicTheme.INK_DARK, true))
        if (errors.isEmpty()) {
            eCard.addView(tv(act, "Healthy — no errors logged in this session.", 11f, 0xFF147E44.toInt()).apply { setPadding(0, dp(act, 5), 0, 0) })
        } else {
            for (e in errors.take(6)) {
                eCard.addView(tv(act, "${ActivityLog.time(e)}  •  ${e.text}", 10.5f, 0xFFC52838.toInt()).apply {
                    setPadding(0, dp(act, 5), 0, 0)
                })
            }
        }
        col.addView(eCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Heal History card
        val hCard = card(act)
        val hHdr = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hHdr.addView(tv(act, "Attempted Auto-Fixes (${history.size})", 12.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        if (history.isNotEmpty()) {
            hHdr.addView(CosmicDeviceUi.softOutlineButton(act, "trash", "Clear") {
                SelfHealingEngine.clearHistory(); onRefresh()
            })
        }
        hCard.addView(hHdr)
        if (history.isEmpty()) {
            hCard.addView(tv(act, "No auto-fixes needed yet.", 11f, CosmicTheme.INK_MUTED).apply { setPadding(0, dp(act, 5), 0, 0) })
        } else {
            for (h in history.take(10)) {
                hCard.addView(tv(act, "${SelfHealingEngine.stamp(h.ts)}  •  ${h.issue}\n→ ${h.action}", 10.5f, CosmicTheme.INK_DARK).apply {
                    setPadding(0, dp(act, 6), 0, 0)
                })
            }
        }
        col.addView(hCard)
        scroll.addView(col)
        return scroll
    }

    // ─── 2. PERMISSION SYSTEM (SENTINEL + WHEN / WHAT / WHY LOG) ─────────────

    fun buildPermissionSystem(
        act: Activity,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 10))
        }

        val curMode = Sentinel.mode()
        val pending = Sentinel.pending

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "SETTINGS  ›  PERMISSION SYSTEM", "lock", onBack))
        col.addView(tv(act, "Permission System", 24f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "Safe tasks run automatically; sensitive actions ask first with full history", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 8))
        })

        // Pending approval card if Sentinel is waiting right now!
        if (pending != null) {
            val pCard = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = CosmicTheme.whiteCard(act, 14, 0xFFF7C97E.toInt(), 0xFFFFF8EC.toInt())
                setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10))
                elevation = dp(act, 3).toFloat()
            }
            pCard.addView(tv(act, "Approval Needed: ${pending.title}", 13f, 0xFFB45309.toInt(), true))
            pCard.addView(tv(act, "${pending.summary}\nTier: ${pending.tier.name}", 11f, CosmicTheme.INK_DARK).apply {
                setPadding(0, dp(act, 3), 0, dp(act, 8))
            })
            val pr = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            pr.addView(CosmicDeviceUi.primaryBlueButton(act, "check", "Allow Once") {
                pending.resolve(approved = true, allowSession = false); onRefresh()
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 6) })
            pr.addView(CosmicDeviceUi.softOutlineButton(act, "shield", "Deny") {
                pending.resolve(approved = false, allowSession = false); onRefresh()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            pCard.addView(pr)
            col.addView(pCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })
        }

        // Sentinel Mode selector card
        val mCard = card(act)
        mCard.addView(tv(act, "Global Safety Level (Sentinel)", 13f, CosmicTheme.INK_DARK, true))
        val mRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(act, 6), 0, 0) }
        val modes = listOf(
            SentinelMode.BALANCED to "Balanced",
            SentinelMode.STRICT to "Strict",
            SentinelMode.READ_ONLY to "Read-Only",
            SentinelMode.DISABLED to "Off"
        )
        for ((m, lbl) in modes) {
            mRow.addView(modeChip(act, lbl, curMode == m) {
                Sentinel.setMode(m)
                ProactiveBrain.recordAction("permissions", "Changed Sentinel mode to $lbl", "User updated Permission System")
                onRefresh()
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(act, 2), 0, dp(act, 2), 0) })
        }
        mCard.addView(mRow)
        col.addView(mCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Explicit risk tier policy toggles
        col.addView(toggleRow(
            act, "lock", 0xFFFDEBEB.toInt(), 0xFFC52838.toInt(),
            "Ask Before Write / Modify Actions",
            "Prompt before editing settings, files, or device actions (Sentinel)",
            Sentinel.askOnWrite()
        ) { on -> Sentinel.setAskOnWrite(on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "chat", 0xFFFFF2DC.toInt(), 0xFFB86B09.toInt(),
            "Always Ask Before Sending Messages",
            "WhatsApp, SMS & replies require confirmation before sending",
            Store.b("perm_ask_send", true)
        ) { on -> Store.put("perm_ask_send", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "trash", 0xFFFDE9EE.toInt(), 0xFFE24A68.toInt(),
            "Always Ask Before Deleting Data",
            "Notes, memory, reminders & files never delete silently",
            Store.b("perm_ask_delete", true)
        ) { on -> Store.put("perm_ask_delete", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        col.addView(toggleRow(
            act, "globe", 0xFFEAF3FF.toInt(), 0xFF1A6BFF.toInt(),
            "Always Ask Before Posting / Uploading",
            "Social posts, uploads & external submissions stay gated",
            Store.b("perm_ask_post", true)
        ) { on -> Store.put("perm_ask_post", on); onRefresh() },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // When / What / Why Audit Log
        val logCard = card(act)
        val lHdr = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        lHdr.addView(tv(act, "Autonomous Log (When • What • Why)", 12.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        lHdr.addView(CosmicDeviceUi.softOutlineButton(act, "trash", "Clear") {
            ProactiveBrain.clearActionLog(); onRefresh()
        })
        logCard.addView(lHdr)
        val entries = ProactiveBrain.actionLog().take(20)
        if (entries.isEmpty()) {
            logCard.addView(tv(act, "No autonomous actions logged yet.", 11f, CosmicTheme.INK_MUTED).apply { setPadding(0, dp(act, 6), 0, 0) })
        } else {
            for (e in entries) {
                logCard.addView(tv(act, "${ProactiveBrain.stamp(e.ts)}  [${e.kind}]\nWhat: ${e.what}\nWhy: ${e.why}", 10.5f, CosmicTheme.INK_DARK).apply {
                    setPadding(0, dp(act, 7), 0, dp(act, 2))
                })
            }
        }
        col.addView(logCard)
        scroll.addView(col)
        return scroll
    }
}
