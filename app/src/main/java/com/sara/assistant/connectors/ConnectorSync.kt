package com.sara.assistant.connectors

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.ActivityLog
import com.sara.assistant.CosmicTheme
import com.sara.assistant.CosmicTheme.cosmicPress
import com.sara.assistant.IconView
import com.sara.assistant.Store
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Per-platform capability permissions persisted in Store and respected by AIRA/Connector tools.
 */
object ConnectorPermissions {
    data class CapDef(
        val key: String,
        val icon: String,
        val iconColor: Int,
        val iconBg: Int,
        val title: String,
        val subtitle: String
    )

    fun capsFor(providerKey: String): List<CapDef> = when (providerKey.lowercase()) {
        "youtube" -> listOf(
            CapDef("upload", "upload", 0xFFDC2626.toInt(), 0xFFFFEAEA.toInt(), "Upload videos", "Publish videos directly from AIRA"),
            CapDef("analytics", "chart", 0xFF1A6BFF.toInt(), 0xFFEAF2FF.toInt(), "Read analytics", "View performance, views and insights"),
            CapDef("comments", "chat", 0xFF1A6BFF.toInt(), 0xFFEAF2FF.toInt(), "Comments", "Read and reply to comments")
        )
        "tiktok" -> listOf(
            CapDef("post", "video", 0xFFE11D48.toInt(), 0xFFFFE9F0.toInt(), "Post videos", "Publish videos directly from AIRA"),
            CapDef("analytics", "chart", 0xFF1A6BFF.toInt(), 0xFFEAF2FF.toInt(), "Read analytics", "View performance, views and insights"),
            CapDef("comments", "chat", 0xFF1A6BFF.toInt(), 0xFFEAF2FF.toInt(), "Comments", "Read and reply to comments")
        )
        "facebook" -> listOf(
            CapDef("publish", "doc", 0xFF1A6BFF.toInt(), 0xFFEAF2FF.toInt(), "Publish posts", "Publish posts directly from AIRA to your Page"),
            CapDef("messages", "chat", 0xFF1D4ED8.toInt(), 0xFFE5EEFF.toInt(), "Messages", "Read and reply to Page messages"),
            CapDef("insights", "chart", 0xFF1A6BFF.toInt(), 0xFFEAF2FF.toInt(), "Insights", "View reach, engagement and performance")
        )
        "instagram" -> listOf(
            CapDef("posts", "image", 0xFF9333EA.toInt(), 0xFFF3E8FF.toInt(), "Posts and Reels", "Publish posts & reels directly from AIRA"),
            CapDef("stories", "plus", 0xFFE11D48.toInt(), 0xFFFFE9F0.toInt(), "Stories", "View and publish stories from AIRA"),
            CapDef("messages", "send", 0xFF2563EB.toInt(), 0xFFEAF2FF.toInt(), "Messages", "Read and reply to Instagram DMs")
        )
        "google" -> listOf(
            CapDef("drive", "folder", 0xFF16A34A.toInt(), 0xFFE9FBF0.toInt(), "Drive", "Access, upload and manage files"),
            CapDef("gmail", "mail", 0xFFDC2626.toInt(), 0xFFFFEAEA.toInt(), "Gmail", "Read, send and manage emails"),
            CapDef("calendar", "calendar", 0xFF1A6BFF.toInt(), 0xFFEAF2FF.toInt(), "Calendar", "View and manage events")
        )
        else -> emptyList()
    }

    private fun prefKey(providerKey: String, capKey: String) =
        "conn_perm_${providerKey.lowercase()}_${capKey.lowercase()}"

    fun isEnabled(providerKey: String, capKey: String): Boolean = try {
        Store.b(prefKey(providerKey, capKey), true)
    } catch (_: Throwable) { true }

    fun setEnabled(providerKey: String, capKey: String, enabled: Boolean) {
        try { Store.put(prefKey(providerKey, capKey), enabled) } catch (_: Throwable) { }
    }

    fun promptSummary(providerKey: String): String {
        val caps = capsFor(providerKey)
        if (caps.isEmpty()) return ""
        val allowed = caps.filter { isEnabled(providerKey, it.key) }.joinToString(",") { it.title }
        val blocked = caps.filter { !isEnabled(providerKey, it.key) }.joinToString(",") { it.title }
        return buildString {
            if (allowed.isNotBlank()) append("Allowed=[$allowed]")
            if (blocked.isNotBlank()) {
                if (isNotEmpty()) append(" ")
                append("Disabled=[$blocked]")
            }
        }
    }
}

/**
 * Stores real synced account profile details, avatar image, and metrics (no hardcoded sample values).
 */
object ConnectorMetaStore {
    data class ProfileMeta(
        val displayName: String,
        val handle: String,
        val bio: String,
        val avatarUrl: String,
        val m1: String,
        val m2: String,
        val m3: String,
        val verified: Boolean,
        val lastSyncAt: Long
    )

    private fun key(p: String, f: String) = "conn_meta_${p.lowercase()}_$f"

    fun load(providerKey: String): ProfileMeta {
        val k = providerKey.lowercase()
        val savedPrimary = WebSessionChecker.savedAccountName(k)
        val storedName = try { Store.s(key(k, "name")).trim() } catch (_: Throwable) { "" }
        val display = storedName.ifBlank { savedPrimary }
        val rawHandle = try { Store.s(key(k, "handle")).trim() } catch (_: Throwable) { "" }
        val handle = rawHandle.ifBlank {
            if (k == "google") try { Store.s("google_account_email").trim() } catch (_: Throwable) { "" }
            else ""
        }
        return ProfileMeta(
            displayName = display,
            handle = handle,
            bio = try { Store.s(key(k, "bio")).trim() } catch (_: Throwable) { "" },
            avatarUrl = try { Store.s(key(k, "avatar")).trim() } catch (_: Throwable) { "" },
            m1 = try { Store.s(key(k, "m1")).trim() } catch (_: Throwable) { "" },
            m2 = try { Store.s(key(k, "m2")).trim() } catch (_: Throwable) { "" },
            m3 = try { Store.s(key(k, "m3")).trim() } catch (_: Throwable) { "" },
            verified = try { Store.b(key(k, "verified"), false) } catch (_: Throwable) { false },
            lastSyncAt = try { Store.s(key(k, "sync_at")).toLongOrNull() ?: 0L } catch (_: Throwable) { 0L }
        )
    }

