package com.sara.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Autonomous ReAct Agent Core (Goal → Plan → Tool Call → Observe → Verify → Reply).
 *
 * Works with ANY saved API key through Llm.ask() (Gemini REST, OpenRouter, or automatic fallback).
 * Every tool call executes through Actions.run() so Sentinel Policy Gate & Privacy Guards
 * always protect sensitive/irreversible actions.
 */
object AgentCore {
    const val MAX_STEPS = 8

    data class AgentStep(
        val step: Int,
        val kind: String,     // "plan", "tool", "verify", "final", "error", "stop"
        val title: String,
        val detail: String = "",
        val ts: Long = System.currentTimeMillis()
    )

    data class AgentRun(
        val id: Long,
        val goal: String,
        var status: String,   // "running", "done", "failed", "stopped"
        var finalAnswer: String = "",
        var provider: String = "",
        val startedAt: Long = System.currentTimeMillis(),
        var endedAt: Long = 0L,
        val trace: ArrayList<AgentStep> = ArrayList()
    )

    sealed class ParsedDecision {
        data class CallTool(val thought: String, val tool: String, val args: JSONObject) : ParsedDecision()
        data class Final(val answer: String) : ParsedDecision()
    }

    @Volatile var current: AgentRun? = null
    @Volatile var listener: (() -> Unit)? = null
    @Volatile private var stopFlag = false
    @Volatile private var worker: Thread? = null

    val running: Boolean get() = worker?.isAlive == true

    private fun storeFile() = File(Store.dir(), "agent_runs.json")

    fun history(): List<AgentRun> {
        val out = ArrayList<AgentRun>()
        try {
            val arr = JSONArray(storeFile().readText())
            for (i in arr.length() - 1 downTo 0) {
                val o = arr.optJSONObject(i) ?: continue
                val trace = ArrayList<AgentStep>()
                val ta = o.optJSONArray("trace")
                if (ta != null) for (k in 0 until ta.length()) {
                    val to = ta.optJSONObject(k) ?: continue
                    trace.add(
                        AgentStep(
                            step = to.optInt("s", k + 1),
                            kind = to.optString("k", "tool"),
                            title = to.optString("t"),
                            detail = to.optString("d"),
                            ts = to.optLong("ts")
                        )
                    )
                }
                out.add(
                    AgentRun(
                        id = o.optLong("id"),
                        goal = o.optString("goal"),
                        status = o.optString("status", "done"),
                        finalAnswer = o.optString("answer"),
                        provider = o.optString("provider"),
                        startedAt = o.optLong("start"),
                        endedAt = o.optLong("end"),
                        trace = trace
                    )
                )
            }
        } catch (_: Throwable) { }
        return out
    }

    @Synchronized private fun saveRun(run: AgentRun) {
        try {
            val old = try { JSONArray(storeFile().readText()) } catch (_: Throwable) { JSONArray() }
            val next = JSONArray()
            for (i in 0 until old.length()) {
                val o = old.optJSONObject(i) ?: continue
                if (o.optLong("id") != run.id) next.put(o)
            }
            val ta = JSONArray()
            synchronized(run.trace) {
                for (s in run.trace.takeLast(30)) {
                    ta.put(JSONObject().put("s", s.step).put("k", s.kind).put("t", s.title.take(160)).put("d", s.detail.take(260)).put("ts", s.ts))
                }
            }
            next.put(
                JSONObject()
                    .put("id", run.id)
                    .put("goal", run.goal.take(400))
                    .put("status", run.status)
                    .put("answer", run.finalAnswer.take(1600))
                    .put("provider", run.provider)
                    .put("start", run.startedAt)
                    .put("end", run.endedAt)
                    .put("trace", ta)
            )
            val trimmed = JSONArray()
            for (i in maxOf(0, next.length() - 25) until next.length()) trimmed.put(next.get(i))
            storeFile().writeText(trimmed.toString())
        } catch (_: Throwable) { }
    }

    fun clearHistory() {
        try { storeFile().delete() } catch (_: Throwable) { }
        notifyUi()
    }

    fun stop() {
        stopFlag = true
        current?.let {
            if (it.status == "running") {
                it.status = "stopped"
                addStep(it, AgentStep(it.trace.size + 1, "stop", "Stopped by user"))
            }
        }
        notifyUi()
    }

    private fun notifyUi() {
        try { listener?.invoke() } catch (_: Throwable) { }
    }

    private fun addStep(run: AgentRun, s: AgentStep) {
        synchronized(run.trace) {
            run.trace.add(s)
            while (run.trace.size > 40) run.trace.removeAt(0)
        }
        notifyUi()
    }

