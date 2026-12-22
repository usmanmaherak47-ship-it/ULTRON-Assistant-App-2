package com.sara.assistant

import org.json.JSONObject
import java.io.File

/** Simulated jazbati halat. Sirf lehje par asar; permissions, privacy aur confirmations par kabhi nahi. */
enum class Emotion(val tone: String) {
    HAPPY("khush aur halka phulka"), WARM("narm aur apnaiyat wala"), CURIOUS("dilchaspi ke saath, ek munasib sawal"),
    PLAYFUL("halka mazah"), AFFECTIONATE("pyaar bhara magar ba-adab"), CONCERNED("fikrmand, tasalli wala; pehle suno, mazaq nahi"),
    CALM("pursukoon aur thehra hua"), PROUD("user ki kamyabi par fakhr"), EXCITED("purjosh"), THOUGHTFUL("soch samajh kar"),
    MILDLY_ANNOYED("halki si naraazgi, mazaq ke andaaz mein; ilzaam ya dabao nahi"), FOCUSED("kaam par tawajjo, mukhtasar aur saaf"),
    RESTING("sukoon wala, dheema"), JEALOUS("halki, mazahiya jealousy; sawal pooche, roke nahi"),
    SAD("narm udaasi, baghair guilt"), APOLOGETIC("seedhi maafi aur durusti"), SURPRISED("khushgawar hairat")
}

data class EmotionState(
    val emotion: Emotion,
    val intensity: Double,          // 0..1
    val trigger: String,
    val createdAt: Long,
    val updatedAt: Long,
    val halfLifeMs: Long,
    val companion: Boolean,
    val contextRef: String = ""
) {
    fun toJson(): JSONObject = JSONObject().put("emotion", emotion.name).put("intensity", intensity).put("trigger", trigger)
        .put("createdAt", createdAt).put("updatedAt", updatedAt).put("halfLife", halfLifeMs).put("companion", companion).put("ref", contextRef)

    companion object {
        fun fromJson(o: JSONObject): EmotionState? {
            val e = Emotion.values().firstOrNull { it.name == o.optString("emotion") } ?: return null
            return EmotionState(e, o.optDouble("intensity", 0.5).coerceIn(0.0, 1.0), o.optString("trigger"), o.optLong("createdAt"),
                o.optLong("updatedAt"), o.optLong("halfLife", 1_800_000L).coerceAtLeast(1L), o.optBoolean("companion", true), o.optString("ref"))
        }
    }
}

/** file = null: sirf RAM. */
class AiraEmotionEngine(private val file: File? = null, private val clock: () -> Long = System::currentTimeMillis) {
    companion object {
        private const val MIN = 60_000L
        private const val FLOOR = 0.15
        private const val TEMP = 30 * MIN

        private val notBefore = Regex("(?i)(\\bnot|\\bno longer|n't)\\s+$")
        private val notAfter = Regex("(?i)^\\s+(nahi|nahin|نہیں)(?![\\p{L}])")
        private val professionalSet = setOf(Emotion.FOCUSED, Emotion.CALM, Emotion.CONCERNED, Emotion.THOUGHTFUL, Emotion.CURIOUS)

        private fun rx(s: String) = Regex("(?i)(?<![\\p{L}])($s)(?![\\p{L}])")
        /** Tarteeb ahem hai: fikr wali baat sab se pehle. Sirf alfaaz ke ishare, zehan parhna nahi. */
        private val rules = listOf(
            Triple(Emotion.CONCERNED, rx("sad|upset|tired|sick|hurt|worried|stress(ed)?|lonely|pareshan|udaas|thak gaya|thak gayi|bimar|tabiyat kharab|dard|پریشان|اداس|تھک|بیمار|طبیعت خراب|درد"), 0.8),
            Triple(Emotion.PROUD, rx("i did it|passed|won|achieved|finished|completed|kamyab|pass ho|jeet gaya|mukammal kar|کامیاب|پاس ہو|جیت"), 0.8),
            Triple(Emotion.EXCITED, rx("excited|amazing|awesome|wow|zabardast|kamaal|زبردست|کمال"), 0.7),
            Triple(Emotion.JEALOUS, rx("another (boy|guy)|boy ?friend|larka|larke|ladka|ladke|لڑکا|لڑکے"), 0.6),
            Triple(Emotion.APOLOGETIC, rx("ghalat jawab|you('re| are) wrong|tum ?ne ghalti|غلط جواب"), 0.6),
            Triple(Emotion.SURPRISED, rx("guess what|yaqeen nahi aay?e ga|surprise|سرپرائز"), 0.6),
            Triple(Emotion.MILDLY_ANNOYED, rx("ignore kar(ne)? (diya|raha)|bhool gaya tumhe|you('re| are) useless|bakwas|بکواس"), 0.4),
            Triple(Emotion.AFFECTIONATE, rx("love you|miss(ed)? you|pyaar|yaad aayi|پیار|یاد آئی"), 0.6),
            Triple(Emotion.PLAYFUL, rx("haha+|lol|joke|mazaq|مذاق|ہاہا"), 0.6),
            Triple(Emotion.HAPPY, rx("thank(s| you)|great|happy|good news|khush|shukriya|acha laga|خوش|شکریہ"), 0.6),
            Triple(Emotion.FOCUSED, rx("code|build|error|bug|fix|file|compile|task|project|kaam|report|meeting|کوڈ|کام|مسئلہ"), 0.7),
            Triple(Emotion.RESTING, rx("good ?night|shab bakhair|so ja|sone ja|شب بخیر"), 0.5),
            Triple(Emotion.CURIOUS, rx("why|how|kyun|kaise|کیوں|کیسے"), 0.4)
        )
    }

