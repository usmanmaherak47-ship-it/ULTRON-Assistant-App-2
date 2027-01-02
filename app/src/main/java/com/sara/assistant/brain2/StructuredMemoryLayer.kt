package com.sara.assistant.brain2

import com.sara.assistant.Mind
import com.sara.assistant.Store
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Pure, testable structured memory index with:
 * - Categories (fact, preference, project, decision, lesson, summary, goal, temp)
 * - Privacy classification (blocks passwords, OTPs, PINs, API keys, card numbers)
 * - Duplicate detection (exact + Jaccard similarity)
 * - Contradiction detection (same subject key with conflicting value)
 * - Temporary context expiration (TTL)
 * - Relevance retrieval, correction, deletion, backup & restore
 */
class StructuredMemoryIndex(private val clock: () -> Long = { System.currentTimeMillis() }) {

    private val records = ArrayList<MemoryRecord>()

    data class SaveOutcome(
        val saved: Boolean,
        val status: String, // "saved", "duplicate", "updated_conflict", "blocked_sensitive", "empty"
        val record: MemoryRecord? = null,
        val replaced: MemoryRecord? = null
    )

    companion object {
        private val stop = setOf(
            "the", "and", "is", "are", "was", "my", "me", "to", "of", "in", "for", "a", "an",
            "hai", "hain", "ka", "ki", "ke", "ko", "se", "ne", "mein", "me", "mera", "meri", "mere", "ye", "yeh", "wo", "woh"
        )

        private val sensitivePatterns = listOf(
            Regex("\\bAIza[0-9A-Za-z_\\-]{20,}"),
            Regex("\\bsk-[0-9A-Za-z_\\-]{16,}"),
            Regex("\\bghp_[0-9A-Za-z]{20,}"),
            Regex("\\b(?:\\d[ -]?){13,19}\\b"), // card-like number
            Regex("(?i)\\b(password|passwd|otp|pin|cvv|secret\\s*key|api\\s*key)\\s*[:=]?\\s*\\S+")
        )

        fun classifySensitivity(text: String): MemorySensitivity {
            val clean = text.trim()
            if (sensitivePatterns.any { it.containsMatchIn(clean) }) return MemorySensitivity.SENSITIVE_BLOCKED
            val low = clean.lowercase()
            if (low.contains("password") || low.contains("otp") || low.contains("credit card") || low.contains("bank pin")) {
                return MemorySensitivity.SENSITIVE_BLOCKED
            }
            return MemorySensitivity.INTERNAL
        }

        fun normalizeTokens(text: String): Set<String> =
            text.lowercase()
                .split(Regex("[^\\p{L}\\p{N}]+"))
                .filter { it.length >= 2 && it !in stop }
                .toSet()

        fun jaccard(a: Set<String>, b: Set<String>): Double {
            if (a.isEmpty() || b.isEmpty()) return 0.0
            val inter = a.intersect(b).size.toDouble()
            val union = a.union(b).size.toDouble()
            return if (union == 0.0) 0.0 else inter / union
        }

        fun inferSubjectKey(text: String, explicit: String = ""): String {
            if (explicit.isNotBlank()) return explicit.trim().lowercase()
            val low = text.lowercase()
            return when {
                low.contains("name is") || low.contains("mera naam") -> "user_name"
                low.contains("reply language") || low.contains("preferred language") || low.contains("zabaan") -> "preferred_language"
                low.contains("favorite color") || low.contains("favourite color") || low.contains("pasandida rang") -> "favorite_color"
                low.contains("lives in") || low.contains("rehta hoon") || low.contains("city is") -> "user_city"
                else -> ""
            }
        }
    }

    @Synchronized fun all(includeExpired: Boolean = false): List<MemoryRecord> {
        val now = clock()
        return if (includeExpired) records.toList() else records.filter { !it.isExpired(now) }
    }

    @Synchronized fun purgeExpired(): Int {
        val now = clock()
        val before = records.size
        records.removeAll { it.isExpired(now) }
        return before - records.size
    }

