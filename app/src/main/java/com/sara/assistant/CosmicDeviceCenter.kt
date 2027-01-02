package com.sara.assistant

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import com.sara.assistant.security.SecureVault
import com.sara.assistant.security.SecurityUtils
import com.sara.assistant.workstation.WorkstationManager
import com.sara.assistant.workstation.WorkstationStatus
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shared Frost-White components for Device Center screens.
 */
object CosmicDeviceUi {

    fun dp(ctx: Context, v: Int) = CosmicTheme.dp(ctx, v)

    fun tv(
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

    fun badgePill(
        ctx: Context,
        txt: String,
        fill: Int,
        stroke: Int,
        textColor: Int,
        leadingIcon: String? = null,
        dotColor: Int? = null
    ): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(ctx, fill, stroke, 12)
            setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
            if (dotColor != null) {
                addView(View(ctx).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(dotColor)
                    }
                }, LinearLayout.LayoutParams(dp(ctx, 7), dp(ctx, 7)).apply { marginEnd = dp(ctx, 5) })
            }
            if (leadingIcon != null) {
                addView(IconView(ctx, leadingIcon, textColor), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply {
                    marginEnd = dp(ctx, 4)
                })
            }
            addView(tv(ctx, txt, 11f, textColor, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
    }

    fun toggleSwitch(
        ctx: Context,
        on: Boolean,
        large: Boolean = false,
        onToggle: (Boolean) -> Unit
    ): LinearLayout {
        val w = dp(ctx, if (large) 76 else 56)
        val h = dp(ctx, if (large) 34 else 26)
        val thumbSize = dp(ctx, if (large) 26 else 20)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumWidth = dp(ctx, 48)
            minimumHeight = dp(ctx, 48)
            setPadding(dp(ctx, 3), dp(ctx, 3), dp(ctx, 3), dp(ctx, 3))
            isClickable = true
            isFocusable = true
            contentDescription = if (on) "Turn off" else "Turn on"
            cosmicPress()
            background = GradientDrawable().apply {
                cornerRadius = (h / 2f)
                if (on) {
                    colors = intArrayOf(0xFF2888FF.toInt(), 0xFF105CE8.toInt())
                    orientation = GradientDrawable.Orientation.LEFT_RIGHT
                    setStroke(dp(ctx, 1), 0xAA88CEFF.toInt())
                } else {
                    setColor(0xFFE4ECF8.toInt())
                    setStroke(dp(ctx, 1), 0xFFC5D5EE.toInt())
                }
            }

            val label = tv(
                ctx,
                if (on) "ON" else "OFF",
                if (large) 12.5f else 10f,
                if (on) Color.WHITE else CosmicTheme.INK_MUTED,
                true
            ).apply {
                gravity = Gravity.CENTER
            }
            val thumb = View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                    setStroke(dp(ctx, 1), if (on) 0x55105CE8 else 0x55A0B2CC)
                }
                elevation = dp(ctx, 2).toFloat()
            }

            val lpLabel = LinearLayout.LayoutParams(0, -2, 1f)
            val lpThumb = LinearLayout.LayoutParams(thumbSize, thumbSize)
            if (on) {
                addView(label, lpLabel)
                addView(thumb, lpThumb)
            } else {
                addView(thumb, lpThumb)
                addView(label, lpLabel)
            }

            setOnClickListener { onToggle(!on) }
        }.let { pill ->
            // Keep exact crisp pill dimensions inside a 48dp accessible hit frame
            LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                minimumWidth = maxOf(w, dp(ctx, 48))
                minimumHeight = dp(ctx, 48)
                isClickable = true
                isFocusable = true
                contentDescription = pill.contentDescription
                addView(pill.apply {
                    minimumWidth = 0
                    minimumHeight = 0
                    isClickable = false
                    isFocusable = false
                }, LinearLayout.LayoutParams(w, h))
                setOnClickListener { onToggle(!on) }
                cosmicPress()
            }
        }
    }

    fun breadcrumbBar(
        ctx: Context,
        section: String,
        current: String,
        currentIcon: String? = null,
        onBack: () -> Unit,
        rightBadge: View? = null
    ): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(ctx, 4))

            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(ctx, 48)
                setPadding(dp(ctx, 2), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
                isClickable = true
                isFocusable = true
                contentDescription = "Back to $section"
                cosmicPress()
                addView(IconView(ctx, "phone", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply {
                    marginEnd = dp(ctx, 5)
                })
                addView(tv(ctx, section, 12.5f, 0xFF1D62E8.toInt(), true))
                addView(tv(ctx, "  ›  ", 13f, CosmicTheme.INK_MUTED, true))
                if (currentIcon != null) {
                    addView(IconView(ctx, currentIcon, 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply {
                        marginEnd = dp(ctx, 5)
                    })
                }
                addView(tv(ctx, current, 12.5f, CosmicTheme.INK_DARK, true))
                setOnClickListener { onBack() }
            }, LinearLayout.LayoutParams(0, -2, 1f))

            if (rightBadge != null) addView(rightBadge)
        }
    }

    fun iconTile(
        ctx: Context,
        icon: String,
        bgColor: Int,
        iconColor: Int = Color.WHITE,
        sizeDp: Int = 36,
        strokeColor: Int = 0x22FFFFFF
    ): FrameLayout {
        return FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(ctx, 11).toFloat()
                setColor(bgColor)
                setStroke(dp(ctx, 1), strokeColor)
            }
            addView(IconView(ctx, icon, iconColor), FrameLayout.LayoutParams(dp(ctx, sizeDp - 14), dp(ctx, sizeDp - 14), Gravity.CENTER))
        }
    }

    fun primaryBlueButton(
        ctx: Context,
        icon: String,
        label: String,
        testTag: String = "",
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 48)
            background = CosmicTheme.blueButton(ctx, 20)
            setPadding(dp(ctx, 16), dp(ctx, 9), dp(ctx, 18), dp(ctx, 9))
            elevation = dp(ctx, 3).toFloat()
            isClickable = true
            isFocusable = true
            contentDescription = label
            tag = testTag
            cosmicPress()
            addView(IconView(ctx, icon, Color.WHITE), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)).apply {
                marginEnd = dp(ctx, 7)
            })
            addView(tv(ctx, label, 13.5f, Color.WHITE, true))
            setOnClickListener { onClick() }
        }
    }

    fun softOutlineButton(
        ctx: Context,
        icon: String,
        label: String,
        tint: Int = CosmicTheme.INK_DARK,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 48)
            background = CosmicTheme.pillChip(ctx, 0xFFF2F7FF.toInt(), 0xFFC7DAF5.toInt(), 20)
            setPadding(dp(ctx, 14), dp(ctx, 9), dp(ctx, 16), dp(ctx, 9))
            isClickable = true
            isFocusable = true
            contentDescription = label
            cosmicPress()
            addView(IconView(ctx, icon, 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply {
                marginEnd = dp(ctx, 6)
            })
            addView(tv(ctx, label, 12.5f, tint, true))
            setOnClickListener { onClick() }
        }
    }

    fun securityNoticeBanner(
        ctx: Context,
        title: String,
        subtitle: String,
        actionText: String? = null,
        onAction: (() -> Unit)? = null
    ): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(ctx, 0xFFFFF7E0.toInt(), 0xFFF3D283.toInt(), 12)
            setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9))

            // Warning triangle vector badge
            addView(FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFFEDA318.toInt())
                }
                addView(tv(ctx, "!", 12f, Color.WHITE, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)).apply { marginEnd = dp(ctx, 10) })

            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(ctx, title, 12f, 0xFF473308.toInt(), true))
                addView(tv(ctx, subtitle, 10.5f, 0xFF7B5D1C.toInt()).apply {
                    setPadding(0, dp(ctx, 1), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))

            if (actionText != null && onAction != null) {
                addView(tv(ctx, actionText, 11f, 0xFF1A6BFF.toInt(), true).apply {
                    minimumHeight = dp(ctx, 48)
                    gravity = Gravity.CENTER
                    setPadding(dp(ctx, 8), 0, dp(ctx, 2), 0)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onAction() }
                })
            } else {
                addView(IconView(ctx, "info", 0xFF8C6E2B.toInt()), LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)))
            }
        }
    }
}

/**
 * Cosmic Frost-White Device Center (Hub + Permissions + Accessibility + PC-Phone Bridge + Smart Home).
 */
object CosmicDeviceCenter {

