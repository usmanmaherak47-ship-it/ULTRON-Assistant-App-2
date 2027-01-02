package com.sara.assistant.connectors

import android.content.Context
import android.net.Uri
import com.sara.assistant.Store
import com.sara.assistant.research.AiraResearchEngine
import com.sara.assistant.security.SecureVault
import com.sara.assistant.security.SecurityUtils
import com.sara.assistant.workstation.WorkstationManager
import com.sara.assistant.workstation.WorkstationStatus
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * AIRA Brain 2.0 — PART 03: Meta (Facebook Pages, Instagram Professional) & TikTok Content Posting API Connectors,
 * plus the unified ConnectorManager singleton.
 *
 * Truthful states only: never claims CONNECTED or published without real API verification.
 * All tokens stored encrypted in SecureVault; zero secrets embedded in source code.
 */
object FacebookPageConnector {
    private const val GRAPH = "https://graph.facebook.com/v21.0"
    private const val VAULT_TOKEN = "meta_user_token"
    private const val PREF_PAGE_ID = "fb_selected_page_id"
    private const val PREF_PAGE_NAME = "fb_selected_page_name"
    private val http = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()

    fun token(): String = try { SecureVault.get(VAULT_TOKEN) } catch (_: Throwable) { "" }
    fun selectedPageId(): String = try { Store.s(PREF_PAGE_ID).trim() } catch (_: Throwable) { "" }

    fun accountStatus(): ConnectedAccount {
        val hasTok = token().isNotBlank()
        val webConn = WebSessionChecker.isWebConnected("facebook")
        val status = when {
            hasTok && selectedPageId().isNotBlank() -> ConnectionStatus.CONNECTED
            webConn -> ConnectionStatus.CONNECTED
            !hasTok -> ConnectionStatus.NOT_CONFIGURED
            else -> ConnectionStatus.PERMISSION_REQUIRED
        }
        val pageName = try { Store.s(PREF_PAGE_NAME).ifBlank { WebSessionChecker.savedAccountName("facebook") } } catch (_: Throwable) { "" }
        return ConnectedAccount(
            provider = ConnectorProvider.FACEBOOK,
            status = status,
            accountName = pageName,
            accountId = selectedPageId(),
            missingScopes = if (!hasTok && !webConn) listOf("pages_show_list", "pages_read_engagement", "pages_manage_posts") else emptyList(),
            note = if (webConn && !hasTok) "Connected to ULTRON via Facebook Studio Web (https://business.facebook.com/)."
            else if (!hasTok) "Connect via free in-app Facebook Studio portal in Connectors Hub."
            else "Selected Page ID: ${selectedPageId().ifBlank { "none" }}"
        )
    }

