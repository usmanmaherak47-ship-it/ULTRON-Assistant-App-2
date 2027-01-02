package com.sara.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Task system: user ek bada kaam deta hai ("YouTube channel banao", "TikTok par video upload karo"),
 * ULTRON khud screen padh kar step-by-step phone chalati hai jab tak kaam poora na ho.
 * Gemini (text) har step mein agla action chunta hai; action Actions.run se chalta hai.
 */
object Tasks {
    data class PlanStep(val index: Int, val title: String, var status: String = "pending", var note: String = "")

    class Task(
        val id: Long,
        val goal: String,
        var status: String,
        var summary: String,
        val start: Long,
        var end: Long,
        val steps: ArrayList<String>,
        val plan: ArrayList<PlanStep> = ArrayList()
    )

    @Volatile var current: Task? = null
    @Volatile var listener: (() -> Unit)? = null
    @Volatile private var stopFlag = false
    @Volatile private var paused = false
    @Volatile private var thread: Thread? = null
    private val notes = ArrayList<String>()
    private const val MAX_STEPS = 90

    val running: Boolean get() = thread?.isAlive == true

    private fun file() = File(Store.dir(), "tasks.json")

    fun history(): List<Task> {
        val out = ArrayList<Task>()
        try {
            val a = JSONArray(file().readText())
            for (i in a.length() - 1 downTo 0) {
                val o = a.getJSONObject(i)
                val st = ArrayList<String>()
                val sa = o.optJSONArray("steps")
                if (sa != null) for (k in 0 until sa.length()) st.add(sa.optString(k))
                val pl = ArrayList<PlanStep>()
                val pa = o.optJSONArray("plan")
                if (pa != null) for (k in 0 until pa.length()) {
                    val po = pa.optJSONObject(k) ?: continue
                    pl.add(PlanStep(po.optInt("i", k + 1), po.optString("t"), po.optString("s", "pending"), po.optString("n")))
                }
                out.add(Task(o.optLong("id"), o.optString("goal"), o.optString("status"), o.optString("summary"),
                    o.optLong("start"), o.optLong("end"), st, pl))
            }
        } catch (e: Exception) { }
        return out
    }

    @Synchronized private fun saveTask(t: Task) {
        try {
            val a = try { JSONArray(file().readText()) } catch (e: Exception) { JSONArray() }
            val n = JSONArray()
            for (i in 0 until a.length()) if (a.getJSONObject(i).optLong("id") != t.id) n.put(a.get(i))
            val st = JSONArray()
            for (s in t.steps.takeLast(120)) st.put(s)
            val pl = JSONArray()
            synchronized(t.plan) {
                for (p in t.plan) {
                    pl.put(JSONObject().put("i", p.index).put("t", p.title).put("s", p.status).put("n", p.note))
                }
            }
            n.put(JSONObject().put("id", t.id).put("goal", t.goal).put("status", t.status).put("summary", t.summary)
                .put("start", t.start).put("end", t.end).put("steps", st).put("plan", pl))
            val m = JSONArray()
            for (i in maxOf(0, n.length() - 30) until n.length()) m.put(n.get(i))
            file().writeText(m.toString())
        } catch (e: Exception) { }
    }

    fun deleteAll() { try { file().delete() } catch (e: Exception) { } }

    private fun changed() { try { listener?.invoke() } catch (e: Exception) { } }

    private fun addStep(t: Task, s: String) {
        synchronized(t.steps) { t.steps.add(s.take(300)); while (t.steps.size > 150) t.steps.removeAt(0) }
        changed()
        updateNote(t)
    }

    // ---------------- control ----------------
    fun start(ctx: Context, goal: String): String {
        val g = goal.trim()
        if (g.isEmpty()) return "task khali hai"
        if (running) return "Pehle se ek task chal raha hai: ${current?.goal?.take(60)}. Pehle usse roko ya khatam hone do."
        if (SaraAccessibilityService.inst == null) return "Phone control (Accessibility) OFF hai. Settings > Permissions se ON karo."
        if (!Llm.hasAnyKey()) return "Pehle Settings → AI & Accounts mein Gemini ya OpenRouter API key daalo"
        val app = ctx.applicationContext
        val t = Task(System.currentTimeMillis(), g, "running", "", System.currentTimeMillis(), 0L, ArrayList())
        current = t
        stopFlag = false; paused = false
        synchronized(notes) { notes.clear() }
        saveTask(t)
        Memory.journal("task", "shuru: $g")
        try { app.startForegroundService(Intent(app, TaskService::class.java)) } catch (e: Exception) { Brain.logd("task service: ${e.message}") }
        val th = Thread { try { loop(app, t) } catch (e: Throwable) { finish(app, t, "failed", "error: ${e.message ?: e.javaClass.simpleName}") } }
        thread = th
        th.start()
        changed()
        return "Task shuru ho gaya: $g. ULTRON background mein task chalata rahega; phone ko haath mat lagana jab tak zaroori na ho."
    }