    @Synchronized fun save(
        text: String,
        category: MemoryCategory = MemoryCategory.PERSONAL_FACT,
        subjectKey: String = "",
        source: String = "user",
        ttlMs: Long = 0L,
        replaceContradiction: Boolean = true
    ): SaveOutcome {
        val clean = text.trim()
        if (clean.isEmpty()) return SaveOutcome(false, "empty")
        if (classifySensitivity(clean) == MemorySensitivity.SENSITIVE_BLOCKED) {
            return SaveOutcome(false, "blocked_sensitive")
        }
        purgeExpired()
        val now = clock()
        val inferredSub = inferSubjectKey(clean, subjectKey)
        val newTokens = normalizeTokens(clean)

        // Duplicate detection (exact or high semantic token overlap)
        val dup = records.firstOrNull { existing ->
            existing.category == category && (
                existing.text.equals(clean, ignoreCase = true) ||
                    jaccard(normalizeTokens(existing.text), newTokens) >= 0.80
                )
        }
        if (dup != null) return SaveOutcome(false, "duplicate", record = dup)

        // Contradiction detection on shared subject key
        val conflict = if (inferredSub.isNotEmpty()) {
            records.firstOrNull { it.subjectKey == inferredSub && !it.text.equals(clean, ignoreCase = true) }
        } else null

        val rec = MemoryRecord(
            id = "m_${now}_${records.size + 1}",
            category = category,
            text = clean.take(600),
            subjectKey = inferredSub,
            source = source,
            sensitivity = MemorySensitivity.INTERNAL,
            createdAt = now,
            updatedAt = now,
            expiresAt = if (ttlMs > 0L) now + ttlMs else 0L
        )
        if (conflict != null && replaceContradiction) {
            records.remove(conflict)
            records.add(rec)
            return SaveOutcome(true, "updated_conflict", record = rec, replaced = conflict)
        }
        records.add(rec)
        while (records.size > 400) records.removeAt(0)
        return SaveOutcome(true, "saved", record = rec)
    }

    @Synchronized fun correct(matchText: String, newText: String): SaveOutcome {
        val q = matchText.trim()
        val cleanNew = newText.trim()
        if (q.isEmpty() || cleanNew.isEmpty()) return SaveOutcome(false, "empty")
        if (classifySensitivity(cleanNew) == MemorySensitivity.SENSITIVE_BLOCKED) {
            return SaveOutcome(false, "blocked_sensitive")
        }
        val old = records.firstOrNull { it.text.contains(q, ignoreCase = true) }
        val now = clock()
        val updated = MemoryRecord(
            id = old?.id ?: "m_${now}_${records.size + 1}",
            category = old?.category ?: MemoryCategory.PERSONAL_FACT,
            text = cleanNew.take(600),
            subjectKey = inferSubjectKey(cleanNew, old?.subjectKey.orEmpty()),
            source = "correction",
            sensitivity = MemorySensitivity.INTERNAL,
            createdAt = old?.createdAt ?: now,
            updatedAt = now,
            expiresAt = old?.expiresAt ?: 0L
        )
        if (old != null) records.remove(old)
        records.add(updated)
        return SaveOutcome(true, "updated_conflict", record = updated, replaced = old)
    }

    @Synchronized fun deleteById(id: String): Boolean = records.removeAll { it.id == id }

    @Synchronized fun deleteMatching(query: String): Int {
        val q = query.trim()
        if (q.isEmpty()) return 0
        val before = records.size
        records.removeAll { it.text.contains(q, ignoreCase = true) }
        return before - records.size
    }

    @Synchronized fun retrieve(query: String, limit: Int = 8, categories: Set<MemoryCategory>? = null): List<MemoryRecord> {
        purgeExpired()
        val qTokens = normalizeTokens(query)
        val now = clock()
        return records
            .filter { categories == null || it.category in categories }
            .map { rec ->
                var score = 0.0
                if (qTokens.isEmpty()) {
                    score = 1.0
                } else {
                    val rTokens = normalizeTokens(rec.text)
                    for (t in qTokens) {
                        if (rec.text.contains(t, ignoreCase = true)) score += if (t.length >= 5) 2.0 else 1.2
                    }
                    score += jaccard(qTokens, rTokens) * 2.5
                }
                if (score > 0.0) {
                    if (rec.category == MemoryCategory.ACTIVE_GOAL || rec.category == MemoryCategory.PROJECT_HISTORY) score += 0.5
                    if (rec.category == MemoryCategory.PREFERENCE) score += 0.35
                    val ageDays = ((now - rec.updatedAt).coerceAtLeast(0L)) / 86_400_000.0
                    score += 0.4 / (1.0 + ageDays)
                }
                rec to score
            }
            .filter { it.second > 0.0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    @Synchronized fun exportJson(): String {
        val arr = JSONArray()
        for (r in all(includeExpired = false)) arr.put(r.toJson())
        return JSONObject()
            .put("version", 2)
            .put("exportedAt", clock())
            .put("records", arr)
            .toString()
    }

    @Synchronized fun importJson(raw: String): Int {
        var added = 0
        try {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("records") ?: return 0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val rec = MemoryRecord.fromJson(o)
                if (rec.text.isNotBlank() && classifySensitivity(rec.text) != MemorySensitivity.SENSITIVE_BLOCKED) {
                    if (records.none { it.text.equals(rec.text, ignoreCase = true) }) {
                        records.add(rec)
                        added++
                    }
                }
            }
        } catch (_: Throwable) { }
        return added
    }

    @Synchronized fun loadFromJsonArray(arr: JSONArray) {
        records.clear()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            records.add(MemoryRecord.fromJson(o))
        }
        purgeExpired()
    }

