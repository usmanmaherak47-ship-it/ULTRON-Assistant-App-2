package com.sara.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SentinelTest {

    @Test
    fun classifiesReadWriteAndSensitiveToolsCorrectly() {
        assertEquals(ToolTier.READ, SentinelPolicy.classify("recall"))
        assertEquals(ToolTier.READ, SentinelPolicy.classify("browser_read"))
        assertEquals(ToolTier.WRITE, SentinelPolicy.classify("open_app"))
        assertEquals(ToolTier.WRITE, SentinelPolicy.classify("add_reminder"))
        assertEquals(ToolTier.SENSITIVE, SentinelPolicy.classify("whatsapp_message"))
        assertEquals(ToolTier.SENSITIVE, SentinelPolicy.classify("call_contact"))
        assertEquals(ToolTier.SENSITIVE, SentinelPolicy.classify("termux_run"))
        assertEquals(ToolTier.SENSITIVE, SentinelPolicy.classify("install_app"))
    }

    @Test
    fun readOnlyBlocksWritesAndSensitiveButAllowsReads() {
        assertEquals(SentinelDecision.Allow, SentinelPolicy.evaluate("recall", SentinelMode.READ_ONLY))
        assertTrue(SentinelPolicy.evaluate("open_app", SentinelMode.READ_ONLY) is SentinelDecision.Block)
        assertTrue(SentinelPolicy.evaluate("whatsapp_message", SentinelMode.READ_ONLY) is SentinelDecision.Block)
    }

    @Test
    fun balancedAlwaysAsksOnSensitiveEvenWhenSessionAllowed() {
        assertEquals(SentinelDecision.Allow, SentinelPolicy.evaluate("open_app", SentinelMode.BALANCED))
        val sens = SentinelPolicy.evaluate(
            tool = "whatsapp_message",
            mode = SentinelMode.BALANCED,
            sessionAllowedWrites = setOf("whatsapp_message")
        )
        assertTrue(sens is SentinelDecision.Ask)
        assertEquals(ToolTier.SENSITIVE, (sens as SentinelDecision.Ask).tier)
    }

    @Test
    fun strictAndAskOnWriteGateWritesUnlessSessionApproved() {
        assertTrue(SentinelPolicy.evaluate("open_app", SentinelMode.STRICT) is SentinelDecision.Ask)
        assertEquals(
            SentinelDecision.Allow,
            SentinelPolicy.evaluate("open_app", SentinelMode.STRICT, sessionAllowedWrites = setOf("open_app"))
        )
        assertTrue(
            SentinelPolicy.evaluate("open_app", SentinelMode.BALANCED, askOnWrite = true) is SentinelDecision.Ask
        )
    }

    @Test
    fun formatArgsRedactsSecretLikeFields() {
        val text = SentinelPolicy.formatArgs(
            "login_step",
            mapOf("user" to "ali", "api_key" to "sk-1234567890", "password" to "hunter2")
        )
        assertTrue(text.contains("user: ali"))
        assertTrue(text.contains("api_key: ••••"))
        assertTrue(text.contains("password: ••••"))
        assertTrue(!text.contains("sk-1234567890"))
        assertTrue(!text.contains("hunter2"))
    }

    @Test
    fun parsePlanHandlesJsonFencesNumberedTextAndFallback() {
        val jsonPlan = Tasks.parsePlan(
            """```json
            {"steps":["Open YouTube","Tap Create","Upload video"]}
            ```""",
            "Upload video"
        )
        assertEquals(3, jsonPlan.size)
        assertEquals("Open YouTube", jsonPlan[0].title)
        assertEquals(1, jsonPlan[0].index)

        val numbered = Tasks.parsePlan("1. Open Settings\n2. Enable Wi-Fi\n3. Verify connected", "Enable Wi-Fi")
        assertEquals(3, numbered.size)
        assertEquals("Enable Wi-Fi", numbered[1].title)

        val fallback = Tasks.parsePlan("", "Create note")
        assertEquals(3, fallback.size)
        assertTrue(fallback[1].title.contains("Create note"))
    }

    @Test
    fun runTaskIsAllowedAutomaticallyInBalancedRiskOnlyMode() {
        assertEquals(ToolTier.WRITE, SentinelPolicy.classify("run_task"))
        assertEquals(SentinelDecision.Allow, SentinelPolicy.evaluate("run_task", SentinelMode.BALANCED))
        assertEquals("Risky Only", SentinelMode.BALANCED.shortLabel)
        assertTrue(SentinelPolicy.evaluate("whatsapp_send", SentinelMode.BALANCED) is SentinelDecision.Ask)
    }

    @Test
    fun bargeInDetectsClearSpeechOverSpeakerLevel() {
        val silence = ByteArray(640)
        assertEquals(0.0, BargeInPolicy.pcmRms(silence), 0.01)

        // Loud 16-bit PCM signal (~6000 amplitude, little-endian)
        val loud = ByteArray(640)
        val sample = 6000
        for (i in 0 until loud.size step 2) {
            loud[i] = (sample and 0xFF).toByte()
            loud[i + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        val rms = BargeInPolicy.pcmRms(loud)
        assertTrue(rms > 5900.0)
        assertTrue(BargeInPolicy.shouldBargeIn(rms, 0.5f))
        assertTrue(!BargeInPolicy.shouldBargeIn(500.0, 0.5f))
        assertTrue(!BargeInPolicy.shouldBargeIn(2200.0, 0.8f))
    }

    @Test
    fun disabledSentinelModeAllowsAllToolsWithoutApproval() {
        assertEquals(SentinelMode.DISABLED, SentinelMode.fromId("disabled"))
        assertEquals(SentinelMode.DISABLED, SentinelMode.fromId("off"))
        assertEquals(SentinelDecision.Allow, SentinelPolicy.evaluate("whatsapp_send", SentinelMode.DISABLED, askOnWrite = true))
        assertEquals(SentinelDecision.Allow, SentinelPolicy.evaluate("facebook_publish", SentinelMode.DISABLED, askOnWrite = true))
        assertEquals(SentinelDecision.Allow, SentinelPolicy.evaluate("open_app", SentinelMode.DISABLED, askOnWrite = true))
    }

    @Test
    fun webSessionCheckerVerifiesRealPlatformSessionCookies() {
        val checker = com.sara.assistant.connectors.WebSessionChecker
        assertTrue(!checker.hasLoginCookies("facebook", null))
        assertTrue(!checker.hasLoginCookies("facebook", "datr=abc; c_user=0; xs="))
        assertTrue(checker.hasLoginCookies("facebook", "datr=abc; c_user=100012345; xs=secretval"))
        assertTrue(checker.hasLoginCookies("instagram", "csrftoken=1; ds_user_id=99; sessionid=abc123"))
        assertTrue(!checker.hasLoginCookies("instagram", "csrftoken=only"))
        assertTrue(checker.hasLoginCookies("tiktok", "ttwid=1; sid_tt=tok999"))
        assertTrue(checker.hasLoginCookies("youtube", "VISITOR_INFO1_LIVE=x; SID=abc"))
        assertTrue(checker.loginUrl("facebook").startsWith("https://m.facebook.com/"))
    }
}
