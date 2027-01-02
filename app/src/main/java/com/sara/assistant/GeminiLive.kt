package com.sara.assistant

import android.util.Base64
import okhttp3.*
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GeminiLive(private val key: String, private val model: String, private val voice: String,
                 private val prompt: String, private val phone: Boolean, private val vision: Boolean,
                 private val extras: Boolean, private val resume: String?,
                 private val cb: Callback) {
    interface Callback {
        fun onUserText(t: String)
        fun onSaraText(t: String)
        fun onAudio(pcm: ByteArray)
        fun onToolCall(id: String, name: String, args: JSONObject)
        fun onState(s: String)
        fun onTurnEnd()
        fun onInterrupted()
        fun onResume(handle: String)
    }

    private var ws: WebSocket? = null
    @Volatile private var dead = false

    /** p: "naam:TYPE" ya "naam:TYPE?" (optional) */
    private fun fn(name: String, desc: String, vararg p: String): JSONObject {
        val props = JSONObject(); val req = JSONArray()
        for (x in p) {
            val parts = x.split(":")
            val opt = parts[1].endsWith("?")
            props.put(parts[0], JSONObject().put("type", parts[1].removeSuffix("?")))
            if (!opt) req.put(parts[0])
        }
        val o = JSONObject().put("name", name).put("description", desc)
        if (p.isNotEmpty()) {
            val ps = JSONObject().put("type", "OBJECT").put("properties", props)
            if (req.length() > 0) ps.put("required", req)
            o.put("parameters", ps)
        }
        return o
    }

    private fun decls(): JSONArray {
        val a = JSONArray()
        a.put(fn("remember", "Save a lasting fact about the user (name, likes, family, work)", "fact:STRING"))
        a.put(fn("forget", "Delete saved facts that contain this text (use when a saved fact is wrong or the user asks to forget it)", "text:STRING"))
        a.put(fn("note_to_self", "Write a note in your own diary: a lesson, decision, idea or user preference (kind: lesson/decision/idea/user)", "text:STRING", "kind:STRING?"))
        a.put(fn("my_notes", "Read your own diary notes, optional text filter", "query:STRING?"))
        a.put(fn("my_projects", "List the websites/apps/projects you built before with short summaries"))
        a.put(fn("mission_create", "Split a big job into small steps and start a persistent mission; steps = one step per line", "title:STRING", "steps:STRING"))
        a.put(fn("mission_step_done", "Mark the current mission step done and get the next step", "note:STRING?"))
        a.put(fn("mission_status", "Show the active mission and its steps"))
        a.put(fn("mission_cancel", "Cancel the active mission"))
        a.put(fn("recall", "Search ULTRON's saved memory (all past chats, facts, tasks and actions with dates). Use whenever the user asks 'when did I say...', 'what did we do...', 'do you remember...'", "query:STRING"))
        if (!phone) return a
        a.put(fn("run_task", "Start a long autonomous TASK on the phone (e.g. create a YouTube channel with logo and banner, upload a video to TikTok with hashtags, edit a video in CapCut). ULTRON's task agent does all steps in the background by itself. Describe the full goal in detail", "goal:STRING"))
        a.put(fn("task_status", "Get progress of the running task"))
        a.put(fn("stop_task", "Stop the running task"))
        a.put(fn("make_image", "Create a logo (square) or banner (wide) image and save it to the gallery (Pictures/ULTRON)", "kind:STRING", "title:STRING", "subtitle:STRING?", "prompt:STRING?"))
        a.put(fn("list_media", "List recent gallery videos or images (name, date, duration)", "kind:STRING", "limit:NUMBER?", "oldest_first:BOOLEAN?"))
        if (Store.b("termuxon", true)) a.put(fn("termux_run", "Run a shell command in Termux (read-only commands like 'python --version' run at once, anything else needs the user's approval via notification). Returns the output", "command:STRING"))
        a.put(fn("create_website", "Create a NEW website (only if it does not exist yet). Give a short name and the COMPLETE self-contained HTML (ONE file with inline CSS and JS, good looking, mobile friendly). ULTRON saves it, opens it in Chrome via a local server and copies it to Termux (~/sara_sites) and Documents/ULTRON. If a site with that name exists it refuses: then use read_website + update_website / patch_website", "name:STRING", "html:STRING"))
        a.put(fn("build_project", "Build a BIG, COMPLETE project in the background with ULTRON's Code Studio: multi-page website (home, about, services, gallery, contact...), admin dashboard with login and CRUD, shop/blog/portfolio, a Flask server app, or a Python project. It plans, writes every file, tests it in a real browser engine, fixes its own errors and opens it. Put EVERYTHING the user wants into goal (pages, admin panel, buttons, colours, language, content, features) in detail. stack: static (default) | flask | python. Use this for any 'badi / poori website / app / admin page / dashboard' request. Takes minutes", "goal:STRING", "name:STRING?", "stack:STRING?"))
        a.put(fn("improve_project", "Change, extend or fix an EXISTING Code Studio project (new features, colours, pages, images, bug fixes) in the SAME project; never create a new one. Old version is backed up automatically", "name:STRING", "request:STRING"))
        a.put(fn("project_status", "Progress of the running Code Studio build"))
        a.put(fn("stop_project", "Stop the running Code Studio build"))
        a.put(fn("run_project", "Open or run an existing project (static: Chrome, Flask: starts the server in Termux and opens Chrome, Python: runs it in Termux)", "name:STRING"))
        a.put(fn("list_websites", "List the websites/apps ULTRON already built (name, date, images)"))
        a.put(fn("read_website", "Read the current HTML of an existing website so you can change it. Leave name empty for the latest one", "name:STRING?"))
        a.put(fn("update_website", "REPLACE the HTML of an EXISTING website with the improved complete HTML (same site, never a new one). Use after read_website when the user wants more features, colours, layout, text", "name:STRING", "html:STRING"))
        a.put(fn("patch_website", "Small edit of an EXISTING website: replace one unique piece of text/code (find) with new text. Good for colour, text, adding an <img>", "name:STRING", "find:STRING", "replace:STRING"))
        a.put(fn("site_add_image", "Add an image file to an EXISTING website (AI generated from a prompt, or newest gallery photo). Returns images/<file> to use in <img src>", "name:STRING", "prompt:STRING?", "source:STRING?", "size:STRING?", "index:INTEGER?"))
        a.put(fn("create_app", "Turn a website into an installable APP (PWA, offline, home-screen icon). Give html only if you also want to change the site", "name:STRING", "html:STRING?"))
        a.put(fn("build_apk", "Build a real Android APK from an existing website (runs in Termux terminal, takes minutes; APK lands in Downloads)", "name:STRING"))
        a.put(fn("click_visual", "Tap a button by LOOKING at the screen (screenshot + vision). Use when read_screen shows few items (InShot, CapCut, games, custom UI) or after a click did not change the screen. description: what the button looks like / says", "description:STRING"))
        a.put(fn("ask_document", "Ask a question about the user's latest added document (PDF/text/image). Leave name empty for the latest", "question:STRING", "name:STRING?"))
        a.put(fn("install_app", "Open Play Store search to install an app by name", "name:STRING"))
        a.put(fn("app_installed", "Check if an app is installed", "name:STRING"))
        a.put(fn("torch", "Turn phone torch on or off", "on:BOOLEAN"))
        a.put(fn("open_app", "Open an app by its name and wait until it is on screen", "name:STRING"))
        a.put(fn("close_app", "Close an app by its name", "name:STRING"))
        a.put(fn("whatsapp_message", "Send a WhatsApp message to a contact NAME or a phone number. If confirmation is enabled it only prepares a draft unless send=true (use send=true only after the user said yes)", "phone:STRING", "text:STRING", "send:BOOLEAN?"))
        a.put(fn("whatsapp_reply", "Reply to a WhatsApp chat that has a recent notification, without opening WhatsApp. Use only after the user approved the text", "contact:STRING", "text:STRING"))
        a.put(fn("whatsapp_read", "Open a WhatsApp chat (contact name or number) and read the visible messages", "contact:STRING"))
        a.put(fn("ask_ai_app", "Open an AI app (ChatGPT, Claude, Gemini, Copilot, Perplexity...), type a prompt, send it, then read the answer after wait_seconds", "app:STRING", "prompt:STRING", "wait_seconds:NUMBER?"))
        a.put(fn("copy_text", "Copy text to the phone clipboard", "text:STRING"))
        a.put(fn("read_screen", "Read the visible screen. Every item gets a number #N usable with click_index"))
        a.put(fn("type_text", "Type text into the focused or visible input field in any app. replace=true overwrites old text, submit=true presses enter/send/search afterwards", "text:STRING", "replace:BOOLEAN?", "submit:BOOLEAN?"))
        a.put(fn("press_key", "Press: back, home, recents, notifications, quick_settings, lock, screenshot, enter", "key:STRING"))
        a.put(fn("scroll", "Scroll the current screen: direction up, down, left or right", "direction:STRING"))
        a.put(fn("swipe", "Swipe a finger on screen: up (next reel / scroll down), down, left, right", "direction:STRING"))
        a.put(fn("click_text", "Click a button or item on screen by its visible text", "text:STRING"))
        a.put(fn("click_index", "Click item number N from the last read_screen list", "index:NUMBER"))
        a.put(fn("long_press", "Long press an item by its visible text", "text:STRING"))
        a.put(fn("tap", "Tap screen at fractional position x,y between 0 and 1", "x:NUMBER", "y:NUMBER"))
        a.put(fn("wait", "Wait some seconds (max 15) for an app or page to load", "seconds:NUMBER"))
        a.put(fn("browser_search", "Search in ULTRON's own browser panel on the dashboard (results are shown there and the page text is returned). site: youtube, images, maps, news, wikipedia or empty for Google. Use this for ANY search or lookup", "query:STRING", "site:STRING?"))
        a.put(fn("browser_open", "Open a website URL in ULTRON's own browser panel and wait until it loads", "url:STRING"))
        a.put(fn("browser_read", "Read the text of the page currently shown in ULTRON's browser panel"))
        a.put(fn("browser_links", "List clickable links/buttons visible in the browser panel with numbers #N for browser_click"))
        a.put(fn("browser_click", "Click a link/button in the browser panel by visible text, or by number from browser_links (index)", "text:STRING?", "index:NUMBER?"))
        a.put(fn("browser_type", "Type text into the focused or first input field of the browser page (never passwords). submit=true presses Enter", "text:STRING", "submit:BOOLEAN?"))
        a.put(fn("browser_scroll", "Scroll the browser page: direction up or down", "direction:STRING"))
        a.put(fn("browser_history", "List recently visited pages in ULTRON's browser (newest first); optional text filter", "query:STRING?", "limit:NUMBER?"))
        a.put(fn("browser_screenshot", "Save a screenshot of the browser panel to a file and return its path"))
        a.put(fn("browser_nav", "Browser navigation: action = back, forward, reload or home", "action:STRING"))
        a.put(fn("set_alarm", "Set an alarm on the device clock app (24-hour hour 0-23, minute 0-59)", "hour:INTEGER", "minute:INTEGER", "label:STRING?"))
        a.put(fn("set_timer", "Start a countdown timer in seconds", "seconds:INTEGER", "label:STRING?"))
        a.put(fn("add_reminder", "Save a local reminder notification after X minutes", "title:STRING", "minutes:INTEGER"))
        a.put(fn("list_reminders", "List pending saved reminders"))
        a.put(fn("set_volume", "Set device volume percent (0-100) for stream: media, ring, alarm, or notification", "percent:INTEGER", "stream:STRING?"))
        a.put(fn("media_control", "Control music/media playback: play_pause, next, previous, stop", "action:STRING"))
        a.put(fn("toggle_dnd", "Turn Do Not Disturb on or off", "on:BOOLEAN"))
        a.put(fn("open_settings_panel", "Open system settings panel: wifi, internet, bluetooth, volume, display, battery, dnd", "panel:STRING"))
        a.put(fn("device_status", "Read live battery level, charging state, network status, volume, and DND state"))
        a.put(fn("translate_text", "Translate text into another language (Urdu, English, Arabic, Hindi, etc.) and optionally speak it", "text:STRING", "target_lang:STRING", "speak:BOOLEAN?"))
        a.put(fn("read_clipboard", "Read current phone clipboard text (mode: read, summary, en, ur)", "mode:STRING?"))
        a.put(fn("call_contact", "Open the phone dialer with a contact name or phone number ready to call", "target:STRING"))
        a.put(fn("sms_draft", "Open the SMS app with a contact/number and drafted message text", "target:STRING", "message:STRING"))
        a.put(fn("search_contacts", "Search phone contacts by name or number", "query:STRING"))
        a.put(fn("add_expense", "Log a personal expense (amount, category like Food/Travel/Bills/Shopping/Health/Work/Other, optional note)", "amount:NUMBER", "category:STRING?", "note:STRING?"))
        a.put(fn("expense_summary", "Show today and monthly expense totals and category breakdown"))
        a.put(fn("add_habit", "Add a new daily habit to track", "name:STRING"))
        a.put(fn("complete_habit", "Mark a daily habit complete for today and show its streak", "name:STRING"))
        a.put(fn("habits_summary", "Show today's daily habits status and streaks"))
        a.put(fn("run_routine", "Run a saved voice routine/macro (e.g. good morning, focus mode, night mode, normal mode)", "name:STRING"))
        a.put(fn("list_routines", "List available voice routines/macros"))
        a.put(fn("toggle_bubble", "Turn the floating quick-launch voice bubble on or off", "on:BOOLEAN"))
        a.put(fn("connectors_status", "List all connected accounts & Studios (Google, YouTube Studio, Facebook Studio, Instagram, TikTok Studio) with channel/page names"))
        a.put(fn("google_account_info", "Get connected Google account name and portal status"))
        a.put(fn("youtube_channel_info", "Get connected YouTube channel name, status, and YouTube Studio URL"))
        a.put(fn("facebook_page_info", "Get connected Facebook Page/Account name and Facebook Business Studio URL"))
        a.put(fn("instagram_account_info", "Get connected Instagram username and portal URL"))
        a.put(fn("tiktok_account_info", "Get connected TikTok username and TikTok Studio URL"))
        if (Store.b("msgread", false)) a.put(fn("read_notifications", "Read recent WhatsApp/SMS message notifications"))
        if (vision) a.put(fn("analyze_screen", "Take a screenshot so you can see and analyse the screen visually"))
        return a
    }

    private fun setup(): String {
        val gen = JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))))
        val s = JSONObject().put("model", "models/$model").put("generationConfig", gen)
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))
            .put("inputAudioTranscription", JSONObject()).put("outputAudioTranscription", JSONObject())
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls())))
        if (extras) {
            // lambi baat-cheet ka session band na ho aur toot jaye to wahin se jaari ho
            s.put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
            val sr = JSONObject()
            if (!resume.isNullOrEmpty()) sr.put("handle", resume)
            s.put("sessionResumption", sr)
        }
        return JSONObject().put("setup", s).toString()
    }

    fun connect() {
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$key"
        val client = OkHttpClient.Builder()
            .pingInterval(10, TimeUnit.SECONDS)
            .connectTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
        ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { if (!dead) webSocket.send(setup()) }
            override fun onMessage(webSocket: WebSocket, text: String) { if (!dead) handle(text) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { if (!dead) handle(bytes.utf8()) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (!dead) cb.onState("error: " + LiveModels.describe(t, response)) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (!dead) cb.onState("closed " + LiveModels.explain(code, reason).ifBlank { "code $code" }) }
        })
    }

    private fun handle(s: String) {
        try {
            val j = JSONObject(s)
            if (j.has("setupComplete")) cb.onState("ready")
            if (j.has("goAway")) cb.onState("closed goAway (session ka waqt poora, dobara connect ho raha hoon)")
            j.optJSONObject("sessionResumptionUpdate")?.let { u ->
                val h = u.optString("newHandle")
                if (h.isNotEmpty() && u.optBoolean("resumable", true)) cb.onResume(h)
            }
            j.optJSONObject("serverContent")?.let { sc ->
                sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { ps ->
                    for (i in 0 until ps.length()) {
                        val d = ps.getJSONObject(i).optJSONObject("inlineData")?.optString("data")
                        if (!d.isNullOrEmpty()) cb.onAudio(Base64.decode(d, Base64.DEFAULT))
                    }
                }
                sc.optJSONObject("inputTranscription")?.optString("text")?.let { if (it.isNotEmpty()) cb.onUserText(it) }
                sc.optJSONObject("outputTranscription")?.optString("text")?.let { if (it.isNotEmpty()) cb.onSaraText(it) }
                if (sc.optBoolean("interrupted")) cb.onInterrupted()
                if (sc.optBoolean("turnComplete")) cb.onTurnEnd()
            }
            j.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { fc ->
                for (i in 0 until fc.length()) {
                    val c = fc.getJSONObject(i)
                    cb.onToolCall(c.optString("id"), c.optString("name"), c.optJSONObject("args") ?: JSONObject())
                }
            }
        } catch (e: Exception) {
            // ek kharab message poori session ko na girae
        }
    }

    fun sendAudio(b: ByteArray) {
        if (dead) return
        val s = ws ?: return
        try {
            val d = Base64.encodeToString(b, Base64.NO_WRAP)
            s.send("""{"realtimeInput":{"audio":{"mimeType":"audio/pcm;rate=16000","data":"$d"}}}""")
        } catch (_: Throwable) { }
    }

    fun sendImage(b: ByteArray) {
        if (dead) return
        val s = ws ?: return
        try {
            val d = Base64.encodeToString(b, Base64.NO_WRAP)
            s.send("""{"realtimeInput":{"video":{"mimeType":"image/jpeg","data":"$d"}}}""")
        } catch (_: Throwable) { }
    }

    fun sendText(t: String): Boolean {
        if (dead) return false
        val s = ws ?: return false
        return try {
            s.send(JSONObject().put("realtimeInput", JSONObject().put("text", t)).toString())
        } catch (_: Throwable) { false }
    }

    fun sendToolResponse(id: String, name: String, result: String): Boolean {
        if (dead) return false
        val s = ws ?: return false
        return try {
            val r = JSONObject().put("id", id).put("name", name).put("response", JSONObject().put("result", result))
            s.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(r))).toString())
        } catch (_: Throwable) { false }
    }

    fun close() { dead = true; try { ws?.close(1000, "bye") } catch (_: Exception) { }; ws = null }
}
