package com.sara.assistant.brain2

import android.content.Context
import com.sara.assistant.BlockAiVoice
import com.sara.assistant.Llm
import com.sara.assistant.Memory
import com.sara.assistant.Mind
import com.sara.assistant.Store
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AIRA Brain 2.0 — Unified Agent Orchestrator & State Machine.
 *
 * Coordinates:
 * Conversation → Understanding → Context → Reasoning → Planning →
 * [WAITING_FOR_INFORMATION | WAITING_FOR_APPROVAL] → Tool Execution →
 * Verification → Response Validation → Memory Update.
 *
 * Injectable gateways allow full deterministic JVM unit testing of state transitions,
 * multi-step tool calling, failures, interruptions, and memory updates.
 */
class AiraOrchestrator(
    private val llmGateway: LlmGateway,
    private val toolExecutor: ToolExecutor,
    private val memoryLookup: (String) -> List<MemoryRecord> = { emptyList() },
    private val memorySaver: (String, MemoryCategory) -> Unit = { _, _ -> },
    private val checkpointStore: CheckpointStore? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val maxSteps: Int = 8
) {
    interface CheckpointStore {
        fun save(plan: StructuredPlan)
        fun load(): StructuredPlan?
        fun clear()
    }

    interface LlmGateway {
        fun askJson(systemPrompt: String, userPrompt: String): String?
        fun lastError(): String = ""
    }

    interface ToolExecutor {
        fun validate(tool: String, args: JSONObject): String?
        fun execute(tool: String, args: JSONObject): ToolResult
    }

    data class OrchestrationResult(
        val state: AgentState,
        val answer: String,
        val understanding: UnderstandingResult,
        val plan: StructuredPlan?,
        val results: List<ToolResult>,
        val summary: ReasoningTraceSummary
    )

    @Volatile var snapshot: OrchestratorSnapshot = OrchestratorSnapshot()
        private set
    @Volatile var activePlan: StructuredPlan? = null
        private set
    @Volatile var listener: ((OrchestratorSnapshot) -> Unit)? = null
    @Volatile private var stopRequested = false
    @Volatile private var pauseRequested = false
    private val activeRun = AtomicBoolean(false)

    val isRunning: Boolean get() = activeRun.get()

    companion object {
        private val allowedTransitions = mapOf(
            AgentState.IDLE to setOf(AgentState.UNDERSTANDING, AgentState.PAUSED),
            AgentState.UNDERSTANDING to setOf(AgentState.THINKING, AgentState.PLANNING, AgentState.WAITING_FOR_INFORMATION, AgentState.FAILED, AgentState.PAUSED),
            AgentState.THINKING to setOf(AgentState.PLANNING, AgentState.EXECUTING, AgentState.WAITING_FOR_INFORMATION, AgentState.COMPLETED, AgentState.FAILED, AgentState.PAUSED),
            AgentState.PLANNING to setOf(AgentState.EXECUTING, AgentState.WAITING_FOR_APPROVAL, AgentState.WAITING_FOR_INFORMATION, AgentState.COMPLETED, AgentState.FAILED, AgentState.PAUSED),
            AgentState.WAITING_FOR_INFORMATION to setOf(AgentState.UNDERSTANDING, AgentState.PAUSED, AgentState.IDLE, AgentState.FAILED),
            AgentState.WAITING_FOR_APPROVAL to setOf(AgentState.EXECUTING, AgentState.PAUSED, AgentState.FAILED, AgentState.COMPLETED),
            AgentState.EXECUTING to setOf(AgentState.VERIFYING, AgentState.WAITING_FOR_APPROVAL, AgentState.PAUSED, AgentState.FAILED),
            AgentState.VERIFYING to setOf(AgentState.THINKING, AgentState.PLANNING, AgentState.EXECUTING, AgentState.COMPLETED, AgentState.FAILED, AgentState.PAUSED),
            AgentState.PAUSED to setOf(AgentState.UNDERSTANDING, AgentState.PLANNING, AgentState.EXECUTING, AgentState.IDLE, AgentState.FAILED),
            AgentState.COMPLETED to setOf(AgentState.IDLE, AgentState.UNDERSTANDING),
            AgentState.FAILED to setOf(AgentState.IDLE, AgentState.UNDERSTANDING)
        )

        fun canTransition(from: AgentState, to: AgentState): Boolean =
            from == to || allowedTransitions[from]?.contains(to) == true

        /** Global Android-wired orchestrator instance shared by Brain text mode and Agent UI. */
        fun createDefault(ctx: Context): AiraOrchestrator {
            val appCtx = ctx.applicationContext
            return AiraOrchestrator(
                llmGateway = object : LlmGateway {
                    override fun askJson(systemPrompt: String, userPrompt: String): String? =
                        Llm.ask(systemPrompt, listOf("user" to userPrompt), maxTokens = 1100, json = true)
                    override fun lastError(): String = Llm.lastError
                },
                toolExecutor = object : ToolExecutor {
                    override fun validate(tool: String, args: JSONObject): String? =
                        ToolRegistry.validate(tool, args)
                    override fun execute(tool: String, args: JSONObject): ToolResult =
                        ToolRegistry.execute(appCtx, tool, args)
                },
                memoryLookup = { q -> StructuredMemoryLayer.retrieve(q, 6) },
                memorySaver = { text, cat -> StructuredMemoryLayer.remember(text, cat) },
                checkpointStore = FileCheckpointStore(File(Store.dir(), "aira_checkpoint_v2.json"))
            )
        }
    }

    fun saveCheckpoint() {
        val p = activePlan ?: return
        try { checkpointStore?.save(p) } catch (_: Throwable) { }
    }

    fun loadCheckpoint(): StructuredPlan? = try { checkpointStore?.load() } catch (_: Throwable) { null }

    fun clearCheckpoint() {
        try { checkpointStore?.clear() } catch (_: Throwable) { }
    }

    fun hasResumableCheckpoint(): Boolean {
        val cp = loadCheckpoint() ?: return false
        return cp.status == AgentState.PAUSED || cp.steps.any { it.status == TaskStepStatus.PENDING || it.status == TaskStepStatus.PAUSED }
    }

    fun requestStop() {
        stopRequested = true
        pauseRequested = false
        activePlan?.let {
            PlanningEngine.cancel(it, "Stopped by user", clock())
            saveCheckpoint()
        }
        transition(AgentState.PAUSED, "Stopped by user")
    }

    fun requestPause() {
        pauseRequested = true
        activePlan?.let {
            PlanningEngine.pause(it, clock())
            saveCheckpoint()
        }
        transition(AgentState.PAUSED, "Paused by user")
    }

    fun resume() {
        pauseRequested = false
        activePlan?.let { PlanningEngine.resume(it, clock()) }
        transition(AgentState.PLANNING, "Resuming task")
    }

    private fun transition(next: AgentState, message: String, tool: String = snapshot.lastTool, error: String = "", question: String = "") {
        val target = if (canTransition(snapshot.state, next)) next else AgentState.FAILED
        val p = activePlan
        snapshot = OrchestratorSnapshot(
            state = target,
            statusMessage = message,
            activeTaskId = p?.taskId.orEmpty(),
            activeGoal = p?.goal.orEmpty(),
            completedSteps = p?.steps?.count { it.status == TaskStepStatus.COMPLETED } ?: 0,
            totalSteps = p?.steps?.size ?: 0,
            lastTool = tool,
            lastError = error,
            pendingQuestion = question,
            updatedAt = clock()
        )
        try { listener?.invoke(snapshot) } catch (_: Throwable) { }
    }

    fun runGoal(
        input: String,
        userName: String = "Usman",
        preferredLanguage: String = "Urdu",
        replyStyle: String = "Short",
        knownProjects: List<String> = emptyList(),
        activeMissionText: String = "",
        aiRulesText: String = "",
        toolSchemaText: String = "",
        selfAwarenessText: String = "",
        selfQueryAnswer: String = ""
    ): OrchestrationResult {
        if (!activeRun.compareAndSet(false, true)) {
            val busy = UnderstandingEngine.analyze(input)
            val msg = "Another AIRA task is already running (${snapshot.state.label}). Pause or stop it first."
            return OrchestrationResult(AgentState.PAUSED, msg, busy, activePlan, emptyList(),
                ReasoningTraceSummary(input, busy.intent, busy.language, emptyList(), emptyList(), listOf(msg)))
        }
        try {
        stopRequested = false
        pauseRequested = false
        val toolResults = ArrayList<ToolResult>()
        val actionsTaken = ArrayList<String>()
        val verifiedOutcomes = ArrayList<String>()
        val warnings = ArrayList<String>()

        // 1. UNDERSTANDING
        transition(AgentState.UNDERSTANDING, "Understanding your request…")
        val understanding = UnderstandingEngine.analyze(
            input = input,
            recentHistory = ContextEngine.recentLines(5),
            knownProjects = knownProjects,
            hasPendingQuestion = ContextEngine.unresolvedQuestion.isNotBlank()
        )
        if (understanding.projectReferences.isNotEmpty()) {
            ContextEngine.activeProject = understanding.projectReferences.first()
        }

        // Direct live self-awareness answer when user asks about AIRA's capabilities/permissions
        if (selfQueryAnswer.isNotBlank()) {
            ContextEngine.recordTurn("user", input)
            ContextEngine.recordTurn("assistant", selfQueryAnswer)
            transition(AgentState.COMPLETED, "Answered from live capabilities")
            val summary = ReasoningTraceSummary(input, IntentKind.QUESTION, understanding.language, listOf("self_awareness"), listOf("Live capability check"))
            return OrchestrationResult(AgentState.COMPLETED, selfQueryAnswer, understanding, null, emptyList(), summary)
        }

        // Genuine ambiguity → ask user before taking actions
        if (understanding.needsClarification) {
            ContextEngine.unresolvedQuestion = understanding.clarificationQuestion
            transition(AgentState.WAITING_FOR_INFORMATION, understanding.clarificationQuestion, question = understanding.clarificationQuestion)
            val summary = ReasoningTraceSummary(input, understanding.intent, understanding.language, emptyList(), emptyList(), listOf("Need clarification"))
            return OrchestrationResult(AgentState.WAITING_FOR_INFORMATION, understanding.clarificationQuestion, understanding, null, emptyList(), summary)
        }
        ContextEngine.unresolvedQuestion = ""
        ContextEngine.recordTurn("user", input)

        // 2. CONTEXT & MEMORY RETRIEVAL
        transition(AgentState.THINKING, "Gathering relevant context…")
        val relevantMemories = try { memoryLookup(input) } catch (_: Throwable) { emptyList() }
        val contextBlock = ContextEngine.buildCompactContext(
            userName = userName,
            preferredLanguage = preferredLanguage,
            replyStyle = replyStyle,
            query = input,
            retrievedMemories = relevantMemories,
            activeMissionText = activeMissionText,
            aiRulesText = aiRulesText,
            orchestratorState = AgentState.THINKING,
            selfAwarenessText = selfAwarenessText
        )

        // 3. PLANNING
        val plan = if (understanding.wantsTaskExecution) {
            transition(AgentState.PLANNING, "Creating execution plan…")
            if (understanding.intent == IntentKind.MULTI_STEP_PROJECT && understanding.impliedTools.size >= 2) {
                PlanningEngine.createMultiStep(input, understanding.impliedTools.map { "Execute $it" } + "Verify & report")
            } else {
                PlanningEngine.createSingleStep(input, understanding.impliedTools.firstOrNull().orEmpty())
            }
        } else null
        activePlan = plan
        saveCheckpoint()

        val systemPrompt = buildSystemPrompt(contextBlock, toolSchemaText)
        val scratch = ArrayList<String>()
        var repeatSig = ""
        var repeats = 0

        // 4. REASONING → EXECUTION → VERIFICATION LOOP
        for (step in 1..maxSteps) {
            if (stopRequested || pauseRequested) {
                val msg = if (stopRequested) "Task stopped before completion." else "Task paused by user."
                transition(AgentState.PAUSED, msg)
                val summary = ReasoningTraceSummary(input, understanding.intent, understanding.language, actionsTaken, verifiedOutcomes, listOf(msg))
                return OrchestrationResult(AgentState.PAUSED, msg, understanding, plan, toolResults, summary)
            }

            transition(AgentState.THINKING, "Reasoning (step $step/$maxSteps)…")
            val userPrompt = buildString {
                append("USER REQUEST: ").append(input).append('\n')
                append("INTENT: ").append(understanding.intent.name)
                    .append(" | LANGUAGE: ").append(understanding.language.name)
                    .append(" | TONE: ").append(understanding.tone.name).append('\n')
                if (plan != null) append("PLAN PROGRESS: ").append(PlanningEngine.progressText(plan)).append('\n')
                if (scratch.isNotEmpty()) {
                    append("TOOL RESULTS SO FAR:\n")
                    scratch.takeLast(6).forEach { append(it).append('\n') }
                }
                if (repeats >= 2) append("WARNING: Previous tool repeated without progress. Choose a different tool or finish honestly.\n")
                append("Return ONE valid JSON object (tool | ask | final):")
            }

            val raw = llmGateway.askJson(systemPrompt, userPrompt)
            if (raw == null) {
                val err = llmGateway.lastError().ifBlank { "Model unavailable or timed out" }
                plan?.let {
                    it.status = AgentState.FAILED
                    it.error = err
                }
                transition(AgentState.FAILED, "Reasoning failed: $err", error = err)
                val summary = ReasoningTraceSummary(input, understanding.intent, understanding.language, actionsTaken, verifiedOutcomes, listOf(err))
                return OrchestrationResult(AgentState.FAILED, "API error: $err", understanding, plan, toolResults, summary)
            }

            when (val decision = ResponseValidator.validateStepJson(raw)) {
                is ResponseValidator.StepDecision.Invalid -> {
                    warnings.add(decision.reason)
                    scratch.add("$step. INVALID_MODEL_OUTPUT: ${decision.reason}")
                }
                is ResponseValidator.StepDecision.AskUser -> {
                    ContextEngine.unresolvedQuestion = decision.question
                    transition(AgentState.WAITING_FOR_INFORMATION, decision.question, question = decision.question)
                    val summary = ReasoningTraceSummary(input, understanding.intent, understanding.language, actionsTaken, verifiedOutcomes, warnings)
                    return OrchestrationResult(AgentState.WAITING_FOR_INFORMATION, decision.question, understanding, plan, toolResults, summary)
                }
                is ResponseValidator.StepDecision.Final -> {
                    val safeAnswer = ResponseValidator.guardTruthfulness(decision.answer, toolResults)
                    plan?.let {
                        it.steps.filter { s -> s.status == TaskStepStatus.PENDING || s.status == TaskStepStatus.RUNNING }
                            .forEach { s -> s.status = if (toolResults.any { r -> !r.ok }) TaskStepStatus.SKIPPED else TaskStepStatus.COMPLETED }
                        it.status = if (toolResults.lastOrNull()?.ok == false) AgentState.FAILED else AgentState.COMPLETED
                        it.summary = safeAnswer.take(300)
                    }
                    val finalState = if (toolResults.lastOrNull()?.ok == false) AgentState.FAILED else AgentState.COMPLETED
                    ContextEngine.recordTurn("assistant", safeAnswer)
                    // Save compact summary into memory only on completed meaningful tasks
                    if (finalState == AgentState.COMPLETED && understanding.intent == IntentKind.MULTI_STEP_PROJECT) {
                        try { memorySaver("Completed goal: ${input.take(120)}", MemoryCategory.PROJECT_HISTORY) } catch (_: Throwable) { }
                    }
                    if (finalState == AgentState.COMPLETED) clearCheckpoint() else saveCheckpoint()
                    transition(finalState, if (finalState == AgentState.COMPLETED) "Completed" else "Finished with errors")
                    val summary = ReasoningTraceSummary(input, understanding.intent, understanding.language, actionsTaken, verifiedOutcomes, warnings)
                    return OrchestrationResult(finalState, safeAnswer, understanding, plan, toolResults, summary)
                }
                is ResponseValidator.StepDecision.CallTool -> {
                    val sig = "${decision.tool}:${decision.args}"
                    repeats = if (sig == repeatSig) repeats + 1 else 0
                    repeatSig = sig
                    if (repeats >= 3) {
                        val msg = "Repeated tool '${decision.tool}' stopped to avoid looping."
                        warnings.add(msg)
                        transition(AgentState.FAILED, msg, error = msg)
                        val summary = ReasoningTraceSummary(input, understanding.intent, understanding.language, actionsTaken, verifiedOutcomes, warnings)
                        return OrchestrationResult(AgentState.FAILED, msg, understanding, plan, toolResults, summary)
                    }

                    // Validate before execution
                    val validationErr = toolExecutor.validate(decision.tool, decision.args)
                    if (validationErr != null) {
                        val fail = ToolResult(decision.tool, ok = false, output = "", error = validationErr)
                        toolResults.add(fail)
                        warnings.add(validationErr)
                        scratch.add("$step. VALIDATION_ERROR(${decision.tool}): $validationErr")
                        continue
                    }

                    // Track plan node
                    val node = plan?.let { PlanningEngine.nextReadyStep(it) }
                    if (plan != null && node != null) PlanningEngine.markRunning(plan, node.stepId, clock())

                    transition(AgentState.EXECUTING, "Running ${decision.tool}…", tool = decision.tool)
                    val res = try {
                        toolExecutor.execute(decision.tool, decision.args)
                    } catch (e: Throwable) {
                        ToolResult(decision.tool, ok = false, output = "", error = e.message ?: "Tool exception")
                    }
                    toolResults.add(res)
                    actionsTaken.add(decision.tool)

                    transition(AgentState.VERIFYING, "Verifying ${decision.tool}…", tool = decision.tool)
                    if (res.ok && res.verified) {
                        verifiedOutcomes.add("${decision.tool} OK")
                        if (plan != null && node != null) PlanningEngine.markCompleted(plan, node.stepId, res.output, clock())
                    } else {
                        warnings.add("${decision.tool}: ${res.error.ifBlank { res.output }.take(100)}")
                        if (plan != null && node != null) PlanningEngine.markFailed(plan, node.stepId, res.error.ifBlank { res.output }, clock())
                    }
                    saveCheckpoint()
                    scratch.add("$step. TOOL ${decision.tool}(${decision.args}) => ok=${res.ok}, blocked=${res.blocked}, output=${res.output.take(400)}, err=${res.error.take(200)}")
                }
            }
        }

        val finalMsg = if (verifiedOutcomes.isNotEmpty()) {
            "Reached step limit ($maxSteps). Verified: ${verifiedOutcomes.joinToString(", ")}"
        } else {
            "Reached step limit ($maxSteps) without completing the request."
        }
        saveCheckpoint()
        transition(AgentState.COMPLETED, "Step limit reached")
        val summary = ReasoningTraceSummary(input, understanding.intent, understanding.language, actionsTaken, verifiedOutcomes, warnings)
        return OrchestrationResult(AgentState.COMPLETED, finalMsg, understanding, plan, toolResults, summary)
        } finally {
            activeRun.set(false)
        }
    }

    private fun buildSystemPrompt(contextBlock: String, toolSchemaText: String): String = """$contextBlock

REASONING & OUTPUT PROTOCOL (JSON ONLY, NO HIDDEN CHAIN-OF-THOUGHT):
- Call a tool: {"type":"tool","thought":"short purpose","tool":"<name>","args":{...}}
- Ask user when truly required: {"type":"ask","question":"short clear question"}
- Finish honestly: {"type":"final","answer":"concise helpful response with actual verified outcome"}

RULES:
- Never claim a tool worked unless its output confirms ok=true.
- If a tool is blocked by Sentinel or fails, explain truthfully.
- Only ask a follow-up question when essential info is genuinely missing.

TOOLS:
$toolSchemaText"""
}

