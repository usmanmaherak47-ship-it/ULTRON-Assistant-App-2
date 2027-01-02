package com.sara.assistant

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ULTRON ka apna browser agent. Ek hi WebView poori app mein zinda rehta hai (screens badalne par
 * bhi page nahi khota). Voice assistant ke tools (browser_open / browser_search / browser_read ...)
 * isi WebView ko chalate hain, aur natija dashboard ke Web Browser panel mein dikhta hai.
 */
object WebAgent {
    const val HOME = "https://www.google.com/"
    private val main = Handler(Looper.getMainLooper())

    @Volatile var web: WebView? = null
    @Volatile var loading = false
    @Volatile var status = "Ready"
    @Volatile var statusAt = 0L
    @Volatile var progress = 100
    @Volatile var onProgress: ((Int) -> Unit)? = null
    @Volatile var onUrl: ((String) -> Unit)? = null
    @Volatile var onNeedWeb: ((String) -> Unit)? = null
    /** Aakhri main-frame error (khali = theek). Preview/open iski madad se asli natija batate hain. */
    @Volatile var lastError: String? = null
    /** Default false (Mobile responsive fit) so full websites show cleanly inside the panel; user can toggle Desktop mode. */
    @Volatile var desktopMode: Boolean = false

    fun toggleDesktopMode(): Boolean {
        desktopMode = !desktopMode
        main.post {
            web?.let { w ->
                try {
                    val ua = if (desktopMode) com.sara.assistant.connectors.WebSessionChecker.studioUserAgent()
                    else com.sara.assistant.connectors.WebSessionChecker.userAgent()
                    w.settings.userAgentString = ua
                    w.settings.useWideViewPort = true
                    w.settings.loadWithOverviewMode = true
                    w.setInitialScale(0)
                    w.reload()
                } catch (_: Throwable) { }
            }
        }
        return desktopMode
    }

    // ------------------------------------------------------------------ history (aakhri 100 pages)
    private val hist = ArrayList<Triple<String, String, Long>>()   // title, url, waqt
    private var histLoaded = false

