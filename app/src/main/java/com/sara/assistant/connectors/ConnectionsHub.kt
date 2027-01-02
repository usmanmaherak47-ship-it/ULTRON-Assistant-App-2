package com.sara.assistant.connectors

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.SettingsObsidian
import com.sara.assistant.Store
import com.sara.assistant.cloud.CloudAuthManager
import com.sara.assistant.cloud.CloudBackendConfig
import com.sara.assistant.security.SecurityUtils

/**
 * Pure JVM-testable verifier for direct in-app browser login sessions.
 * Uses the same WebView CookieManager shared with ULTRON's Browser Agent (WebAgent),
 * so connecting any service is 100% free with zero credit card or external server required.
 */
object WebSessionChecker {
    private const val CLEAN_MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    fun loginUrl(providerKey: String): String = when (providerKey.lowercase()) {
        "google" -> "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmyaccount.google.com%2F"
        "youtube" -> "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"
        "facebook" -> "https://m.facebook.com/login.php"
        "instagram" -> "https://www.instagram.com/accounts/login/"
        "tiktok" -> "https://www.tiktok.com/login"
        else -> "https://www.google.com/"
    }

    fun cookieUrls(providerKey: String): List<String> = when (providerKey.lowercase()) {
        "google" -> listOf("https://accounts.google.com", "https://myaccount.google.com", "https://www.google.com")
        "youtube" -> listOf("https://m.youtube.com", "https://www.youtube.com", "https://accounts.google.com")
        "facebook" -> listOf("https://m.facebook.com", "https://www.facebook.com")
        "instagram" -> listOf("https://www.instagram.com")
        "tiktok" -> listOf("https://www.tiktok.com", "https://m.tiktok.com")
        else -> emptyList()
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
            "instagram" -> !c["sessionid"].isNullOrBlank() && !c["ds_user_id"].isNullOrBlank()
            "tiktok" -> !c["sessionid"].isNullOrBlank() ||
                !c["sid_tt"].isNullOrBlank() ||
                !c["uid_tt"].isNullOrBlank() ||
                !c["sessionid_ss"].isNullOrBlank()
            "google", "youtube" -> !c["SID"].isNullOrBlank() ||
                !c["SAPISID"].isNullOrBlank() ||
                !c["__Secure-1PSID"].isNullOrBlank() ||
                !c["__Secure-3PSID"].isNullOrBlank()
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

    fun isWebConnected(providerKey: String): Boolean =
        isWebFlagged(providerKey) && hasLiveCookies(providerKey)

    fun clearWebSession(providerKey: String) {
        setWebFlagged(providerKey, false)
        try {
            val cm = CookieManager.getInstance() ?: return
            val expireKeys = when (providerKey.lowercase()) {
                "facebook" -> listOf("c_user", "xs", "fr", "sb")
                "instagram" -> listOf("sessionid", "ds_user_id", "csrftoken")
                "tiktok" -> listOf("sessionid", "sid_tt", "uid_tt", "sessionid_ss")
                "google", "youtube" -> listOf("SID", "SAPISID", "__Secure-1PSID", "__Secure-3PSID", "HSID", "SSID")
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
}

/**
 * Clean, minimal Connectors screen (Muse/Manus style).
 * Shows ONLY the connector list with one Connect / Disconnect button per service.
 * Free 1-tap built-in Browser login works immediately with zero credit card or paid server,
 * and seamlessly uses Cloud OAuth if configured.
 */
object ConnectionsHub {

    private data class ConnectorEntry(
        val key: String,
        val title: String,
        val accentHex: Int,
        val glyph: String,
        val provider: ConnectorProvider
    )

    private val entries = listOf(
        ConnectorEntry("google", "Google", 0xFF4285F4.toInt(), "G", ConnectorProvider.GOOGLE),
        ConnectorEntry("youtube", "YouTube", 0xFFFF0033.toInt(), "▶", ConnectorProvider.YOUTUBE),
        ConnectorEntry("facebook", "Facebook", 0xFF1877F2.toInt(), "f", ConnectorProvider.FACEBOOK),
        ConnectorEntry("instagram", "Instagram", 0xFFE1306C.toInt(), "◎", ConnectorProvider.INSTAGRAM),
        ConnectorEntry("tiktok", "TikTok", 0xFF25F4EE.toInt(), "♪", ConnectorProvider.TIKTOK),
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
        onOpenAiSettings: () -> Unit = {},
        onOpenCloudBackend: () -> Unit = {}
    ): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

        fun openExternalUrl(url: String) {
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Throwable) {
                toast("Could not open browser")
            }
        }

        val root = ScrollView(ctx).apply { isFillViewport = true }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }
        root.addView(col)

        col.addView(TextView(ctx).apply {
            text = "Tap Connect to sign in directly for free and return automatically."
            textSize = 12f
            setTextColor(SettingsObsidian.TEXT_MUTED)
            setPadding(dp(4), dp(2), dp(4), dp(14))
        })

        val localStatuses = try {
            ConnectorManager.allStatuses().associateBy { it.provider }
        } catch (_: Throwable) { emptyMap() }

        fun isConnected(entry: ConnectorEntry): Boolean {
            if (CloudAuthManager.isCloudProviderConnected(entry.key)) return true
            if (WebSessionChecker.isWebConnected(entry.key)) return true
            return localStatuses[entry.provider]?.status == ConnectionStatus.CONNECTED
        }

        @SuppressLint("SetJavaScriptEnabled")
        fun openWebLoginDialog(entry: ConnectorEntry) {
            val act = ctx as? Activity
            if (act == null || act.isFinishing || act.isDestroyed) {
                openExternalUrl(WebSessionChecker.loginUrl(entry.key))
                return
            }

            // If user already holds live session cookies (e.g., signed in via ULTRON Browser), verify & link instantly
            if (WebSessionChecker.hasLiveCookies(entry.key)) {
                WebSessionChecker.setWebFlagged(entry.key, true)
                try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
                toast("${entry.title} connected!")
                onRefresh()
                return
            }

            val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            var finished = false
            var webRef: WebView? = null

            fun finishConnected() {
                if (finished) return
                finished = true
                WebSessionChecker.setWebFlagged(entry.key, true)
                try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
                try { webRef?.destroy() } catch (_: Throwable) { }
                try { dlg.dismiss() } catch (_: Throwable) { }
                toast("${entry.title} connected!")
                onRefresh()
            }

            val shell = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(SettingsObsidian.BG_BASE)
            }

            val topBar = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(0xFF131318.toInt())
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }

            val closeBtn = TextView(act).apply {
                text = "✕"
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(SettingsObsidian.TEXT_PRIMARY)
                gravity = Gravity.CENTER
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                contentDescription = "Close ${entry.title} login"
                setOnClickListener {
                    finished = true
                    try { webRef?.destroy() } catch (_: Throwable) { }
                    dlg.dismiss()
                }
            }
            topBar.addView(closeBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

            val titleCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(TextView(act).apply {
                text = "Connect ${entry.title}"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(SettingsObsidian.TEXT_PRIMARY)
            })
            titleCol.addView(TextView(act).apply {
                text = "Sign in once — returns automatically"
                textSize = 11f
                setTextColor(SettingsObsidian.TEXT_MUTED)
            })
            topBar.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })

