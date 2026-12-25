package com.sara.assistant

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Alarms, Timers (AlarmClock intents) aur local scheduled Reminders (AlarmManager + Notifications). */
object Reminders {
    private const val FILE = "reminders.json"
    private const val CHANNEL = "ultron_reminders"

    data class Item(val id: Int, val title: String, val atMs: Long, val done: Boolean)

    private fun fmtTime(ms: Long): String =
        SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(ms))

    fun list(): List<Item> {
        val a = Store.arr(FILE)
        val out = ArrayList<Item>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            out.add(Item(o.optInt("id"), o.optString("title"), o.optLong("at"), o.optBoolean("done", false)))
        }
        return out.sortedBy { it.atMs }
    }

    private fun save(items: List<Item>) {
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("id", it.id).put("title", it.title).put("at", it.atMs).put("done", it.done))
        }
        Store.saveArr(FILE, a)
    }

    fun setAlarm(ctx: Context, hour: Int, minute: Int, label: String = "ULTRON Alarm"): String {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, h)
                putExtra(AlarmClock.EXTRA_MINUTES, m)
                putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "ULTRON Alarm" })
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            val hhmm = String.format(Locale.US, "%02d:%02d", h, m)
            Memory.journal("alarm", "Alarm lagaya: $hhmm ($label)")
            "Alarm set ho gaya: $hhmm ($label)"
        } catch (e: Throwable) {
            "Alarm app nahi khul saki: ${e.message ?: "Clock app missing"}"
        }
    }

    fun setTimer(ctx: Context, seconds: Int, label: String = "ULTRON Timer"): String {
        val sec = seconds.coerceIn(1, 86_400)
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, sec)
                putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "ULTRON Timer" })
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            val human = when {
                sec >= 3600 -> "${sec / 3600}h ${(sec % 3600) / 60}m"
                sec >= 60 -> "${sec / 60}m ${sec % 60}s"
                else -> "${sec}s"
            }
            Memory.journal("timer", "Timer lagaya: $human ($label)")
            "Timer shuru ho gaya: $human ($label)"
        } catch (e: Throwable) {
            "Timer start nahi hua: ${e.message ?: "Clock app missing"}"
        }
    }

    fun addReminder(ctx: Context, title: String, atMs: Long): String {
        val clean = title.trim()
        if (clean.isEmpty()) return "Reminder ka naam khali hai"
        val whenMs = if (atMs <= System.currentTimeMillis() + 5_000L) System.currentTimeMillis() + 60_000L else atMs
        val id = ((System.currentTimeMillis() / 1000L) and 0x7FFFFF).toInt().coerceAtLeast(100)
        val items = list().toMutableList()
        items.add(Item(id, clean, whenMs, false))
        save(items)
        schedule(ctx, id, clean, whenMs)
        Memory.journal("reminder", "Reminder: $clean @ ${fmtTime(whenMs)}")
        return "Reminder set: '$clean' — ${fmtTime(whenMs)}"
    }

    fun addReminderInMinutes(ctx: Context, title: String, minutes: Int): String {
        val mins = minutes.coerceIn(1, 10_080)
        return addReminder(ctx, title, System.currentTimeMillis() + mins * 60_000L)
    }

    fun delete(ctx: Context, id: Int) {
        cancel(ctx, id)
        save(list().filterNot { it.id == id })
    }

    fun markDone(ctx: Context, id: Int) {
        cancel(ctx, id)
        save(list().map { if (it.id == id) it.copy(done = true) else it })
    }

    fun clearDone() {
        save(list().filterNot { it.done })
    }

    private fun schedule(ctx: Context, id: Int, title: String, atMs: Long) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val i = Intent(ctx, ReminderReceiver::class.java).apply {
                putExtra("id", id)
                putExtra("title", title)
            }
            val pi = PendingIntent.getBroadcast(
                ctx, id, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
        } catch (_: Throwable) { }
    }

    private fun cancel(ctx: Context, id: Int) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val i = Intent(ctx, ReminderReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                ctx, id, i, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            am.cancel(pi)
        } catch (_: Throwable) { }
    }

    fun notifyNow(ctx: Context, id: Int, title: String) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "ULTRON Reminders", NotificationManager.IMPORTANCE_HIGH)
            )
            val open = PendingIntent.getActivity(
                ctx, id, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("ULTRON Reminder")
                .setContentText(title)
                .setStyle(Notification.BigTextStyle().bigText(title))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(40000 + (id % 9000), n)
        } catch (_: Throwable) { }
    }

    fun pendingCount(): Int = list().count { !it.done }

    fun todaySummary(): String {
        val now = Calendar.getInstance()
        val pending = list().filter { !it.done }
        if (pending.isEmpty()) return "Koi pending reminder nahi hai."
        val today = pending.filter {
            val c = Calendar.getInstance().apply { timeInMillis = it.atMs }
            c.get(Calendar.YEAR) == now.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
        }
        val show = if (today.isNotEmpty()) today else pending.take(5)
        return show.joinToString("\n") { "• ${it.title} (${fmtTime(it.atMs)})" }
    }

    fun listText(): String {
        val items = list().filter { !it.done }
        if (items.isEmpty()) return "Koi pending reminder nahi."
        return items.take(15).joinToString("\n") { "• ${it.title} — ${fmtTime(it.atMs)}" }
    }

    fun formatTime(ms: Long): String = fmtTime(ms)
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.init(context)
        val id = intent.getIntExtra("id", 0)
        val title = intent.getStringExtra("title").orEmpty().ifBlank { "ULTRON Reminder" }
        Reminders.notifyNow(context, id, title)
        Reminders.markDone(context, id)
        Brain.tell("[Reminder due] $title")
    }
}
