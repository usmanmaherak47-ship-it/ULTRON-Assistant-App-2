package com.sara.assistant.research

import com.sara.assistant.Llm
import com.sara.assistant.Store
import com.sara.assistant.security.SecurityUtils
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * AIRA Brain 2.0 — PART 03: Advanced Real-Time Web Research Engine.
 *
 * Uses official Gemini API Google Search Grounding (when Gemini key & network are available).
 * Never fabricates search results or citations when a provider fails or is unconfigured.
 */
enum class ResearchDepth(val label: String) {
    QUICK("Quick Answer"),
    DEEP("Deep Research"),
    COMPARISON("Comparison"),
    TECHNICAL("Technical"),
    COMPETITOR("Competitor Analysis"),
    SOCIAL_TREND("Social Trend")
}

data class ResearchSource(
    val id: String,
    val title: String,
    val url: String,
    val domain: String,
    val snippet: String,
    val publishedDate: String = "",
    val retrievedAt: Long = System.currentTimeMillis(),
    val sourceType: String = "web",
    val credibility: String = "standard",
    val relevance: Double = 0.5
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("url", url)
        .put("domain", domain)
        .put("snippet", snippet)
        .put("pubDate", publishedDate)
        .put("retAt", retrievedAt)
        .put("type", sourceType)
        .put("cred", credibility)
        .put("rel", relevance)

    companion object {
        fun fromJson(o: JSONObject): ResearchSource = ResearchSource(
            id = o.optString("id"),
            title = o.optString("title"),
            url = o.optString("url"),
            domain = o.optString("domain"),
            snippet = o.optString("snippet"),
            publishedDate = o.optString("pubDate"),
            retrievedAt = o.optLong("retAt"),
            sourceType = o.optString("type", "web"),
            credibility = o.optString("cred", "standard"),
            relevance = o.optDouble("rel", 0.5)
        )
    }
}

data class ResearchResult(
    val ok: Boolean,
    val providerName: String,
    val summary: String,
    val sources: List<ResearchSource> = emptyList(),
    val queriesUsed: List<String> = emptyList(),
    val conflicts: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val error: String = "",
    val timestamp: Long = System.currentTimeMillis()
) {
    fun toReportText(): String = buildString {
        if (!ok) {
            append("Research failed ($providerName): $error")
            return@buildString
        }
        appendLine(summary.trim())
        if (conflicts.isNotEmpty()) {
            appendLine("\nConflicting Info Detected:")
            conflicts.forEach { appendLine("• $it") }
        }
        if (warnings.isNotEmpty()) {
            appendLine("\nNotes:")
            warnings.forEach { appendLine("• $it") }
        }
        if (sources.isNotEmpty()) {
            appendLine("\nSources:")
            sources.forEach { s ->
                val datePart = if (s.publishedDate.isNotBlank()) " [${s.publishedDate}]" else " [date unknown]"
                appendLine("[${s.id}] ${s.title.ifBlank { s.domain }}$datePart — ${s.url}")
            }
        }
    }.trim()
}

interface SearchProvider {
    val name: String
    fun isConfigured(): Boolean
    fun search(query: String, depth: ResearchDepth): ResearchResult
}

/** Pure JVM-testable intelligent query planner. */
object QueryPlanner {
    fun plan(goal: String, depth: ResearchDepth = ResearchDepth.QUICK): List<String> {
        val clean = goal.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return emptyList()
        if (depth == ResearchDepth.QUICK) return listOf(clean)
        val out = LinkedHashSet<String>()
        out.add(clean)
        val low = clean.lowercase()
        when (depth) {
            ResearchDepth.DEEP -> {
                out.add("$clean latest official guide")
                out.add("$clean best practices data")
            }
            ResearchDepth.COMPARISON -> {
                out.add("$clean vs alternatives comparison")
                out.add("$clean pros cons")
            }
            ResearchDepth.TECHNICAL -> {
                out.add("$clean official documentation")
                out.add("$clean architecture limitations")
            }
            ResearchDepth.COMPETITOR -> {
                out.add("$clean top competitors strategy")
                out.add("$clean audience growth metrics")
            }
            ResearchDepth.SOCIAL_TREND -> {
                out.add("$clean trending topics 2026 2027")
                if (low.contains("youtube")) out.add("YouTube Shorts growth retention algorithm official")
                else out.add("$clean engagement tips")
            }
            else -> {}
        }
        return out.toList().take(4)
    }
}

