package com.sara.assistant

import android.content.Context
import android.speech.tts.TextToSpeech
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Real-time Translation (Gemini API) + Android built-in TextToSpeech playback. */
object Translator {
    private const val FILE = "translations.json"
    val languages = listOf("Urdu", "English", "Arabic", "Hindi", "Punjabi", "Turkish", "Spanish", "French", "Chinese")

    data class Entry(val src: String, val out: String, val toLang: String, val ts: Long)

    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false

    fun history(): List<Entry> {
        val a = Store.arr(FILE)
        val out = ArrayList<Entry>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            out.add(Entry(o.optString("s"), o.optString("o"), o.optString("to"), o.optLong("ts")))
        }
        return out.reversed()
    }

    private fun saveHistory(src: String, out: String, toLang: String) {
        val a = Store.arr(FILE)
        a.put(JSONObject().put("s", src.take(500)).put("o", out.take(700)).put("to", toLang).put("ts", System.currentTimeMillis()))
        while (a.length() > 40) a.remove(0)
        Store.saveArr(FILE, a)
    }

    fun clearHistory() = Store.saveArr(FILE, JSONArray())

    /** Worker thread par chalao. Gemini key zaroori hai. */
    fun translate(text: String, targetLang: String): String {
        val clean = text.trim()
        if (clean.isEmpty()) return "Translate karne ke liye text khali hai."
        val lang = targetLang.trim().ifBlank { "English" }
        val sys = "You are a precise translator. Translate the user text accurately into $lang. " +
            "Return ONLY the translated text without commentary, quotes, or notes. Preserve natural phrasing and tone."
        val res = Llm.ask(sys, listOf("user" to clean), maxTokens = 900)
            ?: return "ERR: Translate nahi ho saka (${Llm.lastError.ifBlank { "API key ya internet check karo" }})"
        saveHistory(clean, res.trim(), lang)
        return res.trim()
    }

    private fun localeFor(lang: String): Locale = when (lang.lowercase()) {
        "urdu" -> Locale("ur", "PK")
        "arabic" -> Locale("ar", "SA")
        "hindi" -> Locale("hi", "IN")
        "punjabi" -> Locale("pa", "IN")
        "turkish" -> Locale("tr", "TR")
        "spanish" -> Locale("es", "ES")
        "french" -> Locale("fr", "FR")
        "chinese" -> Locale.SIMPLIFIED_CHINESE
        else -> Locale.US
    }

    fun speak(ctx: Context, text: String, lang: String) {
        if (text.isBlank() || text.startsWith("ERR:")) return
        val app = ctx.applicationContext
        val existing = tts
        if (existing != null && ttsReady) {
            try {
                existing.language = localeFor(lang)
                existing.speak(text.take(1000), TextToSpeech.QUEUE_FLUSH, null, "ultron_tr")
            } catch (_: Throwable) { }
            return
        }
        try {
            tts = TextToSpeech(app) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    try {
                        tts?.language = localeFor(lang)
                        tts?.speak(text.take(1000), TextToSpeech.QUEUE_FLUSH, null, "ultron_tr")
                    } catch (_: Throwable) { }
                }
            }
        } catch (_: Throwable) { }
    }

    fun stopSpeaking() {
        try { tts?.stop() } catch (_: Throwable) { }
    }

    fun release() {
        try { tts?.stop(); tts?.shutdown() } catch (_: Throwable) { }
        tts = null
        ttsReady = false
    }
}
