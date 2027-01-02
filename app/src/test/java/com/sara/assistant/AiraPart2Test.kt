package com.sara.assistant

import com.sara.assistant.brain2.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AiraPart2Test {

    // ---- 1. Capabilities & Self-Awareness ----

    @Test
    fun capabilities_reflectPermissionsAvailabilityAndFailuresTruthfully() {
        val reg = CapabilityRegistry()
        val limitedPerms = PermissionSnapshot(
            recordAudio = true,
            camera = false,
            readContacts = false,
            accessibilityConnected = false,
            notificationListenerConnected = false,
            termuxPermitted = false,
            privacyLocked = false
        )
        val caps = reg.evaluateAll(
            perms = limitedPerms,
            hasLlmKey = true,
            hasGeminiKey = true,
            memoryEnabled = true,
            networkOnline = true
        )
        val acc = caps.first { it.id == "phone_accessibility" }
        assertEquals(CapabilityState.PERMISSION_REQUIRED, acc.state)

        val mem = caps.first { it.id == "structured_memory" }
        assertEquals(CapabilityState.AVAILABLE, mem.state)

        // Repeated failures flip capability into FAILED state
        reg.recordExecution("web_browser", false, "Timeout")
        reg.recordExecution("web_browser", false, "Timeout")
        reg.recordExecution("web_browser", false, "Timeout")
        val capsAfterFail = reg.evaluateAll(limitedPerms, true, true, true, true)
        assertEquals(CapabilityState.FAILED, capsAfterFail.first { it.id == "web_browser" }.state)

        // One success recovers it
        reg.recordExecution("web_browser", true)
        val capsRecovered = reg.evaluateAll(limitedPerms, true, true, true, true)
        assertEquals(CapabilityState.AVAILABLE, capsRecovered.first { it.id == "web_browser" }.state)
    }

    @Test
    fun capabilities_answerSelfQueriesFromLiveState() {
        val reg = CapabilityRegistry()
        val permsOff = PermissionSnapshot(accessibilityConnected = false, privacyLocked = false)
        val capsOff = reg.evaluateAll(permsOff, true, true, true, true)
        val accAnsOff = reg.answerSelfQuery("کیا تم Accessibility استعمال کر سکتی ہو؟", capsOff, permsOff)
        assertTrue(accAnsOff.contains("OFF"))

        val fullPhone = reg.answerSelfQuery("کیا تم میرا پورا فون کنٹرول کر سکتی ہو؟", capsOff, permsOff)
        assertTrue(fullPhone.contains("limits"))

        val permsOn = PermissionSnapshot(accessibilityConnected = true, privacyLocked = false)
        val capsOn = reg.evaluateAll(permsOn, true, true, true, true)
        val accAnsOn = reg.answerSelfQuery("Accessibility?", capsOn, permsOn)
        assertTrue(accAnsOn.contains("ACTIVE"))

        val verifyAns = reg.answerSelfQuery("تم اپنے کام کی تصدیق کیسے کرتی ہو؟", capsOn, permsOn)
        assertTrue(verifyAns.contains("ResponseValidator"))
    }

    @Test
    fun toolRegistry_rejectsDuplicatesAndIncludesPart2Tools() {
        val origCount = ToolRegistry.all().size
        assertTrue(origCount >= 68) // 44 original + 24 PART 02 mapped tools
        val dup = ToolRegistry.registerIfAbsent(ToolSpec("device_info", "dup", "device", ToolRisk.LOW))
        assertFalse(dup)
        assertEquals(origCount, ToolRegistry.all().size)
        assertNotNull(ToolRegistry.get("aira_system_report"))
        assertNotNull(ToolRegistry.get("screen_inspect"))
        assertNotNull(ToolRegistry.get("agent_task_resume"))
    }

    // ---- 2. Phone & Screen Understanding ----

    @Test
    fun screenUnderstanding_parsesElementsDetectsProtectedLoadingAndChanges() {
        val dump1 = """
            app: com.example.notes
            (@x,y = screen par jagah, percent mein)
            #1 [input] (khali) Search notes @50,12
            #2 [btn] New Note @85,90
            #3 Welcome back @30,40
        """.trimIndent()
        val s1 = ScreenUnderstanding.parse(dump1)
        assertEquals("com.example.notes", s1.activePackage)
        assertEquals(3, s1.elements.size)
        assertEquals(1, s1.editableCount())
        assertEquals(1, s1.buttonCount())
        assertFalse(s1.protectedApp)
        assertNotNull(ScreenUnderstanding.findElement(s1, "New Note"))

        val dump2 = """
            app: com.example.notes
            #1 [input] Note title @50,18
            #2 [btn] Save @85,12
        """.trimIndent()
        val s2 = ScreenUnderstanding.parse(dump2)
        val (changed, msg) = ScreenUnderstanding.verifyChanged(s1, s2)
        assertTrue(changed)
        assertTrue(msg.contains("changed"))

        // Unchanged screen must honestly return false
        val (sameChanged, _) = ScreenUnderstanding.verifyChanged(s2, s2)
        assertFalse(sameChanged)

        // Protected banking app stops interaction
        val bank = ScreenUnderstanding.parse("Ye app (com.bank.app) protected hai (bank / payment / password).")
        assertTrue(bank.protectedApp)
        val (bankOk, bankMsg) = ScreenUnderstanding.verifyChanged(s2, bank)
        assertFalse(bankOk)
        assertTrue(bankMsg.contains("Protected"))

        // Loading and error detection
        val loading = ScreenUnderstanding.parse("app: com.x\n#1 Loading please wait @50,50")
        assertTrue(loading.isLoading)
        val err = ScreenUnderstanding.parse("app: com.x\n#1 Error: try again @50,50")
        assertTrue(err.hasError)
    }

    // ---- 3. Autonomy, Checkpoints & Concurrency ----

    @Test
    fun orchestrator_persistsAndRestoresCheckpointWithFileStore() {
        val tmp = File.createTempFile("aira_cp_test", ".json")
        try {
            val store = FileCheckpointStore(tmp)
            val plan = PlanningEngine.createMultiStep("Build report", listOf("Inspect phone", "Read memory", "Summarize"))
            PlanningEngine.markCompleted(plan, "s1", "OK", 100L)
            PlanningEngine.pause(plan, 200L)
            store.save(plan)

            val loaded = store.load()
            assertNotNull(loaded)
            assertEquals("Build report", loaded!!.goal)
            assertEquals(AgentState.PAUSED, loaded.status)
            assertEquals(TaskStepStatus.COMPLETED, loaded.steps[0].status)
            assertEquals(TaskStepStatus.PENDING, loaded.steps[1].status)

            store.clear()
            assertNull(store.load())
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun orchestrator_blocksConcurrentOverlappingRuns() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger(0)

        val orch = AiraOrchestrator(
            llmGateway = object : AiraOrchestrator.LlmGateway {
                override fun askJson(systemPrompt: String, userPrompt: String): String {
                    calls.incrementAndGet()
                    started.countDown()
                    release.await(2, TimeUnit.SECONDS)
                    return """{"type":"final","answer":"Done"}"""
                }
            },
            toolExecutor = object : AiraOrchestrator.ToolExecutor {
                override fun validate(tool: String, args: JSONObject): String? = null
                override fun execute(tool: String, args: JSONObject): ToolResult = ToolResult(tool, true, "ok", verified = true)
            }
        )

        val t1 = Thread { orch.runGoal("Check device status right now") }
        t1.start()
        assertTrue(started.await(2, TimeUnit.SECONDS))

        val second = orch.runGoal("Another overlapping goal right now")
        assertEquals(AgentState.PAUSED, second.state)
        assertTrue(second.answer.contains("already running"))
        assertEquals(1, calls.get())

        release.countDown()
        t1.join(2000)
    }

    // ---- 4. Proactive Intelligence ----

    @Test
    fun proactive_enforcesQuietHoursCooldownOptOutRejectionAndDuplicates() {
        var now = 10_000_000_000L
        var hour = 14
        val policy = EngagementPolicy(clock = { now }, hourProvider = { hour })
        val cfg = EngagementConfig(enabled = true, quietStartHour = 23, quietEndHour = 7, cooldownMs = 60_000L, maxPerDay = 2)
        val sig1 = ProactiveSignal("s1", ProactiveKind.ACTIVE_MISSION, "Continue?", "Mission waiting")
        val sig2 = ProactiveSignal("s2", ProactiveKind.TASK_FAILURE, "Retry?", "Task failed")
        val sig3 = ProactiveSignal("s3", ProactiveKind.PROJECT_NEXT_STEP, "Resume project?", "Project idle")

        // Opt-out blocks
        assertFalse(policy.canInitiate(sig1, cfg.copy(enabled = false)).first)

        // Active voice call blocks
        assertFalse(policy.canInitiate(sig1, cfg, voiceSessionActive = true).first)

        // Quiet hours block (23:30 / 02:00)
        hour = 23
        assertFalse(policy.canInitiate(sig1, cfg).first)
        hour = 3
        assertFalse(policy.canInitiate(sig1, cfg).first)

        // Daytime allows first signal
        hour = 14
        assertTrue(policy.canInitiate(sig1, cfg).first)
        policy.markSent(sig1.id)

        // Duplicate rejected
        now += 120_000L
        assertFalse(policy.canInitiate(sig1, cfg).first)

        // Cooldown blocks immediate second signal
        now = 10_000_010_000L
        assertFalse(policy.canInitiate(sig2, cfg).first)

        // After cooldown allows second
        now += 120_000L
        assertTrue(policy.canInitiate(sig2, cfg).first)
        policy.markSent(sig2.id)

        // Daily max cap (2) blocks third
        now += 120_000L
        assertFalse(policy.canInitiate(sig3, cfg).first)

        // Rejected suggestion stays suppressed even next day
        now += 86_400_000L
        policy.markRejected(sig3.id)
        assertFalse(policy.canInitiate(sig3, cfg).first)
    }

    @Test
    fun proactive_questionGeneratorSkipsAlreadyResolvedMemory() {
        val skipped = QuestionGenerator.pickBest(
            unresolvedQuestion = "",
            lastFailedGoal = "Build APK",
            activeMissionTitle = "",
            unfinishedProjectName = "",
            knownMemoryTexts = listOf("Build APK is resolved")
        )
        assertNull(skipped)

        val picked = QuestionGenerator.pickBest(
            unresolvedQuestion = "Which contact should I message?",
            lastFailedGoal = "",
            activeMissionTitle = "ULTRON Upgrade",
            unfinishedProjectName = "Website"
        )
        assertEquals(ProactiveKind.MISSING_INFO, picked?.kind)
    }

    // ---- 5. Sentinel Security & Redaction ----

    @Test
    fun sentinel_classifiesPart2ToolsAndRedactsSecrets() {
        assertEquals(ToolTier.READ, SentinelPolicy.classify("aira_system_report"))
        assertEquals(ToolTier.READ, SentinelPolicy.classify("device_info"))
        assertEquals(ToolTier.READ, SentinelPolicy.classify("screen_inspect"))
        assertEquals(ToolTier.READ, SentinelPolicy.classify("agent_task_status"))

        assertEquals(ToolTier.WRITE, SentinelPolicy.classify("agent_task_pause"))
        assertEquals(ToolTier.SENSITIVE, SentinelPolicy.classify("whatsapp_message"))
        assertEquals(ToolTier.SENSITIVE, SentinelPolicy.classify("termux_run"))

        // Read-Only blocks even medium write tasks
        val block = SentinelPolicy.evaluate("agent_task_pause", SentinelMode.READ_ONLY)
        assertTrue(block is SentinelDecision.Block)

        // Sensitive actions always ask regardless of allow list
        val ask = SentinelPolicy.evaluate("whatsapp_message", SentinelMode.BALANCED, sessionAllowedWrites = setOf("whatsapp_message"))
        assertTrue(ask is SentinelDecision.Ask)

        // Secret fields are redacted
        val formatted = SentinelPolicy.formatArgs("login", mapOf("user" to "ali", "password" to "SuperSecret!", "api_key" to "AIza123"))
        assertFalse(formatted.contains("SuperSecret"))
        assertFalse(formatted.contains("AIza123"))
        assertTrue(formatted.contains("••••"))
    }
}
