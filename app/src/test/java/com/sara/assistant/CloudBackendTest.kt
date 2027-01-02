package com.sara.assistant

import com.sara.assistant.brain2.ToolRegistry
import com.sara.assistant.cloud.CloudAuthManager
import com.sara.assistant.cloud.CloudBackendClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AIRA Cloud Backend — Android Unit Tests (offline/deterministic, no physical phone required).
 */
class CloudBackendTest {

    @Test
    fun cloudClient_whenDisabled_returnsCleanLocalModeMessage() {
        val client = CloudBackendClient(
            enabledProvider = { false },
            baseUrlProvider = { "https://aira-api.example.run.app" },
            tokenProvider = { "" }
        )
        val res = client.health()
        assertFalse(res.ok)
        assertTrue(res.message.contains("DISABLED", ignoreCase = true))
    }

    @Test
    fun cloudClient_rejectsNonHttpsEndpoint() {
        val client = CloudBackendClient(
            enabledProvider = { true },
            baseUrlProvider = { "http://insecure.example.com" },
            tokenProvider = { "tok" }
        )
        val res = client.health()
        assertFalse(res.ok)
        assertTrue(res.message.contains("NOT_CONFIGURED", ignoreCase = true))
    }

    @Test
    fun cloudAuthManager_parsesOAuthCallbackTicketStrictly() {
        val ticket = CloudAuthManager.parseCallbackTicket("com.sara.assistant:/oauth2redirect?ticket=abc123XYZ&purpose=login")
        assertEquals("abc123XYZ", ticket)
        assertNull(CloudAuthManager.parseCallbackTicket("https://evil.example.com/oauth2redirect?ticket=stolen"))
        assertNull(CloudAuthManager.parseCallbackTicket("com.sara.assistant:/oauth2redirect?error=access_denied"))
        assertNull(CloudAuthManager.parseCallbackTicket(null))
    }

    @Test
    fun cloudTools_registeredAndProperlyClassifiedInSentinel() {
        val names = ToolRegistry.all().map { it.name }
        assertTrue("cloud_health" in names)
        assertTrue("cloud_task_create" in names)
        assertTrue("cloud_task_status" in names)
        assertTrue("cloud_task_cancel" in names)
        assertEquals(names.size, names.toSet().size)

        assertEquals(ToolTier.READ, SentinelPolicy.classify("cloud_health"))
        assertEquals(ToolTier.READ, SentinelPolicy.classify("cloud_task_status"))
        assertEquals(ToolTier.SENSITIVE, SentinelPolicy.classify("cloud_task_create"))
    }

    @Test
    fun cloudAuthManager_parsesConnectedProviderStrictly() {
        assertEquals("facebook", CloudAuthManager.parseConnectedProvider("com.sara.assistant:/oauth2redirect?connected=facebook&status=ok"))
        assertEquals("youtube", CloudAuthManager.parseConnectedProvider("com.sara.assistant:/oauth2redirect?connected=youtube&status=ok"))
        assertNull(CloudAuthManager.parseConnectedProvider("com.sara.assistant:/oauth2redirect?connected=facebook&status=error"))
        assertNull(CloudAuthManager.parseConnectedProvider("https://evil.example.com/oauth2redirect?connected=facebook&status=ok"))
        assertNull(CloudAuthManager.parseConnectedProvider("com.sara.assistant:/oauth2redirect?ticket=abc123"))
    }
}
