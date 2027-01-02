package com.sara.assistant.brain2

import org.json.JSONArray
import org.json.JSONObject

/**
 * AIRA Brain 2.0 — Core data contracts for understanding, planning,
 * structured memory, tool execution, and orchestrator state.
 */
enum class AgentState(val label: String, val terminal: Boolean = false) {
    IDLE("Ready"),
    UNDERSTANDING("Understanding request"),
    THINKING("Thinking"),
    PLANNING("Planning steps"),
    WAITING_FOR_INFORMATION("Waiting for your answer"),
    WAITING_FOR_APPROVAL("Waiting for Sentinel approval"),
    EXECUTING("Executing tool"),
    VERIFYING("Verifying result"),
    COMPLETED("Completed", terminal = true),
    FAILED("Failed", terminal = true),
    PAUSED("Paused")
}

enum class IntentKind {
    CONVERSATION,
    QUESTION,
    TASK,
    MULTI_STEP_PROJECT,
    MEMORY_COMMAND,
    SETTINGS_OR_CONTROL,
    AMBIGUOUS,
    CLARIFICATION_REPLY
}

enum class DetectedLanguage {
    URDU_SCRIPT,
    ROMAN_URDU,
    ENGLISH,
    MIXED
}

enum class EmotionalTone {
    NEUTRAL,
    WARM,
    URGENT,
    FRUSTRATED,
    CURIOUS,
    CELEBRATORY
}

data class UnderstandingResult(
    val rawText: String,
    val normalizedText: String,
    val intent: IntentKind,
    val language: DetectedLanguage,
    val tone: EmotionalTone,
    val confidence: Double,
    val isFollowUp: Boolean,
    val needsClarification: Boolean,
    val clarificationQuestion: String = "",
    val projectReferences: List<String> = emptyList(),
    val impliedTools: List<String> = emptyList(),
    val wantsTaskExecution: Boolean = false
)

enum class TaskStepStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED,
    SKIPPED,
    PAUSED
}

data class PlanNode(
    val stepId: String,
    val index: Int,
    val title: String,
    val dependsOn: List<String> = emptyList(),
    val toolHint: String = "",
    val priority: Int = 2, // 1 = highest, 3 = normal
    var status: TaskStepStatus = TaskStepStatus.PENDING,
    var result: String = "",
    var error: String = "",
    var retryCount: Int = 0,
    val maxRetries: Int = 1,
    var startedAt: Long = 0L,
    var completedAt: Long = 0L
)

data class StructuredPlan(
    val taskId: String,
    val goal: String,
    val priority: Int = 2,
    val steps: MutableList<PlanNode> = mutableListOf(),
    var status: AgentState = AgentState.PLANNING,
    val createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis(),
    var summary: String = "",
    var error: String = ""
)

enum class MemoryCategory(val id: String, val label: String) {
    PERSONAL_FACT("fact", "Personal Fact"),
    PREFERENCE("preference", "Preference"),
    PROJECT_HISTORY("project", "Project History"),
    DECISION("decision", "Decision"),
    LESSON("lesson", "Lesson Learned"),
    CONVERSATION_SUMMARY("summary", "Conversation Summary"),
    ACTIVE_GOAL("goal", "Active Goal"),
    TEMP_CONTEXT("temp", "Temporary Context");

    companion object {
        fun fromId(raw: String?): MemoryCategory =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: PERSONAL_FACT
    }
}

enum class MemorySensitivity {
    PUBLIC,
    INTERNAL,
    SENSITIVE_BLOCKED
}

data class MemoryRecord(
    val id: String,
    val category: MemoryCategory,
    val text: String,
    val subjectKey: String = "",
    val source: String = "user",
    val sensitivity: MemorySensitivity = MemorySensitivity.INTERNAL,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val expiresAt: Long = 0L // 0 = permanent
) {
    fun isExpired(now: Long = System.currentTimeMillis()): Boolean =
        expiresAt > 0L && now >= expiresAt

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("cat", category.id)
        .put("text", text)
        .put("sub", subjectKey)
        .put("src", source)
        .put("sens", sensitivity.name)
        .put("cAt", createdAt)
        .put("uAt", updatedAt)
        .put("exp", expiresAt)

    companion object {
        fun fromJson(o: JSONObject): MemoryRecord = MemoryRecord(
            id = o.optString("id").ifBlank { "mem_${o.optLong("cAt", System.currentTimeMillis())}" },
            category = MemoryCategory.fromId(o.optString("cat")),
            text = o.optString("text"),
            subjectKey = o.optString("sub"),
            source = o.optString("src", "user"),
            sensitivity = try {
                MemorySensitivity.valueOf(o.optString("sens", MemorySensitivity.INTERNAL.name))
            } catch (_: Throwable) {
                MemorySensitivity.INTERNAL
            },
            createdAt = o.optLong("cAt"),
            updatedAt = o.optLong("uAt"),
            expiresAt = o.optLong("exp")
        )
    }
}

enum class ToolRisk(val label: String) {
    LOW("READ"),
    MEDIUM("WRITE"),
    HIGH("SENSITIVE")
}

data class ToolParam(
    val name: String,
    val type: String, // "STRING", "NUMBER", "INTEGER", "BOOLEAN"
    val required: Boolean = true,
    val description: String = ""
)

data class ToolSpec(
    val name: String,
    val description: String,
    val category: String,
    val risk: ToolRisk,
    val params: List<ToolParam> = emptyList(),
    val requiredPermission: String = "",
    val availableCheck: () -> Boolean = { true }
)

data class ToolResult(
    val toolName: String,
    val ok: Boolean,
    val output: String,
    val error: String = "",
    val verified: Boolean = false,
    val blocked: Boolean = false,
    val durationMs: Long = 0L
)

data class ReasoningTraceSummary(
    val goal: String,
    val intent: IntentKind,
    val language: DetectedLanguage,
    val actionsTaken: List<String>,
    val verifiedOutcomes: List<String>,
    val warnings: List<String> = emptyList()
) {
    fun toUserText(): String = buildString {
        if (verifiedOutcomes.isNotEmpty()) {
            append("Verified: ").append(verifiedOutcomes.joinToString(" • "))
        }
        if (warnings.isNotEmpty()) {
            if (isNotEmpty()) append('\n')
            append("Notes: ").append(warnings.joinToString(" • "))
        }
    }
}

data class OrchestratorSnapshot(
    val state: AgentState = AgentState.IDLE,
    val statusMessage: String = "Ready",
    val activeTaskId: String = "",
    val activeGoal: String = "",
    val completedSteps: Int = 0,
    val totalSteps: Int = 0,
    val lastTool: String = "",
    val lastError: String = "",
    val pendingQuestion: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

fun JSONArray.toStringList(): List<String> {
    val out = ArrayList<String>(length())
    for (i in 0 until length()) {
        val v = optString(i).trim()
        if (v.isNotEmpty()) out.add(v)
    }
    return out
}
