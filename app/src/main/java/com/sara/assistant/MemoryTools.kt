package com.sara.assistant

import org.json.JSONObject

/** Gemini tool calls -> MemoryManager. Jawab hamesha asli natija batata hai. */
class MemoryTools(private val m: MemoryManager, private val history: (String) -> String = { "" }, private val clock: () -> Long = System::currentTimeMillis) {
    companion object {
        val NAMES = setOf("remember", "recall", "forget", "memory_search", "memory_list", "memory_update", "memory_pin")
        private val WRITES = setOf("remember", "forget", "memory_update", "memory_pin")
        private const val NOTHING = "koi saved memory nahi mili. Andaza mat lagao; user ko batao ke ye yaad nahi."
    }

    fun run(name: String, a: JSONObject, enabled: Boolean): String {
        if (!enabled && name in WRITES) return "memory off hai; kuch nahi badla"
        return when (name) {
            "remember" -> remember(a)
            "recall" -> recall(a)
            "forget" -> forget(a)
            "memory_search" -> list(m.searchMemories(a.optString("query"), filter(a)), limit(a))
            "memory_list" -> page(a)
            "memory_update" -> update(a)
            "memory_pin" -> when (val r = m.pinMemory(a.optString("id"), a.optBoolean("pinned", true))) {
                is MemoryResult.Ok -> if (r.value.pinned) "pin ho gayi: ${r.value.id}" else "unpin ho gayi: ${r.value.id}"
                else -> say(r)
            }
            else -> "unknown memory tool"
        }
    }

    private fun filter(a: JSONObject) = MemoryFilter(category = MemoryCategory.parse(a.optString("category")), projectId = a.optString("project"))
    private fun limit(a: JSONObject) = a.optInt("limit", 8).coerceIn(1, 20)
    private fun tags(a: JSONObject) = a.optString("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() }
    private fun row(r: MemoryRecord) = if ("secret" in r.tags) "${r.id}: [hidden]" else "${r.id} " + MemoryPromptBuilder.line(r).removePrefix("- ")

    private fun say(r: MemoryResult<Any?>): String = when (r) {
        is MemoryResult.Ok -> "done"
        is MemoryResult.Duplicate -> "pehle se saved hai (${r.existing.id})"
        is MemoryResult.Similar -> "NAHI saved: milti-julti yaad maujood hai ${row(r.existing)}. Agar ye correction hai to memory_update(id) use karo, warna user se poochho."
        is MemoryResult.NeedsConfirmation -> "ABHI NAHI hua: app mein user ki confirmation chahiye (${r.reason}). User se kaho ke app mein confirm kare. Kamyabi ka dawa mat karo."
        is MemoryResult.Error -> "NAHI hua: ${r.message}"
    }

    private fun remember(a: JSONObject): String {
        val source = if (a.optString("source").equals("suggested", true)) MemorySource.AI_SUGGESTED else MemorySource.USER_EXPLICIT
        val days = a.optDouble("expires_in_days", 0.0)
        val request = MemoryRequest(
            content = a.optString("fact"), category = MemoryCategory.parse(a.optString("category")) ?: MemoryCategory.PERSONAL_FACTS,
            tags = tags(a), importance = a.optInt("importance", 3), source = source, projectId = a.optString("project"),
            expiresAt = if (days > 0) clock() + (days * 86_400_000L).toLong() else 0L)
        return when (val r = m.rememberMemory(request)) {
            is MemoryResult.Ok -> "saved (${r.value.id}, ${r.value.category.name})"
            else -> say(r)
        }
    }

    private fun recall(a: JSONObject): String {
        val query = a.optString("query")
        val saved = when (val r = m.recallMemories(query, a.optString("project"), filter(a), limit(a))) {
            is MemoryResult.Ok -> MemoryPromptBuilder.format(r.value, 3000)
            else -> say(r)
        }
        // purani chats/diary sirf tab, jab category/project filter na ho
        val past = if (filter(a) == MemoryFilter()) history(query) else ""
        return listOf(saved, past).filter { it.isNotBlank() }.joinToString("\n").ifBlank { NOTHING }
    }

    private fun list(r: MemoryResult<List<MemoryRecord>>, limit: Int): String = when (r) {
        is MemoryResult.Ok -> if (r.value.isEmpty()) NOTHING else r.value.take(limit).joinToString("\n") { row(it) }
        else -> say(r)
    }

    private fun page(a: JSONObject): String = when (val r = m.listMemories(filter(a), a.optInt("page", 1) - 1, limit(a))) {
        is MemoryResult.Ok -> if (r.value.items.isEmpty()) NOTHING else
            "page ${r.value.page + 1}/${r.value.pages}, total ${r.value.total}\n" + r.value.items.joinToString("\n") { row(it) }
        else -> say(r)
    }

    private fun forget(a: JSONObject): String {
        var id = a.optString("id")
        if (id.isBlank()) {
            val text = a.optString("text").trim()
            if (text.isBlank()) return "NAHI hua: text ya id do"
            val found = when (val r = m.searchMemories("", MemoryFilter(includeExpired = true))) {
                is MemoryResult.Ok -> r.value.filter { it.content.contains(text, true) }
                else -> return say(r)
            }
            if (found.isEmpty()) return "aisi koi yaad nahi mili"
            if (found.size > 1) return "${found.size} yaadein milti hain, koi delete nahi hui. User se poochho kaunsi, phir forget(text, id):\n" +
                found.take(8).joinToString("\n") { row(it) }
            id = found[0].id
        }
        return say(m.deleteMemory(id))
    }

    private fun update(a: JSONObject): String {
        val patch = MemoryPatch(
            content = a.optString("content").ifBlank { null }, category = MemoryCategory.parse(a.optString("category")),
            tags = if (a.has("tags")) tags(a) else null, importance = if (a.has("importance")) a.optInt("importance", 3) else null,
            projectId = if (a.has("project")) a.optString("project") else null)
        return when (val r = m.updateMemory(a.optString("id"), patch)) {
            is MemoryResult.Ok -> "update ho gayi (${r.value.id})"
            else -> say(r)
        }
    }
}
