package com.sara.assistant

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Shared Minimal Obsidian Block renderer for ULTRON's new category sidebar.
 * Every category (AI & Voice, Workspace, Personalization, Device & Security,
 * Workflow & Studio) renders clean, snug, animated cards with live status dots
 * and instant search — zero dead gaps, zero placeholder buttons.
 */
object SidebarHub {

    data class BlockItem(
        val icon: String,
        val title: String,
        val sub: String,
        val dotColor: Int = SettingsObsidian.DOT_IDLE,
        val badge: String? = null,
        val onClick: () -> Unit
    )

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun <T : View> T.pressBounce(): T = apply {
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.97f).scaleY(0.97f).alpha(0.88f).setDuration(75).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140).setInterpolator(OvershootInterpolator(1.2f)).start()
            }
            false
        }
    }

    fun build(
        ctx: Context,
        title: String,
        subtitle: String,
        accentColor: Int = SettingsObsidian.ICON_TINT,
        items: List<BlockItem>,
        onBack: () -> Unit,
        headerExtra: View? = null
    ): View {
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val landscape = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val animEnabled = Store.b("anim", true)
        val easeOut = DecelerateInterpolator(1.6f)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = SettingsObsidian.obsidianBg()
            setPadding(dp(if (landscape) 18 else 14), dp(if (landscape) 10 else 14), dp(if (landscape) 18 else 14), dp(if (landscape) 10 else 14))
        }

        // ---------- Header ----------
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = FrameLayout(ctx).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = "Back"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(SettingsObsidian.PILL_FILL)
                setStroke(dp(1), SettingsObsidian.PILL_STROKE)
            }
            addView(IconView(ctx, "back", SettingsObsidian.TEXT_PRIMARY), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { onBack() }
        }.pressBounce()
        head.addView(backBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        val titles = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        titles.addView(TextView(ctx).apply {
            text = title
            textSize = if (landscape) 19.5f else 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(SettingsObsidian.TEXT_PRIMARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (subtitle.isNotBlank()) {
            titles.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(SettingsObsidian.TEXT_MUTED)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))

        // Search box in header (landscape) or below (portrait)
        val searchBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(12), 0, dp(8), 0)
            background = SettingsObsidian.cardBg(0xFF1A1A20.toInt(), SettingsObsidian.PILL_STROKE, dp(24).toFloat())
        }
        searchBox.addView(IconView(ctx, "search", SettingsObsidian.TEXT_MUTED), LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) })
        val searchEt = EditText(ctx).apply {
            hint = "Filter…"
            setHintTextColor(0xFF777783.toInt())
            setTextColor(SettingsObsidian.TEXT_PRIMARY)
            textSize = 12.5f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(0, dp(6), 0, dp(6))
            contentDescription = "Filter items in $title"
        }
        searchBox.addView(searchEt, LinearLayout.LayoutParams(0, -2, 1f))

        if (landscape) {
            head.addView(searchBox, LinearLayout.LayoutParams(dp(175), -2))
            root.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        } else {
            root.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            root.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        if (headerExtra != null) {
            root.addView(headerExtra, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        if (animEnabled) {
            head.alpha = 0f
            head.translationY = -dp(6).toFloat()
            head.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(easeOut).start()
        }

        val host = FrameLayout(ctx)
        root.addView(host, LinearLayout.LayoutParams(-1, 0, 1f))

        fun cardView(item: BlockItem): View {
            val card = FrameLayout(ctx).apply {
                background = SettingsObsidian.cardBg(SettingsObsidian.CARD_FILL, SettingsObsidian.CARD_STROKE, dp(16).toFloat())
                setPadding(dp(if (landscape) 12 else 14), dp(10), dp(if (landscape) 12 else 14), dp(10))
                minimumHeight = dp(if (landscape) 74 else 68)
                isClickable = true
                isFocusable = true
                contentDescription = "${item.title}. ${item.sub}"
                setOnClickListener { item.onClick() }
            }.pressBounce()

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val iconBg = FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(SettingsObsidian.ICON_BG)
                    setStroke(dp(1), 0x44CF3A48)
                }
                addView(IconView(ctx, item.icon, accentColor), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            }
            val icSize = dp(if (landscape) 40 else 42)
            row.addView(iconBg, LinearLayout.LayoutParams(icSize, icSize).apply { marginEnd = dp(11) })

            val labels = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(ctx).apply {
                text = item.title
                textSize = if (landscape) 13.8f else 14.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(SettingsObsidian.TEXT_PRIMARY)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            labels.addView(TextView(ctx).apply {
                text = item.sub
                textSize = if (landscape) 11f else 11.8f
                setTextColor(SettingsObsidian.TEXT_MUTED)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })

            if (!item.badge.isNullOrBlank()) {
                val active = item.badge == "ON" || item.badge == "LIVE" || item.badge == "OK"
                row.addView(TextView(ctx).apply {
                    text = item.badge
                    textSize = 9.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (active) Color.WHITE else SettingsObsidian.TEXT_MUTED)
                    background = SettingsObsidian.cardBg(if (active) 0xFF1F4D2E.toInt() else 0xFF23232C.toInt(), if (active) SettingsObsidian.DOT_ACTIVE else SettingsObsidian.PILL_STROKE, dp(10).toFloat())
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            } else {
                val dot = View(ctx).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(item.dotColor) }
                }
                row.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) })
            }
            row.addView(TextView(ctx).apply {
                text = "›"
                textSize = 18f
                setTextColor(SettingsObsidian.TEXT_MUTED)
            })
            card.addView(row, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
            return card
        }

        fun renderItems(query: String) {
            host.removeAllViews()
            val q = query.trim().lowercase()
            val shown = if (q.isEmpty()) items else items.filter {
                it.title.lowercase().contains(q) || it.sub.lowercase().contains(q)
            }
            if (shown.isEmpty()) {
                host.addView(TextView(ctx).apply {
                    text = "No items match \"$query\""
                    textSize = 13.5f
                    setTextColor(SettingsObsidian.TEXT_MUTED)
                    gravity = Gravity.CENTER
                    background = SettingsObsidian.cardBg(radiusPx = dp(16).toFloat())
                    setPadding(dp(16), dp(24), dp(16), dp(24))
                }, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
                return
            }
            val scroll = ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            }
            if (landscape) {
                val cols = if (shown.size <= 4) 2 else 3
                val grid = GridLayout(ctx).apply {
                    columnCount = cols
                    useDefaultMargins = false
                }
                shown.forEachIndexed { idx, item ->
                    val cv = cardView(item)
                    if (animEnabled) {
                        cv.alpha = 0f
                        cv.translationY = dp(10).toFloat()
                        cv.animate().alpha(1f).translationY(0f).setDuration(220)
                            .setStartDelay(idx * 34L).setInterpolator(easeOut).start()
                    }
                    val lp = GridLayout.LayoutParams(
                        GridLayout.spec(idx / cols),
                        GridLayout.spec(idx % cols, 1f)
                    ).apply {
                        width = 0
                        height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                        setGravity(Gravity.TOP or Gravity.FILL_HORIZONTAL)
                        setMargins(dp(5), dp(5), dp(5), dp(5))
                    }
                    grid.addView(cv, lp)
                }
                scroll.addView(grid, -1, -2)
            } else {
                val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                shown.forEachIndexed { idx, item ->
                    val cv = cardView(item)
                    if (animEnabled) {
                        cv.alpha = 0f
                        cv.translationY = dp(10).toFloat()
                        cv.animate().alpha(1f).translationY(0f).setDuration(210)
                            .setStartDelay(idx * 32L).setInterpolator(easeOut).start()
                    }
                    col.addView(cv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                }
                scroll.addView(col, -1, -2)
            }
            host.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        }

        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderItems(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        renderItems("")
        return root
    }
}
