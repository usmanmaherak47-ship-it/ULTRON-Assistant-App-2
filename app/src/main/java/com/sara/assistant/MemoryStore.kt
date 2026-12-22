package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Store ki poori halat. rejected = na padhe ja sakne wale records, jo zaya nahi kiye jate. */
class MemoryData(
    val records: MutableList<MemoryRecord> = mutableListOf(),
    val rejected: MutableList<String> = mutableListOf(),
    var migration: Int = 0
)

/**
 * aira_memory.json: versioned, atomic (tmp + fsync + rename), ek pichli copy (.bak) ke saath.
 * Pure JVM: Android par depend nahi, is liye unit test ho sakta hai.
 */
class MemoryStore(val dir: File) : MemoryRepo {
    companion object {
        const val FILE = "aira_memory.json"
        const val MAX_RECORDS = 3000   // sirf JSON fallback; SQLite par hadd nahi
        private const val SIDE = "aira_memory_side.json"   // pending, history, links, meta
    }

    private val file = File(dir, FILE)
    private val bak = File(dir, "$FILE.bak")

    /** Aakhri load/save ka masla; "" = theek. */
    @Volatile override var problem: String = ""
        private set

    @Synchronized fun <T> read(block: (MemoryData) -> T): T = block(load())

    /** block ke baad hi disk par likhta hai. IOException upar jati hai, purani file salamat rehti hai. */
    @Synchronized fun <T> write(purge: Boolean = false, block: (MemoryData) -> T): T {
        val data = load()
        if (problem.startsWith("newer")) throw IOException("memory file naye app version ki hai; write band")
        val out = block(data)
        save(data, purge)
        return out
    }

    private fun parse(text: String): MemoryData? {
        return try {
            val o = JSONObject(text)
            if (o.optInt("schema", -1) < 1) return null
            val d = MemoryData(migration = o.optInt("migration", 0))
            val a = o.getJSONArray("records")
            val seen = HashSet<String>()
            for (i in 0 until a.length()) {
                val raw = a.optJSONObject(i)
                val r = raw?.let { MemoryRecord.fromJson(it) }
                if (r != null && seen.add(r.id)) d.records.add(r) else d.rejected.add(a.opt(i).toString())
            }
            d.rejected.addAll(o.strings("rejected"))
            d
        } catch (e: Exception) { null }
    }

    private fun load(): MemoryData {
        if (!file.exists()) {
            val recovered = if (bak.exists()) parse(bak.readText()) else null
            problem = ""
            return recovered ?: MemoryData()
        }
        val text = file.readText()   // IO error upar jaye: khali samajh kar overwrite nahi karna
        val data = parse(text)
        if (data != null) {
            problem = if (JSONObject(text).optInt("schema") > MemoryRecord.SCHEMA) "newer schema" else ""
            return data
        }
        // kharab file: alag rakho, pichli achhi copy se uthao
        file.renameTo(File(dir, "$FILE.corrupt-" + System.currentTimeMillis()))
        val recovered = if (bak.exists()) parse(bak.readText()) else null
        problem = if (recovered != null) "corrupt file; pichli copy se wapas li" else "corrupt file alag rakh di"
        return recovered ?: MemoryData()
    }

    private fun save(d: MemoryData, purge: Boolean) {
        val a = JSONArray()
        d.records.forEach { a.put(it.toJson()) }
        val text = JSONObject().put("schema", MemoryRecord.SCHEMA).put("migration", d.migration)
            .put("records", a).put("rejected", JSONArray(d.rejected)).toString()
        dir.mkdirs()
        if (file.exists() && !purge) file.copyTo(bak, overwrite = true)
        atomicWrite(file, text)
        // delete ke baad purana mawaad .bak mein bhi na rahe
        if (purge) atomicWrite(bak, text)
    }

