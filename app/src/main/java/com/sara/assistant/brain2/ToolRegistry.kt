package com.sara.assistant.brain2

import android.content.Context
import com.sara.assistant.Actions
import com.sara.assistant.SaraAccessibilityService
import com.sara.assistant.Termux
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Central Tool Registry & Schema Foundation for AIRA Brain 2.0.
 *
 * Single source of truth for tool metadata, validation, availability, risk level,
 * and extensible registration. Execution delegates directly to Actions.run() so
 * Privacy.guard() and Sentinel.check() remain strictly enforced with zero duplication.
 */
object ToolRegistry {

    private val registry = LinkedHashMap<String, ToolSpec>()

    init {
        registerCoreTools()
    }

    @Synchronized fun register(spec: ToolSpec) {
        registry[spec.name] = spec
    }

    /** Registers a tool only if absent; returns false on duplicate name. */
    @Synchronized fun registerIfAbsent(spec: ToolSpec): Boolean {
        if (registry.containsKey(spec.name)) return false
        registry[spec.name] = spec
        return true
    }

    @Synchronized fun get(name: String): ToolSpec? = registry[name]

    @Synchronized fun all(): List<ToolSpec> = registry.values.toList()

    @Synchronized fun available(): List<ToolSpec> = registry.values.filter {
        try { it.availableCheck() } catch (_: Throwable) { false }
    }

    /** Validates tool existence and required parameter presence before execution. */
    fun validate(name: String, args: JSONObject): String? {
        val spec = get(name) ?: return "Unknown tool: '$name'"
        val isAvail = try { spec.availableCheck() } catch (_: Throwable) { false }
        if (!isAvail) return "Tool '$name' is currently unavailable"
        for (p in spec.params) {
            if (p.required) {
                val present = args.has(p.name) && args.optString(p.name).isNotBlank()
                if (!present && args.opt(p.name) == null) {
                    return "Missing required parameter '${p.name}' for tool '$name'"
                }
            }
        }
        return null
    }

