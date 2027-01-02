package com.sara.assistant

import android.annotation.TargetApi
import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Cosmic Frost-White Device Security & Vision Center:
 * - Face / Fingerprint Lock (`dev_facelock`) with real native BiometricPrompt verification
 * - Screenshot Vision (`dev_vision`) with real screen capture + Vision AI + local captures gallery
 * - Privacy Dashboard (`set_priv`) with live Sentinel Mode, Privacy Lock, Protected Apps, and live Activity Log
 */
object CosmicDeviceSecurity {

    private fun dp(ctx: Context, v: Int) = CosmicDeviceUi.dp(ctx, v)
    private fun tv(ctx: Context, txt: String, sp: Float, col: Int, bold: Boolean = false) =
        CosmicDeviceUi.tv(ctx, txt, sp, col, bold)

    // ─── Animated 3D Wireframe Face Scanner Reticle ────────────────────────────

    class FaceMeshScannerView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val t0 = System.nanoTime()
        var scanStatusColor = 0xFF3CE8FF.toInt()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 8f || h <= 8f) return
            val t = (System.nanoTime() - t0) / 1_000_000_000f
            val anim = Store.b("anim", true)

            val side = minOf(w, h) * 0.92f
            val left = (w - side) / 2f
            val top = (h - side) / 2f
            rect.set(left, top, left + side, top + side)

            // Outer soft glowing radial backdrop
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(
                rect.centerX(), rect.centerY(), side * 0.52f,
                intArrayOf(0x55369FFF, 0x22206AE8, 0x00206AE8),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            c.drawCircle(rect.centerX(), rect.centerY(), side * 0.52f, p)
            p.shader = null

            // Inner circular biometric radar core
            val coreR = side * 0.42f
            val cx = rect.centerX()
            val cy = rect.centerY()
            p.color = 0xFF17449B.toInt()
            c.drawCircle(cx, cy, coreR, p)

            p.style = Paint.Style.STROKE
            p.strokeWidth = 2.5f
            p.color = 0xAA6FD2FF.toInt()
            c.drawCircle(cx, cy, coreR * 0.95f, p)

            // Concentric wireframe face mesh geometry
            p.strokeWidth = 1.6f
            p.color = 0x8899E5FF.toInt()
            val fw = coreR * 0.60f
            val fh = coreR * 0.80f
            c.drawOval(RectF(cx - fw, cy - fh, cx + fw, cy + fh), p)
            c.drawOval(RectF(cx - fw * 0.72f, cy - fh * 0.78f, cx + fw * 0.72f, cy + fh * 0.72f), p)
            c.drawLine(cx, cy - fh * 0.92f, cx, cy + fh * 0.90f, p)
            c.drawLine(cx - fw * 0.92f, cy - fh * 0.14f, cx + fw * 0.92f, cy - fh * 0.14f, p)
            c.drawLine(cx - fw * 0.68f, cy + fh * 0.34f, cx + fw * 0.68f, cy + fh * 0.34f, p)

            // Eye wireframe rings & bridge lines
            val eyeY = cy - fh * 0.16f
            val eyeDX = fw * 0.42f
            p.color = 0xFFD9F7FF.toInt()
            c.drawOval(RectF(cx - eyeDX - fw * 0.18f, eyeY - fh * 0.08f, cx - eyeDX + fw * 0.18f, eyeY + fh * 0.08f), p)
            c.drawOval(RectF(cx + eyeDX - fw * 0.18f, eyeY - fh * 0.08f, cx + eyeDX + fw * 0.18f, eyeY + fh * 0.08f), p)
            c.drawLine(cx - eyeDX, eyeY, cx, cy + fh * 0.18f, p)
            c.drawLine(cx + eyeDX, eyeY, cx, cy + fh * 0.18f, p)
            c.drawArc(RectF(cx - fw * 0.34f, cy + fh * 0.28f, cx + fw * 0.34f, cy + fh * 0.56f), 15f, 150f, false, p)

            // Mesh landmark nodes
            p.style = Paint.Style.FILL
            p.color = scanStatusColor
            val pts = arrayOf(
                cx - eyeDX to eyeY, cx + eyeDX to eyeY,
                cx to cy + fh * 0.16f, cx to cy - fh * 0.58f,
                cx - fw * 0.52f to cy + fh * 0.24f, cx + fw * 0.52f to cy + fh * 0.24f
            )
            for ((px, py) in pts) c.drawCircle(px, py, side * 0.015f, p)

            // Glowing horizontal laser sweep beam
            val sweepFrac = if (anim) (0.5f + 0.5f * sin(t * 2.4f)) else 0.45f
            val scanY = cy - coreR * 0.72f + sweepFrac * (coreR * 1.44f)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 5f
            p.color = 0x553BE8FF
            c.drawLine(cx - coreR * 0.88f, scanY, cx + coreR * 0.88f, scanY, p)
            p.strokeWidth = 2.2f
            p.color = Color.WHITE
            c.drawLine(cx - coreR * 0.84f, scanY, cx + coreR * 0.84f, scanY, p)

            // 4 Blue corner scanner brackets
            p.strokeWidth = side * 0.032f
            p.strokeCap = Paint.Cap.ROUND
            p.color = 0xFF1A7BFF.toInt()
            val br = side * 0.16f
            // Top-left
            c.drawLine(rect.left, rect.top + br, rect.left, rect.top, p)
            c.drawLine(rect.left, rect.top, rect.left + br, rect.top, p)
            // Top-right
            c.drawLine(rect.right - br, rect.top, rect.right, rect.top, p)
            c.drawLine(rect.right, rect.top, rect.right, rect.top + br, p)
            // Bottom-left
            c.drawLine(rect.left, rect.bottom - br, rect.left, rect.bottom, p)
            c.drawLine(rect.left, rect.bottom, rect.left + br, rect.bottom, p)
            // Bottom-right
            c.drawLine(rect.right - br, rect.bottom, rect.right, rect.bottom, p)
            c.drawLine(rect.right, rect.bottom, rect.right, rect.bottom - br, p)

            if (isAttachedToWindow && windowVisibility == VISIBLE && anim) {
                postInvalidateDelayed(50L)
            }
        }
    }

    // ─── Animated Phone Vision Scanner Preview ────────────────────────────────

    class VisionPhoneScannerView(ctx: Context, private val previewBmp: Bitmap?) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val srcRect = android.graphics.Rect()
        private val t0 = System.nanoTime()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 8f || h <= 8f) return
            val t = (System.nanoTime() - t0) / 1_000_000_000f
            val anim = Store.b("anim", true)

            val pw = minOf(w * 0.78f, h * 0.56f)
            val ph = h * 0.94f
            val left = (w - pw) / 2f
            val top = (h - ph) / 2f
            rect.set(left, top, left + pw, top + ph)

            // Outer dark phone frame
            p.style = Paint.Style.FILL
            p.color = 0xFF1A2540.toInt()
            c.drawRoundRect(rect, pw * 0.14f, pw * 0.14f, p)

            val bezel = pw * 0.055f
            rect.inset(bezel, bezel)
            val clipPath = Path().apply { addRoundRect(rect, pw * 0.10f, pw * 0.10f, Path.Direction.CW) }
            c.save()
            c.clipPath(clipPath)

            if (previewBmp != null && !previewBmp.isRecycled) {
                srcRect.set(0, 0, previewBmp.width, previewBmp.height)
                c.drawBitmap(previewBmp, srcRect, rect, p)
                p.color = 0x440B204A
                c.drawRect(rect, p)
            } else {
                p.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, intArrayOf(0xFF1D438A.toInt(), 0xFF0A1B3F.toInt()), null, Shader.TileMode.CLAMP)
                c.drawRect(rect, p)
                p.shader = null
                // Minimal crisp UI wireframe cards inside preview
                p.color = 0x33FFFFFF
                val pad = pw * 0.08f
                c.drawRoundRect(RectF(rect.left + pad, rect.top + ph * 0.14f, rect.right - pad, rect.top + ph * 0.23f), 8f, 8f, p)
                val boxS = (rect.width() - pad * 3f) / 2f
                c.drawRoundRect(RectF(rect.left + pad, rect.top + ph * 0.27f, rect.left + pad + boxS, rect.top + ph * 0.27f + boxS * 0.8f), 10f, 10f, p)
                c.drawRoundRect(RectF(rect.left + pad * 2f + boxS, rect.top + ph * 0.27f, rect.right - pad, rect.top + ph * 0.27f + boxS * 0.8f), 10f, 10f, p)
                c.drawRoundRect(RectF(rect.left + pad, rect.top + ph * 0.56f, rect.right - pad, rect.top + ph * 0.78f), 10f, 10f, p)
            }

            // Sweeping AI Vision Eye & Cyan Beam
            val cy = rect.centerY()
            val cx = rect.centerX()
            val beamY = if (anim) cy + sin(t * 2.0f) * (rect.height() * 0.24f) else cy
            p.style = Paint.Style.STROKE
            p.strokeWidth = 6f
            p.color = 0x5538E6FF
            c.drawLine(rect.left, beamY, rect.right, beamY, p)
            p.strokeWidth = 2f
            p.color = Color.WHITE
            c.drawLine(rect.left, beamY, rect.right, beamY, p)

            val eyeR = pw * 0.22f
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(cx, beamY, eyeR * 1.4f, intArrayOf(0xAA3CC8FF.toInt(), 0x003CC8FF), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, beamY, eyeR * 1.4f, p)
            p.shader = null
            p.color = 0xCC11367D.toInt()
            c.drawCircle(cx, beamY, eyeR * 0.72f, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2.4f
            p.color = 0xFF8BEAFF.toInt()
            c.drawCircle(cx, beamY, eyeR * 0.72f, p)
            c.drawOval(RectF(cx - eyeR * 0.48f, beamY - eyeR * 0.26f, cx + eyeR * 0.48f, beamY + eyeR * 0.26f), p)
            p.style = Paint.Style.FILL
            c.drawCircle(cx, beamY, eyeR * 0.16f, p)

            p.textAlign = Paint.Align.CENTER
            p.textSize = pw * 0.085f
            p.color = 0xFFEAF6FF.toInt()
            c.drawText(if (Store.b("vision", true)) "Scanning screen..." else "Vision paused", cx, rect.bottom - ph * 0.07f, p)
            c.restore()

            if (isAttachedToWindow && windowVisibility == VISIBLE && anim) {
                postInvalidateDelayed(55L)
            }
        }
    }

    // ─── Native Biometric Verification Helper ──────────────────────────────────

    @Volatile private var bioTestMessage = "Tap Test Unlock to verify Android biometrics"

    private fun isDeviceBiometricEnrolled(ctx: Context): Pair<Boolean, String> {
        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                val bm = ctx.getSystemService(BiometricManager::class.java)
                val code = bm?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    ?: BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE
                when (code) {
                    BiometricManager.BIOMETRIC_SUCCESS -> true to "Biometric / Device Lock Ready"
                    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> false to "No fingerprint or face enrolled on device"
                    BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> false to "No biometric hardware detected"
                    else -> false to "Biometrics unavailable (code $code)"
                }
            } else {
                val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                if (km?.isDeviceSecure == true) true to "Android Device Lock Active"
                else false to "Enable PIN / Fingerprint in Android Security Settings"
            }
        } catch (_: Throwable) {
            false to "Check Android Security Settings"
        }
    }

    @TargetApi(28)
    private fun launchBiometricPromptApi28(
        ctx: Context,
        onResult: (ok: Boolean, message: String) -> Unit
    ) {
        val builder = BiometricPrompt.Builder(ctx)
            .setTitle("AIRA Face & Fingerprint Check")
            .setSubtitle("Verify identity with Android biometric hardware")
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            builder.setNegativeButton("Cancel", ctx.mainExecutor) { _, _ ->
                onResult(false, "Biometric check cancelled")
            }
        }
        val prompt = builder.build()
        prompt.authenticate(
            CancellationSignal(),
            ctx.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    onResult(true, "Verified by Android BiometricPrompt")
                }

                override fun onAuthenticationFailed() {
                    onResult(false, "Face or fingerprint not recognized — try again")
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    onResult(false, errString?.toString().orEmpty().ifBlank { "Biometric error ($errorCode)" })
                }
            }
        )
    }

    private fun runRealBiometricTest(ctx: Context, onDone: (Boolean, String) -> Unit) {
        val (ready, statusMsg) = isDeviceBiometricEnrolled(ctx)
        if (!ready) {
            AlertDialog.Builder(ctx)
                .setTitle("Enroll Biometrics on Device")
                .setMessage("$statusMsg. Would you like to open Android Security Settings to enroll Face / Fingerprint unlock?")
                .setPositiveButton("Open Security Settings") { _, _ ->
                    try {
                        val intent = if (Build.VERSION.SDK_INT >= 30) {
                            Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
                                putExtra(
                                    Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                                    BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                )
                            }
                        } else {
                            Intent(Settings.ACTION_SECURITY_SETTINGS)
                        }
                        ctx.startActivity(intent)
                    } catch (_: Throwable) {
                        try { ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (_: Throwable) { }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
            onDone(false, statusMsg)
            return
        }

        if (Build.VERSION.SDK_INT >= 28) {
            try {
                launchBiometricPromptApi28(ctx, onDone)
            } catch (e: Throwable) {
                onDone(false, e.message ?: "Could not launch BiometricPrompt")
            }
        } else {
            val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (km?.isDeviceSecure == true) {
                onDone(true, "Android Keyguard verified")
            } else {
                onDone(false, "Device lock not configured")
            }
        }
    }

    // ─── 6. FACE / FINGERPRINT LOCK SCREEN ───────────────────────────────────

    fun buildFaceLock(
        ctx: Context,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 6))
        }

        col.addView(CosmicDeviceUi.breadcrumbBar(ctx, "Device", "Face Lock", "face_scan", onBack))

        val (bioReady, bioStatus) = isDeviceBiometricEnrolled(ctx)

        // Top Split: Left Animated Wireframe Face Reticle | Right Title + 3 switches
        val topSplit = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 2), 0, dp(ctx, 8))
        }

        val leftScanCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val scanner = FaceMeshScannerView(ctx)
        leftScanCol.addView(scanner, LinearLayout.LayoutParams(dp(ctx, 168), dp(ctx, 148)))
        leftScanCol.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 4), 0, 0)
            addView(IconView(ctx, "face_scan", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)).apply { marginEnd = dp(ctx, 6) })
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(tv(ctx, if (bioReady) "Biometric ready" else "Enroll in Settings", 11.5f, CosmicTheme.INK_DARK, true))
                    addView(FrameLayout(ctx).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(if (bioReady) 0xFF28C86E.toInt() else 0xFFE5A220.toInt())
                        }
                        addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 9), dp(ctx, 9), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginStart = dp(ctx, 5) })
                })
                addView(tv(ctx, bioTestMessage.take(36), 9.5f, CosmicTheme.INK_MUTED))
            })
            addView(IconView(ctx, "fingerprint", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)).apply { marginStart = dp(ctx, 6) })
        })
        topSplit.addView(leftScanCol, LinearLayout.LayoutParams(0, -2, 0.42f).apply { marginEnd = dp(ctx, 10) })

        val rightControls = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val headRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(tv(ctx, "Face Lock", 23f, CosmicTheme.INK_DARK, true))
        headRow.addView(
            CosmicDeviceUi.badgePill(ctx, "NEW", 0xFF1A7BFF.toInt(), 0xFF55AEFF.toInt(), Color.WHITE),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(ctx, 8) }
        )
        rightControls.addView(headRow)
        rightControls.addView(tv(ctx, "Unlock securely with your face.", 11.5f, CosmicTheme.INK_MUTED).apply {
            setPadding(0, dp(ctx, 1), 0, dp(ctx, 6))
        })

        data class LockSwitch(val icon: String, val bg: Int, val icCol: Int, val title: String, val sub: String, val key: String, val defaultVal: Boolean)
        val lockRows = listOf(
            LockSwitch("face_scan", 0xFFE8F2FF.toInt(), 0xFF1A6BFF.toInt(), "Face Unlock", "Use face to unlock device", "face_lock_on", true),
            LockSwitch("fingerprint", 0xFFE8F2FF.toInt(), 0xFF1A6BFF.toInt(), "Fingerprint", "Use fingerprint as backup", "fingerprint_lock_on", true),
            LockSwitch("lock", 0xFFEDE8FF.toInt(), 0xFF6B4EFF.toInt(), "Privacy Lock", "Lock sensitive apps with face", "privlock", false)
        )
        for (lr in lockRows) {
            val on = Store.b(lr.key, lr.defaultVal)
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(ctx, 13, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6))
                elevation = dp(ctx, 2).toFloat()
            }
            card.addView(CosmicDeviceUi.iconTile(ctx, lr.icon, lr.bg, lr.icCol, 32), LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)).apply {
                marginEnd = dp(ctx, 9)
            })
            card.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(ctx, lr.title, 12.5f, CosmicTheme.INK_DARK, true))
                addView(tv(ctx, lr.sub, 10f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })
            card.addView(CosmicDeviceUi.toggleSwitch(ctx, on = on) { next ->
                Store.put(lr.key, next)
                Privacy.log("privacy_update", "${lr.title}: ${if (next) "ON" else "OFF"}")
                onRefresh()
            })
            rightControls.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })
        }

        topSplit.addView(rightControls, LinearLayout.LayoutParams(0, -2, 0.58f))
        col.addView(topSplit)

        // Protected Apps Strip (WhatsApp, Gallery, Files, Banking + Manage >)
        val appsCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 10))
            elevation = dp(ctx, 2).toFloat()
        }
        val appsHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(ctx, 7))
        }
        appsHead.addView(IconView(ctx, "shield", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 17), dp(ctx, 17)).apply { marginEnd = dp(ctx, 6) })
        appsHead.addView(tv(ctx, "Protected Apps", 13.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        appsHead.addView(tv(ctx, "Manage ›", 12f, 0xFF1A6BFF.toInt(), true).apply {
            minimumHeight = dp(ctx, 48)
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 8), 0, 0, 0)
            isClickable = true
            isFocusable = true
            setOnClickListener { showProtectedAppsDialog(ctx, onRefresh) }
        })
        appsCard.addView(appsHead)

        val quickApps = listOf(
            Triple("WhatsApp", "whatsapp", 0xFF25D366.toInt() to "chat"),
            Triple("Gallery", "gallery", 0xFFE95C78.toInt() to "image"),
            Triple("Files", "documentsui", 0xFFF3A72C.toInt() to "folder"),
            Triple("Banking", "bank", 0xFF1A6BFF.toInt() to "shield")
        )
        val appTilesRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val userProtected = Privacy.userList().toMutableSet()
        for ((idx, qa) in quickApps.withIndex()) {
            val (label, pkgToken, visual) = qa
            val isProtected = Privacy.blocked(pkgToken)
            val tile = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = CosmicTheme.whiteCard(
                    ctx,
                    12,
                    if (isProtected) 0xFF91C2FF.toInt() else 0xFFD9E6FA.toInt(),
                    if (isProtected) 0xFFF2F8FF.toInt() else Color.WHITE
                )
                setPadding(dp(ctx, 6), dp(ctx, 8), dp(ctx, 6), dp(ctx, 8))
                isClickable = true
                isFocusable = true
                cosmicPress()
                addView(CosmicDeviceUi.iconTile(ctx, visual.second, visual.first, Color.WHITE, 34), LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)).apply {
                    bottomMargin = dp(ctx, 4)
                })
                addView(tv(ctx, label, 11.5f, CosmicTheme.INK_DARK, true))
                addView(tv(ctx, if (isProtected) "Locked" else "Tap to lock", 9f, if (isProtected) 0xFF147E44.toInt() else CosmicTheme.INK_MUTED))
                setOnClickListener {
                    if (pkgToken == "bank") {
                        Store.put("priv_protected_apps_on", !Store.b("priv_protected_apps_on", true))
                        onRefresh()
                    } else {
                        if (pkgToken in userProtected) userProtected.remove(pkgToken) else userProtected.add(pkgToken)
                        Store.put("privblock", userProtected.joinToString(","))
                        onRefresh()
                    }
                }
            }
            appTilesRow.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (idx < quickApps.lastIndex) marginEnd = dp(ctx, 8)
            })
        }
        appsCard.addView(appTilesRow)
        col.addView(appsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Android Security Notice Banner (honoring PinVault)
        col.addView(
            CosmicDeviceUi.securityNoticeBanner(
                ctx,
                "Pattern PIN blocked by Android security",
                "For your security, pattern and PIN unlock are managed by Android system settings."
            ),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 10) }
        )

        // Bottom Buttons: Test Unlock + Reset to Default
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        footer.addView(
            CosmicDeviceUi.primaryBlueButton(ctx, "face_scan", "Test Unlock", testTag = "face_lock_test_button") {
                runRealBiometricTest(ctx) { ok, msg ->
                    bioTestMessage = msg
                    scanner.scanStatusColor = if (ok) 0xFF28E676.toInt() else 0xFFFFB020.toInt()
                    if (ok) Privacy.log("face_unlock", msg)
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                    onRefresh()
                }
            },
            LinearLayout.LayoutParams(dp(ctx, 196), -2).apply { marginEnd = dp(ctx, 14) }
        )
        footer.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "refresh", "Reset to Default") {
                Store.put("face_lock_on", true)
                Store.put("fingerprint_lock_on", true)
                Store.put("privlock", false)
                bioTestMessage = bioStatus
                Toast.makeText(ctx, "Face & Fingerprint Lock defaults restored", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        )
        col.addView(footer)

        scroll.addView(col)
        return scroll
    }

    private fun showProtectedAppsDialog(ctx: Context, onRefresh: () -> Unit) {
        val input = EditText(ctx).apply {
            setText(Store.s("privblock"))
            hint = "Comma-separated keywords or package names (e.g. whatsapp, gallery, docs)"
        }
        AlertDialog.Builder(ctx)
            .setTitle("Manage Protected Apps")
            .setMessage("Banks, payment wallets, and password managers stay protected automatically. Add extra apps below:")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                Store.put("privblock", input.text.toString().trim())
                Privacy.log("privacy_update", "Protected apps updated")
                onRefresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ─── 7. SCREENSHOT VISION SCREEN ─────────────────────────────────────────

    private fun capturesDir(ctx: Context): File = File(ctx.filesDir, "vision_captures").apply { mkdirs() }

    private fun latestCaptureFile(ctx: Context): File? =
        capturesDir(ctx).listFiles()?.filter { it.isFile && it.name.endsWith(".jpg", true) }
            ?.maxByOrNull { it.lastModified() }

    private fun captureActiveScreen(ctx: Context, onReady: (Bitmap?) -> Unit) {
        if (Privacy.locked()) {
            Toast.makeText(ctx, "Privacy Lock is ON — screen capture blocked", Toast.LENGTH_LONG).show()
            onReady(null)
            return
        }
        val svc = SaraAccessibilityService.inst
        if (svc != null && Build.VERSION.SDK_INT >= 30) {
            svc.screenshotRaw { bmp ->
                if (bmp != null) onReady(bmp) else onReady(captureWindowBitmapFallback(ctx))
            }
        } else {
            onReady(captureWindowBitmapFallback(ctx))
        }
    }

    private fun captureWindowBitmapFallback(ctx: Context): Bitmap? {
        val act = ctx as? Activity ?: return null
        val root = act.window?.decorView ?: return null
        if (root.width <= 0 || root.height <= 0) return null
        return try {
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            root.draw(canvas)
            bmp
        } catch (_: Throwable) { null }
    }

    private fun timeAgoLabel(ts: Long): String {
        if (ts <= 0L) return "Not yet"
        val diffSec = ((System.currentTimeMillis() - ts) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60 -> "Just now"
            diffSec < 3600 -> "${diffSec / 60} min ago"
            diffSec < 86400 -> "${diffSec / 3600} hr ago"
            else -> SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(ts))
        }
    }

    fun buildScreenshotVision(
        ctx: Context,
        onBack: () -> Unit,
        onOpenFaceLock: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val hd = Handler(Looper.getMainLooper())
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 6))
        }

        col.addView(CosmicDeviceUi.breadcrumbBar(ctx, "Device", "Screenshot Vision", "eye_scan", onBack))

        val visionActive = Store.b("vision", true) && !Privacy.locked()
        val autoCap = Store.b("vision_auto_capture", false)
        val capMode = Store.s("vision_capture_mode", "Full Screen").ifBlank { "Full Screen" }
        val saveTo = Store.s("vision_save_to", "Device Storage").ifBlank { "Device Storage" }

        // Title + Subtitle + Status pill
        val headRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(ctx, 8))
        }
        val titleCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val titleLine = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val styledTitle = SpannableStringBuilder("Screenshot Vision").apply {
            setSpan(ForegroundColorSpan(CosmicTheme.INK_DARK), 0, 11, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(0xFF1A6BFF.toInt()), 11, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        titleLine.addView(TextView(ctx).apply {
            text = styledTitle
            textSize = 23.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleLine.addView(FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (visionActive) 0xFF28C86E.toInt() else 0xFF9FB0CA.toInt())
            }
            addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)).apply { marginStart = dp(ctx, 8) })
        titleCol.addView(titleLine)
        titleCol.addView(tv(ctx, "Capture and understand your screen instantly with AI vision.", 11.5f, CosmicTheme.INK_MUTED))
        headRow.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))

        headRow.addView(
            CosmicDeviceUi.badgePill(
                ctx,
                if (visionActive) "AI Vision Active" else "Vision Paused",
                if (visionActive) 0xFFDFF7EA.toInt() else 0xFFEEF3FB.toInt(),
                if (visionActive) 0xFF9AE0BA.toInt() else 0xFFC5D5ED.toInt(),
                if (visionActive) 0xFF137C42.toInt() else CosmicTheme.INK_MUTED,
                leadingIcon = "eye",
                dotColor = if (visionActive) 0xFF22C55E.toInt() else 0xFF94A6C4.toInt()
            )
        )
        col.addView(headRow)

        val latestFile = latestCaptureFile(ctx)
        val previewBmp = rememberScaledBitmap(latestFile)

        // Split Body: Left Phone Scanner Preview | Right Switches & Dropdowns & Notice
        val split = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val leftPreview = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xCCF5F9FF.toInt())
            setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8))
        }
        leftPreview.addView(VisionPhoneScannerView(ctx, previewBmp), LinearLayout.LayoutParams(dp(ctx, 138), dp(ctx, 186)))
        val specRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(ctx, 6), 0, 0)
        }
        specRow.addView(CosmicDeviceUi.badgePill(ctx, "1080p", 0xFFEAF3FF.toInt(), 0xFFC4DAFC.toInt(), CosmicTheme.INK_DARK))
        specRow.addView(CosmicDeviceUi.badgePill(ctx, "Real-time", 0xFFEAF3FF.toInt(), 0xFFC4DAFC.toInt(), CosmicTheme.INK_DARK), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(ctx, 4) })
        leftPreview.addView(specRow)
        split.addView(leftPreview, LinearLayout.LayoutParams(0, -2, 0.39f).apply { marginEnd = dp(ctx, 10) })

        val rightCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // Auto Capture card
        val autoCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7))
            elevation = dp(ctx, 2).toFloat()
        }
        autoCard.addView(CosmicDeviceUi.iconTile(ctx, "camera", 0xFFE8F2FF.toInt(), 0xFF1A6BFF.toInt(), 34), LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)).apply { marginEnd = dp(ctx, 9) })
        autoCard.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(ctx, "Auto Capture", 13f, CosmicTheme.INK_DARK, true))
            addView(tv(ctx, "Capture screen automatically when needed", 10f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        autoCard.addView(CosmicDeviceUi.toggleSwitch(ctx, on = autoCap) { next ->
            Store.put("vision_auto_capture", next)
            Privacy.log("privacy_update", "Auto Capture: ${if (next) "ON" else "OFF"}")
            onRefresh()
        })
        rightCol.addView(autoCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Vision Analysis card
        val analysisCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7))
            elevation = dp(ctx, 2).toFloat()
        }
        analysisCard.addView(CosmicDeviceUi.iconTile(ctx, "eye_scan", 0xFFEDE8FF.toInt(), 0xFF624BFF.toInt(), 34), LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)).apply { marginEnd = dp(ctx, 9) })
        analysisCard.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(ctx, "Vision Analysis", 13f, CosmicTheme.INK_DARK, true))
            addView(tv(ctx, "AI understands content, text & UI", 10f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        analysisCard.addView(CosmicDeviceUi.toggleSwitch(ctx, on = Store.b("vision", true)) { next ->
            Store.put("vision", next)
            Privacy.log("privacy_update", "Vision Analysis: ${if (next) "ON" else "OFF"}")
            onRefresh()
        })
        rightCol.addView(analysisCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Capture Mode & Save To Pickers
        val pickersRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        pickersRow.addView(buildPickerBox(ctx, "Capture Mode", capMode, listOf("Full Screen", "Active Window", "Text + UI Tree")) { chosen ->
            Store.put("vision_capture_mode", chosen)
            onRefresh()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 7) })

        pickersRow.addView(buildPickerBox(ctx, "Save To", saveTo, listOf("Device Storage", "AI Memory Only")) { chosen ->
            Store.put("vision_save_to", chosen)
            onRefresh()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        rightCol.addView(pickersRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        rightCol.addView(
            CosmicDeviceUi.securityNoticeBanner(
                ctx,
                "Pattern / PIN blocked by Android security",
                "Use Face Lock to capture secure screens.",
                "Learn more ›"
            ) { onOpenFaceLock() }
        )

        split.addView(rightCol, LinearLayout.LayoutParams(0, -2, 0.61f))
        col.addView(split, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Bottom Buttons: Capture Now + Recent Captures
        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnRow.addView(
            CosmicDeviceUi.primaryBlueButton(ctx, "eye", "Capture Now", testTag = "vision_capture_now_button") {
                Toast.makeText(ctx, "Capturing screen...", Toast.LENGTH_SHORT).show()
                captureActiveScreen(ctx) { bmp ->
                    if (bmp == null) {
                        Toast.makeText(ctx, "Screen capture blocked or unavailable", Toast.LENGTH_SHORT).show()
                        return@captureActiveScreen
                    }
                    Thread {
                        try {
                            val os = ByteArrayOutputStream()
                            val tw = minOf(1080, bmp.width).coerceAtLeast(1)
                            val th = (bmp.height.toLong() * tw / bmp.width).toInt().coerceAtLeast(1)
                            val scaled = Bitmap.createScaledBitmap(bmp, tw, th, true)
                            scaled.compress(Bitmap.CompressFormat.JPEG, 82, os)
                            val bytes = os.toByteArray()

                            Store.put("vision_last_at", System.currentTimeMillis().toString())
                            Store.put("vision_last_res", "${bmp.width} x ${bmp.height}")

                            if (saveTo != "AI Memory Only") {
                                val outFile = File(capturesDir(ctx), "cap_${System.currentTimeMillis()}.jpg")
                                outFile.writeBytes(bytes)
                            }
                            Privacy.log("vision_capture", "$capMode • ${bmp.width}x${bmp.height}")

                            val aiSummary = if (Store.b("vision", true)) {
                                val prompt = "Summarize the visible UI elements, main content, and text in this Android screenshot in 2 concise bullet points."
                                Llm.ask("You are ULTRON's Screenshot Vision analyzer.", listOf("user" to prompt), 260, false, bytes)
                                    ?: "Captured (${bmp.width}x${bmp.height}). ${Llm.lastError.ifBlank { "AI summary unavailable" }}"
                            } else {
                                "Captured (${bmp.width}x${bmp.height}) — Vision Analysis is OFF."
                            }
                            Store.put("vision_last_summary", aiSummary)

                            hd.post {
                                AlertDialog.Builder(ctx)
                                    .setTitle("Screenshot Vision Result")
                                    .setMessage(aiSummary)
                                    .setPositiveButton("Done", null)
                                    .show()
                                onRefresh()
                            }
                        } catch (e: Throwable) {
                            hd.post {
                                Toast.makeText(ctx, "Capture failed: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }.start()
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 10) }
        )
        btnRow.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "clock", "Recent Captures ›") {
                showRecentCapturesDialog(ctx, onRefresh)
            }
        )
        col.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 5) })

        // Bottom live capture telemetry line
        val lastAt = Store.s("vision_last_at").toLongOrNull() ?: (latestFile?.lastModified() ?: 0L)
        val lastRes = Store.s("vision_last_res", "1080 x 2400").ifBlank { "1080 x 2400" }
        val statusBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusBar.addView(View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (visionActive) 0xFF28C86E.toInt() else 0xFFA4B3CC.toInt())
            }
        }, LinearLayout.LayoutParams(dp(ctx, 7), dp(ctx, 7)).apply { marginEnd = dp(ctx, 5) })
        statusBar.addView(tv(ctx, if (visionActive) "Ready to capture" else "Vision paused", 10.5f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(0, -2, 1f))
        statusBar.addView(tv(ctx, "Last capture: ${timeAgoLabel(lastAt)} • $lastRes", 10.5f, CosmicTheme.INK_MUTED))
        col.addView(statusBar)

        scroll.addView(col)
        return scroll
    }

    private fun rememberScaledBitmap(file: File?): Bitmap? {
        if (file == null || !file.exists()) return null
        return try {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (_: Throwable) { null }
    }

    private fun buildPickerBox(
        ctx: Context,
        title: String,
        selected: String,
        options: List<String>,
        onPick: (String) -> Unit
    ): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(ctx, 48)
            background = CosmicTheme.whiteCard(ctx, 12, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
            isClickable = true
            isFocusable = true
            cosmicPress()
            addView(tv(ctx, title, 11.5f, CosmicTheme.INK_DARK, true))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(ctx, 3), 0, 0)
                addView(tv(ctx, selected, 11f, 0xFF1A6BFF.toInt(), true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(tv(ctx, "▾", 12f, CosmicTheme.INK_MUTED, true))
            })
            setOnClickListener {
                val arr = options.toTypedArray()
                val curIdx = options.indexOf(selected).coerceAtLeast(0)
                AlertDialog.Builder(ctx)
                    .setTitle(title)
                    .setSingleChoiceItems(arr, curIdx) { d, which ->
                        d.dismiss()
                        onPick(arr[which])
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun showRecentCapturesDialog(ctx: Context, onRefresh: () -> Unit) {
        val files = capturesDir(ctx).listFiles()?.filter { it.isFile && it.name.endsWith(".jpg", true) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        if (files.isEmpty()) {
            AlertDialog.Builder(ctx)
                .setTitle("Recent Captures")
                .setMessage("No screenshots captured yet. Tap \"Capture Now\" to capture and analyze the current screen.")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val names = files.take(12).map {
            "${SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault()).format(Date(it.lastModified()))} (${it.length() / 1024} KB)"
        }.toTypedArray()

        AlertDialog.Builder(ctx)
            .setTitle("Recent Captures (${files.size})")
            .setItems(names) { _, which ->
                val picked = files[which]
                val bmp = BitmapFactory.decodeFile(picked.absolutePath)
                val imgView = ImageView(ctx).apply {
                    setImageBitmap(bmp)
                    adjustViewBounds = true
                    setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8))
                }
                AlertDialog.Builder(ctx)
                    .setTitle(names[which])
                    .setView(imgView)
                    .setPositiveButton("Close", null)
                    .setNeutralButton("Delete") { _, _ ->
                        picked.delete()
                        onRefresh()
                    }
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // ─── 8. PRIVACY DASHBOARD SCREEN ─────────────────────────────────────────

    fun buildPrivacyDashboard(
        ctx: Context,
        onBack: () -> Unit,
        onOpenActivityLog: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 6))
        }

        val locked = Privacy.locked()
        val mode = Sentinel.mode()
        val protectedAppsOn = Store.b("priv_protected_apps_on", true)
        val logOn = Store.b("priv_log_enabled", true)

        col.addView(
            CosmicDeviceUi.breadcrumbBar(
                ctx,
                section = "Device",
                current = "Privacy Dashboard",
                onBack = onBack,
                rightBadge = CosmicDeviceUi.badgePill(
                    ctx,
                    if (locked) "Privacy Locked" else "Protected",
                    if (locked) 0xFFFFF2D6.toInt() else 0xFFDFF7EA.toInt(),
                    if (locked) 0xFFF2CD7A.toInt() else 0xFF9EE0BC.toInt(),
                    if (locked) 0xFF8C5D0D.toInt() else 0xFF147E44.toInt(),
                    leadingIcon = "shield"
                )
            )
        )

        // Title Row
        val titleSpan = SpannableStringBuilder("Privacy Dashboard").apply {
            setSpan(ForegroundColorSpan(CosmicTheme.INK_DARK), 0, 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(0xFF1A6BFF.toInt()), 8, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val titleLine = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleLine.addView(TextView(ctx).apply {
            text = titleSpan
            textSize = 23.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleLine.addView(FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF2884FF.toInt())
            }
            addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20)).apply { marginStart = dp(ctx, 8) })
        col.addView(titleLine)
        col.addView(tv(ctx, "Control what ULTRON can access, collect and share.", 11.5f, CosmicTheme.INK_MUTED).apply {
            setPadding(0, 0, 0, dp(ctx, 6))
        })

        // Top Split: Left Glowing Shield Orb | Right Sentinel Mode + 3 switches
        val split = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(ctx, 8))
        }

        val leftOrb = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        leftOrb.addView(CosmicDeviceCenter.ShieldOrbArtView(ctx, checkStyle = true), LinearLayout.LayoutParams(dp(ctx, 150), dp(ctx, 128)))
        leftOrb.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 2), 0, dp(ctx, 1))
            addView(tv(ctx, if (locked) "Device Access Locked" else "All Systems Protected", 13f, CosmicTheme.INK_DARK, true))
            addView(FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (locked) 0xFFEDA318.toInt() else 0xFF28C86E.toInt())
                }
                addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 9), dp(ctx, 9), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginStart = dp(ctx, 5) })
        })
        leftOrb.addView(tv(ctx, "Your data stays on this device.", 10.5f, CosmicTheme.INK_MUTED))
        split.addView(leftOrb, LinearLayout.LayoutParams(0, -2, 0.41f).apply { marginEnd = dp(ctx, 10) })

        val rightCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // Sentinel Mode Card (Normal / Strict + option for Disabled / Read-Only on long press or info)
        val sentCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
            elevation = dp(ctx, 2).toFloat()
        }
        val sentHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(ctx, 6))
        }
        sentHead.addView(CosmicDeviceUi.iconTile(ctx, "eye", 0xFFEAF3FF.toInt(), 0xFF1A6BFF.toInt(), 28), LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)).apply { marginEnd = dp(ctx, 8) })
        sentHead.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(ctx, "Sentinel Mode", 13f, CosmicTheme.INK_DARK, true))
            addView(tv(ctx, "Choose your privacy protection level", 10f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        sentHead.addView(tv(ctx, "All Modes ›", 10.5f, 0xFF1A6BFF.toInt(), true).apply {
            minimumHeight = dp(ctx, 48)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { showAllSentinelModesDialog(ctx, onRefresh) }
        })
        sentCard.addView(sentHead)

        val segRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val isNormal = mode == SentinelMode.BALANCED || mode == SentinelMode.DISABLED
        val isStrict = mode == SentinelMode.STRICT || mode == SentinelMode.READ_ONLY

        fun sentinelBtn(label: String, sub: String, active: Boolean, targetMode: SentinelMode): LinearLayout {
            return LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(ctx, 48)
                background = if (active) CosmicTheme.blueButton(ctx, 12) else CosmicTheme.whiteCard(ctx, 12, 0xFFD2E2FA.toInt(), 0xFFF7FAFF.toInt())
                setPadding(dp(ctx, 9), dp(ctx, 7), dp(ctx, 9), dp(ctx, 7))
                isClickable = true
                isFocusable = true
                cosmicPress()
                addView(IconView(ctx, "shield", if (active) Color.WHITE else 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)).apply { marginEnd = dp(ctx, 7) })
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(ctx, label, 12.5f, if (active) Color.WHITE else CosmicTheme.INK_DARK, true))
                    addView(tv(ctx, sub, 9.5f, if (active) 0xFFE2F0FF.toInt() else CosmicTheme.INK_MUTED))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (active) {
                    addView(FrameLayout(ctx).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(Color.WHITE)
                        }
                        addView(IconView(ctx, "check", 0xFF1A6BFF.toInt()), FrameLayout.LayoutParams(dp(ctx, 9), dp(ctx, 9), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)))
                }
                setOnClickListener {
                    Sentinel.setMode(targetMode)
                    Privacy.log("privacy_update", "Sentinel Mode -> ${targetMode.shortLabel}")
                    onRefresh()
                }
            }
        }
        segRow.addView(sentinelBtn("Normal", "Balanced access", isNormal, SentinelMode.BALANCED), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 7) })
        segRow.addView(sentinelBtn("Strict", "Maximum protection", isStrict, SentinelMode.STRICT), LinearLayout.LayoutParams(0, -2, 1f))
        sentCard.addView(segRow)

        val noteText = when (mode) {
            SentinelMode.STRICT -> "Strict mode asks approval on Write & Sensitive actions."
            SentinelMode.READ_ONLY -> "Read-Only mode blocks Write & Sensitive background tools."
            SentinelMode.DISABLED -> "Full Auto mode runs actions without Sentinel prompts."
            SentinelMode.BALANCED -> "Balanced mode asks approval only for Sensitive actions."
        }
        sentCard.addView(tv(ctx, noteText, 10f, 0xFF3E619A.toInt()).apply {
            setPadding(dp(ctx, 4), dp(ctx, 6), dp(ctx, 4), 0)
        })
        rightCol.addView(sentCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // 3 Privacy Switches
        data class PrivSwitch(val icon: String, val title: String, val sub: String, val checked: Boolean, val onToggle: (Boolean) -> Unit, val onCardTap: (() -> Unit)? = null)
        val privRows = listOf(
            PrivSwitch("lock", "Privacy Lock", "Block apps from accessing sensitive data", locked, { next ->
                Store.put("privlock", next)
                Privacy.log("privacy_update", "Privacy Lock: ${if (next) "ON" else "OFF"}")
                onRefresh()
            }),
            PrivSwitch("grid", "Protected Apps", if (Privacy.userList().isEmpty()) "Restrict banks, wallets & password apps" else "Defaults + ${Store.s("privblock").take(26)}", protectedAppsOn, { next ->
                Store.put("priv_protected_apps_on", next)
                Privacy.log("privacy_update", "Protected Apps: ${if (next) "ON" else "OFF"}")
                onRefresh()
            }, { showProtectedAppsDialog(ctx, onRefresh) }),
            PrivSwitch("doc", "Activity Log", "Keep a record of privacy activity", logOn, { next ->
                Store.put("priv_log_enabled", next)
                onRefresh()
            })
        )

        for (pr in privRows) {
            val rowCard = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(ctx, 13, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6))
                elevation = dp(ctx, 2).toFloat()
                if (pr.onCardTap != null) {
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { pr.onCardTap.invoke() }
                }
            }
            rowCard.addView(CosmicDeviceUi.iconTile(ctx, pr.icon, 0xFFEAF3FF.toInt(), 0xFF1A6BFF.toInt(), 32), LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)).apply { marginEnd = dp(ctx, 9) })
            rowCard.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(ctx, pr.title, 12.5f, CosmicTheme.INK_DARK, true))
                addView(tv(ctx, pr.sub, 10f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })
            rowCard.addView(CosmicDeviceUi.toggleSwitch(ctx, on = pr.checked, onToggle = pr.onToggle))
            rightCol.addView(rowCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })
        }

        split.addView(rightCol, LinearLayout.LayoutParams(0, -2, 0.59f))
        col.addView(split)

        // Live Recent Activity Card reading genuine entries from Privacy.entries()
        val recentCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 8))
            elevation = dp(ctx, 2).toFloat()
        }
        val recHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(ctx, 5))
        }
        recHead.addView(IconView(ctx, "clock", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)).apply { marginEnd = dp(ctx, 6) })
        recHead.addView(tv(ctx, "Recent Activity", 13.5f, CosmicTheme.INK_DARK, true))
        recHead.addView(
            CosmicDeviceUi.badgePill(ctx, "Live", 0xFFEAF3FF.toInt(), 0xFFC0D9FA.toInt(), 0xFF1A6BFF.toInt()),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(ctx, 8) }
        )
        recHead.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        recHead.addView(tv(ctx, "View All ›", 12f, 0xFF1A6BFF.toInt(), true).apply {
            minimumHeight = dp(ctx, 48)
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 8), 0, 0, 0)
            isClickable = true
            isFocusable = true
            setOnClickListener { onOpenActivityLog() }
        })
        recentCard.addView(recHead)

        val entries = Privacy.entries().take(4)
        if (entries.isEmpty()) {
            val emptyRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 2), dp(ctx, 6), dp(ctx, 2), dp(ctx, 6))
            }
            emptyRow.addView(CosmicDeviceUi.iconTile(ctx, "shield", 0xFFDFF7EA.toInt(), 0xFF147E44.toInt(), 26), LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 26)).apply { marginEnd = dp(ctx, 9) })
            emptyRow.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(ctx, "System Protected — No sensitive activity logged yet", 12f, CosmicTheme.INK_DARK, true))
                addView(tv(ctx, "Actions like Screen Reading, Vision & Blocked Apps appear here live", 10f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            emptyRow.addView(CosmicDeviceUi.badgePill(ctx, "Protected", 0xFFDFF7EA.toInt(), 0xFF9EE0BC.toInt(), 0xFF147E44.toInt()))
            recentCard.addView(emptyRow)
        } else {
            for ((idx, e) in entries.withIndex()) {
                val isBlocked = e.kind == "blocked" || e.kind == "sentinel_block" || e.kind == "sentinel_deny"
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(ctx, 2), dp(ctx, 5), dp(ctx, 2), dp(ctx, 5))
                }
                val iconName = when {
                    e.kind.contains("mic") -> "mic"
                    e.kind.contains("vision") || e.kind.contains("screen") -> "eye"
                    isBlocked -> "shield"
                    else -> "check"
                }
                row.addView(
                    CosmicDeviceUi.iconTile(
                        ctx,
                        iconName,
                        if (isBlocked) 0xFFEAF2FF.toInt() else 0xFFDFF7EA.toInt(),
                        if (isBlocked) 0xFF1A6BFF.toInt() else 0xFF147E44.toInt(),
                        26
                    ),
                    LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 26)).apply { marginEnd = dp(ctx, 9) }
                )
                row.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(ctx, Privacy.label(e.kind), 12f, CosmicTheme.INK_DARK, true))
                    addView(tv(ctx, e.what.ifBlank { "System" }, 10f, CosmicTheme.INK_MUTED).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })

                row.addView(tv(ctx, timeAgoLabel(e.t), 10f, CosmicTheme.INK_MUTED).apply {
                    setPadding(0, 0, dp(ctx, 8), 0)
                })
                row.addView(
                    if (isBlocked) {
                        CosmicDeviceUi.badgePill(ctx, "Blocked", 0xFFE7F1FF.toInt(), 0xFFBBD6FC.toInt(), 0xFF1A6BFF.toInt())
                    } else {
                        CosmicDeviceUi.badgePill(ctx, "Allowed", 0xFFDFF7EA.toInt(), 0xFF9EE0BC.toInt(), 0xFF147E44.toInt(), leadingIcon = "check")
                    }
                )
                recentCard.addView(row)
                if (idx < entries.lastIndex) {
                    recentCard.addView(View(ctx).apply { setBackgroundColor(0xFFE6EEF9.toInt()) }, LinearLayout.LayoutParams(-1, dp(ctx, 1).coerceAtLeast(1)))
                }
            }
        }
        col.addView(recentCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) })

        // Bottom Buttons: Save Changes + Reset to Default
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        footer.addView(
            CosmicDeviceUi.primaryBlueButton(ctx, "check", "Save Changes", testTag = "privacy_save_button") {
                Privacy.log("privacy_update", "Sentinel=${Sentinel.mode().shortLabel}, Lock=${Privacy.locked()}")
                Toast.makeText(ctx, "Privacy settings saved", Toast.LENGTH_SHORT).show()
                onRefresh()
            },
            LinearLayout.LayoutParams(dp(ctx, 196), -2).apply { marginEnd = dp(ctx, 14) }
        )
        footer.addView(
            CosmicDeviceUi.softOutlineButton(ctx, "refresh", "Reset to Default") {
                Sentinel.setMode(SentinelMode.BALANCED)
                Store.put("privlock", false)
                Store.put("priv_protected_apps_on", true)
                Store.put("priv_log_enabled", true)
                Privacy.log("privacy_update", "Privacy defaults restored")
                Toast.makeText(ctx, "Privacy settings reset to default", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        )
        col.addView(footer)

        scroll.addView(col)
        return scroll
    }

    private fun showAllSentinelModesDialog(ctx: Context, onRefresh: () -> Unit) {
        val dialog = AlertDialog.Builder(ctx).create()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.frostPanel(ctx, 20)
            setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
        }
        root.addView(CosmicSettingsCenter.settingsPillDivider(ctx, "SENTINEL", "shield"))
        root.addView(tv(ctx, "Sentinel Protection Mode", 19f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        root.addView(tv(ctx, "Choose how ULTRON handles sensitive actions", 11f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(ctx, 2), 0, dp(ctx, 10))
        })

        val curMode = Sentinel.mode()
        data class ModeSpec(val mode: SentinelMode, val title: String, val desc: String, val icon: String, val tint: Int, val bg: Int)
        val specs = listOf(
            ModeSpec(SentinelMode.DISABLED, "Full Auto", "Runs actions automatically without Sentinel prompts", "bolt", 0xFFEA580C.toInt(), 0xFFFFF4E0.toInt()),
            ModeSpec(SentinelMode.READ_ONLY, "Read-Only", "Safe inspect only — blocks Write & Sensitive tools", "eye", 0xFF6B42E8.toInt(), 0xFFEDE6FF.toInt()),
            ModeSpec(SentinelMode.BALANCED, "Normal", "Balanced — asks approval only on Sensitive actions", "shield", 0xFF1A6BFF.toInt(), 0xFFE6F0FF.toInt()),
            ModeSpec(SentinelMode.STRICT, "Strict", "Maximum protection — asks on Write & Sensitive actions", "lock", 0xFF147E44.toInt(), 0xFFDCF7E9.toInt())
        )

        for (sp in specs) {
            val active = curMode == sp.mode
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(ctx, 54)
                background = if (active) CosmicTheme.blueButton(ctx, 14) else CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FB.toInt(), 0xFFFFFFFF.toInt())
                setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
                isClickable = true
                isFocusable = true
                contentDescription = sp.title
                cosmicPress()
                setOnClickListener {
                    Sentinel.setMode(sp.mode)
                    Privacy.log("privacy_update", "Sentinel -> ${sp.title}")
                    dialog.dismiss()
                    onRefresh()
                }
            }
            card.addView(
                CosmicDeviceUi.iconTile(ctx, sp.icon, if (active) 0x33FFFFFF else sp.bg, if (active) Color.WHITE else sp.tint, 34),
                LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)).apply { marginEnd = dp(ctx, 10) }
            )
            card.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(ctx, sp.title, 13.5f, if (active) Color.WHITE else CosmicTheme.INK_DARK, true))
                addView(tv(ctx, sp.desc, 10f, if (active) 0xFFE2F0FF.toInt() else CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (active) {
                card.addView(FrameLayout(ctx).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
                    addView(IconView(ctx, "check", 0xFF1A6BFF.toInt()), FrameLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11), Gravity.CENTER))
                }, LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20)).apply { marginStart = dp(ctx, 6) })
            }
            root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })
        }

        root.addView(CosmicDeviceUi.softOutlineButton(ctx, "back", "Cancel") { dialog.dismiss() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(ctx, 2) })
        dialog.setView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }
}