    @Synchronized private fun loadHistory() {
        if (histLoaded) return
        histLoaded = true
        try {
            val a = JSONArray(Store.s("web_history", "[]"))
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                hist.add(Triple(o.optString("t"), o.optString("u"), o.optLong("ts")))
            }
        } catch (_: Throwable) { }
    }

    @Synchronized fun addHistory(title: String?, url: String?) {
        if (url.isNullOrBlank() || !(url.startsWith("http://") || url.startsWith("https://"))) return
        loadHistory()
        val now = System.currentTimeMillis()
        val last = hist.lastOrNull()
        if (last != null && last.second == url) hist[hist.size - 1] = Triple(title?.takeIf { it.isNotBlank() } ?: last.first, url, now)
        else hist.add(Triple(title.orEmpty(), url, now))
        while (hist.size > 100) hist.removeAt(0)
        try {
            val a = JSONArray()
            for (h in hist) a.put(JSONObject().put("t", h.first.take(120)).put("u", h.second.take(500)).put("ts", h.third))
            Store.put("web_history", a.toString())
        } catch (_: Throwable) { }
    }

    /** Naya pehle. */
    @Synchronized fun history(): List<Triple<String, String, Long>> { loadHistory(); return hist.reversed() }
    @Synchronized fun clearHistory() { loadHistory(); hist.clear(); Store.put("web_history", "[]") }

    private fun history(query: String, limit: Int): String {
        val q = query.trim()
        val l = history().filter { q.isEmpty() || it.first.contains(q, true) || it.second.contains(q, true) }.take(limit.coerceIn(1, 50))
        if (l.isEmpty()) return if (q.isEmpty()) "History khali hai" else "'$q' se koi page nahi mila"
        val f = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
        return l.withIndex().joinToString("\n") { (i, h) -> "${i + 1}. ${h.first.ifBlank { "(title nahi)" }.take(60)} - ${h.second.take(90)} (${f.format(Date(h.third))})" }
    }

    // ------------------------------------------------------------------ preview bitmap
    /** WebView ki maujooda tasveer (maxWidth tak chhoti). Panel nazar na aaye to null. */
    fun capturePreview(maxWidth: Int = 1024): Bitmap? {
        val w = web ?: return null
        val latch = CountDownLatch(1)
        val out = arrayOfNulls<Bitmap>(1)
        main.post {
            try {
                if (w.width > 0 && w.height > 0) {
                    val sc = minOf(1f, maxWidth.toFloat() / w.width)
                    val bmp = Bitmap.createBitmap((w.width * sc).toInt().coerceAtLeast(1), (w.height * sc).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    c.scale(sc, sc)
                    w.draw(c)
                    out[0] = bmp
                }
            } catch (_: Throwable) { }
            latch.countDown()
        }
        latch.await(4, TimeUnit.SECONDS)
        return out[0]
    }

    private fun screenshot(): String {
        val bmp = capturePreview(1024) ?: return "NAHI hua: screenshot nahi ban saka (browser panel nazar nahi aa raha)"
        val ctx = web?.context?.applicationContext ?: return "NAHI hua: context nahi mila"
        return try {
            val f = File(File(ctx.filesDir, "previews").also { it.mkdirs() }, "last.jpg")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            ActivityLog.file("screenshot", f.name)
            "Screenshot save hua: ${f.absolutePath} (${bmp.width}x${bmp.height})"
        } catch (e: Throwable) { "NAHI hua: ${e.message}" } finally { bmp.recycle() }
    }

    /**
     * Local project (localhost) ki preview ULTRON ke apne browser panel mein. Wapas: natija ka text,
     * ya null agar ULTRON ki screen band hai (tab Sites.openPreview Chrome use karta hai).
     */
    fun preview(url: String): String? {
        if (web == null && Brain.ui == null) return null
        ensureVisible()?.let { return null }
        lastError = null
        note("Preview: " + host(url))
        ActivityLog.url("preview $url")
        loadAndWait(url)
        val e = lastError
        val (t, u) = pageInfo()
        return if (e != null) "PREVIEW FAIL: $e" else "Preview ULTRON ke browser panel mein khul gaya: ${t.ifBlank { u }} ($u)"
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun errorPage(url: String, desc: String, code: Int): String {
        val local = url.contains("localhost") || url.contains("127.0.0.1")
        val hint = if (local) "Local server chal raha hai? Website ka server ULTRON khud chalata hai; Flask/Python project ho to pehle Termux mein run karo."
        else "Internet check karo ya address dobara likho."
        return "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>" +
            "<body style='background:#0b0406;color:#ffd9dc;font-family:sans-serif;padding:18px'>" +
            "<h2 style='color:#ff3a4c'>Page load nahi hua</h2><p>${esc(url)}</p>" +
            "<p><b>${esc(desc)}</b> (code $code)</p><p>$hint</p><p>Reload dabao ya address dubara daalo.</p></body></html>"
    }

    fun note(s: String) { status = s.take(60); statusAt = System.currentTimeMillis() }

    /** Agent abhi kaam kar raha hai? (dashboard ka status text isi se chalta hai) */
    fun busy(): Boolean = loading || System.currentTimeMillis() - statusAt < 7000

    // ------------------------------------------------------------------ WebView lifecycle
    @SuppressLint("SetJavaScriptEnabled")
    fun ensure(activity: Context): WebView {
        loadHistory()
        val lightCtx = ContextThemeWrapper(activity, android.R.style.Theme_Material_Light_NoActionBar)
        web?.let { w ->
            (w.context as? MutableContextWrapper)?.baseContext = lightCtx
            return w
        }
        val w = WebView(MutableContextWrapper(lightCtx))
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.mediaPlaybackRequiresUserGesture = false
        s.javaScriptCanOpenWindowsAutomatically = true
        s.setSupportMultipleWindows(true)
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.textZoom = 100
        if (Build.VERSION.SDK_INT >= 33) {
            try { s.isAlgorithmicDarkeningAllowed = false } catch (_: Throwable) { }
        } else if (Build.VERSION.SDK_INT >= 29) {
            @Suppress("DEPRECATION")
            try { s.forceDark = WebSettings.FORCE_DARK_OFF } catch (_: Throwable) { }
        }
        // Default to clean mobile UA (no '; wv') so full websites fit panel cleanly; user can switch to Desktop anytime.
        try {
            s.userAgentString = if (desktopMode) com.sara.assistant.connectors.WebSessionChecker.studioUserAgent()
            else com.sara.assistant.connectors.WebSessionChecker.userAgent()
        } catch (_: Throwable) { }
        w.setInitialScale(0)
        try {
            CookieManager.getInstance().apply { setAcceptCookie(true); setAcceptThirdPartyCookies(w, true) }
        } catch (_: Throwable) { }
        w.setBackgroundColor(Color.WHITE)
        w.isVerticalScrollBarEnabled = true
        w.isHorizontalScrollBarEnabled = true
        w.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS

        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val uStr = r.url.toString()
                val sc = (r.url.scheme ?: "").lowercase()
                if (sc == "http" || sc == "https" || sc == "about" || sc == "blob" || sc == "data") return false
                if (sc !in setOf("whatsapp", "tel", "mailto", "sms") &&
                    com.sara.assistant.connectors.WebSessionChecker.isBlockedAppScheme(uStr)
                ) {
                    val curHost = (v.url ?: "").lowercase()
                    if (curHost.contains("youtube") || curHost.contains("facebook") || curHost.contains("tiktok") || curHost.contains("instagram")) {
                        note("ULTRON Studio active")
                    } else {
                        note("Google.com")
                    }
                    return true
                }
                // whatsapp:, tel:, mailto:, sms: jaise utility links se asli app khul jaye.
                try {
                    val i = if (sc == "intent") Intent.parseUri(uStr, Intent.URI_INTENT_SCHEME)
                    else Intent(Intent.ACTION_VIEW, r.url)
                    i.addCategory(Intent.CATEGORY_BROWSABLE)
                    i.component = null
                    i.selector = null
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    v.context.startActivity(i)
                    note("App khuli: $sc")
                } catch (_: Throwable) { note("Ye link khul nahi saka") }
                return true
            }

            override fun onPageStarted(v: WebView, url: String?, favicon: Bitmap?) {
                loading = true
                lastError = null
                if (url != null) ActivityLog.url("load $url")
                progress = 5
                onProgress?.invoke(5)
                if (url != null) onUrl?.invoke(url)
            }

            override fun onPageFinished(v: WebView, url: String?) {
                loading = false
                addHistory(v.title, url)
                ActivityLog.url("done ${(v.title ?: "").take(40)} | ${url ?: ""}")
                progress = 100
                onProgress?.invoke(100)
                if (url != null) onUrl?.invoke(url)
                val u = url.orEmpty()
                if (u.contains("google.", true)) {
                    v.evaluateJavascript("try{document.documentElement.style.colorScheme='light';}catch(_){}", null)
                }
                val email = Store.s("email").trim()
                if (email.isNotEmpty() && u.contains("accounts.google.com")) {
                    // Sirf email bharta hai. Password kabhi save ya type nahi hota.
                    v.evaluateJavascript(
                        "(function(e){var i=document.querySelector('input[type=email],input#identifierId');" +
                            "if(i&&!i.value){i.focus();i.value=e;i.dispatchEvent(new Event('input',{bubbles:true}))}})(" +
                            JSONObject.quote(email) + ")", null)
                }
                val studioProvider = when {
                    u.contains("studio.youtube.com", true) -> "youtube"
                    u.contains("business.facebook.com", true) -> "facebook"
                    u.contains("tiktokstudio", true) -> "tiktok"
                    u.contains("instagram.com", true) && !u.contains("/accounts/login", true) -> "instagram"
                    u.contains("myaccount.google.com", true) -> "google"
                    else -> null
                }
                if (studioProvider != null && com.sara.assistant.connectors.WebSessionChecker.hasLiveCookies(studioProvider)) {
                    com.sara.assistant.connectors.WebSessionChecker.setWebFlagged(studioProvider, true)
                    v.postDelayed({
                        try {
                            v.evaluateJavascript(com.sara.assistant.connectors.ConnectorSyncEngine.extractFullProfileJs(studioProvider)) { res ->
                                com.sara.assistant.connectors.ConnectorSyncEngine.applyExtractedJson(v.context.applicationContext, studioProvider, res)
                            }
                        } catch (_: Throwable) { }
                    }, 900L)
                }
            }

            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: android.webkit.WebResourceError) {
                if (!r.isForMainFrame) return
                val u = r.url.toString()
                val d = e.description?.toString() ?: ""
                lastError = "$d (code ${e.errorCode}) - $u"
                note("Page load nahi hua")
                ActivityLog.error("page error: $d (code ${e.errorCode}) - $u")
                v.loadDataWithBaseURL(u, errorPage(u, d, e.errorCode), "text/html", "utf-8", u)
            }

            override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, resp: android.webkit.WebResourceResponse) {
                if (!r.isForMainFrame || resp.statusCode < 400) return
                lastError = "HTTP ${resp.statusCode} - ${r.url}"
                ActivityLog.error("page error: HTTP ${resp.statusCode} - ${r.url}")
            }

            override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean {
                ActivityLog.error("Browser engine band hua (crash=${d.didCrash()}). Dobara kholne par refresh hoga.")
                note("Browser engine band hua")
                loading = false
                try { (v.parent as? ViewGroup)?.removeView(v) } catch (_: Throwable) { }
                if (web === v) web = null
                try { v.destroy() } catch (_: Throwable) { }
                return true
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, p: Int) { progress = p; onProgress?.invoke(p) }
            override fun onPermissionRequest(request: android.webkit.PermissionRequest) { request.deny() }
            override fun onGeolocationPermissionsShowPrompt(origin: String, cb: android.webkit.GeolocationPermissions.Callback) {
                cb.invoke(origin, false, false)
            }
            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message
            ): Boolean {
                val popup = WebView(view.context).apply {
                    settings.javaScriptEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(pv: WebView, req: WebResourceRequest): Boolean {
                            val pu = req.url.toString()
                            if (pu.startsWith("http://") || pu.startsWith("https://")) view.loadUrl(pu)
                            try { pv.destroy() } catch (_: Throwable) { }
                            return true
                        }
                    }
                }
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }
        }
        w.setDownloadListener { url, ua, cd, mime, _ ->
            try {
                val name = URLUtil.guessFileName(url, cd, mime)
                val req = DownloadManager.Request(Uri.parse(url))
                if (!mime.isNullOrBlank()) req.setMimeType(mime)
                req.addRequestHeader("User-Agent", ua)
                CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("cookie", it) }
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                (w.context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                note("Download: $name")
                ActivityLog.file("download", name)
            } catch (_: Throwable) { note("Download nahi ho saka") }
        }
        web = w
        // Load a tiny zero-network placeholder until the user or agent opens a URL, saving ~60-120 MB on launch.
        w.loadDataWithBaseURL(null, "<html><body style='margin:0;background:#FFFFFF;color:#0C1C44;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;text-align:center;font-size:14px'><div><b style='color:#1A6BFF'>ULTRON Browser</b><br><span style='color:#5A6E8C;font-size:12px'>Tap Home, YouTube, ChatGPT or search</span></div></body></html>", "text/html", "utf-8", null)
        return w
    }

    fun pause() {
        main.post {
            web?.let {
                try { it.onPause(); it.pauseTimers() } catch (_: Throwable) { }
            }
        }
    }

    fun resume() {
        main.post {
            web?.let {
                try { it.onResume(); it.resumeTimers() } catch (_: Throwable) { }
            }
        }
    }

    fun trimMemory(level: Int) {
        main.post {
            val w = web ?: return@post
            try {
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                    w.clearCache(false)
                }
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE &&
                    w.windowVisibility != View.VISIBLE && !loading && !Brain.active) {
                    (w.parent as? ViewGroup)?.removeView(w)
                    web = null
                    w.stopLoading()
                    w.destroy()
                    CrashLog.crumb("webview released (trim=$level)")
                }
            } catch (_: Throwable) { }
        }
    }

    /** Activity band hone par WebView ko activity se alag kar do (leak nahi). */
    fun release(app: Context) {
        val w = web ?: return
        (w.parent as? ViewGroup)?.removeView(w)
        (w.context as? MutableContextWrapper)?.baseContext = app
    }

    // ------------------------------------------------------------------ helpers
    fun normalize(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return HOME
        val m = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://.*").find(t)
        if (m != null) {
            val sc = m.groupValues[1].lowercase()
            if (sc == "http" || sc == "https") return t
            return "https://www.google.com/search?q=" + Uri.encode(t)
        }
        val looksUrl = !t.contains(" ") && t.contains(".") && !t.startsWith(".") && !t.endsWith(".")
        return if (looksUrl) "https://$t" else "https://www.google.com/search?q=" + Uri.encode(t)
    }

    private fun host(u: String): String = try { Uri.parse(u).host ?: u } catch (_: Throwable) { u }

    private fun applyUaForUrl(w: WebView) {
        try {
            val targetUa = if (desktopMode) com.sara.assistant.connectors.WebSessionChecker.studioUserAgent()
            else com.sara.assistant.connectors.WebSessionChecker.userAgent()
            if (w.settings.userAgentString != targetUa) w.settings.userAgentString = targetUa
            w.settings.useWideViewPort = true
            w.settings.loadWithOverviewMode = true
            w.setInitialScale(0)
        } catch (_: Throwable) { }
    }

    fun userLoad(raw: String) {
        val u = normalize(raw)
        note("Khol raha: " + host(u))
        main.post {
            loading = true
            val existing = web
            if (existing != null) {
                applyUaForUrl(existing)
                existing.loadUrl(u)
            } else {
                onNeedWeb?.invoke(u)
            }
        }
    }

    private fun js(script: String, timeoutMs: Long = 6000): String {
        val w = web ?: return ""
        val latch = CountDownLatch(1)
        val out = arrayOf("")
        main.post {
            try {
                w.evaluateJavascript(script) { r -> out[0] = r ?: ""; latch.countDown() }
            } catch (e: Throwable) { out[0] = "\"error: ${e.message}\""; latch.countDown() }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        val r = out[0]
        if (r.isEmpty() || r == "null") return ""
        return try { JSONTokener(r).nextValue().toString() } catch (_: Throwable) { r }
    }

    private fun waitLoad(ms: Long) {
        val end = System.currentTimeMillis() + ms
        Thread.sleep(60)
        while (loading && System.currentTimeMillis() < end) Thread.sleep(50)
        loading = false
        Thread.sleep(70)
    }

    /** Injects a smooth SVG mouse arrow cursor, click ripple, and element highlight inside the browser page. */
    private val cursorHelperJs =
        "window.__airaMove=function(el,kind){try{" +
            "var c=document.getElementById('__aira_cur');" +
            "if(!c){c=document.createElement('div');c.id='__aira_cur';" +
            "c.style.cssText='position:fixed;left:0;top:0;width:18px;height:18px;pointer-events:none;z-index:2147483647;transition:transform 150ms cubic-bezier(.22,.8,.26,1),opacity 180ms;transform:translate(40px,40px);filter:drop-shadow(0 1.5px 3px rgba(0,0,0,.65))';" +
            "c.innerHTML='<svg viewBox=\"0 0 24 24\" width=\"18\" height=\"18\"><path d=\"M3 2l7.5 19 2.9-7.4L21 10.6 3 2z\" fill=\"#fff\" stroke=\"#ff2438\" stroke-width=\"1.6\" stroke-linejoin=\"round\"/></svg>';" +
            "document.documentElement.appendChild(c);}" +
            "var r=el&&el.getBoundingClientRect?el.getBoundingClientRect():{left:window.innerWidth/2,top:window.innerHeight/2,width:0,height:0};" +
            "var x=Math.max(4,Math.min(window.innerWidth-10,r.left+(r.width||0)/2));" +
            "var y=Math.max(4,Math.min(window.innerHeight-10,r.top+(r.height||0)/2));" +
            "c.style.opacity='1';c.style.transform='translate('+Math.round(x)+'px,'+Math.round(y)+'px)';" +
            "var ring=document.createElement('div');" +
            "var col=kind==='type'?'#4ade80':'#ff2438';" +
            "ring.style.cssText='position:fixed;left:'+Math.round(x-12)+'px;top:'+Math.round(y-12)+'px;width:24px;height:24px;border-radius:50%;border:2px solid '+col+';pointer-events:none;z-index:2147483646;opacity:1;transform:scale(.35);transition:transform 320ms ease-out,opacity 320ms ease-out';" +
            "document.documentElement.appendChild(ring);" +
            "requestAnimationFrame(function(){ring.style.transform='scale(1.55)';ring.style.opacity='0'});" +
            "setTimeout(function(){try{ring.remove()}catch(_){}},380);" +
            "if(el&&el.style){var old=el.style.outline;el.style.outline='2px solid '+col;setTimeout(function(){try{el.style.outline=old}catch(_){}},420)}" +
            "clearTimeout(window.__airaHide);window.__airaHide=setTimeout(function(){try{c.style.opacity='0'}catch(_){}},2400);" +
            "}catch(_){}};"

    private fun loadAndWait(u: String) {
        loading = true
        main.post { web?.let { w -> applyUaForUrl(w); w.loadUrl(u) } }
        waitLoad(11000)
    }

    private fun pageInfo(): Pair<String, String> {
        val w = web ?: return "" to ""
        val latch = CountDownLatch(1)
        val out = arrayOf("", "")
        main.post { out[0] = w.title ?: ""; out[1] = w.url ?: ""; latch.countDown() }
        latch.await(2, TimeUnit.SECONDS)
        return out[0] to out[1]
    }

    private fun readText(max: Int): String {
        val t = js("(function(){try{var b=document.body?document.body.innerText:'';" +
            "return b.replace(/\\n{3,}/g,'\\n\\n').slice(0,$max)}catch(e){return 'error '+e}})()")
        return t.trim()
    }

    private fun ensureVisible(): String? {
        if (web == null && Brain.ui == null && onNeedWeb == null) return "ULTRON ki screen band hai. App kholo, phir browser chalega."
        if (web?.parent != null) return null
        if (onNeedWeb != null) {
            main.post { onNeedWeb?.invoke("about:blank") }
        } else {
            Brain.ui?.showBrowser()
        }
        repeat(25) { if (web?.parent != null) return null; Thread.sleep(100) }
        return if (web != null) null else "Browser abhi tayyar nahi. ULTRON ki home screen kholo."
    }

    // ------------------------------------------------------------------ tools (worker thread)
    fun exec(name: String, a: JSONObject): String {
        return try {
            if (name == "browser_history") return history(a.optString("query"), a.optInt("limit", 15))
            if (name == "browser_screenshot") return screenshot()
            ensureVisible()?.let { return it }
            when (name) {
                "browser_open" -> open(a.optString("url"))
                "browser_search" -> search(a.optString("query"), a.optString("site"))
                "browser_read" -> read()
                "browser_links" -> links()
                "browser_click" -> click(a.optString("text"), a.optInt("index", 0))
                "browser_type" -> type(a.optString("text"), a.optBoolean("submit", false))
                "browser_scroll" -> scroll(a.optString("direction", "down"))
                "browser_nav" -> nav(a.optString("action", "back"))
                else -> "unknown browser tool"
            }
        } catch (e: Throwable) { "browser error: ${e.message ?: e.javaClass.simpleName}" }
    }

    private fun open(raw: String): String {
        val u = normalize(raw)
        note("Khol raha: " + host(u))
        loadAndWait(u)
        val (t, url) = pageInfo()
        note("Khul gaya: " + host(url))
        return "Browser panel mein khul gaya: $t ($url). Jawab dene ke liye browser_read se page ka text padho."
    }

    private fun search(query: String, site: String): String {
        if (query.isBlank()) return "query khali hai"
        val q = Uri.encode(query.trim())
        val u = when (site.trim().lowercase()) {
            "youtube", "yt" -> "https://m.youtube.com/results?search_query=$q"
            "images", "image" -> "https://www.google.com/search?tbm=isch&q=$q"
            "maps", "map" -> "https://www.google.com/maps/search/$q"
            "news" -> "https://www.google.com/search?tbm=nws&q=$q"
            "wikipedia", "wiki" -> "https://en.wikipedia.org/w/index.php?search=$q"
            else -> "https://www.google.com/search?q=$q"
        }
        note("Search: " + query.take(34))
        loadAndWait(u)
        val text = readText(1800)
        note("Natije mil gaye")
        return "Browser panel mein search ho gaya: '$query'.\nPage ka text:\n" +
            text.ifBlank { "(abhi khali, thora wait karke browser_read karo)" }
    }

    private fun read(): String {
        note("Page padh raha hoon")
        val (t, u) = pageInfo()
        val text = readText(3500)
        return "Page: $t ($u)\n" + text.ifBlank { "(page khali ya abhi load ho raha hai; wait karke dobara padho)" }
    }

    private fun links(): String {
        note("Links dekh raha hoon")
        val r = js("(function(){var els=document.querySelectorAll('a[href],button,[role=button],input[type=submit]');" +
            "window.__ul=[];var out=[];for(var i=0;i<els.length&&out.length<40;i++){var e=els[i];" +
            "var r=e.getBoundingClientRect();if(r.width<2||r.height<2||r.bottom<0)continue;" +
            "var t=((e.innerText||e.value||e.getAttribute('aria-label')||'')+'').trim().replace(/\\s+/g,' ').slice(0,60);" +
            "if(!t)continue;window.__ul.push(e);out.push('#'+window.__ul.length+' '+t+(e.href?' -> '+e.href.slice(0,70):''))}" +
            "return out.join('\\n')})()")
        return r.ifBlank { "koi link ya button nahi mila" }
    }

    private fun click(text: String, index: Int): String {
        val r = if (index > 0) {
            js("(function(n){$cursorHelperJs var e=(window.__ul||[])[n-1];if(!e)return 'NOT_FOUND';e.scrollIntoView({block:'center'});window.__airaMove(e,'click');setTimeout(function(){try{e.click()}catch(_){}},120);return 'CLICKED'})($index)")
        } else {
            js("(function(q){$cursorHelperJs q=q.toLowerCase();var els=document.querySelectorAll('a,button,[role=button],[role=link],input[type=submit],input[type=button],summary,[onclick]');" +
                "var best=null,bs=1e9;for(var i=0;i<els.length;i++){var e=els[i];var r=e.getBoundingClientRect();if(r.width<2||r.height<2)continue;" +
                "var s=getComputedStyle(e);if(s.visibility==='hidden'||s.display==='none')continue;" +
                "var t=((e.innerText||e.value||e.getAttribute('aria-label')||e.title||'')+'').trim().toLowerCase();if(!t)continue;" +
                "var k=t.indexOf(q);if(k<0)continue;var sc=t.length-q.length+k*2;if(sc<bs){bs=sc;best=e}}" +
                "if(!best)return 'NOT_FOUND';best.scrollIntoView({block:'center'});window.__airaMove(best,'click');setTimeout(function(){try{best.click()}catch(_){}},120);" +
                "return 'CLICKED: '+((best.innerText||best.value||best.getAttribute('aria-label')||'')+'').trim().slice(0,60)})(" +
                JSONObject.quote(text) + ")")
        }
        if (r.startsWith("NOT_FOUND") || r.isBlank()) return "NAHI hua: page par '${text.ifBlank { "#$index" }}' nahi mila. browser_links se list dekho ya scroll karo."
        note("Click: " + text.take(30))
        Thread.sleep(160)
        waitLoad(6000)
        val (t, u) = pageInfo()
        return "$r. Ab page: $t ($u)"
    }

    private fun type(text: String, submit: Boolean): String {
        val r = js("(function(t,sub){$cursorHelperJs var e=document.activeElement;" +
            "var ok=function(x){return x&&(x.tagName==='INPUT'||x.tagName==='TEXTAREA'||x.isContentEditable)};" +
            "if(!ok(e)){var c=document.querySelectorAll('input:not([type=hidden]):not([type=checkbox]):not([type=radio]):not([type=submit]):not([type=button]),textarea,[contenteditable=true]');" +
            "e=null;for(var i=0;i<c.length;i++){var r=c[i].getBoundingClientRect();if(r.width>20&&r.height>10){e=c[i];break}}}" +
            "if(!e)return 'NO_FIELD';if(e.type==='password')return 'PASSWORD_FIELD';e.scrollIntoView({block:'center'});window.__airaMove(e,'type');e.focus();" +
            "if(e.isContentEditable){e.textContent=t}else{var p=e.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;" +
            "var d=Object.getOwnPropertyDescriptor(p,'value');if(d&&d.set)d.set.call(e,t);else e.value=t}" +
            "e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));" +
            "if(sub){var f=e.form;var o={key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true};" +
            "e.dispatchEvent(new KeyboardEvent('keydown',o));e.dispatchEvent(new KeyboardEvent('keypress',o));e.dispatchEvent(new KeyboardEvent('keyup',o));" +
            "if(f){if(f.requestSubmit)f.requestSubmit();else f.submit()}}return 'TYPED'})(" +
            JSONObject.quote(text) + "," + submit + ")")
        return when {
            r.startsWith("NO_FIELD") || r.isBlank() -> "NAHI hua: input field nahi mila. Pehle browser_click se field kholo."
            r.startsWith("PASSWORD_FIELD") -> "Password field mein ULTRON type nahi karta. User khud password daale."
            else -> {
                note("Type: " + text.take(30))
                if (submit) { waitLoad(6000); "typed aur submit ho gaya. Natija dekhne ke liye browser_read karo." } else "typed"
            }
        }
    }

    private fun scroll(dir: String): String {
        val sign = if (dir.equals("up", true)) "-" else ""
        js("(function(){$cursorHelperJs window.__airaMove(null,'scroll');window.scrollBy(0,${sign}Math.round(window.innerHeight*0.8))})()")
        note("Scroll $dir")
        Thread.sleep(40)
        return "scrolled $dir"
    }

    private fun nav(action: String): String {
        when (action.lowercase()) {
            "back" -> main.post { web?.let { if (it.canGoBack()) it.goBack() } }
            "forward" -> main.post { web?.let { if (it.canGoForward()) it.goForward() } }
            "reload", "refresh" -> main.post { loading = true; web?.reload() }
            "home" -> { loadAndWait(HOME) }
            else -> return "action: back, forward, reload ya home"
        }
        note("Browser: $action")
        waitLoad(6000)
        val (t, u) = pageInfo()
        return "done. Page: $t ($u)"
    }
}