    fun stop() { stopFlag = true; paused = false }

    fun pause() {
        val t = current ?: return
        if (!running || paused) return
        paused = true
        t.status = "paused"
        t.summary = "User ne pause kiya"
        saveTask(t)
        changed()
    }

    fun resume() {
        val t = current
        paused = false
        if (t != null && t.status == "paused") {
            t.status = "running"
            t.summary = ""
            saveTask(t)
        }
        changed()
    }

    fun planProgress(t: Task): String = synchronized(t.plan) {
        if (t.plan.isEmpty()) "" else "${t.plan.count { it.status == "done" }}/${t.plan.size} plan steps"
    }

    fun formatPlan(t: Task): String = synchronized(t.plan) {
        if (t.plan.isEmpty()) return "(no plan yet)"
        t.plan.joinToString("\n") { p ->
            val tag = when (p.status) {
                "done" -> "[DONE]"
                "running" -> "[RUNNING]"
                "failed" -> "[FAILED]"
                "skipped" -> "[SKIP]"
                else -> "[PENDING]"
            }
            "${p.index}. $tag ${p.title}"
        }
    }

    /** Pure Kotlin parser converting planner LLM output into an ordered checklist (unit-testable). */
    fun parsePlan(raw: String?, fallbackGoal: String): List<PlanStep> {
        val out = ArrayList<PlanStep>()
        val cleaned = raw.orEmpty().trim()
        if (cleaned.isNotEmpty()) {
            var s = cleaned
            if (s.startsWith("```")) {
                s = s.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            }
            val a = s.indexOf('{')
            val b = s.lastIndexOf('}')
            if (a >= 0 && b > a) {
                try {
                    val obj = JSONObject(s.substring(a, b + 1))
                    val arr = obj.optJSONArray("steps")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val title = arr.optString(i).trim().take(110)
                            if (title.isNotEmpty()) out.add(PlanStep(out.size + 1, title, "pending"))
                        }
                    }
                } catch (_: Throwable) { }
            }
            if (out.isEmpty()) {
                cleaned.lines()
                    .map { it.trim().replace(Regex("^(\\d+[.)]|[-*•])\\s*"), "").trim() }
                    .filter { it.length >= 4 && !it.startsWith("{") && !it.startsWith("}") }
                    .take(7)
                    .forEach { out.add(PlanStep(out.size + 1, it.take(110), "pending")) }
            }
        }
        if (out.isEmpty()) {
            val g = fallbackGoal.trim().take(60)
            out.add(PlanStep(1, "Open target app and inspect screen", "pending"))
            out.add(PlanStep(2, "Complete goal: $g", "pending"))
            out.add(PlanStep(3, "Verify final result before finishing", "pending"))
        }
        return out.take(7)
    }

    fun statusText(): String {
        val t = current ?: return "koi task nahi chal raha"
        val last = synchronized(t.steps) { t.steps.takeLast(4).joinToString("\n") }
        val prog = planProgress(t)
        return "Task: ${t.goal}\nStatus: ${t.status}" +
            (if (prog.isNotBlank()) " ($prog)" else "") +
            (if (t.summary.isNotBlank()) " - " + t.summary else "") +
            "\nPlan:\n${formatPlan(t)}\nAakhri steps:\n$last"
    }

    private fun finish(ctx: Context, t: Task, status: String, summary: String) {
        t.status = status; t.summary = summary; t.end = System.currentTimeMillis()
        saveTask(t)
        Memory.journal("task", "$status: ${t.goal} - $summary")
        thread = null
        changed()
        notifyUser(ctx, if (status == "done") "Task poora hua" else "Task ruka", t.goal + "\n" + summary)
        Brain.tell("[Task update] Task '${t.goal.take(80)}' $status. $summary . User ko chhota sa batao.")
        if (!Coder.running) try { ctx.stopService(Intent(ctx, TaskService::class.java)) } catch (e: Exception) { }
    }

    // ---------------- notifications ----------------
    private fun nm(ctx: Context): NotificationManager {
        val m = ctx.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("sara_task", "ULTRON tasks", NotificationManager.IMPORTANCE_HIGH))
        return m
    }

    private fun notifyUser(ctx: Context, title: String, text: String) {
        try {
            val n = Notification.Builder(ctx, "sara_task").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText(text.take(100))
                .setStyle(Notification.BigTextStyle().bigText(text.take(600))).setAutoCancel(true).build()
            nm(ctx).notify(7001, n)
        } catch (e: Exception) { }
    }

    private fun updateNote(t: Task) { TaskService.update(t.goal.take(60), synchronized(t.steps) { t.steps.lastOrNull() ?: "" }) }

    // ---------------- agent loop ----------------
    private fun system(): String {
        val me = Store.s("user").ifEmpty { "user" }
        val facts = if (Store.b("memory", true)) Store.facts().takeLast(40).joinToString("\n") { "- $it" } else ""
        val ask = when {
            Sentinel.mode() == SentinelMode.DISABLED ->
                "FULL AUTO MODE (Sentinel Disabled): User ne approval prompts band kiye hain. Bina pause kiye task seedha poora karo — need_user sirf tab use karo jab login, captcha, OTP, password ya payment aaye."
            Store.b("taskconfirm", true) ->
                "FINAL PUBLISH RULE: Public ya na-wapas-hone wali aakhri action (Post, Publish, Upload, Create channel, Send, Submit, Save changes) dabane se PEHLE ek baar need_user se poochho ('X kar doon?') aur resume ke baad hi dabao. Us ke baad dobara mat poochho."
            else -> "Final publish/post/upload se pehle user ki approval hamesha zaroor lo."
        }
        return """You are ULTRON's task agent. You operate an Android phone for $me through an accessibility tool. You work step by step toward the GOAL following your PLAN CHECKLIST.
Each turn you receive: GOAL, PLAN CHECKLIST, NOTES, recent STEP history and the current SCREEN as a numbered list ("#N [kind] text @x,y"). Answer with ONE JSON object only:
{"thought":"short reason","plan_step":1,"step_done":false,"action":"<name>","args":{...}}
ACTIONS:
- open_app {name} - open an installed app by label (YouTube, TikTok, CapCut, ChatGPT, Claude, Chrome, Gallery, Play Store...)
- read_screen {} - re-read the screen (you already get it every turn; use after wait)
- click_index {index} - click item #N of the CURRENT screen list (preferred)
- click_text {text} - click by visible text; long_press {text}
- type_text {text, replace?, submit?} - type into the focused/visible input field (focus it first with click_index)
- scroll {direction: up|down|left|right}; swipe {direction}; tap {x,y 0..1}; press_key {key: back|home|recents|enter|notifications}
- wait {seconds} (max 15) - for loading
- open_url {url}; web_search {query}
- ask_ai_app {app, prompt, wait_seconds?} - ask ChatGPT/Claude/Gemini app (types prompt, sends, returns screen text of the answer)
- make_image {kind: logo|banner, title, subtitle?, prompt?} - create a logo (square) or banner image, saved to gallery Pictures/ULTRON
- list_media {kind: video|image, limit?, oldest_first?} - list gallery files (name/date/duration) so you can pick the right one
- install_app {name} - open Play Store search for an app; then click "Install", wait, and check with app_installed
- app_installed {name}
- recall {query} - search ULTRON's saved memory/chats/journal
- click_visual {description} - tap a button by looking at a screenshot (use when the screen list has few items or a click did not change anything)
- list_websites {}, read_website {name?}, update_website {name, html}, patch_website {name, find, replace}, site_add_image {name, prompt?, source?}, create_app {name, html?}, build_apk {name}
- create_website {name, html} - build a website: name + COMPLETE single-file HTML (inline CSS/JS); saved, opened in Chrome via local server, copied to Termux
- termux_run {command} - run a command in Termux (read-only commands at once, others need user approval)
- copy_text {text}
- note {text} - save a fact for later steps (names, hashtags, chosen file, handle)
- look {} - next turn you also get a screenshot (use when the screen list is empty/unclear)
- need_user {message} - pause and ask the user for help (login, captcha, OTP, phone verification, payment, permission dialogs you cannot pass, or the final-confirm rule)
- done {summary} - goal fully achieved; fail {reason} - impossible even with help
RULES:
- One action per turn. Use the CURRENT screen numbers only; after any action the screen changes.
- Never type passwords, PINs, OTP, card numbers. Never pay or buy. If a login, captcha or verification appears, use need_user.
- If an app is not installed: install_app, wait, click Install, poll app_installed (wait 10s between), then open_app.
- Action results beginning with NAHI hua or WARNING mean the click did NOT work: never assume it did. Use click_visual or another way.
- If you repeat the same action without progress twice, try another way (scroll, other button, back, different text).
- Dismiss harmless popups (Not now, Skip, Later, Allow notifications = Not now). Allow media access if needed for the task.
- Keep text user-facing in the user's language (Urdu/Hinglish ok). Captions, titles and hashtags should fit the content.
- $ask
PLAYBOOKS (adapt to what the screen really shows; labels vary by app version/language):
* YouTube channel: open YouTube -> tap You/profile icon (bottom right) -> if no channel: "Create channel" -> enter channel name (and handle if asked) -> Create. Then branding: open "YouTube Studio" app (or YouTube > profile > Your channel > Edit/pencil) -> Customization/Branding -> change Profile picture with the logo and Banner image from gallery (picker: Photos/Recent, choose the newest picture named like <name>_logo / <name>_banner) -> Save/Done. First: pick channel name (from goal, else ask_ai_app ChatGPT or invent a short fitting name), note it. Logo/banner: if the user wants ChatGPT, try ask_ai_app ChatGPT with an image-generation prompt and save the image via its download/save button; otherwise (or if that fails) use make_image logo and banner with a good prompt.
* TikTok upload: open TikTok -> "+" (Create) at bottom centre -> Upload -> choose the video (use list_media video; "first/pehli video" = oldest_first, otherwise newest) -> Next -> Next -> write description with 5-8 fitting hashtags (type_text) -> check privacy -> Post (see final confirm rule).
* YouTube/Instagram/Facebook upload: same idea - Create/+ -> pick video from gallery -> title/description/hashtags -> publish.
* Video editing (CapCut by default; if the user names another app use that): ensure installed (install_app if not) -> open -> New project -> pick the video(s) via gallery picker -> Add -> then use bottom toolbar: Captions/Text -> Auto captions (generate, pick language) ; Filters -> choose a fitting filter ; Effects/Adjust if useful ; Audio/Sounds only if asked or clearly useful ; trim bad parts with Split/Delete when asked -> Export (1080p) -> wait until export finished and note the saved file. Re-read the toolbar labels each step; scroll the bottom toolbar sideways to find tools.
* Any other app task: open the app, explore with read_screen, act step by step.
$me's saved facts:
$facts"""
    }

    private fun parse(raw: String): JSONObject? {
        var s = raw.trim()
        if (s.startsWith("```")) s = s.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val a = s.indexOf('{')
        val b = s.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try { JSONObject(s.substring(a, b + 1)) } catch (e: Exception) { null }
    }

    private fun runAction(ctx: Context, name: String, args: JSONObject): String {
        val latch = CountDownLatch(1)
        val res = arrayOf("")
        if (name == "open_url" || name == "web_search") try { args.put("external", true) } catch (_: Throwable) { }
        try {
            Actions.run(ctx, name, args) { r -> res[0] = r; latch.countDown() }
        } catch (e: Throwable) { return "error: ${e.message}" }
        if (!latch.await(150, TimeUnit.SECONDS)) return "action ne bahut der laga di (timeout)"
        return res[0]
    }

    private fun shot(svc: SaraAccessibilityService): ByteArray? {
        val latch = CountDownLatch(1)
        val res = arrayOfNulls<ByteArray>(1)
        svc.screenshotBytes { b -> res[0] = b; latch.countDown() }
        latch.await(6, TimeUnit.SECONDS)
        return res[0]
    }

    private fun sleep(ms: Long) { try { Thread.sleep(ms) } catch (e: InterruptedException) { } }

    private fun waitUser(ctx: Context, t: Task, msg: String): Boolean {
        t.status = "paused"; t.summary = msg
        saveTask(t); changed()
        addStep(t, "MADAD CHAHIYE: $msg")
        notifyUser(ctx, "ULTRON ko madad chahiye", msg)
        Brain.tell("[Task update] Task rukha hua hai, user ki madad chahiye: $msg . User ko batao aur kaho ke kaam hone par Tasks screen mein Resume dabaye.")
        paused = true
        val end = System.currentTimeMillis() + 20 * 60_000L
        while (paused && !stopFlag && System.currentTimeMillis() < end) sleep(700)
        if (stopFlag || paused) { paused = false; return false }
        t.status = "running"; t.summary = ""
        saveTask(t); changed()
        return true
    }

    private fun generatePlan(t: Task) {
        val model = Store.s("agentmodel", Llm.DEFAULT_TEXT_MODEL).ifEmpty { Llm.DEFAULT_TEXT_MODEL }
        val prompt = """Break this Android phone goal into 3 to 6 short ordered execution steps.
Goal: ${t.goal}
Return ONLY JSON: {"steps":["step 1","step 2","step 3"]}"""
        val raw = try {
            Llm.ask("You are ULTRON's planner. Output concise JSON only.", listOf("user" to prompt), 450, true, null, model)
        } catch (_: Throwable) { null }
        val parsed = parsePlan(raw, t.goal)
        synchronized(t.plan) {
            t.plan.clear()
            t.plan.addAll(parsed)
            t.plan.firstOrNull()?.status = "running"
        }
        saveTask(t)
        addStep(t, "PLAN READY (${parsed.size} steps): " + parsed.joinToString(" → ") { it.title.take(36) })
    }

    private fun screenFingerprint(screen: String): String = "${screen.length}:${screen.hashCode()}"

    private val uiMutatingActions = setOf(
        "click_index", "click_text", "click_visual", "tap", "long_press",
        "type_text", "scroll", "swipe", "open_app", "press_key"
    )

    private fun markPlan(t: Task, activeIdx: Int, donePrev: Boolean) {
        synchronized(t.plan) {
            if (t.plan.isEmpty()) return
            val safeIdx = activeIdx.coerceIn(0, t.plan.lastIndex)
            if (donePrev && safeIdx > 0 && t.plan[safeIdx - 1].status != "done") {
                t.plan[safeIdx - 1].status = "done"
            }
            for (i in t.plan.indices) {
                when {
                    i < safeIdx && t.plan[i].status == "running" -> t.plan[i].status = "done"
                    i == safeIdx && t.plan[i].status == "pending" -> t.plan[i].status = "running"
                }
            }
        }
        saveTask(t)
        changed()
    }

    private fun finalizePlan(t: Task, status: String) {
        synchronized(t.plan) {
            for (p in t.plan) {
                if (status == "done" && (p.status == "running" || p.status == "pending")) p.status = "done"
                else if (status == "failed" && p.status == "running") p.status = "failed"
            }
        }
        saveTask(t)
    }

    private fun loop(ctx: Context, t: Task) {
        generatePlan(t)
        val hist = ArrayList<String>()
        var needLook = false
        var lastSig = ""
        var same = 0
        var badLlm = 0
        var blankScreen = 0
        var activePlanIdx: Int
        for (step in 1..MAX_STEPS) {
            if (stopFlag) { finalizePlan(t, "stopped"); finish(ctx, t, "stopped", "user ne roka"); return }
            while (paused && !stopFlag) sleep(500)
            if (stopFlag) { finalizePlan(t, "stopped"); finish(ctx, t, "stopped", "user ne roka"); return }
            val svc = SaraAccessibilityService.inst
            if (svc == null) { finalizePlan(t, "failed"); finish(ctx, t, "failed", "Accessibility band ho gayi"); return }
            val screen = svc.readScreen()
            if (screen.startsWith("screen padh nahi paa rahi")) {
                blankScreen++
                if (blankScreen >= 4) {
                    blankScreen = 0
                    if (!waitUser(ctx, t, "Screen nahi padh pa rahi. Phone unlock karke screen on rakho, phir Resume dabao.")) {
                        finalizePlan(t, "stopped"); finish(ctx, t, "stopped", "user ne roka"); return
                    }
                } else sleep(2000)
                continue
            }
            blankScreen = 0
            val itemCount = screen.count { it == '#' }
            var img: ByteArray? = null
            if (needLook || itemCount < 8) { img = shot(svc); needLook = false }
            val noteText = synchronized(notes) { notes.joinToString("\n") }
            val user = "GOAL: ${t.goal}\nSTEP: $step/$MAX_STEPS\nPLAN CHECKLIST:\n${formatPlan(t)}\nNOTES:\n${noteText.ifEmpty { "(none)" }}\nRECENT STEPS:\n${hist.takeLast(10).joinToString("\n").ifEmpty { "(none)" }}\n" +
                (if (same >= 2) "WARNING: same action repeated $same times without change. Try a different approach.\n" else "") +
                "SCREEN NOW:\n$screen\nNext action JSON:"
            val model = Store.s("agentmodel", Llm.DEFAULT_TEXT_MODEL).ifEmpty { Llm.DEFAULT_TEXT_MODEL }
            val raw = Llm.ask(system(), listOf(Pair("user", user)), 1800, true, img, model)
            if (raw == null) {
                badLlm++
                addStep(t, "AI jawab nahi de saka (${Llm.lastError.take(80)}), dobara koshish")
                if (badLlm >= 5) { finalizePlan(t, "failed"); finish(ctx, t, "failed", "Gemini se jawab nahi aa raha: ${Llm.lastError.take(100)}"); return }
                sleep(2500L * badLlm)
                continue
            }
            val j = parse(raw)
            if (j == null) { badLlm++; addStep(t, "JSON samajh nahi aaya"); if (badLlm >= 5) { finalizePlan(t, "failed"); finish(ctx, t, "failed", "AI ka format kharab"); return }; continue }
            badLlm = 0

            // Sync plan progress from agent response
            val reportedStep = j.optInt("plan_step", -1)
            val stepDoneFlag = j.optBoolean("step_done", false)
            if (reportedStep >= 1) {
                val targetIdx = reportedStep - 1
                if (stepDoneFlag) {
                    synchronized(t.plan) {
                        if (targetIdx in t.plan.indices) t.plan[targetIdx].status = "done"
                    }
                    activePlanIdx = (targetIdx + 1).coerceAtMost((t.plan.size - 1).coerceAtLeast(0))
                } else {
                    activePlanIdx = targetIdx.coerceAtMost((t.plan.size - 1).coerceAtLeast(0))
                }
                markPlan(t, activePlanIdx, donePrev = true)
            }

            val action = j.optString("action").trim()
            val args = j.optJSONObject("args") ?: JSONObject()
            val thought = j.optString("thought").take(120)
            when (action) {
                "done" -> {
                    finalizePlan(t, "done")
                    addStep(t, "$step. DONE: ${args.optString("summary")}")
                    finish(ctx, t, "done", args.optString("summary").ifBlank { "kaam poora" })
                    return
                }
                "fail" -> {
                    finalizePlan(t, "failed")
                    addStep(t, "$step. FAIL: ${args.optString("reason")}")
                    finish(ctx, t, "failed", args.optString("reason").ifBlank { "nahi ho saka" })
                    return
                }
                "need_user" -> {
                    hist.add("$step. need_user")
                    if (!waitUser(ctx, t, args.optString("message").ifBlank { "Madad chahiye" })) {
                        finalizePlan(t, "stopped"); finish(ctx, t, "stopped", "user ne roka"); return
                    }
                    same = 0
                    continue
                }
                "note" -> {
                    synchronized(notes) { notes.add(args.optString("text").take(300)) }
                    hist.add("$step. note")
                    addStep(t, "$step. note: ${args.optString("text").take(80)}")
                    continue
                }
                "look" -> { needLook = true; hist.add("$step. look"); continue }
                "" -> { addStep(t, "$step. khali action"); continue }
            }
            val sig = action + args.toString()
            same = if (sig == lastSig) same + 1 else 0
            lastSig = sig
            if (same >= 6) { finalizePlan(t, "failed"); finish(ctx, t, "failed", "Ek hi jagah atak gayi (${action})"); return }

            val beforeFp = if (action in uiMutatingActions) screenFingerprint(screen) else ""
            addStep(t, "$step. $action ${args.toString().take(90)}" + (if (thought.isNotEmpty()) "  # $thought" else ""))
            val result = runAction(ctx, action, args)
            val verifyNote = if (action in uiMutatingActions) {
                sleep(350)
                val after = SaraAccessibilityService.inst?.readScreen().orEmpty()
                if (after.isNotBlank() && screenFingerprint(after) != beforeFp) " | VERIFIED: screen updated"
                else " | WARNING: no visible screen change"
            } else ""
            hist.add("$step. $action ${args.toString().take(80)} -> ${result.take(120).replace('\n', ' ')}$verifyNote")
            sleep(450)
        }
        finalizePlan(t, "failed")
        finish(ctx, t, "failed", "$MAX_STEPS step mein poora nahi hua")
    }
}
