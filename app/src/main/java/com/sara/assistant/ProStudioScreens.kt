package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.connectors.ConnectionsHub
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Pure JVM-testable data store for AI Playground Agents, Prompt Templates, and Toggleable Plugins.
 */
object ProStudioStore {
    private const val PREF_AGENTS = "pro_agents_json"
    private const val PREF_ACTIVE_AGENT = "pro_active_agent_id"
    private const val PREF_PROMPTS = "pro_prompts_json"
    private const val PREF_PLUGINS = "pro_plugins_json"

    data class AgentProfile(
        val id: String,
        val name: String,
        val role: String,
        val systemPrompt: String
    )

    data class PromptTemplate(
        val id: String,
        val title: String,
        val category: String,
        val body: String,
        val builtIn: Boolean = false
    )

    data class PluginSpec(
        val id: String,
        val name: String,
        val desc: String,
        val rule: String,
        val enabled: Boolean
    )

    fun defaultAgents(): List<AgentProfile> = listOf(
        AgentProfile(
            id = "creator_pro",
            name = "YouTube & Reels Producer",
            role = "Titles, viral hooks, tags & Studio workflow",
            systemPrompt = "You are AIRA Creator Studio Expert. Write high-CTR titles, short hooks, SEO descriptions and hashtags ready for YouTube Studio, Facebook Business Studio, Instagram & TikTok."
        ),
        AgentProfile(
            id = "dev_architect",
            name = "Senior Android & Web Coder",
            role = "Clean Kotlin, HTML/JS, debugging & optimization",
            systemPrompt = "You are a senior software engineer. Give exact, production-ready code, root cause explanations, and zero filler."
        ),
        AgentProfile(
            id = "urdu_coach",
            name = "Urdu Executive Assistant",
            role = "Polite Urdu/English replies, emails & planning",
            systemPrompt = "You are Usman's polite executive assistant. Respond in clean natural Roman Urdu or Urdu with bullet-point clarity."
        )
    )

    fun defaultPrompts(): List<PromptTemplate> = listOf(
        PromptTemplate("p_yt_seo", "YouTube Video SEO Pack", "Creator", "Mere is topic ke liye 5 viral YouTube titles, 150-word description, aur 15 high-search tags banao: [TOPIC]", true),
        PromptTemplate("p_fb_hook", "Facebook & TikTok 3-Sec Hook", "Social", "Is video idea ke liye 5 scroll-stopping 3-second opening hooks aur short caption + hashtags likho: [IDEA]", true),
        PromptTemplate("p_wa_pro", "Polite WhatsApp Reply", "Daily", "Is message ka professional aur izzatdaar jawab Urdu/English mein draft karo: [MESSAGE]", true),
        PromptTemplate("p_code_fix", "Code Debug & Optimize", "Dev", "Is error/code ka root cause aur clean fixed code do:\n[PASTE CODE OR ERROR]", true)
    )

    fun defaultPlugins(): List<PluginSpec> = listOf(
        PluginSpec("fast_exec", "Turbo Action Mode", "Minimize long explanations during phone/browser tasks", "Execute requested tools directly with minimal filler text; report verified results concisely.", true),
        PluginSpec("yt_seo", "Creator Studio Booster", "Add SEO hooks & studio checklists on creator questions", "When helping with YouTube Studio, Facebook Studio, Instagram or TikTok, include actionable title, hook, and tag recommendations.", false),
        PluginSpec("urdu_flow", "Natural Urdu Polish", "Keep Urdu conversational, warm, and crisp", "Keep Urdu responses natural and clear without overly formal textbook phrasing.", true),
        PluginSpec("code_guard", "Strict Code Quality", "Enforce edge-case checks & complete code snippets", "Whenever writing code, verify imports, edge cases, and never emit placeholder TODOs.", false)
    )

