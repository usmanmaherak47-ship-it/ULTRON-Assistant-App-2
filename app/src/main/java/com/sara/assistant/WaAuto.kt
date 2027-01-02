package com.sara.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * WhatsApp notification padhna aur (agar user ne allow kiya ho) jawab dena.
 * Reply notification ke direct-reply se jata hai, WhatsApp kholne ki zaroorat nahi.
 */
object WaAuto {
    class Target(val action: Notification.Action, val ri: RemoteInput)
    class Entry(val t: Long, val who: String, val msg: String, val reply: String)

    private val targets = HashMap<String, Target>()
    private val hist = HashMap<String, ArrayList<Pair<String, String>>>()
    private val lastReplyAt = HashMap<String, Long>()
    private val lastReply = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val recent = ArrayList<Long>()
    private val logs = ArrayList<Entry>()
    private var logsLoaded = false
    private var lastSig = ""
    private var lastSigAt = 0L
    private val worker = Executors.newSingleThreadExecutor()

    // ---------- log ----------
    private fun logFile() = File(Store.dir(), "wa.json")

    private fun loadLogs() {
        if (logsLoaded) return
        logsLoaded = true
        try {
            val a = JSONArray(logFile().readText())
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                logs.add(Entry(o.optLong("t"), o.optString("w"), o.optString("m"), o.optString("r")))
            }
        } catch (e: Exception) { }
    }

    fun entries(): List<Entry> = synchronized(logs) { loadLogs(); ArrayList(logs) }

    fun log(who: String, msg: String, reply: String) {
        synchronized(logs) {
            loadLogs()
            logs.add(0, Entry(System.currentTimeMillis(), who, msg, reply))
            while (logs.size > 40) logs.removeAt(logs.size - 1)
            val a = JSONArray()
            for (e in logs) a.put(JSONObject().put("t", e.t).put("w", e.who).put("m", e.msg).put("r", e.reply))
            try { logFile().writeText(a.toString()) } catch (e: Exception) { }
        }
    }

    // ---------- targets ----------
    fun find(name: String): String? = synchronized(targets) {
        targets.keys.firstOrNull { it.equals(name, true) } ?: targets.keys.firstOrNull { it.contains(name, true) || name.contains(it, true) }
    }

    fun send(ctx: Context, who: String, text: String): Boolean {
        val t = synchronized(targets) { targets[who] } ?: return false
        return try {
            val i = Intent()
            val b = Bundle()
            b.putCharSequence(t.ri.resultKey, text)
            RemoteInput.addResultsToIntent(arrayOf(t.ri), i, b)
            t.action.actionIntent.send(ctx, 0, i)
            synchronized(hist) { hist.getOrPut(who) { ArrayList() }.add(Pair("model", text)) }
            lastReply[who] = text
            true
        } catch (e: Exception) { false }
    }

    private fun blocked(who: String): Boolean {
        val l = Store.s("wablock").split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return l.any { who.contains(it, true) }
    }

    // ---------- entry point (NotificationListener se) ----------
    fun onMessage(ctx: Context, who: String, text: String, group: Boolean, act: Notification.Action?, ri: RemoteInput?) {
        if (Privacy.locked()) return
        if (act != null && ri != null) synchronized(targets) { targets[who] = Target(act, ri) }
        val mode = Store.s("waauto", "Off")
        if (mode == "Off") return
        if (lastReply[who] == text) return
        if (group && !Store.b("wagroup", false)) return
        if (blocked(who)) return
        val now = System.currentTimeMillis()
        val sig = "$who|$text"
        synchronized(this) {
            if (sig == lastSig && now - lastSigAt < 5000L) return
            lastSig = sig; lastSigAt = now
        }
        synchronized(hist) {
            val h = hist.getOrPut(who) { ArrayList() }
            h.add(Pair("user", text))
            while (h.size > 8) h.removeAt(0)
        }
        val app = ctx.applicationContext
        worker.execute { try { handle(app, who, text, group, mode) } catch (e: Exception) { log(who, text, "(error: ${e.message})") } }
    }

    private fun system(group: Boolean): String {
        val me = Store.s("user").ifEmpty { "user" }
        val facts = if (Store.b("memory", true)) Store.facts().takeLast(40).joinToString("\n") { "- $it" } else ""
        val grp = if (group) "Ye group chat hai: sirf tab jawab do jab seedha $me se poochha gaya ho, warna sirf SKIP likho." else ""
        return """Tum $me ke WhatsApp assistant ho. $me ki taraf se samne wale ko chhota aur natural jawab likho, jaise $me khud likhte hain.
Language: ${Store.s("lang", "Hinglish")} (samne wala jis zabaan/script mein likhe usi mein jawab do). Style: professional, neutral and brief.
1-2 chhote vakya, lamba bhashan nahi, emoji kam. Sirf wahi text likho jo bhejna hai, aur kuch nahi.
Agar message ko jawab ki zaroorat nahi (sirf ok/thanks/emoji/forward/ad/status/call notification) ya wo kisi sensitive cheez ke baare mein hai (paise ya udhaar, OTP/password/card, bank, ghar ka pata/location, ID, pakka waada ya mulaqaat, legal/medical, jhagda, emergency) to sirf ek lafz likho: SKIP.
Khud se koi pakka waada, paisa ya raaz mat do. Agar samne wala seedha poochhe ke kya tum bot/AI ho to sach batao ke tum $me ke AI assistant ho aur $me ko bata doge.
$grp
$me ke baare mein jaankari:
$facts"""
    }

    private fun handle(ctx: Context, who: String, text: String, group: Boolean, mode: String) {
        val now = System.currentTimeMillis()
        synchronized(recent) {
            recent.removeAll { now - it > 3_600_000L }
            if ((lastReplyAt[who] ?: 0L) + 12_000L > now) return
            if (recent.size >= Store.i("wamax", 15)) { log(who, text, "(ghante ki limit poori)"); return }
        }
        val h = synchronized(hist) { ArrayList(hist[who] ?: ArrayList()) }
        val reply = Llm.ask(system(group), h) ?: run { log(who, text, "(AI error: ${Llm.lastError})"); return }
        val r = reply.trim().trim('"').trim()
        if (r.startsWith("SKIP", true)) {
            log(who, text, "(skip: jawab zaroori nahi ya sensitive)")
            Brain.tell("[Naya WhatsApp message] $who: $text . Is ka jawab user ko khud dena chahiye, user ko chhota sa batao.")
            return
        }
        if (mode == "Auto") {
            val delay = Store.i("wadelay", 0).coerceIn(0, 60)
            if (delay > 0) { try { Thread.sleep(delay * 1000L) } catch (e: InterruptedException) { } }
            val ok = send(ctx, who, r)
            synchronized(recent) { if (ok) { recent.add(now); lastReplyAt[who] = now } }
            log(who, text, if (ok) "bheja: $r" else "(bhej nahi saka, notification nahi mili)")
            if (ok) Brain.tell("[Naya WhatsApp message] $who: $text . Maine user ki taraf se ye jawab bhej diya: $r . User ko chhota sa batao.")
        } else {
            log(who, text, "draft: $r")
            Brain.tell("[Naya WhatsApp message] $who: $text . Mera suggested jawab: $r . User se poochho ke bhej doon? Haan kahe to whatsapp_reply tool (contact=$who) se bhejo.")
            draftNote(ctx, who, text, r)
        }
    }

    private fun draftNote(ctx: Context, who: String, msg: String, reply: String) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("sara_wa", "ULTRON WhatsApp drafts", NotificationManager.IMPORTANCE_DEFAULT))
            val i = Intent(ctx, WaReplyReceiver::class.java).putExtra("who", who).putExtra("text", reply)
            val pi = PendingIntent.getBroadcast(ctx, who.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val action = Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(ctx, android.R.drawable.ic_menu_send),
                "Bhejo",
                pi
            ).build()
            val n = Notification.Builder(ctx, "sara_wa").setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle("$who: $msg").setContentText("Draft: $reply")
                .setStyle(Notification.BigTextStyle().bigText("$who: $msg\n\nDraft jawab: $reply"))
                .addAction(action).setAutoCancel(true).build()
            nm.notify(who.hashCode(), n)
        } catch (e: Exception) { }
    }
}

class WaReplyReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val who = i.getStringExtra("who") ?: return
        val txt = i.getStringExtra("text") ?: return
        Store.init(c)
        val ok = WaAuto.send(c, who, txt)
        WaAuto.log(who, "(draft)", if (ok) "bheja: $txt" else "bhej nahi saka")
        c.getSystemService(NotificationManager::class.java).cancel(who.hashCode())
    }
}