/**
 * Dashboard ke Web Browser panel par bichhne wali native layer: asli WebView, URL box, progress line
 * aur artwork ke buttons par transparent touch-zones. Coordinates 1536x864 artwork ke hain.
 */
@SuppressLint("ViewConstructor")
class BrowserOverlay(private val act: Context) : FrameLayout(act) {
    private val dn = resources.displayMetrics.density
    private fun dp(v: Float) = (v * dn).toInt()
    private var web: WebView? = WebAgent.web
    private val placeholder = TextView(act)
    private val urlBox = EditText(act)
    private val prog = View(act)
    private val spots = LinkedHashMap<String, TextView>()
    private val labels = HashMap<String, String>()
    private var expanded = false
    private val virtualZoom = 2.2f   // page ko bada viewport milta hai, phir chhota dikhta hai: scroll kam
    private val progCb: (Int) -> Unit = { p -> post { setProgress(p) } }
    private val urlCb: (String) -> Unit = { u -> post { if (!urlBox.hasFocus()) urlBox.setText(u) } }
    private val needWebCb: (String) -> Unit = { u ->
        post {
            val w = ensureWeb()
            if (u != "about:blank") w.loadUrl(u)
        }
    }

    private fun ensureWeb(): WebView {
        val existing = web
        if (existing != null) {
            if (existing.parent !== this) {
                (existing.parent as? ViewGroup)?.removeView(existing)
                addView(existing, 0, LayoutParams(10, 10))
            }
            placeholder.visibility = View.GONE
            existing.visibility = View.VISIBLE
            relayout()
            return existing
        }
        val created = WebAgent.ensure(act)
        web = created
        (created.parent as? ViewGroup)?.removeView(created)
        addView(created, 0, LayoutParams(10, 10))
        placeholder.visibility = View.GONE
        created.visibility = View.VISIBLE
        relayout()
        return created
    }

