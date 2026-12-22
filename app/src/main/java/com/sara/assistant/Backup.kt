package com.sara.assistant

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Poora backup: yaadein, chats, diary, projects, missions, tasks, journal, settings aur websites ki text files.
 * API keys/tokens kabhi shamil nahi hote. Andar 7 purane backup rehte hain, ek copy Downloads mein.
 */
object Backup {
    private const val NAME = "ULTRON_backup.json"
    private val textExt = setOf("html", "css", "js", "json", "py", "txt", "md", "php", "java", "kt", "xml", "svg", "csv")

    private fun secret(k: String): Boolean { val l = k.lowercase(); return l.contains("key") || l.contains("token") || l.contains("pass") || l.contains("secret") }

    fun bundle(ctx: Context): JSONObject {
        val files = JSONObject()
        ctx.filesDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".json") && f.length() < 6_000_000) try { files.put(f.name, f.readText()) } catch (_: Throwable) { }
        }
        var total = 0L
        val sites = File(ctx.filesDir, "sites")
        if (sites.isDirectory) sites.walkTopDown().forEach { f ->
            if (f.isFile && f.extension.lowercase() in textExt && f.length() < 400_000 && total < 8_000_000) try {
                files.put("sites/" + f.relativeTo(sites).path.replace('\\', '/'), f.readText()); total += f.length()
            } catch (_: Throwable) { }
        }
        val prefs = JSONObject()
        for ((k, v) in Store.prefsSnapshot()) if (!secret(k) && (v is String || v is Int || v is Boolean)) prefs.put(k, v)
        return JSONObject().put("app", "ULTRON").put("version", Updater.currentVersion(ctx)).put("time", System.currentTimeMillis())
            .put("creator", Mind.CREATOR).put("files", files).put("prefs", prefs)
    }

    private fun dir(ctx: Context) = File(ctx.filesDir, "backups").also { it.mkdirs() }

    fun internalFiles(ctx: Context): List<File> = (dir(ctx).listFiles() ?: emptyArray()).filter { it.name.endsWith(".json") }.sortedByDescending { it.name }

    fun label(f: File): String = f.name.removePrefix("ULTRON_backup_").removeSuffix(".json").replace('_', ' ') + "  (" + f.length() / 1024 + " KB)"

    @Synchronized fun saveInternal(ctx: Context): String {
        return try {
            val f = File(dir(ctx), "ULTRON_backup_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".json")
            f.writeText(bundle(ctx).toString())
            internalFiles(ctx).drop(7).forEach { it.delete() }
            Store.put("lastBackup", System.currentTimeMillis().toString())
            ActivityLog.file("backup", f.name)
            f.name
        } catch (e: Throwable) { ActivityLog.error("backup fail: ${e.message}"); "" }
    }

    fun autoIfDue(ctx: Context) {
        if (!Store.b("autobackup", true)) return
        val last = Store.s("lastBackup").toLongOrNull() ?: 0L
        if (System.currentTimeMillis() - last > 12L * 3600_000L) saveInternal(ctx)
    }

    /** Andar ka backup + Downloads/ULTRON_backup.json. */
    fun backupNow(ctx: Context): String {
        val n = saveInternal(ctx)
        if (n.isEmpty()) return "Backup nahi ban saka"
        val d = try { exportDownloads(ctx) } catch (e: Throwable) { "Downloads copy nahi hui (${e.message})" }
        return "Backup ban gaya: $n\n$d"
    }

    private fun exportDownloads(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 29) return "Downloads copy: Android 10+ chahiye"
        val r = ctx.contentResolver
        val col = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        try { r.delete(col, "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?", arrayOf(NAME, Environment.DIRECTORY_DOWNLOADS + "/")) } catch (_: Throwable) { }
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, NAME)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
        }
        val uri = r.insert(col, v) ?: return "Downloads copy nahi bani"
        r.openOutputStream(uri, "w")?.use { it.write(bundle(ctx).toString().toByteArray(Charsets.UTF_8)) }
        return "Downloads/$NAME mein bhi copy hai"
    }

    fun restore(ctx: Context, f: File): String = try { restoreText(ctx, f.readText()) } catch (e: Throwable) { "Restore nahi hua: ${e.message}" }

    fun restoreFromDownloads(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 29) return "Downloads se restore ke liye Android 10+ chahiye"
        return try {
            val col = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val c = ctx.contentResolver.query(col, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(NAME), "${MediaStore.MediaColumns.DATE_ADDED} DESC")
            val id = c?.use { if (it.moveToFirst()) it.getLong(0) else -1L } ?: -1L
            if (id < 0) return "Downloads mein $NAME nahi mili"
            val uri = android.content.ContentUris.withAppendedId(col, id)
            val text = ctx.contentResolver.openInputStream(uri)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: return "File padh nahi saka"
            restoreText(ctx, text)
        } catch (e: Throwable) { "Restore nahi hua: ${e.message}" }
    }

    @Synchronized private fun restoreText(ctx: Context, text: String): String {
        val j = JSONObject(text)
        if (j.optString("app") != "ULTRON") return "ye ULTRON ka backup nahi hai"
        saveInternal(ctx) // restore se pehle safety backup
        val files = j.optJSONObject("files") ?: return "backup mein files nahi"
        var n = 0
        val it = files.keys()
        while (it.hasNext()) {
            val name = it.next()
            if (name.contains("..") || name.startsWith("/")) continue
            val dest = if (name.startsWith("sites/")) File(File(ctx.filesDir, "sites"), name.removePrefix("sites/")) else if (!name.contains("/")) File(ctx.filesDir, name) else continue
            try { dest.parentFile?.mkdirs(); dest.writeText(files.getString(name)); n++ } catch (_: Throwable) { }
        }
        val prefs = j.optJSONObject("prefs")
        if (prefs != null) { val pk = prefs.keys(); while (pk.hasNext()) { val k = pk.next(); if (!secret(k)) when (val v = prefs.get(k)) { is String, is Int, is Boolean -> Store.put(k, v) } } }
        ActivityLog.info("restore mukammal: $n files")
        return "Restore ho gaya: $n files. Settings/API keys wahi rahin jo ab hain."
    }
}
