package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Muse-inspired Sentinel Policy Gate & Human-in-the-Loop Approval Layer.
 *
 * Every tool call routed through Actions.run passes through Sentinel:
 * - READ: safe information lookups (always allowed).
 * - WRITE: normal local/UI actions (allowed in Balanced, asked in Strict, blocked in Read-Only).
 * - SENSITIVE: external, irreversible, or system-level actions (always asks user approval unless blocked).
 *
 * Raw passwords, API keys, and long HTML payloads are redacted from approval prompts and logs.
 */
enum class ToolTier(val label: String) {
    READ("READ"),
    WRITE("WRITE"),
    SENSITIVE("SENSITIVE")
}

enum class SentinelMode(val id: String, val label: String, val shortLabel: String) {
    DISABLED("disabled", "Disabled (Full Auto — No Approvals)", "Off (Auto)"),
    READ_ONLY("read_only", "Read-Only (Safe inspect only)", "Read-Only"),
    BALANCED("balanced", "Risky Only (Auto for normal tasks)", "Risky Only"),
    STRICT("strict", "Strict (Ask on Write & Sensitive)", "Strict");

    companion object {
        fun fromId(raw: String?): SentinelMode = when (raw?.trim()?.lowercase()) {
            "disabled", "off", "auto", "full_auto" -> DISABLED
            "read_only" -> READ_ONLY
            "strict" -> STRICT
            else -> BALANCED
        }
    }
}

sealed class SentinelDecision {
    data object Allow : SentinelDecision()
    data class Block(val reason: String) : SentinelDecision()
    data class Ask(val tier: ToolTier, val title: String, val summary: String) : SentinelDecision()
}

object SentinelPolicy {
    private val readTools = setOf(
        "recall", "my_notes", "my_projects", "mission_status", "project_status", "task_status",
        "list_websites", "read_website", "list_media", "app_installed", "whatsapp_read",
        "browser_read", "browser_links", "browser_history", "browser_screenshot",
        "read_screen", "analyze_screen", "read_notifications", "list_reminders",
        "device_status", "translate_text", "read_clipboard", "search_contacts",
        "expense_summary", "habits_summary", "list_routines", "ask_document", "wait",
        "aira_system_report", "aira_capability_report", "aira_health_report", "aira_permission_report", "aira_recent_errors",
        "device_info", "battery_status", "storage_status", "memory_status", "network_status",
        "app_list", "app_search", "app_status",
        "screen_inspect", "screen_find_element", "screen_verify",
        "phone_permission_status", "accessibility_status", "notification_status",
        "agent_task_status",
        // PART 03 — Read-only Research, Workstation & Connector tools
        "research_search", "research_deep", "research_status", "research_report", "research_sources",
        "workstation_status", "workstation_screenshot",
        "connectors_status", "google_connect_status", "google_account_info", "google_drive_search", "google_calendar_list",
        "youtube_channel_info", "youtube_video_list", "youtube_analytics", "youtube_comment_list",
        "facebook_pages_list", "facebook_page_info", "facebook_insights",
        "instagram_account_info", "instagram_media_list", "instagram_insights",
        "tiktok_account_info", "tiktok_publish_status", "social_prepare_plan",
        // Phase 1 Cloud Backend — Read-only status tools
        "cloud_health", "cloud_task_status"
    )

    private val sensitiveTools = setOf(
        "whatsapp_message", "whatsapp_send", "whatsapp_reply",
        "call_contact", "sms_draft", "termux_run",
        "build_apk", "install_app", "unlock_phone",
        // PART 03 — External publishing always requires explicit Sentinel approval
        "facebook_publish", "instagram_publish", "tiktok_upload_draft", "tiktok_publish", "youtube_upload",
        // Phase 1 Cloud Backend — Creating remote cloud tasks requires approval
        "cloud_task_create"
    )

    fun classify(tool: String): ToolTier = when {
        tool in readTools -> ToolTier.READ
        tool in sensitiveTools -> ToolTier.SENSITIVE
        else -> ToolTier.WRITE
    }

