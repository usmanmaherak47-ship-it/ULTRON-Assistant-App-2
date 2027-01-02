package com.sara.assistant

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ComponentCallbacks2
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.init(this)
        CrashLog.crumb("app start")
        Thread { try { CrashLog.capturePreviousExit(this) } catch (_: Throwable) { } }.start()

        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            val sw = StringWriter()
            try {
                e.printStackTrace(PrintWriter(sw))
                CrashLog.write(this, CrashLog.header("REAL CRASH (code exception)", this) +
                    "thread=${t.name}\n\n$sw".take(12000))
            } catch (_: Throwable) { }
            try { old?.uncaughtException(t, e) } catch (_: Throwable) { e.printStackTrace() }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) CrashLog.crumb("memory warning level=$level")
        try { WebAgent.trimMemory(level) } catch (_: Throwable) { }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            UltronDashboardView.releaseCache()
            CosmicDashboardArtView.releaseCache()
            CosmicHologramView.releaseCache()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        CrashLog.crumb("onLowMemory")
        try { WebAgent.trimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE) } catch (_: Throwable) { }
        UltronDashboardView.releaseCache()
        CosmicDashboardArtView.releaseCache()
        CosmicHologramView.releaseCache()
    }
}

object CrashLog {
    private const val REPORT_NAME = "ULTRON_crash.txt"
    private var app: Context? = null
    private val fmt = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault())

    fun init(c: Context) { app = c.applicationContext }

    /** Aakhri kuch kaam yaad rakhta hai taaki app achanak band ho to pata chale kya ho raha tha. */
    @Synchronized fun crumb(what: String) {
        val c = app ?: return
        try {
            val p = c.getSharedPreferences("ultron_crash", Context.MODE_PRIVATE)
            val list = (p.getString("crumbs", "") ?: "").split("\n").filter { it.isNotBlank() }.toMutableList()
            list.add(SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + "  " + what.take(90))
            while (list.size > 16) list.removeAt(0)
            p.edit().putString("crumbs", list.joinToString("\n")).apply()
        } catch (_: Throwable) { }
    }

    private fun crumbs(c: Context): String = try {
        c.getSharedPreferences("ultron_crash", Context.MODE_PRIVATE).getString("crumbs", "") ?: ""
    } catch (_: Throwable) { "" }

    private fun deviceInfo(c: Context): String = try {
        val am = c.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        "Device: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "RAM free: ${mi.availMem / 1048576} MB of ${mi.totalMem / 1048576} MB | low-memory: ${mi.lowMemory}\n" +
            "ULTRON version: ${try { c.packageManager.getPackageInfo(c.packageName, 0).versionName } catch (_: Throwable) { "?" }}"
    } catch (_: Throwable) { "Device info nahi mili" }

    fun header(kind: String, c: Context): String =
        "ULTRON report: $kind\nTime: ${fmt.format(Date())}\n${deviceInfo(c)}\n\n" +
            "Aakhri kaam (crumbs):\n${crumbs(c).ifBlank { "(koi nahi)" }}\n\n"

    fun read(ctx: Context): String? = try {
        val f = File(ctx.filesDir, "crash.log")
        if (f.exists()) f.readText().ifBlank { null } else null
    } catch (_: Throwable) { null }

    fun lastSummary(ctx: Context): String =
        try { ctx.getSharedPreferences("ultron_crash", Context.MODE_PRIVATE).getString("last_summary", "Koi record nahi") ?: "Koi record nahi" }
        catch (_: Throwable) { "Koi record nahi" }

    fun write(ctx: Context, message: String) {
        try { File(ctx.filesDir, "crash.log").writeText(message.take(16000)) } catch (_: Throwable) { }
        try { writeDownloads(ctx, message.take(16000)) } catch (_: Throwable) { }
    }

    private fun writeDownloads(ctx: Context, message: String) {
        if (Build.VERSION.SDK_INT < 29) return
        val resolver = ctx.contentResolver
        val collection: Uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?"
        val args = arrayOf(REPORT_NAME, Environment.DIRECTORY_DOWNLOADS + "/")
        try { resolver.delete(collection, selection, args) } catch (_: Throwable) { }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, REPORT_NAME)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
        }
        val uri = resolver.insert(collection, values) ?: return
        resolver.openOutputStream(uri, "w")?.use { it.write(message.toByteArray(Charsets.UTF_8)) }
    }

    private fun reasonName(r: Int): String = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE CRASH"
        ApplicationExitInfo.REASON_ANR -> "ANR (app hang)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW MEMORY (Android ne band kiya)"
        ApplicationExitInfo.REASON_SIGNALED -> "KILLED (signal)"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE RESOURCE USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER STOPPED"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT SELF"
        else -> "OTHER ($r)"
    }

    /**
     * Pichli dafa app kyun band hui, uski sahi tasveer. Sirf asli crash/ANR "crash" kehlate hain.
     * Low-memory ya "stop ... due to" Android/Infinix ka memory-battery manager hota hai; wo code ka bug nahi.
     */
    fun capturePreviousExit(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        val prefs = ctx.getSharedPreferences("ultron_crash", Context.MODE_PRIVATE)
        val lastSeen = prefs.getLong("last_exit_timestamp", 0L)
        val manager = ctx.getSystemService(ActivityManager::class.java) ?: return
        val exits = manager.getHistoricalProcessExitReasons(ctx.packageName, 0, 8)
        val latest = exits.filter { it.timestamp > lastSeen }.maxByOrNull { it.timestamp } ?: return
        prefs.edit().putLong("last_exit_timestamp", latest.timestamp).apply()

        val realCrash = latest.reason in setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR)
        val systemKill = latest.reason in setOf(ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, ApplicationExitInfo.REASON_SIGNALED)
        val whenText = fmt.format(Date(latest.timestamp))
        prefs.edit().putString("last_summary", "$whenText - ${reasonName(latest.reason)}").apply()
        if (!realCrash && !systemKill) return
        // Normal cached background eviction (importance >= 400) on 3-4 GB devices is expected OS behavior, not a crash popup.
        if (!realCrash && latest.importance >= 400) return

        val trace = if (!realCrash) "" else try {
            val input = latest.traceInputStream
            if (input == null) "(Android ne stack trace nahi diya)" else input.use {
                val bytes = ByteArray(9000)
                val count = it.read(bytes)
                if (count > 0) String(bytes, 0, count, Charsets.UTF_8) else "(Khali stack trace)"
            }
        } catch (e: Throwable) { "(Trace padh nahi saka: ${e.message})" }

        val report = buildString {
            append(header(if (realCrash) "REAL CRASH (Android record)" else "ANDROID NE APP BAND KI (code ka crash nahi)", ctx))
            appendLine("Exit time: $whenText")
            appendLine("Reason: ${reasonName(latest.reason)} (code ${latest.reason})")
            appendLine("Description: ${latest.description ?: "(none)"}")
            appendLine("Process: ${latest.processName} | importance=${latest.importance} | rss=${latest.rss / 1024} MB")
            if (!realCrash) {
                appendLine()
                appendLine("Matlab: Infinix/Android ka memory ya battery manager background mein ULTRON ko roka.")
                appendLine("Hal: 1) Settings > Permissions > Battery unrestricted ON")
                appendLine("     2) Recents mein ULTRON card par lock/pin lagao")
                appendLine("     3) Phone Manager / Battery mein ULTRON ko Auto-start + Background allow karo")
                appendLine("     4) Voice session ke dauran doosri bhari apps band rakho")
            } else {
                appendLine("--- SYSTEM TRACE ---")
                append(trace)
            }
        }
        write(ctx, report)
    }

    fun clear(ctx: Context) { try { File(ctx.filesDir, "crash.log").delete() } catch (_: Throwable) { } }
}
