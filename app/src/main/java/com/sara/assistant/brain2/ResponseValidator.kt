package com.sara.assistant.brain2

import org.json.JSONObject

/**
 * Validates model outputs before AIRA acts on them or presents them to the user.
 * Prevents malformed JSON crashes, unknown tool calls, and hallucinated success claims.
 */
object ResponseValidator {

    sealed class StepDecision {
        data class CallTool(val thought: String, val tool: String, val args: JSONObject) : StepDecision()
        data class Final(val answer: String) : StepDecision()
        data class AskUser(val question: String) : StepDecision()
        data class Invalid(val reason: String) : StepDecision()
    }

    private val successClaimWords = listOf(
        "ho gaya", "kar diya", "bhej diya", "saved successfully", "completed successfully",
        "done!", "i have sent", "i opened", "alarm is set", "deleted successfully"
    )

    fun validateStepJson(raw: String?): StepDecision {
        val cleaned = raw.orEmpty().trim()
        if (cleaned.isEmpty()) return StepDecision.Invalid("Empty model response")
        var s = cleaned
        if (s.startsWith("```")) {
            s = s.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        }
        val a = s.indexOf('{')
        val b = s.lastIndexOf('}')
        if (a < 0 || b <= a) {
            return StepDecision.Final(cleaned.take(1500))
        }
        return try {
            val j = JSONObject(s.substring(a, b + 1))
            val type = j.optString("type").trim().lowercase()
            val tool = j.optString("tool").trim().ifEmpty { j.optString("action").trim() }

            when {
                type == "ask" || type == "clarify" || (j.has("question") && tool.isEmpty() && !j.has("answer")) -> {
                    val q = j.optString("question").ifBlank { j.optString("message") }.trim()
                    if (q.isEmpty()) StepDecision.Invalid("Missing clarification question")
                    else StepDecision.AskUser(q.take(400))
                }
                type == "tool" || (tool.isNotEmpty() && tool != "final" && tool != "done") -> {
                    if (tool.isEmpty()) return StepDecision.Invalid("Tool decision missing tool name")
                    val args = j.optJSONObject("args") ?: JSONObject()
                    val thought = j.optString("thought").trim().take(120)
                    StepDecision.CallTool(thought, tool, args)
                }
                type == "final" || j.has("answer") || j.has("reply") || j.has("summary") -> {
                    val ans = j.optString("answer").ifBlank { j.optString("reply") }.ifBlank { j.optString("summary") }.trim()
                    if (ans.isEmpty()) StepDecision.Invalid("Final decision missing answer text")
                    else StepDecision.Final(ans.take(1800))
                }
                else -> StepDecision.Invalid("Unrecognized JSON shape")
            }
        } catch (e: Throwable) {
            StepDecision.Invalid("Malformed JSON: ${e.message ?: "parse error"}")
        }
    }

    /**
     * Guards against hallucinated success claims when a tool actually failed or was blocked.
     * Returns a corrected truthful response if a false claim is detected.
     */
    fun guardTruthfulness(answer: String, lastResults: List<ToolResult>): String {
        if (lastResults.isEmpty()) return answer
        val latest = lastResults.last()
        if (latest.ok) return answer
        val low = answer.lowercase()
        val falseClaim = successClaimWords.any { low.contains(it) }
        return if (falseClaim) {
            val why = latest.error.ifBlank { latest.output }.take(180)
            "Correction: '${latest.toolName}' poora nahi hua tha ($why). Is liye maine ise mukammal mark nahi kiya."
        } else {
            answer
        }
    }
}
