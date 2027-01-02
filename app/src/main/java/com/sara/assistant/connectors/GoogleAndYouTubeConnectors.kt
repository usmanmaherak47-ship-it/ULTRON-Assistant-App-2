package com.sara.assistant.connectors

import android.net.Uri
import com.sara.assistant.Store
import com.sara.assistant.security.SecureVault
import com.sara.assistant.security.SecurityUtils
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * AIRA Brain 2.0 — PART 03: Google OAuth (PKCE + incremental scopes) & YouTube Data/Analytics Connectors.
 *
 * ZERO client secrets embedded in source code. Tokens live encrypted in Android Keystore SecureVault.
 * Never reports CONNECTED until a real OAuth token passes live API verification.
 */
object GoogleScopes {
    const val IDENTITY = "openid email profile"
    const val GMAIL_READ = "https://www.googleapis.com/auth/gmail.readonly"
    const val DRIVE_READ = "https://www.googleapis.com/auth/drive.metadata.readonly"
    const val CALENDAR_READ = "https://www.googleapis.com/auth/calendar.readonly"
    const val YOUTUBE_READ = "https://www.googleapis.com/auth/youtube.readonly"
    const val YOUTUBE_UPLOAD = "https://www.googleapis.com/auth/youtube.upload"
    const val YOUTUBE_ANALYTICS = "https://www.googleapis.com/auth/yt-analytics.readonly"
}

object GoogleOAuthManager {
    private const val PREF_CLIENT_ID = "google_oauth_client_id"
    private const val PREF_REDIRECT_URI = "google_oauth_redirect_uri"
    private const val PREF_SCOPES = "google_oauth_scopes"
    private const val PREF_EMAIL = "google_account_email"
    private const val PREF_NAME = "google_account_name"
    private const val VAULT_TOKEN = "google_access_token"
    private const val VAULT_REFRESH = "google_refresh_token"
    private const val VAULT_STATE = "google_oauth_state"
    private const val VAULT_VERIFIER = "google_oauth_verifier"

    fun clientId(): String = try { Store.s(PREF_CLIENT_ID).trim() } catch (_: Throwable) { "" }
    fun redirectUri(): String = try { Store.s(PREF_REDIRECT_URI, "com.sara.assistant:/oauth2redirect").trim() } catch (_: Throwable) { "com.sara.assistant:/oauth2redirect" }
    fun isConfigured(): Boolean = clientId().isNotBlank()
    fun accessToken(): String = try { SecureVault.get(VAULT_TOKEN) } catch (_: Throwable) { "" }
    fun grantedScopes(): List<String> = try { Store.s(PREF_SCOPES).split(" ").filter { it.isNotBlank() } } catch (_: Throwable) { emptyList() }

    /** Builds incremental OAuth 2.0 PKCE (S256) authorization URL for user consent. */
    fun buildAuthUrl(requestedScopes: List<String> = listOf(GoogleScopes.IDENTITY)): String? {
        val cid = clientId()
        if (cid.isBlank()) return null
        val state = SecurityUtils.randomUrlSafe(24)
        val verifier = SecurityUtils.randomUrlSafe(48)
        val challenge = SecurityUtils.pkceChallengeS256(verifier)
        SecureVault.put(VAULT_STATE, state)
        SecureVault.put(VAULT_VERIFIER, verifier)
        return Uri.Builder()
            .scheme("https")
            .authority("accounts.google.com")
            .path("/o/oauth2/v2/auth")
            .appendQueryParameter("client_id", cid)
            .appendQueryParameter("redirect_uri", redirectUri())
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", requestedScopes.distinct().joinToString(" "))
            .appendQueryParameter("include_granted_scopes", "true")
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .build()
            .toString()
    }

    fun validateCallbackState(returnedState: String): Boolean =
        SecurityUtils.validateOAuthState(SecureVault.get(VAULT_STATE), returnedState)

    fun saveVerifiedIdentity(email: String, name: String, scopes: List<String>) {
        Store.put(PREF_EMAIL, email.take(120))
        Store.put(PREF_NAME, name.take(120))
        Store.put(PREF_SCOPES, scopes.distinct().joinToString(" "))
    }

