package com.sara.assistant.cloud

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
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.SettingsObsidian

/**
 * AIRA Google Cloud Backend Configuration & Diagnostics Screen.
 * Keeps existing obsidian-crimson aesthetic and defaults the backend flag to DISABLED.
 */
object CloudBackendScreen {

    fun build(ctx: Context, onRefresh: () -> Unit, onOpenConnections: () -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

        val root = ScrollView(ctx).apply { isFillViewport = true }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(24))
        }
        root.addView(col)

        fun runAsync(title: String, work: () -> String) {
            toast("$title…")
            Thread {
                val msg = try { work() } catch (e: Throwable) { "Error: ${e.message}" }
                (ctx as? Activity)?.runOnUiThread {
                    AlertDialog.Builder(ctx).setTitle(title).setMessage(msg).setPositiveButton("Close", null).show()
                    onRefresh()
                }
            }.start()
        }

        fun card(title: String, subtitle: String, actions: List<Pair<String, () -> Unit>>) {
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = SettingsObsidian.cardBg(radiusPx = dp(16).toFloat())
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            box.addView(TextView(ctx).apply {
                text = title
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(SettingsObsidian.TEXT_PRIMARY)
            })
            box.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(SettingsObsidian.TEXT_MUTED)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(10) })

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
            }
            for ((label, fn) in actions) {
                row.addView(TextView(ctx).apply {
                    text = label
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    setPadding(dp(14), dp(6), dp(14), dp(6))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(0xFF1D1D24.toInt())
                        setStroke(dp(1), SettingsObsidian.PILL_STROKE)
                    }
                    setOnClickListener { fn() }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }
            box.addView(row)
            col.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        // Feature flag toggle card
        val flagBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SettingsObsidian.cardBg(radiusPx = dp(16).toFloat())
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val flagTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        flagTxt.addView(TextView(ctx).apply {
            text = "Enable AIRA Cloud Backend"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(SettingsObsidian.TEXT_PRIMARY)
        })
        flagTxt.addView(TextView(ctx).apply {
            text = "Status: ${CloudBackendConfig.statusLabel()} • OFF by default until your Cloud Run URL is deployed."
            textSize = 11.5f
            setTextColor(SettingsObsidian.TEXT_MUTED)
        })
        flagBox.addView(flagTxt, LinearLayout.LayoutParams(0, -2, 1f))
        flagBox.addView(Switch(ctx).apply {
            isChecked = CloudBackendConfig.isEnabled()
            setOnCheckedChangeListener { _, checked ->
                CloudBackendConfig.setEnabled(checked)
                toast(if (checked) "Cloud Backend enabled" else "Cloud Backend disabled (local mode)")
                onRefresh()
            }
        })
        col.addView(flagBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // Endpoint URL card (no hardcoded fake URL!)
        card(
            "Cloud Run API Endpoint",
            CloudBackendConfig.baseUrl().ifBlank { "Not configured yet. Deploy cloud-backend/ to Google Cloud Run and paste the HTTPS URL here." },
            listOf(
                "Set HTTPS URL" to {
                    val et = EditText(ctx).apply {
                        hint = "https://aira-api-xxxx.run.app"
                        setText(CloudBackendConfig.baseUrl())
                    }
                    AlertDialog.Builder(ctx)
                        .setTitle("AIRA Cloud Run URL")
                        .setView(et)
                        .setPositiveButton("Save") { _, _ ->
                            val raw = et.text.toString().trim()
                            if (raw.isNotBlank() && !raw.startsWith("https://")) {
                                toast("Must start with https://")
                            } else {
                                CloudBackendConfig.setBaseUrl(raw)
                                toast("Cloud endpoint saved")
                                onRefresh()
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                },
                "Health Test" to {
                    runAsync("Cloud Backend Health") {
                        val r = CloudAuthManager.client.health()
                        if (r.ok && r.json != null) {
                            "CONNECTED\nService: ${r.json.optString("service", "aira-api")}\nStatus: ${r.json.optString("status", "UP")}\nOAuth configured: ${r.json.optBoolean("googleOAuthConfigured")}"
                        } else {
                            "NOT READY (${r.httpCode}): ${r.message}"
                        }
                    }
                }
            )
        )

        // Google Sign-In & Session card
        card(
            "Google Account Sign-In (Server OAuth + PKCE)",
            if (CloudAuthManager.hasSession()) "Signed in: ${CloudAuthManager.userName()} (${CloudAuthManager.userEmail()})"
            else "Tokens stay encrypted in Cloud KMS on the server and Android Keystore locally.",
            listOf(
                "Sign In" to {
                    val url = CloudAuthManager.buildLoginStartUrl()
                    if (url == null) toast("Enable Cloud Backend and set HTTPS URL first")
                    else try {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (e: Throwable) {
                        toast("Cannot open browser: ${e.message}")
                    }
                },
                "Check Session" to {
                    runAsync("Cloud Session") {
                        val r = CloudAuthManager.client.me()
                        if (r.ok) "Authenticated: ${r.json?.optJSONObject("user")?.optString("email")}"
                        else "Not signed in (${r.httpCode}): ${r.message}"
                    }
                },
                "Sign Out" to {
                    Thread {
                        try { CloudAuthManager.client.logout() } catch (_: Throwable) { }
                        CloudAuthManager.clearSession()
                        (ctx as? Activity)?.runOnUiThread { toast("Signed out"); onRefresh() }
                    }.start()
                }
            )
        )

        // Cloud Tasks & Diagnostics card
        card(
            "Cloud Tasks & Connectors",
            "View asynchronous Google Cloud Tasks and provider capability states.",
            listOf(
                "Tasks" to {
                    runAsync("Cloud Tasks") {
                        val r = CloudAuthManager.client.listTasks()
                        if (r.ok) r.json?.optJSONArray("tasks")?.toString(2)?.take(900) ?: "No tasks"
                        else r.message
                    }
                },
                "Connections Hub" to { onOpenConnections() }
            )
        )

        return root
    }
}