    @Synchronized fun toJsonArray(): JSONArray {
        purgeExpired()
        val arr = JSONArray()
        for (r in records) arr.put(r.toJson())
        return arr
    }
}

/**
 * Android-integrated Memory Integration Layer.
 * Reuses existing Store, Memory, and Mind — never creates a conflicting memory system.
 */
object StructuredMemoryLayer {
    private const val FILE_NAME = "aira_memory_v2.json"
    private val index = StructuredMemoryIndex()
    @Volatile private var loaded = false

    private fun file(): File = File(Store.dir(), FILE_NAME)

    @Synchronized fun ensureLoaded() {
        if (loaded) return
        loaded = true
        try {
            val f = file()
            if (f.exists()) {
                index.loadFromJsonArray(JSONArray(f.readText()))
            }
        } catch (_: Throwable) { }
        syncFromLegacy()
    }

    /** One-way safe import of existing Store facts, Mind notes, and projects (no duplicates). */
    @Synchronized fun syncFromLegacy() {
        try {
            for (fact in Store.facts()) {
                index.save(fact, MemoryCategory.PERSONAL_FACT, source = "store_fact", replaceContradiction = false)
            }
            for (note in Mind.notes().take(60)) {
                val cat = when (note.kind.lowercase()) {
                    "lesson" -> MemoryCategory.LESSON
                    "decision" -> MemoryCategory.DECISION
                    "user" -> MemoryCategory.PREFERENCE
                    else -> MemoryCategory.PERSONAL_FACT
                }
                index.save(note.text, cat, source = "mind_${note.kind}", replaceContradiction = false)
            }
            for (proj in Mind.projects().take(25)) {
                val pName = proj.optString("name")
                val pSum = proj.optString("summary")
                if (pName.isNotBlank()) {
                    index.save(
                        "$pName (${proj.optString("kind")}): $pSum",
                        MemoryCategory.PROJECT_HISTORY,
                        subjectKey = "project_${pName.lowercase()}",
                        source = "mind_project",
                        replaceContradiction = true
                    )
                }
            }
            persist()
        } catch (_: Throwable) { }
    }

    private fun persist() {
        try {
            file().writeText(index.toJsonArray().toString())
        } catch (_: Throwable) { }
    }

    fun remember(
        text: String,
        category: MemoryCategory = MemoryCategory.PERSONAL_FACT,
        subjectKey: String = "",
        ttlMs: Long = 0L
    ): StructuredMemoryIndex.SaveOutcome {
        ensureLoaded()
        val outcome = index.save(text, category, subjectKey, source = "aira_v2", ttlMs = ttlMs)
        if (outcome.saved) {
            if (category == MemoryCategory.PERSONAL_FACT || category == MemoryCategory.PREFERENCE) {
                outcome.replaced?.let { Store.forgetFact(it.text) }
                Store.addFact(text.trim())
            }
            persist()
        }
        return outcome
    }

    fun correct(matchText: String, newText: String): StructuredMemoryIndex.SaveOutcome {
        ensureLoaded()
        val out = index.correct(matchText, newText)
        if (out.saved) {
            Store.forgetFact(matchText)
            Store.addFact(newText.trim())
            persist()
        }
        return out
    }

    fun forget(query: String): Int {
        ensureLoaded()
        val removed = index.deleteMatching(query) + Store.forgetFact(query)
        persist()
        return removed
    }

    fun retrieve(query: String, limit: Int = 8): List<MemoryRecord> {
        ensureLoaded()
        return index.retrieve(query, limit)
    }

    fun exportBackup(): String {
        ensureLoaded()
        return index.exportJson()
    }

    fun importBackup(json: String): Int {
        ensureLoaded()
        val n = index.importJson(json)
        if (n > 0) persist()
        return n
    }

    fun count(): Int {
        ensureLoaded()
        return index.all().size
    }
}
