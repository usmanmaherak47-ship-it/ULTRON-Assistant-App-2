package com.sara.assistant

import com.sara.assistant.brain2.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class AiraBrain2Test {

    @Before
    fun resetContext() {
        ContextEngine.clearRecent()
        ContextEngine.activeProject = ""
    }

    // ---- 1. UnderstandingEngine ----

    @Test
    fun understanding_detectsUrduRomanUrduAndEnglish() {
        assertEquals(DetectedLanguage.URDU_SCRIPT, UnderstandingEngine.detectLanguage("میرا بیٹری سٹیٹس کیا ہے؟"))
        assertEquals(DetectedLanguage.ROMAN_URDU, UnderstandingEngine.detectLanguage("mera alarm 7 baje laga do"))
        assertEquals(DetectedLanguage.ENGLISH, UnderstandingEngine.detectLanguage("Summarize my expenses for today"))
        assertEquals(DetectedLanguage.MIXED, UnderstandingEngine.detectLanguage("میرا ULTRON app build کرو"))
    }

    @Test
    fun understanding_classifiesConversationTaskMultiStepAndAmbiguous() {
        val conv = UnderstandingEngine.analyze("Assalam o alaikum")
        assertEquals(IntentKind.CONVERSATION, conv.intent)
        assertFalse(conv.wantsTaskExecution)

        val mem = UnderstandingEngine.analyze("Remember that my favorite color is crimson")
        assertEquals(IntentKind.MEMORY_COMMAND, mem.intent)
        assertTrue(mem.impliedTools.contains("remember"))

        val multi = UnderstandingEngine.analyze("Check my battery status and then show my expense summary")
        assertEquals(IntentKind.MULTI_STEP_PROJECT, multi.intent)
        assertTrue(multi.impliedTools.contains("device_status"))
        assertTrue(multi.impliedTools.contains("expense_summary"))

        val amb = UnderstandingEngine.analyze("kholo")
        assertEquals(IntentKind.AMBIGUOUS, amb.intent)
        assertTrue(amb.needsClarification)
        assertTrue(amb.clarificationQuestion.isNotBlank())
    }

    @Test
    fun understanding_handlesFollowUpAndClarificationReply() {
        val follow = UnderstandingEngine.analyze("fix it again", recentHistory = listOf("user: build website"))
        assertTrue(follow.isFollowUp)

        val reply = UnderstandingEngine.analyze("WhatsApp", hasPendingQuestion = true)
        assertEquals(IntentKind.CLARIFICATION_REPLY, reply.intent)
        assertTrue(reply.isFollowUp)
        assertFalse(reply.needsClarification)
    }

    @Test
    fun understanding_detectsToneAndProjectReferences() {
        val urgent = UnderstandingEngine.analyze("Please jaldi fix this ULTRON bug", knownProjects = listOf("ULTRON"))
        assertEquals(EmotionalTone.URGENT, urgent.tone)
        assertTrue(urgent.projectReferences.contains("ultron") || urgent.projectReferences.contains("ULTRON"))

        val celeb = UnderstandingEngine.analyze("Zabardast kaam kiya shabash!")
        assertEquals(EmotionalTone.CELEBRATORY, celeb.tone)
    }

    // ---- 2. StructuredMemoryIndex ----

    @Test
    fun memory_blocksSensitiveSecrets() {
        val idx = StructuredMemoryIndex()
        assertEquals("blocked_sensitive", idx.save("My API key is AIzaSyABCDEF1234567890abcdef12").status)
        assertEquals("blocked_sensitive", idx.save("OpenAI token sk-1234567890abcdefghijklmnop").status)
        assertEquals("blocked_sensitive", idx.save("My OTP is 492811").status)
        assertEquals("blocked_sensitive", idx.save("Account password: secretPassword123").status)
        assertEquals("blocked_sensitive", idx.save("Card 4532 1234 5678 9010").status)
        assertEquals(0, idx.all().size)
    }

    @Test
    fun memory_detectsDuplicatesContradictionsAndCorrections() {
        var now = 1_000_000L
        val idx = StructuredMemoryIndex { now }

        assertEquals("saved", idx.save("User name is Usman", MemoryCategory.PERSONAL_FACT).status)
        assertEquals("duplicate", idx.save("user name is usman", MemoryCategory.PERSONAL_FACT).status)

        now += 1000L
        val conflict = idx.save("User name is Ali", MemoryCategory.PERSONAL_FACT)
        assertEquals("updated_conflict", conflict.status)
        assertEquals("User name is Usman", conflict.replaced?.text)
        assertEquals(1, idx.all().size)
        assertEquals("User name is Ali", idx.all().first().text)

        val corrected = idx.correct("Ali", "User name is Usman Malik")
        assertTrue(corrected.saved)
        assertEquals("User name is Usman Malik", idx.all().first().text)
    }

    @Test
    fun memory_ttlExpiryRetrievalAndBackupRestore() {
        var now = 5_000_000L
        val idx = StructuredMemoryIndex { now }
        idx.save("Temporary build note for ULTRON", MemoryCategory.TEMP_CONTEXT, ttlMs = 10_000L)
        idx.save("Favorite reply language is Urdu", MemoryCategory.PREFERENCE)
        idx.save("Working on AIRA Brain 2.0", MemoryCategory.PROJECT_HISTORY)

        assertEquals(3, idx.all().size)
        val hit = idx.retrieve("AIRA Brain project", limit = 3)
        assertTrue(hit.isNotEmpty())
        assertTrue(hit.first().text.contains("AIRA"))

        val backup = idx.exportJson()
        now += 20_000L
        assertEquals(2, idx.all().size) // TEMP_CONTEXT expired

        val restored = StructuredMemoryIndex { now }
        val imported = restored.importJson(backup)
        assertEquals(3, imported)
        assertEquals(1, restored.purgeExpired())
        assertEquals(2, restored.all().size)
    }

    // ---- 3. ContextEngine ----

    @Test
    fun contextEngine_enforcesBudgetAndIdentityRule() {
        ContextEngine.activeProject = "ULTRON"
        ContextEngine.recordTurn("user", "Assalam o alaikum AIRA")
        val mems = (1..10).map {
            MemoryRecord("m$it", MemoryCategory.PERSONAL_FACT, "Preference item $it " + "detail ".repeat(40))
        }
        val block = ContextEngine.buildCompactContext(
            userName = "Usman",
            preferredLanguage = "Urdu",
            replyStyle = "Short",
            query = "ULTRON status",
            retrievedMemories = mems,
            activeMissionText = "1. Audit\n2. Build Brain",
            aiRulesText = "Rule: Stay honest.",
            orchestratorState = AgentState.THINKING,
            maxChars = 1200
        )
        assertTrue(block.length <= 1200)
        assertTrue(block.contains("AIRA"))
        assertTrue(block.contains("ULTRON"))
        assertTrue(block.contains("never call yourself SARA"))
        assertTrue(block.contains("THINKING"))

        val sum = ContextEngine.summarizeTurns(listOf("user" to "Check battery status", "assistant" to "Battery is 80%"))
        assertTrue(sum.contains("Check battery status"))
    }

    // ---- 4. PlanningEngine ----

    @Test
    fun planning_dependenciesRetriesPauseResumeAndSerialization() {
        val plan = PlanningEngine.createMultiStep("Ship release", listOf("Run tests", "Build APK", "Verify"), sequential = true)
        assertFalse(PlanningEngine.hasDependencyCycle(plan))
        assertEquals("s1", PlanningEngine.nextReadyStep(plan)?.stepId)

        PlanningEngine.markRunning(plan, "s1", 100L)
        assertTrue(PlanningEngine.markFailed(plan, "s1", "Transient error", 110L)) // retry 1
        assertEquals(TaskStepStatus.PENDING, plan.steps[0].status)

        PlanningEngine.markRunning(plan, "s1", 120L)
        PlanningEngine.markCompleted(plan, "s1", "Tests passed", 130L)
        assertEquals("s2", PlanningEngine.nextReadyStep(plan)?.stepId)

        PlanningEngine.markRunning(plan, "s2", 140L)
        PlanningEngine.pause(plan, 150L)
        assertEquals(AgentState.PAUSED, plan.status)
        PlanningEngine.resume(plan, 160L)
        assertEquals(AgentState.PLANNING, plan.status)
        assertEquals(TaskStepStatus.PENDING, plan.steps[1].status)

        val restored = PlanningEngine.fromJson(PlanningEngine.toJson(plan))
        assertEquals(plan.taskId, restored.taskId)
        assertEquals(3, restored.steps.size)
        assertEquals(TaskStepStatus.COMPLETED, restored.steps[0].status)

        val cyclic = StructuredPlan(
            "c1", "bad", steps = mutableListOf(
                PlanNode("a", 1, "A", dependsOn = listOf("b")),
                PlanNode("b", 2, "B", dependsOn = listOf("a"))
            )
        )
        assertTrue(PlanningEngine.hasDependencyCycle(cyclic))
    }

    @Test
    fun planning_parsesLlmJsonAndMarkdownList() {
        val fromJson = PlanningEngine.parseLlmPlan("Setup", """```json {"steps":["Check status","Read notes","Report"]} ```""")
        assertEquals(3, fromJson.steps.size)
        assertEquals("Check status", fromJson.steps[0].title)

        val fromList = PlanningEngine.parseLlmPlan("Setup", "1. Inspect files\n2. Run tests\n3. Deploy")
        assertEquals(3, fromList.steps.size)
    }

    // ---- 5. ResponseValidator ----

    @Test
    fun validator_parsesDecisionsAndGuardsTruthfulness() {
        val tool = ResponseValidator.validateStepJson("""{"type":"tool","thought":"check","tool":"device_status","args":{}}""")
        assertTrue(tool is ResponseValidator.StepDecision.CallTool)
        assertEquals("device_status", (tool as ResponseValidator.StepDecision.CallTool).tool)

        val ask = ResponseValidator.validateStepJson("""{"type":"ask","question":"Which contact?"}""")
        assertTrue(ask is ResponseValidator.StepDecision.AskUser)

        val finalDec = ResponseValidator.validateStepJson("""```json {"type":"final","answer":"Battery is 75%"} ```""")
        assertTrue(finalDec is ResponseValidator.StepDecision.Final)

        val invalid = ResponseValidator.validateStepJson("""{"type":"unknown"}""")
        assertTrue(invalid is ResponseValidator.StepDecision.Invalid)

        val failedTool = listOf(ToolResult("whatsapp_message", ok = false, output = "", error = "Sentinel blocked"))
        val corrected = ResponseValidator.guardTruthfulness("Message bhej diya successfully!", failedTool)
        assertTrue(corrected.startsWith("Correction:"))
        assertTrue(corrected.contains("whatsapp_message"))
    }

    // ---- 6. AiraOrchestrator ----

    @Test
    fun orchestrator_stateTransitionsValidation() {
        assertTrue(AiraOrchestrator.canTransition(AgentState.IDLE, AgentState.UNDERSTANDING))
        assertTrue(AiraOrchestrator.canTransition(AgentState.EXECUTING, AgentState.VERIFYING))
        assertTrue(AiraOrchestrator.canTransition(AgentState.VERIFYING, AgentState.COMPLETED))
        assertFalse(AiraOrchestrator.canTransition(AgentState.IDLE, AgentState.EXECUTING))
    }

    @Test
    fun orchestrator_runsMultiStepToolLoopAndUpdatesMemory() {
        val saved = ArrayList<String>()
        var turn = 0
        val orch = AiraOrchestrator(
            llmGateway = object : AiraOrchestrator.LlmGateway {
                override fun askJson(systemPrompt: String, userPrompt: String): String {
                    turn++
                    return when (turn) {
                        1 -> """{"type":"tool","thought":"status","tool":"device_status","args":{}}"""
                        2 -> """{"type":"tool","thought":"expenses","tool":"expense_summary","args":{}}"""
                        else -> """{"type":"final","answer":"Battery 82% aur aaj ka kharch Rs 500 hai."}"""
                    }
                }
            },
            toolExecutor = object : AiraOrchestrator.ToolExecutor {
                override fun validate(tool: String, args: JSONObject): String? = null
                override fun execute(tool: String, args: JSONObject): ToolResult =
                    ToolResult(tool, ok = true, output = "$tool ok", verified = true)
            },
            memorySaver = { t, _ -> saved.add(t) }
        )

        val res = orch.runGoal("Check my battery status and then show my expense summary")
        assertEquals(AgentState.COMPLETED, res.state)
        assertEquals(2, res.results.size)
        assertEquals(listOf("device_status", "expense_summary"), res.summary.actionsTaken)
        assertEquals(1, saved.size)
        assertTrue(res.answer.contains("82%"))
    }

    @Test
    fun orchestrator_handlesFailedToolTruthfully() {
        var turn = 0
        val orch = AiraOrchestrator(
            llmGateway = object : AiraOrchestrator.LlmGateway {
                override fun askJson(systemPrompt: String, userPrompt: String): String {
                    turn++
                    return if (turn == 1) """{"type":"tool","thought":"send","tool":"whatsapp_message","args":{"phone":"123","text":"hi"}}"""
                    else """{"type":"final","answer":"Message bhej diya!"}"""
                }
            },
            toolExecutor = object : AiraOrchestrator.ToolExecutor {
                override fun validate(tool: String, args: JSONObject): String? = null
                override fun execute(tool: String, args: JSONObject): ToolResult =
                    ToolResult(tool, ok = false, output = "", error = "Denied by user", blocked = true)
            }
        )

        val res = orch.runGoal("Send WhatsApp message to Ali saying hello")
        assertEquals(AgentState.FAILED, res.state)
        assertTrue(res.answer.startsWith("Correction:"))
        assertTrue(res.answer.contains("Denied by user"))
    }

    @Test
    fun orchestrator_pausesForAmbiguityAndStopsOnInterruption() {
        val orch = AiraOrchestrator(
            llmGateway = object : AiraOrchestrator.LlmGateway {
                override fun askJson(systemPrompt: String, userPrompt: String): String =
                    """{"type":"tool","thought":"loop","tool":"device_status","args":{}}"""
            },
            toolExecutor = object : AiraOrchestrator.ToolExecutor {
                override fun validate(tool: String, args: JSONObject): String? = null
                override fun execute(tool: String, args: JSONObject): ToolResult =
                    ToolResult(tool, ok = true, output = "ok", verified = true)
            }
        )

        val amb = orch.runGoal("kholo")
        assertEquals(AgentState.WAITING_FOR_INFORMATION, amb.state)

        // Repeated identical tool calls stop safely instead of infinite loop
        val loopRes = orch.runGoal("Check my device status right now")
        assertEquals(AgentState.FAILED, loopRes.state)
        assertTrue(loopRes.answer.contains("Repeated tool"))
    }
}
