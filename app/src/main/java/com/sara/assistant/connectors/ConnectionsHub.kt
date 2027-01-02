package com.sara.assistant.connectors

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.SettingsObsidian
import com.sara.assistant.Store
import com.sara.assistant.WebAgent
import com.sara.assistant.cloud.CloudAuthManager

/**
 * Pure JVM-testable verifier for direct in-app browser & Creator Studio login sessions.
 * Uses the same WebView CookieManager shared with ULTRON's Browser Agent (WebAgent),
 * so connecting Google, YouTube Studio, Facebook Studio, Instagram, and TikTok Studio
 * is 100% free with zero credit card or external server required.
 */
object WebSessionChecker {
    private const val CLEAN_MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private const val CLEAN_STUDIO_UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val BLOCKED_EXTERNAL_SCHEMES = setOf(
        "intent", "fb", "fbapi", "fbauth", "fbauth2", "fbshareextension",
        "instagram", "youtube", "vnd.youtube", "tiktok", "snssdk1233", "snssdk1180",
        "musically", "market"
    )

    fun loginUrl(providerKey: String): String = when (providerKey.lowercase()) {
        "google" -> "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmyaccount.google.com%2F"
        "youtube" -> "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fstudio.youtube.com%2F"
        "facebook" -> "https://m.facebook.com/login.php?next=https%3A%2F%2Fbusiness.facebook.com%2F"
        "instagram" -> "https://www.instagram.com/accounts/login/"
        "tiktok" -> "https://www.tiktok.com/login?redirect_url=https%3A%2F%2Fwww.tiktok.com%2Ftiktokstudio"
        else -> "https://www.google.com/"
    }

    /** Creator / Business Studio URL managed inside ULTRON's in-app Browser. */
    fun studioUrl(providerKey: String): String = when (providerKey.lowercase()) {
        "google" -> "https://myaccount.google.com/"
        "youtube" -> "https://studio.youtube.com/"
        "facebook" -> "https://business.facebook.com/"
        "instagram" -> "https://www.instagram.com/"
        "tiktok" -> "https://www.tiktok.com/tiktokstudio"
        else -> "https://www.google.com/"
    }

    fun cookieUrls(providerKey: String): List<String> = when (providerKey.lowercase()) {
        "google" -> listOf("https://accounts.google.com", "https://myaccount.google.com", "https://www.google.com")
        "youtube" -> listOf("https://studio.youtube.com", "https://m.youtube.com", "https://www.youtube.com", "https://accounts.google.com")
        "facebook" -> listOf("https://business.facebook.com", "https://m.facebook.com", "https://www.facebook.com")
        "instagram" -> listOf("https://www.instagram.com")
        "tiktok" -> listOf("https://www.tiktok.com", "https://www.tiktok.com/tiktokstudio", "https://m.tiktok.com")
        else -> emptyList()
    }

