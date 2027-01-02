package com.sara.assistant

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.sara.assistant.CosmicTheme.cosmicPress
import com.sara.assistant.CosmicWorkspaceCenter.blueVerifiedCircle
import com.sara.assistant.CosmicWorkspaceCenter.breadcrumb
import com.sara.assistant.CosmicWorkspaceCenter.tv
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cosmic Frost-White Workspace Tools:
 * 5. Code Studio (Website Coding + live localhost browser preview)
 * 6. Terminal Termux (Interactive Termux bridge + quick commands + live output log)
 * 7. Photos OCR (Gallery strip, HUD scanner preview, Gemini Vision OCR & photo Q&A)
 */
object CosmicWorkspaceTools {

    private fun dp(ctx: Context, v: Int) = CosmicTheme.dp(ctx, v)

    // ─── Code Studio Persistent State ───────────────────────────────────────────
    @Volatile var studioProject: String = ""
    @Volatile var studioFile: String = "index.html"
    @Volatile var studioDraft: String = ""
    @Volatile var studioLoadedKey: String = ""

    // ─── Photos OCR Gallery State ───────────────────────────────────────────────
    @Volatile var activeOcrPhotoPath: String = ""
    @Volatile var ocrScanning: Boolean = false
    @Volatile var ocrLastText: String = "Import a photo or tap a thumbnail above, then press Scan Photo or ask AIRA a question."

    fun ocrGalleryDir(ctx: Context): File = File(ctx.filesDir, "ocr_gallery").also { it.mkdirs() }

