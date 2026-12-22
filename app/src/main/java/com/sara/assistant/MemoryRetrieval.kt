package com.sara.assistant

/** Local, deterministic ranking. Koi network ya AI call nahi. */
object MemoryRetrieval {
    class Scored(val record: MemoryRecord, val score: Double)

    private val stop = setOf("hai", "hain", "ka", "ki", "ke", "ko", "se", "ne", "me", "mein", "kya", "tha", "thi", "the", "maine",
        "mujhe", "tum", "aap", "wo", "woh", "ye", "yeh", "is", "us", "a", "an", "of", "to", "and", "did", "do", "i", "you", "my",
        "we", "our", "about", "when", "what", "that", "this", "ho", "kuch", "koi", "yaad", "remember", "are", "was", "it", "in",
        "on", "for", "with", "can", "please", "tell", "humne", "hum", "mera", "meri", "mere", "hamara", "hamari")

    fun normalize(s: String): String = s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ").trim()

    fun tokens(s: String): List<String> = normalize(s).split(' ').filter { it.length >= 2 && it !in stop }.distinct()

    private val recallIntent = Regex("(?i)(remember|decided|decide|continue|previous|last time|yesterday|discussed|yaad|faisla|pichl|kal |jaari)")
    private val categoryWords = mapOf(
        "project" to MemoryCategory.PROJECT_CONTEXT, "goal" to MemoryCategory.GOALS_AND_PLANS, "plan" to MemoryCategory.GOALS_AND_PLANS,
        "birthday" to MemoryCategory.IMPORTANT_DATES, "date" to MemoryCategory.IMPORTANT_DATES,
        "like" to MemoryCategory.USER_PREFERENCES, "pasand" to MemoryCategory.USER_PREFERENCES,
        "promise" to MemoryCategory.COMMITMENTS, "waada" to MemoryCategory.COMMITMENTS,
        "discussed" to MemoryCategory.CONVERSATION_SUMMARIES, "conversation" to MemoryCategory.CONVERSATION_SUMMARIES)

    fun matches(r: MemoryRecord, f: MemoryFilter, now: Long): Boolean =
        (f.category == null || r.category == f.category) &&
            (f.projectId.isBlank() || r.projectId.equals(f.projectId, true)) &&
            (!f.pinnedOnly || r.pinned) && (f.includeExpired || !r.expired(now))

    /** Sirf relevant records (khali result bhi ho sakta hai), behtareen pehle. */
    fun rank(records: List<MemoryRecord>, query: String, filter: MemoryFilter, now: Long, project: String = ""): List<Scored> {
        val q = normalize(query)
        val toks = tokens(query)
        val out = ArrayList<Scored>()
        for (r in records) {
            if (!matches(r, filter, now)) continue
            val words = normalize(r.content).split(' ').toHashSet()
            val tags = r.tags.map { normalize(it) }
            var s = 0.0
            if (q.length >= 4 && toks.isNotEmpty() && normalize(r.content).contains(q)) s += 10.0
            for (t in toks) {
                if (t in words) s += 3.0 else if (t.length > 3 && words.any { it.startsWith(t) }) s += 1.5
                if (t in tags) s += 4.0
                if (t in r.keywords) s += 1.0
                if (r.projectId.isNotBlank() && normalize(r.projectId).split(' ').contains(t)) s += 3.0
                if (categoryWords[t] == r.category) s += 2.0
            }
            if (project.isNotBlank() && r.projectId.equals(project, true)) s += 5.0
            if (s <= 0.0) continue
            if (r.pinned) s += 3.0
            s += r.importance * 0.4
            s += 1.0 / (1.0 + (now - r.updatedAt).coerceAtLeast(0L) / 86_400_000.0)
            out.add(Scored(r, s))
        }
        return out.sortedWith(compareByDescending<Scored> { it.score }.thenByDescending { it.record.updatedAt }.thenBy { it.record.id })
    }

    /** "pichla project jaari rakho" jaisi baat: keyword na mile to taaza khulase aur project context. */
    fun recall(records: List<MemoryRecord>, query: String, filter: MemoryFilter, now: Long, limit: Int, project: String = ""): List<MemoryRecord> {
        val hits = rank(records, query, filter, now, project).map { it.record }.take(limit).toMutableList()
        if (hits.size < limit && recallIntent.containsMatchIn(query) && tokens(query).any { it in setOf("continue", "previous", "yesterday", "discussed", "pichla", "pichli", "jaari", "kal") }) {
            val recent = records.filter {
                matches(it, filter, now) && it !in hits &&
                    (it.category == MemoryCategory.CONVERSATION_SUMMARIES || it.category == MemoryCategory.PROJECT_CONTEXT)
            }.sortedWith(compareByDescending<MemoryRecord> { it.updatedAt }.thenBy { it.id })
            hits.addAll(recent.take(minOf(3, limit - hits.size)))
        }
        return hits
    }

    fun similarity(a: String, b: String): Double {
        val x = normalize(a).split(' ').toSet(); val y = normalize(b).split(' ').toSet()
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return x.intersect(y).size.toDouble() / x.union(y).size
    }
}