    /** Prevents external social apps (Facebook/YouTube/Instagram/TikTok) from hijacking in-app Studio flows. */
    fun isBlockedAppScheme(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        val raw = uriString.trim().lowercase()
        val colon = raw.indexOf(':')
        if (colon <= 0) return false
        val scheme = raw.substring(0, colon)
        if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "blob" || scheme == "data") return false
        if (scheme in BLOCKED_EXTERNAL_SCHEMES || scheme.startsWith("snssdk")) return true
        return true
    }

    /** Pref key storing the user-visible channel/page/username for each provider. */
    fun accountPrefKey(providerKey: String): String = when (providerKey.lowercase()) {
        "google" -> "google_account_name"
        "youtube" -> "yt_channel_name"
        "facebook" -> "fb_selected_page_name"
        "instagram" -> "ig_username"
        "tiktok" -> "tiktok_username"
        else -> "web_acc_${providerKey.lowercase()}"
    }

    fun savedAccountName(providerKey: String): String = try {
        val primary = Store.s(accountPrefKey(providerKey)).trim()
        if (primary.isNotBlank()) primary
        else if (providerKey.equals("google", true)) Store.s("google_account_email").trim()
        else ""
    } catch (_: Throwable) { "" }

    fun saveAccountName(providerKey: String, accountName: String) {
        val clean = sanitizeExtractedName(providerKey, accountName)
        if (clean.isBlank()) return
        try { Store.put(accountPrefKey(providerKey), clean) } catch (_: Throwable) { }
    }

    /** Strips boilerplate Studio page suffixes from extracted titles/headings. */
    fun sanitizeExtractedName(providerKey: String, raw: String): String {
        var s = raw.replace(Regex("[\\r\\n]+"), " ").replace(Regex("\\s+"), " ").trim()
        if (s.isBlank()) return ""
        val ignoreSet = setOf(
            "youtube studio", "studio", "youtube", "sign in", "log in", "login",
            "facebook", "meta business suite", "instagram", "tiktok", "tiktok studio",
            "google account", "accounts"
        )
        if (s.lowercase() in ignoreSet) return ""
        s = when (providerKey.lowercase()) {
            "youtube" -> s.removeSuffix(" - YouTube Studio").removeSuffix(" - YouTube").trim()
            "facebook" -> s.removeSuffix(" - Meta Business Suite").removeSuffix(" | Facebook").trim()
            "instagram" -> s.removeSuffix(" • Instagram photos and videos").removeSuffix(" - Instagram").trim()
            "tiktok" -> s.removeSuffix(" | TikTok").removeSuffix(" - TikTok Studio").trim()
            else -> s
        }
        return if (s.lowercase() in ignoreSet) "" else s.take(90)
    }

    private fun parseCookies(rawCookieHeader: String?): Map<String, String> {
        if (rawCookieHeader.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in rawCookieHeader.split(';')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val name = part.substring(0, eq).trim()
            val value = part.substring(eq + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty() && value != "\"\"") {
                out[name] = value
            }
        }
        return out
    }

    /** True only when real authenticated session cookies exist for the given provider. */
    fun hasLoginCookies(providerKey: String, rawCookieHeader: String?): Boolean {
        val c = parseCookies(rawCookieHeader)
        if (c.isEmpty()) return false
        return when (providerKey.lowercase()) {
            "facebook" -> {
                val uid = c["c_user"]
                !uid.isNullOrBlank() && uid != "0" && !c["xs"].isNullOrBlank()
            }
            "instagram" -> !c["sessionid"].isNullOrBlank() ||
                (!c["ds_user_id"].isNullOrBlank() && !c["rur"].isNullOrBlank() && !c["csrftoken"].isNullOrBlank())
            "tiktok" -> !c["sessionid"].isNullOrBlank() ||
                !c["sid_tt"].isNullOrBlank() ||
                !c["uid_tt"].isNullOrBlank() ||
                !c["sessionid_ss"].isNullOrBlank() ||
                !c["sid_guard"].isNullOrBlank() ||
                !c["cmpl_token"].isNullOrBlank()
            "google", "youtube" -> !c["SID"].isNullOrBlank() ||
                !c["SAPISID"].isNullOrBlank() ||
                !c["__Secure-1PSID"].isNullOrBlank() ||
                !c["__Secure-3PSID"].isNullOrBlank() ||
                !c["LOGIN_INFO"].isNullOrBlank()
            else -> false
        }
    }

    fun isWebFlagged(providerKey: String): Boolean = try {
        Store.b("web_conn_${providerKey.lowercase()}", false)
    } catch (_: Throwable) { false }

    fun setWebFlagged(providerKey: String, connected: Boolean) {
        try { Store.put("web_conn_${providerKey.lowercase()}", connected) } catch (_: Throwable) { }
    }

    fun hasLiveCookies(providerKey: String): Boolean {
        return try {
            val cm = CookieManager.getInstance() ?: return false
            val combined = cookieUrls(providerKey)
                .mapNotNull { cm.getCookie(it) }
                .filter { it.isNotBlank() }
                .joinToString("; ")
            hasLoginCookies(providerKey, combined)
        } catch (_: Throwable) {
            false
        }
    }

    fun isWebConnected(providerKey: String): Boolean {
        if (!isWebFlagged(providerKey)) return false
        // Either live WebView cookies exist OR user saved verified account identity from Studio
        return hasLiveCookies(providerKey) || savedAccountName(providerKey).isNotBlank()
    }

    fun clearWebSession(providerKey: String) {
        setWebFlagged(providerKey, false)
        try { Store.put(accountPrefKey(providerKey), "") } catch (_: Throwable) { }
        try {
            val cm = CookieManager.getInstance() ?: return
            val expireKeys = when (providerKey.lowercase()) {
                "facebook" -> listOf("c_user", "xs", "fr", "sb")
                "instagram" -> listOf("sessionid", "ds_user_id", "csrftoken")
                "tiktok" -> listOf("sessionid", "sid_tt", "uid_tt", "sessionid_ss", "sid_guard", "cmpl_token")
                "google", "youtube" -> listOf("SID", "SAPISID", "__Secure-1PSID", "__Secure-3PSID", "HSID", "SSID", "LOGIN_INFO")
                else -> emptyList()
            }
            for (u in cookieUrls(providerKey)) {
                for (k in expireKeys) {
                    cm.setCookie(u, "$k=; Max-Age=0; Path=/")
                }
            }
            cm.flush()
        } catch (_: Throwable) { }
    }

    fun userAgent(): String = CLEAN_MOBILE_UA
    fun studioUserAgent(): String = CLEAN_STUDIO_UA

    /** Builds safe JS snippet to scrape channel/page/username on Studio/Account pages. */
    fun extractIdentityJs(providerKey: String): String = when (providerKey.lowercase()) {
        "youtube" -> """
            (function(){try{
              var c=document.querySelector('#channel-title, ytcp-entity-name, .channel-name, #entity-name, yt-formatted-string#text.ytd-channel-name');
              var t=(c&&c.innerText)||'';
              if(!t&&document.title&&document.title.indexOf('YouTube Studio')>=0){
                var m=document.title.split(' - ');if(m.length>1)t=m[0];
              }
              var h=document.querySelector('a[href*="/@"], #channel-handle');
              var handle=(h&&h.innerText)||'';
              return (t||handle||'').trim();
            }catch(e){return ''}})()
        """.trimIndent()
        "facebook" -> """
            (function(){try{
              var c=document.querySelector('[aria-label*="Account switcher"] span, [data-testid="page_name"], h1, [role="banner"] a[aria-label]');
              return ((c&&(c.innerText||c.getAttribute('aria-label')))||document.title||'').trim();
            }catch(e){return ''}})()
        """.trimIndent()
        "instagram" -> """
            (function(){try{
              var m=document.querySelector('a[href^="/"][role="link"] span, header h2, meta[property="og:title"]');
              var t=m?(m.content||m.innerText||''):'';
              if(!t){var u=location.pathname.replace(/\//g,'');if(u&&u!=='accounts'&&u!=='explore')t='@'+u;}
              return t.trim();
            }catch(e){return ''}})()
        """.trimIndent()
        "tiktok" -> """
            (function(){try{
              var c=document.querySelector('[data-e2e="profile-icon"], [class*="UserName"], [class*="nickname"], [data-tt="Header_username"]');
              var t=(c&&c.innerText)||'';
              return t.trim();
            }catch(e){return ''}})()
        """.trimIndent()
        else -> """
            (function(){try{
              var c=document.querySelector('[data-email], .gb_d, h1');
              return ((c&&(c.getAttribute('data-email')||c.innerText))||'').trim();
            }catch(e){return ''}})()
        """.trimIndent()
    }
}

