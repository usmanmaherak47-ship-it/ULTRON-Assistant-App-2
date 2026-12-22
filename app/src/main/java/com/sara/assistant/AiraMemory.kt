package com.sara.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** App ka ek hi memory instance: voice, text, tools aur UI sab yahi use karte hain. Store.init() pehle chahiye. */
object AiraMemory {
    private const val DB = "aira_memory.db"
    private const val SNAPSHOT = "aira_memory.snapshot.json"
    private var instance: MemoryManager? = null
    private var emotionEngine: AiraEmotionEngine? = null
    private var broken = false
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile var migrationError: String = ""
        private set

    @Synchronized fun manager(): MemoryManager {
        instance?.let { return it }
        val dir = Store.dir()
        val m = MemoryManager(open(dir), onRemoved = { scrubLegacy(it) }, dir = dir)
        m.knownNames = { Mind.projects().map { it.optString("name") } }
        instance = m
        retryMigration()
        worker.execute { try { m.expireTemporaryMemories(); snapshot(m) } catch (e: Throwable) { ActivityLog.error("memory maintenance fail") } }
        return m
    }

    /** SQLite; na khule to (sirf upgrade se pehle) purana JSON store. */
    private fun open(dir: File): MemoryRepo {
        val file = File(dir, DB)
        return try {
            val fresh = !file.exists()
            val repo = SqlMemoryRepo(AndroidSqlDb(file), file)
            repo.importJson(dir)
            // database kharab ho kar nayi bani: aakhri snapshot se wapas
            val snap = File(dir, SNAPSHOT)
            if (fresh && repo.count() == 0 && snap.exists()) {
                MemoryManager(repo, dir = dir).importBackup(snap.readText())
                repo.migration = 1
                ActivityLog.error("memory database snapshot se wapas li gayi")
            }
            repo
        } catch (e: Throwable) {
            migrationError = "database nahi khuli (${e.javaClass.simpleName})"
            ActivityLog.error(migrationError)
            // upgrade ke baad purani JSON par wapas jana naya data chhupa deta: tab khali, write-band store (crash nahi)
            broken = File(dir, PREMIGRATION).exists()
            MemoryStore(if (broken) File(dir, "aira_unavailable") else dir)
        }
    }