    fun parseAgentsJson(raw: String): List<AgentProfile> {
        if (raw.isBlank()) return defaultAgents()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<AgentProfile>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name").trim()
                if (name.isBlank()) continue
                list.add(
                    AgentProfile(
                        id = o.optString("id").ifBlank { "ag_$i" },
                        name = name,
                        role = o.optString("role"),
                        systemPrompt = o.optString("systemPrompt")
                    )
                )
            }
            if (list.isEmpty()) defaultAgents() else list
        } catch (_: Throwable) { defaultAgents() }
    }

    fun serializeAgents(list: List<AgentProfile>): String {
        val arr = JSONArray()
        for (a in list) {
            arr.put(JSONObject().put("id", a.id).put("name", a.name).put("role", a.role).put("systemPrompt", a.systemPrompt))
        }
        return arr.toString()
    }

    fun loadAgents(): List<AgentProfile> = try { parseAgentsJson(Store.s(PREF_AGENTS)) } catch (_: Throwable) { defaultAgents() }

    fun saveAgents(list: List<AgentProfile>) {
        try { Store.put(PREF_AGENTS, serializeAgents(list)) } catch (_: Throwable) { }
    }

    fun activeAgent(): AgentProfile {
        val all = loadAgents()
        val id = try { Store.s(PREF_ACTIVE_AGENT) } catch (_: Throwable) { "" }
        return all.firstOrNull { it.id == id } ?: all.first()
    }

    fun setActiveAgentId(id: String) {
        try { Store.put(PREF_ACTIVE_AGENT, id) } catch (_: Throwable) { }
    }

    fun parsePromptsJson(raw: String): List<PromptTemplate> {
        val builtIn = defaultPrompts()
        if (raw.isBlank()) return builtIn
        return try {
            val arr = JSONArray(raw)
            val custom = ArrayList<PromptTemplate>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").trim()
                val body = o.optString("body").trim()
                if (title.isBlank() || body.isBlank()) continue
                custom.add(PromptTemplate(o.optString("id").ifBlank { "pr_$i" }, title, o.optString("category", "Custom"), body, false))
            }
            custom + builtIn
        } catch (_: Throwable) { builtIn }
    }

    fun loadPrompts(): List<PromptTemplate> = try { parsePromptsJson(Store.s(PREF_PROMPTS)) } catch (_: Throwable) { defaultPrompts() }

    fun addPrompt(title: String, category: String, body: String) {
        val existingCustom = loadPrompts().filter { !it.builtIn }
        val next = listOf(PromptTemplate("pr_" + UUID.randomUUID().toString().take(8), title.trim(), category.trim().ifBlank { "Custom" }, body.trim(), false)) + existingCustom
        val arr = JSONArray()
        for (p in next) arr.put(JSONObject().put("id", p.id).put("title", p.title).put("category", p.category).put("body", p.body))
        try { Store.put(PREF_PROMPTS, arr.toString()) } catch (_: Throwable) { }
    }

    fun deletePrompt(id: String) {
        val next = loadPrompts().filter { !it.builtIn && it.id != id }
        val arr = JSONArray()
        for (p in next) arr.put(JSONObject().put("id", p.id).put("title", p.title).put("category", p.category).put("body", p.body))
        try { Store.put(PREF_PROMPTS, arr.toString()) } catch (_: Throwable) { }
    }

    fun parsePluginsJson(raw: String): List<PluginSpec> {
        val base = defaultPlugins()
        if (raw.isBlank()) return base
        return try {
            val map = JSONObject(raw)
            base.map { p -> p.copy(enabled = if (map.has(p.id)) map.optBoolean(p.id, p.enabled) else p.enabled) }
        } catch (_: Throwable) { base }
    }

    fun loadPlugins(): List<PluginSpec> = try { parsePluginsJson(Store.s(PREF_PLUGINS)) } catch (_: Throwable) { defaultPlugins() }

    fun setPluginEnabled(id: String, enabled: Boolean) {
        val next = loadPlugins().map { if (it.id == id) it.copy(enabled = enabled) else it }
        val o = JSONObject()
        for (p in next) o.put(p.id, p.enabled)
        try { Store.put(PREF_PLUGINS, o.toString()) } catch (_: Throwable) { }
    }

    fun formatPluginsPrompt(plugins: List<PluginSpec>): String {
        val active = plugins.filter { it.enabled && it.rule.isNotBlank() }
        if (active.isEmpty()) return ""
        return "== ACTIVE ULTRON PLUGINS ==\n" + active.joinToString("\n") { "- [${it.name}] ${it.rule}" }
    }

    fun activePluginsPrompt(): String = formatPluginsPrompt(loadPlugins())
}

