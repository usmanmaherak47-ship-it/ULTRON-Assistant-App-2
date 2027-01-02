package com.sara.assistant.brain2

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.sara.assistant.ActivityLog
import com.sara.assistant.Llm
import com.sara.assistant.Privacy
import com.sara.assistant.SaraAccessibilityService
import com.sara.assistant.SaraNotificationListener
import com.sara.assistant.Sentinel
import com.sara.assistant.Store
import com.sara.assistant.Tasks
import com.sara.assistant.Termux
import com.sara.assistant.connectors.ConnectorManager

/**
 * AIRA Brain 2.0 — PART 02: Self-Awareness, Capability Intelligence & Diagnostics.
 *
 * Truthfully tracks which capabilities are implemented vs. actually usable right now
 * based on live Android permissions, services, API keys, and recent tool execution outcomes.
 */
enum class CapabilityState(val label: String) {
    IMPLEMENTED("Implemented"),
    AVAILABLE("Available"),
    AVAILABLE_WITH_LIMITATIONS("Available (Limited)"),
    PERMISSION_REQUIRED("Permission Required"),
    NOT_CONFIGURED("Not Configured"),
    TEMPORARILY_UNAVAILABLE("Temporarily Unavailable"),
    FAILED("Failed"),
    DISABLED("Disabled")
}

data class CapabilityInfo(
    val id: String,
    val name: String,
    val description: String,
    val state: CapabilityState,
    val requiredTools: List<String> = emptyList(),
    val requiredPermissions: List<String> = emptyList(),
    val permissionsGranted: Boolean = true,
    val serviceAvailable: Boolean = true,
    val lastHealthCheck: Long = System.currentTimeMillis(),
    val lastSuccessAt: Long = 0L,
    val lastError: String = "",
    val limitations: String = ""
)

data class PermissionSnapshot(
    val recordAudio: Boolean = false,
    val camera: Boolean = false,
    val readContacts: Boolean = false,
    val postNotifications: Boolean = false,
    val overlayAllowed: Boolean = false,
    val accessibilityConnected: Boolean = false,
    val notificationListenerConnected: Boolean = false,
    val termuxPermitted: Boolean = false,
    val privacyLocked: Boolean = false
) {
    fun missingList(): List<String> {
        val out = ArrayList<String>()
        if (!recordAudio) out.add("Microphone (RECORD_AUDIO)")
        if (!camera) out.add("Camera (CAMERA)")
        if (!readContacts) out.add("Contacts (READ_CONTACTS)")
        if (!postNotifications) out.add("Notifications (POST_NOTIFICATIONS)")
        if (!overlayAllowed) out.add("Overlay (SYSTEM_ALERT_WINDOW)")
        if (!accessibilityConnected) out.add("Accessibility Service")
        if (!notificationListenerConnected) out.add("Notification Listener")
        if (!termuxPermitted) out.add("Termux Permission")
        return out
    }

    fun summaryLine(): String {
        val missing = missingList()
        return if (missing.isEmpty()) "All core permissions granted"
        else "${missing.size} missing: ${missing.take(4).joinToString(", ")}"
    }
}

/** Pure, JVM-testable runtime tracker of capability outcomes and status evaluations. */
class CapabilityRegistry(private val clock: () -> Long = { System.currentTimeMillis() }) {
    private data class Outcome(var lastSuccessAt: Long = 0L, var lastError: String = "", var consecutiveFailures: Int = 0)
    private val outcomes = LinkedHashMap<String, Outcome>()

    @Synchronized fun recordExecution(capabilityId: String, ok: Boolean, error: String = "") {
        val o = outcomes.getOrPut(capabilityId) { Outcome() }
        if (ok) {
            o.lastSuccessAt = clock()
            o.lastError = ""
            o.consecutiveFailures = 0
        } else {
            o.lastError = error.take(200)
            o.consecutiveFailures++
        }
    }

    @Synchronized fun lastSuccess(capabilityId: String): Long = outcomes[capabilityId]?.lastSuccessAt ?: 0L
    @Synchronized fun lastError(capabilityId: String): String = outcomes[capabilityId]?.lastError.orEmpty()
    @Synchronized fun failures(capabilityId: String): Int = outcomes[capabilityId]?.consecutiveFailures ?: 0

    @Synchronized fun clear() { outcomes.clear() }

