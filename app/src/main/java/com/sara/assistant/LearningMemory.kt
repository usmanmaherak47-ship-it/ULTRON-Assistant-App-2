package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Learning Memory: learns ONLY from real runtime usage (foreground app counts, active hours,
 * repeated tool/routine actions, and user style preferences) — zero mock or fake entries.
 * Persists to learning_memory.json inside Store.dir().
 */
object LearningMemory {
    private const val FILE = "learning_memory.json"
    private val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())

    data class AppUsage(val pkg: String, val count: Int, val lastSeenMs: Long)
    data class CustomHabit(val id: String, val title: String, val value: String, val updatedMs: Long)
    data class Suggestion(val id: String, val action: String, val count: Int, val dismissed: Boolean, val accepted: Boolean)

    private fun file(): File = File(Store.dir(), FILE)

    @Synchronized
    private fun load(): JSONObject {
        return try {
            val f = file()
            if (f.exists()) JSONObject(f.readText()) else JSONObject()
        } catch (_: Throwable) {
            JSONObject()
        }
    }

    @Synchronized
    private fun save(o: JSONObject) {
        try {
            file().writeText(o.toString())
        } catch (_: Throwable) { }
    }

    fun isEnabled(): Boolean = Store.b("lm_enabled", true)

    fun setEnabled(enabled: Boolean) {
        Store.put("lm_enabled", enabled)
    }

    /** Records a real foreground app switch and active hour bucket. */
    @Synchronized
    fun recordAppUsage(pkg: String) {
        if (!isEnabled() || Privacy.locked() || pkg.isBlank()) return
        if (pkg == "com.sara.assistant" || pkg.contains("launcher") || pkg.contains("systemui")) return
        if (Privacy.blocked(pkg)) return
        val o = load()
        val now = System.currentTimeMillis()
        val apps = o.optJSONObject("apps") ?: JSONObject().also { o.put("apps", it) }
        val item = apps.optJSONObject(pkg) ?: JSONObject()
        item.put("c", item.optInt("c", 0) + 1)
        item.put("t", now)
        apps.put(pkg, item)

        // Cap stored apps to top 80 by recency/count
        if (apps.length() > 80) {
            val keys = apps.keys().asSequence().toList()
            val drop = keys.sortedBy { apps.optJSONObject(it)?.optInt("c", 0) ?: 0 }.take(apps.length() - 80)
            drop.forEach { apps.remove(it) }
        }

        val hours = o.optJSONObject("hours") ?: JSONObject().also { o.put("hours", it) }
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val hKey = cal.get(Calendar.HOUR_OF_DAY).toString()
        hours.put(hKey, hours.optInt(hKey, 0) + 1)

        // Track earliest active hour seen today (for real wake-up learning)
        val dayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val lastDay = o.optString("wake_day", "")
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        if (lastDay != dayKey && hour in 4..12) {
            o.put("wake_day", dayKey)
            val wakeHist = o.optJSONObject("wake_hours") ?: JSONObject().also { o.put("wake_hours", it) }
            wakeHist.put(hour.toString(), wakeHist.optInt(hour.toString(), 0) + 1)
        }
        save(o)
    }

    /** Records a repeated real tool/action so ULTRON can offer automation when repeated >= 3x. */
    @Synchronized
    fun recordAction(actionName: String) {
        if (!isEnabled() || actionName.isBlank()) return
        val clean = actionName.trim().take(60)
        val o = load()
        val counts = o.optJSONObject("actions") ?: JSONObject().also { o.put("actions", it) }
        val next = counts.optInt(clean, 0) + 1
        counts.put(clean, next)

        if (next >= 3) {
            val suggs = o.optJSONArray("suggestions") ?: JSONArray().also { o.put("suggestions", it) }
            var found = false
            for (i in 0 until suggs.length()) {
                val s = suggs.optJSONObject(i) ?: continue
                if (s.optString("action").equals(clean, true)) {
                    s.put("count", next)
                    found = true
                    break
                }
            }
            if (!found) {
                suggs.put(
                    JSONObject()
                        .put("id", "sg_${System.currentTimeMillis()}_${clean.hashCode()}")
                        .put("action", clean)
                        .put("count", next)
                        .put("dismissed", false)
                        .put("accepted", false)
                )
            }
        }
        save(o)
    }

    @Synchronized
    fun topApps(limit: Int = 12): List<AppUsage> {
        val apps = load().optJSONObject("apps") ?: return emptyList()
        val out = ArrayList<AppUsage>()
        val it = apps.keys()
        while (it.hasNext()) {
            val pkg = it.next()
            val item = apps.optJSONObject(pkg) ?: continue
            out.add(AppUsage(pkg, item.optInt("c", 0), item.optLong("t", 0L)))
        }
        return out.sortedByDescending { it.count }.take(limit)
    }

    @Synchronized
    fun deleteAppUsage(pkg: String) {
        val o = load()
        o.optJSONObject("apps")?.remove(pkg)
        save(o)
    }

    /** Typical morning wake-up hour derived purely from real recorded activity. */
    @Synchronized
    fun learnedWakeHour(): Int? {
        val wake = load().optJSONObject("wake_hours") ?: return null
        var bestH: Int? = null
        var bestC = 0
        val it = wake.keys()
        while (it.hasNext()) {
            val k = it.next()
            val h = k.toIntOrNull() ?: continue
            val c = wake.optInt(k, 0)
            if (c > bestC) { bestC = c; bestH = h }
        }
        return bestH
    }

    /** Peak active hour of day derived from real app switches. */
    @Synchronized
    fun peakActiveHour(): Int? {
        val hours = load().optJSONObject("hours") ?: return null
        var bestH: Int? = null
        var bestC = 0
        val it = hours.keys()
        while (it.hasNext()) {
            val k = it.next()
            val h = k.toIntOrNull() ?: continue
            val c = hours.optInt(k, 0)
            if (c > bestC) { bestC = c; bestH = h }
        }
        return bestH
    }

    fun preferredStyleSummary(): String {
        val lang = Store.s("lang", "Urdu").ifBlank { "Urdu" }
        val style = Store.s("reply_style", "Balanced").ifBlank { "Balanced" }
        val voice = Store.s("voice", "Aoede").ifBlank { "Aoede" }
        return "$lang • $style replies • Voice: $voice"
    }

    @Synchronized
    fun listHabits(): List<CustomHabit> {
        val arr = load().optJSONArray("habits") ?: return emptyList()
        val out = ArrayList<CustomHabit>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(
                CustomHabit(
                    id = obj.optString("id"),
                    title = obj.optString("title"),
                    value = obj.optString("value"),
                    updatedMs = obj.optLong("t", 0L)
                )
            )
        }
        return out.sortedByDescending { it.updatedMs }
    }

    @Synchronized
    fun upsertHabit(id: String?, title: String, value: String) {
        val cleanTitle = title.trim().take(80)
        val cleanVal = value.trim().take(240)
        if (cleanTitle.isEmpty()) return
        val o = load()
        val arr = o.optJSONArray("habits") ?: JSONArray().also { o.put("habits", it) }
        val targetId = id?.takeIf { it.isNotBlank() } ?: "hb_${System.currentTimeMillis()}"
        var replaced = false
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("id") == targetId) {
                obj.put("title", cleanTitle).put("value", cleanVal).put("t", System.currentTimeMillis())
                replaced = true
                break
            }
        }
        if (!replaced) {
            arr.put(JSONObject().put("id", targetId).put("title", cleanTitle).put("value", cleanVal).put("t", System.currentTimeMillis()))
        }
        save(o)
    }

    @Synchronized
    fun deleteHabit(id: String) {
        val o = load()
        val arr = o.optJSONArray("habits") ?: return
        val next = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("id") != id) next.put(obj)
        }
        o.put("habits", next)
        save(o)
    }

    @Synchronized
    fun listSuggestions(): List<Suggestion> {
        val arr = load().optJSONArray("suggestions") ?: return emptyList()
        val out = ArrayList<Suggestion>()
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            if (s.optBoolean("dismissed", false)) continue
            out.add(
                Suggestion(
                    id = s.optString("id"),
                    action = s.optString("action"),
                    count = s.optInt("count", 0),
                    dismissed = false,
                    accepted = s.optBoolean("accepted", false)
                )
            )
        }
        return out.sortedByDescending { it.count }
    }

    @Synchronized
    fun markSuggestion(id: String, accepted: Boolean = false, dismissed: Boolean = false) {
        val o = load()
        val arr = o.optJSONArray("suggestions") ?: return
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            if (s.optString("id") == id) {
                if (accepted) s.put("accepted", true)
                if (dismissed) s.put("dismissed", true)
                break
            }
        }
        save(o)
    }

    @Synchronized
    fun clearAll() {
        try { file().delete() } catch (_: Throwable) { }
    }

    fun formatHour(h: Int): String {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, h.coerceIn(0, 23))
            set(Calendar.MINUTE, 0)
        }
        return SimpleDateFormat("hh:00 a", Locale.getDefault()).format(cal.time)
    }

    fun formatTime(ms: Long): String = if (ms > 0L) fmt.format(Date(ms)) else "—"

    fun totalLearnedCount(): Int {
        val o = load()
        val apps = o.optJSONObject("apps")?.length() ?: 0
        val habits = o.optJSONArray("habits")?.length() ?: 0
        val wake = if (learnedWakeHour() != null) 1 else 0
        return apps + habits + wake
    }
}
