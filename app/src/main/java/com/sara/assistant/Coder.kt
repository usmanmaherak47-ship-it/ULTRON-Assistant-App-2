package com.sara.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Code Studio: badi, mukammal website / app / Python project khud banana.
 * Yojna (plan) -> har file alag likhna -> asli test (chhupa WebView + links + Python) -> galtiyan khud theek karna -> Termux/Chrome.
 * Maujooda project mein badlav (improve) aur dobara test (retest) bhi yahin.
 */
object Coder {
    class Job(val id: Long, var name: String, val goal: String, var stack: String, val mode: String,
              var status: String, var summary: String, val start: Long, var end: Long,
              val log: ArrayList<String>, val leftovers: ArrayList<String>)

    @Volatile var current: Job? = null
    @Volatile var listener: (() -> Unit)? = null
    @Volatile private var stopFlag = false
    @Volatile private var thread: Thread? = null
    private const val MAX_FILES = 24
    private val okExt = setOf("html", "css", "js", "json", "svg", "txt", "md", "py", "csv", "yaml", "yml", "xml", "webmanifest")
    private val reStr = Regex("""\"(\\.|[^\"\\\n])*\"|'(\\.|[^'\\\n])*'|`[^`]*`""")
    private val reCom = Regex("""/\*[\s\S]*?\*/|(?<![:"'])//[^\n]*""")
    private val reRef = Regex("""(?:href|src|action)\s*=\s*["']([^"'#?]+)""")
    private val reUrl = Regex("""url\(\s*["']?([^)"'#?\s]+)""")
    private val reBlock = Regex("""===\s*FILE:\s*(.+?)\s*===[ \t]*\r?\n([\s\S]*?)\r?\n===\s*END FILE\s*===""")

    val running: Boolean get() = thread?.isAlive == true

    // ---------------- prompts ----------------
    private const val PLAN_SYSTEM = """You are a senior full-stack engineer and UI designer planning a COMPLETE, professional project. It will be generated file by file and run on an Android phone (static files served from localhost, or Flask / Python inside Termux).
Return ONE JSON object only:
{"name":"kebab-case-name","title":"Display title","language":"ur|en|hi|...","stack":"static|flask|python","summary":"2-3 sentences",
 "features":["every concrete feature"],
 "design":{"style":"...","palette":["#hex"],"typography":"..."},
 "data":{"entities":[{"name":"products","fields":["id","name","price"]}],"storage":"localStorage via js/store.js"},
 "admin":{"path":"admin/index.html","user":"admin","pass":"admin123","sections":["dashboard","products","orders","messages","settings"]} or null,
 "images":[{"path":"images/hero.jpg","prompt":"...","size":"wide|square"}],
 "files":[{"path":"css/style.css","purpose":"..."}]}
RULES:
- Think like a real agency. The result must be a FULL website, not a demo. For business, shop, portfolio, blog, school, restaurant or similar sites plan at least 5 pages (home, about, services or products, gallery or blog, contact) with navigation, hero, features, testimonials, FAQ, contact form and footer. All text must be real and relevant, written in the requested language (never lorem ipsum).
- If the user asks for an admin panel, dashboard, login, CRUD, orders, or the site has changing content (products, posts, bookings, messages), include a full admin area: login page, dashboard with stats and simple charts drawn by hand (canvas or SVG), tables with search and sort, add/edit/delete forms, settings. Public pages must read the same data (js/store.js) so admin changes show instantly.
- Static stack: pure HTML/CSS/JS with NO external CDN, web fonts or remote images (phone may be offline). Data persists in localStorage, with realistic seed data created on first run in js/store.js. Admin login is client-side only.
- Flask stack: app.py (host 127.0.0.1, port 5000, sqlite3, routes, session login for admin, if __name__ == '__main__' guard), requirements.txt (flask only), templates/*.html, static/css and static/js.
- Python stack: main.py plus modules; it must run without user input (argparse defaults or a demo mode) and print clear results.
- Files: shared files first (css, js, data, app.py), pages after. Max 26 files, each under 40 KB. Relative paths only. List EVERY file needed, including every page linked from the navigation.
- images: at most 4, paths ending .jpg, only when they really help; every image path used by pages must be listed here.
- Choose a distinctive modern design (not generic): consistent palette, gradients, cards, shadows, smooth animations, mobile-first responsive.
- Make it POWERFUL, not basic: working dark/light theme toggle (saved in localStorage), live search/filter/sort where there is a list, form validation with inline errors and toast messages, modal dialogs, tabs/accordions, animated counters, scroll-reveal animations, a sticky responsive navbar with mobile menu, 404/empty states, SEO meta tags, and a PWA manifest.json. Plan up to 26 files.
Return JSON only."""

