package com.sara.assistant

import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cosmic Frost-White Studio Tools:
 * 4. Automation / Workflow Builder (`studio_automation`)
 * 5. Logs / Live Debug Console (`studio_logs`)
 * 6. APK Builder / App Inspector (`appinspector`)
 */
object CosmicStudioTools {

    private fun dp(ctx: Context, v: Int) = CosmicDeviceUi.dp(ctx, v)
    private fun tv(ctx: Context, txt: String, sp: Float, col: Int, bold: Boolean = false) =
        CosmicDeviceUi.tv(ctx, txt, sp, col, bold)

    // ─── CUSTOM VECTOR VIEWS ──────────────────────────────────────────────────

    /** Subtle animated glowing cyan wave connector arrow between pipeline step cards. */
    private class WorkflowConnectorView(ctx: Context) : View(ctx) {
        private var phase = 0f
        private var anim: ValueAnimator? = null
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val wavePath = Path()
        private val chevPath = Path()

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            anim?.cancel()
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1900L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            anim = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cy = h / 2f

            // Soft outer cyan glow ribbon
            linePaint.strokeWidth = h * 0.28f
            linePaint.color = 0x2644A6FF
            wavePath.reset()
            wavePath.moveTo(0f, cy)
            wavePath.cubicTo(w * 0.3f, cy - h * 0.14f, w * 0.7f, cy + h * 0.14f, w, cy)
            c.drawPath(wavePath, linePaint)

            // Crisp animated core flow line
            linePaint.strokeWidth = h * 0.08f
            linePaint.shader = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(0xFF4CA5FF.toInt(), 0xFF7B6CFF.toInt(), 0xFF28C8C8.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
            c.drawPath(wavePath, linePaint)
            linePaint.shader = null

            // Moving glowing chevron pulse
            val px = w * (0.18f + 0.64f * phase)
            val sz = minOf(w * 0.20f, h * 0.22f)
            arrowPaint.strokeWidth = h * 0.08f
            arrowPaint.color = 0xDDF0FAFF.toInt()
            chevPath.reset()
            chevPath.moveTo(px - sz * 0.55f, cy - sz * 0.55f)
            chevPath.lineTo(px + sz * 0.25f, cy)
            chevPath.lineTo(px - sz * 0.55f, cy + sz * 0.55f)
            c.drawPath(chevPath, arrowPaint)

            // Static end arrow tip
            val tx = w * 0.86f
            arrowPaint.color = 0xFF2B7CFF.toInt()
            arrowPaint.strokeWidth = h * 0.09f
            chevPath.reset()
            chevPath.moveTo(tx - sz * 0.6f, cy - sz * 0.6f)
            chevPath.lineTo(tx + sz * 0.2f, cy)
            chevPath.lineTo(tx - sz * 0.6f, cy + sz * 0.6f)
            c.drawPath(chevPath, arrowPaint)
        }
    }

