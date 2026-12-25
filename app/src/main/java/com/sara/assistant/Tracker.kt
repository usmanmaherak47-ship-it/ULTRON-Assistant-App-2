package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Expense Tracker aur Daily Habit Tracker (local persistent JSON via Store). */
object Tracker {
    private const val EXP_FILE = "expenses.json"
    private const val HAB_FILE = "habits.json"

    val categories = listOf("Food", "Travel", "Bills", "Shopping", "Health", "Work", "Other")

    data class Expense(val id: Long, val amount: Double, val category: String, val note: String, val ts: Long)
    data class Habit(val id: Long, val name: String, val doneDays: Set<String>)

    private fun dayKey(ms: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

    private fun monthKey(ms: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM", Locale.US).format(Date(ms))

    fun fmtDate(ms: Long): String =
        SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(ms))

    // ---------------- Expenses ----------------
    fun expenses(): List<Expense> {
        val a = Store.arr(EXP_FILE)
        val out = ArrayList<Expense>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            out.add(Expense(o.optLong("id"), o.optDouble("amt"), o.optString("cat", "Other"), o.optString("note"), o.optLong("ts")))
        }
        return out.sortedByDescending { it.ts }
    }

    private fun saveExpenses(list: List<Expense>) {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("id", it.id).put("amt", it.amount).put("cat", it.category).put("note", it.note).put("ts", it.ts))
        }
        Store.saveArr(EXP_FILE, a)
    }

    fun addExpense(amount: Double, category: String, note: String): String {
        if (amount <= 0.0) return "Raqam 0 se zyada honi chahiye."
        val cat = category.trim().ifBlank { "Other" }
        val list = expenses().toMutableList()
        list.add(0, Expense(System.currentTimeMillis(), amount, cat, note.trim(), System.currentTimeMillis()))
        saveExpenses(list.take(500))
        val today = todayTotal()
        return "Kharcha darj ho gaya: Rs ${formatNum(amount)} ($cat${if (note.isNotBlank()) " - $note" else ""}). Aaj ka total: Rs ${formatNum(today)}"
    }

    fun deleteExpense(id: Long) = saveExpenses(expenses().filterNot { it.id == id })

    fun todayTotal(): Double {
        val d = dayKey()
        return expenses().filter { dayKey(it.ts) == d }.sumOf { it.amount }
    }

    fun monthTotal(): Double {
        val m = monthKey()
        return expenses().filter { monthKey(it.ts) == m }.sumOf { it.amount }
    }

    fun expenseSummary(): String {
        val list = expenses()
        if (list.isEmpty()) return "Abhi koi kharcha darj nahi hai."
        val m = monthKey()
        val monthItems = list.filter { monthKey(it.ts) == m }
        val byCat = monthItems.groupBy { it.category }.mapValues { e -> e.value.sumOf { it.amount } }
            .entries.sortedByDescending { it.value }
        val sb = StringBuilder()
        sb.append("Aaj: Rs ").append(formatNum(todayTotal())).append('\n')
        sb.append("Is mahine: Rs ").append(formatNum(monthTotal()))
        if (byCat.isNotEmpty()) {
            sb.append("\nCategories:\n")
            byCat.take(5).forEach { (c, v) -> sb.append("• ").append(c).append(": Rs ").append(formatNum(v)).append('\n') }
        }
        return sb.toString().trim()
    }

    fun formatNum(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else String.format(Locale.US, "%.2f", v)

    // ---------------- Habits ----------------
    fun habits(): List<Habit> {
        val a = Store.arr(HAB_FILE)
        val out = ArrayList<Habit>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val daysArr = o.optJSONArray("days") ?: JSONArray()
            val days = HashSet<String>()
            for (k in 0 until daysArr.length()) {
                val d = daysArr.optString(k)
                if (d.isNotBlank()) days.add(d)
            }
            out.add(Habit(o.optLong("id"), o.optString("name"), days))
        }
        return out
    }

    private fun saveHabits(list: List<Habit>) {
        val a = JSONArray()
        list.forEach { h ->
            val days = JSONArray()
            h.doneDays.sorted().takeLast(120).forEach { days.put(it) }
            a.put(JSONObject().put("id", h.id).put("name", h.name).put("days", days))
        }
        Store.saveArr(HAB_FILE, a)
    }

    fun addHabit(name: String): String {
        val clean = name.trim()
        if (clean.isEmpty()) return "Habit ka naam khali hai."
        val list = habits().toMutableList()
        if (list.any { it.name.equals(clean, true) }) return "'$clean' pehle se maujood hai."
        list.add(Habit(System.currentTimeMillis(), clean, emptySet()))
        saveHabits(list)
        return "Habit shamil ho gayi: $clean"
    }

    fun toggleHabitToday(id: Long): Boolean {
        val today = dayKey()
        var nowDone = false
        val updated = habits().map { h ->
            if (h.id != id) h else {
                val set = h.doneDays.toMutableSet()
                if (!set.remove(today)) { set.add(today); nowDone = true }
                h.copy(doneDays = set)
            }
        }
        saveHabits(updated)
        return nowDone
    }

    fun completeHabitByName(name: String): String {
        val q = name.trim()
        val list = habits()
        val hit = list.firstOrNull { it.name.equals(q, true) } ?: list.firstOrNull { it.name.contains(q, true) }
        if (hit == null) {
            addHabit(q)
            val created = habits().lastOrNull() ?: return "Habit save nahi hui."
            toggleHabitToday(created.id)
            return "Nayi habit '$q' bana kar aaj done mark kar di!"
        }
        val today = dayKey()
        if (today in hit.doneDays) return "'${hit.name}' aaj pehle se complete hai (streak: ${streak(hit)} din)."
        toggleHabitToday(hit.id)
        val after = habits().firstOrNull { it.id == hit.id }
        return "'${hit.name}' aaj complete mark ho gayi! Streak: ${if (after != null) streak(after) else 1} din."
    }

    fun deleteHabit(id: Long) = saveHabits(habits().filterNot { it.id == id })

    fun doneToday(h: Habit): Boolean = dayKey() in h.doneDays

    fun streak(h: Habit): Int {
        val cal = Calendar.getInstance()
        var count = 0
        if (dayKey(cal.timeInMillis) !in h.doneDays) cal.add(Calendar.DAY_OF_YEAR, -1)
        while (dayKey(cal.timeInMillis) in h.doneDays && count < 365) {
            count++
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return count
    }

    fun habitsSummary(): String {
        val list = habits()
        if (list.isEmpty()) return "Koi habit add nahi ki gayi."
        val done = list.count { doneToday(it) }
        return "Aaj: $done/${list.size} habits poori\n" +
            list.joinToString("\n") { "• ${if (doneToday(it)) "✓" else "○"} ${it.name} (${streak(it)} din streak)" }
    }
}
