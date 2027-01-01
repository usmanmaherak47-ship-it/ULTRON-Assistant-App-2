package com.sara.assistant

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Unified multi-provider LLM router (Gemini + OpenRouter) with automatic fallback.
 * Worker-thread only. Every background agent, planner, translator, coder, and chat
 * helper routes through Llm.ask() so saving either key (or both) works seamlessly.
 */
object Llm {
    const val DEFAULT_TEXT_MODEL = "gemini-flash-latest"
    const val DEFAULT_OR_MODEL = "openai/gpt-4o-mini"

    @Volatile var lastError = ""
    @Volatile var lastProvider = ""
    @Volatile var lastModel = ""

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** Longer read timeout for full code/file generation. */
    private val httpLong: OkHttpClient by lazy {
        http.newBuilder().readTimeout(240, TimeUnit.SECONDS).build()
    }

    fun hasGeminiKey(): Boolean = Store.s("key").trim().isNotEmpty()
    fun hasOpenRouterKey(): Boolean = Store.s("or_key").trim().isNotEmpty()
    fun hasAnyKey(): Boolean = hasGeminiKey() || hasOpenRouterKey()

    fun activeEngineSummary(): String {
        val g = hasGeminiKey()
        val o = hasOpenRouterKey()
        val pref = Store.s("chatProvider", "Auto")
        val order = resolveProviderOrder(pref, g, o, Store.b("auto_fallback", true))
        return when {
            order.isEmpty() -> "No API key"
            order.size == 2 -> "${order[0].label} → ${order[1].label}"
            else -> order[0].label
        }
    }

    enum class Provider(val label: String) {
        GEMINI("Gemini"),
        OPENROUTER("OpenRouter")
    }

    /**
     * Pure helper returning ordered provider attempts based on preference, saved keys,
     * and fallback toggle. Easily unit-testable on JVM.
     */
    fun resolveProviderOrder(
        preference: String,
        hasGemini: Boolean,
        hasOpenRouter: Boolean,
        autoFallback: Boolean = true
    ): List<Provider> {
        val pref = preference.trim().lowercase()
        val primary = when {
            pref == "openrouter" -> Provider.OPENROUTER
            pref.startsWith("auto") && hasOpenRouter && !hasGemini -> Provider.OPENROUTER
            pref.startsWith("auto") && hasOpenRouter && pref.contains("openrouter") -> Provider.OPENROUTER
            hasGemini -> Provider.GEMINI
            hasOpenRouter -> Provider.OPENROUTER
            else -> return emptyList()
        }
        val out = ArrayList<Provider>(2)
        if (primary == Provider.GEMINI && hasGemini) out.add(Provider.GEMINI)
        if (primary == Provider.OPENROUTER && hasOpenRouter) out.add(Provider.OPENROUTER)
        if (out.isEmpty()) {
            if (hasGemini) out.add(Provider.GEMINI)
            else if (hasOpenRouter) out.add(Provider.OPENROUTER)
        }
        if (autoFallback) {
            if (Provider.OPENROUTER !in out && hasOpenRouter) out.add(Provider.OPENROUTER)
            if (Provider.GEMINI !in out && hasGemini) out.add(Provider.GEMINI)
        }
        return out
    }

    private fun friendlyGemini(code: Int, body: String): String {
        val msg = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return when (code) {
            500, 502, 503, 504 -> "Gemini par abhi rush hai ($code)"
            429 -> "Gemini ki limit poori ho gayi (429), thodi der baad try karo"
            401, 403 -> "Gemini API key sahi nahi ya permission nahi ($code)"
            404 -> "Gemini model nahi mila ($code)"
            else -> "Gemini code $code ${msg.take(90)}"
        }
    }

    private fun friendlyOpenRouter(code: Int, body: String): String {
        val msg = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return when (code) {
            401, 403 -> "OpenRouter key sahi nahi ($code)"
            402 -> "OpenRouter credits khatam (402)"
            429 -> "OpenRouter rate limit (429)"
            404 -> "OpenRouter model nahi mila (404)"
            else -> "OpenRouter code $code ${msg.take(90)}"
        }
    }

