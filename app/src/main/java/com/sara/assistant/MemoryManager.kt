package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MemoryPage(val items: List<MemoryRecord>, val total: Int, val page: Int, val pages: Int)

/** AI ki darkhwast jo user ke UI confirmation ka intezar kar rahi hai. Database mein mehfooz; muddat ke baad nahi chalti. */
class PendingAction(val id: String, val kind: Kind, val preview: String, val request: MemoryRequest? = null,
                    val targetId: String = "", val patch: MemoryPatch? = null, val createdAt: Long = 0L,
                    val ids: List<String> = emptyList()) {
    enum class Kind { SAVE, UPDATE, DELETE, MERGE }

    fun toJson(): JSONObject {
        val o = JSONObject().put("id", id).put("kind", kind.name).put("preview", preview).put("targetId", targetId)
            .put("createdAt", createdAt).put("ids", JSONArray(ids))
        request?.let { o.put("request", it.toJson()) }; patch?.let { o.put("patch", it.toJson()) }
        return o
    }

    companion object {
        const val TTL = 7 * 86_400_000L
        fun fromJson(o: JSONObject): PendingAction? {
            val kind = Kind.values().firstOrNull { it.name == o.optString("kind") } ?: return null
            return PendingAction(o.getString("id"), kind, o.optString("preview"), o.optJSONObject("request")?.let { MemoryRequest.fromJson(it) },
                o.optString("targetId"), o.optJSONObject("patch")?.let { MemoryPatch.fromJson(it) }, o.optLong("createdAt"), o.strings("ids"))
        }
    }
}

class MemoryHealth(val total: Int, val categories: Map<MemoryCategory, Int>, val archived: Int, val expired: Int, val pending: Int,
                   val bytes: Long, val problem: String)

class MemoryIssue(val a: MemoryRecord, val b: MemoryRecord, val contradiction: Boolean)

