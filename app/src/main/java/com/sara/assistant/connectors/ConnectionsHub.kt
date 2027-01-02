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
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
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

        fun promptAccountLabelIfMissing(act: Activity, entry: ConnectorEntry, after: () -> Unit) {
            if (WebSessionChecker.savedAccountName(entry.key).isNotBlank()) {
                after(); return
            }
            val hintTxt = when (entry.key) {
                "youtube" -> "Apne YouTube Channel ka naam likhein (taake AIRA yaad rakhe)"
                "facebook" -> "Facebook Page / Profile ka naam likhein"
                "instagram" -> "Instagram @username likhein"
                "tiktok" -> "TikTok @username likhein"
                else -> "Account email ya naam likhein"
            }
            val et = EditText(act).apply {
                hint = hintTxt
                setSingleLine(true)
            }
            AlertDialog.Builder(act)
                .setTitle("✓ Connected to ULTRON")
                .setMessage("${entry.title} ULTRON se connect ho gaya! Naam confirm karein (optional):")
                .setView(et)
                .setPositiveButton("Save") { _, _ ->
                    val entered = et.text.toString().trim()
                    if (entered.isNotBlank()) WebSessionChecker.saveAccountName(entry.key, entered)
                    after()
                }
                .setNegativeButton("Skip") { _, _ -> after() }
                .show()
        }

        @SuppressLint("SetJavaScriptEnabled")
        fun openWebLoginDialog(entry: ConnectorEntry, startUrl: String = WebSessionChecker.loginUrl(entry.key)) {
            val act = ctx as? Activity
            if (act == null || act.isFinishing || act.isDestroyed) {
                onOpenStudioInBrowser(startUrl)
                return
            }

            val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            var finished = false
            var webRef: WebView? = null
            var redirectedToStudio = false

            fun scrapeAndComplete(view: WebView?, forcePromptIfBlank: Boolean) {
                if (finished) return
                val finishNow: (String) -> Unit = { extracted ->
                    if (!finished) {
                        finished = true
                        if (extracted.isNotBlank()) WebSessionChecker.saveAccountName(entry.key, extracted)
                        WebSessionChecker.setWebFlagged(entry.key, true)
                        try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
                        try { webRef?.destroy() } catch (_: Throwable) { }
                        try { dlg.dismiss() } catch (_: Throwable) { }
                        val saved = WebSessionChecker.savedAccountName(entry.key)
                        toast(if (saved.isNotBlank()) "✓ Connected to ULTRON ($saved)" else "✓ ${entry.title} connected to ULTRON!")
                        if (forcePromptIfBlank && saved.isBlank()) {
                            promptAccountLabelIfMissing(act, entry) { onRefresh() }
                        } else {
                            onRefresh()
                        }
                    }
                }
                if (view != null) {
                    view.evaluateJavascript(WebSessionChecker.extractIdentityJs(entry.key)) { res ->
                        val cleaned = res?.trim('"')?.replace("\\\"", "\"")?.trim().orEmpty()
                        val valid = if (cleaned == "null") "" else cleaned
                        finishNow(valid)
                    }
                } else {
                    finishNow("")
                }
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
                contentDescription = "Close ${entry.title} portal"
                setOnClickListener {
                    finished = true
                    try { webRef?.destroy() } catch (_: Throwable) { }
                    dlg.dismiss()
                }
            }
            topBar.addView(closeBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

            val titleCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(TextView(act).apply {
                text = "Connect ${entry.title} → ULTRON"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(SettingsObsidian.TEXT_PRIMARY)
            })
            val subStatus = TextView(act).apply {
                text = "In-app Studio Portal • Native app blocked"
                textSize = 11f
                setTextColor(SettingsObsidian.TEXT_MUTED)
            }
            titleCol.addView(subStatus)
            topBar.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })

            val studioSwitchBtn = TextView(act).apply {
                text = entry.studioLabel
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(SettingsObsidian.TEXT_PRIMARY)
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(0xFF23232D.toInt())
                    setStroke(dp(1), SettingsObsidian.CARD_STROKE)
                }
                contentDescription = "Switch to ${entry.studioLabel}"
                setOnClickListener {
                    webRef?.loadUrl(WebSessionChecker.studioUrl(entry.key))
                }
            }
            topBar.addView(studioSwitchBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })

            val doneBtn = TextView(act).apply {
                text = "Connected"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(0xFF1F7A42.toInt())
                    setStroke(dp(1), 0xFF38E66E.toInt())
                }
                contentDescription = "Confirm Connected to ULTRON"
                setOnClickListener {
                    try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
                    val curUrl = webRef?.url.orEmpty()
                    val onStudioOrLoggedIn = WebSessionChecker.hasLiveCookies(entry.key) ||
                        (!curUrl.contains("login", true) && !curUrl.contains("ServiceLogin", true) && curUrl.startsWith("https://"))
                    if (onStudioOrLoggedIn) {
                        scrapeAndComplete(webRef, forcePromptIfBlank = true)
                    } else {
                        toast("Pehle ${entry.title} mein sign in karein, phir Connected dabayein")
                    }
                }
            }
            topBar.addView(doneBtn, LinearLayout.LayoutParams(-2, -2))
            shell.addView(topBar, LinearLayout.LayoutParams(-1, -2))

            // Muse/Manus-style authorization banner right above the web view
            shell.addView(TextView(act).apply {
                text = "ULTRON Web Connector • Sign in yahan karein — bahar mobile app nahi khulegi"
                textSize = 11f
                setTextColor(0xFFFFB3BA.toInt())
                setBackgroundColor(0xFF1E0B10.toInt())
                setPadding(dp(14), dp(6), dp(14), dp(6))
            }, LinearLayout.LayoutParams(-1, -2))

            val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progressTintList = android.content.res.ColorStateList.valueOf(SettingsObsidian.CRIMSON_STROKE)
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
                s.javaScriptCanOpenWindowsAutomatically = false
                s.setSupportMultipleWindows(false)
                s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                // Use desktop-capable clean UA on YouTube/Facebook/TikTok Studio so native app prompts are suppressed
                try {
                    s.userAgentString = if (entry.key in setOf("youtube", "facebook", "tiktok")) {
                        WebSessionChecker.studioUserAgent()
                    } else {
                        WebSessionChecker.userAgent()
                    }
                } catch (_: Throwable) { }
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
                        val raw = u.toString()
                        // CRITICAL FIX: Never allow intent://, fb://, youtube://, instagram://, tiktok:// to leave ULTRON
                        if (WebSessionChecker.isBlockedAppScheme(raw)) {
                            subStatus.text = "Blocked native app redirect — keeping inside ULTRON"
                            return true
                        }
                        return false
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        bar.visibility = View.VISIBLE
                        if (!url.isNullOrBlank()) {
                            subStatus.text = try { Uri.parse(url).host ?: url } catch (_: Throwable) { url }
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        bar.visibility = View.GONE
                        try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
                        val cur = url.orEmpty()
                        // Extract account/channel identity if available
                        view?.evaluateJavascript(WebSessionChecker.extractIdentityJs(entry.key)) { res ->
                            val clean = res?.trim('"')?.replace("\\\"", "\"")?.trim().orEmpty()
                            if (clean.isNotBlank() && clean != "null") {
                                WebSessionChecker.saveAccountName(entry.key, clean)
                            }
                        }
                        if (!finished && WebSessionChecker.hasLiveCookies(entry.key)) {
                            val onStudio = cur.contains("studio.youtube.com", true) ||
                                cur.contains("business.facebook.com", true) ||
                                cur.contains("tiktokstudio", true) ||
                                (entry.key == "instagram" && !cur.contains("/accounts/login", true)) ||
                                (entry.key == "google" && cur.contains("myaccount.google.com", true))
                            if (!redirectedToStudio && !onStudio) {
                                // Redirect straight to Creator/Business Studio once cookies are live so channel/page info loads!
                                redirectedToStudio = true
                                subStatus.text = "Signed in — loading ${entry.studioLabel}…"
                                view?.loadUrl(WebSessionChecker.studioUrl(entry.key))
                                return
                            }
                            if (onStudio) {
                                // Show subtle "Connected" ready state; auto-finish after short DOM scrape delay
                                subStatus.text = "✓ Connected to ULTRON (${entry.studioLabel}) — syncing account"
                                view?.postDelayed({
                                    if (!finished) scrapeAndComplete(view, forcePromptIfBlank = true)
                                }, 900L)
                            }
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
                    try { w.destroy() } catch (_: Throwable) { }
                }
            }
            dlg.show()
            w.loadUrl(startUrl)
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
