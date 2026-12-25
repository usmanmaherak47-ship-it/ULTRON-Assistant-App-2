package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * GitHub Releases se automatic OTA update:
 * Jab code GitHub main branch par push hota hai, GitHub Actions naya APK build karke
 * Release publish kar deta hai. App yahan se latest release check, download (live progress ke sath),
 * signature verify aur install karti hai.
 */
object Updater {
    const val DEFAULT_REPO = "usmanmaherak47-ship-it/ULTRON-Assistant-App-2"
    private const val ACTION = "com.sara.assistant.INSTALL_RESULT"

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    @Volatile
    private var activeReceiver: BroadcastReceiver? = null

    fun repo(): String {
        val raw = Store.s("gh_repo").trim().ifBlank { DEFAULT_REPO }
        return raw.removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removeSuffix("/")
            .removeSuffix(".git")
            .trim()
    }

    fun validRepo(r: String = repo()): Boolean = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(r)

    fun releasesUrl(r: String = repo()): String = "https://github.com/$r/releases"

    fun currentVersion(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0" } catch (_: Throwable) { "0" }

    fun currentVersionCode(ctx: Context): Long =
        try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
        } catch (_: Throwable) { 0L }

    fun lastCheckSummary(): String {
        val ts = Store.s("lastUpdCheck").toLongOrNull() ?: 0L
        val st = Store.s("lastUpdStatus").trim()
        if (ts <= 0L) return if (st.isNotBlank()) st else "Abhi tak check nahi hua"
        val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(ts))
        return if (st.isNotBlank()) "$fmt | $st" else fmt
    }

    /** a, b se naya hai? ("1.0.14.2" > "1.0.14.1", "1.0.14.1" > "1.0.14", "1.0.14" > "1.0.13") */
    fun newer(a: String, b: String): Boolean {
        val x = a.trim().removePrefix("v").split(".", "-").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val y = b.trim().removePrefix("v").split(".", "-").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }
            val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }

    private fun saveStatus(status: String) {
        Store.put("lastUpdCheck", System.currentTimeMillis().toString())
        Store.put("lastUpdStatus", status)
    }

    private fun toast(ctx: Context, s: String) = Toast.makeText(ctx.applicationContext, s, Toast.LENGTH_LONG).show()

    fun openReleasesPage(act: Activity) {
        val r = repo()
        if (!validRepo(r)) {
            toast(act, "GitHub repo set nahi hai")
            return
        }
        try {
            act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(releasesUrl(r))))
        } catch (e: Throwable) {
            toast(act, "Browser nahi khula: ${e.message}")
        }
    }

    /** App kholte hi (har 6 ghante mein ek dafa) chupke se check. */
    fun autoCheck(act: Activity) {
        if (!Store.b("autoupd", true) || !validRepo()) return
        val last = Store.s("lastUpdCheck").toLongOrNull() ?: 0L
        if (System.currentTimeMillis() - last < 6L * 3600_000L) return
        check(act, false)
    }

    fun check(act: Activity, manual: Boolean, onDone: (() -> Unit)? = null) {
        val repo = repo()
        if (!validRepo(repo)) {
            if (manual) toast(act, "Pehle GitHub repo daalo (jaise: owner/ULTRON)")
            return
        }
        if (manual) toast(act, "GitHub se update check ho raha hai...")
        Thread {
            try {
                val req = Request.Builder()
                    .url("https://api.github.com/repos/$repo/releases/latest")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "ULTRON-Updater")
                    .build()
                http.newCall(req).execute().use { r ->
                    if (r.code == 404) {
                        saveStatus("Release nahi mili (404)")
                        act.runOnUiThread {
                            onDone?.invoke()
                            if (manual && !act.isFinishing && !act.isDestroyed) {
                                AlertDialog.Builder(act)
                                    .setTitle("Release nahi mili")
                                    .setMessage("Repo: $repo\n\nGitHub repo public hona chahiye aur main branch par kam az kam ek Build & Release run mukammal hona chahiye.")
                                    .setPositiveButton("Releases kholo") { _, _ -> openReleasesPage(act) }
                                    .setNegativeButton("Theek hai", null)
                                    .show()
                            }
                        }
                        return@use
                    }
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    val j = JSONObject(r.body?.string() ?: "{}")
                    val tag = j.optString("tag_name").removePrefix("v").trim()
                    val notes = j.optString("body").trim()
                    val pageUrl = j.optString("html_url").ifBlank { releasesUrl(repo) }
                    var apk = ""
                    var size = 0L
                    val assets = j.optJSONArray("assets")
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val a = assets.optJSONObject(i) ?: continue
                            if (a.optString("name").endsWith(".apk", true)) {
                                apk = a.optString("browser_download_url")
                                size = a.optLong("size")
                                break
                            }
                        }
                    }
                    val cur = currentVersion(act)
                    val isNew = tag.isNotBlank() && newer(tag, cur)
                    saveStatus(if (isNew) "Naya version v$tag ready hai" else "Latest version (v$cur)")
                    act.runOnUiThread {
                        onDone?.invoke()
                        if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                        if (isNew) {
                            if (apk.isBlank()) {
                                if (manual) toast(act, "Naya version v$tag hai par release mein APK file attach nahi hui")
                                return@runOnUiThread
                            }
                            val sizeTxt = if (size > 0) String.format(Locale.US, "Size: %.1f MB\n", size / (1024.0 * 1024.0)) else ""
                            AlertDialog.Builder(act)
                                .setTitle("Naya version v$tag")
                                .setMessage("Abhi: v$cur\n${sizeTxt}\n" + notes.take(900).ifBlank { "Nayi update aur improvements shamil hain." })
                                .setPositiveButton("Download + Install") { _, _ -> download(act, apk, tag, size) }
                                .setNeutralButton("GitHub pe dekho") { _, _ ->
                                    try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl))) }
                                    catch (_: Throwable) { openReleasesPage(act) }
                                }
                                .setNegativeButton("Baad mein", null)
                                .show()
                        } else if (manual) {
                            toast(act, "Aap latest version (v$cur) par hain")
                        }
                    }
                }
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                saveStatus("Error: ${msg.take(40)}")
                act.runOnUiThread {
                    onDone?.invoke()
                    if (manual) toast(act, "Update check nahi ho saka: $msg")
                }
            }
        }.start()
    }

    private fun fail(act: Activity, msg: String) {
        ActivityLog.error("update: $msg")
        act.runOnUiThread {
            if (act.isFinishing || act.isDestroyed) toast(act, msg)
            else AlertDialog.Builder(act)
                .setTitle("Update install nahi hui")
                .setMessage(msg)
                .setPositiveButton("Theek hai", null)
                .setNeutralButton("Releases kholo") { _, _ -> openReleasesPage(act) }
                .show()
        }
    }

    private fun sha(b: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Naye APK ke dastkhat (signature) maujooda app se milte hain? null = pata nahi chala. */
    private fun signers(ctx: Context, apk: File?): Set<String>? {
        if (Build.VERSION.SDK_INT < 28) return null
        return try {
            val pm = ctx.packageManager
            val info = if (apk == null) pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            else pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            val si = info?.signingInfo ?: return null
            val sigs = (if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory) ?: return null
            sigs.map { sha(it.toByteArray()) }.toSet()
        } catch (_: Throwable) { null }
    }

    private fun download(act: Activity, url: String, ver: String, size: Long) {
        if (!act.packageManager.canRequestPackageInstalls()) {
            toast(act, "Pehle ULTRON ko 'Install unknown apps' ki ijazat do, phir dobara Check for Updates dabao")
            try {
                act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
            } catch (_: Throwable) { }
            return
        }
        val app = act.applicationContext
        val pad = (18 * act.resources.displayMetrics.density).toInt()
        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = size <= 0L
            max = 100
            progress = 0
        }
        val label = TextView(act).apply {
            text = if (size > 0L) String.format(Locale.US, "0%% (0.0 / %.1f MB)", size / (1024.0 * 1024.0)) else "Downloading v$ver..."
            textSize = 13f
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, pad / 2, 0, 0)
        }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
            addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(label)
        }
        val cancelled = AtomicBoolean(false)
        val dlg = if (!act.isFinishing && !act.isDestroyed) {
            AlertDialog.Builder(act)
                .setTitle("Download ho raha hai (v$ver)")
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("Radd karo") { _, _ -> cancelled.set(true) }
                .show()
        } else null

        ActivityLog.info("update download v$ver")
        Thread {
            try {
                val out = File(app.cacheDir, "update.apk")
                out.delete()
                val req = Request.Builder().url(url).header("User-Agent", "ULTRON-Updater").build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("Download server ne HTTP ${r.code} diya")
                    val body = r.body ?: throw IOException("Server ne khali jawab diya")
                    val total = if (size > 0L) size else body.contentLength()
                    var done = 0L
                    var lastUi = 0L
                    val buf = ByteArray(16 * 1024)
                    body.byteStream().use { input ->
                        out.outputStream().use { output ->
                            while (true) {
                                if (cancelled.get()) throw IOException("Download radd kar diya gaya.")
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                done += n
                                val now = System.currentTimeMillis()
                                if (now - lastUi >= 120L || (total > 0 && done >= total)) {
                                    lastUi = now
                                    val pct = if (total > 0) ((done * 100L) / total).toInt().coerceIn(0, 100) else -1
                                    val txt = if (total > 0) {
                                        String.format(Locale.US, "%d%% (%.1f / %.1f MB)", pct, done / (1024.0 * 1024.0), total / (1024.0 * 1024.0))
                                    } else {
                                        String.format(Locale.US, "%.1f MB downloaded", done / (1024.0 * 1024.0))
                                    }
                                    act.runOnUiThread {
                                        if (dlg != null && dlg.isShowing) {
                                            if (pct >= 0) { bar.isIndeterminate = false; bar.progress = pct }
                                            label.text = txt
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (total > 0 && out.length() != total) {
                        throw IOException("Download adhoora raha (${out.length()} / $total bytes). Internet check karke dobara koshish karo.")
                    }
                }
                act.runOnUiThread { try { dlg?.dismiss() } catch (_: Throwable) { } }
                val magic = out.inputStream().use { val b = ByteArray(2); it.read(b); b }
                if (magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) {
                    throw IOException("Download hui file APK nahi hai.")
                }
                val cur = signers(app, null)
                val nw = signers(app, out)
                if (cur != null && nw != null && cur.intersect(nw).isEmpty()) {
                    fail(act, "Naye APK ke dastkhat (signature) is app se alag hain, isliye Android update nahi hone deta.\n\nMaujooda: ${cur.firstOrNull()?.take(12) ?: "?"}\nNaya: ${nw.firstOrNull()?.take(12) ?: "?"}\n\nHal: Settings > Memory Core > Backup banao, purani app ek dafa uninstall karke nayi GitHub Release APK install karo, phir Backup se wapas lao. Uske baad sab automatic updates direct install hongi.")
                    return@Thread
                }
                install(act, out)
            } catch (e: Exception) {
                act.runOnUiThread { try { dlg?.dismiss() } catch (_: Throwable) { } }
                if (!cancelled.get()) fail(act, e.message ?: e.javaClass.simpleName)
                else toast(app, "Download radd kar diya gaya")
            }
        }.start()
    }

    private fun unregisterActive(app: Context) {
        val old = activeReceiver ?: return
        activeReceiver = null
        try { app.unregisterReceiver(old) } catch (_: Throwable) { }
    }

    private fun install(act: Activity, apk: File) {
        val app = act.applicationContext
        val installer = app.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        unregisterActive(app)
        val rcv = object : BroadcastReceiver() {
            @Suppress("DEPRECATION")
            override fun onReceive(c: Context, i: Intent) {
                val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
                val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                when (st) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val conf = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                        if (conf != null && (conf.action != null || conf.component != null)) {
                            try { conf.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); app.startActivity(conf) }
                            catch (e: Throwable) { unregisterActive(app); fail(act, "Install screen nahi khuli: ${e.message}") }
                        }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {
                        unregisterActive(app)
                        ActivityLog.info("update install ho gayi")
                    }
                    else -> {
                        unregisterActive(app)
                        val why = when (st) {
                            PackageInstaller.STATUS_FAILURE_ABORTED -> "Install radd kar di gayi."
                            PackageInstaller.STATUS_FAILURE_CONFLICT -> "Is app se takrao: dastkhat ya version ka masla ($msg)."
                            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Ye APK is phone ke liye munasib nahi ($msg)."
                            PackageInstaller.STATUS_FAILURE_INVALID -> "APK kharab ya adhoori hai ($msg)."
                            PackageInstaller.STATUS_FAILURE_STORAGE -> "Phone mein jagah kam hai ($msg)."
                            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Phone ne install block kar di ($msg)."
                            else -> "Install fail (code $st): $msg"
                        }
                        fail(act, why)
                    }
                }
            }
        }
        activeReceiver = rcv
        val f = IntentFilter(ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(rcv, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            app.registerReceiver(rcv, f)
        }
        try {
            installer.openSession(id).use { s ->
                apk.inputStream().use { input ->
                    s.openWrite("ultron.apk", 0, apk.length()).use { o ->
                        input.copyTo(o)
                        s.fsync(o)
                    }
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(app, id, Intent(ACTION).setPackage(app.packageName), flags)
                s.commit(pending.intentSender)
            }
        } catch (e: Throwable) {
            unregisterActive(app)
            try { installer.abandonSession(id) } catch (_: Throwable) { }
            fail(act, "Install shuru nahi hui: ${e.message}")
        }
    }
}