    private fun dp(ctx: Context, v: Int) = CosmicDeviceUi.dp(ctx, v)
    private fun tv(ctx: Context, txt: String, sp: Float, col: Int, bold: Boolean = false) =
        CosmicDeviceUi.tv(ctx, txt, sp, col, bold)

    // ─── Canvas Artwork for Device Hub & Permissions & Accessibility ────────────

    class DeviceHeroArtView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val path = Path()
        private val t0 = System.nanoTime()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return
            val t = (System.nanoTime() - t0) / 1_000_000_000f
            val cx = w * 0.52f
            val cy = h * 0.50f
            val rMax = minOf(w, h) * 0.46f

            // Ambient cyan/blue halo
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(cx, cy, rMax, intArrayOf(0x363298FF, 0x003298FF), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, rMax, p)
            p.shader = null

            // Floating sleek smartphone tilted slightly
            c.save()
            val floatY = if (Store.b("anim", true)) sin(t * 1.9f) * (h * 0.025f) else 0f
            c.translate(0f, floatY)
            c.rotate(-6f, cx, cy)

            val pw = minOf(w, h) * 0.56f
            val ph = minOf(w, h) * 0.88f
            rect.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f)

            // Phone frame
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, intArrayOf(0xFF1E408E.toInt(), 0xFF0A1B46.toInt()), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(rect, pw * 0.16f, pw * 0.16f, p)
            p.shader = null

            // Screen inside phone
            val pad = pw * 0.07f
            rect.inset(pad, pad)
            p.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, intArrayOf(0xFF47B3FF.toInt(), 0xFF1B64EB.toInt()), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(rect, pw * 0.11f, pw * 0.11f, p)
            p.shader = null

            // Inner shield badge
            val sx = cx
            val sy = cy
            val sr = pw * 0.27f
            path.reset()
            path.moveTo(sx, sy - sr)
            path.lineTo(sx + sr * 0.82f, sy - sr * 0.62f)
            path.lineTo(sx + sr * 0.82f, sy + sr * 0.12f)
            path.cubicTo(sx + sr * 0.82f, sy + sr * 0.68f, sx + sr * 0.3f, sy + sr * 0.96f, sx, sy + sr * 1.06f)
            path.cubicTo(sx - sr * 0.3f, sy + sr * 0.96f, sx - sr * 0.82f, sy + sr * 0.68f, sx - sr * 0.82f, sy + sr * 0.12f)
            path.lineTo(sx - sr * 0.82f, sy - sr * 0.62f)
            path.close()
            p.style = Paint.Style.FILL
            p.color = 0xD8FFFFFF.toInt()
            c.drawPath(path, p)

            p.style = Paint.Style.STROKE
            p.strokeWidth = sr * 0.16f
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            p.color = 0xFF1868EC.toInt()
            c.drawLine(sx - sr * 0.28f, sy + sr * 0.05f, sx - sr * 0.06f, sy + sr * 0.28f, p)
            c.drawLine(sx - sr * 0.06f, sy + sr * 0.28f, sx + sr * 0.34f, sy - sr * 0.18f, p)
            c.restore()

            // Floating fingerprint & smart-home micro-chips
            drawMiniOrb(c, cx - rMax * 0.72f, cy + rMax * 0.08f, rMax * 0.22f, 0xFFEAF4FF.toInt())
            drawMiniOrb(c, cx + rMax * 0.76f, cy + rMax * 0.24f, rMax * 0.20f, 0xFFEAF4FF.toInt())

            if (isAttachedToWindow && windowVisibility == VISIBLE && Store.b("anim", true)) {
                postInvalidateDelayed(70L)
            }
        }

        private fun drawMiniOrb(c: Canvas, x: Float, y: Float, r: Float, fill: Int) {
            p.style = Paint.Style.FILL
            p.color = fill
            c.drawCircle(x, y, r, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = r * 0.12f
            p.color = 0xFF7CB8FF.toInt()
            c.drawCircle(x, y, r, p)
            c.drawCircle(x, y, r * 0.42f, p)
        }
    }

    class ShieldOrbArtView(ctx: Context, private val checkStyle: Boolean = true) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rect = RectF()
        private val dash = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        private val t0 = System.nanoTime()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return
            val t = (System.nanoTime() - t0) / 1_000_000_000f
            val cx = w * 0.5f
            val cy = h * 0.5f
            val r = minOf(w, h) * 0.45f

            // Ambient blue orbital glow
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(cx, cy, r, intArrayOf(0x4545A6FF, 0x0045A6FF), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
            p.shader = null

            // Tilted orbital rings
            p.style = Paint.Style.STROKE
            p.strokeWidth = r * 0.035f
            p.color = 0x77409CFF.toInt()
            c.drawCircle(cx, cy, r * 0.78f, p)

            p.pathEffect = dash
            p.color = 0xAA3CB8FF.toInt()
            c.save()
            c.rotate(if (Store.b("anim", true)) (t * 24f) % 360f else 0f, cx, cy)
            rect.set(cx - r * 0.88f, cy - r * 0.52f, cx + r * 0.88f, cy + r * 0.52f)
            c.drawOval(rect, p)
            c.restore()
            p.pathEffect = null

            // 3D glossy blue Shield
            val sr = r * 0.54f
            path.reset()
            path.moveTo(cx, cy - sr)
            path.lineTo(cx + sr * 0.84f, cy - sr * 0.64f)
            path.lineTo(cx + sr * 0.84f, cy + sr * 0.14f)
            path.cubicTo(cx + sr * 0.84f, cy + sr * 0.70f, cx + sr * 0.28f, cy + sr * 0.96f, cx, cy + sr * 1.06f)
            path.cubicTo(cx - sr * 0.28f, cy + sr * 0.96f, cx - sr * 0.84f, cy + sr * 0.70f, cx - sr * 0.84f, cy + sr * 0.14f)
            path.lineTo(cx - sr * 0.84f, cy - sr * 0.64f)
            path.close()

            p.style = Paint.Style.FILL
            p.shader = LinearGradient(cx - sr, cy - sr, cx + sr, cy + sr, intArrayOf(0xFF4FB8FF.toInt(), 0xFF1254DB.toInt()), null, Shader.TileMode.CLAMP)
            c.drawPath(path, p)
            p.shader = null

            p.style = Paint.Style.STROKE
            p.strokeWidth = r * 0.04f
            p.color = 0xCCFFFFFF.toInt()
            c.drawPath(path, p)

            if (checkStyle) {
                p.strokeWidth = r * 0.095f
                p.strokeCap = Paint.Cap.ROUND
                p.strokeJoin = Paint.Join.ROUND
                p.color = Color.WHITE
                c.drawLine(cx - sr * 0.30f, cy + sr * 0.04f, cx - sr * 0.06f, cy + sr * 0.28f, p)
                c.drawLine(cx - sr * 0.06f, cy + sr * 0.28f, cx + sr * 0.36f, cy - sr * 0.18f, p)
            }

            // Orbiting micro dots
            p.style = Paint.Style.FILL
            p.color = 0xFF288CFF.toInt()
            val ang = if (Store.b("anim", true)) t * 1.6f else 0.7f
            c.drawCircle(cx + cos(ang) * r * 0.82f, cy + sin(ang) * r * 0.44f, r * 0.055f, p)

            if (isAttachedToWindow && windowVisibility == VISIBLE && Store.b("anim", true)) {
                postInvalidateDelayed(65L)
            }
        }
    }

    class AccessibilityPhonePreviewView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val arrow = Path()
        private val t0 = System.nanoTime()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 8f || h <= 8f) return
            val t = (System.nanoTime() - t0) / 1_000_000_000f

            val frameW = minOf(w * 0.82f, h * 0.56f)
            val frameH = h * 0.94f
            val left = (w - frameW) / 2f
            val top = (h - frameH) / 2f
            rect.set(left, top, left + frameW, top + frameH)

            // Phone outer dark bezel
            p.style = Paint.Style.FILL
            p.color = 0xFF152544.toInt()
            c.drawRoundRect(rect, frameW * 0.14f, frameW * 0.14f, p)

            // Inner screen
            val bezel = frameW * 0.055f
            rect.inset(bezel, bezel)
            p.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, intArrayOf(0xFFF6FAFF.toInt(), 0xFFDCEBFF.toInt()), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(rect, frameW * 0.10f, frameW * 0.10f, p)
            p.shader = null

            // Dynamic island / notch
            p.color = 0xFF152544.toInt()
            val nw = frameW * 0.28f
            c.drawRoundRect(RectF(left + frameW / 2f - nw / 2f, top + bezel * 1.45f, left + frameW / 2f + nw / 2f, top + bezel * 2.5f), nw, nw, p)

            val cx = rect.centerX()
            val accOn = SaraAccessibilityService.inst != null

            // AIRA header & status dot
            p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.DEFAULT_BOLD
            p.textSize = frameW * 0.11f
            p.color = CosmicTheme.INK_DARK
            c.drawText("AIRA", cx, rect.top + frameH * 0.13f, p)

            p.textSize = frameW * 0.072f
            p.color = if (accOn) 0xFF199E54.toInt() else 0xFF6B7FA6.toInt()
            c.drawText(if (accOn) "• Accessibility Active" else "• Tap ON to Enable", cx, rect.top + frameH * 0.19f, p)

            // Center Accessibility icon orb
            val orbY = rect.top + frameH * 0.32f
            val orbR = frameW * 0.16f
            p.shader = RadialGradient(cx, orbY, orbR * 1.4f, intArrayOf(0x553B96FF, 0x003B96FF), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, orbY, orbR * 1.4f, p)
            p.shader = null
            p.color = 0xFF2882FF.toInt()
            c.drawCircle(cx, orbY, orbR, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = orbR * 0.14f
            p.color = Color.WHITE
            c.drawCircle(cx, orbY - orbR * 0.36f, orbR * 0.13f, p)
            c.drawLine(cx - orbR * 0.44f, orbY - orbR * 0.06f, cx + orbR * 0.44f, orbY - orbR * 0.06f, p)
            c.drawLine(cx, orbY - orbR * 0.06f, cx, orbY + orbR * 0.25f, p)
            c.drawLine(cx, orbY + orbR * 0.25f, cx - orbR * 0.26f, orbY + orbR * 0.54f, p)
            c.drawLine(cx, orbY + orbR * 0.25f, cx + orbR * 0.26f, orbY + orbR * 0.54f, p)

            // 4 live mini capability bars reflecting Store flags
            val items = listOf(
                "Screen Reading" to Store.b("acc_screen_read", true),
                "Auto Click" to Store.b("acc_auto_click", true),
                "Type Text" to Store.b("acc_type_text", true),
                "Cursor" to Store.b("acc_cursor", true)
            )
            var rowY = rect.top + frameH * 0.46f
            val rowH = frameH * 0.092f
            val rowGap = frameH * 0.022f
            val rowL = rect.left + frameW * 0.08f
            val rowR = rect.right - frameW * 0.08f

            var targetX = rowR - frameW * 0.22f
            var targetY = rowY + rowH * 1.5f
            for ((idx, item) in items.withIndex()) {
                val rBox = RectF(rowL, rowY, rowR, rowY + rowH)
                p.style = Paint.Style.FILL
                p.color = Color.WHITE
                c.drawRoundRect(rBox, rowH * 0.35f, rowH * 0.35f, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.5f
                p.color = 0xFFD0E2FA.toInt()
                c.drawRoundRect(rBox, rowH * 0.35f, rowH * 0.35f, p)

                p.style = Paint.Style.FILL
                p.textAlign = Paint.Align.LEFT
                p.typeface = Typeface.DEFAULT
                p.textSize = frameW * 0.07f
                p.color = CosmicTheme.INK_DARK
                c.drawText(item.first, rowL + frameW * 0.08f, rowY + rowH * 0.65f, p)

                val pillW = frameW * 0.19f
                val pillH = rowH * 0.60f
                val pillL = rowR - pillW - frameW * 0.05f
                val pillT = rowY + (rowH - pillH) / 2f
                p.color = if (item.second) 0xFF19A858.toInt() else 0xFFB8C7DC.toInt()
                c.drawRoundRect(RectF(pillL, pillT, pillL + pillW, pillT + pillH), pillH / 2f, pillH / 2f, p)
                if (idx == 1) {
                    targetX = cx + frameW * 0.11f
                    targetY = rowY + rowH * 0.5f
                }
                rowY += rowH + rowGap
            }

            // Animated cursor + ripple when Cursor toggle is ON
            if (Store.b("acc_cursor", true)) {
                val animOn = Store.b("anim", true)
                val driftX = if (animOn) cos(t * 1.8f) * frameW * 0.08f else 0f
                val driftY = if (animOn) sin(t * 2.1f) * frameH * 0.05f else 0f
                val px = targetX + driftX
                val py = targetY + driftY

                val pulse = if (animOn) ((t * 1.4f) % 1f) else 0.4f
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.4f
                p.color = 0xFF2896FF.toInt()
                p.alpha = ((1f - pulse) * 210).toInt().coerceIn(20, 220)
                c.drawCircle(px, py, frameW * (0.04f + pulse * 0.14f), p)
                p.alpha = 255

                val s = frameW * 0.011f
                arrow.reset()
                arrow.moveTo(px, py)
                arrow.lineTo(px, py + 15f * s)
                arrow.lineTo(px + 4.5f * s, py + 11.5f * s)
                arrow.lineTo(px + 8f * s, py + 17.5f * s)
                arrow.lineTo(px + 10.5f * s, py + 16f * s)
                arrow.lineTo(px + 7f * s, py + 10f * s)
                arrow.lineTo(px + 12f * s, py + 9.5f * s)
                arrow.close()
                p.style = Paint.Style.FILL
                p.color = 0xFF1A6BFF.toInt()
                c.drawPath(arrow, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f
                p.color = Color.WHITE
                c.drawPath(arrow, p)
            }

            if (isAttachedToWindow && windowVisibility == VISIBLE && Store.b("anim", true)) {
                postInvalidateDelayed(55L)
            }
        }
    }

    // ─── Permission Checks Helper ──────────────────────────────────────────────

    private fun hasPerm(ctx: Context, perm: String): Boolean =
        ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    private fun hasNotifPerm(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || hasPerm(ctx, "android.permission.POST_NOTIFICATIONS")

    private fun hasStorageAccess(ctx: Context): Boolean {
        val mediaGranted = if (Build.VERSION.SDK_INT >= 33) {
            hasPerm(ctx, Manifest.permission.READ_MEDIA_IMAGES) || hasPerm(ctx, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            hasPerm(ctx, Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        return mediaGranted || Store.b("storage_picker_ready", false)
    }

    private fun countGrantedPermissions(ctx: Context): Int {
        var count = 0
        if (hasPerm(ctx, Manifest.permission.RECORD_AUDIO)) count++
        if (hasPerm(ctx, Manifest.permission.CAMERA)) count++
        if (hasStorageAccess(ctx)) count++
        if (hasNotifPerm(ctx)) count++
        if (hasPerm(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)) count++
        return count
    }

    private fun countSmartHomeDevices(): Int {
        return try {
            val raw = Store.s("smarthome_devices_json", "[]")
            if (raw.isBlank()) 0 else JSONArray(raw).length()
        } catch (_: Throwable) { 0 }
    }

    // ─── 1. DEVICE MAIN (7 FUNCTIONS) ──────────────────────────────────────────

    fun buildMain(
        ctx: Context,
        onNavigate: (String) -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 6))
        }

        // Top Header with Phone+Shield artwork to the right (matching Device_main_7_functions)
        val heroRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 4), 0, dp(ctx, 4), dp(ctx, 6))
        }

        val heroLeft = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val pillDividerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pillDividerRow.addView(View(ctx).apply { setBackgroundColor(0xFFC5D8F5.toInt()) }, LinearLayout.LayoutParams(0, dp(ctx, 1).coerceAtLeast(1), 1f))
        pillDividerRow.addView(
            CosmicDeviceUi.badgePill(ctx, "DEVICE", 0xFFEAF3FF.toInt(), 0xFFB8D4FA.toInt(), 0xFF1A6BFF.toInt(), leadingIcon = "phone"),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(ctx, 8); marginEnd = dp(ctx, 8) }
        )
        pillDividerRow.addView(View(ctx).apply { setBackgroundColor(0xFFC5D8F5.toInt()) }, LinearLayout.LayoutParams(0, dp(ctx, 1).coerceAtLeast(1), 1f))
        heroLeft.addView(pillDividerRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 2) })
        heroLeft.addView(tv(ctx, "Device", 26f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        heroLeft.addView(tv(ctx, "7 functions • phone control and safety", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(ctx, 1), 0, dp(ctx, 2))
        })

        heroRow.addView(heroLeft, LinearLayout.LayoutParams(0, -2, 1f))
        heroRow.addView(DeviceHeroArtView(ctx), LinearLayout.LayoutParams(dp(ctx, 96), dp(ctx, 84)).apply {
            marginStart = dp(ctx, 6)
        })
        col.addView(heroRow)

        val grantedPerms = countGrantedPermissions(ctx)
        val accOn = SaraAccessibilityService.inst != null
        val faceOn = Store.b("face_lock_on", false) || Store.b("fingerprint_lock_on", false) || Privacy.locked()
        val visionOn = Store.b("vision", true) && !Privacy.locked()
        val bridgeOn = WorkstationManager.remote.isConfigured() || WorkstationManager.currentSession?.status == WorkstationStatus.RUNNING
        val smartCount = countSmartHomeDevices()
        val privProtected = !Privacy.locked() && Store.b("priv_protected_apps_on", true)

        data class DeviceCardItem(
            val num: Int,
            val icon: String,
            val title: String,
            val sub: String,
            val route: String,
            val primaryBadgeText: String,
            val primaryBadgeGreen: Boolean,
            val primaryBadgeBlue: Boolean = false,
            val extraWarning: String? = null
        )

        val items = listOf(
            DeviceCardItem(
                num = 1,
                icon = "shield",
                title = "Permissions",
                sub = "App access & notification control",
                route = "perms",
                primaryBadgeText = if (grantedPerms >= 3) "Granted" else "$grantedPerms/5 On",
                primaryBadgeGreen = grantedPerms >= 3
            ),
            DeviceCardItem(
                num = 2,
                icon = "access",
                title = "Accessibility",
                sub = "Control gestures & automation",
                route = "dev_accessibility",
                primaryBadgeText = if (accOn) "Enabled" else "Off",
                primaryBadgeGreen = accOn
            ),
            DeviceCardItem(
                num = 3,
                icon = "face_scan",
                title = "Face / Fingerprint Lock",
                sub = "Biometric unlock for secure access",
                route = "dev_facelock",
                primaryBadgeText = if (faceOn) "Active" else "NEW",
                primaryBadgeGreen = faceOn,
                primaryBadgeBlue = !faceOn
            ),
            DeviceCardItem(
                num = 4,
                icon = "eye_scan",
                title = "Screenshot Vision",
                sub = "Capture & analyze screen content",
                route = "dev_vision",
                primaryBadgeText = if (visionOn) "Active" else "Paused",
                primaryBadgeGreen = visionOn,
                extraWarning = "Pattern PIN blocked"
            ),
            DeviceCardItem(
                num = 5,
                icon = "bridge",
                title = "PC-Phone Bridge",
                sub = "Seamless link between PC & phone",
                route = "dev_bridge",
                primaryBadgeText = if (bridgeOn) "Linked" else "NEW",
                primaryBadgeGreen = bridgeOn,
                primaryBadgeBlue = !bridgeOn
            ),
            DeviceCardItem(
                num = 6,
                icon = "home",
                title = "Smart Home",
                sub = "Control lights, locks & devices",
                route = "dev_smarthome",
                primaryBadgeText = if (smartCount > 0) "$smartCount Linked" else "NEW",
                primaryBadgeGreen = smartCount > 0,
                primaryBadgeBlue = smartCount == 0
            ),
            DeviceCardItem(
                num = 7,
                icon = "lock",
                title = "Privacy Dashboard",
                sub = "Review data & permissions",
                route = "set_priv",
                primaryBadgeText = if (Privacy.locked()) "Locked" else if (privProtected) "On" else "Custom",
                primaryBadgeGreen = !Privacy.locked()
            )
        )

        for (item in items) {
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(ctx, 56)
                background = CosmicTheme.whiteCard(ctx, 14, 0xFFD4E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 12), dp(ctx, 7))
                elevation = dp(ctx, 2).toFloat()
                isClickable = true
                isFocusable = true
                contentDescription = "${item.title}: ${item.sub}"
                tag = "device_card_${item.route}"
                cosmicPress()
                setOnClickListener { onNavigate(item.route) }
            }

            // Number circle
            card.addView(FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFFE7F1FF.toInt())
                    setStroke(dp(ctx, 1), 0xFFB8D6FF.toInt())
                }
                addView(tv(ctx, item.num.toString(), 12.5f, 0xFF1A6BFF.toInt(), true).apply {
                    gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 26)).apply { marginEnd = dp(ctx, 8) })

            // Function icon badge
            card.addView(
                CosmicDeviceUi.iconTile(ctx, item.icon, 0xFFEEF5FF.toInt(), 0xFF1A6BFF.toInt(), 32, 0xFFD0E3FC.toInt()),
                LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)).apply { marginEnd = dp(ctx, 10) }
            )

            // Title & subtitle
            card.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(ctx, item.title, 13.5f, CosmicTheme.INK_DARK, true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(tv(ctx, item.sub, 10.5f, CosmicTheme.INK_MUTED).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })

            // Status pills & chevron
            val rightCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            when {
                item.primaryBadgeBlue -> {
                    rightCol.addView(
                        CosmicDeviceUi.badgePill(ctx, item.primaryBadgeText, 0xFF1B6BFF.toInt(), 0xFF429CFF.toInt(), Color.WHITE)
                    )
                }
                item.primaryBadgeGreen -> {
                    rightCol.addView(
                        CosmicDeviceUi.badgePill(ctx, item.primaryBadgeText, 0xFFDFF7EA.toInt(), 0xFF9EE0BC.toInt(), 0xFF147E44.toInt(), leadingIcon = "check")
                    )
                }
                else -> {
                    rightCol.addView(
                        CosmicDeviceUi.badgePill(ctx, item.primaryBadgeText, 0xFFEEF3FB.toInt(), 0xFFCBD8ED.toInt(), CosmicTheme.INK_MUTED)
                    )
                }
            }
            if (item.extraWarning != null) {
                rightCol.addView(
                    CosmicDeviceUi.badgePill(ctx, item.extraWarning, 0xFFFFF2D6.toInt(), 0xFFF2CD7A.toInt(), 0xFF8C5D0D.toInt(), leadingIcon = "lock"),
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(ctx, 6) }
                )
            }
            rightCol.addView(IconView(ctx, "chev", 0xFF2874FF.toInt()), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)).apply {
                marginStart = dp(ctx, 6)
            })
            card.addView(rightCol)

            col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })
        }

        scroll.addView(col)
        return scroll
    }

    // ─── 2. PERMISSIONS SCREEN ─────────────────────────────────────────────────

    fun buildPermissions(
        ctx: Context,
        onBack: () -> Unit,
        onRequestPermission: (String) -> Unit,
        onOpenAppDetails: () -> Unit,
        onOpenNotificationSettings: () -> Unit,
        onOpenStoragePicker: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 6))
        }

        col.addView(
            CosmicDeviceUi.breadcrumbBar(
                ctx,
                section = "Device",
                current = "Permissions",
                currentIcon = "shield",
                onBack = onBack,
                rightBadge = CosmicDeviceUi.badgePill(ctx, "Secure & Private", 0xFFEAF3FF.toInt(), 0xFFBBD6FC.toInt(), 0xFF1A6BFF.toInt(), leadingIcon = "shield")
            )
        )

        // Hero Row (Title + Subtitle left, Glowing 3D Shield Orb right)
        val hero = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 8))
        }
        val titleCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(tv(ctx, "Permissions", 25f, CosmicTheme.INK_DARK, true))
        val grantedAll = countGrantedPermissions(ctx) >= 4
        titleRow.addView(FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (grantedAll) 0xFF28C86E.toInt() else 0xFF1A6BFF.toInt())
            }
            addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 24), dp(ctx, 24)).apply { marginStart = dp(ctx, 10) })
        titleCol.addView(titleRow)
        titleCol.addView(tv(ctx, "Allow AIRA to access your device features\nto work better for you.", 12f, CosmicTheme.INK_MUTED).apply {
            setPadding(0, dp(ctx, 4), 0, 0)
        })
        hero.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(ShieldOrbArtView(ctx, checkStyle = true), LinearLayout.LayoutParams(dp(ctx, 118), dp(ctx, 96)))
        col.addView(hero)

        data class PermRowSpec(
            val icon: String,
            val tileColor: Int,
            val title: String,
            val desc: String,
            val granted: Boolean,
            val prefKey: String,
            val onAction: (Boolean) -> Unit
        )

        val micGranted = hasPerm(ctx, Manifest.permission.RECORD_AUDIO)
        val camGranted = hasPerm(ctx, Manifest.permission.CAMERA)
        val storageGranted = hasStorageAccess(ctx)
        val notifGranted = hasNotifPerm(ctx)
        val locGranted = hasPerm(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)

        val rows = listOf(
            PermRowSpec("mic", 0xFF1A7BFF.toInt(), "Microphone", "For voice commands and Hey AIRA activation", micGranted, "perm_mic_enabled") { turnOn ->
                if (turnOn) {
                    if (!micGranted) onRequestPermission(Manifest.permission.RECORD_AUDIO)
                    else { Store.put("perm_mic_enabled", true); onRefresh() }
                } else {
                    Store.put("perm_mic_enabled", false)
                    Toast.makeText(ctx, "Android manages system revocation in App Settings", Toast.LENGTH_SHORT).show()
                    onOpenAppDetails()
                }
            },
            PermRowSpec("camera", 0xFF645BFF.toInt(), "Camera", "For visual assistance, scanning and video calls", camGranted, "perm_cam_enabled") { turnOn ->
                if (turnOn) {
                    if (!camGranted) onRequestPermission(Manifest.permission.CAMERA)
                    else { Store.put("perm_cam_enabled", true); onRefresh() }
                } else {
                    Store.put("perm_cam_enabled", false)
                    onOpenAppDetails()
                }
            },
            PermRowSpec("folder", 0xFF167CFF.toInt(), "Storage", "To save files, memory and personalize your experience", storageGranted, "storage_picker_ready") { turnOn ->
                if (turnOn) {
                    onOpenStoragePicker()
                } else {
                    Store.put("storage_picker_ready", false)
                    if (hasStorageAccess(ctx)) onOpenAppDetails() else onRefresh()
                }
            },
            PermRowSpec("bell", 0xFFFF931E.toInt(), "Notifications", "To show alerts, reminders and important updates", notifGranted, "perm_notif_enabled") { turnOn ->
                if (turnOn) {
                    if (Build.VERSION.SDK_INT >= 33 && !hasNotifPerm(ctx)) {
                        onRequestPermission("android.permission.POST_NOTIFICATIONS")
                    } else {
                        onOpenNotificationSettings()
                    }
                } else {
                    onOpenNotificationSettings()
                }
            },
            PermRowSpec("pin", 0xFF18BA8E.toInt(), "Location", "For nearby suggestions and context-aware help", locGranted, "perm_loc_enabled") { turnOn ->
                if (turnOn) {
                    if (!locGranted) onRequestPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    else { Store.put("perm_loc_enabled", true); onRefresh() }
                } else {
                    Store.put("perm_loc_enabled", false)
                    onOpenAppDetails()
                }
            }
        )

        for (r in rows) {
            val isOn = r.granted && Store.b(r.prefKey, true)
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 10), dp(ctx, 9))
                elevation = dp(ctx, 2).toFloat()
            }
            card.addView(CosmicDeviceUi.iconTile(ctx, r.icon, r.tileColor, Color.WHITE, 38), LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 38)).apply {
                marginEnd = dp(ctx, 12)
            })
            card.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(ctx, r.title, 13.5f, CosmicTheme.INK_DARK, true))
                addView(tv(ctx, r.desc, 10.5f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })

            card.addView(CosmicDeviceUi.toggleSwitch(ctx, on = isOn) { next ->
                r.onAction(next)
            })
            col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })
        }

        // Bottom Footer Bar
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 2), dp(ctx, 6), dp(ctx, 2), dp(ctx, 2))
        }
        val hintRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hintRow.addView(IconView(ctx, "shield", 0xFF3E68B8.toInt()), LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply { marginEnd = dp(ctx, 5) })
        hintRow.addView(tv(ctx, "You can change these anytime in Settings.", 10.5f, CosmicTheme.INK_MUTED))
        footer.addView(hintRow, LinearLayout.LayoutParams(0, -2, 1f))

        footer.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "refresh", "Reset to Default") {
                Store.put("perm_mic_enabled", true)
                Store.put("perm_cam_enabled", true)
                Store.put("perm_notif_enabled", true)
                Store.put("perm_loc_enabled", true)
                Privacy.log("privacy_update", "Permissions preferences reset")
                Toast.makeText(ctx, "Permission preferences reset to default", Toast.LENGTH_SHORT).show()
                onRefresh()
            },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 8) }
        )
        footer.addView(
            CosmicDeviceUi.primaryBlueButton(ctx, "check", "Save", testTag = "permissions_save_button") {
                Privacy.log("privacy_update", "Permissions saved (${countGrantedPermissions(ctx)}/5 granted)")
                Toast.makeText(ctx, "Permissions saved (${countGrantedPermissions(ctx)}/5 active)", Toast.LENGTH_SHORT).show()
                onBack()
            }
        )
        col.addView(footer)

        scroll.addView(col)
        return scroll
    }

    // ─── 3. ACCESSIBILITY SCREEN ───────────────────────────────────────────────

    fun buildAccessibility(
        ctx: Context,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 6))
        }

        // Top centered pill breadcrumb (matching Accessibility_fixed_aa941d31)
        val topNav = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(ctx, 6))
        }
        topNav.addView(View(ctx).apply { setBackgroundColor(0xFFC5D8F5.toInt()) }, LinearLayout.LayoutParams(0, dp(ctx, 1).coerceAtLeast(1), 1f))
        topNav.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 36)
            background = CosmicTheme.pillChip(ctx, 0xFFEAF3FF.toInt(), 0xFFB8D4FA.toInt(), 16)
            setPadding(dp(ctx, 12), dp(ctx, 5), dp(ctx, 12), dp(ctx, 5))
            isClickable = true
            isFocusable = true
            cosmicPress()
            addView(IconView(ctx, "mic", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
            addView(tv(ctx, "Device  ›  Accessibility", 11.5f, CosmicTheme.INK_DARK, true))
            setOnClickListener { onBack() }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(ctx, 8); marginEnd = dp(ctx, 8) })
        topNav.addView(View(ctx).apply { setBackgroundColor(0xFFC5D8F5.toInt()) }, LinearLayout.LayoutParams(0, dp(ctx, 1).coerceAtLeast(1), 1f))
        col.addView(topNav)

        // Centered Title Header
        val accActive = SaraAccessibilityService.inst != null
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, dp(ctx, 8))
        }
        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(0xFF56B7FF.toInt(), 0xFF1A6BFF.toInt())
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                setStroke(dp(ctx, 2), 0x80FFFFFF.toInt())
            }
            addView(IconView(ctx, "access", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 38)).apply { marginEnd = dp(ctx, 10) })
        titleRow.addView(tv(ctx, "Accessibility", 26f, CosmicTheme.INK_DARK, true))
        titleRow.addView(FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (accActive) 0xFF28C86E.toInt() else 0xFF94A6C4.toInt())
            }
            addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)).apply { marginStart = dp(ctx, 8) })
        header.addView(titleRow)
        header.addView(tv(ctx, "—  AIRA controls phone for you  —", 12f, CosmicTheme.INK_MUTED).apply {
            setPadding(0, dp(ctx, 2), 0, 0)
        })
        col.addView(header)

        // Main Split: Left controls (master switch + 2x2 capability cards) | Right live phone preview
        val split = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val leftCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // Master Accessibility Card
        val masterCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 16, 0xFFCDE1FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
            elevation = dp(ctx, 3).toFloat()
        }
        masterCard.addView(CosmicDeviceUi.iconTile(ctx, "eye", 0xFFEAF3FF.toInt(), 0xFF1A6BFF.toInt(), 40), LinearLayout.LayoutParams(dp(ctx, 40), dp(ctx, 40)).apply {
            marginEnd = dp(ctx, 12)
        })
        masterCard.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(ctx, "Accessibility", 15f, CosmicTheme.INK_DARK, true))
            addView(tv(ctx, if (accActive) "Full device control active" else "Enable full device control", 11f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })
        masterCard.addView(CosmicDeviceUi.toggleSwitch(ctx, on = accActive, large = true) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(ctx, "Open Installed Apps > ULTRON to toggle Accessibility", Toast.LENGTH_LONG).show()
            } catch (_: Throwable) {
                Toast.makeText(ctx, "Open Android Settings > Accessibility > ULTRON", Toast.LENGTH_LONG).show()
            }
        })
        leftCol.addView(masterCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 10) })

        // 2x2 Capability Grid
        data class CapSpec(val icon: String, val title: String, val desc: String, val key: String)
        val caps = listOf(
            CapSpec("eye", "Screen Reading", "Read and announce\non-screen content", "acc_screen_read"),
            CapSpec("bolt", "Auto Click", "Tap buttons and\ncontrols automatically", "acc_auto_click"),
            CapSpec("keyboard", "Type Text", "Type, edit and\ninput text for you", "acc_type_text"),
            CapSpec("cursor", "Cursor", "Show and move\ncursor on screen", "acc_cursor")
        )

        for (rowIdx in 0..1) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (colIdx in 0..1) {
                val cap = caps[rowIdx * 2 + colIdx]
                val isOn = Store.b(cap.key, true)
                val capCard = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    background = CosmicTheme.whiteCard(ctx, 14, 0xFFD6E4FA.toInt(), 0xFAFFFFFF.toInt())
                    setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 9))
                    elevation = dp(ctx, 2).toFloat()
                }
                val topRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                topRow.addView(CosmicDeviceUi.iconTile(ctx, cap.icon, 0xFFEEF5FF.toInt(), 0xFF1A6BFF.toInt(), 28), LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)).apply {
                    marginEnd = dp(ctx, 6)
                })
                topRow.addView(tv(ctx, cap.title, 12f, CosmicTheme.INK_DARK, true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                topRow.addView(CosmicDeviceUi.toggleSwitch(ctx, on = isOn) { next ->
                    Store.put(cap.key, next)
                    Privacy.log("privacy_update", "${cap.title}: ${if (next) "ON" else "OFF"}")
                    onRefresh()
                })
                capCard.addView(topRow)
                capCard.addView(tv(ctx, cap.desc, 10f, CosmicTheme.INK_MUTED).apply {
                    setPadding(dp(ctx, 34), dp(ctx, 2), 0, 0)
                    maxLines = 2
                })

                row.addView(capCard, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (colIdx == 0) marginEnd = dp(ctx, 8)
                })
            }
            leftCol.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })
        }

        split.addView(leftCol, LinearLayout.LayoutParams(0, -2, 0.65f).apply { marginEnd = dp(ctx, 10) })

        // Right column: Live Phone Preview
        val rightCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        rightCol.addView(AccessibilityPhonePreviewView(ctx), LinearLayout.LayoutParams(dp(ctx, 152), dp(ctx, 224)))
        rightCol.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 4), 0, 0)
            addView(View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (Store.b("acc_cursor", true)) 0xFF28C86E.toInt() else 0xFFA4B3CC.toInt())
                }
            }, LinearLayout.LayoutParams(dp(ctx, 7), dp(ctx, 7)).apply { marginEnd = dp(ctx, 5) })
            addView(tv(ctx, "Live cursor preview", 10.5f, CosmicTheme.INK_MUTED))
        })
        split.addView(rightCol, LinearLayout.LayoutParams(0, -2, 0.35f))
        col.addView(split, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Footer action row: Test + Reset to Default
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 2))
        }
        footer.addView(
            CosmicDeviceUi.primaryBlueButton(ctx, "mic", "Test", testTag = "accessibility_test_button") {
                val svc = SaraAccessibilityService.inst
                if (svc != null) {
                    val report = svc.previewCursorGesture()
                    Toast.makeText(ctx, report, Toast.LENGTH_LONG).show()
                } else {
                    AlertDialog.Builder(ctx)
                        .setTitle("Accessibility Service Off")
                        .setMessage("Enable ULTRON inside Android Accessibility > Installed Apps to run live cursor & screen reading automation.")
                        .setPositiveButton("Open Settings") { _, _ ->
                            try { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Throwable) { }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            },
            LinearLayout.LayoutParams(dp(ctx, 168), -2).apply { marginEnd = dp(ctx, 14) }
        )
        footer.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "refresh", "Reset to Default") {
                Store.put("acc_screen_read", true)
                Store.put("acc_auto_click", true)
                Store.put("acc_type_text", true)
                Store.put("acc_cursor", true)
                Toast.makeText(ctx, "Accessibility controls reset to default", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        )
        col.addView(footer)

        scroll.addView(col)
        return scroll
    }

    // ─── 4. PC-PHONE BRIDGE SCREEN ─────────────────────────────────────────────

    @Volatile private var bridgeOutput = ""

    private fun localWifiIp(): String {
        return try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress) return a.hostAddress.orEmpty()
                }
            }
            "127.0.0.1"
        } catch (_: Throwable) { "127.0.0.1" }
    }

    fun buildPcBridge(
        ctx: Context,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val hd = Handler(Looper.getMainLooper())
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 6))
        }

        val remoteUrl = Store.s("ws_remote_url").trim()
        val hasToken = try { SecureVault.get("ws_remote_token").isNotBlank() } catch (_: Throwable) { false }
        val session = WorkstationManager.currentSession
        val sessionRunning = session?.status == WorkstationStatus.RUNNING

        col.addView(
            CosmicDeviceUi.breadcrumbBar(
                ctx,
                section = "Device",
                current = "PC-Phone Bridge",
                currentIcon = "bridge",
                onBack = onBack,
                rightBadge = CosmicDeviceUi.badgePill(
                    ctx,
                    when {
                        sessionRunning -> "Session Live"
                        WorkstationManager.remote.isConfigured() -> "Remote Configured"
                        else -> "Local Ready"
                    },
                    if (sessionRunning) 0xFFDFF7EA.toInt() else 0xFFEAF3FF.toInt(),
                    if (sessionRunning) 0xFF9EE0BC.toInt() else 0xFFBBD6FC.toInt(),
                    if (sessionRunning) 0xFF147E44.toInt() else 0xFF1A6BFF.toInt(),
                    dotColor = if (sessionRunning) 0xFF22C55E.toInt() else 0xFF1A6BFF.toInt()
                )
            )
        )

        // Hero banner
        val hero = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 8))
        }
        hero.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(ctx, "PC-Phone Bridge", 24f, CosmicTheme.INK_DARK, true))
            addView(tv(ctx, "Link ULTRON to a remote desktop / Playwright workstation or share local studio files over Wi-Fi.", 11.5f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(CosmicDeviceUi.iconTile(ctx, "bridge", 0xFFE6F0FF.toInt(), 0xFF1A6BFF.toInt(), 56, 0xFFBBD6FC.toInt()), LinearLayout.LayoutParams(dp(ctx, 56), dp(ctx, 56)).apply {
            marginStart = dp(ctx, 10)
        })
        col.addView(hero)

        // Remote Workstation Card
        val cfgCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
            elevation = dp(ctx, 2).toFloat()
        }
        cfgCard.addView(tv(ctx, "Remote Workstation Endpoint", 13.5f, CosmicTheme.INK_DARK, true))
        cfgCard.addView(tv(ctx, if (remoteUrl.isNotBlank()) "$remoteUrl  •  ${if (hasToken) "Token saved in vault" else "No token"}" else "Not set • Currently running in Local Workstation mode", 11f, CosmicTheme.INK_MUTED).apply {
            setPadding(0, dp(ctx, 2), 0, dp(ctx, 8))
        })

        val cfgBtns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        cfgBtns.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "globe", "Set PC URL") {
                val input = EditText(ctx).apply {
                    setText(remoteUrl)
                    hint = "https://workstation.example.com"
                    inputType = InputType.TYPE_TEXT_VARIATION_URI
                }
                AlertDialog.Builder(ctx).setTitle("Remote Workstation HTTPS URL").setView(input)
                    .setPositiveButton("Save") { _, _ ->
                        val next = input.text.toString().trim()
                        if (next.isEmpty() || SecurityUtils.isHttpsUrl(next)) {
                            Store.put("ws_remote_url", next)
                            Privacy.log("pc_bridge", if (next.isBlank()) "URL cleared" else next.take(50))
                            onRefresh()
                        } else {
                            Toast.makeText(ctx, "HTTPS URL required (https://...)", Toast.LENGTH_SHORT).show()
                        }
                    }.setNegativeButton("Cancel", null).show()
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) }
        )
        cfgBtns.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "key", if (hasToken) "Update Token" else "Set Auth Token") {
                val input = EditText(ctx).apply {
                    hint = "Bearer token"
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                AlertDialog.Builder(ctx).setTitle("Encrypted Bridge Auth Token").setView(input)
                    .setPositiveButton("Save") { _, _ ->
                        val t = input.text.toString().trim()
                        if (t.isNotEmpty()) SecureVault.put("ws_remote_token", t) else SecureVault.remove("ws_remote_token")
                        Toast.makeText(ctx, if (t.isNotEmpty()) "Token saved encrypted" else "Token cleared", Toast.LENGTH_SHORT).show()
                        onRefresh()
                    }.setNegativeButton("Cancel", null).show()
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        cfgCard.addView(cfgBtns)
        col.addView(cfgCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Session & Sync Actions Card
        val actCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
            elevation = dp(ctx, 2).toFloat()
        }
        actCard.addView(tv(ctx, "Live Bridge Controls", 13.5f, CosmicTheme.INK_DARK, true))
        actCard.addView(tv(ctx, WorkstationManager.statusSummary(), 11f, CosmicTheme.INK_MUTED).apply {
            setPadding(0, dp(ctx, 2), 0, dp(ctx, 8))
        })

        val actRow1 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        actRow1.addView(
            CosmicDeviceUi.primaryBlueButton(ctx, "bolt", "Health Check") {
                bridgeOutput = "Checking workstation health..."
                onRefresh()
                Thread {
                    val (_, msg) = WorkstationManager.activeProvider().healthCheck()
                    Privacy.log("pc_bridge", "Health: ${msg.take(40)}")
                    hd.post { bridgeOutput = msg; onRefresh() }
                }.start()
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) }
        )
        actRow1.addView(
            CosmicDeviceUi.softOutlineButton(ctx, if (sessionRunning) "stop" else "play", if (sessionRunning) "Stop Session" else "Start Session") {
                Thread {
                    val msg = if (sessionRunning) {
                        WorkstationManager.stop().second
                    } else {
                        val s = WorkstationManager.start()
                        "${s.provider} • ${s.status.label}: ${s.lastMessage}"
                    }
                    Privacy.log("pc_bridge", msg.take(40))
                    hd.post { bridgeOutput = msg; onRefresh() }
                }.start()
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        actCard.addView(actRow1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        val actRow2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        actRow2.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "send", "Send URL to PC") {
                val input = EditText(ctx).apply {
                    setText(WebAgent.web?.url.orEmpty().ifBlank { "https://www.google.com/" })
                    hint = "https://..."
                }
                AlertDialog.Builder(ctx).setTitle("Open URL on Linked Workstation").setView(input)
                    .setPositiveButton("Open") { _, _ ->
                        val target = input.text.toString().trim()
                        if (target.isNotEmpty()) {
                            Thread {
                                val (_, msg) = WorkstationManager.openUrl(target)
                                Privacy.log("pc_bridge", "Open URL: ${target.take(40)}")
                                hd.post { bridgeOutput = msg; onRefresh() }
                            }.start()
                        }
                    }.setNegativeButton("Cancel", null).show()
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) }
        )
        actRow2.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "copy", "Wi-Fi Server URL") {
                val port = Sites.ensureServer(ctx.applicationContext)
                if (port > 0) {
                    val addr = "http://${localWifiIp()}:$port/"
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("ULTRON Bridge", addr))
                    bridgeOutput = "Local Studio Wi-Fi Server active at:\n$addr\n(Copied to clipboard — open on PC browser on same Wi-Fi)"
                    Toast.makeText(ctx, "Copied: $addr", Toast.LENGTH_SHORT).show()
                    onRefresh()
                } else {
                    bridgeOutput = "Could not start local Wi-Fi server"
                    onRefresh()
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        actCard.addView(actRow2)
        col.addView(actCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Jarvis PC-Phone Sync Extensions (Clipboard, Notification Mirror, Remote Commands, Share)
        val syncCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
            elevation = dp(ctx, 2).toFloat()
        }
        syncCard.addView(tv(ctx, "Clipboard, Mirror & Remote Controls", 13.5f, CosmicTheme.INK_DARK, true))
        syncCard.addView(tv(ctx, if (JarvisBridgeExtras.isConfigured()) "Ready to sync with configured PC endpoint" else "Not connected — set PC URL above for live sync", 10.5f, CosmicTheme.INK_MUTED).apply {
            setPadding(0, dp(ctx, 2), 0, dp(ctx, 8))
        })

        val clipRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        clipRow.addView(CosmicDeviceUi.softOutlineButton(ctx, "send", "Push Clipboard") {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
            Thread {
                val (_, msg) = JarvisBridgeExtras.pushClipboardSync(clipText)
                hd.post { bridgeOutput = msg; onRefresh() }
            }.start()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })
        clipRow.addView(CosmicDeviceUi.softOutlineButton(ctx, "copy", "Pull Clipboard") {
            Thread {
                val (ok, msg) = JarvisBridgeExtras.pullClipboardSync()
                hd.post {
                    if (ok && msg.isNotBlank()) {
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText("PC Clipboard", msg))
                        bridgeOutput = "Pulled from PC & copied:\n${msg.take(200)}"
                    } else bridgeOutput = msg
                    onRefresh()
                }
            }.start()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        syncCard.addView(clipRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        val mirrorRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        mirrorRow.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(ctx, "Notification Mirror to PC", 12f, CosmicTheme.INK_DARK, true))
            addView(tv(ctx, "Forward urgent phone notifications when PC URL is reachable", 10f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        mirrorRow.addView(CosmicDeviceUi.toggleSwitch(ctx, JarvisBridgeExtras.isNotifMirrorOn()) { on ->
            JarvisBridgeExtras.setNotifMirrorOn(on); onRefresh()
        })
        syncCard.addView(mirrorRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        val cmdRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for ((lbl, cmd) in listOf("Play/Pause" to "media_play_pause", "Lock PC" to "lock_screen", "Vol +" to "vol_up", "Vol -" to "vol_down")) {
            cmdRow.addView(CosmicDeviceUi.softOutlineButton(ctx, "bolt", lbl) {
                Thread {
                    val (_, msg) = JarvisBridgeExtras.sendRemoteCommand(cmd)
                    hd.post { bridgeOutput = msg; onRefresh() }
                }.start()
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(ctx, 2), 0, dp(ctx, 2), 0) })
        }
        syncCard.addView(cmdRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        val shareRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        shareRow.addView(CosmicDeviceUi.softOutlineButton(ctx, "send", "Share Text / File Note") {
            val et = EditText(ctx).apply { hint = "Note, link, or file label to queue/share" }
            AlertDialog.Builder(ctx).setTitle("Share with PC / Device").setView(et)
                .setPositiveButton("Share") { _, _ ->
                    val txt = et.text.toString().trim()
                    if (txt.isNotBlank()) {
                        JarvisBridgeExtras.addFileNote(txt)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, txt)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        try { ctx.startActivity(Intent.createChooser(share, "Share to PC")) } catch (_: Throwable) { }
                        onRefresh()
                    }
                }.setNegativeButton("Cancel", null).show()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })
        shareRow.addView(CosmicDeviceUi.softOutlineButton(ctx, "trash", "Clear Queue (${JarvisBridgeExtras.fileQueue().size})") {
            JarvisBridgeExtras.clearFileQueue(); onRefresh()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        syncCard.addView(shareRow)
        val fq = JarvisBridgeExtras.fileQueue()
        if (fq.isNotEmpty()) {
            syncCard.addView(tv(ctx, "Recent Shared Items:\n" + fq.takeLast(3).joinToString("\n") { "• $it" }, 10f, CosmicTheme.INK_MUTED).apply {
                setPadding(0, dp(ctx, 6), 0, 0)
            })
        }
        col.addView(syncCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        if (bridgeOutput.isNotBlank()) {
            col.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = CosmicTheme.pillChip(ctx, 0xFFF1F6FF.toInt(), 0xFFC5DAF8.toInt(), 12)
                setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9))
                addView(tv(ctx, "Bridge Response", 11f, 0xFF1A6BFF.toInt(), true))
                addView(tv(ctx, bridgeOutput, 11.5f, CosmicTheme.INK_DARK).apply {
                    setPadding(0, dp(ctx, 3), 0, 0)
                })
            })
        }

        scroll.addView(col)
        return scroll
    }

    // ─── 5. SMART HOME SCREEN ──────────────────────────────────────────────────

    private val smartHttp = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    @Volatile private var torchEnabled = false

    private fun readSmartDevices(): MutableList<JSONObject> {
        val out = ArrayList<JSONObject>()
        try {
            val arr = JSONArray(Store.s("smarthome_devices_json", "[]").ifBlank { "[]" })
            for (i in 0 until arr.length()) out.add(arr.getJSONObject(i))
        } catch (_: Throwable) { }
        return out
    }

    private fun writeSmartDevices(list: List<JSONObject>) {
        val arr = JSONArray()
        for (o in list) arr.put(o)
        Store.put("smarthome_devices_json", arr.toString())
    }

    fun buildSmartHome(
        ctx: Context,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val hd = Handler(Looper.getMainLooper())
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 6))
        }

        val devices = readSmartDevices()
        col.addView(
            CosmicDeviceUi.breadcrumbBar(
                ctx,
                section = "Device",
                current = "Smart Home",
                currentIcon = "home",
                onBack = onBack,
                rightBadge = CosmicDeviceUi.badgePill(
                    ctx,
                    if (devices.isEmpty()) "Ready" else "${devices.size} Devices",
                    0xFFEAF3FF.toInt(),
                    0xFFBBD6FC.toInt(),
                    0xFF1A6BFF.toInt(),
                    leadingIcon = "home"
                )
            )
        )

        val hero = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 8))
        }
        hero.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(ctx, "Smart Home", 24f, CosmicTheme.INK_DARK, true))
            addView(tv(ctx, "Control local hardware, Google Home, and HTTP / Home Assistant smart devices.", 11.5f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(
            CosmicDeviceUi.primaryBlueButton(ctx, "plus", "Add Device") {
                showAddSmartDeviceDialog(ctx, onRefresh)
            }
        )
        col.addView(hero)

        // Built-in Quick System & Google Home Controls Row
        val sysCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
            elevation = dp(ctx, 2).toFloat()
        }
        sysCard.addView(tv(ctx, "Quick Hardware & Ecosystem Launch", 13f, CosmicTheme.INK_DARK, true))
        val quickRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(ctx, 8), 0, 0)
        }
        quickRow.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "bolt", if (torchEnabled) "Flashlight ON" else "Flashlight") {
                try {
                    val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    val camId = cm.cameraIdList.firstOrNull { id ->
                        cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    }
                    if (camId == null) {
                        Toast.makeText(ctx, "No hardware flash available", Toast.LENGTH_SHORT).show()
                    } else {
                        val next = !torchEnabled
                        cm.setTorchMode(camId, next)
                        torchEnabled = next
                        Privacy.log("smart_home", "Flashlight ${if (next) "ON" else "OFF"}")
                        onRefresh()
                    }
                } catch (e: Throwable) {
                    Toast.makeText(ctx, "Flashlight error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) }
        )
        quickRow.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "globe", "Wi-Fi Panel") {
                try {
                    if (Build.VERSION.SDK_INT >= 29) ctx.startActivity(Intent(Settings.Panel.ACTION_WIFI))
                    else ctx.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                } catch (_: Throwable) {
                    ctx.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) }
        )
        quickRow.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "home", "Google Home") {
                val homeIntent = ctx.packageManager.getLaunchIntentForPackage("com.google.android.apps.chromecast.app")
                if (homeIntent != null) {
                    ctx.startActivity(homeIntent)
                } else {
                    Toast.makeText(ctx, "Google Home not installed — opening Android Connected Devices", Toast.LENGTH_SHORT).show()
                    try { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (_: Throwable) { }
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        sysCard.addView(quickRow)
        col.addView(sysCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Connected HTTP / Home Assistant Smart Devices
        if (devices.isEmpty()) {
            col.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(ctx, 16), dp(ctx, 18), dp(ctx, 16), dp(ctx, 18))
                addView(CosmicDeviceUi.iconTile(ctx, "home", 0xFFEAF3FF.toInt(), 0xFF1A6BFF.toInt(), 44), LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)).apply {
                    bottomMargin = dp(ctx, 8)
                })
                addView(tv(ctx, "No Smart Devices Added Yet", 14f, CosmicTheme.INK_DARK, true))
                addView(tv(ctx, "Tap \"Add Device\" to connect Home Assistant webhooks, Tasmota/ESP32 smart plugs, or local Wi-Fi lights.", 11f, CosmicTheme.INK_MUTED).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(ctx, 4), 0, 0)
                })
            })
        } else {
            for ((idx, dev) in devices.withIndex()) {
                val name = dev.optString("name", "Smart Device")
                val room = dev.optString("room", "Home")
                val isOn = dev.optBoolean("state", false)
                val onUrl = dev.optString("onUrl")
                val offUrl = dev.optString("offUrl")
                val token = dev.optString("token")
                val method = dev.optString("method", "POST")

                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                    setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 10), dp(ctx, 9))
                    elevation = dp(ctx, 2).toFloat()
                }
                card.addView(
                    CosmicDeviceUi.iconTile(ctx, if (isOn) "sun" else "power", if (isOn) 0xFF1A7BFF.toInt() else 0xFFEEF4FC.toInt(), if (isOn) Color.WHITE else CosmicTheme.INK_MUTED, 36),
                    LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)).apply { marginEnd = dp(ctx, 10) }
                )
                card.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(ctx, name, 13.5f, CosmicTheme.INK_DARK, true))
                    addView(tv(ctx, "$room • ${(if (isOn) onUrl else offUrl.ifBlank { onUrl }).take(36)}", 10.5f, CosmicTheme.INK_MUTED))
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })

                card.addView(CosmicDeviceUi.toggleSwitch(ctx, on = isOn) { next ->
                    val targetUrl = if (next) onUrl else offUrl.ifBlank { onUrl }
                    if (targetUrl.isBlank()) {
                        Toast.makeText(ctx, "No webhook URL configured for $name", Toast.LENGTH_SHORT).show()
                        return@toggleSwitch
                    }
                    Thread {
                        val (ok, msg) = executeSmartWebhook(targetUrl, method, token)
                        hd.post {
                            if (ok) {
                                val updated = readSmartDevices()
                                if (idx < updated.size) {
                                    updated[idx].put("state", next)
                                    writeSmartDevices(updated)
                                }
                                Privacy.log("smart_home", "$name -> ${if (next) "ON" else "OFF"}")
                                Toast.makeText(ctx, "$name: ${if (next) "ON" else "OFF"}", Toast.LENGTH_SHORT).show()
                                onRefresh()
                            } else {
                                Toast.makeText(ctx, "Failed: $msg", Toast.LENGTH_LONG).show()
                            }
                        }
                    }.start()
                })
                card.addView(FrameLayout(ctx).apply {
                    minimumWidth = dp(ctx, 48)
                    minimumHeight = dp(ctx, 48)
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Delete $name"
                    addView(IconView(ctx, "trash", 0xFFD94A5A.toInt()), FrameLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16), Gravity.CENTER))
                    setOnClickListener {
                        val updated = readSmartDevices()
                        if (idx < updated.size) {
                            updated.removeAt(idx)
                            writeSmartDevices(updated)
                            onRefresh()
                        }
                    }
                })
                col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })
            }
        }

        scroll.addView(col)
        return scroll
    }

    private fun executeSmartWebhook(url: String, method: String, token: String): Pair<Boolean, String> {
        return try {
            val req = Request.Builder().url(url).apply {
                if (token.isNotBlank()) header("Authorization", "Bearer $token")
                if (method.equals("GET", true)) get()
                else post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
            }.build()
            smartHttp.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) true to "HTTP ${resp.code}"
                else false to "HTTP ${resp.code}"
            }
        } catch (e: Throwable) {
            false to (e.message ?: "Network unreachable")
        }
    }

    private fun showAddSmartDeviceDialog(ctx: Context, onAdded: () -> Unit) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(ctx, 16)
            setPadding(p, p / 2, p, 0)
        }
        val nameEt = EditText(ctx).apply { hint = "Device Name (e.g. Living Room Light)" }
        val roomEt = EditText(ctx).apply { hint = "Room (e.g. Living Room)" }
        val onEt = EditText(ctx).apply {
            hint = "Turn ON Webhook / URL (http:// or https://)"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        val offEt = EditText(ctx).apply {
            hint = "Turn OFF Webhook / URL (optional)"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        val tokenEt = EditText(ctx).apply {
            hint = "Bearer Token (optional, for Home Assistant)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        listOf(nameEt, roomEt, onEt, offEt, tokenEt).forEach { box.addView(it) }

        AlertDialog.Builder(ctx)
            .setTitle("Add Smart Home Device")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val n = nameEt.text.toString().trim()
                val onU = onEt.text.toString().trim()
                if (n.isBlank() || (!onU.startsWith("http://", true) && !onU.startsWith("https://", true))) {
                    Toast.makeText(ctx, "Enter device name and a valid http(s):// URL", Toast.LENGTH_SHORT).show()
                } else {
                    val list = readSmartDevices()
                    list.add(
                        JSONObject()
                            .put("name", n)
                            .put("room", roomEt.text.toString().trim().ifBlank { "Home" })
                            .put("onUrl", onU)
                            .put("offUrl", offEt.text.toString().trim())
                            .put("token", tokenEt.text.toString().trim())
                            .put("method", if (onU.contains("cmnd=", true)) "GET" else "POST")
                            .put("state", false)
                    )
                    writeSmartDevices(list)
                    onAdded()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
