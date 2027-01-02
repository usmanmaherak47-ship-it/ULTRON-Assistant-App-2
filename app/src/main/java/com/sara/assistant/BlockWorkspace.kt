package com.sara.assistant

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.Toast

/**
 * Batch 1 Module — Workspace Block.
 * Contains real working tools: Documents, In-App Browser, Website/Coding Studio,
 * Termux Terminal, Photos & Media Gallery, and live Setup Checklist.
 */
object BlockWorkspace {

    fun build(
        ctx: Context,
        onBack: () -> Unit,
        onNavigate: (String) -> Unit,
        onOpenBrowserHome: () -> Unit
    ): View {
        val docsCount = try { Docs.list(ctx).size } catch (_: Throwable) { 0 }
        val termuxOk = try { Termux.permitted(ctx) } catch (_: Throwable) { false }
        val sitesCount = try { Sites.list(ctx).size } catch (_: Throwable) { 0 }
        val setupScore = listOf(
            Llm.hasAnyKey(),
            SaraAccessibilityService.inst != null,
            ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED,
            termuxOk
        ).count { it }

        val items = listOf(
            SidebarHub.BlockItem(
                icon = "book",
                title = "Documents",
                sub = if (docsCount == 0) "Add PDF, TXT, CSV or photo for Q&A" else "$docsCount saved document(s) ready",
                badge = if (docsCount > 0) "$docsCount" else null,
                dotColor = if (docsCount > 0) SettingsObsidian.DOT_ACTIVE else SettingsObsidian.DOT_IDLE,
                onClick = { onNavigate("docs") }
            ),
            SidebarHub.BlockItem(
                icon = "globe",
                title = "Browser",
                sub = "Open ULTRON in-app agent browser on Dashboard",
                dotColor = SettingsObsidian.DOT_ACTIVE,
                onClick = onOpenBrowserHome
            ),
            SidebarHub.BlockItem(
                icon = "sparkle",
                title = "Website / Coding",
                sub = if (sitesCount == 0) "Code Studio — build websites & apps" else "$sitesCount project(s) in Code Studio",
                badge = if (sitesCount > 0) "$sitesCount" else null,
                dotColor = SettingsObsidian.DOT_ACTIVE,
                onClick = { onNavigate("sites") }
            ),
            SidebarHub.BlockItem(
                icon = "sliders",
                title = "Terminal (Termux)",
                sub = if (termuxOk) "Connected • Run safe commands" else "Tap to connect Termux permission",
                badge = if (termuxOk) "ON" else "OFF",
                onClick = { onNavigate("termux") }
            ),
            SidebarHub.BlockItem(
                icon = "search",
                title = "SK App Inspector",
                sub = "Inspect installed apps, SDK versions, permissions & APK Lab",
                dotColor = SettingsObsidian.DOT_ACTIVE,
                onClick = { onNavigate("appinspector") }
            ),
            SidebarHub.BlockItem(
                icon = "brain",
                title = "AI Playground & Agents",
                sub = "Custom specialist agents & direct prompt sandbox",
                dotColor = SettingsObsidian.DOT_ACTIVE,
                onClick = { onNavigate("playground") }
            ),
            SidebarHub.BlockItem(
                icon = "bolt",
                title = "Prompt Studio & Plugins",
                sub = "Templates & live plugins for AIRA",
                dotColor = SettingsObsidian.DOT_ACTIVE,
                onClick = { onNavigate("promptstudio") }
            ),
            SidebarHub.BlockItem(
                icon = "camera",
                title = "Photos & Media",
                sub = "Open device gallery or scan photo text (OCR)",
                dotColor = SettingsObsidian.DOT_ACTIVE,
                onClick = { showPhotosDialog(ctx, onNavigate) }
            ),
            SidebarHub.BlockItem(
                icon = "play",
                title = "Setup Videos & Guides",
                sub = "$setupScore/4 services connected • Video & step-by-step walkthroughs",
                badge = if (setupScore == 4) "OK" else "$setupScore/4",
                onClick = { onNavigate("setupguides") }
            )
        )

        return SidebarHub.build(
            ctx = ctx,
            title = "Workspace",
            subtitle = "Documents, Browser, Coding, App Inspector & Setup Guides",
            items = items,
            onBack = onBack
        )
    }

    private fun showPhotosDialog(ctx: Context, onNavigate: (String) -> Unit) {
        val opts = arrayOf(
            "Open Device Photos / Gallery",
            "OCR & Clipboard Scanner",
            "Add Photo to Documents Q&A"
        )
        AlertDialog.Builder(ctx)
            .setTitle("Photos & Media")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> {
                        try {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                type = "image/*"
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            ctx.startActivity(intent)
                        } catch (_: Throwable) {
                            Toast.makeText(ctx, "Gallery app nahi mili", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> onNavigate("ocr")
                    2 -> onNavigate("docs")
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
