package com.sara.assistant

import org.junit.Assert.*
import org.junit.Test

class AiraPersonalityTest {
    private val e = AiraEmotionEngine(null) { 1000L }

    @Test fun negationIgnored() {
        assertNull(e.evaluate("I am not sad"))
        assertNull(e.evaluate("main pareshan nahi"))
        assertEquals(Emotion.CONCERNED, e.evaluate("main pareshan hoon")?.first)
    }

    @Test fun mixedAndVoice() {
        e.updateFromConversation("I passed, so happy")
        val line = e.promptLine()
        assertTrue(line.contains("Saath thora HAPPY"))
        assertTrue(line.contains("SHAKHSIYAT"))
    }

    @Test fun professionalVoice() {
        e.setCompanionMode(false)
        assertTrue(e.promptLine().contains("Professional: saaf"))
    }
}

class AiraGirlfriendTest {
    @Test fun libraryLoads() = assertTrue(AiraPersonality.library.length > 3000)

    @Test fun jealousOnlyInCompanion() {
        val e = AiraEmotionEngine(null) { 1000L }
        assertEquals(Emotion.JEALOUS, e.updateFromConversation("aaj ek larka mila").emotion)
        e.setCompanionMode(false)
        assertEquals(Emotion.FOCUSED, e.updateFromConversation("aaj ek larka mila").emotion)
    }
}