    /** Evaluates all core ULTRON capabilities from real live flags (no hardcoded fake states). */
    fun evaluateAll(
        perms: PermissionSnapshot,
        hasLlmKey: Boolean,
        hasGeminiKey: Boolean,
        memoryEnabled: Boolean,
        networkOnline: Boolean
    ): List<CapabilityInfo> {
        val now = clock()
        fun resolve(
            id: String,
            name: String,
            description: String,
            tools: List<String>,
            reqPerms: List<String>,
            permOk: Boolean,
            svcOk: Boolean,
            configured: Boolean = true,
            enabled: Boolean = true,
            limit: String = ""
        ): CapabilityInfo {
            val fails = failures(id)
            val err = lastError(id)
            val st = when {
                !enabled -> CapabilityState.DISABLED
                !configured -> CapabilityState.NOT_CONFIGURED
                !permOk -> CapabilityState.PERMISSION_REQUIRED
                !svcOk -> CapabilityState.TEMPORARILY_UNAVAILABLE
                fails >= 3 -> CapabilityState.FAILED
                limit.isNotBlank() -> CapabilityState.AVAILABLE_WITH_LIMITATIONS
                else -> CapabilityState.AVAILABLE
            }
            return CapabilityInfo(
                id = id,
                name = name,
                description = description,
                state = st,
                requiredTools = tools,
                requiredPermissions = reqPerms,
                permissionsGranted = permOk,
                serviceAvailable = svcOk,
                lastHealthCheck = now,
                lastSuccessAt = lastSuccess(id),
                lastError = err,
                limitations = limit
            )
        }

        return listOf(
            resolve(
                id = "ai_reasoning",
                name = "AIRA Reasoning Engine",
                description = "Understands Urdu/Roman Urdu/English, plans steps & verifies tools",
                tools = listOf("device_status", "recall"),
                reqPerms = listOf("INTERNET"),
                permOk = true,
                svcOk = networkOnline,
                configured = hasLlmKey,
                limit = if (!networkOnline) "Offline — local tools only" else ""
            ),
            resolve(
                id = "voice_live",
                name = "Gemini Live Voice",
                description = "Real-time voice conversation using existing GeminiLive WebSocket",
                tools = listOf("remember", "open_app"),
                reqPerms = listOf("RECORD_AUDIO", "INTERNET"),
                permOk = perms.recordAudio,
                svcOk = networkOnline,
                configured = hasGeminiKey
            ),
            resolve(
                id = "structured_memory",
                name = "Structured Memory Layer",
                description = "Categorized memory with privacy filter, dedup, conflict & TTL handling",
                tools = listOf("remember", "forget", "recall"),
                reqPerms = emptyList(),
                permOk = true,
                svcOk = true,
                enabled = memoryEnabled
            ),
            resolve(
                id = "phone_accessibility",
                name = "Accessibility Phone Control",
                description = "Read screen, tap buttons, type text, scroll & navigate apps",
                tools = listOf("read_screen", "click_text", "type_text", "scroll"),
                reqPerms = listOf("BIND_ACCESSIBILITY_SERVICE"),
                permOk = perms.accessibilityConnected && !perms.privacyLocked,
                svcOk = perms.accessibilityConnected,
                enabled = !perms.privacyLocked,
                limit = if (perms.accessibilityConnected) "Bank/payment/OTP/lock screens stay strictly blocked" else "Enable Accessibility in Settings > Permissions"
            ),
            resolve(
                id = "device_telemetry",
                name = "Device Intelligence",
                description = "Live battery, RAM, storage, network & app visibility inspection",
                tools = listOf("device_status", "device_info", "battery_status", "storage_status", "memory_status", "network_status"),
                reqPerms = listOf("ACCESS_NETWORK_STATE"),
                permOk = true,
                svcOk = true
            ),
            resolve(
                id = "web_browser",
                name = "ULTRON Web Browser & Search",
                description = "Built-in WebView browsing, Google/YouTube/Wikipedia search & reading",
                tools = listOf("web_search", "browser_open", "browser_read"),
                reqPerms = listOf("INTERNET"),
                permOk = true,
                svcOk = networkOnline
            ),
            resolve(
                id = "comms_messaging",
                name = "Calls, SMS Drafts & WhatsApp",
                description = "Sentinel-gated dialing, SMS drafts, and WhatsApp preparation",
                tools = listOf("search_contacts", "call_contact", "sms_draft", "whatsapp_message"),
                reqPerms = listOf("READ_CONTACTS"),
                permOk = perms.readContacts && !perms.privacyLocked,
                svcOk = true,
                enabled = !perms.privacyLocked,
                limit = "Always requires Sentinel approval before sending/calling"
            ),
            resolve(
                id = "notification_reader",
                name = "Notification Awareness",
                description = "Read live notification snapshot on user request",
                tools = listOf("read_notifications"),
                reqPerms = listOf("BIND_NOTIFICATION_LISTENER_SERVICE"),
                permOk = perms.notificationListenerConnected && !perms.privacyLocked,
                svcOk = perms.notificationListenerConnected,
                enabled = !perms.privacyLocked
            ),
            resolve(
                id = "system_hardware",
                name = "Hardware & System Controls",
                description = "Torch, volume, media playback, DND, alarms & timers",
                tools = listOf("torch", "set_volume", "media_control", "toggle_dnd", "set_alarm", "set_timer"),
                reqPerms = listOf("CAMERA", "SET_ALARM"),
                permOk = perms.camera,
                svcOk = true,
                limit = if (!perms.camera) "Torch requires CAMERA permission; other controls work" else ""
            ),
            resolve(
                id = "code_studio",
                name = "Code Studio & Workspace",
                description = "Single-page websites, multi-file projects, docs Q&A",
                tools = listOf("create_website", "build_project", "ask_document"),
                reqPerms = emptyList(),
                permOk = true,
                svcOk = true,
                configured = hasLlmKey
            ),
            resolve(
                id = "termux_bridge",
                name = "Termux Command Bridge",
                description = "Approved local shell commands via Termux",
                tools = listOf("termux_run"),
                reqPerms = listOf("com.termux.permission.RUN_COMMAND"),
                permOk = perms.termuxPermitted,
                svcOk = perms.termuxPermitted,
                limit = "Requires Termux app + RUN_COMMAND approval"
            )
        )
    }

