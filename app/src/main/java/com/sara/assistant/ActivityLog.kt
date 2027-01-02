package com.sara.assistant

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Sirf asli waqiyat: tool ka naam, URL, file, Termux command, error, waqt. Aakhri 200 yaad rehte hain
 * (app band hone par saaf; ye sirf memory mein hai). Koi farzi entry kabhi nahi likhi jati.
 */
object ActivityLog {
    enum class Kind { TOOL, URL, FILE, CMD, ERROR, INFO }
    data class Entry(val ts: Long, val kind: Kind, val text: String)

    private const val MAX = 200
    private val items = ArrayDeque<Entry>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    @Volatile var listener: (() -> Unit)? = null

    fun log(kind: Kind, text: String) {
        if (text.isBlank()) return
        synchronized(items) {
            items.addLast(Entry(System.currentTimeMillis(), kind, text.replace('\n', ' ').replace('\r', ' ').take(220)))
            while (items.size > MAX) items.removeFirst()
        }
        try { listener?.invoke() } catch (_: Throwable) { }
    }

    fun url(t: String) = log(Kind.URL, t)
    fun file(op: String, path: String) = log(Kind.FILE, "$op $path")
    fun cmd(t: String) = log(Kind.CMD, t)
    fun error(t: String) = log(Kind.ERROR, t)
    fun info(t: String) = log(Kind.INFO, t)

    /** Tool shuru hone par: naam aur sirf wo arguments jo nuksan-deh nahi (message ka text nahi). */
    fun tool(name: String, a: JSONObject) {
        val sb = StringBuilder(name)
        for (k in arrayOf("url", "query", "site", "name", "command", "file", "path", "app", "action", "direction", "goal")) {
            val v = a.optString(k, "")
            if (v.isNotBlank()) sb.append(' ').append(k).append('=').append(v.take(60))
        }
        val kind = when {
            name.startsWith("browser_") || name == "open_url" || name == "web_search" -> Kind.URL
            name == "termux_run" -> Kind.CMD
            name.contains("website") || name.contains("project") || name.endsWith("_app") || name == "build_apk" -> Kind.FILE
            else -> Kind.TOOL
        }
        log(kind, sb.toString())
        try { LearningMemory.recordAction(name) } catch (_: Throwable) { }
    }

    private val bad = Regex("^(NAHI|ERR|error|browser error|PREVIEW FAIL)|nahi (hua|mila|chala|ho saka)|\\bfail", RegexOption.IGNORE_CASE)

    fun result(name: String, r: String) {
        val one = r.trim().lineSequence().firstOrNull().orEmpty().take(110)
        if (one.isBlank()) return
        if (bad.containsMatchIn(one)) log(Kind.ERROR, "$name -> $one") else log(Kind.INFO, "$name -> $one")
    }

    fun snapshot(): List<Entry> = synchronized(items) { items.toList() }
    fun clear() { synchronized(items) { items.clear() }; try { listener?.invoke() } catch (_: Throwable) { } }
    fun time(e: Entry): String = fmt.format(Date(e.ts))
    fun asText(): String = snapshot().joinToString("\n") { "${time(it)} [${it.kind}] ${it.text}" }
}
