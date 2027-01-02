package com.sara.assistant

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import com.sara.assistant.cloud.CloudAuthManager
import com.sara.assistant.connectors.ConnectionStatus
import com.sara.assistant.connectors.ConnectorManager
import com.sara.assistant.connectors.ConnectorMetaStore
import com.sara.assistant.connectors.ConnectorPermissions
import com.sara.assistant.connectors.ConnectorProvider
import com.sara.assistant.connectors.ConnectorSyncEngine
import com.sara.assistant.connectors.FacebookPageConnector
import com.sara.assistant.connectors.GoogleOAuthManager
import com.sara.assistant.connectors.InstagramConnector
import com.sara.assistant.connectors.TikTokConnector
import com.sara.assistant.connectors.WebSessionChecker

/**
 * Cosmic Frost-White Connectors Center (6 screens: Connectors Hub + YouTube, TikTok, Facebook, Instagram, Google).
 * Every account identity, avatar, and follower/subscriber/like/post metric reflects genuine synced data.
 */
object CosmicConnectorsCenter {

    private data class PlatformSpec(
        val key: String,
        val route: String,
        val title: String,
        val studioLabel: String,
        val tagline: String,
        val bioFallback: String,
        val chipLabel: String,
        val statLabels: Triple<String, String, String>,
        val provider: ConnectorProvider
    )

    private val specs = listOf(
        PlatformSpec(
            key = "youtube",
            route = "conn_youtube",
            title = "YouTube",
            studioLabel = "YT Studio",
            tagline = "Watch, upload & manage videos",
            bioFallback = "YouTube Creator Channel",
            chipLabel = "YouTube Channel",
            statLabels = Triple("Subscribers", "Total Views", "Videos"),
            provider = ConnectorProvider.YOUTUBE
        ),
        PlatformSpec(
            key = "tiktok",
            route = "conn_tiktok",
            title = "TikTok",
            studioLabel = "TT Studio",
            tagline = "Posts, analytics & comments",
            bioFallback = "TikTok Creator Studio",
            chipLabel = "TikTok Profile",
            statLabels = Triple("Followers", "Likes", "Videos"),
            provider = ConnectorProvider.TIKTOK
        ),
        PlatformSpec(
            key = "facebook",
            route = "conn_facebook",
            title = "Facebook",
            studioLabel = "FB Studio",
            tagline = "Pages, posts & messages",
            bioFallback = "Facebook Page • Business Suite",
            chipLabel = "Facebook Page",
            statLabels = Triple("Followers", "Total Reach", "Posts"),
            provider = ConnectorProvider.FACEBOOK
        ),
        PlatformSpec(
            key = "instagram",
            route = "conn_instagram",
            title = "Instagram",
            studioLabel = "IG Web",
            tagline = "Posts, stories & messages",
            bioFallback = "Instagram Profile",
            chipLabel = "Instagram Profile",
            statLabels = Triple("Followers", "Reach", "Posts"),
            provider = ConnectorProvider.INSTAGRAM
        ),
        PlatformSpec(
            key = "google",
            route = "conn_google",
            title = "Google",
            studioLabel = "Google Account",
            tagline = "Drive, Gmail & Calendar",
            bioFallback = "Google Workspace & Account",
            chipLabel = "Google Account ›",
            statLabels = Triple("Drive Storage", "Gmail Messages", "Calendars"),
            provider = ConnectorProvider.GOOGLE
        )
    )

    private fun specForRoute(route: String): PlatformSpec? = specs.firstOrNull { it.route == route }
    private fun specForKey(key: String): PlatformSpec? = specs.firstOrNull { it.key.equals(key, true) }

    private fun dp(ctx: Context, v: Int) = CosmicTheme.dp(ctx, v)

    private fun tv(
        ctx: Context,
        txt: String,
        sp: Float,
        color: Int,
        bold: Boolean = false
    ) = TextView(ctx).apply {
        text = txt
        textSize = sp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun isPlatformConnected(key: String, statusMap: Map<ConnectorProvider, com.sara.assistant.connectors.ConnectedAccount>): Boolean {
        val spec = specForKey(key) ?: return false
        return CloudAuthManager.isCloudProviderConnected(key) ||
            WebSessionChecker.isWebConnected(key) ||
            statusMap[spec.provider]?.status == ConnectionStatus.CONNECTED
    }

    // ─── Crisp Vector Brand Badges (Zero Emoji Fallbacks) ────────────────────────

    class ConnectorLogoView(ctx: Context, private val key: String) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val path = Path()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 2f || h <= 2f) return
            val s = minOf(w, h)
            val ox = (w - s) / 2f
            val oy = (h - s) / 2f
            val rad = s * 0.25f
            rect.set(ox, oy, ox + s, oy + s)