    /** Answers self-awareness questions truthfully in Urdu/English from live CapabilityInfo. */
    fun answerSelfQuery(query: String, caps: List<CapabilityInfo>, perms: PermissionSnapshot): String {
        val low = query.lowercase()
        val avail = caps.filter { it.state == CapabilityState.AVAILABLE || it.state == CapabilityState.AVAILABLE_WITH_LIMITATIONS }
        val blocked = caps.filter { it.state == CapabilityState.PERMISSION_REQUIRED || it.state == CapabilityState.DISABLED || it.state == CapabilityState.NOT_CONFIGURED || it.state == CapabilityState.TEMPORARILY_UNAVAILABLE || it.state == CapabilityState.FAILED }
        return when {
            low.contains("accessibility") -> {
                if (perms.accessibilityConnected && !perms.privacyLocked) {
                    "Haan, Accessibility service is waqt ACTIVE hai. Main supported apps ki screen read, tap, type aur scroll kar sakti hoon, lekin banking/password/OTP/lock screens hamesha block rahengi."
                } else if (perms.privacyLocked) {
                    "Accessibility connect hai, magar Privacy Lock ON hone ki wajah se phone interaction band hai."
                } else {
                    "Nahi, Accessibility permission abhi OFF hai. Isay Settings > Permissions se ON karein, main khud silent enable nahi kar sakti."
                }
            }
            low.contains("poora phone") || low.contains("full phone") || low.contains("پورے فون") || low.contains("پورا فون") -> {
                "Main poora phone bina limits ke control nahi kar sakti. Accessibility (${if (perms.accessibilityConnected) "ON" else "OFF"}) aur granted permissions ke mutabiq supported apps chala sakti hoon. Lock screen, OTP, passwords, bank/payment apps aur Sentinel-blocked actions par ruk jati hoon."
            }
            low.contains("google search") || low.contains("search") -> {
                val web = caps.firstOrNull { it.id == "web_browser" }
                if (web?.state == CapabilityState.AVAILABLE) "Haan, ULTRON ke built-in browser se Google, YouTube, Wikipedia aur news search kar sakti hoon."
                else "Is waqt web search unavailable hai (${web?.state?.label ?: "offline"})."
            }
            low.contains("تصدیق") || low.contains("verify") -> {
                "Har tool call ke baad main actual tool output check karti hoon, UI actions ke baad screen state dobara inspect karti hoon, aur ResponseValidator se jhoote success claims rokti hoon."
            }
            low.contains("بند") || low.contains("disabled") || low.contains("unavailable") || low.contains("nahi kar") || low.contains("نہیں کر") -> {
                if (blocked.isEmpty()) "Is waqt koi core capability band nahi hai; sirf sensitive actions par Sentinel approval lazmi hai."
                else "Is waqt yeh ${blocked.size} capabilities محدود یا بند ہیں:\n" + blocked.joinToString("\n") { "- ${it.name}: ${it.state.label}${if (it.limitations.isNotBlank()) " (${it.limitations})" else ""}" }
            }
            else -> buildString {
                append("Meri live halat: ${avail.size}/${caps.size} capabilities usable hain.\n")
                append("Available: ").append(avail.joinToString(", ") { it.name }).append(".\n")
                if (blocked.isNotEmpty()) {
                    append("Limited/Off: ").append(blocked.joinToString(", ") { "${it.name} [${it.state.label}]" }).append(".\n")
                }
                append("Security: Sentinel mode = ${if (perms.privacyLocked) "PRIVACY LOCKED" else "ACTIVE"}.")
            }
        }
    }
}