/** Process-wide shared orchestrator coordinator for Android UI + Brain text chat. */
object AiraBrain2 {
    @Volatile private var instance: AiraOrchestrator? = null
    @Volatile var lastResult: AiraOrchestrator.OrchestrationResult? = null
    @Volatile var uiListener: ((OrchestratorSnapshot) -> Unit)? = null

    fun get(ctx: Context): AiraOrchestrator {
        val existing = instance
        if (existing != null) return existing
        val created = AiraOrchestrator.createDefault(ctx)
        created.listener = { snap -> uiListener?.invoke(snap) }
        instance = created
        return created
    }

    fun snapshot(): OrchestratorSnapshot = instance?.snapshot ?: OrchestratorSnapshot()

    fun runAsync(
        ctx: Context,
        input: String,
        onComplete: (AiraOrchestrator.OrchestrationResult) -> Unit
    ) {
        val app = ctx.applicationContext
        val orch = get(app)
        Thread {
            val selfAns = if (isSelfAwarenessQuery(input)) {
                try { AiraSelfAwareness.answerLive(app, input) } catch (_: Throwable) { "" }
            } else ""
            val res = orch.runGoal(
                input = input,
                userName = Store.s("user", "Usman"),
                preferredLanguage = Store.s("lang", "Urdu"),
                replyStyle = Store.s("style", "Short"),
                knownProjects = try { Mind.projects().mapNotNull { it.optString("name").takeIf { n -> n.isNotBlank() } } } catch (_: Throwable) { emptyList() },
                activeMissionText = try { Mind.activeMission()?.let { Mind.missionStatus() }.orEmpty() } catch (_: Throwable) { "" },
                aiRulesText = BlockAiVoice.rulesPrompt(),
                toolSchemaText = ToolRegistry.promptSummary(),
                selfAwarenessText = try { AiraSelfAwareness.compactSummary(app) } catch (_: Throwable) { "" },
                selfQueryAnswer = selfAns
            )
            lastResult = res
            Memory.journal("aira2", "${res.state.name}: ${input.take(80)}")
            onComplete(res)
        }.start()
    }

