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
import org.json.JSONArray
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
 * Single in-app OTA updater backed by public GitHub Releases + update.json manifest.
 * Supports Beta (prerelease) and Stable (production) channels, SHA-256 verification,
 * package ID / versionCode / minSdk / signing-cert verification, and user-confirmed
 * installation through Android's official PackageInstaller.
 */
object Updater {
    const val DEFAULT_REPO = "usmanmaherak47-ship-it/ULTRON-Assistant-App-2"
    private const val ACTION = "com.sara.assistant.INSTALL_RESULT"
    private const val MANIFEST_NAME = "update.json"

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

    fun channel(): UpdateChannel = UpdateChannel.fromId(Store.s("upd_channel", "beta"))

    fun setChannel(ch: UpdateChannel) {
        Store.put("upd_channel", ch.id)
    }

    fun validRepo(r: String = repo()): Boolean {
        val parts = r.split("/")
        if (parts.size != 2) return false
        val seg = Regex("^[A-Za-z0-9_.-]+$")
        return parts.all { it.isNotEmpty() && it != "." && it != ".." && !it.contains("..") && seg.matches(it) }
    }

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

    /** Human-readable release name (e.g. "Version 2") matching GitHub Releases. */
    fun currentReleaseLabel(ctx: Context): String =
        try { ctx.getString(R.string.release_label).trim().ifBlank { "Version 2" } } catch (_: Throwable) { "Version 2" }

    /** SHA-256 hex digest of the installed app's signing certificate (empty if unavailable). */
    fun installedCertSha256(ctx: Context): String =
        signers(ctx, null)?.firstOrNull().orEmpty()

