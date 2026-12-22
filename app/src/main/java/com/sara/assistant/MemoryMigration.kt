package com.sara.assistant

import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * memory.json, sessions.json, mind.json (decision/user), projects.json -> aira_memory.json.
 * Purani files kabhi badli nahi jati; pehle aira_premigration/ mein copy banti hai.
 */
class MemoryMigration(
    private val dir: File,
    private val store: MemoryStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val beforeCommit: () -> Unit = {}   // test ke liye failure point
) {
    companion object {
        const val BACKUP_DIR = "aira_premigration"

        fun legacyRecord(text: String, category: MemoryCategory, time: Long, project: String = ""): MemoryRecord {
            val content = text.trim().take(MemoryRecord.MAX_CONTENT)
            val tags = if (MemoryPrivacy.classify(content) == MemoryPrivacy.Level.SECRET) listOf("secret") else emptyList()
            return MemoryRecord(category = category, content = content, keywords = MemoryRetrieval.tokens(content).take(20), tags = tags,
                createdAt = time, updatedAt = time, source = MemorySource.LEGACY, projectId = project)
        }
    }

    private fun array(name: String): JSONArray {
        val f = File(dir, name)
        if (!f.exists() || f.readText().isBlank()) return JSONArray()
        return JSONArray(f.readText())   // kharab ho to exception: migration ruk jati hai
    }

    fun run(): MemoryResult<Int> {
        var step = "start"
        return try {
            if (store.read { it.migration >= 1 }) return MemoryResult.Ok(0)
            step = "backup"
            backup()
            step = "read"
            val found = collect()
            beforeCommit()
            step = "write"
            val added = ArrayList<String>()
            store.write<Unit> { d ->
                val texts = d.records.map { MemoryRetrieval.normalize(it.content) }.toHashSet()
                for (r in found) if (texts.add(MemoryRetrieval.normalize(r.content))) { d.records.add(r); added.add(r.id) }
                d.migration = 1
            }
            step = "verify"
            val saved = store.read { d -> d.records.map { it.id }.toHashSet() }
            if (!saved.containsAll(added)) {
                store.write<Unit> { it.migration = 0 }
                MemoryResult.Error("migration verify fail; purana data salamat hai")
            } else MemoryResult.Ok(added.size)
        } catch (e: Exception) {
            MemoryResult.Error("migration '$step' par ruki (${e.javaClass.simpleName}); purana data salamat hai")
        }
    }

    private fun backup() {
        val out = File(File(dir, BACKUP_DIR), "original")
        out.mkdirs()
        for (n in listOf("memory.json", "sessions.json", "mind.json", "projects.json")) {
            val src = File(dir, n)
            val dst = File(out, n)
            if (src.exists() && !dst.exists()) {
                src.copyTo(dst)
                check(dst.length() == src.length()) { "backup adhoora" }
            }
        }
    }

    private fun collect(): List<MemoryRecord> {
        val out = ArrayList<MemoryRecord>()
        val now = clock()
        val facts = array("memory.json")
        val factTime = File(dir, "memory.json").lastModified().takeIf { it > 0 } ?: now
        for (i in 0 until facts.length()) facts.optString(i).takeIf { it.isNotBlank() }
            ?.let { out.add(legacyRecord(it, MemoryCategory.PERSONAL_FACTS, factTime)) }
        val sessions = array("sessions.json")
        val fmt = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault())
        for (i in 0 until sessions.length()) {
            val s = sessions.optString(i)
            if (s.isBlank()) continue
            val t = try { fmt.parse(s.take(17))?.time ?: now } catch (e: Exception) { now }
            out.add(legacyRecord(s, MemoryCategory.CONVERSATION_SUMMARIES, t))
        }
        val notes = array("mind.json")
        for (i in 0 until notes.length()) {
            val o = notes.optJSONObject(i) ?: continue
            val category = when (o.optString("k")) {
                "decision" -> MemoryCategory.PROJECT_CONTEXT
                "user" -> MemoryCategory.USER_PREFERENCES
                else -> null   // lesson/idea sirf diary mein rehte hain
            } ?: continue
            if (o.optString("t").isNotBlank()) out.add(legacyRecord(o.optString("t"), category, o.optLong("ts", now)))
        }
        val projects = array("projects.json")
        for (i in 0 until projects.length()) {
            val o = projects.optJSONObject(i) ?: continue
            val name = o.optString("name")
            if (name.isNotBlank()) out.add(legacyRecord("Project $name (${o.optString("kind")}): ${o.optString("summary")}",
                MemoryCategory.PROJECT_CONTEXT, o.optLong("ts", now), name))
        }
        return out
    }
}