    private fun atomicWrite(target: File, text: String) {
        val tmp = File(dir, target.name + ".tmp")
        FileOutputStream(tmp).use { it.write(text.toByteArray(Charsets.UTF_8)); it.fd.sync() }
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Sab kuch mitao (corrupt copies bhi). */
    @Synchronized fun wipeFiles() {
        dir.listFiles()?.filter { it.name.startsWith(FILE) || it.name.startsWith(SIDE) }?.forEach { it.delete() }
        problem = ""
    }

    // ---- MemoryRepo (JSON fallback) ----
    override val capacity = MAX_RECORDS
    override var migration: Int
        get() = read { it.migration }
        set(v) { write<Unit> { it.migration = v } }

    override fun all(): List<MemoryRecord> = read { it.records.toList() }
    override fun get(id: String) = all().firstOrNull { it.id == id }
    override fun count() = all().size

    override fun page(filter: MemoryFilter, now: Long, offset: Int, limit: Int): Pair<List<MemoryRecord>, Int> {
        val l = all().filter { filter.accepts(it, now) }
            .sortedWith(compareByDescending<MemoryRecord> { it.pinned }.thenByDescending { it.updatedAt }.thenBy { it.id })
        return l.drop(offset).take(limit) to l.size
    }

    override fun candidates(terms: Set<String>, filter: MemoryFilter, now: Long) =
        all().filter { r -> filter.accepts(r, now) && MemoryRetrieval.indexTerms(r).any { it in terms } }

    override fun top(filter: MemoryFilter, now: Long, limit: Int) = all().filter { filter.accepts(it, now) }
        .sortedWith(compareByDescending<MemoryRecord> { it.pinned }.thenByDescending { it.importance }.thenByDescending { it.updatedAt }.thenBy { it.id })
        .take(limit)

    override fun categoryCounts() = all().filter { !it.archived }.groupingBy { it.category }.eachCount()

    @Synchronized override fun apply(upsert: List<MemoryRecord>, delete: Set<String>, purge: Boolean) {
        write<Unit>(purge) { d ->
            val at = HashMap<String, Int>()
            d.records.forEachIndexed { i, r -> at[r.id] = i }
            for (r in upsert) { val i = at[r.id]; if (i != null) d.records[i] = r else { at[r.id] = d.records.size; d.records.add(r) } }
            d.records.removeAll { it.id in delete }
        }
        if (delete.isNotEmpty()) side { o ->
            val h = o.optJSONObject("history")
            delete.forEach { h?.remove(it) }
        }
    }

    override fun wipe() { wipeFiles(); write<Unit>(purge = true) { it.records.clear() } }

    private fun sideRead(): JSONObject = try { JSONObject(File(dir, SIDE).readText()) } catch (e: Exception) { JSONObject() }
    @Synchronized private fun side(block: (JSONObject) -> Unit) {
        val o = sideRead(); block(o); dir.mkdirs(); atomicWrite(File(dir, SIDE), o.toString())
    }
    private fun JSONObject.child(k: String): JSONObject = optJSONObject(k) ?: JSONObject().also { put(k, it) }

    override fun pendingAll(): List<PendingAction> {
        val p = sideRead().optJSONObject("pending") ?: return emptyList()
        return p.keys().asSequence().toList().mapNotNull { k -> p.optJSONObject(k)?.let { PendingAction.fromJson(it) } }
            .sortedWith(compareBy<PendingAction> { it.createdAt }.thenBy { it.id })
    }
    override fun pendingPut(p: PendingAction) = side { it.child("pending").put(p.id, p.toJson()) }
    override fun pendingRemove(id: String): Boolean {
        val had = sideRead().optJSONObject("pending")?.has(id) == true
        if (had) side { it.child("pending").remove(id) }
        return had
    }

    override fun meta(key: String): String = sideRead().optJSONObject("meta")?.optString(key).orEmpty()
    override fun setMeta(key: String, value: String) = side { it.child("meta").put(key, value) }

    override fun addHistory(id: String, content: String, at: Long) = side { o ->
        val h = o.child("history")
        val a = h.optJSONArray(id) ?: JSONArray().also { h.put(id, it) }
        a.put(JSONObject().put("at", at).put("c", content))
    }
    override fun history(id: String): List<Pair<Long, String>> {
        val a = sideRead().optJSONObject("history")?.optJSONArray(id) ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it).getLong("at") to a.getJSONObject(it).getString("c") }.reversed()
    }
    override fun link(from: String, to: String, type: String) = side { it.child("links").put("$from|$to", type) }
    override fun links(id: String): List<String> {
        val l = sideRead().optJSONObject("links")
        val explicit = l?.keys()?.asSequence()?.toList()?.map { it.split('|') }?.filter { id in it }?.map { if (it[0] == id) it[1] else it[0] } ?: emptyList()
        val mine = get(id)?.entities?.toSet() ?: emptySet()
        val shared = all().filter { r -> r.id != id && r.entities.any { it in mine } }.map { it.id }
        return (explicit + shared).distinct().take(30)
    }

    override fun integrity() = problem
    override fun sizeBytes() = file.length()
}