    /**
     * Unified text/multimodal generation call.
     * - hist: list of (role "user" | "model" | "assistant", text)
     * - json=true asks for JSON output
     * - image: optional JPEG bytes attached to the latest user turn
     * Automatically falls back across Gemini models and OpenRouter if enabled.
     */
    fun ask(
        system: String,
        hist: List<Pair<String, String>>,
        maxTokens: Int = 800,
        json: Boolean = false,
        image: ByteArray? = null,
        modelName: String? = null
    ): String? {
        val order = resolveProviderOrder(
            preference = Store.s("chatProvider", "Gemini"),
            hasGemini = hasGeminiKey(),
            hasOpenRouter = hasOpenRouterKey(),
            autoFallback = Store.b("auto_fallback", true)
        )
        if (order.isEmpty()) {
            lastError = "Koi API key saved nahi hai (Settings → AI & Accounts)"
            return null
        }
        val errors = ArrayList<String>()
        for (provider in order) {
            val answer = when (provider) {
                Provider.GEMINI -> askGemini(system, hist, maxTokens, json, image, modelName)
                Provider.OPENROUTER -> askOpenRouter(system, hist, maxTokens, json, image)
            }
            if (answer != null) {
                lastProvider = provider.label
                return answer
            }
            if (lastError.isNotBlank()) errors.add("${provider.label}: $lastError")
        }
        lastError = errors.joinToString(" | ").ifBlank { "AI jawab nahi de saka" }
        return null
    }

