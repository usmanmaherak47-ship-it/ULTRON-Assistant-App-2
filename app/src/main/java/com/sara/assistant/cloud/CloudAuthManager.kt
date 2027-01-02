package com.sara.assistant.cloud

import android.net.Uri
import com.sara.assistant.Store
import com.sara.assistant.security.SecureVault
import com.sara.assistant.security.SecurityUtils
import org.json.JSONObject

/**
 * Manages AIRA Cloud Backend session tokens (encrypted inside Android Keystore SecureVault),
 * PKCE handoff URL generation, and OAuth callback URI parsing.
 *
 * NOTE: Google refresh tokens NEVER leave the cloud backend or touch Android.
 */
object CloudAuthManager {
    private const val VAULT_ACCESS = "cloud_access_token"
    private const val VAULT_REFRESH = "cloud_refresh_token"
    private const val VAULT_VERIFIER = "cloud_pkce_verifier"
    private const val PREF_USER_EMAIL = "cloud_user_email"
    private const val PREF_USER_NAME = "cloud_user_name"

    val client = CloudBackendClient()

    fun accessToken(): String = try { SecureVault.get(VAULT_ACCESS) } catch (_: Throwable) { "" }
    fun refreshToken(): String = try { SecureVault.get(VAULT_REFRESH) } catch (_: Throwable) { "" }
    fun hasSession(): Boolean = accessToken().isNotBlank() || refreshToken().isNotBlank()
    fun userEmail(): String = try { Store.s(PREF_USER_EMAIL) } catch (_: Throwable) { "" }
    fun userName(): String = try { Store.s(PREF_USER_NAME) } catch (_: Throwable) { "" }

    /** Pure JVM-testable parser for `com.sara.assistant:/oauth2redirect?ticket=...`. */
    fun parseCallbackTicket(uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        if (!uriString.startsWith(CloudBackendConfig.OAUTH_REDIRECT_URI)) return null
        val qIdx = uriString.indexOf('?')
        if (qIdx < 0) return null
        val query = uriString.substring(qIdx + 1)
        for (part in query.split('&')) {
            val kv = part.split('=', limit = 2)
            if (kv.size == 2 && kv[0] == "ticket" && kv[1].isNotBlank()) {
                return kv[1]
            }
        }
        return null
    }

    /** Pure JVM-testable parser for `com.sara.assistant:/oauth2redirect?connected=facebook&status=ok`. */
    fun parseConnectedProvider(uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        if (!uriString.startsWith(CloudBackendConfig.OAUTH_REDIRECT_URI)) return null
        val qIdx = uriString.indexOf('?')
        if (qIdx < 0) return null
        val query = uriString.substring(qIdx + 1)
        var provider: String? = null
        var status: String? = null
        for (part in query.split('&')) {
            val kv = part.split('=', limit = 2)
            if (kv.size == 2) {
                if (kv[0] == "connected" && kv[1].isNotBlank()) provider = kv[1]
                if (kv[0] == "status") status = kv[1]
            }
        }
        return if (provider != null && (status == null || status == "ok")) provider else null
    }

    fun isCloudProviderConnected(provider: String): Boolean = try {
        hasSession() && Store.b("cloud_conn_$provider", false)
    } catch (_: Throwable) { false }

    fun setCloudProviderConnected(provider: String, connected: Boolean) {
        try { Store.put("cloud_conn_$provider", connected) } catch (_: Throwable) { }
    }

    fun syncConnectionsFromServer(): Pair<Boolean, String> {
        if (!CloudBackendConfig.isReady() || !hasSession()) return false to "Not connected to server"
        val res = client.connections()
        if (!res.ok || res.json == null) return false to res.message
        val arr = res.json.optJSONArray("providers") ?: return true to "Synced"
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val p = item.optString("provider")
            val st = item.optString("status")
            if (p.isNotBlank()) {
                setCloudProviderConnected(p, st == "CONNECTED")
                try { Store.put("cloud_cfg_$p", item.optBoolean("configured", false)) } catch (_: Throwable) { }
            }
        }
        return true to "Connectors synced"
    }

    fun isCloudProviderConfigured(provider: String): Boolean = try {
        Store.b("cloud_cfg_$provider", false)
    } catch (_: Throwable) { false }

    /** Builds backend Google OAuth start URL using PKCE S256 (identity scopes only at login). */
    fun buildLoginStartUrl(): String? {
        if (!CloudBackendConfig.isReady()) return null
        val verifier = SecurityUtils.randomUrlSafe(48)
        val challenge = SecurityUtils.pkceChallengeS256(verifier)
        SecureVault.put(VAULT_VERIFIER, verifier)
        return Uri.parse(CloudBackendConfig.baseUrl() + "/v1/auth/google/start").buildUpon()
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("redirect_uri", CloudBackendConfig.OAUTH_REDIRECT_URI)
            .build()
            .toString()
    }

    fun handleCallbackUri(uri: Uri?): Pair<Boolean, String> {
        val raw = uri?.toString() ?: return false to "Empty callback URI"
        parseConnectedProvider(raw)?.let { provider ->
            setCloudProviderConnected(provider, true)
            val pretty = provider.replaceFirstChar { it.uppercase() }
            return true to "$pretty connected!"
        }
        val ticket = parseCallbackTicket(raw) ?: return false to "Missing exchange ticket in callback URI"
        val verifier = try { SecureVault.get(VAULT_VERIFIER) } catch (_: Throwable) { "" }
        if (verifier.isBlank()) return false to "Missing PKCE verifier; restart sign-in."
        SecureVault.remove(VAULT_VERIFIER)
        val res = client.exchangeMobileTicket(ticket, verifier)
        if (!res.ok || res.json == null) return false to res.message
        saveSessionJson(res.json)
        setCloudProviderConnected("google", true)
        return true to "Signed in as ${userEmail().ifBlank { "Google user" }}"
    }

    fun refreshSession(): Pair<Boolean, String> {
        val rt = refreshToken()
        if (rt.isBlank()) return false to "No refresh session available"
        val res = client.refresh(rt)
        if (!res.ok || res.json == null) return false to res.message
        saveSessionJson(res.json)
        return true to "Session refreshed"
    }

    private fun saveSessionJson(j: JSONObject) {
        val at = j.optString("access_token")
        val rt = j.optString("refresh_token")
        if (at.isNotBlank()) SecureVault.put(VAULT_ACCESS, at)
        if (rt.isNotBlank()) SecureVault.put(VAULT_REFRESH, rt)
        j.optJSONObject("user")?.let { u ->
            Store.put(PREF_USER_EMAIL, u.optString("email"))
            Store.put(PREF_USER_NAME, u.optString("name"))
        }
    }

    fun clearSession() {
        SecureVault.remove(VAULT_ACCESS)
        SecureVault.remove(VAULT_REFRESH)
        SecureVault.remove(VAULT_VERIFIER)
        Store.put(PREF_USER_EMAIL, "")
        Store.put(PREF_USER_NAME, "")
        listOf("google", "youtube", "facebook", "instagram", "tiktok").forEach { setCloudProviderConnected(it, false) }
    }

    fun summaryLine(): String {
        val st = CloudBackendConfig.statusLabel()
        val email = userEmail()
        return if (email.isNotBlank() && hasSession()) "$st ($email)" else st
    }
}
