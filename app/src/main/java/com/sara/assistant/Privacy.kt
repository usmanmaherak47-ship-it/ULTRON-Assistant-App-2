package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Privacy: ULTRON phone ka data sirf tab chhoo-e jab user ne kaha ho (tool chalne par).
 *  - Privacy Lock: ek switch jo phone/screen/messages sab band kar deta hai.
 *  - Activity Log: kab kya dekha / kiya (sirf naam, content nahi).
 *  - Protected apps: bank, payment, password apps ki screen kabhi nahi padhi jati.
 */
object Privacy {
    class Entry(val t: Long, val kind: String, val what: String)

    private val builtin = listOf("bank", "paytm", "phonepe", "paisa", "bhim", "easypaisa", "jazzcash", "upaisa", "wallet",
        "payment", "1password", "bitwarden", "lastpass", "keepass", "dashlane", "authenticator", "keeper.security",
        "binance", "coinbase", "trustwallet", "metamask", "nayapay", "sadapay", "hdfc", "icici", "kotak", "sbi.", "meezan")

    /** Lock ON ho to ye tools phir bhi chal sakte hain (phone ka koi personal data nahi chhoote). */
    private val allowedWhenLocked = setOf("remember", "recall", "forget", "note_to_self", "my_notes", "my_projects", "mission_create", "mission_step_done", "mission_status", "mission_cancel", "create_website", "update_website", "patch_website", "read_website",
        "list_websites", "create_app", "build_project", "improve_project", "project_status", "stop_project", "run_project", "site_add_image", "task_status", "stop_task", "ask_document", "ask_gpt", "torch",
        "browser_open", "browser_search", "browser_read", "browser_links", "browser_click", "browser_type", "browser_scroll", "browser_nav", "browser_history", "browser_screenshot")

    private val logged = setOf("analyze_screen", "click_visual", "read_notifications", "list_media", "whatsapp_message", "whatsapp_send",
        "whatsapp_reply", "ask_document", "unlock_phone", "termux_run", "build_apk", "make_image", "open_app", "close_app",
        "install_app", "ask_ai_app", "type_text", "open_url", "web_search", "run_task", "site_add_image", "click_text", "long_press", "browser_open", "browser_search")

    private fun file() = File(Store.dir(), "privacylog.json")
    private val fmt = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault())

    fun locked(): Boolean = Store.b("privlock", false)

    fun userList(): List<String> = Store.s("privblock").split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    fun blocked(pkg: String): Boolean {
        if (!Store.b("priv_protected_apps_on", true)) return false
        if (pkg.isBlank()) return false
        val p = pkg.lowercase()
        if (p == "com.sara.assistant") return false
        return builtin.any { p.contains(it) } || userList().any { p.contains(it) }
    }

    /** Lock ON ho aur tool phone se jura ho to rok ka message, warna null */
    fun guard(tool: String): String? =
        if (locked() && tool !in allowedWhenLocked)
            "Privacy Lock ON hai, isliye ULTRON phone, screen ya messages ko haath nahi laga sakta. User Settings > Privacy & Security mein Privacy Lock band kare."
        else null

    fun record(tool: String, a: JSONObject) {
        if (tool !in logged) return
        val what = when (tool) {
            "type_text" -> "text likha (${a.optString("text").length} akshar)"
            "whatsapp_message", "whatsapp_send", "whatsapp_reply" -> "WhatsApp: " + a.optString("contact").ifEmpty { a.optString("phone") }.take(30)
            "open_app", "close_app", "install_app" -> a.optString("name").take(40)
            "ask_ai_app" -> a.optString("app").take(30)
            "termux_run" -> a.optString("command").take(60)
            "click_text", "long_press" -> a.optString("text").take(40)
            "click_visual" -> a.optString("description").take(40)
            "open_url" -> a.optString("url").take(60)
            "web_search", "browser_search" -> a.optString("query").take(40)
            "browser_open" -> a.optString("url").take(60)
            "run_task" -> a.optString("goal").take(60)
            else -> ""
        }
        log(tool, what)
    }

    @Synchronized fun log(kind: String, what: String) {
        if (!Store.b("priv_log_enabled", true)) return
        try {
            val a = try { JSONArray(file().readText()) } catch (e: Exception) { JSONArray() }
            val now = System.currentTimeMillis()
            if (a.length() > 0) {
                val last = a.getJSONObject(a.length() - 1)
                if (last.optString("k") == kind && last.optString("w") == what && now - last.optLong("t") < 5000) return
            }
            a.put(JSONObject().put("t", now).put("k", kind).put("w", what))
            val n = JSONArray()
            for (i in maxOf(0, a.length() - 300) until a.length()) n.put(a.get(i))
            file().writeText(n.toString())
        } catch (e: Exception) { }
    }

    fun entries(): List<Entry> {
        val out = ArrayList<Entry>()
        try {
            val a = JSONArray(file().readText())
            for (i in a.length() - 1 downTo 0) {
                val o = a.getJSONObject(i)
                out.add(Entry(o.optLong("t"), o.optString("k"), o.optString("w")))
            }
        } catch (e: Exception) { }
        return out
    }

    fun clearLog() { try { file().delete() } catch (e: Exception) { } }

    fun stamp(t: Long): String = fmt.format(Date(t))

    /** Log mein dikhane ke liye aasaan Urdu naam */
    fun label(kind: String): String = when (kind) {
        "read_screen" -> "Screen padhi"
        "analyze_screen" -> "Screenshot liya"
        "click_visual" -> "Tasveer se tap"
        "read_notifications" -> "Notifications padhin"
        "list_media" -> "Gallery ki list"
        "whatsapp_message", "whatsapp_send", "whatsapp_reply" -> "WhatsApp message"
        "ask_document" -> "Document padha"
        "unlock_phone" -> "Phone unlock"
        "termux_run" -> "Termux command"
        "build_apk" -> "APK banayi"
        "make_image", "site_add_image" -> "Image banayi"
        "open_app" -> "App kholi"
        "close_app" -> "App band ki"
        "install_app" -> "App install khola"
        "ask_ai_app" -> "AI app mein prompt"
        "type_text" -> "Typing"
        "click_text", "long_press" -> "Click"
        "open_url", "web_search", "browser_open", "browser_search" -> "ULTRON Browser"
        "run_task" -> "Task shuru"
        "mic" -> "Microphone"
        "blocked" -> "Protected app roka"
        "notifications" -> "Notification (live)"
        "privacy_update" -> "Privacy updated"
        "face_unlock" -> "Biometric Lock verified"
        "vision_capture" -> "Screenshot Vision"
        "smart_home" -> "Smart Home"
        "pc_bridge" -> "PC-Phone Bridge"
        "accessibility_test" -> "Accessibility verified"
        "sentinel_block" -> "Sentinel blocked"
        "sentinel_allow" -> "Sentinel allowed"
        "sentinel_deny" -> "Sentinel denied"
        else -> kind
    }
}
