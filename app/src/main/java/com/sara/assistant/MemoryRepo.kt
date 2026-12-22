package com.sara.assistant

/** Memory storage ka contract. Asli store SQLite (SqlMemoryRepo); JSON (MemoryStore) fallback aur purana format. */
interface MemoryRepo {
    val problem: String
    /** 0 = legacy files abhi migrate nahi huin. */
    var migration: Int
    /** Zyada se zyada records. */
    val capacity: Int

    fun all(): List<MemoryRecord>
    fun get(id: String): MemoryRecord?
    fun count(): Int
    fun page(filter: MemoryFilter, now: Long, offset: Int, limit: Int): Pair<List<MemoryRecord>, Int>
    /** Indexed talash: jin records mein in terms mein se koi ho. */
    fun candidates(terms: Set<String>, filter: MemoryFilter, now: Long): List<MemoryRecord>
    /** Ahem pehle: pinned, importance, taaza. */
    fun top(filter: MemoryFilter, now: Long, limit: Int): List<MemoryRecord>
    fun categoryCounts(): Map<MemoryCategory, Int>

    /** purge = purana mawaad kahin na bache. Ek hi transaction. */
    fun apply(upsert: List<MemoryRecord> = emptyList(), delete: Set<String> = emptySet(), purge: Boolean = false)
    fun wipe()

    fun pendingAll(): List<PendingAction>
    fun pendingPut(p: PendingAction)
    fun pendingRemove(id: String): Boolean

    fun meta(key: String): String
    fun setMeta(key: String, value: String)

    fun addHistory(id: String, content: String, at: Long)
    fun history(id: String): List<Pair<Long, String>>
    fun link(from: String, to: String, type: String)
    fun links(id: String): List<String>

    /** "" = theek. */
    fun integrity(): String
    fun sizeBytes(): Long
}

fun MemoryFilter.accepts(r: MemoryRecord, now: Long) = MemoryRetrieval.matches(r, this, now)
