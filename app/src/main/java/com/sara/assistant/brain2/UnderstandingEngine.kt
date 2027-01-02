package com.sara.assistant.brain2

/**
 * Pure Kotlin Conversation Understanding Engine.
 * Supports natural Urdu script, Roman Urdu, and English without network calls.
 * Determines intent, language, tone, follow-up references, project links,
 * implied tools, and whether genuine clarification is needed.
 */
object UnderstandingEngine {

    private val romanUrduMarkers = setOf(
        "hai", "hain", "hoon", "hun", "ho", "tha", "thi", "the", "karo", "kardo", "karke",
        "mera", "meri", "mere", "tum", "aap", "mujhe", "hum", "yeh", "ye", "woh", "wo",
        "kya", "kaise", "kyun", "kahan", "kab", "nahi", "nhi", "bhi", "aur", "par", "mein",
        "acha", "achha", "theek", "thik", "shukriya", "batao", "banao", "kholo", "dikhao",
        "yaad", "bhai", "yaar", "zaroor", "abhi", "phir", "dobara", "isay", "isko", "usay",
        "baje", "laga", "lagao", "dekho", "sunao", "likho", "bhejo", "rakho", "subah", "shaam",
        "raat", "waqt", "kaam", "kharch", "aadat", "raha", "rahi", "wala", "wali"
    )

    private val memoryKeywords = setOf(
        "remember", "forget", "yaad", "yad", "bhool", "recall", "saved", "memory",
        "maine kab", "pichli", "last time", "mera naam", "my name is", "meri pasand"
    )

    private val projectWords = listOf(
        "ultron", "aira", "code studio", "website", "app", "apk", "browser", "sentinel",
        "termux", "sidebar", "settings", "youtube", "tiktok", "whatsapp", "github"
    )

    private val multiStepHints = listOf(
        " and then ", " aur phir ", "phir ", "step by step", "multi-step", "project",
        "full website", "complete app", "channel banao", "setup", "plan", "build a "
    )

    private val followUpMarkers = setOf(
        "isay", "isko", "usay", "usko", "woh", "that", "it", "same", "dobara",
        "again", "more", "next", "aage", "continue", "jaari", "phir se", "fix it"
    )

    private val greetingPhrases = setOf(
        "hi", "hello", "hey", "salam", "assalam", "assalamualaikum", "aoa",
        "good morning", "good evening", "kaisi ho", "kaise ho", "kya haal hai", "how are you", "thanks", "shukriya"
    )

    private val controlKeywords = listOf(
        "alarm", "timer", "reminder", "volume", "dnd", "torch", "flashlight", "wifi",
        "bluetooth", "open ", "kholo", "call ", "sms", "whatsapp", "translate", "clipboard",
        "battery", "device status", "expense", "kharch", "habit", "aadat", "routine",
        "screen", "search ", "dhoondo", "browser", "note", "diary", "website", "build"
    )

