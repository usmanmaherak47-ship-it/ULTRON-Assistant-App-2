package com.sara.assistant

import com.sara.assistant.security.SecureVault
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Real HTTP PC-Phone Bridge extensions (clipboard push/pull, notification mirror,
 * file sharing queue, remote commands) layered cleanly on top of the existing
 * WorkstationManager endpoint (`ws_remote_url` + encrypted `ws_remote_token`).
 * Never fakes a connection when no PC URL is configured or reachable.
 */
object JarvisBridgeExtras {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private const val FILE_QUEUE = "bridge_file_queue.json"

    fun isNotifMirrorOn(): Boolean = Store.b("bridge_notif_mirror", false)
    fun setNotifMirrorOn(on: Boolean) = Store.put("bridge_notif_mirror", on)
    fun isClipSyncOn(): Boolean = Store.b("bridge_clip_sync", true)
    fun setClipSyncOn(on: Boolean) = Store.put("bridge_clip_sync", on)

    private fun baseUrl(): String = Store.s("ws_remote_url").trim().trimEnd('/')
    private fun token(): String = try { SecureVault.get("ws_remote_token").trim() } catch (_: Throwable) { "" }

    private fun addAuth(b: Request.Builder): Request.Builder {
        val t = token()
        if (t.isNotBlank()) b.header("Authorization", "Bearer $t")
        return b
    }

    fun isConfigured(): Boolean = baseUrl().isNotBlank()

    fun pushClipboardSync(text: String): Pair<Boolean, String> {
        val url = baseUrl()
        if (url.isBlank()) return false to "PC URL not configured — set URL above first"
        if (text.isBlank()) return false to "Clipboard text is empty"
        return try {
            val body = JSONObject().put("text", text.take(4000)).toString().toRequestBody(jsonType)
            val req = addAuth(Request.Builder().url("$url/clipboard").post(body)).build()
            client.newCall(req).execute().use { r ->
                if (r.isSuccessful) {
                    ProactiveBrain.recordAction("pc_bridge", "Pushed clipboard to PC", "Manual clipboard sync")
                    true to "Clipboard sent to PC (HTTP ${r.code})"
                } else {
                    false to "PC rejected clipboard (HTTP ${r.code})"
                }
            }
        } catch (e: Throwable) {
            SelfHealingEngine.enqueueOffline("bridge_clip", text.take(1000))
            false to "PC unreachable (${e.message ?: "offline"}) — queued for retry"
        }
    }

    fun pullClipboardSync(): Pair<Boolean, String> {
        val url = baseUrl()
        if (url.isBlank()) return false to "PC URL not configured"
        return try {
            val req = addAuth(Request.Builder().url("$url/clipboard").get()).build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return false to "PC clipboard pull failed (HTTP ${r.code})"
                val raw = r.body?.string().orEmpty()
                val text = try { JSONObject(raw).optString("text", raw) } catch (_: Throwable) { raw }
                true to text
            }
        } catch (e: Throwable) {
            false to "PC unreachable: ${e.message ?: "connection failed"}"
        }
    }

    fun sendRemoteCommand(command: String): Pair<Boolean, String> {
        val url = baseUrl()
        if (url.isBlank()) return false to "PC URL not configured — cannot send '$command'"
        return try {
            val body = JSONObject().put("command", command).toString().toRequestBody(jsonType)
            val req = addAuth(Request.Builder().url("$url/command").post(body)).build()
            client.newCall(req).execute().use { r ->
                if (r.isSuccessful) {
                    ProactiveBrain.recordAction("pc_bridge", "Sent PC command: $command", "Remote control action")
                    true to "Command '$command' delivered (HTTP ${r.code})"
                } else {
                    false to "Command failed (HTTP ${r.code})"
                }
            }
        } catch (e: Throwable) {
            false to "PC unreachable: ${e.message ?: "error"}"
        }
    }

    fun mirrorNotificationAsync(title: String, text: String) {
        val url = baseUrl()
        if (url.isBlank() || !isNotifMirrorOn()) return
        Thread {
            try {
                val body = JSONObject()
                    .put("title", title.take(80))
                    .put("text", text.take(240))
                    .put("ts", System.currentTimeMillis())
                    .toString()
                    .toRequestBody(jsonType)
                val req = addAuth(Request.Builder().url("$url/notification").post(body)).build()
                client.newCall(req).execute().close()
            } catch (_: Throwable) { }
        }.start()
    }

    private fun qFile() = File(Store.dir(), FILE_QUEUE)

    @Synchronized
    fun fileQueue(): List<String> {
        return try {
            val f = qFile()
            if (!f.exists()) return emptyList()
            val a = JSONArray(f.readText())
            List(a.length()) { a.optString(it) }.filter { it.isNotBlank() }
        } catch (_: Throwable) { emptyList() }
    }

    @Synchronized
    fun addFileNote(label: String) {
        if (label.isBlank()) return
        try {
            val a = try {
                val f = qFile()
                if (f.exists()) JSONArray(f.readText()) else JSONArray()
            } catch (_: Throwable) { JSONArray() }
            a.put(label.take(180))
            qFile().writeText(a.toString())
        } catch (_: Throwable) { }
    }

    @Synchronized
    fun clearFileQueue() {
        try { qFile().delete() } catch (_: Throwable) { }
    }
}
