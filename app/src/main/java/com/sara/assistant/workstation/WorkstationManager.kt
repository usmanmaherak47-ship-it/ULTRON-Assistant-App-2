package com.sara.assistant.workstation

import com.sara.assistant.Store
import com.sara.assistant.WebAgent
import com.sara.assistant.brain2.PhoneController
import com.sara.assistant.security.SecurityUtils
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * AIRA Brain 2.0 — PART 03: Workstation & Remote Cloud Computer Architecture.
 *
 * Clearly separates:
 * - LocalWorkstationProvider (existing WebAgent, PhoneController, Termux, Code Studio)
 * - RemoteWorkstationProvider (real HTTPS API client for Docker/Playwright backend)
 *
 * NEVER pretends a remote cloud computer is running unless a real HTTPS endpoint is configured
 * and passes a live health check.
 */
enum class WorkstationStatus(val label: String) {
    READY("READY"),
    RUNNING("RUNNING"),
    PAUSED("PAUSED"),
    STOPPED("STOPPED"),
    NOT_CONFIGURED("NOT_CONFIGURED"),
    UNAVAILABLE("TEMPORARILY_UNAVAILABLE"),
    ERROR("ERROR")
}

data class WorkstationSession(
    val sessionId: String,
    val provider: String,
    val status: WorkstationStatus,
    val currentUrl: String = "",
    val lastMessage: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

data class ComputerAction(
    val kind: String, // click, type, key, scroll, navigate, screenshot, wait
    val xPct: Double = 0.5,
    val yPct: Double = 0.5,
    val text: String = "",
    val url: String = ""
)

interface WorkstationProvider {
    val id: String
    fun status(): WorkstationStatus
    fun healthCheck(): Pair<Boolean, String>
    fun startSession(): WorkstationSession
    fun openUrl(sessionId: String, url: String): Pair<Boolean, String>
    fun screenshot(sessionId: String): Pair<Boolean, String>
    fun performAction(sessionId: String, action: ComputerAction): Pair<Boolean, String>
    fun stopSession(sessionId: String): Pair<Boolean, String>
}

/** Reuses existing ULTRON browser/screen tools without adding a heavy VM inside Android. */
class LocalWorkstationProvider : WorkstationProvider {
    override val id = "local_android"
    @Volatile private var activeId = ""
    @Volatile private var paused = false

    override fun status(): WorkstationStatus = when {
        paused -> WorkstationStatus.PAUSED
        activeId.isNotBlank() -> WorkstationStatus.RUNNING
        else -> WorkstationStatus.READY
    }

    override fun healthCheck(): Pair<Boolean, String> =
        true to "Local workstation ready (ULTRON WebAgent + Screen Inspector + Code Studio)"

    override fun startSession(): WorkstationSession {
        activeId = "local_${System.currentTimeMillis()}"
        paused = false
        return WorkstationSession(activeId, id, WorkstationStatus.RUNNING, lastMessage = "Local session started")
    }

    override fun openUrl(sessionId: String, url: String): Pair<Boolean, String> {
        if (url.isBlank()) return false to "URL is empty"
        val res = try {
            WebAgent.exec("browser_open", JSONObject().put("url", url))
        } catch (e: Throwable) {
            return false to (e.message ?: "Local browser error")
        }
        SecurityUtils.detectPromptInjection(res)?.let {
            return true to "$it\n${res.take(500)}"
        }
        return (!res.startsWith("error", true) && !res.startsWith("NAHI", true)) to res.take(700)
    }

    override fun screenshot(sessionId: String): Pair<Boolean, String> {
        val inspect = PhoneController.inspectScreen()
        return (!inspect.startsWith("NAHI hua")) to inspect.take(900)
    }

    override fun performAction(sessionId: String, action: ComputerAction): Pair<Boolean, String> = when (action.kind.lowercase()) {
        "navigate" -> openUrl(sessionId, action.url)
        "screenshot" -> screenshot(sessionId)
        "wait" -> {
            try { Thread.sleep(800L) } catch (_: Throwable) { }
            true to "Waited 800ms"
        }
        else -> false to "Action '${action.kind}' on local device requires Accessibility or Remote Playwright Workstation."
    }

    override fun stopSession(sessionId: String): Pair<Boolean, String> {
        activeId = ""
        paused = false
        return true to "Local workstation session closed"
    }

    fun pause() { paused = true }
    fun resume() { paused = false }
}

/** Real HTTPS client for the isolated Docker/Playwright remote workstation backend. */
class RemoteWorkstationProvider(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String
) : WorkstationProvider {
    override val id = "remote_cloud"

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun isConfigured(): Boolean = SecurityUtils.isHttpsUrl(baseUrlProvider()) && tokenProvider().isNotBlank()

    override fun status(): WorkstationStatus =
        if (!isConfigured()) WorkstationStatus.NOT_CONFIGURED else WorkstationStatus.READY

    private fun authReq(path: String, method: String = "GET", jsonBody: JSONObject? = null): Request {
        val base = baseUrlProvider().trim().removeSuffix("/")
        val b = Request.Builder()
            .url(base + path)
            .header("Authorization", "Bearer ${tokenProvider().trim()}")
            .header("Accept", "application/json")
        if (method == "POST") {
            b.post((jsonBody ?: JSONObject()).toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        } else if (method == "DELETE") {
            b.delete()
        }
        return b.build()
    }

    override fun healthCheck(): Pair<Boolean, String> {
        if (!isConfigured()) return false to "REMOTE WORKSTATION: NOT_CONFIGURED (deploy workstation-backend/ & set HTTPS URL + token in Connections Hub)."
        return try {
            http.newCall(authReq("/health")).execute().use { resp ->
                if (resp.isSuccessful) true to "Remote workstation healthy (HTTP ${resp.code})"
                else false to "Remote workstation error: HTTP ${resp.code}"
            }
        } catch (e: Throwable) {
            false to "Remote workstation unreachable: ${SecurityUtils.redact(e.message ?: "network error")}"
        }
    }

    override fun startSession(): WorkstationSession {
        if (!isConfigured()) {
            return WorkstationSession("", id, WorkstationStatus.NOT_CONFIGURED, lastMessage = "Remote workstation not configured")
        }
        return try {
            http.newCall(authReq("/sessions", "POST", JSONObject())).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    WorkstationSession("", id, WorkstationStatus.ERROR, lastMessage = "HTTP ${resp.code}")
                } else {
                    val j = JSONObject(raw)
                    WorkstationSession(j.optString("sessionId"), id, WorkstationStatus.RUNNING, lastMessage = "Remote session created")
                }
            }
        } catch (e: Throwable) {
            WorkstationSession("", id, WorkstationStatus.UNAVAILABLE, lastMessage = SecurityUtils.redact(e.message ?: "error"))
        }
    }

    override fun openUrl(sessionId: String, url: String): Pair<Boolean, String> {
        if (!isConfigured()) return false to "REMOTE WORKSTATION: NOT_CONFIGURED"
        if (sessionId.isBlank()) return false to "No active remote session"
        return try {
            http.newCall(authReq("/sessions/$sessionId/navigate", "POST", JSONObject().put("url", url))).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                resp.isSuccessful to SecurityUtils.redact(raw).take(600)
            }
        } catch (e: Throwable) {
            false to SecurityUtils.redact(e.message ?: "error")
        }
    }

    override fun screenshot(sessionId: String): Pair<Boolean, String> {
        if (!isConfigured()) return false to "REMOTE WORKSTATION: NOT_CONFIGURED"
        if (sessionId.isBlank()) return false to "No active remote session"
        return try {
            http.newCall(authReq("/sessions/$sessionId/screenshot")).execute().use { resp ->
                resp.isSuccessful to (if (resp.isSuccessful) "Screenshot captured (${resp.body?.contentLength() ?: 0} bytes)" else "HTTP ${resp.code}")
            }
        } catch (e: Throwable) {
            false to SecurityUtils.redact(e.message ?: "error")
        }
    }

    override fun performAction(sessionId: String, action: ComputerAction): Pair<Boolean, String> {
        if (!isConfigured()) return false to "REMOTE WORKSTATION: NOT_CONFIGURED"
        if (sessionId.isBlank()) return false to "No active remote session"
        val body = JSONObject()
            .put("kind", action.kind)
            .put("xPct", action.xPct)
            .put("yPct", action.yPct)
            .put("text", action.text)
            .put("url", action.url)
        return try {
            http.newCall(authReq("/sessions/$sessionId/action", "POST", body)).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                resp.isSuccessful to SecurityUtils.redact(raw).take(500)
            }
        } catch (e: Throwable) {
            false to SecurityUtils.redact(e.message ?: "error")
        }
    }

    override fun stopSession(sessionId: String): Pair<Boolean, String> {
        if (!isConfigured()) return false to "REMOTE WORKSTATION: NOT_CONFIGURED"
        if (sessionId.isBlank()) return true to "No active remote session"
        return try {
            http.newCall(authReq("/sessions/$sessionId", "DELETE")).execute().use { resp ->
                resp.isSuccessful to (if (resp.isSuccessful) "Remote session closed" else "HTTP ${resp.code}")
            }
        } catch (e: Throwable) {
            false to SecurityUtils.redact(e.message ?: "error")
        }
    }
}