    private fun hot(id: String, label: String, click: () -> Unit) {
        val t = TextView(act).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            isClickable = true
            setOnClickListener { click() }
        }
        spots[id] = t
        labels[id] = label
        addView(t, LayoutParams(10, 10))
    }

    private fun pressBg(): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { setColor(0x55FF1E2D); cornerRadius = dp(10f).toFloat() })
        addState(intArrayOf(), ColorDrawable(0))
    }

    private fun solidBg(): GradientDrawable = GradientDrawable().apply {
        setColor(0xFF2A060C.toInt()); cornerRadius = dp(9f).toFloat(); setStroke(dp(1f), 0xFFFF2438.toInt())
    }

    init {
        clipChildren = false
        placeholder.apply {
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF080204.toInt())
            setTextColor(0xFFFF8A95.toInt())
            textSize = 13f
            text = "ULTRON Browser\nTap to browse"
            isClickable = true
            setOnClickListener { ensureWeb().loadUrl(WebAgent.HOME) }
        }
        addView(placeholder, LayoutParams(10, 10))
        web?.let { w ->
            (w.parent as? ViewGroup)?.removeView(w)
            addView(w, 0, LayoutParams(10, 10))
            placeholder.visibility = View.GONE
        }
        urlBox.apply {
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF9A8A8C.toInt())
            hint = "Search ya URL likhein"
            textSize = 12.5f
            setPadding(dp(4f), 0, dp(4f), 0)
            gravity = Gravity.CENTER_VERTICAL
            background = ColorDrawable(0xFF0B0406.toInt())
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(web?.url ?: WebAgent.HOME)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) { go(); true } else false
            }
        }
        addView(urlBox, LayoutParams(10, 10))
        prog.setBackgroundColor(0xFFFF2438.toInt())
        prog.pivotX = 0f
        prog.scaleX = 0f
        addView(prog, LayoutParams(10, 10))

        hot("back", "Back") { val w = web; if (w != null && w.canGoBack()) w.goBack() else WebAgent.note("Peeche koi page nahi") }
        hot("fwd", "Next") { val w = web; if (w != null && w.canGoForward()) w.goForward() else WebAgent.note("Aage koi page nahi") }
        hot("reload", "Reload") { val w = ensureWeb(); WebAgent.loading = true; w.reload(); WebAgent.note("Reload") }
        hot("home", "Home") { ensureWeb().loadUrl(WebAgent.HOME) }
        hot("star", "Saved") { bookmarks() }
        hot("dl", "Files") { openDownloads() }
        hot("full", "Full") { ensureWeb(); toggleFull() }
        hot("go", "Go") { go() }
        hot("sh_home", "Home") { ensureWeb().loadUrl(WebAgent.HOME) }
        hot("sh_yt", "YouTube") { ensureWeb().loadUrl("https://m.youtube.com") }
        hot("sh_gpt", "ChatGPT") { ensureWeb().loadUrl("https://chatgpt.com") }
        hot("sh_plus", "+") { bookmarks() }
        hot("w_min", "–") { if (expanded) toggleFull() }
        hot("w_max", "▢") { ensureWeb(); toggleFull() }
        hot("w_close", "Exit") { if (expanded) toggleFull() else WebAgent.userLoad(WebAgent.HOME) }
    }

    private fun go() {
        val raw = urlBox.text.toString()
        val u = WebAgent.normalize(raw)
        val w = ensureWeb()
        WebAgent.loading = true
        w.loadUrl(u)
        urlBox.clearFocus()
        try {
            (act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(urlBox.windowToken, 0)
        } catch (_: Throwable) { }
        w.requestFocus()
    }

    private fun toggleFull() {
        expanded = !expanded
        relayout()
    }

    private fun setProgress(p: Int) {
        prog.scaleX = p.coerceIn(0, 100) / 100f
        prog.alpha = if (p >= 100) 0f else 1f
    }

    private fun openDownloads() {
        try { act.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Throwable) { Toast.makeText(act, "Downloads khul nahi saka", Toast.LENGTH_SHORT).show() }
    }

    private fun readMarks(): JSONArray = try { JSONArray(Store.s("bookmarks", "[]")) } catch (_: Throwable) { JSONArray() }

    private fun bookmarks() {
        val arr = readMarks()
        val titles = ArrayList<String>()
        titles.add("★  Is page ko save karo")
        titles.add("🕘  History dekho")
        for (i in 0 until arr.length()) titles.add(arr.optJSONObject(i)?.optString("t").orEmpty().ifBlank { arr.optJSONObject(i)?.optString("u").orEmpty() }.take(48))
        AlertDialog.Builder(act).setTitle("ULTRON Browser - Saved pages")
            .setItems(titles.toTypedArray()) { _, which ->
                if (which == 0) {
                    val w = web ?: return@setItems
                    val u = w.url ?: return@setItems
                    val n = JSONArray()
                    for (i in 0 until arr.length()) if (arr.optJSONObject(i)?.optString("u") != u) n.put(arr.get(i))
                    n.put(JSONObject().put("t", w.title ?: u).put("u", u))
                    Store.put("bookmarks", n.toString())
                    Toast.makeText(act, "Page save ho gaya", Toast.LENGTH_SHORT).show()
                } else if (which == 1) {
                    showHistory()
                } else {
                    arr.optJSONObject(which - 2)?.optString("u")?.let { WebAgent.userLoad(it) }
                }
            }
            .setNeutralButton("Saare hatao") { _, _ -> Store.put("bookmarks", "[]") }
            .setNegativeButton("Band", null).show()
    }

    private fun showHistory() {
        val h = WebAgent.history()
        if (h.isEmpty()) { Toast.makeText(act, "History khali hai", Toast.LENGTH_SHORT).show(); return }
        val shown = h.take(40)
        AlertDialog.Builder(act).setTitle("History (${h.size})")
            .setItems(shown.map { it.first.ifBlank { it.second }.take(52) }.toTypedArray()) { _, i -> WebAgent.userLoad(shown[i].second) }
            .setNeutralButton("Saaf karo") { _, _ -> WebAgent.clearHistory() }
            .setNegativeButton("Band", null).show()
    }

    // ------------------------------------------------------------------ layout
    private fun place(v: View, x: Int, y: Int, w: Int, h: Int) {
        val lp = LayoutParams(w.coerceAtLeast(1), h.coerceAtLeast(1), Gravity.TOP or Gravity.START)
        lp.leftMargin = x
        lp.topMargin = y
        v.layoutParams = lp
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        relayout()
    }

    private fun relayout() {
        if (width <= 0 || height <= 0) return
        val sx = width / 1536f
        val sy = height / 864f
        fun art(v: View, x1: Float, y1: Float, x2: Float, y2: Float) =
            place(v, (x1 * sx).toInt(), (y1 * sy).toInt(), ((x2 - x1) * sx).toInt(), ((y2 - y1) * sy).toInt())

        if (!expanded) {
            setBackgroundColor(0)
            isClickable = false
            val pw = ((1510f - 1050f) * sx).toInt()
            val ph = ((678f - 307f) * sy).toInt()
            place(placeholder, (1050f * sx).toInt(), (307f * sy).toInt(), pw, ph)
            web?.let { w ->
                place(w, (1050f * sx).toInt(), (307f * sy).toInt(), (pw * virtualZoom).toInt(), (ph * virtualZoom).toInt())
                w.pivotX = 0f; w.pivotY = 0f
                w.scaleX = 1f / virtualZoom; w.scaleY = 1f / virtualZoom
            }
            art(urlBox, 1105f, 200f, 1422f, 235f)
            art(prog, 1050f, 304f, 1510f, 307f)
            val r = mapOf(
                "back" to floatArrayOf(1054f, 254f, 1108f, 300f),
                "fwd" to floatArrayOf(1118f, 254f, 1172f, 300f),
                "reload" to floatArrayOf(1183f, 254f, 1236f, 300f),
                "home" to floatArrayOf(1245f, 254f, 1297f, 300f),
                "star" to floatArrayOf(1307f, 254f, 1360f, 300f),
                "dl" to floatArrayOf(1370f, 254f, 1422f, 300f),
                "full" to floatArrayOf(1431f, 254f, 1483f, 300f),
                "go" to floatArrayOf(1427f, 196f, 1505f, 238f),
                "sh_home" to floatArrayOf(1053f, 687f, 1175f, 746f),
                "sh_yt" to floatArrayOf(1181f, 687f, 1311f, 746f),
                "sh_gpt" to floatArrayOf(1317f, 687f, 1449f, 746f),
                "sh_plus" to floatArrayOf(1458f, 687f, 1511f, 746f),
                "w_min" to floatArrayOf(1390f, 143f, 1423f, 175f),
                "w_max" to floatArrayOf(1430f, 143f, 1463f, 175f),
                "w_close" to floatArrayOf(1469f, 143f, 1503f, 175f)
            )
            for ((id, v) in spots) {
                val b = r[id] ?: continue
                art(v, b[0], b[1], b[2], b[3])
                v.visibility = View.VISIBLE
                v.text = ""
                v.background = pressBg()
            }
        } else {
            setBackgroundColor(0xFF050000.toInt())
            isClickable = true
            val tb = dp(46f)
            val m = dp(4f)
            val bw = dp(48f)
            place(placeholder, 0, tb + m, width, height - tb - m)
            web?.let { w ->
                place(w, 0, tb + m, width, height - tb - m)
                w.scaleX = 1f; w.scaleY = 1f
            }
            place(prog, 0, tb, width, dp(2.5f))
            val left = listOf("back", "fwd", "reload", "home")
            var x = m
            for (id in left) { spots[id]?.let { place(it, x, m, bw, tb - m * 2) }; x += bw + m }
            val right = listOf("w_close", "dl", "star", "go")
            var rx = width - m
            for (id in right) { rx -= bw; spots[id]?.let { place(it, rx, m, bw, tb - m * 2) }; rx -= m }
            place(urlBox, x + m, m, (rx - x - m).coerceAtLeast(dp(80f)), tb - m * 2)
            for ((id, v) in spots) {
                val visible = id in left || id in right
                v.visibility = if (visible) View.VISIBLE else View.GONE
                if (visible) { v.text = if (id == "w_close") "Exit" else labels[id]; v.background = solidBg() }
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        WebAgent.onProgress = progCb
        WebAgent.onUrl = urlCb
        WebAgent.onNeedWeb = needWebCb
        web?.url?.let { if (!urlBox.hasFocus()) urlBox.setText(it) }
        setProgress(WebAgent.progress)
        post { relayout() }
    }

    override fun onDetachedFromWindow() {
        if (WebAgent.onProgress === progCb) WebAgent.onProgress = null
        if (WebAgent.onUrl === urlCb) WebAgent.onUrl = null
        if (WebAgent.onNeedWeb === needWebCb) WebAgent.onNeedWeb = null
        super.onDetachedFromWindow()
    }
}