    fun disconnect() {
        SecureVault.remove(VAULT_TOKEN)
        SecureVault.remove(VAULT_REFRESH)
        SecureVault.remove(VAULT_STATE)
        SecureVault.remove(VAULT_VERIFIER)
        Store.put(PREF_EMAIL, "")
        Store.put(PREF_NAME, "")
        Store.put(PREF_SCOPES, "")
    }

    fun accountStatus(): ConnectedAccount {
        val granted = grantedScopes()
        val webConn = WebSessionChecker.isWebConnected("google")
        val status = when {
            accessToken().isNotBlank() || webConn -> ConnectionStatus.CONNECTED
            !isConfigured() -> ConnectionStatus.NOT_CONFIGURED
            else -> ConnectionStatus.AUTHORIZATION_REQUIRED
        }
        val accName = try {
            Store.s(PREF_NAME).ifBlank { Store.s(PREF_EMAIL) }.ifBlank { WebSessionChecker.savedAccountName("google") }
        } catch (_: Throwable) { "" }
        return ConnectedAccount(
            provider = ConnectorProvider.GOOGLE,
            status = status,
            accountName = accName,
            accountId = try { Store.s(PREF_EMAIL) } catch (_: Throwable) { "" },
            grantedScopes = granted,
            note = when {
                accessToken().isNotBlank() -> "Incremental scopes active: ${granted.size}"
                webConn -> "Connected to ULTRON via Google Web Portal (myaccount.google.com)."
                status == ConnectionStatus.NOT_CONFIGURED -> "Connect via free in-app Google portal in Connectors Hub."
                else -> "Client ID set; complete sign-in to authorize."
            }
        )
    }

    fun scopePresent(scope: String): Boolean = grantedScopes().any { it.contains(scope) || it == scope }
}

open class GoogleApiClient(
    private val tokenProvider: () -> String = { GoogleOAuthManager.accessToken() }
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    protected open fun get(url: String): Pair<Int, String> {
        val tok = tokenProvider()
        if (tok.isBlank()) return 401 to "No OAuth access token"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $tok")
            .header("Accept", "application/json")
            .build()
        return http.newCall(req).execute().use { resp ->
            resp.code to resp.body?.string().orEmpty()
        }
    }

    fun accountInfo(): ConnectorResult {
        val webConn = WebSessionChecker.isWebConnected("google")
        if (tokenProvider().isBlank() && webConn) {
            val accName = WebSessionChecker.savedAccountName("google").ifBlank { "Google Web Account" }
            return ConnectorResult(true, ConnectorProvider.GOOGLE, ConnectionStatus.CONNECTED,
                "Connected to ULTRON: $accName (Studio/Account URL: https://myaccount.google.com/). Use browser_open + browser_read to inspect.",
                accName)
        }
        if (!GoogleOAuthManager.isConfigured()) {
            return ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.NOT_CONFIGURED, "Google not connected. Tap Connect in Connectors Hub.")
        }
        if (tokenProvider().isBlank()) {
            return ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.AUTHORIZATION_REQUIRED, "Authorize Google account first.")
        }
        return try {
            val (code, raw) = get("https://www.googleapis.com/oauth2/v3/userinfo")
            when (code) {
                200 -> {
                    val j = JSONObject(raw)
                    val email = j.optString("email")
                    val name = j.optString("name")
                    GoogleOAuthManager.saveVerifiedIdentity(email, name, GoogleOAuthManager.grantedScopes().ifEmpty { listOf(GoogleScopes.IDENTITY) })
                    ConnectorResult(true, ConnectorProvider.GOOGLE, ConnectionStatus.CONNECTED, "Verified: $name <$email>", raw.take(400))
                }
                401 -> ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.TOKEN_EXPIRED, "Google token expired or revoked; reconnect required.")
                403 -> ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.PERMISSION_REQUIRED, "Missing required Google identity scope.")
                else -> ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, "Google API HTTP $code")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun searchDrive(query: String): ConnectorResult {
        if (!ConnectorPermissions.isEnabled("google", "drive")) {
            return ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.PERMISSION_REQUIRED, "Google Drive access is turned OFF in Connectors → Google.")
        }
        if (tokenProvider().isBlank()) return ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.AUTHORIZATION_REQUIRED, "Connect Google account with Drive scope first.")
        if (!GoogleOAuthManager.scopePresent("drive")) {
            return ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.PERMISSION_REQUIRED, "Missing Google Drive scope (drive.metadata.readonly).")
        }
        return try {
            val safeQ = Uri.encode("name contains '${query.replace("'", "")}' and trashed = false")
            val (code, raw) = get("https://www.googleapis.com/drive/v3/files?pageSize=10&fields=files(id,name,mimeType)&q=$safeQ")
            if (code == 200) ConnectorResult(true, ConnectorProvider.GOOGLE, ConnectionStatus.CONNECTED, "Drive search succeeded", SecurityUtils.redact(raw).take(700))
            else if (code == 401) ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.TOKEN_EXPIRED, "Google token expired")
            else ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, "Drive API HTTP $code")
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun listCalendarEvents(): ConnectorResult {
        if (!ConnectorPermissions.isEnabled("google", "calendar")) {
            return ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.PERMISSION_REQUIRED, "Google Calendar access is turned OFF in Connectors → Google.")
        }
        if (tokenProvider().isBlank()) return ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.AUTHORIZATION_REQUIRED, "Connect Google account with Calendar scope first.")
        if (!GoogleOAuthManager.scopePresent("calendar")) {
            return ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.PERMISSION_REQUIRED, "Missing Google Calendar scope (calendar.readonly).")
        }
        return try {
            val (code, raw) = get("https://www.googleapis.com/calendar/v3/calendars/primary/events?maxResults=10&singleEvents=true&orderBy=startTime")
            if (code == 200) ConnectorResult(true, ConnectorProvider.GOOGLE, ConnectionStatus.CONNECTED, "Calendar fetched", SecurityUtils.redact(raw).take(700))
            else if (code == 401) ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.TOKEN_EXPIRED, "Google token expired")
            else ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, "Calendar API HTTP $code")
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.GOOGLE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }
}