    private fun askGemini(
        system: String,
        hist: List<Pair<String, String>>,
        maxTokens: Int,
        json: Boolean,
        image: ByteArray?,
        modelName: String?
    ): String? {
        val key = Store.s("key").trim()
        if (key.isEmpty()) {
            lastError = "Gemini API key nahi hai"
            return null
        }
        val first = (modelName ?: Store.s("textmodel", DEFAULT_TEXT_MODEL)).ifEmpty { DEFAULT_TEXT_MODEL }
        val models = listOf(first, DEFAULT_TEXT_MODEL, "gemini-flash-lite-latest", "gemini-pro-latest").distinct()
        val contents = JSONArray()
        for ((r, t) in hist) {
            val role = if (r == "assistant" || r == "model") "model" else "user"
            contents.put(JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", t))))
        }
        if (image != null && contents.length() > 0) {
            val parts = contents.getJSONObject(contents.length() - 1).getJSONArray("parts")
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", Base64.encodeToString(image, Base64.NO_WRAP))
                )
            )
        }
        val gen = JSONObject()
            .put("temperature", if (json) 0.35 else 0.75)
            .put("maxOutputTokens", maxTokens)
        if (json) gen.put("responseMimeType", "application/json")
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", gen)
        val payload = body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val client = if (maxTokens > 4000) httpLong else http
        for (model in models) {
            var attempt = 0
            while (attempt < 2) {
                attempt++
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .header("x-goog-api-key", key)
                    .post(payload)
                    .build()
                var retry = false
                try {
                    client.newCall(req).execute().use { r ->
                        val s = r.body?.string().orEmpty()
                        if (r.isSuccessful) {
                            val parts = JSONObject(s).optJSONArray("candidates")?.optJSONObject(0)
                                ?.optJSONObject("content")?.optJSONArray("parts")
                            val sb = StringBuilder()
                            if (parts != null) for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
                            val out = sb.toString().trim()
                            if (out.isNotEmpty()) {
                                lastModel = model
                                return out
                            }
                            lastError = "Gemini khali jawab"
                        } else {
                            lastError = friendlyGemini(r.code, s)
                            if (r.code == 401 || r.code == 403) return null
                            if (r.code == 429 || r.code >= 500) retry = true
                        }
                    }
                } catch (e: Exception) {
                    lastError = "Network masla: ${e.message ?: "connection"}"
                    retry = true
                }
                if (!retry) break
                try { Thread.sleep(1000L * attempt) } catch (_: InterruptedException) { }
            }
        }
        return null
    }

    private fun askOpenRouter(
        system: String,
        hist: List<Pair<String, String>>,
        maxTokens: Int,
        json: Boolean,
        image: ByteArray?
    ): String? {
        val key = Store.s("or_key").trim()
        if (key.isEmpty()) {
            lastError = "OpenRouter key nahi hai"
            return null
        }
        val model = Store.s("or_model", DEFAULT_OR_MODEL).trim().ifEmpty { DEFAULT_OR_MODEL }
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", system))
        hist.forEachIndexed { idx, (r, t) ->
            val role = if (r == "model" || r == "assistant") "assistant" else "user"
            val isLastUser = image != null && role == "user" && idx == hist.lastIndex
            if (isLastUser) {
                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", t))
                    .put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,${Base64.encodeToString(image, Base64.NO_WRAP)}"))
                    )
                messages.put(JSONObject().put("role", role).put("content", content))
            } else {
                messages.put(JSONObject().put("role", role).put("content", t))
            }
        }
        val reqJson = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", false)
            .put("temperature", if (json) 0.35 else 0.7)
            .put("max_tokens", maxTokens.coerceIn(128, 4096))
        if (json) reqJson.put("response_format", JSONObject().put("type", "json_object"))
        val client = if (maxTokens > 4000) httpLong else http
        val req = Request.Builder()
            .url("https://openrouter.ai/api/v1/chat/completions")
            .header("Authorization", "Bearer $key")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("X-OpenRouter-Title", "ULTRON AI Android")
            .post(reqJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return try {
            client.newCall(req).execute().use { r ->
                val raw = r.body?.string().orEmpty()
                if (!r.isSuccessful) {
                    lastError = friendlyOpenRouter(r.code, raw)
                    // Retry once without response_format if the chosen model rejects json_object mode.
                    if (json && r.code == 400 && raw.contains("response_format", true)) {
                        reqJson.remove("response_format")
                        return retryOpenRouterRaw(client, key, reqJson, model)
                    }
                    return null
                }
                parseOpenRouterAnswer(raw, model)
            }
        } catch (e: Exception) {
            lastError = "OpenRouter network: ${e.message ?: "connection"}"
            null
        }
    }

    private fun retryOpenRouterRaw(client: OkHttpClient, key: String, reqJson: JSONObject, model: String): String? {
        val req = Request.Builder()
            .url("https://openrouter.ai/api/v1/chat/completions")
            .header("Authorization", "Bearer $key")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("X-OpenRouter-Title", "ULTRON AI Android")
            .post(reqJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return try {
            client.newCall(req).execute().use { r ->
                val raw = r.body?.string().orEmpty()
                if (!r.isSuccessful) {
                    lastError = friendlyOpenRouter(r.code, raw)
                    return null
                }
                parseOpenRouterAnswer(raw, model)
            }
        } catch (e: Exception) {
            lastError = "OpenRouter retry error: ${e.message ?: "connection"}"
            null
        }
    }

    private fun parseOpenRouterAnswer(raw: String, model: String): String? {
        val choices = JSONObject(raw).optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            lastError = "OpenRouter empty choices"
            return null
        }
        val message = choices.optJSONObject(0)?.optJSONObject("message")
        val text = when (val content = message?.opt("content")) {
            is String -> content
            is JSONArray -> buildString {
                for (i in 0 until content.length()) append(content.optJSONObject(i)?.optString("text").orEmpty())
            }
            else -> ""
        }.trim()
        return if (text.isNotEmpty()) {
            lastModel = model
            text
        } else {
            lastError = "OpenRouter empty text"
            null
        }
    }

    /** Quick multi-provider diagnostic summary. Blocking: call on worker thread. */
    fun testAll(): String {
        val sb = StringBuilder()
        sb.append("Engine Order: ").append(activeEngineSummary()).append('\n')
        sb.append("Auto Fallback: ").append(if (Store.b("auto_fallback", true)) "ON" else "OFF").append('\n')
        if (hasGeminiKey()) {
            val r = askGemini("Reply with OK only.", listOf("user" to "ping"), 24, false, null, DEFAULT_TEXT_MODEL)
            sb.append("Gemini REST: ").append(if (r != null) "CONNECTED ($lastModel)" else "FAIL — $lastError").append('\n')
        } else {
            sb.append("Gemini REST: Not configured\n")
        }
        if (hasOpenRouterKey()) {
            val r = askOpenRouter("Reply with OK only.", listOf("user" to "ping"), 24, false, null)
            sb.append("OpenRouter: ").append(if (r != null) "CONNECTED ($lastModel)" else "FAIL — $lastError").append('\n')
        } else {
            sb.append("OpenRouter: Not configured\n")
        }
        sb.append("Agent Core: ").append(if (hasAnyKey()) "READY (${if (Store.b("agent_chat", true)) "Chat ON" else "Manual"})" else "Needs API key")
        return sb.toString().trim()
    }
}