/** Memory ka central business logic. Pure JVM. */
class MemoryManager(
    val store: MemoryRepo,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onRemoved: (String) -> Unit = {},
    private val dir: File = (store as? MemoryStore)?.dir ?: File(".")
) {
    companion object {
        private const val DAY = 86_400_000L
        private const val TEMP_TTL = 7 * DAY
        private const val MAX_SUMMARIES = 200
    }

    @Volatile var onPending: ((PendingAction) -> Unit)? = null
    @Volatile var onCreated: ((MemoryRecord) -> Unit)? = null
    /** Project ke naam, entity pehchanne ke liye. */
    @Volatile var knownNames: () -> List<String> = { emptyList() }

    fun ready(): Boolean = try { store.migration >= 1 } catch (e: Exception) { false }

    private fun <T> safely(block: () -> MemoryResult<T>): MemoryResult<T> =
        try { block() } catch (e: Exception) { MemoryResult.Error("storage error (${e.javaClass.simpleName}); kuch badla nahi") }

    fun get(id: String): MemoryRecord? = try { store.get(id) } catch (e: Exception) { null }

    private fun queue(kind: PendingAction.Kind, preview: String, reason: String, request: MemoryRequest? = null,
                      targetId: String = "", patch: MemoryPatch? = null, ids: List<String> = emptyList()): MemoryResult<Nothing> {
        val open = pending()
        val same = open.firstOrNull { it.kind == kind && it.targetId == targetId && it.preview == preview }
        val p = same ?: PendingAction("p_" + UUID.randomUUID().toString().take(8), kind, preview, request, targetId, patch, clock(), ids)
        if (same == null) {
            store.pendingPut(p)
            open.dropLast(49).forEach { store.pendingRemove(it.id) }
            onPending?.invoke(p)
        }
        return MemoryResult.NeedsConfirmation(p.id, reason)
    }

    /** Muddat wali darkhwasten yahin mit jati hain. */
    @Synchronized fun pending(): List<PendingAction> = try {
        val (old, live) = store.pendingAll().partition { clock() - it.createdAt > PendingAction.TTL }
        old.forEach { store.pendingRemove(it.id) }
        live
    } catch (e: Exception) { emptyList() }

    @Synchronized fun reject(id: String): Boolean = try { store.pendingRemove(id) } catch (e: Exception) { false }

    /** Sirf UI button se call karo; koi AI tool is tak nahi pohanchta. */
    @Synchronized fun confirm(id: String): MemoryResult<Any> {
        val p = pending().firstOrNull { it.id == id } ?: return MemoryResult.Error("ye request ab maujood nahi (ya muddat guzar gayi)")
        val r: MemoryResult<Any> = when (p.kind) {
            PendingAction.Kind.SAVE -> rememberMemory(p.request!!, confirmedByUser = true, allowSimilar = true)
            PendingAction.Kind.UPDATE -> updateMemory(p.targetId, p.patch!!, confirmedByUser = true)
            PendingAction.Kind.DELETE -> deleteMemory(p.targetId, confirmedByUser = true)
            PendingAction.Kind.MERGE -> mergeRelatedMemories(p.ids, confirmedByUser = true)
        }
        if (r !is MemoryResult.Error) store.pendingRemove(id)
        return r
    }

    private fun validate(content: String): String? = when {
        content.isBlank() -> "content khali hai"
        content.length > MemoryRecord.MAX_CONTENT -> "content ${MemoryRecord.MAX_CONTENT} characters se lamba hai"
        MemoryPrivacy.classify(content) == MemoryPrivacy.Level.SECRET -> "password, key, OTP ya card jaisi cheez save nahi hoti"
        else -> null
    }

    private fun near(content: String): List<MemoryRecord> =
        store.candidates(MemoryText.terms(content), MemoryFilter(), clock())

    @Synchronized fun detectDuplicateMemory(content: String, category: MemoryCategory, excludeId: String = ""): MemoryResult<Any> = safely {
        val n = MemoryRetrieval.normalize(content)
        val live = near(content).filter { it.id != excludeId }
        val exact = live.firstOrNull { MemoryRetrieval.normalize(it.content) == n }
        val close = live.filter { it.category == category && category != MemoryCategory.CONVERSATION_SUMMARIES && !MemoryText.contradicts(it.content, content) }
            .map { it to MemoryRetrieval.similarity(it.content, content) }.filter { it.second >= 0.7 }.maxByOrNull { it.second }
        when {
            exact != null -> MemoryResult.Duplicate(exact)
            close != null -> MemoryResult.Similar(close.first)
            else -> MemoryResult.Ok(Unit)
        }
    }

    @Synchronized fun findContradiction(content: String): MemoryRecord? = try {
        near(content).firstOrNull { it.category != MemoryCategory.CONVERSATION_SUMMARIES && MemoryText.contradicts(it.content, content) }
    } catch (e: Exception) { null }

    @Synchronized fun rememberMemory(request: MemoryRequest, confirmedByUser: Boolean = false, allowSimilar: Boolean = false): MemoryResult<MemoryRecord> = safely {
        val content = request.content.trim()
        validate(content)?.let { return@safely MemoryResult.Error(it) }
        if (!ready()) return@safely MemoryResult.Error("memory migration abhi mukammal nahi")
        val userTyped = request.source == MemorySource.USER_MANUAL
        val level = MemoryPrivacy.classify(content)
        if (!confirmedByUser && !userTyped && level == MemoryPrivacy.Level.SENSITIVE)
            return@safely queue(PendingAction.Kind.SAVE, content, "sensitive maloomat", request = request.copy(content = content))
        when (val dup = detectDuplicateMemory(content, request.category)) {
            is MemoryResult.Duplicate -> {
                val old = dup.existing
                val merged = old.copy(tags = (old.tags + request.tags).distinct(), importance = maxOf(old.importance, request.importance.coerceIn(1, 5)), updatedAt = clock())
                store.apply(listOf(merged))
                return@safely MemoryResult.Duplicate(merged)
            }
            is MemoryResult.Similar -> if (!allowSimilar) return@safely MemoryResult.Similar(dup.existing)
            is MemoryResult.Error -> return@safely MemoryResult.Error(dup.message)
            else -> {}
        }
        // correction: purani baat chup chaap nahi mitti, na ulti baat saath save hoti hai
        if (!confirmedByUser && !userTyped) findContradiction(content)?.let { old ->
            return@safely queue(PendingAction.Kind.UPDATE, "${old.content.take(120)}  ->  ${content.take(120)}",
                "purani yaad se takraao (${old.id})", targetId = old.id, patch = MemoryPatch(content = content))
        }
        if (store.count() >= store.capacity) return@safely MemoryResult.Error("memory bhar gayi hai; kuch purani yaadein hatao")
        val now = clock()
        val expiry = if (request.expiresAt > 0) request.expiresAt
            else if (request.category == MemoryCategory.TEMPORARY_CONTEXT) now + TEMP_TTL else 0L
        val confidence = if (!confirmedByUser && request.source == MemorySource.AI_SUGGESTED) 0.6 else request.confidence.coerceIn(0.0, 1.0)
        // user ne UI mein confirm kiya to ab ye tajweez nahi, user ki baat hai
        val source = if (confirmedByUser && request.source == MemorySource.AI_SUGGESTED) MemorySource.USER_EXPLICIT else request.source
        val record = MemoryRecord(category = request.category, content = content, keywords = MemoryRetrieval.tokens(content).take(20),
            tags = request.tags.map { it.trim().take(30) }.filter { it.isNotEmpty() }.distinct().take(10), createdAt = now, updatedAt = now,
            importance = request.importance.coerceIn(1, 5), confidence = confidence, source = source,
            projectId = request.projectId.trim().take(80), expiresAt = expiry, entities = MemoryText.entities(content, knownNames()),
            sessionId = request.sessionId, eventAt = MemoryText.eventTime(content, now),
            privacy = if (level == MemoryPrivacy.Level.OK) "normal" else "sensitive")
        store.apply(listOf(record))
        onCreated?.invoke(record)
        MemoryResult.Ok(record)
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
            entities = if (changed) MemoryText.entities(content, knownNames()) else old.entities,
            eventAt = if (changed) MemoryText.eventTime(content, clock()) else old.eventAt,
            importance = (patch.importance ?: old.importance).coerceIn(1, 5), projectId = patch.projectId ?: old.projectId,
            expiresAt = expiry, updatedAt = clock(), source = if (changed) MemorySource.USER_MANUAL else old.source,
            confidence = if (changed) 1.0 else old.confidence)
        store.apply(listOf(next), purge = changed)
        if (changed) {
            // user ki apni correction ki tareekh rakhte hain (delete par ye bhi mit jati hai)
            store.addHistory(id, old.content, clock())
            onRemoved(old.content)
        }
        MemoryResult.Ok(next)
    }

    @Synchronized fun deleteMemory(id: String, confirmedByUser: Boolean = false): MemoryResult<MemoryRecord> = safely {
        val old = get(id) ?: return@safely MemoryResult.Error("id nahi mili: $id")
        if (!confirmedByUser) return@safely queue(PendingAction.Kind.DELETE, old.content.take(200), "delete", targetId = id)
        store.apply(delete = setOf(id), purge = true)
        old.conversation?.let { store.setMeta("forgot:" + it.sessionId, "1") }
        onRemoved(old.content)
        MemoryResult.Ok(old)
    }

    /** Khali query = sab (UI ke liye listMemories use karo); warna index se ranked. */
    @Synchronized fun searchMemories(query: String, filter: MemoryFilter = MemoryFilter()): MemoryResult<List<MemoryRecord>> = safely {
        val now = clock()
        val list = if (query.isBlank()) sorted(store.all().filter { MemoryRetrieval.matches(it, filter, now) })
        else MemoryRetrieval.rank(store.candidates(MemoryText.terms(query), filter, now), query, filter, now).map { it.record }
        MemoryResult.Ok(list)
    }

    /** Prompt / AI ke liye: limited, relevant, aur 'secret' tag wali kabhi nahi. */
    @Synchronized fun recallMemories(query: String, project: String = "", filter: MemoryFilter = MemoryFilter(), limit: Int = 6): MemoryResult<List<MemoryRecord>> = safely {
        val now = clock()
        val pool = LinkedHashMap<String, MemoryRecord>()
        store.candidates(MemoryText.terms(query), filter, now).forEach { pool[it.id] = it }
        // "pichla kaam jaari rakho" jaisi baat mein lafz nahi milte, is liye taaza context bhi
        for (c in listOf(MemoryCategory.CONVERSATION_SUMMARIES, MemoryCategory.PROJECT_CONTEXT))
            if (filter.category == null) store.page(filter.copy(category = c), now, 0, 5).first.forEach { pool[it.id] = it }
        if (project.isNotBlank()) store.page(filter.copy(projectId = project), now, 0, 10).first.forEach { pool[it.id] = it }
        val hits = MemoryRetrieval.recall(pool.values.filter { "secret" !in it.tags }, query, filter, now, limit.coerceIn(1, 20), project)
        // access history din mein ek dafa likhte hain, taaki har sawal par disk write na ho
        val stale = hits.filter { now - it.lastAccessedAt > DAY }.map { it.copy(lastAccessedAt = now, accessCount = it.accessCount + 1) }
        if (stale.isNotEmpty()) try { store.apply(stale) } catch (e: Exception) { }
        MemoryResult.Ok(hits)
    }

    private fun sorted(l: List<MemoryRecord>) =
        l.sortedWith(compareByDescending<MemoryRecord> { it.pinned }.thenByDescending { it.updatedAt }.thenBy { it.id })

    @Synchronized fun listMemories(filter: MemoryFilter = MemoryFilter(), page: Int = 0, pageSize: Int = 10): MemoryResult<MemoryPage> = safely {
        val now = clock()
        val size = pageSize.coerceIn(1, 100)
        var p = maxOf(0, page)
        var res = store.page(filter, now, p * size, size)
        val pages = maxOf(1, (res.second + size - 1) / size)
        if (p >= pages) { p = pages - 1; res = store.page(filter, now, p * size, size) }
        MemoryResult.Ok(MemoryPage(res.first, res.second, p, pages))
    }

    @Synchronized fun top(limit: Int, filter: MemoryFilter = MemoryFilter()): List<MemoryRecord> =
        try { store.top(filter, clock(), limit) } catch (e: Exception) { emptyList() }

    @Synchronized fun pinMemory(id: String, pinned: Boolean): MemoryResult<MemoryRecord> = safely {
        val old = get(id) ?: return@safely MemoryResult.Error("id nahi mili: $id")
        val next = old.copy(pinned = pinned, updatedAt = clock())
        store.apply(listOf(next))
        MemoryResult.Ok(next)
    }

    /** Archive = prompt aur talash se bahar, magar mehfooz. Wapas ho sakta hai. */
    @Synchronized fun archiveMemory(id: String, archived: Boolean): MemoryResult<MemoryRecord> = safely {
        val old = get(id) ?: return@safely MemoryResult.Error("id nahi mili: $id")
        val next = old.copy(archived = archived, updatedAt = clock())
        store.apply(listOf(next))
        MemoryResult.Ok(next)
    }

    @Synchronized fun related(id: String): List<MemoryRecord> = try {
        val me = store.get(id)
        val ids = LinkedHashSet(store.links(id))
        if (me != null && me.projectId.isNotBlank()) store.page(MemoryFilter(projectId = me.projectId), clock(), 0, 10).first.forEach { ids.add(it.id) }
        ids.remove(id)
        ids.mapNotNull { store.get(it) }.filter { !it.archived && "secret" !in it.tags }.take(12)
    } catch (e: Exception) { emptyList() }

    /** Naya pehle; tareekh = matn wali tareekh, warna kab bani. */
    @Synchronized fun timeline(from: Long = 0L, to: Long = Long.MAX_VALUE, project: String = "", limit: Int = 30): List<MemoryRecord> = try {
        fun t(r: MemoryRecord) = if (r.eventAt > 0) r.eventAt else r.createdAt
        store.all().filter { !it.archived && "secret" !in it.tags && t(it) in from..to && (project.isBlank() || it.projectId.equals(project, true)) }
            .sortedByDescending { t(it) }.take(limit)
    } catch (e: Exception) { emptyList() }

    /** Taaza [window] records mein duplicate aur takraao (poori database ka O(n^2) nahi). Sirf batata hai. */
    @Synchronized fun review(window: Int = 200, max: Int = 20): List<MemoryIssue> = try {
        val recent = store.page(MemoryFilter(), clock(), 0, window).first.filter { it.category != MemoryCategory.CONVERSATION_SUMMARIES }
        val seen = HashSet<String>()
        val out = ArrayList<MemoryIssue>()
        for (a in recent) {
            if (out.size >= max) break
            for (b in near(a.content)) {
                if (a.id == b.id || b.category == MemoryCategory.CONVERSATION_SUMMARIES) continue
                val clash = MemoryText.contradicts(a.content, b.content)
                if ((clash || MemoryRetrieval.similarity(a.content, b.content) >= 0.7) && seen.add(listOf(a.id, b.id).sorted().joinToString())) {
                    out.add(MemoryIssue(a, b, clash)); if (out.size >= max) break
                }
            }
        }
        out
    } catch (e: Exception) { emptyList() }

    /** AI ke liye: merge sirf tajweez ban kar user ke paas jati hai. */
    @Synchronized fun proposeMerge(issue: MemoryIssue): MemoryResult<Nothing> = safely {
        queue(PendingAction.Kind.MERGE, "${issue.a.content.take(100)}  +  ${issue.b.content.take(100)}", "merge", ids = listOf(issue.a.id, issue.b.id))
    }

    @Synchronized fun health(): MemoryHealth? = try {
        val now = clock()
        val cats = store.categoryCounts()
        MemoryHealth(store.count(), cats, store.page(MemoryFilter(archivedOnly = true, includeExpired = true), now, 0, 1).second,
            store.page(MemoryFilter(includeExpired = true), now, 0, 1).second - store.page(MemoryFilter(), now, 0, 1).second,
            pending().size, store.sizeBytes(), store.integrity().ifEmpty { store.problem })
    } catch (e: Exception) { null }

    /** Text mode ki tajweez: hamesha user ke confirm ka intezar. */
    @Synchronized fun suggestMemory(content: String, category: MemoryCategory = MemoryCategory.USER_PREFERENCES): MemoryResult<Any> = safely {
        validate(content)?.let { return@safely MemoryResult.Error(it) }
        val dup = detectDuplicateMemory(content, category)
        if (dup !is MemoryResult.Ok) return@safely dup
        findContradiction(content)?.let { old ->
            return@safely queue(PendingAction.Kind.UPDATE, "${old.content.take(120)}  ->  ${content.take(120)}", "purani yaad se takraao",
                targetId = old.id, patch = MemoryPatch(content = content))
        }
        queue(PendingAction.Kind.SAVE, content, "tajweez", request = MemoryRequest(content, category, source = MemorySource.AI_SUGGESTED))
    }

    /** Muddat poori yaadein hatata hai (pinned aur user-confirmed permanent kabhi nahi). */
    @Synchronized fun expireTemporaryMemories(): MemoryResult<Int> = safely {
        val now = clock()
        val gone = store.page(MemoryFilter(includeExpired = true), now, 0, Int.MAX_VALUE).first.filter { it.expired(now) }
        if (gone.isNotEmpty()) {
            store.apply(delete = gone.map { it.id }.toSet(), purge = true)
            gone.forEach { onRemoved(it.content) }
        }
        MemoryResult.Ok(gone.size)
    }

    /** User ke kehne par do ya zyada yaadon ko ek karta hai. Na-milti cheezen merge nahi hoti. */
    @Synchronized fun mergeRelatedMemories(ids: List<String>, confirmedByUser: Boolean): MemoryResult<MemoryRecord> = safely {
        if (!confirmedByUser) return@safely MemoryResult.Error("merge sirf user ke confirmation se")
        val records = ids.distinct().mapNotNull { store.get(it) }.sortedByDescending { it.updatedAt }
        if (records.size < 2) return@safely MemoryResult.Error("merge ke liye 2 yaadein chahiye")
        val head = records.first()
        if (records.any { it.category != head.category || MemoryRetrieval.similarity(it.content, head.content) < 0.5 })
            return@safely MemoryResult.Error("ye yaadein aapas mein judi nahi lagti")
        val content = records.map { it.content }.distinct().joinToString(" | ")
        if (content.length > MemoryRecord.MAX_CONTENT) return@safely MemoryResult.Error("merged content bohat lamba hai")
        val merged = head.copy(content = content, keywords = MemoryRetrieval.tokens(content).take(20),
            tags = records.flatMap { it.tags }.distinct(), createdAt = records.minOf { it.createdAt }, updatedAt = clock(),
            importance = records.maxOf { it.importance }, pinned = records.any { it.pinned })
        records.drop(1).forEach { store.addHistory(head.id, it.content, clock()) }
        store.apply(listOf(merged), records.drop(1).map { it.id }.toSet(), purge = true)
        MemoryResult.Ok(merged)
    }

    /**
     * Extractive khulasa: sirf user ke apne alfaaz, koi AI call nahi, kuch gharta nahi.
     * lines = (role "u"/"s", text). Ek session ka ek hi record hota hai.
     */
    @Synchronized fun summarizeConversation(sessionId: String, lines: List<Pair<String, String>>, projects: List<String> = emptyList()): MemoryResult<MemoryRecord> = safely {
        if (!ready()) return@safely MemoryResult.Error("memory migration abhi mukammal nahi")
        if (store.meta("forgot:$sessionId") == "1") return@safely MemoryResult.Error("user ne ye khulasa delete kiya tha")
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
        val recent = store.page(MemoryFilter(), now, 0, 100).first
        val old = recent.firstOrNull { it.conversation?.sessionId == sessionId }
            ?: store.page(MemoryFilter(category = MemoryCategory.CONVERSATION_SUMMARIES), now, 0, 50).first.firstOrNull { it.conversation?.sessionId == sessionId }
        val related = recent.filter { it.conversation == null && it.createdAt >= (old?.createdAt ?: (now - DAY)) && it.source == MemorySource.USER_EXPLICIT }.map { it.id }.takeLast(10)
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
            keywords = (topics + MemoryRetrieval.tokens(text)).distinct().take(20), updatedAt = now, projectId = project, conversation = meta, sessionId = sessionId)
        val drop = if (store.capacity == Int.MAX_VALUE) emptySet() else
            store.page(MemoryFilter(category = MemoryCategory.CONVERSATION_SUMMARIES), now, MAX_SUMMARIES, Int.MAX_VALUE).first
                .filter { !it.pinned }.map { it.id }.toSet()
        store.apply(listOf(record), drop - record.id)
        MemoryResult.Ok(record)
    }

    /** AI khulasa: maujooda session record ka matn badalta hai, user-confirmed nahi banta. */
    @Synchronized fun setSummaryText(id: String, text: String): Boolean = try {
        val r = store.get(id)
        if (r == null || text.isBlank() || MemoryPrivacy.classify(text) != MemoryPrivacy.Level.OK) false else {
            val c = text.trim().take(MemoryRecord.MAX_CONTENT)
            store.apply(listOf(r.copy(content = c, keywords = MemoryRetrieval.tokens(c).take(20), updatedAt = clock())), purge = true)
            true
        }
    } catch (e: Exception) { false }

    /** Project/task record: ek key ka ek hi record, naya haal purane ki jagah (history ke saath). */
    @Synchronized fun upsertAuto(key: String, content: String, category: MemoryCategory, project: String = ""): MemoryResult<MemoryRecord> = safely {
        val c = content.trim().take(MemoryRecord.MAX_CONTENT)
        validate(c)?.let { return@safely MemoryResult.Error(it) }
        if (!ready() || MemoryPrivacy.classify(c) != MemoryPrivacy.Level.OK) return@safely MemoryResult.Error("auto capture ke qabil nahi")
        val now = clock()
        val id = "a_" + Integer.toHexString(key.lowercase().hashCode())
        val old = store.get(id)
        if (old != null && old.confirmed) return@safely MemoryResult.Duplicate(old)   // user ki edit ko haath nahi
        if (old != null && old.content == c) return@safely MemoryResult.Duplicate(old)
        if (old != null) store.addHistory(id, old.content, now)
        val r = MemoryRecord(id = id, category = category, content = c, keywords = MemoryRetrieval.tokens(c).take(20), tags = listOf("auto"),
            createdAt = old?.createdAt ?: now, updatedAt = now, source = MemorySource.AI_SUMMARY, confidence = 0.7, projectId = project.take(80),
            pinned = old?.pinned ?: false, entities = MemoryText.entities(c, knownNames()), eventAt = MemoryText.eventTime(c, now))
        store.apply(listOf(r))
        MemoryResult.Ok(r)
    }

    fun migrateLegacyMemories(): MemoryResult<Int> = MemoryMigration(dir, store, clock).run()

    @Synchronized fun clearAllMemories(confirmedByUser: Boolean): MemoryResult<Int> = safely {
        if (!confirmedByUser) return@safely MemoryResult.Error("clear-all sirf app mein user ke confirmation se")
        val n = store.count()
        store.wipe()
        store.migration = 1
        onRemoved("")   // snapshot aur purani copies bhi saaf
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
        val have = store.all()
        val byId = have.associateBy { it.id }
        val texts = have.map { MemoryRetrieval.normalize(it.content) }.toHashSet()
        val put = ArrayList<MemoryRecord>()
        var room = store.capacity - have.size
        for (r in incoming) {
            val old = byId[r.id]
            if (old != null) { if (r.updatedAt > old.updatedAt) put.add(r) }
            else if (room > 0 && texts.add(MemoryRetrieval.normalize(r.content))) { put.add(r); room-- }
        }
        if (put.isNotEmpty()) store.apply(put)
        MemoryResult.Ok(put.size)
    }

    /** Poori memory ek JSON text mein (backup / export). Wahi format jo importBackup parhta hai. */
    @Synchronized fun exportJson(): String {
        val a = JSONArray()
        store.all().forEach { a.put(it.toJson()) }
        return JSONObject().put("schema", MemoryRecord.SCHEMA).put("migration", 1).put("records", a).toString()
    }

    /** Purane backup ke memory.json ke facts jodta hai (duplicates chhor kar). */
    @Synchronized fun importLegacyFacts(facts: List<String>): MemoryResult<Int> = safely {
        val now = clock()
        val texts = store.all().map { MemoryRetrieval.normalize(it.content) }.toHashSet()
        var room = store.capacity - store.count()
        val put = facts.filter { it.isNotBlank() && texts.add(MemoryRetrieval.normalize(it)) && room-- > 0 }
            .map { MemoryMigration.legacyRecord(it, MemoryCategory.PERSONAL_FACTS, now) }
        if (put.isNotEmpty()) store.apply(put)
        MemoryResult.Ok(put.size)
    }
}
