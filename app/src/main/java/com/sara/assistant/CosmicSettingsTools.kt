package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cosmic Frost-White Settings Center (Part 2):
 * 4. Character and Voice (`set_char`) — Avatar library, Zoom/Position sliders, Voice/Pitch, Profile, Save Conversations
 * 5. Appearance (`set_look`) — Dark/Light/Auto theme cards, 6 Cosmic background styles, Animations/Edge Glow, live preview & Apply
 * 6. Phone and Messaging (`set_phone_msg`) — 6 numbered live control rows + Save
 * 7. About and Updates (`about`) — Version, Channel, Auto Update, Check/Install Update, Releases, Signer, Repo (5 taps -> Advanced)
 */
object CosmicSettingsTools {

    private fun dp(ctx: Context, v: Int) = CosmicDeviceUi.dp(ctx, v)
    private fun tv(ctx: Context, txt: String, sp: Float, col: Int, bold: Boolean = false) =
        CosmicDeviceUi.tv(ctx, txt, sp, col, bold)

    /** Subtle audio waveform bars rendered next to the active voice dropdown. */
    private class MiniWaveView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF3E8CFF.toInt()
            strokeCap = Paint.Cap.ROUND
        }
        private val heights = floatArrayOf(0.28f, 0.55f, 0.85f, 0.45f, 0.95f, 0.62f, 0.36f, 0.72f, 0.40f)

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val step = w / heights.size
            p.strokeWidth = (step * 0.45f).coerceAtLeast(2f)
            val cy = h / 2f
            heights.forEachIndexed { idx, frac ->
                val x = idx * step + step / 2f
                val half = h * frac * 0.42f
                c.drawLine(x, cy - half, x, cy + half, p)
            }
        }
    }

    /** Theme thumbnail card previewing Dark, Light, or Auto mode visually. */
    private class ThemePreviewView(ctx: Context, private val mode: String) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val rad = h * 0.14f
            when (mode) {
                "Light" -> {
                    p.color = 0xFFF2F6FC.toInt()
                    c.drawRoundRect(0f, 0f, w, h, rad, rad, p)
                    p.color = 0xFFD9E5F8.toInt()
                    c.drawRoundRect(w * 0.08f, h * 0.12f, w * 0.30f, h * 0.88f, 6f, 6f, p)
                    p.color = Color.WHITE
                    c.drawRoundRect(w * 0.35f, h * 0.12f, w * 0.92f, h * 0.88f, 6f, 6f, p)
                    p.color = 0xFFFFC13D.toInt()
                    c.drawCircle(w * 0.64f, h * 0.52f, minOf(w, h) * 0.17f, p)
                }
                "Auto" -> {
                    p.color = 0xFF101936.toInt()
                    c.drawRoundRect(0f, 0f, w, h, rad, rad, p)
                    p.color = 0xFFF2F6FC.toInt()
                    c.drawRect(w * 0.5f, 0f, w, h, p)
                    p.color = 0xFF2855A8.toInt()
                    c.drawRoundRect(w * 0.08f, h * 0.18f, w * 0.42f, h * 0.44f, 4f, 4f, p)
                    p.color = 0xFFFFC13D.toInt()
                    c.drawCircle(w * 0.74f, h * 0.48f, minOf(w, h) * 0.18f, p)
                }
                else -> {
                    p.color = 0xFF0E1730.toInt()
                    c.drawRoundRect(0f, 0f, w, h, rad, rad, p)
                    p.color = 0xFF1B2B52.toInt()
                    c.drawRoundRect(w * 0.08f, h * 0.12f, w * 0.30f, h * 0.88f, 6f, 6f, p)
                    p.color = 0xFF152242.toInt()
                    c.drawRoundRect(w * 0.35f, h * 0.12f, w * 0.92f, h * 0.88f, 6f, 6f, p)
                    p.color = 0xFF56BAFF.toInt()
                    c.drawCircle(w * 0.64f, h * 0.52f, minOf(w, h) * 0.15f, p)
                }
            }
        }
    }

    /** Crisp nebula gradient preview swatch for Background Style cards. */
    private class BgSwatchView(ctx: Context, private val colors: IntArray) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            p.shader = LinearGradient(0f, 0f, w, h, colors, null, Shader.TileMode.CLAMP)
            c.drawRoundRect(0f, 0f, w, h, h * 0.18f, h * 0.18f, p)
            p.shader = null
            // Subtle glowing highlight orb inside swatch
            p.color = 0x44FFFFFF
            c.drawCircle(w * 0.68f, h * 0.35f, minOf(w, h) * 0.18f, p)
            p.color = 0x66FFFFFF
            c.drawCircle(w * 0.25f, h * 0.62f, 2f, p)
            c.drawCircle(w * 0.80f, h * 0.72f, 1.8f, p)
        }
    }

    // ─── 4. CHARACTER AND VOICE ───────────────────────────────────────────────

    fun buildCharacterVoice(
        act: Activity,
        voices: List<String>,
        onBack: () -> Unit,
        onOpenCharacters: () -> Unit,
        onOpenHistory: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 8))
        }

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "SETTINGS › CHARACTER & VOICE", "gear", onBack))

        // Header with Hologram Preview Avatar Card
        val hero = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        hero.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(tv(act, "Character and Voice", 23f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "Personalize AIRA's look, voice and profile", 11f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))

        val activeBmp = Chars.activeFile(act)?.let { Chars.thumb(it) }
        val previewBox = FrameLayout(act).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFFEAF3FF.toInt(), 0xFFD2E6FF.toInt())
            ).apply {
                cornerRadius = dp(act, 14).toFloat()
                setStroke(dp(act, 1), 0xFF9AC5FF.toInt())
            }
            addView(ImageView(act).apply {
                if (activeBmp != null) setImageBitmap(activeBmp) else setImageResource(R.drawable.face)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
            }, FrameLayout.LayoutParams(dp(act, 48), dp(act, 48), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = dp(act, 5) })
            addView(tv(act, "Hologram Preview", 8f, 0xFF1A6BFF.toInt(), true).apply {
                background = CosmicTheme.pillChip(act, 0xEEFFFFFF.toInt(), 0xFFA8CCFF.toInt(), 8)
                setPadding(dp(act, 6), dp(act, 1), dp(act, 6), dp(act, 1))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(act, 4) })
        }
        hero.addView(previewBox, LinearLayout.LayoutParams(dp(act, 102), dp(act, 68)))
        col.addView(hero)

        fun rowShell(icon: String, title: String, sub: String, content: View): LinearLayout {
            return LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6))
                elevation = dp(act, 2).toFloat()
                addView(CosmicDeviceUi.iconTile(act, icon, 0xFFEAF2FF.toInt(), 0xFF1A6BFF.toInt(), 30), LinearLayout.LayoutParams(dp(act, 30), dp(act, 30)).apply { marginEnd = dp(act, 9) })
                addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(act, title, 12.5f, CosmicTheme.INK_DARK, true))
                    addView(tv(act, sub, 9.2f, CosmicTheme.INK_MUTED))
                }, LinearLayout.LayoutParams(0, -2, 0.42f).apply { marginEnd = dp(act, 8) })
                addView(content, LinearLayout.LayoutParams(0, -2, 0.58f))
            }
        }

        // 1. Character Library Row (real saved avatars + View All ›)
        val libRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        val savedChars = Chars.list(act)
        val avatarCount = maxOf(1, minOf(4, savedChars.size + 1))
        for (i in 0 until avatarCount) {
            val file = savedChars.getOrNull(i)
            val isAct = (file != null && file.name == Chars.activeName()) || (file == null && Chars.activeName().isBlank())
            libRow.addView(ImageView(act).apply {
                val bm = file?.let { Chars.thumb(it) }
                if (bm != null) setImageBitmap(bm) else setImageResource(R.drawable.face)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(act, if (isAct) 2 else 1), if (isAct) 0xFF1A7BFF.toInt() else 0xFFC5D8F5.toInt())
                }
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
                setPadding(dp(act, 1), dp(act, 1), dp(act, 1), dp(act, 1))
                isClickable = true
                isFocusable = true
                contentDescription = file?.name ?: "Default Avatar"
                setOnClickListener {
                    Chars.select(file?.name.orEmpty())
                    onRefresh()
                }
            }, LinearLayout.LayoutParams(dp(act, 34), dp(act, 34)).apply { marginEnd = dp(act, 5) })
        }
        libRow.addView(tv(act, "View All ›", 10.5f, 0xFF1A6BFF.toInt(), true).apply {
            minimumHeight = dp(act, 48)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { onOpenCharacters() }
        })
        col.addView(rowShell("user", "Character Library", "Choose AIRA's personality & appearance", libRow), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        // 2. Adjust Zoom & Position Sliders (real Chars.cfg() persistence)
        val cfg = Chars.cfg()
        val zoomPct = (cfg.zoom * 100f).toInt().coerceIn(50, 180)
        val zoomLbl = tv(act, "$zoomPct%", 10f, CosmicTheme.INK_DARK, true).apply {
            gravity = Gravity.CENTER
            background = CosmicTheme.pillChip(act, 0xFFEAF3FF.toInt(), 0xFFC5DAF8.toInt(), 8)
            setPadding(dp(act, 6), dp(act, 2), dp(act, 6), dp(act, 2))
        }
        val posLabel = tv(act, posName(cfg.ox), 10f, CosmicTheme.INK_DARK, true).apply {
            gravity = Gravity.CENTER
            background = CosmicTheme.pillChip(act, 0xFFEAF3FF.toInt(), 0xFFC5DAF8.toInt(), 8)
            setPadding(dp(act, 6), dp(act, 2), dp(act, 6), dp(act, 2))
        }
        val adjustCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        adjustCol.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(act, "Zoom", 9.5f, CosmicTheme.INK_MUTED, true), LinearLayout.LayoutParams(dp(act, 44), -2))
            addView(SeekBar(act).apply {
                max = 130
                progress = (zoomPct - 50).coerceIn(0, 130)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                        val zp = 50 + prog
                        zoomLbl.text = "$zp%"
                        if (fromUser) {
                            cfg.zoom = zp / 100f
                            Chars.saveCfg(cfg)
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(zoomLbl, LinearLayout.LayoutParams(dp(act, 48), -2))
        })
        adjustCol.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(act, "Position", 9.5f, CosmicTheme.INK_MUTED, true), LinearLayout.LayoutParams(dp(act, 44), -2))
            addView(SeekBar(act).apply {
                max = 100
                progress = ((cfg.ox + 0.5f) * 100f).toInt().coerceIn(0, 100)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                        val ox = (prog - 50) / 100f
                        posLabel.text = posName(ox)
                        if (fromUser) {
                            cfg.ox = ox
                            Chars.saveCfg(cfg)
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(posLabel, LinearLayout.LayoutParams(dp(act, 48), -2))
        })
        col.addView(rowShell("sliders", "Adjust Zoom & Position", "Scale and move AIRA on screen", adjustCol), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        // 3. Voice Selector & Pitch
        val curVoice = Store.s("voice", "Aoede").ifBlank { "Aoede" }
        val curPitch = Store.i("pitch", 100).coerceIn(60, 150)
        val pitchLbl = tv(act, String.format(Locale.US, "%.1fx", curPitch / 100f), 10f, CosmicTheme.INK_DARK, true).apply {
            gravity = Gravity.CENTER
            background = CosmicTheme.pillChip(act, 0xFFEAF3FF.toInt(), 0xFFC5DAF8.toInt(), 8)
            setPadding(dp(act, 6), dp(act, 2), dp(act, 6), dp(act, 2))
        }
        val voiceCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        voiceCol.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(act, 48)
            background = CosmicTheme.pillChip(act, 0xFFF2F7FF.toInt(), 0xFFC5DAF8.toInt(), 11)
            setPadding(dp(act, 10), dp(act, 4), dp(act, 10), dp(act, 4))
            isClickable = true
            isFocusable = true
            cosmicPress()
            addView(IconView(act, "volume", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 15), dp(act, 15)).apply { marginEnd = dp(act, 6) })
            addView(tv(act, "$curVoice - Natural", 11.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(MiniWaveView(act), LinearLayout.LayoutParams(dp(act, 42), dp(act, 18)).apply { marginEnd = dp(act, 6) })
            addView(tv(act, "▾", 11f, CosmicTheme.INK_MUTED, true))
            setOnClickListener {
                val arr = voices.toTypedArray()
                AlertDialog.Builder(act).setTitle("Choose Voice")
                    .setSingleChoiceItems(arr, arr.indexOf(curVoice).coerceAtLeast(0)) { d, w ->
                        Store.put("voice", arr[w])
                        d.dismiss()
                        onRefresh()
                    }.setNegativeButton("Cancel", null).show()
            }
        })
        voiceCol.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(act, "Pitch", 9.5f, CosmicTheme.INK_MUTED, true), LinearLayout.LayoutParams(dp(act, 36), -2))
            addView(SeekBar(act).apply {
                max = 90
                progress = (curPitch - 60).coerceIn(0, 90)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                        val pv = 60 + prog
                        pitchLbl.text = String.format(Locale.US, "%.1fx", pv / 100f)
                        if (fromUser) Store.put("pitch", pv)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pitchLbl, LinearLayout.LayoutParams(dp(act, 44), -2))
        })
        col.addView(rowShell("wave", "Voice Selector", "Choose AIRA's voice & pitch", voiceCol), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        // 4. Profile Name Row
        val uName = Store.s("user").ifBlank { "Set name" }
        val aName = Store.s("name", "ULTRON").ifBlank { "ULTRON" }
        val profRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        profRow.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(act, 0xFFF4F8FF.toInt(), 0xFFD0E0F7.toInt(), 10)
            setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6))
            addView(IconView(act, "user", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 6) })
            addView(tv(act, uName, 12f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 6) })
        profRow.addView(tv(act, aName, 11.5f, CosmicTheme.INK_MUTED, true).apply {
            gravity = Gravity.CENTER
            background = CosmicTheme.pillChip(act, 0xFFF7FAFF.toInt(), 0xFFD8E4F5.toInt(), 10)
            setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6))
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) })
        profRow.addView(FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            isClickable = true
            isFocusable = true
            contentDescription = "Edit Profile Name"
            addView(IconView(act, "pen", 0xFF1A6BFF.toInt()), FrameLayout.LayoutParams(dp(act, 16), dp(act, 16), Gravity.CENTER))
            setOnClickListener {
                val box = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(act, 16), dp(act, 8), dp(act, 16), 0)
                }
                val userIn = EditText(act).apply { hint = "Your Name"; setText(Store.s("user")) }
                val botIn = EditText(act).apply { hint = "Assistant Name"; setText(Store.s("name", "ULTRON")) }
                box.addView(userIn); box.addView(botIn)
                AlertDialog.Builder(act).setTitle("Edit Profile Name").setView(box)
                    .setPositiveButton("Save") { _, _ ->
                        Store.put("user", userIn.text.toString().trim())
                        val nb = botIn.text.toString().trim()
                        if (nb.isNotEmpty()) Store.put("name", nb)
                        onRefresh()
                    }.setNegativeButton("Cancel", null).show()
            }
        })
        col.addView(rowShell("user", "Profile Name", "Your display name for AIRA", profRow), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        // 5. Save Conversations
        val memOn = Store.b("memory", true)
        val saveRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            addView(CosmicDeviceUi.toggleSwitch(act, on = memOn) { next ->
                Store.put("memory", next)
                onRefresh()
            })
            addView(FrameLayout(act).apply {
                minimumWidth = dp(act, 48)
                minimumHeight = dp(act, 48)
                isClickable = true
                isFocusable = true
                contentDescription = "Open Conversation History"
                addView(IconView(act, "chev", CosmicTheme.INK_MUTED), FrameLayout.LayoutParams(dp(act, 15), dp(act, 15), Gravity.CENTER))
                setOnClickListener { onOpenHistory() }
            })
        }
        col.addView(rowShell("chat", "Save Conversations", "Keep chat history for a better experience", saveRow))

        scroll.addView(col)
        return scroll
    }

    private fun posName(ox: Float): String = when {
        ox < -0.14f -> "Left"
        ox > 0.14f -> "Right"
        else -> "Center"
    }

    // ─── 5. APPEARANCE ────────────────────────────────────────────────────────

    fun buildAppearance(
        act: Activity,
        onBack: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 8))
        }

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "SETTINGS › APPEARANCE", "palette", onBack))
        col.addView(tv(act, "Appearance", 25f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "Customize look, theme and visual effects", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 7))
        })

        // Theme Selector Card (Dark | Light | Auto)
        val curTheme = Store.s("theme", "Dark").ifBlank { "Dark" }
        val themeCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 7), dp(act, 10), dp(act, 7))
            elevation = dp(act, 2).toFloat()
        }
        themeCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(IconView(act, "grid", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 15), dp(act, 15)).apply { marginEnd = dp(act, 5) })
                addView(tv(act, "Theme", 13f, CosmicTheme.INK_DARK, true))
            })
            addView(tv(act, "Choose your preferred interface mode", 9.5f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 0.30f).apply { marginEnd = dp(act, 8) })

        for (tMode in listOf("Dark", "Light", "Auto")) {
            val sel = curTheme.equals(tMode, true)
            val card = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = CosmicTheme.pillChip(
                    act,
                    if (sel) 0xFFEAF3FF.toInt() else 0xFFF8FBFF.toInt(),
                    if (sel) 0xFF2B84FF.toInt() else 0xFFD5E2F5.toInt(),
                    11
                )
                setPadding(dp(act, 5), dp(act, 5), dp(act, 5), dp(act, 4))
                isClickable = true
                isFocusable = true
                cosmicPress()
                setOnClickListener {
                    Store.put("theme", tMode)
                    onRefresh()
                }
            }
            card.addView(ThemePreviewView(act, tMode), LinearLayout.LayoutParams(-1, dp(act, 44)).apply { bottomMargin = dp(act, 3) })
            card.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(tv(act, tMode, 10.5f, if (sel) 0xFF1A6BFF.toInt() else CosmicTheme.INK_DARK, sel))
                if (sel) {
                    addView(FrameLayout(act).apply {
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF1A7BFF.toInt()) }
                        addView(IconView(act, "check", Color.WHITE), FrameLayout.LayoutParams(dp(act, 8), dp(act, 8), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginStart = dp(act, 4) })
                }
            })
            themeCard.addView(card, LinearLayout.LayoutParams(0, -2, 0.23f).apply { marginStart = dp(act, 6) })
        }
        col.addView(themeCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        // Background Style Card (6 Gradient Preview Tiles)
        val curBg = Store.i("cosmic_bg_style", 0).coerceIn(0, 5)
        val bgTitles = listOf("Nebula Blue", "Deep Space", "Galaxy Purple", "Ocean Glow", "Cyber Neon", "Minimal Dark")
        val bgCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 7), dp(act, 10), dp(act, 7))
            elevation = dp(act, 2).toFloat()
        }
        bgCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 5))
            addView(IconView(act, "image", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 15), dp(act, 15)).apply { marginEnd = dp(act, 6) })
            addView(tv(act, "Background Style", 12.5f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "  •  Pick a backdrop for the interface", 9.5f, CosmicTheme.INK_MUTED))
        })
        val swatchRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        bgTitles.forEachIndexed { idx, lbl ->
            val sel = idx == curBg
            val tile = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                cosmicPress()
                setOnClickListener {
                    Store.put("cosmic_bg_style", idx)
                    Store.put("bg", idx.coerceIn(0, 3))
                    onRefresh()
                }
            }
            val frame = FrameLayout(act).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(act, 10).toFloat()
                    setStroke(dp(act, if (sel) 2 else 1), if (sel) 0xFF1A7BFF.toInt() else 0xFFD4E2F5.toInt())
                }
                setPadding(dp(act, 2), dp(act, 2), dp(act, 2), dp(act, 2))
                addView(BgSwatchView(act, CosmicTheme.bgColorsForStyle(idx)), FrameLayout.LayoutParams(-1, dp(act, 38)))
                if (sel) {
                    addView(FrameLayout(act).apply {
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF1A7BFF.toInt()) }
                        addView(IconView(act, "check", Color.WHITE), FrameLayout.LayoutParams(dp(act, 8), dp(act, 8), Gravity.CENTER))
                    }, FrameLayout.LayoutParams(dp(act, 14), dp(act, 14), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(act, 3); marginEnd = dp(act, 3) })
                }
            }
            tile.addView(frame, LinearLayout.LayoutParams(-1, -2))
            tile.addView(tv(act, lbl, 8.8f, if (sel) 0xFF1A6BFF.toInt() else CosmicTheme.INK_MUTED, sel).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(act, 2), 0, 0)
            })
            swatchRow.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx < bgTitles.lastIndex) marginEnd = dp(act, 5) })
        }
        bgCard.addView(swatchRow)
        col.addView(bgCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        // Middle Split: UI Animations & Edge Glow | Animation Style
        val split = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val togglesCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 5), dp(act, 6), dp(act, 5))
            elevation = dp(act, 2).toFloat()
        }
        val animOn = Store.b("anim", true)
        val glowOn = Store.b("edgeglow", true)
        togglesCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, "UI Animations", 11.5f, CosmicTheme.INK_DARK, true))
                addView(tv(act, "Smooth transitions and motion", 8.8f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(CosmicDeviceUi.toggleSwitch(act, on = animOn) { Store.put("anim", it); onRefresh() })
        })
        togglesCard.addView(View(act).apply { setBackgroundColor(0xFFE7EFFA.toInt()) }, LinearLayout.LayoutParams(-1, 1))
        togglesCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, "Edge Glow", 11.5f, CosmicTheme.INK_DARK, true))
                addView(tv(act, "Neon glow around panels and edges", 8.8f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(CosmicDeviceUi.toggleSwitch(act, on = glowOn) { Store.put("edgeglow", it); onRefresh() })
        })
        split.addView(togglesCard, LinearLayout.LayoutParams(0, -2, 0.50f).apply { marginEnd = dp(act, 7) })

        val curAnim = Store.s("animMode", "Particles").ifBlank { "Particles" }
        val styleCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 7), dp(act, 10), dp(act, 7))
            elevation = dp(act, 2).toFloat()
        }
        styleCard.addView(tv(act, "Animation Style", 12f, CosmicTheme.INK_DARK, true))
        styleCard.addView(tv(act, "Motion feel for UI elements ($curAnim)", 8.8f, CosmicTheme.INK_MUTED).apply { setPadding(0, 0, 0, dp(act, 5)) })
        val animOpts = listOf("Particles", "Waves", "Aurora", "Orbit")
        val aRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        for (am in animOpts) {
            val sel = curAnim.equals(am, true)
            aRow.addView(tv(act, am, 9.8f, if (sel) Color.WHITE else CosmicTheme.INK_DARK, sel).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(act, 48)
                background = if (sel) CosmicTheme.blueButton(act, 11) else CosmicTheme.pillChip(act, 0xFFF2F6FC.toInt(), 0xFFD4E2F5.toInt(), 11)
                isClickable = true
                isFocusable = true
                setOnClickListener { Store.put("animMode", am); onRefresh() }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 4) })
        }
        styleCard.addView(aRow)
        split.addView(styleCard, LinearLayout.LayoutParams(0, -2, 0.50f))
        col.addView(split, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 7) })

        // Bottom Preview + Apply Button
        val foot = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        foot.addView(FrameLayout(act).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(act, 12).toFloat()
                setStroke(dp(act, 1), 0xFFB0CFFA.toInt())
            }
            addView(BgSwatchView(act, CosmicTheme.bgColorsForStyle(curBg)), FrameLayout.LayoutParams(-1, dp(act, 44)))
            addView(tv(act, "Preview • ${bgTitles[curBg]} • $curTheme", 10.5f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                setShadowLayer(4f, 0f, 1f, Color.BLACK)
            }, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(0, -2, 0.54f).apply { marginEnd = dp(act, 10) })

        foot.addView(CosmicDeviceUi.primaryBlueButton(act, "check", "Apply", testTag = "appearance_apply_btn") {
            Toast.makeText(act, "Applied $curTheme • ${bgTitles[curBg]} • $curAnim", Toast.LENGTH_SHORT).show()
            onRefresh()
        }, LinearLayout.LayoutParams(0, -2, 0.46f))
        col.addView(foot)

        scroll.addView(col)
        return scroll
    }

    // ─── 6. PHONE AND MESSAGING (6 FUNCTIONS) ─────────────────────────────────

    fun buildPhoneMessaging(
        act: Activity,
        listenerOn: Boolean,
        onBack: () -> Unit,
        onOpenNotificationSettings: () -> Unit,
        onNavigate: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 8))
        }

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "PHONE AND MESSAGING", "phone", onBack))
        col.addView(tv(act, "Phone and Messaging", 25f, CosmicTheme.INK_DARK, true).apply { gravity = Gravity.CENTER })
        col.addView(tv(act, "6 functions • calls, messages and smart control", 11.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 1), 0, dp(act, 7))
        })

        data class PmItem(
            val num: Int,
            val icon: String,
            val iconBg: Int,
            val iconTint: Int,
            val title: String,
            val sub: String,
            val isOn: Boolean,
            val usePillOnly: Boolean = false,
            val dest: String,
            val onToggle: (Boolean) -> Unit
        )

        val accOn = SaraAccessibilityService.inst != null
        val waOn = Store.s("waauto", "Off") != "Off"
        val msgReadOn = Store.b("msgread", false) && listenerOn
        val phoneOn = Store.b("phone", true)
        val faceOn = Store.b("facelock_on", false)
        val smartReplyOn = Store.b("wahelper", false) && listenerOn

        val items = listOf(
            PmItem(1, "access", 0xFFE3EEFF.toInt(), 0xFF1A6BFF.toInt(), "Accessibility", "Control gestures & automation", accOn, dest = "dev_accessibility") {
                onNavigate("dev_accessibility")
            },
            PmItem(2, "chat", 0xFFDCF8E8.toInt(), 0xFF18A960.toInt(), "WhatsApp Assistant", "Send & manage WhatsApp chats", waOn, dest = "wa") { next ->
                Store.put("waauto", if (next) "Ask" else "Off")
                if (next && !listenerOn) onOpenNotificationSettings() else onRefresh()
            },
            PmItem(3, "bell", 0xFFE6EEFF.toInt(), 0xFF2855C8.toInt(), "Message Reading", "Read & summarize incoming messages", msgReadOn, dest = "perms") { next ->
                Store.put("msgread", next)
                if (next && !listenerOn) onOpenNotificationSettings()
                else {
                    if (!next) { Store.put("wahelper", false); Store.clearIncoming() }
                    onRefresh()
                }
            },
            PmItem(4, "clock", 0xFFEEE6FF.toInt(), 0xFF7048E0.toInt(), "Auto Tasks", "Automate replies & actions", phoneOn, dest = "tasks") { next ->
                Store.put("phone", next)
                onRefresh()
            },
            PmItem(5, "face_scan", 0xFFE4F0FF.toInt(), 0xFF1A6BFF.toInt(), "Face Lock", "Biometric unlock for secure access", faceOn, usePillOnly = true, dest = "dev_facelock") {
                onNavigate("dev_facelock")
            },
            PmItem(6, "sparkle", 0xFFE6EEFF.toInt(), 0xFF3E6CE8.toInt(), "Smart Reply", "Suggest & send smart replies", smartReplyOn, dest = "wa") { next ->
                Store.put("wahelper", next)
                if (next) {
                    Store.put("msgread", true)
                    if (!listenerOn) onOpenNotificationSettings() else onRefresh()
                } else {
                    Store.clearIncoming()
                    onRefresh()
                }
            }
        )

        for (item in items) {
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(act, 52)
                background = CosmicTheme.whiteCard(act, 14, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 10), dp(act, 5), dp(act, 6), dp(act, 5))
                elevation = dp(act, 2).toFloat()
                isClickable = true
                isFocusable = true
                cosmicPress()
                setOnClickListener { onNavigate(item.dest) }
            }
            row.addView(FrameLayout(act).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF1A7BFF.toInt()) }
                addView(tv(act, item.num.toString(), 11f, Color.WHITE, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(dp(act, 22), dp(act, 22)).apply { marginEnd = dp(act, 9) })

            row.addView(CosmicDeviceUi.iconTile(act, item.icon, item.iconBg, item.iconTint, 32), LinearLayout.LayoutParams(dp(act, 32), dp(act, 32)).apply { marginEnd = dp(act, 10) })

            row.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, item.title, 13f, CosmicTheme.INK_DARK, true))
                addView(tv(act, item.sub, 9.5f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))

            if (item.usePillOnly) {
                row.addView(CosmicDeviceUi.badgePill(
                    act,
                    if (item.isOn) "✓ On" else "Off",
                    if (item.isOn) 0xFF1A7BFF.toInt() else 0xFFEDF2FA.toInt(),
                    if (item.isOn) 0xFF55AEFF.toInt() else 0xFFCEDCF2.toInt(),
                    if (item.isOn) Color.WHITE else CosmicTheme.INK_MUTED
                ), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 4) })
            } else {
                row.addView(CosmicDeviceUi.toggleSwitch(act, on = item.isOn) { next -> item.onToggle(next) })
            }

            row.addView(IconView(act, "chev", CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginStart = dp(act, 4); marginEnd = dp(act, 4) })
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 5) })
        }

        col.addView(CosmicDeviceUi.primaryBlueButton(act, "check", "Save", testTag = "phone_msg_save_btn") {
            Toast.makeText(act, "Phone & Messaging settings saved", Toast.LENGTH_SHORT).show()
            onRefresh()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 3) })

        scroll.addView(col)
        return scroll
    }

    // ─── 7. ABOUT AND UPDATES ─────────────────────────────────────────────────

    private var secretTaps = 0

    fun buildAboutUpdates(
        act: Activity,
        verName: String,
        verCode: Long,
        relLabel: String,
        certShort: String,
        onBack: () -> Unit,
        onCheckUpdate: () -> Unit,
        onEditRepo: () -> Unit,
        onOpenAdvanced: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 8))
        }

        col.addView(CosmicSettingsCenter.settingsPillDivider(act, "SETTINGS › UPDATES", "gear", onBack))

        // Header with ULTRON Crest (5 taps -> hidden Advanced settings!)
        val hero = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        hero.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(tv(act, "About and Updates", 24f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "Version info, channels and update controls", 11f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(ImageView(act).apply {
            setImageResource(R.drawable.sara_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(act, 2), 0xFF66B5FF.toInt())
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            isClickable = true
            isFocusable = true
            contentDescription = "ULTRON Crest"
            setOnClickListener {
                secretTaps++
                if (secretTaps >= 5) {
                    secretTaps = 0
                    onOpenAdvanced()
                } else if (secretTaps >= 3) {
                    Toast.makeText(act, "${5 - secretTaps} taps left for Advanced", Toast.LENGTH_SHORT).show()
                }
            }
        }, LinearLayout.LayoutParams(dp(act, 56), dp(act, 56)))
        col.addView(hero)

        fun rowCard(icon: String, title: String, sub: String, right: View?, onClick: (() -> Unit)? = null): LinearLayout {
            return LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(act, 48)
                background = CosmicTheme.whiteCard(act, 13, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(act, 10), dp(act, 5), dp(act, 10), dp(act, 5))
                elevation = dp(act, 1).toFloat()
                if (onClick != null) {
                    isClickable = true
                    isFocusable = true
                    cosmicPress()
                    setOnClickListener { onClick() }
                }
                addView(CosmicDeviceUi.iconTile(act, icon, 0xFF1E6CE8.toInt(), Color.WHITE, 28), LinearLayout.LayoutParams(dp(act, 28), dp(act, 28)).apply { marginEnd = dp(act, 9) })
                addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(act, title, 12.2f, CosmicTheme.INK_DARK, true))
                    addView(tv(act, sub, 9.2f, CosmicTheme.INK_MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(act, 8) })
                if (right != null) addView(right)
            }
        }

        val ch = Updater.channel()
        val autoOn = Store.b("autoupd", true)
        val lastStatus = Store.s("lastUpdStatus").trim()
        val updateReady = lastStatus.startsWith("Ready:", true)
        val lastTs = Store.s("lastUpdCheck").toLongOrNull() ?: 0L
        val lastStr = if (lastTs > 0L) SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(lastTs)) else "Never"

        // 1. Version
        val verBadges = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(act, "v$verName", 11.5f, Color.WHITE, true).apply {
                background = CosmicTheme.pillChip(act, 0xFF10224A.toInt(), 0xFF284D90.toInt(), 12)
                setPadding(dp(act, 11), dp(act, 4), dp(act, 11), dp(act, 4))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 5) })
            addView(CosmicDeviceUi.badgePill(act, ch.label, 0xFF1A7BFF.toInt(), 0xFF55AEFF.toInt(), Color.WHITE))
        }
        col.addView(rowCard("info", "Version", "Current installed build • code $verCode • $relLabel", verBadges), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 5) })

        // 2. Update Channel
        val chPill = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(act, 48)
            background = CosmicTheme.pillChip(act, 0xFFF3F7FF.toInt(), 0xFFC5DAF8.toInt(), 12)
            setPadding(dp(act, 11), dp(act, 4), dp(act, 11), dp(act, 4))
            isClickable = true
            isFocusable = true
            cosmicPress()
            addView(View(act).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (ch == UpdateChannel.STABLE) 0xFF22C55E.toInt() else 0xFF1A7BFF.toInt()) } }, LinearLayout.LayoutParams(dp(act, 7), dp(act, 7)).apply { marginEnd = dp(act, 5) })
            addView(tv(act, "${ch.label}  ▾", 11f, CosmicTheme.INK_DARK, true))
            setOnClickListener {
                val opts = arrayOf("Beta (Prerelease - auto builds)", "Stable (Production - approved releases)")
                val curIdx = if (ch == UpdateChannel.STABLE) 1 else 0
                AlertDialog.Builder(act).setTitle("Update Channel")
                    .setSingleChoiceItems(opts, curIdx) { d, w ->
                        Updater.setChannel(if (w == 1) UpdateChannel.STABLE else UpdateChannel.BETA)
                        d.dismiss()
                        Toast.makeText(act, "Channel set: ${Updater.channel().label}", Toast.LENGTH_SHORT).show()
                        onRefresh()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
        col.addView(rowCard("layers", "Update Channel", "Select release track for updates", chPill), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 5) })

        // 3. Auto Update
        col.addView(rowCard(
            "refresh", "Auto Update", "Automatically check for new releases",
            CosmicDeviceUi.toggleSwitch(act, on = autoOn) { next ->
                Store.put("autoupd", next)
                Toast.makeText(act, if (next) "Auto Update ON" else "Auto Update OFF", Toast.LENGTH_SHORT).show()
                onRefresh()
            }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 5) })

        // 4. Check for Updates
        col.addView(rowCard(
            "refresh", "Check for Updates", "Last checked: $lastStr",
            CosmicStudioCenter.smallOutlineBtn(act, "refresh", "Check for Updates") { onCheckUpdate() }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })

        // Full-width Blue Install / Check Bar
        val installBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(act, 48)
            background = CosmicTheme.blueButton(act, 14)
            setPadding(dp(act, 14), dp(act, 9), dp(act, 14), dp(act, 9))
            elevation = dp(act, 3).toFloat()
            isClickable = true
            isFocusable = true
            cosmicPress()
            tag = "about_install_update_btn"
            addView(IconView(act, "download", Color.WHITE), LinearLayout.LayoutParams(dp(act, 17), dp(act, 17)).apply { marginEnd = dp(act, 8) })
            addView(tv(act, if (updateReady) "Install Update" else "Check & Install Update", 13.5f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(tv(act, if (updateReady) lastStatus.take(26) else "v$verName • ${ch.label}", 10.5f, 0xFFE2F0FF.toInt(), true))
            setOnClickListener { onCheckUpdate() }
        }
        col.addView(installBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 4) })

        col.addView(tv(act, "Auto Check every 6 hours  ✓", 9.8f, 0xFF147E44.toInt(), true).apply {
            setPadding(dp(act, 8), dp(act, 1), dp(act, 8), dp(act, 5))
        })

        // Bottom 3 Links
        col.addView(rowCard("globe", "GitHub Releases", "View changelogs & release notes", IconView(act, "chev", CosmicTheme.INK_MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(dp(act, 14), dp(act, 14))
        }) { Updater.openReleasesPage(act) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 4) })

        col.addView(rowCard("fingerprint", "App Identity Signer", "Verified build • ${certShort.ifBlank { "unavailable" }}…", IconView(act, "chev", CosmicTheme.INK_MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(dp(act, 14), dp(act, 14))
        }) {
            val fullSig = Updater.installedCertSha256(act).ifBlank { "Unavailable" }
            AlertDialog.Builder(act)
                .setTitle("App Identity & Signer")
                .setMessage("Package: ${act.packageName}\nVersion: v$verName ($verCode)\nChannel: ${ch.label}\n\nSHA-256 Signer:\n$fullSig")
                .setPositiveButton("Close", null)
                .setNeutralButton("Copy") { _, _ ->
                    (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("app_signer", fullSig))
                    Toast.makeText(act, "SHA-256 copied", Toast.LENGTH_SHORT).show()
                }.show()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 4) })

        col.addView(rowCard("link", "Repository Creator", "${Updater.repo()} • Tap to configure", IconView(act, "chev", CosmicTheme.INK_MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(dp(act, 14), dp(act, 14))
        }) { onEditRepo() })

        scroll.addView(col)
        return scroll
    }
}
