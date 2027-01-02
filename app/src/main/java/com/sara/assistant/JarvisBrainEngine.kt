package com.sara.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Proactive Brain + Focus Awareness Engine:
 * - Autonomous battery saver check (safe notification + optional animation eco-mode)
 * - Important incoming notification alerts (queued when user is busy/watching video!)
 * - Due reminder alerts (checks Reminders.list() and fires once per reminder ID)
 * - Morning briefing (time, battery/network, reminders, expenses, notifications)
 * - Real foreground-app Focus detection (YouTube/TikTok/Netflix/calls/etc.)
 * - Structured "When / What / Why" autonomous action log (jarvis_auto_log.json)
 */
object ProactiveBrain {
    private const val CHANNEL_ID = "ultron_proactive"
    private const val LOG_FILE = "jarvis_auto_log.json"
    private const val QUEUE_FILE = "focus_alert_queue.json"
    private const val TICK_MS = 60_000L

    private val defaultBusyApps = listOf(
        "youtube", "tiktok", "netflix", "mxtech", "vlc", "primevideo",
        "hotstar", "twitch", "zoom", "meetings", "teams", "spotify",
        "incallui", "telecom", "call"
    )

    private val handler = Handler(Looper.getMainLooper())
    private var appCtx: Context? = null
    @Volatile var running = false
        private set
    @Volatile var currentForegroundPkg = ""
        private set
    @Volatile var userBusy = false
        private set
    @Volatile var busyReason = ""
        private set