    private const val CODE_SYSTEM = """You are an expert developer writing ONE file of a larger project. Output ONLY the raw content of that file: no markdown fences, no explanations.
Quality bar:
- POWERFUL features in every page: scroll-reveal animations (IntersectionObserver), dark/light toggle saved in localStorage, form validation with inline errors and toast notifications, keyboard-accessible controls, semantic HTML with meta description and theme-color, respect prefers-reduced-motion, zero console errors.
- Complete, production quality. Never leave TODO, placeholders, 'coming soon' or lorem ipsum. Write real content in the project's language (for Urdu use dir="rtl", lang="ur" and a font stack like 'Noto Nastaliq Urdu','Noto Naskh Arabic','Segoe UI',serif).
- Mobile-first responsive layout, modern CSS (variables, flex/grid, gradients, soft shadows, rounded corners, hover and active states, smooth transitions, tasteful animations). Beautiful and consistent with the plan's design.
- EVERY button, link, tab, filter, modal, form, menu and counter must actually work. Wire events in JavaScript after DOMContentLoaded and check for null before using elements. Navigation links must point to real files of the plan with correct relative paths from THIS file's folder (for example ../css/style.css from admin/index.html).
- Reuse what already exists: use the exact ids, classes, function names and data keys of the files already written. Do not redefine the shared data layer; call it.
- No external libraries, CDNs, web fonts or remote images. Draw charts with canvas or SVG by hand. Use inline SVG for icons.
- Static projects keep data in localStorage through the shared store.js (seed realistic sample data on first run). Admin login is client-side (credentials from the plan).
- Python: valid Python 3, only the standard library (plus flask when the plan says so), handle errors, clear output.
- Keep the file under 40 KB and FINISH it completely (never stop in the middle)."""

    private const val FIX_SYSTEM = """You are a senior engineer fixing bugs in a generated project. You receive PROBLEMS (static checks and real browser or Python test errors) and the current files. Fix the root causes.
Return ONLY the corrected files in this exact format, one block per changed or newly created file, each with the COMPLETE file content:
=== FILE: path/to/file ===
<full file content>
=== END FILE ===
Rules: include only files you changed or must create (for a missing referenced file create it fully). Do not remove working features. Keep ids, classes and function names consistent across files. No commentary outside the blocks."""

    private const val IMPROVE_SYSTEM = """You are a senior engineer improving an EXISTING project. Decide exactly what to change for the user's request while keeping everything that already works.
Return ONE JSON object only:
{"summary":"what you will do","modify":[{"path":"existing/file","change":"precise description of the edit"}],"create":[{"path":"new/file","purpose":"..."}],"delete":["path"],"images":[{"path":"images/x.jpg","prompt":"...","size":"wide|square"}]}
Rules: touch the fewest files needed. A visual change (colours, layout) usually means the css plus a few pages. A new feature means its page or js plus links in the navigation of every page. Fix reported bugs at the root cause. Never delete index.html. Paths must be relative and valid."""

    // ---------------- history ----------------
    private fun hfile() = File(Store.dir(), "coder.json")

    fun history(): List<Job> {
        val out = ArrayList<Job>()
        try {
            val a = JSONArray(hfile().readText())
            for (i in a.length() - 1 downTo 0) {
                val o = a.getJSONObject(i)
                val lg = ArrayList<String>()
                val la = o.optJSONArray("log")
                if (la != null) for (k in 0 until la.length()) lg.add(la.optString(k))
                out.add(Job(o.optLong("id"), o.optString("name"), o.optString("goal"), o.optString("stack"), o.optString("mode"),
                    o.optString("status"), o.optString("summary"), o.optLong("start"), o.optLong("end"), lg, ArrayList()))
            }
        } catch (e: Exception) { }
        return out
    }

    @Synchronized private fun save(j: Job) {
        try {
            val a = try { JSONArray(hfile().readText()) } catch (e: Exception) { JSONArray() }
            val n = JSONArray()
            for (i in 0 until a.length()) if (a.getJSONObject(i).optLong("id") != j.id) n.put(a.get(i))
            val lg = JSONArray()
            synchronized(j.log) { for (s in j.log.takeLast(80)) lg.put(s) }
            n.put(JSONObject().put("id", j.id).put("name", j.name).put("goal", j.goal).put("stack", j.stack).put("mode", j.mode)
                .put("status", j.status).put("summary", j.summary).put("start", j.start).put("end", j.end).put("log", lg))
            val m = JSONArray()
            for (i in maxOf(0, n.length() - 15) until n.length()) m.put(n.get(i))
            hfile().writeText(m.toString())
        } catch (e: Exception) { }
    }

