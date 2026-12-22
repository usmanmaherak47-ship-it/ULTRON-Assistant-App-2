package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Memory Management screen (classic Views, ULTRON ke rang). */
class MemoryScreen(private val act: Activity, private val refresh: () -> Unit) {
    private var category: MemoryCategory? = null
    private var query = ""
    private var pinnedOnly = false
    private var page = 0
    private var undoBar: View? = null

    private val manager get() = AiraMemory.manager()
    private val fmt = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault())
    private fun date(t: Long) = if (t <= 0) "-" else fmt.format(Date(t))
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(act, s, Toast.LENGTH_LONG).show()

    private fun AlertDialog.Builder.guarded() {
        val dialog = create()
        dialog.setOnDismissListener { AiraMemory.openDialogs = maxOf(0, AiraMemory.openDialogs - 1) }
        AiraMemory.openDialogs++
        dialog.show()
    }

    private fun card() = GradientDrawable().apply {
        setColor(if (Th.dark) 0xF0180306.toInt() else 0xFFFFF0F1.toInt())
        cornerRadius = dp(12).toFloat()
        setStroke(dp(1), Th.ac)
    }

    private fun text(t: String, size: Float = 13f, color: Int = Th.text, bold: Boolean = false) = TextView(act).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) setTypeface(Typeface.DEFAULT_BOLD)
    }

    private fun LinearLayout.add(v: View) {
        addView(v, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(3), 0, dp(3)) })
    }

    private fun LinearLayout.block(title: String, sub: String = "", click: (() -> Unit)? = null) {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = card()
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        box.addView(text(title, 13f, Th.text, true))
        if (sub.isNotEmpty()) box.addView(text(sub, 11f, Th.mut))
        if (click != null) box.setOnClickListener { click() }
        add(box)
    }

    private fun LinearLayout.buttons(vararg items: Pair<String, () -> Unit>) {
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        for ((label, click) in items) row.addView(Button(act).apply {
            text = label; textSize = 11f; isAllCaps = false; setTextColor(Th.text); background = card()
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        add(row)
    }

    private fun report(r: MemoryResult<Any?>, ok: String) {
        toast(when (r) {
            is MemoryResult.Ok -> ok
            is MemoryResult.Duplicate -> "Pehle se saved hai"
            is MemoryResult.Similar -> "Milti-julti yaad maujood hai"
            is MemoryResult.NeedsConfirmation -> "Confirmation baqi hai"
            is MemoryResult.Error -> r.message
        })
        refresh()
    }

    fun view(): View {
        val scroll = ScrollView(act)
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(24)) }
        scroll.addView(col)
        val everything = (manager.searchMemories("") as? MemoryResult.Ok)?.value
        if (everything == null) { col.block("Memory storage abhi dastyab nahi", "Phone storage check karo aur dobara kholo."); return scroll }

        if (AiraMemory.migrationError.isNotEmpty()) col.block("Migration ruki hui hai (tap = dobara)", AiraMemory.migrationError) {
            AiraMemory.retryMigration(); refresh()
        }
        if (manager.store.problem.isNotEmpty()) col.block("Storage warning", manager.store.problem)

        val counts = MemoryCategory.values().map { c -> c to everything.count { it.category == c } }.filter { it.second > 0 }
        col.block("Total: ${everything.size}  |  Pinned: ${everything.count { it.pinned }}",
            counts.joinToString("   ") { "${it.first.label} ${it.second}" })
        val recent = everything.sortedByDescending { it.createdAt }.take(3)
        if (recent.isNotEmpty()) col.block("Haal mein judi", recent.joinToString("\n") { "• " + it.content.take(70) })

        for (p in manager.pending()) col.block("Confirm karo: ${p.kind.name}", p.preview) { askPending(p) }

        col.buttons("+ Jodo" to { edit(null) }, (if (query.isEmpty()) "Search" else "Search: ${query.take(12)}") to { search() },
            (category?.label ?: "All categories") to { pickCategory() })
        col.buttons((if (pinnedOnly) "Pinned ✓" else "Pinned") to { pinnedOnly = !pinnedOnly; page = 0; refresh() },
            "Expired saaf" to {
                report(manager.expireTemporaryMemories(), "Expired yaadein saaf")
            },
            "Clear All" to { clearAll() })

        val filter = MemoryFilter(category = category, pinnedOnly = pinnedOnly, includeExpired = true)
        val matches = (manager.searchMemories(query, filter) as? MemoryResult.Ok)?.value ?: emptyList()
        val size = 10
        val pages = maxOf(1, (matches.size + size - 1) / size)
        page = page.coerceIn(0, pages - 1)
        if (matches.isEmpty()) col.block(if (everything.isEmpty()) "Abhi koi yaad nahi" else "Is filter mein kuch nahi",
            "\"+ Jodo\" se khud likho, ya AIRA se kaho: yaad rakhna ...")
        for (r in matches.drop(page * size).take(size)) col.block(
            (if (r.pinned) "📌 " else "") + r.content.take(160),
            "${r.category.label} | ${date(r.createdAt)} | badli ${date(r.updatedAt)} | ahmiyat ${r.importance}/5" +
                (if (r.expired(System.currentTimeMillis())) " | EXPIRED" else "")) { details(r) }
        if (pages > 1) col.buttons("‹ Pichla" to { page--; refresh() }, "${page + 1} / $pages" to { }, "Agla ›" to { page++; refresh() })
        return scroll
    }

    private fun search() {
        val input = EditText(act).apply { setText(query); setSingleLine() }
        AlertDialog.Builder(act).setTitle("Memory search").setView(input)
            .setPositiveButton("Dhoondo") { _, _ -> query = input.text.toString().trim(); page = 0; refresh() }
            .setNeutralButton("Saaf") { _, _ -> query = ""; page = 0; refresh() }.guarded()
    }

    private fun pickCategory() {
        val names = arrayOf("All categories") + MemoryCategory.values().map { it.label }
        AlertDialog.Builder(act).setItems(names) { _, i ->
            category = if (i == 0) null else MemoryCategory.values()[i - 1]; page = 0; refresh()
        }.guarded()
    }

    private fun details(r: MemoryRecord) {
        val c = r.conversation
        val message = buildString {
            append(r.content)
            append("\n\nCategory: ${r.category.label}\nSource: ${r.source.name}\nConfidence: ${(r.confidence * 100).toInt()}%")
            append("\nProject: ${r.projectId.ifBlank { "-" }}\nTags: ${r.tags.joinToString().ifBlank { "-" }}")
            append("\nBani: ${date(r.createdAt)}\nBadli: ${date(r.updatedAt)}\nAakhri istemal: ${date(r.lastAccessedAt)}")
            append("\nExpiry: ${if (r.expiresAt <= 0) "nahi" else date(r.expiresAt)}")
            if (c != null) append("\nTopics: ${c.topics.joinToString()}\nDecisions: ${c.decisions.joinToString(" | ").ifBlank { "-" }}\nFollow-up: ${c.followUps.joinToString(" | ").ifBlank { "-" }}")
        }
        AlertDialog.Builder(act).setTitle("Yaad").setMessage(message)
            .setPositiveButton("Edit") { _, _ -> edit(r) }
            .setNeutralButton(if (r.pinned) "Unpin" else "Pin") { _, _ -> report(manager.pinMemory(r.id, !r.pinned), "Ho gaya") }
            .setNegativeButton("Delete") { _, _ ->
                AlertDialog.Builder(act).setMessage("Ye yaad delete karun?\n\n${r.content.take(200)}")
                    .setPositiveButton("Delete") { _, _ -> report(manager.deleteMemory(r.id, confirmedByUser = true), "Delete ho gayi") }
                    .setNegativeButton("Nahi", null).guarded()
            }.guarded()
    }

    private fun edit(old: MemoryRecord?) {
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), 0) }
        fun field(hint: String, value: String, number: Boolean = false) = EditText(act).apply {
            this.hint = hint; setText(value)
            if (number) inputType = InputType.TYPE_CLASS_NUMBER
            box.addView(this)
        }
        fun spinner(items: List<String>, selected: Int) = Spinner(act).apply {
            adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(selected)
            box.addView(this)
        }
        val content = field("Kya yaad rakhun?", old?.content.orEmpty())
        val cat = spinner(MemoryCategory.values().map { it.label }, (old?.category ?: category ?: MemoryCategory.PERSONAL_FACTS).ordinal)
        val importance = spinner(listOf("Ahmiyat 1", "Ahmiyat 2", "Ahmiyat 3", "Ahmiyat 4", "Ahmiyat 5"), (old?.importance ?: 3) - 1)
        val tags = field("Tags (comma se)", old?.tags?.joinToString().orEmpty())
        val project = field("Project (optional)", old?.projectId.orEmpty())
        val days = field("Expire kitne din baad (khali = jaisa hai, 0 = kabhi nahi)", "", number = true)
        AlertDialog.Builder(act).setTitle(if (old == null) "Nayi yaad" else "Yaad badlo")
            .setView(ScrollView(act).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                val value = content.text.toString().trim()
                val c = MemoryCategory.values()[cat.selectedItemPosition]
                val t = tags.text.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val d = days.text.toString().toLongOrNull()
                val expiry = if (d == null) null else if (d <= 0L) 0L else System.currentTimeMillis() + d * 86_400_000L
                val level = importance.selectedItemPosition + 1
                if (old == null) {
                    val request = MemoryRequest(value, c, t, level, MemorySource.USER_MANUAL, project.text.toString(), expiry ?: 0L)
                    val result = manager.rememberMemory(request)
                    if (result is MemoryResult.Similar) AlertDialog.Builder(act)
                        .setMessage("Milti-julti yaad hai:\n\n${result.existing.content}\n\nAlag se save karun?")
                        .setPositiveButton("Alag save") { _, _ -> report(manager.rememberMemory(request, allowSimilar = true), "Save ho gayi") }
                        .setNeutralButton("Jodo (merge)") { _, _ ->
                            val added = manager.rememberMemory(request.copy(category = result.existing.category), allowSimilar = true)
                            if (added is MemoryResult.Ok) report(manager.mergeRelatedMemories(listOf(result.existing.id, added.value.id), true), "Merge ho gayi")
                            else report(added, "")
                        }
                        .setNegativeButton("Cancel", null).guarded()
                    else report(result, "Save ho gayi")
                } else report(manager.updateMemory(old.id,
                    MemoryPatch(value, c, t, level, project.text.toString().trim(), expiry), confirmedByUser = true), "Badal di")
            }
            .setNegativeButton("Cancel", null).guarded()
    }

    fun askPending(p: PendingAction) {
        val title = when (p.kind) {
            PendingAction.Kind.SAVE -> "Ye yaad rakhun?"
            PendingAction.Kind.UPDATE -> "Ye yaad badlun?"
            PendingAction.Kind.DELETE -> "Ye yaad delete karun?"
        }
        AlertDialog.Builder(act).setTitle(title).setMessage(p.preview)
            .setPositiveButton("Haan") { _, _ -> report(manager.confirm(p.id), "Ho gaya") }
            .setNegativeButton("Nahi") { _, _ -> manager.reject(p.id); refresh() }
            .setNeutralButton("Baad mein", null).guarded()
    }

    /** Nayi yaad banne par 8 second ki patti, Undo ke saath. */
    fun showUndo(r: MemoryRecord) {
        val root = act.findViewById<FrameLayout>(android.R.id.content) ?: return
        undoBar?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = card(); setPadding(dp(12), dp(4), dp(6), dp(4)); elevation = dp(12).toFloat()
        }
        bar.addView(text("Nayi yaad save hui (${r.category.label})", 12f), LinearLayout.LayoutParams(-2, -2))
        bar.addView(Button(act).apply {
            text = "Undo"; isAllCaps = false; setTextColor(Th.text); background = null
            setOnClickListener {
                (bar.parent as? ViewGroup)?.removeView(bar)
                report(manager.deleteMemory(r.id, confirmedByUser = true), "Yaad wapas hata di")
            }
        }, LinearLayout.LayoutParams(-2, dp(40)))
        root.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(16) })
        undoBar = bar
        bar.postDelayed({ (bar.parent as? ViewGroup)?.removeView(bar) }, 8000L)
    }

    private fun clearAll() {
        AlertDialog.Builder(act).setTitle("Saari AIRA memory mitao?")
            .setMessage("Saari saved yaadein aur khulase mit jayenge. Ye khud-ba-khud wapas nahi aate. Pehle ek backup banega (usay restore kiya to yaadein wapas aa sakti hain). Chats, diary aur projects nahi mitte.")
            .setPositiveButton("Sab mitao") { _, _ ->
                if (Backup.saveInternal(act).isEmpty()) toast("Backup nahi bana, is liye kuch nahi mitaya")
                else {
                    File(Store.dir(), "memory.json").delete()
                    File(Store.dir(), "sessions.json").delete()
                    File(Store.dir(), MemoryMigration.BACKUP_DIR).deleteRecursively()
                    Brain.msgs.clear()
                    report(manager.clearAllMemories(confirmedByUser = true), "Memory saaf ho gayi")
                }
            }
            .setNegativeButton("Cancel", null).guarded()
    }
}
