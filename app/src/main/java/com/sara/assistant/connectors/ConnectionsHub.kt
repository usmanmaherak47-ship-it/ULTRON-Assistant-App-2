package com.sara.assistant.connectors

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.SettingsObsidian
import com.sara.assistant.Store
import com.sara.assistant.cloud.CloudAuthManager
import com.sara.assistant.cloud.CloudBackendConfig
import com.sara.assistant.research.AiraResearchEngine
import com.sara.assistant.research.ResearchDepth
import com.sara.assistant.security.SecureVault
import com.sara.assistant.workstation.WorkstationManager

/**
 * Single Unified Connections & Connectors Hub for ULTRON / AIRA Brain 2.0.
 * Manages Google, Gmail/Drive/Calendar, YouTube, Facebook Pages, Instagram, TikTok,
 * Local/Remote Workstation, and Google Search Grounding in ONE obsidian-crimson screen.
 */
object ConnectionsHub {

    fun build(
        ctx: Context,
        onRefresh: () -> Unit,
        onOpenAiSettings: () -> Unit,
        onOpenCloudBackend: () -> Unit = {}
    ): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

        fun badgeColor(st: ConnectionStatus): Int = when (st) {
            ConnectionStatus.CONNECTED -> 0xFF1F4D2E.toInt()
            ConnectionStatus.APP_REVIEW_REQUIRED -> 0xFF92400E.toInt()
            ConnectionStatus.AUTHORIZATION_REQUIRED, ConnectionStatus.PERMISSION_REQUIRED -> 0xFF78350F.toInt()
            ConnectionStatus.TOKEN_EXPIRED -> 0xFF7F1D1D.toInt()
            else -> 0xFF2D2D36.toInt()
        }