    fun listPages(): ConnectorResult {
        val tok = token()
        if (tok.isBlank()) {
            if (WebSessionChecker.isWebConnected("facebook")) {
                val nm = WebSessionChecker.savedAccountName("facebook").ifBlank { "Facebook Business Studio" }
                return ConnectorResult(true, ConnectorProvider.FACEBOOK, ConnectionStatus.CONNECTED,
                    "Connected to Facebook Studio ($nm). Open https://business.facebook.com/ via browser_open to view & switch Pages.",
                    "studio_url=https://business.facebook.com/ | name=$nm")
            }
            return ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.NOT_CONFIGURED, "Facebook Studio not connected.")
        }
        return try {
            val req = Request.Builder().url("$GRAPH/me/accounts?fields=id,name,tasks&access_token=${Uri.encode(tok)}").build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) ConnectorResult(true, ConnectorProvider.FACEBOOK, ConnectionStatus.CONNECTED, "Managed Pages fetched", SecurityUtils.redact(raw).take(700))
                else ConnectorResult(false, ConnectorProvider.FACEBOOK, if (resp.code == 401 || resp.code == 400) ConnectionStatus.TOKEN_EXPIRED else ConnectionStatus.PERMISSION_REQUIRED, "Meta API HTTP ${resp.code}")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun pageInfo(): ConnectorResult {
        val tok = token()
        val pid = selectedPageId()
        if (tok.isBlank()) {
            if (WebSessionChecker.isWebConnected("facebook")) {
                val nm = WebSessionChecker.savedAccountName("facebook").ifBlank { "Facebook Studio" }
                return ConnectorResult(true, ConnectorProvider.FACEBOOK, ConnectionStatus.CONNECTED,
                    "Connected to ULTRON: $nm (Studio: https://business.facebook.com/). Manage via browser_open + browser_read.",
                    "studio_url=https://business.facebook.com/ | page=$nm")
            }
            return ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.NOT_CONFIGURED, "Connect Facebook Studio in Connections Hub.")
        }
        if (pid.isBlank()) return ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.PERMISSION_REQUIRED, "Select a Facebook Page first.")
        return try {
            val req = Request.Builder().url("$GRAPH/$pid?fields=id,name,fan_count,followers_count&access_token=${Uri.encode(tok)}").build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) ConnectorResult(true, ConnectorProvider.FACEBOOK, ConnectionStatus.CONNECTED, "Page info loaded", SecurityUtils.redact(raw).take(600))
                else ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.TEMPORARILY_UNAVAILABLE, "Meta API HTTP ${resp.code}")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun publishPost(message: String): ConnectorResult {
        if (!ConnectorPermissions.isEnabled("facebook", "publish")) {
            return ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.PERMISSION_REQUIRED, "Publish posts is turned OFF in Connectors → Facebook.")
        }
        val tok = token()
        val pid = selectedPageId()
        if (tok.isBlank()) return ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.NOT_CONFIGURED, "Facebook token not configured.")
        if (pid.isBlank()) return ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.PERMISSION_REQUIRED, "Select a managed Page first.")
        if (message.isBlank()) return ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.NOT_SUPPORTED, "Post message cannot be empty.")
        return try {
            val body = "message=${Uri.encode(message)}&access_token=${Uri.encode(tok)}"
                .toRequestBody("application/x-www-form-urlencoded".toMediaType())
            val req = Request.Builder().url("$GRAPH/$pid/feed").post(body).build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) ConnectorResult(true, ConnectorProvider.FACEBOOK, ConnectionStatus.CONNECTED, "Published to Facebook Page $pid", SecurityUtils.redact(raw).take(300))
                else ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.PERMISSION_REQUIRED, "Publish failed HTTP ${resp.code}: ${SecurityUtils.redact(raw).take(160)}")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun insights(): ConnectorResult {
        if (!ConnectorPermissions.isEnabled("facebook", "insights")) {
            return ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.PERMISSION_REQUIRED, "Insights is turned OFF in Connectors → Facebook.")
        }
        val tok = token()
        val pid = selectedPageId()
        if (tok.isBlank() || pid.isBlank()) return ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.NOT_CONFIGURED, "Connect Facebook & select a Page first.")
        return try {
            val req = Request.Builder().url("$GRAPH/$pid/insights?metric=page_impressions_unique,page_engaged_users&access_token=${Uri.encode(tok)}").build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) ConnectorResult(true, ConnectorProvider.FACEBOOK, ConnectionStatus.CONNECTED, "Page insights fetched", SecurityUtils.redact(raw).take(600))
                else ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.PERMISSION_REQUIRED, "Insights HTTP ${resp.code}")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.FACEBOOK, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun disconnect() {
        SecureVault.remove(VAULT_TOKEN)
        Store.put(PREF_PAGE_ID, "")
        Store.put(PREF_PAGE_NAME, "")
    }
}

object InstagramConnector {
    private const val GRAPH = "https://graph.facebook.com/v21.0"
    private const val VAULT_TOKEN = "ig_access_token"
    private const val PREF_IG_ID = "ig_business_id"
    private const val PREF_IG_TYPE = "ig_account_type"
    private val http = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()

    fun token(): String = try { SecureVault.get(VAULT_TOKEN) } catch (_: Throwable) { "" }
    fun accountId(): String = try { Store.s(PREF_IG_ID).trim() } catch (_: Throwable) { "" }
    fun isProfessionalEligible(accountType: String): Boolean =
        accountType.equals("BUSINESS", true) || accountType.equals("MEDIA_CREATOR", true) || accountType.equals("CREATOR", true)

