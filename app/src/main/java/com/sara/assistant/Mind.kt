package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ULTRON ki apni yaaddasht: apni diary (sabaq, faislay, khayal), banaye huay projects, aur chhote
 * steps mein bante hue bade kaam (missions). Sab phone ki file mein mehfooz; har session mein prompt se judta hai.
 */
object Mind {
    const val CREATOR = "Usman"
    private const val NOTES = "mind.json"
    private const val PROJ = "projects.json"
    private const val MISS = "missions.json"
    private val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())

    data class Note(val ts: Long, val kind: String, val text: String)

    // ------------------------------------------------------------------ diary
    @Synchronized fun note(kind: String, text: String): String {
        val t = text.trim()
        if (t.isBlank()) return "note khali hai"
        val a = Store.arr(NOTES)
        for (i in 0 until a.length()) if (a.optJSONObject(i)?.optString("t").equals(t, true)) return "ye note pehle se likha hai"
        a.put(JSONObject().put("ts", System.currentTimeMillis()).put("k", kind.trim().ifBlank { "idea" }.take(16)).put("t", t.take(500)))
        while (a.length() > 300) a.remove(0)
        Store.saveArr(NOTES, a)
        when (kind.trim()) {
            "decision" -> AiraMemory.capture("note:$t", "Faisla: $t", MemoryCategory.PROJECT_CONTEXT)
            "user" -> AiraMemory.capture("note:$t", t, MemoryCategory.USER_PREFERENCES)
            "lesson" -> AiraMemory.capture("note:$t", "Sabaq: $t", MemoryCategory.PROCEDURES)
        }
        return "diary mein likh liya"
    }

    /** Naya pehle. */
    fun notes(): List<Note> {
        val a = Store.arr(NOTES)
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Note(it.optLong("ts"), it.optString("k"), it.optString("t")) } }.reversed()
    }

    @Synchronized fun delNote(newestFirstIndex: Int) {
        val a = Store.arr(NOTES)
        val real = a.length() - 1 - newestFirstIndex
        if (real !in 0 until a.length()) return
        val n = JSONArray()
        for (i in 0 until a.length()) if (i != real) n.put(a.get(i))
        Store.saveArr(NOTES, n)
    }

    fun search(query: String, limit: Int = 12): String {
        val q = query.trim()
        val l = notes().filter { q.isEmpty() || it.text.contains(q, true) || it.kind.contains(q, true) }.take(limit)
        if (l.isEmpty()) return if (q.isEmpty()) "meri diary khali hai" else "'$q' se judi koi note nahi mili"
        return l.joinToString("\n") { "- [${it.kind}] ${it.text} (${fmt.format(Date(it.ts))})" }
    }

    // ------------------------------------------------------------------ projects
    @Synchronized fun recordProject(name: String, kind: String, summary: String) {
        if (name.isBlank()) return
        val a = Store.arr(PROJ)
        val n = JSONArray()
        var created = System.currentTimeMillis()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (o.optString("name").equals(name, true)) created = o.optLong("created", created) else n.put(o)
        }
        n.put(JSONObject().put("name", name).put("kind", kind).put("summary", summary.take(400)).put("created", created).put("ts", System.currentTimeMillis()))
        while (n.length() > 100) n.remove(0)
        Store.saveArr(PROJ, n)
        ActivityLog.info("project yaaddasht: $name ($kind)")
        AiraMemory.capture("project:$name", "Project $name ($kind): ${summary.take(400)}", MemoryCategory.PROJECT_CONTEXT, name)
    }

    fun projects(): List<JSONObject> {
        val a = Store.arr(PROJ)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.reversed()
    }

    fun projectsText(): String {
        val l = projects()
        if (l.isEmpty()) return "abhi tak koi project nahi banaya"
        return l.take(30).joinToString("\n") { "- ${it.optString("name")} (${it.optString("kind")}, ${fmt.format(Date(it.optLong("ts")))}): ${it.optString("summary").take(140)}" }
    }

    // ------------------------------------------------------------------ missions
    private fun missions(): JSONArray = Store.arr(MISS)

    fun activeMission(): JSONObject? {
        val a = missions()
        for (i in a.length() - 1 downTo 0) { val o = a.optJSONObject(i); if (o != null && o.optString("status") == "active") return o }
        return null
    }

    private fun saveMission(m: JSONObject) {
        val a = missions()
        val n = JSONArray()
        for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue; if (o.optLong("id") != m.optLong("id")) n.put(o) }
        n.put(m)
        while (n.length() > 30) n.remove(0)
        Store.saveArr(MISS, n)
    }

    @Synchronized fun missionCreate(title: String, stepsText: String): String {
        val steps = stepsText.split("\n", ";").map { it.trim().replace(Regex("^(\\d+[.)]|[-*•])\\s*"), "") }.filter { it.isNotBlank() }.take(12)
        if (title.isBlank() || steps.size < 2) return "mission ke liye title aur kam az kam 2 steps (har line mein ek) chahiye"
        activeMission()?.let { it.put("status", "replaced"); saveMission(it) }
        val m = JSONObject().put("id", System.currentTimeMillis()).put("title", title.take(80)).put("status", "active")
        val sa = JSONArray()
        for (s in steps) sa.put(JSONObject().put("t", s.take(200)).put("done", false).put("note", ""))
        m.put("steps", sa)
        saveMission(m)
        ActivityLog.info("mission shuru: ${title.take(60)} (${steps.size} steps)")
        return "Mission '${title.take(80)}' shuru: ${steps.size} steps. Pehla step: ${steps[0]}"
    }

    @Synchronized fun missionDone(note: String): String {
        val m = activeMission() ?: return "koi active mission nahi"
        val sa = m.getJSONArray("steps")
        var idx = -1
        for (i in 0 until sa.length()) if (!sa.getJSONObject(i).optBoolean("done")) { idx = i; break }
        if (idx < 0) { m.put("status", "done"); saveMission(m); return "mission pehle hi mukammal hai" }
        sa.getJSONObject(idx).put("done", true).put("note", note.take(200))
        AiraMemory.capture("mission:${m.optLong("id")}", "Mission '${m.optString("title")}': step ${idx + 1}/${sa.length()} mukammal (${sa.getJSONObject(idx).optString("t")}). ${note.take(200)}",
            MemoryCategory.PROJECT_CONTEXT, m.optString("title"))
        val next = (idx + 1 until sa.length()).firstOrNull { !sa.getJSONObject(it).optBoolean("done") }
        if (next == null) {
            m.put("status", "done"); saveMission(m)
            ActivityLog.info("mission mukammal: ${m.optString("title")}")
            return "Step ${idx + 1}/${sa.length()} mukammal. Poora mission '${m.optString("title")}' mukammal ho gaya."
        }
        saveMission(m)
        return "Step ${idx + 1}/${sa.length()} mukammal. Agla step: ${sa.getJSONObject(next).optString("t")}"
    }

    @Synchronized fun missionCancel(): String {
        val m = activeMission() ?: return "koi active mission nahi"
        m.put("status", "cancelled"); saveMission(m)
        return "mission '${m.optString("title")}' radd kar diya"
    }

    fun missionStatus(): String {
        val m = activeMission() ?: return "Koi active mission nahi."
        val sa = m.getJSONArray("steps")
        val sb = StringBuilder("Mission: ${m.optString("title")}\n")
        for (i in 0 until sa.length()) {
            val s = sa.getJSONObject(i)
            sb.append(if (s.optBoolean("done")) "[x] " else "[ ] ").append(i + 1).append(". ").append(s.optString("t"))
            if (s.optString("note").isNotBlank()) sb.append("  -> ").append(s.optString("note"))
            sb.append('\n')
        }
        return sb.toString().trim()
    }

    // ------------------------------------------------------------------ prompt context
    fun context(): String {
        val sb = StringBuilder()
        val n = notes().take(12)
        if (n.isNotEmpty()) sb.append("Meri apni diary (sabaq/faislay):\n").append(n.joinToString("\n") { "- [${it.kind}] ${it.text.take(160)}" }).append('\n')
        val p = projects().take(8)
        if (p.isNotEmpty()) sb.append("Mere banaye projects:\n").append(p.joinToString("\n") { "- ${it.optString("name")} (${it.optString("kind")}): ${it.optString("summary").take(100)}" }).append('\n')
        if (activeMission() != null) sb.append("ACTIVE MISSION (isi ko aage barhao):\n").append(missionStatus()).append('\n')
        return sb.toString().take(4500)
    }
}