    fun savePhotoToOcrGallery(ctx: Context, bmp: Bitmap): File {
        val dir = ocrGalleryDir(ctx)
        val outFile = File(dir, "photo_${System.currentTimeMillis()}.jpg")
        val maxDim = 1280f
        val sc = minOf(1f, maxDim / maxOf(bmp.width, bmp.height).coerceAtLeast(1))
        val scaled = if (sc < 1f) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * sc).toInt().coerceAtLeast(1), (bmp.height * sc).toInt().coerceAtLeast(1), true)
        } else bmp
        outFile.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        val all = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
        for (old in all.drop(12)) old.delete()
        activeOcrPhotoPath = outFile.absolutePath
        return outFile
    }

    private fun listOcrGalleryPhotos(ctx: Context): List<File> {
        val own = ocrGalleryDir(ctx).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
        if (own.isNotEmpty()) return own
        // Also surface any image already stored in Docs so user sees real app photos immediately
        val docImgs = Docs.list(ctx).filter { it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }
        return docImgs
    }

    private fun ensureStarterSite(ctx: Context): String {
        val existing = Sites.list(ctx)
        if (existing.isNotEmpty()) return existing.first().name
        val name = "my-site"
        Sites.writeFile(
            ctx, name, "index.html",
            """<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>My Site — Built with AIRA</title>
  <link rel="stylesheet" href="style.css">
</head>
<body>
  <header class="nav">
    <div class="brand">MySite</div>
    <nav><a href="#features">Features</a><a href="#about">About</a></nav>
    <button onclick="greet()">Get Started</button>
  </header>
  <main class="hero">
    <span class="pill">Built with AIRA</span>
    <h1>Welcome to My Site</h1>
    <p>Fast, responsive cosmic website powered by ULTRON Code Studio.</p>
    <div class="cards" id="features">
      <div class="card"><h3>Fast</h3><p>Served locally from ULTRON.</p></div>
      <div class="card"><h3>Responsive</h3><p>Clean mobile &amp; desktop layout.</p></div>
      <div class="card"><h3>Live Edit</h3><p>Edit code &amp; tap Run Preview.</p></div>
    </div>
  </main>
  <script src="app.js"></script>
</body>
</html>"""
        )
        Sites.writeFile(
            ctx, name, "style.css",
            """body{margin:0;font-family:system-ui,sans-serif;background:linear-gradient(135deg,#f4f8ff,#e6f0ff);color:#0c1c44}
.nav{display:flex;justify-content:space-between;align-items:center;padding:14px 20px;background:#fff;box-shadow:0 2px 10px rgba(26,107,255,.08)}
.brand{font-weight:800;color:#1a6bff;font-size:18px}
.nav a{margin:0 10px;text-decoration:none;color:#334e80;font-size:14px}
button{background:#1a6bff;color:#fff;border:none;border-radius:10px;padding:8px 14px;font-weight:700}
.hero{padding:28px 20px;text-align:center}
.pill{background:#e4efff;color:#1a6bff;padding:4px 12px;border-radius:99px;font-size:12px;font-weight:700}
h1{font-size:32px;margin:12px 0 8px}
.cards{display:grid;grid-template-columns:repeat(auto-fit,minmax(140px,1fr));gap:12px;margin-top:22px}
.card{background:#fff;padding:14px;border-radius:14px;border:1px solid #d6e4fa}"""
        )
        Sites.writeFile(
            ctx, name, "app.js",
            """function greet() {
  alert('Welcome! Live from ULTRON Code Studio.');
}"""
        )
        return name
    }

    // ─── 5. CODE STUDIO SCREEN (Code_Studio_preview_in_browser) ────────────────

    fun buildCodeStudio(
        ctx: Context,
        onBack: () -> Unit,
        onRunPreview: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val projects = Sites.list(ctx).map { it.name }.ifEmpty { listOf(ensureStarterSite(ctx)) }
        if (studioProject.isBlank() || studioProject !in projects) {
            studioProject = projects.first()
        }
        val files = Sites.tree(ctx, studioProject).map { it.first }
        if (studioFile.isBlank() || studioFile !in files) {
            studioFile = files.firstOrNull() ?: "index.html"
        }
        val loadKey = "$studioProject/$studioFile"
        if (studioLoadedKey != loadKey) {
            studioDraft = Sites.readFile(ctx, studioProject, studioFile).orEmpty()
            studioLoadedKey = loadKey
        }

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 4))
        }

        // Top Breadcrumb + Right pills (Project picker, Preview, AI Build)
        val topRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(breadcrumb(ctx, "Workspace", "Website Coding", onBack), LinearLayout.LayoutParams(0, -2, 1f))

        fun topChip(ic: String, lbl: String, onClick: () -> Unit): View = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 11, 0xFFD0E0FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
            contentDescription = lbl
            setOnClickListener { onClick() }
            addView(IconView(ctx, ic, CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12)).apply { marginEnd = dp(ctx, 4) })
            addView(tv(ctx, lbl, 9f, CosmicTheme.INK_DARK, true))
        }.cosmicPress()

        topRow.addView(topChip("folder", studioProject.take(12)) {
            val all = Sites.list(ctx).map { it.name }.toMutableList()
            all.add("+ New AI Website (AIRA)")
            AlertDialog.Builder(ctx).setTitle("Switch Project")
                .setItems(all.toTypedArray()) { _, idx ->
                    if (idx == all.lastIndex) {
                        val et = EditText(ctx).apply { hint = "Describe website to build with AIRA..." }
                        AlertDialog.Builder(ctx).setTitle("New AI Website").setView(et)
                            .setPositiveButton("Build") { _, _ ->
                                val g = et.text.toString().trim()
                                if (g.isNotEmpty()) {
                                    Toast.makeText(ctx, Coder.start(ctx.applicationContext, g, "", "static", "build"), Toast.LENGTH_LONG).show()
                                    onRefresh()
                                }
                            }.setNegativeButton("Cancel", null).show()
                    } else {
                        studioProject = all[idx]
                        studioLoadedKey = ""
                        onRefresh()
                    }
                }.show()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 4) })

        topRow.addView(topChip("eye", "Preview") {
            Sites.writeFile(ctx, studioProject, studioFile, studioDraft)
            onRunPreview(studioProject)
        })
        root.addView(topRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 2) })

        // Header
        val headRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val hLeft = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val hTitle = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hTitle.addView(tv(ctx, "Code Studio", 21f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 7) })
        hTitle.addView(blueVerifiedCircle(ctx), LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)))
        hLeft.addView(hTitle)
        hLeft.addView(tv(ctx, "Build websites with AIRA • $studioProject", 10.5f, CosmicTheme.INK_MUTED))
        headRow.addView(hLeft, LinearLayout.LayoutParams(0, -2, 1f))
        if (Coder.running && Coder.current != null) {
            headRow.addView(tv(ctx, "Building ${Coder.current?.name ?: ""}...", 9.5f, CosmicTheme.ROYAL_BLUE, true).apply {
                background = CosmicTheme.whiteCard(ctx, 10, 0xFFB8D4FF.toInt(), 0xFFEAF2FF.toInt())
                setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
            })
        }
        root.addView(headRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        // Middle IDE Split: Left Files Explorer + Right Dark Code Editor
        val ideRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

        // Left Explorer Column
        val leftCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val filesCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13, 0xFFD5E4FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 7), dp(ctx, 7), dp(ctx, 7), dp(ctx, 7))
        }
        val fHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fHead.addView(IconView(ctx, "folder", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12)).apply { marginEnd = dp(ctx, 4) })
        fHead.addView(tv(ctx, "Files", 10.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        fHead.addView(TextView(ctx).apply {
            text = "+"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.ROYAL_BLUE)
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 6), 0, dp(ctx, 4), 0)
            setOnClickListener {
                val et = EditText(ctx).apply { hint = "e.g. about.html or script.js" }
                AlertDialog.Builder(ctx).setTitle("New File in $studioProject").setView(et)
                    .setPositiveButton("Create") { _, _ ->
                        val fname = et.text.toString().trim().replace("..", "").trimStart('/')
                        if (fname.isNotEmpty()) {
                            Sites.writeFile(ctx, studioProject, fname, "<!-- $fname -->\n")
                            studioFile = fname
                            studioLoadedKey = ""
                            onRefresh()
                        }
                    }.setNegativeButton("Cancel", null).show()
            }
        })
        filesCard.addView(fHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 5) })

        val fileScroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val fileCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        for (f in files) {
            val active = f == studioFile
            val extTag = f.substringAfterLast('.', "").uppercase().take(4).ifBlank { "TXT" }
            val tagCol = when (extTag) {
                "HTML", "HTM" -> 0xFFE65100.toInt()
                "CSS" -> 0xFF1565C0.toInt()
                "JS" -> 0xFFF9A825.toInt()
                "PY" -> 0xFF2E7D32.toInt()
                else -> CosmicTheme.ROYAL_BLUE
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(
                    ctx, 8,
                    if (active) CosmicTheme.ROYAL_BLUE else 0xFFE7EFFC.toInt(),
                    if (active) 0xFFEAF2FF.toInt() else Color.WHITE
                )
                setPadding(dp(ctx, 6), dp(ctx, 5), dp(ctx, 6), dp(ctx, 5))
                setOnClickListener {
                    Sites.writeFile(ctx, studioProject, studioFile, studioDraft)
                    studioFile = f
                    studioLoadedKey = ""
                    onRefresh()
                }
            }
            row.addView(tv(ctx, extTag.take(2), 7.5f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                background = CosmicTheme.pillChip(ctx, tagCol, tagCol, 4)
                setPadding(dp(ctx, 4), dp(ctx, 1), dp(ctx, 4), dp(ctx, 1))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
            row.addView(tv(ctx, f.substringAfterLast('/'), 9.5f, CosmicTheme.INK_DARK, active).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }, LinearLayout.LayoutParams(0, -2, 1f))
            fileCol.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })
        }
        fileScroll.addView(fileCol, -1, -2)
        filesCard.addView(fileScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        leftCol.addView(filesCard, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(ctx, 6) })

        // Mini AIRA Prompt Box
        val airaBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 12, 0xFFD0E2FF.toInt(), 0xFFF2F7FF.toInt())
            setPadding(dp(ctx, 7), dp(ctx, 6), dp(ctx, 7), dp(ctx, 6))
            setOnClickListener {
                val et = EditText(ctx).apply { hint = "Describe changes for $studioProject..." }
                AlertDialog.Builder(ctx).setTitle("AIRA Code Assistant").setView(et)
                    .setPositiveButton("Improve") { _, _ ->
                        val req = et.text.toString().trim()
                        if (req.isNotEmpty()) {
                            Sites.writeFile(ctx, studioProject, studioFile, studioDraft)
                            Toast.makeText(ctx, Coder.start(ctx.applicationContext, req, studioProject, "static", "improve"), Toast.LENGTH_LONG).show()
                            onRefresh()
                        }
                    }.setNegativeButton("Cancel", null).show()
            }
        }.cosmicPress()
        airaBox.addView(IconView(ctx, "sparkle", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply { marginEnd = dp(ctx, 5) })
        airaBox.addView(tv(ctx, "AIRA can generate & edit code.", 8.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        leftCol.addView(airaBox, LinearLayout.LayoutParams(-1, -2))
        ideRow.addView(leftCol, LinearLayout.LayoutParams(0, -1, 0.30f).apply { marginEnd = dp(ctx, 6) })

        // Right Dark Code Editor Window
        val editorWin = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF0A1633.toInt(), 0xFF0F2047.toInt())
            ).apply {
                cornerRadius = dp(ctx, 14).toFloat()
                setStroke(dp(ctx, 1), 0xFF2855A8.toInt())
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }

        // Editor Tabs Bar
        val edBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF081129.toInt())
            setPadding(dp(ctx, 9), dp(ctx, 6), dp(ctx, 9), dp(ctx, 6))
        }
        for (dotCol in listOf(0xFFFF5F56.toInt(), 0xFFFFBD2E.toInt(), 0xFF27C93F.toInt())) {
            edBar.addView(View(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotCol) }
            }, LinearLayout.LayoutParams(dp(ctx, 7), dp(ctx, 7)).apply { marginEnd = dp(ctx, 4) })
        }
        edBar.addView(View(ctx), LinearLayout.LayoutParams(dp(ctx, 6), 1))
        for (tabFile in files.take(3)) {
            val active = tabFile == studioFile
            edBar.addView(TextView(ctx).apply {
                text = tabFile.substringAfterLast('/')
                textSize = 9f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (active) Color.WHITE else 0xFF8CA6D9.toInt())
                background = if (active) CosmicTheme.pillChip(ctx, 0xFF1A346E.toInt(), 0xFF4288FF.toInt(), 7) else null
                setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 8), dp(ctx, 2))
                setOnClickListener {
                    Sites.writeFile(ctx, studioProject, studioFile, studioDraft)
                    studioFile = tabFile
                    studioLoadedKey = ""
                    onRefresh()
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 4) })
        }
        editorWin.addView(edBar)

        // Code Scroll + Line Numbers + Editable Code
        val codeScroll = ScrollView(ctx).apply { isFillViewport = true }
        val codeRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6)) }
        val lineNumsTv = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10f
            setTextColor(0xFF5D78AD.toInt())
            gravity = Gravity.END
            setPadding(dp(ctx, 2), 0, dp(ctx, 8), 0)
        }
        val statusFootTv = tv(ctx, "", 8.5f, 0xFF8CA6D9.toInt(), true)

        fun updateLineInfo(src: String) {
            val count = src.count { it == '\n' } + 1
            lineNumsTv.text = (1..count).joinToString("\n")
            val ext = studioFile.substringAfterLast('.', "txt").uppercase()
            statusFootTv.text = "Lines: $count  •  $ext  •  UTF-8  •  Localhost:${Sites.port}"
        }

        val codeEt = EditText(ctx).apply {
            setText(studioDraft)
            typeface = Typeface.MONOSPACE
            textSize = 10f
            setTextColor(0xFFE6F1FF.toInt())
            setHintTextColor(0xFF6078A8.toInt())
            background = null
            gravity = Gravity.TOP or Gravity.START
            setHorizontallyScrolling(true)
            setPadding(0, 0, dp(ctx, 6), 0)
        }
        updateLineInfo(studioDraft)
        codeEt.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                studioDraft = s?.toString().orEmpty()
                updateLineInfo(studioDraft)
            }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        codeRow.addView(lineNumsTv, LinearLayout.LayoutParams(-2, -1))
        val hCodeScroll = HorizontalScrollView(ctx).apply { isFillViewport = true }
        hCodeScroll.addView(codeEt, LinearLayout.LayoutParams(-1, -1))
        codeRow.addView(hCodeScroll, LinearLayout.LayoutParams(0, -1, 1f))
        codeScroll.addView(codeRow, -1, -1)
        editorWin.addView(codeScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Editor bottom status bar
        val edFoot = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF081129.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
        }
        edFoot.addView(statusFootTv, LinearLayout.LayoutParams(0, -2, 1f))
        edFoot.addView(tv(ctx, "✓ Saved Ready", 8.5f, CosmicTheme.GREEN_LIVE, true))
        editorWin.addView(edFoot)

        ideRow.addView(editorWin, LinearLayout.LayoutParams(0, -1, 0.70f))
        root.addView(ideRow, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(ctx, 6) })

        // Bottom Primary Buttons Row: Run Preview | Copy Code | Save Zip
        val botRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val runPrevBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 36)
            background = CosmicTheme.blueButton(ctx, 14)
            setPadding(dp(ctx, 14), dp(ctx, 6), dp(ctx, 14), dp(ctx, 6))
            setOnClickListener {
                Sites.writeFile(ctx, studioProject, studioFile, studioDraft)
                onRunPreview(studioProject)
            }
        }.cosmicPress()
        runPrevBtn.addView(IconView(ctx, "play", Color.WHITE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 6) })
        runPrevBtn.addView(tv(ctx, "Run Preview", 11f, Color.WHITE, true))
        botRow.addView(runPrevBtn, LinearLayout.LayoutParams(0, -2, 1.25f).apply { marginEnd = dp(ctx, 6) })

        val copyBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 36)
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD0E0FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
            setOnClickListener {
                OcrTools.writeClipboard(ctx, studioDraft)
                Toast.makeText(ctx, "Code copied", Toast.LENGTH_SHORT).show()
            }
        }.cosmicPress()
        copyBtn.addView(IconView(ctx, "copy", CosmicTheme.INK_DARK), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
        copyBtn.addView(tv(ctx, "Copy Code", 10.5f, CosmicTheme.INK_DARK, true))
        botRow.addView(copyBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })

        val saveBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 36)
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD0E0FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
            setOnClickListener {
                Sites.writeFile(ctx, studioProject, studioFile, studioDraft)
                Thread {
                    val zip = Sites.savePublicZip(ctx.applicationContext, studioProject, Sites.zipProject(ctx.applicationContext, studioProject))
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(ctx, if (zip.isNotEmpty()) "Saved + Zip: $zip" else "Saved $studioFile", Toast.LENGTH_SHORT).show()
                    }
                }.start()
            }
        }.cosmicPress()
        saveBtn.addView(IconView(ctx, "upload", CosmicTheme.INK_DARK), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
        saveBtn.addView(tv(ctx, "Save", 10.5f, CosmicTheme.INK_DARK, true))
        botRow.addView(saveBtn, LinearLayout.LayoutParams(0, -2, 0.85f))

        root.addView(botRow)
        return root
    }

    // ─── 6. TERMINAL TERMUX SCREEN (Terminal_screen) ───────────────────────────

    fun buildTerminal(
        ctx: Context,
        onBack: () -> Unit,
        onRequestPermission: () -> Unit,
        onOpenTermuxApp: () -> Unit,
        onRefresh: () -> Unit
    ): View {
        val installed = Termux.installed(ctx)
        val permitted = Termux.permitted(ctx)
        val ready = installed && permitted

        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 8))
        }

        // Breadcrumb
        col.addView(breadcrumb(ctx, "Workspace", "Terminal", onBack), LinearLayout.LayoutParams(-1, -2))

        // Header + Connected Status Pill
        val headRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val hLeft = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val hTitle = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hTitle.addView(tv(ctx, "Terminal", 22f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 7) })
        hTitle.addView(blueVerifiedCircle(ctx), LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)))
        hLeft.addView(hTitle)
        val subRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        subRow.addView(IconView(ctx, "terminal", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
        subRow.addView(tv(ctx, "Termux bridge", 11f, CosmicTheme.INK_MUTED))
        hLeft.addView(subRow)
        headRow.addView(hLeft, LinearLayout.LayoutParams(0, -2, 1f))

        val statusCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(
                ctx, 13,
                if (ready) 0xFFB5ECD0.toInt() else 0xFFFFD180.toInt(),
                if (ready) 0xFFECFDF4.toInt() else 0xFFFFF8EB.toInt()
            )
            setPadding(dp(ctx, 9), dp(ctx, 5), dp(ctx, 9), dp(ctx, 5))
            setOnClickListener {
                val opts = arrayOf(
                    if (permitted) "Permission: Allowed ✓" else "Step 1: Grant Termux Permission",
                    "Step 2: Copy allow-external-apps Setup Command",
                    "Open Termux App"
                )
                AlertDialog.Builder(ctx).setTitle("Termux Bridge Setup")
                    .setItems(opts) { _, which ->
                        when (which) {
                            0 -> onRequestPermission()
                            1 -> {
                                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                    .setPrimaryClip(ClipData.newPlainText("ultron", Termux.SETUP_CMD))
                                Toast.makeText(ctx, "Setup command copied — Termux mein paste karke Enter dabao", Toast.LENGTH_LONG).show()
                            }
                            2 -> onOpenTermuxApp()
                        }
                    }.show()
            }
        }.cosmicPress()
        statusCard.addView(View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (ready) CosmicTheme.GREEN_LIVE else 0xFFFF9800.toInt())
            }
        }, LinearLayout.LayoutParams(dp(ctx, 8), dp(ctx, 8)).apply { marginEnd = dp(ctx, 6) })
        val stTxt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        stTxt.addView(tv(ctx, if (ready) "Connected" else if (!installed) "Install Termux" else "Tap Setup", 10f, if (ready) 0xFF157A43.toInt() else 0xFFB45309.toInt(), true))
        stTxt.addView(tv(ctx, "Termux on ULTRON Server", 8f, CosmicTheme.INK_MUTED))
        statusCard.addView(stTxt)
        headRow.addView(statusCard)
        col.addView(headRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Pending command approval alert (if any)
        val pending = synchronized(Termux.pending) { ArrayList(Termux.pending.values) }
        for (p in pending.take(2)) {
            val pendRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = CosmicTheme.whiteCard(ctx, 11, 0xFFFFC107.toInt(), 0xFFFFF9E6.toInt())
                setPadding(dp(ctx, 9), dp(ctx, 6), dp(ctx, 9), dp(ctx, 6))
            }
            pendRow.addView(tv(ctx, "Allow '${p.cmd.take(36)}'?", 10f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
            pendRow.addView(tv(ctx, "Allow", 9.5f, Color.WHITE, true).apply {
                background = CosmicTheme.blueButton(ctx, 8)
                setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4))
                setOnClickListener { Termux.approve(ctx.applicationContext, p.id, true); onRefresh() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
            pendRow.addView(tv(ctx, "Deny", 9.5f, CosmicTheme.RED_WARN, true).apply {
                setPadding(dp(ctx, 6), dp(ctx, 4), dp(ctx, 6), dp(ctx, 4))
                setOnClickListener { Termux.approve(ctx.applicationContext, p.id, false); onRefresh() }
            })
            col.addView(pendRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })
        }

        // Dark Navy Cosmic Terminal Console Window
        val termWin = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF040B1D.toInt(), 0xFF081B44.toInt())
            ).apply {
                cornerRadius = dp(ctx, 14).toFloat()
                setStroke(dp(ctx, 1), 0xFF3378E8.toInt())
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        val tHead = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF061026.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
        }
        for (dotCol in listOf(0xFFFF5F56.toInt(), 0xFFFFBD2E.toInt(), 0xFF27C93F.toInt())) {
            tHead.addView(View(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotCol) }
            }, LinearLayout.LayoutParams(dp(ctx, 7), dp(ctx, 7)).apply { marginEnd = dp(ctx, 4) })
        }
        tHead.addView(tv(ctx, "  termux — bridge@aira: ~", 9.5f, 0xFF9AC2FF.toInt(), true), LinearLayout.LayoutParams(0, -2, 1f))
        tHead.addView(tv(ctx, "Copy", 8.5f, 0xFF8FB8FF.toInt(), true).apply {
            setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2))
            setOnClickListener {
                val txt = synchronized(Termux.log) { Termux.log.joinToString("\n\n") { "$ ${it.cmd}\n${it.out}" } }
                OcrTools.writeClipboard(ctx, txt)
                Toast.makeText(ctx, "Terminal output copied", Toast.LENGTH_SHORT).show()
            }
        })
        tHead.addView(tv(ctx, "Open App", 8.5f, CosmicTheme.CYAN_GLOW, true).apply {
            setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 2), dp(ctx, 2))
            setOnClickListener { onOpenTermuxApp() }
        })
        termWin.addView(tHead)

        val consoleTv = TextView(ctx).apply {
            typeface = Typeface.MONOSPACE
            textSize = 9.5f
            setTextColor(0xFF4ADE80.toInt())
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 10))
        }
        val termScroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        termScroll.addView(consoleTv, -1, -2)
        termWin.addView(termScroll, LinearLayout.LayoutParams(-1, dp(ctx, 145)))
        col.addView(termWin, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Command Input Row + Quick Commands
        val cmdRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val cmdWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 12, 0xFFCFE0FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 8), dp(ctx, 2))
        }
        cmdWrap.addView(tv(ctx, "~ $", 10f, Color.WHITE, true).apply {
            background = CosmicTheme.pillChip(ctx, 0xFF0A1D48.toInt(), 0xFF2855A8.toInt(), 7)
            setPadding(dp(ctx, 7), dp(ctx, 3), dp(ctx, 7), dp(ctx, 3))
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 6) })
        val cmdEt = EditText(ctx).apply {
            hint = "Enter command... e.g. ls -la"
            textSize = 10.5f
            setTextColor(CosmicTheme.INK_DARK)
            setHintTextColor(CosmicTheme.INK_MUTED)
            background = null
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        cmdWrap.addView(cmdEt, LinearLayout.LayoutParams(0, -2, 1f))
        cmdRow.addView(cmdWrap, LinearLayout.LayoutParams(0, dp(ctx, 34), 1f).apply { marginEnd = dp(ctx, 6) })

        val outListCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val lastRunTv = tv(ctx, "Last run: just now", 8.5f, CosmicTheme.INK_MUTED)

        fun renderLogs() {
            val lg = synchronized(Termux.log) { ArrayList(Termux.log) }
            val sb = StringBuilder()
            sb.append("~ $ termux-bridge --status\n")
            sb.append("Termux App: ${if (installed) "Installed" else "Not installed"} | Permission: ${if (permitted) "Allowed" else "Needed"}\n")
            if (lg.isEmpty()) {
                sb.append("Bridge: ULTRON Server • Ready\nType a command below or tap a Quick Command.\n~ $ _")
            } else {
                for (entry in lg.take(4).reversed()) {
                    sb.append("\n~ $ ").append(entry.cmd).append('\n')
                    sb.append(entry.out.take(420)).append('\n')
                }
                sb.append("~ $ _")
            }
            consoleTv.text = sb.toString()
            termScroll.post { termScroll.fullScroll(View.FOCUS_DOWN) }

            outListCol.removeAllViews()
            if (lg.isEmpty()) {
                outListCol.addView(tv(ctx, "No commands executed yet.", 9.5f, CosmicTheme.INK_MUTED))
            } else {
                val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                lastRunTv.text = "Last run: ${fmt.format(Date(lg.first().time))}"
                for (l in lg.take(5)) {
                    val bad = l.out.startsWith("Termux") || l.out.startsWith("Natija") || l.out.contains("error", true)
                    val item = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(ctx, 2), 0, dp(ctx, 2))
                        setOnClickListener {
                            AlertDialog.Builder(ctx).setTitle("$ ${l.cmd}").setMessage(l.out).setPositiveButton("OK", null).show()
                        }
                    }
                    item.addView(tv(ctx, fmt.format(Date(l.time)), 8.5f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 8) })
                    item.addView(tv(ctx, if (bad) "!" else "✓", 9.5f, if (bad) CosmicTheme.RED_WARN else 0xFF158A48.toInt(), true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 6) })
                    item.addView(tv(ctx, "${l.cmd} → ${l.out.replace('\n', ' ').take(64)}", 9f, CosmicTheme.INK_DARK).apply {
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    outListCol.addView(item)
                }
            }
        }

        fun runCommand(raw: String) {
            val c = raw.trim()
            if (c.isEmpty()) return
            if (c == "clear") {
                synchronized(Termux.log) { Termux.log.clear() }
                cmdEt.setText("")
                renderLogs()
                return
            }
            cmdEt.setText("")
            Toast.makeText(ctx, "Running: $c", Toast.LENGTH_SHORT).show()
            val appCtx = ctx.applicationContext
            val hd = Handler(Looper.getMainLooper())
            Thread {
                Termux.request(appCtx, c)
                hd.post { renderLogs() }
            }.start()
        }

        cmdEt.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                runCommand(cmdEt.text.toString()); true
            } else false
        }

        val runBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = CosmicTheme.blueButton(ctx, 12)
            setPadding(dp(ctx, 14), dp(ctx, 5), dp(ctx, 14), dp(ctx, 5))
            setOnClickListener { runCommand(cmdEt.text.toString()) }
        }.cosmicPress()
        runBtn.addView(IconView(ctx, "play", Color.WHITE), LinearLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11)).apply { marginEnd = dp(ctx, 5) })
        runBtn.addView(tv(ctx, "Run", 10.5f, Color.WHITE, true))
        cmdRow.addView(runBtn, LinearLayout.LayoutParams(-2, dp(ctx, 34)))
        col.addView(cmdRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 6) })

        // Quick Commands Horizontal Strip
        val qWrap = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        qWrap.addView(tv(ctx, "Quick Commands", 9.5f, CosmicTheme.INK_MUTED, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 8) })
        val qScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        val qChips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (qCmd in listOf("ls", "pwd", "python3 --version", "git status", "termux-info", "clear")) {
            qChips.addView(TextView(ctx).apply {
                text = qCmd
                textSize = 9f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(CosmicTheme.INK_DARK)
                background = CosmicTheme.whiteCard(ctx, 9, 0xFFD2E2FA.toInt(), Color.WHITE)
                setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4))
                setOnClickListener { runCommand(qCmd) }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
        }
        qScroll.addView(qChips)
        qWrap.addView(qScroll, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(qWrap, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Bottom Output Log Card
        val logCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13, 0xFFD5E4FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7))
        }
        val logHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        logHead.addView(IconView(ctx, "wave", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 5) })
        logHead.addView(tv(ctx, "Output Log", 10.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        logHead.addView(lastRunTv, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 10) })
        logHead.addView(TextView(ctx).apply {
            text = "Clear"
            textSize = 9f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.ROYAL_BLUE)
            setOnClickListener {
                synchronized(Termux.log) { Termux.log.clear() }
                renderLogs()
            }
        })
        logCard.addView(logHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })
        logCard.addView(outListCol)
        col.addView(logCard)

        renderLogs()
        scroll.addView(col, -1, -2)
        return scroll
    }

    // ─── 7. PHOTOS OCR SCREEN (Photos_OCR_screen) ──────────────────────────────

    private class OcrReticleOverlayView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val beam = Paint(Paint.ANTI_ALIAS_FLAG)
        private val t0 = System.nanoTime()

        override fun onDraw(c: Canvas) {
            if (width <= 0 || height <= 0) return
            val w = width.toFloat()
            val h = height.toFloat()
            val pad = w * 0.05f
            val corner = w * 0.08f
            p.color = 0xFF42E8FF.toInt()
            p.style = Paint.Style.STROKE
            p.strokeWidth = 3f
            // 4 HUD corner brackets
            c.drawLine(pad, pad, pad + corner, pad, p); c.drawLine(pad, pad, pad, pad + corner, p)
            c.drawLine(w - pad, pad, w - pad - corner, pad, p); c.drawLine(w - pad, pad, w - pad, pad + corner, p)
            c.drawLine(pad, h - pad, pad + corner, h - pad, p); c.drawLine(pad, h - pad, pad, h - pad - corner, p)
            c.drawLine(w - pad, h - pad, w - pad - corner, h - pad, p); c.drawLine(w - pad, h - pad, w - pad, h - pad - corner, p)

            if (ocrScanning) {
                val frac = ((System.nanoTime() - t0) / 1_000_000_000f) % 1.4f / 1.4f
                val y = pad + (h - pad * 2f) * frac
                beam.shader = LinearGradient(
                    0f, y - 12f, 0f, y + 12f,
                    intArrayOf(0x0042E8FF, 0xE642E8FF.toInt(), 0x0042E8FF),
                    null,
                    Shader.TileMode.CLAMP
                )
                c.drawRect(pad, y - 12f, w - pad, y + 12f, beam)
                if (isAttachedToWindow && windowVisibility == VISIBLE) postInvalidateDelayed(33L)
            }
        }
    }

    fun buildPhotosOcr(
        ctx: Context,
        onBack: () -> Unit,
        onPickPhoto: (String) -> Unit,
        onRefresh: () -> Unit
    ): View {
        val photos = listOcrGalleryPhotos(ctx)
        if (activeOcrPhotoPath.isBlank() || photos.none { it.absolutePath == activeOcrPhotoPath }) {
            activeOcrPhotoPath = photos.firstOrNull()?.absolutePath.orEmpty()
        }
        val activeFile = photos.firstOrNull { it.absolutePath == activeOcrPhotoPath }
        val activeBmp = activeFile?.let {
            try { BitmapFactory.decodeFile(it.absolutePath, BitmapFactory.Options().apply { inSampleSize = 2 }) } catch (_: Throwable) { null }
        }

        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 8))
        }

        // Top Breadcrumb + Gallery & Import pills
        val topRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(breadcrumb(ctx, "Workspace", "Photos", onBack), LinearLayout.LayoutParams(0, -2, 1f))
        fun topBtn(ic: String, lbl: String, onClick: () -> Unit) = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = CosmicTheme.whiteCard(ctx, 11, 0xFFD0E0FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
            setOnClickListener { onClick() }
            addView(IconView(ctx, ic, CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12)).apply { marginEnd = dp(ctx, 4) })
            addView(tv(ctx, lbl, 9f, CosmicTheme.INK_DARK, true))
        }.cosmicPress()
        topRow.addView(topBtn("grid", "Gallery (${photos.size})") { onPickPhoto("ocr") }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
        topRow.addView(topBtn("upload", "Import") { onPickPhoto("ocr") })
        col.addView(topRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 2) })

        // Header
        val hLine = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hLine.addView(tv(ctx, "Photos", 22f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 7) })
        hLine.addView(blueVerifiedCircle(ctx), LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)))
        col.addView(hLine)
        col.addView(tv(ctx, "Gallery OCR and photo questions", 10.5f, CosmicTheme.INK_MUTED), LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(ctx, 6) })

        // Horizontal Thumbnail Strip (+ Import card + real saved photos)
        val thumbScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        val thumbRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val addThumb = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = CosmicTheme.whiteCard(ctx, 10, 0xFF7CB8FF.toInt(), 0xFFEBF3FF.toInt())
            setOnClickListener { onPickPhoto("ocr") }
        }.cosmicPress()
        addThumb.addView(IconView(ctx, "plus", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)))
        addThumb.addView(tv(ctx, "Import", 8f, CosmicTheme.ROYAL_BLUE, true))
        thumbRow.addView(addThumb, LinearLayout.LayoutParams(dp(ctx, 54), dp(ctx, 44)).apply { marginEnd = dp(ctx, 5) })

        for (pf in photos.take(8)) {
            val selected = pf.absolutePath == activeOcrPhotoPath
            val thBox = FrameLayout(ctx).apply {
                background = CosmicTheme.whiteCard(
                    ctx, 10,
                    if (selected) CosmicTheme.ROYAL_BLUE else 0xFFD2E2FA.toInt(),
                    Color.WHITE
                )
                setPadding(dp(ctx, 2), dp(ctx, 2), dp(ctx, 2), dp(ctx, 2))
                setOnClickListener {
                    activeOcrPhotoPath = pf.absolutePath
                    onRefresh()
                }
            }
            val iv = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
                try {
                    val b = BitmapFactory.decodeFile(pf.absolutePath, BitmapFactory.Options().apply { inSampleSize = 4 })
                    if (b != null) setImageBitmap(b) else setImageResource(R.drawable.sara_logo)
                } catch (_: Throwable) { setImageResource(R.drawable.sara_logo) }
            }
            thBox.addView(iv, FrameLayout.LayoutParams(-1, -1))
            if (selected) {
                thBox.addView(blueVerifiedCircle(ctx), FrameLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14), Gravity.END or Gravity.TOP).apply {
                    topMargin = dp(ctx, 2); rightMargin = dp(ctx, 2)
                })
            }
            thumbRow.addView(thBox, LinearLayout.LayoutParams(dp(ctx, 56), dp(ctx, 44)).apply { marginEnd = dp(ctx, 5) })
        }
        thumbScroll.addView(thumbRow)
        col.addView(thumbScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Middle Split: Left HUD Photo Preview + Right Extracted Text Card
        val midRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

        // Left Preview Column
        val leftPreviewCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val hudFrame = FrameLayout(ctx).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF0A1D44.toInt(), 0xFF102A60.toInt())
            ).apply { cornerRadius = dp(ctx, 12).toFloat() }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            setOnClickListener {
                if (activeBmp == null) onPickPhoto("ocr")
                else {
                    val fullIv = ImageView(ctx).apply {
                        setImageBitmap(activeBmp)
                        adjustViewBounds = true
                        setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8))
                    }
                    AlertDialog.Builder(ctx).setTitle(activeFile.name).setView(fullIv).setPositiveButton("Close", null).show()
                }
            }
        }
        if (activeBmp != null) {
            hudFrame.addView(ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(activeBmp)
            }, FrameLayout.LayoutParams(-1, -1))
        } else {
            val emptyPreview = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
            }
            emptyPreview.addView(IconView(ctx, "camera", CosmicTheme.CYAN_GLOW), LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)).apply { bottomMargin = dp(ctx, 5) })
            emptyPreview.addView(tv(ctx, "Tap Import or Scan Photo\nto pick an image", 10f, Color.WHITE, true).apply { gravity = Gravity.CENTER })
            hudFrame.addView(emptyPreview, FrameLayout.LayoutParams(-1, -1))
        }
        hudFrame.addView(OcrReticleOverlayView(ctx), FrameLayout.LayoutParams(-1, -1))
        hudFrame.addView(tv(ctx, if (ocrScanning) "Scanning..." else "OCR Ready", 8f, Color.WHITE, true).apply {
            background = CosmicTheme.pillChip(ctx, 0xAA081534.toInt(), 0x8842E8FF.toInt(), 8)
            setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2))
        }, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.TOP).apply { leftMargin = dp(ctx, 6); topMargin = dp(ctx, 6) })
        leftPreviewCol.addView(hudFrame, LinearLayout.LayoutParams(-1, dp(ctx, 128)).apply { bottomMargin = dp(ctx, 4) })

        // Action icons row under photo
        val outTvRef = arrayOfNulls<TextView>(1)
        val scanBadgeRef = arrayOfNulls<TextView>(1)

        fun runVisionOnActive(mode: String, customPrompt: String? = null) {
            if (activeFile == null || activeBmp == null) {
                onPickPhoto(mode)
                return
            }
            if (ocrScanning) return
            ocrScanning = true
            scanBadgeRef[0]?.text = "Scanning..."
            outTvRef[0]?.text = "AIRA Vision is analyzing this image..."
            val hd = Handler(Looper.getMainLooper())
            Thread {
                val res = if (customPrompt.isNullOrBlank()) {
                    OcrTools.scanBitmap(activeBmp, mode)
                } else {
                    val bos = ByteArrayOutputStream()
                    activeBmp.compress(Bitmap.CompressFormat.JPEG, 84, bos)
                    Llm.ask(
                        "You are AIRA visual assistant. Answer concisely and accurately about the image.",
                        listOf("user" to customPrompt),
                        maxTokens = 1000,
                        image = bos.toByteArray()
                    ) ?: "ERR: ${Llm.lastError.ifBlank { "Check API key" }}"
                }
                hd.post {
                    ocrScanning = false
                    ocrLastText = res.removePrefix("ERR: ").trim()
                    scanBadgeRef[0]?.text = if (res.startsWith("ERR:")) "Check Key" else "✓ Extracted"
                    outTvRef[0]?.text = ocrLastText
                }
            }.start()
        }

        val miniRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun miniAct(lbl: String, onClick: () -> Unit) = TextView(ctx).apply {
            text = lbl
            textSize = 8f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
            background = CosmicTheme.whiteCard(ctx, 7, 0xFFD5E4FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 5), dp(ctx, 4), dp(ctx, 5), dp(ctx, 4))
            setOnClickListener { onClick() }
        }
        miniRow.addView(miniAct("Summary") { runVisionOnActive("summary") }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 3) })
        miniRow.addView(miniAct("→ Urdu") { runVisionOnActive("ur") }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 3) })
        miniRow.addView(miniAct("→ EN") { runVisionOnActive("en") }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 3) })
        miniRow.addView(miniAct("Del") {
            if (activeFile != null && activeFile.parentFile?.name == "ocr_gallery") {
                activeFile.delete()
                activeOcrPhotoPath = ""
                onRefresh()
            } else {
                Toast.makeText(ctx, "No imported OCR photo selected", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, -2, 0.75f))
        leftPreviewCol.addView(miniRow)
        midRow.addView(leftPreviewCol, LinearLayout.LayoutParams(0, -2, 0.96f).apply { marginEnd = dp(ctx, 7) })

        // Right Column: Extracted Text Card + Primary Scan Photo Button
        val rightCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val textCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 13, 0xFFD5E4FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 9), dp(ctx, 7), dp(ctx, 9), dp(ctx, 7))
        }
        val tcHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tcHead.addView(IconView(ctx, "doc", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12)).apply { marginEnd = dp(ctx, 4) })
        tcHead.addView(tv(ctx, "Extracted Text", 10.5f, CosmicTheme.INK_DARK, true), LinearLayout.LayoutParams(0, -2, 1f))
        val badge = TextView(ctx).apply {
            text = if (ocrScanning) "Scanning..." else "Vision OCR"
            textSize = 8f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF158A48.toInt())
            background = CosmicTheme.pillChip(ctx, 0xFFE6FAEE.toInt(), 0xFFB8EBCB.toInt(), 8)
            setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2))
        }
        scanBadgeRef[0] = badge
        tcHead.addView(badge)
        textCard.addView(tcHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 5) })

        val ocrScroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
        val ocrOutTv = tv(ctx, ocrLastText, 9.5f, CosmicTheme.INK_DARK)
        outTvRef[0] = ocrOutTv
        ocrScroll.addView(ocrOutTv, -1, -2)
        textCard.addView(ocrScroll, LinearLayout.LayoutParams(-1, dp(ctx, 76)).apply { bottomMargin = dp(ctx, 6) })

        val tcBtns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        tcBtns.addView(TextView(ctx).apply {
            text = "Copy"
            textSize = 9f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
            background = CosmicTheme.whiteCard(ctx, 8, 0xFFD2E2FA.toInt(), 0xFFF4F8FF.toInt())
            setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
            setOnClickListener {
                OcrTools.writeClipboard(ctx, ocrOutTv.text.toString())
                Toast.makeText(ctx, "Extracted text copied", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 5) })
        tcBtns.addView(TextView(ctx).apply {
            text = "Save .txt"
            textSize = 9f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(CosmicTheme.INK_DARK)
            gravity = Gravity.CENTER
            background = CosmicTheme.whiteCard(ctx, 8, 0xFFD2E2FA.toInt(), 0xFFF4F8FF.toInt())
            setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4))
            setOnClickListener {
                val fn = "ocr_${SimpleDateFormat("HHmmss", Locale.US).format(Date())}.txt"
                File(Docs.folder(ctx), fn).writeText(ocrOutTv.text.toString(), Charsets.UTF_8)
                Toast.makeText(ctx, "Saved to Documents: $fn", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        textCard.addView(tcBtns)
        rightCol.addView(textCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 5) })

        val scanBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(ctx, 34)
            background = CosmicTheme.blueButton(ctx, 13)
            setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
            setOnClickListener { runVisionOnActive("ocr") }
        }.cosmicPress()
        scanBtn.addView(IconView(ctx, "camera", Color.WHITE), LinearLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13)).apply { marginEnd = dp(ctx, 6) })
        scanBtn.addView(tv(ctx, if (activeBmp != null) "Scan Photo" else "Pick & Scan Photo", 10.5f, Color.WHITE, true))
        rightCol.addView(scanBtn)

        midRow.addView(rightCol, LinearLayout.LayoutParams(0, -2, 1.04f))
        col.addView(midRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 7) })

        // Bottom Ask AIRA about this photo input + suggestion chips
        val askWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = CosmicTheme.whiteCard(ctx, 14, 0xFFD5E4FA.toInt(), Color.WHITE)
            setPadding(dp(ctx, 8), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6))
        }
        val askBar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        askBar.addView(IconView(ctx, "mic", CosmicTheme.ROYAL_BLUE), LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginEnd = dp(ctx, 6) })
        val photoQEt = EditText(ctx).apply {
            hint = "Ask AIRA about this photo..."
            textSize = 10.5f
            setTextColor(CosmicTheme.INK_DARK)
            setHintTextColor(CosmicTheme.INK_MUTED)
            background = null
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        photoQEt.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                val q = photoQEt.text.toString().trim()
                if (q.isNotEmpty()) runVisionOnActive("qa", q)
                true
            } else false
        }
        askBar.addView(photoQEt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(ctx, 6) })
        val sendCircle = FrameLayout(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CosmicTheme.ROYAL_BLUE) }
            setOnClickListener {
                val q = photoQEt.text.toString().trim()
                if (q.isNotEmpty()) runVisionOnActive("qa", q) else runVisionOnActive("ocr")
            }
        }
        sendCircle.addView(IconView(ctx, "send", Color.WHITE), FrameLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13), Gravity.CENTER))
        askBar.addView(sendCircle, LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)))
        askWrap.addView(askBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 4) })

        val suggRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (s in listOf("Summarize this", "What is the date?", "Describe image")) {
            suggRow.addView(TextView(ctx).apply {
                text = s
                textSize = 8.5f
                setTextColor(CosmicTheme.INK_DARK)
                background = CosmicTheme.pillChip(ctx, 0xFFF3F7FF.toInt(), 0xFFD9E6FA.toInt(), 8)
                setPadding(dp(ctx, 7), dp(ctx, 3), dp(ctx, 7), dp(ctx, 3))
                setOnClickListener {
                    photoQEt.setText(s)
                    runVisionOnActive("qa", s)
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 5) })
        }
        askWrap.addView(suggRow)
        col.addView(askWrap)

        scroll.addView(col, -1, -2)
        return scroll
    }
}