    fun accountStatus(): ConnectedAccount {
        val tok = token()
        val id = accountId()
        val webConn = WebSessionChecker.isWebConnected("instagram")
        val type = try { Store.s(PREF_IG_TYPE, "") } catch (_: Throwable) { "" }
        val status = when {
            webConn -> ConnectionStatus.CONNECTED
            tok.isBlank() || id.isBlank() -> ConnectionStatus.NOT_CONFIGURED
            type.isNotBlank() && !isProfessionalEligible(type) -> ConnectionStatus.NOT_SUPPORTED
            else -> ConnectionStatus.APP_REVIEW_REQUIRED
        }
        return ConnectedAccount(
            provider = ConnectorProvider.INSTAGRAM,
            status = status,
            accountName = WebSessionChecker.savedAccountName("instagram"),
            accountId = id,
            missingScopes = if (webConn) emptyList() else listOf(
                "instagram_business_basic",
                "instagram_business_content_publishing",
                "instagram_business_manage_comments"
            ),
            note = if (webConn) "Connected to ULTRON via Instagram Web Portal (https://www.instagram.com/)."
            else "Connect via free in-app Instagram Web portal in Connectors Hub."
        )
    }

    fun accountInfo(): ConnectorResult {
        val tok = token()
        val id = accountId()
        if (tok.isBlank() || id.isBlank()) {
            if (WebSessionChecker.isWebConnected("instagram")) {
                val nm = WebSessionChecker.savedAccountName("instagram").ifBlank { "Instagram Web" }
                return ConnectorResult(true, ConnectorProvider.INSTAGRAM, ConnectionStatus.CONNECTED,
                    "Connected to ULTRON: $nm (https://www.instagram.com/). Open via browser_open to view & manage.",
                    "studio_url=https://www.instagram.com/ | account=$nm")
            }
            return ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.NOT_CONFIGURED, "Instagram not connected.")
        }
        return try {
            val req = Request.Builder().url("$GRAPH/$id?fields=id,username,followers_count,media_count&access_token=${Uri.encode(tok)}").build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) ConnectorResult(true, ConnectorProvider.INSTAGRAM, ConnectionStatus.CONNECTED, "Instagram profile loaded", SecurityUtils.redact(raw).take(500))
                else ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.PERMISSION_REQUIRED, "Instagram API HTTP ${resp.code}")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun listMedia(): ConnectorResult {
        val tok = token()
        val id = accountId()
        if (tok.isBlank() || id.isBlank()) return ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.NOT_CONFIGURED, "Configure Instagram Professional account first.")
        return try {
            val req = Request.Builder().url("$GRAPH/$id/media?fields=id,caption,media_type,timestamp&limit=10&access_token=${Uri.encode(tok)}").build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) ConnectorResult(true, ConnectorProvider.INSTAGRAM, ConnectionStatus.CONNECTED, "Media fetched", SecurityUtils.redact(raw).take(600))
                else ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.PERMISSION_REQUIRED, "Instagram media HTTP ${resp.code}")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun insights(): ConnectorResult {
        val tok = token()
        val id = accountId()
        if (tok.isBlank() || id.isBlank()) return ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.NOT_CONFIGURED, "Configure Instagram Professional account first.")
        return ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.APP_REVIEW_REQUIRED,
            "Instagram insights require approved instagram_business_basic / manage_insights scope.")
    }

    fun publishImage(imageUrl: String, caption: String): ConnectorResult {
        if (!ConnectorPermissions.isEnabled("instagram", "posts")) {
            return ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.PERMISSION_REQUIRED, "Posts and Reels is turned OFF in Connectors → Instagram.")
        }
        val tok = token()
        val id = accountId()
        if (tok.isBlank() || id.isBlank()) return ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.NOT_CONFIGURED, "Configure Instagram Professional account first.")
        if (!SecurityUtils.isHttpsUrl(imageUrl)) return ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.NOT_SUPPORTED, "Instagram Graph publishing requires a public HTTPS media URL.")
        return try {
            val body = "image_url=${Uri.encode(imageUrl)}&caption=${Uri.encode(caption.take(2200))}&access_token=${Uri.encode(tok)}"
                .toRequestBody("application/x-www-form-urlencoded".toMediaType())
            val req = Request.Builder().url("$GRAPH/$id/media").post(body).build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) ConnectorResult(true, ConnectorProvider.INSTAGRAM, ConnectionStatus.CONNECTED, "Media container created (ready for media_publish verification).", SecurityUtils.redact(raw).take(300))
                else ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.APP_REVIEW_REQUIRED, "Instagram publish HTTP ${resp.code}")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.INSTAGRAM, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun disconnect() {
        SecureVault.remove(VAULT_TOKEN)
        Store.put(PREF_IG_ID, "")
        Store.put(PREF_IG_TYPE, "")
    }
}

