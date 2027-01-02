package com.sara.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Cosmic Frost-White Studio Center:
 * 1. Studio Main (`sites`) — 5 functions build and automate
 * 2. AI Playground / Agent Builder (`playground`) — live custom agents, model/tools & real Test Chat
 * 3. Prompt Studio / Plugins (`promptstudio`) — real prompt editor, AI Enhance, saved library & plugins
 */
object CosmicStudioCenter {

    private fun dp(ctx: Context, v: Int) = CosmicDeviceUi.dp(ctx, v)
    private fun tv(ctx: Context, txt: String, sp: Float, col: Int, bold: Boolean = false) =
        CosmicDeviceUi.tv(ctx, txt, sp, col, bold)

    internal fun studioBreadcrumb(
        ctx: Context,
        current: String,
        onBack: () -> Unit,
        trailing: View? = null,
        showCheck: Boolean = false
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
                contentDescription = "Back to Studio"
                cosmicPress()
                addView(IconView(ctx, "cube", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply {
                    marginEnd = dp(ctx, 5)
                })
                addView(tv(ctx, "Studio", 12.5f, 0xFF1D62E8.toInt(), true))
                addView(tv(ctx, "  ›  ", 13f, CosmicTheme.INK_MUTED, true))
                addView(tv(ctx, current, 12.5f, CosmicTheme.INK_DARK, true))
                if (showCheck) {
                    addView(FrameLayout(ctx).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(0xFF2884FF.toInt())
                        }
                        addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 9), dp(ctx, 9), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginStart = dp(ctx, 6) })
                }
                setOnClickListener { onBack() }
            }, LinearLayout.LayoutParams(0, -2, 1f))

            if (trailing != null) addView(trailing)
        }
    }

    internal fun smallOutlineBtn(
        ctx: Context,
        icon: String?,
        label: String,
        textColor: Int = CosmicTheme.INK_DARK,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 48)
            background = CosmicTheme.pillChip(ctx, 0xFFF4F8FF.toInt(), 0xFFCBDDF7.toInt(), 14)
            setPadding(dp(ctx, 11), dp(ctx, 6), dp(ctx, 11), dp(ctx, 6))
            isClickable = true
            isFocusable = true
            contentDescription = label
            cosmicPress()
            if (icon != null) {
                addView(IconView(ctx, icon, 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply {
                    marginEnd = dp(ctx, 5)
                })
            }
            addView(tv(ctx, label, 11.5f, textColor, true))
            setOnClickListener { onClick() }
        }
    }

    // ─── 1. STUDIO MAIN (5 FUNCTIONS) ──────────────────────────────────────────

    fun buildMain(
        ctx: Context,
        onNavigate: (String) -> Unit
    ): View {
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 10))
        }

        // Centered STUDIO pill divider
        val pillRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 28), 0, dp(ctx, 28), dp(ctx, 2))
        }
        pillRow.addView(View(ctx).apply { setBackgroundColor(0xFFC9DBF5.toInt()) }, LinearLayout.LayoutParams(0, dp(ctx, 1).coerceAtLeast(1), 1f))
        pillRow.addView(
            CosmicDeviceUi.badgePill(ctx, "STUDIO", 0xFFEBF3FF.toInt(), 0xFFBBD6FC.toInt(), 0xFF1A6BFF.toInt(), leadingIcon = "cube"),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(ctx, 10); marginEnd = dp(ctx, 10) }
        )
        pillRow.addView(View(ctx).apply { setBackgroundColor(0xFFC9DBF5.toInt()) }, LinearLayout.LayoutParams(0, dp(ctx, 1).coerceAtLeast(1), 1f))
        col.addView(pillRow)

        col.addView(tv(ctx, "Studio", 30f, CosmicTheme.INK_DARK, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(ctx, 2), 0, 0)
        })
        col.addView(tv(ctx, "5 functions build and automate.", 13f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(ctx, 2), 0, dp(ctx, 12))
        })

        data class StudioItem(
            val num: Int,
            val icon: String,
            val tileTop: Int,
            val tileBot: Int,
            val title: String,
            val tagText: String,
            val desc: String,
            val route: String,
            val isNew: Boolean
        )

        val items = listOf(
            StudioItem(1, "cpu", 0xFF288CFF.toInt(), 0xFF0E5AE0.toInt(), "AI Playground", "Agent Builder", "Design, test and deploy AI agents", "playground", true),
            StudioItem(2, "pen", 0xFF8C62FF.toInt(), 0xFF5A37D8.toInt(), "Prompt Studio", "Plugins", "Create, refine and manage prompts", "promptstudio", true),
            StudioItem(3, "workflow", 0xFF39A2FF.toInt(), 0xFF1868EA.toInt(), "Automation", "Workflow", "Automate tasks with visual flows", "studio_automation", false),
            StudioItem(4, "bug", 0xFF4D89C8.toInt(), 0xFF28558A.toInt(), "Logs", "Debug", "View logs and debug in real time", "studio_logs", false),
            StudioItem(5, "android_bot", 0xFF38D49E.toInt(), 0xFF149E72.toInt(), "APK Builder", "App Inspector", "Build and inspect Android apps", "appinspector", true)
        )

        for (item in items) {
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(ctx, 64)
                background = CosmicTheme.whiteCard(ctx, 16, 0xFFD4E4FA.toInt(), 0xFAFFFFFF.toInt())
                setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
                elevation = dp(ctx, 3).toFloat()
                isClickable = true
                isFocusable = true
                contentDescription = "${item.title} ${item.tagText}"
                tag = "studio_card_${item.route}"
                cosmicPress()
                setOnClickListener { onNavigate(item.route) }
            }

            // Number circle
            card.addView(FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFF1A6BFF.toInt())
                }
                addView(tv(ctx, item.num.toString(), 12.5f, Color.WHITE, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(dp(ctx, 25), dp(ctx, 25)).apply { marginEnd = dp(ctx, 10) })

            // Gradient icon square
            card.addView(FrameLayout(ctx).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(item.tileTop, item.tileBot)
                ).apply {
                    cornerRadius = dp(ctx, 12).toFloat()
                }
                addView(IconView(ctx, item.icon, Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 24), dp(ctx, 24), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(ctx, 42), dp(ctx, 42)).apply { marginEnd = dp(ctx, 12) })

            // Title + Secondary tag + description
            card.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(tv(ctx, item.title, 14.5f, CosmicTheme.INK_DARK, true))
                    addView(tv(ctx, item.tagText, 12.5f, 0xFF34568A.toInt()).apply {
                        setPadding(dp(ctx, 7), 0, 0, 0)
                    })
                })
                addView(tv(ctx, item.desc, 11f, CosmicTheme.INK_MUTED).apply {
                    setPadding(0, dp(ctx, 1), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 8) })

            // Right NEW pill or green checkmark + chevron
            if (item.isNew) {
                card.addView(CosmicDeviceUi.badgePill(ctx, "NEW", 0xFF1A7BFF.toInt(), 0xFF55AEFF.toInt(), Color.WHITE))
            } else {
                card.addView(FrameLayout(ctx).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xFF28C884.toInt())
                    }
                    addView(IconView(ctx, "check", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14), Gravity.CENTER))
                }, LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 26)))
            }
            card.addView(IconView(ctx, "chev", 0xFF2A7BFF.toInt()), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)).apply {
                marginStart = dp(ctx, 8)
            })

            col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 9) })
        }

        scroll.addView(col)
        return scroll
    }

    // ─── 2. AI PLAYGROUND / AGENT BUILDER ─────────────────────────────────────

    private data class PlaygroundMsg(val isUser: Boolean, val text: String, val time: String)
    private val playgroundHistory = ArrayList<PlaygroundMsg>()
    private val timeFmt = SimpleDateFormat("hh:mm a", Locale.getDefault())
    @Volatile private var playgroundBusy = false

    private fun agentEnabled(id: String, idx: Int): Boolean =
        Store.b("pg_agent_on_$id", idx < 3)

    private fun setAgentEnabled(id: String, enabled: Boolean) {
        Store.put("pg_agent_on_$id", enabled)
    }

    fun buildAiPlayground(
        act: Activity,
        onBack: () -> Unit,
        onSendToChat: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val hd = Handler(Looper.getMainLooper())
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 4), dp(act, 2), dp(act, 4), dp(act, 8))
        }

        val agents = ProStudioStore.loadAgents()
        val active = ProStudioStore.activeAgent()
        val activeCount = agents.indices.count { agentEnabled(agents[it].id, it) }

        col.addView(
            studioBreadcrumb(
                act,
                "AI Playground",
                onBack,
                trailing = CosmicDeviceUi.badgePill(
                    act,
                    "$activeCount Agents Active",
                    0xFFEAF3FF.toInt(),
                    0xFFBBD6FC.toInt(),
                    0xFF1A6BFF.toInt(),
                    dotColor = 0xFF1A7BFF.toInt()
                )
            )
        )

        // Header row: Title + NEW + Create Agent button
        val headRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        val titleCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(act, "AI Playground", 23.5f, CosmicTheme.INK_DARK, true))
            addView(CosmicDeviceUi.badgePill(act, "NEW", 0xFF1A7BFF.toInt(), 0xFF55AEFF.toInt(), Color.WHITE), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(act, 8) })
        })
        titleCol.addView(tv(act, "Agent Builder — Design, configure and test your own AI agents.", 11f, CosmicTheme.INK_MUTED))
        headRow.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        headRow.addView(CosmicDeviceUi.primaryBlueButton(act, "plus", "Create Agent", testTag = "create_agent_btn") {
            showAgentEditor(act, null, onRefresh)
        })
        col.addView(headRow)

        // Horizontal Agent Cards Row (4+ scrollable cards matching screenshot)
        val agentHScroll = android.widget.HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false }
        val agentRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val agentPalette = listOf(
            Triple("brain", 0xFF288CFF.toInt(), 0xFF1058D8.toInt()),
            Triple("folder", 0xFF12B89A.toInt(), 0xFF0A8570.toInt()),
            Triple("mic", 0xFF9362FF.toInt(), 0xFF6238D6.toInt()),
            Triple("code", 0xFFFF9630.toInt(), 0xFFE06910.toInt())
        )
        agents.forEachIndexed { idx, ag ->
            val vis = agentPalette[idx % agentPalette.size]
            val isOn = agentEnabled(ag.id, idx)
            val isSelected = ag.id == active.id
            val card = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = CosmicTheme.whiteCard(
                    act,
                    14,
                    if (isSelected) 0xFF2A82FF.toInt() else 0xFFD5E4FB.toInt(),
                    if (isSelected) 0xFFF2F8FF.toInt() else 0xFAFFFFFF.toInt()
                )
                setPadding(dp(act, 10), dp(act, 8), dp(act, 8), dp(act, 8))
                elevation = dp(act, if (isSelected) 3 else 2).toFloat()
                isClickable = true
                isFocusable = true
                cosmicPress()
                setOnClickListener {
                    ProStudioStore.setActiveAgentId(ag.id)
                    onRefresh()
                }
            }
            val top = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(FrameLayout(act).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(vis.second, vis.third)).apply {
                    cornerRadius = dp(act, 10).toFloat()
                }
                addView(IconView(act, vis.first, Color.WHITE), FrameLayout.LayoutParams(dp(act, 20), dp(act, 20), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(act, 34), dp(act, 34)))
            top.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
            top.addView(CosmicDeviceUi.toggleSwitch(act, on = isOn) { next ->
                setAgentEnabled(ag.id, next)
                if (next) ProStudioStore.setActiveAgentId(ag.id)
                onRefresh()
            })
            card.addView(top)

            card.addView(tv(act, ag.name, 12.5f, CosmicTheme.INK_DARK, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(act, 4), 0, 0)
            })
            card.addView(tv(act, ag.role.ifBlank { ag.systemPrompt.take(40) }, 9.8f, CosmicTheme.INK_MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(act, 4), 0, 2)
                addView(View(act).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (isOn) 0xFF22C55E.toInt() else 0xFFA4B3CC.toInt())
                    }
                }, LinearLayout.LayoutParams(dp(act, 6), dp(act, 6)).apply { marginEnd = dp(act, 4) })
                addView(tv(act, if (isOn) "Active" else "Draft", 9.5f, if (isOn) 0xFF147E44.toInt() else CosmicTheme.INK_MUTED, true))
            })
            card.addView(View(act).apply { setBackgroundColor(0xFFE7EFFA.toInt()) }, LinearLayout.LayoutParams(-1, dp(act, 1).coerceAtLeast(1)))

            val foot = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            foot.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(act, 48)
                isClickable = true
                isFocusable = true
                addView(IconView(act, "pen", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 12), dp(act, 12)).apply { marginEnd = dp(act, 4) })
                addView(tv(act, "Edit", 11f, 0xFF1A6BFF.toInt(), true))
                setOnClickListener { showAgentEditor(act, ag, onRefresh) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            foot.addView(FrameLayout(act).apply {
                minimumWidth = dp(act, 48)
                minimumHeight = dp(act, 48)
                isClickable = true
                isFocusable = true
                contentDescription = "More options for ${ag.name}"
                addView(tv(act, "•••", 11f, CosmicTheme.INK_MUTED, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
                setOnClickListener {
                    val opts = arrayOf("Select as Active", "Duplicate Agent", "Send to Main Chat", "Delete")
                    AlertDialog.Builder(act).setTitle(ag.name).setItems(opts) { _, w ->
                        when (w) {
                            0 -> { ProStudioStore.setActiveAgentId(ag.id); onRefresh() }
                            1 -> {
                                val all = ProStudioStore.loadAgents().toMutableList()
                                val copy = ag.copy(id = "ag_" + UUID.randomUUID().toString().take(8), name = "${ag.name} Copy")
                                all.add(copy)
                                ProStudioStore.saveAgents(all)
                                onRefresh()
                            }
                            2 -> onSendToChat("[Agent: ${ag.name}] Hello! Act as: ${ag.role}")
                            3 -> if (ProStudioStore.loadAgents().size > 1) {
                                ProStudioStore.saveAgents(ProStudioStore.loadAgents().filter { it.id != ag.id })
                                onRefresh()
                            } else Toast.makeText(act, "Keep at least 1 agent profile", Toast.LENGTH_SHORT).show()
                        }
                    }.show()
                }
            })
            card.addView(foot)
            agentRow.addView(card, LinearLayout.LayoutParams(dp(act, 138), -2).apply { marginEnd = dp(act, 8) })
        }
        agentHScroll.addView(agentRow)
        col.addView(agentHScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Middle Split: Model selector | Tools switches
        val midSplit = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }

        val curModel = Store.s("chatProvider", "Gemini").ifBlank { "Gemini" }
        val modelCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8))
            elevation = dp(act, 2).toFloat()
            isClickable = true
            isFocusable = true
            cosmicPress()
            setOnClickListener {
                val choices = arrayOf("Gemini", "OpenRouter", "Auto (Fallback)")
                AlertDialog.Builder(act).setTitle("Choose AI Model")
                    .setSingleChoiceItems(choices, choices.indexOfFirst { it.startsWith(curModel, true) }.coerceAtLeast(0)) { d, w ->
                        Store.put("chatProvider", if (w == 2) "Auto" else choices[w])
                        d.dismiss()
                        onRefresh()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
        modelCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(IconView(act, "cpu", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 4) })
                addView(tv(act, "Model", 12.5f, CosmicTheme.INK_DARK, true))
            })
            addView(tv(act, "Choose AI model", 9.5f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 0.48f))
        modelCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(act, 0xFFF2F7FF.toInt(), 0xFFC4DAFC.toInt(), 10)
            setPadding(dp(act, 8), dp(act, 6), dp(act, 8), dp(act, 6))
            addView(IconView(act, "sparkle", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 5) })
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, curModel, 11.5f, CosmicTheme.INK_DARK, true))
                addView(tv(act, Llm.activeEngineSummary().take(18), 8.5f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(tv(act, "▾", 11f, CosmicTheme.INK_MUTED, true))
        }, LinearLayout.LayoutParams(0, -2, 0.52f))
        midSplit.addView(modelCard, LinearLayout.LayoutParams(0, -2, 0.43f).apply { marginEnd = dp(act, 8) })

        val toolsCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 7), dp(act, 8), dp(act, 7))
            elevation = dp(act, 2).toFloat()
        }
        toolsCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(IconView(act, "gear", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 5) })
            addView(tv(act, "Tools", 12.5f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "  •  Enable capabilities for ${active.name.take(14)}", 9.5f, CosmicTheme.INK_MUTED))
        })
        val toolRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val toolSpecs = listOf(
            Triple("globe", "Browser", "pg_tool_browser"),
            Triple("doc", "Files", "pg_tool_files"),
            Triple("mic", "Voice", "pg_tool_voice")
        )
        for ((ic, label, key) in toolSpecs) {
            val enabled = Store.b(key, true)
            toolRow.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(IconView(act, ic, 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 14), dp(act, 14)).apply { marginEnd = dp(act, 3) })
                addView(tv(act, label, 11f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
                addView(CosmicDeviceUi.toggleSwitch(act, on = enabled) { next ->
                    Store.put(key, next)
                    onRefresh()
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        toolsCard.addView(toolRow)
        midSplit.addView(toolsCard, LinearLayout.LayoutParams(0, -2, 0.57f))
        col.addView(midSplit, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Bottom Live Test Chat Card
        val chatCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 12), dp(act, 8), dp(act, 12), dp(act, 8))
            elevation = dp(act, 2).toFloat()
        }
        val chatHead = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        chatHead.addView(IconView(act, "chat", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 16), dp(act, 16)).apply { marginEnd = dp(act, 6) })
        chatHead.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(act, "Test Chat • ${active.name}", 13f, CosmicTheme.INK_DARK, true))
            addView(tv(act, "Try your agent before you deploy it", 9.5f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        chatHead.addView(smallOutlineBtn(act, "trash", "Clear") {
            playgroundHistory.clear()
            onRefresh()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) })
        chatHead.addView(CosmicDeviceUi.badgePill(act, "Live Preview", 0xFFDFF7EA.toInt(), 0xFF9EE0BC.toInt(), 0xFF147E44.toInt(), dotColor = 0xFF22C55E.toInt()))
        chatCard.addView(chatHead)

        // Messages List
        if (playgroundHistory.isEmpty()) {
            val greet = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(act, 2), dp(act, 4), dp(act, 2), dp(act, 6))
            }
            greet.addView(FrameLayout(act).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFE7F1FF.toInt()) }
                addView(IconView(act, "sparkle", 0xFF1A6BFF.toInt()), FrameLayout.LayoutParams(dp(act, 15), dp(act, 15), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(act, 28), dp(act, 28)).apply { marginEnd = dp(act, 8) })
            greet.addView(tv(act, "Hi! I'm your ${active.name}. Ask me anything and I'll respond using ${Llm.activeEngineSummary()}.", 11.5f, CosmicTheme.INK_DARK).apply {
                background = CosmicTheme.pillChip(act, 0xFFF1F6FF.toInt(), 0xFFD0E2FA.toInt(), 12)
                setPadding(dp(act, 10), dp(act, 7), dp(act, 10), dp(act, 7))
            })
            chatCard.addView(greet)
        } else {
            for (m in playgroundHistory.takeLast(6)) {
                val bubbleRow = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = if (m.isUser) Gravity.END else Gravity.START
                    setPadding(0, dp(act, 2), 0, dp(act, 4))
                }
                val bubble = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = if (m.isUser) CosmicTheme.blueButton(act, 12) else CosmicTheme.pillChip(act, 0xFFF1F6FF.toInt(), 0xFFD0E2FA.toInt(), 12)
                    setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6))
                }
                bubble.addView(tv(act, m.text, 11.5f, if (m.isUser) Color.WHITE else CosmicTheme.INK_DARK))
                bubble.addView(tv(act, m.time, 8.5f, if (m.isUser) 0xFFDDEEFF.toInt() else CosmicTheme.INK_MUTED).apply {
                    gravity = Gravity.END
                    setPadding(0, dp(act, 2), 0, 0)
                })
                bubbleRow.addView(bubble, LinearLayout.LayoutParams(-2, -2).apply {
                    if (m.isUser) marginStart = dp(act, 60) else marginEnd = dp(act, 60)
                })
                chatCard.addView(bubbleRow)
            }
        }

        // Input Row
        val inputEt = EditText(act).apply {
            hint = "Type a message to test your agent…"
            setHintTextColor(CosmicTheme.INK_MUTED)
            setTextColor(CosmicTheme.INK_DARK)
            textSize = 12f
            setSingleLine(true)
            background = null
            setPadding(dp(act, 6), dp(act, 6), dp(act, 6), dp(act, 6))
        }
        val inputShell = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.pillChip(act, 0xFFF5F9FF.toInt(), 0xFFC5DAF8.toInt(), 20)
            setPadding(dp(act, 6), dp(act, 2), dp(act, 6), dp(act, 2))
            setPadding(dp(act, 6), 0, dp(act, 6), 0)
        }
        inputShell.addView(FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            isClickable = true
            isFocusable = true
            contentDescription = "Send to Main Chat"
            addView(IconView(act, "plus", 0xFF1A6BFF.toInt()), FrameLayout.LayoutParams(dp(act, 16), dp(act, 16), Gravity.CENTER))
            setOnClickListener {
                val txt = inputEt.text.toString().trim()
                if (txt.isNotEmpty()) onSendToChat("[Agent: ${active.name}] $txt")
                else Toast.makeText(act, "Type a message first", Toast.LENGTH_SHORT).show()
            }
        })
        inputShell.addView(inputEt, LinearLayout.LayoutParams(0, -2, 1f))
        inputShell.addView(FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            isClickable = true
            isFocusable = true
            contentDescription = "Voice Dictate"
            addView(IconView(act, "mic", 0xFF5C7099.toInt()), FrameLayout.LayoutParams(dp(act, 16), dp(act, 16), Gravity.CENTER))
            setOnClickListener {
                WakeWordEngine.listenOnceOffline(act, { spoken ->
                    inputEt.setText(spoken)
                }, { err -> Toast.makeText(act, err, Toast.LENGTH_SHORT).show() })
            }
        })
        inputShell.addView(FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            isClickable = true
            isFocusable = true
            contentDescription = "Send test message"
            tag = "playground_send_btn"
            addView(IconView(act, "send", 0xFF1A6BFF.toInt()), FrameLayout.LayoutParams(dp(act, 18), dp(act, 18), Gravity.CENTER))
            setOnClickListener {
                val q = inputEt.text.toString().trim()
                if (q.isEmpty() || playgroundBusy) return@setOnClickListener
                playgroundBusy = true
                playgroundHistory.add(PlaygroundMsg(true, q, timeFmt.format(Date())))
                playgroundHistory.add(PlaygroundMsg(false, "Thinking with ${active.name}…", timeFmt.format(Date())))
                onRefresh()
                Thread {
                    val toolList = buildString {
                        if (Store.b("pg_tool_browser", true)) append("Browser/WebSearch ")
                        if (Store.b("pg_tool_files", true)) append("Files ")
                        if (Store.b("pg_tool_voice", true)) append("Voice ")
                    }.trim()
                    val sys = "${active.systemPrompt}\nEnabled Tools: ${toolList.ifBlank { "None" }}\n${ProStudioStore.activePluginsPrompt()}".trim()
                    val ans = Llm.ask(sys, listOf("user" to q), 900)
                        ?: "Error: ${Llm.lastError.ifBlank { "AI could not respond" }}"
                    ActivityLog.result("playground:${active.name}", ans)
                    hd.post {
                        playgroundBusy = false
                        if (playgroundHistory.isNotEmpty() && playgroundHistory.last().text.startsWith("Thinking")) {
                            playgroundHistory.removeAt(playgroundHistory.lastIndex)
                        }
                        playgroundHistory.add(PlaygroundMsg(false, ans, timeFmt.format(Date())))
                        onRefresh()
                    }
                }.start()
            }
        })
        chatCard.addView(inputShell, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 4) })
        chatCard.addView(tv(act, "Model: ${Llm.activeEngineSummary()}  •  Active Agent: ${active.name}", 9.5f, CosmicTheme.INK_MUTED).apply {
            gravity = Gravity.END
            setPadding(0, dp(act, 3), dp(act, 4), 0)
        })
        col.addView(chatCard)

        scroll.addView(col)
        return scroll
    }

    private fun showAgentEditor(act: Activity, existing: ProStudioStore.AgentProfile?, onSaved: () -> Unit) {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 16), dp(act, 8), dp(act, 16), 0)
        }
        val nameIn = EditText(act).apply { hint = "Agent Name"; setText(existing?.name.orEmpty()) }
        val roleIn = EditText(act).apply { hint = "Short Role / Description"; setText(existing?.role.orEmpty()) }
        val sysIn = EditText(act).apply {
            hint = "System Prompt / Instructions…"
            setText(existing?.systemPrompt.orEmpty())
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP
        }
        listOf(nameIn, roleIn, sysIn).forEach { box.addView(it) }
        AlertDialog.Builder(act)
            .setTitle(if (existing == null) "Create AI Agent" else "Edit ${existing.name}")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val nm = nameIn.text.toString().trim()
                if (nm.isBlank()) {
                    Toast.makeText(act, "Agent name required", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val all = ProStudioStore.loadAgents().toMutableList()
                val id = existing?.id ?: ("ag_" + UUID.randomUUID().toString().take(8))
                val updated = ProStudioStore.AgentProfile(id, nm, roleIn.text.toString().trim(), sysIn.text.toString().trim())
                val idx = all.indexOfFirst { it.id == id }
                if (idx >= 0) all[idx] = updated else all.add(0, updated)
                ProStudioStore.saveAgents(all)
                ProStudioStore.setActiveAgentId(id)
                setAgentEnabled(id, true)
                onSaved()
            }
            .setNegativeButton("Cancel", null)
            .apply {
                if (existing != null && ProStudioStore.loadAgents().size > 1) {
                    setNeutralButton("Delete") { _, _ ->
                        ProStudioStore.saveAgents(ProStudioStore.loadAgents().filter { it.id != existing.id })
                        onSaved()
                    }
                }
            }
            .show()
    }

    // ─── 3. PROMPT STUDIO / PLUGINS ───────────────────────────────────────────

    @Volatile private var editorText = ""
    @Volatile private var editorRole = "Assistant"
    @Volatile private var promptBusy = false

    fun buildPromptStudio(
        act: Activity,
        onBack: () -> Unit,
        onSendToChat: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val hd = Handler(Looper.getMainLooper())
        if (editorText.isBlank()) {
            editorText = Store.s(
                "ps_editor_draft",
                "You are AIRA, a helpful AI agent assistant created by ULTRON. Respond clearly, concisely and intelligently. Use your plugins when needed, browse the web for up-to-date information, and keep answers friendly and natural."
            )
        }

        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 4), dp(act, 2), dp(act, 4), dp(act, 8))
        }

        col.addView(studioBreadcrumb(act, "Prompt Studio", onBack))

        val prompts = ProStudioStore.loadPrompts()
        val plugins = ProStudioStore.loadPlugins()
        val activePlugins = plugins.count { it.enabled }

        // Title + Templates / AI Enhance / Clear buttons
        val headRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        val tCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        tCol.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(act, "Prompt Studio", 23f, CosmicTheme.INK_DARK, true))
            addView(CosmicDeviceUi.badgePill(act, "NEW", 0xFF1A7BFF.toInt(), 0xFF55AEFF.toInt(), Color.WHITE), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(act, 8) })
        })
        tCol.addView(tv(act, "Plugins", 12.5f, CosmicTheme.INK_MUTED))
        headRow.addView(tCol, LinearLayout.LayoutParams(0, -2, 1f))

        val editorEt = EditText(act).apply {
            setText(editorText)
            setTextColor(CosmicTheme.INK_DARK)
            setHintTextColor(CosmicTheme.INK_MUTED)
            hint = "Write your system prompt or task instructions…"
            textSize = 12.5f
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP
            background = null
            setPadding(dp(act, 8), dp(act, 6), dp(act, 8), dp(act, 6))
        }

        headRow.addView(smallOutlineBtn(act, "doc", "Templates") {
            val arr = prompts.map { "${it.title}  [${it.category}]" }.toTypedArray()
            AlertDialog.Builder(act).setTitle("Prompt Templates").setItems(arr) { _, i ->
                editorText = prompts[i].body
                Store.put("ps_editor_draft", editorText)
                editorEt.setText(editorText)
            }.setNegativeButton("Close", null).show()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) })

        headRow.addView(smallOutlineBtn(act, "wand", "AI Enhance") {
            val raw = editorEt.text.toString().trim()
            if (raw.isEmpty() || promptBusy) return@smallOutlineBtn
            promptBusy = true
            Toast.makeText(act, "Enhancing prompt with AI…", Toast.LENGTH_SHORT).show()
            Thread {
                val improved = Llm.ask(
                    "You are an expert prompt engineer. Rewrite and enhance the user's prompt to be clearer, more effective, and structured. Return ONLY the improved prompt text.",
                    listOf("user" to raw),
                    500
                )
                hd.post {
                    promptBusy = false
                    if (!improved.isNullOrBlank()) {
                        editorText = improved.trim()
                        Store.put("ps_editor_draft", editorText)
                        editorEt.setText(editorText)
                        Toast.makeText(act, "Prompt enhanced!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(act, Llm.lastError.ifBlank { "AI Enhance failed" }, Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 6) })

        headRow.addView(smallOutlineBtn(act, "trash", "Clear") {
            editorText = ""
            Store.put("ps_editor_draft", "")
            editorEt.setText("")
        })
        col.addView(headRow)

        // Prompt Editor Card
        val editorCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8))
            elevation = dp(act, 2).toFloat()
        }
        val edHead = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        edHead.addView(IconView(act, "pen", 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(dp(act, 15), dp(act, 15)).apply { marginEnd = dp(act, 6) })
        edHead.addView(tv(act, "Prompt Editor", 13f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        edHead.addView(CosmicDeviceUi.badgePill(act, "System Prompt", 0xFFEEF5FF.toInt(), 0xFFC5DAF8.toInt(), CosmicTheme.INK_MUTED))
        editorCard.addView(edHead)

        editorCard.addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.pillChip(act, 0xFFF8FBFF.toInt(), 0xFFD4E4FB.toInt(), 10)
            setPadding(dp(act, 4), dp(act, 2), dp(act, 4), dp(act, 2))
            addView(editorEt, LinearLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 6); bottomMargin = dp(act, 6) })

        val countTv = tv(act, "${editorText.length} / 2000", 10f, CosmicTheme.INK_MUTED)
        editorEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {
                val t = s?.toString().orEmpty()
                editorText = t
                Store.put("ps_editor_draft", t)
                countTv.text = "${t.length} / 2000"
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        val edFoot = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        edFoot.addView(countTv, LinearLayout.LayoutParams(0, -2, 1f))
        edFoot.addView(FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            isClickable = true
            isFocusable = true
            contentDescription = "Dictate prompt"
            addView(IconView(act, "mic", 0xFF5C7099.toInt()), FrameLayout.LayoutParams(dp(act, 16), dp(act, 16), Gravity.CENTER))
            setOnClickListener {
                WakeWordEngine.listenOnceOffline(act, { spoken ->
                    editorEt.setText((editorEt.text.toString() + " " + spoken).trim())
                }, { err -> Toast.makeText(act, err, Toast.LENGTH_SHORT).show() })
            }
        })
        edFoot.addView(FrameLayout(act).apply {
            minimumWidth = dp(act, 48)
            minimumHeight = dp(act, 48)
            isClickable = true
            isFocusable = true
            contentDescription = "Copy prompt"
            addView(IconView(act, "copy", 0xFF5C7099.toInt()), FrameLayout.LayoutParams(dp(act, 16), dp(act, 16), Gravity.CENTER))
            setOnClickListener {
                (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("prompt_studio", editorEt.text.toString()))
                Toast.makeText(act, "Prompt copied", Toast.LENGTH_SHORT).show()
            }
        })
        edFoot.addView(smallOutlineBtn(act, null, "Role: $editorRole ▾") {
            val roles = arrayOf("Assistant", "Coder", "Researcher", "Creator")
            AlertDialog.Builder(act).setTitle("Prompt Role").setItems(roles) { _, i ->
                editorRole = roles[i]
                onRefresh()
            }.show()
        })
        editorCard.addView(edFoot)
        col.addView(editorCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Bottom Split: Saved Prompts | Plugins
        val split = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }

        val savedCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8))
            elevation = dp(act, 2).toFloat()
        }
        val savHead = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 4))
        }
        savHead.addView(tv(act, "Saved Prompts", 12.5f, CosmicTheme.INK_DARK, true))
        savHead.addView(tv(act, "  ${prompts.size} saved", 10f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(0, -2, 1f))
        savHead.addView(tv(act, "View All ›", 10.5f, 0xFF1A6BFF.toInt(), true).apply {
            minimumHeight = dp(act, 48)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val arr = prompts.map { "${it.title} [${it.category}]" }.toTypedArray()
                AlertDialog.Builder(act).setTitle("All Saved Prompts").setItems(arr) { _, i ->
                    editorText = prompts[i].body
                    editorEt.setText(editorText)
                }.setNegativeButton("Close", null).show()
            }
        })
        savedCard.addView(savHead)

        val tileColors = listOf(0xFF288CFF.toInt(), 0xFF7B5CFF.toInt(), 0xFF18B58A.toInt(), 0xFFFF9630.toInt())
        for ((idx, pr) in prompts.take(4).withIndex()) {
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.pillChip(act, if (idx == 0) 0xFFEEF5FF.toInt() else Color.WHITE, if (idx == 0) 0xFF9AC5FF.toInt() else 0xFFE4ECF8.toInt(), 10)
                setPadding(dp(act, 7), dp(act, 6), dp(act, 6), dp(act, 6))
                isClickable = true
                isFocusable = true
                cosmicPress()
                setOnClickListener {
                    editorText = pr.body
                    Store.put("ps_editor_draft", editorText)
                    editorEt.setText(editorText)
                }
            }
            row.addView(CosmicDeviceUi.iconTile(act, if (idx % 2 == 0) "chat" else "code", tileColors[idx % tileColors.size], Color.WHITE, 28), LinearLayout.LayoutParams(dp(act, 28), dp(act, 28)).apply { marginEnd = dp(act, 7) })
            row.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv(act, pr.title, 11.5f, CosmicTheme.INK_DARK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                addView(tv(act, "${pr.category} • ${if (pr.builtIn) "Built-in" else "Custom"}", 9f, CosmicTheme.INK_MUTED))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (!pr.builtIn) {
                row.addView(FrameLayout(act).apply {
                    minimumWidth = dp(act, 48)
                    minimumHeight = dp(act, 48)
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Delete ${pr.title}"
                    addView(IconView(act, "trash", 0xFFD94A5A.toInt()), FrameLayout.LayoutParams(dp(act, 14), dp(act, 14), Gravity.CENTER))
                    setOnClickListener {
                        ProStudioStore.deletePrompt(pr.id)
                        onRefresh()
                    }
                })
            }
            savedCard.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 5) })
        }
        split.addView(savedCard, LinearLayout.LayoutParams(0, -2, 0.45f).apply { marginEnd = dp(act, 8) })

        // Right: Plugins grid
        val pluginsCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(act, 14, 0xFFD5E4FB.toInt(), 0xFAFFFFFF.toInt())
            setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8))
            elevation = dp(act, 2).toFloat()
        }
        val plHead = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        plHead.addView(tv(act, "Plugins", 12.5f, CosmicTheme.INK_DARK, true))
        plHead.addView(CosmicDeviceUi.badgePill(act, "$activePlugins active", 0xFFEAF3FF.toInt(), 0xFFC0D9FA.toInt(), 0xFF1A6BFF.toInt()), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(act, 6) })
        plHead.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
        pluginsCard.addView(plHead)

        for (r in 0 until (plugins.size + 1) / 2) {
            val prRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0..1) {
                val pIdx = r * 2 + c
                if (pIdx >= plugins.size) {
                    prRow.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
                } else {
                    val pl = plugins[pIdx]
                    val tile = LinearLayout(act).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = CosmicTheme.pillChip(act, 0xFFF7FAFF.toInt(), 0xFFD5E4FA.toInt(), 11)
                        setPadding(dp(act, 7), dp(act, 5), dp(act, 4), dp(act, 5))
                    }
                    tile.addView(LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(tv(act, pl.name, 10.5f, CosmicTheme.INK_DARK, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        addView(tv(act, pl.desc, 8.5f, CosmicTheme.INK_MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    tile.addView(CosmicDeviceUi.toggleSwitch(act, on = pl.enabled) { next ->
                        ProStudioStore.setPluginEnabled(pl.id, next)
                        onRefresh()
                    })
                    prRow.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (c == 0) marginEnd = dp(act, 6)
                    })
                }
            }
            pluginsCard.addView(prRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 6) })
        }
        split.addView(pluginsCard, LinearLayout.LayoutParams(0, -2, 0.55f))
        col.addView(split, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(act, 8) })

        // Bottom Footer: Save & Run
        val footer = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        footer.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(View(act).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF22C55E.toInt()) } }, LinearLayout.LayoutParams(dp(act, 7), dp(act, 7)).apply { marginEnd = dp(act, 5) })
            addView(tv(act, "All changes saved", 10.5f, CosmicTheme.INK_MUTED))
        }, LinearLayout.LayoutParams(0, -2, 1f))

        footer.addView(CosmicDeviceUi.softOutlineButton(act, "doc", "Save") {
            val body = editorEt.text.toString().trim()
            if (body.isEmpty()) { Toast.makeText(act, "Prompt is empty", Toast.LENGTH_SHORT).show(); return@softOutlineButton }
            val nameIn = EditText(act).apply { hint = "Prompt Title (e.g. YouTube Hook)" }
            AlertDialog.Builder(act).setTitle("Save Prompt to Library").setView(nameIn)
                .setPositiveButton("Save") { _, _ ->
                    val ttl = nameIn.text.toString().trim().ifBlank { "Custom Prompt" }
                    ProStudioStore.addPrompt(ttl, editorRole, body)
                    Toast.makeText(act, "Saved '$ttl'", Toast.LENGTH_SHORT).show()
                    onRefresh()
                }.setNegativeButton("Cancel", null).show()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(act, 8) })

        footer.addView(CosmicDeviceUi.primaryBlueButton(act, "play", "Run", testTag = "prompt_studio_run_btn") {
            val q = editorEt.text.toString().trim()
            if (q.isEmpty() || promptBusy) return@primaryBlueButton
            promptBusy = true
            Toast.makeText(act, "Running prompt with ${Llm.activeEngineSummary()}…", Toast.LENGTH_SHORT).show()
            Thread {
                val sys = "You are acting as: $editorRole.\n${ProStudioStore.activePluginsPrompt()}".trim()
                val ans = Llm.ask(sys, listOf("user" to q), 1000)
                    ?: "Error: ${Llm.lastError.ifBlank { "AI could not respond" }}"
                ActivityLog.result("prompt_studio:$editorRole", ans)
                hd.post {
                    promptBusy = false
                    AlertDialog.Builder(act)
                        .setTitle("Prompt Studio Output")
                        .setMessage(ans)
                        .setPositiveButton("Send to Chat") { _, _ -> onSendToChat(q) }
                        .setNeutralButton("Copy") { _, _ ->
                            (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                .setPrimaryClip(ClipData.newPlainText("prompt_out", ans))
                            Toast.makeText(act, "Copied!", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Close", null)
                        .show()
                }
            }.start()
        })
        col.addView(footer)

        scroll.addView(col)
        return scroll
    }
}
