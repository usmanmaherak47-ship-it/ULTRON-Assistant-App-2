package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import java.io.File

/**
 * Clean Frost-White System Screens matching the user's reference mockups:
 * 1. Diagnostics (`diag` — Device section & bottom-left robot card!)
 * 2. My Profile (`profile` — Top-right profile icon!)
 */
object CosmicSystemScreens {

    private fun dp(ctx: Context, v: Int) = CosmicDeviceUi.dp(ctx, v)
    private fun tv(ctx: Context, txt: String, sp: Float, col: Int, bold: Boolean = false) =
        CosmicDeviceUi.tv(ctx, txt, sp, col, bold)

    private fun numCircle(ctx: Context, n: Int): TextView = tv(ctx, n.toString(), 11.5f, 0xFF1A6BFF.toInt(), true).apply {
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFFE7F1FF.toInt())
            setStroke(dp(ctx, 1), 0xFFBBD6FC.toInt())
        }
    }

    // ─── 1. DIAGNOSTICS (DEVICE SECTION & ROBOT CARD) ────────────────────────

    fun buildDiagnostics(
        act: Activity,
        hasMic: Boolean,
        listenerOn: Boolean,
        onAskPerms: () -> Unit,
        onTestAllApis: () -> Unit,
        onTestGeminiLive: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 10))
        }

        val accOn = SaraAccessibilityService.inst != null
        val crashText = try { CrashLog.read(act).orEmpty() } catch (_: Throwable) { "" }
        val hasCrash = crashText.isNotBlank()
        val lastExit = try { CrashLog.lastSummary(act).ifBlank { "Clean shutdown" } } catch (_: Throwable) { "Clean shutdown" }
        val batPct = CosmicShell.readBatteryPct(act)
        val hasApis = Llm.hasAnyKey()

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "DIAGNOSTICS", "shield"))
        col.addView(tv(act, "Diagnostics", 26f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "7 functions  •  system health and live checks", 11f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 8))
        })

        data class DiagRow(
            val icon: String,
            val title: String,
            val sub: String,
            val badge: String,
            val fill: Int,
            val stroke: Int,
            val txtCol: Int,
            val onClick: () -> Unit
        )

        val okBg = 0xFFDCF7E9.toInt()
        val okSt = 0xFF9EE0BC.toInt()
        val okTx = 0xFF147E44.toInt()
        val warnBg = 0xFFFFF2DC.toInt()
        val warnSt = 0xFFF7D59C.toInt()
        val warnTx = 0xFFB86B09.toInt()
        val blueBg = 0xFFE6F0FF.toInt()
        val blueSt = 0xFFBBD6FC.toInt()
        val blueTx = 0xFF1A6BFF.toInt()

        val items = listOf(
            DiagRow(
                "shield", "Diagnostics", "Full system health scan & copy logs",
                if (!hasCrash && hasApis) "✓ Healthy" else "Review",
                if (!hasCrash && hasApis) okBg else warnBg,
                if (!hasCrash && hasApis) okSt else warnSt,
                if (!hasCrash && hasApis) okTx else warnTx
            ) {
                val all = Brain.diag() + "\n" + crashText.ifBlank { "No crash report" }
                (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("ULTRON diagnostics", all))
                Toast.makeText(act, "Diagnostics & logs copied to clipboard", Toast.LENGTH_SHORT).show()
            },
            DiagRow(
                "mic", "Microphone", "Mic access, level & voice readiness",
                if (hasMic) "✓ ON" else "Grant",
                if (hasMic) okBg else warnBg,
                if (hasMic) okSt else warnSt,
                if (hasMic) okTx else warnTx
            ) { onAskPerms() },
            DiagRow(
                "access", "Accessibility", "Control gestures, focus & screen automation",
                if (accOn) "✓ Enabled" else "Open",
                if (accOn) okBg else warnBg,
                if (accOn) okSt else warnSt,
                if (accOn) okTx else warnTx
            ) {
                try { act.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Throwable) { }
            },
            DiagRow(
                "bell", "Notification", "Alerts, push & message access",
                if (listenerOn) "✓ ON" else "Enable",
                if (listenerOn) okBg else warnBg,
                if (listenerOn) okSt else warnSt,
                if (listenerOn) okTx else warnTx
            ) {
                try { act.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Throwable) { }
            },
            DiagRow(
                "code", "Test APIs", "Gemini REST, OpenRouter & Agent check",
                if (hasApis) "Run Test" else "Setup",
                blueBg, blueSt, blueTx
            ) { onTestAllApis() },
            DiagRow(
                "sparkle", "Gemini Live", "Live AI voice & streaming model test",
                "Test Live",
                blueBg, blueSt, blueTx
            ) { onTestGeminiLive() },
            DiagRow(
                "info", "Crash Report", if (hasCrash) "Saved crash report found — tap to view/clear" else "No crash reports found",
                if (hasCrash) "⚠ 1 Found" else "✓ Clean",
                if (hasCrash) warnBg else okBg,
                if (hasCrash) warnSt else okSt,
                if (hasCrash) warnTx else okTx
            ) {
                AlertDialog.Builder(act)
                    .setTitle("ULTRON Crash Report")
                    .setMessage(crashText.ifBlank { "No saved crash report." }.take(4000))
                    .setPositiveButton("OK", null)
                    .apply {
                        if (hasCrash) {
                            setNegativeButton("Clear") { _, _ ->
                                CrashLog.clear(act)
                                Toast.makeText(act, "Crash report cleared", Toast.LENGTH_SHORT).show()
                                onRefresh()
                            }
                        }
                    }
                    .show()
            }
        )

        items.forEachIndexed { idx, rowSpec ->
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(act, 48)
                background = CosmicTheme.whiteCard(act, 13, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 10), dp(act, 5), dp(act, 10), dp(act, 5))
                elevation = dp(act, 1).toFloat()
                isClickable = true
                isFocusable = true
                contentDescription = rowSpec.title
                cosmicPress()
                setOnClickListener { rowSpec.onClick() }
            }
            row.addView(numCircle(act, idx + 1), LinearLayout.LayoutParams(dp(act, 25), dp(act, 25)).apply { marginEnd = dp(act, 8) })
            row.addView(CosmicDeviceUi.iconTile(act, rowSpec.icon, 0xFFEAF3FF.toInt(), 0xFF1A6BFF.toInt(), 28), LinearLayout.LayoutParams(dp(act, 28), dp(act, 28)).apply { marginEnd = dp(act, 8) })
            row.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, rowSpec.title, 12.2f, CosmicTheme.INK_DARK, true))
                addView(tv(act, rowSpec.sub, 9.8f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(
                CosmicDeviceUi.badgePill(act, rowSpec.badge, rowSpec.fill, rowSpec.stroke, rowSpec.txtCol),
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 5) }
            )
            row.addView(IconView(act, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 13), dp(act, 13)))
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 4) })
        }

        // Bottom 2 side-by-side summary cards: Last Exit | Battery
        val foot = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(act, 4), 0, 0) }
        val exitCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 9), dp(act, 10), dp(act, 9))
            elevation = dp(act, 2).toFloat()
            addView(CosmicDeviceUi.iconTile(act, "clock", 0xFFE6F0FF.toInt(), 0xFF1A6BFF.toInt(), 32), LinearLayout.LayoutParams(dp(act, 32), dp(act, 32)).apply { marginEnd = dp(act, 8) })
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, "Last Exit", 12f, CosmicTheme.INK_DARK, true))
                addView(tv(act, lastExit.take(44), 9.8f, CosmicTheme.INK_MUTED))
                addView(tv(act, "${Build.MODEL.ifBlank { "Android" }} • API ${Build.VERSION.SDK_INT}", 9f, 0xFF147E44.toInt(), true))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val batCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 9), dp(act, 10), dp(act, 9))
            elevation = dp(act, 2).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener {
                try { act.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Throwable) { }
            }
            addView(CosmicDeviceUi.iconTile(act, "bolt", 0xFFDCF7E9.toInt(), 0xFF147E44.toInt(), 32), LinearLayout.LayoutParams(dp(act, 32), dp(act, 32)).apply { marginEnd = dp(act, 8) })
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, "Battery  $batPct%", 13f, CosmicTheme.INK_DARK, true))
                addView(ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = batPct
                    progressTintList = ColorStateList.valueOf(if (batPct <= 20) 0xFFEA580C.toInt() else 0xFF22C55E.toInt())
                    progressBackgroundTintList = ColorStateList.valueOf(0xFFE3ECFA.toInt())
                }, LinearLayout.LayoutParams(-1, dp(act, 6)).apply { topMargin = dp(act, 3); bottomMargin = dp(act, 3) })
                addView(tv(act, "Tap for unrestricted battery", 9f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        foot.addView(exitCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 5) })
        foot.addView(batCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(act, 5) })
        col.addView(foot)

        scroll.addView(col)
        return scroll
    }

    // ─── 2. MY PROFILE (TOP-RIGHT PROFILE ICON) ──────────────────────────────

    fun buildProfile(
        act: Activity,
        assistantName: String,
        versionName: String,
        onEditProfile: () -> Unit,
        onNavigate: (String) -> Unit,
        onResetApp: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 10))
        }

        val userDisplay = Store.s("user").ifBlank { "Member" }
        val accountId = Store.s("id").ifBlank { "#ULTRON" }
        val since = Store.s("since").ifBlank { "Active" }
        val lang = Store.s("lang", "Urdu").ifBlank { "Urdu" }
        val persona = Store.s("persona", "Professional").ifBlank { "Professional" }

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "MY PROFILE", "user"))

        // Hero Profile Card
        val heroCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 16, 0xFFD0E2FC.toInt(), 0xFFFFFFFF.toInt())
            setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12))
            elevation = dp(act, 2).toFloat()
        }
        heroCard.addView(ImageView(act).apply {
            setImageResource(R.drawable.face)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(act, 2), 0xFF42A8FF.toInt()) }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }, LinearLayout.LayoutParams(dp(act, 64), dp(act, 64)).apply { marginEnd = dp(act, 12) })
        heroCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(act, "$assistantName  •  $userDisplay", 20f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "Your AI Companion  •  $accountId  •  v$versionName", 11f, CosmicTheme.INK_MUTED))
            addView(
                CosmicDeviceUi.badgePill(act, "● Active • $persona", 0xFFDCF7E9.toInt(), 0xFF9EE0BC.toInt(), 0xFF147E44.toInt()),
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(act, 5) }
            )
        }, LinearLayout.LayoutParams(0, -2, 1f))
        heroCard.addView(CosmicDeviceUi.primaryBlueButton(act, "gear", "Edit Profile") { onEditProfile() })
        col.addView(heroCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Info Grid Card
        val infoCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10))
        }
        fun infoRow(l1: String, v1: String, l2: String, v2: String) {
            val r = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(act, 4), 0, dp(act, 4)) }
            r.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, l1, 9.5f, CosmicTheme.INK_MUTED, true))
                addView(tv(act, v1, 12.5f, CosmicTheme.INK_DARK, true))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, l2, 9.5f, CosmicTheme.INK_MUTED, true))
                addView(tv(act, v2, 12.5f, CosmicTheme.INK_DARK, true))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            infoCard.addView(r)
        }
        infoRow("ACCOUNT ID", accountId, "AI PERSONALITY", persona)
        infoRow("MEMBER SINCE", since, "LANGUAGE", lang)
        infoRow("LEARNED HABITS", "${LearningMemory.totalLearnedCount()} items", "VERSION", "v$versionName")
        col.addView(infoCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Quick Action Cards
        val actions = listOf(
            Triple("sparkle", "Personalization", "personal"),
            Triple("wave", "Character & Voice", "set_char"),
            Triple("brain", "Learning Memory", "learning_memory"),
            Triple("shield", "Privacy & Security", "set_priv"),
            Triple("gear", "Account & Settings", "settings")
        )
        for ((ic, title, dest) in actions) {
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(act, 48)
                background = CosmicTheme.whiteCard(act, 13, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6))
                isClickable = true
                isFocusable = true
                cosmicPress()
                setOnClickListener { onNavigate(dest) }
            }
            row.addView(CosmicDeviceUi.iconTile(act, ic, 0xFFEAF3FF.toInt(), 0xFF1A6BFF.toInt(), 30), LinearLayout.LayoutParams(dp(act, 30), dp(act, 30)).apply { marginEnd = dp(act, 9) })
            row.addView(tv(act, title, 12.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(IconView(act, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)))
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 5) })
        }

        // Reset App button
        col.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(act, 48)
            background = CosmicTheme.pillChip(act, 0xFFFFF1F2.toInt(), 0xFFF7C9CE.toInt(), 14)
            isClickable = true
            isFocusable = true
            cosmicPress()
            addView(IconView(act, "power", 0xFFC52838.toInt()), LinearLayout.LayoutParams(dp(act, 16), dp(act, 16)).apply { marginEnd = dp(act, 7) })
            addView(tv(act, "Reset App (Clear Local Data)", 12f, 0xFFC52838.toInt(), true))
            setOnClickListener { onResetApp() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 4) })

        scroll.addView(col)
        return scroll
    }

    /** Clean Frost-White wrapper around any remaining legacy secondary view so zero dark screens appear. */
    fun wrapLegacyInFrost(act: Activity, title: String, content: View, onBack: () -> Unit): View {
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 6))
        }
        col.addView(CosmicSettingsCenter.settingsPillDivider(act, title.uppercase().ifBlank { "ULTRON" }, "grid", onBack))
        val surface = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 16, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 8), dp(act, 8), dp(act, 8), dp(act, 8))
            elevation = dp(act, 1).toFloat()
            addView(content, LinearLayout.LayoutParams(-1, -1))
        }
        col.addView(surface, LinearLayout.LayoutParams(-1, 0, 1f))
        return col
    }
}
