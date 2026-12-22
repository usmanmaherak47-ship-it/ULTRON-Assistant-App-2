package com.sara.assistant

import org.json.JSONObject
import java.io.File

/** SQLite ka chhota sa darwaza, taake asli SQL JVM test mein bhi chale. */
interface SqlDb {
    fun exec(sql: String, args: List<Any> = emptyList())
    fun query(sql: String, args: List<Any> = emptyList()): List<List<String>>
    fun <T> tx(block: () -> T): T
    fun close()
}

class SqlMemoryRepo(private val db: SqlDb, private val file: File? = null) : MemoryRepo {
    companion object {
        const val SCHEMA = 1
        private const val MAX_CANDIDATES = 400
    }

    override var problem: String = ""
        private set
    override val capacity = Int.MAX_VALUE

    init {
        db.tx {
            db.exec("CREATE TABLE IF NOT EXISTS database_metadata(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
            db.exec("CREATE TABLE IF NOT EXISTS memory_records(id TEXT PRIMARY KEY, category TEXT NOT NULL, project TEXT NOT NULL, " +
                "pinned INTEGER NOT NULL, archived INTEGER NOT NULL, importance INTEGER NOT NULL, created INTEGER NOT NULL, updated INTEGER NOT NULL, " +
                "expires INTEGER NOT NULL, event_at INTEGER NOT NULL, norm TEXT NOT NULL, data TEXT NOT NULL)")
            db.exec("CREATE INDEX IF NOT EXISTS i_rec_order ON memory_records(archived, pinned, updated)")
            db.exec("CREATE INDEX IF NOT EXISTS i_rec_cat ON memory_records(category, updated)")
            db.exec("CREATE INDEX IF NOT EXISTS i_rec_project ON memory_records(project, updated)")
            db.exec("CREATE INDEX IF NOT EXISTS i_rec_event ON memory_records(event_at)")
            db.exec("CREATE INDEX IF NOT EXISTS i_rec_norm ON memory_records(norm)")
            db.exec("CREATE TABLE IF NOT EXISTS memory_terms(term TEXT NOT NULL, id TEXT NOT NULL, PRIMARY KEY(term, id))")
            db.exec("CREATE INDEX IF NOT EXISTS i_terms_id ON memory_terms(id)")
            db.exec("CREATE TABLE IF NOT EXISTS memory_entities(name TEXT NOT NULL, id TEXT NOT NULL, PRIMARY KEY(name, id))")
            db.exec("CREATE INDEX IF NOT EXISTS i_entities_id ON memory_entities(id)")
            db.exec("CREATE TABLE IF NOT EXISTS memory_relations(a TEXT NOT NULL, b TEXT NOT NULL, type TEXT NOT NULL, PRIMARY KEY(a, b, type))")
            db.exec("CREATE TABLE IF NOT EXISTS memory_history(id TEXT NOT NULL, at INTEGER NOT NULL, content TEXT NOT NULL)")
            db.exec("CREATE INDEX IF NOT EXISTS i_history_id ON memory_history(id)")
            db.exec("CREATE TABLE IF NOT EXISTS pending_memory_actions(id TEXT PRIMARY KEY, created INTEGER NOT NULL, data TEXT NOT NULL)")
            if (meta("schema").isEmpty()) setMeta("schema", SCHEMA.toString())
        }
        // naye app ki database ko purana app na bigare
        check((meta("schema").toIntOrNull() ?: 0) <= SCHEMA) { "database naye app version ki hai" }
    }

    override fun meta(key: String): String = db.query("SELECT v FROM database_metadata WHERE k=?", listOf(key)).firstOrNull()?.get(0).orEmpty()
    override fun setMeta(key: String, value: String) = db.exec("INSERT OR REPLACE INTO database_metadata(k,v) VALUES(?,?)", listOf(key, value))

    override var migration: Int
        get() = meta("migration").toIntOrNull() ?: 0
        set(v) = setMeta("migration", v.toString())

    private fun read(rows: List<List<String>>): List<MemoryRecord> = rows.mapNotNull {
        try { MemoryRecord.fromJson(JSONObject(it[0])) } catch (e: Exception) { problem = "kuch records parhe nahi ja sake"; null }
    }

    override fun all(): List<MemoryRecord> = read(db.query("SELECT data FROM memory_records ORDER BY created, id"))
    override fun get(id: String): MemoryRecord? = read(db.query("SELECT data FROM memory_records WHERE id=?", listOf(id))).firstOrNull()
    override fun count(): Int = db.query("SELECT COUNT(*) FROM memory_records")[0][0].toInt()

    private fun where(f: MemoryFilter, now: Long, args: MutableList<Any>): String {
        val w = ArrayList<String>()
        w.add(if (f.archivedOnly) "r.archived=1" else "r.archived=0")
        f.category?.let { w.add("r.category=?"); args.add(it.name) }
        if (f.projectId.isNotBlank()) { w.add("r.project=?"); args.add(f.projectId.lowercase()) }
        if (f.pinnedOnly) w.add("r.pinned=1")
        if (!f.includeExpired) { w.add("(r.pinned=1 OR r.expires=0 OR r.expires>?)"); args.add(now) }
        return w.joinToString(" AND ")
    }

    override fun page(filter: MemoryFilter, now: Long, offset: Int, limit: Int): Pair<List<MemoryRecord>, Int> {
        val args = ArrayList<Any>()
        val w = where(filter, now, args)
        val total = db.query("SELECT COUNT(*) FROM memory_records r WHERE $w", args)[0][0].toInt()
        val rows = db.query("SELECT r.data FROM memory_records r WHERE $w ORDER BY r.pinned DESC, r.updated DESC, r.id LIMIT ? OFFSET ?",
            args + listOf<Any>(limit, offset))
        return read(rows) to total
    }

    override fun top(filter: MemoryFilter, now: Long, limit: Int): List<MemoryRecord> {
        val args = ArrayList<Any>()
        val w = where(filter, now, args)
        return read(db.query("SELECT r.data FROM memory_records r WHERE $w ORDER BY r.pinned DESC, r.importance DESC, r.updated DESC, r.id LIMIT ?",
            args + listOf<Any>(limit)))
    }

    override fun candidates(terms: Set<String>, filter: MemoryFilter, now: Long): List<MemoryRecord> {
        val t = terms.take(40)
        if (t.isEmpty()) return emptyList()
        val args = ArrayList<Any>(t)
        val w = where(filter, now, args)
        args.add(MAX_CANDIDATES)
        val marks = t.joinToString(",") { "?" }
        return read(db.query("SELECT r.data FROM (SELECT id, COUNT(*) c FROM memory_terms WHERE term IN ($marks) GROUP BY id) m " +
            "JOIN memory_records r ON r.id=m.id WHERE $w ORDER BY m.c DESC, r.importance DESC, r.updated DESC LIMIT ?", args))
    }

    override fun categoryCounts(): Map<MemoryCategory, Int> = db.query("SELECT category, COUNT(*) FROM memory_records WHERE archived=0 GROUP BY category")
        .mapNotNull { row -> MemoryCategory.parse(row[0])?.let { it to row[1].toInt() } }.toMap()

    private fun unindex(id: String) {
        db.exec("DELETE FROM memory_terms WHERE id=?", listOf(id))
        db.exec("DELETE FROM memory_entities WHERE id=?", listOf(id))
    }

    override fun apply(upsert: List<MemoryRecord>, delete: Set<String>, purge: Boolean) {
        db.tx {
            for (id in delete) {
                unindex(id)
                db.exec("DELETE FROM memory_records WHERE id=?", listOf(id))
                db.exec("DELETE FROM memory_history WHERE id=?", listOf(id))
                db.exec("DELETE FROM memory_relations WHERE a=? OR b=?", listOf(id, id))
            }
            for (r in upsert) {
                unindex(r.id)
                db.exec("INSERT OR REPLACE INTO memory_records(id,category,project,pinned,archived,importance,created,updated,expires,event_at,norm,data) " +
                    "VALUES(?,?,?,?,?,?,?,?,?,?,?,?)", listOf(r.id, r.category.name, r.projectId.lowercase(), if (r.pinned) 1 else 0,
                    if (r.archived) 1 else 0, r.importance, r.createdAt, r.updatedAt, r.expiresAt, r.eventAt, MemoryText.norm(r.content), r.toJson().toString()))
                for (t in MemoryRetrieval.indexTerms(r)) db.exec("INSERT OR IGNORE INTO memory_terms(term,id) VALUES(?,?)", listOf(t, r.id))
                for (e in r.entities) db.exec("INSERT OR IGNORE INTO memory_entities(name,id) VALUES(?,?)", listOf(MemoryText.norm(e), r.id))
            }
        }
    }

    override fun wipe() {
        db.tx {
            for (t in listOf("memory_records", "memory_terms", "memory_entities", "memory_relations", "memory_history", "pending_memory_actions"))
                db.exec("DELETE FROM $t")
            db.exec("DELETE FROM database_metadata WHERE k NOT IN ('schema','json_imported')")
        }
        problem = ""
    }

    override fun pendingAll(): List<PendingAction> = db.query("SELECT data FROM pending_memory_actions ORDER BY created, id")
        .mapNotNull { try { PendingAction.fromJson(JSONObject(it[0])) } catch (e: Exception) { null } }

    override fun pendingPut(p: PendingAction) =
        db.exec("INSERT OR REPLACE INTO pending_memory_actions(id,created,data) VALUES(?,?,?)", listOf(p.id, p.createdAt, p.toJson().toString()))

    override fun pendingRemove(id: String): Boolean {
        val had = db.query("SELECT 1 FROM pending_memory_actions WHERE id=?", listOf(id)).isNotEmpty()
        if (had) db.exec("DELETE FROM pending_memory_actions WHERE id=?", listOf(id))
        return had
    }

    override fun addHistory(id: String, content: String, at: Long) =
        db.exec("INSERT INTO memory_history(id,at,content) VALUES(?,?,?)", listOf(id, at, content))

    override fun history(id: String): List<Pair<Long, String>> =
        db.query("SELECT at, content FROM memory_history WHERE id=? ORDER BY at DESC LIMIT 20", listOf(id)).map { it[0].toLong() to it[1] }

    override fun link(from: String, to: String, type: String) =
        db.exec("INSERT OR IGNORE INTO memory_relations(a,b,type) VALUES(?,?,?)", listOf(from, to, type))

    override fun links(id: String): List<String> = db.query(
        "SELECT b FROM memory_relations WHERE a=? UNION SELECT a FROM memory_relations WHERE b=? UNION " +
            "SELECT e2.id FROM memory_entities e1 JOIN memory_entities e2 ON e1.name=e2.name WHERE e1.id=? AND e2.id<>? LIMIT 30",
        listOf(id, id, id, id)).map { it[0] }

    override fun integrity(): String = db.query("PRAGMA quick_check").firstOrNull()?.get(0).let { if (it == "ok") "" else "integrity: $it" }
    override fun sizeBytes(): Long = file?.length() ?: 0L

    /**
     * Update 02 ki aira_memory.json -> SQLite. Idempotent. Pehle safety copy, phir ek transaction,
     * phir har record ki tasdeeq. Fail ho to exception: JSON jyun ki tyun rehti hai.
     */
    fun importJson(dir: File, beforeCommit: () -> Unit = {}): Int {
        val source = File(dir, MemoryStore.FILE)
        val kept = File(dir, PREMIGRATION)
        if (meta("json_imported") == "1") {
            if (!source.exists()) return 0
            // database na khulne ke dauran JSON mein likhi gayi nayi yaadein jodo, kuch overwrite nahi
            val late = MemoryStore(dir).all().filter { get(it.id) == null }
            apply(upsert = late)
            source.delete()
            File(dir, MemoryStore.FILE + ".bak").delete()
            return late.size
        }
        val bak = File(dir, MemoryStore.FILE + ".bak")
        if (!source.exists() && !bak.exists()) { setMeta("json_imported", "1"); return 0 }
        val json = MemoryStore(dir)
        val records = json.all()
        check(records.isNotEmpty() || json.problem.isEmpty()) { json.problem }
        val safety = File(dir, "aira_premigration").apply { mkdirs() }
        if (source.exists()) {
            val copy = File(safety, MemoryStore.FILE)
            source.copyTo(copy, overwrite = true)
            check(copy.length() == source.length()) { "safety copy adhoori" }
        }
        db.tx {
            apply(upsert = records)
            json.pendingAll().forEach { pendingPut(it) }
            beforeCommit()
            for (r in records) check(get(r.id)?.content == r.content) { "tasdeeq fail: ${r.id}" }
            migration = json.migration
            setMeta("json_imported", "1")
        }
        if (source.exists()) source.renameTo(kept)
        bak.delete()
        return records.size
    }
}

const val PREMIGRATION = "aira_memory.premigration.json"