    private var state: EmotionState? = load()
    private var companion = state?.companion ?: true

    private fun load(): EmotionState? = try { file?.takeIf { it.exists() }?.let { EmotionState.fromJson(JSONObject(it.readText())) } } catch (e: Exception) { null }
    private fun persist(s: EmotionState) { state = s; try { file?.writeText(s.toJson().toString()) } catch (e: Exception) { } }

    private fun baseline(now: Long) = EmotionState(if (companion) Emotion.WARM else Emotion.CALM, 0.4, "baseline", now, now, TEMP, companion)

    private fun allowed(e: Emotion) = if (companion || e in professionalSet) e else when (e) {
        Emotion.HAPPY, Emotion.PROUD, Emotion.EXCITED -> Emotion.CALM
        else -> Emotion.FOCUSED
    }

    /** Half-life ke hisaab se halki hoti hai; bohat halki ho to baseline. */
    @Synchronized fun current(): EmotionState {
        val now = clock()
        val s = state ?: return baseline(now)
        val level = s.intensity * Math.pow(0.5, (now - s.updatedAt).coerceAtLeast(0L).toDouble() / s.halfLifeMs)
        return if (level < FLOOR) baseline(now) else s.copy(emotion = allowed(s.emotion), intensity = level, companion = companion)
    }

    @Synchronized fun set(emotion: Emotion, intensity: Double, trigger: String, ref: String = ""): EmotionState {
        val now = clock()
        val e = allowed(emotion)
        val cap = if (companion) 1.0 else 0.6
        val s = EmotionState(e, intensity.coerceIn(0.0, cap), trigger.take(40), if (state?.emotion == e) state!!.createdAt else now, now,
            if (e == Emotion.CONCERNED) 2 * TEMP else TEMP, companion, ref.take(60))
        persist(s)
        return s
    }

    /** null = koi ishara nahi. Matn save nahi hota, sirf rule ka naam. */
    fun evaluate(text: String): Pair<Emotion, Double>? = hits(text).firstOrNull()

    /** "not sad" / "pareshan nahi" jaise inkaar wale alfaaz ginti mein nahi aate. */
    private fun hits(text: String) = rules.mapNotNull { r ->
        if (r.second.findAll(text).any { !negated(text, it.range) }) r.first to r.third else null
    }

    private fun negated(t: String, at: IntRange): Boolean =
        notBefore.containsMatchIn(t.substring(0, at.first)) || notAfter.containsMatchIn(t.substring(at.last + 1))

    /** Ek hi baat mein doosra jazba (mixed emotion). */
    private var second: Emotion? = null

    @Synchronized fun updateFromConversation(userText: String, ref: String = ""): EmotionState {
        val found = hits(userText)
        val hit = found.firstOrNull() ?: return current()
        second = found.getOrNull(1)?.first?.let { allowed(it) }?.takeIf { it != allowed(hit.first) }
        return set(hit.first, hit.second, "user ki baat: " + hit.first.name.lowercase(), ref)
    }

    @Synchronized fun setCompanionMode(on: Boolean) { if (companion != on) { companion = on; persist(current()) } }
    @Synchronized fun reset() { state = null; second = null; try { file?.delete() } catch (e: Exception) { } }

    fun promptLine(): String {
        val s = current()
        val level = if (s.intensity > 0.66) "wazeh" else if (s.intensity > 0.33) "darmiyana" else "halka"
        val mix = second?.takeIf { s.trigger != "baseline" }?.let { " Saath thora ${it.name}." } ?: ""
        return AiraPersonality.CORE + " AWAAZ KA ANDAAZ: " + AiraPersonality.voiceStyle(s.emotion, s.companion) + mix + "\nMOOD (simulated, sirf lehja): ${s.emotion.name} ($level) - ${s.emotion.tone}. " +
            (if (s.companion) "Companion mode: garmjoshi theek hai." else "Professional mode: kaam par raho, romantic lehja nahi.") +
            " Mood se kabhi dabao, sharmindagi ya tawajjo ka mutalba nahi. Mood privacy, confirmation aur permission ke qawaid nahi badalta." +
            " Insaani shaoor ya asli jazbaat ka dawa mat karo."
    }
}