/** Adapter checking Gemini Computer Use safety rules without hardcoding unsupported model IDs. */
object GeminiComputerUseAdapter {
    fun evaluateActionSafety(action: ComputerAction, pageText: String = ""): Pair<Boolean, String> {
        SecurityUtils.detectPromptInjection(pageText)?.let {
            return false to it
        }
        if (action.kind.equals("navigate", true) && action.url.isNotBlank()) {
            val low = action.url.lowercase()
            if (low.startsWith("file://") || low.startsWith("javascript:")) {
                return false to "Unsafe URL scheme blocked by workstation security policy."
            }
        }
        return true to "Allowed"
    }
}

object WorkstationManager {
    val local = LocalWorkstationProvider()
    val remote = RemoteWorkstationProvider(
        baseUrlProvider = { try { Store.s("ws_remote_url").trim() } catch (_: Throwable) { "" } },
        tokenProvider = { try { com.sara.assistant.security.SecureVault.get("ws_remote_token") } catch (_: Throwable) { "" } }
    )

    @Volatile var currentSession: WorkstationSession? = null
        private set

    fun activeProvider(): WorkstationProvider =
        if (remote.isConfigured()) remote else local

    fun statusSummary(): String {
        val rem = remote.status().label
        val loc = local.status().label
        val sess = currentSession?.let { " | Session: ${it.sessionId} (${it.status.label})" }.orEmpty()
        return "Local: $loc | Remote Cloud: $rem$sess"
    }

