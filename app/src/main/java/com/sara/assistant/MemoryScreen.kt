package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.util.concurrent.Executors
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
    private companion object { const val PAGE = 10 }
    private var category: MemoryCategory? = null
    private var query = ""
    private var mode = Mode.ALL
    private var project = ""
    private var script = 0              // 0 sab, 1 Urdu script, 2 Latin
    private val io = Executors.newSingleThreadExecutor()

    private enum class Mode(val label: String) {
        ALL("Sab"), WORKING("Working (abhi)"), SHORT("Short-term"), LONG("Long-term"), RECENT("Haal ki"), PINNED("Pinned"),
        IMPORTANT("Ahem"), TIMELINE("Timeline"), SUMMARIES("Khulase"), ARCHIVED("Archived"), REVIEW("Duplicate / Takraao"), HEALTH("Health / Backup")
    }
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

    private class Data(val health: MemoryHealth?, val pending: List<PendingAction>, val page: MemoryPage?, val rows: List<MemoryRecord>,
                       val issues: List<MemoryIssue>, val projects: List<String>)

    /** Database ka kaam background thread par; UI baad mein bharta hai. */
    fun view(): View {
        val scroll = ScrollView(act)
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(24)) }
        scroll.addView(col)
        col.block("Load ho raha hai...")
        val working = Brain.msgs.takeLast(8).map { (if (it.r == "u") "Aap: " else "AIRA: ") + it.t.take(160) }
        io.execute {
            val data = try { load() } catch (e: Throwable) { null }
            act.runOnUiThread {
                if (act.isFinishing) return@runOnUiThread
                col.removeAllViews()
                if (data == null) col.block("Memory storage abhi dastyab nahi", AiraMemory.migrationError.ifEmpty { "Phone storage check karo." })
                else fill(col, data, working)
            }
        }
        return scroll
    }

    private fun load(): Data {
        val m = manager
        val now = System.currentTimeMillis()
        val base = MemoryFilter(category = category, projectId = project, pinnedOnly = mode == Mode.PINNED,
            includeExpired = true, archivedOnly = mode == Mode.ARCHIVED)
        var rows = emptyList<MemoryRecord>()
        var page: MemoryPage? = null
        fun scriptOk(r: MemoryRecord) = script == 0 || r.content.any { it in '\u0600'..'\u06FF' } == (script == 1)
        fun paged(l: List<MemoryRecord>) {
            val all = l.filter { scriptOk(it) }
            val pages = maxOf(1, (all.size + PAGE - 1) / PAGE)
            val p = this.page.coerceIn(0, pages - 1)
            page = MemoryPage(all.drop(p * PAGE).take(PAGE), all.size, p, pages)
        }
        when {
            query.isNotEmpty() -> paged((m.searchMemories(query, base) as? MemoryResult.Ok)?.value.orEmpty())
            mode == Mode.TIMELINE -> paged(m.timeline(project = project, limit = 500))
            mode == Mode.RECENT -> paged(m.top(500, base).sortedByDescending { it.createdAt }.take(30))
            mode == Mode.IMPORTANT -> paged(m.top(100, base).filter { it.importance >= 4 || it.pinned })
            mode == Mode.SHORT -> paged(m.top(1000, base).filter { shortTerm(it, now) }.sortedByDescending { it.updatedAt })
            mode == Mode.LONG -> paged(m.top(1000, base).filter { !shortTerm(it, now) })
            mode == Mode.SUMMARIES -> page = (m.listMemories(base.copy(category = MemoryCategory.CONVERSATION_SUMMARIES), this.page, PAGE) as? MemoryResult.Ok)?.value
            mode == Mode.WORKING || mode == Mode.REVIEW || mode == Mode.HEALTH -> {}
            script != 0 -> paged(m.top(2000, base))
            else -> page = (m.listMemories(base, this.page, PAGE) as? MemoryResult.Ok)?.value
        }
        page?.let { this.page = it.page; rows = it.items }
        return Data(m.health(), m.pending(), page, rows, if (mode == Mode.REVIEW) m.review() else emptyList(),
            Mind.projects().map { it.optString("name") }.filter { it.isNotBlank() })
    }

    private fun shortTerm(r: MemoryRecord, now: Long) = r.category == MemoryCategory.TEMPORARY_CONTEXT ||
        (r.category == MemoryCategory.CONVERSATION_SUMMARIES && now - r.updatedAt < 7 * 86_400_000L)

    private fun fill(col: LinearLayout, d: Data, working: List<String>) {
        if (AiraMemory.migrationError.isNotEmpty()) col.block("Storage masla (tap = dobara)", AiraMemory.migrationError) { AiraMemory.retryMigration(); refresh() }
        val h = d.health
        if (h != null) col.block("Total: ${h.total}  |  Archived: ${h.archived}  |  Database: ${h.bytes / 1024} KB",
            h.categories.entries.joinToString("   ") { "${it.key.label} ${it.value}" })
        for (p in d.pending) col.block("Confirm karo: ${p.kind.name}", p.preview) { askPending(p) }

        col.buttons("+ Jodo" to { edit(null) }, (if (query.isEmpty()) "Search" else "Search: ${query.take(12)}") to { search() },
            "View: ${mode.label}" to { pick(Mode.values().map { it.label }) { mode = Mode.values()[it] } })
        col.buttons((category?.label ?: "All categories") to { pickCategory() },
            (project.ifEmpty { "All projects" }).take(16) to { pick(listOf("All projects") + d.projects) { project = if (it == 0) "" else d.projects[it - 1] } },
            listOf("All scripts", "Urdu script", "Roman/English")[script] to { script = (script + 1) % 3; page = 0; refresh() })

        when (mode) {
            Mode.WORKING -> col.block("Working memory (maujooda baat-cheet)", working.joinToString("\n").ifEmpty { "Abhi koi baat-cheet nahi" })
            Mode.REVIEW -> {
                if (d.issues.isEmpty()) col.block("Koi duplicate ya takraao nahi mila", "Haal ki 200 yaadein check hui.")
                for (issue in d.issues) col.block(if (issue.contradiction) "Takraao" else "Milti-julti",
                    "1) ${issue.a.content.take(120)}\n2) ${issue.b.content.take(120)}") { resolve(issue) }
            }
            Mode.HEALTH -> healthView(col, h)
            else -> {
                if (d.rows.isEmpty()) col.block("Is view mein kuch nahi", "\"+ Jodo\" se likho, ya AIRA se kaho: yaad rakhna ...")
                for (r in d.rows) col.block(
                    (if (r.pinned) "[PIN] " else "") + r.content.take(160),
                    "${r.category.label} | ${date(if (mode == Mode.TIMELINE && r.eventAt > 0) r.eventAt else r.createdAt)} | ahmiyat ${r.importance}/5" +
                        (if (!r.confirmed) " | unconfirmed" else "") + (if (r.expired(System.currentTimeMillis())) " | EXPIRED" else "")) { details(r) }
                val p = d.page
                if (p != null && p.pages > 1) col.buttons("Pichla" to { page--; refresh() }, "${p.page + 1} / ${p.pages}" to { }, "Agla" to { page++; refresh() })
            }
        }
    }

    private fun healthView(col: LinearLayout, h: MemoryHealth?) {
        val last = Store.s("lastBackup").toLongOrNull() ?: 0L
        col.block("Health", "Integrity: ${h?.problem?.ifEmpty { "theek" } ?: "-"}\nExpired: ${h?.expired ?: 0}\nPending: ${h?.pending ?: 0}\nAakhri backup: ${date(last)}")
        col.block(if (Store.b("aisummary", true)) "AI khulasa: ON (tap = off)" else "AI khulasa: OFF (tap = on)",
            "ON: baat-cheet khulase ke liye usi AI provider (Gemini/OpenRouter) ko jati hai. OFF: sirf phone par.") {
            Store.put("aisummary", !Store.b("aisummary", true)); refresh()
        }
        col.buttons("Backup" to { toast(if (Backup.saveInternal(act).isEmpty()) "Backup nahi bana" else "Backup ban gaya"); refresh() },
            "Export (lock)" to { passphrase("Export") { export(it) } }, "Import" to { passphrase("Import") { import(it) } })
        col.buttons("Expired saaf" to { report(manager.expireTemporaryMemories(), "Expired yaadein saaf") }, "Clear All" to { clearAll() })
    }

    private fun pick(names: List<String>, chosen: (Int) -> Unit) {
        AlertDialog.Builder(act).setItems(names.toTypedArray()) { _, i -> chosen(i); page = 0; refresh() }.guarded()
    }

    private fun resolve(issue: MemoryIssue) {
        fun keep(drop: MemoryRecord) = report(manager.archiveMemory(drop.id, true), "Doosri archive ho gayi")
        AlertDialog.Builder(act).setTitle(if (issue.contradiction) "Kaunsi baat sahi hai?" else "Milti-julti yaadein")
            .setMessage("1) ${issue.a.content}\n\n2) ${issue.b.content}")
            .setPositiveButton("1 rakho") { _, _ -> keep(issue.b) }
            .setNegativeButton("2 rakho") { _, _ -> keep(issue.a) }
            .setNeutralButton(if (issue.contradiction) "Baad mein" else "Merge") { _, _ ->
                if (!issue.contradiction) report(manager.mergeRelatedMemories(listOf(issue.a.id, issue.b.id), true), "Merge ho gayi")
            }.guarded()
    }

    private fun passphrase(title: String, ok: (String) -> Unit) {
        val input = EditText(act).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; hint = "kam az kam 8 characters" }
        AlertDialog.Builder(act).setTitle("$title passphrase").setView(input)
            .setPositiveButton(title) { _, _ ->
                val pass = input.text.toString()
                if (pass.length < MemoryCrypto.MIN_PASS) toast("Passphrase chhota hai") else ok(pass)
            }.setNegativeButton("Cancel", null).guarded()
    }

    private fun inBackground(work: () -> String) {
        io.execute {
            val msg = try { work() } catch (e: Throwable) { "Nahi hua (${e.javaClass.simpleName})" }
            act.runOnUiThread { toast(msg); refresh() }
        }
    }

    private fun export(pass: String) = inBackground {
        if (Build.VERSION.SDK_INT < 29) return@inBackground "Export ke liye Android 10+ chahiye"
        val bytes = MemoryCrypto.encrypt(manager.exportJson(), pass)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "AIRA_memory_" + System.currentTimeMillis() + ".aira")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
        }
        val uri = act.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@inBackground "Downloads file nahi bani"
        act.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return@inBackground "File likhi nahi ja saki"
        "Encrypted export Downloads mein hai. Passphrase yaad rakho."
    }

    /** Is app ki banayi hui taaza export (merge; kuch overwrite nahi hota). */
    private fun import(pass: String) = inBackground {
        if (Build.VERSION.SDK_INT < 29) return@inBackground "Import ke liye Android 10+ chahiye"
        val col = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val id = act.contentResolver.query(col, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("AIRA_memory_%"), "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { if (it.moveToFirst()) it.getLong(0) else null }
            ?: return@inBackground "Downloads mein AIRA export nahi mili"
        val bytes = act.contentResolver.openInputStream(ContentUris.withAppendedId(col, id))?.use { it.readBytes() } ?: return@inBackground "File padh nahi saka"
        val text = try { MemoryCrypto.decrypt(bytes, pass) } catch (e: Exception) { return@inBackground "Ghalat passphrase ya kharab file" }
        when (val r = manager.importBackup(text)) {
            is MemoryResult.Ok -> "${r.value} yaadein import huin"
            is MemoryResult.Error -> r.message
            else -> "Import nahi hua"
        }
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
        val extra = buildString {
            if (r.entities.isNotEmpty()) append("\nLog / cheezen: ${r.entities.joinToString()}")
            manager.related(r.id).take(5).forEach { append("\nJudi: ${it.content.take(70)}") }
            manager.store.history(r.id).take(3).forEach { append("\nPehle: ${it.second.take(70)}") }
        }
        AlertDialog.Builder(act).setTitle("Yaad").setMessage(message + extra)
            .setPositiveButton("Edit / Archive") { _, _ ->
                pick(listOf("Edit", if (r.archived) "Archive se wapas" else "Archive")) {
                    if (it == 0) edit(r) else report(manager.archiveMemory(r.id, !r.archived), "Ho gaya")
                }
            }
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
            PendingAction.Kind.MERGE -> "Ye do yaadein ek karun?"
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