/**
 * Obsidian-themed Pro Studio modules:
 * 1. AI Playground & Agent Builder
 * 2. Prompt Studio & Plugins
 * 3. SK App Inspector
 * 4. Setup Videos & Interactive Guides
 */
object ProStudioScreens {
    private val main = Handler(Looper.getMainLooper())

    private fun dp(act: Context, v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun toast(act: Context, s: String) = Toast.makeText(act, s, Toast.LENGTH_SHORT).show()

    private fun tv(act: Context, t: String, sz: Float = 13.5f, col: Int = SettingsObsidian.TEXT_PRIMARY, bold: Boolean = false) =
        TextView(act).apply {
            text = t
            textSize = sz
            setTextColor(col)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun card(act: Context, stroke: Int = SettingsObsidian.CARD_STROKE, init: LinearLayout.() -> Unit) =
        LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = SettingsObsidian.cardBg(SettingsObsidian.CARD_FILL, stroke, dp(act, 14).toFloat())
            setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12))
            init()
        }

    private fun btn(act: Context, label: String, fill: Int = SettingsObsidian.CRIMSON, desc: String = label, click: () -> Unit): Button =
        Button(act).apply {
            text = label
            textSize = 12.5f
            isAllCaps = false
            setTextColor(Color.WHITE)
            minimumHeight = dp(act, 48)
            contentDescription = desc
            background = GradientDrawable().apply {
                cornerRadius = dp(act, 12).toFloat()
                setColor(fill)
                setStroke(dp(act, 1), if (fill == SettingsObsidian.CRIMSON) SettingsObsidian.CRIMSON_STROKE else SettingsObsidian.PILL_STROKE)
            }
            setPadding(dp(act, 14), dp(act, 6), dp(act, 14), dp(act, 6))
            setOnClickListener { click() }
        }

    private fun field(act: Context, hintText: String, initial: String = "", multi: Boolean = false): EditText =
        EditText(act).apply {
            hint = hintText
            setText(initial)
            setTextColor(SettingsObsidian.TEXT_PRIMARY)
            setHintTextColor(SettingsObsidian.TEXT_MUTED)
            textSize = 13.5f
            background = SettingsObsidian.cardBg(0xFF121216.toInt(), SettingsObsidian.PILL_STROKE, dp(act, 12).toFloat())
            setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10))
            if (multi) { minLines = 3; maxLines = 6; gravity = Gravity.TOP } else setSingleLine(true)
        }

    // =========================================================================
    // 1. AI Playground & Agent Builder
    // =========================================================================
    fun playgroundScreen(act: Activity, onSendToChat: (String) -> Unit, refresh: () -> Unit): View {
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 14), dp(act, 8), dp(act, 14), dp(act, 24))
        }
        val agents = ProStudioStore.loadAgents()
        val active = ProStudioStore.activeAgent()

        // Active Agent + Builder Card
        col.addView(card(act, SettingsObsidian.CRIMSON_STROKE) {
            val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(tv(act, "Agent Builder • ${agents.size} Profiles", 15f, SettingsObsidian.TEXT_PRIMARY, true), LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(btn(act, "+ New Agent", SettingsObsidian.CRIMSON, "Create custom agent") {
                showAgentEditorDialog(act, null) { refresh() }
            })
            addView(head)

            addView(tv(act, "Active: ${active.name} — ${active.role}", 12f, 0xFF4ADE80.toInt()).apply {
                setPadding(0, dp(act, 6), 0, dp(act, 8))
            })

            agents.forEach { ag ->
                val isSel = ag.id == active.id
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = SettingsObsidian.cardBg(
                        if (isSel) 0xFF281016.toInt() else 0xFF141418.toInt(),
                        if (isSel) SettingsObsidian.CRIMSON_STROKE else SettingsObsidian.CARD_STROKE,
                        dp(act, 12).toFloat()
                    )
                    setPadding(dp(act, 10), dp(act, 8), dp(act, 8), dp(act, 8))
                }
                val txtCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                txtCol.addView(tv(act, ag.name, 13.5f, SettingsObsidian.TEXT_PRIMARY, true))
                txtCol.addView(tv(act, ag.role.ifBlank { ag.systemPrompt.take(55) }, 11f, SettingsObsidian.TEXT_MUTED))
                row.addView(txtCol, LinearLayout.LayoutParams(0, -2, 1f))

                row.addView(btn(act, if (isSel) "Active" else "Use", if (isSel) 0xFF1F7A42.toInt() else 0xFF262630.toInt(), "Select ${ag.name}") {
                    ProStudioStore.setActiveAgentId(ag.id)
                    refresh()
                })
                row.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
                row.addView(btn(act, "Edit", 0xFF262630.toInt(), "Edit ${ag.name}") {
                    showAgentEditorDialog(act, ag) { refresh() }
                })
                addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 10) })

        // Live Playground Runner Card
        val promptIn = field(act, "Test prompt likhein (e.g. YouTube thumbnail + title ideas do)…", "", multi = true)
        val outTv = tv(act, "Agent jawab yahan dikhega (${Llm.activeEngineSummary()}).", 13f, SettingsObsidian.TEXT_MUTED)
        col.addView(card(act) {
            addView(tv(act, "AI Playground Sandbox (${active.name})", 15f, SettingsObsidian.TEXT_PRIMARY, true))
            addView(promptIn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 8) })

            val bar = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(act, 8), 0, 0) }
            bar.addView(btn(act, "Run Test") {
                val q = promptIn.text.toString().trim()
                if (q.isEmpty()) { toast(act, "Pehle prompt likhein"); return@btn }
                outTv.setTextColor(SettingsObsidian.TEXT_MUTED)
                outTv.text = "Running ${active.name}…"
                Thread {
                    val sys = "${active.systemPrompt}\n${ProStudioStore.activePluginsPrompt()}".trim()
                    val ans = Llm.ask(sys, listOf("user" to q), 1000)
                    main.post {
                        if (ans != null) {
                            outTv.setTextColor(SettingsObsidian.TEXT_PRIMARY)
                            outTv.text = ans
                        } else {
                            outTv.setTextColor(0xFFFF8A95.toInt())
                            outTv.text = "Error: ${Llm.lastError}"
                        }
                    }
                }.start()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            bar.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            bar.addView(btn(act, "Voice Dictate", 0xFF262630.toInt()) {
                WakeWordEngine.listenOnceOffline(act, { spoken ->
                    promptIn.setText(spoken)
                }, { err -> toast(act, err) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            bar.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
            bar.addView(btn(act, "Send to AIRA", 0xFF3F1218.toInt()) {
                val q = promptIn.text.toString().trim()
                if (q.isNotEmpty()) onSendToChat("[Agent: ${active.name}] $q")
                else toast(act, "Prompt khali hai")
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(bar)

            addView(outTv.apply { setPadding(0, dp(act, 10), 0, dp(act, 8)) })
            addView(btn(act, "Copy Output", 0xFF23232D.toInt()) {
                (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("ultron_playground", outTv.text.toString()))
                toast(act, "Output copied!")
            })
        })

        return ScrollView(act).apply { isFillViewport = true; addView(col) }
    }

    private fun showAgentEditorDialog(act: Activity, existing: ProStudioStore.AgentProfile?, onSaved: () -> Unit) {
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(act, 18), dp(act, 10), dp(act, 18), dp(act, 4)) }
        val nameIn = field(act, "Agent Name (e.g. Sales Closer)", existing?.name.orEmpty())
        val roleIn = field(act, "Short Role (e.g. DMs & Proposals)", existing?.role.orEmpty())
        val sysIn = field(act, "System Prompt / Instructions…", existing?.systemPrompt.orEmpty(), multi = true)
        box.addView(nameIn)
        box.addView(roleIn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 8) })
        box.addView(sysIn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 8) })

        val dlg = AlertDialog.Builder(act)
            .setTitle(if (existing == null) "Create Custom Agent" else "Edit Agent")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val nm = nameIn.text.toString().trim()
                if (nm.isBlank()) { toast(act, "Naam zaroori hai"); return@setPositiveButton }
                val all = ProStudioStore.loadAgents().toMutableList()
                val id = existing?.id ?: ("ag_" + UUID.randomUUID().toString().take(8))
                val updated = ProStudioStore.AgentProfile(id, nm, roleIn.text.toString().trim(), sysIn.text.toString().trim())
                val idx = all.indexOfFirst { it.id == id }
                if (idx >= 0) all[idx] = updated else all.add(0, updated)
                ProStudioStore.saveAgents(all)
                ProStudioStore.setActiveAgentId(id)
                onSaved()
            }
            .setNegativeButton("Cancel", null)
        if (existing != null && ProStudioStore.loadAgents().size > 1) {
            dlg.setNeutralButton("Delete") { _, _ ->
                val all = ProStudioStore.loadAgents().filter { it.id != existing.id }
                ProStudioStore.saveAgents(all)
                onSaved()
            }
        }
        dlg.show()
    }

    // =========================================================================
    // 2. Prompt Studio & Plugins
    // =========================================================================
    fun promptStudioScreen(act: Activity, onSendToChat: (String) -> Unit, refresh: () -> Unit): View {
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 14), dp(act, 8), dp(act, 14), dp(act, 24))
        }

        // Section A: Plugins
        val plugins = ProStudioStore.loadPlugins()
        col.addView(card(act, SettingsObsidian.CRIMSON_STROKE) {
            addView(tv(act, "ULTRON Plugins (${plugins.count { it.enabled }}/${plugins.size} ON)", 15f, SettingsObsidian.TEXT_PRIMARY, true))
            addView(tv(act, "Enabled plugins automatically enhance AIRA's Live Voice & Chat brain.", 11.5f, SettingsObsidian.TEXT_MUTED).apply {
                setPadding(0, dp(act, 2), 0, dp(act, 8))
            })
            plugins.forEach { pl ->
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = SettingsObsidian.cardBg(0xFF131318.toInt(), SettingsObsidian.CARD_STROKE, dp(act, 12).toFloat())
                    setPadding(dp(act, 12), dp(act, 8), dp(act, 10), dp(act, 8))
                }
                val txt = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                txt.addView(tv(act, pl.name, 13.5f, SettingsObsidian.TEXT_PRIMARY, true))
                txt.addView(tv(act, pl.desc, 11f, SettingsObsidian.TEXT_MUTED))
                row.addView(txt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 8) })
                row.addView(btn(act, if (pl.enabled) "ON" else "OFF", if (pl.enabled) 0xFF1F7A42.toInt() else 0xFF262630.toInt(), "Toggle ${pl.name}") {
                    ProStudioStore.setPluginEnabled(pl.id, !pl.enabled)
                    refresh()
                })
                addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 12) })

        // Section B: Prompt Studio Templates
        val prompts = ProStudioStore.loadPrompts()
        col.addView(card(act) {
            val top = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(tv(act, "Prompt Studio Library (${prompts.size})", 15f, SettingsObsidian.TEXT_PRIMARY, true), LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(btn(act, "+ Add Prompt") {
                val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(act, 18), dp(act, 10), dp(act, 18), dp(act, 4)) }
                val tIn = field(act, "Prompt Title")
                val cIn = field(act, "Category (Creator, Dev, Work)", "Custom")
                val bIn = field(act, "Prompt Template Text…", "", multi = true)
                box.addView(tIn)
                box.addView(cIn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 8) })
                box.addView(bIn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 8) })
                AlertDialog.Builder(act).setTitle("Save New Prompt").setView(box)
                    .setPositiveButton("Save") { _, _ ->
                        if (tIn.text.isNotBlank() && bIn.text.isNotBlank()) {
                            ProStudioStore.addPrompt(tIn.text.toString(), cIn.text.toString(), bIn.text.toString())
                            refresh()
                        } else toast(act, "Title aur prompt dono likhein")
                    }
                    .setNegativeButton("Cancel", null).show()
            })
            addView(top, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

            prompts.forEach { pr ->
                val pCard = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SettingsObsidian.cardBg(0xFF131318.toInt(), SettingsObsidian.CARD_STROKE, dp(act, 12).toFloat())
                    setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10))
                }
                pCard.addView(tv(act, "${pr.title}  •  [${pr.category}]", 13.5f, SettingsObsidian.TEXT_PRIMARY, true))
                pCard.addView(tv(act, pr.body, 11.5f, SettingsObsidian.TEXT_MUTED).apply { setPadding(0, dp(act, 4), 0, dp(act, 8)) })
                val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(btn(act, "Run in Chat") { onSendToChat(pr.body) })
                row.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
                row.addView(btn(act, "Copy", 0xFF262630.toInt()) {
                    (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText(pr.title, pr.body))
                    toast(act, "Copied!")
                })
                if (!pr.builtIn) {
                    row.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
                    row.addView(btn(act, "Del", 0xFF521118.toInt()) { ProStudioStore.deletePrompt(pr.id); refresh() })
                }
                pCard.addView(row)
                addView(pCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })
            }
        })

        return ScrollView(act).apply { isFillViewport = true; addView(col) }
    }

    // =========================================================================
    // 3. SK App Inspector
    // =========================================================================
    private data class InspectedApp(
        val label: String,
        val pkg: String,
        val version: String,
        val targetSdk: Int,
        val permCount: Int,
        val permissions: List<String>,
        val isSystem: Boolean
    )

    fun appInspectorScreen(act: Activity, onNavigate: (String) -> Unit): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 14), dp(act, 8), dp(act, 14), dp(act, 14))
        }

        val topBar = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val searchEt = field(act, "Search installed apps or package…")
        var includeSystem = false
        val sysToggle = btn(act, "User Apps", 0xFF262630.toInt(), "Toggle system apps") {}
        topBar.addView(searchEt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 8) })
        topBar.addView(sysToggle)
        topBar.addView(View(act), LinearLayout.LayoutParams(dp(act, 6), 1))
        topBar.addView(btn(act, "APK Lab", 0xFF3F1218.toInt(), "Open Code Studio APK Lab") { onNavigate("sites") })
        root.addView(topBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        val statusTv = tv(act, "Scanning installed packages…", 12f, SettingsObsidian.TEXT_MUTED)
        root.addView(statusTv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        val listCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(act).apply { addView(listCol) }, LinearLayout.LayoutParams(-1, 0, 1f))

        var allApps: List<InspectedApp> = emptyList()

        fun renderList() {
            listCol.removeAllViews()
            val q = searchEt.text.toString().trim().lowercase()
            val filtered = allApps.filter { app ->
                (includeSystem || !app.isSystem) &&
                    (q.isEmpty() || app.label.lowercase().contains(q) || app.pkg.lowercase().contains(q))
            }
            statusTv.text = "Showing ${filtered.take(80).size} of ${filtered.size} apps"
            filtered.take(80).forEach { app ->
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = SettingsObsidian.cardBg(SettingsObsidian.CARD_FILL, SettingsObsidian.CARD_STROKE, dp(act, 12).toFloat())
                    setPadding(dp(act, 12), dp(act, 10), dp(act, 10), dp(act, 10))
                }
                val info = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                info.addView(tv(act, app.label, 14f, SettingsObsidian.TEXT_PRIMARY, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                info.addView(tv(act, "${app.pkg} • v${app.version} • SDK ${app.targetSdk} • ${app.permCount} perms", 11f, SettingsObsidian.TEXT_MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                row.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 8) })
                row.addView(btn(act, "Inspect", SettingsObsidian.CRIMSON, "Inspect ${app.label}") {
                    val detail = "Package: ${app.pkg}\nVersion: ${app.version}\nTarget SDK: ${app.targetSdk}\nSystem App: ${app.isSystem}\nPermissions (${app.permCount}):\n" +
                        app.permissions.take(18).joinToString("\n") { "• " + it.removePrefix("android.permission.") }
                    AlertDialog.Builder(act)
                        .setTitle(app.label)
                        .setMessage(detail)
                        .setPositiveButton("Open App") { _, _ ->
                            val launch = act.packageManager.getLaunchIntentForPackage(app.pkg)
                            if (launch != null) act.startActivity(launch) else toast(act, "Launchable UI nahi hai")
                        }
                        .setNeutralButton("App Settings") { _, _ ->
                            try {
                                act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")))
                            } catch (_: Throwable) { }
                        }
                        .setNegativeButton("Copy Pkg") { _, _ ->
                            (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                .setPrimaryClip(ClipData.newPlainText("pkg", app.pkg))
                            toast(act, "Copied ${app.pkg}")
                        }
                        .show()
                })
                listCol.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })
            }
        }

        sysToggle.setOnClickListener {
            includeSystem = !includeSystem
            sysToggle.text = if (includeSystem) "All Apps" else "User Apps"
            renderList()
        }
        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderList() }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        Thread {
            val pm = act.packageManager
            val flags = PackageManager.GET_PERMISSIONS
            @Suppress("DEPRECATION")
            val pkgs = try {
                if (Build.VERSION.SDK_INT >= 33) pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
                else pm.getInstalledPackages(flags)
            } catch (_: Throwable) { emptyList() }
            val mapped = pkgs.mapNotNull { pi ->
                val ai = pi.applicationInfo ?: return@mapNotNull null
                val lbl = ai.loadLabel(pm)?.toString().orEmpty().ifBlank { pi.packageName }
                val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val perms = pi.requestedPermissions?.toList().orEmpty()
                InspectedApp(lbl, pi.packageName, pi.versionName ?: "?", ai.targetSdkVersion, perms.size, perms, isSys)
            }.sortedBy { it.label.lowercase() }
            main.post {
                if (!act.isFinishing && !act.isDestroyed) {
                    allApps = mapped
                    renderList()
                }
            }
        }.start()

        return root
    }

    // =========================================================================
    // 4. Setup Videos & Interactive Guides
    // =========================================================================
    private data class GuideStep(
        val title: String,
        val ready: Boolean,
        val stepsText: String,
        val actionLabel: String,
        val videoQueryUrl: String,
        val onFix: () -> Unit
    )

    fun setupGuidesScreen(
        act: Activity,
        onOpenBrowserUrl: (String) -> Unit,
        onNavigate: (String) -> Unit
    ): View {
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 14), dp(act, 8), dp(act, 14), dp(act, 24))
        }

        val guides = listOf(
            GuideStep(
                title = "1. Gemini / OpenRouter AI Key Setup",
                ready = Llm.hasAnyKey(),
                stepsText = "1) Google AI Studio (aistudio.google.com) se free Gemini API key banayein.\n2) Settings → AI & APIs mein key paste karke Test dabayein.\n3) Chaho to OpenRouter free backup key bhi daal sakte ho.",
                actionLabel = "Open AI Setup",
                videoQueryUrl = "https://www.youtube.com/results?search_query=how+to+get+free+google+gemini+api+key+ai+studio",
                onFix = { onNavigate("set_ai") }
            ),
            GuideStep(
                title = "2. Phone Control (Accessibility + Cursor Arrow)",
                ready = SaraAccessibilityService.inst != null,
                stepsText = "1) Phone Settings → Accessibility → Downloaded Apps → ULTRON ON karein.\n2) Is se AIRA fast (~1s) screen padh kar live mouse arrow ke saath clicks/swipes karti hai.",
                actionLabel = "Enable Accessibility",
                videoQueryUrl = "https://www.youtube.com/results?search_query=android+enable+accessibility+service+downloaded+apps",
                onFix = {
                    try { act.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    catch (_: Throwable) { onNavigate("set_phone") }
                }
            ),
            GuideStep(
                title = "3. YouTube, Facebook & TikTok Studio Connectors",
                ready = ConnectionsHub.connectedCount() > 0,
                stepsText = "1) AI & Voice → Connectors kholein (100% Free).\n2) Connect dabakar ULTRON ke in-app Studio portal mein sign in karein.\n3) Native mobile app block rahegi — AIRA seedha YouTube Studio / Business Suite chalayegi.",
                actionLabel = "Open Connectors",
                videoQueryUrl = "https://studio.youtube.com/",
                onFix = { onNavigate("connections") }
            ),
            GuideStep(
                title = "4. Sentinel Full Auto (Zero Approval) & Pill Bubble",
                ready = Sentinel.mode() == SentinelMode.DISABLED || FloatingBubbleService.running,
                stepsText = "1) Agar bar-bar Approve popup nahi chahiye to Privacy & Security → Sentinel Mode: Disabled (Full Auto) rakhein.\n2) Quick Bubble mein Pill ya Orb + Wake Word (\"Hey AIRA\") ON karein.",
                actionLabel = "Open Quick & Sentinel",
                videoQueryUrl = "https://www.youtube.com/results?search_query=android+display+over+other+apps+floating+bubble",
                onFix = { onNavigate("quickhub") }
            )
        )

        val doneCount = guides.count { it.ready }
        col.addView(card(act, SettingsObsidian.CRIMSON_STROKE) {
            addView(tv(act, "Setup Videos & Guides • $doneCount/${guides.size} Ready", 15.5f, SettingsObsidian.TEXT_PRIMARY, true))
            addView(tv(act, "Step-by-step interactive walkthroughs aur direct video guides (ULTRON Browser mein khulte hain).", 12f, SettingsObsidian.TEXT_MUTED).apply {
                setPadding(0, dp(act, 4), 0, 0)
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 10) })

        guides.forEach { g ->
            col.addView(card(act) {
                val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                head.addView(tv(act, g.title, 14f, SettingsObsidian.TEXT_PRIMARY, true), LinearLayout.LayoutParams(0, -2, 1f))
                head.addView(tv(act, if (g.ready) "● READY" else "○ SETUP", 11f, if (g.ready) 0xFF4ADE80.toInt() else 0xFFFFB3BA.toInt(), true))
                addView(head)
                addView(tv(act, g.stepsText, 12f, SettingsObsidian.TEXT_MUTED).apply { setPadding(0, dp(act, 6), 0, dp(act, 10)) })
                val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(btn(act, g.actionLabel, SettingsObsidian.CRIMSON) { g.onFix() }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(View(act), LinearLayout.LayoutParams(dp(act, 8), 1))
                row.addView(btn(act, "Watch Guide Video", 0xFF262630.toInt()) { onOpenBrowserUrl(g.videoQueryUrl) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(row)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 10) })
        }

        return ScrollView(act).apply { isFillViewport = true; addView(col) }
    }
}