/** Pure JVM-testable source verifier, deduplicator, and citation formatter. */
object SourceVerifier {
    private val primaryDomains = listOf(
        "google.com", "developers.google.com", "ai.google.dev", "support.google.com",
        "github.com", "developer.android.com", "developers.facebook.com",
        "developers.tiktok.com", "wikipedia.org", ".gov", ".edu"
    )

    fun extractDomain(url: String): String {
        val stripped = url.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.")
        return stripped.substringBefore('/').substringBefore('?').lowercase()
    }

    fun normalizeUrl(url: String): String =
        url.trim().lowercase().removeSuffix("/").substringBefore('#')

    fun credibilityFor(domain: String): String =
        if (primaryDomains.any { domain == it || domain.endsWith(".$it") || domain.endsWith(it) }) "primary_official"
        else "secondary_web"

    fun deduplicateAndVerify(raw: List<ResearchSource>): Pair<List<ResearchSource>, List<String>> {
        val seen = HashSet<String>()
        val warnings = ArrayList<String>()
        val clean = ArrayList<ResearchSource>()
        var missingDates = 0
        for (s in raw) {
            if (s.url.isBlank()) continue
            val norm = normalizeUrl(s.url)
            if (!seen.add(norm)) continue
            val dom = s.domain.ifBlank { extractDomain(s.url) }
            val cred = credibilityFor(dom)
            if (s.publishedDate.isBlank()) missingDates++
            clean.add(s.copy(domain = dom, credibility = cred))
        }
        if (missingDates > 0) {
            warnings.add("$missingDates source(s) did not include a published date; verify recency carefully.")
        }
        val ordered = clean.sortedByDescending { if (it.credibility == "primary_official") 1.0 else 0.5 }
            .mapIndexed { i, src -> src.copy(id = (i + 1).toString()) }
        return ordered to warnings
    }

    /** Basic heuristic conflict detector comparing snippets for contradictory claims. */
    fun detectConflicts(sources: List<ResearchSource>): List<String> {
        if (sources.size < 2) return emptyList()
        val yes = sources.any { it.snippet.lowercase().contains("recommended") || it.snippet.lowercase().contains("supported") }
        val no = sources.any { it.snippet.lowercase().contains("deprecated") || it.snippet.lowercase().contains("not supported") || it.snippet.lowercase().contains("restricted") }
        return if (yes && no) listOf("Sources disagree on support/recommendation status (some note supported, others note deprecated/restricted).")
        else emptyList()
    }
}

/** Real Gemini API Google Search Grounding provider (https://ai.google.dev/gemini-api/docs/google-search). */
class GoogleGroundingProvider(
    private val keyProvider: () -> String = { Store.s("key").trim() },
    private val modelProvider: () -> String = { Llm.DEFAULT_TEXT_MODEL }
) : SearchProvider {
    override val name = "Gemini Google Search Grounding"

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    override fun isConfigured(): Boolean = keyProvider().isNotBlank()

    override fun search(query: String, depth: ResearchDepth): ResearchResult {
        val key = keyProvider()
        if (key.isBlank()) {
            return ResearchResult(
                ok = false,
                providerName = name,
                summary = "",
                error = "Gemini API key not configured. Add key in Settings > AI & Voice."
            )
        }
        val model = modelProvider().ifBlank { "gemini-flash-latest" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val prompt = buildString {
            append("Research this accurately using live Google Search and cite sources clearly.\n")
            append("Depth: ${depth.label}\n")
            append("Query: $query\n")
            append("Mention uncertainty or conflicts if present. Do not fabricate URLs or dates.")
        }
        val payload = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            .toString()
        val req = Request.Builder()
            .url(url)
            .header("x-goog-api-key", key)
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return try {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use ResearchResult(
                        ok = false,
                        providerName = name,
                        summary = "",
                        error = "HTTP ${resp.code}: ${SecurityUtils.redact(raw).take(180)}"
                    )
                }
                parseGroundingResponse(raw, query)
            }
        } catch (e: Throwable) {
            ResearchResult(
                ok = false,
                providerName = name,
                summary = "",
                error = SecurityUtils.redact(e.message ?: e.javaClass.simpleName)
            )
        }
    }

    internal fun parseGroundingResponse(rawJson: String, query: String): ResearchResult {
        return try {
            val root = JSONObject(rawJson)
            val cand = root.optJSONArray("candidates")?.optJSONObject(0)
                ?: return ResearchResult(false, name, "", error = "No grounding candidate returned.")
            val text = buildString {
                val parts = cand.optJSONObject("content")?.optJSONArray("parts")
                if (parts != null) {
                    for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.optString("text").orEmpty())
                }
            }.trim()
            val gm = cand.optJSONObject("groundingMetadata")
            val chunks = gm?.optJSONArray("groundingChunks")
            val rawSources = ArrayList<ResearchSource>()
            if (chunks != null) {
                for (i in 0 until chunks.length()) {
                    val web = chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                    val uri = web.optString("uri").trim()
                    if (uri.isEmpty()) continue
                    rawSources.add(
                        ResearchSource(
                            id = "${i + 1}",
                            title = web.optString("title").trim(),
                            url = uri,
                            domain = SourceVerifier.extractDomain(uri),
                            snippet = ""
                        )
                    )
                }
            }
            val queries = ArrayList<String>()
            gm?.optJSONArray("webSearchQueries")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { queries.add(it) }
            }
            val (verified, warns) = SourceVerifier.deduplicateAndVerify(rawSources)
            val allWarns = ArrayList(warns)
            if (verified.isEmpty()) {
                allWarns.add("No grounded web source URLs returned; verify claims manually.")
            }
            SecurityUtils.detectPromptInjection(text)?.let { allWarns.add(it) }
            ResearchResult(
                ok = text.isNotBlank(),
                providerName = name,
                summary = SecurityUtils.redact(text),
                sources = verified,
                queriesUsed = if (queries.isEmpty()) listOf(query) else queries,
                conflicts = SourceVerifier.detectConflicts(verified),
                warnings = allWarns,
                error = if (text.isBlank()) "Empty grounded response" else ""
            )
        } catch (e: Throwable) {
            ResearchResult(false, name, "", error = "Grounding parse error: ${e.message}")
        }
    }
}

