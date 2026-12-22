package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * GitHub Releases se OTA update: app latest release ka tag dekhti hai, naya ho to APK download karke
 * install screen kholti hai. Release banane ka kaam release.sh karta hai (Termux se).
 */
object Updater {
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()
    }

    fun repo(): String = Store.s("gh_repo").trim()
        .removePrefix("https://github.com/").removePrefix("http://github.com/").removeSuffix("/").removeSuffix(".git")

    fun validRepo(r: String = repo()): Boolean = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(r)

    fun currentVersion(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0" } catch (_: Throwable) { "0" }

    /** a, b se naya hai? ("1.0.10" > "1.0.9") */
    fun newer(a: String, b: String): Boolean {
        val x = a.trim().removePrefix("v").split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val y = b.trim().removePrefix("v").split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }
            val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }

    private fun toast(ctx: Context, s: String) = Toast.makeText(ctx.applicationContext, s, Toast.LENGTH_LONG).show()

    /** App kholte hi (din mein kuch dafa se zyada nahi) chupke se check. */
    fun autoCheck(act: Activity) {
        if (!Store.b("autoupd", true) || !validRepo()) return
        val last = Store.s("lastUpdCheck").toLongOrNull() ?: 0L
        if (System.currentTimeMillis() - last < 6L * 3600_000L) return
        check(act, false)
    }

    fun check(act: Activity, manual: Boolean) {
        val repo = repo()
        if (!validRepo(repo)) {
            if (manual) toast(act, "Pehle GitHub repo daalo (jaise: naam/ULTRON)")
            return
        }
        if (manual) toast(act, "Update check ho raha hai...")
        Thread {
            try {
                val req = Request.Builder().url("https://api.github.com/repos/$repo/releases/latest")
                    .header("Accept", "application/vnd.github+json").header("User-Agent", "ULTRON-Updater").build()
                http.newCall(req).execute().use { r ->
                    if (r.code == 404) {
                        if (manual) act.runOnUiThread { toast(act, "Release nahi mili. Repo public ho aur ek release bani ho (release.sh chalao).") }
                        return@use
                    }
                    if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                    val j = JSONObject(r.body?.string() ?: "{}")
                    Store.put("lastUpdCheck", System.currentTimeMillis().toString())
                    val tag = j.optString("tag_name").removePrefix("v")
                    val notes = j.optString("body").trim()
                    var apk = ""
                    var size = 0L
                    val assets = j.optJSONArray("assets")
                    if (assets != null) for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        if (a.optString("name").endsWith(".apk", true)) { apk = a.optString("browser_download_url"); size = a.optLong("size"); break }
                    }
                    val cur = currentVersion(act)
                    act.runOnUiThread {
                        if (act.isFinishing) return@runOnUiThread
                        if (tag.isNotBlank() && newer(tag, cur)) {
                            if (apk.isBlank()) { if (manual) toast(act, "Naya version $tag hai par release mein APK file nahi hai"); return@runOnUiThread }
                            AlertDialog.Builder(act).setTitle("Naya version $tag")
                                .setMessage("Abhi $cur hai.\n\n" + notes.take(700).ifBlank { "Chhoti update." })
                                .setPositiveButton("Download + Install") { _, _ -> download(act, apk, tag, size) }
                                .setNegativeButton("Baad mein", null).show()
                        } else if (manual) toast(act, "Aap latest version ($cur) par hain")
                    }
                }
            } catch (e: Exception) {
                if (manual) act.runOnUiThread { toast(act, "Update check nahi ho saka: " + (e.message ?: e.javaClass.simpleName)) }
            }
        }.start()
    }

    private const val ACTION = "com.sara.assistant.INSTALL_RESULT"

    private fun fail(act: Activity, msg: String) {
        ActivityLog.error("update: $msg")
        act.runOnUiThread {
            if (act.isFinishing) toast(act, msg)
            else AlertDialog.Builder(act).setTitle("Update install nahi hui").setMessage(msg).setPositiveButton("Theek hai", null).show()
        }
    }

    private fun sha(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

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
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            toast(act, "Pehle ULTRON ko 'Install unknown apps' ki ijazat do, phir dobara Check for Updates dabao")
            try { act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}"))) } catch (_: Throwable) { }
            return
        }
        val app = act.applicationContext
        toast(app, "Download shuru ho gaya (v$ver)...")
        ActivityLog.info("update download v$ver")
        Thread {
            try {
                val out = File(app.cacheDir, "update.apk")
                out.delete()
                val req = Request.Builder().url(url).header("User-Agent", "ULTRON-Updater").build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("Download server ne HTTP ${r.code} diya")
                    val body = r.body ?: throw IOException("Server ne khali jawab diya")
                    out.outputStream().use { o -> body.byteStream().copyTo(o) }
                }
                if (size > 0 && out.length() != size) throw IOException("Download adhoora raha (${out.length()} / $size bytes). Internet check karke dobara koshish karo.")
                val magic = out.inputStream().use { val b = ByteArray(2); it.read(b); b }
                if (magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) throw IOException("Download hui file APK nahi hai.")
                val cur = signers(app, null)
                val nw = signers(app, out)
                if (cur != null && nw != null && cur.intersect(nw).isEmpty()) {
                    fail(act, "Naye APK ke dastkhat (signature) is app se alag hain, isliye Android update nahi hone deta.\n\nMaujooda: ${cur.firstOrNull()?.take(12) ?: "?"}\nNaya: ${nw.firstOrNull()?.take(12) ?: "?"}\n\nHal: Settings > Memory Core > Backup abhi banao, phir app uninstall karke nayi APK install karo, aur Backup se wapas lao (API key dobara daalni hogi).")
                    return@Thread
                }
                install(act, out)
            } catch (e: Exception) { fail(act, e.message ?: e.javaClass.simpleName) }
        }.start()
    }

    private fun install(act: Activity, apk: File) {
        val app = act.applicationContext
        val installer = app.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        val rcv = object : BroadcastReceiver() {
            @Suppress("DEPRECATION")
            override fun onReceive(c: Context, i: Intent) {
                val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
                val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                when (st) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val conf = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                        try { conf?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); app.startActivity(conf) } catch (e: Throwable) { fail(act, "Install screen nahi khuli: ${e.message}") }
                    }
                    PackageInstaller.STATUS_SUCCESS -> { try { app.unregisterReceiver(this) } catch (_: Throwable) { }; ActivityLog.info("update install ho gayi") }
                    else -> {
                        try { app.unregisterReceiver(this) } catch (_: Throwable) { }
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
        val f = IntentFilter(ACTION)
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(rcv, f, Context.RECEIVER_NOT_EXPORTED) else app.registerReceiver(rcv, f)
        try {
            installer.openSession(id).use { s ->
                apk.inputStream().use { input -> s.openWrite("ultron.apk", 0, apk.length()).use { o -> input.copyTo(o); s.fsync(o) } }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(app, id, Intent(ACTION).setPackage(app.packageName), flags)
                s.commit(pending.intentSender)
            }
        } catch (e: Throwable) {
            try { app.unregisterReceiver(rcv) } catch (_: Throwable) { }
            try { installer.abandonSession(id) } catch (_: Throwable) { }
            fail(act, "Install shuru nahi hui: ${e.message}")
        }
    }
}