    private val stampFmt = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault())
    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    data class AutoLogEntry(val ts: Long, val kind: String, val what: String, val why: String)
    data class QueuedAlert(val ts: Long, val title: String, val body: String, val source: String)

    // Individual toggle getters (all persisted in Store)
    fun masterOn(): Boolean = Store.b("pb_master", true)
    fun batteryAutoOn(): Boolean = Store.b("pb_battery", true)
    fun batteryThreshold(): Int = Store.i("pb_battery_thresh", 20).coerceIn(10, 45)
    fun batteryEcoOn(): Boolean = Store.b("pb_battery_eco", true)
    fun notifAutoOn(): Boolean = Store.b("pb_notif", true)
    fun remindersAutoOn(): Boolean = Store.b("pb_reminders", true)
    fun morningBriefingOn(): Boolean = Store.b("pb_morning", true)
    fun morningHour(): Int = Store.i("pb_morning_hour", 8).coerceIn(5, 11)
    fun focusQuietOn(): Boolean = Store.b("pb_focus_quiet", true)

    fun busyKeywords(): List<String> {
        val raw = Store.s("pb_busy_apps", defaultBusyApps.joinToString(","))
        return raw.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }

    fun setBusyKeywords(items: List<String>) {
        Store.put("pb_busy_apps", items.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().joinToString(","))
    }

    fun addBusyKeyword(word: String) {
        val clean = word.trim().lowercase()
        if (clean.isBlank()) return
        setBusyKeywords(busyKeywords() + clean)
    }

    fun removeBusyKeyword(word: String) {
        val clean = word.trim().lowercase()
        setBusyKeywords(busyKeywords().filterNot { it == clean })
    }

    private fun logFile() = File(Store.dir(), LOG_FILE)
    private fun queueFile() = File(Store.dir(), QUEUE_FILE)

    private val tickRunnable = object : Runnable {
        override fun run() {
            val ctx = appCtx ?: return
            if (running) {
                try { runCycle(ctx, manual = false) } catch (_: Throwable) { }
                handler.postDelayed(this, TICK_MS)
            }
        }
    }

    fun start(ctx: Context) {
        appCtx = ctx.applicationContext
        if (running) return
        running = true
        ensureChannel(appCtx!!)
        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, 4_000L)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tickRunnable)
    }

    fun runCycle(ctx: Context, manual: Boolean = false): String {
        if (!masterOn() && !manual) return "Proactive Brain is paused"
        if (Privacy.locked()) return "Privacy Lock is ON — autonomous checks paused"
        val notes = ArrayList<String>()

        if (batteryAutoOn() || manual) {
            checkBattery(ctx, force = manual)?.let { notes.add(it) }
        }
        if (remindersAutoOn() || manual) {
            checkReminders(ctx)?.let { notes.add(it) }
        }
        if (morningBriefingOn()) {
            maybeRunMorningBriefing(ctx)?.let { notes.add(it) }
        }
        if (SelfHealingEngine.isAutoHealOn()) {
            val report = SelfHealingEngine.scanAndHeal(ctx)
            if (report.actionsTaken.isNotEmpty()) notes.add(report.summary)
        }
        return if (notes.isEmpty()) "All proactive checks calm • Battery ${CosmicShell.readBatteryPct(ctx)}%" else notes.joinToString("\n")
    }

    private fun checkBattery(ctx: Context, force: Boolean): String? {
        val pct = CosmicShell.readBatteryPct(ctx)
        val thresh = batteryThreshold()
        val lastAt = Store.s("pb_bat_last_ms").toLongOrNull() ?: 0L
        val cooldownOk = force || (System.currentTimeMillis() - lastAt > 45 * 60_000L)
        if (pct <= thresh && cooldownOk) {
            Store.put("pb_bat_last_ms", System.currentTimeMillis().toString())
            val ecoAction = if (batteryEcoOn()) {
                Store.put("anim", false)
                "paused heavy HUD animations"
            } else "suggested Battery Saver"
            val what = "Battery low ($pct%) — $ecoAction"
            val why = "Battery fell at or below your ${thresh}% threshold"
            recordAction("battery", what, why)
            val batIntent = try { Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS) } catch (_: Throwable) { null }
            deliverOrQueue(ctx, "Battery Saver Recommended ($pct%)", "Tap to enable Android Battery Saver. ULTRON $ecoAction.", "battery", batIntent)
            return what
        }
        return null
    }

    private fun checkReminders(ctx: Context): String? {
        val now = System.currentTimeMillis()
        val seenRaw = Store.s("pb_reminded_ids")
        val seen = seenRaw.split(",").filter { it.isNotBlank() }.toMutableSet()
        var triggered: String? = null
        for (item in Reminders.list()) {
            if (item.done) continue
            val delta = now - item.atMs
            if (delta in 0L..(10 * 60_000L) && item.id.toString() !in seen) {
                seen.add(item.id.toString())
                val what = "Reminder due: ${item.title}"
                val why = "Scheduled time reached in Reminders"
                recordAction("reminder", what, why)
                deliverOrQueue(ctx, "Reminder: ${item.title}", "Scheduled task is due now.", "reminder", null)
                triggered = what
            }
        }
        if (triggered != null) {
            Store.put("pb_reminded_ids", seen.toList().takeLast(60).joinToString(","))
        }
        return triggered
    }

    private fun maybeRunMorningBriefing(ctx: Context): String? {
        val cal = Calendar.getInstance()
        val today = dayFmt.format(cal.time)
        if (Store.s("pb_last_briefing_day") == today) return null
        val targetH = morningHour()
        if (cal.get(Calendar.HOUR_OF_DAY) < targetH) return null
        return runMorningBriefing(ctx, force = false)
    }

    fun runMorningBriefing(ctx: Context, force: Boolean = true): String {
        val today = dayFmt.format(Date())
        Store.put("pb_last_briefing_day", today)
        val battery = CosmicShell.readBatteryPct(ctx)
        val online = if (CosmicShell.isNetworkOnline(ctx)) "Online" else "Offline"
        val timeStr = SimpleDateFormat("EEE, dd MMM • hh:mm a", Locale.getDefault()).format(Date())
        val remSummary = try { Reminders.todaySummary().take(180) } catch (_: Throwable) { "No reminders" }
        val expSummary = try { Tracker.expenseSummary().take(120) } catch (_: Throwable) { "" }
        val wakeInfo = LearningMemory.learnedWakeHour()?.let { "Typical wake: ${LearningMemory.formatHour(it)}" } ?: ""
        val notifSnap = if (SaraNotificationListener.connected && Store.b("msgread", false)) {
            SaraNotificationListener.snapshot().take(140)
        } else "Notification access not active"

        val report = buildString {
            append("Morning Briefing • $timeStr\n")
            append("System: $online • Battery $battery%")
            if (wakeInfo.isNotBlank()) append(" • $wakeInfo")
            append("\nTasks: $remSummary")
            if (expSummary.isNotBlank()) append("\nExpenses: $expSummary")
            append("\nMessages: $notifSnap")
        }
        Store.put("pb_last_briefing", report)
        recordAction("briefing", "Delivered morning briefing", if (force) "Manual briefing requested" else "Daily schedule (${morningHour()}:00)")
        deliverOrQueue(ctx, "Morning Briefing Ready", "Battery $battery% • $online • Tap to view today's tasks & messages.", "briefing", null)
        return report
    }

    /** Hook called from SaraNotificationListener on incoming real messages. */
    fun onNotificationPosted(ctx: Context, pkg: String, title: String, text: String) {
        if (!masterOn() || !notifAutoOn() || Privacy.locked()) return
        if (pkg == ctx.packageName || Privacy.blocked(pkg)) return
        if (title.isBlank() || text.isBlank()) return
        val low = text.lowercase()
        if (low.contains("checking for new") || low.contains("syncing") || low.contains("backup in progress")) return

        val important = pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b" ||
            pkg.contains("messaging") || pkg.contains("mms") || pkg.contains("sms") ||
            pkg.contains("gm") || pkg.contains("mail") || pkg.contains("telegram") ||
            low.contains("urgent") || low.contains("otp") || low.contains("call")
        if (!important) return

        // Optional PC notification mirror if user enabled it
        if (JarvisBridgeExtras.isNotifMirrorOn()) {
            JarvisBridgeExtras.mirrorNotificationAsync(title, text)
        }

        val short = "${title.take(40)}: ${text.take(90)}"
        if (isBusyNow()) {
            enqueueAlert(title.take(40), text.take(120), "message")
            recordAction("focus_queue", "Queued message alert from ${title.take(28)}", "User busy ($busyReason)")
        } else {
            recordAction("notification", "Important message flagged: ${title.take(28)}", "Matched priority app ($pkg)")
            ActivityLog.info("JARVIS ALERT: $short")
        }
    }

    /** Hook called from SaraAccessibilityService when foreground app changes. */
    fun onForegroundAppChanged(ctx: Context, pkg: String) {
        if (pkg.isBlank() || pkg == currentForegroundPkg) return
        val prevBusy = userBusy
        val prevReason = busyReason
        currentForegroundPkg = pkg
        if (Privacy.locked()) return

        // Feed real foreground app switch into LearningMemory
        LearningMemory.recordAppUsage(pkg)

        if (!focusQuietOn()) {
            userBusy = false
            busyReason = ""
            return
        }
        val low = pkg.lowercase()
        val matched = busyKeywords().firstOrNull { low.contains(it) }
        userBusy = matched != null
        busyReason = matched?.let { "Using $it" } ?: ""

        // Flush queued alerts nicely when user exits video/busy app!
        if (prevBusy && !userBusy && queuedAlerts().isNotEmpty()) {
            val pending = queuedAlerts()
            recordAction("focus_report", "Reported ${pending.size} queued alert(s)", "Left busy app ($prevReason)")
            val preview = pending.take(3).joinToString(" • ") { it.title }
            postNotification(ctx, "${pending.size} Alert(s) While Busy", preview, null)
        }
    }

    fun isBusyNow(): Boolean = focusQuietOn() && (userBusy || Brain.active)

    @Synchronized
    fun queuedAlerts(): List<QueuedAlert> {
        return try {
            val f = queueFile()
            if (!f.exists()) return emptyList()
            val a = JSONArray(f.readText())
            val out = ArrayList<QueuedAlert>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                out.add(QueuedAlert(o.optLong("t"), o.optString("title"), o.optString("body"), o.optString("src")))
            }
            out.reversed()
        } catch (_: Throwable) { emptyList() }
    }

    @Synchronized
    private fun enqueueAlert(title: String, body: String, source: String) {
        try {
            val a = try {
                val f = queueFile()
                if (f.exists()) JSONArray(f.readText()) else JSONArray()
            } catch (_: Throwable) { JSONArray() }
            a.put(JSONObject().put("t", System.currentTimeMillis()).put("title", title).put("body", body).put("src", source))
            val trimmed = JSONArray()
            for (i in maxOf(0, a.length() - 30) until a.length()) trimmed.put(a.get(i))
            queueFile().writeText(trimmed.toString())
        } catch (_: Throwable) { }
    }

    @Synchronized
    fun clearQueuedAlerts() {
        try { queueFile().delete() } catch (_: Throwable) { }
    }

    private fun deliverOrQueue(ctx: Context, title: String, body: String, src: String, tapIntent: Intent?) {
        if (isBusyNow()) {
            enqueueAlert(title, body, src)
        } else {
            postNotification(ctx, title, body, tapIntent)
        }
    }

    private fun ensureChannel(ctx: Context) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "ULTRON Proactive Brain", NotificationManager.IMPORTANCE_DEFAULT)
            )
        } catch (_: Throwable) { }
    }

    private fun postNotification(ctx: Context, title: String, body: String, customIntent: Intent?) {
        try {
            ensureChannel(ctx)
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            val launch = (customIntent ?: Intent(ctx, MainActivity::class.java)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pi = PendingIntent.getActivity(
                ctx,
                (System.currentTimeMillis() and 0x7FFF).toInt(),
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = Notification.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(((title.hashCode() and 0x3FFF) + 8100), n)
        } catch (_: Throwable) { }
    }

    @Synchronized
    fun recordAction(kind: String, what: String, why: String) {
        try {
            val a = try {
                val f = logFile()
                if (f.exists()) JSONArray(f.readText()) else JSONArray()
            } catch (_: Throwable) { JSONArray() }
            a.put(
                JSONObject()
                    .put("t", System.currentTimeMillis())
                    .put("k", kind.take(32))
                    .put("w", what.take(180))
                    .put("y", why.take(160))
            )
            val trimmed = JSONArray()
            for (i in maxOf(0, a.length() - 80) until a.length()) trimmed.put(a.get(i))
            logFile().writeText(trimmed.toString())
        } catch (_: Throwable) { }
        Privacy.log("jarvis_$kind", "$what — $why")
        ActivityLog.info("JARVIS [$kind]: $what | why: $why")
    }

    @Synchronized
    fun actionLog(): List<AutoLogEntry> {
        return try {
            val f = logFile()
            if (!f.exists()) return emptyList()
            val a = JSONArray(f.readText())
            val out = ArrayList<AutoLogEntry>(a.length())
            for (i in a.length() - 1 downTo 0) {
                val o = a.optJSONObject(i) ?: continue
                out.add(AutoLogEntry(o.optLong("t"), o.optString("k"), o.optString("w"), o.optString("y")))
            }
            out
        } catch (_: Throwable) { emptyList() }
    }

    @Synchronized
    fun clearActionLog() {
        try { logFile().delete() } catch (_: Throwable) { }
    }

    fun stamp(ms: Long): String = stampFmt.format(Date(ms))
}