    private fun changed() { try { listener?.invoke() } catch (e: Exception) { } }

    private fun log(j: Job, s: String) {
        synchronized(j.log) { j.log.add(s.take(220)); while (j.log.size > 200) j.log.removeAt(0) }
        TaskService.update(j.name.ifBlank { "project" }, s)
        changed()
    }

    // ---------------- control ----------------
    fun detectStack(ctx: Context, n: String): String {
        val t = Sites.tree(ctx, n).map { it.first }
        return when {
            t.contains("app.py") && t.any { it.startsWith("templates/") } -> "flask"
            t.any { it.endsWith(".py") } && t.none { it.endsWith(".html") } -> "python"
            else -> "static"
        }
    }

    /** mode: build | improve | retest */
    fun start(ctx: Context, goal: String, name: String, stack: String, mode: String): String {
        val g = goal.trim()
        if (g.isEmpty() && mode != "retest") return "likho kya banana ya badalna hai"
        if (running) return "Pehle se ek project ban raha hai (${current?.name}). Roko ya khatam hone do."
        if (!Llm.hasAnyKey()) return "Pehle Settings → AI & Accounts mein Gemini ya OpenRouter API key daalo"
        val app = ctx.applicationContext
        var st = when (stack.lowercase()) { "flask" -> "flask"; "python" -> "python"; else -> "static" }
        val n: String
        if (mode == "build") n = if (name.isBlank()) "" else Sites.clean(name)
        else {
            n = Sites.resolve(app, name) ?: return "project nahi mila. Code Studio mein dekho ya pehle naya banao."
            st = detectStack(app, n)
        }
        val job = Job(System.currentTimeMillis(), n, g.ifEmpty { "dobara jaanch" }, st, mode, "running", "", System.currentTimeMillis(), 0L, ArrayList(), ArrayList())
        current = job
        stopFlag = false
        try { app.startForegroundService(Intent(app, TaskService::class.java)) } catch (e: Exception) { }
        Memory.journal("coder", "$mode shuru: ${g.take(120)}")
        val th = Thread { try { runJob(app, job) } catch (e: Throwable) { finish(app, job, "failed", "error: ${e.message ?: e.javaClass.simpleName}") } }
        thread = th
        th.start()
        changed()
        return when (mode) {
            "improve" -> "Project '$n' mein badlav shuru ho gaya. Background mein kai minute lagenge; purani copy mehfooz hai."
            "retest" -> "Project '$n' ki dobara jaanch shuru."
            else -> "Mukammal project background mein ban raha hai (plan, har file, test, galtiyan theek karna). 5 se 20 minute lag sakte hain. Code Studio mein progress dekho."
        }
    }

    fun stop() { stopFlag = true }

    fun statusText(): String {
        val j = current ?: return "koi project nahi ban raha"
        val last = synchronized(j.log) { j.log.takeLast(5).joinToString("\n") }
        return "Project: ${j.name.ifBlank { "(naam tay ho raha hai)" }} | ${j.mode} | ${j.status}${if (j.summary.isNotBlank()) " - " + j.summary else ""}\n$last"
    }

    private fun runJob(ctx: Context, job: Job) {
        when (job.mode) {
            "improve" -> improve(ctx, job)
            "retest" -> retest(ctx, job)
            else -> build(ctx, job)
        }
    }