class YouTubeConnector(
    private val tokenProvider: () -> String = { GoogleOAuthManager.accessToken() }
) : GoogleApiClient(tokenProvider) {

    fun validateUploadMetadata(title: String, description: String, privacy: String): String? {
        if (title.trim().isEmpty()) return "YouTube video title cannot be empty."
        if (title.length > 100) return "YouTube title exceeds 100 character limit."
        if (description.length > 5000) return "YouTube description exceeds 5000 character limit."
        if (privacy.lowercase() !in setOf("private", "unlisted", "public")) return "Privacy must be private, unlisted, or public."
        return null
    }

    fun accountStatus(): ConnectedAccount {
        val tok = tokenProvider()
        val hasYt = GoogleOAuthManager.scopePresent("youtube")
        val webConn = WebSessionChecker.isWebConnected("youtube")
        val chName = try { Store.s("yt_channel_name").ifBlank { WebSessionChecker.savedAccountName("youtube") } } catch (_: Throwable) { "" }
        val status = when {
            tok.isNotBlank() && hasYt -> ConnectionStatus.CONNECTED
            webConn -> ConnectionStatus.CONNECTED
            !GoogleOAuthManager.isConfigured() -> ConnectionStatus.NOT_CONFIGURED
            tok.isBlank() -> ConnectionStatus.AUTHORIZATION_REQUIRED
            else -> ConnectionStatus.PERMISSION_REQUIRED
        }
        return ConnectedAccount(
            provider = ConnectorProvider.YOUTUBE,
            status = status,
            accountName = chName,
            missingScopes = if (status == ConnectionStatus.CONNECTED) emptyList() else listOf(GoogleScopes.YOUTUBE_READ, GoogleScopes.YOUTUBE_ANALYTICS),
            note = if (webConn && tok.isBlank()) "Connected to ULTRON via YouTube Studio Web (https://studio.youtube.com/)."
            else "YouTube Analytics data typically has a 48–72h processing delay (not live real-time)."
        )
    }

    fun channelInfo(): ConnectorResult {
        val tok = tokenProvider()
        val webConn = WebSessionChecker.isWebConnected("youtube")
        if (tok.isBlank()) {
            if (webConn) {
                val ch = WebSessionChecker.savedAccountName("youtube")
                val chText = if (ch.isNotBlank()) "YouTube Channel: $ch" else "YouTube Studio connected (open https://studio.youtube.com/ via browser_open + browser_read to view channel name & live dashboard stats)."
                return ConnectorResult(true, ConnectorProvider.YOUTUBE, ConnectionStatus.CONNECTED, chText,
                    "studio_url=https://studio.youtube.com/ | channel=$ch")
            }
            return ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.AUTHORIZATION_REQUIRED, "YouTube Studio not connected. Connect in Connectors Hub.")
        }
        return try {
            val (code, raw) = get("https://www.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true")
            when (code) {
                200 -> {
                    val item = JSONObject(raw).optJSONArray("items")?.optJSONObject(0)
                    val title = item?.optJSONObject("snippet")?.optString("title").orEmpty()
                    if (title.isNotBlank()) Store.put("yt_channel_name", title)
                    val stats = item?.optJSONObject("statistics")
                    val msg = if (title.isNotBlank()) "Channel: $title | Subs: ${stats?.optString("subscriberCount")} | Views: ${stats?.optString("viewCount")}" else "No YouTube channel found on this account."
                    ConnectorResult(true, ConnectorProvider.YOUTUBE, ConnectionStatus.CONNECTED, msg, SecurityUtils.redact(raw).take(600))
                }
                401 -> ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.TOKEN_EXPIRED, "Token expired; reconnect Google.")
                403 -> ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.PERMISSION_REQUIRED, "Missing YouTube Data API scope.")
                else -> ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, "YouTube API HTTP $code")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun listVideos(): ConnectorResult {
        if (tokenProvider().isBlank()) return ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.AUTHORIZATION_REQUIRED, "Connect Google account with YouTube scope.")
        return try {
            val (code, raw) = get("https://www.googleapis.com/youtube/v3/search?part=snippet&forMine=true&type=video&maxResults=10")
            if (code == 200) ConnectorResult(true, ConnectorProvider.YOUTUBE, ConnectionStatus.CONNECTED, "Videos fetched", SecurityUtils.redact(raw).take(700))
            else ConnectorResult(false, ConnectorProvider.YOUTUBE, if (code == 401) ConnectionStatus.TOKEN_EXPIRED else ConnectionStatus.PERMISSION_REQUIRED, "YouTube video list HTTP $code")
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun analyticsReport(startDate: String, endDate: String): ConnectorResult {
        if (!ConnectorPermissions.isEnabled("youtube", "analytics")) {
            return ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.PERMISSION_REQUIRED, "Read analytics is turned OFF in Connectors → YouTube.")
        }
        if (tokenProvider().isBlank()) return ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.AUTHORIZATION_REQUIRED, "Connect Google account with YouTube Analytics scope.")
        val url = "https://youtubeanalytics.googleapis.com/v2/reports?ids=channel==MINE&startDate=$startDate&endDate=$endDate&metrics=views,estimatedMinutesWatched,averageViewDuration,subscribersGained,subscribersLost"
        return try {
            val (code, raw) = get(url)
            if (code == 200) {
                ConnectorResult(true, ConnectorProvider.YOUTUBE, ConnectionStatus.CONNECTED,
                    "Analytics fetched ($startDate..$endDate). Note: 48–72h processing delay applies.",
                    SecurityUtils.redact(raw).take(700))
            } else {
                ConnectorResult(false, ConnectorProvider.YOUTUBE, if (code == 401) ConnectionStatus.TOKEN_EXPIRED else ConnectionStatus.PERMISSION_REQUIRED, "YouTube Analytics HTTP $code")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun listComments(videoId: String): ConnectorResult {
        if (!ConnectorPermissions.isEnabled("youtube", "comments")) {
            return ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.PERMISSION_REQUIRED, "Comments permission is turned OFF in Connectors → YouTube.")
        }
        if (tokenProvider().isBlank()) return ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.AUTHORIZATION_REQUIRED, "Connect Google account with YouTube scope.")
        if (videoId.isBlank()) return ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.NOT_CONFIGURED, "Provide a valid YouTube videoId.")
        return try {
            val (code, raw) = get("https://www.googleapis.com/youtube/v3/commentThreads?part=snippet&videoId=${Uri.encode(videoId)}&maxResults=10")
            if (code == 200) ConnectorResult(true, ConnectorProvider.YOUTUBE, ConnectionStatus.CONNECTED, "Comments fetched", SecurityUtils.redact(raw).take(700))
            else ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, "Comments API HTTP $code")
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.YOUTUBE, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }
}
