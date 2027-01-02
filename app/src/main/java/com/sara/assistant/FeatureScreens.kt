package com.sara.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/** Modular UI screens for all newly added ULTRON capabilities. */
object FeatureScreens {
    private val main = Handler(Looper.getMainLooper())

    private fun dp(act: Activity, v: Int) = (v * act.resources.displayMetrics.density).toInt()

    private fun toast(act: Activity, s: String) =
        Toast.makeText(act, s, Toast.LENGTH_LONG).show()

    private fun cardBg(act: Activity, accent: Int = Th.ac, r: Int = 14) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(if (Th.dark) 0xE6280509.toInt() else 0xFFFFF6F6.toInt(), if (Th.dark) 0xE6110204.toInt() else 0xFFFFE8EA.toInt())
    ).apply {
        cornerRadius = dp(act, r).toFloat()
        setStroke(dp(act, 1), accent)
    }

    private fun btnBg(act: Activity, fill: Int = 0xFFD00018.toInt()) = GradientDrawable().apply {
        cornerRadius = dp(act, 12).toFloat()
        setColor(fill)
        setStroke(dp(act, 1), 0x66FFE4E6)
    }

    private fun tv(act: Activity, t: String, sz: Float = 13.5f, col: Int = Th.text, bold: Boolean = false) =
        TextView(act).apply {
            text = t
            textSize = sz
            setTextColor(col)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun btn(act: Activity, label: String, fill: Int = 0xFFD00018.toInt(), click: () -> Unit): Button =
        Button(act).apply {
            text = label
            textSize = 12.5f
            isAllCaps = false
            setTextColor(0xFFFFFFFF.toInt())
            background = btnBg(act, fill)
            minimumHeight = dp(act, 48)
            setPadding(dp(act, 12), dp(act, 6), dp(act, 12), dp(act, 6))
            setOnClickListener { click() }
        }

    private fun field(act: Activity, hintText: String, initial: String = "", multi: Boolean = false): EditText =
        EditText(act).apply {
            hint = hintText
            setText(initial)
            setTextColor(Th.text)
            setHintTextColor(Th.mut)
            textSize = 13.5f
            background = GradientDrawable().apply {
                cornerRadius = dp(act, 10).toFloat()
                setColor(if (Th.dark) 0xAA160407.toInt() else 0xFFFFFFFF.toInt())
                setStroke(dp(act, 1), 0x55FF1E2D)
            }
            setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10))
            if (multi) { minLines = 2; maxLines = 6; gravity = Gravity.TOP } else setSingleLine(true)
        }

    private fun col(act: Activity) = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(act, 14), dp(act, 6), dp(act, 14), dp(act, 24))
    }

    private fun row(act: Activity) = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun card(act: Activity, init: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(act)
            setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12))
            init()
        }

    private fun wrap(act: Activity, content: LinearLayout): View =
        ScrollView(act).apply { addView(content) }

    private fun gap(act: Activity, parent: LinearLayout, dpVal: Int = 10) {
        parent.addView(View(act), LinearLayout.LayoutParams(1, dp(act, dpVal)))
    }

    // ---------------- 1. Alarms, Timers & Reminders ----------------
    fun remindersScreen(act: Activity, refresh: () -> Unit): View {
        val root = col(act)
        root.addView(card(act) {
            addView(tv(act, "Quick Alarm & Timer", 15f, Th.text, true))
            val r = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            val hIn = field(act, "Hr", "7")
            val mIn = field(act, "Min", "0")
            val lbl = field(act, "Label", "Wake Up")
            r.addView(hIn, LinearLayout.LayoutParams(0, -2, 0.7f))
            r.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            r.addView(mIn, LinearLayout.LayoutParams(0, -2, 0.7f))
            r.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            r.addView(lbl, LinearLayout.LayoutParams(0, -2, 1.5f))
            addView(r)
            val bRow = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            bRow.addView(btn(act, "Set Alarm") {
                val h = hIn.text.toString().toIntOrNull() ?: 7
                val m = mIn.text.toString().toIntOrNull() ?: 0
                toast(act, Reminders.setAlarm(act, h, m, lbl.text.toString()))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            bRow.addView(View(act), LinearLayout.LayoutParams(dp(act, 8), 1))
            bRow.addView(btn(act, "5m Timer", 0xFF7F1D1D.toInt()) {
                toast(act, Reminders.setTimer(act, 300, "5 Min Timer"))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            bRow.addView(View(act), LinearLayout.LayoutParams(dp(act, 8), 1))
            bRow.addView(btn(act, "15m Timer", 0xFF7F1D1D.toInt()) {
                toast(act, Reminders.setTimer(act, 900, "15 Min Timer"))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(bRow)
        })
        gap(act, root)
        root.addView(card(act) {
            addView(tv(act, "Add Reminder", 15f, Th.text, true))
            val titleIn = field(act, "Kya yaad dilana hai?")
            val minIn = field(act, "Minutes baad", "10")
            addView(titleIn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 8) })
            val r = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            r.addView(minIn, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(View(act), LinearLayout.LayoutParams(dp(act, 8), 1))
            r.addView(btn(act, "Save Reminder") {
                val t = titleIn.text.toString().trim()
                val m = minIn.text.toString().toIntOrNull() ?: 10
                toast(act, Reminders.addReminderInMinutes(act, t, m))
                refresh()
            }, LinearLayout.LayoutParams(0, -2, 1.3f))
            addView(r)
        })
        gap(act, root)
        val items = Reminders.list()
        root.addView(card(act) {
            val header = row(act)
            header.addView(tv(act, "Saved Reminders (${items.size})", 15f, Th.text, true), LinearLayout.LayoutParams(0, -2, 1f))
            if (items.any { it.done }) {
                header.addView(btn(act, "Clear Done", 0xFF3F3F46.toInt()) {
                    Reminders.clearDone(); refresh()
                })
            }
            addView(header)
            if (items.isEmpty()) {
                addView(tv(act, "Abhi koi reminder nahi hai.", 13f, Th.mut).apply { setPadding(0, dp(act, 8), 0, 0) })
            } else {
                items.forEach { it ->
                    val r = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
                    val txt = "${if (it.done) "✓ " else "• "}${it.title}\n${Reminders.formatTime(it.atMs)}"
                    r.addView(tv(act, txt, 13f, if (it.done) Th.mut else Th.text), LinearLayout.LayoutParams(0, -2, 1f))
                    r.addView(btn(act, "Del", 0xFF521118.toInt()) {
                        Reminders.delete(act, it.id); refresh()
                    })
                    addView(r)
                }
            }
        })
        return wrap(act, root)
    }

    // ---------------- 2. Quick System Controls ----------------
    fun sysControlsScreen(act: Activity, refresh: () -> Unit): View {
        val root = col(act)
        root.addView(card(act) {
            addView(tv(act, "Live Device Status", 15f, Th.text, true))
            addView(tv(act, SysControls.quickSummary(act), 13.5f, Th.mut).apply { setPadding(0, dp(act, 6), 0, 0) })
        })
        gap(act, root)
        root.addView(card(act) {
            addView(tv(act, "Volume Controls", 15f, Th.text, true))
            listOf("media" to AudioManager.STREAM_MUSIC, "ring" to AudioManager.STREAM_RING, "alarm" to AudioManager.STREAM_ALARM).forEach { (name, stream) ->
                val cur = SysControls.volumePercent(act, stream)
                val lab = tv(act, "${name.replaceFirstChar { it.uppercase() }}: $cur%", 13f, Th.text)
                addView(lab.apply { setPadding(0, dp(act, 8), 0, 0) })
                addView(SeekBar(act).apply {
                    max = 100
                    progress = cur
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                            if (fromUser) lab.text = "${name.replaceFirstChar { it.uppercase() }}: $p%"
                        }
                        override fun onStartTrackingTouch(s: SeekBar?) {}
                        override fun onStopTrackingTouch(s: SeekBar?) {
                            SysControls.setVolume(act, s?.progress ?: cur, name)
                        }
                    })
                })
            }
        })
        gap(act, root)
        root.addView(card(act) {
            addView(tv(act, "Media Playback & DND", 15f, Th.text, true))
            val mRow = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            listOf("Prev" to "previous", "Play/Pause" to "play_pause", "Next" to "next").forEachIndexed { idx, (lbl, actName) ->
                if (idx > 0) mRow.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
                mRow.addView(btn(act, lbl, 0xFF7F1D1D.toInt()) { toast(act, SysControls.mediaAction(act, actName)) }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(mRow)
            val dndRow = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            val dndOn = SysControls.dndEnabled(act)
            dndRow.addView(btn(act, if (dndOn) "DND: ON (Turn OFF)" else "DND: OFF (Turn ON)") {
                toast(act, SysControls.toggleDnd(act, !dndOn)); refresh()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(dndRow)
        })
        gap(act, root)
        root.addView(card(act) {
            addView(tv(act, "Quick Panels", 15f, Th.text, true))
            val p1 = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            listOf("Wi-Fi" to "wifi", "Internet" to "internet", "Bluetooth" to "bluetooth").forEachIndexed { idx, (lbl, tgt) ->
                if (idx > 0) p1.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
                p1.addView(btn(act, lbl, 0xFF3F1218.toInt()) { SysControls.openPanel(act, tgt) }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(p1)
            val p2 = row(act).apply { setPadding(0, dp(act, 6), 0, 0) }
            listOf("Display" to "display", "Volume" to "volume", "Battery" to "battery").forEachIndexed { idx, (lbl, tgt) ->
                if (idx > 0) p2.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
                p2.addView(btn(act, lbl, 0xFF3F1218.toInt()) { SysControls.openPanel(act, tgt) }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(p2)
        })
        return wrap(act, root)
    }

    // ---------------- 3. Real-Time Translator ----------------
    fun translatorScreen(act: Activity, refresh: () -> Unit): View {
        val root = col(act)
        var target = Store.s("tr_lang", "English").ifBlank { "English" }
        val input = field(act, "Urdu, English, Arabic ya koi text likho...", "", true)
        val output = tv(act, "Translation yahan dikhegi.", 14f, Th.text)
        val langBtn = btn(act, "Target: $target", 0xFF7F1D1D.toInt()) {}
        langBtn.setOnClickListener {
            AlertDialog.Builder(act).setTitle("Target Language")
                .setItems(Translator.languages.toTypedArray()) { _, idx ->
                    target = Translator.languages[idx]
                    Store.put("tr_lang", target)
                    langBtn.text = "Target: $target"
                }.show()
        }
        root.addView(card(act) {
            addView(tv(act, "Live AI Translator + Voice (TTS)", 15f, Th.text, true))
            addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 8) })
            val actions = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            actions.addView(langBtn, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(View(act), LinearLayout.LayoutParams(dp(act, 8), 1))
            actions.addView(btn(act, "Translate") {
                val txt = input.text.toString().trim()
                if (txt.isEmpty()) { toast(act, "Pehle text likho."); return@btn }
                output.text = "Translate ho raha hai..."
                Thread {
                    val res = Translator.translate(txt, target)
                    main.post { output.text = res }
                }.start()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(actions)
            addView(output.apply { setPadding(0, dp(act, 10), 0, dp(act, 8)) })
            val tools = row(act)
            tools.addView(btn(act, "Speak", 0xFF3F1218.toInt()) {
                Translator.speak(act, output.text.toString(), target)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            tools.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            tools.addView(btn(act, "Copy", 0xFF3F1218.toInt()) {
                OcrTools.writeClipboard(act, output.text.toString())
                toast(act, "Copied!")
            }, LinearLayout.LayoutParams(0, -2, 1f))
            tools.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            tools.addView(btn(act, "Paste", 0xFF3F1218.toInt()) {
                input.setText(OcrTools.readClipboard(act))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(tools)
        })
        gap(act, root)
        val hist = Translator.history().take(8)
        root.addView(card(act) {
            val h = row(act)
            h.addView(tv(act, "Recent Translations (${hist.size})", 15f, Th.text, true), LinearLayout.LayoutParams(0, -2, 1f))
            if (hist.isNotEmpty()) h.addView(btn(act, "Clear", 0xFF3F3F46.toInt()) { Translator.clearHistory(); refresh() })
            addView(h)
            if (hist.isEmpty()) addView(tv(act, "Abhi koi history nahi.", 13f, Th.mut))
            hist.forEach { e ->
                addView(tv(act, "[${e.toLang}] ${e.src.take(60)} → ${e.out.take(90)}", 12.5f, Th.mut).apply { setPadding(0, dp(act, 6), 0, 0) })
            }
        })
        return wrap(act, root)
    }

    // ---------------- 4. Smart Call & Contact Helper ----------------
    fun callsScreen(act: Activity): View {
        val root = col(act)
        val hasPerm = CallHelper.hasContactsPerm(act)
        root.addView(card(act) {
            addView(tv(act, "Call & SMS Helper", 15f, Th.text, true))
            val qIn = field(act, "Contact naam ya number...")
            val msgIn = field(act, "SMS message (optional draft)")
            addView(qIn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 8) })
            addView(msgIn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 6) })
            val bRow = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            bRow.addView(btn(act, "Dial Call") { toast(act, CallHelper.dial(act, qIn.text.toString())) }, LinearLayout.LayoutParams(0, -2, 1f))
            bRow.addView(View(act), LinearLayout.LayoutParams(dp(act, 8), 1))
            bRow.addView(btn(act, "SMS Draft", 0xFF7F1D1D.toInt()) { toast(act, CallHelper.smsDraft(act, qIn.text.toString(), msgIn.text.toString())) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(bRow)
            if (!hasPerm) {
                addView(btn(act, "Allow Contacts Permission", 0xFF3F1218.toInt()) {
                    act.requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 22)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 8) })
            }
        })
        gap(act, root)
        root.addView(card(act) {
            addView(tv(act, "Quick Contacts", 15f, Th.text, true))
            if (!hasPerm) {
                addView(tv(act, "Contacts dekhne ke liye upar permission allow karo.", 13f, Th.mut).apply { setPadding(0, dp(act, 6), 0, 0) })
            } else {
                val contacts = CallHelper.searchContacts(act, "", 12)
                if (contacts.isEmpty()) addView(tv(act, "Koi contact nahi mila.", 13f, Th.mut))
                contacts.forEach { c ->
                    val r = row(act).apply { setPadding(0, dp(act, 6), 0, 0) }
                    r.addView(tv(act, "${c.name}\n${c.number}", 13f, Th.text), LinearLayout.LayoutParams(0, -2, 1f))
                    r.addView(btn(act, "Dial", 0xFF7F1D1D.toInt()) { toast(act, CallHelper.dial(act, c.number)) })
                    addView(r)
                }
            }
        })
        return wrap(act, root)
    }

    // ---------------- 5. Expense & Daily Habit Tracker ----------------
    fun trackerScreen(act: Activity, refresh: () -> Unit): View {
        val root = col(act)
        root.addView(card(act) {
            addView(tv(act, "Expense Summary", 15f, Th.text, true))
            addView(tv(act, Tracker.expenseSummary(), 13.5f, Th.mut).apply { setPadding(0, dp(act, 6), 0, 0) })
            val amtIn = field(act, "Raqam (e.g. 500)")
            val noteIn = field(act, "Note (e.g. Chai / Lunch)")
            var cat = Tracker.categories.first()
            val catBtn = btn(act, "Category: $cat", 0xFF3F1218.toInt()) {}
            catBtn.setOnClickListener {
                AlertDialog.Builder(act).setTitle("Category")
                    .setItems(Tracker.categories.toTypedArray()) { _, i -> cat = Tracker.categories[i]; catBtn.text = "Category: $cat" }.show()
            }
            val r = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            r.addView(amtIn, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            r.addView(noteIn, LinearLayout.LayoutParams(0, -2, 1.4f))
            addView(r)
            val r2 = row(act).apply { setPadding(0, dp(act, 6), 0, 0) }
            r2.addView(catBtn, LinearLayout.LayoutParams(0, -2, 1f))
            r2.addView(View(act), LinearLayout.LayoutParams(dp(act, 8), 1))
            r2.addView(btn(act, "Add Expense") {
                val a = amtIn.text.toString().toDoubleOrNull() ?: 0.0
                toast(act, Tracker.addExpense(a, cat, noteIn.text.toString())); refresh()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(r2)
        })
        gap(act, root)
        root.addView(card(act) {
            addView(tv(act, "Daily Habits", 15f, Th.text, true))
            val hIn = field(act, "Nayi habit (e.g. Exercise, Read)")
            val r = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            r.addView(hIn, LinearLayout.LayoutParams(0, -2, 1.4f))
            r.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            r.addView(btn(act, "Add") { toast(act, Tracker.addHabit(hIn.text.toString())); refresh() }, LinearLayout.LayoutParams(0, -2, 0.7f))
            addView(r)
            val habits = Tracker.habits()
            if (habits.isEmpty()) addView(tv(act, "Abhi koi habit nahi.", 13f, Th.mut).apply { setPadding(0, dp(act, 6), 0, 0) })
            habits.forEach { h ->
                val done = Tracker.doneToday(h)
                val hr = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
                hr.addView(tv(act, "${if (done) "✓" else "○"} ${h.name} (${Tracker.streak(h)}d streak)", 13f, if (done) 0xFF34D399.toInt() else Th.text), LinearLayout.LayoutParams(0, -2, 1f))
                hr.addView(btn(act, if (done) "Undo" else "Done", if (done) 0xFF065F46.toInt() else 0xFFD00018.toInt()) {
                    Tracker.toggleHabitToday(h.id); refresh()
                })
                hr.addView(View(act), LinearLayout.LayoutParams(dp(act, 4), 1))
                hr.addView(btn(act, "×", 0xFF521118.toInt()) { Tracker.deleteHabit(h.id); refresh() })
                addView(hr)
            }
        })
        gap(act, root)
        val recent = Tracker.expenses().take(10)
        if (recent.isNotEmpty()) {
            root.addView(card(act) {
                addView(tv(act, "Recent Expenses", 15f, Th.text, true))
                recent.forEach { e ->
                    val er = row(act).apply { setPadding(0, dp(act, 6), 0, 0) }
                    er.addView(tv(act, "Rs ${Tracker.formatNum(e.amount)} • ${e.category}\n${e.note.ifBlank { Tracker.fmtDate(e.ts) }}", 12.5f, Th.mut), LinearLayout.LayoutParams(0, -2, 1f))
                    er.addView(btn(act, "Del", 0xFF521118.toInt()) { Tracker.deleteExpense(e.id); refresh() })
                    addView(er)
                }
            })
        }
        return wrap(act, root)
    }

    // ---------------- 6. Voice Routines (Macros) ----------------
    fun routinesScreen(act: Activity, refresh: () -> Unit): View {
        val root = col(act)
        val outTv = tv(act, "Kisi bhi routine par Run dabao.", 13f, Th.mut)
        root.addView(card(act) {
            addView(tv(act, "Routines (Macros)", 15f, Th.text, true))
            Routines.list().forEach { rt ->
                val rr = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
                rr.addView(tv(act, "${rt.name}\nTrigger: \"${rt.trigger}\"", 13f, Th.text), LinearLayout.LayoutParams(0, -2, 1f))
                rr.addView(btn(act, "Run") { outTv.text = Routines.execute(act, rt) })
                rr.addView(View(act), LinearLayout.LayoutParams(dp(act, 4), 1))
                rr.addView(btn(act, "Del", 0xFF521118.toInt()) { Routines.delete(rt.id); refresh() })
                addView(rr)
            }
        })
        gap(act, root)
        root.addView(card(act) {
            addView(tv(act, "Routine Output", 15f, Th.text, true))
            addView(outTv.apply { setPadding(0, dp(act, 6), 0, 0) })
        })
        gap(act, root)
        root.addView(card(act) {
            addView(tv(act, "Create Custom Routine", 15f, Th.text, true))
            val nIn = field(act, "Routine name (e.g. Study Time)")
            val tIn = field(act, "Voice trigger (e.g. study time)")
            addView(nIn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 6) })
            addView(tIn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 6) })
            val selected = linkedSetOf("status_report")
            val labels = Routines.availableActions.map { it.second }.toTypedArray()
            val checked = BooleanArray(labels.size) { it == 0 }
            addView(btn(act, "Pick Actions & Save", 0xFF7F1D1D.toInt()) {
                AlertDialog.Builder(act).setTitle("Choose actions")
                    .setMultiChoiceItems(labels, checked) { _, idx, isChecked ->
                        val key = Routines.availableActions[idx].first
                        if (isChecked) selected.add(key) else selected.remove(key)
                    }
                    .setPositiveButton("Save") { _, _ ->
                        toast(act, Routines.add(nIn.text.toString(), tIn.text.toString(), selected.toList()))
                        refresh()
                    }
                    .setNegativeButton("Cancel", null).show()
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 8) })
        })
        return wrap(act, root)
    }

    // ---------------- 7. Clipboard & Smart OCR Scanner ----------------
    fun ocrScreen(act: Activity, pickImage: (String) -> Unit, lastResult: String): View {
        val root = col(act)
        val out = tv(act, lastResult.ifBlank { "Image pick karo ya clipboard action chalao." }, 13.5f, Th.text)
        root.addView(card(act) {
            addView(tv(act, "Smart Clipboard", 15f, Th.text, true))
            val r = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            listOf("Read" to "read", "Summary" to "summary", "→ Urdu" to "ur", "→ English" to "en").forEachIndexed { idx, (lbl, mode) ->
                if (idx > 0) r.addView(View(act), LinearLayout.LayoutParams(dp(act, 5), 1))
                r.addView(btn(act, lbl, 0xFF3F1218.toInt()) {
                    out.text = "Processing..."
                    Thread {
                        val res = OcrTools.processClipboard(act, mode)
                        main.post { out.text = res }
                    }.start()
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(r)
        })
        gap(act, root)
        root.addView(card(act) {
            addView(tv(act, "OCR Image Scanner (Photo Picker)", 15f, Th.text, true))
            val r = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            listOf("Extract Text" to "ocr", "Summarize" to "summary", "→ Urdu" to "ur", "→ English" to "en").forEachIndexed { idx, (lbl, mode) ->
                if (idx > 0) r.addView(View(act), LinearLayout.LayoutParams(dp(act, 5), 1))
                r.addView(btn(act, lbl, 0xFF7F1D1D.toInt()) { pickImage(mode) }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(r)
        })
        gap(act, root)
        root.addView(card(act) {
            val h = row(act)
            h.addView(tv(act, "Result", 15f, Th.text, true), LinearLayout.LayoutParams(0, -2, 1f))
            h.addView(btn(act, "Copy", 0xFF3F1218.toInt()) {
                OcrTools.writeClipboard(act, out.text.toString()); toast(act, "Copied!")
            })
            addView(h)
            addView(out.apply { setPadding(0, dp(act, 8), 0, 0) })
        })
        return wrap(act, root)
    }

    // ---------------- 8. Floating Bubble, Wake Word & Home Widget ----------------
    fun quickHubScreen(act: Activity, refresh: () -> Unit): View {
        val root = col(act)
        val hasOverlay = Settings.canDrawOverlays(act)
        val running = FloatingBubbleService.running
        val shape = FloatingBubbleService.shape()
        val sizeLbl = FloatingBubbleService.sizeLabel()
        val themeLbl = FloatingBubbleService.accentTheme()

        val shapeTitle = when (shape) {
            "pill" -> "Pill Capsule"
            "circle" -> "Circle Ring"
            else -> "Orb Circle"
        }
        root.addView(card(act) {
            addView(tv(act, "Floating Quick Bubble ($shapeTitle)", 15f, Th.text, true))
            addView(tv(act, "Kisi bhi app ke upar floating ULTRON $shape — ek tap par voice launch!", 13f, Th.mut).apply { setPadding(0, dp(act, 4), 0, dp(act, 8)) })
            if (!hasOverlay) {
                addView(btn(act, "Enable Overlay Permission", 0xFF7F1D1D.toInt()) {
                    try {
                        act.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${act.packageName}")))
                    } catch (_: Throwable) { toast(act, "Overlay settings nahi khul sakin") }
                }, LinearLayout.LayoutParams(-1, -2))
            } else {
                addView(btn(act, if (running) "Stop Floating Bubble" else "Start Floating Bubble") {
                    if (running) { FloatingBubbleService.stop(act); toast(act, "Bubble band ho gaya") }
                    else toast(act, FloatingBubbleService.start(act))
                    main.postDelayed({ refresh() }, 250)
                }, LinearLayout.LayoutParams(-1, -2))
            }

            // Shape toggle row: Orb vs Pill vs Circle
            val sRow = row(act).apply { setPadding(0, dp(act, 8), 0, 0) }
            sRow.addView(btn(act, if (shape == "orb") "✓ Orb" else "Orb", if (shape == "orb") 0xFF1F7A42.toInt() else 0xFF2B2B34.toInt()) {
                Store.put("bubble_shape", "orb")
                FloatingBubbleService.refreshIfRunning(act)
                refresh()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            sRow.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            sRow.addView(btn(act, if (shape == "pill") "✓ Pill" else "Pill", if (shape == "pill") 0xFF1F7A42.toInt() else 0xFF2B2B34.toInt()) {
                Store.put("bubble_shape", "pill")
                FloatingBubbleService.refreshIfRunning(act)
                refresh()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            sRow.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            sRow.addView(btn(act, if (shape == "circle") "✓ Circle" else "Circle", if (shape == "circle") 0xFF1F7A42.toInt() else 0xFF2B2B34.toInt()) {
                Store.put("bubble_shape", "circle")
                FloatingBubbleService.refreshIfRunning(act)
                refresh()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(sRow)

            // Size + Color row
            val cRow = row(act).apply { setPadding(0, dp(act, 6), 0, 0) }
            cRow.addView(btn(act, "Size: $sizeLbl", 0xFF3F1218.toInt()) {
                val opts = arrayOf("Compact", "Medium", "Large")
                AlertDialog.Builder(act).setTitle("Bubble Size").setItems(opts) { _, idx ->
                    Store.put("bubble_size", opts[idx])
                    FloatingBubbleService.refreshIfRunning(act)
                    refresh()
                }.show()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            cRow.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            cRow.addView(btn(act, "Color: $themeLbl", 0xFF3F1218.toInt()) {
                val opts = arrayOf("Cosmic", "Crimson", "Emerald", "Obsidian")
                AlertDialog.Builder(act).setTitle("Bubble Accent").setItems(opts) { _, idx ->
                    Store.put("bubble_theme", opts[idx])
                    FloatingBubbleService.refreshIfRunning(act)
                    refresh()
                }.show()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(cRow)
        })

        gap(act, root)

        // Offline Whisper & Wake Word Card
        val wakeOn = WakeWordEngine.isEnabled()
        val offlineOn = WakeWordEngine.preferOffline()
        val wakePhrase = WakeWordEngine.wakePhrase()
        root.addView(card(act) {
            addView(tv(act, "Offline Whisper & Wake Word", 15f, Th.text, true))
            addView(tv(act, "Free on-device speech wake loop: \"${wakePhrase}\" bolne par AIRA Live khud start ho jati hai (${WakeWordEngine.statusText}).", 12.5f, Th.mut).apply {
                setPadding(0, dp(act, 4), 0, dp(act, 8))
            })
            val wRow = row(act)
            wRow.addView(btn(act, if (wakeOn) "Wake Word: ON" else "Wake Word: OFF", if (wakeOn) 0xFF1F7A42.toInt() else 0xFFD00018.toInt()) {
                if (!wakeOn && act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    act.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
                    toast(act, "Pehle Mic permission allow karein")
                } else {
                    WakeWordEngine.setEnabled(act, !wakeOn)
                    refresh()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            wRow.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            wRow.addView(btn(act, if (offlineOn) "Offline Engine: ON" else "Offline Engine: AUTO", 0xFF3F1218.toInt()) {
                Store.put("offline_whisper_on", !offlineOn)
                if (wakeOn) { WakeWordEngine.stopLoop(); WakeWordEngine.startLoop(act) }
                refresh()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(wRow)

            addView(btn(act, "Wake Phrase: \"$wakePhrase\"", 0xFF2B2B34.toInt()) {
                val et = field(act, "e.g. Hey AIRA, Hey ULTRON", wakePhrase)
                AlertDialog.Builder(act).setTitle("Custom Wake Phrase").setView(et)
                    .setPositiveButton("Save") { _, _ ->
                        val p = et.text.toString().trim().ifBlank { "Hey AIRA" }
                        Store.put("wake_phrase", p)
                        if (wakeOn) { WakeWordEngine.stopLoop(); WakeWordEngine.startLoop(act) }
                        refresh()
                    }
                    .setNegativeButton("Cancel", null).show()
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 6) })
        })

        gap(act, root)
        root.addView(card(act) {
            addView(tv(act, "Home Screen Widget", 15f, Th.text, true))
            addView(tv(act, "Phone ki home screen par ULTRON Quick Mic widget add karo.", 13f, Th.mut).apply { setPadding(0, dp(act, 4), 0, dp(act, 8)) })
            addView(btn(act, "Pin Widget to Home Screen", 0xFF7F1D1D.toInt()) {
                val mgr = AppWidgetManager.getInstance(act)
                val provider = ComponentName(act, UltronWidget::class.java)
                if (mgr.isRequestPinAppWidgetSupported) {
                    mgr.requestPinAppWidget(provider, null, null)
                } else {
                    toast(act, "Home screen par long press > Widgets > ULTRON add karo.")
                }
            }, LinearLayout.LayoutParams(-1, -2))
        })
        return wrap(act, root)
    }
}
