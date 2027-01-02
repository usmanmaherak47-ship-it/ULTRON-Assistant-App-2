package com.sara.assistant

import com.sara.assistant.connectors.WebSessionChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioAndProFeaturesTest {

    // ─── WebSessionChecker (Creator Studios & App-Hijack Prevention) ─────────

    @Test
    fun studioAndLoginUrlsRouteDirectlyToCreatorStudios() {
        assertEquals("https://studio.youtube.com/", WebSessionChecker.studioUrl("youtube"))
        assertEquals("https://business.facebook.com/", WebSessionChecker.studioUrl("facebook"))
        assertEquals("https://www.instagram.com/", WebSessionChecker.studioUrl("instagram"))
        assertEquals("https://www.tiktok.com/tiktokstudio", WebSessionChecker.studioUrl("tiktok"))
        assertEquals("https://myaccount.google.com/", WebSessionChecker.studioUrl("google"))

        assertTrue(WebSessionChecker.loginUrl("youtube").contains("studio.youtube.com"))
        assertTrue(WebSessionChecker.loginUrl("facebook").contains("business.facebook.com"))
        assertTrue(WebSessionChecker.loginUrl("tiktok").contains("tiktokstudio"))
    }

    @Test
    fun blockedAppSchemesPreventNativeAppsFromHijackingStudioBrowser() {
        assertTrue(WebSessionChecker.isBlockedAppScheme("intent://studio.youtube.com/#Intent;end"))
        assertTrue(WebSessionChecker.isBlockedAppScheme("fb://profile/123"))
        assertTrue(WebSessionChecker.isBlockedAppScheme("vnd.youtube://channel/UC123"))
        assertTrue(WebSessionChecker.isBlockedAppScheme("snssdk1233://feed"))
        assertTrue(WebSessionChecker.isBlockedAppScheme("instagram://user?username=ultron"))
        assertTrue(WebSessionChecker.isBlockedAppScheme("tiktok://studio"))

        assertFalse(WebSessionChecker.isBlockedAppScheme("https://studio.youtube.com/"))
        assertFalse(WebSessionChecker.isBlockedAppScheme("https://business.facebook.com/latest/home"))
        assertFalse(WebSessionChecker.isBlockedAppScheme("http://localhost:8080"))
        assertFalse(WebSessionChecker.isBlockedAppScheme(""))
    }

    @Test
    fun sanitizeExtractedNameStripsBoilerplateAndRejectsGenericTitles() {
        assertEquals(
            "Usman Tech",
            WebSessionChecker.sanitizeExtractedName("youtube", "Usman Tech - YouTube Studio")
        )
        assertEquals(
            "Ultron Official",
            WebSessionChecker.sanitizeExtractedName("facebook", "Ultron Official - Meta Business Suite")
        )
        assertEquals("", WebSessionChecker.sanitizeExtractedName("youtube", "YouTube Studio"))
        assertEquals("", WebSessionChecker.sanitizeExtractedName("instagram", "Log in"))
    }

    @Test
    fun hasLoginCookiesValidatesRealProviderSessionCookies() {
        assertTrue(WebSessionChecker.hasLoginCookies("tiktok", "tt_csrf_token=abc; sid_tt=998877; cmpl_token=ok"))
        assertTrue(WebSessionChecker.hasLoginCookies("tiktok", "uid_tt=112233"))
        assertFalse(WebSessionChecker.hasLoginCookies("tiktok", "tt_csrf_token=onlycsrf"))

        assertTrue(WebSessionChecker.hasLoginCookies("youtube", "PREF=1; LOGIN_INFO=valid123"))
        assertTrue(WebSessionChecker.hasLoginCookies("google", "SID=abc123; HSID=xyz"))
        assertFalse(WebSessionChecker.hasLoginCookies("youtube", "VISITOR_INFO1_LIVE=anon"))

        assertTrue(WebSessionChecker.hasLoginCookies("instagram", "ds_user_id=42; rur=ASH; csrftoken=tok"))
        assertFalse(WebSessionChecker.hasLoginCookies("instagram", "csrftoken=tok"))

        assertTrue(WebSessionChecker.hasLoginCookies("facebook", "c_user=10001; xs=secret_xs"))
        assertFalse(WebSessionChecker.hasLoginCookies("facebook", "c_user=0; xs=secret_xs"))
    }

    // ─── WakeWordPolicy (Offline Wake Word & Trailing Command) ──────────────

    @Test
    fun matchesWakePhraseRecognizesDefaultAndCustomPhrases() {
        assertTrue(WakeWordPolicy.matchesWakePhrase("Hey AIRA"))
        assertTrue(WakeWordPolicy.matchesWakePhrase("hey ultron open studio"))
        assertTrue(WakeWordPolicy.matchesWakePhrase("AIRA suno aaj kya plan hai"))
        assertTrue(WakeWordPolicy.matchesWakePhrase("Jarvis check battery", customPhrase = "Jarvis"))
        assertFalse(WakeWordPolicy.matchesWakePhrase("aaj mausam kaisa hai"))
        assertFalse(WakeWordPolicy.matchesWakePhrase("   "))
    }

    @Test
    fun extractTrailingCommandSeparatesCommandFromWakeWord() {
        assertEquals(
            "open YouTube Studio",
            WakeWordPolicy.extractTrailingCommand("Hey AIRA open YouTube Studio")
        )
        assertEquals(
            "send message",
            WakeWordPolicy.extractTrailingCommand("Boss send message", customPhrase = "Boss")
        )
        assertEquals("", WakeWordPolicy.extractTrailingCommand("Hey ULTRON"))
    }

    // ─── ProStudioStore (Agents, Prompts, Plugins) ───────────────────────────

    @Test
    fun agentsRoundTripSerializeAndParseCleanly() {
        val custom = listOf(
            ProStudioStore.AgentProfile(
                id = "custom_yt",
                name = "Studio Strategist",
                role = "Thumbnails & CTR",
                systemPrompt = "Always suggest 3 thumbnail concepts."
            )
        )
        val json = ProStudioStore.serializeAgents(custom)
        val parsed = ProStudioStore.parseAgentsJson(json)
        assertEquals(1, parsed.size)
        assertEquals("custom_yt", parsed[0].id)
        assertEquals("Studio Strategist", parsed[0].name)
        assertEquals("Always suggest 3 thumbnail concepts.", parsed[0].systemPrompt)
    }

    @Test
    fun parsePromptsJsonPrependsCustomTemplatesBeforeDefaults() {
        val raw = """[{"id":"pr_1","title":"Urdu Hook","category":"Creator","body":"Write 3 Urdu hooks"}]"""
        val list = ProStudioStore.parsePromptsJson(raw)
        assertTrue(list.size > 1)
        assertEquals("pr_1", list[0].id)
        assertFalse(list[0].builtIn)
        assertTrue(list.drop(1).all { it.builtIn })
    }

    @Test
    fun parsePluginsJsonAndFormatPluginsPromptRespectEnabledFlags() {
        val raw = """{"fast_exec":false,"yt_seo":true,"urdu_flow":false,"code_guard":true}"""
        val parsed = ProStudioStore.parsePluginsJson(raw)
        val prompt = ProStudioStore.formatPluginsPrompt(parsed)
        assertTrue(prompt.contains("ACTIVE ULTRON PLUGINS"))
        assertTrue(prompt.contains("Creator Studio Booster"))
        assertTrue(prompt.contains("Strict Code Quality"))
        assertFalse(prompt.contains("Turbo Action Mode"))
        assertFalse(prompt.contains("Natural Urdu Polish"))
    }

    // ─── AiVoiceStore (Personality, AI Rules & Memory Logic) ────────────────

    @Test
    fun ruleCardsRoundTripPreservesDefaultsAndCustomCards() {
        val raw = """[{"id":"work_hours","title":"Work hours mode","desc":"Limit","enabled":true,"builtIn":true},{"id":"rc_1","title":"Urdu First","desc":"Always use clean Urdu","enabled":true,"builtIn":false}]"""
        val parsed = AiVoiceStore.parseRuleCardsJson(raw)
        assertTrue(parsed.any { it.id == "work_hours" && it.enabled })
        assertTrue(parsed.any { it.id == "private_data" && it.builtIn })
        val custom = parsed.firstOrNull { it.id == "rc_1" }
        assertTrue(custom != null && !custom.builtIn && custom.title == "Urdu First")

        val roundTrip = AiVoiceStore.parseRuleCardsJson(AiVoiceStore.serializeRuleCards(parsed))
        assertEquals(parsed.size, roundTrip.size)
    }

    @Test
    fun buildStructuredRulesPromptCombinesTogglesCardsAndLegacyLines() {
        val cards = listOf(
            AiVoiceStore.RuleCard("private_data", "Private data protection", "Protect keys", enabled = true, builtIn = true),
            AiVoiceStore.RuleCard("work_hours", "Work hours mode", "Off", enabled = false, builtIn = true)
        )
        val prompt = AiVoiceStore.buildStructuredRulesPrompt(
            askSend = true,
            askDelete = false,
            blockUnsafe = true,
            cards = cards,
            legacyLines = listOf("Keep replies under 2 lines")
        )
        assertTrue(prompt.contains("USER AI RULES"))
        assertTrue(prompt.contains("sending emails, messages"))
        assertFalse(prompt.contains("deleting files"))
        assertTrue(prompt.contains("Private data protection: Protect keys"))
        assertFalse(prompt.contains("Work hours mode"))
        assertTrue(prompt.contains("Keep replies under 2 lines"))
    }

    @Test
    fun moodSpeedAndStorageFormattingMatchDesignSpecs() {
        assertEquals("Warm", AiVoiceStore.emotionForMood("Friendly"))
        assertEquals("Cheerful", AiVoiceStore.emotionForMood("Energetic"))
        assertEquals("Energetic", AiVoiceStore.moodForEmotion("Cheerful"))

        assertEquals("Slow", AiVoiceStore.speedLabel(10))
        assertEquals("Normal", AiVoiceStore.speedLabel(50))
        assertEquals("Fast", AiVoiceStore.speedLabel(90))
        assertTrue(AiVoiceStore.speedMultiplier(100) > AiVoiceStore.speedMultiplier(0))

        assertEquals("0 KB", AiVoiceStore.formatStorageSize(0L))
        assertEquals("1 KB", AiVoiceStore.formatStorageSize(120L))
        assertEquals("1.50 MB", AiVoiceStore.formatStorageSize((1.5 * 1024 * 1024).toLong()))
        assertEquals(0, AiVoiceStore.storageProgressPercent(0L))
        assertEquals(4, AiVoiceStore.storageProgressPercent(1024L))
        assertEquals(50, AiVoiceStore.storageProgressPercent(50L * 1024L * 1024L))
    }
}