    /** Compact schema list for LLM system prompts (zero duplication). */
    fun promptSummary(maxChars: Int = 2200): String {
        val sb = StringBuilder()
        for (spec in available()) {
            val ps = spec.params.joinToString(", ") {
                it.name + (if (it.required) "" else "?") + ":" + it.type.lowercase()
            }
            val line = "- ${spec.name}($ps) [${spec.risk.label}]: ${spec.description}\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        return sb.toString().trim()
    }

    /** Executes a registered tool synchronously via Actions.run() (worker thread only). */
    fun execute(ctx: Context, name: String, args: JSONObject, timeoutSec: Long = 90): ToolResult {
        val t0 = System.currentTimeMillis()
        validate(name, args)?.let { err ->
            return ToolResult(toolName = name, ok = false, output = "", error = err, verified = false, durationMs = 0L)
        }
        val latch = CountDownLatch(1)
        val out = arrayOf("")
        try {
            Actions.run(ctx, name, args) { res ->
                out[0] = res
                latch.countDown()
            }
        } catch (e: Throwable) {
            return ToolResult(
                toolName = name,
                ok = false,
                output = "",
                error = e.message ?: e.javaClass.simpleName,
                verified = false,
                durationMs = System.currentTimeMillis() - t0
            )
        }
        if (!latch.await(timeoutSec, TimeUnit.SECONDS)) {
            return ToolResult(
                toolName = name,
                ok = false,
                output = "",
                error = "Tool timeout after ${timeoutSec}s",
                verified = false,
                durationMs = System.currentTimeMillis() - t0
            )
        }
        val text = out[0].trim()
        val blocked = text.contains("block kar diya", true) ||
            text.contains("Denied by user", true) ||
            text.contains("Privacy Lock", true) ||
            text.contains("approval timed out", true)
        val failed = blocked ||
            text.startsWith("error", true) ||
            text.startsWith("NAHI hua", true) ||
            text.equals("failed", true) ||
            text.equals("unknown function", true)
        val result = ToolResult(
            toolName = name,
            ok = !failed,
            output = text,
            error = if (failed) text.take(240) else "",
            verified = !failed && text.isNotBlank(),
            blocked = blocked,
            durationMs = System.currentTimeMillis() - t0
        )
        try { AiraSelfAwareness.recordToolOutcome(name, result.ok, result.error) } catch (_: Throwable) { }
        return result
    }

    private fun registerCoreTools() {
        val accAvail = { SaraAccessibilityService.inst != null }
        val termuxAvail = { true } // Permission checked inside Termux.request()

        register(ToolSpec("device_status", "Battery, Wi-Fi, RAM, volume & DND snapshot", "system", ToolRisk.LOW))
        register(ToolSpec("open_app", "Open an installed Android app by name", "phone", ToolRisk.MEDIUM, listOf(ToolParam("name", "STRING"))))
        register(ToolSpec("web_search", "Search web/news/youtube/wikipedia in ULTRON Browser", "browser", ToolRisk.LOW, listOf(ToolParam("query", "STRING"), ToolParam("site", "STRING", false))))
        register(ToolSpec("browser_open", "Open URL in ULTRON Browser", "browser", ToolRisk.LOW, listOf(ToolParam("url", "STRING"))))
        register(ToolSpec("browser_read", "Read visible text of ULTRON Browser page", "browser", ToolRisk.LOW))
        register(ToolSpec("set_alarm", "Set device alarm (24h hour)", "utility", ToolRisk.MEDIUM, listOf(ToolParam("hour", "INTEGER"), ToolParam("minute", "INTEGER"), ToolParam("label", "STRING", false))))
        register(ToolSpec("set_timer", "Start countdown timer in seconds", "utility", ToolRisk.MEDIUM, listOf(ToolParam("seconds", "INTEGER"), ToolParam("label", "STRING", false))))
        register(ToolSpec("add_reminder", "Save local reminder after X minutes", "utility", ToolRisk.MEDIUM, listOf(ToolParam("title", "STRING"), ToolParam("minutes", "INTEGER"))))
        register(ToolSpec("list_reminders", "List pending saved reminders", "utility", ToolRisk.LOW))
        register(ToolSpec("set_volume", "Set volume percent (0-100)", "system", ToolRisk.MEDIUM, listOf(ToolParam("percent", "INTEGER"), ToolParam("stream", "STRING", false))))
        register(ToolSpec("media_control", "Control media: play_pause, next, previous, stop", "system", ToolRisk.MEDIUM, listOf(ToolParam("action", "STRING"))))
        register(ToolSpec("toggle_dnd", "Toggle Do Not Disturb on/off", "system", ToolRisk.MEDIUM, listOf(ToolParam("on", "BOOLEAN"))))
        register(ToolSpec("torch", "Turn flashlight on/off", "system", ToolRisk.MEDIUM, listOf(ToolParam("on", "BOOLEAN")), requiredPermission = "CAMERA"))
        register(ToolSpec("open_settings_panel", "Open system settings panel", "system", ToolRisk.LOW, listOf(ToolParam("panel", "STRING"))))
        register(ToolSpec("translate_text", "Translate text to another language", "ai", ToolRisk.LOW, listOf(ToolParam("text", "STRING"), ToolParam("target_lang", "STRING"))))
        register(ToolSpec("read_clipboard", "Read or process clipboard text", "utility", ToolRisk.LOW, listOf(ToolParam("mode", "STRING", false))))
        register(ToolSpec("search_contacts", "Search device contacts", "comms", ToolRisk.LOW, listOf(ToolParam("query", "STRING")), requiredPermission = "READ_CONTACTS"))
        register(ToolSpec("call_contact", "Open dialer for contact/number", "comms", ToolRisk.HIGH, listOf(ToolParam("target", "STRING"))))
        register(ToolSpec("sms_draft", "Draft SMS to contact/number", "comms", ToolRisk.HIGH, listOf(ToolParam("target", "STRING"), ToolParam("message", "STRING"))))
        register(ToolSpec("whatsapp_message", "Prepare/send WhatsApp message", "comms", ToolRisk.HIGH, listOf(ToolParam("phone", "STRING"), ToolParam("text", "STRING"), ToolParam("send", "BOOLEAN", false))))
        register(ToolSpec("whatsapp_read", "Read recent visible WhatsApp messages", "comms", ToolRisk.LOW, listOf(ToolParam("contact", "STRING"))))
        register(ToolSpec("add_expense", "Log a personal expense", "tracker", ToolRisk.MEDIUM, listOf(ToolParam("amount", "NUMBER"), ToolParam("category", "STRING", false), ToolParam("note", "STRING", false))))
        register(ToolSpec("expense_summary", "Show today/monthly expense summary", "tracker", ToolRisk.LOW))
        register(ToolSpec("add_habit", "Add a daily habit", "tracker", ToolRisk.MEDIUM, listOf(ToolParam("name", "STRING"))))
        register(ToolSpec("complete_habit", "Mark habit complete for today", "tracker", ToolRisk.MEDIUM, listOf(ToolParam("name", "STRING"))))
        register(ToolSpec("habits_summary", "Show habits and streaks", "tracker", ToolRisk.LOW))
        register(ToolSpec("list_routines", "List saved smart routines", "automation", ToolRisk.LOW))
        register(ToolSpec("run_routine", "Run a saved routine by name", "automation", ToolRisk.MEDIUM, listOf(ToolParam("name", "STRING"))))
        register(ToolSpec("remember", "Save a lasting non-sensitive fact", "memory", ToolRisk.MEDIUM, listOf(ToolParam("fact", "STRING"))))
        register(ToolSpec("forget", "Delete matching saved memories", "memory", ToolRisk.MEDIUM, listOf(ToolParam("text", "STRING"))))
        register(ToolSpec("recall", "Search past chats, facts & journal", "memory", ToolRisk.LOW, listOf(ToolParam("query", "STRING"))))
        register(ToolSpec("note_to_self", "Save lesson/decision/idea in diary", "memory", ToolRisk.MEDIUM, listOf(ToolParam("text", "STRING"), ToolParam("kind", "STRING", false))))
        register(ToolSpec("my_notes", "Read diary notes", "memory", ToolRisk.LOW, listOf(ToolParam("query", "STRING", false))))
        register(ToolSpec("my_projects", "List built projects in ULTRON", "projects", ToolRisk.LOW))
        register(ToolSpec("read_screen", "Inspect current screen items", "accessibility", ToolRisk.LOW, availableCheck = accAvail))
        register(ToolSpec("click_text", "Tap item by visible text", "accessibility", ToolRisk.MEDIUM, listOf(ToolParam("text", "STRING")), availableCheck = accAvail))
        register(ToolSpec("type_text", "Type text into focused field", "accessibility", ToolRisk.MEDIUM, listOf(ToolParam("text", "STRING"), ToolParam("submit", "BOOLEAN", false)), availableCheck = accAvail))
        register(ToolSpec("scroll", "Scroll screen up/down", "accessibility", ToolRisk.LOW, listOf(ToolParam("direction", "STRING")), availableCheck = accAvail))
        register(ToolSpec("create_website", "Build single-file responsive site", "coding", ToolRisk.MEDIUM, listOf(ToolParam("name", "STRING"), ToolParam("html", "STRING"))))
        register(ToolSpec("build_project", "Start full Code Studio build", "coding", ToolRisk.MEDIUM, listOf(ToolParam("goal", "STRING"), ToolParam("name", "STRING", false), ToolParam("stack", "STRING", false))))
        register(ToolSpec("run_task", "Start multi-step background phone task", "automation", ToolRisk.HIGH, listOf(ToolParam("goal", "STRING"))))
        register(ToolSpec("task_status", "Show progress of running phone task", "automation", ToolRisk.LOW))
        register(ToolSpec("ask_document", "Ask question about saved document", "workspace", ToolRisk.LOW, listOf(ToolParam("question", "STRING"), ToolParam("name", "STRING", false))))
        register(ToolSpec("termux_run", "Run Termux shell command (approved)", "developer", ToolRisk.HIGH, listOf(ToolParam("command", "STRING")), availableCheck = termuxAvail))

        // PART 02 — Self-Awareness & Diagnostics
        registerIfAbsent(ToolSpec("aira_system_report", "Full live health, permission & capability report", "diagnostics", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("aira_capability_report", "Live capability availability & limitations", "diagnostics", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("aira_health_report", "Heap, RAM, engine, orchestrator & Sentinel health", "diagnostics", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("aira_permission_report", "Live Android permissions & Accessibility status", "diagnostics", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("aira_recent_errors", "Recent actual tool errors from ActivityLog", "diagnostics", ToolRisk.LOW))

        // PART 02 — Device & App Intelligence
        registerIfAbsent(ToolSpec("device_info", "Manufacturer, model, Android version, RAM & storage", "device", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("battery_status", "Battery percentage and charging state", "device", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("storage_status", "Free and total internal storage", "device", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("memory_status", "Free/total RAM and low-memory pressure", "device", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("network_status", "Wi-Fi / Mobile Data / Offline state", "device", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("app_list", "List launcher-visible installed apps", "apps", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("app_search", "Search installed visible apps by name/pkg", "apps", ToolRisk.LOW, listOf(ToolParam("query", "STRING"))))
        registerIfAbsent(ToolSpec("app_status", "Check foreground app and install match", "apps", ToolRisk.LOW, listOf(ToolParam("name", "STRING", false))))
        registerIfAbsent(ToolSpec("return_to_ultron", "Bring ULTRON dashboard back to foreground", "apps", ToolRisk.LOW))

        // PART 02 — Screen Understanding & Verification
        registerIfAbsent(ToolSpec("screen_inspect", "Structured screen hierarchy, buttons & inputs", "screen", ToolRisk.LOW, availableCheck = accAvail))
        registerIfAbsent(ToolSpec("screen_find_element", "Locate visible element by text/label", "screen", ToolRisk.LOW, listOf(ToolParam("query", "STRING")), availableCheck = accAvail))
        registerIfAbsent(ToolSpec("screen_verify", "Compare current screen against previous snapshot", "screen", ToolRisk.LOW, availableCheck = accAvail))
        registerIfAbsent(ToolSpec("phone_permission_status", "Check granted vs missing Android permissions", "system", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("accessibility_status", "Check if Accessibility service is connected", "system", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("notification_status", "Check Notification Listener status", "system", ToolRisk.LOW))

        // PART 02 — Autonomous Task Checkpoints
        registerIfAbsent(ToolSpec("agent_task_status", "Show AIRA Brain 2.0 orchestrator & checkpoint status", "tasks", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("agent_task_pause", "Pause active AIRA orchestrator task", "tasks", ToolRisk.MEDIUM))
        registerIfAbsent(ToolSpec("agent_task_resume", "Resume paused AIRA orchestrator checkpoint", "tasks", ToolRisk.MEDIUM))
        registerIfAbsent(ToolSpec("agent_task_stop", "Stop active AIRA orchestrator task safely", "tasks", ToolRisk.MEDIUM))

        // PART 03 — Advanced Web Research Engine (Gemini Google Search Grounding)
        registerIfAbsent(ToolSpec("research_search", "Live web research via Gemini Google Search Grounding", "research", ToolRisk.LOW, listOf(ToolParam("query", "STRING"))))
        registerIfAbsent(ToolSpec("research_deep", "Deep multi-query web research with citations", "research", ToolRisk.LOW, listOf(ToolParam("query", "STRING"), ToolParam("depth", "STRING", false))))
        registerIfAbsent(ToolSpec("research_status", "Check web research provider & saved reports status", "research", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("research_report", "Show latest verified research report & citations", "research", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("research_sources", "List sources from latest web research result", "research", ToolRisk.LOW))

        // PART 03 — AIRA Workstation (Local + Remote Cloud Playwright)
        registerIfAbsent(ToolSpec("workstation_status", "Show Local & Remote Cloud Workstation status", "workstation", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("workstation_start", "Start Local or Remote Cloud workstation session", "workstation", ToolRisk.MEDIUM, listOf(ToolParam("prefer_remote", "BOOLEAN", false))))
        registerIfAbsent(ToolSpec("workstation_stop", "Stop active workstation session safely", "workstation", ToolRisk.MEDIUM))
        registerIfAbsent(ToolSpec("workstation_screenshot", "Capture screen snapshot from active workstation", "workstation", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("workstation_open_url", "Open URL safely in active workstation", "workstation", ToolRisk.MEDIUM, listOf(ToolParam("url", "STRING"))))
        registerIfAbsent(ToolSpec("workstation_task_pause", "Pause active workstation session", "workstation", ToolRisk.MEDIUM))
        registerIfAbsent(ToolSpec("workstation_task_resume", "Resume paused workstation session", "workstation", ToolRisk.MEDIUM))

        // PART 03 — Unified Connectors & Social Media Accounts
        registerIfAbsent(ToolSpec("connectors_status", "Status of Google, YouTube, Meta, TikTok, Cloud & Research", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("google_connect_status", "Check Google OAuth configuration & granted scopes", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("google_account_info", "Fetch verified Google account identity", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("google_drive_search", "Search Google Drive file metadata (read-only)", "connectors", ToolRisk.LOW, listOf(ToolParam("query", "STRING"))))
        registerIfAbsent(ToolSpec("google_calendar_list", "List upcoming Google Calendar events (read-only)", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("youtube_channel_info", "Fetch connected YouTube channel & statistics", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("youtube_video_list", "List videos from connected YouTube channel", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("youtube_analytics", "Fetch YouTube Analytics report (48-72h delay)", "connectors", ToolRisk.LOW, listOf(ToolParam("start_date", "STRING", false), ToolParam("end_date", "STRING", false))))
        registerIfAbsent(ToolSpec("youtube_comment_list", "List recent comments on a YouTube video", "connectors", ToolRisk.LOW, listOf(ToolParam("video_id", "STRING"))))
        registerIfAbsent(ToolSpec("facebook_pages_list", "List managed Facebook Pages via Meta Graph API", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("facebook_page_info", "Show selected Facebook Page metrics", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("facebook_publish", "Publish post to selected Facebook Page (approval required)", "connectors", ToolRisk.HIGH, listOf(ToolParam("message", "STRING"))))
        registerIfAbsent(ToolSpec("facebook_insights", "Fetch selected Facebook Page insights", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("instagram_account_info", "Fetch connected Instagram Professional account info", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("instagram_media_list", "List recent Instagram Professional media posts", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("instagram_publish", "Create Instagram image container (approval required)", "connectors", ToolRisk.HIGH, listOf(ToolParam("image_url", "STRING"), ToolParam("caption", "STRING", false))))
        registerIfAbsent(ToolSpec("instagram_insights", "Check Instagram insights scope/review status", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("tiktok_account_info", "Fetch TikTok creator info & audit status", "connectors", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("tiktok_upload_draft", "Prepare TikTok draft upload (approval required)", "connectors", ToolRisk.HIGH, listOf(ToolParam("title", "STRING"))))
        registerIfAbsent(ToolSpec("tiktok_publish_status", "Fetch TikTok publish status by publish_id", "connectors", ToolRisk.LOW, listOf(ToolParam("publish_id", "STRING"))))
        registerIfAbsent(ToolSpec("social_prepare_plan", "Prepare independent multi-platform publish plan", "connectors", ToolRisk.LOW, listOf(ToolParam("title", "STRING"), ToolParam("description", "STRING", false), ToolParam("hashtags", "STRING", false), ToolParam("media_path", "STRING", false))))

        // Phase 1 Cloud Backend — Optional Google Cloud Run client tools (OFF by default)
        registerIfAbsent(ToolSpec("cloud_health", "Check AIRA Google Cloud Backend health and readiness", "cloud", ToolRisk.LOW))
        registerIfAbsent(ToolSpec("cloud_task_create", "Create an async AIRA Cloud Task (approval required)", "cloud", ToolRisk.HIGH, listOf(ToolParam("kind", "STRING"), ToolParam("payload", "STRING", false), ToolParam("idempotency_key", "STRING", false))))
        registerIfAbsent(ToolSpec("cloud_task_status", "Fetch status of an AIRA Cloud Task by ID", "cloud", ToolRisk.LOW, listOf(ToolParam("task_id", "STRING"))))
        registerIfAbsent(ToolSpec("cloud_task_cancel", "Cancel a queued AIRA Cloud Task by ID", "cloud", ToolRisk.MEDIUM, listOf(ToolParam("task_id", "STRING"))))
    }

    /** Convenience check exposing whether Termux bridge is available. */
    fun isTermuxReady(ctx: Context): Boolean = try { Termux.permitted(ctx) } catch (_: Throwable) { false }
}
