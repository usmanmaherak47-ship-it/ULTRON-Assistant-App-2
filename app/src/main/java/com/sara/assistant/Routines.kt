package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Custom Voice Routines (Macros): ek command ya tap par asli system status + multi-step actions. */
object Routines {
    private const val FILE = "routines.json"

    data class Routine(val id: String, val name: String, val trigger: String, val actions: List<String>)

    private fun defaults(): List<Routine> = listOf(
        Routine(
            "morning",
            "Good Morning Briefing",
            "good morning",
            listOf("status_report", "reminders_today", "expense_summary", "notifications_summary")
        ),
        Routine(
            "focus",
            "Focus Mode",
            "focus mode",
            listOf("dnd_on", "media_vol_20", "status_report")
        ),
        Routine(
            "night",
            "Night Mode",
            "night mode",
            listOf("dnd_on", "media_vol_15", "ring_vol_20", "torch_off")
        ),
        Routine(
            "normal",
            "Normal Mode",
            "normal mode",
            listOf("dnd_off", "media_vol_70", "ring_vol_80")
        )
    )

    val availableActions = listOf(
        "status_report" to "Battery, Network & Time report",
        "reminders_today" to "Today's pending reminders",
        "expense_summary" to "Today & month expenses",
        "habits_summary" to "Daily habits progress",
        "notifications_summary" to "Recent WhatsApp/SMS notifications",
        "dnd_on" to "Enable Do Not Disturb",
        "dnd_off" to "Disable Do Not Disturb",
        "media_vol_15" to "Set media volume to 15%",
        "media_vol_70" to "Set media volume to 70%",
        "ring_vol_20" to "Set ring volume to 20%",
        "ring_vol_80" to "Set ring volume to 80%",
        "torch_on" to "Turn torch ON",
        "torch_off" to "Turn torch OFF"
    )

    fun list(): List<Routine> {
        val a = Store.arr(FILE)
        if (a.length() == 0) {
            val d = defaults()
            save(d)
            return d
        }
        val out = ArrayList<Routine>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val actArr = o.optJSONArray("actions") ?: JSONArray()
            val acts = ArrayList<String>()
            for (k in 0 until actArr.length()) acts.add(actArr.optString(k))
            out.add(Routine(o.optString("id"), o.optString("name"), o.optString("trigger"), acts))
        }
        return out
    }

    private fun save(items: List<Routine>) {
        val a = JSONArray()
        items.forEach { r ->
            val acts = JSONArray()
            r.actions.forEach { acts.put(it) }
            a.put(JSONObject().put("id", r.id).put("name", r.name).put("trigger", r.trigger).put("actions", acts))
        }
        Store.saveArr(FILE, a)
    }

    fun add(name: String, trigger: String, actions: List<String>): String {
        val n = name.trim()
        if (n.isEmpty() || actions.isEmpty()) return "Routine naam aur kam az kam ek action zaroori hai."
        val items = list().toMutableList()
        items.add(Routine("r_" + System.currentTimeMillis(), n, trigger.trim().ifBlank { n.lowercase() }, actions))
        save(items)
        return "Routine '$n' save ho gayi!"
    }

    fun delete(id: String) = save(list().filterNot { it.id == id })

    fun runByName(ctx: android.content.Context, query: String): String {
        val q = query.trim().lowercase()
        val hit = list().firstOrNull {
            it.name.equals(q, true) || it.trigger.equals(q, true) ||
                it.name.lowercase().contains(q) || it.trigger.lowercase().contains(q)
        } ?: return "Routine '$query' nahi mili. Available: ${list().joinToString(", ") { it.name }}"
        return execute(ctx, hit)
    }

    fun execute(ctx: android.content.Context, r: Routine): String {
        val sb = StringBuilder("▶ ${r.name}\n")
        val now = SimpleDateFormat("EEE, dd MMM — hh:mm a", Locale.getDefault()).format(Date())
        for (act in r.actions) {
            val out = when (act) {
                "status_report" -> "Time: $now\n${SysControls.quickSummary(ctx)}"
                "reminders_today" -> "Reminders:\n${Reminders.todaySummary()}"
                "expense_summary" -> "Expenses:\n${Tracker.expenseSummary()}"
                "habits_summary" -> "Habits:\n${Tracker.habitsSummary()}"
                "notifications_summary" -> "Notifications:\n${SaraNotificationListener.snapshot()}"
                "dnd_on" -> SysControls.toggleDnd(ctx, true)
                "dnd_off" -> SysControls.toggleDnd(ctx, false)
                "media_vol_15" -> SysControls.setVolume(ctx, 15, "media")
                "media_vol_20" -> SysControls.setVolume(ctx, 20, "media")
                "media_vol_70" -> SysControls.setVolume(ctx, 70, "media")
                "ring_vol_20" -> SysControls.setVolume(ctx, 20, "ring")
                "ring_vol_80" -> SysControls.setVolume(ctx, 80, "ring")
                "torch_on" -> setTorchSafe(ctx, true)
                "torch_off" -> setTorchSafe(ctx, false)
                else -> ""
            }
            if (out.isNotBlank()) sb.append("\n").append(out)
        }
        Memory.journal("routine", "Routine chali: ${r.name}")
        return sb.toString().trim()
    }

    private fun setTorchSafe(ctx: android.content.Context, on: Boolean): String {
        return try {
            if (ctx.checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                return "Torch ke liye Camera permission chahiye."
            val cm = ctx.getSystemService(android.content.Context.CAMERA_SERVICE) as? android.hardware.camera2.CameraManager
                ?: return "CameraManager nahi mila"
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "Flashlight available nahi"
            cm.setTorchMode(id, on)
            if (on) "Torch ON" else "Torch OFF"
        } catch (e: Throwable) {
            "Torch error: ${e.message}"
        }
    }

    fun listText(): String = list().joinToString("\n") { "• ${it.name} (trigger: '${it.trigger}')" }
}