/**
 * Clean, minimal Connectors screen (Muse/Manus style: "Connected to ULTRON").
 * Every service signs in directly inside ULTRON's built-in Studio Web Portal (100% free,
 * zero external native app launches), extracts channel/account identity, and exposes
 * 1-tap Open Studio inside ULTRON Browser.
 */
object ConnectionsHub {

    private data class ConnectorEntry(
        val key: String,
        val title: String,
        val studioLabel: String,
        val accentHex: Int,
        val glyph: String,
        val provider: ConnectorProvider
    )

    private val entries = listOf(
        ConnectorEntry("google", "Google", "Google Account", 0xFF4285F4.toInt(), "G", ConnectorProvider.GOOGLE),
        ConnectorEntry("youtube", "YouTube Studio", "YT Studio", 0xFFFF0033.toInt(), "▶", ConnectorProvider.YOUTUBE),
        ConnectorEntry("facebook", "Facebook Studio", "FB Studio", 0xFF1877F2.toInt(), "f", ConnectorProvider.FACEBOOK),
        ConnectorEntry("instagram", "Instagram", "IG Web", 0xFFE1306C.toInt(), "◎", ConnectorProvider.INSTAGRAM),
        ConnectorEntry("tiktok", "TikTok Studio", "TT Studio", 0xFF25F4EE.toInt(), "♪", ConnectorProvider.TIKTOK),
    )

    fun connectedCount(): Int {
        val localStatuses = try {
            ConnectorManager.allStatuses().associateBy { it.provider }
        } catch (_: Throwable) { emptyMap() }
        return entries.count { entry ->
            CloudAuthManager.isCloudProviderConnected(entry.key) ||
                WebSessionChecker.isWebConnected(entry.key) ||
                localStatuses[entry.provider]?.status == ConnectionStatus.CONNECTED
        }
    }

    fun build(
        ctx: Context,
        onRefresh: () -> Unit,
        @Suppress("UNUSED_PARAMETER") onOpenAiSettings: () -> Unit = {},
        @Suppress("UNUSED_PARAMETER") onOpenCloudBackend: () -> Unit = {},
        onOpenStudioInBrowser: (String) -> Unit = { url -> WebAgent.userLoad(url) }
    ): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