    /** Pure JSON parser for one ReAct decision step. Unit-testable without Android context. */
    fun parseStep(raw: String?): ParsedDecision {
        val cleaned = raw.orEmpty().trim()
        if (cleaned.isEmpty()) return ParsedDecision.Final("Koi jawab nahi mila.")
        var s = cleaned
        if (s.startsWith("```")) {
            s = s.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        }
        val a = s.indexOf('{')
        val b = s.lastIndexOf('}')
        if (a >= 0 && b > a) {
            try {
                val j = JSONObject(s.substring(a, b + 1))
                val type = j.optString("type").trim().lowercase()
                val tool = j.optString("tool").trim().ifEmpty { j.optString("action").trim() }
                if (type == "final" || (tool.isEmpty() && (j.has("answer") || j.has("reply")))) {
                    val ans = j.optString("answer").ifBlank { j.optString("reply") }.ifBlank { j.optString("summary") }
                    if (ans.isNotBlank()) return ParsedDecision.Final(ans.trim())
                }
                if (tool.isNotEmpty() && tool != "done" && tool != "final") {
                    val args = j.optJSONObject("args") ?: JSONObject()
                    val thought = j.optString("thought").trim().take(120)
                    return ParsedDecision.CallTool(thought, tool, args)
                }
                val summary = j.optString("summary").ifBlank { j.optString("answer") }.trim()
                if (summary.isNotEmpty()) return ParsedDecision.Final(summary)
            } catch (_: Throwable) { }
        }
        return ParsedDecision.Final(cleaned.take(1500))
    }

    private fun systemPrompt(): String {
        val user = Store.s("user", "User")
        val lang = Store.s("lang", "Urdu")
        val style = Store.s("style", "Short")
        val facts = if (Store.b("memory", true)) Store.facts().takeLast(25).joinToString("\n") { "- $it" } else ""
        val langRule = if (Store.b("langlock", true)) "Always reply in $lang." else "Reply in $lang by default."
        return """You are ULTRON's Autonomous Agent for $user on Android.
$langRule Style: $style.
Your job: achieve the user's goal step by step using tools, verify every result, and then deliver a clear final answer.

RESPONSE FORMAT (STRICT JSON ONLY, NO MARKDOWN):
To call a tool:
{"type":"tool","thought":"short reason","tool":"<tool_name>","args":{...}}

When finished (or when no tool is needed):
{"type":"final","answer":"concise honest result in $lang"}

AVAILABLE TOOLS:
- device_status {} — battery, Wi-Fi, RAM, volume snapshot
- open_app {name} — open an installed app (YouTube, WhatsApp, Chrome, Settings...)
- web_search {query, site?} — search web/news/youtube/wikipedia in ULTRON Browser
- browser_open {url} — open URL in ULTRON Browser
- browser_read {} — read text from current browser page
- set_alarm {hour, minute, label} — set an alarm (24h hour)
- set_timer {seconds, label} — set a timer
- add_reminder {title, minutes} — add local reminder
- list_reminders {} — show saved reminders
- set_volume {percent, stream: media|ring|alarm} — set volume
- media_control {action: play_pause|next|prev}
- toggle_dnd {on: true|false}
- torch {on: true|false}
- open_settings_panel {panel: wifi|bluetooth|display|sound}
- translate_text {text, target_lang}
- read_clipboard {mode: read|summarize|translate}
- search_contacts {query}
- call_contact {target} — dials/opens call (Sentinel asks approval)
- sms_draft {target, message} — prepares SMS draft (Sentinel asks approval)
- whatsapp_message {phone, text, send: false} — draft WhatsApp message (Sentinel asks approval)
- whatsapp_read {contact}
- add_expense {amount, category, note}
- expense_summary {}
- add_habit {name}
- complete_habit {name}
- habits_summary {}
- list_routines {}
- run_routine {name}
- remember {fact} — save lasting user fact
- recall {query} — search past chats/memory/journal
- note_to_self {text, kind: lesson|decision|idea|user}
- my_notes {query}
- my_projects {}
- read_screen {} — inspect current screen (requires Accessibility)
- click_text {text}
- type_text {text, submit?}
- scroll {direction: up|down}
- create_website {name, html} — single-file responsive site
- run_task {goal} — launch full multi-app background phone-control agent
- task_status {}
- ask_document {name?, question}

RULES:
- Only claim an action succeeded when its TOOL RESULT confirms it.
- If a tool is blocked by Sentinel or returns an error, report it honestly.
- Never enter passwords, OTPs, PINs, or payment details.
- Maximum $MAX_STEPS tool calls. Use direct tools when possible; finish cleanly once done.
- Saved facts:
$facts"""
    }

    /** Starts an autonomous agent run on a background thread. Callback fires on completion. */
    fun start(ctx: Context, goal: String, onDone: ((AgentRun) -> Unit)? = null): String {
        val g = goal.trim()
        if (g.isEmpty()) return "Goal khali hai"
        if (running) return "Ek agent run pehle se chal raha hai — pehle Stop dabao."
        if (!Llm.hasAnyKey()) return "Pehle Settings → AI & Accounts mein Gemini ya OpenRouter API key save karo."
        val app = ctx.applicationContext
        val run = AgentRun(id = System.currentTimeMillis(), goal = g, status = "running", provider = Llm.activeEngineSummary())
        current = run
        stopFlag = false
        addStep(run, AgentStep(1, "plan", "Agent started", "Engine: ${Llm.activeEngineSummary()}"))
        saveRun(run)
        val th = Thread {
            try {
                executeLoop(app, run)
            } catch (e: Throwable) {
                run.status = "failed"
                run.finalAnswer = "Agent error: ${e.message ?: e.javaClass.simpleName}"
                addStep(run, AgentStep(run.trace.size + 1, "error", "Failed", run.finalAnswer))
            } finally {
                run.endedAt = System.currentTimeMillis()
                saveRun(run)
                worker = null
                notifyUi()
                onDone?.invoke(run)
            }
        }
        worker = th
        th.start()
        return "Agent shuru ho gaya: ${g.take(60)}"
    }

