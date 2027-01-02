package com.sara.assistant

import android.app.AlertDialog
import android.content.Context
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.connectors.ConnectionStatus
import com.sara.assistant.connectors.ConnectorManager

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
    fun rulesPrompt(): String = AiVoiceStore.activeRulesPrompt(rulesList())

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
        val wakeOn = WakeWordEngine.isEnabled()
        val bubbleShape = FloatingBubbleService.shape().replaceFirstChar { it.uppercase() }
        val agentsCount = try { ProStudioStore.loadAgents().size } catch (_: Throwable) { 3 }
        val pluginsOn = try { ProStudioStore.loadPlugins().count { it.enabled } } catch (_: Throwable) { 2 }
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
                title = "Pill/Orb Bubble & Wake Word",
                sub = "$bubbleShape • Wake: ${if (wakeOn) "\"${WakeWordEngine.wakePhrase()}\"" else "OFF"} • Bubble ${if (bubbleOn) "ON" else "OFF"}",
                badge = if (bubbleOn || wakeOn) "ON" else "SETUP",
                onClick = { onNavigate("quickhub") }
            ),
            SidebarHub.BlockItem(
                icon = "brain",
                title = "AI Playground & Agents",
                sub = "Build custom AI agents & test prompts • $agentsCount profiles",
                badge = "$agentsCount",
                dotColor = SettingsObsidian.DOT_ACTIVE,
                onClick = { onNavigate("playground") }
            ),
            SidebarHub.BlockItem(
                icon = "sparkle",
                title = "Prompt Studio & Plugins",
                sub = "$pluginsOn active plugin(s) • Reusable templates",
                badge = "$pluginsOn ON",
                dotColor = SettingsObsidian.DOT_ACTIVE,
                onClick = { onNavigate("promptstudio") }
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
                sub = run {
                    val all = try { ConnectorManager.allStatuses() } catch (_: Throwable) { emptyList() }
                    val ok = all.count { it.status == ConnectionStatus.CONNECTED }
                    "Free Studio Web Portals • $ok/${all.size} active"
                },
                dotColor = SettingsObsidian.DOT_ACTIVE,
                onClick = { onNavigate("connections") }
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
}