/** Local bounded archive of saved research reports (kept separate from personal memory). */
object ResearchRepository {
    private const val FILE_NAME = "research_reports.json"
    private fun file(): File = File(Store.dir(), FILE_NAME)

    @Synchronized fun save(query: String, depth: ResearchDepth, res: ResearchResult) {
        if (!res.ok) return
        try {
            val arr = try { JSONArray(file().readText()) } catch (_: Throwable) { JSONArray() }
            val srcs = JSONArray().apply { res.sources.forEach { put(it.toJson()) } }
            arr.put(
                JSONObject()
                    .put("ts", res.timestamp)
                    .put("q", query.take(200))
                    .put("depth", depth.name)
                    .put("provider", res.providerName)
                    .put("summary", res.summary.take(2500))
                    .put("sources", srcs)
            )
            while (arr.length() > 25) arr.remove(0)
            file().writeText(arr.toString())
        } catch (_: Throwable) { }
    }

    fun listReports(): List<JSONObject> = try {
        val f = file()
        if (!f.exists()) emptyList()
        else {
            val arr = JSONArray(f.readText())
            (arr.length() - 1 downTo 0).mapNotNull { arr.optJSONObject(it) }
        }
    } catch (_: Throwable) {
        emptyList()
    }

    fun lastSearchTimestamp(): Long = listReports().firstOrNull()?.optLong("ts") ?: 0L
}

object AiraResearchEngine {
    @Volatile var lastResult: ResearchResult? = null
        private set

    var primaryProvider: SearchProvider = GoogleGroundingProvider()

    fun statusSummary(): String {
        val configured = primaryProvider.isConfigured()
        val count = try { ResearchRepository.listReports().size } catch (_: Throwable) { 0 }
        return "${primaryProvider.name}: ${if (configured) "READY (Key Configured)" else "NOT_CONFIGURED"} • Saved reports: $count"
    }

    fun run(query: String, depth: ResearchDepth = ResearchDepth.QUICK): ResearchResult {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return ResearchResult(false, primaryProvider.name, "", error = "Research query is empty.")
        }
        val planned = QueryPlanner.plan(clean, depth)
        val res = if (primaryProvider.isConfigured()) {
            primaryProvider.search(planned.joinToString(" | "), depth)
        } else {
            ResearchResult(
                ok = false,
                providerName = primaryProvider.name,
                summary = "",
                queriesUsed = planned,
                error = "No live search provider configured. Add Gemini API key for Google Search Grounding."
            )
        }
        lastResult = res
        if (res.ok) ResearchRepository.save(clean, depth, res)
        return res
    }
}