/** Android-wired Self-Awareness, Permission Inspector & Health Monitor singleton. */
object AiraSelfAwareness {
    val registry = CapabilityRegistry()

    fun inspectPermissions(ctx: Context): PermissionSnapshot {
        val app = ctx.applicationContext
        fun has(p: String) = try { app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
        val postNotif = if (Build.VERSION.SDK_INT >= 33) has(Manifest.permission.POST_NOTIFICATIONS) else true
        val overlay = try { Settings.canDrawOverlays(app) } catch (_: Throwable) { false }
        return PermissionSnapshot(
            recordAudio = has(Manifest.permission.RECORD_AUDIO),
            camera = has(Manifest.permission.CAMERA),
            readContacts = has(Manifest.permission.READ_CONTACTS),
            postNotifications = postNotif,
            overlayAllowed = overlay,
            accessibilityConnected = SaraAccessibilityService.inst != null,
            notificationListenerConnected = try { SaraNotificationListener.connected } catch (_: Throwable) { false },
            termuxPermitted = try { Termux.permitted(app) } catch (_: Throwable) { false },
            privacyLocked = Privacy.locked()
        )
    }

    fun evaluateCapabilities(ctx: Context): List<CapabilityInfo> {
        val perms = inspectPermissions(ctx)
        val online = PhoneDeviceInspector.isOnline(ctx)
        return registry.evaluateAll(
            perms = perms,
            hasLlmKey = try { Llm.hasAnyKey() } catch (_: Throwable) { false },
            hasGeminiKey = try { Store.s("key").isNotBlank() } catch (_: Throwable) { false },
            memoryEnabled = try { Store.b("memory", true) } catch (_: Throwable) { true },
            networkOnline = online
        )
    }

    fun mapToolToCapability(toolName: String): String = when {
        toolName in setOf("read_screen", "screen_inspect", "screen_find_element", "screen_verify", "click_text", "click_index", "type_text", "scroll", "swipe", "tap", "long_press", "press_key", "click_visual", "analyze_screen") -> "phone_accessibility"
        toolName in setOf("device_status", "device_info", "battery_status", "storage_status", "memory_status", "network_status") -> "device_telemetry"
        toolName in setOf("web_search", "browser_open", "browser_read", "browser_search", "browser_links", "browser_click", "browser_type", "browser_scroll", "browser_nav") -> "web_browser"
        toolName in setOf("remember", "forget", "recall", "note_to_self", "my_notes", "my_projects") -> "structured_memory"
        toolName in setOf("whatsapp_message", "whatsapp_reply", "whatsapp_read", "call_contact", "sms_draft", "search_contacts") -> "comms_messaging"
        toolName == "read_notifications" -> "notification_reader"
        toolName in setOf("torch", "set_volume", "media_control", "toggle_dnd", "set_alarm", "set_timer") -> "system_hardware"
        toolName in setOf("create_website", "update_website", "patch_website", "build_project", "improve_project", "ask_document") -> "code_studio"
        toolName == "termux_run" -> "termux_bridge"
        toolName.startsWith("research_") -> "web_browser"
        toolName.startsWith("workstation_") -> "web_browser"
        toolName.startsWith("google_") || toolName.startsWith("youtube_") || toolName.startsWith("facebook_") || toolName.startsWith("instagram_") || toolName.startsWith("tiktok_") || toolName.startsWith("social_") || toolName == "connectors_status" -> "ai_reasoning"
        else -> "ai_reasoning"
    }

    fun recordToolOutcome(toolName: String, ok: Boolean, error: String = "") {
        registry.recordExecution(mapToolToCapability(toolName), ok, error)
    }

    fun answerLive(ctx: Context, query: String): String {
        val perms = inspectPermissions(ctx)
        val caps = evaluateCapabilities(ctx)
        return registry.answerSelfQuery(query, caps, perms)
    }

    /** Compact single-block snapshot injected into Brain + Orchestrator context (no bloat). */
    fun compactSummary(ctx: Context): String {
        val perms = inspectPermissions(ctx)
        val caps = evaluateCapabilities(ctx)
        val okCount = caps.count { it.state == CapabilityState.AVAILABLE || it.state == CapabilityState.AVAILABLE_WITH_LIMITATIONS }
        val off = caps.filter { it.state != CapabilityState.AVAILABLE && it.state != CapabilityState.AVAILABLE_WITH_LIMITATIONS }
            .joinToString(", ") { "${it.name}:${it.state.label}" }
        val snap = AiraBrain2.snapshot()
        val conn = try { ConnectorManager.compactSummary() } catch (_: Throwable) { "" }
        return buildString {
            append("SELF-AWARENESS: $okCount/${caps.size} capabilities usable | ")
            append("Accessibility=${if (perms.accessibilityConnected) "ON" else "OFF"} | ")
            append("PrivacyLock=${if (perms.privacyLocked) "ON" else "OFF"} | ")
            append("Sentinel=${Sentinel.mode().shortLabel} | ")
            append("Orchestrator=${snap.state.name}")
            if (conn.isNotBlank()) append(" | $conn")
            if (off.isNotBlank()) append(" | Off: ${off.take(180)}")
        }
    }

    // ---- Diagnostic Reports (step 7) ----

    fun capabilityReport(ctx: Context): String {
        val caps = evaluateCapabilities(ctx)
        val sb = StringBuilder("AIRA Capability Report (${caps.count { it.state == CapabilityState.AVAILABLE || it.state == CapabilityState.AVAILABLE_WITH_LIMITATIONS }}/${caps.size} usable)\n")
        for (c in caps) {
            sb.append("• ${c.name} [${c.state.label}]")
            if (c.limitations.isNotBlank()) sb.append(" — ${c.limitations}")
            if (c.lastError.isNotBlank()) sb.append(" (last err: ${c.lastError.take(60)})")
            sb.append('\n')
        }
        return sb.toString().trim()
    }

    fun permissionReport(ctx: Context): String {
        val p = inspectPermissions(ctx)
        val rows = listOf(
            "Microphone" to p.recordAudio,
            "Camera" to p.camera,
            "Contacts" to p.readContacts,
            "Notifications" to p.postNotifications,
            "Overlay" to p.overlayAllowed,
            "Accessibility Service" to p.accessibilityConnected,
            "Notification Listener" to p.notificationListenerConnected,
            "Termux Bridge" to p.termuxPermitted
        )
        val sb = StringBuilder("ULTRON Permission Report (Privacy Lock: ${if (p.privacyLocked) "ON" else "OFF"})\n")
        for ((k, v) in rows) sb.append("• $k: ${if (v) "GRANTED" else "MISSING"}\n")
        val missing = p.missingList()
        if (missing.isNotEmpty()) sb.append("Fix: Settings > Permissions mein ja kar required permissions enable karein. AIRA silent grant nahi kar sakti.")
        return sb.toString().trim()
    }

    fun recentErrorsReport(): String {
        val errs = ActivityLog.snapshot().filter { it.kind == ActivityLog.Kind.ERROR }.takeLast(12).reversed()
        if (errs.isEmpty()) return "Koi recent tool error record nahi mila."
        return "Recent Errors (${errs.size}):\n" + errs.joinToString("\n") { "• ${ActivityLog.time(it)} ${it.text.take(120)}" }
    }

    fun healthReport(ctx: Context): String {
        val dev = PhoneDeviceInspector.snapshot(ctx)
        val rt = Runtime.getRuntime()
        val heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val heapMaxMb = rt.maxMemory() / (1024L * 1024L)
        val orch = AiraBrain2.snapshot()
        return buildString {
            appendLine("AIRA Health Report")
            appendLine("• AI Engine: ${try { Llm.activeEngineSummary() } catch (_: Throwable) { "Unknown" }}")
            appendLine("• Memory Layer: ${try { StructuredMemoryLayer.count() } catch (_: Throwable) { 0 }} records")
            appendLine("• Orchestrator: ${orch.state.name} (${orch.statusMessage.take(60)})")
            appendLine("• Background Tasks: ${if (Tasks.running) "Running" else "Idle"}")
            appendLine("• App Heap: ${heapUsedMb}MB / ${heapMaxMb}MB")
            appendLine("• Device RAM Free: ${dev.availRamMb}MB / ${dev.totalRamMb}MB (low=${dev.lowMemory})")
            appendLine("• Sentinel: ${Sentinel.statusSummary()}")
        }.trim()
    }

    fun systemReport(ctx: Context): String = buildString {
        appendLine(healthReport(ctx))
        appendLine()
        appendLine(permissionReport(ctx))
        appendLine()
        appendLine(capabilityReport(ctx))
    }.trim()
}