    /** Redacts secret-like fields and truncates long values so prompts stay readable and safe. */
    fun formatArgs(tool: String, args: Map<String, String>): String {
        val secretKeys = setOf("password", "passwd", "pass", "token", "secret", "key", "api_key", "otp", "pin", "card")
        val cleaned = args.entries
            .filter { it.value.isNotBlank() }
            .take(4)
            .map { (k, v) ->
                val lower = k.lowercase()
                val safeVal = if (secretKeys.any { lower.contains(it) }) "••••"
                else v.replace('\n', ' ').trim().take(72)
                "$k: $safeVal"
            }
        return if (cleaned.isEmpty()) tool else cleaned.joinToString("\n")
    }

    fun evaluate(
        tool: String,
        mode: SentinelMode,
        askOnWrite: Boolean = false,
        sessionAllowedWrites: Set<String> = emptySet(),
        summary: String = tool
    ): SentinelDecision {
        if (mode == SentinelMode.DISABLED) return SentinelDecision.Allow
        val tier = classify(tool)
        if (tier == ToolTier.READ) return SentinelDecision.Allow
        if (mode == SentinelMode.READ_ONLY) {
            return SentinelDecision.Block(
                "Sentinel Read-Only mode ON hai. '${tool}' (${tier.label}) block kar diya gaya. Settings > Privacy & Security > Sentinel Mode badlo."
            )
        }
        val title = when (tier) {
            ToolTier.SENSITIVE -> "Approval Required (Sensitive)"
            else -> "Approval Required (Write)"
        }
        if (tier == ToolTier.SENSITIVE) {
            // Sensitive tools never skip approval via session allow-lists.
            return SentinelDecision.Ask(tier, title, summary)
        }
        val shouldAskWrite = mode == SentinelMode.STRICT || askOnWrite
        if (shouldAskWrite && tool !in sessionAllowedWrites) {
            return SentinelDecision.Ask(tier, title, summary)
        }
        return SentinelDecision.Allow
    }
}

object Sentinel {
    private const val PREF_MODE = "sentinel_mode"
    private const val PREF_ASK_WRITE = "sentinel_ask_write"
    private const val CHANNEL_ID = "ultron_sentinel"
    private const val NOTIF_ID = 7102
    private const val APPROVAL_TIMEOUT_SEC = 90L

    data class PendingRequest(
        val id: Long,
        val tool: String,
        val tier: ToolTier,
        val title: String,
        val summary: String,
        private val onResult: (approved: Boolean, allowSession: Boolean) -> Unit
    ) {
        fun resolve(approved: Boolean, allowSession: Boolean = false) {
            onResult(approved, allowSession)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionAllowedWrites: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private var activityRef: WeakReference<Activity>? = null

    @Volatile
    var pending: PendingRequest? = null
        private set

    @Volatile
    private var activeDialog: AlertDialog? = null

    @Volatile
    var statusListener: (() -> Unit)? = null

    fun mode(): SentinelMode = SentinelMode.fromId(Store.s(PREF_MODE, SentinelMode.BALANCED.id))

    fun setMode(m: SentinelMode) {
        Store.put(PREF_MODE, m.id)
        if (m == SentinelMode.READ_ONLY) sessionAllowedWrites.clear()
        if (m == SentinelMode.DISABLED) {
            Store.put(PREF_ASK_WRITE, false)
            mainHandler.post {
                try { activeDialog?.dismiss() } catch (_: Throwable) { }
                activeDialog = null
            }
            pending?.resolve(approved = true, allowSession = false)
        }
        statusListener?.invoke()
    }

    fun askOnWrite(): Boolean = Store.b(PREF_ASK_WRITE, false)

    fun setAskOnWrite(enabled: Boolean) {
        Store.put(PREF_ASK_WRITE, enabled)
        if (enabled) sessionAllowedWrites.clear()
        statusListener?.invoke()
    }

    fun clearSessionApprovals() {
        sessionAllowedWrites.clear()
    }

    fun attachActivity(act: Activity) {
        activityRef = WeakReference(act)
        val p = pending
        if (p != null) {
            mainHandler.post { showDialogIfPossible(act, p) }
        }
    }

    fun detachActivity(act: Activity) {
        if (activityRef?.get() === act) {
            try { activeDialog?.dismiss() } catch (_: Throwable) { }
            activeDialog = null
            activityRef = null
        }
    }

    fun showPendingIfAny(act: Activity): Boolean {
        val p = pending ?: return false
        showDialogIfPossible(act, p)
        return true
    }

    fun statusSummary(): String {
        val wait = if (pending != null) " • 1 approval waiting" else ""
        return "${mode().shortLabel}$wait"
    }

    private fun jsonToMap(a: JSONObject): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val keys = a.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            map[k] = a.opt(k)?.toString().orEmpty()
        }
        return map
    }

