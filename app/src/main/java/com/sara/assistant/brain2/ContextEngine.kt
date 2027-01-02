package com.sara.assistant.brain2

/**
 * Budgeted Context Engine for AIRA Brain 2.0.
 * Assembles compact, relevant context (identity, active project, retrieved memories,
 * recent turns, active plan, unresolved question, AI rules) without dumping unlimited history.
 */
object ContextEngine {

    private const val DEFAULT_MAX_CHARS = 3200
    private val recentTurns = ArrayDeque<Pair<String, String>>()
    @Volatile var activeProject: String = ""
    @Volatile var unresolvedQuestion: String = ""

    @Synchronized fun recordTurn(role: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        recentTurns.addLast(role to clean.take(280))
        while (recentTurns.size > 10) recentTurns.removeFirst()
    }

    @Synchronized fun recentLines(limit: Int = 6): List<String> =
        recentTurns.toList().takeLast(limit).map { (r, t) -> "$r: $t" }

    @Synchronized fun clearRecent() {
        recentTurns.clear()
        unresolvedQuestion = ""
    }

    /** Pure compact identity + awareness block shared by both text reasoning and Gemini Live voice. */
    fun buildCompactContext(
        userName: String,
        preferredLanguage: String,
        replyStyle: String,
        @Suppress("UNUSED_PARAMETER") query: String,
        retrievedMemories: List<MemoryRecord>,
        activeMissionText: String = "",
        aiRulesText: String = "",
        orchestratorState: AgentState = AgentState.IDLE,
        selfAwarenessText: String = "",
        maxChars: Int = DEFAULT_MAX_CHARS
    ): String {
        val sb = StringBuilder()
        sb.append("IDENTITY: You are AIRA, the permanent AI intelligence inside ULTRON (user-facing name is always ULTRON/AIRA; never call yourself SARA).\n")
        sb.append("USER: ").append(userName.ifBlank { "Usman" })
            .append(" | Language: ").append(preferredLanguage.ifBlank { "Urdu" })
            .append(" | Style: ").append(replyStyle.ifBlank { "Short" })
            .append(" | State: ").append(orchestratorState.name).append('\n')
        sb.append("HONESTY: Never claim human consciousness, never invent memories, and never claim an action succeeded unless tool output confirmed it.\n")
        sb.append("KNOWLEDGE: ULTRON modules include Dashboard, AI & Voice, Workspace (Documents/Browser/Code Studio/Termux), Personalization, Device & Security (Sentinel), Workflow & Studio, and Settings.\n")
        if (selfAwarenessText.isNotBlank()) {
            sb.append(selfAwarenessText.trim().take(420)).append('\n')
        }

        if (activeProject.isNotBlank()) {
            sb.append("ACTIVE PROJECT: ").append(activeProject).append('\n')
        }
        if (unresolvedQuestion.isNotBlank()) {
            sb.append("UNRESOLVED QUESTION: ").append(unresolvedQuestion).append('\n')
        }
        if (retrievedMemories.isNotEmpty()) {
            sb.append("RELEVANT MEMORY:\n")
            for (m in retrievedMemories.take(6)) {
                val line = "- [${m.category.label}] ${m.text.take(150)}\n"
                if (sb.length + line.length > maxChars - 500) break
                sb.append(line)
            }
        }
        if (activeMissionText.isNotBlank()) {
            val part = "ACTIVE MISSION:\n${activeMissionText.take(450)}\n"
            if (sb.length + part.length < maxChars - 250) sb.append(part)
        }
        val recent = recentLines(4)
        if (recent.isNotEmpty()) {
            val part = "RECENT TURNS:\n${recent.joinToString("\n") { it.take(140) }}\n"
            if (sb.length + part.length < maxChars - 180) sb.append(part)
        }
        if (aiRulesText.isNotBlank() && sb.length + aiRulesText.length < maxChars) {
            sb.append(aiRulesText.trim()).append('\n')
        }
        return sb.toString().trim().take(maxChars)
    }

    /** Pure summarizer for storing compact conversation summaries instead of raw transcripts. */
    fun summarizeTurns(turns: List<Pair<String, String>>, maxLen: Int = 360): String {
        val userTurns = turns.filter { it.first.equals("user", true) || it.first == "u" }
            .map { it.second.trim().replace(Regex("\\s+"), " ") }
            .filter { it.length >= 4 }
        if (userTurns.isEmpty()) return ""
        val joined = userTurns.takeLast(5).joinToString(" | ") { it.take(70) }
        return ("User discussed: $joined").take(maxLen)
    }
}