    private fun finish(ctx: Context, job: Job, status: String, summary: String) {
        job.status = status
        job.summary = summary
        job.end = System.currentTimeMillis()
        save(job)
        thread = null
        Memory.journal("coder", "$status: ${job.name} - ${summary.take(160)}")
        Mind.recordProject(job.name, job.stack.ifBlank { "project" }, "$status: ${summary.take(300)}")
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("sara_task", "ULTRON tasks", NotificationManager.IMPORTANCE_HIGH))
            nm.notify(7002, Notification.Builder(ctx, "sara_task").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(if (status == "done") "Project tayyar: ${job.name}" else "Project ruka: ${job.name}")
                .setContentText(summary.take(100)).setStyle(Notification.BigTextStyle().bigText(summary.take(700))).setAutoCancel(true).build())
        } catch (e: Exception) { }
        Brain.tell("[Code Studio] Project '${job.name}' $status. ${summary.take(500)} . User ko Urdu mein chhota sa batao: kya bana, kahan hai.")
        if (!Tasks.running) try { ctx.stopService(Intent(ctx, TaskService::class.java)) } catch (e: Exception) { }
        changed()
    }

    // ---------------- helpers ----------------
    private fun model(): String = Store.s("codermodel", Llm.DEFAULT_TEXT_MODEL).ifEmpty { Llm.DEFAULT_TEXT_MODEL }

    private fun gen(system: String, user: String, maxTokens: Int, json: Boolean = false): String? {
        for (i in 0 until 2) {
            if (stopFlag) return null
            val r = Llm.ask(system, listOf(Pair("user", user)), maxTokens, json, null, model())
            if (r != null) return r
            try { Thread.sleep(3000) } catch (e: InterruptedException) { }
        }
        return null
    }

    private fun parseJson(raw: String): JSONObject? {
        var s = raw.trim()
        if (s.startsWith("```")) s = s.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val a = s.indexOf('{')
        val b = s.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try { JSONObject(s.substring(a, b + 1)) } catch (e: Exception) { null }
    }

    private fun clean(s: String): String {
        var t = s.trim()
        if (t.startsWith("```")) {
            t = t.substringAfter('\n', "")
            val e = t.trimEnd()
            if (e.endsWith("```")) t = e.removeSuffix("```")
        }
        return t.trim('\n', '\r')
    }

    private fun validPath(p: String): Boolean {
        if (p.isEmpty() || p.length > 80 || p.contains("..") || p.startsWith("/")) return false
        if (!Regex("^[A-Za-z0-9_][A-Za-z0-9_./-]*$").matches(p)) return false
        return p.substringAfterLast('.', "").lowercase() in okExt
    }

    private fun isText(p: String) = p.substringAfterLast('.', "").lowercase() in okExt

    private fun planFiles(plan: JSONObject, stack: String): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>()
        val arr = plan.optJSONArray("files")
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val p = o.optString("path").trim()
            if (validPath(p) && !out.containsKey(p)) out[p] = o.optString("purpose")
        }
        if (stack == "static" && !out.containsKey("index.html")) out["index.html"] = "Home page"
        if (stack == "flask" && !out.containsKey("app.py")) out["app.py"] = "Flask application"
        val all = out.entries.map { Pair(it.key, it.value) }.take(MAX_FILES)
        val shared = all.filter { !it.first.endsWith(".html") }
        val pages = all.filter { it.first.endsWith(".html") }
            .sortedBy { if (it.first == "index.html") 0 else if (it.first.contains("admin")) 2 else 1 }
        return shared + pages
    }

    private fun makeImages(ctx: Context, job: Job, name: String, plan: JSONObject) {
        val arr = plan.optJSONArray("images") ?: return
        var made = 0
        for (i in 0 until arr.length()) {
            if (made >= 4 || stopFlag) break
            val o = arr.optJSONObject(i) ?: continue
            var p = o.optString("path").trim()
            if (!p.startsWith("images/")) continue
            p = p.substringBeforeLast('.') + ".jpg"
            if (!validPathImg(p)) continue
            o.put("path", p)
            val sq = o.optString("size") == "square"
            val w = if (sq) 1024 else 1280
            val h = if (sq) 1024 else 720
            log(job, "Tasveer ban rahi hai: $p")
            val bmp = Img.generate(o.optString("prompt"), w, h) ?: Img.fallback(plan.optString("title", name), w, h)
            if (Sites.writeBitmap(ctx, name, p, bmp)) made++
        }
    }

    private fun validPathImg(p: String) = p.length < 60 && !p.contains("..") && Regex("^images/[A-Za-z0-9_-]+\\.jpg$").matches(p)

    private fun writeOne(ctx: Context, job: Job, plan: JSONObject, path: String, purpose: String, written: Map<String, String>): String? {
        val sb = StringBuilder()
        var budget = 45_000
        for ((p, c) in written) {
            val piece = c.take(7000)
            if (budget < piece.length) break
            sb.append("--- ").append(p).append(" ---\n").append(piece).append("\n")
            budget -= piece.length
        }
        val user = "PROJECT PLAN:\n${plan.toString(1)}\n\nFILES ALREADY WRITTEN (use their real ids, classes, function names, data keys):\n" +
            "${sb.toString().ifEmpty { "(none yet)" }}\n\nNOW WRITE THIS FILE COMPLETELY: $path\nPurpose: $purpose\nOutput ONLY the raw content of $path."
        val r = gen(CODE_SYSTEM, user, 24000) ?: return null
        val c = clean(r)
        if (c.length < 20) return null
        if (!Sites.writeFile(ctx, job.name, path, c)) return null
        return c
    }

    // ---------------- build ----------------
    private fun build(ctx: Context, job: Job) {
        log(job, "1/5 Plan bana raha hoon (pages, features, design)...")
        val planRaw = gen(PLAN_SYSTEM, "USER REQUEST:\n${job.goal}\n\nSTACK: ${job.stack}\nREQUESTED NAME: ${job.name.ifBlank { "(choose a good one)" }}", 8000, true)
        if (planRaw == null) { finish(ctx, job, "failed", "Plan nahi ban saka: ${Llm.lastError.take(100)}"); return }
        val plan = parseJson(planRaw)
        if (plan == null) { finish(ctx, job, "failed", "Plan ka format kharab aaya, dobara koshish karo"); return }
        val st = plan.optString("stack")
        if (job.name.isBlank() && (st == "flask" || st == "python") && job.stack == "static") job.stack = st
        var name = if (job.name.isNotBlank()) job.name else Sites.clean(plan.optString("name", "my-site"))
        val base = name
        var k = 2
        while (File(Sites.dir(ctx), name).exists()) { name = "$base-$k"; k++ }
        job.name = name
        File(Sites.dir(ctx), name).mkdirs()
        val files = planFiles(plan, job.stack)
        if (files.isEmpty()) { finish(ctx, job, "failed", "Plan mein koi file nahi thi"); return }
        log(job, "Plan tayyar: ${plan.optString("title")} | ${files.size} files")
        makeImages(ctx, job, name, plan)
        val written = LinkedHashMap<String, String>()
        for ((i, f) in files.withIndex()) {
            if (stopFlag) { finish(ctx, job, "stopped", "user ne roka (${written.size} files ban chuki thin)"); return }
            log(job, "2/5 File ${i + 1}/${files.size}: ${f.first}")
            val c = writeOne(ctx, job, plan, f.first, f.second, written)
            if (c == null) log(job, "  ${f.first} nahi ban saka, aage badh raha hoon") else written[f.first] = c
        }
        if (written.isEmpty()) { finish(ctx, job, "failed", "Koi file nahi ban saka: ${Llm.lastError.take(80)}"); return }
        verifyAndFix(ctx, job, plan.toString())
        if (stopFlag) { finish(ctx, job, "stopped", "user ne roka"); return }
        wrapUp(ctx, job, plan)
    }

    // ---------------- improve / retest ----------------
    private fun improve(ctx: Context, job: Job) {
        val n = job.name
        Sites.backup(ctx, n)
        log(job, "Purani copy mehfooz kar li (Pichla version wapas se mil jayegi)")
        val tree = Sites.tree(ctx, n)
        val sb = StringBuilder()
        for ((p, size) in tree) sb.append(p).append(" (").append(size).append(" bytes)\n")
        sb.append("\nFILE CONTENTS (smaller files first):\n")
        var budget = 70_000
        for ((p, _) in tree.sortedBy { it.second }) {
            if (!isText(p)) continue
            val c = Sites.readFile(ctx, n, p) ?: continue
            val piece = c.take(9000)
            if (budget < piece.length) break
            sb.append("--- ").append(p).append(" ---\n").append(piece).append("\n")
            budget -= piece.length
        }
        log(job, "1/4 Yojna bana raha hoon (kya badalna hai)...")
        val raw = gen(IMPROVE_SYSTEM, "REQUEST:\n${job.goal}\n\nSTACK: ${job.stack}\nPROJECT FILES:\n$sb", 8000, true)
        if (raw == null) { finish(ctx, job, "failed", "Yojna nahi ban saka: ${Llm.lastError.take(100)}"); return }
        val plan = parseJson(raw)
        if (plan == null) { finish(ctx, job, "failed", "Yojna ka format kharab aaya"); return }
        log(job, "Yojna: ${plan.optString("summary").take(150)}")
        makeImages(ctx, job, n, plan)
        val existing = LinkedHashMap<String, String>()
        for ((p, _) in tree.sortedBy { it.second }.take(14)) if (isText(p)) Sites.readFile(ctx, n, p)?.let { existing[p] = it }
        var changedCount = 0
        val mod = plan.optJSONArray("modify") ?: JSONArray()
        for (i in 0 until mod.length()) {
            if (stopFlag) { finish(ctx, job, "stopped", "user ne roka"); return }
            val o = mod.optJSONObject(i) ?: continue
            val p = o.optString("path").trim()
            val cur = if (validPath(p)) Sites.readFile(ctx, n, p) else null
            if (cur == null) continue
            log(job, "2/4 Badal raha hoon: $p")
            val user = "USER REQUEST:\n${job.goal}\n\nCHANGE FOR THIS FILE:\n${o.optString("change")}\n\nPROJECT FILES: ${tree.joinToString { it.first }}\n\nCURRENT $p:\n$cur\n\nReturn the FULL new content of $p only, raw, no fences."
            val r = gen(CODE_SYSTEM, user, 24000)
            val c = if (r != null) clean(r) else ""
            if (c.length > 20 && Sites.writeFile(ctx, n, p, c)) { changedCount++; existing[p] = c } else log(job, "  $p nahi badal saki")
        }
        val cr = plan.optJSONArray("create") ?: JSONArray()
        for (i in 0 until cr.length()) {
            if (stopFlag) { finish(ctx, job, "stopped", "user ne roka"); return }
            val o = cr.optJSONObject(i) ?: continue
            val p = o.optString("path").trim()
            if (!validPath(p)) continue
            log(job, "3/4 Nayi file: $p")
            val c = writeOne(ctx, job.also { it.name = n }, plan, p, o.optString("purpose"), existing)
            if (c != null) { changedCount++; existing[p] = c }
        }
        val del = plan.optJSONArray("delete") ?: JSONArray()
        for (i in 0 until del.length()) { val p = del.optString(i); if (p != "index.html" && validPath(p) && Sites.deleteFile(ctx, n, p)) changedCount++ }
        if (changedCount == 0) { finish(ctx, job, "failed", "Koi badlav nahi ho saka. Request mein aur detail do."); return }
        verifyAndFix(ctx, job, plan.toString())
        if (stopFlag) { finish(ctx, job, "stopped", "user ne roka"); return }
        wrapUp(ctx, job, plan)
    }

    private fun retest(ctx: Context, job: Job) {
        Sites.backup(ctx, job.name)
        verifyAndFix(ctx, job, "{\"title\":\"${job.name}\"}")
        if (stopFlag) { finish(ctx, job, "stopped", "user ne roka"); return }
        wrapUp(ctx, job, JSONObject())
    }

    // ---------------- verify + fix ----------------
    private fun verifyAndFix(ctx: Context, job: Job, planStr: String) {
        for (round in 1..3) {
            if (stopFlag) return
            log(job, "${if (job.mode == "build") "3/5" else "4/4"} Jaanch (round $round): files, links aur asli test...")
            val problems = verify(ctx, job)
            if (problems.isEmpty()) { log(job, "Jaanch safal: koi masla nahi mila"); return }
            log(job, "${problems.size} masle mile: ${problems.first().take(80)}")
            if (round == 3) { job.leftovers.addAll(problems.take(6)); return }
            log(job, "4/5 Theek kar raha hoon...")
            if (!fix(ctx, job, planStr, problems)) { job.leftovers.addAll(problems.take(6)); log(job, "Fix nahi ho saka"); return }
        }
    }

    private fun resolveRef(from: String, ref: String): String? {
        val r = ref.trim()
        if (r.isEmpty() || r.startsWith("http") || r.startsWith("//") || r.startsWith("data:") || r.startsWith("mailto:") ||
            r.startsWith("tel:") || r.startsWith("javascript:") || r.contains("{") || r.contains("+") || r.contains("<")) return null
        val base = if (r.startsWith("/")) "" else from.substringBeforeLast('/', "")
        val parts = ArrayList<String>()
        val full = if (base.isEmpty()) r.trimStart('/') else "$base/$r"
        for (seg in full.split("/")) {
            when (seg) {
                "", "." -> { }
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(seg)
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString("/")
    }

    private fun missingRefs(path: String, content: String, all: Set<String>): List<String> {
        val out = ArrayList<String>()
        val refs = ArrayList<String>()
        if (path.endsWith(".html")) for (m in reRef.findAll(content)) refs.add(m.groupValues[1])
        for (m in reUrl.findAll(content)) refs.add(m.groupValues[1])
        for (r in refs) {
            val t = resolveRef(path, r) ?: continue
            if (t in all || "$t/index.html" in all) continue
            out.add("$path mein '$r' likha hai par file '$t' project mein nahi hai")
        }
        return out.distinct()
    }

    private fun unbalanced(c: String): Boolean {
        val s = c.replace(reStr, "\"\"").replace(reCom, "")
        return s.count { it == '{' } != s.count { it == '}' } || s.count { it == '(' } != s.count { it == ')' }
    }

    private fun termuxReady(ctx: Context) = Store.b("termuxon", true) && Termux.installed(ctx) && Termux.permitted(ctx) && !Privacy.locked()

    fun mirrorProject(ctx: Context, n: String): String {
        if (!termuxReady(ctx)) return "Termux ready nahi"
        val err = Termux.putFile(ctx, "\$HOME/sara_sites/$n.zip", Sites.zipProject(ctx, n))
        if (err.isNotEmpty()) return err
        val r = Termux.run(ctx, "mkdir -p \"\$HOME/sara_sites/$n\" && cd \"\$HOME/sara_sites/$n\" && unzip -oq \"\$HOME/sara_sites/$n.zip\" && rm -f \"\$HOME/sara_sites/$n.zip\" && echo ULTRON_OK")
        return if (r.contains("ULTRON_OK")) "" else r
    }

    private fun pyProblems(ctx: Context, job: Job, paths: List<String>): List<String> {
        val out = ArrayList<String>()
        if (!termuxReady(ctx)) { log(job, "Python ki jaanch ke liye Termux chahiye, chhodi"); return out }
        val err = mirrorProject(ctx, job.name)
        if (err.isNotEmpty()) { log(job, "Termux mein copy nahi hui: ${err.take(80)}"); return out }
        val dir = "cd \"\$HOME/sara_sites/${job.name}\" && "
        fun bad(r: String) = r.contains("Traceback") || r.contains("SyntaxError") || r.contains("Error:") || r.contains("ModuleNotFoundError")
        for (p in paths.filter { it.endsWith(".py") }.take(12)) {
            val r = Termux.run(ctx, dir + "python -m py_compile \"$p\" 2>&1 | head -12")
            if (bad(r)) out.add("$p: ${r.take(300)}")
        }
        if (job.stack == "flask") {
            val r = Termux.run(ctx, dir + "pip install -q -r requirements.txt 2>&1 | tail -3; python -c 'import app' 2>&1 | tail -15")
            if (bad(r)) out.add("app.py import: ${r.take(400)}")
        } else if (job.stack == "python" && "main.py" in paths) {
            val r = Termux.run(ctx, dir + "timeout 15 python main.py 2>&1 | tail -25")
            if (bad(r)) out.add("main.py chalane par: ${r.take(400)}")
        }
        return out
    }

    private fun verify(ctx: Context, job: Job): List<String> {
        val out = ArrayList<String>()
        val tree = Sites.tree(ctx, job.name)
        val paths = tree.map { it.first }.toSet()
        for ((p, size) in tree) {
            if (!isText(p)) continue
            if (size == 0L) { out.add("$p khali hai"); continue }
            val c = Sites.readFile(ctx, job.name, p) ?: continue
            if (p.endsWith(".html") && job.stack != "flask" && !c.contains("</html>", true)) out.add("$p adhoori lagti hai (</html> nahi, shayad beech mein kat gayi)")
            if ((p.endsWith(".js") || p.endsWith(".css")) && unbalanced(c)) out.add("$p ke brackets barabar nahi (adhoori ya galat file)")
            if (job.stack == "static" && (p.endsWith(".html") || p.endsWith(".css"))) out.addAll(missingRefs(p, c, paths))
        }
        if (job.stack == "static") {
            val pages = paths.filter { it.endsWith(".html") }.sortedBy { if (it == "index.html") 0 else if (it.contains("admin")) 2 else 1 }.take(10)
            if (Sites.ensureServer(ctx) > 0) {
                for (pg in pages) {
                    if (stopFlag) break
                    log(job, "  asli test: $pg")
                    val r = WebCheck.check(ctx, Sites.url(job.name) + pg)
                    for (e in r.errors) out.add("$pg: $e")
                }
            } else out.add("local server start nahi hua, asli test nahi ho saka")
        } else out.addAll(pyProblems(ctx, job, paths.toList()))
        return out.distinct().take(25)
    }

    private fun parseBlocks(r: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (m in reBlock.findAll(r)) out.add(Pair(m.groupValues[1].trim(), clean(m.groupValues[2])))
        return out
    }

    private fun fix(ctx: Context, job: Job, planStr: String, problems: List<String>): Boolean {
        val tree = Sites.tree(ctx, job.name)
        val wanted = LinkedHashSet<String>()
        for (pr in problems) for ((p, _) in tree) if (isText(p) && (pr.contains(p) || pr.contains(p.substringAfterLast('/')))) wanted.add(p)
        if (wanted.isEmpty()) for ((p, _) in tree.sortedBy { it.second }) if (isText(p)) wanted.add(p)
        val sb = StringBuilder()
        var budget = 80_000
        for (p in wanted) {
            val c = Sites.readFile(ctx, job.name, p) ?: continue
            val piece = c.take(30000)
            if (budget < piece.length) break
            sb.append("=== FILE: ").append(p).append(" ===\n").append(piece).append("\n=== END FILE ===\n")
            budget -= piece.length
        }
        val user = "PROJECT PLAN (summary):\n${planStr.take(6000)}\n\nPROBLEMS FOUND:\n- ${problems.joinToString("\n- ")}\n\n" +
            "PROJECT FILE LIST: ${tree.joinToString { it.first }}\n\nCURRENT FILES:\n$sb\nReturn the corrected full files."
        val r = gen(FIX_SYSTEM, user, 30000) ?: return false
        var n = 0
        for ((p, c) in parseBlocks(r)) if (validPath(p) && c.length > 10 && Sites.writeFile(ctx, job.name, p, c)) { n++; log(job, "  theek/nayi: $p") }
        return n > 0
    }

    // ---------------- finish ----------------
    private fun wrapUp(ctx: Context, job: Job, plan: JSONObject) {
        val n = job.name
        log(job, "5/5 Aakhri kaam: zip, Termux copy, kholna...")
        val sb = StringBuilder()
        val files = Sites.tree(ctx, n).size
        sb.append("Project '$n' tayyar ($files files). ")
        val zip = Sites.savePublicZip(ctx, n, Sites.zipProject(ctx, n))
        if (zip.isNotEmpty()) sb.append("Zip: $zip. ")
        val m = mirrorProject(ctx, n)
        sb.append(if (m.isEmpty()) "Termux: ~/sara_sites/$n. " else "(Termux copy nahi hui: ${m.take(60)}) ")
        val admin = plan.optJSONObject("admin")
        if (admin != null) sb.append("Admin page: ${admin.optString("path")} (user ${admin.optString("user")} / pass ${admin.optString("pass")}, sirf is phone ke andar wali login). ")
        if (job.stack == "static") {
            Sites.ensureServer(ctx)
            sb.append(Sites.openPreview(ctx, Sites.url(n) + "?v=" + System.currentTimeMillis())).append(". ")
        } else if (job.stack == "flask" && m.isEmpty()) {
            Termux.run(ctx, "cd \"\$HOME/sara_sites/$n\" && pip install -q -r requirements.txt; python app.py", true)
            Thread { try { Thread.sleep(8000) } catch (e: InterruptedException) { }; Sites.openPreview(ctx, "http://localhost:5000") }.start()
            sb.append("Flask server Termux terminal mein chal raha hai; 8 second baad ULTRON ke browser panel mein http://localhost:5000 khulegi (na khule to panel mein asli error dikhega). ")
        }
        if (job.leftovers.isNotEmpty()) sb.append("Baqi masle (poori tarah theek nahi huay): ${job.leftovers.take(3).joinToString("; ") { it.take(90) }}. Code Studio se 'Sudhaaro' dabao. ")
        else sb.append("Asli test mein koi error nahi mila. ")
        finish(ctx, job, "done", sb.toString())
    }

    /** Maujooda project chalana / kholna */
    fun runProject(ctx: Context, name: String): String {
        val n = Sites.resolve(ctx, name) ?: return "project nahi mila"
        return when (detectStack(ctx, n)) {
            "flask" -> {
                val m = mirrorProject(ctx, n)
                if (m.isNotEmpty()) return "Termux ready nahi ya copy fail: ${m.take(80)}"
                Termux.run(ctx, "cd \"\$HOME/sara_sites/$n\" && pip install -q -r requirements.txt; python app.py", true)
                Thread { try { Thread.sleep(8000) } catch (e: InterruptedException) { }; Sites.openPreview(ctx, "http://localhost:5000") }.start()
                "Flask server Termux terminal mein chal raha hai; 8 second mein ULTRON ke browser panel mein http://localhost:5000 khulegi."
            }
            "python" -> {
                val m = mirrorProject(ctx, n)
                if (m.isNotEmpty()) return "Termux ready nahi ya copy fail: ${m.take(80)}"
                Termux.run(ctx, "cd \"\$HOME/sara_sites/$n\" && python main.py", true)
                "Python project Termux ke terminal mein chal gaya, wahan natija dekho."
            }
            else -> {
                if (Sites.ensureServer(ctx) < 0) return "local server start nahi hua"
                Sites.openPreview(ctx, Sites.url(n) + "?v=" + System.currentTimeMillis())
            }
        }
    }
}
