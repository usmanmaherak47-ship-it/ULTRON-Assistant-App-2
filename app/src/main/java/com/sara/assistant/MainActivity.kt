package com.sara.assistant

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import com.sara.assistant.brain2.*
import com.sara.assistant.connectors.ConnectionsHub
import com.sara.assistant.connectors.ConnectorManager
import com.sara.assistant.connectors.ConnectionStatus
import com.sara.assistant.cloud.CloudAuthManager
import com.sara.assistant.cloud.CloudBackendConfig
import com.sara.assistant.cloud.CloudBackendScreen
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

object Th {
    var dark = true
    val text: Int get() = if (dark) 0xFFFFFFFF.toInt() else 0xFF211719.toInt()
    val mut: Int get() = if (dark) 0xFFB8A7A9.toInt() else 0xFF76676A.toInt()
    val ac: Int = 0xFFFF1E2D.toInt()
}

class MainActivity : Activity(), Brain.UI {
    private class Row(val icon: String, val title: String, val sub: String = "", val sw: Boolean? = null,
                      val onSw: ((Boolean) -> Unit)? = null, val badge: String? = null, val danger: Boolean = false,
                      val del: (() -> Unit)? = null, val act: (() -> Unit)? = null)
    private class Tile(val icon: String, val title: String, val sub: String, val dest: String)

    private val hd = Handler(Looper.getMainLooper())
    private val apiHttp by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
    private var cur = "home"
    private val stack = ArrayList<String>()
    private var chatBox: LinearLayout? = null
    private var chatScroll: ScrollView? = null
    private var ringAnim: ObjectAnimator? = null
    private var viewIdx = -1
    private var recallQ = ""
    private var ocrMode = "ocr"
    private var taskViewId = 0L
    private var micHolder: FrameLayout? = null
    private var cosmicArtView: CosmicDashboardArtView? = null
    private var immersiveAppliedAt = 0L
    private val pageByScreen = HashMap<String, Int>()
    private fun landscapeUi() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Ordered Tools & Agents (12 distinct tools; zero duplicates, tight 3×4 / 4×3 grid).
    private val tiles = listOf(
        Tile("bolt", "Autonomous Agent", "Goal → Plan → Tool → Verify", "agent"),
        Tile("play", "Auto Tasks", "Screen-control agent", "tasks"),
        Tile("bell", "Alarms & Reminders", "Alarms, timers & reminders", "reminders"),
        Tile("globe", "Translator", "Live translation & speech", "translator"),
        Tile("camera", "OCR & Clipboard", "Scan photo text & copy", "ocr"),
        Tile("chat", "Calls & Contacts", "Dial & SMS drafts", "calls"),
        Tile("sliders", "System Controls", "Volume, DND & Wi-Fi", "syscontrols"),
        Tile("sparkle", "Voice Routines", "One-tap smart macros", "routines"),
        Tile("star", "Expense & Habits", "Daily tracker & streaks", "tracker"),
        Tile("search", "Recall", "Search past memories", "recall"),
        Tile("book", "Documents", "PDF & text Q&A", "docs"),
        Tile("globe", "Connectors", "Google, YouTube, Facebook, Instagram, TikTok", "connections"),
        Tile("grid", "Widget & Bubble", "Quick mic overlay", "quickhub"))

    private val voices = listOf("Zephyr", "Puck", "Charon", "Kore", "Fenrir", "Leda", "Orus", "Aoede", "Callirrhoe",
        "Autonoe", "Enceladus", "Iapetus", "Umbriel", "Algieba", "Despina", "Erinome", "Algenib", "Rasalgethi",
        "Laomedeia", "Achernar", "Alnilam", "Schedar", "Gacrux", "Pulcherrima", "Achird", "Zubenelgenubi",
        "Vindemiatrix", "Sadachbia", "Sadaltager", "Sulafat")
    private val emotions = listOf("Warm", "Cheerful", "Calm", "Professional")
    private val bgNames = listOf("ULTRON Red Core", "Crimson Grid", "Dark Reactor", "Black Neon")

    private val bgD = arrayOf(
        intArrayOf(0xFF050000.toInt(), 0xFF310006.toInt(), 0xFF030000.toInt()),
        intArrayOf(0xFF080000.toInt(), 0xFF57000A.toInt(), 0xFF050000.toInt()),
        intArrayOf(0xFF030303.toInt(), 0xFF260006.toInt(), 0xFF020202.toInt()),
        intArrayOf(0xFF000000.toInt(), 0xFF170004.toInt(), 0xFF000000.toInt()))
    private val bgL = arrayOf(
        intArrayOf(0xFF100707.toInt(), 0xFF2C090D.toInt(), 0xFF100707.toInt()),
        intArrayOf(0xFF140509.toInt(), 0xFF3C0710.toInt(), 0xFF140509.toInt()),
        intArrayOf(0xFF090909.toInt(), 0xFF20080B.toInt(), 0xFF090909.toInt()),
        intArrayOf(0xFF050505.toInt(), 0xFF180307.toInt(), 0xFF050505.toInt()))

    // ---------------- helpers ----------------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun name() = Store.s("name", "ULTRON")