    fun isSelfAwarenessQuery(raw: String): Boolean {
        val low = raw.lowercase()
        val phrases = listOf(
            "kya kya salahiyat", "کیا کیا صلاحیتیں", "poora phone", "پورا فون", "پورے فون",
            "accessibility", "kon se function band", "کون سے فنکشن", "اس وقت بند",
            "تصدیق کیسے", "how do you verify", "what can you do", "is waqt kya kar sakti",
            "اس وقت تم کیا کر سکتی"
        )
        return phrases.any { low.contains(it) }
    }

    fun hasResumableCheckpoint(ctx: Context): Boolean = get(ctx).hasResumableCheckpoint()

    fun resumeCheckpointAsync(ctx: Context, onComplete: (AiraOrchestrator.OrchestrationResult) -> Unit): Boolean {
        val cp = get(ctx).loadCheckpoint() ?: return false
        if (cp.goal.isBlank()) return false
        get(ctx).resume()
        runAsync(ctx, "Resume unfinished goal from checkpoint: ${cp.goal} (${PlanningEngine.progressText(cp)})", onComplete)
        return true
    }

    fun clearCheckpoint(ctx: Context) {
        get(ctx).clearCheckpoint()
    }
}

/** Lightweight file-backed checkpoint persistence using existing PlanningEngine JSON codec. */
class FileCheckpointStore(private val file: File) : AiraOrchestrator.CheckpointStore {
    @Synchronized override fun save(plan: StructuredPlan) {
        try {
            file.parentFile?.mkdirs()
            file.writeText(PlanningEngine.toJson(plan).toString())
        } catch (_: Throwable) { }
    }

    @Synchronized override fun load(): StructuredPlan? = try {
        if (!file.exists()) null
        else PlanningEngine.fromJson(JSONObject(file.readText()))
    } catch (_: Throwable) {
        null
    }

    @Synchronized override fun clear() {
        try { if (file.exists()) file.delete() } catch (_: Throwable) { }
    }
}
