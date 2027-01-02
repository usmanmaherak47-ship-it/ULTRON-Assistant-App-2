package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Pure JVM-testable state & prompt logic for the Cosmic AI & Voice suite:
 * Personality (Avatar Presence, Pill/Orb/Circle, Mood, Voice, Speed),
 * AI Rules (Send/Delete/Unsafe gates + Active Rule cards), and
 * Memory & Response Style.
 */
object AiVoiceStore {
    const val PREF_AVATAR_PRESENCE = "avatar_presence"
    const val PREF_ANIM_SPEED = "anim_speed"
    const val PREF_MOOD = "aira_mood"
    const val PREF_LEARN_PREFS = "learn_prefs"
    const val PREF_ASK_SEND = "rule_ask_send"
    const val PREF_ASK_DELETE = "rule_ask_delete"
    const val PREF_BLOCK_UNSAFE = "rule_block_unsafe"
    const val PREF_RULE_CARDS = "ai_rule_cards_json"

    data class MoodSpec(val id: String, val title: String, val sub: String, val emotionKey: String)

    val moods = listOf(
        MoodSpec("Friendly", "Friendly", "Warm & helpful", "Warm"),
        MoodSpec("Calm", "Calm", "Soft & relaxed", "Calm"),
        MoodSpec("Energetic", "Energetic", "Lively & active", "Cheerful"),
        MoodSpec("Professional", "Professional", "Polished & clear", "Professional")
    )

    val shapes = listOf("pill", "orb", "circle")
    val responseStyles = listOf("Friendly", "Professional", "Short", "Detailed")
    val languages = listOf("Urdu", "Hinglish", "Hindi", "English")

    data class RuleCard(
        val id: String,
        val title: String,
        val desc: String,
        val enabled: Boolean,
        val builtIn: Boolean = false
    )

    fun defaultRuleCards(): List<RuleCard> = listOf(
        RuleCard(
            id = "private_data",
            title = "Private data protection",
            desc = "Never share personal or sensitive information",
            enabled = true,
            builtIn = true
        ),
        RuleCard(
            id = "safe_browsing",
            title = "Safe browsing",
            desc = "Block malicious or adult content automatically",
            enabled = true,
            builtIn = true
        ),
        RuleCard(
            id = "work_hours",
            title = "Work hours mode",
            desc = "Limit actions outside your set schedule",
            enabled = false,
            builtIn = true
        ),
        RuleCard(
            id = "tone_style",
            title = "Tone & style",
            desc = "Keep responses friendly, concise and professional",
            enabled = true,
            builtIn = true
        )
    )

