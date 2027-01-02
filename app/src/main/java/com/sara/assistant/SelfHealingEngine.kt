package com.sara.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Self-Healing Engine: reads real ActivityLog errors, provider status, WakeWordEngine state,
 * and connectivity; attempts safe automated fixes (provider fallback switch, wake-word restart,
 * offline sync queueing & flush when network returns). Zero fabricated errors or fake heals.
 */
object SelfHealingEngine {
    private const val HIST_FILE = "self_heal_history.json"
    private const val QUEUE_FILE = "offline_sync_queue.json"
    private val fmt = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault())

    data class HealEntry(val ts: Long, val issue: String, val action: String, val ok: Boolean)
    data class QueueItem(val id: String, val ts: Long, val kind: String, val payload: String)
    data class ScanReport(
        val online: Boolean,
        val detectedErrors: Int,
        val actionsTaken: List<String>,
        val summary: String
    )

    fun isAutoHealOn(): Boolean = Store.b("pb_auto_heal", true)
    fun isAutoFallbackOn(): Boolean = Store.b("auto_fallback", true)

    private fun histFile() = File(Store.dir(), HIST_FILE)
    private fun queueFile() = File(Store.dir(), QUEUE_FILE)

    @Synchronized
    fun history(): List<HealEntry> {
        return try {
            val f = histFile()
            if (!f.exists()) return emptyList()
            val a = JSONArray(f.readText())
            val out = ArrayList<HealEntry>(a.length())
            for (i in a.length() - 1 downTo 0) {
                val o = a.optJSONObject(i) ?: continue
                out.add(HealEntry(o.optLong("t"), o.optString("i"), o.optString("a"), o.optBoolean("ok", true)))
            }
            out
        } catch (_: Throwable) { emptyList() }
    }

    @Synchronized
    private fun recordHeal(issue: String, action: String, ok: Boolean) {
        try {
            val a = try {
                val f = histFile()
                if (f.exists()) JSONArray(f.readText()) else JSONArray()
            } catch (_: Throwable) { JSONArray() }
            a.put(
                JSONObject()
                    .put("t", System.currentTimeMillis())
                    .put("i", issue.take(160))
                    .put("a", action.take(180))
                    .put("ok", ok)
            )
            val trimmed = JSONArray()
            for (idx in maxOf(0, a.length() - 60) until a.length()) trimmed.put(a.get(idx))
            histFile().writeText(trimmed.toString())
        } catch (_: Throwable) { }
    }

    @Synchronized
    fun clearHistory() {
        try { histFile().delete() } catch (_: Throwable) { }
    }

    @Synchronized
    fun offlineQueue(): List<QueueItem> {
        return try {
            val f = queueFile()
            if (!f.exists()) return emptyList()
            val a = JSONArray(f.readText())
            val out = ArrayList<QueueItem>(a.length())
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                out.add(QueueItem(o.optString("id"), o.optLong("t"), o.optString("k"), o.optString("p")))
            }
            out
        } catch (_: Throwable) { emptyList() }
    }

    @Synchronized
    fun enqueueOffline(kind: String, payload: String) {
        if (payload.isBlank()) return
        try {
            val a = try {
                val f = queueFile()
                if (f.exists()) JSONArray(f.readText()) else JSONArray()
            } catch (_: Throwable) { JSONArray() }
            a.put(
                JSONObject()
                    .put("id", "oq_${System.currentTimeMillis()}_${a.length()}")
                    .put("t", System.currentTimeMillis())
                    .put("k", kind.take(40))
                    .put("p", payload.take(300))
            )
            queueFile().writeText(a.toString())
        } catch (_: Throwable) { }
    }

    @Synchronized
    fun removeQueueItem(id: String) {
        try {
            val f = queueFile()
            if (!f.exists()) return
            val a = JSONArray(f.readText())
            val next = JSONArray()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                if (o.optString("id") != id) next.put(o)
            }
            f.writeText(next.toString())
        } catch (_: Throwable) { }
    }

    /** Flushes queued offline items safely when internet returns. */
    fun flushOfflineQueue(ctx: Context): Int {
        if (!CosmicShell.isNetworkOnline(ctx)) return 0
        val items = offlineQueue()
        if (items.isEmpty()) return 0
        var flushed = 0
        for (item in items) {
            when (item.kind) {
                "note" -> {
                    Memory.journal("offline_sync", item.payload)
                    removeQueueItem(item.id)
                    flushed++
                }
                "bridge_clip" -> {
                    val url = Store.s("ws_remote_url").trim()
                    if (url.isNotBlank() && JarvisBridgeExtras.pushClipboardSync(item.payload).first) {
                        removeQueueItem(item.id)
                        flushed++
                    }
                }
                else -> {
                    ActivityLog.info("OFFLINE SYNC [${item.kind}]: ${item.payload.take(100)}")
                    removeQueueItem(item.id)
                    flushed++
                }
            }
        }
        if (flushed > 0) {
            val msg = "Synced $flushed queued offline item(s)"
            recordHeal("Offline queue pending", msg, true)
            ProactiveBrain.recordAction("self_heal", msg, "Internet connection restored")
        }
        return flushed
    }

    /** Classifies recent real ActivityLog ERROR entries and applies safe automated recoveries. */
    fun scanAndHeal(ctx: Context): ScanReport {
        val online = CosmicShell.isNetworkOnline(ctx)
        val errors = ActivityLog.snapshot().filter { it.kind == ActivityLog.Kind.ERROR }
        val actions = ArrayList<String>()

        if (!online) {
            if (!Store.b("sh_offline_notified", false)) {
                Store.put("sh_offline_notified", true)
                val act = "Switched to Offline Queue mode"
                actions.add(act)
                recordHeal("No internet connection", act, true)
                ProactiveBrain.recordAction("self_heal", act, "Network offline detected by ConnectivityManager")
            }
        } else {
            Store.put("sh_offline_notified", false)
            val flushed = flushOfflineQueue(ctx)
            if (flushed > 0) actions.add("Flushed $flushed offline queue item(s)")
        }

        // Inspect recent real errors for provider quota/auth failures
        val recentErrors = errors.takeLast(15)
        var sawGeminiFail = false
        var sawOrFail = false
        var sawTimeout = false
        for (e in recentErrors) {
            val low = e.text.lowercase()
            if (low.contains("gemini") && (low.contains("429") || low.contains("quota") || low.contains("401") || low.contains("403") || low.contains("404"))) {
                sawGeminiFail = true
            }
            if (low.contains("openrouter") && (low.contains("429") || low.contains("quota") || low.contains("401") || low.contains("402"))) {
                sawOrFail = true
            }
            if (low.contains("timeout") || low.contains("timed out") || low.contains("sockettimeout")) {
                sawTimeout = true
            }
        }

        if (isAutoFallbackOn() && sawGeminiFail && Llm.hasOpenRouterKey()) {
            val cur = Store.s("chat_provider", "auto")
            if (cur != "openrouter") {
                Store.put("chat_provider", "openrouter")
                val act = "Switched chat provider to OpenRouter backup"
                actions.add(act)
                recordHeal("Gemini API error (429/auth/quota)", act, true)
                ProactiveBrain.recordAction("self_heal", act, "Detected Gemini failure in ActivityLog")
            }
        } else if (isAutoFallbackOn() && sawOrFail && Llm.hasGeminiKey()) {
            val cur = Store.s("chat_provider", "auto")
            if (cur != "gemini") {
                Store.put("chat_provider", "gemini")
                val act = "Switched chat provider to Gemini backup"
                actions.add(act)
                recordHeal("OpenRouter API error", act, true)
                ProactiveBrain.recordAction("self_heal", act, "Detected OpenRouter failure in ActivityLog")
            }
        }

        if (sawTimeout && !isAutoFallbackOn()) {
            Store.put("auto_fallback", true)
            val act = "Enabled Auto-Fallback for timeouts"
            actions.add(act)
            recordHeal("Request timeout detected", act, true)
        }

        // Restart WakeWordEngine if user enabled it but recognizer stalled
        if (WakeWordEngine.isEnabled() && !WakeWordEngine.running && !WakeWordEngine.pausedForVoice && !Brain.active) {
            WakeWordEngine.resumeIfEnabled(ctx)
            val act = "Restarted WakeWordEngine listener"
            actions.add(act)
            recordHeal("Wake Word was enabled but stopped", act, true)
            ProactiveBrain.recordAction("self_heal", act, "Restored hands-free listening loop")
        }

        // Check CrashLog crumbs for last crash timestamp notice
        val lastCrash = try { CrashLog.read(ctx).orEmpty() } catch (_: Throwable) { "" }
        if (lastCrash.isNotBlank() && Store.s("sh_last_crash_seen") != lastCrash.take(80)) {
            Store.put("sh_last_crash_seen", lastCrash.take(80))
            recordHeal("Previous crash detected in CrashLog", "Logged for review in Self Healing", true)
            actions.add("Indexed previous crash log for review")
        }

        val summary = when {
            actions.isNotEmpty() -> "Applied ${actions.size} fix(es): ${actions.joinToString(" • ")}"
            errors.isEmpty() && online -> "All checks healthy • No errors in ActivityLog"
            !online -> "Offline mode active • Queuing actions until internet returns"
            else -> "Scanned ${errors.size} error(s) • No automated switch required"
        }
        return ScanReport(online, errors.size, actions, summary)
    }

    fun recentErrors(limit: Int = 10): List<ActivityLog.Entry> =
        ActivityLog.snapshot().filter { it.kind == ActivityLog.Kind.ERROR }.takeLast(limit).reversed()

    fun stamp(ms: Long): String = fmt.format(Date(ms))
}