    fun save(
        ctx: Context,
        providerKey: String,
        displayName: String = "",
        handle: String = "",
        bio: String = "",
        avatarUrl: String = "",
        m1: String = "",
        m2: String = "",
        m3: String = "",
        verified: Boolean? = null,
        markSynced: Boolean = true
    ) {
        val k = providerKey.lowercase()
        val cur = load(k)
        val cleanName = WebSessionChecker.sanitizeExtractedName(k, displayName).ifBlank { cur.displayName }
        if (cleanName.isNotBlank()) {
            Store.put(key(k, "name"), cleanName)
            WebSessionChecker.saveAccountName(k, cleanName)
        }
        val cleanHandle = handle.trim().take(100)
        if (cleanHandle.isNotBlank()) Store.put(key(k, "handle"), cleanHandle)
        val cleanBio = bio.trim().take(120)
        if (cleanBio.isNotBlank()) Store.put(key(k, "bio"), cleanBio)
        val cleanM1 = formatMetricValue(m1)
        val cleanM2 = formatMetricValue(m2)
        val cleanM3 = formatMetricValue(m3)
        if (cleanM1.isNotBlank()) Store.put(key(k, "m1"), cleanM1)
        if (cleanM2.isNotBlank()) Store.put(key(k, "m2"), cleanM2)
        if (cleanM3.isNotBlank()) Store.put(key(k, "m3"), cleanM3)
        if (verified != null) Store.put(key(k, "verified"), verified)
        if (markSynced) Store.put(key(k, "sync_at"), System.currentTimeMillis().toString())

        val cleanAvatar = avatarUrl.trim()
        if (cleanAvatar.startsWith("https://") || cleanAvatar.startsWith("http://")) {
            val prevUrl = cur.avatarUrl
            Store.put(key(k, "avatar"), cleanAvatar)
            if (cleanAvatar != prevUrl || !avatarFile(ctx, k).exists()) {
                Thread { downloadAvatar(ctx.applicationContext, k, cleanAvatar) }.start()
            }
        }
    }

    fun clear(ctx: Context, providerKey: String) {
        val k = providerKey.lowercase()
        for (f in listOf("name", "handle", "bio", "avatar", "m1", "m2", "m3", "sync_at")) {
            try { Store.put(key(k, f), "") } catch (_: Throwable) { }
        }
        try { Store.put(key(k, "verified"), false) } catch (_: Throwable) { }
        try { avatarFile(ctx, k).delete() } catch (_: Throwable) { }
    }

    fun avatarFile(ctx: Context, providerKey: String): File {
        val dir = File(ctx.filesDir, "connector_avatars").apply { mkdirs() }
        return File(dir, "${providerKey.lowercase()}.jpg")
    }

    fun loadAvatarBitmap(ctx: Context, providerKey: String): Bitmap? {
        val f = avatarFile(ctx, providerKey)
        if (!f.exists() || f.length() < 64) return null
        return try {
            BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = 1 })
        } catch (_: Throwable) { null }
    }

    private fun downloadAvatar(appCtx: Context, providerKey: String, url: String) {
        try {
            val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
            val req = Request.Builder().url(url).header("User-Agent", WebSessionChecker.studioUserAgent()).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return
                val bytes = resp.body?.bytes() ?: return
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
                val target = avatarFile(appCtx, providerKey)
                target.outputStream().use { os -> bmp.compress(Bitmap.CompressFormat.JPEG, 88, os) }
            }
        } catch (_: Throwable) { }
    }

    fun formatMetricValue(raw: String): String {
        val t = raw.replace("\n", " ").replace(Regex("\\s+"), " ").trim()
        if (t.isBlank() || t == "null" || t == "--") return ""
        // Keep strings that already contain K/M/B or units (e.g. "15 GB", "1.28M")
        if (t.any { it.isLetter() }) return t.take(18)
        val num = t.replace(",", "").toLongOrNull() ?: return t.take(18)
        return when {
            num >= 1_000_000_000L -> String.format(Locale.US, "%.2fB", num / 1_000_000_000.0).replace(".00B", "B")
            num >= 1_000_000L -> String.format(Locale.US, "%.2fM", num / 1_000_000.0).replace(".00M", "M")
            num >= 10_000L -> String.format(Locale.US, "%.1fK", num / 1_000.0).replace(".0K", "K")
            else -> String.format(Locale.US, "%,d", num)
        }
    }

    fun formatLastSynced(ts: Long): String {
        if (ts <= 0L) return "Not synced yet"
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = ts }
        val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(ts))
        return if (sameDay) "Today, $timeFmt"
        else SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(ts))
    }
}

/**
 * Handles genuine WebView + OAuth account syncing and ULTRON's in-app Web Connect Website.
 */
object ConnectorSyncEngine {
    private val main = Handler(Looper.getMainLooper())
    @Volatile var syncingProvider: String? = null
    @Volatile var syncingAll = false

