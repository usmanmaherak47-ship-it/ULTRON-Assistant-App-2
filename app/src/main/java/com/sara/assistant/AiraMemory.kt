package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** App ka ek hi memory instance: voice, text, tools aur UI sab yahi use karte hain. Store.init() pehle chahiye. */
object AiraMemory {
    private var instance: MemoryManager? = null
    @Volatile var migrationError: String = ""
        private set

    @Synchronized fun manager(): MemoryManager {
        instance?.let { return it }
        val m = MemoryManager(MemoryStore(Store.dir()), onRemoved = { scrubLegacy(it) })
        instance = m
        retryMigration()
        m.expireTemporaryMemories()
        return m
    }

    /** Kholay hue confirmation dialogs; tab tak AI agent is app par tap nahi kar sakta. */
    @Volatile var openDialogs = 0

    fun retryMigration() {
        val r = instance?.migrateLegacyMemories() ?: return
        migrationError = if (r is MemoryResult.Error) r.message else ""
        if (r is MemoryResult.Error) ActivityLog.error(r.message)
    }

    fun enabled(): Boolean = Store.b("memory", true)

    /** Delete/edit hua text purani memory.json mein bhi na bache. */
    private fun scrubLegacy(content: String) {
        try {
            val f = File(Store.dir(), "memory.json")
            if (!f.exists()) return
            val a = JSONArray(f.readText())
            val keep = JSONArray()
            for (i in 0 until a.length()) if (!a.optString(i).trim().equals(content.trim(), true)) keep.put(a.optString(i))
            if (keep.length() != a.length()) f.writeText(keep.toString())
            File(File(Store.dir(), MemoryMigration.BACKUP_DIR), "original/memory.json").delete()
        } catch (e: Exception) { ActivityLog.error("purani memory file saaf nahi hui") }
    }

    private fun records(): List<MemoryRecord> =
        (manager().searchMemories("") as? MemoryResult.Ok)?.value ?: emptyList()

    /** Store.facts() ka naya source: purane se naya, khulase aur secrets ke baghair. */
    fun facts(): List<String> = records()
        .filter { it.category != MemoryCategory.CONVERSATION_SUMMARIES && "secret" !in it.tags }
        .sortedBy { it.createdAt }.map { it.content }

    fun promptCore(): String = if (!enabled()) "" else
        MemoryPromptBuilder.core(records().filter { "secret" !in it.tags }, System.currentTimeMillis())

    fun promptFor(query: String, maxChars: Int = 1500): String {
        if (!enabled() || query.isBlank()) return ""
        val hits = (manager().recallMemories(query, limit = 6) as? MemoryResult.Ok)?.value ?: return ""
        return MemoryPromptBuilder.format(hits, maxChars)
    }

    /** Text mode: sawal se judi yaadein + pinned/profile; poora database nahi. */
    fun textPrompt(query: String): String {
        if (!enabled()) return ""
        val hits = (manager().recallMemories(query, limit = 6) as? MemoryResult.Ok)?.value ?: emptyList()
        val always = records().filter {
            "secret" !in it.tags && (it.pinned || it.category == MemoryCategory.USER_PROFILE || it.category == MemoryCategory.COMMUNICATION_STYLE)
        }.take(8)
        return MemoryPromptBuilder.format((hits + always).distinctBy { it.id }, 2200)
    }

    /** Task agent / WhatsApp helper ke liye. */
    fun agentFacts(n: Int): String {
        if (!enabled()) return ""
        return MemoryPromptBuilder.format(records().filter {
            it.category != MemoryCategory.CONVERSATION_SUMMARIES && "secret" !in it.tags &&
                MemoryPrivacy.classify(it.content) == MemoryPrivacy.Level.OK
        }.take(n), 3000)
    }

    fun tool(name: String, a: JSONObject): String =
        MemoryTools(manager(), history = { q ->
            Memory.searchList(q, 6).filter { it.who != "Yaad" }
                .joinToString("\n") { "[" + Memory.stamp(it.t) + "] " + it.who + ": " + it.text.take(220) }
        }).run(name, a, enabled())

    /** Store.clearMemory / resetAll se: user pehle hi UI mein confirm kar chuka hai. */
    fun wipe() {
        File(Store.dir(), MemoryMigration.BACKUP_DIR).deleteRecursively()
        manager().clearAllMemories(confirmedByUser = true)
    }
}