    private fun executeLoop(ctx: Context, run: AgentRun) {
        val scratch = ArrayList<String>()
        var lastToolSig = ""
        var repeats = 0

        for (step in 1..MAX_STEPS) {
            if (stopFlag) {
                run.status = "stopped"
                run.finalAnswer = "User ne agent ko rok diya."
                saveRun(run)
                return
            }
            val prompt = buildString {
                append("USER GOAL: ").append(run.goal).append('\n')
                append("STEP: ").append(step).append('/').append(MAX_STEPS).append('\n')
                if (scratch.isNotEmpty()) {
                    append("TOOL HISTORY:\n")
                    scratch.takeLast(8).forEach { append(it).append('\n') }
                } else {
                    append("TOOL HISTORY: (none yet)\n")
                }
                if (repeats >= 2) append("WARNING: Previous tool repeated without change. Choose a different tool or return final.\n")
                append("Return next JSON decision:")
            }
            val raw = Llm.ask(systemPrompt(), listOf("user" to prompt), maxTokens = 1000, json = true)
            if (raw == null) {
                run.status = "failed"
                run.finalAnswer = "API error: ${Llm.lastError}"
                addStep(run, AgentStep(step, "error", "API unavailable", Llm.lastError))
                return
            }
            run.provider = listOf(Llm.lastProvider, Llm.lastModel).filter { it.isNotBlank() }.joinToString(" • ")

            when (val decision = parseStep(raw)) {
                is ParsedDecision.Final -> {
                    run.status = "done"
                    run.finalAnswer = decision.answer
                    addStep(run, AgentStep(step, "final", "Done", decision.answer.take(200)))
                    Memory.journal("agent", "done: ${run.goal.take(60)} -> ${decision.answer.take(120)}")
                    return
                }
                is ParsedDecision.CallTool -> {
                    val sig = "${decision.tool}:${decision.args}"
                    repeats = if (sig == lastToolSig) repeats + 1 else 0
                    lastToolSig = sig
                    if (repeats >= 3) {
                        run.status = "done"
                        run.finalAnswer = "Ek hi tool bar bar chal raha tha, is liye agent ne yahin ruk kar report di:\n" +
                            (scratch.lastOrNull() ?: decision.tool)
                        addStep(run, AgentStep(step, "verify", "Stopped repeat loop", decision.tool))
                        return
                    }
                    addStep(
                        run,
                        AgentStep(
                            step = step,
                            kind = "tool",
                            title = decision.tool,
                            detail = decision.thought.ifBlank { decision.args.toString().take(120) }
                        )
                    )
                    val result = runToolBlocking(ctx, decision.tool, decision.args)
                    val shortRes = result.replace("\n", " • ").trim().take(280)
                    val verifiedOk = !shortRes.startsWith("error", true) &&
                        !shortRes.startsWith("NAHI hua", true) &&
                        !shortRes.contains("block kar diya", true) &&
                        !shortRes.contains("Sentinel", true)
                    addStep(
                        run,
                        AgentStep(
                            step = step,
                            kind = "verify",
                            title = if (verifiedOk) "Verified: ${decision.tool}" else "Blocked/Warning: ${decision.tool}",
                            detail = shortRes
                        )
                    )
                    scratch.add("$step. ${decision.tool}(${decision.args}) => ${result.take(450)}")
                    saveRun(run)
                }
            }
        }
        // Final synthesis if max tool steps hit
        val wrapRaw = Llm.ask(
            systemPrompt(),
            listOf("user" to "GOAL: ${run.goal}\nTOOL HISTORY:\n${scratch.joinToString("\n")}\nReturn {\"type\":\"final\",\"answer\":\"...\"} summarizing what was actually completed."),
            maxTokens = 600,
            json = true
        )
        val finalAnswer = when (val d = parseStep(wrapRaw)) {
            is ParsedDecision.Final -> d.answer
            else -> "Completed $MAX_STEPS steps:\n" + scratch.takeLast(3).joinToString("\n")
        }
        run.status = "done"
        run.finalAnswer = finalAnswer
        addStep(run, AgentStep(MAX_STEPS, "final", "Summary ready", finalAnswer.take(200)))
    }

    private fun runToolBlocking(ctx: Context, name: String, args: JSONObject): String {
        val latch = CountDownLatch(1)
        val out = arrayOf("")
        try {
            Actions.run(ctx, name, args) { res ->
                out[0] = res
                latch.countDown()
            }
        } catch (e: Throwable) {
            return "error: ${e.message ?: e.javaClass.simpleName}"
        }
        if (!latch.await(90, TimeUnit.SECONDS)) return "error: tool timeout (${name})"
        return out[0]
    }
}