        val root = ScrollView(ctx).apply { isFillViewport = true }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }
        root.addView(col)

        col.addView(TextView(ctx).apply {
            text = "Connected to ULTRON • 100% Free Studio Web Portals (YouTube Studio, FB Studio, IG, TikTok Studio)"
            textSize = 12f
            setTextColor(SettingsObsidian.TEXT_MUTED)
            setPadding(dp(4), dp(2), dp(4), dp(12))
        })

        val localStatuses = try {
            ConnectorManager.allStatuses().associateBy { it.provider }
        } catch (_: Throwable) { emptyMap() }

        fun isConnected(entry: ConnectorEntry): Boolean {
            if (CloudAuthManager.isCloudProviderConnected(entry.key)) return true
            if (WebSessionChecker.isWebConnected(entry.key)) return true
            return localStatuses[entry.provider]?.status == ConnectionStatus.CONNECTED
        }

        fun openWebLoginDialog(entry: ConnectorEntry, startUrl: String = WebSessionChecker.loginUrl(entry.key)) {
            ConnectorSyncEngine.openWebConnectDialog(
                ctx = ctx,
                providerKey = entry.key,
                title = entry.title,
                studioLabel = entry.studioLabel,
                onConnected = { onRefresh() },
                onFallbackInAppBrowser = { onOpenStudioInBrowser(startUrl) }
            )
        }

        fun handleConnect(entry: ConnectorEntry) {
            // 100% Free Built-In ULTRON Studio Web Flow — never launches external native apps
            openWebLoginDialog(entry, WebSessionChecker.loginUrl(entry.key))
        }

        fun handleDisconnect(entry: ConnectorEntry) {
            AlertDialog.Builder(ctx)
                .setTitle("Disconnect ${entry.title}?")
                .setMessage("Remove ${entry.title} from ULTRON?")
                .setPositiveButton("Disconnect") { _, _ ->
                    when (entry.key) {
                        "google" -> GoogleOAuthManager.disconnect()
                        "facebook" -> FacebookPageConnector.disconnect()
                        "instagram" -> InstagramConnector.disconnect()
                        "tiktok" -> TikTokConnector.disconnect()
                    }
                    WebSessionChecker.clearWebSession(entry.key)
                    CloudAuthManager.setCloudProviderConnected(entry.key, false)
                    toast("${entry.title} disconnected")
                    onRefresh()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        for (entry in entries) {
            val connected = isConnected(entry)
            val accLabel = WebSessionChecker.savedAccountName(entry.key)
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SettingsObsidian.cardBg(radiusPx = dp(16).toFloat())
                setPadding(dp(14), dp(12), dp(12), dp(12))
            }

            row.addView(TextView(ctx).apply {
                text = entry.glyph
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(entry.accentHex)
                }
            }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(14) })

            val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            info.addView(TextView(ctx).apply {
                text = entry.title
                textSize = 15.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(SettingsObsidian.TEXT_PRIMARY)
            })
            info.addView(TextView(ctx).apply {
                text = when {
                    connected && accLabel.isNotBlank() -> "● Connected to ULTRON • $accLabel"
                    connected -> "● Connected to ULTRON (${entry.studioLabel})"
                    else -> "Not connected • Free in-app Studio link"
                }
                textSize = 11.5f
                setTextColor(if (connected) 0xFF4ADE80.toInt() else SettingsObsidian.TEXT_MUTED)
            })
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            if (connected) {
                row.addView(TextView(ctx).apply {
                    text = "Studio"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(SettingsObsidian.TEXT_PRIMARY)
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(0xFF23141A.toInt())
                        setStroke(dp(1), SettingsObsidian.CRIMSON_STROKE)
                    }
                    contentDescription = "Open ${entry.studioLabel} in ULTRON Browser"
                    setOnClickListener {
                        onOpenStudioInBrowser(WebSessionChecker.studioUrl(entry.key))
                    }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }

            row.addView(TextView(ctx).apply {
                text = if (connected) "Disconnect" else "Connect"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                minWidth = dp(96)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (connected) 0xFF1E1E26.toInt() else 0xFFB91C1C.toInt())
                    setStroke(dp(1), if (connected) SettingsObsidian.CARD_STROKE else 0xFFEF4444.toInt())
                }
                contentDescription = if (connected) "Disconnect ${entry.title}" else "Connect ${entry.title}"
                setOnClickListener {
                    if (connected) handleDisconnect(entry) else handleConnect(entry)
                }
            }, LinearLayout.LayoutParams(-2, -2))

            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        return root
    }
}