    fun parseRuleCardsJson(raw: String): List<RuleCard> {
        val base = defaultRuleCards()
        if (raw.isBlank()) return base
        return try {
            val arr = JSONArray(raw)
            val savedById = LinkedHashMap<String, RuleCard>()
            val custom = ArrayList<RuleCard>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val title = o.optString("title").trim()
                val desc = o.optString("desc").trim()
                if (id.isBlank() || title.isBlank()) continue
                val item = RuleCard(id, title, desc, o.optBoolean("enabled", true), o.optBoolean("builtIn", false))
                if (base.any { it.id == id }) savedById[id] = item else custom.add(item)
            }
            val mergedDefaults = base.map { def ->
                val s = savedById[def.id]
                if (s != null) def.copy(enabled = s.enabled) else def
            }
            mergedDefaults + custom
        } catch (_: Throwable) {
            base
        }
    }

    fun serializeRuleCards(cards: List<RuleCard>): String {
        val arr = JSONArray()
        for (c in cards) {
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("title", c.title)
                    .put("desc", c.desc)
                    .put("enabled", c.enabled)
                    .put("builtIn", c.builtIn)
            )
        }
        return arr.toString()
    }

    fun speedLabel(speed: Int): String = when {
        speed < 34 -> "Slow"
        speed > 67 -> "Fast"
        else -> "Normal"
    }

    fun speedMultiplier(speed: Int): Float = 0.55f + (speed.coerceIn(0, 100) / 100f) * 1.35f

    fun emotionForMood(moodId: String): String =
        moods.firstOrNull { it.id.equals(moodId, true) }?.emotionKey ?: "Warm"

    fun moodForEmotion(emotionKey: String): String =
        moods.firstOrNull { it.emotionKey.equals(emotionKey, true) || it.id.equals(emotionKey, true) }?.id ?: "Friendly"

    fun formatStorageSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return if (safe >= 1024L * 1024L) {
            String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
        } else {
            val kb = (safe / 1024.0).coerceAtLeast(if (safe > 0L) 1.0 else 0.0)
            String.format(Locale.US, "%.0f KB", kb)
        }
    }

    fun storageProgressPercent(bytes: Long, quotaMb: Long = 100L): Int {
        val total = (quotaMb * 1024L * 1024L).coerceAtLeast(1L)
        val raw = ((bytes.coerceAtLeast(0L) * 100L) / total).toInt()
        return if (bytes > 0L) raw.coerceIn(4, 100) else 0
    }

    fun buildStructuredRulesPrompt(
        askSend: Boolean,
        askDelete: Boolean,
        blockUnsafe: Boolean,
        cards: List<RuleCard>,
        legacyLines: List<String>
    ): String {
        val lines = ArrayList<String>()
        if (askSend) lines.add("Always ask user confirmation before sending emails, messages, or social posts.")
        if (askDelete) lines.add("Always ask confirmation before deleting files, chats, or memories.")
        if (blockUnsafe) lines.add("Automatically block harmful, deceptive, or restricted actions.")
        for (c in cards) {
            if (c.enabled) {
                val detail = if (c.desc.isNotBlank()) "${c.title}: ${c.desc}" else c.title
                lines.add(detail)
            }
        }
        for (l in legacyLines) {
            if (l.isNotBlank() && l !in lines) lines.add(l)
        }
        if (lines.isEmpty()) return ""
        return "USER AI RULES (always follow):\n" + lines.joinToString("\n") { "- $it" }
    }

    // ---------------- Store-backed accessors ----------------

    fun avatarPresence(): Boolean = try { Store.b(PREF_AVATAR_PRESENCE, true) } catch (_: Throwable) { true }
    fun setAvatarPresence(on: Boolean) { try { Store.put(PREF_AVATAR_PRESENCE, on) } catch (_: Throwable) { } }

    fun animSpeed(): Int = try { Store.i(PREF_ANIM_SPEED, 50).coerceIn(0, 100) } catch (_: Throwable) { 50 }
    fun setAnimSpeed(v: Int) { try { Store.put(PREF_ANIM_SPEED, v.coerceIn(0, 100)) } catch (_: Throwable) { } }

    fun currentMood(): String = try {
        val saved = Store.s(PREF_MOOD)
        if (saved.isNotBlank()) saved else moodForEmotion(Store.s("emotion", "Warm"))
    } catch (_: Throwable) { "Friendly" }

    fun savePersonality(
        presence: Boolean,
        shape: String,
        moodId: String,
        voiceName: String,
        speed: Int
    ) {
        try {
            Store.put(PREF_AVATAR_PRESENCE, presence)
            Store.put("bubble_shape", if (shape in shapes) shape else "orb")
            Store.put(PREF_MOOD, moodId)
            Store.put("emotion", emotionForMood(moodId))
            Store.put("voice", voiceName)
            Store.put(PREF_ANIM_SPEED, speed.coerceIn(0, 100))
            Brain.applyVoice()
        } catch (_: Throwable) { }
    }

    fun resetPersonalityDefaults() {
        savePersonality(
            presence = true,
            shape = "orb",
            moodId = "Friendly",
            voiceName = "Aoede",
            speed = 50
        )
    }

    fun askBeforeSending(): Boolean = try { Store.b(PREF_ASK_SEND, true) } catch (_: Throwable) { true }
    fun askBeforeDeleting(): Boolean = try { Store.b(PREF_ASK_DELETE, true) } catch (_: Throwable) { true }
    fun blockUnsafeActions(): Boolean = try { Store.b(PREF_BLOCK_UNSAFE, true) } catch (_: Throwable) { true }

    fun setAskBeforeSending(on: Boolean) {
        try {
            Store.put(PREF_ASK_SEND, on)
            if (on && Sentinel.mode() == SentinelMode.DISABLED) Sentinel.setMode(SentinelMode.BALANCED)
        } catch (_: Throwable) { }
    }

    fun setAskBeforeDeleting(on: Boolean) {
        try { Store.put(PREF_ASK_DELETE, on) } catch (_: Throwable) { }
    }

    fun setBlockUnsafeActions(on: Boolean) {
        try {
            Store.put(PREF_BLOCK_UNSAFE, on)
            if (on && Sentinel.mode() == SentinelMode.DISABLED) Sentinel.setMode(SentinelMode.BALANCED)
        } catch (_: Throwable) { }
    }

    fun loadRuleCards(): List<RuleCard> = try { parseRuleCardsJson(Store.s(PREF_RULE_CARDS)) } catch (_: Throwable) { defaultRuleCards() }

    fun saveRuleCards(cards: List<RuleCard>) {
        try { Store.put(PREF_RULE_CARDS, serializeRuleCards(cards)) } catch (_: Throwable) { }
    }

    fun toggleRuleCard(id: String) {
        val next = loadRuleCards().map { if (it.id == id) it.copy(enabled = !it.enabled) else it }
        saveRuleCards(next)
    }

    fun addCustomRuleCard(title: String, desc: String) {
        val t = title.trim()
        if (t.isBlank()) return
        val next = loadRuleCards() + RuleCard(
            id = "rc_" + UUID.randomUUID().toString().take(8),
            title = t.take(48),
            desc = desc.trim().take(120),
            enabled = true,
            builtIn = false
        )
        saveRuleCards(next)
    }

    fun deleteCustomRuleCard(id: String) {
        val next = loadRuleCards().filter { it.builtIn || it.id != id }
        saveRuleCards(next)
    }

    fun resetRulesDefaults() {
        try {
            Store.put(PREF_ASK_SEND, true)
            Store.put(PREF_ASK_DELETE, true)
            Store.put(PREF_BLOCK_UNSAFE, true)
            saveRuleCards(defaultRuleCards())
        } catch (_: Throwable) { }
    }

    fun learnPreferences(): Boolean = try { Store.b(PREF_LEARN_PREFS, true) } catch (_: Throwable) { true }
    fun setLearnPreferences(on: Boolean) { try { Store.put(PREF_LEARN_PREFS, on) } catch (_: Throwable) { } }

    fun resetMemoryPreferencesDefaults() {
        try {
            Store.put("memory", true)
            Store.put(PREF_LEARN_PREFS, true)
            Store.put("style", "Friendly")
            Store.put("lang", "Urdu")
        } catch (_: Throwable) { }
    }

    fun activeRulesPrompt(legacyLines: List<String> = emptyList()): String = buildStructuredRulesPrompt(
        askSend = askBeforeSending(),
        askDelete = askBeforeDeleting(),
        blockUnsafe = blockUnsafeActions(),
        cards = loadRuleCards(),
        legacyLines = legacyLines
    )
}