            val doneBtn = TextView(act).apply {
                text = "Done"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(16), dp(6), dp(16), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(0xFF1F7A42.toInt())
                    setStroke(dp(1), 0xFF38E66E.toInt())
                }
                contentDescription = "Verify ${entry.title} login"
                setOnClickListener {
                    try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
                    if (WebSessionChecker.hasLiveCookies(entry.key)) {
                        finishConnected()
                    } else {
                        toast("Pehle ${entry.title} mein login mukammal karein")
                    }
                }
            }
            topBar.addView(doneBtn, LinearLayout.LayoutParams(-2, -2))
            shell.addView(topBar, LinearLayout.LayoutParams(-1, -2))

            val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progressDrawable.setColorFilter(SettingsObsidian.CRIMSON_STROKE, android.graphics.PorterDuff.Mode.SRC_IN)
            }
            shell.addView(bar, LinearLayout.LayoutParams(-1, dp(3)))

            val w = WebView(act).apply {
                val s = settings
                s.javaScriptEnabled = true
                s.domStorageEnabled = true
                s.databaseEnabled = true
                s.loadWithOverviewMode = true
                s.useWideViewPort = true
                s.setSupportZoom(true)
                s.builtInZoomControls = true
                s.displayZoomControls = false
                s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                try { s.userAgentString = WebSessionChecker.userAgent() } catch (_: Throwable) { }
                val webView = this
                try {
                    CookieManager.getInstance().apply {
                        setAcceptCookie(true)
                        setAcceptThirdPartyCookies(webView, true)
                    }
                } catch (_: Throwable) { }

                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        bar.progress = newProgress
                        bar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val u = request?.url ?: return false
                        val sc = u.scheme ?: ""
                        if (sc == "http" || sc == "https" || sc == "about") return false
                        return true
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        bar.visibility = View.VISIBLE
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        bar.visibility = View.GONE
                        try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
                        if (!finished && WebSessionChecker.hasLiveCookies(entry.key)) {
                            finishConnected()
                        }
                    }
                }
            }
            webRef = w
            shell.addView(w, LinearLayout.LayoutParams(-1, 0, 1f))

            dlg.setContentView(shell)
            dlg.setOnDismissListener {
                if (!finished) {
                    finished = true
                    try { webRef?.destroy() } catch (_: Throwable) { }
                }
            }
            dlg.show()
            w.loadUrl(WebSessionChecker.loginUrl(entry.key))
        }

        fun handleConnect(entry: ConnectorEntry) {
            // 1. Optional free self-hosted backend OAuth if enabled + configured
            if (CloudBackendConfig.isReady()) {
                if (!CloudAuthManager.hasSession()) {
                    val url = CloudAuthManager.buildLoginStartUrl()
                    if (url != null) {
                        if (entry.key != "google") toast("Sign in with Google once, then tap ${entry.title}")
                        openExternalUrl(url)
                        return
                    }
                }
                toast("Opening ${entry.title}…")
                Thread {
                    val challenge = if (entry.key == "youtube") {
                        SecurityUtils.pkceChallengeS256(SecurityUtils.randomUrlSafe(48))
                    } else ""
                    val r = if (entry.key == "google") {
                        val url = CloudAuthManager.buildLoginStartUrl()
                        if (url != null) {
                            (ctx as? Activity)?.runOnUiThread { openExternalUrl(url) }
                            return@Thread
                        }
                        CloudAuthManager.client.connections()
                    } else {
                        CloudAuthManager.client.authorizeConnector(entry.key, challenge)
                    }
                    (ctx as? Activity)?.runOnUiThread {
                        val authUrl = r.json?.optString("authUrl").orEmpty()
                        if (r.ok && authUrl.startsWith("https://")) {
                            openExternalUrl(authUrl)
                        } else {
                            // Backend OAuth keys not set on server -> fall back seamlessly to free in-app Web login
                            openWebLoginDialog(entry)
                        }
                    }
                }.start()
                return
            }

            // 2. Direct Google / YouTube PKCE if Client ID was configured locally
            if (entry.key == "google" || entry.key == "youtube") {
                val scopes = if (entry.key == "youtube") {
                    listOf(GoogleScopes.IDENTITY, GoogleScopes.YOUTUBE_READ, GoogleScopes.YOUTUBE_ANALYTICS)
                } else {
                    listOf(GoogleScopes.IDENTITY, GoogleScopes.DRIVE_READ, GoogleScopes.CALENDAR_READ)
                }
                val url = GoogleOAuthManager.buildAuthUrl(scopes)
                if (url != null) {
                    openExternalUrl(url)
                    return
                }
            }

            // 3. Default 100% Free Direct In-App Web Login (zero card, zero server needed)
            openWebLoginDialog(entry)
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
                    if (CloudBackendConfig.isReady() && CloudAuthManager.hasSession()) {
                        Thread {
                            try {
                                if (entry.key == "google") CloudAuthManager.client.logout()
                                else CloudAuthManager.client.disconnectConnector(entry.key)
                            } catch (_: Throwable) { }
                            (ctx as? Activity)?.runOnUiThread {
                                toast("${entry.title} disconnected")
                                onRefresh()
                            }
                        }.start()
                    } else {
                        toast("${entry.title} disconnected")
                        onRefresh()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        for (entry in entries) {
            val connected = isConnected(entry)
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
                text = if (connected) "● Connected" else "Not connected"
                textSize = 11.5f
                setTextColor(if (connected) 0xFF4ADE80.toInt() else SettingsObsidian.TEXT_MUTED)
            })
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            row.addView(TextView(ctx).apply {
                text = if (connected) "Disconnect" else "Connect"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                minWidth = dp(100)
                setPadding(dp(16), dp(8), dp(16), dp(8))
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