    fun lastCheckSummary(): String {
        val ts = Store.s("lastUpdCheck").toLongOrNull() ?: 0L
        val st = Store.s("lastUpdStatus").trim()
        val ch = channel().label
        if (ts <= 0L) return "$ch | ${if (st.isNotBlank()) st else "Abhi tak check nahi hua"}"
        val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(ts))
        return if (st.isNotBlank()) "$ch | $fmt | $st" else "$ch | $fmt"
    }

    /** Backwards-compatible helper used by existing scripts/tests. */
    fun newer(a: String, b: String): Boolean = UpdateManifestHelper.isNewerVersionName(a, b)

    private fun saveStatus(status: String) {
        Store.put("lastUpdCheck", System.currentTimeMillis().toString())
        Store.put("lastUpdStatus", status)
    }

    private fun toast(ctx: Context, s: String) =
        Toast.makeText(ctx.applicationContext, s, Toast.LENGTH_LONG).show()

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

    /** Silent periodic check at app start (max once per 6 hours). */
    fun autoCheck(act: Activity) {
        if (!Store.b("autoupd", true) || !validRepo()) return
        val last = Store.s("lastUpdCheck").toLongOrNull() ?: 0L
        if (System.currentTimeMillis() - last < 6L * 3600_000L) return
        check(act, false)
    }

    private fun fetchText(url: String, accept: String): Pair<Int, String> {
        if (!UpdateManifestHelper.isAllowedDownloadUrl(url)) {
            throw IOException("Blocked untrusted update URL.")
        }
        val req = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("User-Agent", "ULTRON-Updater")
            .build()
        http.newCall(req).execute().use { r ->
            return r.code to (r.body?.string() ?: "")
        }
    }

    private fun fetchManifestForRelease(release: JSONObject, expectedPkg: String): UpdateManifest? {
        val htmlUrl = release.optString("html_url").trim()
        val manifestAsset = UpdateManifestHelper.findAssetUrl(release) { it.equals(MANIFEST_NAME, ignoreCase = true) }
        if (manifestAsset != null) {
            try {
                val (code, body) = fetchText(manifestAsset.first, "application/json")
                if (code in 200..299 && body.isNotBlank()) {
                    UpdateManifestHelper.parse(body, htmlUrl)?.let { return it }
                }
            } catch (_: Throwable) {
                // Fall through to legacy release info if manifest download fails.
            }
        }
        return UpdateManifestHelper.fromLegacyRelease(release, expectedPkg)
    }

    private fun loadLatestManifest(repo: String, ch: UpdateChannel, pkg: String): Pair<Int, UpdateManifest?> {
        // Stable tries the permanent latest/download/update.json endpoint first (no GitHub API rate limit!).
        if (ch == UpdateChannel.STABLE) {
            try {
                val (mCode, mBody) = fetchText("https://github.com/$repo/releases/latest/download/$MANIFEST_NAME", "application/json")
                if (mCode in 200..299 && mBody.isNotBlank()) {
                    val parsed = UpdateManifestHelper.parse(mBody, releasesUrl(repo))
                    if (parsed != null && !parsed.prerelease) return 200 to parsed
                }
            } catch (_: Throwable) {
                // Fall back to GitHub REST API below.
            }
            val (code, body) = fetchText("https://api.github.com/repos/$repo/releases/latest", "application/vnd.github+json")
            if (code == 404) return 404 to null
            if (code !in 200..299) throw IOException("GitHub API HTTP $code")
            return 200 to fetchManifestForRelease(JSONObject(body), pkg)
        }

        // Beta checks recent releases including prereleases.
        val (code, body) = fetchText("https://api.github.com/repos/$repo/releases?per_page=20", "application/vnd.github+json")
        if (code == 404) return 404 to null
        if (code !in 200..299) throw IOException("GitHub API HTTP $code")
        val arr = JSONArray(body)
        val picked = UpdateManifestHelper.selectRelease(arr, UpdateChannel.BETA) ?: return 404 to null
        return 200 to fetchManifestForRelease(picked, pkg)
    }

    fun check(act: Activity, manual: Boolean, onDone: (() -> Unit)? = null) {
        val repo = repo()
        val ch = channel()
        if (!validRepo(repo)) {
            if (manual) toast(act, "Pehle GitHub repo daalo (jaise: owner/ULTRON)")
            return
        }
        if (manual) toast(act, "${ch.label} update check ho raha hai...")
        Thread {
            try {
                val app = act.applicationContext
                val pkg = app.packageName
                val curName = currentVersion(app)
                val curCode = currentVersionCode(app)
                val (httpCode, manifest) = loadLatestManifest(repo, ch, pkg)

                if (httpCode == 404 || manifest == null) {
                    saveStatus("Koi release nahi mili")
                    act.runOnUiThread {
                        onDone?.invoke()
                        if (manual && !act.isFinishing && !act.isDestroyed) {
                            AlertDialog.Builder(act)
                                .setTitle("Release nahi mili (${ch.label})")
                                .setMessage("Repo: $repo\n\nYa to is channel par abhi release publish nahi hui, ya repo private hai (public repo mein bina token ke update milta hai).")
                                .setPositiveButton("Releases kholo") { _, _ -> openReleasesPage(act) }
                                .setNegativeButton("Theek hai", null)
                                .show()
                        }
                    }
                    return@Thread
                }

                when (val compat = UpdateManifestHelper.evaluateCompatibility(manifest, pkg, curName, curCode, Build.VERSION.SDK_INT)) {
                    is CompatibilityResult.UpToDate -> {
                        saveStatus("Latest (v$curName / #$curCode)")
                        act.runOnUiThread {
                            onDone?.invoke()
                            if (manual && !act.isFinishing && !act.isDestroyed) {
                                toast(act, "Aap latest ${ch.label} version (v$curName, build $curCode) par hain")
                            }
                        }
                    }
                    is CompatibilityResult.Incompatible -> {
                        saveStatus("Incompatible: v${manifest.versionName}")
                        act.runOnUiThread {
                            onDone?.invoke()
                            if (manual && !act.isFinishing && !act.isDestroyed) {
                                AlertDialog.Builder(act)
                                    .setTitle("Update compatible nahi hai")
                                    .setMessage(compat.reason)
                                    .setPositiveButton("Theek hai", null)
                                    .show()
                            }
                        }
                    }
                    is CompatibilityResult.Compatible -> {
                        val relPrefix = if (manifest.releaseLabel.isNotBlank()) "${manifest.releaseLabel} " else ""
                        val tagLabel = "${relPrefix}v${manifest.versionName}" + if (manifest.versionCode > 0) " (build ${manifest.versionCode})" else ""
                        saveStatus("Ready: $tagLabel [${manifest.channel.id}]")
                        act.runOnUiThread {
                            onDone?.invoke()
                            if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                            showUpdateDialog(act, manifest, curName, curCode)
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

    private fun showUpdateDialog(act: Activity, m: UpdateManifest, curName: String, curCode: Long) {
        val sizeTxt = if (m.sizeBytes > 0) String.format(Locale.US, "%.1f MB", m.sizeBytes / (1024.0 * 1024.0)) else "Unknown"
        val channelBadge = if (m.prerelease || m.channel == UpdateChannel.BETA) "BETA (Prerelease)" else "STABLE (Production)"
        val commitTxt = m.commitSha.take(8).ifBlank { "n/a" }
        val checksumTxt = if (m.hasManifest) "SHA-256: ${m.sha256.take(16)}… (verified)" else "SHA-256: legacy release (no update.json)"
        val curLabel = currentReleaseLabel(act)
        val newLabelPrefix = if (m.releaseLabel.isNotBlank()) "${m.releaseLabel} • " else ""
        val newVerTxt = "${newLabelPrefix}v${m.versionName}" + if (m.versionCode > 0) " (build ${m.versionCode})" else ""
        val notes = m.releaseNotes.take(900).ifBlank { "Nayi update aur improvements shamil hain." }

        val msg = buildString {
            appendLine("Channel: $channelBadge")
            appendLine("Installed: $curLabel • v$curName (build $curCode)")
            appendLine("Available: $newVerTxt")
            appendLine("Size: $sizeTxt | Commit: $commitTxt")
            appendLine(checksumTxt)
            appendLine()
            append(notes)
            if (!m.hasManifest) {
                appendLine()
                appendLine()
                append("Note: Ye purani release hai jisme update.json checksum manifest nahi hai.")
            }
        }

        val b = AlertDialog.Builder(act)
            .setTitle("ULTRON Update: $newVerTxt")
            .setMessage(msg)
            .setNeutralButton("GitHub pe dekho") { _, _ ->
                val url = m.htmlUrl.ifBlank { releasesUrl() }
                try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                catch (_: Throwable) { openReleasesPage(act) }
            }
            .setNegativeButton("Baad mein", null)

        if (m.hasManifest) {
            b.setPositiveButton("Download + Install") { _, _ -> downloadAndInstall(act, m) }
        } else {
            b.setPositiveButton("Download (Legacy)") { _, _ -> downloadAndInstall(act, m) }
        }
        b.show()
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

    /** SHA-256 signing certificate digests for installed app (apk == null) or downloaded APK file. */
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

    private fun explainInstallPermission(act: Activity) {
        if (act.isFinishing || act.isDestroyed) {
            toast(act, "Install unknown apps ki ijazat zaroori hai")
            return
        }
        AlertDialog.Builder(act)
            .setTitle("Install permission zaroori hai")
            .setMessage("Android security ke mutabiq ULTRON ko apne hi official updater se APK install karne ke liye 'Install unknown apps' ki ijazat chahiye.\n\nAapka app data mehfooz rahega aur har update aap ki manzoori ke baad hi install hogi.")
            .setPositiveButton("Settings kholo") { _, _ ->
                try {
                    act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
                } catch (e: Throwable) {
                    toast(act, "Settings nahi khul saki: ${e.message}")
                }
            }
            .setNegativeButton("Baad mein", null)
            .show()
    }

    private fun downloadAndInstall(act: Activity, m: UpdateManifest) {
        if (!UpdateManifestHelper.isAllowedDownloadUrl(m.apkUrl)) {
            fail(act, "Download URL trusted GitHub domain se nahi hai. Security ki wajah se download rok diya gaya.")
            return
        }
        if (!act.packageManager.canRequestPackageInstalls()) {
            explainInstallPermission(act)
            return
        }

        val app = act.applicationContext
        val pad = (18 * act.resources.displayMetrics.density).toInt()
        val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = m.sizeBytes <= 0L
            max = 100
            progress = 0
        }
        val label = TextView(act).apply {
            text = if (m.sizeBytes > 0L) String.format(Locale.US, "0%% (0.0 / %.1f MB)", m.sizeBytes / (1024.0 * 1024.0)) else "Downloading v${m.versionName}..."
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
                .setTitle("Download ho raha hai (v${m.versionName})")
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("Radd karo") { _, _ -> cancelled.set(true) }
                .show()
        } else null

        fun updateLabel(text: String, pct: Int = -1, indeterminate: Boolean = false) {
            act.runOnUiThread {
                if (dlg != null && dlg.isShowing) {
                    bar.isIndeterminate = indeterminate
                    if (!indeterminate && pct >= 0) bar.progress = pct
                    label.text = text
                }
            }
        }

        ActivityLog.info("update download v${m.versionName} (${m.channel.id})")
        Thread {
            val out = File(app.cacheDir, "update.apk")
            try {
                out.delete()
                val req = Request.Builder().url(m.apkUrl).header("User-Agent", "ULTRON-Updater").build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("Download server ne HTTP ${r.code} diya")
                    val body = r.body ?: throw IOException("Server ne khali jawab diya")
                    val total = if (m.sizeBytes > 0L) m.sizeBytes else body.contentLength()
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
                                    updateLabel(txt, pct, pct < 0)
                                }
                            }
                        }
                    }
                    if (m.sizeBytes > 0 && out.length() != m.sizeBytes) {
                        throw IOException("Download adhoora raha (${out.length()} / ${m.sizeBytes} bytes). Internet check karke dobara koshish karo.")
                    }
                }

                updateLabel("Verifying APK integrity & SHA-256...", indeterminate = true)

                // 1. Zip/APK magic header check
                val magic = out.inputStream().use { val b = ByteArray(2); it.read(b); b }
                if (magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) {
                    throw IOException("Download hui file valid APK nahi hai.")
                }

                // 2. SHA-256 checksum verification (mandatory whenever update.json manifest is present)
                val actualSha = UpdateManifestHelper.computeSha256(out)
                if (m.hasManifest && !UpdateManifestHelper.verifySha256Hex(actualSha, m.sha256)) {
                    throw IOException("SHA-256 checksum mismatch!\nExpected: ${m.sha256.take(16)}…\nGot: ${actualSha.take(16)}…\nSecurity ke liye APK delete kar di gayi.")
                }

                // 3. Package ID & versionCode verification from downloaded APK archive
                val arch = app.packageManager.getPackageArchiveInfo(out.absolutePath, 0)
                    ?: throw IOException("Downloaded APK metadata read nahi ho saka.")
                if (arch.packageName != app.packageName) {
                    throw IOException("Package ID mismatch: APK '${arch.packageName}' hai, installed '${app.packageName}' hai.")
                }
                val apkCode = if (Build.VERSION.SDK_INT >= 28) arch.longVersionCode else {
                    @Suppress("DEPRECATION")
                    arch.versionCode.toLong()
                }
                val curCode = currentVersionCode(app)
                if (apkCode < curCode) {
                    throw IOException("Downgrade blocked: APK versionCode ($apkCode) installed ($curCode) se chhota hai.")
                }
                if (m.hasManifest && apkCode != m.versionCode) {
                    throw IOException("Manifest mismatch: update.json versionCode ${m.versionCode} hai par APK mein $apkCode hai.")
                }

                // 4. Signing certificate compatibility check (preserves app data!)
                val curSigners = signers(app, null)
                val newSigners = signers(app, out)
                if (m.signerSha256.isNotBlank() && newSigners != null && m.signerSha256 !in newSigners) {
                    throw IOException("APK signature manifest ke expected fingerprint se match nahi karta.")
                }
                if (curSigners != null && newSigners != null && curSigners.intersect(newSigners).isEmpty()) {
                    throw IOException(
                        "Naye APK ka signing certificate is installed app se alag hai.\n\n" +
                            "Installed SHA-256: ${curSigners.firstOrNull()?.take(16) ?: "?"}…\n" +
                            "New APK SHA-256: ${newSigners.firstOrNull()?.take(16) ?: "?"}…\n\n" +
                            "Data mehfooz rakhne ke liye installation rok di gayi. GitHub Secrets mein asal signing keystore set karein taaki direct OTA update chale."
                    )
                }

                act.runOnUiThread { try { dlg?.dismiss() } catch (_: Throwable) { } }
                install(act, out)
            } catch (e: Exception) {
                try { out.delete() } catch (_: Throwable) { }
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

    /** Launches Android's official user-confirmed PackageInstaller flow. Never installs silently. */
    private fun install(act: Activity, apk: File) {
        val app = act.applicationContext
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = installer.createSession(params)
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
                            try {
                                conf.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                app.startActivity(conf)
                            } catch (e: Throwable) {
                                unregisterActive(app)
                                fail(act, "Install screen nahi khuli: ${e.message}")
                            }
                        }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {
                        unregisterActive(app)
                        ActivityLog.info("update install ho gayi")
                        try { apk.delete() } catch (_: Throwable) { }
                    }
                    else -> {
                        unregisterActive(app)
                        try { apk.delete() } catch (_: Throwable) { }
                        val why = when (st) {
                            PackageInstaller.STATUS_FAILURE_ABORTED -> "Install radd kar di gayi."
                            PackageInstaller.STATUS_FAILURE_CONFLICT -> "Signature ya version conflict ($msg)."
                            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Ye APK is phone ke liye compatible nahi ($msg)."
                            PackageInstaller.STATUS_FAILURE_INVALID -> "APK kharab ya invalid hai ($msg)."
                            PackageInstaller.STATUS_FAILURE_STORAGE -> "Phone mein storage kam hai ($msg)."
                            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android ne install block kar di ($msg)."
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
            try { apk.delete() } catch (_: Throwable) { }
            fail(act, "Install shuru nahi hui: ${e.message}")
        }
    }
}