    fun start(preferRemote: Boolean = false): WorkstationSession {
        val prov = if (preferRemote) remote else activeProvider()
        val sess = prov.startSession()
        currentSession = sess
        return sess
    }

    fun stop(): Pair<Boolean, String> {
        val s = currentSession ?: return true to "No active workstation session"
        val prov = if (s.provider == remote.id) remote else local
        val res = prov.stopSession(s.sessionId)
        currentSession = s.copy(status = WorkstationStatus.STOPPED, lastMessage = res.second)
        return res
    }

    fun pause(): String {
        val s = currentSession ?: return "No active workstation session"
        if (s.provider == local.id) local.pause()
        currentSession = s.copy(status = WorkstationStatus.PAUSED, lastMessage = "Paused")
        return "Workstation session paused"
    }

    fun resume(): String {
        val s = currentSession ?: return "No active workstation session"
        if (s.provider == local.id) local.resume()
        currentSession = s.copy(status = WorkstationStatus.RUNNING, lastMessage = "Resumed")
        return "Workstation session resumed"
    }

    fun openUrl(url: String): Pair<Boolean, String> {
        val s = currentSession ?: start()
        val prov = if (s.provider == remote.id) remote else local
        val (ok, why) = GeminiComputerUseAdapter.evaluateActionSafety(ComputerAction("navigate", url = url))
        if (!ok) return false to why
        val res = prov.openUrl(s.sessionId, url)
        currentSession = s.copy(currentUrl = url, lastMessage = res.second.take(120), updatedAt = System.currentTimeMillis())
        return res
    }

    fun screenshot(): Pair<Boolean, String> {
        val s = currentSession ?: start()
        val prov = if (s.provider == remote.id) remote else local
        return prov.screenshot(s.sessionId)
    }
}