        val root = ScrollView(ctx).apply { isFillViewport = true }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(24))
        }
        root.addView(col)

        fun card(title: String, status: ConnectionStatus, subtitle: String, actions: List<Pair<String, () -> Unit>>) {
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = SettingsObsidian.cardBg(radiusPx = dp(16).toFloat())
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            val top = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(ctx).apply {
                text = title
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(SettingsObsidian.TEXT_PRIMARY)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(TextView(ctx).apply {
                text = status.label.replace("_", " ")
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(badgeColor(status))
                    setStroke(dp(1), SettingsObsidian.CARD_STROKE)
                }
                setPadding(dp(8), dp(3), dp(8), dp(3))
            })
            box.addView(top, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
            box.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(SettingsObsidian.TEXT_MUTED)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

            val btnRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
            }
            for ((label, fn) in actions) {
                val btn = TextView(ctx).apply {
                    text = label
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    setPadding(dp(14), dp(6), dp(14), dp(6))
                    background = SettingsObsidian.cardBg(0xFF1D1D24.toInt(), SettingsObsidian.PILL_STROKE, dp(12).toFloat())
                    setOnClickListener { fn() }
                }
                btnRow.addView(btn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }
            box.addView(btnRow)
            col.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        fun promptConfig(title: String, hint1: String, val1: String, hint2: String? = null, secret2: Boolean = false, onSave: (String, String) -> Unit) {
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(6))
            }
            val e1 = EditText(ctx).apply { hint = hint1; setText(val1) }
            box.addView(e1)
            val e2 = if (hint2 != null) EditText(ctx).apply {
                hint = hint2
                if (secret2) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }.also { box.addView(it) } else null
            AlertDialog.Builder(ctx)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("Save") { _, _ -> onSave(e1.text.toString().trim(), e2?.text?.toString()?.trim().orEmpty()); onRefresh() }
                .setNegativeButton("Cancel", null)
                .show()
        }

        fun runAsyncTest(title: String, work: () -> String) {
            toast("Testing $title…")
            Thread {
                val msg = try { work() } catch (e: Throwable) { "Error: ${e.message}" }
                (ctx as? android.app.Activity)?.runOnUiThread {
                    AlertDialog.Builder(ctx).setTitle(title).setMessage(msg).setPositiveButton("Close", null).show()
                    onRefresh()
                }
            }.start()
        }

        // Intro Header
        col.addView(TextView(ctx).apply {
            text = "All Connectors in One Place • Encrypted with Android Keystore\nNever enter passwords or OTP codes into chat. Connections only turn CONNECTED after live verification."
            textSize = 11.5f
            setTextColor(SettingsObsidian.TEXT_MUTED)
            setPadding(dp(4), dp(2), dp(4), dp(10))
        })

        val statuses = ConnectorManager.allStatuses().associateBy { it.provider }

        // 0. AIRA CLOUD BACKEND (Optional Google Cloud Run)
        val cloudStatusEnum = when (CloudBackendConfig.statusLabel()) {
            "CONNECTED" -> ConnectionStatus.CONNECTED
            "AUTHORIZATION_REQUIRED" -> ConnectionStatus.AUTHORIZATION_REQUIRED
            else -> ConnectionStatus.NOT_CONFIGURED
        }
        card(
            "AIRA Cloud Backend (Google Cloud Run)",
            cloudStatusEnum,
            "Status: ${CloudAuthManager.summaryLine()} • Optional server-side OAuth, KMS vault & Cloud Tasks (OFF by default).",
            listOf(
                "Configure Cloud" to { onOpenCloudBackend() }
            )
        )

        // 1. GOOGLE (Identity, Gmail, Drive, Calendar)
        val gSt = statuses[ConnectorProvider.GOOGLE]!!
        card(
            "Google Account (Gmail • Drive • Calendar)",
            gSt.status,
            gSt.note.ifBlank { "Incremental OAuth PKCE • No client secret embedded" },
            listOf(
                "Configure" to {
                    promptConfig("Google OAuth Client ID", "OAuth 2.0 Android/Web Client ID", GoogleOAuthManager.clientId(), "Redirect URI (optional)", false) { cid, redir ->
                        Store.put("google_oauth_client_id", cid)
                        if (redir.isNotBlank()) Store.put("google_oauth_redirect_uri", redir)
                        toast("Google OAuth config saved")
                    }
                },
                "Connect" to {
                    val url = GoogleOAuthManager.buildAuthUrl(listOf(GoogleScopes.IDENTITY, GoogleScopes.DRIVE_READ, GoogleScopes.CALENDAR_READ, GoogleScopes.YOUTUBE_READ, GoogleScopes.YOUTUBE_ANALYTICS))
                    if (url == null) toast("Configure Google Client ID first")
                    else try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Throwable) { toast("Cannot open browser: ${e.message}") }
                },
                "Test" to { runAsyncTest("Google Connection") { ConnectorManager.googleApi.accountInfo().message } },
                "Disconnect" to { GoogleOAuthManager.disconnect(); toast("Google disconnected"); onRefresh() }
            )
        )

        // 2. YOUTUBE (Data API v3 + Analytics)
        val ytSt = statuses[ConnectorProvider.YOUTUBE]!!
        card(
            "YouTube (Data API v3 & Analytics)",
            ytSt.status,
            ytSt.note,
            listOf(
                "Channel Test" to { runAsyncTest("YouTube Channel") { ConnectorManager.youtube.channelInfo().message } },
                "Videos" to { runAsyncTest("YouTube Videos") { ConnectorManager.youtube.listVideos().let { "${it.message}\n${it.data.take(400)}" } } },
                "Permissions" to {
                    AlertDialog.Builder(ctx).setTitle("YouTube Scopes")
                        .setMessage("Required: youtube.readonly, youtube.upload (for uploads), yt-analytics.readonly.\nNote: Analytics has 48–72h processing delay.")
                        .setPositiveButton("Close", null).show()
                }
            )
        )

        // 3. FACEBOOK PAGES
        val fbSt = statuses[ConnectorProvider.FACEBOOK]!!
        card(
            "Facebook Pages (Meta Graph v21.0)",
            fbSt.status,
            fbSt.note,
            listOf(
                "Configure" to {
                    promptConfig("Facebook Page Connector", "Selected Page ID", FacebookPageConnector.selectedPageId(), "Page/User Access Token (encrypted)", true) { pid, tok ->
                        if (pid.isNotBlank()) Store.put("fb_selected_page_id", pid)
                        if (tok.isNotBlank()) SecureVault.put("meta_user_token", tok)
                        toast("Facebook config saved securely")
                    }
                },
                "Pages" to { runAsyncTest("Managed Pages") { FacebookPageConnector.listPages().let { "${it.message}\n${it.data.take(400)}" } } },
                "Disconnect" to { FacebookPageConnector.disconnect(); toast("Facebook disconnected"); onRefresh() }
            )
        )

        // 4. INSTAGRAM PROFESSIONAL
        val igSt = statuses[ConnectorProvider.INSTAGRAM]!!
        card(
            "Instagram Professional / Creator",
            igSt.status,
            igSt.note,
            listOf(
                "Configure" to {
                    promptConfig("Instagram Connector", "IG Business User ID", InstagramConnector.accountId(), "Access Token (encrypted)", true) { id, tok ->
                        if (id.isNotBlank()) Store.put("ig_business_id", id)
                        if (tok.isNotBlank()) SecureVault.put("ig_access_token", tok)
                        toast("Instagram config saved securely")
                    }
                },
                "Test" to { runAsyncTest("Instagram Profile") { InstagramConnector.accountInfo().message } },
                "Disconnect" to { InstagramConnector.disconnect(); toast("Instagram disconnected"); onRefresh() }
            )
        )

        // 5. TIKTOK
        val ttSt = statuses[ConnectorProvider.TIKTOK]!!
        card(
            "TikTok (Content Posting API v2)",
            ttSt.status,
            ttSt.note,
            listOf(
                "Configure" to {
                    promptConfig("TikTok Connector", "Audited? (true/false)", TikTokConnector.isAudited().toString(), "Access Token (encrypted)", true) { aud, tok ->
                        Store.put("tiktok_app_audited", aud.equals("true", true))
                        if (tok.isNotBlank()) SecureVault.put("tiktok_access_token", tok)
                        toast("TikTok config saved securely")
                    }
                },
                "Creator Info" to { runAsyncTest("TikTok Creator") { TikTokConnector.creatorInfo().message } },
                "Disconnect" to { TikTokConnector.disconnect(); toast("TikTok disconnected"); onRefresh() }
            )
        )

        // 6. WORKSTATION (Local + Remote Cloud Playwright)
        val wsSt = statuses[ConnectorProvider.WORKSTATION_REMOTE]!!
        card(
            "AIRA Workstation (Local + Remote Cloud)",
            wsSt.status,
            WorkstationManager.statusSummary(),
            listOf(
                "Configure Remote" to {
                    promptConfig("Remote Cloud Workstation", "HTTPS Backend URL", Store.s("ws_remote_url"), "Bearer Token (encrypted)", true) { url, tok ->
                        Store.put("ws_remote_url", url)
                        if (tok.isNotBlank()) SecureVault.put("ws_remote_token", tok)
                        toast("Workstation config saved")
                    }
                },
                "Health Test" to { runAsyncTest("Remote Workstation Health") { WorkstationManager.remote.healthCheck().second } },
                "Local Health" to { toast(WorkstationManager.local.healthCheck().second) }
            )
        )

        // 7. RESEARCH (Google Search Grounding)
        val rsSt = statuses[ConnectorProvider.RESEARCH_GROUNDING]!!
        card(
            "Web Research (Gemini Google Search Grounding)",
            rsSt.status,
            AiraResearchEngine.statusSummary(),
            listOf(
                "AI Keys" to { onOpenAiSettings() },
                "Quick Test" to {
                    runAsyncTest("Google Search Grounding") {
                        AiraResearchEngine.run("Android 13 AccessibilityService official docs", ResearchDepth.QUICK).toReportText().take(900)
                    }
                }
            )
        )

        // 8. SECURITY & QUICK APPS
        card(
            "Security & Quick Actions",
            ConnectionStatus.CONNECTED,
            "Manage saved OAuth tokens & quick links from this single hub.",
            listOf(
                "YouTube App" to {
                    try {
                        val l = ctx.packageManager.getLaunchIntentForPackage("com.google.android.youtube")
                            ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com"))
                        l.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        ctx.startActivity(l)
                    } catch (_: Throwable) { toast("Could not open YouTube") }
                },
                "Disconnect All" to {
                    AlertDialog.Builder(ctx)
                        .setTitle("Disconnect All Connectors?")
                        .setMessage("Clears stored Google, Meta, Instagram, TikTok tokens and Remote Workstation config from SecureVault.")
                        .setPositiveButton("Disconnect All") { _, _ ->
                            ConnectorManager.disconnectAll(ctx)
                            toast("All connectors cleared")
                            onRefresh()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            )
        )

        return root
    }
}
