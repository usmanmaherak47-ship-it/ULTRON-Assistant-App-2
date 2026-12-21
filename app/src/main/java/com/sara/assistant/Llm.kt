package com.sara.assistant

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Seedha Gemini text call (Live session ke baghair). Sirf worker thread par chalao. */
object Llm {
    const val DEFAULT_TEXT_MODEL = "gemini-flash-latest"
    @Volatile var lastError = ""
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    /** Bade jawab (poori file / code) ke liye lamba intezaar */
    private val httpLong: okhttp3.OkHttpClient by lazy { http.newBuilder().readTimeout(240, TimeUnit.SECONDS).build() }

    private fun friendly(code: Int, body: String): String {
        val msg = try { JSONObject(body).optJSONObject("error")?.optString("message") ?: "" } catch (e: Exception) { "" }
        return when (code) {
            500, 502, 503, 504 -> "Gemini par abhi rush hai ($code)"
            429 -> "Gemini ki limit poori ho gayi (429), thodi der baad try karo"
            401, 403 -> "API key sahi nahi ya permission nahi ($code)"
            404 -> "Model nahi mila ($code)"
            else -> "code $code " + msg.take(90)
        }
    }

    /** hist: (role "user" ya "model", text). Fail hone par null, wajah lastError mein.
     *  json=true: sirf JSON jawab. image: aakhri user message ke saath tasveer (JPEG).
     *  503/429 par intezaar ke saath dobara koshish, phir dusre model par khud chali jati hai. */
    fun ask(system: String, hist: List<Pair<String, String>>, maxTokens: Int = 800,
            json: Boolean = false, image: ByteArray? = null, modelName: String? = null): String? {
        val key = Store.s("key")
        if (key.isEmpty()) { lastError = "API key nahi hai"; return null }
        val first = (modelName ?: Store.s("textmodel", DEFAULT_TEXT_MODEL)).ifEmpty { DEFAULT_TEXT_MODEL }
        val models = listOf(first, DEFAULT_TEXT_MODEL, "gemini-flash-lite-latest", "gemini-pro-latest").distinct()
        val contents = JSONArray()
        for ((r, t) in hist) {
            contents.put(JSONObject().put("role", r).put("parts", JSONArray().put(JSONObject().put("text", t))))
        }
        if (image != null && contents.length() > 0) {
            val parts = contents.getJSONObject(contents.length() - 1).getJSONArray("parts")
            parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg")
                .put("data", android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP))))
        }
        val gen = JSONObject().put("temperature", 0.8).put("maxOutputTokens", maxTokens)
        if (json) gen.put("responseMimeType", "application/json")
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", gen)
        val payload = body.toString().toRequestBody("application/json".toMediaType())
        val client = if (maxTokens > 4000) httpLong else http
        for (model in models) {
            var attempt = 0
            while (attempt < 2) {
                attempt++
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .header("x-goog-api-key", key).post(payload).build()
                var retry = false
                try {
                    client.newCall(req).execute().use { r ->
                        val s = r.body?.string() ?: ""
                        if (r.isSuccessful) {
                            val parts = JSONObject(s).optJSONArray("candidates")?.optJSONObject(0)
                                ?.optJSONObject("content")?.optJSONArray("parts")
                            val sb = StringBuilder()
                            if (parts != null) for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
                            val out = sb.toString().trim()
                            if (out.isNotEmpty()) return out
                            lastError = "khali jawab"
                        } else {
                            lastError = friendly(r.code, s)
                            if (r.code == 401 || r.code == 403) return null
                            if (r.code == 429 || r.code >= 500) retry = true
                        }
                    }
                } catch (e: Exception) {
                    lastError = "Network masla: " + (e.message ?: "connection")
                    retry = true
                }
                if (!retry) break
                try { Thread.sleep(1500L * attempt) } catch (e: InterruptedException) { }
            }
        }
        return null
    }
}