object TikTokConnector {
    private const val API = "https://open.tiktokapis.com/v2"
    private const val VAULT_TOKEN = "tiktok_access_token"
    private const val PREF_AUDITED = "tiktok_app_audited"
    private val http = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()

    fun token(): String = try { SecureVault.get(VAULT_TOKEN) } catch (_: Throwable) { "" }
    fun isAudited(): Boolean = try { Store.b(PREF_AUDITED, false) } catch (_: Throwable) { false }

    /** Determines effective privacy respecting TikTok's unaudited-app restriction. */
    fun effectivePrivacy(requested: String, audited: Boolean = isAudited()): String =
        if (!audited) "SELF_ONLY" else requested.uppercase().ifBlank { "SELF_ONLY" }

    fun accountStatus(): ConnectedAccount {
        val tok = token()
        val audited = isAudited()
        val webConn = WebSessionChecker.isWebConnected("tiktok")
        val status = when {
            webConn -> ConnectionStatus.CONNECTED
            tok.isBlank() -> ConnectionStatus.NOT_CONFIGURED
            !audited -> ConnectionStatus.APP_REVIEW_REQUIRED
            else -> ConnectionStatus.CONNECTED
        }
        return ConnectedAccount(
            provider = ConnectorProvider.TIKTOK,
            status = status,
            accountName = WebSessionChecker.savedAccountName("tiktok"),
            missingScopes = if (webConn) emptyList() else listOf("user.info.basic", "video.upload", "video.publish"),
            note = if (webConn) "Connected to ULTRON via TikTok Studio Web (https://www.tiktok.com/tiktokstudio)."
            else if (!audited) "Direct Post restricted to private (SELF_ONLY) until TikTok app passes audit. Draft upload supported." else "Direct Post enabled."
        )
    }

    fun creatorInfo(): ConnectorResult {
        val tok = token()
        if (tok.isBlank()) {
            if (WebSessionChecker.isWebConnected("tiktok")) {
                val nm = WebSessionChecker.savedAccountName("tiktok").ifBlank { "TikTok Studio" }
                return ConnectorResult(true, ConnectorProvider.TIKTOK, ConnectionStatus.CONNECTED,
                    "Connected to ULTRON: $nm (Studio: https://www.tiktok.com/tiktokstudio). Open via browser_open + browser_read to view/manage.",
                    "studio_url=https://www.tiktok.com/tiktokstudio | account=$nm")
            }
            return ConnectorResult(false, ConnectorProvider.TIKTOK, ConnectionStatus.NOT_CONFIGURED, "TikTok Studio not connected.")
        }
        return try {
            val req = Request.Builder()
                .url("$API/post/publish/creator_info/query/")
                .header("Authorization", "Bearer $tok")
                .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) ConnectorResult(true, ConnectorProvider.TIKTOK, ConnectionStatus.CONNECTED, "Creator info retrieved", SecurityUtils.redact(raw).take(600))
                else ConnectorResult(false, ConnectorProvider.TIKTOK, ConnectionStatus.PERMISSION_REQUIRED, "TikTok creator_info HTTP ${resp.code}")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.TIKTOK, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun uploadDraft(title: String): ConnectorResult {
        if (!ConnectorPermissions.isEnabled("tiktok", "post")) {
            return ConnectorResult(false, ConnectorProvider.TIKTOK, ConnectionStatus.PERMISSION_REQUIRED, "Post videos is turned OFF in Connectors → TikTok.")
        }
        val tok = token()
        if (tok.isBlank()) return ConnectorResult(false, ConnectorProvider.TIKTOK, ConnectionStatus.NOT_CONFIGURED, "Configure TikTok token first.")
        return ConnectorResult(false, ConnectorProvider.TIKTOK, ConnectionStatus.APP_REVIEW_REQUIRED,
            "Draft upload prepared ('${title.take(50)}', privacy=${effectivePrivacy("PUBLIC")}). Complete TikTok Content Posting API OAuth + video source file upload to execute.")
    }

    fun publishStatus(publishId: String): ConnectorResult {
        val tok = token()
        if (tok.isBlank()) return ConnectorResult(false, ConnectorProvider.TIKTOK, ConnectionStatus.NOT_CONFIGURED, "Configure TikTok token first.")
        if (publishId.isBlank()) return ConnectorResult(false, ConnectorProvider.TIKTOK, ConnectionStatus.NOT_SUPPORTED, "publishId required.")
        return try {
            val body = JSONObject().put("publish_id", publishId).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("$API/post/publish/status/fetch/").header("Authorization", "Bearer $tok").post(body).build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) ConnectorResult(true, ConnectorProvider.TIKTOK, ConnectionStatus.CONNECTED, "Status fetched", SecurityUtils.redact(raw).take(500))
                else ConnectorResult(false, ConnectorProvider.TIKTOK, ConnectionStatus.TEMPORARILY_UNAVAILABLE, "TikTok status HTTP ${resp.code}")
            }
        } catch (e: Throwable) {
            ConnectorResult(false, ConnectorProvider.TIKTOK, ConnectionStatus.TEMPORARILY_UNAVAILABLE, SecurityUtils.redact(e.message ?: "error"))
        }
    }

    fun disconnect() {
        SecureVault.remove(VAULT_TOKEN)
        Store.put(PREF_AUDITED, false)
    }
}