    /** Din mein ek dafa: database kharab hone par wapsi ke liye. */
    private fun snapshot(m: MemoryManager) {
        if (m.store is MemoryStore || m.store.count() == 0) return
        val f = File(Store.dir(), SNAPSHOT)
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < 86_400_000L) return
        val tmp = File(f.path + ".tmp")
        tmp.writeText(m.exportJson())
        check(tmp.renameTo(f)) { "snapshot rename fail" }
    }

    /** Kholay hue confirmation dialogs; tab tak AI agent is app par tap nahi kar sakta. */
    @Volatile var openDialogs = 0

    fun retryMigration() {
        if (broken) return
        val r = instance?.migrateLegacyMemories() ?: return
        if (r is MemoryResult.Error) { migrationError = r.message; ActivityLog.error(r.message) }
    }

    fun enabled(): Boolean = Store.b("memory", true)

    @Synchronized fun emotion(): AiraEmotionEngine {
        val e = emotionEngine ?: AiraEmotionEngine(File(Store.dir(), "aira_emotion.json")).also { emotionEngine = it }
        e.setCompanionMode(Store.b("companion", true))
        return e
    }

    /** Delete/edit hua text purani files aur snapshot mein bhi na bache. */
    private fun scrubLegacy(content: String) {
        try {
            File(Store.dir(), SNAPSHOT).delete()
            File(Store.dir(), PREMIGRATION).takeIf { it.exists() }?.writeText("{\"schema\":1,\"migration\":1,\"records\":[]}")
            val safety = File(Store.dir(), MemoryMigration.BACKUP_DIR)
            File(safety, MemoryStore.FILE).delete()
            File(safety, "original/memory.json").delete()
            val f = File(Store.dir(), "memory.json")
            if (!f.exists()) return
            val a = JSONArray(f.readText())
            val keep = JSONArray()
            for (i in 0 until a.length()) if (!a.optString(i).trim().equals(content.trim(), true)) keep.put(a.optString(i))
            if (keep.length() != a.length()) f.writeText(keep.toString())
        } catch (e: Exception) { ActivityLog.error("purani memory file saaf nahi hui") }
    }

    /** Store.facts() ka source: purane se naya, khulase aur secrets ke baghair. */
    fun facts(): List<String> = manager().top(2000)
        .filter { it.category != MemoryCategory.CONVERSATION_SUMMARIES && "secret" !in it.tags }
        .sortedBy { it.createdAt }.map { it.content }

    fun promptCore(): String {
        if (!enabled()) return ""
        val m = manager()
        val summaries = (m.listMemories(MemoryFilter(category = MemoryCategory.CONVERSATION_SUMMARIES), pageSize = 3) as? MemoryResult.Ok)?.value?.items.orEmpty()
        return MemoryPromptBuilder.core((summaries + m.top(40)).distinctBy { it.id }.filter { "secret" !in it.tags }, System.currentTimeMillis())
    }

    fun promptFor(query: String, maxChars: Int = 1500): String {
        if (!enabled() || query.isBlank()) return ""
        val hits = (manager().recallMemories(query, limit = 6) as? MemoryResult.Ok)?.value ?: return ""
        return MemoryPromptBuilder.format(hits, maxChars)
    }

    /** Text mode: sawal se judi yaadein + pinned/profile; poora database nahi. */
    fun textPrompt(query: String): String {
        if (!enabled()) return ""
        val hits = (manager().recallMemories(query, limit = 6) as? MemoryResult.Ok)?.value ?: emptyList()
        val always = manager().top(40).filter {
            "secret" !in it.tags && (it.pinned || it.category == MemoryCategory.USER_PROFILE || it.category == MemoryCategory.COMMUNICATION_STYLE)
        }.take(8)
        return MemoryPromptBuilder.format((hits + always).distinctBy { it.id }, 2200)
    }

    /** Task agent / WhatsApp helper ke liye. */
    fun agentFacts(n: Int): String {
        if (!enabled()) return ""
        return MemoryPromptBuilder.format(manager().top(n * 2).filter {
            it.category != MemoryCategory.CONVERSATION_SUMMARIES && "secret" !in it.tags &&
                MemoryPrivacy.classify(it.content) == MemoryPrivacy.Level.OK
        }.take(n), 3000)
    }

    /** Diary/project/task ki ahem baatein. Nakaami chup chaap: asli kaam nahi rukta. */
    fun capture(key: String, content: String, category: MemoryCategory, project: String = "") {
        worker.execute { try { if (enabled()) manager().upsertAuto(key, content, category, project) } catch (e: Throwable) { } }
    }

    /** Baat-cheet ka khulasa background mein; AI band ho ya na mile to local. */
    fun processSession(sessionId: String, lines: List<Pair<String, String>>, ai: (String, String) -> String?) {
        worker.execute {
            try {
                if (!enabled()) return@execute
                val out = MemoryIntelligence(manager(), ai).process(sessionId, lines, manager().knownNames(), Store.b("aisummary", true))
                if (out.error.isNotEmpty()) CrashLog.crumb("memory summary: ${out.error.take(80)}")
            } catch (e: Throwable) { ActivityLog.error("memory summary fail") }
        }
    }

    fun tool(name: String, a: JSONObject): String =
        MemoryTools(manager(), history = { q ->
            Memory.searchList(q, 6).filter { it.who != "Yaad" }
                .joinToString("\n") { "[" + Memory.stamp(it.t) + "] " + it.who + ": " + it.text.take(220) }
        }, summarize = { Brain.summarizeNow(); "khulasa background mein shuru ho gaya; abhi mukammal hone ki tasdeeq nahi" },
            export = { exportLocal() }).run(name, a, enabled())

    private fun exportLocal(): String {
        val ctx: Context = Brain.appContext() ?: return "NAHI hua: app context nahi"
        val name = Backup.saveInternal(ctx)
        return if (name.isEmpty()) "NAHI hua: backup nahi ban saka" else "app ke andar backup ban gaya: $name (bahar encrypted export Memory screen se)"
    }

    /** Store.clearMemory / resetAll se: user pehle hi UI mein confirm kar chuka hai. */
    fun wipe() {
        manager().clearAllMemories(confirmedByUser = true)
        val dir = Store.dir()
        File(dir, MemoryMigration.BACKUP_DIR).deleteRecursively()
        listOf(SNAPSHOT, PREMIGRATION, "aira_emotion.json").forEach { File(dir, it).delete() }
        emotion().reset()
    }
}
