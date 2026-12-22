package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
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
                    val assets = j.optJSONArray("assets")
                    if (assets != null) for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        if (a.optString("name").endsWith(".apk", true)) { apk = a.optString("browser_download_url"); break }
                    }
                    val cur = currentVersion(act)
                    act.runOnUiThread {
                        if (act.isFinishing) return@runOnUiThread
                        if (tag.isNotBlank() && newer(tag, cur)) {
                            if (apk.isBlank()) { if (manual) toast(act, "Naya version $tag hai par release mein APK file nahi hai"); return@runOnUiThread }
                            AlertDialog.Builder(act).setTitle("Naya version $tag")
                                .setMessage("Abhi $cur hai.\n\n" + notes.take(700).ifBlank { "Chhoti update." })
                                .setPositiveButton("Download + Install") { _, _ -> download(act, apk, tag) }
                                .setNegativeButton("Baad mein", null).show()
                        } else if (manual) toast(act, "Aap latest version ($cur) par hain")
                    }
                }
            } catch (e: Exception) {
                if (manual) act.runOnUiThread { toast(act, "Update check nahi ho saka: " + (e.message ?: e.javaClass.simpleName)) }
            }
        }.start()
    }

    @android.annotation.SuppressLint("InlinedApi")
    private fun download(act: Activity, url: String, ver: String) {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            toast(act, "Pehle ULTRON ko 'Install unknown apps' ki ijazat do, phir dobara Check for Updates dabao")
            try { act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}"))) } catch (_: Throwable) { }
            return
        }
        val app = act.applicationContext
        try {
            val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            try { File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ULTRON_update.apk").delete() } catch (_: Throwable) { }
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle("ULTRON $ver")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "ULTRON_update.apk")
            val id = dm.enqueue(req)
            val rcv = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) != id) return
                    try { app.unregisterReceiver(this) } catch (_: Throwable) { }
                    install(app, dm, id)
                }
            }
            val f = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
            // 3-argument overload API 26 se hai; DownloadManager ka broadcast system se aata hai
            app.registerReceiver(rcv, f, Context.RECEIVER_EXPORTED)
            toast(app, "Download shuru ho gaya. Mukammal hote hi install screen khulegi.")
        } catch (e: Throwable) { toast(app, "Download shuru nahi hua: ${e.message}") }
    }

    private fun install(app: Context, dm: DownloadManager, id: Long) {
        try {
            val c = dm.query(DownloadManager.Query().setFilterById(id))
            val ok = c.use { it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL }
            if (!ok) { toast(app, "Download mukammal nahi hua. Dobara try karo."); return }
            val uri = dm.getUriForDownloadedFile(id)
            if (uri == null) { toast(app, "APK Downloads mein ULTRON_update.apk hai; use khol kar install karo."); return }
            app.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) { toast(app, "Install screen nahi khuli. Downloads mein ULTRON_update.apk khol kar install karo.") }
    }
}
