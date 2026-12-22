package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MemoryPage(val items: List<MemoryRecord>, val total: Int, val page: Int, val pages: Int)

/** AI ki darkhwast jo user ke UI confirmation ka intezar kar rahi hai. Sirf RAM mein. */
class PendingAction(val id: String, val kind: Kind, val preview: String, val request: MemoryRequest? = null,
                    val targetId: String = "", val patch: MemoryPatch? = null) {
    enum class Kind { SAVE, UPDATE, DELETE }
}

/** Memory ka central business logic. Pure JVM. */
class MemoryManager(
    val store: MemoryStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onRemoved: (String) -> Unit = {}
) {
    companion object {
        private const val DAY = 86_400_000L
        private const val TEMP_TTL = 7 * DAY
        private const val MAX_SUMMARIES = 200
    }

    @Volatile var onPending: ((PendingAction) -> Unit)? = null
    @Volatile var onCreated: ((MemoryRecord) -> Unit)? = null
    private val pendingList = ArrayList<PendingAction>()
    private val forgottenSessions = HashSet<String>()

    fun ready(): Boolean = try { store.read { it.migration >= 1 } } catch (e: Exception) { false }

    private fun <T> safely(block: () -> MemoryResult<T>): MemoryResult<T> =
        try { block() } catch (e: Exception) { MemoryResult.Error("storage error (${e.javaClass.simpleName}); kuch badla nahi") }

    private fun all(): List<MemoryRecord> = store.read { it.records.toList() }

    fun get(id: String): MemoryRecord? = try { all().firstOrNull { it.id == id } } catch (e: Exception) { null }

    private fun queue(kind: PendingAction.Kind, preview: String, reason: String, request: MemoryRequest? = null,
                      targetId: String = "", patch: MemoryPatch? = null): MemoryResult<Nothing> {
        val same = pendingList.firstOrNull { it.kind == kind && it.targetId == targetId && it.preview == preview }
        val p = same ?: PendingAction("p_" + UUID.randomUUID().toString().take(8), kind, preview, request, targetId, patch)
        if (same == null) {
            pendingList.add(p)
            while (pendingList.size > 20) pendingList.removeAt(0)
            onPending?.invoke(p)
        }
        return MemoryResult.NeedsConfirmation(p.id, reason)
    }

    @Synchronized fun pending(): List<PendingAction> = pendingList.toList()
    @Synchronized fun reject(id: String): Boolean = pendingList.removeAll { it.id == id }

    /** Sirf UI button se call karo; koi AI tool is tak nahi pohanchta. */
    @Synchronized fun confirm(id: String): MemoryResult<Any> {
        val p = pendingList.firstOrNull { it.id == id } ?: return MemoryResult.Error("ye request ab maujood nahi")
        val r: MemoryResult<Any> = when (p.kind) {
            PendingAction.Kind.SAVE -> rememberMemory(p.request!!, confirmedByUser = true, allowSimilar = true)
            PendingAction.Kind.UPDATE -> updateMemory(p.targetId, p.patch!!, confirmedByUser = true)
            PendingAction.Kind.DELETE -> deleteMemory(p.targetId, confirmedByUser = true)
        }
        if (r !is MemoryResult.Error) pendingList.removeAll { it.id == id }
        return r
    }

    private fun validate(content: String): String? = when {
        content.isBlank() -> "content khali hai"
        content.length > MemoryRecord.MAX_CONTENT -> "content ${MemoryRecord.MAX_CONTENT} characters se lamba hai"
        MemoryPrivacy.classify(content) == MemoryPrivacy.Level.SECRET -> "password, key, OTP ya card jaisi cheez save nahi hoti"
        else -> null
    }

    @Synchronized fun detectDuplicateMemory(content: String, category: MemoryCategory, excludeId: String = ""): MemoryResult<Any> = safely {
        val now = clock()
        val live = all().filter { !it.expired(now) && it.id != excludeId }
        val n = MemoryRetrieval.normalize(content)
        val exact = live.firstOrNull { MemoryRetrieval.normalize(it.content) == n }
        val near = live.filter { it.category == category && category != MemoryCategory.CONVERSATION_SUMMARIES }
            .map { it to MemoryRetrieval.similarity(it.content, content) }.filter { it.second >= 0.7 }.maxByOrNull { it.second }
        when {
            exact != null -> MemoryResult.Duplicate(exact)
            near != null -> MemoryResult.Similar(near.first)
            else -> MemoryResult.Ok(Unit)
        }
    }

    @Synchronized fun rememberMemory(request: MemoryRequest, confirmedByUser: Boolean = false, allowSimilar: Boolean = false): MemoryResult<MemoryRecord> = safely {
        val content = request.content.trim()
        validate(content)?.let { return@safely MemoryResult.Error(it) }
        if (!ready()) return@safely MemoryResult.Error("memory migration abhi mukammal nahi")
        val userTyped = request.source == MemorySource.USER_MANUAL
        if (!confirmedByUser && !userTyped && MemoryPrivacy.classify(content) == MemoryPrivacy.Level.SENSITIVE)
            return@safely queue(PendingAction.Kind.SAVE, content, "sensitive maloomat", request = request.copy(content = content))
        when (val dup = detectDuplicateMemory(content, request.category)) {
            is MemoryResult.Duplicate -> {
                val old = dup.existing
                val merged = old.copy(tags = (old.tags + request.tags).distinct(), importance = maxOf(old.importance, request.importance.coerceIn(1, 5)), updatedAt = clock())
                replace(merged)
                return@safely MemoryResult.Duplicate(merged)
            }
            is MemoryResult.Similar -> if (!allowSimilar) return@safely MemoryResult.Similar(dup.existing)
            is MemoryResult.Error -> return@safely MemoryResult.Error(dup.message)
            else -> {}
        }
        val now = clock()
        val expiry = if (request.expiresAt > 0) request.expiresAt
            else if (request.category == MemoryCategory.TEMPORARY_CONTEXT) now + TEMP_TTL else 0L
        val confidence = if (!confirmedByUser && request.source == MemorySource.AI_SUGGESTED) 0.6 else request.confidence.coerceIn(0.0, 1.0)
        val record = MemoryRecord(category = request.category, content = content, keywords = MemoryRetrieval.tokens(content).take(20),
            tags = request.tags.map { it.trim().take(30) }.filter { it.isNotEmpty() }.distinct().take(10), createdAt = now, updatedAt = now,
            importance = request.importance.coerceIn(1, 5), confidence = confidence, source = request.source,
            projectId = request.projectId.trim().take(80), expiresAt = expiry)
        val full = store.write<Boolean> { d -> if (d.records.size >= MemoryStore.MAX_RECORDS) true else { d.records.add(record); false } }
        if (full) return@safely MemoryResult.Error("memory bhar gayi hai; kuch purani yaadein hatao")
        onCreated?.invoke(record)
        MemoryResult.Ok(record)
    }

    private fun replace(r: MemoryRecord) = store.write<Unit> { d ->
        val i = d.records.indexOfFirst { it.id == r.id }
        if (i >= 0) d.records[i] = r
    }

    @Synchronized fun updateMemory(id: String, patch: MemoryPatch, confirmedByUser: Boolean = false): MemoryResult<MemoryRecord> = safely {
        val old = get(id) ?: return@safely MemoryResult.Error("id nahi mili: $id")
        val content = patch.content?.trim() ?: old.content
        val changed = content != old.content
        if (changed) {
            validate(content)?.let { return@safely MemoryResult.Error(it) }
            if (!confirmedByUser) return@safely queue(PendingAction.Kind.UPDATE, "${old.content.take(120)}  ->  ${content.take(120)}",
                "mawaad badalna", targetId = id, patch = patch)
        }
        val category = patch.category ?: old.category
        var expiry = patch.expiresAt ?: old.expiresAt
        if (expiry == 0L && category == MemoryCategory.TEMPORARY_CONTEXT && old.category != category) expiry = clock() + TEMP_TTL
        val next = old.copy(content = content, category = category, tags = patch.tags ?: old.tags,
            keywords = if (changed) MemoryRetrieval.tokens(content).take(20) else old.keywords,
            importance = (patch.importance ?: old.importance).coerceIn(1, 5), projectId = patch.projectId ?: old.projectId,
            expiresAt = expiry, updatedAt = clock(), source = if (changed) MemorySource.USER_MANUAL else old.source,
            confidence = if (changed) 1.0 else old.confidence)
        if (changed) {
            store.write<Unit>(purge = true) { d -> val i = d.records.indexOfFirst { it.id == id }; if (i >= 0) d.records[i] = next }
            onRemoved(old.content)
        } else replace(next)
        MemoryResult.Ok(next)
    }

    @Synchronized fun deleteMemory(id: String, confirmedByUser: Boolean = false): MemoryResult<MemoryRecord> = safely {
        val old = get(id) ?: return@safely MemoryResult.Error("id nahi mili: $id")
        if (!confirmedByUser) return@safely queue(PendingAction.Kind.DELETE, old.content.take(200), "delete", targetId = id)
        store.write<Unit>(purge = true) { d -> d.records.removeAll { it.id == id } }
        old.conversation?.let { forgottenSessions.add(it.sessionId) }
        onRemoved(old.content)
        MemoryResult.Ok(old)
    }

    @Synchronized fun searchMemories(query: String, filter: MemoryFilter = MemoryFilter()): MemoryResult<List<MemoryRecord>> = safely {
        val now = clock()
        val list = if (query.isBlank()) sorted(all().filter { MemoryRetrieval.matches(it, filter, now) })
        else MemoryRetrieval.rank(all(), query, filter, now).map { it.record }
        MemoryResult.Ok(list)
    }

    /** Prompt / AI ke liye: limited, relevant, aur 'secret' tag wali kabhi nahi. */
    @Synchronized fun recallMemories(query: String, project: String = "", filter: MemoryFilter = MemoryFilter(), limit: Int = 6): MemoryResult<List<MemoryRecord>> = safely {
        val now = clock()
        val hits = MemoryRetrieval.recall(all().filter { "secret" !in it.tags }, query, filter, now, limit.coerceIn(1, 20), project)
        // lastAccessed din mein ek dafa likhte hain, taaki har sawal par disk write na ho
        val stale = hits.filter { now - it.lastAccessedAt > DAY }.map { it.id }.toSet()
        if (stale.isNotEmpty()) try {
            store.write<Unit> { d -> for (i in d.records.indices) if (d.records[i].id in stale) d.records[i] = d.records[i].copy(lastAccessedAt = now) }
        } catch (e: Exception) { }
        MemoryResult.Ok(hits)
    }

    private fun sorted(l: List<MemoryRecord>) =
        l.sortedWith(compareByDescending<MemoryRecord> { it.pinned }.thenByDescending { it.updatedAt }.thenBy { it.id })

    @Synchronized fun listMemories(filter: MemoryFilter = MemoryFilter(), page: Int = 0, pageSize: Int = 10): MemoryResult<MemoryPage> = safely {
        val now = clock()
        val l = sorted(all().filter { MemoryRetrieval.matches(it, filter, now) })
        val size = pageSize.coerceIn(1, 100)
        val pages = maxOf(1, (l.size + size - 1) / size)
        val p = page.coerceIn(0, pages - 1)
        MemoryResult.Ok(MemoryPage(l.drop(p * size).take(size), l.size, p, pages))
    }

    @Synchronized fun pinMemory(id: String, pinned: Boolean): MemoryResult<MemoryRecord> = safely {
        val old = get(id) ?: return@safely MemoryResult.Error("id nahi mili: $id")
        val next = old.copy(pinned = pinned, updatedAt = clock())
        replace(next)
        MemoryResult.Ok(next)
    }

    /** Text mode ki tajweez: hamesha user ke confirm ka intezar. */
    @Synchronized fun suggestMemory(content: String, category: MemoryCategory = MemoryCategory.USER_PREFERENCES): MemoryResult<Any> = safely {
        validate(content)?.let { return@safely MemoryResult.Error(it) }
        val dup = detectDuplicateMemory(content, category)
        if (dup !is MemoryResult.Ok) return@safely dup
        queue(PendingAction.Kind.SAVE, content, "tajweez", request = MemoryRequest(content, category, source = MemorySource.AI_SUGGESTED))
    }

    /** Muddat poori yaadein hatata hai (pinned kabhi nahi). */
    @Synchronized fun expireTemporaryMemories(): MemoryResult<Int> = safely {
        val now = clock()
        val gone = all().filter { it.expired(now) }
        if (gone.isNotEmpty()) {
            val ids = gone.map { it.id }.toSet()
            store.write<Unit>(purge = true) { d -> d.records.removeAll { it.id in ids } }
            gone.forEach { onRemoved(it.content) }
        }
        MemoryResult.Ok(gone.size)
    }

    /** User ke kehne par do ya zyada yaadon ko ek karta hai. Na-milti cheezen merge nahi hoti. */
    @Synchronized fun mergeRelatedMemories(ids: List<String>, confirmedByUser: Boolean): MemoryResult<MemoryRecord> = safely {
        if (!confirmedByUser) return@safely MemoryResult.Error("merge sirf user ke confirmation se")
        val records = all().filter { it.id in ids }.sortedByDescending { it.updatedAt }
        if (records.size < 2) return@safely MemoryResult.Error("merge ke liye 2 yaadein chahiye")
        val head = records.first()
        if (records.any { it.category != head.category || MemoryRetrieval.similarity(it.content, head.content) < 0.5 })
            return@safely MemoryResult.Error("ye yaadein aapas mein judi nahi lagti")
        val content = records.map { it.content }.distinct().joinToString(" | ")
        if (content.length > MemoryRecord.MAX_CONTENT) return@safely MemoryResult.Error("merged content bohat lamba hai")
        val merged = head.copy(content = content, keywords = MemoryRetrieval.tokens(content).take(20),
            tags = records.flatMap { it.tags }.distinct(), createdAt = records.minOf { it.createdAt }, updatedAt = clock(),
            importance = records.maxOf { it.importance }, pinned = records.any { it.pinned })
        store.write<Unit>(purge = true) { d -> d.records.removeAll { r -> records.any { it.id == r.id } }; d.records.add(merged) }
        MemoryResult.Ok(merged)
    }

    /**
     * Extractive khulasa: sirf user ke apne alfaaz, koi AI call nahi, kuch gharta nahi.
     * lines = (role "u"/"s", text). Ek session ka ek hi record hota hai.
     */
    @Synchronized fun summarizeConversation(sessionId: String, lines: List<Pair<String, String>>, projects: List<String> = emptyList()): MemoryResult<MemoryRecord> = safely {
        if (!ready()) return@safely MemoryResult.Error("memory migration abhi mukammal nahi")
        if (sessionId in forgottenSessions) return@safely MemoryResult.Error("user ne ye khulasa delete kiya tha")
        val user = lines.filter { it.first == "u" }.map { it.second.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length > 3 && MemoryPrivacy.classify(it) == MemoryPrivacy.Level.OK }
        if (user.size < 2) return@safely MemoryResult.Error("khulase ke liye baat bohat choti hai")
        fun pick(re: Regex) = user.filter { re.containsMatchIn(it) }.takeLast(4).map { it.take(120) }
        val decisions = pick(Regex("(?i)(decide|decision|final|we will|let'?s |faisla|tay |karenge|rakhenge)"))
        val follow = pick(Regex("(?i)(later|tomorrow|next time|todo|remind|pending|baad mein|karna hai|agli baar)"))
        val commits = pick(Regex("(?i)(i will|i'll|i promise|main .{0,30}(karunga|karungi|doonga)|waada)"))
        val topics = user.flatMap { MemoryRetrieval.tokens(it) }.filter { it.length > 3 }.groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(5).map { it.key }
        val project = projects.firstOrNull { p -> p.isNotBlank() && user.any { it.contains(p, true) } } ?: ""
        val now = clock()
        val old = all().firstOrNull { it.conversation?.sessionId == sessionId }
        val related = all().filter { it.conversation == null && it.createdAt >= (old?.createdAt ?: (now - DAY)) && it.source == MemorySource.USER_EXPLICIT }.map { it.id }.takeLast(10)
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val text = buildString {
            append("Baat-cheet $day. Topics: ${topics.joinToString(", ")}.")
            if (decisions.isNotEmpty()) append(" Decisions: ${decisions.joinToString(" | ")}.")
            if (follow.isNotEmpty()) append(" Follow-up: ${follow.joinToString(" | ")}.")
            append(" User ne kaha: ${user.takeLast(5).joinToString(" | ") { it.take(100) }}")
        }.take(MemoryRecord.MAX_CONTENT)
        val meta = ConversationMemory(sessionId, now, topics, decisions, follow, commits, related)
        val record = (old ?: MemoryRecord(category = MemoryCategory.CONVERSATION_SUMMARIES, content = text, createdAt = now, updatedAt = now,
            importance = 2, confidence = 0.5, source = MemorySource.AI_SUMMARY)).copy(content = text,
            keywords = (topics + MemoryRetrieval.tokens(text)).distinct().take(20), updatedAt = now, projectId = project, conversation = meta)
        store.write<Unit> { d ->
            d.records.removeAll { it.id == record.id }
            d.records.add(record)
            val extra = d.records.filter { it.category == MemoryCategory.CONVERSATION_SUMMARIES && !it.pinned }.sortedBy { it.updatedAt }
            val drop = extra.take(maxOf(0, extra.size - MAX_SUMMARIES)).map { it.id }.toSet()
            d.records.removeAll { it.id in drop }
        }
        MemoryResult.Ok(record)
    }

    fun migrateLegacyMemories(): MemoryResult<Int> = MemoryMigration(store.dir, store, clock).run()

    @Synchronized fun clearAllMemories(confirmedByUser: Boolean): MemoryResult<Int> = safely {
        if (!confirmedByUser) return@safely MemoryResult.Error("clear-all sirf app mein user ke confirmation se")
        val n = all().size
        store.wipeFiles()
        store.write<Unit>(purge = true) { d -> d.records.clear(); d.rejected.clear(); d.migration = 1 }
        pendingList.clear()
        MemoryResult.Ok(n)
    }

    /** Restore: validate karke merge. Kharab input par maujooda data ko haath nahi lagta. */
    @Synchronized fun importBackup(text: String): MemoryResult<Int> = safely {
        val incoming = try {
            val o = JSONObject(text)
            if (o.optInt("schema") !in 1..MemoryRecord.SCHEMA) return@safely MemoryResult.Error("backup ka memory format support nahi")
            val a: JSONArray = o.getJSONArray("records")
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { MemoryRecord.fromJson(it) } }
        } catch (e: org.json.JSONException) { return@safely MemoryResult.Error("backup ki memory file kharab hai") }
        var added = 0
        store.write<Unit> { d ->
            val index = HashMap<String, Int>()
            d.records.forEachIndexed { i, r -> index[r.id] = i }
            val texts = d.records.map { MemoryRetrieval.normalize(it.content) }.toHashSet()
            for (r in incoming) {
                val i = index[r.id]
                if (i != null) {
                    if (r.updatedAt > d.records[i].updatedAt) { d.records[i] = r; added++ }
                } else if (d.records.size < MemoryStore.MAX_RECORDS && texts.add(MemoryRetrieval.normalize(r.content))) {
                    index[r.id] = d.records.size; d.records.add(r); added++
                }
            }
        }
        MemoryResult.Ok(added)
    }

    /** Purane backup ke memory.json ke facts jodta hai (duplicates chhor kar). */
    @Synchronized fun importLegacyFacts(facts: List<String>): MemoryResult<Int> = safely {
        var added = 0
        val now = clock()
        store.write<Unit> { d ->
            val texts = d.records.map { MemoryRetrieval.normalize(it.content) }.toHashSet()
            for (f in facts) if (f.isNotBlank() && d.records.size < MemoryStore.MAX_RECORDS && texts.add(MemoryRetrieval.normalize(f))) {
                d.records.add(MemoryMigration.legacyRecord(f, MemoryCategory.PERSONAL_FACTS, now)); added++
            }
        }
        MemoryResult.Ok(added)
    }
}
