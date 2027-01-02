package com.sara.assistant.connectors

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.SettingsObsidian
import com.sara.assistant.cloud.CloudAuthManager
import com.sara.assistant.cloud.CloudBackendConfig
import com.sara.assistant.security.SecurityUtils

/**
 * Clean, minimal Connectors screen (Muse/Manus style).
 * Shows ONLY the connector list with one Connect / Disconnect button per service.
 * All backend/OAuth mechanics run invisibly in the background.
 */
object ConnectionsHub {

    private data class ConnectorEntry(
        val key: String,
        val title: String,
        val accentHex: Int,
        val glyph: String,
        val provider: ConnectorProvider
    )

    private val entries = listOf(
        ConnectorEntry("google", "Google", 0xFF4285F4.toInt(), "G", ConnectorProvider.GOOGLE),
        ConnectorEntry("youtube", "YouTube", 0xFFFF0033.toInt(), "▶", ConnectorProvider.YOUTUBE),
        ConnectorEntry("facebook", "Facebook", 0xFF1877F2.toInt(), "f", ConnectorProvider.FACEBOOK),
        ConnectorEntry("instagram", "Instagram", 0xFFE1306C.toInt(), "◎", ConnectorProvider.INSTAGRAM),
        ConnectorEntry("tiktok", "TikTok", 0xFF25F4EE.toInt(), "♪", ConnectorProvider.TIKTOK),
    )

    fun build(
        ctx: Context,
        onRefresh: () -> Unit,
        onOpenAiSettings: () -> Unit = {},
        onOpenCloudBackend: () -> Unit = {}
    ): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

        fun openUrl(url: String) {
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Throwable) {
                toast("Could not open browser")
            }
        }

        val root = ScrollView(ctx).apply { isFillViewport = true }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }
        root.addView(col)

        col.addView(TextView(ctx).apply {
            text = "Tap Connect to link your account and return automatically."
            textSize = 12f
            setTextColor(SettingsObsidian.TEXT_MUTED)
            setPadding(dp(4), dp(2), dp(4), dp(14))
        })

        val localStatuses = try {
            ConnectorManager.allStatuses().associateBy { it.provider }
        } catch (_: Throwable) { emptyMap() }

        fun isConnected(entry: ConnectorEntry): Boolean {
            if (CloudAuthManager.isCloudProviderConnected(entry.key)) return true
            return localStatuses[entry.provider]?.status == ConnectionStatus.CONNECTED
        }

        fun handleConnect(entry: ConnectorEntry) {
            // Silently run server-side 1-tap OAuth in the background when configured
            if (CloudBackendConfig.isReady()) {
                if (!CloudAuthManager.hasSession()) {
                    val url = CloudAuthManager.buildLoginStartUrl()
                    if (url != null) {
                        if (entry.key != "google") toast("Sign in with Google once, then tap ${entry.title}")
                        openUrl(url)
                        return
                    }
                }
                toast("Opening ${entry.title}…")
                Thread {
                    val challenge = if (entry.key == "youtube") {
                        SecurityUtils.pkceChallengeS256(SecurityUtils.randomUrlSafe(48))
                    } else ""
                    val r = if (entry.key == "google") {
                        val url = CloudAuthManager.buildLoginStartUrl()
                        if (url != null) {
                            (ctx as? Activity)?.runOnUiThread { openUrl(url) }
                            return@Thread
                        }
                        CloudAuthManager.client.connections()
                    } else {
                        CloudAuthManager.client.authorizeConnector(entry.key, challenge)
                    }
                    (ctx as? Activity)?.runOnUiThread {
                        if (r.ok && r.json != null) {
                            val authUrl = r.json.optString("authUrl")
                            if (authUrl.startsWith("https://")) openUrl(authUrl)
                            else toast("${entry.title} is not ready yet")
                        } else {
                            toast("${entry.title} is not ready yet")
                        }
                    }
                }.start()
                return
            }

            // Direct Google / YouTube fallback if Client ID is already saved locally
            if (entry.key == "google" || entry.key == "youtube") {
                val scopes = if (entry.key == "youtube") {
                    listOf(GoogleScopes.IDENTITY, GoogleScopes.YOUTUBE_READ, GoogleScopes.YOUTUBE_ANALYTICS)
                } else {
                    listOf(GoogleScopes.IDENTITY, GoogleScopes.DRIVE_READ, GoogleScopes.CALENDAR_READ)
                }
                val url = GoogleOAuthManager.buildAuthUrl(scopes)
                if (url != null) {
                    openUrl(url)
                    return
                }
            }

            toast("${entry.title} is waiting for activation")
        }

        fun handleDisconnect(entry: ConnectorEntry) {
            AlertDialog.Builder(ctx)
                .setTitle("Disconnect ${entry.title}?")
                .setMessage("Remove ${entry.title} from ULTRON?")
                .setPositiveButton("Disconnect") { _, _ ->
                    when (entry.key) {
                        "google" -> GoogleOAuthManager.disconnect()
                        "facebook" -> FacebookPageConnector.disconnect()
                        "instagram" -> InstagramConnector.disconnect()
                        "tiktok" -> TikTokConnector.disconnect()
                    }
                    CloudAuthManager.setCloudProviderConnected(entry.key, false)
                    if (CloudBackendConfig.isReady() && CloudAuthManager.hasSession()) {
                        Thread {
                            try {
                                if (entry.key == "google") CloudAuthManager.client.logout()
                                else CloudAuthManager.client.disconnectConnector(entry.key)
                            } catch (_: Throwable) { }
                            (ctx as? Activity)?.runOnUiThread {
                                toast("${entry.title} disconnected")
                                onRefresh()
                            }
                        }.start()
                    } else {
                        toast("${entry.title} disconnected")
                        onRefresh()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        for (entry in entries) {
            val connected = isConnected(entry)
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SettingsObsidian.cardBg(radiusPx = dp(16).toFloat())
                setPadding(dp(14), dp(12), dp(12), dp(12))
            }

            row.addView(TextView(ctx).apply {
                text = entry.glyph
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(entry.accentHex)
                }
            }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(14) })

            val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            info.addView(TextView(ctx).apply {
                text = entry.title
                textSize = 15.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(SettingsObsidian.TEXT_PRIMARY)
            })
            info.addView(TextView(ctx).apply {
                text = if (connected) "● Connected" else "Not connected"
                textSize = 11.5f
                setTextColor(if (connected) 0xFF4ADE80.toInt() else SettingsObsidian.TEXT_MUTED)
            })
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            row.addView(TextView(ctx).apply {
                text = if (connected) "Disconnect" else "Connect"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                minWidth = dp(100)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (connected) 0xFF1E1E26.toInt() else 0xFFB91C1C.toInt())
                    setStroke(dp(1), if (connected) SettingsObsidian.CARD_STROKE else 0xFFEF4444.toInt())
                }
                contentDescription = if (connected) "Disconnect ${entry.title}" else "Connect ${entry.title}"
                setOnClickListener {
                    if (connected) handleDisconnect(entry) else handleConnect(entry)
                }
            }, LinearLayout.LayoutParams(-2, -2))

            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        return root
    }
}