    fun extractFullProfileJs(providerKey: String): String = when (providerKey.lowercase()) {
        "youtube" -> """
            (function(){try{
              var txt = (document.body && document.body.innerText) || '';
              var c = document.querySelector('#channel-title, ytcp-entity-name, .channel-name, #entity-name, yt-formatted-string#text.ytd-channel-name');
              var name = (c && c.innerText) || '';
              if(!name && document.title && document.title.indexOf('YouTube Studio')>=0){
                var parts = document.title.split(' - ');
                if(parts.length>1) name = parts[0];
              }
              var hEl = document.querySelector('a[href*="/@"], #channel-handle');
              var handle = (hEl && hEl.innerText) || '';
              var img = document.querySelector('img#avatar, ytcp-img-with-fallback img, button#avatar-btn img, img[src*="yt3.ggpht"]');
              var avatar = (img && img.src) || '';
              var subs = '';
              var subMatch = txt.match(/([0-9][0-9.,]*\s*[KMBkmb]?)\s*(?:current\s+)?subscribers?/i)
                || txt.match(/Current\s+subscribers[\r\n\s]+([0-9][0-9.,]*\s*[KMBkmb]?)/i);
              if(subMatch) subs = subMatch[1].replace(/\s+/g,'');
              var views = '';
              var viewMatch = txt.match(/Views[\r\n\s]+([0-9][0-9.,]*\s*[KMBkmb]?)/i)
                || txt.match(/([0-9][0-9.,]*\s*[KMBkmb]?)\s*views/i);
              if(viewMatch) views = viewMatch[1].replace(/\s+/g,'');
              var videos = '';
              var vidMatch = txt.match(/([0-9][0-9.,]*)\s*videos?/i);
              if(vidMatch) videos = vidMatch[1];
              return JSON.stringify({name:name.trim(), handle:handle.trim(), bio:'YouTube Creator Studio', avatar:avatar, m1:subs, m2:views, m3:videos, verified:!!name});
            }catch(e){return '{}'}})()
        """.trimIndent()

        "tiktok" -> """
            (function(){try{
              var txt = (document.body && document.body.innerText) || '';
              var nEl = document.querySelector('[data-e2e="user-subtitle"], [class*="UserName"], [class*="nickname"], [data-tt="Header_username"], h1');
              var name = (nEl && nEl.innerText) || '';
              var hEl = document.querySelector('[data-e2e="user-title"], [data-e2e="profile-icon"]');
              var handle = (hEl && hEl.innerText) || '';
              if(!handle && location.pathname && location.pathname.indexOf('/@')===0){
                handle = location.pathname.split('/')[1] || '';
              }
              var img = document.querySelector('img[src*="tiktokcdn"], [data-e2e="user-avatar"] img, header img');
              var avatar = (img && img.src) || '';
              var fEl = document.querySelector('[data-e2e="followers-count"]');
              var lEl = document.querySelector('[data-e2e="likes-count"]');
              var m1 = (fEl && fEl.innerText) || '';
              var m2 = (lEl && lEl.innerText) || '';
              if(!m1){ var fm = txt.match(/([0-9][0-9.,]*\s*[KMBkmb]?)\s*Followers/i); if(fm) m1 = fm[1].replace(/\s+/g,''); }
              if(!m2){ var lm = txt.match(/([0-9][0-9.,]*\s*[KMBkmb]?)\s*Likes/i); if(lm) m2 = lm[1].replace(/\s+/g,''); }
              var m3 = '';
              var vm = txt.match(/([0-9][0-9.,]*\s*[KMBkmb]?)\s*(?:Videos|Posts)/i);
              if(vm) m3 = vm[1].replace(/\s+/g,'');
              return JSON.stringify({name:name.trim(), handle:handle.trim(), bio:'TikTok Studio Account', avatar:avatar, m1:m1, m2:m2, m3:m3, verified:!!(name||handle)});
            }catch(e){return '{}'}})()
        """.trimIndent()

        "facebook" -> """
            (function(){try{
              var txt = (document.body && document.body.innerText) || '';
              var c = document.querySelector('[aria-label*="Account switcher"] span, [data-testid="page_name"], h1, [role="banner"] a[aria-label]');
              var name = ((c && (c.innerText || c.getAttribute('aria-label'))) || document.title || '').trim();
              var img = document.querySelector('[aria-label*="profile"] image, [aria-label*="Account switcher"] img, img[src*="fbcdn"]');
              var avatar = (img && (img.src || img.getAttribute('xlink:href'))) || '';
              var m1 = '', m2 = '', m3 = '';
              var fm = txt.match(/([0-9][0-9.,]*\s*[KMBkmb]?)\s*followers/i);
              if(fm) m1 = fm[1].replace(/\s+/g,'');
              var rm = txt.match(/Reach[\r\n\s]+([0-9][0-9.,]*\s*[KMBkmb]?)/i) || txt.match(/([0-9][0-9.,]*\s*[KMBkmb]?)\s*reach/i);
              if(rm) m2 = rm[1].replace(/\s+/g,'');
              var pm = txt.match(/([0-9][0-9.,]*\s*[KMBkmb]?)\s*posts/i);
              if(pm) m3 = pm[1].replace(/\s+/g,'');
              return JSON.stringify({name:name, handle:'', bio:'Facebook Page / Business Suite', avatar:avatar, m1:m1, m2:m2, m3:m3, verified:!!name});
            }catch(e){return '{}'}})()
        """.trimIndent()

        "instagram" -> """
            (function(){try{
              var txt = (document.body && document.body.innerText) || '';
              var uLink = document.querySelector('a[href^="/"][role="link"] span, header h2, header h1, meta[property="og:title"]');
              var name = uLink ? (uLink.content || uLink.innerText || '') : '';
              var handle = '';
              if(location.pathname && location.pathname!=='/' && location.pathname.indexOf('/accounts')!==0 && location.pathname.indexOf('/explore')!==0){
                var seg = location.pathname.split('/').filter(Boolean)[0] || '';
                if(seg) handle = '@' + seg;
              }
              if(!handle && name && name.indexOf(' ')<0) handle = name.indexOf('@')===0 ? name : '@' + name;
              var img = document.querySelector('header img, img[alt*="profile picture"]');
              var avatar = (img && img.src) || '';
              var m1 = '', m2 = '', m3 = '';
              var fm = txt.match(/([0-9][0-9.,]*\s*[KMBkmb]?)\s*followers/i);
              if(fm) m1 = fm[1].replace(/\s+/g,'');
              var pm = txt.match(/([0-9][0-9.,]*\s*[KMBkmb]?)\s*posts/i);
              if(pm) m3 = pm[1].replace(/\s+/g,'');
              return JSON.stringify({name:name.trim(), handle:handle.trim(), bio:'Instagram Account', avatar:avatar, m1:m1, m2:m2, m3:m3, verified:!!(name||handle)});
            }catch(e){return '{}'}})()
        """.trimIndent()

        else -> """
            (function(){try{
              var txt = (document.body && document.body.innerText) || '';
              var emailEl = document.querySelector('[data-email], a[href^="mailto:"]');
              var email = emailEl ? (emailEl.getAttribute('data-email') || emailEl.innerText || '') : '';
              if(!email){
                var em = txt.match(/[a-zA-Z0-9._%+-]+@gmail\.com/i) || txt.match(/[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-z]{2,}/i);
                if(em) email = em[0];
              }
              var h1 = document.querySelector('h1');
              var name = (h1 && h1.innerText) ? h1.innerText.replace(/^Welcome,\s*/i,'').trim() : '';
              var img = document.querySelector('img[src*="googleusercontent.com"]');
              var avatar = (img && img.src) || '';
              var st = '';
              var sm = txt.match(/([0-9]+(?:\.[0-9]+)?\s*(?:GB|MB|TB))\s*(?:of|used)/i);
              if(sm) st = sm[1];
              return JSON.stringify({name:name || email, handle:email, bio:'Google Account • Drive • Gmail • Calendar', avatar:avatar, m1:st, m2:'', m3:'', verified:!!(name||email)});
            }catch(e){return '{}'}})()
        """.trimIndent()
    }

