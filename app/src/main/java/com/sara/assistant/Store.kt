package com.sara.assistant

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Store {
    private lateinit var ctx: Context
    private lateinit var p: SharedPreferences

    fun init(c: Context) { ctx = c.applicationContext; p = ctx.getSharedPreferences("sara", Context.MODE_PRIVATE) }
    // Older SARA/ULTRON test builds may have stored the same key using another type.
    // Never let a stale SharedPreferences type crash the app during its first screen.
    fun s(k: String, d: String = ""): String = try { p.getString(k, d) ?: d } catch (_: ClassCastException) { d }
    fun i(k: String, d: Int = 0): Int = try { p.getInt(k, d) } catch (_: ClassCastException) { d }
    fun b(k: String, d: Boolean = false): Boolean = try { p.getBoolean(k, d) } catch (_: ClassCastException) { d }
    fun put(k: String, v: Any) {
        val e = p.edit()
        when (v) { is String -> e.putString(k, v); is Int -> e.putInt(k, v); is Boolean -> e.putBoolean(k, v) }
        e.apply()
    }

    fun dir(): File = ctx.filesDir
    fun arr(n: String): JSONArray = load(n)
    fun saveArr(n: String, a: JSONArray) = save(n, a)
    fun prefsSnapshot(): Map<String, Any?> = p.all
    private fun file(n: String) = File(ctx.filesDir, n)
    private fun load(n: String): JSONArray = try { JSONArray(file(n).readText()) } catch (e: Exception) { JSONArray() }
    private fun save(n: String, a: JSONArray) { file(n).writeText(a.toString()) }

    fun facts(): List<String> { val a = load("memory.json"); return (0 until a.length()).map { a.getString(it) } }
    fun addFact(t: String) {
        if (t.isBlank()) return
        val a = load("memory.json")
        val n = t.trim()
        for (i in 0 until a.length()) if (a.optString(i).equals(n, true)) return
        a.put(n); save("memory.json", a)
    }
    /** Jis yaad mein ye text ho use hata deta hai; kitni hatayi wo wapas deta hai. */
    fun forgetFact(part: String): Int {
        if (part.isBlank()) return 0
        val l = facts().filter { !it.contains(part.trim(), true) }
        val removed = facts().size - l.size
        if (removed > 0) save("memory.json", JSONArray(l))
        return removed
    }
    fun sessions(): List<String> { val a = load("sessions.json"); return (0 until a.length()).map { a.getString(it) } }
    fun addSession(t: String) {
        if (t.isBlank()) return
        val a = load("sessions.json"); a.put(t.take(600))
        while (a.length() > 60) a.remove(0)
        save("sessions.json", a)
    }
    fun delFact(i: Int) { val l = facts().toMutableList(); if (i in l.indices) l.removeAt(i); save("memory.json", JSONArray(l)) }

    fun chats(): JSONArray = load("chats.json")
    fun chatCount(): Int { val a = chats(); var n = 0; for (i in 0 until a.length()) if (a.getJSONObject(i).getJSONArray("msgs").length() > 0) n++; return n }
    fun newChat(): Int {
        val a = chats()
        a.put(JSONObject().put("time", System.currentTimeMillis()).put("title", "New chat").put("msgs", JSONArray()))
        save("chats.json", a); return a.length() - 1
    }
    fun addMsg(idx: Int, role: String, text: String) {
        val a = chats(); val c = a.optJSONObject(idx) ?: return
        val m = c.getJSONArray("msgs")
        m.put(JSONObject().put("r", role).put("t", text).put("ts", System.currentTimeMillis()))
        if (role == "u" && c.optString("title") == "New chat") c.put("title", text.take(40))
        save("chats.json", a)
    }
    fun delChat(idx: Int) {
        val a = chats(); val n = JSONArray()
        for (i in 0 until a.length()) if (i != idx) n.put(a.get(i))
        save("chats.json", n)
    }
    @Synchronized fun queueIncoming(line: String) {
        if (line.isBlank()) return
        val a = load("inbox.json")
        a.put(line.take(1000))
        while (a.length() > 20) a.remove(0)
        save("inbox.json", a)
    }

    @Synchronized fun drainIncoming(): List<String> {
        val a = load("inbox.json")
        val out = (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
        file("inbox.json").delete()
        return out
    }

    @Synchronized fun clearIncoming() { file("inbox.json").delete() }

    fun clearMemory() {
        file("memory.json").delete()
        file("chats.json").delete()
        file("inbox.json").delete()
        file("journal.json").delete()
        file("sessions.json").delete()
        file("mind.json").delete()
        file("projects.json").delete()
        file("missions.json").delete()
    }
    fun bytes(): Long = listOf("memory.json", "chats.json", "journal.json", "tasks.json", "sessions.json", "mind.json", "projects.json", "missions.json").sumOf { file(it).length() }
    fun resetAll() {
        p.edit().clear().apply()
        listOf("memory.json", "chats.json", "inbox.json", "avatar.png", "chars.json", "wa.json", "crash.log", "journal.json", "tasks.json", "sessions.json").forEach { file(it).delete() }
        File(ctx.filesDir, "characters").deleteRecursively()
    }
}
