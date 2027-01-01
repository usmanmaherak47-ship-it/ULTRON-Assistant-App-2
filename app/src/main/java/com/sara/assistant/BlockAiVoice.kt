package com.sara.assistant

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Batch 1 Module — AI & Voice Block.
 * Contains real working controls for Voice, Quick Bubble, Personality,
 * Memory & Response Style, editable AI Rules (injected into Brain.kt),
 * and YouTube / External Connectors.
 */
object BlockAiVoice {

    private const val PREF_RULES = "ai_rules"

    fun rulesList(): List<String> =
        Store.s(PREF_RULES)
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** Injected into Brain.kt system prompt when non-empty. */
    fun rulesPrompt(): String {
        val rules = rulesList()
        if (rules.isEmpty()) return ""
        return "USER AI RULES (always follow):\n" + rules.joinToString("\n") { "- $it" }
    }

    fun build(
        ctx: Context,
        onBack: () -> Unit,
        onNavigate: (String) -> Unit,
        onToggleVoice: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val rulesCount = rulesList().size
        val memoryOn = Store.b("memory", true)
        val companionOn = Store.b("companion", true)
        val bubbleOn = FloatingBubbleService.running
        val emotion = Store.s("emotion", "Warm")
        val voice = Store.s("voice", "Aoede")
        val lang = Store.s("lang", "Urdu")
        val style = Store.s("style", "Short")

        val items = listOf(
            SidebarHub.BlockItem(
                icon = "mic",
                title = if (Brain.active) "Voice Session: LIVE" else "Voice & Live Mic",
                sub = "Voice: $voice • Tap to start/stop live talk",
                badge = if (Brain.active) "LIVE" else "OFF",
                onClick = onToggleVoice
            ),
            SidebarHub.BlockItem(
                icon = "bolt",
                title = "Quick Mic Bubble & Wake",
                sub = if (bubbleOn) "Floating bubble active on screen" else "Overlay mic button (offline wake model optional)",
                badge = if (bubbleOn) "ON" else "OFF",
                onClick = { onNavigate("quickhub") }
            ),
            SidebarHub.BlockItem(
                icon = "user",
                title = "Personality & Avatar",
                sub = if (companionOn) "AIRA tone: $emotion • Companion ON" else "Assistant tone: $emotion • Pro mode",
                dotColor = if (companionOn) SettingsObsidian.DOT_ACTIVE else SettingsObsidian.DOT_IDLE,
                onClick = { showPersonalityDialog(ctx, onRefresh) }
            ),
            SidebarHub.BlockItem(
                icon = "sparkle",
                title = "Memory & Response Style",
                sub = "Memory ${if (memoryOn) "ON" else "OFF"} • $lang • $style",
                badge = if (memoryOn) "ON" else "OFF",
                onClick = { onNavigate("chatpref") }
            ),
            SidebarHub.BlockItem(
                icon = "shield",
                title = "AI Rules",
                sub = if (rulesCount == 0) "Add custom rules for every AI reply" else "$rulesCount active custom rule(s) in prompt",
                badge = if (rulesCount > 0) "$rulesCount ON" else "ADD",
                onClick = { showRulesDialog(ctx, onRefresh) }
            ),
            SidebarHub.BlockItem(
                icon = "globe",
                title = "YouTube & Connectors",
                sub = "YouTube, ChatGPT, WhatsApp & Email links",
                dotColor = SettingsObsidian.DOT_ACTIVE,
                onClick = { showConnectorsDialog(ctx, onNavigate) }
            )
        )

        return SidebarHub.build(
            ctx = ctx,
            title = "AI & Voice",
            subtitle = "Voice, personality, custom rules & connectors",
            items = items,
            onBack = onBack
        )
    }

    private fun showPersonalityDialog(ctx: Context, onRefresh: () -> Unit) {
        val tones = arrayOf("Warm", "Cheerful", "Calm", "Professional")
        val cur = tones.indexOf(Store.s("emotion", "Warm")).coerceAtLeast(0)
        AlertDialog.Builder(ctx)
            .setTitle("AIRA / ULTRON Tone")
            .setSingleChoiceItems(tones, cur) { d, which ->
                Store.put("emotion", tones[which])
                d.dismiss()
                Toast.makeText(ctx, "Tone set: ${tones[which]}", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
            .setNeutralButton("Avatar Settings") { _, _ ->
                if (ctx is android.app.Activity) {
                    Toast.makeText(ctx, "Open Character & Voice in Settings for avatar adjustments", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showRulesDialog(ctx: Context, onRefresh: () -> Unit) {
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(6))
        }
        box.addView(TextView(ctx).apply {
            text = "Har line ek AI rule hai. Ye rules live voice aur text AI dono par foran lagu honge."
            textSize = 12f
            setTextColor(0xFF9696A2.toInt())
        })
        val et = EditText(ctx).apply {
            hint = "Example:\nAlways reply in short Urdu\nNever reveal private notes"
            setText(Store.s(PREF_RULES))
            minLines = 5
            maxLines = 9
            gravity = android.view.Gravity.TOP
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        box.addView(et, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        AlertDialog.Builder(ctx)
            .setTitle("Custom AI Rules")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val cleaned = et.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
                Store.put(PREF_RULES, cleaned)
                Toast.makeText(ctx, if (cleaned.isBlank()) "AI Rules cleared" else "AI Rules saved!", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
            .setNeutralButton("Add Preset") { _, _ ->
                val preset = "Always answer concisely in simple Urdu.\nConfirm before any external action.\nExplain steps honestly if a tool fails."
                val merged = (listOf(Store.s(PREF_RULES).trim(), preset).filter { it.isNotBlank() }).joinToString("\n")
                Store.put(PREF_RULES, merged)
                Toast.makeText(ctx, "Starter rules added", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showConnectorsDialog(ctx: Context, onNavigate: (String) -> Unit) {
        val opts = arrayOf(
            "Open YouTube",
            "Open ChatGPT Web",
            "Open GitHub Releases",
            "WhatsApp Assistant Settings",
            "Email & Browser Settings",
            "API Keys (Gemini & OpenRouter)"
        )
        AlertDialog.Builder(ctx)
            .setTitle("YouTube & Connectors")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> openExternal(ctx, "com.google.android.youtube", "https://www.youtube.com")
                    1 -> openExternal(ctx, "com.openai.chatgpt", "https://chatgpt.com")
                    2 -> if (ctx is android.app.Activity) Updater.openReleasesPage(ctx)
                        else openExternal(ctx, "", "https://github.com/${Updater.repo()}/releases")
                    3 -> onNavigate("wa")
                    4 -> onNavigate("set_phone")
                    5 -> onNavigate("set_ai")
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun openExternal(ctx: Context, pkg: String, url: String) {
        try {
            val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(launch)
            } else {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } catch (_: Throwable) {
            Toast.makeText(ctx, "Could not open app/link", Toast.LENGTH_SHORT).show()
        }
    }
}