    fun applyExtractedJson(ctx: Context, providerKey: String, rawEval: String?) {
        if (rawEval.isNullOrBlank() || rawEval == "null") return
        try {
            val decoded = JSONTokener(rawEval).nextValue().toString()
            val obj = JSONObject(decoded)
            ConnectorMetaStore.save(
                ctx = ctx,
                providerKey = providerKey,
                displayName = obj.optString("name"),
                handle = obj.optString("handle"),
                bio = obj.optString("bio"),
                avatarUrl = obj.optString("avatar"),
                m1 = obj.optString("m1"),
                m2 = obj.optString("m2"),
                m3 = obj.optString("m3"),
                verified = obj.optBoolean("verified", false),
                markSynced = true
            )
        } catch (_: Throwable) { }
    }

    /**
     * Syncs a single connected platform via real OAuth APIs (when tokenized) or silent offscreen WebView Studio scrape.
     */
    fun syncProvider(ctx: Context, providerKey: String, onComplete: (Boolean, String) -> Unit) {
        val k = providerKey.lowercase()
        val appCtx = ctx.applicationContext
        syncingProvider = k
        Thread {
            // 1. Try real REST APIs first if user has an active OAuth token
            val oauthSynced = tryOAuthSync(appCtx, k)
            if (oauthSynced != null) {
                main.post {
                    syncingProvider = null
                    onComplete(oauthSynced.first, oauthSynced.second)
                }
                return@Thread
            }
            // 2. Otherwise use real authenticated WebView Studio session
            if (!WebSessionChecker.isWebConnected(k)) {
                main.post {
                    syncingProvider = null
                    onComplete(false, "Not connected")
                }
                return@Thread
            }
            main.post {
                runWebViewSync(appCtx, k) { ok, msg ->
                    syncingProvider = null
                    onComplete(ok, msg)
                }
            }
        }.start()
    }

    fun syncAllConnected(ctx: Context, providers: List<String>, onStep: () -> Unit, onAllDone: (Int) -> Unit) {
        val connectedList = providers.filter {
            WebSessionChecker.isWebConnected(it) || hasApiToken(it)
        }
        if (connectedList.isEmpty()) {
            onAllDone(0)
            return
        }
        syncingAll = true
        var idx = 0
        var syncedCount = 0
        fun next() {
            if (idx >= connectedList.size) {
                syncingAll = false
                syncingProvider = null
                onAllDone(syncedCount)
                return
            }
            val key = connectedList[idx++]
            syncProvider(ctx, key) { ok, _ ->
                if (ok) syncedCount++
                onStep()
                next()
            }
        }
        next()
    }

    private fun hasApiToken(providerKey: String): Boolean = when (providerKey.lowercase()) {
        "google", "youtube" -> GoogleOAuthManager.accessToken().isNotBlank()
        "facebook" -> FacebookPageConnector.token().isNotBlank()
        "instagram" -> InstagramConnector.token().isNotBlank()
        "tiktok" -> TikTokConnector.token().isNotBlank()
        else -> false
    }

