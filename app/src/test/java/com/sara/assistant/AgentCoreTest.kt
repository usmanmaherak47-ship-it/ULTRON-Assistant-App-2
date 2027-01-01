package com.sara.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCoreTest {

    @Test
    fun providerOrderPrefersGeminiWithOpenRouterFallback() {
        val order = Llm.resolveProviderOrder("Gemini", hasGemini = true, hasOpenRouter = true, autoFallback = true)
        assertEquals(listOf(Llm.Provider.GEMINI, Llm.Provider.OPENROUTER), order)
    }

    @Test
    fun providerOrderUsesOpenRouterOnlyWhenGeminiMissing() {
        val order = Llm.resolveProviderOrder("Gemini", hasGemini = false, hasOpenRouter = true, autoFallback = true)
        assertEquals(listOf(Llm.Provider.OPENROUTER), order)
    }

    @Test
    fun providerOrderRespectsOpenRouterPrimaryWithoutFallback() {
        val order = Llm.resolveProviderOrder("OpenRouter", hasGemini = true, hasOpenRouter = true, autoFallback = false)
        assertEquals(listOf(Llm.Provider.OPENROUTER), order)
    }

    @Test
    fun providerOrderEmptyWhenNoKeysSaved() {
        val order = Llm.resolveProviderOrder("Auto", hasGemini = false, hasOpenRouter = false, autoFallback = true)
        assertTrue(order.isEmpty())
    }

    @Test
    fun parseStepParsesToolCallJson() {
        val raw = """{"type":"tool","thought":"Check battery","tool":"device_status","args":{}}"""
        val step = AgentCore.parseStep(raw)
        assertTrue(step is AgentCore.ParsedDecision.CallTool)
        val call = step as AgentCore.ParsedDecision.CallTool
        assertEquals("device_status", call.tool)
        assertEquals("Check battery", call.thought)
    }

    @Test
    fun parseStepParsesMarkdownFencedFinalAnswer() {
        val raw = "```json\n{\"type\":\"final\",\"answer\":\"Battery 84% hai.\"}\n```"
        val step = AgentCore.parseStep(raw)
        assertTrue(step is AgentCore.ParsedDecision.Final)
        assertEquals("Battery 84% hai.", (step as AgentCore.ParsedDecision.Final).answer)
    }

    @Test
    fun parseStepFallsBackCleanlyOnPlainText() {
        val raw = "Battery theek hai aur reminders khali hain."
        val step = AgentCore.parseStep(raw)
        assertTrue(step is AgentCore.ParsedDecision.Final)
        assertEquals(raw, (step as AgentCore.ParsedDecision.Final).answer)
    }
}