    /** Circular progress arc gauge for Workflow Status card. */
    private class WorkflowGaugeView(
        ctx: Context,
        private val activeSteps: Int,
        private val totalSteps: Int
    ) : View(ctx) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = 0xFFE3EDFB.toInt()
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFF4F8FF.toInt()
        }
        private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CosmicTheme.INK_DARK
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CosmicTheme.INK_MUTED
            textAlign = Paint.Align.CENTER
        }
        private val oval = RectF()

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width.toFloat()
            val h = height.toFloat()
            val d = minOf(w, h)
            if (d <= 0f) return
            val stroke = d * 0.11f
            val r = d / 2f - stroke * 0.7f
            val cx = w / 2f
            val cy = h / 2f
            oval.set(cx - r, cy - r, cx + r, cy + r)

            c.drawCircle(cx, cy, r - stroke * 0.3f, fillPaint)
            bgPaint.strokeWidth = stroke
            c.drawOval(oval, bgPaint)

            val ratio = if (totalSteps > 0) (activeSteps.toFloat() / totalSteps.toFloat()).coerceIn(0f, 1f) else 0f
            arcPaint.strokeWidth = stroke
            arcPaint.shader = LinearGradient(
                cx - r, cy - r, cx + r, cy + r,
                intArrayOf(0xFF4CA5FF.toInt(), 0xFF1A6BFF.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
            c.drawArc(oval, -90f, 360f * ratio, false, arcPaint)
            arcPaint.shader = null

            numPaint.textSize = d * 0.30f
            c.drawText(activeSteps.toString(), cx, cy + d * 0.04f, numPaint)
            subPaint.textSize = d * 0.125f
            c.drawText("Steps", cx, cy + d * 0.21f, subPaint)
        }
    }

    /** Crisp glossy Android Bot illustration with floating micro-badges for APK Builder header. */
    private class ApkAndroidBotArtView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val oval = RectF()

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val cx = w * 0.50f
            val cy = h * 0.52f
            val scale = minOf(w, h) / 110f

            // Subtle cosmic halo rings behind the bot
            ringP.strokeWidth = 1.5f * scale
            ringP.color = 0x333088FF
            c.drawCircle(cx, cy, 42f * scale, ringP)
            ringP.strokeWidth = 1.0f * scale
            ringP.color = 0x2220B8FF
            c.drawCircle(cx, cy, 52f * scale, ringP)

            // Soft green glow behind bot body
            p.shader = LinearGradient(
                cx, cy - 34f * scale, cx, cy + 36f * scale,
                intArrayOf(0x3858DF70, 0x0528B872),
                null,
                Shader.TileMode.CLAMP
            )
            c.drawCircle(cx, cy, 34f * scale, p)
            p.shader = null

            // Glossy Android body gradient
            val bodyGrad = LinearGradient(
                cx - 18f * scale, cy - 26f * scale, cx + 18f * scale, cy + 30f * scale,
                intArrayOf(0xFFA8F060.toInt(), 0xFF4AC942.toInt(), 0xFF1F9A32.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
            p.shader = bodyGrad

            // Antennae
            val antP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF62D849.toInt()
                strokeWidth = 3.2f * scale
                strokeCap = Paint.Cap.ROUND
            }
            c.drawLine(cx - 8f * scale, cy - 18f * scale, cx - 14f * scale, cy - 31f * scale, antP)
            c.drawLine(cx + 8f * scale, cy - 18f * scale, cx + 14f * scale, cy - 31f * scale, antP)

            // Head dome
            oval.set(cx - 18f * scale, cy - 24f * scale, cx + 18f * scale, cy + 6f * scale)
            c.drawArc(oval, 180f, 180f, true, p)

            // Eyes
            val eyeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            c.drawCircle(cx - 7.5f * scale, cy - 14f * scale, 2.4f * scale, eyeP)
            c.drawCircle(cx + 7.5f * scale, cy - 14f * scale, 2.4f * scale, eyeP)

            // Torso
            oval.set(cx - 18f * scale, cy - 6f * scale, cx + 18f * scale, cy + 25f * scale)
            c.drawRoundRect(oval, 5f * scale, 5f * scale, p)
            // White neck seam
            val seamP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xEEFFFFFF.toInt()
                strokeWidth = 2.0f * scale
            }
            c.drawLine(cx - 18f * scale, cy - 6.5f * scale, cx + 18f * scale, cy - 6.5f * scale, seamP)

            // Arms
            oval.set(cx - 27f * scale, cy - 4f * scale, cx - 20f * scale, cy + 16f * scale)
            c.drawRoundRect(oval, 3.5f * scale, 3.5f * scale, p)
            oval.set(cx + 20f * scale, cy - 4f * scale, cx + 27f * scale, cy + 16f * scale)
            c.drawRoundRect(oval, 3.5f * scale, 3.5f * scale, p)

            // Legs
            oval.set(cx - 11f * scale, cy + 20f * scale, cx - 4f * scale, cy + 36f * scale)
            c.drawRoundRect(oval, 3.5f * scale, 3.5f * scale, p)
            oval.set(cx + 4f * scale, cy + 20f * scale, cx + 11f * scale, cy + 36f * scale)
            c.drawRoundRect(oval, 3.5f * scale, 3.5f * scale, p)
            p.shader = null
        }
    }

    // ─── 4. AUTOMATION / WORKFLOW BUILDER ─────────────────────────────────────

    private val wfFmt = SimpleDateFormat("hh:mm a", Locale.getDefault())
    private val wfDayFmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
    @Volatile private var wfBusy = false

    fun buildAutomation(
        act: Activity,
        onBack: () -> Unit,
        onOpenRoutines: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val hd = Handler(Looper.getMainLooper())
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 4), dp(act, 2), dp(act, 4), dp(act, 8))
        }

        val routines = Routines.list()
        val triggerOpt = Store.s("wf_trigger", "Voice or time based")
        val actionOpt = Store.s("wf_action", routines.firstOrNull()?.name ?: "Good Morning Briefing")
        val condOpt = Store.s("wf_condition", "Check if, then do")
        val reportOpt = Store.s("wf_report", "Send summary & log")

        // Header trailing: Workflow Builder pill + history + more
        val trailing = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                CosmicDeviceUi.badgePill(act, "Workflow Builder", 0xFFEAF3FF.toInt(), 0xFFBBD6FC.toInt(), 0xFF1A6BFF.toInt(), leadingIcon = "sparkle"),
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) }
            )
            addView(FrameLayout(act).apply {
                minimumWidth = dp(act, 48)
                minimumHeight = dp(act, 48)
                isClickable = true
                isFocusable = true
                contentDescription = "Workflow History"
                addView(FrameLayout(act).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xFFF3F7FF.toInt())
                        setStroke(dp(act, 1), 0xFFC5DAF8.toInt())
                    }
                    addView(IconView(act, "clock", 0xFF34568A.toInt()), FrameLayout.LayoutParams(dp(act, 15), dp(act, 15), Gravity.CENTER))
                }, FrameLayout.LayoutParams(dp(act, 32), dp(act, 32), Gravity.CENTER))
                setOnClickListener { showWorkflowHistory(act) }
            })
            addView(FrameLayout(act).apply {
                minimumWidth = dp(act, 48)
                minimumHeight = dp(act, 48)
                isClickable = true
                isFocusable = true
                contentDescription = "More workflow options"
                addView(FrameLayout(act).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xFFF3F7FF.toInt())
                        setStroke(dp(act, 1), 0xFFC5DAF8.toInt())
                    }
                    addView(tv(act, "•••", 10.5f, 0xFF34568A.toInt(), true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
                }, FrameLayout.LayoutParams(dp(act, 32), dp(act, 32), Gravity.CENTER))
                setOnClickListener {
                    AlertDialog.Builder(act).setTitle("Workflow Options")
                        .setItems(arrayOf("Manage Voice Routines", "View History", "Reset Pipeline to Default")) { _, w ->
                            when (w) {
                                0 -> onOpenRoutines()
                                1 -> showWorkflowHistory(act)
                                2 -> {
                                    resetWorkflowDefaults()
                                    Toast.makeText(act, "Workflow reset to defaults", Toast.LENGTH_SHORT).show()
                                    onRefresh()
                                }
                            }
                        }.show()
                }
            })
        }

        col.addView(CosmicStudioCenter.studioBreadcrumb(act, "Automation", onBack, trailing = trailing, showCheck = true))

        // Hero title
        col.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(act, "Automation", 26f, CosmicTheme.INK_DARK, true))
            addView(FrameLayout(act).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFF2B88FF.toInt())
                }
                addView(IconView(act, "check", Color.WHITE), FrameLayout.LayoutParams(dp(act, 12), dp(act, 12), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(act, 22), dp(act, 22)).apply { marginStart = dp(act, 8) })
        })
        col.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 8))
            addView(tv(act, "Workflow builder", 13.5f, CosmicTheme.INK_MUTED))
            addView(View(act).apply { setBackgroundColor(0xFFA9C8F5.toInt()) }, LinearLayout.LayoutParams(dp(act, 72), dp(act, 1).coerceAtLeast(1)).apply { marginStart = dp(act, 10) })
            addView(View(act).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF3E8FFF.toInt()) } }, LinearLayout.LayoutParams(dp(act, 5), dp(act, 5)))
        })

        // 4 Connected Horizontal Visual Pipeline Step Cards
        data class StepSpec(
            val storeKey: String,
            val title: String,
            val subtitle: String,
            val icon: String,
            val iconBg: Int,
            val iconTint: Int,
            val pillBg: Int,
            val pillText: Int,
            val status: String,
            val options: Array<String>
        )

        val steps = listOf(
            StepSpec(
                "wf_trigger", "Trigger", triggerOpt, "bolt",
                0xFFDCEBFF.toInt(), 0xFF1A6BFF.toInt(), 0xFFE3F0FF.toInt(), 0xFF1A6BFF.toInt(),
                "Active", arrayOf("Voice or time based", "On Wake Word", "Morning Schedule", "Manual Tap")
            ),
            StepSpec(
                "wf_action", "Action", actionOpt, "play",
                0xFFEAE2FF.toInt(), 0xFF6B42E8.toInt(), 0xFFEFE9FF.toInt(), 0xFF6B42E8.toInt(),
                "Ready", (routines.map { it.name } + "Run a task or command").distinct().toTypedArray()
            ),
            StepSpec(
                "wf_condition", "Condition", condOpt, "workflow",
                0xFFFFF1D9.toInt(), 0xFFD98412.toInt(), 0xFFFFF2DB.toInt(), 0xFFB86B09.toInt(),
                "Ready", arrayOf("Check if, then do", "Only if Battery > 15%", "Only if Online", "Always execute")
            ),
            StepSpec(
                "wf_report", "Report", reportOpt, "chart",
                0xFFDDF7EC.toInt(), 0xFF129A67.toInt(), 0xFFE0F8EE.toInt(), 0xFF128056.toInt(),
                "Ready", arrayOf("Send summary & log", "Speak result aloud", "Log only (silent)", "Save to Activity Log")
            )
        )

        val pipeRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(act, 2), 0, dp(act, 10))
        }
        steps.forEachIndexed { idx, sp ->
            val card = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = CosmicTheme.whiteCard(act, 15, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 7), dp(act, 9), dp(act, 7), dp(act, 8))
                elevation = dp(act, 2).toFloat()
                isClickable = true
                isFocusable = true
                contentDescription = "Edit ${sp.title}: ${sp.subtitle}"
                cosmicPress()
                setOnClickListener {
                    AlertDialog.Builder(act).setTitle("Configure ${sp.title}")
                        .setSingleChoiceItems(sp.options, sp.options.indexOf(sp.subtitle).coerceAtLeast(0)) { d, w ->
                            Store.put(sp.storeKey, sp.options[w])
                            d.dismiss()
                            onRefresh()
                        }.setNegativeButton("Cancel", null).show()
                }
            }
            card.addView(FrameLayout(act).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(sp.iconBg)
                }
                addView(IconView(act, sp.icon, sp.iconTint), FrameLayout.LayoutParams(dp(act, 19), dp(act, 19), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(act, 36), dp(act, 36)).apply { bottomMargin = dp(act, 5) })
            card.addView(tv(act, sp.title, 12.5f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
            card.addView(tv(act, sp.subtitle, 9.5f, CosmicTheme.INK_MUTED).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(act, 1), 0, dp(act, 5))
            })
            card.addView(CosmicDeviceUi.badgePill(act, sp.status, sp.pillBg, sp.pillBg, sp.pillText, dotColor = sp.iconTint))

            pipeRow.addView(card, LinearLayout.LayoutParams(0, -2, 1f))
            if (idx < steps.lastIndex) {
                pipeRow.addView(WorkflowConnectorView(act), LinearLayout.LayoutParams(dp(act, 28), dp(act, 34)))
            }
        }
        col.addView(pipeRow)

        // Middle Split: Voice Routines | Workflow Status Gauge
        val split = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }

        // Left: Voice Routines Card
        val routinesCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 15, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 8), dp(act, 8), dp(act, 8))
            elevation = dp(act, 2).toFloat()
        }
        val rHead = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 2))
        }
        rHead.addView(FrameLayout(act).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFE5F0FF.toInt()) }
            addView(IconView(act, "mic", 0xFF1A6BFF.toInt()), FrameLayout.LayoutParams(dp(act, 13), dp(act, 13), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(act, 24), dp(act, 24)).apply { marginEnd = dp(act, 7) })
        rHead.addView(tv(act, "Voice Routines", 13f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        rHead.addView(tv(act, "› Manage ↗", 10.5f, 0xFF1A6BFF.toInt(), true).apply {
            minimumHeight = dp(act, 48)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = "Manage Voice Routines"
            setOnClickListener { onOpenRoutines() }
        })
        routinesCard.addView(rHead)

        val rIcons = listOf("mic" to 0xFF1A6BFF.toInt(), "moon" to 0xFF7B5CFF.toInt(), "bolt" to 0xFFEA8A1A.toInt(), "shield" to 0xFF14A86F.toInt())
        routines.take(4).forEachIndexed { idx, r ->
            val enabled = Store.b("wf_routine_on_${r.id}", idx < 3)
            val pair = rIcons[idx % rIcons.size]
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(act, 48)
                isClickable = true
                isFocusable = true
                cosmicPress()
                setOnClickListener {
                    runRoutineNow(act, hd, r, reportOpt, onRefresh)
                }
            }
            row.addView(IconView(act, pair.first, pair.second), LinearLayout.LayoutParams(dp(act, 16), dp(act, 16)).apply { marginEnd = dp(act, 8) })
            row.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, r.name, 11.5f, CosmicTheme.INK_DARK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                addView(tv(act, "\"${r.trigger}\" • ${r.actions.size} actions", 9.5f, CosmicTheme.INK_MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(CosmicDeviceUi.toggleSwitch(act, on = enabled) { next ->
                Store.put("wf_routine_on_${r.id}", next)
                onRefresh()
            })
            routinesCard.addView(row)
            if (idx < minOf(routines.size, 4) - 1) {
                routinesCard.addView(View(act).apply { setBackgroundColor(0xFFE7EFFA.toInt()) }, LinearLayout.LayoutParams(-1, dp(act, 1).coerceAtLeast(1)))
            }
        }
        split.addView(routinesCard, LinearLayout.LayoutParams(0, -2, 0.56f).apply { marginEnd = dp(act, 8) })

        // Right: Workflow Status Gauge Card
        val totalRuns = Store.i("wf_runs_total", 0)
        val okRuns = Store.i("wf_runs_ok", 0)
        val lastMs = Store.s("wf_last_run").toLongOrNull() ?: 0L
        val lastTxt = if (lastMs > 0L) "Today, ${wfFmt.format(Date(lastMs))}" else "Not run yet"
        val ratePct = if (totalRuns > 0) ((okRuns * 100) / totalRuns).coerceIn(0, 100) else 100

        val statusCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 15, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8))
            elevation = dp(act, 2).toFloat()
        }
        statusCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
            addView(IconView(act, "wave", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 15), dp(act, 15)).apply { marginEnd = dp(act, 6) })
            addView(tv(act, "Workflow Status", 13f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(View(act).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (wfBusy) 0xFF22C55E.toInt() else 0xFF5D9BFF.toInt()) } }, LinearLayout.LayoutParams(dp(act, 7), dp(act, 7)))
        })

        val gaugeSplit = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val gaugeCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(WorkflowGaugeView(act, 4, 4), LinearLayout.LayoutParams(dp(act, 78), dp(act, 78)))
            addView(tv(act, "Connected", 10f, CosmicTheme.INK_MUTED).apply { setPadding(0, dp(act, 2), 0, 0) })
        }
        gaugeSplit.addView(gaugeCol, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 10) })

        val metricsCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        metricsCol.addView(tv(act, "• Last Run", 9.5f, CosmicTheme.INK_MUTED))
        metricsCol.addView(tv(act, lastTxt, 10.5f, 0xFF148A56.toInt(), true).apply { setPadding(0, 0, 0, dp(act, 4)) })
        metricsCol.addView(tv(act, "• Success Rate", 9.5f, CosmicTheme.INK_MUTED))
        metricsCol.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(act, "$ratePct%", 10.5f, CosmicTheme.INK_DARK, true).apply { setPadding(0, 0, dp(act, 6), 0) })
            addView(ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = ratePct
                progressTintList = android.content.res.ColorStateList.valueOf(0xFF28C884.toInt())
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE3EDFB.toInt())
            }, LinearLayout.LayoutParams(dp(act, 46), dp(act, 6)))
        })
        metricsCol.addView(tv(act, "• Next Run", 9.5f, CosmicTheme.INK_MUTED).apply { setPadding(0, dp(act, 4), 0, 0) })
        metricsCol.addView(tv(act, triggerOpt, 10.5f, CosmicTheme.INK_DARK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        gaugeSplit.addView(metricsCol, LinearLayout.LayoutParams(0, -2, 1f))
        statusCard.addView(gaugeSplit)

        statusCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(act, 8), 0, 0)
            addView(FrameLayout(act).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF22C55E.toInt()) }
                addView(IconView(act, "check", Color.WHITE), FrameLayout.LayoutParams(dp(act, 8), dp(act, 8), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 6) })
            addView(tv(act, if (wfBusy) "Executing workflow steps…" else "Automation is running smoothly", 10f, CosmicTheme.INK_MUTED))
        })
        split.addView(statusCard, LinearLayout.LayoutParams(0, -2, 0.44f))
        col.addView(split, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 10) })

        // Footer Controls: Run Workflow | Reset to Default | View History ›
        val footer = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        footer.addView(CosmicDeviceUi.primaryBlueButton(act, "play", if (wfBusy) "Running…" else "Run Workflow", testTag = "run_workflow_btn") {
            if (wfBusy) return@primaryBlueButton
            val cond = Store.s("wf_condition", "Check if, then do")
            if (cond.contains("Battery", true) && CosmicShell.readBatteryPct(act) <= 15) {
                Toast.makeText(act, "Condition stopped: Battery is 15% or below", Toast.LENGTH_LONG).show()
                Privacy.log("studio_workflow", "Condition blocked (low battery)")
                return@primaryBlueButton
            }
            if (cond.contains("Online", true) && !CosmicShell.isNetworkOnline(act)) {
                Toast.makeText(act, "Condition stopped: Device is offline", Toast.LENGTH_LONG).show()
                Privacy.log("studio_workflow", "Condition blocked (offline)")
                return@primaryBlueButton
            }
            val chosenName = Store.s("wf_action", routines.firstOrNull()?.name.orEmpty())
            val target = routines.firstOrNull { it.name.equals(chosenName, true) }
                ?: routines.firstOrNull { Store.b("wf_routine_on_${it.id}", true) }
                ?: routines.firstOrNull()
            if (target == null) {
                Toast.makeText(act, "No routines available. Add one in Manage Routines.", Toast.LENGTH_SHORT).show()
                return@primaryBlueButton
            }
            runRoutineNow(act, hd, target, reportOpt, onRefresh)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 8) })

        footer.addView(CosmicDeviceUi.softOutlineButton(act, "refresh", "Reset to Default") {
            resetWorkflowDefaults()
            Toast.makeText(act, "Pipeline reset to defaults", Toast.LENGTH_SHORT).show()
            onRefresh()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 8) })

        footer.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(act, 48)
            setPadding(dp(act, 8), dp(act, 6), dp(act, 8), dp(act, 6))
            isClickable = true
            isFocusable = true
            contentDescription = "View History"
            cosmicPress()
            addView(IconView(act, "clock", 0xFF34568A.toInt()), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 5) })
            addView(tv(act, "View History ›", 11.5f, CosmicTheme.INK_DARK, true))
            setOnClickListener { showWorkflowHistory(act) }
        })
        col.addView(footer)

        scroll.addView(col)
        return scroll
    }

    private fun resetWorkflowDefaults() {
        Store.put("wf_trigger", "Voice or time based")
        Store.put("wf_action", Routines.list().firstOrNull()?.name ?: "Good Morning Briefing")
        Store.put("wf_condition", "Check if, then do")
        Store.put("wf_report", "Send summary & log")
    }

    private fun runRoutineNow(
        act: Activity,
        hd: Handler,
        r: Routines.Routine,
        reportOpt: String,
        onRefresh: () -> Unit
    ) {
        if (wfBusy) return
        wfBusy = true
        onRefresh()
        Thread {
            val out = try {
                Routines.execute(act.applicationContext, r)
            } catch (e: Throwable) {
                "ERROR: ${e.message ?: "Routine failed"}"
            }
            val ok = !out.startsWith("ERROR:")
            val total = Store.i("wf_runs_total", 0) + 1
            val oks = Store.i("wf_runs_ok", 0) + if (ok) 1 else 0
            Store.put("wf_runs_total", total)
            Store.put("wf_runs_ok", oks)
            Store.put("wf_last_run", System.currentTimeMillis().toString())
            Privacy.log("studio_workflow", "${r.name} (${if (ok) "ok" else "err"})")
            ActivityLog.result("workflow:${r.name}", out)
            hd.post {
                wfBusy = false
                if (!reportOpt.contains("silent", true)) {
                    AlertDialog.Builder(act)
                        .setTitle(if (ok) "Workflow Completed" else "Workflow Issue")
                        .setMessage(out)
                        .setPositiveButton("OK", null)
                        .setNeutralButton("Copy") { _, _ ->
                            (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                .setPrimaryClip(ClipData.newPlainText("workflow_result", out))
                            Toast.makeText(act, "Result copied", Toast.LENGTH_SHORT).show()
                        }
                        .show()
                } else {
                    Toast.makeText(act, "Ran '${r.name}'", Toast.LENGTH_SHORT).show()
                }
                onRefresh()
            }
        }.start()
    }

    private fun showWorkflowHistory(act: Activity) {
        val entries = Privacy.entries()
            .filter { it.kind == "studio_workflow" || it.kind.contains("routine", true) }
            .take(25)
        val msg = if (entries.isEmpty()) {
            "No workflow runs recorded yet.\nTap 'Run Workflow' to execute your pipeline."
        } else {
            entries.joinToString("\n") { "${wfDayFmt.format(Date(it.t))}  •  ${it.what}" }
        }
        AlertDialog.Builder(act)
            .setTitle("Workflow Run History")
            .setMessage(msg)
            .setPositiveButton("Close", null)
            .show()
    }

    // ─── 5. LOGS / LIVE DEBUG CONSOLE ─────────────────────────────────────────

    private data class LogLine(val ts: Long, val level: String, val tag: String, val text: String)
    private val logTimeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    @Volatile private var logFilter = "ALL"
    @Volatile private var logQuery = ""

    fun buildLogs(
        act: Activity,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val hd = Handler(Looper.getMainLooper())
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 4), dp(act, 2), dp(act, 4), dp(act, 6))
        }

        val liveBadge = CosmicDeviceUi.badgePill(
            act,
            "LIVE  Streaming",
            0xFFE9FAF2.toInt(),
            0xFF9EE0BC.toInt(),
            0xFF147E44.toInt(),
            dotColor = 0xFF22C55E.toInt()
        )
        root.addView(CosmicStudioCenter.studioBreadcrumb(act, "Logs", onBack, trailing = liveBadge))

        // Header: Logs + check | Clear + Export
        val head = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        val tCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        tCol.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(act, "Logs", 25f, CosmicTheme.INK_DARK, true))
            addView(FrameLayout(act).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFFE6FAF1.toInt())
                    setStroke(dp(act, 2), 0xFF22C55E.toInt())
                }
                addView(IconView(act, "check", 0xFF148A56.toInt()), FrameLayout.LayoutParams(dp(act, 12), dp(act, 12), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(act, 22), dp(act, 22)).apply { marginStart = dp(act, 8) })
        })
        tCol.addView(tv(act, "Debug Console", 12.5f, CosmicTheme.INK_MUTED))
        head.addView(tCol, LinearLayout.LayoutParams(0, -2, 1f))

        head.addView(CosmicStudioCenter.smallOutlineBtn(act, "trash", "Clear") {
            AlertDialog.Builder(act)
                .setTitle("Clear Live Logs?")
                .setMessage("This clears the in-memory Activity Log buffer.")
                .setPositiveButton("Clear") { _, _ ->
                    ActivityLog.clear()
                    Toast.makeText(act, "Logs cleared", Toast.LENGTH_SHORT).show()
                    onRefresh()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 7) })

        head.addView(CosmicDeviceUi.primaryBlueButton(act, "download", "Export", testTag = "export_logs_btn") {
            exportLogs(act)
        })
        root.addView(head)

        // Filter Chips + Search + Auto-scroll
        val autoScroll = Store.b("logs_auto_scroll", true)
        val filterBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        val chipsScroll = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false }
        val chipsRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val filters = listOf(
            Triple("ALL", "All", 0xFF1A6BFF.toInt()),
            Triple("ERROR", "Errors", 0xFFE23D4C.toInt()),
            Triple("WARN", "Warnings", 0xFFE5A212.toInt()),
            Triple("INFO", "Info", 0xFF1EAE6D.toInt())
        )
        for ((code, lbl, dot) in filters) {
            val active = logFilter == code
            chipsRow.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(act, 48)
                setPadding(dp(act, 10), dp(act, 5), dp(act, 10), dp(act, 5))
                isClickable = true
                isFocusable = true
                contentDescription = "Filter $lbl"
                cosmicPress()
                background = if (active) {
                    CosmicTheme.blueButton(act, 16)
                } else {
                    CosmicTheme.pillChip(act, 0xFFF3F7FF.toInt(), 0xFFD0E0F7.toInt(), 16)
                }
                addView(tv(act, lbl, 10.5f, if (active) Color.WHITE else CosmicTheme.INK_DARK, true))
                addView(View(act).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (active) 0x99FFFFFF.toInt() else dot)
                    }
                }, LinearLayout.LayoutParams(dp(act, 6), dp(act, 6)).apply { marginStart = dp(act, 5) })
                setOnClickListener {
                    logFilter = code
                    onRefresh()
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 5) })
        }
        chipsScroll.addView(chipsRow)
        filterBar.addView(chipsScroll, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 6) })

        val logListCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val logScroll = ScrollView(act).apply {
            isVerticalScrollBarEnabled = true
            addView(logListCol)
        }

        val searchEt = EditText(act).apply {
            hint = "Search logs..."
            setText(logQuery)
            setHintTextColor(CosmicTheme.INK_MUTED)
            setTextColor(CosmicTheme.INK_DARK)
            textSize = 11.5f
            setSingleLine(true)
            background = null
            setPadding(dp(act, 4), dp(act, 4), dp(act, 4), dp(act, 4))
        }
        filterBar.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(act, 0xFFF8FBFF.toInt(), 0xFFC5DAF8.toInt(), 16)
            setPadding(dp(act, 8), 0, dp(act, 8), 0)
            addView(IconView(act, "search", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 4) })
            addView(searchEt, LinearLayout.LayoutParams(dp(act, 108), dp(act, 36)))
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) })

        filterBar.addView(CosmicDeviceUi.toggleSwitch(act, on = autoScroll) { next ->
            Store.put("logs_auto_scroll", next)
            onRefresh()
        })
        filterBar.addView(tv(act, "Auto-scroll", 9.5f, CosmicTheme.INK_MUTED, true).apply {
            setPadding(dp(act, 2), 0, 0, 0)
        })
        root.addView(filterBar)

        fun collectAllLines(): List<LogLine> {
            val out = ArrayList<LogLine>()
            for (e in ActivityLog.snapshot()) {
                val lvl = when (e.kind) {
                    ActivityLog.Kind.ERROR -> "ERROR"
                    ActivityLog.Kind.CMD -> "INFO"
                    else -> if (e.text.contains("warn", true) || e.text.contains("timeout", true) || e.text.contains("spike", true)) "WARN" else "INFO"
                }
                val tg = when (e.kind) {
                    ActivityLog.Kind.URL -> "Browser"
                    ActivityLog.Kind.FILE -> "Studio"
                    ActivityLog.Kind.CMD -> "Terminal"
                    ActivityLog.Kind.TOOL -> "Tool"
                    ActivityLog.Kind.ERROR -> "Error"
                    ActivityLog.Kind.INFO -> "System"
                }
                out.add(LogLine(e.ts, lvl, tg, e.text))
            }
            for (p in Privacy.entries().take(120)) {
                val lvl = when {
                    p.kind == "sentinel_block" || p.kind == "blocked" || p.kind == "sentinel_deny" -> "WARN"
                    p.what.contains("error", true) || p.what.contains("fail", true) -> "ERROR"
                    else -> "INFO"
                }
                val tg = Privacy.label(p.kind).take(14)
                out.add(LogLine(p.t, lvl, tg, p.what.ifBlank { p.kind }))
            }
            out.sortWith(compareBy<LogLine> { it.ts })
            return if (autoScroll) out else out.reversed()
        }

        val countRef = arrayOfNulls<TextView>(1)

        fun renderRows() {
            val all = collectAllLines()
            val q = logQuery.trim().lowercase()
            val filtered = all.filter { line ->
                (logFilter == "ALL" || line.level == logFilter) &&
                    (q.isEmpty() || line.text.lowercase().contains(q) || line.tag.lowercase().contains(q) || line.level.lowercase().contains(q))
            }.take(160)

            countRef[0]?.text = all.size.toString()
            logListCol.removeAllViews()

            if (filtered.isEmpty()) {
                logListCol.addView(tv(act, if (all.isEmpty()) "No logs recorded yet. Run an agent, tool, browser action, or workflow to stream live events here." else "No logs match your filter or search.", 11.5f, CosmicTheme.INK_MUTED).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(act, 16), dp(act, 28), dp(act, 16), dp(act, 28))
                })
                return
            }

            filtered.forEachIndexed { idx, line ->
                val isErr = line.level == "ERROR"
                val isWarn = line.level == "WARN"
                val rowBg = when {
                    isErr -> 0xFFFDEBEB.toInt()
                    idx % 2 == 1 -> 0xFFF4F8FF.toInt()
                    else -> 0xFAFFFFFF.toInt()
                }
                val pillBg = when {
                    isErr -> 0xFFE2444F.toInt()
                    isWarn -> 0xFFE8A61B.toInt()
                    else -> 0xFF2CC97E.toInt()
                }
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundColor(rowBg)
                    setPadding(dp(act, 8), dp(act, 5), dp(act, 8), dp(act, 5))
                    minimumHeight = dp(act, 34)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        AlertDialog.Builder(act)
                            .setTitle("${line.level} • ${line.tag}")
                            .setMessage("${logTimeFmt.format(Date(line.ts))}\n\n${line.text}")
                            .setPositiveButton("Close", null)
                            .setNeutralButton("Copy") { _, _ ->
                                (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                    .setPrimaryClip(ClipData.newPlainText("log_entry", "${logTimeFmt.format(Date(line.ts))} [${line.level}] ${line.tag}: ${line.text}"))
                                Toast.makeText(act, "Log copied", Toast.LENGTH_SHORT).show()
                            }
                            .show()
                    }
                }
                row.addView(tv(act, logTimeFmt.format(Date(line.ts)), 9.5f, CosmicTheme.INK_MUTED).apply {
                    typeface = Typeface.MONOSPACE
                }, LinearLayout.LayoutParams(dp(act, 56), -2))

                row.addView(tv(act, line.level, 8.8f, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        cornerRadius = dp(act, 9).toFloat()
                        setColor(pillBg)
                    }
                    setPadding(dp(act, 6), dp(act, 2), dp(act, 6), dp(act, 2))
                }, LinearLayout.LayoutParams(dp(act, 46), -2).apply { marginEnd = dp(act, 7) })

                row.addView(tv(act, line.tag, 10f, if (isErr) 0xFFAE202A.toInt() else 0xFF1A6BFF.toInt(), true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(dp(act, 68), -2).apply { marginEnd = dp(act, 7) })

                row.addView(tv(act, line.text, 10f, CosmicTheme.INK_DARK).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 6) })

                row.addView(View(act).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (isErr) 0xFFE2444F.toInt() else if (isWarn) 0xFFE8A61B.toInt() else 0xFF28C884.toInt())
                    }
                }, LinearLayout.LayoutParams(dp(act, 6), dp(act, 6)))
                logListCol.addView(row)
                logListCol.addView(View(act).apply { setBackgroundColor(0xFFE7EFFA.toInt()) }, LinearLayout.LayoutParams(-1, 1))
            }

            if (autoScroll) {
                logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }

        // Log Frame Container
        val consoleCard = FrameLayout(act).apply {
            background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            elevation = dp(act, 2).toFloat()
            clipToOutline = true
            addView(logScroll, FrameLayout.LayoutParams(-1, -1))
        }
        root.addView(consoleCard, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(act, 7) })

        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {
                logQuery = s?.toString().orEmpty()
                renderRows()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        // Bottom Live System Status Strip
        val cpu = CosmicShell.readCpuPct()
        val ram = CosmicShell.readRamPct(act)
        val online = CosmicShell.isNetworkOnline(act)
        val ramText = readRamGbSummary(act)
        val upSec = SystemClock.elapsedRealtime() / 1000L
        val uptimeStr = String.format(Locale.US, "%02d:%02d:%02d", upSec / 3600L, (upSec % 3600L) / 60L, upSec % 60L)

        val statusBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xF5FFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6))
            elevation = dp(act, 2).toFloat()
        }
        statusBar.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(View(act).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (online) 0xFF22C55E.toInt() else 0xFFE2444F.toInt()) } }, LinearLayout.LayoutParams(dp(act, 7), dp(act, 7)).apply { bottomMargin = dp(act, 2) })
            addView(tv(act, "System\nStatus", 8.5f, CosmicTheme.INK_MUTED, true).apply { gravity = Gravity.CENTER })
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 10) })

        fun addMetric(icon: String, iconColor: Int, title: String, value: String, sub: String, pct: Int, barColor: Int) {
            val m = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            m.addView(IconView(act, icon, iconColor), LinearLayout.LayoutParams(dp(act, 18), dp(act, 18)).apply { marginEnd = dp(act, 6) })
            m.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, title, 8.8f, CosmicTheme.INK_MUTED, true))
                addView(tv(act, value, 13f, CosmicTheme.INK_DARK, true))
                addView(ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = pct.coerceIn(0, 100)
                    progressTintList = android.content.res.ColorStateList.valueOf(barColor)
                    progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE3EDFB.toInt())
                }, LinearLayout.LayoutParams(dp(act, 56), dp(act, 5)))
                addView(tv(act, sub, 8f, CosmicTheme.INK_MUTED))
            })
            statusBar.addView(m, LinearLayout.LayoutParams(0, -2, 1f))
        }

        addMetric("cpu", 0xFF1A6BFF.toInt(), "CPU", "$cpu%", "${Runtime.getRuntime().availableProcessors()} Cores", cpu, 0xFF1A6BFF.toInt())
        addMetric("layers", 0xFF7B5CFF.toInt(), "RAM", "$ram%", ramText, ram, 0xFF8B5CFF.toInt())
        addMetric("globe", 0xFF14B87A.toInt(), "Network", if (online) "Online" else "Offline", if (online) "Stable" else "Check Wi-Fi", if (online) 100 else 10, if (online) 0xFF22C55E.toInt() else 0xFFE2444F.toInt())

        val logsCountTv = tv(act, "0", 10.5f, CosmicTheme.INK_DARK, true)
        countRef[0] = logsCountTv
        statusBar.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(act, "Uptime", 8.5f, CosmicTheme.INK_MUTED))
            addView(tv(act, uptimeStr, 10f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "Total Logs", 8.5f, CosmicTheme.INK_MUTED).apply { setPadding(0, dp(act, 2), 0, 0) })
            addView(logsCountTv)
        }, LinearLayout.LayoutParams(-2, -2))
        root.addView(statusBar)

        renderRows()

        // Attach live listener safely for lifecycle without leaking Activity
        val liveCb: () -> Unit = { hd.post { renderRows() } }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                ActivityLog.listener = liveCb
            }
            override fun onViewDetachedFromWindow(v: View) {
                if (ActivityLog.listener === liveCb) ActivityLog.listener = null
            }
        })

        return root
    }

    private fun readRamGbSummary(ctx: Context): String = try {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val usedGb = (mi.totalMem - mi.availMem) / (1024.0 * 1024.0 * 1024.0)
        val totalGb = mi.totalMem / (1024.0 * 1024.0 * 1024.0)
        String.format(Locale.US, "%.1f / %.1f GB", usedGb, totalGb)
    } catch (_: Throwable) {
        "System RAM"
    }

    private fun exportLogs(act: Activity) {
        val sb = StringBuilder()
        sb.append("ULTRON Debug Console Export — ").append(Date()).append("\n\n")
        sb.append("=== ACTIVITY LOG ===\n").append(ActivityLog.asText().ifBlank { "(empty)" }).append("\n\n")
        sb.append("=== PRIVACY & SYSTEM LOG ===\n")
        for (p in Privacy.entries().take(200)) {
            sb.append(Privacy.stamp(p.t)).append(" [").append(p.kind).append("] ").append(p.what).append('\n')
        }
        val text = sb.toString()
        try {
            val dir = File(act.filesDir, "logs").apply { mkdirs() }
            val out = File(dir, "ultron_log_${System.currentTimeMillis()}.txt")
            out.writeText(text)
            (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("ultron_logs", text))
            Toast.makeText(act, "Exported ${out.name} & copied to clipboard", Toast.LENGTH_LONG).show()
        } catch (e: Throwable) {
            Toast.makeText(act, "Export failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // ─── 6. APK BUILDER / APP INSPECTOR ───────────────────────────────────────

    private data class InspectedApp(
        val label: String,
        val pkg: String,
        val version: String,
        val sizeMb: String,
        val perms: List<String>,
        val isProject: Boolean,
        val isSelf: Boolean,
        val isSystem: Boolean,
        val sourceDir: String
    )

    @Volatile private var apkSearchQuery = ""
    @Volatile private var apkShowSystem = false
    @Volatile private var selectedPkg = ""

    fun buildApkBuilder(
        act: Activity,
        onBack: () -> Unit,
        onNavigate: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val hd = Handler(Looper.getMainLooper())
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 4), dp(act, 2), dp(act, 4), dp(act, 8))
        }

        col.addView(
            CosmicStudioCenter.studioBreadcrumb(
                act,
                "APK Builder",
                onBack,
                trailing = CosmicDeviceUi.badgePill(
                    act,
                    "App Inspector",
                    0xFFEAF3FF.toInt(),
                    0xFFBBD6FC.toInt(),
                    0xFF1A6BFF.toInt(),
                    leadingIcon = "shield"
                )
            )
        )

        val selfPkg = act.packageName
        val selfSizeMb = formatFileMb(act.applicationInfo.sourceDir)

        // Hero Row: Title + Android Bot Graphic + Floating Micro-Badges
        val hero = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 4))
        }
        val heroLeft = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        heroLeft.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val spb = SpannableStringBuilder("APK Builder")
            spb.setSpan(ForegroundColorSpan(0xFF1468FF.toInt()), 4, spb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            addView(TextView(act).apply {
                text = spb
                textSize = 26f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(CosmicTheme.INK_DARK)
            })
            addView(CosmicDeviceUi.badgePill(act, "NEW", 0xFF1A7BFF.toInt(), 0xFF55AEFF.toInt(), Color.WHITE), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(act, 8) })
        })
        heroLeft.addView(tv(act, "App Inspector", 13.5f, 0xFF34568A.toInt(), true))
        heroLeft.addView(tv(act, "Build, inspect and export Android packages with full control.", 10.5f, CosmicTheme.INK_MUTED).apply {
            setPadding(0, dp(act, 2), 0, 0)
        })
        hero.addView(heroLeft, LinearLayout.LayoutParams(0, -2, 0.56f))

        val botStage = FrameLayout(act).apply {
            addView(ApkAndroidBotArtView(act), FrameLayout.LayoutParams(-1, -1))
            addView(CosmicDeviceUi.badgePill(act, "APK • AAB", 0xFAFFFFFF.toInt(), 0xFFC5DAF8.toInt(), CosmicTheme.INK_DARK, leadingIcon = "cube"),
                FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(act, 6); marginEnd = dp(act, 2) })
            addView(CosmicDeviceUi.badgePill(act, "SDK 34", 0xFAFFFFFF.toInt(), 0xFFC5DAF8.toInt(), CosmicTheme.INK_DARK, leadingIcon = "android_bot"),
                FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(act, 6) })
            addView(CosmicDeviceUi.badgePill(act, "Signed & Ready", 0xFAFFFFFF.toInt(), 0xFFA2DFBE.toInt(), 0xFF147E44.toInt(), leadingIcon = "shield"),
                FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(act, 4) })
        }
        hero.addView(botStage, LinearLayout.LayoutParams(0, dp(act, 92), 0.44f))
        col.addView(hero)

        // Build Progress Card (synced with real Coder.current / Coder.running)
        val job = Coder.current
        val isBuilding = Coder.running && job != null
        val jobFailed = job != null && job.status.contains("fail", true)
        val pct = when {
            isBuilding -> {
                val lines = synchronized(job!!.log) { job.log.size }
                (18 + (lines * 7)).coerceIn(20, 92)
            }
            jobFailed -> 35
            else -> 100
        }
        val activeStage = when {
            isBuilding && pct < 35 -> 1
            isBuilding && pct < 60 -> 2
            isBuilding -> 3
            jobFailed -> 2
            else -> 4
        }
        val progressSubtitle = when {
            isBuilding -> synchronized(job!!.log) { job.log.lastOrNull() ?: "Compiling resources and packaging app…" }.take(64)
            jobFailed -> "Last build issue: ${job?.summary?.take(60).orEmpty()}"
            job != null -> "Last job: ${job.name} (${job.status})"
            else -> "Ready to build & inspect Android packages"
        }

        val progCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 11), dp(act, 8), dp(act, 11), dp(act, 8))
            elevation = dp(act, 2).toFloat()
        }
        val pHead = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pHead.addView(CosmicDeviceUi.iconTile(act, "cube", 0xFFDCEBFF.toInt(), 0xFF1A6BFF.toInt(), 32), LinearLayout.LayoutParams(dp(act, 32), dp(act, 32)).apply { marginEnd = dp(act, 9) })
        pHead.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(act, "Build Progress", 13f, CosmicTheme.INK_DARK, true))
            addView(tv(act, progressSubtitle, 9.8f, CosmicTheme.INK_MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        pHead.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(tv(act, "$pct%", 21f, if (jobFailed) 0xFFD94A5A.toInt() else 0xFF1468FF.toInt(), true))
            addView(tv(act, if (isBuilding) "Building…" else if (jobFailed) "Review" else "Ready", 9f, CosmicTheme.INK_MUTED))
        })
        progCard.addView(pHead)

        progCard.addView(ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = pct
            progressTintList = android.content.res.ColorStateList.valueOf(if (jobFailed) 0xFFE2444F.toInt() else 0xFF1A7BFF.toInt())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFFE1ECFB.toInt())
        }, LinearLayout.LayoutParams(-1, dp(act, 8)).apply { topMargin = dp(act, 6); bottomMargin = dp(act, 6) })

        val stageRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val stages = listOf("Analyze", "Compile", "Package", "Export")
        stages.forEachIndexed { idx, label ->
            val stepNum = idx + 1
            val done = stepNum < activeStage || (!isBuilding && !jobFailed)
            val current = stepNum == activeStage && (isBuilding || jobFailed)
            val pill = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                if (current) {
                    background = CosmicTheme.pillChip(act, 0xFFEBF3FF.toInt(), 0xFF6DAEFF.toInt(), 10)
                    setPadding(dp(act, 8), dp(act, 3), dp(act, 8), dp(act, 3))
                }
            }
            pill.addView(FrameLayout(act).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (done) 0xFF1A7BFF.toInt() else if (current) 0xFF2888FF.toInt() else 0xFFEAF2FD.toInt())
                    if (!done && !current) setStroke(dp(act, 1), 0xFFBBD2F2.toInt())
                }
                if (done) {
                    addView(IconView(act, "check", Color.WHITE), FrameLayout.LayoutParams(dp(act, 11), dp(act, 11), Gravity.CENTER))
                } else {
                    addView(tv(act, stepNum.toString(), 9.5f, if (current) Color.WHITE else CosmicTheme.INK_MUTED, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
                }
            }, LinearLayout.LayoutParams(dp(act, 20), dp(act, 20)))
            pill.addView(tv(act, label, 9.2f, if (current) 0xFF1A6BFF.toInt() else CosmicTheme.INK_MUTED, current).apply { setPadding(0, dp(act, 2), 0, 0) })
            stageRow.addView(pill, LinearLayout.LayoutParams(0, -2, 1f))
            if (idx < stages.lastIndex) {
                stageRow.addView(View(act).apply { setBackgroundColor(if (done) 0xFF7CB8FF.toInt() else 0xFFD9E6F8.toInt()) }, LinearLayout.LayoutParams(dp(act, 18), dp(act, 2)))
            }
        }
        stageRow.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(CosmicDeviceUi.badgePill(
                act,
                if (isBuilding) "Building…" else if (jobFailed) "Error" else "Ready",
                if (isBuilding) 0xFFEAF3FF.toInt() else if (jobFailed) 0xFFFDEBEB.toInt() else 0xFFE6FAF1.toInt(),
                if (isBuilding) 0xFF9AC5FF.toInt() else if (jobFailed) 0xFFF4B6BC.toInt() else 0xFF9EE0BC.toInt(),
                if (isBuilding) 0xFF1A6BFF.toInt() else if (jobFailed) 0xFFC52838.toInt() else 0xFF147E44.toInt(),
                dotColor = if (isBuilding) 0xFF1A6BFF.toInt() else if (jobFailed) 0xFFE2444F.toInt() else 0xFF22C55E.toInt()
            ))
            addView(tv(act, "app-debug.apk • $selfSizeMb", 8.8f, CosmicTheme.INK_MUTED).apply { setPadding(0, dp(act, 2), 0, 0) })
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(act, 8) })
        progCard.addView(stageRow)
        col.addView(progCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Searchable App List Card
        val listCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8))
            elevation = dp(act, 2).toFloat()
        }
        val lHead = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        lHead.addView(IconView(act, "layers", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 15), dp(act, 15)).apply { marginEnd = dp(act, 6) })
        lHead.addView(tv(act, "App List", 13f, CosmicTheme.INK_DARK, true))
        val countPill = tv(act, "Loading…", 9.5f, 0xFF1A6BFF.toInt(), true).apply {
            background = CosmicTheme.pillChip(act, 0xFFEAF3FF.toInt(), 0xFFC0D9FA.toInt(), 10)
            setPadding(dp(act, 8), dp(act, 2), dp(act, 8), dp(act, 2))
        }
        lHead.addView(countPill, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(act, 7) })
        lHead.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))

        val searchEt = EditText(act).apply {
            hint = "Search apps…"
            setText(apkSearchQuery)
            setHintTextColor(CosmicTheme.INK_MUTED)
            setTextColor(CosmicTheme.INK_DARK)
            textSize = 11f
            setSingleLine(true)
            background = null
            setPadding(dp(act, 4), dp(act, 4), dp(act, 4), dp(act, 4))
        }
        lHead.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(act, 0xFFF6F9FF.toInt(), 0xFFC8DCF7.toInt(), 14)
            setPadding(dp(act, 8), 0, dp(act, 8), 0)
            addView(IconView(act, "search", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 13), dp(act, 13)).apply { marginEnd = dp(act, 4) })
            addView(searchEt, LinearLayout.LayoutParams(dp(act, 118), dp(act, 34)))
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) })

        lHead.addView(FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            isClickable = true
            isFocusable = true
            contentDescription = "Toggle user or all apps"
            addView(IconView(act, "sliders", if (apkShowSystem) 0xFF1A6BFF.toInt() else CosmicTheme.INK_MUTED), FrameLayout.LayoutParams(dp(act, 16), dp(act, 16), Gravity.CENTER))
            setOnClickListener {
                apkShowSystem = !apkShowSystem
                Toast.makeText(act, if (apkShowSystem) "Showing All Apps (including system)" else "Showing Projects & User Apps", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        })
        listCard.addView(lHead)

        val rowsBox = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        rowsBox.addView(tv(act, "Scanning Studio projects & installed packages…", 11f, CosmicTheme.INK_MUTED).apply {
            setPadding(dp(act, 6), dp(act, 10), dp(act, 6), dp(act, 10))
        })
        listCard.addView(rowsBox)
        col.addView(listCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        val loadedApps = ArrayList<InspectedApp>()
        val tileColors = listOf(0xFF1A7BFF.toInt(), 0xFF7B5CFF.toInt(), 0xFF12B89A.toInt(), 0xFFE67E22.toInt(), 0xFF3E6CE8.toInt())

        fun renderAppRows() {
            val q = apkSearchQuery.trim().lowercase()
            val filtered = loadedApps.filter {
                q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q)
            }
            countPill.text = "${filtered.size} Apps"
            rowsBox.removeAllViews()
            if (filtered.isEmpty()) {
                rowsBox.addView(tv(act, "No matching apps or Studio projects found.", 11f, CosmicTheme.INK_MUTED).apply {
                    setPadding(dp(act, 8), dp(act, 10), dp(act, 8), dp(act, 10))
                })
                return
            }
            filtered.take(24).forEachIndexed { idx, app ->
                val isSel = app.pkg == selectedPkg || (selectedPkg.isBlank() && app.isSelf)
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(act, 48)
                    background = CosmicTheme.pillChip(
                        act,
                        if (isSel) 0xFFEAF3FF.toInt() else 0xFFFAFDFE.toInt(),
                        if (isSel) 0xFF7FB6FF.toInt() else 0xFFE1ECFA.toInt(),
                        11
                    )
                    setPadding(dp(act, 8), dp(act, 6), dp(act, 8), dp(act, 6))
                    isClickable = true
                    isFocusable = true
                    cosmicPress()
                    setOnClickListener {
                        selectedPkg = app.pkg
                        if (app.isProject) showProjectDialog(act, hd, app.label, onNavigate)
                        else showAppInspectDialog(act, app)
                        renderAppRows()
                    }
                }
                row.addView(FrameLayout(act).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(act, 9).toFloat()
                        setColor(if (app.isSelf) 0xFF1A7BFF.toInt() else tileColors[idx % tileColors.size])
                    }
                    if (app.isSelf || app.isProject) {
                        addView(IconView(act, if (app.isSelf) "android_bot" else "globe", Color.WHITE), FrameLayout.LayoutParams(dp(act, 18), dp(act, 18), Gravity.CENTER))
                    } else {
                        addView(tv(act, app.label.take(1).uppercase(Locale.getDefault()), 14f, Color.WHITE, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
                    }
                }, LinearLayout.LayoutParams(dp(act, 30), dp(act, 30)).apply { marginEnd = dp(act, 9) })

                row.addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(act, app.label, 11.5f, CosmicTheme.INK_DARK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    addView(tv(act, "${app.pkg} • v${app.version}", 9f, CosmicTheme.INK_MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                }, LinearLayout.LayoutParams(0, -2, 0.36f).apply { marginEnd = dp(act, 6) })

                row.addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(act, "SIZE", 7.8f, CosmicTheme.INK_MUTED, true))
                    addView(tv(act, app.sizeMb, 10f, CosmicTheme.INK_DARK, true))
                }, LinearLayout.LayoutParams(dp(act, 52), -2).apply { marginEnd = dp(act, 6) })

                val permsRow = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                for (pm in app.perms.take(3)) {
                    permsRow.addView(tv(act, pm, 7.8f, 0xFF285EA8.toInt(), true).apply {
                        background = CosmicTheme.pillChip(act, 0xFFEAF2FF.toInt(), 0xFFC5DAF8.toInt(), 6)
                        setPadding(dp(act, 5), dp(act, 2), dp(act, 5), dp(act, 2))
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 3) })
                }
                row.addView(permsRow, LinearLayout.LayoutParams(0, -2, 0.32f))

                val stLabel = if (app.isProject) "Project" else if (app.isSelf) "Ready" else if (app.isSystem) "System" else "Inspected"
                val stFill = if (app.isSelf) 0xFFDFF7EA.toInt() else if (app.isProject) 0xFFFFF3DC.toInt() else 0xFFEDF2FA.toInt()
                val stText = if (app.isSelf) 0xFF147E44.toInt() else if (app.isProject) 0xFFB86B09.toInt() else 0xFF3F5275.toInt()
                row.addView(CosmicDeviceUi.badgePill(act, stLabel, stFill, stFill, stText), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 5) })
                row.addView(IconView(act, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)))
                rowsBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 5) })
            }
        }

        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {
                apkSearchQuery = s?.toString().orEmpty()
                renderAppRows()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        // Load real Studio projects + installed packages off main thread
        Thread {
            val found = ArrayList<InspectedApp>()
            try {
                val pm = act.packageManager
                val selfPi = getPackageInfoCompat(pm, selfPkg, PackageManager.GET_PERMISSIONS)
                if (selfPi != null) {
                    found.add(toInspectedApp(pm, selfPi, isSelf = true))
                }
                for (siteDir in Sites.list(act)) {
                    val files = Sites.tree(act, siteDir.name)
                    val totalBytes = files.sumOf { it.second }
                    found.add(
                        InspectedApp(
                            label = siteDir.name,
                            pkg = "studio.project.${siteDir.name}",
                            version = "${files.size} files",
                            sizeMb = formatBytes(totalBytes),
                            perms = listOf("WEB", "HTML", "APK"),
                            isProject = true,
                            isSelf = false,
                            isSystem = false,
                            sourceDir = siteDir.absolutePath
                        )
                    )
                }
                val installed = getInstalledPackagesCompat(pm, PackageManager.GET_PERMISSIONS)
                for (pi in installed) {
                    if (pi.packageName == selfPkg) continue
                    val ai = pi.applicationInfo ?: continue
                    val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    if (!apkShowSystem && isSys) continue
                    found.add(toInspectedApp(pm, pi, isSelf = false))
                }
            } catch (_: Throwable) { }
            hd.post {
                loadedApps.clear()
                loadedApps.addAll(found)
                renderAppRows()
            }
        }.start()

        // Action Buttons Row: Build APK | Inspect | ••• (includes Open Web Studio!)
        val btnRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        btnRow.addView(CosmicDeviceUi.primaryBlueButton(act, "android_bot", "Build APK", testTag = "build_apk_btn") {
            showBuildApkDialog(act, hd, onNavigate, onRefresh)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 8) })

        btnRow.addView(CosmicDeviceUi.softOutlineButton(act, "search", "Inspect") {
            val target = loadedApps.firstOrNull { it.pkg == selectedPkg } ?: loadedApps.firstOrNull { it.isSelf }
            if (target == null) {
                Toast.makeText(act, "Still loading packages…", Toast.LENGTH_SHORT).show()
            } else if (target.isProject) {
                showProjectDialog(act, hd, target.label, onNavigate)
            } else {
                showAppInspectDialog(act, target)
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 8) })

        btnRow.addView(FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            isClickable = true
            isFocusable = true
            contentDescription = "More APK Builder options"
            tag = "apk_builder_more_btn"
            cosmicPress()
            addView(FrameLayout(act).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFFF3F7FF.toInt())
                    setStroke(dp(act, 1), 0xFFC5DAF8.toInt())
                }
                addView(tv(act, "•••", 11.5f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
            }, FrameLayout.LayoutParams(dp(act, 38), dp(act, 38), Gravity.CENTER))
            setOnClickListener {
                val opts = arrayOf(
                    "Open Web Studio (Projects & Coder)",
                    if (apkShowSystem) "Show User Apps & Projects Only" else "Show All Apps (Include System)",
                    "Refresh App List"
                )
                AlertDialog.Builder(act).setTitle("APK Builder Options").setItems(opts) { _, w ->
                    when (w) {
                        0 -> onNavigate("studio_web")
                        1 -> { apkShowSystem = !apkShowSystem; onRefresh() }
                        2 -> onRefresh()
                    }
                }.show()
            }
        })
        col.addView(btnRow)

        // Bottom Telemetry Strip
        col.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(act, 6), dp(act, 2), dp(act, 6), dp(act, 2))
            addView(tv(act, "Target: Android 14 • Min SDK ${act.applicationInfo.minSdkVersion}", 9.5f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(0, -2, 1f))
            addView(tv(act, "Signing: Debug Key", 9.5f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(0, -2, 1f))
            addView(tv(act, "Optimized • $selfSizeMb", 9.5f, 0xFF147E44.toInt(), true))
        })

        scroll.addView(col)
        return scroll
    }

    private fun showBuildApkDialog(
        act: Activity,
        hd: Handler,
        onNavigate: (String) -> Unit,
        onRefresh: () -> Unit
    ) {
        val projects = Sites.list(act)
        val options = ArrayList<String>()
        projects.forEach { options.add("Build APK: ${it.name}") }
        options.add("+ New Web/App Project in Code Studio")
        options.add("Open Full Web Studio")
        AlertDialog.Builder(act)
            .setTitle("Build Android APK")
            .setItems(options.toTypedArray()) { _, idx ->
                when {
                    idx < projects.size -> {
                        val proj = projects[idx].name
                        Toast.makeText(act, "Starting APK build for '$proj'…", Toast.LENGTH_SHORT).show()
                        Thread {
                            Actions.run(act.applicationContext, "build_apk", JSONObject().put("name", proj)) { r ->
                                hd.post {
                                    AlertDialog.Builder(act)
                                        .setTitle("Build APK • $proj")
                                        .setMessage(r)
                                        .setPositiveButton("OK", null)
                                        .show()
                                    onRefresh()
                                }
                            }
                        }.start()
                    }
                    idx == projects.size -> {
                        val goalIn = EditText(act).apply { hint = "Describe your app/website (e.g. Portfolio, Store)…" }
                        AlertDialog.Builder(act).setTitle("New Studio Project").setView(goalIn)
                            .setPositiveButton("Create") { _, _ ->
                                val g = goalIn.text.toString().trim()
                                if (g.isNotEmpty()) {
                                    val msg = Coder.start(act.applicationContext, g, "", "static", "build")
                                    Toast.makeText(act, msg, Toast.LENGTH_LONG).show()
                                    onRefresh()
                                }
                            }.setNegativeButton("Cancel", null).show()
                    }
                    else -> onNavigate("studio_web")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showProjectDialog(
        act: Activity,
        hd: Handler,
        name: String,
        onNavigate: (String) -> Unit
    ) {
        val opts = arrayOf("Build Real APK (Termux)", "Run / Preview Project", "Open in Web Studio", "Copy Project Name")
        AlertDialog.Builder(act).setTitle("Studio Project: $name").setItems(opts) { _, w ->
            when (w) {
                0 -> {
                    Toast.makeText(act, "Building APK for '$name'…", Toast.LENGTH_SHORT).show()
                    Thread {
                        Actions.run(act.applicationContext, "build_apk", JSONObject().put("name", name)) { r ->
                            hd.post { Toast.makeText(act, r.take(140), Toast.LENGTH_LONG).show() }
                        }
                    }.start()
                }
                1 -> Thread {
                    val out = Coder.runProject(act.applicationContext, name)
                    hd.post { Toast.makeText(act, out.take(140), Toast.LENGTH_LONG).show() }
                }.start()
                2 -> onNavigate("studio_web")
                3 -> {
                    (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("studio_project", name))
                    Toast.makeText(act, "Copied '$name'", Toast.LENGTH_SHORT).show()
                }
            }
        }.show()
    }

    private fun showAppInspectDialog(act: Activity, app: InspectedApp) {
        val details = buildString {
            append("Package: ").append(app.pkg).append('\n')
            append("Version: ").append(app.version).append('\n')
            append("APK Size: ").append(app.sizeMb).append('\n')
            append("Type: ").append(if (app.isSelf) "ULTRON Host App" else if (app.isSystem) "System App" else "Installed User App").append('\n')
            append("Permissions: ").append(if (app.perms.isEmpty()) "None" else app.perms.joinToString(", ")).append('\n')
            append("Path: ").append(app.sourceDir)
        }
        AlertDialog.Builder(act)
            .setTitle(app.label)
            .setMessage(details)
            .setPositiveButton("App Info") { _, _ ->
                try {
                    act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")))
                } catch (_: Throwable) {
                    Toast.makeText(act, "Cannot open App Info", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Copy Pkg") { _, _ ->
                (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("package_name", app.pkg))
                Toast.makeText(act, "Copied ${app.pkg}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun toInspectedApp(pm: PackageManager, pi: PackageInfo, isSelf: Boolean): InspectedApp {
        val ai = pi.applicationInfo
        val label = if (ai != null) pm.getApplicationLabel(ai).toString() else pi.packageName
        val ver = pi.versionName?.ifBlank { "1.0" } ?: "1.0"
        val src = ai?.sourceDir.orEmpty()
        val isSys = ai != null && (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val shortPerms = ArrayList<String>()
        val req = pi.requestedPermissions.orEmpty()
        for (perm in req) {
            val mapped = when {
                perm.contains("RECORD_AUDIO") -> "MIC"
                perm.contains("INTERNET") -> "NET"
                perm.contains("CAMERA") -> "CAM"
                perm.contains("LOCATION") -> "LOC"
                perm.contains("NOTIFICATION") -> "NOTIF"
                perm.contains("WAKE_LOCK") -> "WAKE"
                perm.contains("STORAGE") || perm.contains("MEDIA") -> "FILES"
                else -> ""
            }
            if (mapped.isNotEmpty() && mapped !in shortPerms) shortPerms.add(mapped)
            if (shortPerms.size >= 4) break
        }
        return InspectedApp(label, pi.packageName, ver, formatFileMb(src), shortPerms, false, isSelf, isSys, src)
    }

    private fun formatFileMb(path: String): String {
        if (path.isBlank()) return "0.0 MB"
        return try {
            formatBytes(File(path).length())
        } catch (_: Throwable) {
            "0.0 MB"
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0.0 MB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 0.1) String.format(Locale.US, "%.1f MB", mb)
        else String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }

    private fun getPackageInfoCompat(pm: PackageManager, pkg: String, flags: Int): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
        else @Suppress("DEPRECATION") pm.getPackageInfo(pkg, flags)
    } catch (_: Throwable) {
        null
    }

    private fun getInstalledPackagesCompat(pm: PackageManager, flags: Int): List<PackageInfo> = try {
        if (Build.VERSION.SDK_INT >= 33) pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        else @Suppress("DEPRECATION") pm.getInstalledPackages(flags)
    } catch (_: Throwable) {
        emptyList()
    }
}