    fun analyze(
        input: String,
        recentHistory: List<String> = emptyList(),
        knownProjects: List<String> = emptyList(),
        hasPendingQuestion: Boolean = false
    ): UnderstandingResult {
        val raw = input.trim()
        val normalized = raw.replace(Regex("\\s+"), " ").trim()
        val low = normalized.lowercase()
        val tokens = low.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

        val language = detectLanguage(raw, tokens)
        val tone = detectTone(low, tokens)
        val projects = detectProjects(low, knownProjects)
        val impliedTools = detectImpliedTools(low)
        val isFollowUp = recentHistory.isNotEmpty() &&
            (tokens.any { it in followUpMarkers } || followUpMarkers.any { it.contains(' ') && low.contains(it) })

        if (raw.isEmpty()) {
            return UnderstandingResult(
                rawText = raw,
                normalizedText = "",
                intent = IntentKind.AMBIGUOUS,
                language = language,
                tone = tone,
                confidence = 0.2,
                isFollowUp = false,
                needsClarification = true,
                clarificationQuestion = "Aap kya karna chahte hain? Mukhtasar likh ya bol dein."
            )
        }

        if (hasPendingQuestion) {
            return UnderstandingResult(
                rawText = raw,
                normalizedText = normalized,
                intent = IntentKind.CLARIFICATION_REPLY,
                language = language,
                tone = tone,
                confidence = 0.9,
                isFollowUp = true,
                needsClarification = false,
                projectReferences = projects,
                impliedTools = impliedTools,
                wantsTaskExecution = true
            )
        }

        val isMemoryCmd = memoryKeywords.any { low.contains(it) }
        val isGreeting = greetingPhrases.any { low == it || low.startsWith("$it ") || low.endsWith(" $it") } && tokens.size <= 5
        val isQuestion = raw.contains('?') || raw.contains('؟') ||
            tokens.firstOrNull() in setOf("what", "why", "how", "when", "where", "who", "kya", "kaise", "kyun", "kab", "kahan", "kaun")
        val isMultiStep = (multiStepHints.any { low.contains(it) } || impliedTools.size >= 2) && tokens.size >= 4
        val isControl = impliedTools.isNotEmpty() || controlKeywords.any { low.contains(it) }

        val ambiguousShortTask = tokens.size <= 2 &&
            tokens.firstOrNull() in setOf("karo", "do", "fix", "open", "kholo", "banao", "build", "send", "bhejo", "change", "update") &&
            !isFollowUp &&
            recentHistory.isEmpty()

        val intent = when {
            ambiguousShortTask -> IntentKind.AMBIGUOUS
            isMemoryCmd -> IntentKind.MEMORY_COMMAND
            isMultiStep -> IntentKind.MULTI_STEP_PROJECT
            isControl && !isGreeting -> if (isQuestion && impliedTools.none { it in setOf("device_status", "expense_summary", "habits_summary", "list_reminders") }) {
                IntentKind.QUESTION
            } else {
                IntentKind.TASK
            }
            isQuestion -> IntentKind.QUESTION
            isGreeting -> IntentKind.CONVERSATION
            else -> if (low.contains("settings") || low.contains("mode") || low.contains("sentinel")) {
                IntentKind.SETTINGS_OR_CONTROL
            } else {
                IntentKind.CONVERSATION
            }
        }

        val needsClarification = intent == IntentKind.AMBIGUOUS
        val clarification = if (needsClarification) {
            when (language) {
                DetectedLanguage.ENGLISH -> "Could you tell me exactly which app, file, or goal you want me to handle?"
                else -> "Thora sa saaf bata dein—kaun si app, file ya kaam karna hai?"
            }
        } else ""

        val wantsTask = intent == IntentKind.TASK ||
            intent == IntentKind.MULTI_STEP_PROJECT ||
            intent == IntentKind.MEMORY_COMMAND ||
            intent == IntentKind.SETTINGS_OR_CONTROL ||
            (intent == IntentKind.QUESTION && impliedTools.isNotEmpty())

        val confidence = when {
            ambiguousShortTask -> 0.42
            impliedTools.isNotEmpty() || isMemoryCmd -> 0.9
            isMultiStep -> 0.85
            isGreeting || isQuestion -> 0.84
            else -> 0.72
        }

        return UnderstandingResult(
            rawText = raw,
            normalizedText = normalized,
            intent = intent,
            language = language,
            tone = tone,
            confidence = confidence,
            isFollowUp = isFollowUp,
            needsClarification = needsClarification,
            clarificationQuestion = clarification,
            projectReferences = projects,
            impliedTools = impliedTools,
            wantsTaskExecution = wantsTask
        )
    }