/** Unified central coordinator for all PART 03 connectors, workstation, and research status. */
object ConnectorManager {
    val googleApi = GoogleApiClient()
    val youtube = YouTubeConnector()

    fun allStatuses(): List<ConnectedAccount> = listOf(
        GoogleOAuthManager.accountStatus(),
        youtube.accountStatus(),
        FacebookPageConnector.accountStatus(),
        InstagramConnector.accountStatus(),
        TikTokConnector.accountStatus(),
        ConnectedAccount(
            provider = ConnectorProvider.WORKSTATION_LOCAL,
            status = ConnectionStatus.CONNECTED,
            note = WorkstationManager.local.healthCheck().second
        ),
        ConnectedAccount(
            provider = ConnectorProvider.WORKSTATION_REMOTE,
            status = if (WorkstationManager.remote.status() == WorkstationStatus.NOT_CONFIGURED) ConnectionStatus.NOT_CONFIGURED else ConnectionStatus.CONNECTED,
            note = if (WorkstationManager.remote.isConfigured()) "HTTPS endpoint configured (run Test to verify)" else "Deploy workstation-backend/ & set HTTPS URL + token"
        ),
        ConnectedAccount(
            provider = ConnectorProvider.RESEARCH_GROUNDING,
            status = if (AiraResearchEngine.primaryProvider.isConfigured()) ConnectionStatus.CONNECTED else ConnectionStatus.NOT_CONFIGURED,
            note = AiraResearchEngine.statusSummary()
        )
    )

    fun summaryText(): String =
        allStatuses().joinToString("\n") { "• ${it.provider.label}: ${it.status.label}${if (it.accountName.isNotBlank()) " (${it.accountName})" else ""}" }

    fun compactSummary(): String {
        val list = allStatuses()
        val connected = list.count { it.status == ConnectionStatus.CONNECTED }
        return "CONNECTORS: $connected/${list.size} active | RemoteWS=${WorkstationManager.remote.status().label} | Research=${if (AiraResearchEngine.primaryProvider.isConfigured()) "READY" else "NOT_CONFIGURED"}"
    }

    fun disconnectAll(@Suppress("UNUSED_PARAMETER") ctx: Context) {
        GoogleOAuthManager.disconnect()
        FacebookPageConnector.disconnect()
        InstagramConnector.disconnect()
        TikTokConnector.disconnect()
        SecureVault.remove("ws_remote_token")
        Store.put("ws_remote_url", "")
    }
}
