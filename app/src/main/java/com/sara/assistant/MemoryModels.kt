package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class MemoryCategory(val label: String) {
    USER_PROFILE("Profile"), USER_PREFERENCES("Preferences"), PERSONAL_FACTS("Facts"), IMPORTANT_EVENTS("Events"),
    RELATIONSHIP_CONTEXT("Relationships"), CONVERSATION_SUMMARIES("Conversations"), PROJECT_CONTEXT("Projects"),
    GOALS_AND_PLANS("Goals"), COMMITMENTS("Commitments"), IMPORTANT_DATES("Dates"),
    COMMUNICATION_STYLE("Communication"), TEMPORARY_CONTEXT("Temporary");

    companion object {
        fun parse(s: String?): MemoryCategory? {
            val k = s?.trim()?.uppercase()?.replace(' ', '_') ?: return null
            return values().firstOrNull { it.name == k || it.label.uppercase() == k }
        }
    }
}

/** Kahan se aayi. AI_SUMMARY / AI_SUGGESTED ko user-confirmed fact nahi mana jata. */
enum class MemorySource { USER_EXPLICIT, USER_MANUAL, AI_SUGGESTED, AI_SUMMARY, LEGACY }

/** Ek conversation ka khulasa. */
data class ConversationMemory(
    val sessionId: String,
    val date: Long,
    val topics: List<String>,
    val decisions: List<String>,
    val followUps: List<String>,
    val commitments: List<String>,
    val relatedMemoryIds: List<String>
) {
    fun toJson(): JSONObject = JSONObject().put("sessionId", sessionId).put("date", date)
        .put("topics", JSONArray(topics)).put("decisions", JSONArray(decisions)).put("followUps", JSONArray(followUps))
        .put("commitments", JSONArray(commitments)).put("related", JSONArray(relatedMemoryIds))

    companion object {
        fun fromJson(o: JSONObject) = ConversationMemory(o.optString("sessionId"), o.optLong("date"),
            o.strings("topics"), o.strings("decisions"), o.strings("followUps"), o.strings("commitments"), o.strings("related"))
    }
}

data class MemoryRecord(
    val id: String = "m_" + UUID.randomUUID().toString().replace("-", "").take(12),
    val category: MemoryCategory,
    val content: String,
    val keywords: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val createdAt: Long,
    val updatedAt: Long,
    val lastAccessedAt: Long = 0L,
    val importance: Int = 3,            // 1..5
    val confidence: Double = 1.0,       // 0..1
    val source: MemorySource,
    val projectId: String = "",
    val expiresAt: Long = 0L,           // 0 = kabhi nahi
    val pinned: Boolean = false,
    val conversation: ConversationMemory? = null,
    val schemaVersion: Int = SCHEMA
) {
    /** Pinned yaad kabhi expire nahi hoti. */
    fun expired(now: Long): Boolean = !pinned && expiresAt > 0 && expiresAt <= now

    fun toJson(): JSONObject {
        val o = JSONObject().put("id", id).put("category", category.name).put("content", content)
            .put("keywords", JSONArray(keywords)).put("tags", JSONArray(tags))
            .put("createdAt", createdAt).put("updatedAt", updatedAt).put("lastAccessedAt", lastAccessedAt)
            .put("importance", importance).put("confidence", confidence).put("source", source.name)
            .put("projectId", projectId).put("expiresAt", expiresAt).put("pinned", pinned).put("schemaVersion", schemaVersion)
        if (conversation != null) o.put("conversation", conversation.toJson())
        return o
    }

    companion object {
        const val SCHEMA = 1
        const val MAX_CONTENT = 1000

        /** null = record kharab hai (khali content, na-maloom category waghera). */
        fun fromJson(o: JSONObject): MemoryRecord? {
            val id = o.optString("id")
            val cat = MemoryCategory.parse(o.optString("category"))
            val content = o.optString("content").trim()
            val created = o.optLong("createdAt", -1L)
            if (id.isBlank() || cat == null || content.isEmpty() || created < 0) return null
            val src = MemorySource.values().firstOrNull { it.name == o.optString("source") } ?: MemorySource.LEGACY
            return MemoryRecord(id, cat, content.take(MAX_CONTENT), o.strings("keywords"), o.strings("tags"), created,
                o.optLong("updatedAt", created), o.optLong("lastAccessedAt"), o.optInt("importance", 3).coerceIn(1, 5),
                o.optDouble("confidence", 1.0).coerceIn(0.0, 1.0), src, o.optString("projectId"), o.optLong("expiresAt"),
                o.optBoolean("pinned"), o.optJSONObject("conversation")?.let { ConversationMemory.fromJson(it) },
                o.optInt("schemaVersion", SCHEMA))
        }
    }
}

fun JSONObject.strings(k: String): List<String> {
    val a = optJSONArray(k) ?: return emptyList()
    return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
}

data class MemoryRequest(
    val content: String,
    val category: MemoryCategory = MemoryCategory.PERSONAL_FACTS,
    val tags: List<String> = emptyList(),
    val importance: Int = 3,
    val source: MemorySource = MemorySource.USER_EXPLICIT,
    val projectId: String = "",
    val expiresAt: Long = 0L,
    val confidence: Double = 1.0
)

/** null field = mat badlo. */
data class MemoryPatch(
    val content: String? = null,
    val category: MemoryCategory? = null,
    val tags: List<String>? = null,
    val importance: Int? = null,
    val projectId: String? = null,
    val expiresAt: Long? = null
)

data class MemoryFilter(
    val category: MemoryCategory? = null,
    val projectId: String = "",
    val pinnedOnly: Boolean = false,
    val includeExpired: Boolean = false
)

sealed class MemoryResult<out T> {
    data class Ok<T>(val value: T) : MemoryResult<T>()
    data class Duplicate(val existing: MemoryRecord) : MemoryResult<Nothing>()
    data class Similar(val existing: MemoryRecord) : MemoryResult<Nothing>()
    data class NeedsConfirmation(val pendingId: String, val reason: String) : MemoryResult<Nothing>()
    data class Error(val message: String) : MemoryResult<Nothing>()
}