    private fun shape(fill: Int, r: Int = 16, stroke: Int = Th.ac, sw: Int = 1) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(r).toFloat(); if (sw > 0) setStroke(dp(sw), stroke)
    }

    /** 3D glass card: bahar ki glow + gradient body + upar chamak */
    private fun glass(r: Int = 16, tint: Int = Th.ac): Drawable {
        val top = if (Th.dark) 0xF02B0508.toInt() else 0xFFFFF6F6.toInt()
        val bot = if (Th.dark) 0xF0120204.toInt() else 0xFFFFE8EA.toInt()
        val glow = GradientDrawable().apply { cornerRadius = dp(r + 1).toFloat(); setStroke(dp(3), (tint and 0x00FFFFFF) or 0x33000000) }
        val body = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bot)).apply { cornerRadius = dp(r).toFloat(); setStroke(dp(1), tint) }
        val gloss = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(if (Th.dark) 0x30FFFFFF else 0x55FFFFFF, 0x00FFFFFF, 0x00FFFFFF)).apply { cornerRadius = dp(r).toFloat() }
        return LayerDrawable(arrayOf(glow, body, gloss)).apply {
            setLayerInset(1, dp(1), dp(1), dp(1), dp(1)); setLayerInset(2, dp(3), dp(3), dp(3), dp(3))
        }
    }

    private fun tv(t: String, sz: Float = 14f, col: Int = Th.text, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = sz; setTextColor(col); if (bold) setTypeface(Typeface.DEFAULT_BOLD)
    }

    private fun lin(vert: Boolean = true) = LinearLayout(this).apply {
        orientation = if (vert) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        clipChildren = false; clipToPadding = false
    }

    private fun LinearLayout.put(v: View, w: Int = -1, h: Int = -2, wt: Float = 0f,
                                 t: Int = 0, b: Int = 0, l: Int = 0, r: Int = 0): LinearLayout {
        addView(v, LinearLayout.LayoutParams(w, h, wt).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) })
        return this
    }

    private fun iv(n: String, col: Int = 0xFFFFE4E6.toInt()): View = IconView(this, n, col)

    /** Dabane par halka sa chhota hone wala asar (click par koi farq nahi). */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun <T : View> T.pressFx(): T {
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.965f).scaleY(0.965f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
            }
            false
        }
        return this
    }

    private fun choosePitch() {
        val names = arrayOf("Normal (100)", "Thodi bhaari (92)", "Bhaari (86)", "Bohat bhaari (78)")
        val vals = intArrayOf(100, 92, 86, 78)
        AlertDialog.Builder(this).setTitle("Awaaz ki bhaari (deep voice)")
            .setItems(names) { _, i -> Store.put("pitch", vals[i]); Brain.applyVoice(); render(false) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun glassOval(): Drawable = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xF02B0508.toInt(), 0xF0120204.toInt())).apply { shape = GradientDrawable.OVAL; setStroke(dp(1), Th.ac) }

    private fun circleIcon(n: String, sz: Int = 40, click: () -> Unit): View {
        val f = FrameLayout(this).apply { background = glassOval(); elevation = dp(3).toFloat(); setOnClickListener { click() } }
        f.addView(iv(n, 0xFFFFE4E6.toInt()), FrameLayout.LayoutParams(dp(sz * 5 / 9), dp(sz * 5 / 9), Gravity.CENTER))
        return f
    }

    private fun badgeIcon(n: String, size: Int = 40, danger: Boolean = false): View {
        val f = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0x66FF1E2D, 0x334A0008)).apply {
                shape = GradientDrawable.OVAL; setStroke(dp(1), 0x66FF4652)
            }
        }
        f.addView(iv(n, if (danger) 0xFFEF4444.toInt() else 0xFFFFE4E6.toInt()),
            FrameLayout.LayoutParams(dp(size * 11 / 20), dp(size * 11 / 20), Gravity.CENTER))
        return f
    }

    private fun ask(title: String, cur: String, multi: Boolean = false, ok: (String) -> Unit) {
        val e = EditText(this).apply { setText(cur); if (multi) { minLines = 3; maxLines = 8; gravity = Gravity.TOP } else setSingleLine() }
        AlertDialog.Builder(this).setTitle(title).setView(e)
            .setPositiveButton("Save") { _, _ -> ok(e.text.toString().trim()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun confirm(msg: String, ok: () -> Unit) {
        AlertDialog.Builder(this).setMessage(msg).setPositiveButton("Haan") { _, _ -> ok() }
            .setNegativeButton("Nahi", null).show()
    }

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private fun hasNotif() = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED
    private fun listenerOn() = (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)

    private fun fmt(t: Long) = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(t))

    private fun titleOf(s: String) = when (s) {
        "features" -> "AI Features"
        "explore" -> "Explore"
        "profile" -> "My Profile"
        "memory" -> "Memory Core"
        "display" -> "Display Settings"
        "settings" -> "Settings"
        "history" -> "History"
        "chat" -> "AI Chat"
        "viewchat" -> "Chat History"
        "persona" -> "AI Personality"
        "avatar" -> "Customize Avatar"
        "characters" -> "Character Library"
        "charedit" -> "Adjust Character"
        "mood" -> "Mood & Emotions"
        "wa" -> "WhatsApp Assistant"
        "advanced" -> "Advanced"
        "diag" -> "Diagnostics"
        "activity" -> "Activity Monitor"
        "mind" -> "ULTRON ki Yaaddasht"
        "projmem" -> "Projects ki Yaaddasht"
        "openrouter" -> "OpenRouter API"
        "language" -> "Language"
        "voice" -> "Voice"
        "themes" -> "Themes"
        "emotion" -> "Emotion style"
        "interaction" -> "AI Interaction"
        "general" -> "General Settings"
        "chatpref" -> "Chat Preferences"
        "privacy" -> "Privacy & Security"
        "perms" -> "Permissions"
        "about" -> "About"
        "facts" -> "Saved Preferences"
        "personal" -> "Personalization"
        "tasks" -> "Auto Tasks"
        "agent" -> "Agent Command Center"
        "hub_ai" -> "AI & Voice"
        "ai_search" -> "Search in Settings"
        "wakeword" -> "Hey AIRA Wake Word"
        "personality" -> "Personality"
        "ai_memory" -> "Memory & Style"
        "ai_rules" -> "AI Rules"
        "hub_workspace" -> "Workspace"
        "browser_agent" -> "Browser Agent"
        "code_studio" -> "Code Studio"
        "connections" -> "Connectors"
        "conn_youtube" -> "YouTube"
        "conn_tiktok" -> "TikTok"
        "conn_facebook" -> "Facebook"
        "conn_instagram" -> "Instagram"
        "conn_google" -> "Google"
        "cloud_backend" -> "AIRA Cloud Backend"
        "set_ai" -> "AI and APIs"
        "set_agent" -> "Autonomous Agent"
        "set_char" -> "Character and Voice"
        "set_look" -> "Appearance"
        "set_phone_msg" -> "Phone and Messaging"
        "set_phone" -> "Device"
        "set_priv" -> "Privacy Dashboard"
        "dev_accessibility" -> "Accessibility"
        "dev_facelock" -> "Face Lock"
        "dev_vision" -> "Screenshot Vision"
        "dev_bridge" -> "PC-Phone Bridge"
        "dev_smarthome" -> "Smart Home"
        "proactive_brain" -> "Proactive Brain"
        "jarvis_listen" -> "Always Listening & Focus"
        "learning_memory" -> "Learning Memory"
        "self_healing" -> "Self Healing"
        "jarvis_permissions" -> "Permission System"
        "unlock" -> "Face Lock"
        "termux" -> "Termux"
        "sites" -> "Studio"
        "docs" -> "Documents"
        "privlog" -> "Activity Log"
        "privinfo" -> "Kab kya dekhti hai"
        "taskview" -> "Task Details"
        "recall" -> "Recall"
        "reminders" -> "Alarms & Reminders"
        "syscontrols" -> "System Controls"
        "translator" -> "Translator"
        "calls" -> "Calls & Contacts"
        "tracker" -> "Expense & Habits"
        "routines" -> "Voice Routines"
        "ocr" -> "OCR & Clipboard"
        "quickhub" -> "Pill / Orb & Wake Word"
        "playground" -> "AI Playground"
        "promptstudio" -> "Prompt Studio"
        "studio_automation" -> "Automation"
        "studio_logs" -> "Logs"
        "appinspector" -> "APK Builder"
        "studio_web" -> "Code & Web Studio"
        "setupguides" -> "Setup Videos & Guides"
        else -> ""
    }

    // ---------------- lifecycle ----------------
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // Force the whole app into landscape even when the phone's auto-rotate sensor is off.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        Store.init(this)
        val firstUltronSetup = Store.s("name").isBlank() || Store.s("name").equals("SARA", true)
        if (firstUltronSetup) {
            Store.put("name", "ULTRON")
            Store.put("lang", "Urdu")
            Store.put("voice", "Aoede")
        }
        if (Store.s("lang").isBlank()) Store.put("lang", "Urdu")
        if (Store.s("voice").isBlank()) Store.put("voice", "Aoede")
        // ULTRON's requested visual mode: keep animated red reactor waves enabled by default.
        if (!Store.b("pitchSet", false)) { Store.put("pitch", 86); Store.put("pitchSet", true) }
        // v1.0.10: ladki ki awaaz, normal pitch, narm jazbati andaaz (ek baar)
        if (!Store.b("voiceV3", false)) { Store.put("voice", "Aoede"); Store.put("pitch", 100); Store.put("emotion", "Warm"); Store.put("voiceV3", true) }
        Store.put("anim", true)
        Store.put("animMode", "Waves")
        Store.put("edgeglow", true)
        Store.put("lip", true)
        if (Store.s("emotion").isBlank() || Store.s("emotion") !in emotions) Store.put("emotion", "Warm")
        if (Store.s("persona").isBlank() || Store.s("persona") != "Professional") Store.put("persona", "Professional")
        Store.put("mood", "Off")
        Store.put("nudge", false)
        Store.put("unlockon", false)
        Store.put("lock_enc", "")
        Store.put("lock_iv", "")
        Store.put("langlock", true)
        Store.put("confirm", true)
        Store.put("taskconfirm", true)
        Store.put("blink", true)
        if (!Store.b("ultronLipDefaultSet", false)) {
            Store.put("lip", true)
            Store.put("ultronLipDefaultSet", true)
        }
        if (Store.s("id").isEmpty()) {
            Store.put("id", "#ULTRON" + (100000..999999).random())
            Store.put("since", SimpleDateFormat("MMM yyyy", Locale.getDefault()).format(Date()))
        }
        CrashLog.crumb("MainActivity onCreate")
        Brain.ui = this
        Tasks.listener = { hd.post { if (cur == "tasks" || cur == "taskview") render(false) } }
        AgentCore.listener = { hd.post { if (cur == "agent") render(false) } }
        AiraBrain2.uiListener = { hd.post { if (cur == "agent") render(false) } }
        Coder.listener = { hd.post { if ((cur == "sites" || cur == "code_studio") && System.currentTimeMillis() - studioRenderAt > 1500) { studioRenderAt = System.currentTimeMillis(); render(false) } } }
        if (Build.VERSION.SDK_INT < 30) {
            @Suppress("DEPRECATION")
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            @Suppress("DEPRECATION")
            try { window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN) } catch (_: Throwable) { }
        }
        // Build and attach the root view before applying fullscreen flags. On some Android
        // builds, the Window convenience getter requires a DecorView that does not exist yet.
        render(anim = false)
        applyImmersiveMode()
        hd.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            askPerms()
            showCrash()
            Updater.autoCheck(this)
        }, 350)
        Thread { try { Backup.autoIfDue(applicationContext) } catch (_: Throwable) { } }.start()
        try { ProactiveBrain.start(applicationContext) } catch (_: Throwable) { }
        if (intent?.getBooleanExtra(FloatingBubbleService.EXTRA_START_VOICE, false) == true) {
            hd.postDelayed({ if (!isFinishing && !isDestroyed && !Brain.active) power() }, 650)
        }
        WakeWordEngine.onWakeTriggered = { trailingCmd ->
            hd.post {
                if (isFinishing || isDestroyed) return@post
                tab("home")
                if (!Brain.active) power()
                if (trailingCmd.isNotBlank()) {
                    hd.postDelayed({ Brain.tell(trailingCmd) }, 1100L)
                }
            }
        }
        handleCloudOAuthIntent(intent)
    }

    private fun handleCloudOAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (!data.toString().startsWith(CloudBackendConfig.OAUTH_REDIRECT_URI)) return
        intent.data = null
        toast("Completing AIRA Cloud sign-in…")
        Thread {
            val (ok, msg) = try {
                CloudAuthManager.handleCallbackUri(data)
            } catch (e: Throwable) {
                false to (e.message ?: "OAuth callback failed")
            }
            hd.post {
                if (isFinishing || isDestroyed) return@post
                toast(if (ok) msg else "Sign-in failed: $msg")
                if (cur == "cloud_backend" || cur == "connections") render(false)
            }
        }.start()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent?.getBooleanExtra(FloatingBubbleService.EXTRA_START_VOICE, false) == true) {
            tab("home")
            hd.postDelayed({ if (!isFinishing && !isDestroyed && !Brain.active) power() }, 250)
        }
        handleCloudOAuthIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        WebAgent.resume()
        Sentinel.attachActivity(this)
        WakeWordEngine.onActivityResume(this)
        if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        try { Thread { SelfHealingEngine.flushOfflineQueue(applicationContext) }.start() } catch (_: Throwable) { }
        applyImmersiveMode()
        if (cur in setOf("perms", "settings", "set_ai", "set_agent", "agent", "set_char", "set_look", "set_phone_msg", "about", "profile", "wa", "termux", "unlock", "set_phone", "set_priv", "privacy", "diag", "dev_accessibility", "dev_facelock", "dev_vision", "dev_bridge", "dev_smarthome", "tasks", "taskview", "syscontrols", "calls", "quickhub", "setupguides", "hub_ai", "chat", "ai_search", "wakeword", "personality", "ai_memory", "ai_rules", "sites", "playground", "promptstudio", "studio_automation", "studio_logs", "appinspector", "proactive_brain", "jarvis_listen", "learning_memory", "self_healing", "jarvis_permissions")) render(false)
    }

    override fun onPause() {
        WakeWordEngine.onActivityPause()
        Sentinel.detachActivity(this)
        WebAgent.pause()
        super.onPause()
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); applyImmersiveMode(); render(false) }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveMode()
    }

    @Suppress("DEPRECATION")
    private fun applyImmersiveMode() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - immersiveAppliedAt < 450L) return
        immersiveAppliedAt = now
        val decor = window.decorView
        decor.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    val insets = decor.rootWindowInsets
                    val needHide = insets == null ||
                        insets.isVisible(android.view.WindowInsets.Type.statusBars()) ||
                        insets.isVisible(android.view.WindowInsets.Type.navigationBars())
                    if (needHide) {
                        val controller = decor.windowInsetsController
                        if (controller != null) {
                            controller.hide(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars())
                            controller.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                            return@postDelayed
                        }
                    } else {
                        return@postDelayed
                    }
                }
                decor.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
            } catch (_: Throwable) {
                try {
                    decor.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
                } catch (_: Throwable) { }
            }
        }, 120L)
    }

    private fun showCrash() {
        val t = CrashLog.read(this) ?: return
        val real = t.contains("REAL CRASH")
        AlertDialog.Builder(this)
            .setTitle(if (real) "ULTRON crash report" else "ULTRON ko Android ne band kiya tha")
            .setMessage(t.take(2600) + "\n\nReport: Downloads/ULTRON_crash.txt")
            .setPositiveButton("Copy") { _, _ ->
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("crash", t))
                CrashLog.clear(this)
            }
            .setNegativeButton("Theek hai") { _, _ -> CrashLog.clear(this) }.show()
    }
    override fun onDestroy() {
        if (Brain.ui === this) Brain.ui = null
        ActivityLog.listener = null
        try { WebAgent.release(applicationContext) } catch (_: Throwable) { }
        try { Translator.release() } catch (_: Throwable) { }
        super.onDestroy()
    }
    override fun onBackPressed() { back() }

    private fun askPerms() {
        val l = ArrayList<String>()
        if (!hasMic()) l.add(Manifest.permission.RECORD_AUDIO)
        if (!hasNotif()) l.add("android.permission.POST_NOTIFICATIONS")
        if (l.isNotEmpty()) requestPermissions(l.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (c == 11 && p.isNotEmpty() && r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED) {
            when (p[0]) {
                Manifest.permission.RECORD_AUDIO -> Store.put("perm_mic_enabled", true)
                Manifest.permission.CAMERA -> Store.put("perm_cam_enabled", true)
                "android.permission.POST_NOTIFICATIONS" -> Store.put("perm_notif_enabled", true)
                Manifest.permission.ACCESS_COARSE_LOCATION -> Store.put("perm_loc_enabled", true)
            }
        }
        if (cur in setOf("perms", "wa", "termux", "unlock", "calls", "set_phone")) render(false)
    }

    override fun onActivityResult(rq: Int, rs: Int, d: Intent?) {
        super.onActivityResult(rq, rs, d)
        val u = d?.data
        if (rq == 7 && rs == RESULT_OK && u != null) {
            try {
                val o = BitmapFactory.Options().apply { inSampleSize = 2 }
                val folder = File(filesDir, "characters").apply { mkdirs() }
                val saved = File(folder, "character_${System.currentTimeMillis()}.jpg")
                contentResolver.openInputStream(u).use { ins ->
                    val bm = BitmapFactory.decodeStream(ins, null, o) ?: throw IllegalStateException("Image decode failed")
                    val scale = minOf(1f, 1400f / maxOf(bm.width, bm.height))
                    val resized = if (scale < 1f) Bitmap.createScaledBitmap(bm, (bm.width * scale).toInt().coerceAtLeast(1), (bm.height * scale).toInt().coerceAtLeast(1), true) else bm
                    saved.outputStream().use { os -> resized.compress(Bitmap.CompressFormat.JPEG, 90, os) }
                }
                Chars.select(saved.name)
                render()
            } catch (e: Exception) { toast("Image load nahi hui") }
        } else if (rq == 10 && rs == RESULT_OK && u != null) {
            Thread {
                val r = Docs.add(applicationContext, u)
                hd.post {
                    if (Docs.list(applicationContext).any { it.name == r }) {
                        CosmicWorkspaceCenter.selectedDocName = r
                        toast("Jud gaya: $r")
                    } else {
                        toast(r)
                    }
                    render(false)
                }
            }.start()
        } else if ((rq == 8 || rq == 9) && rs == RESULT_OK && d != null) {
            try {
                val bm = if (rq == 8) {
                    val uri = d.data ?: throw IllegalStateException("Photo nahi mili")
                    contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
                } else {
                    @Suppress("DEPRECATION")
                    (d.extras?.get("data") as? Bitmap)
                } ?: throw IllegalStateException("Image nahi mili")
                Brain.sendImage(this, bm)
                toast("Tasveer ULTRON ko bhej di. Ab sawal pooch sakte ho.")
            } catch (_: Exception) { toast("Tasveer process nahi hui") }
        } else if (rq == 23 && rs == RESULT_OK && u != null) {
            CosmicWorkspaceTools.ocrScanning = true
            CosmicWorkspaceTools.ocrLastText = "Image scan ho rahi hai..."
            render(false)
            val mode = ocrMode
            Thread {
                val bmp = OcrTools.decodeUri(applicationContext, u)
                if (bmp != null) {
                    try { CosmicWorkspaceTools.savePhotoToOcrGallery(applicationContext, bmp) } catch (_: Throwable) { }
                }
                val out = if (bmp == null) "Image open nahi ho saki." else OcrTools.scanBitmap(bmp, mode)
                hd.post {
                    CosmicWorkspaceTools.ocrScanning = false
                    CosmicWorkspaceTools.ocrLastText = out.removePrefix("ERR: ").trim()
                    if (cur == "ocr" && !isFinishing && !isDestroyed) render(false)
                }
            }.start()
        } else if (rq == 12 && rs == RESULT_OK) {
            Store.put("storage_picker_ready", true)
            Privacy.log("privacy_update", "Storage access granted via Photo Picker")
            toast("Storage access enabled")
            render(false)
        }
    }

    // ---------------- navigation ----------------
    private fun go(d: String) { stack.add(cur); cur = d; render() }
    private fun tab(d: String) { stack.clear(); cur = d; render() }
    private fun back() {
        if (stack.isNotEmpty()) { cur = stack.removeAt(stack.size - 1); render() }
        else if (cur != "home") { cur = "home"; render() }
        else finish()
    }
    private fun openDest(d: String) {
        if (d == "voicetalk") { tab("home"); power() }
        else if (d == "recall") ask("Kya dhoondhna hai? (jaise: kal maine kya kaha tha)", recallQ) { recallQ = it; go("recall") }
        else go(d)
    }

    private fun power() {
        if (Brain.active) { Brain.stop(); return }
        if (!hasMic()) { askPerms(); return }
        val e = Brain.start(this, true)
        if (e != null) { toast(e); if (e.contains("API")) keyDialog() }
    }

    private fun sendChat(t: String): Boolean {
        val e = Brain.sendText(applicationContext, t)
        if (e != null) { toast(e); if (e.contains("API")) keyDialog() else if (e.contains("Mic")) askPerms(); return false }
        return true
    }

    private fun suggest(p: String) { if (sendChat(p) && cur != "chat") go("chat") }

    // ---------------- Brain.UI ----------------
    override fun changed() { hd.post { if (cur == "chat") refreshChat() } }
    override fun state() { hd.post {
        if (isFinishing || isDestroyed) return@post
        if (cur == "home") {
            val art = cosmicArtView
            if (art != null) {
                art.invalidate()
                return@post
            }
            val h = micHolder
            if (h == null) { render(false); return@post }
            // poori screen dobara nahi banate (isse flash hota tha): sirf mic button badalta hai
            ringAnim?.cancel(); ringAnim = null
            h.removeAllViews()
            h.addView(micButton(), FrameLayout.LayoutParams(-1, -1))
        } else if (cur == "hub_ai") {
            render(false)
        }
    } }
    override fun status(t: String) { hd.post {
        if (!isFinishing && !isDestroyed && t != "Ready" && !t.startsWith("Kaam:") && t.isNotBlank()) toast(t)
    } }
    override fun pulse() {}
    override fun showBrowser() { hd.post { if (!isFinishing && !isDestroyed && cur != "home" && !CosmicShell.isCosmicRoute(cur)) { stack.clear(); cur = "home"; render(false) } } }

    private fun dashboardAction(action: String) {
        when (action) {
            "home", "hub_ai", "hub_workspace", "connections", "set_phone", "sites", "settings", "set_priv" -> tab(action)
            "diag", "about", "set_ai", "set_look", "profile", "agent", "tasks", "activity", "chat" -> go(action)
            "voice", "mic" -> { if (cur != "home") tab("home"); power() }
            "workspace" -> tab("chat")
            "tools" -> tab("features")
            "browser" -> { WebAgent.userLoad(WebAgent.HOME); toast("ULTRON Browser: Google khul gaya") }
            "scheduler" -> tab("tasks")
            "termux" -> tab("termux")
            "projects" -> tab("sites")
            "files" -> tab("docs")
            "memory" -> tab("memory")
            "integrations" -> tab("advanced")
            "display" -> tab("display")
            "youtube" -> {
                if (com.sara.assistant.connectors.WebSessionChecker.isWebConnected("youtube")) {
                    WebAgent.userLoad("https://studio.youtube.com/")
                    toast("Opening YouTube Studio in ULTRON Browser…")
                } else {
                    openSocialApp("com.google.android.youtube", "https://www.youtube.com")
                }
            }
            "chatgpt" -> openSocialApp("com.openai.chatgpt", "https://chatgpt.com")
        }
    }

    private fun openBrowserPrompt() {
        val field = EditText(this).apply {
            setSingleLine(true)
            setText("https://www.google.com/")
            setSelection(text.length)
            hint = "URL ya search likhein"
            setTextColor(Th.text)
            setHintTextColor(Th.mut)
        }
        AlertDialog.Builder(this).setTitle("ULTRON Browser")
            .setMessage("Website ka address ya search likhein")
            .setView(field)
            .setPositiveButton("Open") { _, _ ->
                val raw = field.text.toString().trim()
                if (raw.isNotBlank()) {
                    val url = if (raw.matches(Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:.*"))) raw else "https://$raw"
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    catch (_: Exception) { toast("Browser nahi mil saka") }
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ---------------- frame ----------------
    private fun render(anim: Boolean = true) {
        try {
            CrashLog.crumb("screen $cur")
            ActivityLog.listener = null
            ringAnim?.cancel(); ringAnim = null
            chatBox = null; chatScroll = null; micHolder = null; cosmicArtView = null
            val v = build()
            window.statusBarColor = when {
                cur == "home" || CosmicShell.isCosmicRoute(cur) -> CosmicTheme.BG_TOP
                Th.dark -> 0xFF050000.toInt()
                else -> 0xFFFFF6F6.toInt()
            }
            setContentView(v)
            if (anim && Store.b("anim", true)) {
                v.alpha = 0f
                v.translationY = dp(7).toFloat()
                v.animate().alpha(1f).translationY(0f).setDuration(210).start()
            }
            val br = Store.i("bright", -1)
            if (br >= 0) window.attributes = window.attributes.apply { screenBrightness = maxOf(br, 5) / 100f }
        } catch (t: Throwable) {
            CrashLog.write(this, "ULTRON screen startup/render error\n${t.stackTraceToString()}".take(16000))
            showStartupFailure(t)
        }
    }

    private fun showStartupFailure(t: Throwable) {
        try {
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(22), dp(22), dp(22))
                setBackgroundColor(0xFF080000.toInt())
                gravity = Gravity.CENTER_VERTICAL
            }
            val heading = TextView(this).apply {
                text = "ULTRON startup error"
                textSize = 22f
                setTextColor(0xFFFF4652.toInt())
                typeface = Typeface.DEFAULT_BOLD
            }
            val detail = TextView(this).apply {
                text = (t.javaClass.simpleName + ": " + (t.message ?: "No message") +
                    "\n\nCrash report saved to Downloads/ULTRON_crash.txt").take(1800)
                textSize = 14f
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(0, dp(12), 0, dp(18))
            }
            val copy = Button(this).apply {
                text = "Copy error report"
                setOnClickListener {
                    val report = CrashLog.read(this@MainActivity) ?: t.stackTraceToString()
                    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(android.content.ClipData.newPlainText("ULTRON crash", report))
                    Toast.makeText(this@MainActivity, "Error report copied", Toast.LENGTH_LONG).show()
                }
            }
            root.addView(heading)
            root.addView(detail)
            root.addView(copy)
            setContentView(root)
        } catch (_: Throwable) {
            // Preserve the original crash report even if Android cannot build the fallback screen.
        }
    }

    private fun build(): View {
        Th.dark = when (Store.s("theme", "Dark")) {
            "Dark" -> true
            "Light" -> false
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        val root = FrameLayout(this).apply { background = bgDrawable() }
        if (cur == "home") {
            root.background = CosmicTheme.cosmicBg()
            val art = CosmicDashboardArtView(this) { dashboardAction(it) }.also { cosmicArtView = it }
            root.addView(art, FrameLayout.LayoutParams(-1, -1))
            try {
                root.addView(CosmicBrowserOverlay(this), FrameLayout.LayoutParams(-1, -1))
            } catch (_: Throwable) { }
        } else if (CosmicShell.isCosmicRoute(cur)) {
            root.background = CosmicTheme.cosmicBg()
            root.addView(
                CosmicShell.build(
                    ctx = this,
                    curRoute = cur,
                    versionName = ver(),
                    centerContent = screen(),
                    onNavigate = { dest ->
                        when (dest) {
                            "home", "hub_ai", "hub_workspace", "connections", "set_phone", "sites", "settings" -> tab(dest)
                            else -> go(dest)
                        }
                    }
                ),
                FrameLayout.LayoutParams(-1, -1)
            )
        } else {
            // Render all remaining secondary screens inside the 3-zone Galaxy + Clean Frost-White panel
            Th.dark = false
            root.background = CosmicTheme.cosmicBg()
            val inner = CosmicSystemScreens.wrapLegacyInFrost(
                act = this,
                title = titleOf(cur),
                content = screen(),
                onBack = { back() }
            )
            root.addView(
                CosmicShell.build(
                    ctx = this,
                    curRoute = cur,
                    versionName = ver(),
                    centerContent = inner,
                    onNavigate = { dest ->
                        when (dest) {
                            "home", "hub_ai", "hub_workspace", "connections", "set_phone", "sites", "settings" -> tab(dest)
                            else -> go(dest)
                        }
                    }
                ),
                FrameLayout.LayoutParams(-1, -1)
            )
        }
        return root
    }

    private fun bgDrawable(): GradientDrawable {
        val i = Store.i("bg", 0).coerceIn(0, 3)
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (Th.dark) bgD[i] else bgL[i])
    }

    private fun header(): View {
        val r = lin(false).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(6), dp(16), dp(6)) }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.sara_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            elevation = dp(4).toFloat()
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0xFFFF5964.toInt()) }
            clipToOutline = true
            contentDescription = "ULTRON AI logo"
        }
        r.put(logo, dp(42), dp(42), r = 10)
        val t = lin()
        t.put(tv(name().uppercase(), 22f, Th.text, true).apply { letterSpacing = 0.15f })
        t.put(tv("Your AI Companion", 11f, Th.mut))
        r.put(t, 0, -2, 1f)
        // Keep the home header uncluttered; Explore, Features and Display now live in Settings.
        r.put(circleIcon("gear", 38) { tab("settings") }, dp(38), dp(38))
        return r
    }

    private fun titleBar(): View {
        val compact = landscapeUi()
        val h = if (compact) 42 else 52
        val f = FrameLayout(this).apply { setPadding(dp(if (compact) 8 else 16), dp(2), dp(if (compact) 8 else 16), dp(3)) }
        f.addView(circleIcon("back", if (compact) 30 else 36) { back() }, FrameLayout.LayoutParams(dp(if (compact) 32 else 36), dp(if (compact) 32 else 36), Gravity.START or Gravity.CENTER_VERTICAL))
        f.addView(tv(titleOf(cur), if (compact) 15f else 18f, Th.text, true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        f.minimumHeight = dp(h)
        return f
    }

    private fun screen(): View = when (cur) {
        "home" -> CosmicDashboardArtView(this) { dashboardAction(it) }.also { cosmicArtView = it }
        "chat" -> {
            val (view, refs) = CosmicCoreScreens.buildAiChat(
                act = this,
                assistantName = name(),
                onSendText = { txt -> sendChat(txt) },
                onStartVoice = { power(); render(false) },
                onAttach = { go("ocr") },
                onSpeak = { txt -> Translator.speak(this, txt, Store.s("lang", "Urdu")) },
                onNavigate = { dest -> go(dest) }
            )
            chatBox = refs.first
            chatScroll = refs.second
            view
        }
        "features" -> features()
        "explore" -> explore()
        "profile" -> CosmicSystemScreens.buildProfile(
            act = this,
            assistantName = name(),
            versionName = ver(),
            onEditProfile = { editProfile() },
            onNavigate = { dest -> go(dest) },
            onResetApp = {
                confirm("Saari memory, chats aur settings mit jayengi. Pakka?") {
                    Brain.stop(); Store.resetAll(); stack.clear(); cur = "home"; render()
                }
            }
        )
        "memory" -> memory()
        "display" -> display()
        "settings" -> settingsScreen()
        "history" -> history()
        "viewchat" -> viewChat()
        "persona" -> choiceView(listOf("Professional"), "persona", "Professional")
        "language" -> choiceView(listOf("Urdu", "Hinglish", "Hindi", "English"), "lang", "Urdu")
        "voice" -> choiceView(voices, "voice", "Aoede")
        "emotion" -> choiceView(emotions, "emotion", "Warm")
        "themes" -> rowsView(bgNames.mapIndexed { i, n -> Row(if (Store.i("bg", 0) == i) "check" else "circle", n, act = { Store.put("bg", i); render() }) })
        "interaction" -> interaction()
        "general" -> general()
        "chatpref" -> chatPref()
        "privacy" -> CosmicDeviceSecurity.buildPrivacyDashboard(
            ctx = this,
            onBack = { back() },
            onOpenActivityLog = { go("privlog") },
            onRefresh = { render(false) }
        )
        "perms" -> CosmicDeviceCenter.buildPermissions(
            ctx = this,
            onBack = { back() },
            onRequestPermission = { perm -> requestPermissions(arrayOf(perm), 11) },
            onOpenAppDetails = {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            },
            onOpenNotificationSettings = {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            },
            onOpenStoragePicker = {
                try {
                    val intent = if (Build.VERSION.SDK_INT >= 33) {
                        Intent("android.provider.action.PICK_IMAGES")
                    } else {
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, 12)
                } catch (_: Throwable) {
                    Store.put("storage_picker_ready", true)
                    render(false)
                }
            },
            onRefresh = { render(false) }
        )
        "about" -> about()
        "facts" -> facts()
        "personal" -> personal()
        "avatar" -> avatarScreen()
        "characters" -> charactersScreen()
        "charedit" -> charEdit()
        "mood" -> moodScreen()
        "wa" -> waScreen()
        "advanced" -> advanced()
        "diag" -> CosmicSystemScreens.buildDiagnostics(
            act = this,
            hasMic = hasMic(),
            listenerOn = listenerOn(),
            onAskPerms = { askPerms() },
            onTestAllApis = { testAllApisDirect() },
            onTestGeminiLive = {
                val key = Store.s("key").trim()
                if (key.isEmpty()) keyDialog()
                else {
                    val wait = AlertDialog.Builder(this).setTitle("ULTRON Live Test")
                        .setMessage("Gemini Live model check ho raha hai…")
                        .setNegativeButton("Close", null).create()
                    wait.show()
                    Thread {
                        val result = try { checkGeminiFull(key) } catch (e: Exception) { networkError(e) }
                        hd.post {
                            if (!isFinishing) {
                                wait.dismiss()
                                AlertDialog.Builder(this).setTitle("Gemini Live Result")
                                    .setMessage(result).setPositiveButton("OK", null).show()
                            }
                        }
                    }.start()
                }
            },
            onRefresh = { render(false) }
        )
        "activity" -> activityScreen()
        "mind" -> mindScreen()
        "projmem" -> projMemScreen()
        "openrouter" -> openRouterScreen()
        "tasks" -> CosmicCoreScreens.buildAutoTasks(
            act = this,
            onOpenTaskView = { id -> taskViewId = id; go("taskview") },
            onStartVoice = { power() },
            onRefresh = { render(false) }
        )
        "agent" -> CosmicCoreScreens.buildAgentCommandCenter(
            act = this,
            onNavigate = { dest -> go(dest) },
            onRefresh = { render(false) }
        )
        "hub_ai" -> CosmicAiVoiceCenter.buildMain(
            ctx = this,
            onNavigate = { dest -> go(dest) },
            onToggleVoice = { power(); render(false) }
        )
        "ai_search" -> CosmicAiVoiceCenter.buildSearch(
            ctx = this,
            onBack = { back() },
            onNavigate = { dest -> go(dest) }
        )
        "wakeword" -> CosmicAiVoiceCenter.buildWakeWord(
            ctx = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "personality" -> CosmicAiVoiceCenter.buildPersonality(
            ctx = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "ai_memory" -> CosmicAiVoiceCenter.buildMemory(
            ctx = this,
            onBack = { back() },
            onNavigate = { dest -> go(dest) },
            onRefresh = { render(false) }
        )
        "ai_rules" -> CosmicAiVoiceCenter.buildAiRules(
            ctx = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "hub_workspace" -> CosmicWorkspaceCenter.buildMain(
            ctx = this,
            onNavigate = { dest -> go(dest) }
        )
        "browser_agent" -> CosmicWorkspaceCenter.buildBrowserAgent(
            ctx = this,
            onBack = { back() }
        )
        "code_studio" -> CosmicWorkspaceTools.buildCodeStudio(
            ctx = this,
            onBack = { back() },
            onRunPreview = { proj ->
                val p = Sites.ensureServer(applicationContext)
                if (p < 0) toast("Local server start nahi hua")
                else {
                    ActivityLog.url("preview ${Sites.url(proj)}")
                    WebAgent.userLoad(Sites.url(proj))
                    toast("Live preview loaded in Web Browser panel")
                }
            },
            onRefresh = { render(false) }
        )
        "connections" -> CosmicConnectorsCenter.buildMain(
            ctx = this,
            onOpenDetail = { route -> go(route) },
            onOpenStudioInBrowser = { url ->
                WebAgent.userLoad(url)
                toast("Opening in ULTRON Browser…")
            },
            onRefresh = { render(false) }
        )
        "conn_youtube", "conn_tiktok", "conn_facebook", "conn_instagram", "conn_google" ->
            CosmicConnectorsCenter.buildDetail(
                ctx = this,
                route = cur,
                onBack = { back() },
                onOpenStudioInBrowser = { url ->
                    WebAgent.userLoad(url)
                    toast("Opening in ULTRON Browser…")
                },
                onRefresh = { render(false) }
            )
        "cloud_backend" -> CloudBackendScreen.build(
            ctx = this,
            onRefresh = { render(false) },
            onOpenConnections = { go("connections") }
        )
        "set_ai" -> CosmicSettingsCenter.buildAiApis(
            act = this,
            onBack = { back() },
            onEditGemini = { keyDialog() },
            onEditOpenRouter = { openRouterKeyDialog() },
            onTestGemini = { testGeminiDirect(Store.s("key")) },
            onTestOpenRouter = { testOpenRouter(Store.s("or_key")) },
            onBrowseModels = { browseOpenRouterModels() },
            onTestAll = { testAllApisDirect() },
            onRefresh = { render(false) }
        )
        "set_agent" -> CosmicSettingsCenter.buildAgentSettings(
            act = this,
            onBack = { back() },
            onOpenCommandCenter = { go("agent") },
            onRefresh = { render(false) }
        )
        "set_char" -> CosmicSettingsTools.buildCharacterVoice(
            act = this,
            voices = voices,
            onBack = { back() },
            onOpenCharacters = { go("characters") },
            onOpenHistory = { go("history") },
            onRefresh = { render(false) }
        )
        "set_look" -> CosmicSettingsTools.buildAppearance(
            act = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "set_phone_msg" -> CosmicSettingsTools.buildPhoneMessaging(
            act = this,
            listenerOn = listenerOn(),
            onBack = { back() },
            onOpenNotificationSettings = {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Throwable) { toast("Notification settings could not open") }
            },
            onNavigate = { dest -> go(dest) },
            onRefresh = { render(false) }
        )
        "set_phone" -> CosmicDeviceCenter.buildMain(
            ctx = this,
            onNavigate = { dest -> go(dest) }
        )
        "dev_accessibility" -> CosmicDeviceCenter.buildAccessibility(
            ctx = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "dev_facelock", "unlock" -> CosmicDeviceSecurity.buildFaceLock(
            ctx = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "dev_vision" -> CosmicDeviceSecurity.buildScreenshotVision(
            ctx = this,
            onBack = { back() },
            onOpenFaceLock = { go("dev_facelock") },
            onRefresh = { render(false) }
        )
        "dev_bridge" -> CosmicDeviceCenter.buildPcBridge(
            ctx = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "dev_smarthome" -> CosmicDeviceCenter.buildSmartHome(
            ctx = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "proactive_brain" -> CosmicJarvisCenter.buildProactiveBrain(
            act = this,
            onBack = { back() },
            onNavigate = { dest -> go(dest) },
            onRefresh = { render(false) }
        )
        "jarvis_listen" -> CosmicJarvisCenter.buildAlwaysListening(
            act = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "learning_memory" -> CosmicJarvisCenter.buildLearningMemory(
            act = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "self_healing" -> CosmicJarvisTools.buildSelfHealing(
            act = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "jarvis_permissions" -> CosmicJarvisTools.buildPermissionSystem(
            act = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "set_priv" -> CosmicDeviceSecurity.buildPrivacyDashboard(
            ctx = this,
            onBack = { back() },
            onOpenActivityLog = { go("privlog") },
            onRefresh = { render(false) }
        )
        "termux" -> CosmicWorkspaceTools.buildTerminal(
            ctx = this,
            onBack = { back() },
            onRequestPermission = { requestPermissions(arrayOf(Termux.PERM), 6) },
            onOpenTermuxApp = {
                val i = packageManager.getLaunchIntentForPackage("com.termux")
                if (i != null) startActivity(i) else toast("Termux app install nahi hai")
            },
            onRefresh = { render(false) }
        )
        "sites" -> CosmicStudioCenter.buildMain(this) { dest -> go(dest) }
        "docs" -> CosmicWorkspaceCenter.buildDocuments(
            ctx = this,
            onBack = { back() },
            onPickDocument = {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 10)
            },
            onRefresh = { render(false) }
        )
        "privlog" -> privLog()
        "privinfo" -> privInfo()
        "taskview" -> taskView()
        "recall" -> recallScreen()
        "reminders" -> FeatureScreens.remindersScreen(this) { render(false) }
        "syscontrols" -> FeatureScreens.sysControlsScreen(this) { render(false) }
        "translator" -> FeatureScreens.translatorScreen(this) { render(false) }
        "calls" -> FeatureScreens.callsScreen(this)
        "tracker" -> FeatureScreens.trackerScreen(this) { render(false) }
        "routines" -> FeatureScreens.routinesScreen(this) { render(false) }
        "ocr" -> CosmicWorkspaceTools.buildPhotosOcr(
            ctx = this,
            onBack = { back() },
            onPickPhoto = { mode ->
                ocrMode = mode
                try {
                    val pick = if (Build.VERSION.SDK_INT >= 33) {
                        Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
                    } else {
                        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "image/*"
                        }
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(pick, 23)
                } catch (_: Throwable) {
                    try {
                        val fallback = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "image/*"
                        }
                        @Suppress("DEPRECATION")
                        startActivityForResult(fallback, 23)
                    } catch (_: Throwable) { toast("Photo picker nahi khul saka") }
                }
            },
            onRefresh = { render(false) }
        )
        "quickhub" -> FeatureScreens.quickHubScreen(this) { render(false) }
        "playground" -> CosmicStudioCenter.buildAiPlayground(
            act = this,
            onBack = { back() },
            onSendToChat = { prompt -> if (sendChat(prompt)) go("chat") },
            onRefresh = { render(false) }
        )
        "promptstudio" -> CosmicStudioCenter.buildPromptStudio(
            act = this,
            onBack = { back() },
            onSendToChat = { prompt -> if (sendChat(prompt)) go("chat") },
            onRefresh = { render(false) }
        )
        "studio_automation" -> CosmicStudioTools.buildAutomation(
            act = this,
            onBack = { back() },
            onOpenRoutines = { go("routines") },
            onRefresh = { render(false) }
        )
        "studio_logs" -> CosmicStudioTools.buildLogs(
            act = this,
            onBack = { back() },
            onRefresh = { render(false) }
        )
        "appinspector" -> CosmicStudioTools.buildApkBuilder(
            act = this,
            onBack = { back() },
            onNavigate = { dest -> go(dest) },
            onRefresh = { render(false) }
        )
        "studio_web" -> studioScreen()
        "setupguides" -> CosmicWorkspaceCenter.buildSetupVideos(
            ctx = this,
            onBack = { back() },
            onNavigate = { dest -> go(dest) },
            onOpenBrowserUrl = { url ->
                WebAgent.userLoad(url)
                toast("Opening video guide in ULTRON Browser…")
            }
        )
        else -> home()
    }

    // ---------------- avatar ----------------
    private fun avatarView(round: Boolean): View {
        val bm = Chars.activeFile(this)?.let { Chars.thumb(it) }
        return ImageView(this).apply {
            if (bm != null) setImageBitmap(bm) else setImageResource(R.drawable.face)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                if (round) shape = GradientDrawable.OVAL else cornerRadius = dp(20).toFloat()
                setColor(0xFF270006.toInt()); setStroke(dp(2), Th.ac)
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true
        }
    }

    // ---------------- home: sirf mic button ----------------
    private fun micButton(): View {
        val on = Brain.active
        val f = FrameLayout(this)
        val ring = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(3), if (on) 0xFF34D399.toInt() else 0xFFFF4652.toInt()) }
            alpha = 0f
        }
        f.addView(ring, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
        val btn = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                if (on) intArrayOf(0xFF34D399.toInt(), 0xFF047857.toInt()) else intArrayOf(0xFFFF4652.toInt(), 0xFFD00018.toInt())
            ).apply { shape = GradientDrawable.OVAL; setStroke(dp(2), 0xFFFFE4E6.toInt()) }
            elevation = dp(10).toFloat()
            setOnClickListener { power() }
        }
        btn.addView(iv(if (on) "wave" else "mic", -1), FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
        f.addView(btn, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
        if (on) {
            ringAnim = ObjectAnimator.ofPropertyValuesHolder(ring,
                PropertyValuesHolder.ofFloat("scaleX", 1f, 1.5f), PropertyValuesHolder.ofFloat("scaleY", 1f, 1.5f),
                PropertyValuesHolder.ofFloat("alpha", 0.8f, 0f)).apply {
                duration = 1400; repeatCount = ObjectAnimator.INFINITE; start()
            }
        }
        return f
    }

    private fun home(): View {
        val f = FrameLayout(this)
        val controls = lin(false).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        controls.put(circleIcon("camera", 44) {
            try { startActivityForResult(Intent("android.media.action.IMAGE_CAPTURE"), 9) }
            catch (_: Exception) { toast("Camera app nahi mili") }
        }, dp(48), dp(48), r = 24)
        val holder = FrameLayout(this)
        holder.addView(micButton(), FrameLayout.LayoutParams(-1, -1))
        micHolder = holder
        controls.put(holder, dp(92), dp(92), l = 8, r = 8)
        controls.put(circleIcon("image", 44) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 8)
        }, dp(48), dp(48), l = 24)
        f.addView(controls, FrameLayout.LayoutParams(-1, dp(108), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12) })
        return f
    }

    // ---------------- chat ----------------
    private fun bubble(into: LinearLayout, mine: Boolean, t: String) {
        val v = tv(t, if (landscapeUi()) 12.5f else 15f, if (mine) -1 else Th.text).apply {
            setPadding(dp(if (landscapeUi()) 8 else 12), dp(if (landscapeUi()) 5 else 8), dp(if (landscapeUi()) 8 else 12), dp(if (landscapeUi()) 5 else 8))
            maxWidth = dp(if (landscapeUi()) 520 else 290)
            if (landscapeUi()) { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
            background = if (mine) shape(0xFFB00012.toInt(), 16, Th.ac, 0) else glass(16)
        }
        into.addView(v, LinearLayout.LayoutParams(-2, -2).apply { gravity = if (mine) Gravity.END else Gravity.START; topMargin = dp(8) })
    }

    private fun inputBar(): View {
        val ib = lin(false).apply { background = glass(28); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(4), dp(8), dp(4)) }
        val et = EditText(this).apply {
            hint = "Type a message to ${name()}..."; setHintTextColor(Th.mut); setTextColor(Th.text)
            background = null; minLines = 1; maxLines = 4
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            if (landscapeUi()) maxLines = 2
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        ib.put(et, 0, -2, 1f)
        val send = { val t = et.text.toString().trim(); if (t.isNotEmpty() && sendChat(t)) et.setText("") }
        et.setOnEditorActionListener { _, _, _ -> send(); true }
        ib.put(circleIcon("send", 44) { send() }, dp(44), dp(44))
        return ib
    }

    private fun chat(): View {
        if (landscapeUi()) {
            val col = lin().apply { setPadding(dp(8), dp(3), dp(8), dp(5)) }
            val recent = lin().apply { gravity = Gravity.BOTTOM; setPadding(dp(8), dp(3), dp(8), dp(3)) }
            chatBox = recent
            chatScroll = null
            val messages = Brain.msgs.takeLast(3)
            if (messages.isEmpty()) bubble(recent, false, "Hello! I'm ${name()}. Bolo, kya karna hai?")
            else messages.forEach { bubble(recent, it.r == "u", it.t.takeLast(420)) }
            col.put(recent, -1, 0, 1f)
            col.put(inputBar(), b = 4)
            return col
        }
        val col = lin()
        val sc = ScrollView(this)
        val box = lin().apply { setPadding(dp(14), dp(6), dp(14), dp(6)) }
        sc.addView(box); chatBox = box; chatScroll = sc
        col.put(sc, -1, 0, 1f)
        refreshChat()
        col.put(inputBar(), l = 14, r = 14, b = 10)
        return col
    }

    private fun refreshChat() {
        val b = chatBox ?: return
        CosmicCoreScreens.populateChatBubbles(
            ctx = this,
            box = b,
            scroll = chatScroll,
            assistantName = name(),
            onSpeak = { txt -> Translator.speak(this, txt, Store.s("lang", "Urdu")) }
        )
    }

    // ---------------- generic rows ----------------
    private fun rowsView(rows: List<Row>, header: View? = null, compact: Boolean = false, rowsPerPage: Int = 0): View {
        if (landscapeUi()) {
            val root = lin()
            val pageSize = if (rowsPerPage > 0) rowsPerPage else if (header == null) 8 else 2
            val pages = ((rows.size + pageSize - 1) / pageSize).coerceAtLeast(1)
            val page = pageByScreen[cur]?.coerceIn(0, pages - 1) ?: 0
            pageByScreen[cur] = page
            if (header != null) {
                header.layoutParams = LinearLayout.LayoutParams(-1, -2)
                root.addView(header)
            }
            val grid = GridLayout(this).apply {
                columnCount = 2
                rowCount = pageSize / 2
                useDefaultMargins = false
                alignmentMode = GridLayout.ALIGN_BOUNDS
                setPadding(dp(7), dp(2), dp(7), dp(2))
            }
            val from = page * pageSize
            val to = minOf(rows.size, from + pageSize)
            for (index in from until to) {
                val r = rows[index]
                val isObsidian = false
                val card = lin(false).apply {
                    background = if (isObsidian) SettingsObsidian.cardBg(radiusPx = dp(14).toFloat()) else glass(12)
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(if (isObsidian) 10 else 7), dp(5), dp(if (isObsidian) 10 else 6), dp(5))
                    elevation = dp(2).toFloat()
                    isFocusable = true
                    isClickable = r.act != null
                }
                card.put(if (isObsidian) FrameLayout(this).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (r.danger) 0xFF3E1418.toInt() else SettingsObsidian.ICON_BG) }
                    addView(IconView(this@MainActivity, r.icon, if (r.danger) 0xFFEF4444.toInt() else SettingsObsidian.ICON_TINT), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                } else badgeIcon(r.icon, 32, r.danger), dp(34), dp(34), r = 8)
                val labels = lin().apply { gravity = Gravity.CENTER_VERTICAL }
                labels.put(tv(r.title, 13f, if (r.danger) 0xFFEF4444.toInt() else if (isObsidian) SettingsObsidian.TEXT_PRIMARY else Th.text, true).apply {
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                if (r.sub.isNotBlank()) labels.put(tv(r.sub, 9.8f, if (isObsidian) SettingsObsidian.TEXT_MUTED else Th.mut).apply {
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                card.put(labels, 0, -2, 1f, l = 6)
                if (r.sw != null) card.put(Switch(this).apply {
                    isChecked = r.sw == true; scaleX = 0.72f; scaleY = 0.72f
                    setOnCheckedChangeListener { _, v -> r.onSw?.invoke(v) }
                }, -2, dp(34), l = 2)
                else if (r.badge != null) card.put(tv(r.badge, 8f, if (r.badge == "ON") 0xFF38E66E.toInt() else if (isObsidian) SettingsObsidian.TEXT_MUTED else Th.mut, true), -2, -2, l = 3)
                else if (r.act != null) card.put(iv("chev", if (isObsidian) SettingsObsidian.TEXT_MUTED else Th.ac), dp(12), dp(12), l = 3)
                r.act?.let { action -> card.setOnClickListener { action() } }
                card.pressFx()
                r.del?.let { action -> card.setOnLongClickListener { action(); true } }
                if (Store.b("anim", true)) {
                    card.alpha = 0f; card.translationY = dp(12).toFloat()
                    card.animate().alpha(1f).translationY(0f).setDuration(260).setStartDelay(((index - from) * 45L).coerceAtMost(260L)).start()
                }
                val lp = GridLayout.LayoutParams(
                    GridLayout.spec((index - from) / 2), GridLayout.spec((index - from) % 2, 1f)
                ).apply { width = 0; height = dp(60); setMargins(dp(3), dp(3), dp(3), dp(3)) }
                grid.addView(card, lp)
            }
            val scroll = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            }
            scroll.addView(grid, -1, -2)
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            if (pages > 1) {
                val nav = lin(false).apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(2), dp(8), dp(3)) }
                nav.put(tv("‹  Previous", 10f, if (page > 0) Th.text else Th.mut, page > 0).apply {
                    gravity = Gravity.CENTER; background = glass(10); setPadding(dp(14), dp(6), dp(14), dp(6))
                    isEnabled = page > 0; setOnClickListener { pageByScreen[cur] = page - 1; render(false) }
                }, -2, dp(30), l = 4, r = 6)
                nav.put(tv("${page + 1} / $pages", 9f, Th.mut, true).apply { gravity = Gravity.CENTER }, -2, dp(30), l = 4, r = 6)
                nav.put(tv("Next  ›", 10f, if (page < pages - 1) Th.text else Th.mut, page < pages - 1).apply {
                    gravity = Gravity.CENTER; background = glass(10); setPadding(dp(14), dp(6), dp(14), dp(6))
                    isEnabled = page < pages - 1; setOnClickListener { pageByScreen[cur] = page + 1; render(false) }
                }, -2, dp(30), l = 6, r = 4)
                root.addView(nav)
            }
            return root
        }
        val sc = ScrollView(this).apply { clipChildren = false; clipToPadding = false }
        val col = lin().apply { setPadding(dp(14), dp(4), dp(14), dp(20)) }
        if (header != null) col.put(header, b = 12)
        rows.forEachIndexed { index, r ->
            val pad = if (compact) 8 else 12
            val iconSize = if (compact) 34 else 42
            val c = lin(false).apply {
                background = glass(if (compact) 13 else 16)
                setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
                gravity = Gravity.CENTER_VERTICAL
                elevation = dp(if (compact) 2 else 3).toFloat()
            }
            c.put(badgeIcon(r.icon, iconSize, r.danger), dp(iconSize), dp(iconSize), r = if (compact) 8 else 12)
            val t = lin()
            t.put(tv(r.title, if (compact) 14f else 15f, if (r.danger) 0xFFEF4444.toInt() else Th.text, true))
            if (r.sub.isNotEmpty()) t.put(tv(r.sub, if (compact) 10.5f else 12f, Th.mut))
            c.put(t, 0, -2, 1f)
            if (r.badge != null) {
                val onB = r.badge == "ON"
                c.put(tv(r.badge, 10f, if (onB) 0xFF22C55E.toInt() else Th.mut, true).apply {
                    background = shape(if (onB) 0x3322C55E else 0x33888888, 9, 0, 0)
                    setPadding(dp(7), dp(3), dp(7), dp(3))
                }, -2, -2, r = 6)
            }
            if (r.sw != null) c.put(Switch(this).apply { isChecked = r.sw == true; setOnCheckedChangeListener { _, v -> r.onSw?.invoke(v) } }, -2, -2)
            else if (r.act != null) c.put(iv("chev", Th.ac), dp(16), dp(16))
            r.act?.let { action -> c.setOnClickListener { action() } }
            r.del?.let { action -> c.setOnLongClickListener { action(); true } }
            col.put(c, b = if (compact) 6 else 9)
            if (Store.b("anim", true)) {
                c.alpha = 0f; c.translationY = dp(8).toFloat()
                c.animate().alpha(1f).translationY(0f).setDuration(190).setStartDelay((index * 24L).coerceAtMost(180L)).start()
            }
        }
        sc.addView(col)
        return sc
    }

    private fun choiceView(opts: List<String>, key: String, def: String): View =
        rowsView(opts.map { o -> Row(if (Store.s(key, def) == o) "check" else "circle", o, act = { Store.put(key, o); render() }) } +
            Row("info", "Badlav agli baar baat shuru hone par lagu hoga"))

    /** Selectable horizontal chips used by Code Studio and other compact choices. */
    private fun chips(items: List<String>, selected: String, maxItems: Int, onPick: (String) -> Unit): View {
        val shown = items.take(maxItems.coerceAtLeast(1))
        val bar = lin(false).apply { gravity = Gravity.CENTER; weightSum = shown.size.toFloat() }
        for (item in shown) {
            val active = item == selected
            val chip = tv(item, 12f, if (active) 0xFFFFFFFF.toInt() else Th.text, active).apply {
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setPadding(dp(5), dp(8), dp(5), dp(8))
                background = if (active) {
                    GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(0xFFFF2638.toInt(), 0xFFB90016.toInt())).apply {
                        cornerRadius = dp(12).toFloat()
                        setStroke(dp(1), 0xFFFF6570.toInt())
                    }
                } else glass(12)
                setOnClickListener { onPick(item) }
            }
            bar.put(chip, 0, dp(42), 1f, l = 3, r = 3)
        }
        return bar
    }

    // ---------------- features / explore ----------------
    private fun features(): View {
        if (landscapeUi()) return rowsView(tiles.map { t ->
            Row(t.icon, t.title, t.sub, act = { openDest(t.dest) })
        }, compact = true)
        val sc = ScrollView(this).apply { clipChildren = false; clipToPadding = false }
        val col = lin().apply { setPadding(dp(14), 0, dp(14), dp(20)) }
        val hero = lin(false).apply { background = glass(18); setPadding(dp(16), dp(16), dp(16), dp(16)); gravity = Gravity.CENTER_VERTICAL; elevation = dp(4).toFloat() }
        val ht = lin()
        ht.put(tv("Unlock the Power of ${name()}", 18f, Th.text, true))
        ht.put(tv("Explore amazing features with your AI companion", 12f, Th.mut), t = 4, b = 8)
        ht.put(tv("Explore All", 13f, -1, true).apply {
            gravity = Gravity.CENTER; background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFFFF1E2D.toInt(), 0xFFD00018.toInt())).apply { cornerRadius = dp(20).toFloat() }
            setPadding(dp(16), dp(8), dp(16), dp(8)); setOnClickListener { tab("explore") }
        }, -2)
        hero.put(ht, 0, -2, 1f)
        hero.put(avatarView(true), dp(76), dp(76))
        col.put(hero, b = 12)
        for (i in tiles.indices step 3) {
            val row = lin(false)
            for (j in i until minOf(i + 3, tiles.size)) {
                val t = tiles[j]
                val c = lin().apply { gravity = Gravity.CENTER; background = glass(16); setPadding(dp(4), dp(10), dp(4), dp(10)); elevation = dp(3).toFloat(); setOnClickListener { openDest(t.dest) } }
                c.put(badgeIcon(t.icon, 46), dp(46), dp(46), b = 6)
                c.addView(tv(t.title, 13f, Th.text, true).apply { gravity = Gravity.CENTER })
                c.addView(tv(t.sub, 10f, Th.mut).apply { gravity = Gravity.CENTER })
                row.put(c, 0, dp(112), 1f, l = 4, r = 4)
            }
            col.put(row, b = 10)
        }
        sc.addView(col)
        return sc
    }

    private fun section(col: LinearLayout, title: String, all: () -> Unit) {
        val r = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
        r.put(tv(title, 17f, Th.text, true), 0, -2, 1f)
        r.put(tv("View All", 12f, Th.ac, true).apply { setOnClickListener { all() }; setPadding(dp(8), dp(4), dp(8), dp(4)) })
        col.put(r, t = 16, b = 8)
    }

    private fun explore(): View {
        if (landscapeUi()) return rowsView(tiles.map { t ->
            Row(t.icon, t.title, t.sub, act = { openDest(t.dest) })
        }, compact = true)
        val sc = ScrollView(this).apply { clipChildren = false; clipToPadding = false }
        val col = lin().apply { setPadding(dp(14), 0, dp(14), dp(20)) }
        val res = lin()
        val sb = lin(false).apply { background = glass(24); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(2), dp(14), dp(2)) }
        sb.put(iv("search", Th.ac), dp(20), dp(20), r = 8)
        val et = EditText(this).apply { hint = "Search features..."; setHintTextColor(Th.mut); setTextColor(Th.text); background = null; setSingleLine() }
        et.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                res.removeAllViews()
                val q = s.toString().trim()
                if (q.isEmpty()) return
                for (t in tiles) if (t.title.contains(q, true) || t.sub.contains(q, true))
                    res.put(tv("${t.title} - ${t.sub}", 14f).apply {
                        background = glass(12); setPadding(dp(12), dp(10), dp(12), dp(10)); setOnClickListener { openDest(t.dest) }
                    }, t = 6)
            }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        sb.put(et, 0, -2, 1f)
        col.put(sb, b = 6)
        col.put(res)

        section(col, "Discover ${name()}") { tab("features") }
        val hero = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF3A0008.toInt(), 0xFFD00018.toInt())).apply { cornerRadius = dp(18).toFloat(); setStroke(dp(1), Th.ac) }
            setPadding(dp(16), dp(22), dp(16), dp(22)); minimumHeight = dp(140); elevation = dp(4).toFloat()
        }
        val hl = lin()
        hl.put(tv("Meet Your AI Companion", 17f, -1, true))
        hl.put(tv("A smarter, kinder\nand more helpful AI", 12f, 0xFFD8CCFF.toInt()), t = 4)
        hero.addView(hl, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL))
        hero.addView(ImageView(this).apply { setImageResource(R.drawable.bust); scaleType = ImageView.ScaleType.FIT_END },
            FrameLayout.LayoutParams(dp(150), dp(120), Gravity.END or Gravity.BOTTOM))
        hero.addView(circleIcon("play", 52) { tab("home"); power() }, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.END or Gravity.CENTER_VERTICAL))
        col.put(hero)

        section(col, "Suggested Interactions") { tab("features") }
        val chips = lin(false)
        val sug = listOf(Triple("book", "Tell me a story", "Mujhe ek chhoti si kahani sunao"),
            Triple("bolt", "Give me advice", "Mujhe zindagi ke liye ek achhi salah do"),
            Triple("star", "Show me more", "Batao ULTRON mere phone par kya-kya kar sakta hai?"))
        for ((ic, lab, p) in sug) {
            val chip = lin().apply { gravity = Gravity.CENTER; background = glass(14); setPadding(dp(4), dp(12), dp(4), dp(12)); setOnClickListener { suggest(p) } }
            chip.put(iv(ic, Th.ac), dp(22), dp(22), b = 4)
            chip.addView(tv(lab, 11f, Th.text, true).apply { gravity = Gravity.CENTER })
            chips.put(chip, 0, -2, 1f, l = 3, r = 3)
        }
        col.put(chips)

        section(col, "Featured Experiences") { tab("features") }
        val feat = lin(false)
        val fe = listOf(
            Triple("Fantasy World", intArrayOf(0xFF1E3A8A.toInt(), 0xFFB00012.toInt()), "Chalo ek Fantasy World role-play adventure shuru karte hain. Tum meri guide bano."),
            Triple("Battle Arena", intArrayOf(0xFF450A0A.toInt(), 0xFFDC2626.toInt()), "Chalo ek Battle Arena wala role-play khelte hain. Tum arena ki commentator bano."),
            Triple("Dream Journey", intArrayOf(0xFF4C1D95.toInt(), 0xFFEC4899.toInt()), "Chalo ek Dream Journey par chalte hain, ek sapno wali kahani banate hain."))
        for ((n, cs, p) in fe) feat.put(tv(n, 13f, -1, true).apply {
            gravity = Gravity.BOTTOM; setPadding(dp(8), 0, dp(8), dp(8)); elevation = dp(3).toFloat()
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, cs).apply { cornerRadius = dp(14).toFloat(); setStroke(dp(1), 0x66FFFFFF) }
            setOnClickListener { suggest(p) }
        }, 0, dp(96), 1f, l = 3, r = 3)
        col.put(feat)
        sc.addView(col)
        return sc
    }

    // ---------------- profile ----------------
    private fun profile(): View {
        val head = lin().apply { gravity = Gravity.CENTER_HORIZONTAL }
        head.put(avatarView(true), dp(104), dp(104), t = 4)
        head.put(tv("${name()}", 22f, Th.text, true).apply { gravity = Gravity.CENTER }, t = 8)
        head.put(tv("Your AI Companion", 13f, Th.mut).apply { gravity = Gravity.CENTER })
        head.put(tv("Edit Profile", 13f, Th.text, true).apply {
            gravity = Gravity.CENTER; background = glass(16); setPadding(dp(22), dp(7), dp(22), dp(7)); setOnClickListener { editProfile() }
        }, -2, t = 8, b = 12)
        val info = lin().apply { background = glass(16); setPadding(dp(14), dp(12), dp(14), dp(2)) }
        fun cell(ic: String, l: String, v: String): LinearLayout {
            val r = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
            r.put(badgeIcon(ic, 30), dp(30), dp(30), r = 8)
            val t = lin(); t.put(tv(l, 13f, Th.text, true)); t.put(tv(v, 11f, Th.mut))
            r.put(t, 0, -2, 1f)
            return r
        }
        fun pair(a: LinearLayout, b: LinearLayout) { val r = lin(false); r.put(a, 0, -2, 1f); r.put(b, 0, -2, 1f); info.put(r, b = 10) }
        pair(cell("key", "Account ID", Store.s("id")), cell("sparkle", "AI Personality", Store.s("persona", "Professional")))
        pair(cell("clock", "Member Since", Store.s("since")), cell("globe", "Language", Store.s("lang", "Urdu")))
        pair(cell("check", "Status", "Active"), cell("info", "Version", "v${ver()}"))
        head.put(info)
        return rowsView(listOf(
            Row("sparkle", "Personalization", "Customize your experience", act = { go("personal") }),
            Row("shield", "Privacy & Security", "Manage your data", act = { go("privacy") }),
            Row("gear", "Account Management", "Settings & Control", act = { go("settings") }),
            Row("power", "Reset App", "Sab local data mitao", danger = true, act = {
                confirm("Saari memory, chats aur settings mit jayengi. Pakka?") {
                    Brain.stop(); Store.resetAll(); stack.clear(); cur = "home"; render()
                }
            })), head)
    }

    private fun editProfile() {
        val box = lin().apply { setPadding(dp(20), dp(8), dp(20), 0) }
        val a = EditText(this).apply { hint = "Tumhara naam"; setText(Store.s("user")) }
        val b = EditText(this).apply { hint = "Assistant ka naam"; setText(name()) }
        box.addView(a); box.addView(b)
        AlertDialog.Builder(this).setTitle("Edit Profile").setView(box)
            .setPositiveButton("Save") { _, _ ->
                Store.put("user", a.text.toString().trim())
                val n = b.text.toString().trim(); if (n.isNotEmpty()) Store.put("name", n)
                render()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun avatarScreen(): View {
        val head = lin().apply { gravity = Gravity.CENTER_HORIZONTAL }
        head.put(avatarView(true), dp(120), dp(120), t = 4, b = 6)
        head.put(tv("${name()} ka look", 13f, Th.mut).apply { gravity = Gravity.CENTER })
        return rowsView(listOf(
            Row("user", "Add / Change Character", "Gallery se apna character import karo", act = {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 7)
            }),
            Row("grid", "Character Library", "Saved characters mein se select karo", act = { go("characters") }),
            Row("sliders", "Adjust Character", "Zoom, jagah, hont aur background hatana", act = { go("charedit") }),
            Row("smile", "Aankhen jhapakna", "Default character par eye blink", sw = Store.b("blink", true), onSw = { Store.put("blink", it) }),
            Row("volume", "Speaker / lip sync", "AI bolay to robot grille audio ke saath move kare", sw = Store.b("lip", true), onSw = { Store.put("lip", it) }),
            Row("back", "Default character", "Original ULTRON character wapas", act = {
                Chars.select("")
                File(filesDir, "avatar.png").delete()
                render()
            })), head)
    }

    private fun charactersScreen(): View {
        val rows = ArrayList<Row>()
        val none = Chars.activeName().isBlank() && !File(filesDir, "avatar.png").exists()
        rows.add(Row("smile", "Default ULTRON Character", "Original built-in character", badge = if (none) "ON" else null,
            act = { Chars.select(""); File(filesDir, "avatar.png").delete(); render() }))
        val files = Chars.list(this)
        files.forEachIndexed { index, file ->
            val selected = Chars.activeName() == file.name
            val date = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(file.lastModified()))
            rows.add(Row("user", "Custom Character ${index + 1}", date, badge = if (selected) "ON" else null,
                act = { Chars.select(file.name); render() },
                del = { confirm("Is character ko library se delete karun?") { Chars.delete(this, file); render() } }))
        }
        if (files.isEmpty()) rows.add(Row("info", "Abhi koi custom character nahi", "Add / Change Character se gallery image import karo"))
        rows.add(Row("info", "Character images", "Long press karke custom character delete karo"))
        return rowsView(rows, compact = true)
    }

    private fun charEdit(): View {
        if (landscapeUi()) {
            val file = Chars.activeFile(this)
            val c = Chars.cfg()
            val root = lin(false).apply { setPadding(dp(8), dp(4), dp(8), dp(4)) }
            val preview = FrameLayout(this).apply {
                background = shape(0x22000000, 14, Th.ac, 1)
                outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true
            }
            preview.addView(CharView(this), FrameLayout.LayoutParams(-1, -1))
            root.put(preview, 0, -1, 0.36f, r = 6)
            val controls = lin().apply { setPadding(dp(3), dp(1), dp(3), dp(1)) }
            fun sliderRow(label: String, lo: Int, hi: Int, value: Int, show: (Int) -> String, set: (Int) -> Unit) {
                val row = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
                val text = tv("$label ${show(value)}", 8.5f, Th.text, true)
                row.put(text, dp(82))
                row.put(SeekBar(this@MainActivity).apply {
                    max = hi - lo; progress = (value - lo).coerceIn(0, hi - lo)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, user: Boolean) {
                            if (!user) return
                            val actual = progress + lo; set(actual); Chars.saveCfg(c); text.text = "$label ${show(actual)}"
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }, 0, dp(27), 1f)
                controls.put(row, b = 1)
            }
            if (file == null) controls.put(tv("Built-in ULTRON robot selected", 10f, Th.mut, true), b = 4)
            sliderRow("Zoom", 50, 250, (c.zoom * 100).toInt(), { "$it%" }) { c.zoom = it / 100f }
            sliderRow("Left / Right", -50, 50, (c.ox * 100).toInt(), { "$it" }) { c.ox = it / 100f }
            sliderRow("Up / Down", -50, 50, (c.oy * 100).toInt(), { "$it" }) { c.oy = it / 100f }
            val lip = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
            lip.put(tv("Speaker / lip-sync", 8.5f, Th.text, true), 0, -2, 1f)
            lip.put(Switch(this).apply { isChecked = Store.b("lip", true); scaleX = 0.7f; scaleY = 0.7f
                setOnCheckedChangeListener { _, value -> Store.put("lip", value) }
            }, -2, dp(28))
            controls.put(lip, b = 1)
            sliderRow("Mouth X", 0, 100, (c.mx * 100).toInt(), { "$it" }) { c.mx = it / 100f }
            sliderRow("Mouth Y", 0, 100, (c.my * 100).toInt(), { "$it" }) { c.my = it / 100f }
            sliderRow("Mouth size", 1, 15, (c.ms * 200).toInt().coerceIn(1, 15), { "$it" }) { c.ms = it / 200f }
            val actions = lin(false)
            fun smallAction(label: String, action: () -> Unit) {
                actions.put(tv(label, 8f, Th.text, true).apply {
                    gravity = Gravity.CENTER; background = glass(8); setPadding(dp(5), dp(5), dp(5), dp(5)); setOnClickListener { action() }
                }, 0, dp(28), 1f, l = 2, r = 2)
            }
            smallAction("Reset") { Chars.saveCfg(Chars.C()); Store.put("lip", true); render(false) }
            smallAction("Remove BG") {
                if (file == null) toast("Built-in image ka background transparent hi hai") else Thread {
                    val result = try { Chars.removeBg(this, file) } catch (_: Throwable) { null }
                    hd.post { toast(if (result == null) "Background nahi hat saka" else "Background hata diya"); render(false) }
                }.start()
            }
            controls.put(actions, t = 2)
            root.put(controls, 0, -1, 0.64f, l = 6)
            return root
        }
        val sc = ScrollView(this).apply { clipChildren = false; clipToPadding = false }
        val col = lin().apply { setPadding(dp(14), dp(4), dp(14), dp(24)) }
        sc.addView(col)
        val f = Chars.activeFile(this)
        if (f == null) {
            col.put(tv("Abhi default ULTRON character chuna hua hai. Pehle Add / Change Character se apna character import karo ya Library se chuno.", 13f, Th.mut))
            return sc
        }
        val c = Chars.cfg()
        val pv = FrameLayout(this).apply {
            background = shape(0x22000000, 16, Th.ac, 1)
            outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true
        }
        pv.addView(CharView(this), FrameLayout.LayoutParams(-1, -1))
        col.put(pv, -1, dp(300), b = 10)

        fun slider(label: String, lo: Int, hi: Int, cur: Int, show: (Int) -> String, set: (Int) -> Unit) {
            val lab = tv("$label: ${show(cur)}", 12f, Th.text, true)
            col.put(lab, t = 4)
            col.put(SeekBar(this).apply {
                this.max = hi - lo; progress = (cur - lo).coerceIn(0, hi - lo)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) {
                        if (!u) return
                        set(p + lo); Chars.saveCfg(c)
                        lab.text = "$label: ${show(p + lo)}"
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }, b = 4)
        }
        fun btn(t: String, click: () -> Unit) {
            col.put(tv(t, 13f, Th.text, true).apply {
                gravity = Gravity.CENTER; background = glass(14); setPadding(dp(12), dp(11), dp(12), dp(11))
                setOnClickListener { click() }
            }, t = 6)
        }
        slider("Zoom", 50, 250, (c.zoom * 100).toInt(), { "$it%" }) { c.zoom = it / 100f }
        slider("Left / Right", -50, 50, (c.ox * 100).toInt(), { "$it" }) { c.ox = it / 100f }
        slider("Up / Down", -50, 50, (c.oy * 100).toInt(), { "$it" }) { c.oy = it / 100f }
        col.put(tv("Hont (optional): agar character ke hont awaaz ke saath hilane hain to ON karo aur hont ki jagah set karo.", 11f, Th.mut), t = 10, b = 2)
        val sw = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
        sw.put(tv("Hont awaaz ke saath hilen", 13f, Th.text, true), 0, -2, 1f)
        sw.put(Switch(this).apply { isChecked = c.mouth; setOnCheckedChangeListener { _, v -> c.mouth = v; Chars.saveCfg(c) } })
        col.put(sw, b = 4)
        slider("Hont: Left / Right", 0, 100, (c.mx * 100).toInt(), { "$it" }) { c.mx = it / 100f }
        slider("Hont: Upar / Neeche", 0, 100, (c.my * 100).toInt(), { "$it" }) { c.my = it / 100f }
        slider("Hont: Size", 1, 15, (c.ms * 200).toInt().coerceIn(1, 15), { "$it" }) { c.ms = it / 200f }
        btn("Background hatao (ek rang wala background)") {
            toast("Ho raha hai, thoda intezar karo...")
            Thread {
                val r = try { Chars.removeBg(this, f) } catch (_: Throwable) { null }
                hd.post { if (r == null) toast("Background nahi hat saka") else render(false) }
            }.start()
        }
        if (Chars.hasOrig(f)) btn("Asli image wapas") {
            val r = try { Chars.restoreOrig(this, f) } catch (_: Throwable) { null }
            if (r == null) toast("Asli image nahi mili") else render(false)
        }
        btn("Adjustment reset") { Chars.saveCfg(Chars.C()); render(false) }
        return sc
    }

    // ---------------- memory ----------------
    private fun memory(): View {
        val head = lin()
        val on = Store.b("memory", true)
        val top = lin(false).apply { gravity = Gravity.CENTER_VERTICAL; background = glass(12); setPadding(dp(10), dp(3), dp(10), dp(3)) }
        top.put(iv("brain", 0xFFFF4652.toInt()), dp(32), dp(32), r = 10)
        val t = lin().apply { gravity = Gravity.CENTER_VERTICAL }
        val r = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
        r.put(tv("Memory Status: ", 11.5f, Th.mut), -2)
        r.put(tv(if (on) "Enabled" else "Disabled", 14f, if (on) 0xFF22C55E.toInt() else 0xFFEF4444.toInt(), true), -2)
        t.put(r)
        t.put(tv(if (on) "Lambi yaaddasht aur meri diary active aur mehfooz hain." else "Naye chats save nahi honge.", 9.5f, Th.mut))
        top.put(t, 0, -2, 1f)
        top.put(Switch(this).apply { isChecked = on; setOnCheckedChangeListener { _, v -> Store.put("memory", v); render() } }, -2, -2)
        head.put(top, -1, dp(46), b = 4)

        // Bade, animated number tiles (0 se ginti tak chalte hain)
        val tiles = lin(false)
        fun tile(value: Int, label: String, col: Int, suffix: String = ""): LinearLayout {
            val num = tv("0$suffix", 24f, col, true).apply { gravity = Gravity.CENTER }
            val box = lin().apply { gravity = Gravity.CENTER; background = glass(12); setPadding(dp(3), dp(4), dp(3), dp(4)) }
            box.addView(num)
            box.addView(tv(label, 10f, Th.mut).apply { gravity = Gravity.CENTER; maxLines = 1 })
            if (Store.b("anim", true)) {
                android.animation.ValueAnimator.ofInt(0, value).apply {
                    duration = 900
                    addUpdateListener { num.text = "${it.animatedValue}$suffix" }
                    start()
                }
                box.alpha = 0f; box.scaleX = 0.88f; box.scaleY = 0.88f
                box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320).start()
            } else num.text = "$value$suffix"
            return box
        }
        val kb = (Store.bytes() / 1024).toInt()
        tiles.put(tile(Store.chatCount(), "Conversations", 0xFFFF6B76.toInt()), 0, -1, 1f, r = 4)
        tiles.put(tile(Store.facts().size, "Yaadein", 0xFFFFC857.toInt()), 0, -1, 1f, r = 4)
        tiles.put(tile(Mind.notes().size, "Meri diary", 0xFF63C7FF.toInt()), 0, -1, 1f, r = 4)
        tiles.put(tile(Mind.projects().size, "Projects", 0xFF7CFFB2.toInt()), 0, -1, 1f, r = 4)
        tiles.put(tile(kb, "Used", 0xFFE4E4E4.toInt(), " KB"), 0, -1, 1f)
        head.put(tiles, -1, dp(66), b = 4)

        val mission = Mind.activeMission()
        return rowsView(listOf(
            Row("star", "Lambi yaaddasht (Facts)", "${Store.facts().size} yaadein jo ULTRON hamesha yaad rakhti hai", act = { go("facts") }),
            Row("brain", "ULTRON ki apni yaaddasht", "${Mind.notes().size} diary notes: sabaq, faislay, khayal", act = { go("mind") }),
            Row("sparkle", "Projects ki yaaddasht", "${Mind.projects().size} banaye huay projects", act = { go("projmem") }),
            Row("bolt", "Active Mission", if (mission != null) mission.optString("title") else "Koi mission nahi (bade kaam khud chhote steps mein bantte hain)", act = { missionDialog() }),
            Row("chat", "Conversation Memory", "Past chats & context", act = { go("history") }),
            Row("sparkle", "Personalization Memory", "Your preferences", act = { go("personal") }),
            Row("copy", "Backup abhi banao", "Andar 7 backup + Downloads/ULTRON_backup.json", act = {
                toast("Backup ban raha hai...")
                Thread { val m = Backup.backupNow(applicationContext); hd.post { toast(m) } }.start()
            }),
            Row("clock", "Backup se wapas lao", "${Backup.internalFiles(this).size} backup maujood", act = { restoreDialog() }),
            Row("clock", "Auto backup (har 12 ghante)", "Chupke se naya backup", sw = Store.b("autobackup", true), onSw = { Store.put("autobackup", it) }),
            Row("trash", "Clear Memory", "Yaadein, chats, meri diary, projects mitao (backups bache rahenge)", danger = true, act = {
                confirm("Saari yaaddasht, chats, diary aur projects ki yaaddasht mit jayengi. Backup files bachi rahengi. Pakka?") { Store.clearMemory(); render() }
            })), head, rowsPerPage = 4)
    }

    private fun missionDialog() {
        AlertDialog.Builder(this).setTitle("Active Mission").setMessage(Mind.missionStatus())
            .setPositiveButton("Theek hai", null)
            .setNeutralButton("Mission radd karo") { _, _ -> toast(Mind.missionCancel()); render(false) }.show()
    }

    private fun restoreDialog() {
        val files = Backup.internalFiles(this)
        val names = ArrayList<String>(files.map { Backup.label(it) })
        names.add("Downloads/ULTRON_backup.json se")
        AlertDialog.Builder(this).setTitle("Backup chuno").setItems(names.toTypedArray()) { _, i ->
            confirm("Maujooda data is backup se badal jayega (pehle ek safety backup ban jata hai). Pakka?") {
                Thread {
                    val m = if (i < files.size) Backup.restore(applicationContext, files[i]) else Backup.restoreFromDownloads(applicationContext)
                    hd.post { toast(m); render(false) }
                }.start()
            }
        }.setNegativeButton("Band", null).show()
    }

    private fun mindScreen(): View {
        val fmt = java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.getDefault())
        val notes = Mind.notes()
        val rows = if (notes.isEmpty()) listOf(Row("info", "Abhi diary khali hai", "ULTRON kuch seekhe ya faisla le to yahan khud likhegi"))
        else notes.mapIndexed { i, n ->
            Row("star", n.text.take(70), "${n.kind} | ${fmt.format(java.util.Date(n.ts))}  (dabao = poora, dabaye rakho = hatao)",
                act = { AlertDialog.Builder(this).setTitle(n.kind).setMessage(n.text).setPositiveButton("Theek hai", null).show() },
                del = { confirm("Ye note hata dun?") { Mind.delNote(i); render(false) } })
        }
        return rowsView(rows)
    }

    private fun projMemScreen(): View {
        val fmt = java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.getDefault())
        val l = Mind.projects()
        val rows = if (l.isEmpty()) listOf(Row("info", "Abhi koi project nahi", "Website ya project banaye ge to yahan darj hoga"))
        else l.map { o ->
            Row("sparkle", o.optString("name"), "${o.optString("kind")} | ${fmt.format(java.util.Date(o.optLong("ts")))} | ${o.optString("summary").take(60)}",
                act = { AlertDialog.Builder(this).setTitle(o.optString("name")).setMessage(o.optString("summary")).setPositiveButton("Theek hai", null).show() })
        }
        return rowsView(rows)
    }

    private fun facts(): View {
        val rows = ArrayList<Row>()
        rows.add(Row("plus", "Nayi baat jodo", "Khud yaad karwao", act = { ask("Kya yaad rakhun?", "") { if (it.isNotEmpty()) { Store.addFact(it); render() } } }))
        Store.facts().forEachIndexed { i, f -> rows.add(Row("star", f, "Delete ke liye tap karo", act = { confirm("Ye hata dun?\n\n$f") { Store.delFact(i); render() } })) }
        return rowsView(rows)
    }

    private fun personal(): View = rowsView(listOf(
        Row("sparkle", "AI Personality", Store.s("persona", "Professional"), act = { go("persona") }),
        Row("brain", "Operating style", "Professional / neutral", act = { go("mood") }),
        Row("globe", "Language", Store.s("lang", "Urdu"), act = { go("language") }),
        Row("chat", "Reply style", Store.s("style", "Short"), act = { go("chatpref") }),
        Row("smile", "Tumhara naam", Store.s("user").ifEmpty { "Set nahi" }, act = { ask("Tumhara naam", Store.s("user")) { Store.put("user", it); render() } })))

    // ---------------- history ----------------
    private fun history(): View {
        val a = Store.chats()
        val rows = ArrayList<Row>()
        for (i in a.length() - 1 downTo 0) {
            val c = a.getJSONObject(i)
            val n = c.getJSONArray("msgs").length()
            if (n == 0) continue
            rows.add(Row("chat", c.optString("title", "Chat"), "${fmt(c.optLong("time"))} | $n messages",
                del = { confirm("Ye chat delete karun?") { Store.delChat(i); render() } },
                act = { viewIdx = i; go("viewchat") }))
        }
        if (rows.isEmpty()) rows.add(Row("clock", "Abhi koi chat nahi", "Baat shuru karo, yahan dikhegi"))
        else rows.add(Row("info", "Delete ke liye chat ko dabake rakho"))
        return rowsView(rows)
    }

    private fun viewChat(): View {
        val m = Store.chats().optJSONObject(viewIdx)?.optJSONArray("msgs")
        if (landscapeUi()) {
            val root = lin().apply { setPadding(dp(10), dp(3), dp(10), dp(4)) }
            val total = m?.length() ?: 0
            val perPage = 5
            val pages = ((total + perPage - 1) / perPage).coerceAtLeast(1)
            val key = "viewchat:$viewIdx"
            val page = pageByScreen[key]?.coerceIn(0, pages - 1) ?: (pages - 1)
            pageByScreen[key] = page
            root.put(tv("SAVED CONVERSATION  •  ${page + 1}/$pages", 9.5f, Th.ac, true), b = 4)
            val transcript = buildString {
                if (m != null && total > 0) {
                    val from = page * perPage
                    val endExclusive = minOf(total, from + perPage)
                    for (i in from until endExclusive) {
                        val o = m.optJSONObject(i) ?: continue
                        append(if (o.optString("r") == "u") "YOU: " else "ULTRON: ")
                        append(o.optString("t").replace('\n', ' ').take(150))
                        append("\n\n")
                    }
                }
                if (isBlank()) append("Is conversation mein abhi messages nahi hain.")
            }
            root.put(tv(transcript, 9.6f, Th.text).apply {
                maxLines = 15
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(9), dp(6), dp(9), dp(6))
                background = glass(12)
            }, -1, 0, 1f)
            if (pages > 1) {
                val nav = lin(false).apply { gravity = Gravity.CENTER; setPadding(dp(4), dp(2), dp(4), 0) }
                nav.put(tv("‹ Older", 9f, if (page > 0) Th.text else Th.mut, page > 0).apply {
                    gravity = Gravity.CENTER; background = glass(9); setPadding(dp(14), dp(5), dp(14), dp(5))
                    isEnabled = page > 0; setOnClickListener { pageByScreen[key] = page - 1; render(false) }
                }, -2, dp(29), l = 4, r = 7)
                nav.put(tv("${page + 1} / $pages", 8.5f, Th.mut, true).apply { gravity = Gravity.CENTER }, -2, dp(29))
                nav.put(tv("Newer ›", 9f, if (page < pages - 1) Th.text else Th.mut, page < pages - 1).apply {
                    gravity = Gravity.CENTER; background = glass(9); setPadding(dp(14), dp(5), dp(14), dp(5))
                    isEnabled = page < pages - 1; setOnClickListener { pageByScreen[key] = page + 1; render(false) }
                }, -2, dp(29), l = 7, r = 4)
                root.addView(nav)
            }
            return root
        }
        val sc = ScrollView(this)
        val box = lin().apply { setPadding(dp(14), dp(6), dp(14), dp(14)) }
        sc.addView(box)
        if (m != null) for (i in 0 until m.length()) { val o = m.getJSONObject(i); bubble(box, o.getString("r") == "u", o.getString("t")) }
        return sc
    }

    // ---------------- display ----------------
    private fun display(): View {
        if (landscapeUi()) {
            val root = lin(false).apply { setPadding(dp(8), dp(5), dp(8), dp(5)) }
            val left = lin().apply { setPadding(dp(4), dp(3), dp(4), dp(3)) }
            val right = lin().apply { setPadding(dp(4), dp(3), dp(4), dp(3)) }
            left.put(tv("Theme", 10f, Th.ac, true), b = 3)
            val themes = lin(false)
            for ((label, _) in listOf("Dark" to "moon", "Light" to "sun", "Auto" to "auto")) {
                val active = Store.s("theme", "Dark") == label
                themes.put(tv(label, 9f, Th.text, active).apply {
                    gravity = Gravity.CENTER; background = glass(9, if (active) 0xFFFF5360.toInt() else Th.ac)
                    setPadding(dp(4), dp(6), dp(4), dp(6)); setOnClickListener { Store.put("theme", label); render(false) }
                }, 0, dp(32), 1f, l = 2, r = 2)
            }
            left.put(themes, b = 6)
            left.put(tv("Background", 10f, Th.ac, true), b = 3)
            val backs = lin(false)
            for (i in 0..3) backs.put(View(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, bgD[i]).apply {
                    cornerRadius = dp(8).toFloat(); setStroke(dp(if (Store.i("bg", 0) == i) 2 else 1), if (Store.i("bg", 0) == i) 0xFFFFFFFF.toInt() else Th.ac)
                }
                setOnClickListener { Store.put("bg", i); render(false) }
            }, 0, dp(32), 1f, l = 2, r = 2)
            left.put(backs, b = 6)
            val bv = Store.i("bright", 70).let { if (it < 0) 70 else it }
            val bl = tv("$bv%", 9f, Th.mut)
            val br = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
            br.put(tv("Brightness", 9f, Th.text, true), -2)
            br.put(SeekBar(this).apply {
                max = 100; progress = bv
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, value: Int, user: Boolean) {
                        if (user) { Store.put("bright", value); bl.text = "$value%"; window.attributes = window.attributes.apply { screenBrightness = maxOf(value, 5) / 100f } }
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }, 0, dp(30), 1f, l = 4, r = 4)
            br.put(bl)
            left.put(br, b = 4)
            left.put(tv("Live preview", 9f, Th.ac, true), b = 2)
            val preview = FrameLayout(this).apply { background = glass(9) }
            preview.addView(avatarView(true), FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))
            left.put(preview, -1, dp(58))

            right.put(tv("Animation", 10f, Th.ac, true), b = 3)
            fun toggleRow(label: String, key: String, default: Boolean) {
                val row = lin(false).apply { gravity = Gravity.CENTER_VERTICAL; background = glass(9); setPadding(dp(6), dp(2), dp(5), dp(2)) }
                row.put(tv(label, 9f, Th.text, true), 0, -2, 1f)
                row.put(Switch(this).apply { isChecked = Store.b(key, default); scaleX = 0.72f; scaleY = 0.72f
                    setOnCheckedChangeListener { _, value -> Store.put(key, value) }
                }, -2, dp(30))
                right.put(row, b = 4)
            }
            toggleRow("Background effects", "anim", true)
            toggleRow("Edge glow", "edgeglow", true)
            right.put(tv("Animation style", 10f, Th.ac, true), t = 3, b = 3)
            for (pair in AnimModes.all.chunked(2)) {
                val row = lin(false)
                pair.forEach { mode ->
                    val selected = Store.s("animMode", "Particles") == mode
                    row.put(tv(mode, 8.2f, Th.text, selected).apply {
                        gravity = Gravity.CENTER; background = glass(8, if (selected) 0xFFFF5360.toInt() else Th.ac)
                        setPadding(dp(3), dp(6), dp(3), dp(6)); setOnClickListener { Store.put("animMode", mode); render(false) }
                    }, 0, dp(29), 1f, l = 2, r = 2)
                }
                right.put(row, b = 2)
            }
            root.put(left, 0, -1, 1f, r = 5)
            root.put(right, 0, -1, 1f, l = 5)
            return root
        }
        val sc = ScrollView(this).apply { clipChildren = false; clipToPadding = false }
        val col = lin().apply { setPadding(dp(14), 0, dp(14), dp(20)) }
        col.put(tv("Appearance Theme", 14f, Th.text, true), b = 8)
        val tr = lin(false)
        for ((n, ic) in listOf("Dark" to "moon", "Light" to "sun", "Auto" to "auto")) {
            val on = Store.s("theme", "Dark") == n
            val c = lin().apply {
                gravity = Gravity.CENTER; background = glass(14, if (on) 0xFFFFE4E6.toInt() else Th.ac)
                setPadding(0, dp(14), 0, dp(14)); elevation = dp(3).toFloat(); setOnClickListener { Store.put("theme", n); render() }
            }
            c.put(iv(ic, if (on) 0xFFFFFFFF.toInt() else 0xFFFFE4E6.toInt()), dp(28), dp(28), b = 4)
            c.addView(tv(n, 13f, Th.text, on).apply { gravity = Gravity.CENTER })
            tr.put(c, 0, -2, 1f, l = 4, r = 4)
        }
        col.put(tr, b = 16)

        col.put(tv("Background Style", 14f, Th.text, true), b = 8)
        val br = lin(false)
        for (i in 0..3) {
            val on = Store.i("bg", 0) == i
            br.put(View(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, bgD[i]).apply { cornerRadius = dp(14).toFloat(); setStroke(dp(if (on) 3 else 1), if (on) 0xFFFFFFFF.toInt() else Th.ac) }
                elevation = dp(3).toFloat(); setOnClickListener { Store.put("bg", i); render() }
            }, 0, dp(70), 1f, l = 4, r = 4)
        }
        col.put(br, b = 16)

        val bv = Store.i("bright", 70).let { if (it < 0) 70 else it }
        val bl = tv("$bv%", 13f, Th.mut)
        val bRow = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
        bRow.put(tv("Brightness", 14f, Th.text, true), -2)
        val sb = SeekBar(this).apply {
            max = 100; progress = bv
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    Store.put("bright", p); bl.text = "$p%"
                    window.attributes = window.attributes.apply { screenBrightness = maxOf(p, 5) / 100f }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        bRow.put(sb, 0, -2, 1f, l = 8, r = 8)
        bRow.put(bl)
        col.put(bRow, b = 12)

        val an = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
        an.put(tv("Animation Effects", 14f, Th.text, true), 0, -2, 1f)
        an.put(Switch(this).apply { isChecked = Store.b("anim", true); setOnCheckedChangeListener { _, v -> Store.put("anim", v) } })
        col.put(an, b = 12)

        col.put(tv("Background Animation Style", 14f, Th.text, true), b = 8)
        for (modeSet in AnimModes.all.chunked(2)) {
            val modeRow = lin(false)
            for (mode in modeSet) {
                val selected = Store.s("animMode", "Particles") == mode
                val chip = lin(false).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = glass(12, if (selected) 0xFFFF4652.toInt() else Th.ac)
                    setPadding(dp(9), dp(9), dp(9), dp(9))
                    setOnClickListener { Store.put("animMode", mode); render() }
                }
                chip.put(iv(if (selected) "check" else "sparkle", Th.ac), dp(18), dp(18), r = 7)
                chip.put(tv(mode, 12f, Th.text, selected), 0, -2, 1f)
                modeRow.put(chip, 0, dp(42), 1f, l = 4, r = 4)
            }
            col.put(modeRow, b = 6)
        }

        col.put(tv("Preview", 14f, Th.text, true), t = 8, b = 8)
        val pv = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (Th.dark) bgD[Store.i("bg", 0).coerceIn(0, 3)] else bgL[Store.i("bg", 0).coerceIn(0, 3)]).apply { cornerRadius = dp(16).toFloat(); setStroke(dp(1), Th.ac) }
        }
        pv.addView(avatarView(true), FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER))
        col.put(pv, -1, dp(130))
        sc.addView(col)
        return sc
    }

    // ---------------- settings ----------------
    private fun onOff(b: Boolean) = if (b) "ON" else "OFF"

    private fun chooseSetting(title: String, key: String, current: String, options: List<String>, fallback: String = current) {
        val selected = options.indexOf(Store.s(key, fallback)).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(options.toTypedArray(), selected) { dialog, which ->
                Store.put(key, options[which])
                dialog.dismiss()
                render()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun chooseBackground() {
        val selected = Store.i("bg", 0).coerceIn(0, bgNames.lastIndex)
        AlertDialog.Builder(this).setTitle("Background")
            .setSingleChoiceItems(bgNames.toTypedArray(), selected) { dialog, which ->
                Store.put("bg", which)
                dialog.dismiss()
                render()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun sectionsView(sections: List<Pair<String, List<Row>>>): View {
        if (landscapeUi()) {
            // Every landscape settings screen is paged; no vertical ScrollView is needed.
            // Split long sections into small cards so even large settings groups never run off-screen.
            val sectionPages = ArrayList<Pair<String, List<Row>>>()
            sections.forEach { (title, rows) ->
                val chunks: List<List<Row>> = if (rows.isEmpty()) listOf(emptyList<Row>()) else rows.chunked(5)
                chunks.forEachIndexed { index, chunk ->
                    val suffix = if (chunks.size > 1) "  (${index + 1}/${chunks.size})" else ""
                    sectionPages.add((title + suffix) to chunk)
                }
            }
            val root = lin()
            val perPage = 2
            val pages = ((sectionPages.size + perPage - 1) / perPage).coerceAtLeast(1)
            val page = pageByScreen["sections:$cur"]?.coerceIn(0, pages - 1) ?: 0
            pageByScreen["sections:$cur"] = page
            val easeOut = android.view.animation.DecelerateInterpolator(1.6f)
            val scroll = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            }
            val grid = GridLayout(this).apply {
                columnCount = 2; rowCount = 1; useDefaultMargins = false
                alignmentMode = GridLayout.ALIGN_BOUNDS
                setPadding(dp(8), dp(4), dp(8), dp(8))
            }
            for (idx in page * perPage until minOf(sectionPages.size, (page + 1) * perPage)) {
                val (title, rows) = sectionPages[idx]
                val isObsidian = SettingsObsidian.isSettingsRoute(cur)
                val card = lin().apply {
                    background = if (isObsidian) SettingsObsidian.cardBg(radiusPx = dp(16).toFloat()) else glass(12)
                    setPadding(dp(if (isObsidian) 12 else 8), dp(if (isObsidian) 9 else 5), dp(if (isObsidian) 12 else 8), dp(if (isObsidian) 7 else 5))
                    elevation = dp(2).toFloat()
                }
                if (Store.b("anim", true)) {
                    card.alpha = 0f
                    card.translationY = dp(10).toFloat()
                    card.animate().alpha(1f).translationY(0f).setDuration(220)
                        .setStartDelay(((idx - page * perPage) * 50L).coerceAtLeast(0L))
                        .setInterpolator(easeOut).start()
                }
                val headCol = if (isObsidian) SettingsObsidian.ICON_TINT else Th.ac
                val headBar = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
                headBar.put(tv(title, 11f, headCol, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; letterSpacing = 0.06f }, 0, -2, 1f)
                headBar.put(View(this).apply { setBackgroundColor(if (isObsidian) SettingsObsidian.CRIMSON_STROKE else Th.ac) }, dp(20), dp(2))
                card.put(headBar, b = 5)
                rows.forEachIndexed { rIdx, row ->
                    val line = lin(false).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(44); isFocusable = true; isClickable = row.act != null }
                    line.put(if (isObsidian) FrameLayout(this).apply {
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (row.danger) 0xFF3E1418.toInt() else SettingsObsidian.ICON_BG) }
                        addView(IconView(this@MainActivity, row.icon, if (row.danger) 0xFFEF4444.toInt() else SettingsObsidian.ICON_TINT), FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
                    } else badgeIcon(row.icon, 26, row.danger), dp(28), dp(28), r = 7)
                    val labels = lin().apply { gravity = Gravity.CENTER_VERTICAL }
                    labels.put(tv(row.title, 12f, if (row.danger) 0xFFEF4444.toInt() else if (isObsidian) SettingsObsidian.TEXT_PRIMARY else Th.text, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    if (row.sub.isNotBlank()) labels.put(tv(row.sub, 9.8f, if (isObsidian) SettingsObsidian.TEXT_MUTED else Th.mut).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    line.put(labels, 0, -2, 1f, l = 6)
                    if (row.sw != null) line.put(Switch(this).apply {
                        isChecked = row.sw == true; scaleX = 0.72f; scaleY = 0.72f
                        setOnCheckedChangeListener { _, checked -> row.onSw?.invoke(checked) }
                    }, -2, dp(32), l = 2)
                    else if (row.badge != null) line.put(tv(row.badge, 8.5f, if (row.badge == "ON" || row.badge == "Always ON") 0xFF38E66E.toInt() else if (isObsidian) SettingsObsidian.TEXT_MUTED else Th.mut, true).apply {
                        background = shape(if (row.badge == "ON" || row.badge == "Always ON") 0x2638E66E else 0x26888888, 6, 0, 0)
                        setPadding(dp(6), dp(2), dp(6), dp(2))
                    }, -2, -2, l = 3)
                    else if (row.act != null) line.put(iv("chev", if (isObsidian) SettingsObsidian.TEXT_MUTED else Th.ac), dp(12), dp(12), l = 3)
                    row.act?.let { action -> line.setOnClickListener { action() } }
                    line.pressFx()
                    row.del?.let { action -> line.setOnLongClickListener { action(); true } }
                    if (Store.b("anim", true)) {
                        line.alpha = 0f; line.translationX = dp(10).toFloat()
                        line.animate().alpha(1f).translationX(0f).setDuration(220).setStartDelay((rIdx * 32L).coerceAtMost(180L)).setInterpolator(easeOut).start()
                    }
                    card.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2); bottomMargin = dp(2) })
                    if (rIdx != rows.lastIndex) {
                        card.addView(View(this).apply { setBackgroundColor(if (isObsidian) SettingsObsidian.DIVIDER else 0x1E7A63B8) },
                            LinearLayout.LayoutParams(-1, dp(1)).apply { leftMargin = dp(35) })
                    }
                }
                val lp = GridLayout.LayoutParams(GridLayout.spec(0), GridLayout.spec(idx - page * perPage, 1f)).apply {
                    width = 0; height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    setGravity(Gravity.TOP or Gravity.FILL_HORIZONTAL)
                    setMargins(dp(5), dp(4), dp(5), dp(4))
                }
                grid.addView(card, lp)
            }
            scroll.addView(grid, -1, -2)
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            if (pages > 1) {
                val nav = lin(false).apply { gravity = Gravity.CENTER; setPadding(dp(6), dp(1), dp(6), dp(2)) }
                nav.put(tv("‹  Previous", 9f, if (page > 0) Th.text else Th.mut, page > 0).apply {
                    gravity = Gravity.CENTER; background = glass(9); setPadding(dp(12), dp(4), dp(12), dp(4))
                    isEnabled = page > 0; setOnClickListener { pageByScreen["sections:$cur"] = page - 1; render(false) }
                }, -2, dp(28), l = 4, r = 6)
                nav.put(tv("${page + 1} / $pages", 8.5f, Th.mut, true).apply { gravity = Gravity.CENTER }, -2, dp(28), l = 4, r = 4)
                nav.put(tv("Next  ›", 9f, if (page < pages - 1) Th.text else Th.mut, page < pages - 1).apply {
                    gravity = Gravity.CENTER; background = glass(9); setPadding(dp(12), dp(4), dp(12), dp(4))
                    isEnabled = page < pages - 1; setOnClickListener { pageByScreen["sections:$cur"] = page + 1; render(false) }
                }, -2, dp(28), l = 6, r = 4)
                root.addView(nav)
            }
            return root
        }

        // One compact, wrap-content settings column. No weighted-height children or empty cards.
        val scroll = ScrollView(this).apply {
            clipChildren = false
            clipToPadding = false
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val col = lin().apply { setPadding(dp(12), dp(2), dp(12), dp(14)) }
        var animationIndex = 0

        fun animateIn(view: View) {
            if (!Store.b("anim", true)) return
            view.alpha = 0f
            view.translationY = dp(4).toFloat()
            view.animate().alpha(1f).translationY(0f)
                .setDuration(135)
                .setStartDelay((animationIndex++ * 5L).coerceAtMost(80L))
                .start()
        }

        fun addSection(title: String, rows: List<Row>) {
            val card = lin().apply {
                background = glass(13)
                setPadding(dp(7), dp(5), dp(7), dp(5))
                elevation = dp(1).toFloat()
            }
            val heading = lin(false).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(3), dp(4), dp(3))
            }
            heading.put(tv(title, 10.5f, Th.ac, true), 0, -2, 1f)
            heading.put(View(this).apply {
                setBackgroundColor(if (Th.dark) 0x66FF1E2D else 0x55FF1E2D)
            }, dp(24), dp(1))
            card.addView(heading, LinearLayout.LayoutParams(-1, dp(25)))

            rows.forEachIndexed { index, row ->
                val line = lin(false).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(3), 0, dp(2), 0)
                    minimumHeight = dp(46)
                    isFocusable = true
                    isClickable = row.act != null
                }
                line.put(badgeIcon(row.icon, 26, row.danger), dp(26), dp(26), r = 5)

                val labels = lin().apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                labels.put(tv(row.title, 11f, if (row.danger) 0xFFEF4444.toInt() else Th.text, true).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                if (row.sub.isNotBlank()) labels.put(tv(row.sub, 8.7f, Th.mut).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, t = 1)
                line.put(labels, 0, -2, 1f, l = 8)

                if (row.sw != null) {
                    line.put(Switch(this).apply {
                        isChecked = row.sw == true
                        scaleX = 0.78f
                        scaleY = 0.78f
                        setOnCheckedChangeListener { _, checked -> row.onSw?.invoke(checked) }
                    }, -2, dp(38), l = 2)
                } else if (row.badge != null) {
                    val enabled = row.badge == "ON"
                    line.put(tv(row.badge, 8f, if (enabled) 0xFF22C55E.toInt() else Th.mut, true).apply {
                        background = shape(if (enabled) 0x3322C55E else 0x33888888, 7, 0, 0)
                        setPadding(dp(5), dp(2), dp(5), dp(2))
                    }, r = 3)
                    if (row.act != null) line.put(iv("chev", Th.ac), dp(12), dp(12), l = 3)
                } else if (row.act != null) {
                    line.put(iv("chev", Th.ac), dp(12), dp(12), l = 3)
                }

                row.act?.let { action ->
                    line.setOnClickListener {
                        if (Store.b("anim", true)) {
                            line.animate().cancel()
                            line.animate().scaleX(0.99f).scaleY(0.99f).alpha(0.88f)
                                .setDuration(55).withEndAction {
                                    line.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(75).start()
                                    action()
                                }.start()
                        } else action()
                    }
                }
                row.del?.let { action -> line.setOnLongClickListener { action(); true } }
                // Fixed compact row height prevents a single switch row from stretching into a blank panel.
                card.addView(line, LinearLayout.LayoutParams(-1, dp(48)))
                if (index != rows.lastIndex) {
                    card.addView(View(this).apply {
                        setBackgroundColor(if (Th.dark) 0x1E7A63B8 else 0x187A63B8)
                    }, LinearLayout.LayoutParams(-1, dp(1)).apply { leftMargin = dp(34) })
                }
            }
            col.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            })
            animateIn(card)
        }

        for ((title, rows) in sections) addSection(title, rows)

        // Use the ViewGroup overload. ScrollView.LayoutParams is not publicly constructible in Kotlin.
        scroll.addView(col, -1, -2)
        return scroll
    }

    // ---------------- settings: 6 cards ----------------
    private fun bigCard(icon: String, title: String, sub: String, badge: String?, good: Boolean, thumb: Boolean, dest: String): View {
        val compact = landscapeUi()
        val c = lin(false).apply {
            background = glass(14); gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(if (compact) 6 else 12), dp(if (compact) 5 else 10), dp(if (compact) 6 else 12), dp(if (compact) 5 else 10))
            elevation = dp(3).toFloat(); minimumHeight = dp(if (compact) 62 else 66)
            setOnClickListener { go(dest) }
        }.pressFx()
        c.put(badgeIcon(icon, if (compact) 30 else 46), dp(if (compact) 30 else 46), dp(if (compact) 30 else 46), r = 8)
        val t = lin()
        t.put(tv(title, if (compact) 10.5f else 16f, Th.text, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        t.put(tv(sub, if (compact) 8f else 11.5f, Th.mut).apply { maxLines = if (compact) 1 else 2; ellipsize = android.text.TextUtils.TruncateAt.END }, t = 2)
        c.put(t, 0, -2, 1f)
        if (thumb && !compact) c.put(avatarView(true), dp(40), dp(40), r = 8)
        if (badge != null) c.put(tv(badge, if (compact) 7.5f else 11f, if (good) 0xFF22C55E.toInt() else Th.ac, true).apply {
            background = shape(if (good) 0x2222C55E else 0x22FF1E2D, 12, if (good) 0x6622C55E else 0x66FF4652, 1)
            setPadding(dp(9), dp(4), dp(9), dp(4))
        }, -2, -2, r = 6)
        c.put(iv("chev", Th.ac), dp(16), dp(16))
        return c
    }

    private fun settingsScreen(): View {
        val chShort = if (Updater.channel() == UpdateChannel.STABLE) "Stable" else "Beta"
        return CosmicSettingsCenter.buildMain(
            act = this,
            releaseLabel = Updater.currentReleaseLabel(this),
            versionName = ver(),
            channelShort = chShort,
            onNavigate = { dest -> go(dest) },
            onCheckUpdate = { checkUpdate() }
        )
    }

    private fun testGeminiDirect(key: String) {
        if (key.isBlank()) { toast("Please add a Gemini API key first"); keyDialog(); return }
        val box = lin().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(8)) }
        val spinner = ProgressBar(this).apply { isIndeterminate = true }
        val status = tv("Testing Gemini API connection…", 12f, Th.mut)
        box.put(spinner, dp(28), dp(28), r = 10)
        box.put(status, 0, -2, 1f)
        val dlg = AlertDialog.Builder(this).setTitle("Gemini Connection")
            .setView(box).setNegativeButton("Close", null).create()
        dlg.show()
        Thread {
            val result = try { checkGeminiFull(key) } catch (ex: Exception) { networkError(ex) }
            hd.post {
                if (!isFinishing && dlg.isShowing) {
                    spinner.visibility = View.GONE
                    status.text = result
                }
            }
        }.start()
    }

    private fun testAllApisDirect() {
        val gKey = Store.s("key").trim()
        val oKey = Store.s("or_key").trim()
        if (gKey.isBlank() && oKey.isBlank()) {
            toast("Add Gemini or OpenRouter key first")
            return
        }
        val box = lin().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(8)) }
        val spinner = ProgressBar(this).apply { isIndeterminate = true }
        val status = tv("Testing all configured AI APIs…", 12f, Th.mut)
        box.put(spinner, dp(28), dp(28), r = 10)
        box.put(status, 0, -2, 1f)
        val dlg = AlertDialog.Builder(this).setTitle("AI Providers Health Check")
            .setView(box)
            .setPositiveButton("Diagnostics") { _, _ -> go("diag") }
            .setNegativeButton("Close", null).create()
        dlg.show()
        Thread {
            val sb = StringBuilder()
            if (gKey.isNotBlank()) {
                sb.append("Gemini:\n")
                sb.append(try { checkGeminiFull(gKey) } catch (ex: Exception) { networkError(ex) })
                sb.append("\n\n")
            } else sb.append("Gemini: Not configured\n\n")
            if (oKey.isNotBlank()) {
                sb.append("OpenRouter:\n")
                sb.append(try {
                    val ck = verifyOpenRouterKey(oKey)
                    if (!ck.second) ck.first else testOpenRouterModel(oKey, Store.s("or_model", Llm.DEFAULT_OR_MODEL))
                } catch (ex: Exception) { networkError(ex) })
            } else sb.append("OpenRouter: Not configured")
            hd.post {
                if (!isFinishing && dlg.isShowing) {
                    spinner.visibility = View.GONE
                    status.text = sb.toString().trim()
                }
            }
        }.start()
    }

    private fun setAi(): View = sectionsView(listOf(
        "AI ENGINE & AUTO-FALLBACK" to listOf(
            Row("key", "Gemini API Key", if (Llm.hasGeminiKey()) "Saved **** ${Store.s("key").takeLast(4)}" else "Setup needed • Paste / Test / Save", badge = onOff(Llm.hasGeminiKey()), act = { keyDialog() }),
            Row("globe", "OpenRouter API Key", if (Llm.hasOpenRouterKey()) "Saved **** ${Store.s("or_key").takeLast(4)}" else "Optional backup • Paste / Test", badge = onOff(Llm.hasOpenRouterKey()), act = { openRouterKeyDialog() }),
            Row("sliders", "Primary Chat Engine", "${Store.s("chatProvider", "Gemini")}  •  ${Llm.activeEngineSummary()}", act = {
                chooseSetting("Primary AI Engine", "chatProvider", "Gemini", listOf("Auto", "Gemini", "OpenRouter"), "Auto")
            }),
            Row("bolt", "Auto-Fallback Router", "Switch automatically if one API hits limit", sw = Store.b("auto_fallback", true), onSw = { Store.put("auto_fallback", it) }),
            Row("info", "Test All AI APIs", "Gemini REST, Live & OpenRouter health", act = { go("diag") })),
        "AGENT, MODELS & LANGUAGE" to listOf(
            Row("bolt", "Autonomous Agent Center", if (AgentCore.running) "Running now…" else "Goal → Plan → Tool → Verify", act = { go("agent") }),
            Row("sparkle", "Agent Chat Mode", "Run real tools from typed chat", sw = Store.b("agent_chat", true), onSw = { Store.put("agent_chat", it) }),
            Row("grid", "OpenRouter Model", Store.s("or_model", Llm.DEFAULT_OR_MODEL), act = { browseOpenRouterModels() }),
            Row("globe", "Language", "${Store.s("lang", "Urdu")} • Lock Always ON", act = { chooseSetting("Language", "lang", "Urdu", listOf("Urdu", "Hinglish", "Hindi", "English"), "Urdu") }),
            Row("chat", "Reply Style", Store.s("style", "Short"), act = { go("chatpref") }))))

    private fun setChar(): View = sectionsView(listOf(
        "AVATAR & CHARACTER" to listOf(
            Row("user", "Character", "Add or change avatar", act = { go("avatar") }),
            Row("grid", "Character Library", "Saved avatars", act = { go("characters") }),
            Row("sliders", "Adjust Character", "Zoom, position & alignment", act = { go("charedit") })),
        "VOICE & PROFILE" to listOf(
            Row("volume", "Voice", Store.s("voice", "Aoede"), act = { go("voice") }),
            Row("wave", "Voice Pitch", "${Store.i("pitch", 100)}% • lower = deeper", act = { choosePitch() }),
            Row("smile", "Profile Name", "${Store.s("user").ifEmpty { "Set name" }} • ${name()}", act = { editProfile() }),
            Row("clock", "Save Conversations", "Keep chat memory on device", sw = Store.b("memory", true), onSw = { Store.put("memory", it) }))))

    private fun setLook(): View = sectionsView(listOf(
        "THEME & DISPLAY" to listOf(
            Row("monitor", "Display & Theme", "${Store.s("theme", "Dark")} • ${Store.s("animMode", "Particles")}", act = { go("display") }),
            Row("palette", "Background Style", bgNames[Store.i("bg", 0).coerceIn(0, bgNames.lastIndex)], act = { chooseBackground() })),
        "ANIMATION & MOTION" to listOf(
            Row("sparkle", "UI & Background Animations", "Smooth transitions & effects", sw = Store.b("anim", true), onSw = { Store.put("anim", it) }),
            Row("sliders", "Animation Style", Store.s("animMode", "Particles"), act = { chooseSetting("Animation Style", "animMode", "Particles", AnimModes.all, "Particles") }),
            Row("bolt", "Edge Glow", "Screen glow when listening/speaking", sw = Store.b("edgeglow", true), onSw = { Store.put("edgeglow", it) }))))

    private fun privInfo(): View = rowsView(listOf(
        Row("mic", "Microphone", "Sirf jab tum mic dabao (voice session). Chalte waqt upar notification dikhti hai. Band karte hi band."),
        Row("monitor", "Screen padhna", "Sirf jab tumne koi kaam kaha. Har baar Activity Log mein likha jata hai. Bank, payment aur password apps ki screen kabhi nahi padhti."),
        Row("bell", "Notifications", "WhatsApp/SMS sirf poochne par dekhi jati hain. Peeche se kuch jama nahi hota. WhatsApp Assistant ya Auto-Reply tabhi chalta hai jab tumne use khud ON kiya ho."),
        Row("grid", "Gallery, Contacts, Termux", "Sirf jab kaam mein chahiye (jaise 'meri nayi video upload karo' ya 'Ali ko message bhejo'). Kuch bhi bina wajah nahi."),
        Row("globe", "Gemini ko kya jata hai", "Voice session ki awaaz aur text, aur tool ke natije (jaise screen ka text). Screenshot sirf tab jab tasveer dekhni ho. Google Gemini ki apni policy lagu hoti hai."),
        Row("lock", "Aapke control mein", "Privacy Lock ON karo to ULTRON phone ko haath nahi lagati. Activity Log dekho. Poori tarah rokna ho to Settings > Permissions mein Accessibility aur Notification access band karo.")),
        compact = true)

    private fun privLog(): View {
        val l = Privacy.entries()
        val rows = ArrayList<Row>()
        if (l.isEmpty()) rows.add(Row("info", "Abhi koi entry nahi", "ULTRON ne kuch dekha ya kiya nahi")) else {
            rows.add(Row("trash", "Log saaf karo", danger = true, act = { Privacy.clearLog(); render(false) }))
            for (e in l.take(150)) rows.add(Row("chev", Privacy.label(e.kind) + (if (e.what.isNotEmpty()) " | " + e.what else ""), Privacy.stamp(e.t)))
        }
        return rowsView(rows, compact = true)
    }

    private fun ver(): String = Updater.currentVersion(this)

    private fun askRepo(after: () -> Unit = {}) {
        ask("GitHub repo (owner/naam, khali = default)", Store.s("gh_repo").ifBlank { Updater.DEFAULT_REPO }) {
            val v = it.trim().removePrefix("https://github.com/").removePrefix("http://github.com/").removeSuffix("/").removeSuffix(".git")
            if (v.isBlank()) { Store.put("gh_repo", ""); toast("Default repo: ${Updater.DEFAULT_REPO}"); after() }
            else if (Updater.validRepo(v)) { Store.put("gh_repo", v); toast("Repo save: $v"); after() }
            else toast("Format galat hai. Aisa likho: owner/ULTRON")
        }
    }

    private fun checkUpdate() {
        Updater.check(this, true) { if (!isFinishing && !isDestroyed) render(false) }
    }

    // ---------------- websites ----------------
    private var studioText = ""
    private var studioStack = "Website"
    private var studioRenderAt = 0L

    private fun showJob(j: Coder.Job) {
        val lg = synchronized(j.log) { j.log.takeLast(60).joinToString("\n") }
        AlertDialog.Builder(this).setTitle(j.name.ifBlank { "Project" } + " | " + j.status)
            .setMessage((if (j.summary.isNotBlank()) j.summary + "\n\n" else "") + lg).setPositiveButton("OK", null).show()
    }

    private fun projectMenu(n: String) {
        val items = arrayOf("Chrome / run karo", "Sudhaaro ya badlo (likho kya)", "Dobara test karo", "Pichla version wapas",
            "App banao (PWA)", "APK banao", "Zip Documents mein", "Hatao")
        AlertDialog.Builder(this).setTitle(n).setItems(items) { _, w ->
            when (w) {
                0 -> Thread { val r = Coder.runProject(applicationContext, n); hd.post { toast(r.take(120)) } }.start()
                1 -> ask("Kya badalna ya theek karna hai? (detail mein likho)", "", true) { t ->
                    if (t.isNotBlank()) { toast(Coder.start(applicationContext, t, n, "", "improve")); render(false) }
                }
                2 -> { toast(Coder.start(applicationContext, "", n, "", "retest")); render(false) }
                3 -> toast(if (Sites.restore(applicationContext, n)) "Pichla version wapas aa gaya" else "Koi purani copy nahi mili")
                4 -> Thread { Actions.run(applicationContext, "create_app", org.json.JSONObject().put("name", n)) { r -> hd.post { toast(r.take(140)) } } }.start()
                5 -> Thread { Actions.run(applicationContext, "build_apk", org.json.JSONObject().put("name", n)) { r -> hd.post { toast(r.take(140)) } } }.start()
                6 -> Thread {
                    val z = Sites.savePublicZip(applicationContext, n, Sites.zipProject(applicationContext, n))
                    hd.post { toast(if (z.isEmpty()) "Zip nahi ban saki" else "Zip: $z") }
                }.start()
                7 -> confirm("Project '$n' hamesha ke liye hata dun?") { File(Sites.dir(applicationContext), n).deleteRecursively(); render(false) }
            }
        }.show()
    }

    private fun studioScreen(): View {
        val head = lin()
        val et = EditText(this).apply {
            hint = "Kya banana hai? Detail mein likho: pages, admin panel, rang, zaban, features..."
            setHintTextColor(Th.mut); setTextColor(Th.text)
            setText(studioText)
            minLines = if (landscapeUi()) 2 else 4; maxLines = if (landscapeUi()) 3 else 10; gravity = Gravity.TOP
            background = glass(16); setPadding(dp(12), dp(if (landscapeUi()) 5 else 10), dp(12), dp(if (landscapeUi()) 5 else 10))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { studioText = s?.toString() ?: "" }
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) { }
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { }
            })
        }
        head.put(et, b = 8)
        head.put(chips(listOf("Website", "Website + Flask", "Python"), studioStack, 3) { studioStack = it; render(false) }, b = 8)
        head.put(tv("Mukammal project banao", 14f, -1, true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFFFF1E2D.toInt(), 0xFFD00018.toInt())).apply { cornerRadius = dp(20).toFloat() }
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener {
                val g = studioText.trim()
                if (g.isEmpty()) toast("Pehle likho kya banana hai")
                else {
                    val st = when (studioStack) { "Website + Flask" -> "flask"; "Python" -> "python"; else -> "static" }
                    toast(Coder.start(applicationContext, g, "", st, "build"))
                    studioText = ""
                    render(false)
                }
            }
        }, b = 4)
        val rows = ArrayList<Row>()
        val j = Coder.current
        if (Coder.running && j != null) {
            val last = synchronized(j.log) { j.log.lastOrNull() ?: "shuru ho raha hai..." }
            rows.add(Row("play", "Ban raha hai: " + j.name.ifBlank { "(naam tay ho raha hai)" }, last.take(90), badge = "ON", act = { showJob(j) }))
            rows.add(Row("power", "Roko", danger = true, act = { Coder.stop(); render(false) }))
        } else if (j != null && j.status != "running") {
            rows.add(Row(if (j.status == "done") "check" else "info", "Pichla: " + j.name + " | " + j.status, j.summary.take(110), act = { showJob(j) }))
        }
        val ps = Sites.list(this)
        for (d in ps) rows.add(Row("globe", d.name, "${Sites.tree(this, d.name).size} files | tap = options (kholo, sudhaaro, app, APK)",
            act = { projectMenu(d.name) }))
        if (ps.isEmpty()) rows.add(Row("info", "Abhi koi project nahi", "Upar likho aur 'Mukammal project banao' dabao, ya ULTRON se awaaz mein kaho."))
        rows.add(Row("info", "Kaise kaam karta hai", "ULTRON Code Studio project ki planning aur files banane mein madad karta hai. Build/test ka status tool ke result se verify hota hai; browser ya APK ke liye device-side dependencies lag sakti hain. Files: ULTRON ke andar, Documents/ULTRON mein zip, aur Termux ~/sara_sites mein."))
        return rowsView(rows, head, compact = true)
    }

    private fun advanced(): View = sectionsView(listOf(
        "AI ENGINE" to listOf(
            Row("bolt", "Gemini Live Model", Store.s("model").ifBlank { "Auto (khud sahi model dhoondhegi)" }, act = {
                ask("Live model ID (khali = Auto)", Store.s("model")) { Store.put("model", it.trim()); Store.put("modelOkAt", "0"); render(false) }
            }),
            Row("chat", "Text Chat Engine", Store.s("chatProvider", "Gemini"), act = {
                chooseSetting("Text Chat Engine", "chatProvider", "Gemini", listOf("Gemini", "OpenRouter", "Auto (OpenRouter if key is saved)"), "Gemini")
            }),
            Row("globe", "OpenRouter API Key", if (Store.s("or_key").isBlank()) "Save nahi hai" else "Saved **** ${Store.s("or_key").takeLast(4)}", act = { openRouterKeyDialog() }),
            Row("grid", "OpenRouter Model", Store.s("or_model", "openai/gpt-4o-mini"), act = {
                ask("OpenRouter model ID", Store.s("or_model", "openai/gpt-4o-mini")) { if (it.isNotBlank()) Store.put("or_model", it.trim()); render(false) }
            }),
            Row("sparkle", "Coder Model (Code Studio)", Store.s("codermodel", Llm.DEFAULT_TEXT_MODEL), act = {
                ask("Gemini model jo code likhta hai (pro behtar par sust, flash tez)", Store.s("codermodel", Llm.DEFAULT_TEXT_MODEL)) { Store.put("codermodel", it.trim().ifEmpty { Llm.DEFAULT_TEXT_MODEL }); render(false) }
            }),
            Row("chat", "Bade prompts (auto)", "AI apps (ChatGPT/Claude) ko chhota prompt ho to poora detail wala bana kar bhejna", sw = Store.b("longprompt", true), onSw = { Store.put("longprompt", it) }),
            Row("play", "Task Agent Model", Store.s("agentmodel", Llm.DEFAULT_TEXT_MODEL), act = {
                ask("Task agent Gemini model (khali = default)", Store.s("agentmodel", Llm.DEFAULT_TEXT_MODEL)) { Store.put("agentmodel", it.trim().ifEmpty { Llm.DEFAULT_TEXT_MODEL }); render(false) }
            }),
            Row("palette", "Image Model (logo/banner)", Store.s("imgmodel", "gemini-2.5-flash-image"), act = {
                ask("Gemini image model (chalega nahi to ULTRON khud design banayegi)", Store.s("imgmodel", "gemini-2.5-flash-image")) { Store.put("imgmodel", it.trim().ifEmpty { "gemini-2.5-flash-image" }); render(false) }
            }),
            Row("search", "Browse OpenRouter Models", "Models ki list", act = { browseOpenRouterModels() }),
            Row("bolt", "Test OpenRouter", "Key aur model check", act = { testOpenRouter(Store.s("or_key")) })
        ),
        "CONNECTION" to listOf(
            Row("bolt", "Auto Reconnect", "Connection toote to khud dobara judna", sw = Store.b("reconnect", true), onSw = { Store.put("reconnect", it) }),
            Row("clock", "Lambi Baat (Session Resume)", "Lambi baat-cheet na toote", sw = Store.b("extras", true), onSw = { Store.put("extras", it) }),
            Row("mic", "Bolte waqt mic band", "OFF rakho taake aap beech mein bolo to AIRA foran ruk jaye (instant barge-in)", sw = Store.b("halfduplex", false), onSw = { Store.put("halfduplex", it) }),
            Row("info", "Diagnostics", "Connection test, log aur crash report", act = { go("diag") }),
            Row("info", "Activity Monitor", "Tool, browser, file aur Termux ke asli events (live)", act = { go("activity") })
        ),
        "PHONE CONTROL" to listOf(
            Row("access", "Phone Control", "Apps, reading, typing, gestures", sw = Store.b("phone", true), onSw = { Store.put("phone", it) }),
            Row("check", "Final Post / Upload approval", "Sentinel OFF ho to bina pooche auto complete hota hai",
                badge = if (Sentinel.mode() == SentinelMode.DISABLED) "Auto" else "ON", act = { go("set_priv") }),
            Row("monitor", "Screen Vision", "Screenshot se screen samajhna", sw = Store.b("vision", true), onSw = { Store.put("vision", it) }),
            Row("lock", "Screen Lock Automation", "Voice se lock", sw = Store.b("lockauto", true), onSw = { Store.put("lockauto", it) }),
            Row("bell", "Message Reading", "Sirf poochne par padhti hai, kuch save nahi", badge = onOff(Store.b("msgread", false) && listenerOn()), act = {
                if (!listenerOn()) {
                    Store.put("msgread", true)
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } else {
                    val enabled = !Store.b("msgread", false)
                    Store.put("msgread", enabled)
                    if (!enabled) { Store.put("wahelper", false); Store.clearIncoming() }
                    render(false)
                }
            }),
            Row("send", "WhatsApp Smart Reply (live)", "Aaye message live baat mein batana", sw = Store.b("wahelper", false), onSw = { enabled ->
                Store.put("wahelper", enabled)
                if (enabled) {
                    Store.put("msgread", true)
                    if (!listenerOn()) startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) else render(false)
                } else { Store.clearIncoming(); render(false) }
            })
        ),
        "CHARACTER & DISPLAY" to listOf(
            Row("user", "Robot Character", "Sakoon se stable; speech par speaker-grille animation", act = { go("avatar") }),
            Row("sparkle", "Background Animation", "Character ke peeche effects", sw = Store.b("anim", true), onSw = { Store.put("anim", it) }),
            Row("sliders", "Animation Style", Store.s("animMode", "Particles"), act = {
                chooseSetting("Animation Style", "animMode", "Particles", AnimModes.all, "Particles")
            }),
            Row("palette", "Theme", Store.s("theme", "Dark"), act = { chooseSetting("Theme", "theme", "Dark", listOf("Dark", "Light", "Auto"), "Dark") }),
            Row("palette", "Background", bgNames[Store.i("bg", 0).coerceIn(0, 3)], act = { chooseBackground() })
        ),
        "CHAT & MEMORY" to listOf(
            Row("chat", "AI Chat (likh kar)", "ULTRON se text conversation", act = { go("chat") }),
            Row("sparkle", "AI Personality", Store.s("persona", "Professional"), act = {
                chooseSetting("AI Personality", "persona", "Professional", listOf("Professional"), "Professional")
            }),
            Row("chat", "Reply Style", Store.s("style", "Short"), act = {
                chooseSetting("Reply Style", "style", "Short", listOf("Short", "Normal", "Detailed"), "Short")
            }),
            Row("brain", "Conversation History save", "Chats Memory Core mein", sw = Store.b("memory", true), onSw = { Store.put("memory", it) }),
            Row("clock", "Conversation History", "Purani chats", act = { go("history") }),
            Row("shield", "Privacy & Security", "Data aur confirmation", act = { go("privacy") })
        ),
        "SHORTCUTS" to listOf(
            Row("play", "TikTok", "App ya website kholo", act = { openSocialApp("com.zhiliaoapp.musically", "https://www.tiktok.com") }),
            Row("globe", "Facebook", "App ya website kholo", act = { openSocialApp("com.facebook.katana", "https://www.facebook.com") }),
            Row("play", "YouTube", "App ya website kholo", act = { openSocialApp("com.google.android.youtube", "https://www.youtube.com") }),
            Row("chat", "WhatsApp", "App kholo", act = { openSocialApp("com.whatsapp", "https://www.whatsapp.com") }),
            Row("compass", "Explore", "Features dhoondo", act = { go("explore") }),
            Row("grid", "AI Features", "Feature shortcuts", act = { go("features") })
        ),
        "DATA" to listOf(
            Row("trash", "Memory & Chats mitao", "Saved facts aur conversations", danger = true, act = {
                confirm("Saari yaaddasht aur chats mit jayengi. Pakka?") { Store.clearMemory(); Brain.msgs.clear(); render(false); toast("Mit gaya") }
            }),
            Row("power", "Reset App", "Sab settings aur data mitao", danger = true, act = {
                confirm("Saari memory, chats aur settings mit jayengi. Pakka?") { Brain.stop(); Store.resetAll(); stack.clear(); cur = "home"; render() }
            })
        )
    ))

    private fun moodScreen(): View = rowsView(listOf(
        Row("brain", "ULTRON operating mode", "Neutral, analytical, professional; moods and nok-jhok are disabled."),
        Row("volume", "Awaaz (ladki)", Store.s("voice", "Aoede"), act = { go("voice") }),
        Row("info", "Robot movement", "Helmet/body stable rahega; sirf awaaz chalne par lower speaker grille audio ke saath animate hoti hai.")
    ), compact = true)

    private fun hasContacts() = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun waScreen(): View {
        val mode = Store.s("waauto", "Off")
        val rows = ArrayList<Row>()
        rows.add(Row("chat", "WhatsApp Assistant", when (mode) {
            "Ask" -> "Ask: jawab ka draft bana kar notification mein approval maangega"
            "Auto" -> "Auto: enabled hone par chhota jawab bhejega"
            else -> "OFF"
        }, badge = onOff(mode != "Off" && listenerOn()), act = {
            val opts = arrayOf("Off (kuch nahi karega)", "Ask (draft bana kar approval maangega)", "Auto (enabled hone par chhota jawab bhejega)")
            val vals = listOf("Off", "Ask", "Auto")
            AlertDialog.Builder(this).setTitle("WhatsApp Assistant")
                .setSingleChoiceItems(opts, vals.indexOf(mode).coerceAtLeast(0)) { d, w ->
                    d.dismiss()
                    val pick = vals[w]
                    val doIt = {
                        Store.put("waauto", pick)
                        if (pick != "Off" && !listenerOn()) {
                            toast("Notification access ON karo")
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                        render(false)
                    }
                    if (pick == "Auto") confirm("Auto mode mein ULTRON tumhari taraf se jawab bhejega (paise, OTP, pakke waade jaise message chhor kar). Message ka text AI (Gemini) ko jayega. Pakka?") { doIt() }
                    else doIt()
                }.setNegativeButton("Cancel", null).show()
        }))
        rows.add(Row("check", "Groups mein bhi", "Sirf jab seedha tumse poochha ho", sw = Store.b("wagroup", false), onSw = { Store.put("wagroup", it) }))
        rows.add(Row("lock", "Block list", Store.s("wablock").ifBlank { "Khali | in naamon ko kabhi jawab nahi" }, act = {
            ask("Naam (comma se alag karo)", Store.s("wablock")) { Store.put("wablock", it); render(false) }
        }))
        rows.add(Row("clock", "Reply Limit (ghante mein)", if (Store.i("wamax", 15) >= 999) "Unlimited" else Store.i("wamax", 15).toString(), act = {
            val names = arrayOf("15 (default)", "20", "50", "Unlimited")
            val vals = listOf(15, 20, 50, 999)
            AlertDialog.Builder(this).setTitle("Reply Limit (ghante mein)")
                .setSingleChoiceItems(names, vals.indexOf(Store.i("wamax", 15)).coerceAtLeast(0)) { d, w -> Store.put("wamax", vals[w]); d.dismiss(); render(false) }
                .setNegativeButton("Cancel", null).show()
        }))
        rows.add(Row("bolt", "Reply Delay", if (Store.i("wadelay", 0) == 0) "Instant (0 sec)" else "${Store.i("wadelay", 0)} sec", act = {
            val names = arrayOf("Instant (0 sec)", "Fast (15 sec)", "Normal (30 sec)")
            val vals = listOf(0, 15, 30)
            AlertDialog.Builder(this).setTitle("Reply Delay")
                .setSingleChoiceItems(names, vals.indexOf(Store.i("wadelay", 0)).coerceAtLeast(0)) { d, w -> Store.put("wadelay", vals[w]); d.dismiss(); render(false) }
                .setNegativeButton("Cancel", null).show()
        }))
        rows.add(Row("user", "Contacts se naam dhoondhna", if (hasContacts()) "Allowed" else "Tap karke allow karo (naam se message ke liye)", badge = onOff(hasContacts()),
            act = { if (!hasContacts()) requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 4) }))
        rows.add(Row("bell", "Notification access", if (listenerOn()) "Allowed" else "Tap karke allow karo", badge = onOff(listenerOn()),
            act = { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }))
        val log = WaAuto.entries().take(12)
        if (log.isEmpty()) rows.add(Row("info", "Log", "Abhi koi message handle nahi hua"))
        for (e in log) rows.add(Row("chat", e.who + ": " + e.msg.take(40), fmt(e.t) + " | " + e.reply.take(70)))
        rows.add(Row("info", "Kaise kaam karta hai", "Naya message aane par ULTRON jawab likhti hai. Paise, OTP, pakka waada ya sensitive baat par khud jawab nahi deti, sirf tumhe batati hai. Sab jawab direct-reply se jate hain, WhatsApp kholna nahi padta."))
        return rowsView(rows, compact = true)
    }

    /** Live Activity Monitor: ActivityLog ke asli events (aakhri 200). */
    private fun activityScreen(): View {
        val sc = ScrollView(this).apply { clipChildren = false; clipToPadding = false }
        val col = lin()
        val bar = lin(false).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(2), dp(4), dp(6)) }
        val count = tv("", 10f, Th.mut)
        bar.put(count, 0, -2, 1f)
        fun pill(t: String, act: () -> Unit): TextView = tv(t, 11f, Th.text, true).apply {
            background = glass(10); setPadding(dp(14), dp(6), dp(14), dp(6)); setOnClickListener { act() }
        }
        bar.put(pill("Copy") {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("activity", ActivityLog.asText()))
            toast("Log copy ho gaya")
        }, -2, -2, r = 6)
        bar.put(pill("Clear") { ActivityLog.clear() }, -2, -2)
        col.put(bar)
        val body = tv("", 10.5f, Th.text).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(dp(6), dp(2), dp(6), dp(10)) }
        col.put(body)
        sc.addView(col)
        fun colorOf(k: ActivityLog.Kind): Int = when (k) {
            ActivityLog.Kind.ERROR -> 0xFFFF5A66.toInt()
            ActivityLog.Kind.URL -> 0xFF63C7FF.toInt()
            ActivityLog.Kind.FILE -> 0xFFFFD166.toInt()
            ActivityLog.Kind.CMD -> 0xFFFFA45C.toInt()
            ActivityLog.Kind.TOOL -> 0xFFFFE4E6.toInt()
            ActivityLog.Kind.INFO -> 0xFF9A8A8C.toInt()
        }
        fun refresh() {
            val l = ActivityLog.snapshot()
            count.text = "${l.size}/200 asli events | live"
            val sb = android.text.SpannableStringBuilder()
            if (l.isEmpty()) sb.append("Abhi koi event nahi. ULTRON koi tool, browser page, file ya Termux command chalayega to yahan nazar aayega.")
            for (e in l) {
                val start = sb.length
                sb.append(ActivityLog.time(e)).append(" [").append(e.kind.name).append("] ").append(e.text).append('\n')
                sb.setSpan(android.text.style.ForegroundColorSpan(colorOf(e.kind)), start, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            body.text = sb
            sc.post { sc.fullScroll(View.FOCUS_DOWN) }
        }
        refresh()
        ActivityLog.listener = { hd.post { if (cur == "activity") refresh() } }
        return sc
    }

    private fun diagScreen(): View {
        if (landscapeUi()) {
            val rows = listOf(
                Row("mic", "Microphone", if (hasMic()) "Permission available" else "Permission needed", badge = onOff(hasMic()), act = { askPerms() }),
                Row("access", "Accessibility", if (SaraAccessibilityService.inst != null) "Connected" else "Open Android settings", badge = onOff(SaraAccessibilityService.inst != null), act = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }),
                Row("bell", "Notification access", if (listenerOn()) "Connected" else "Open Android settings", badge = onOff(listenerOn()), act = { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }),
                Row("sparkle", "Test All AI APIs", "Gemini REST + OpenRouter + Agent", act = {
                    val wait = AlertDialog.Builder(this).setTitle("Testing AI APIs").setMessage("Gemini REST, OpenRouter aur Agent check ho raha hai…").setNegativeButton("Close", null).create()
                    wait.show()
                    Thread {
                        val result = try { Llm.testAll() } catch (e: Exception) { networkError(e) }
                        hd.post { if (!isFinishing) { wait.dismiss(); AlertDialog.Builder(this).setTitle("AI Router Status").setMessage(result).setPositiveButton("OK", null).show() } }
                    }.start()
                }),
                Row("bolt", "Gemini Live test", "API key and live voice model test", act = {
                    val key = Store.s("key").trim()
                    if (key.isEmpty()) { keyDialog() } else {
                        val wait = AlertDialog.Builder(this).setTitle("ULTRON test").setMessage("Gemini Live test chal raha hai…").setNegativeButton("Close", null).create()
                        wait.show()
                        Thread {
                            val result = try { checkGeminiFull(key) } catch (e: Exception) { networkError(e) }
                            hd.post { if (!isFinishing) { wait.dismiss(); AlertDialog.Builder(this).setTitle("Gemini test result").setMessage(result).setPositiveButton("OK", null).show() } }
                        }.start()
                    }
                }),
                Row("file", "Crash report", "Pichla crash detail dekho", act = {
                    val report = CrashLog.read(this) ?: "Koi saved crash report nahi hai."
                    AlertDialog.Builder(this).setTitle("ULTRON crash report").setMessage(report.take(5000)).setPositiveButton("OK", null).show()
                }),
                Row("info", "Last exit", CrashLog.lastSummary(this), act = { toast(CrashLog.lastSummary(this)) }),
                Row("bolt", "Battery unrestricted", "Android ke achanak band karne se bachao", act = { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }),
                Row("copy", "Copy diagnostics", "App log + crash report", act = {
                    val all = Brain.diag() + "\n" + (CrashLog.read(this) ?: "No crash report")
                    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("ULTRON diagnostics", all))
                    toast("Diagnostics copy ho gaye")
                }),
                Row("trash", "Clear crash report", "Saved report delete karo", danger = true, act = { CrashLog.clear(this); toast("Crash report cleared"); render(false) }),
                Row("phone", "Device", Build.MODEL.ifBlank { "Android phone" }),
                Row("info", "Android version", Build.VERSION.RELEASE ?: "Unknown")
            )
            return rowsView(rows, compact = true)
        }
        val sc = ScrollView(this)
        val col = lin().apply { setPadding(dp(14), dp(4), dp(14), dp(24)) }
        sc.addView(col)
        col.put(tv("Accessibility: ${onOff(SaraAccessibilityService.inst != null)}   Notification access: ${onOff(listenerOn())}   Mic: ${onOff(hasMic())}", 12f, Th.text), b = 8)
        val res = tv("", 12f, Th.mut)
        fun btn(t: String, click: () -> Unit) {
            col.put(tv(t, 13f, Th.text, true).apply {
                gravity = Gravity.CENTER; background = glass(14); setPadding(dp(12), dp(11), dp(12), dp(11))
                setOnClickListener { click() }
            }, b = 6)
        }
        btn("Test All AI APIs (Gemini + OpenRouter)") {
            res.text = "Sab APIs check ho rahi hain..."
            Thread {
                val out = try { Llm.testAll() } catch (e: Exception) { networkError(e) }
                hd.post { if (!isFinishing) res.text = out }
            }.start()
        }
        btn("Gemini Live test karo") {
            val key = Store.s("key").trim()
            if (key.isEmpty()) { res.text = "Pehle API key save karo."; return@btn }
            res.text = "Test ho raha hai..."
            Thread {
                val out = try { checkGeminiFull(key) } catch (e: Exception) { networkError(e) }
                hd.post { if (!isFinishing) res.text = out }
            }.start()
        }
        col.put(res, b = 10)
        val crash = CrashLog.read(this)
        if (crash != null) {
            col.put(tv("Pichla crash:", 12f, Th.text, true))
            col.put(tv(crash.take(1500), 10f, Th.mut).apply { setTextIsSelectable(true) }, b = 6)
            btn("Crash log mitao") { CrashLog.clear(this); render(false) }
        }
        col.put(tv("Log (aakhri 80 lines):", 12f, Th.text, true), t = 6)
        col.put(tv(Brain.diag().ifBlank { "(abhi koi log nahi)" }, 10f, Th.mut).apply { setTextIsSelectable(true) }, b = 8)
        btn("Log copy karo") {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(android.content.ClipData.newPlainText("sara", Brain.diag() + "\n" + (CrashLog.read(this) ?: "")))
            toast("Copy ho gaya")
        }
        return sc
    }

    private fun checkGeminiFull(key: String): String {
        val base = checkGeminiKey(key)
        if (!base.startsWith("Gemini API key valid")) return base
        val cur = Store.s("model").ifEmpty { Brain.DEFAULT_MODEL }
        val models = try { LiveModels.list(key) } catch (e: Exception) { return base + "\nLive models ki list nahi mili: " + (e.message ?: "") }
        if (models.isEmpty()) return base + "\nIs key ko koi Live (voice) model nahi mila. Voice ke liye Live access wali key chahiye."
        val m = if (models.contains(cur)) cur else models.first()
        val r = LiveModels.test(key, m)
        if (r == "OK") {
            Store.put("modelOk", m); Store.put("modelOkAt", System.currentTimeMillis().toString())
            return base + "\nLive voice model '" + m + "' chal raha hai (OK)."
        }
        return base + "\nLive model '" + m + "' test fail: " + r
    }

    private fun openSocialApp(packageName: String, fallbackUrl: String) {
        try {
            val launch = packageManager.getLaunchIntentForPackage(packageName)
            if (launch != null) {
                startActivity(launch)
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)))
            }
        } catch (_: Exception) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl))) }
            catch (_: Exception) { toast("App ya website open nahi ho saka") }
        }
    }

    private fun networkError(e: Exception): String = when (e) {
        is UnknownHostException -> "OpenRouter server ka DNS resolve nahi hua. Wi-Fi/mobile data ya Private DNS check karke Retry karo."
        is SocketTimeoutException -> "OpenRouter response timeout. Network slow hai; Retry karo."
        is SSLException -> "Secure connection (TLS) fail hui. Date/time aur network check karo."
        else -> "Network error: ${e.localizedMessage ?: e.javaClass.simpleName}"
    }

    private fun apiError(code: Int, body: String): String {
        val detail = try {
            val root = org.json.JSONObject(body)
            root.optJSONObject("error")?.optString("message")
                ?: root.optString("message").takeIf { it.isNotBlank() }
                ?: body.take(180)
        } catch (_: Exception) { body.take(180) }
        return when (code) {
            400 -> "Request ghalat hai (400): $detail"
            401 -> "API key ghalat ya revoke ho chuki hai (401)."
            402 -> "Account mein credits/billing ka masla (402): $detail"
            403 -> "Access mana hai (403): $detail"
            404 -> "Endpoint ya model nahi mila (404): $detail"
            429 -> "Rate limit hai; kuch dair baad dobara try karo."
            in 500..599 -> "Provider server error ($code). Baad mein dobara try karo."
            else -> "API error ($code): $detail"
        }
    }

    private fun checkGeminiKey(key: String): String {
        val url = "https://generativelanguage.googleapis.com/v1beta/models?key=${Uri.encode(key)}"
        val request = Request.Builder().url(url).get().build()
        return apiHttp.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                val count = try { org.json.JSONObject(body).optJSONArray("models")?.length() ?: 0 } catch (_: Exception) { 0 }
                "Gemini API key valid hai. Models response received${if (count > 0) " ($count models)" else ""}."
            } else apiError(response.code, body)
        }
    }

    private fun openRouterGet(key: String, path: String): okhttp3.Response {
        val request = Request.Builder()
            .url("https://openrouter.ai/api/v1/$path")
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .header("X-OpenRouter-Title", "ULTRON AI Android")
            .get().build()
        return apiHttp.newCall(request).execute()
    }

    private fun verifyOpenRouterKey(key: String): Pair<String, Boolean> {
        if (key.isBlank()) return Pair("OpenRouter API key khali hai.", false)
        return openRouterGet(key, "key").use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) return@use Pair(apiError(response.code, body), false)
            val data = try { org.json.JSONObject(body).optJSONObject("data") } catch (_: Exception) { null }
            val label = data?.optString("label").orEmpty()
            val remaining = data?.opt("limit_remaining")?.toString()?.takeIf { it != "null" }
            Pair("OpenRouter key verified${if (label.isNotBlank()) " ($label)" else ""}${if (remaining != null) " | remaining limit: $remaining" else ""}.", true)
        }
    }

    private fun checkOpenRouterKey(key: String): Pair<String, List<Pair<String, String>>> {
        val verified = verifyOpenRouterKey(key)
        if (!verified.second) return Pair(verified.first, emptyList())
        val keyInfo = verified.first
        // The documented /models endpoint returns the public text catalog; key validity is checked above.
        openRouterGet(key, "models?output_modalities=text&limit=500").use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) return Pair("$keyInfo ${apiError(response.code, body)}", emptyList())
            val data = try { org.json.JSONObject(body).optJSONArray("data") } catch (_: Exception) { null }
            val models = ArrayList<Pair<String, String>>()
            if (data != null) for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                if (id.isNotEmpty()) models.add(id to item.optString("name", id))
            }
            return if (models.isNotEmpty()) Pair("$keyInfo ${models.size} text models loaded.", models)
            else Pair("$keyInfo Model catalog empty aayi. Model ID manually enter kar sakte ho.", emptyList())
        }
    }

    private fun testOpenRouterModel(key: String, model: String): String {
        if (model.isBlank()) return "OpenRouter model ID select karo."
        val messages = org.json.JSONArray().put(
            org.json.JSONObject().put("role", "user").put("content", "Reply with OK only.")
        )
        val body = org.json.JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("max_tokens", 8)
            .put("stream", false)
            .toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url("https://openrouter.ai/api/v1/chat/completions")
            .header("Authorization", "Bearer $key")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("X-OpenRouter-Title", "ULTRON AI Android")
            .post(body)
            .build()
        return apiHttp.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) return@use apiError(response.code, raw)
            val answer = try {
                org.json.JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content").orEmpty()
            } catch (_: Exception) { "" }
            if (answer.isBlank()) "API key valid, lekin selected model ne readable response nahi diya."
            else "Connection successful | selected model replied."
        }
    }

    private fun keyDialog() {
        val box = lin().apply { setPadding(dp(20), dp(8), dp(20), 0) }
        val e = EditText(this).apply {
            hint = "AIza..."
            setText(Store.s("key"))
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val spinner = ProgressBar(this).apply { visibility = View.GONE; isIndeterminate = true }
        val res = tv("API key phone par save hogi.", 11f, Th.mut)
        box.addView(e)
        box.addView(spinner, LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(8) })
        box.addView(res)
        val dlg = AlertDialog.Builder(this).setTitle("Gemini API Key")
            .setView(box).setPositiveButton("Save", null)
            .setNegativeButton("Test", null).setNeutralButton("Paste", null).create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
            if (!text.isNullOrEmpty()) e.setText(text) else res.text = "Clipboard khali hai."
        }
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            val key = e.text.toString().trim()
            if (key.isBlank()) { res.text = "Pehle API key paste karo."; return@setOnClickListener }
            spinner.visibility = View.VISIBLE
            res.text = "Gemini se secure connection test ho raha hai..."
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
            Thread {
                val result = try { checkGeminiFull(key) } catch (ex: Exception) { networkError(ex) }
                hd.post {
                    if (!isFinishing && dlg.isShowing) {
                        spinner.visibility = View.GONE
                        res.text = result
                        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = true
                    }
                }
            }.start()
        }
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val key = e.text.toString().trim()
            if (key.isBlank()) { res.text = "API key khali hai."; return@setOnClickListener }
            Store.put("key", key)
            dlg.dismiss()
            render()
        }
    }

    private fun openRouterScreen(): View = rowsView(listOf(
        Row("key", "OpenRouter API Key", if (Store.s("or_key").isBlank()) "Not saved | Paste, test and save" else "Saved **** ${Store.s("or_key").takeLast(4)}", act = { openRouterKeyDialog() }),
        Row("grid", "Model ID", Store.s("or_model", "openai/gpt-4o-mini"), act = { ask("OpenRouter Model ID", Store.s("or_model", "openai/gpt-4o-mini")) { if (it.isNotBlank()) Store.put("or_model", it.trim()); render() } }),
        Row("search", "Browse models", "Fetch models accessible to this key", act = { browseOpenRouterModels() }),
        Row("bolt", "Test connection", "Checks authenticated model access", act = { testOpenRouter(Store.s("or_key")) }),
        Row("info", "Info", "OpenRouter typed AI Chat is used when Text Chat Engine is set to OpenRouter. Live voice, camera analysis and phone-control tools continue to use Gemini Live.")
    ), compact = true)

    private fun openRouterKeyDialog() {
        val box = lin().apply { setPadding(dp(20), dp(8), dp(20), 0) }
        val e = EditText(this).apply {
            hint = "sk-or-v1-..."
            setText(Store.s("or_key"))
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val spinner = ProgressBar(this).apply { visibility = View.GONE; isIndeterminate = true }
        val res = tv("Key ko save karne se pehle Test kar sakte ho.", 11f, Th.mut)
        box.addView(e)
        box.addView(spinner, LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(8) })
        box.addView(res)
        val dlg = AlertDialog.Builder(this).setTitle("OpenRouter API Key")
            .setView(box).setPositiveButton("Save", null)
            .setNegativeButton("Test", null).setNeutralButton("Paste", null).create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
            if (!text.isNullOrEmpty()) e.setText(text) else res.text = "Clipboard khali hai."
        }
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            val key = e.text.toString().trim()
            if (key.isBlank()) { res.text = "Pehle OpenRouter key paste karo."; return@setOnClickListener }
            spinner.visibility = View.VISIBLE
            res.text = "OpenRouter /key endpoint se API key verify ho rahi hai..."
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
            Thread {
                val result = try { verifyOpenRouterKey(key).first } catch (ex: Exception) { networkError(ex) }
                hd.post {
                    if (!isFinishing && dlg.isShowing) {
                        spinner.visibility = View.GONE
                        res.text = result
                        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = true
                    }
                }
            }.start()
        }
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val key = e.text.toString().trim()
            if (key.isBlank()) { res.text = "API key khali hai."; return@setOnClickListener }
            Store.put("or_key", key)
            dlg.dismiss()
            render()
        }
    }

    private fun testOpenRouter(key: String) {
        if (key.isBlank()) { toast("Pehle OpenRouter API key save karo"); openRouterKeyDialog(); return }
        val box = lin().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(8)) }
        val spinner = ProgressBar(this).apply { isIndeterminate = true }
        val status = tv("OpenRouter key verify ho rahi hai. Selected model ko chhota test request jayega (thode tokens use ho sakte hain)...", 12f, Th.mut)
        box.put(spinner, dp(28), dp(28), r = 10)
        box.put(status, 0, -2, 1f)
        val dlg = AlertDialog.Builder(this).setTitle("OpenRouter Connection")
            .setView(box).setNegativeButton("Close", null).create()
        dlg.show()
        Thread {
            val result = try {
                val check = verifyOpenRouterKey(key)
                if (!check.second) check.first
                else testOpenRouterModel(key, Store.s("or_model", "openai/gpt-4o-mini"))
            } catch (ex: Exception) { networkError(ex) }
            hd.post {
                if (!isFinishing && dlg.isShowing) {
                    spinner.visibility = View.GONE
                    status.text = result
                }
            }
        }.start()
    }

    private fun browseOpenRouterModels() {
        val key = Store.s("or_key")
        if (key.isBlank()) { toast("Pehle OpenRouter API key save karo"); openRouterKeyDialog(); return }
        val box = lin().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(8)) }
        val spinner = ProgressBar(this).apply { isIndeterminate = true }
        val status = tv("Aapki key verify karke models load ho rahe hain...", 12f, Th.mut)
        box.put(spinner, dp(28), dp(28), r = 10)
        box.put(status, 0, -2, 1f)
        val dlg = AlertDialog.Builder(this).setTitle("OpenRouter Models")
            .setView(box).setNegativeButton("Cancel", null).create()
        dlg.show()
        Thread {
            val result = try { checkOpenRouterKey(key) } catch (ex: Exception) { Pair(networkError(ex), emptyList()) }
            hd.post {
                if (isFinishing || !dlg.isShowing) return@post
                dlg.dismiss()
                val models = result.second
                if (models.isEmpty()) {
                    AlertDialog.Builder(this).setTitle("Models not loaded")
                        .setMessage(result.first).setPositiveButton("OK", null).show()
                } else {
                    val labels = models.take(250).map { (id, display) -> if (display.isBlank() || display == id) id else "$display\n$id" }.toTypedArray()
                    AlertDialog.Builder(this).setTitle("Choose an OpenRouter model")
                        .setItems(labels) { _, which ->
                            Store.put("or_model", models[which].first)
                            toast("Model saved: ${models[which].first}")
                            render()
                        }.setNegativeButton("Cancel", null).show()
                }
            }
        }.start()
    }

    private fun general(): View = rowsView(listOf(
        Row("bolt", "Live Model", Store.s("model", Brain.DEFAULT_MODEL), act = { ask("Live model ka naam", Store.s("model", Brain.DEFAULT_MODEL)) { Store.put("model", it.ifEmpty { Brain.DEFAULT_MODEL }); render() } }),
        Row("smile", "Tumhara naam", Store.s("user").ifEmpty { "Set nahi" }, act = { ask("Tumhara naam", Store.s("user")) { Store.put("user", it); render() } }),
        Row("sparkle", "Assistant ka naam", name(), act = { ask("Assistant ka naam", name()) { if (it.isNotEmpty()) Store.put("name", it); render() } })))

    private fun chatPref(): View {
        val rows = ArrayList<Row>()
        rows.add(Row("smile", "AIRA companion mode", "Girlfriend-style dostana lehja (AI simulation). Agli session se lagu", sw = Store.b("companion", true), onSw = { Store.put("companion", it) }))
        for (o in listOf("Short", "Normal", "Detailed")) rows.add(Row(if (Store.s("style", "Short") == o) "check" else "circle", "Reply style: $o", act = { Store.put("style", o); render() }))
        rows.add(Row("clock", "Chat history save karo", "Transcript History mein dikhega", sw = Store.b("memory", true), onSw = { Store.put("memory", it) }))
        return rowsView(rows)
    }

    private fun interaction(): View = rowsView(listOf(
        Row("access", "Phone control", "Apps, typing, scroll, torch, Chrome, WhatsApp", sw = Store.b("phone", true), onSw = { Store.put("phone", it) }),
        Row("monitor", "Screen vision", "Screenshot Gemini ko bhejna (analyze)", sw = Store.b("vision", true), onSw = { Store.put("vision", it) }),
        Row("check", "Send confirmation", "Message bhejne se pehle hamesha approval", badge = "Always ON"),
        Row("info", "Badlav agli baar session shuru hone par lagu hote hain")))

    private fun privacy(): View {
        val providerInfo = if (Store.s("chatProvider", "Gemini") == "OpenRouter" ||
            (Store.s("chatProvider") == "Auto (OpenRouter if key is saved)" && Store.s("or_key").isNotBlank())) {
            "Typed AI Chat aur us request ke saath bheje gaye saved facts OpenRouter ko jaate hain; OpenRouter unhein selected model/provider tak route karta hai. Live voice, camera analysis aur phone-control session ab bhi Gemini Live use karte hain."
        } else {
            "Typed AI Chat aur live voice Google Gemini ko jaate hain. Camera analysis aur voice session bhi Gemini Live use karte hain."
        }
        val waInfo = if (Store.b("wahelper", false)) " WhatsApp/SMS notification text sirf Smart Reply ON aur ULTRON session active hone par AI ko bheja ja sakta hai." else " WhatsApp/SMS notification helper abhi OFF hai."
        val waAuto = if (Store.s("waauto", "Off") != "Off") " WhatsApp Assistant ON hai: aaye message ka text jawab likhne ke liye Gemini ko bheja jata hai." else ""
        return rowsView(listOf(
            Row("clock", "Conversations save karo", "Memory Core ke saath same", sw = Store.b("memory", true), onSw = { Store.put("memory", it) }),
            Row("trash", "Saari memory mitao", "Chats aur yaadein", danger = true, act = { confirm("Saari yaaddasht aur chats mit jayengi. Pakka?") { Store.clearMemory(); Brain.msgs.clear(); toast("Mit gaya") } }),
            Row("info", "Data kahan jaata hai", providerInfo + waInfo + waAuto + " API keys aur saved app preferences is device ke app storage mein rehti hain.")))
    }

    // ---------------- auto tasks ----------------
    private fun tasksScreen(): View {
        val head = lin()
        val et = EditText(this).apply {
            hint = "Task likho: jaise 'YouTube par story channel banao, logo aur banner lagao'"
            setHintTextColor(Th.mut); setTextColor(Th.text)
            minLines = 2; maxLines = 6; gravity = Gravity.TOP
            background = glass(16); setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        head.put(et, b = 8)
        head.put(tv("Task shuru karo", 14f, -1, true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFFFF1E2D.toInt(), 0xFFD00018.toInt())).apply { cornerRadius = dp(20).toFloat() }
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener {
                val g = et.text.toString().trim()
                if (g.isEmpty()) toast("Pehle task likho")
                else { toast(Tasks.start(this@MainActivity, g)); render(false) }
            }
        }, b = 4)
        val rows = ArrayList<Row>()
        val c = Tasks.current
        if (Tasks.running && c != null) {
            val last = synchronized(c.steps) { c.steps.lastOrNull() ?: "plan ban raha hai..." }
            val prog = Tasks.planProgress(c)
            rows.add(Row("play", "Chal raha hai: " + c.goal.take(54),
                (if (prog.isNotBlank()) "$prog | " else "") + last.take(70),
                badge = if (c.status == "paused") "WAIT" else "ON",
                act = { taskViewId = c.id; go("taskview") }))
            if (c.status == "paused") rows.add(Row("check", "Resume (meri madad ho gayi)", c.summary.take(90), act = { Tasks.resume(); render(false) }))
            else rows.add(Row("clock", "Task pause karo", "Beech mein rokne ke liye", act = { Tasks.pause(); render(false) }))
            rows.add(Row("power", "Task roko", danger = true, act = { Tasks.stop(); render(false) }))
        }
        val examples = listOf(
            "YouTube par ek naya channel banao jis ka naam stories ke hisaab se achha ho. Logo aur banner khud bana kar lagao, description bhi likho.",
            "TikTok kholo aur meri gallery ki sabse nayi video upload karo. Achha caption aur hashtags khud likho.",
            "CapCut (na ho to Play Store se install karke) mein meri sabse nayi video kholo, auto captions aur ek achha filter lagao, phir export karo.")
        val hist = Tasks.history()
        for (t in hist.take(10)) {
            val prog = Tasks.planProgress(t)
            rows.add(Row(if (t.status == "done") "check" else "clock", t.goal.take(60),
                fmt(t.start) + " | " + t.status + (if (prog.isNotBlank()) " | $prog" else ""),
                act = { taskViewId = t.id; go("taskview") }))
        }
        for (ex in examples) rows.add(Row("sparkle", ex.take(60) + "...", "Tap karke shuru karo (badal sakte ho)",
            act = { ask("Task (badal sakte ho)", ex, true) { g -> if (g.isNotEmpty()) { toast(Tasks.start(this@MainActivity, g)); render(false) } } }))
        rows.add(Row("info", "Zaroori", "Har task pehle Plan checklist banata hai, phir har UI action Verify karta hai. Sensitive actions (WhatsApp, calls, install, Termux) Sentinel Approval maangte hain."))
        return rowsView(rows, head, rowsPerPage = 6)
    }

    // ---------------- AIRA Brain 2.0 command center ----------------
    private fun agentScreen(): View {
        val snap = AiraBrain2.snapshot()
        val brainRunning = snap.state == AgentState.UNDERSTANDING ||
            snap.state == AgentState.THINKING ||
            snap.state == AgentState.PLANNING ||
            snap.state == AgentState.EXECUTING ||
            snap.state == AgentState.VERIFYING
        val head = lin().apply {
            background = SettingsObsidian.cardBg(radiusPx = dp(16).toFloat())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val topRow = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
        val statusDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(
                    when {
                        brainRunning -> SettingsObsidian.DOT_ACCENT
                        snap.state == AgentState.FAILED -> 0xFFB91C1C.toInt()
                        snap.state == AgentState.WAITING_FOR_INFORMATION -> 0xFFD97706.toInt()
                        Llm.hasAnyKey() -> SettingsObsidian.DOT_ACTIVE
                        else -> SettingsObsidian.DOT_IDLE
                    }
                )
            }
        }
        val memCount = try { StructuredMemoryLayer.count() } catch (_: Throwable) { 0 }
        val perms = try { AiraSelfAwareness.inspectPermissions(this) } catch (_: Throwable) { PermissionSnapshot() }
        val caps = try { AiraSelfAwareness.evaluateCapabilities(this) } catch (_: Throwable) { emptyList() }
        val capsUsable = caps.count { it.state == CapabilityState.AVAILABLE || it.state == CapabilityState.AVAILABLE_WITH_LIMITATIONS }
        val missingCount = perms.missingList().size
        val devSnap = try { PhoneDeviceInspector.snapshot(this) } catch (_: Throwable) { null }
        topRow.put(statusDot, dp(8), dp(8), r = 6)
        topRow.put(tv("AIRA 2.0  •  Caps: $capsUsable/${caps.size}  •  Mem: $memCount  •  Acc: ${if (perms.accessibilityConnected) "ON" else "OFF"}  •  Sentinel: ${Sentinel.mode().shortLabel}", 10.5f, SettingsObsidian.TEXT_PRIMARY, true), 0, -2, 1f)
        topRow.put(tv(snap.state.name.replace("_", " ").take(14), 9f, 0xFFFFFFFF.toInt(), true).apply {
            val badgeCol = when {
                brainRunning -> SettingsObsidian.CRIMSON
                snap.state == AgentState.COMPLETED -> 0xFF1F4D2E.toInt()
                snap.state == AgentState.FAILED -> 0xFF7F1D1D.toInt()
                snap.state == AgentState.WAITING_FOR_INFORMATION -> 0xFF92400E.toInt()
                Llm.hasAnyKey() -> 0xFF1F4D2E.toInt()
                else -> 0xFF2D2D36.toInt()
            }
            background = SettingsObsidian.cardBg(badgeCol, SettingsObsidian.CARD_STROKE, dp(10).toFloat())
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }, -2, -2)
        head.put(topRow, b = 6)

        if (devSnap != null) {
            head.put(tv("Phone: ${devSnap.batteryPercent}%${if (devSnap.charging) " ⚡" else ""}  •  RAM ${devSnap.availRamMb}/${devSnap.totalRamMb}MB  •  ${devSnap.networkStatus}  •  Missing Perms: $missingCount", 10f, SettingsObsidian.TEXT_MUTED), b = 4)
        }
        if (snap.statusMessage.isNotBlank() && snap.state != AgentState.IDLE) {
            val prog = if (snap.totalSteps > 0) " (${snap.completedSteps}/${snap.totalSteps})" else ""
            head.put(tv("${snap.state.label}$prog — ${snap.statusMessage.take(110)}", 10.5f, SettingsObsidian.TEXT_MUTED), b = 6)
        }

        val inputRow = lin(false).apply { gravity = Gravity.CENTER_VERTICAL }
        val goalEt = EditText(this).apply {
            hint = "AIRA ko goal do (Urdu / Roman Urdu / English)…"
            setHintTextColor(SettingsObsidian.TEXT_MUTED)
            setTextColor(SettingsObsidian.TEXT_PRIMARY)
            textSize = 13f
            minLines = 1; maxLines = 3
            background = SettingsObsidian.cardBg(0xFF101014.toInt(), SettingsObsidian.PILL_STROKE, dp(12).toFloat())
            setPadding(dp(12), dp(9), dp(12), dp(9))
        }
        inputRow.put(goalEt, 0, -2, 1f, r = 8)
        val runBtn = tv(if (brainRunning) "Stop" else "Run AIRA", 12.5f, 0xFFFFFFFF.toInt(), true).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = SettingsObsidian.cardBg(if (brainRunning) 0xFF7F1D1D.toInt() else SettingsObsidian.CRIMSON, SettingsObsidian.CRIMSON_STROKE, dp(14).toFloat())
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                if (brainRunning) {
                    AiraBrain2.get(this@MainActivity).requestStop()
                    toast("AIRA stopping…")
                    render(false)
                } else {
                    val g = goalEt.text.toString().trim()
                    if (g.isEmpty()) toast("Pehle koi goal likho")
                    else if (!Llm.hasAnyKey() && !AiraBrain2.isSelfAwarenessQuery(g)) toast("Pehle Settings mein AI API key daalo")
                    else {
                        goalEt.setText("")
                        toast("AIRA 2.0 started…")
                        AiraBrain2.runAsync(this@MainActivity, g) {
                            hd.post { if (cur == "agent") render(false) }
                        }
                        render(false)
                    }
                }
            }
        }
        inputRow.put(runBtn, -2, -2)
        head.put(inputRow)

        val rows = ArrayList<Row>()
        val pendingApproval = Sentinel.pending
        if (pendingApproval != null) {
            rows.add(Row("shield", "Sentinel Approval Waiting: ${pendingApproval.tool}", pendingApproval.summary.replace("\n", " • ").take(75), badge = "ACTION", act = {
                Sentinel.showPendingIfAny(this@MainActivity)
            }))
        }

        val cp = try { AiraBrain2.get(this).loadCheckpoint() } catch (_: Throwable) { null }
        if (!brainRunning && cp != null && (cp.status == AgentState.PAUSED || cp.steps.any { it.status == TaskStepStatus.PENDING || it.status == TaskStepStatus.PAUSED })) {
            rows.add(Row("play", "Resume Checkpoint: ${cp.goal.take(40)}", PlanningEngine.progressText(cp) + " • Tap to resume", badge = "SAVED", act = {
                if (AiraBrain2.resumeCheckpointAsync(this@MainActivity) { hd.post { if (cur == "agent") render(false) } }) {
                    toast("Resuming from checkpoint…"); render(false)
                }
            }))
            rows.add(Row("power", "Clear Saved Checkpoint", "Discard unfinished checkpoint", danger = true, act = {
                AiraBrain2.clearCheckpoint(this@MainActivity); toast("Checkpoint cleared"); render(false)
            }))
        }

        rows.add(Row("sparkle", "AIRA Brain 2.0 Chat Mode", "Typed chat uses Understanding → Plan → Verify", sw = Store.b("agent_chat", true), onSw = { Store.put("agent_chat", it); render(false) }))
        rows.add(Row("clock", "Proactive Questions", "Quiet hours 23:00–07:00 • Max 3/day", sw = Store.b("proactive_enabled", true), onSw = { Store.put("proactive_enabled", it); render(false) }))
        rows.add(Row("bell", "Proactive Notifications", "Allow background reminders (respects limits)", sw = Store.b("proactive_notifs", false), onSw = { Store.put("proactive_notifs", it); render(false) }))
        rows.add(Row("key", "AI Engine & Fallback", Llm.activeEngineSummary(), act = { go("set_ai") }))
        val connOk = try { ConnectionsHub.connectedCount() } catch (_: Throwable) { 0 }
        rows.add(Row("globe", "Connectors", "$connOk/5 connected • Google, YouTube, Facebook, Instagram, TikTok", act = { go("connections") }))
        rows.add(Row("memory", "Self-Awareness & Registry", "$capsUsable/${caps.size} caps • ${ToolRegistry.all().size} tools • $memCount mem", act = {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("AIRA System Report")
                .setMessage(AiraSelfAwareness.systemReport(this@MainActivity))
                .setPositiveButton("Close", null).show()
        }))
        rows.add(Row("shield", "Permissions & Missing ($missingCount)", perms.summaryLine().take(72), act = {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Permission Report")
                .setMessage(AiraSelfAwareness.permissionReport(this@MainActivity))
                .setPositiveButton("Open Settings") { _, _ -> go("perms") }
                .setNegativeButton("Close", null).show()
        }))
        rows.add(Row("info", "Recent Tool Errors", "Inspect real ActivityLog error entries", act = {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Recent Errors")
                .setMessage(AiraSelfAwareness.recentErrorsReport())
                .setPositiveButton("Close", null).show()
        }))

        if (brainRunning) {
            rows.add(Row("clock", "Pause Current Task", "Saves checkpoint for later resume", act = {
                AiraBrain2.get(this@MainActivity).requestPause(); render(false)
            }))
        } else if (snap.state == AgentState.PAUSED) {
            rows.add(Row("play", "Resume Paused State", "Reset paused flag to continue", act = {
                AiraBrain2.get(this@MainActivity).resume(); render(false)
            }))
        }

        val lastRes = AiraBrain2.lastResult
        if (lastRes != null) {
            val badge = lastRes.state.name.replace("_", " ").take(12)
            rows.add(Row(if (lastRes.state == AgentState.COMPLETED) "check" else if (lastRes.state == AgentState.FAILED) "power" else "info",
                "Latest (${lastRes.understanding.intent.name}): ${lastRes.understanding.rawText.take(40)}",
                lastRes.answer.replace("\n", " • ").take(95),
                badge = badge))
            for (r in lastRes.results.takeLast(4)) {
                rows.add(Row(if (r.ok) "bolt" else "power", "Tool: ${r.toolName} (${if (r.ok) "OK" else if (r.blocked) "BLOCKED" else "FAIL"})",
                    r.error.ifBlank { r.output }.take(86)))
            }
        }

        val proactive = try { ProactiveIntelligence.evaluateCandidate(Brain.active) } catch (_: Throwable) { null }
        if (proactive != null) {
            rows.add(Row("sparkle", "AIRA asks (${proactive.kind.label})", proactive.question.take(86), act = {
                ProactiveIntelligence.policy.markSent(proactive.id)
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("AIRA Proactive Question")
                    .setMessage(proactive.question)
                    .setPositiveButton("Discuss") { _, _ -> goalEt.setText("Yes: ${proactive.reason}") }
                    .setNegativeButton("Dismiss") { _, _ -> ProactiveIntelligence.policy.markRejected(proactive.id); render(false) }
                    .show()
            }))
        }

        val presets = listOf(
            "Self-Awareness Check" to "تمہارے اندر کیا کیا صلاحیتیں ہیں؟",
            "Device Status Brief" to "Check my device status, reminders, and today's expense summary, then give me a short Urdu briefing.",
            "Habits & Expenses" to "Show my habits summary and expense summary, and suggest one practical improvement.",
            "Screen Control Task" to "Open Auto Tasks for multi-step app automation"
        )
        for ((title, prompt) in presets) {
            rows.add(Row("play", "Preset: $title", prompt.take(66) + "…", act = {
                if (title == "Screen Control Task") go("tasks")
                else if (!Llm.hasAnyKey() && !AiraBrain2.isSelfAwarenessQuery(prompt)) toast("Pehle Settings mein AI API key daalo")
                else {
                    toast("AIRA 2.0 running preset…")
                    AiraBrain2.runAsync(this@MainActivity, prompt) {
                        hd.post { if (cur == "agent") render(false) }
                    }
                    render(false)
                }
            }))
        }
        return rowsView(rows, head, compact = true, rowsPerPage = 6)
    }

    private fun taskView(): View {
        val t = if (Tasks.current?.id == taskViewId) Tasks.current else Tasks.history().firstOrNull { it.id == taskViewId }
        if (t == null) return rowsView(listOf(Row("info", "Task nahi mila")))
        val rows = ArrayList<Row>()
        val prog = Tasks.planProgress(t)
        rows.add(Row(if (t.status == "done") "check" else "info", t.goal.take(100),
            t.status + (if (prog.isNotBlank()) " | $prog" else "") + (if (t.summary.isNotBlank()) " | " + t.summary.take(80) else "")))
        if (Tasks.running && Tasks.current?.id == t.id) {
            if (t.status == "paused") rows.add(Row("check", "Resume Task", "Aage badhao", act = { Tasks.resume(); render(false) }))
            else rows.add(Row("clock", "Pause Task", "Thodi der roko", act = { Tasks.pause(); render(false) }))
            rows.add(Row("power", "Stop Task", danger = true, act = { Tasks.stop(); render(false) }))
        }
        val planSnap = synchronized(t.plan) { ArrayList(t.plan) }
        for (p in planSnap) {
            val badge = when (p.status) {
                "done" -> "DONE"
                "running" -> "RUN"
                "failed" -> "FAIL"
                else -> "WAIT"
            }
            val ic = when (p.status) {
                "done" -> "check"
                "running" -> "play"
                "failed" -> "power"
                else -> "clock"
            }
            rows.add(Row(ic, "Plan ${p.index}: ${p.title.take(80)}", if (p.status == "running") "Abhi chal raha hai" else p.status, badge = badge))
        }
        val st = synchronized(t.steps) { ArrayList(t.steps) }
        for (i in st.indices.reversed()) rows.add(Row("chev", st[i].take(130)))
        if (st.isEmpty()) rows.add(Row("clock", "Abhi koi step nahi"))
        return rowsView(rows)
    }

    private fun recallScreen(): View {
        val hits = Memory.searchList(recallQ, 25)
        val rows = ArrayList<Row>()
        rows.add(Row("search", "Dhoondo: " + recallQ.ifBlank { "(sawal likho)" }, "Tap karke naya sawal poochho",
            act = { ask("Kya dhoondhna hai? (jaise: kal maine kya kaha tha)", recallQ) { recallQ = it; render(false) } }))
        if (hits.isEmpty()) rows.add(Row("info", "Kuch nahi mila", "Dusre lafz try karo. 'kal', 'aaj', 'pichle hafte' bhi chalta hai."))
        for (h in hits) rows.add(Row(when (h.who) { "Tum" -> "user"; "Kaam" -> "bolt"; "Yaad" -> "star"; else -> "chat" },
            h.text.take(110), (Memory.stamp(h.t) + " | " + h.who).trim(' ', '|')))
        return rowsView(rows)
    }

    private fun about(): View {
        val code = Updater.currentVersionCode(this)
        val relLabel = Updater.currentReleaseLabel(this)
        val certShort = Updater.installedCertSha256(this).take(16).ifBlank { "unavailable" }
        return CosmicSettingsTools.buildAboutUpdates(
            act = this,
            verName = ver(),
            verCode = code,
            relLabel = relLabel,
            certShort = certShort,
            onBack = { back() },
            onCheckUpdate = { checkUpdate() },
            onEditRepo = { askRepo { render(false) } },
            onOpenAdvanced = { go("advanced") },
            onRefresh = { render(false) }
        )
    }

    private fun LogoBox(): View = ImageView(this).apply {
        setImageResource(R.drawable.sara_logo); scaleType = ImageView.ScaleType.CENTER_CROP
        background = shape(0xFF050000.toInt(), 18, Th.ac, 1); outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true
    }
}