    private fun tryOAuthSync(appCtx: Context, k: String): Pair<Boolean, String>? {
        val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
        return when (k) {
            "youtube" -> {
                val tok = GoogleOAuthManager.accessToken()
                if (tok.isBlank()) return null
                try {
                    val req = Request.Builder()
                        .url("https://www.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true")
                        .header("Authorization", "Bearer $tok")
                        .build()
                    http.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) return false to "YouTube API HTTP ${resp.code}"
                        val item = JSONObject(raw).optJSONArray("items")?.optJSONObject(0)
                            ?: return false to "No YouTube channel found"
                        val snip = item.optJSONObject("snippet")
                        val stats = item.optJSONObject("statistics")
                        val title = snip?.optString("title").orEmpty()
                        val customUrl = snip?.optString("customUrl").orEmpty()
                        val avatar = snip?.optJSONObject("thumbnails")?.optJSONObject("default")?.optString("url").orEmpty()
                        val subs = stats?.optString("subscriberCount").orEmpty()
                        val views = stats?.optString("viewCount").orEmpty()
                        val vids = stats?.optString("videoCount").orEmpty()
                        if (title.isNotBlank()) Store.put("yt_channel_name", title)
                        ConnectorMetaStore.save(
                            ctx = appCtx,
                            providerKey = "youtube",
                            displayName = title,
                            handle = customUrl,
                            bio = "YouTube Channel",
                            avatarUrl = avatar,
                            m1 = subs,
                            m2 = views,
                            m3 = vids,
                            verified = true
                        )
                        true to "YouTube synced"
                    }
                } catch (e: Throwable) {
                    false to (e.message ?: "YouTube sync error")
                }
            }
            "google" -> {
                val tok = GoogleOAuthManager.accessToken()
                if (tok.isBlank()) return null
                try {
                    var name = ""
                    var email = ""
                    var avatar = ""
                    var driveUsed = ""
                    var gmailCount = ""
                    var calCount = ""
                    fun getJson(url: String): JSONObject? {
                        val req = Request.Builder().url(url).header("Authorization", "Bearer $tok").build()
                        return http.newCall(req).execute().use { r ->
                            if (r.isSuccessful) JSONObject(r.body?.string().orEmpty()) else null
                        }
                    }
                    getJson("https://www.googleapis.com/oauth2/v3/userinfo")?.let { u ->
                        name = u.optString("name")
                        email = u.optString("email")
                        avatar = u.optString("picture")
                        if (email.isNotBlank() || name.isNotBlank()) {
                            GoogleOAuthManager.saveVerifiedIdentity(email, name, GoogleOAuthManager.grantedScopes().ifEmpty { listOf(GoogleScopes.IDENTITY) })
                        }
                    }
                    if (GoogleOAuthManager.scopePresent("drive")) {
                        getJson("https://www.googleapis.com/drive/v3/about?fields=storageQuota")?.let { d ->
                            val quota = d.optJSONObject("storageQuota")
                            val limit = quota?.optString("limit")?.toLongOrNull() ?: 0L
                            val usage = quota?.optString("usage")?.toLongOrNull() ?: 0L
                            if (limit > 0) driveUsed = "${(limit / (1024L * 1024L * 1024L))} GB"
                            else if (usage > 0) driveUsed = "${(usage / (1024L * 1024L))} MB"
                        }
                    }
                    if (GoogleOAuthManager.scopePresent("gmail")) {
                        getJson("https://gmail.googleapis.com/gmail/v1/users/me/profile")?.let { g ->
                            val tot = g.optInt("messagesTotal", -1)
                            if (tot >= 0) gmailCount = tot.toString()
                        }
                    }
                    if (GoogleOAuthManager.scopePresent("calendar")) {
                        getJson("https://www.googleapis.com/calendar/v3/users/me/calendarList?maxResults=50")?.let { c ->
                            val items = c.optJSONArray("items")?.length() ?: 0
                            if (items > 0) calCount = items.toString()
                        }
                    }
                    ConnectorMetaStore.save(
                        ctx = appCtx,
                        providerKey = "google",
                        displayName = name.ifBlank { email },
                        handle = email,
                        bio = "Google Account • Drive • Gmail • Calendar",
                        avatarUrl = avatar,
                        m1 = driveUsed,
                        m2 = gmailCount,
                        m3 = calCount,
                        verified = true
                    )
                    true to "Google synced"
                } catch (e: Throwable) {
                    false to (e.message ?: "Google sync error")
                }
            }
            "facebook" -> {
                val tok = FacebookPageConnector.token()
                val pid = FacebookPageConnector.selectedPageId()
                if (tok.isBlank() || pid.isBlank()) return null
                try {
                    val req = Request.Builder()
                        .url("https://graph.facebook.com/v21.0/$pid?fields=id,name,username,followers_count,fan_count,picture{url}&access_token=${Uri.encode(tok)}")
                        .build()
                    http.newCall(req).execute().use { r ->
                        val raw = r.body?.string().orEmpty()
                        if (!r.isSuccessful) return false to "Facebook API HTTP ${r.code}"
                        val j = JSONObject(raw)
                        val followers = j.optLong("followers_count", j.optLong("fan_count", 0L)).let { if (it > 0) it.toString() else "" }
                        val pic = j.optJSONObject("picture")?.optJSONObject("data")?.optString("url").orEmpty()
                        ConnectorMetaStore.save(
                            ctx = appCtx,
                            providerKey = "facebook",
                            displayName = j.optString("name"),
                            handle = j.optString("username").let { if (it.isNotBlank()) "@$it" else "" },
                            bio = "Facebook Page",
                            avatarUrl = pic,
                            m1 = followers,
                            m2 = "",
                            m3 = "",
                            verified = true
                        )
                        true to "Facebook synced"
                    }
                } catch (e: Throwable) {
                    false to (e.message ?: "Facebook sync error")
                }
            }
            "instagram" -> {
                val tok = InstagramConnector.token()
                val id = InstagramConnector.accountId()
                if (tok.isBlank() || id.isBlank()) return null
                try {
                    val req = Request.Builder()
                        .url("https://graph.facebook.com/v21.0/$id?fields=id,name,username,profile_picture_url,followers_count,media_count&access_token=${Uri.encode(tok)}")
                        .build()
                    http.newCall(req).execute().use { r ->
                        val raw = r.body?.string().orEmpty()
                        if (!r.isSuccessful) return false to "Instagram API HTTP ${r.code}"
                        val j = JSONObject(raw)
                        val un = j.optString("username")
                        ConnectorMetaStore.save(
                            ctx = appCtx,
                            providerKey = "instagram",
                            displayName = j.optString("name").ifBlank { un },
                            handle = if (un.isNotBlank()) "@$un" else "",
                            bio = "Instagram Professional",
                            avatarUrl = j.optString("profile_picture_url"),
                            m1 = j.optInt("followers_count", -1).let { if (it >= 0) it.toString() else "" },
                            m2 = "",
                            m3 = j.optInt("media_count", -1).let { if (it >= 0) it.toString() else "" },
                            verified = true
                        )
                        true to "Instagram synced"
                    }
                } catch (e: Throwable) {
                    false to (e.message ?: "Instagram sync error")
                }
            }
            else -> null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun runWebViewSync(appCtx: Context, providerKey: String, onDone: (Boolean, String) -> Unit) {
        var settled = false
        var web: WebView? = null
        fun finish(ok: Boolean, msg: String) {
            if (settled) return
            settled = true
            try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
            try { web?.stopLoading() } catch (_: Throwable) { }
            try { web?.destroy() } catch (_: Throwable) { }
            web = null
            onDone(ok, msg)
        }

        val timeoutRunnable = Runnable {
            finish(false, "Sync timed out — open Studio to refresh")
        }
        main.postDelayed(timeoutRunnable, 12_000L)

        try {
            val w = WebView(appCtx)
            web = w
            val s = w.settings
            s.javaScriptEnabled = true
            s.domStorageEnabled = true
            s.databaseEnabled = true
            s.javaScriptCanOpenWindowsAutomatically = false
            s.setSupportMultipleWindows(false)
            s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            s.userAgentString = if (providerKey in setOf("youtube", "facebook", "tiktok")) {
                WebSessionChecker.studioUserAgent()
            } else {
                WebSessionChecker.userAgent()
            }
            try {
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(w, true)
                }
            } catch (_: Throwable) { }

            w.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    return WebSessionChecker.isBlockedAppScheme(request?.url?.toString())
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (settled || view == null) return
                    view.postDelayed({
                        if (settled) return@postDelayed
                        view.evaluateJavascript(extractFullProfileJs(providerKey)) { raw ->
                            main.removeCallbacks(timeoutRunnable)
                            applyExtractedJson(appCtx, providerKey, raw)
                            ActivityLog.url("connector_sync: $providerKey")
                            finish(true, "$providerKey synced")
                        }
                    }, 1500L)
                }
            }
            w.loadUrl(WebSessionChecker.studioUrl(providerKey))
        } catch (e: Throwable) {
            main.removeCallbacks(timeoutRunnable)
            finish(false, e.message ?: "Sync failed")
        }
    }

    /**
     * Opens ULTRON's dedicated in-app Cosmic Connect Website portal (no external app hijacking).
     * Signs user in, navigates to Creator/Account Studio, scrapes real name/handle/avatar/stats,
     * marks connected to ULTRON, and refreshes caller UI.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun openWebConnectDialog(
        ctx: Context,
        providerKey: String,
        title: String,
        studioLabel: String,
        onConnected: () -> Unit,
        onFallbackInAppBrowser: (String) -> Unit
    ) {
        val act = ctx as? Activity
        if (act == null || act.isFinishing || act.isDestroyed) {
            onFallbackInAppBrowser(WebSessionChecker.loginUrl(providerKey))
            return
        }

        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun toast(s: String) = Toast.makeText(act, s, Toast.LENGTH_SHORT).show()

        val dlg = Dialog(act, android.R.style.Theme_Light_NoTitleBar_Fullscreen)
        var finished = false
        var webRef: WebView? = null
        var redirectedToStudio = false
        var desktopMode = false
        var lastUrl = WebSessionChecker.loginUrl(providerKey)

        fun openExternalBrowser(url: String) {
            val safe = if (url.startsWith("http://") || url.startsWith("https://")) url else WebSessionChecker.loginUrl(providerKey)
            try {
                act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {
                toast("Browser app open nahi ho saki")
            }
        }

        fun promptLabelIfMissing(after: () -> Unit) {
            if (WebSessionChecker.savedAccountName(providerKey).isNotBlank()) {
                after(); return
            }
            val hintTxt = when (providerKey) {
                "youtube" -> "Enter your YouTube Channel name"
                "facebook" -> "Enter your Facebook Page / Profile name"
                "instagram" -> "Enter your Instagram @username"
                "tiktok" -> "Enter your TikTok @username"
                else -> "Enter your Google account email or name"
            }
            val et = EditText(act).apply {
                hint = hintTxt
                setSingleLine(true)
            }
            AlertDialog.Builder(act)
                .setTitle("Connected to ULTRON")
                .setMessage("$title is now connected to ULTRON. Confirm display name (optional):")
                .setView(et)
                .setPositiveButton("Save") { _, _ ->
                    val entered = et.text.toString().trim()
                    if (entered.isNotBlank()) {
                        ConnectorMetaStore.save(act, providerKey, displayName = entered)
                    }
                    after()
                }
                .setNegativeButton("Skip") { _, _ -> after() }
                .show()
        }

        fun completeConnection(view: WebView?, promptIfBlank: Boolean) {
            if (finished) return
            val finishNow: () -> Unit = {
                if (!finished) {
                    finished = true
                    WebSessionChecker.setWebFlagged(providerKey, true)
                    try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
                    try { webRef?.destroy() } catch (_: Throwable) { }
                    try { dlg.dismiss() } catch (_: Throwable) { }
                    val saved = WebSessionChecker.savedAccountName(providerKey)
                    toast(if (saved.isNotBlank()) "Connected to ULTRON - $saved" else "$title connected to ULTRON")
                    if (promptIfBlank && saved.isBlank()) promptLabelIfMissing { onConnected() }
                    else onConnected()
                }
            }
            if (view != null) {
                view.evaluateJavascript(extractFullProfileJs(providerKey)) { raw ->
                    applyExtractedJson(act.applicationContext, providerKey, raw)
                    finishNow()
                }
            } else {
                finishNow()
            }
        }

        val shell = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF6F9FF.toInt())
        }

        // Single sleek compact Clean Frost-White top bar (maximizes full website vertical viewport!)
        val topBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.frostPanel(act, 0)
            setPadding(dp(4), dp(2), dp(6), dp(2))
            elevation = dp(3).toFloat()
        }

        val closeBtn = FrameLayout(act).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = "Close $title portal"
            setOnClickListener {
                finished = true
                try { webRef?.destroy() } catch (_: Throwable) { }
                dlg.dismiss()
            }
            addView(TextView(act).apply {
                text = "✕"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(CosmicTheme.INK_DARK)
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(-1, -1))
        }.cosmicPress()
        topBar.addView(closeBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        val backNavBtn = FrameLayout(act).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = "Back"
            setOnClickListener {
                val wv = webRef
                if (wv != null && wv.canGoBack()) wv.goBack()
                else {
                    finished = true
                    try { wv?.destroy() } catch (_: Throwable) { }
                    dlg.dismiss()
                }
            }
            addView(IconView(act, "back", CosmicTheme.INK_DARK), FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        }.cosmicPress()
        topBar.addView(backNavBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        val titleCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(act).apply {
            text = "Connect $title in ULTRON"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val subStatus = TextView(act).apply {
            text = "In-app portal - Loading..."
            textSize = 10f
            setTextColor(CosmicTheme.INK_MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(subStatus)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(2); marginEnd = dp(4) })

        // Right-side compact scrollable actions so nothing clips on narrow phones
        val actionsScroll = HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
        }
        val actionsRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val reloadBtn = FrameLayout(act).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = "Reload page"
            setOnClickListener { webRef?.reload() }
            addView(IconView(act, "refresh", CosmicTheme.ROYAL_BLUE), FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        }.cosmicPress()
        actionsRow.addView(reloadBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        val modeLabel = TextView(act).apply {
            text = "Mobile"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
        }
        val modeToggle = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            contentDescription = "Switch Mobile or Desktop view"
            background = CosmicTheme.whiteCard(act, 10, 0xFFCFE0FA.toInt(), Color.WHITE)
            setOnClickListener {
                desktopMode = !desktopMode
                modeLabel.text = if (desktopMode) "Desktop" else "Mobile"
                webRef?.let { wv ->
                    try {
                        wv.settings.userAgentString = if (desktopMode) {
                            WebSessionChecker.studioUserAgent()
                        } else {
                            WebSessionChecker.userAgent()
                        }
                        wv.settings.useWideViewPort = true
                        wv.settings.loadWithOverviewMode = true
                        wv.setInitialScale(0)
                        wv.reload()
                    } catch (_: Throwable) { }
                }
            }
            addView(IconView(act, "monitor", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(4) })
            addView(modeLabel)
        }.cosmicPress()
        actionsRow.addView(modeToggle, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(5) })

        val realBrowserBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            contentDescription = "Open real website in external browser"
            background = CosmicTheme.whiteCard(act, 10, 0xFFCFE0FA.toInt(), 0xFFEEF5FF.toInt())
            setOnClickListener {
                openExternalBrowser(webRef?.url ?: lastUrl)
            }
            addView(IconView(act, "globe", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(4) })
            addView(TextView(act).apply {
                text = "Real Site"
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(CosmicTheme.ROYAL_BLUE)
            })
        }.cosmicPress()
        actionsRow.addView(realBrowserBtn, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(5) })

        val studioJump = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            background = CosmicTheme.whiteCard(act, 10, CosmicTheme.CARD_STROKE, Color.WHITE)
            contentDescription = "Open $studioLabel"
            setOnClickListener {
                desktopMode = providerKey in setOf("youtube", "facebook", "tiktok")
                modeLabel.text = if (desktopMode) "Desktop" else "Mobile"
                webRef?.let { wv ->
                    try {
                        wv.settings.userAgentString = if (desktopMode) WebSessionChecker.studioUserAgent() else WebSessionChecker.userAgent()
                    } catch (_: Throwable) { }
                    wv.loadUrl(WebSessionChecker.studioUrl(providerKey))
                }
            }
            addView(TextView(act).apply {
                text = studioLabel
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(CosmicTheme.INK_DARK)
            })
        }.cosmicPress()
        actionsRow.addView(studioJump, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(5) })

        val confirmBtn = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(11), dp(4), dp(11), dp(4))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF16A34A.toInt(), 0xFF0D9488.toInt())
            ).apply { cornerRadius = dp(10).toFloat() }
            contentDescription = "Confirm Connected to ULTRON"
            setOnClickListener {
                try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
                val curUrl = webRef?.url.orEmpty()
                val ok = WebSessionChecker.hasLiveCookies(providerKey) ||
                    (!curUrl.contains("login", true) && !curUrl.contains("ServiceLogin", true) && curUrl.startsWith("https://"))
                if (ok) {
                    completeConnection(webRef, promptIfBlank = true)
                } else {
                    toast("Pehle website par sign in karein, phir Connected dabayein")
                }
            }
            addView(IconView(act, "check", Color.WHITE), LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(4) })
            addView(TextView(act).apply {
                text = "Connected"
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            })
        }.cosmicPress()
        actionsRow.addView(confirmBtn, LinearLayout.LayoutParams(-2, dp(36)))

        actionsScroll.addView(actionsRow)
        topBar.addView(actionsScroll, LinearLayout.LayoutParams(-2, -2))
        shell.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(CosmicTheme.ROYAL_BLUE)
        }
        shell.addView(bar, LinearLayout.LayoutParams(-1, dp(3)))

        val errorCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setBackgroundColor(0xFFF6F9FF.toInt())
            setPadding(dp(24), dp(20), dp(24), dp(20))
        }
        val errMsg = TextView(act).apply {
            text = "Website load nahi hui. Internet check karein ya Real Site par kholein."
            textSize = 13f
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
        }
        errorCard.addView(errMsg, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })
        val errBtns = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        errBtns.addView(TextView(act).apply {
            text = "Retry"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(18), dp(8), dp(18), dp(8))
            background = CosmicTheme.blueButton(act, 10)
            setOnClickListener {
                errorCard.visibility = View.GONE
                webRef?.visibility = View.VISIBLE
                webRef?.loadUrl(lastUrl)
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
        errBtns.addView(TextView(act).apply {
            text = "Open Real Browser"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.ROYAL_BLUE)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(18), dp(8), dp(18), dp(8))
            background = CosmicTheme.whiteCard(act, 10, 0xFFCFE0FA.toInt(), Color.WHITE)
            setOnClickListener { openExternalBrowser(lastUrl) }
        })
        errorCard.addView(errBtns)

        val w = WebView(act).apply {
            setBackgroundColor(Color.WHITE)
            isVerticalScrollBarEnabled = true
            isHorizontalScrollBarEnabled = true
            val s = settings
            s.javaScriptEnabled = true
            s.domStorageEnabled = true
            s.databaseEnabled = true
            s.loadWithOverviewMode = true
            s.useWideViewPort = true
            s.setSupportZoom(true)
            s.builtInZoomControls = true
            s.displayZoomControls = false
            s.textZoom = 100
            s.javaScriptCanOpenWindowsAutomatically = true
            s.setSupportMultipleWindows(true)
            s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            if (Build.VERSION.SDK_INT >= 33) {
                try { s.isAlgorithmicDarkeningAllowed = false } catch (_: Throwable) { }
            }
            // Start login pages in clean Mobile UA so the full sign-in form fits cleanly without clipping!
            try { s.userAgentString = WebSessionChecker.userAgent() } catch (_: Throwable) { }
            setInitialScale(0)
            val self = this
            try {
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(self, true)
                }
            } catch (_: Throwable) { }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    bar.progress = newProgress
                    bar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    // Redirect OAuth/login popups cleanly into the SAME WebView so they never fail silently
                    val popupWeb = WebView(act).apply {
                        settings.javaScriptEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(pv: WebView?, req: WebResourceRequest?): Boolean {
                                val pu = req?.url?.toString().orEmpty()
                                if (pu.startsWith("http://") || pu.startsWith("https://")) {
                                    self.loadUrl(pu)
                                }
                                try { pv?.destroy() } catch (_: Throwable) { }
                                return true
                            }
                        }
                    }
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    transport.webView = popupWeb
                    resultMsg.sendToTarget()
                    return true
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val raw = request?.url?.toString().orEmpty()
                    if (WebSessionChecker.isBlockedAppScheme(raw)) {
                        subStatus.text = "Stayed inside ULTRON portal"
                        return true
                    }
                    return false
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    bar.visibility = View.VISIBLE
                    errorCard.visibility = View.GONE
                    visibility = View.VISIBLE
                    if (!url.isNullOrBlank()) {
                        lastUrl = url
                        val host = try { Uri.parse(url).host ?: url } catch (_: Throwable) { url }
                        subStatus.text = "$host • In-app portal"
                    }
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame != true) return
                    val desc = error?.description?.toString().orEmpty()
                    errMsg.text = "Website load nahi hui ($desc).\nRetry dabayein ya Real Site par kholein."
                    errorCard.visibility = View.VISIBLE
                    visibility = View.GONE
                    bar.visibility = View.GONE
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    bar.visibility = View.GONE
                    try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
                    val curUrl = url.orEmpty()
                    if (curUrl.isNotBlank()) lastUrl = curUrl
                    view?.evaluateJavascript(extractFullProfileJs(providerKey)) { raw ->
                        applyExtractedJson(act.applicationContext, providerKey, raw)
                    }
                    if (!finished && WebSessionChecker.hasLiveCookies(providerKey)) {
                        val onStudio = curUrl.contains("studio.youtube.com", true) ||
                            curUrl.contains("business.facebook.com", true) ||
                            curUrl.contains("tiktokstudio", true) ||
                            (providerKey == "instagram" && !curUrl.contains("/accounts/login", true)) ||
                            (providerKey == "google" && curUrl.contains("myaccount.google.com", true))
                        if (!redirectedToStudio && !onStudio) {
                            redirectedToStudio = true
                            subStatus.text = "Signed in - syncing $studioLabel..."
                            view?.loadUrl(WebSessionChecker.studioUrl(providerKey))
                            return
                        }
                        if (onStudio) {
                            subStatus.text = "Connected - Reading account & stats..."
                            view?.postDelayed({
                                if (!finished) completeConnection(view, promptIfBlank = true)
                            }, 1600L)
                        }
                    }
                }
            }
        }
        webRef = w
        val hostFrame = FrameLayout(act)
        hostFrame.addView(w, FrameLayout.LayoutParams(-1, -1))
        hostFrame.addView(errorCard, FrameLayout.LayoutParams(-1, -1))
        shell.addView(hostFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        dlg.setContentView(shell)
        dlg.setOnDismissListener {
            if (!finished) {
                finished = true
                try { w.destroy() } catch (_: Throwable) { }
            }
        }
        dlg.show()
        w.loadUrl(WebSessionChecker.loginUrl(providerKey))
    }
}
