package com.sara.assistant.cloud

import com.sara.assistant.Store
import com.sara.assistant.security.SecurityUtils
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Real HTTPS client for AIRA Google Cloud Backend (aira-api).
 *
 * - Feature-flagged DISABLED by default (`cloud_backend_enabled = false`).
 * - Never hardcodes a fake backend URL or embeds any server secrets/client secrets.
 * - While disabled or unconfigured, all existing local ULTRON/AIRA features keep working unchanged.
 */
object CloudBackendConfig {
    const val PREF_ENABLED = "cloud_backend_enabled"
    const val PREF_BASE_URL = "cloud_backend_url"
    const val OAUTH_REDIRECT_URI = "com.sara.assistant:/oauth2redirect"

    fun isEnabled(): Boolean = try { Store.b(PREF_ENABLED, false) } catch (_: Throwable) { false }
    fun setEnabled(enabled: Boolean) { Store.put(PREF_ENABLED, enabled) }

    fun baseUrl(): String = try { Store.s(PREF_BASE_URL).trim().removeSuffix("/") } catch (_: Throwable) { "" }
    fun setBaseUrl(raw: String) { Store.put(PREF_BASE_URL, raw.trim().removeSuffix("/")) }

    fun isValidConfiguredUrl(raw: String = baseUrl()): Boolean = SecurityUtils.isHttpsUrl(raw)
    fun isReady(): Boolean = isEnabled() && isValidConfiguredUrl()

    fun statusLabel(): String = when {
        !isEnabled() -> "DISABLED"
        !isValidConfiguredUrl() -> "NOT_CONFIGURED"
        CloudAuthManager.hasSession() -> "CONNECTED"
        else -> "AUTHORIZATION_REQUIRED"
    }
}

data class CloudApiResult(
    val ok: Boolean,
    val httpCode: Int,
    val message: String,
    val json: JSONObject? = null
)

class CloudBackendClient(
    private val enabledProvider: () -> Boolean = { CloudBackendConfig.isEnabled() },
    private val baseUrlProvider: () -> String = { CloudBackendConfig.baseUrl() },
    private val tokenProvider: () -> String = { CloudAuthManager.accessToken() }
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun preflight(): CloudApiResult? {
        if (!enabledProvider()) {
            return CloudApiResult(false, 0, "Cloud Backend is DISABLED (local mode active). Enable in Cloud Backend settings.")
        }
        val base = baseUrlProvider().trim().removeSuffix("/")
        if (!SecurityUtils.isHttpsUrl(base)) {
            return CloudApiResult(false, 0, "Cloud Backend URL is NOT_CONFIGURED (must be a valid HTTPS Cloud Run URL).")
        }
        return null
    }

    private fun request(method: String, path: String, body: JSONObject? = null, auth: Boolean = true, idempotencyKey: String = ""): CloudApiResult {
        preflight()?.let { return it }
        val base = baseUrlProvider().trim().removeSuffix("/")
        val b = Request.Builder()
            .url(base + path)
            .header("Accept", "application/json")
        if (auth) {
            val tok = tokenProvider()
            if (tok.isBlank()) {
                return CloudApiResult(false, 401, "Sign in with Google to authorize your Cloud Backend session.")
            }
            b.header("Authorization", "Bearer $tok")
        }
        if (idempotencyKey.isNotBlank()) b.header("Idempotency-Key", idempotencyKey)
        when (method) {
            "POST" -> b.post((body ?: JSONObject()).toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            "DELETE" -> b.delete()
        }
        return try {
            http.newCall(b.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val parsed = try { JSONObject(raw) } catch (_: Throwable) { null }
                val msg = parsed?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: if (resp.isSuccessful) "OK" else "HTTP ${resp.code}"
                CloudApiResult(resp.isSuccessful, resp.code, SecurityUtils.redact(msg), parsed)
            }
        } catch (e: Throwable) {
            CloudApiResult(false, 0, "Network error: ${SecurityUtils.redact(e.message ?: e.javaClass.simpleName)}")
        }
    }

    fun health(): CloudApiResult = request("GET", "/health", auth = false)
    fun me(): CloudApiResult = request("GET", "/v1/auth/me", auth = true)
    fun connections(): CloudApiResult = request("GET", "/v1/connections", auth = true)
    fun authorizeConnector(provider: String, codeChallenge: String = ""): CloudApiResult {
        val body = JSONObject().put("redirect_uri", CloudBackendConfig.OAUTH_REDIRECT_URI)
        if (codeChallenge.isNotBlank()) body.put("code_challenge", codeChallenge)
        return request("POST", "/v1/connections/$provider/authorize", body, auth = true)
    }
    fun disconnectConnector(provider: String): CloudApiResult =
        request("POST", "/v1/connections/$provider/disconnect", JSONObject(), auth = true)
    fun exchangeMobileTicket(ticket: String, verifier: String): CloudApiResult =
        request("POST", "/v1/auth/mobile/exchange", JSONObject().put("ticket", ticket).put("code_verifier", verifier), auth = false)
    fun refresh(refreshToken: String): CloudApiResult =
        request("POST", "/v1/auth/refresh", JSONObject().put("refresh_token", refreshToken), auth = false)
    fun logout(): CloudApiResult = request("POST", "/v1/auth/logout", auth = true)
    fun createTask(kind: String, payload: JSONObject, idempotencyKey: String = ""): CloudApiResult =
        request("POST", "/v1/tasks", JSONObject().put("kind", kind).put("payload", payload), auth = true, idempotencyKey = idempotencyKey)
    fun listTasks(): CloudApiResult = request("GET", "/v1/tasks", auth = true)
    fun taskStatus(taskId: String): CloudApiResult = request("GET", "/v1/tasks/$taskId", auth = true)
    fun cancelTask(taskId: String): CloudApiResult = request("POST", "/v1/tasks/$taskId/cancel", auth = true)
}