    private fun humanTitle(tool: String): String = when (tool) {
        "whatsapp_message", "whatsapp_send", "whatsapp_reply" -> "WhatsApp Message"
        "call_contact" -> "Phone Call"
        "sms_draft" -> "SMS Draft"
        "termux_run" -> "Termux Command"
        "build_apk" -> "Build APK"
        "install_app" -> "Install App"
        "run_task" -> "Start Autonomous Task"
        "unlock_phone" -> "Unlock Request"
        "facebook_publish" -> "Publish Facebook Page Post"
        "instagram_publish" -> "Publish Instagram Post"
        "tiktok_upload_draft" -> "TikTok Draft Upload"
        "tiktok_publish" -> "TikTok Direct Publish"
        "youtube_upload" -> "YouTube Video Upload"
        "cloud_task_create" -> "Create Cloud Backend Task"
        "cloud_task_cancel" -> "Cancel Cloud Backend Task"
        else -> tool.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    /**
     * Checks Sentinel policy for a tool call and, when approval is needed,
     * blocks the worker thread until the user taps Approve or Deny (or timeout).
     * Returns null when allowed, or a user-facing refusal message when blocked/denied.
     */
    fun check(ctx: Context, tool: String, args: JSONObject): String? {
        val summary = buildString {
            appendLine(humanTitle(tool))
            append(SentinelPolicy.formatArgs(tool, jsonToMap(args)))
        }.trim()
        val decision = SentinelPolicy.evaluate(
            tool = tool,
            mode = mode(),
            askOnWrite = askOnWrite(),
            sessionAllowedWrites = HashSet(sessionAllowedWrites),
            summary = summary
        )
        return when (decision) {
            is SentinelDecision.Allow -> null
            is SentinelDecision.Block -> {
                Privacy.log("sentinel_block", "$tool (${mode().shortLabel})")
                decision.reason
            }
            is SentinelDecision.Ask -> awaitApproval(ctx.applicationContext, tool, decision)
        }
    }

    private fun awaitApproval(appCtx: Context, tool: String, ask: SentinelDecision.Ask): String? {
        val latch = CountDownLatch(1)
        var approved = false
        var allowSession = false
        var resolved = false

        val req = PendingRequest(
            id = System.currentTimeMillis(),
            tool = tool,
            tier = ask.tier,
            title = ask.title,
            summary = ask.summary
        ) { ok, session ->
            if (!resolved) {
                resolved = true
                approved = ok
                allowSession = session
                pending = null
                cancelNotif(appCtx)
                statusListener?.invoke()
                latch.countDown()
            }
        }
        pending = req
        statusListener?.invoke()

        val act = activityRef?.get()
        if (act != null && !act.isFinishing && !act.isDestroyed) {
            mainHandler.post { showDialogIfPossible(act, req) }
        } else {
            notifyPending(appCtx, req)
        }

        val answered = try {
            latch.await(APPROVAL_TIMEOUT_SEC, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            false
        }

        if (!answered && !resolved) {
            pending = null
            mainHandler.post {
                try { activeDialog?.dismiss() } catch (_: Throwable) { }
                activeDialog = null
            }
            cancelNotif(appCtx)
            statusListener?.invoke()
            Privacy.log("sentinel_timeout", tool)
            return "Sentinel: $tool ke liye approval time out ho gaya (safety ke liye rok diya)."
        }

        if (approved) {
            if (allowSession && ask.tier == ToolTier.WRITE) {
                sessionAllowedWrites.add(tool)
            }
            Privacy.log("sentinel_allow", "$tool (${ask.tier.label})")
            return null
        }

        Privacy.log("sentinel_deny", "$tool (${ask.tier.label})")
        return "User ne '$tool' action Deny kar diya (Sentinel approval required)."
    }

    private fun showDialogIfPossible(act: Activity, req: PendingRequest) {
        if (act.isFinishing || act.isDestroyed) return
        if (pending?.id != req.id) return
        try { activeDialog?.dismiss() } catch (_: Throwable) { }

        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val isSensitive = req.tier == ToolTier.SENSITIVE
        val tierColor = if (isSensitive) 0xFFE04A56.toInt() else 0xFFF59E0B.toInt()
        val tierBg = if (isSensitive) 0xFF3A1117.toInt() else 0xFF33260F.toInt()

        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(SettingsObsidian.CARD_FILL)
                setStroke(dp(1), tierColor)
            }
            setPadding(dp(18), dp(16), dp(18), dp(14))
        }

        val topRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(act).apply {
            text = "SENTINEL • ${req.tier.label}"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(tierColor)
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(tierBg)
                setStroke(dp(1), tierColor)
            }
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        box.addView(topRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        box.addView(TextView(act).apply {
            text = req.title
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(SettingsObsidian.TEXT_PRIMARY)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        box.addView(TextView(act).apply {
            text = req.summary
            textSize = 13f
            setTextColor(0xFFD6D6DE.toInt())
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xFF101014.toInt())
                setStroke(dp(1), SettingsObsidian.CARD_STROKE)
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        box.addView(TextView(act).apply {
            text = if (isSensitive) "Sensitive action: bina aap ki manzoori ke ULTRON aage nahi badhega."
            else "Write action: sirf tab approve karein jab aap yeh tabdeeli chahte hon."
            textSize = 11f
            setTextColor(SettingsObsidian.TEXT_MUTED)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        var dlgRef: AlertDialog? = null

        val btnRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }

        val denyBtn = TextView(act).apply {
            text = "Deny"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(SettingsObsidian.TEXT_PRIMARY)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(18), dp(6), dp(18), dp(6))
            contentDescription = "Deny action"
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(0xFF23232A.toInt())
                setStroke(dp(1), SettingsObsidian.CARD_STROKE)
            }
            setOnClickListener {
                dlgRef?.dismiss()
                req.resolve(approved = false, allowSession = false)
            }
        }
        btnRow.addView(denyBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })

        if (!isSensitive) {
            val sessionBtn = TextView(act).apply {
                text = "Allow Session"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(tierColor)
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                contentDescription = "Allow this write action for this session"
                background = GradientDrawable().apply {
                    cornerRadius = dp(24).toFloat()
                    setColor(tierBg)
                    setStroke(dp(1), tierColor)
                }
                setOnClickListener {
                    dlgRef?.dismiss()
                    req.resolve(approved = true, allowSession = true)
                }
            }
            btnRow.addView(sessionBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }

        val approveBtn = TextView(act).apply {
            text = "Approve"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(20), dp(6), dp(20), dp(6))
            contentDescription = "Approve action once"
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(if (isSensitive) SettingsObsidian.CRIMSON else 0xFF1F7A42.toInt())
                setStroke(dp(1), if (isSensitive) SettingsObsidian.CRIMSON_STROKE else 0xFF38E66E.toInt())
            }
            setOnClickListener {
                dlgRef?.dismiss()
                req.resolve(approved = true, allowSession = false)
            }
        }
        btnRow.addView(approveBtn, LinearLayout.LayoutParams(-2, -2))

        box.addView(btnRow, LinearLayout.LayoutParams(-1, -2))

        val dlg = AlertDialog.Builder(act)
            .setView(box)
            .setCancelable(true)
            .setOnCancelListener { req.resolve(approved = false, allowSession = false) }
            .create()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlgRef = dlg
        activeDialog = dlg
        try { dlg.show() } catch (_: Throwable) { req.resolve(approved = false, allowSession = false) }
    }

    private fun notifyPending(appCtx: Context, req: PendingRequest) {
        try {
            val nm = appCtx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Sentinel Approvals", NotificationManager.IMPORTANCE_HIGH)
            )
            val open = Intent(appCtx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(
                appCtx, NOTIF_ID, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = Notification.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle("Sentinel approval needed")
                .setContentText(req.summary.replace("\n", " • ").take(100))
                .setStyle(Notification.BigTextStyle().bigText(req.summary))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_ID, n)
        } catch (_: Throwable) { }
    }

    private fun cancelNotif(appCtx: Context) {
        try {
            appCtx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
        } catch (_: Throwable) { }
    }
}