            when (key.lowercase()) {
                "youtube" -> {
                    p.style = Paint.Style.FILL
                    p.shader = LinearGradient(ox, oy, ox, oy + s, 0xFFFF1A3C.toInt(), 0xFFD90026.toInt(), Shader.TileMode.CLAMP)
                    c.drawRoundRect(rect, rad, rad, p)
                    p.shader = null
                    p.color = Color.WHITE
                    path.reset()
                    val cx = ox + s * 0.52f
                    val cy = oy + s * 0.5f
                    val r = s * 0.20f
                    path.moveTo(cx - r * 0.65f, cy - r * 0.82f)
                    path.lineTo(cx + r * 0.95f, cy)
                    path.lineTo(cx - r * 0.65f, cy + r * 0.82f)
                    path.close()
                    c.drawPath(path, p)
                }

                "tiktok" -> {
                    p.style = Paint.Style.FILL
                    p.shader = LinearGradient(ox, oy, ox + s, oy + s, 0xFF141824.toInt(), 0xFF070910.toInt(), Shader.TileMode.CLAMP)
                    c.drawRoundRect(rect, rad, rad, p)
                    p.shader = null
                    fun drawNote(dx: Float, dy: Float, col: Int) {
                        p.color = col
                        p.style = Paint.Style.STROKE
                        p.strokeCap = Paint.Cap.ROUND
                        p.strokeJoin = Paint.Join.ROUND
                        p.strokeWidth = s * 0.105f
                        val cx = ox + s * 0.43f + dx
                        val cy = oy + s * 0.64f + dy
                        val nr = s * 0.135f
                        c.drawArc(RectF(cx - nr, cy - nr, cx + nr, cy + nr), 35f, 250f, false, p)
                        val sx = cx + nr * 0.85f
                        val topY = oy + s * 0.25f + dy
                        c.drawLine(sx, cy, sx, topY, p)
                        c.drawArc(RectF(sx, topY - nr * 0.2f, sx + nr * 1.9f, topY + nr * 1.45f), 180f, -95f, false, p)
                    }
                    drawNote(-s * 0.032f, -s * 0.025f, 0xFF25F4EE.toInt())
                    drawNote(s * 0.032f, s * 0.025f, 0xFFFE2C55.toInt())
                    drawNote(0f, 0f, Color.WHITE)
                    p.style = Paint.Style.FILL
                }

                "facebook" -> {
                    p.style = Paint.Style.FILL
                    p.shader = LinearGradient(ox, oy, ox, oy + s, 0xFF2B88FF.toInt(), 0xFF1264DF.toInt(), Shader.TileMode.CLAMP)
                    c.drawRoundRect(rect, rad, rad, p)
                    p.shader = null
                    p.color = Color.WHITE
                    p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    p.textAlign = Paint.Align.CENTER
                    p.textSize = s * 0.82f
                    val fm = p.fontMetrics
                    val baseY = oy + s * 0.56f - (fm.ascent + fm.descent) / 2f
                    c.drawText("f", ox + s * 0.53f, baseY, p)
                }

                "instagram" -> {
                    p.style = Paint.Style.FILL
                    p.shader = LinearGradient(
                        ox, oy + s, ox + s, oy,
                        intArrayOf(0xFFFEDA75.toInt(), 0xFFFA7E1E.toInt(), 0xFFD62976.toInt(), 0xFF962FBF.toInt(), 0xFF4F5BD5.toInt()),
                        null,
                        Shader.TileMode.CLAMP
                    )
                    c.drawRoundRect(rect, rad, rad, p)
                    p.shader = null
                    p.style = Paint.Style.STROKE
                    p.color = Color.WHITE
                    p.strokeWidth = s * 0.078f
                    val pad = s * 0.22f
                    c.drawRoundRect(RectF(ox + pad, oy + pad, ox + s - pad, oy + s - pad), s * 0.16f, s * 0.16f, p)
                    c.drawCircle(ox + s * 0.5f, oy + s * 0.5f, s * 0.145f, p)
                    p.style = Paint.Style.FILL
                    c.drawCircle(ox + s * 0.675f, oy + s * 0.325f, s * 0.042f, p)
                }

                else -> {
                    p.style = Paint.Style.FILL
                    p.color = Color.WHITE
                    c.drawRoundRect(rect, rad, rad, p)
                    p.style = Paint.Style.STROKE
                    p.color = 0xFFD6E3FA.toInt()
                    p.strokeWidth = maxOf(1.5f, s * 0.03f)
                    c.drawRoundRect(rect, rad, rad, p)

                    val cx = ox + s * 0.5f
                    val cy = oy + s * 0.5f
                    val gr = s * 0.27f
                    val gBox = RectF(cx - gr, cy - gr, cx + gr, cy + gr)
                    p.style = Paint.Style.STROKE
                    p.strokeCap = Paint.Cap.BUTT
                    p.strokeWidth = s * 0.13f
                    p.color = 0xFFEA4335.toInt(); c.drawArc(gBox, 215f, 108f, false, p)
                    p.color = 0xFFFBBC05.toInt(); c.drawArc(gBox, 145f, 75f, false, p)
                    p.color = 0xFF34A853.toInt(); c.drawArc(gBox, 38f, 110f, false, p)
                    p.color = 0xFF4285F4.toInt(); c.drawArc(gBox, -10f, 52f, false, p)
                    p.style = Paint.Style.FILL
                    c.drawRect(cx, cy - s * 0.06f, cx + gr + s * 0.055f, cy + s * 0.065f, p)
                }
            }
        }
    }

    /** Circular user avatar with Cosmic rainbow gradient border (renders real synced photo or crisp initials). */
    private class AvatarRingView(
        ctx: Context,
        private val bitmap: Bitmap?,
        private val initials: String
    ) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

        override fun onDraw(c: Canvas) {
            val s = minOf(width, height).toFloat()
            if (s <= 4f) return
            val cx = width / 2f
            val cy = height / 2f
            val outerR = s / 2f - 2f
            val ringW = maxOf(3f, s * 0.065f)
            val innerR = outerR - ringW - 1.5f

            // Glowing rainbow/blue ring
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = ringW
            paint.shader = SweepGradient(
                cx, cy,
                intArrayOf(0xFF1A6BFF.toInt(), 0xFF42E8FF.toInt(), 0xFFE1306C.toInt(), 0xFFFA7E1E.toInt(), 0xFF1A6BFF.toInt()),
                null
            )
            c.drawCircle(cx, cy, outerR - ringW / 2f, paint)
            paint.shader = null

            // Inner circle background
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                cx - innerR, cy - innerR, cx + innerR, cy + innerR,
                0xFF0E2B66.toInt(), 0xFF185CE0.toInt(), Shader.TileMode.CLAMP
            )
            c.drawCircle(cx, cy, innerR, paint)
            paint.shader = null

            if (bitmap != null && !bitmap.isRecycled) {
                val save = c.saveLayer(cx - innerR, cy - innerR, cx + innerR, cy + innerR, null)
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                c.drawCircle(cx, cy, innerR, paint)
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
                val bw = bitmap.width.toFloat().coerceAtLeast(1f)
                val bh = bitmap.height.toFloat().coerceAtLeast(1f)
                val scale = maxOf((innerR * 2f) / bw, (innerR * 2f) / bh)
                val dw = bw * scale
                val dh = bh * scale
                c.drawBitmap(bitmap, null, RectF(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f), paint)
                paint.xfermode = null
                c.restoreToCount(save)
            } else {
                textPaint.textSize = innerR * 0.85f
                val fm = textPaint.fontMetrics
                c.drawText(initials, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
            }
        }
    }

    /** Sleek Frost-Blue ON / OFF pill toggle switch matching the Connectors detail mockups. */
    private fun makeTogglePill(
        ctx: Context,
        checked: Boolean,
        label: String,
        onToggle: (Boolean) -> Unit
    ): View {
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumWidth = dp(ctx, 56)
            minimumHeight = dp(ctx, 48)
            contentDescription = "$label ${if (checked) "ON" else "OFF"}"
            setPadding(dp(ctx, 4), dp(ctx, 8), dp(ctx, 2), dp(ctx, 8))
        }.cosmicPress()

        val track = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 3), dp(ctx, 3), dp(ctx, 3), dp(ctx, 3))
            background = GradientDrawable().apply {
                cornerRadius = dp(ctx, 14).toFloat()
                if (checked) {
                    setColor(0xFF1766F2.toInt())
                } else {
                    setColor(0xFFD6E2F5.toInt())
                }
            }
        }
        val stateTxt = tv(ctx, if (checked) "ON" else "OFF", 8.5f, if (checked) Color.WHITE else CosmicTheme.INK_MUTED, true).apply {
            setPadding(dp(ctx, 5), 0, dp(ctx, 4), 0)
        }
        val knob = View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            elevation = dp(ctx, 2).toFloat()
        }
        if (checked) {
            track.addView(stateTxt, LinearLayout.LayoutParams(-2, -2))
            track.addView(knob, LinearLayout.LayoutParams(dp(ctx, 17), dp(ctx, 17)))
        } else {
            track.addView(knob, LinearLayout.LayoutParams(dp(ctx, 17), dp(ctx, 17)))
            track.addView(stateTxt, LinearLayout.LayoutParams(-2, -2))
        }
        wrap.addView(track, LinearLayout.LayoutParams(-2, dp(ctx, 23)))
        wrap.setOnClickListener { onToggle(!checked) }
        return wrap
    }

    private fun makeDividerGlow(ctx: Context): View = View(ctx).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0x0042E8FF, 0x883B82F6.toInt(), 0x0042E8FF)
        ).apply { cornerRadius = dp(ctx, 2).toFloat() }
    }

    // ─── SCREEN 1: CONNECTORS MAIN ("connections") ───────────────────────────────

    fun buildMain(
        ctx: Context,
        onOpenDetail: (String) -> Unit,
        onOpenStudioInBrowser: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val statusMap = try {
            ConnectorManager.allStatuses().associateBy { it.provider }
        } catch (_: Throwable) { emptyMap() }

        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(ctx, 8), dp(ctx, 6), dp(ctx, 8), dp(ctx, 10))
        }
        scroll.addView(col, LinearLayout.LayoutParams(-1, -2))

        // Top pill: 🔗 INTEGRATIONS
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(ctx, 0xFFEEF5FF.toInt(), 0xFFC8DCF9.toInt(), 14)
            setPadding(dp(ctx, 11), dp(ctx, 4), dp(ctx, 11), dp(ctx, 4))
            addView(IconView(ctx, "link", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12)).apply { marginEnd = dp(ctx, 5) })
            addView(tv(ctx, "INTEGRATIONS", 9f, CosmicTheme.ROYAL_BLUE, true).apply { letterSpacing = 0.1f })
        }
        col.addView(pill, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(ctx, 5) })

        col.addView(tv(ctx, "Connectors", 26f, CosmicTheme.INK_DARK, true).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-2, -2))

        col.addView(tv(ctx, "TikTok, YouTube and all your accounts", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(ctx, 2); bottomMargin = dp(ctx, 7) })

        col.addView(makeDividerGlow(ctx), LinearLayout.LayoutParams(dp(ctx, 105), dp(ctx, 2)).apply { bottomMargin = dp(ctx, 10) })

        // 5 Stacked Platform Cards (YouTube, TikTok, Facebook, Instagram, Google)
        for (spec in specs) {
            val connected = isPlatformConnected(spec.key, statusMap)
            val meta = ConnectorMetaStore.load(spec.key)
            val accLabel = meta.displayName.ifBlank { WebSessionChecker.savedAccountName(spec.key) }

            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(
                    ctx,
                    15,
                    if (connected) 0xFFBEEBD0.toInt() else 0xFFD4E3FA.toInt(),
                    Color.WHITE
                )
                setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
                elevation = dp(ctx, 2).toFloat()
                contentDescription = "${spec.title} connector"
                setOnClickListener { onOpenDetail(spec.route) }
            }.cosmicPress()

            card.addView(
                ConnectorLogoView(ctx, spec.key),
                LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)).apply { marginEnd = dp(ctx, 11) }
            )

            val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            info.addView(tv(ctx, spec.title, 14f, CosmicTheme.INK_DARK, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val subText = if (connected && accLabel.isNotBlank()) {
                val statPreview = listOf(meta.m1, meta.m2).firstOrNull { it.isNotBlank() }
                if (statPreview != null) "$accLabel • $statPreview" else accLabel
            } else {
                spec.tagline
            }
            info.addView(tv(ctx, subText, 10.5f, if (connected) 0xFF15803D.toInt() else CosmicTheme.INK_MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })

            if (connected) {
                val pillConn = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = CosmicTheme.pillChip(ctx, 0xFFE6F9EE.toInt(), 0xFF9AE6B4.toInt(), 12)
                    setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 9), dp(ctx, 6))
                    addView(IconView(ctx, "check", 0xFF15803D.toInt()), LinearLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11)).apply { marginEnd = dp(ctx, 4) })
                    addView(tv(ctx, "Connected", 10.5f, 0xFF137333.toInt(), true))
                }
                card.addView(pillConn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
                card.addView(IconView(ctx, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)))
            } else {
                val connectBtn = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    minimumHeight = dp(ctx, 48)
                    setPadding(dp(ctx, 14), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
                    background = CosmicTheme.pillChip(ctx, Color.WHITE, 0xFFB8CCF0.toInt(), 12)
                    contentDescription = "Connect ${spec.title}"
                    setOnClickListener {
                        ConnectorSyncEngine.openWebConnectDialog(
                            ctx = ctx,
                            providerKey = spec.key,
                            title = spec.title,
                            studioLabel = spec.studioLabel,
                            onConnected = { onOpenDetail(spec.route) },
                            onFallbackInAppBrowser = onOpenStudioInBrowser
                        )
                    }
                    addView(tv(ctx, "Connect", 11f, CosmicTheme.ROYAL_BLUE, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
                    addView(IconView(ctx, "plus", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11)))
                }.cosmicPress()
                card.addView(connectBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
                card.addView(IconView(ctx, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)))
            }

            col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })
        }

        // Bottom Strip: Permissions Info Card + Royal Blue Sync Now Pill
        val bottomRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 5), 0, 0)
        }

        val permCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD0E1FA.toInt(), 0xFFF1F7FF.toInt())
            setPadding(dp(ctx, 11), dp(ctx, 9), dp(ctx, 10), dp(ctx, 9))
            contentDescription = "Connector permissions overview"
            setOnClickListener {
                val lines = specs.joinToString("\n\n") { sp ->
                    val on = isPlatformConnected(sp.key, statusMap)
                    val summary = ConnectorPermissions.promptSummary(sp.key)
                    "${sp.title} (${if (on) "Connected" else "Not connected"}):\n$summary"
                }
                AlertDialog.Builder(ctx)
                    .setTitle("AIRA Connector Permissions")
                    .setMessage("Tap any account card above to customize permissions or disconnect anytime.\n\n$lines")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }.cosmicPress()

        val shieldCircle = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFDCEBFF.toInt())
            }
            addView(IconView(ctx, "shield", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)))
        }
        permCard.addView(shieldCircle, LinearLayout.LayoutParams(dp(ctx, 30), dp(ctx, 30)).apply { marginEnd = dp(ctx, 9) })
        val permText = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        permText.addView(tv(ctx, "Permissions", 11.5f, CosmicTheme.INK_DARK, true))
        permText.addView(tv(ctx, "AIRA only accesses what you approve. You can disconnect anytime.", 9f, CosmicTheme.INK_MUTED).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        permCard.addView(permText, LinearLayout.LayoutParams(0, -2, 1f))
        bottomRow.addView(permCard, LinearLayout.LayoutParams(0, -2, 1.35f).apply { marginEnd = dp(ctx, 10) })

        val syncAllBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 48)
            setPadding(dp(ctx, 16), dp(ctx, 11), dp(ctx, 16), dp(ctx, 11))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF3188FF.toInt(), 0xFF0B5BE0.toInt())
            ).apply {
                cornerRadius = dp(ctx, 16).toFloat()
            }
            elevation = dp(ctx, 4).toFloat()
            contentDescription = "Sync all connected accounts now"
            setOnClickListener {
                if (ConnectorSyncEngine.syncingAll) return@setOnClickListener
                val anyConnected = specs.any { isPlatformConnected(it.key, statusMap) }
                if (!anyConnected) {
                    Toast.makeText(ctx, "Pehle kisi account par Connect dabayein", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                Toast.makeText(ctx, "Syncing live account stats...", Toast.LENGTH_SHORT).show()
                ConnectorSyncEngine.syncAllConnected(
                    ctx = ctx,
                    providers = specs.map { it.key },
                    onStep = { onRefresh() },
                    onAllDone = { count ->
                        Toast.makeText(ctx, "Synced $count connected account(s)", Toast.LENGTH_SHORT).show()
                        onRefresh()
                    }
                )
                onRefresh()
            }
            addView(IconView(ctx, "refresh", Color.WHITE), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginEnd = dp(ctx, 6) })
            addView(tv(ctx, if (ConnectorSyncEngine.syncingAll) "Syncing..." else "Sync Now", 12.5f, Color.WHITE, true))
        }.cosmicPress()
        bottomRow.addView(syncAllBtn, LinearLayout.LayoutParams(0, -2, 0.9f))

        col.addView(bottomRow, LinearLayout.LayoutParams(-1, -2))
        return scroll
    }

    // ─── SCREENS 2–6: PLATFORM DETAIL ("conn_youtube", etc.) ───────────────────

    fun buildDetail(
        ctx: Context,
        route: String,
        onBack: () -> Unit,
        onOpenStudioInBrowser: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val spec = specForRoute(route) ?: specs.first()
        val statusMap = try {
            ConnectorManager.allStatuses().associateBy { it.provider }
        } catch (_: Throwable) { emptyMap() }
        val connected = isPlatformConnected(spec.key, statusMap)
        val meta = ConnectorMetaStore.load(spec.key)
        val avatarBmp = ConnectorMetaStore.loadAvatarBitmap(ctx, spec.key)
        val isSyncingThis = ConnectorSyncEngine.syncingProvider == spec.key || ConnectorSyncEngine.syncingAll

        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 10))
        }
        scroll.addView(col, LinearLayout.LayoutParams(-1, -2))

        // 1. Top Breadcrumb row
        val crumbRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backCrumb = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 48)
            background = CosmicTheme.pillChip(ctx, 0xFFF2F7FF.toInt(), 0xFFD0E1FA.toInt(), 12)
            setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            contentDescription = "Back to Connectors"
            setOnClickListener { onBack() }
            addView(IconView(ctx, "link", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
            addView(tv(ctx, "Connectors", 11f, CosmicTheme.ROYAL_BLUE, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 6) })
            addView(tv(ctx, "›", 12f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 6) })
            addView(ConnectorLogoView(ctx, spec.key), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginEnd = dp(ctx, 5) })
            addView(tv(ctx, spec.title, 11f, CosmicTheme.INK_DARK, true))
        }.cosmicPress()
        crumbRow.addView(backCrumb, LinearLayout.LayoutParams(-2, -2))
        col.addView(crumbRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        // 2. Hero Header (Logo + Platform Name + Connected / Account Linked row)
        val heroRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        heroRow.addView(ConnectorLogoView(ctx, spec.key), LinearLayout.LayoutParams(dp(ctx, 46), dp(ctx, 46)).apply { marginEnd = dp(ctx, 11) })
        heroRow.addView(tv(ctx, spec.title, 26f, CosmicTheme.INK_DARK, true))
        col.addView(heroRow, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(ctx, 5) })

        val statusRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val statusDot = View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (connected) 0xFF16A34A.toInt() else 0xFF94A3B8.toInt())
            }
        }
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(ctx, 8), dp(ctx, 8)).apply { marginEnd = dp(ctx, 6) })
        statusRow.addView(
            tv(
                ctx,
                if (connected) "Connected" else "Not connected",
                12f,
                if (connected) 0xFF15803D.toInt() else CosmicTheme.INK_MUTED,
                true
            ),
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 14) }
        )

        val linkedBadge = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(
                ctx,
                if (connected) 0xFFDCFCE7.toInt() else 0xFFEAF2FF.toInt(),
                if (connected) 0xFF9AE6B4.toInt() else 0xFFC5DAF9.toInt(),
                12
            )
            setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
            addView(
                IconView(ctx, if (connected) "check" else "link", if (connected) 0xFF15803D.toInt() else CosmicTheme.ROYAL_BLUE),
                LinearLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11)).apply { marginEnd = dp(ctx, 4) }
            )
            addView(
                tv(
                    ctx,
                    if (connected) "Account linked" else "In-app OAuth / Web",
                    10f,
                    if (connected) 0xFF15803D.toInt() else CosmicTheme.ROYAL_BLUE,
                    true
                )
            )
        }
        statusRow.addView(linkedBadge)
        col.addView(statusRow, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(ctx, 7) })
        col.addView(makeDividerGlow(ctx), LinearLayout.LayoutParams(dp(ctx, 140), dp(ctx, 2)).apply { bottomMargin = dp(ctx, 8) })

        // 3. Profile & Live Account Metrics Card
        val profileCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 16, 0xFFD0E1FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 12), dp(ctx, 11), dp(ctx, 12), dp(ctx, 10))
            elevation = dp(ctx, 3).toFloat()
        }

        if (connected) {
            val realName = meta.displayName.ifBlank {
                statusMap[spec.provider]?.accountName.orEmpty().ifBlank { "${spec.title} Account" }
            }
            val initials = realName.trim()
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
                .take(2)
                .joinToString("") { it.first().uppercase() }
                .ifBlank { spec.title.take(2).uppercase() }

            val topProfile = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topProfile.addView(
                AvatarRingView(ctx, avatarBmp, initials),
                LinearLayout.LayoutParams(dp(ctx, 50), dp(ctx, 50)).apply { marginEnd = dp(ctx, 11) }
            )

            val idCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val nameRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            nameRow.addView(tv(ctx, realName, 14.5f, CosmicTheme.INK_DARK, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-2, -2))
            if (meta.verified || meta.displayName.isNotBlank()) {
                val badgeVerified = LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xFF2584FF.toInt())
                    }
                    addView(IconView(ctx, "check", Color.WHITE), LinearLayout.LayoutParams(dp(ctx, 8), dp(ctx, 8)))
                }
                nameRow.addView(badgeVerified, LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply { marginStart = dp(ctx, 5) })
            }
            idCol.addView(nameRow)

            val handleLine = meta.handle.ifBlank {
                when (spec.key) {
                    "google" -> GoogleOAuthManager.accountStatus().accountId.ifBlank { "Google Web Session" }
                    else -> "${spec.studioLabel} connected"
                }
            }
            idCol.addView(tv(ctx, handleLine, 10.5f, CosmicTheme.INK_MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })

            if (spec.key == "google") {
                val chipsRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(ctx, 4), 0, 0)
                }
                fun svcChip(icon: String, colHex: Int, lbl: String) = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, dp(ctx, 7), 0)
                    addView(IconView(ctx, icon, colHex), LinearLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11)).apply { marginEnd = dp(ctx, 3) })
                    addView(tv(ctx, lbl, 9.5f, CosmicTheme.INK_DARK, true))
                }
                chipsRow.addView(svcChip("folder", 0xFF16A34A.toInt(), "Drive"))
                chipsRow.addView(svcChip("mail", 0xFFDC2626.toInt(), "Gmail"))
                chipsRow.addView(svcChip("calendar", 0xFF1A6BFF.toInt(), "Calendar"))
                idCol.addView(chipsRow)
            } else {
                idCol.addView(tv(ctx, meta.bio.ifBlank { spec.bioFallback }, 9.5f, CosmicTheme.INK_MUTED).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(ctx, 2), 0, 0)
                })
            }
            topProfile.addView(idCol, LinearLayout.LayoutParams(0, -2, 1.15f).apply { marginEnd = dp(ctx, 6) })

            // Real Metrics Column (3 columns)
            val statsGrid = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            fun metricBox(value: String, label: String) = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(ctx, 4), 0, dp(ctx, 4), 0)
                val shown = value.ifBlank { "—" }
                addView(tv(ctx, shown, 13.5f, if (value.isNotBlank()) CosmicTheme.INK_DARK else CosmicTheme.INK_MUTED, true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                })
                addView(tv(ctx, label, 8.5f, CosmicTheme.INK_MUTED).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                })
            }
            statsGrid.addView(metricBox(meta.m1, spec.statLabels.first), LinearLayout.LayoutParams(0, -2, 1f))
            statsGrid.addView(metricBox(meta.m2, spec.statLabels.second), LinearLayout.LayoutParams(0, -2, 1f))
            statsGrid.addView(metricBox(meta.m3, spec.statLabels.third), LinearLayout.LayoutParams(0, -2, 1f))
            topProfile.addView(statsGrid, LinearLayout.LayoutParams(0, -2, 1.15f))

            profileCard.addView(topProfile, LinearLayout.LayoutParams(-1, -2))

            // Sub-row: if stats haven't populated yet, guide user cleanly + Studio pill button
            val footRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(ctx, 6), 0, 0)
            }
            val missingStats = meta.m1.isBlank() && meta.m2.isBlank() && meta.m3.isBlank()
            footRow.addView(
                tv(
                    ctx,
                    if (missingStats) "Tap Sync Now or open Studio to load live stats"
                    else "Live data synced from your ${spec.title} session",
                    9f,
                    CosmicTheme.INK_MUTED
                ).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) }
            )
            val studioChip = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(ctx, 48)
                background = CosmicTheme.pillChip(ctx, 0xFFF7FAFF.toInt(), 0xFFD0E1FA.toInt(), 11)
                setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5))
                contentDescription = "Open ${spec.chipLabel} in ULTRON Browser"
                setOnClickListener {
                    onOpenStudioInBrowser(WebSessionChecker.studioUrl(spec.key))
                    Toast.makeText(ctx, "Opening ${spec.chipLabel} in Browser...", Toast.LENGTH_SHORT).show()
                }
                addView(ConnectorLogoView(ctx, spec.key), LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply { marginEnd = dp(ctx, 6) })
                addView(tv(ctx, spec.chipLabel, 10f, CosmicTheme.INK_DARK, true))
            }.cosmicPress()
            footRow.addView(studioChip, LinearLayout.LayoutParams(-2, -2))
            profileCard.addView(footRow, LinearLayout.LayoutParams(-1, -2))
        } else {
            // Clean Not-Connected State
            val emptyTop = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            emptyTop.addView(ConnectorLogoView(ctx, spec.key), LinearLayout.LayoutParams(dp(ctx, 42), dp(ctx, 42)).apply { marginEnd = dp(ctx, 12) })
            val emptyInfo = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            emptyInfo.addView(tv(ctx, "Connect your ${spec.title} account", 13.5f, CosmicTheme.INK_DARK, true))
            emptyInfo.addView(
                tv(
                    ctx,
                    "Sign in inside ULTRON's secure web portal — your real name, followers, likes & stats will sync automatically.",
                    10f,
                    CosmicTheme.INK_MUTED
                )
            )
            emptyTop.addView(emptyInfo, LinearLayout.LayoutParams(0, -2, 1f))
            profileCard.addView(emptyTop, LinearLayout.LayoutParams(-1, -2))
        }

        col.addView(profileCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // 4. 3 Permission / Capability Cards with Frost-Blue ON/OFF Switches
        for (cap in ConnectorPermissions.capsFor(spec.key)) {
            val enabled = ConnectorPermissions.isEnabled(spec.key, cap.key)
            val capRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(ctx, 14, 0xFFD4E3FA.toInt(), Color.WHITE)
                setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
                elevation = dp(ctx, 2).toFloat()
            }
            val icWrap = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(cap.iconBg)
                }
                addView(IconView(ctx, cap.icon, cap.iconColor), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)))
            }
            capRow.addView(icWrap, LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)).apply { marginEnd = dp(ctx, 11) })

            val capTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            capTxt.addView(tv(ctx, cap.title, 12.5f, CosmicTheme.INK_DARK, true))
            capTxt.addView(tv(ctx, cap.subtitle, 10f, CosmicTheme.INK_MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            capRow.addView(capTxt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })

            capRow.addView(
                makeTogglePill(ctx, enabled, cap.title) { newVal ->
                    ConnectorPermissions.setEnabled(spec.key, cap.key, newVal)
                    Toast.makeText(ctx, "${cap.title}: ${if (newVal) "ON" else "OFF"}", Toast.LENGTH_SHORT).show()
                    onRefresh()
                }
            )
            col.addView(capRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })
        }

        // 5. Bottom Action Buttons (Sync Now + Disconnect, OR Connect + Open Website)
        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 12), dp(ctx, 4), dp(ctx, 12), dp(ctx, 4))
        }
        if (connected) {
            val syncBtn = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(ctx, 48)
                setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xFF3188FF.toInt(), 0xFF0B5BE0.toInt())
                ).apply { cornerRadius = dp(ctx, 18).toFloat() }
                elevation = dp(ctx, 4).toFloat()
                contentDescription = "Sync ${spec.title} Now"
                setOnClickListener {
                    if (isSyncingThis) return@setOnClickListener
                    Toast.makeText(ctx, "Syncing ${spec.title} stats...", Toast.LENGTH_SHORT).show()
                    ConnectorSyncEngine.syncProvider(ctx, spec.key) { ok, msg ->
                        if (ok) Toast.makeText(ctx, "✓ ${spec.title} synced", Toast.LENGTH_SHORT).show()
                        else Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                        onRefresh()
                    }
                    onRefresh()
                }
                addView(IconView(ctx, "refresh", Color.WHITE), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginEnd = dp(ctx, 7) })
                addView(tv(ctx, if (isSyncingThis) "Syncing..." else "Sync Now", 12.5f, Color.WHITE, true))
            }.cosmicPress()
            btnRow.addView(syncBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 12) })

            val disBtn = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(ctx, 48)
                setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
                background = CosmicTheme.whiteCard(ctx, 18, 0xFFF3B5B5.toInt(), 0xFFFFFBFB.toInt())
                elevation = dp(ctx, 2).toFloat()
                contentDescription = "Disconnect ${spec.title}"
                setOnClickListener {
                    AlertDialog.Builder(ctx)
                        .setTitle("Disconnect ${spec.title}?")
                        .setMessage("Remove ${spec.title} session and synced stats from ULTRON?")
                        .setPositiveButton("Disconnect") { _, _ ->
                            when (spec.key) {
                                "google" -> GoogleOAuthManager.disconnect()
                                "facebook" -> FacebookPageConnector.disconnect()
                                "instagram" -> InstagramConnector.disconnect()
                                "tiktok" -> TikTokConnector.disconnect()
                            }
                            WebSessionChecker.clearWebSession(spec.key)
                            CloudAuthManager.setCloudProviderConnected(spec.key, false)
                            ConnectorMetaStore.clear(ctx, spec.key)
                            Toast.makeText(ctx, "${spec.title} disconnected", Toast.LENGTH_SHORT).show()
                            onRefresh()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                addView(IconView(ctx, "disconnect", 0xFFDC2626.toInt()), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginEnd = dp(ctx, 7) })
                addView(tv(ctx, "Disconnect", 12.5f, 0xFFDC2626.toInt(), true))
            }.cosmicPress()
            btnRow.addView(disBtn, LinearLayout.LayoutParams(0, -2, 1f))
        } else {
            val connectBtn = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(ctx, 48)
                setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xFF3188FF.toInt(), 0xFF0B5BE0.toInt())
                ).apply { cornerRadius = dp(ctx, 18).toFloat() }
                elevation = dp(ctx, 4).toFloat()
                contentDescription = "Connect ${spec.title} to ULTRON"
                setOnClickListener {
                    ConnectorSyncEngine.openWebConnectDialog(
                        ctx = ctx,
                        providerKey = spec.key,
                        title = spec.title,
                        studioLabel = spec.studioLabel,
                        onConnected = { onRefresh() },
                        onFallbackInAppBrowser = onOpenStudioInBrowser
                    )
                }
                addView(IconView(ctx, "link", Color.WHITE), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginEnd = dp(ctx, 7) })
                addView(tv(ctx, "Connect ${spec.title}", 12.5f, Color.WHITE, true))
            }.cosmicPress()
            btnRow.addView(connectBtn, LinearLayout.LayoutParams(0, -2, 1.2f).apply { marginEnd = dp(ctx, 10) })

            val webBtn = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(ctx, 48)
                setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
                background = CosmicTheme.whiteCard(ctx, 18, 0xFFC7DAFA.toInt(), Color.WHITE)
                contentDescription = "Open ${spec.title} in ULTRON Browser"
                setOnClickListener {
                    onOpenStudioInBrowser(WebSessionChecker.loginUrl(spec.key))
                    Toast.makeText(ctx, "Opening ${spec.title} in Browser...", Toast.LENGTH_SHORT).show()
                }
                addView(IconView(ctx, "monitor", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
                addView(tv(ctx, "In Panel", 11f, CosmicTheme.ROYAL_BLUE, true))
            }.cosmicPress()
            btnRow.addView(webBtn, LinearLayout.LayoutParams(0, -2, 0.85f).apply { marginEnd = dp(ctx, 8) })

            val realBtn = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(ctx, 48)
                setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
                background = CosmicTheme.whiteCard(ctx, 18, 0xFFB8D4FA.toInt(), 0xFFEEF5FF.toInt())
                contentDescription = "Open real ${spec.title} website in external browser"
                setOnClickListener {
                    try {
                        ctx.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(WebSessionChecker.studioUrl(spec.key)))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (_: Throwable) {
                        Toast.makeText(ctx, "External browser open nahi ho saka", Toast.LENGTH_SHORT).show()
                    }
                }
                addView(IconView(ctx, "globe", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
                addView(tv(ctx, "Real Site", 11f, CosmicTheme.ROYAL_BLUE, true))
            }.cosmicPress()
            btnRow.addView(realBtn, LinearLayout.LayoutParams(0, -2, 0.85f))
        }
        col.addView(btnRow, LinearLayout.LayoutParams(-1, -2))

        // 6. Footer line
        val foot = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(ctx, 3), 0, 0)
        }
        foot.addView(View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (connected) 0xFF22C55E.toInt() else 0xFF94A3B8.toInt())
            }
        }, LinearLayout.LayoutParams(dp(ctx, 6), dp(ctx, 6)).apply { marginEnd = dp(ctx, 5) })
        val syncText = if (connected) {
            "Last synced: ${ConnectorMetaStore.formatLastSynced(meta.lastSyncAt)}  •  Secure In-App Session"
        } else {
            "Not linked yet  •  Native mobile app redirects blocked"
        }
        foot.addView(tv(ctx, syncText, 9.5f, CosmicTheme.INK_MUTED))
        col.addView(foot, LinearLayout.LayoutParams(-2, -2))

        return scroll
    }
}