    fun detectLanguage(raw: String, tokens: List<String> = raw.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }): DetectedLanguage {
        val hasUrduScript = raw.any { it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' }
        val hasLatin = raw.any { it in 'a'..'z' || it in 'A'..'Z' }
        if (hasUrduScript && hasLatin) return DetectedLanguage.MIXED
        if (hasUrduScript) return DetectedLanguage.URDU_SCRIPT
        val romanHits = tokens.count { it in romanUrduMarkers }
        return when {
            romanHits >= 2 || (tokens.size <= 3 && romanHits >= 1) -> DetectedLanguage.ROMAN_URDU
            romanHits == 1 && tokens.size > 4 -> DetectedLanguage.MIXED
            else -> DetectedLanguage.ENGLISH
        }
    }

    fun detectTone(low: String, tokens: List<String>): EmotionalTone = when {
        low.contains("urgent") || low.contains("jaldi") || low.contains("foran") || low.contains("asap") -> EmotionalTone.URGENT
        low.contains("error") || low.contains("broken") || low.contains("nahi chal") || low.contains("kharab") || low.contains("fail") || low.contains("bug") -> EmotionalTone.FRUSTRATED
        low.contains("awesome") || low.contains("great") || low.contains("shabash") || low.contains("zabardast") || low.contains("mubarak") || low.contains("kamal") -> EmotionalTone.CELEBRATORY
        low.contains("please") || low.contains("shukriya") || low.contains("thanks") || low.contains("pyari") || low.contains("dost") -> EmotionalTone.WARM
        low.contains("?") || low.contains("؟") || tokens.any { it in setOf("why", "how", "kyun", "kaise", "what", "kya") } -> EmotionalTone.CURIOUS
        else -> EmotionalTone.NEUTRAL
    }

    private fun detectProjects(low: String, knownProjects: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (p in projectWords) if (low.contains(p)) out.add(p)
        for (kp in knownProjects) {
            val clean = kp.trim()
            if (clean.length >= 3 && low.contains(clean.lowercase())) out.add(clean)
        }
        return out.toList()
    }

    fun detectImpliedTools(low: String): List<String> {
        val out = LinkedHashSet<String>()
        if (low.contains("battery") || low.contains("device status") || low.contains("ram") || low.contains("status")) out.add("device_status")
        if (low.contains("alarm")) out.add("set_alarm")
        if (low.contains("timer")) out.add("set_timer")
        if (low.contains("reminder") || low.contains("remind")) out.add("add_reminder")
        if (low.contains("expense") || low.contains("kharch")) out.add("expense_summary")
        if (low.contains("habit") || low.contains("aadat")) out.add("habits_summary")
        if (low.contains("volume") || low.contains("awaaz kam") || low.contains("awaaz tez")) out.add("set_volume")
        if (low.contains("torch") || low.contains("flashlight")) out.add("torch")
        if (low.contains("dnd") || low.contains("do not disturb")) out.add("toggle_dnd")
        if (low.contains("translate") || low.contains("tarjuma")) out.add("translate_text")
        if (low.contains("clipboard")) out.add("read_clipboard")
        if (low.contains("whatsapp")) out.add("whatsapp_message")
        if (low.contains("search ") || low.contains("google ") || low.contains("dhoondo")) out.add("web_search")
        if (low.contains("recall") || low.contains("maine kab") || low.contains("do you remember") || low.contains("yaad hai")) out.add("recall")
        if (low.contains("remember ") || low.contains("yaad rakho")) out.add("remember")
        if (low.contains("forget ") || low.contains("bhool jao")) out.add("forget")
        if (low.contains("website") || low.contains("html")) out.add("create_website")
        if (low.contains("open ") || low.contains("kholo")) out.add("open_app")
        if (low.contains("read screen") || low.contains("screen dekho")) out.add("read_screen")
        if (low.contains("call ")) out.add("call_contact")
        if (low.contains("sms")) out.add("sms_draft")
        if (low.contains("routine")) out.add("run_routine")
        if (low.contains("document") || low.contains("pdf")) out.add("ask_document")
        return out.toList()
    }
}
