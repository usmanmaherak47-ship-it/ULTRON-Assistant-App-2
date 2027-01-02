package com.sara.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Point
import android.os.Looper
import android.view.WindowManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream

class SaraAccessibilityService : AccessibilityService() {
    companion object { @Volatile var inst: SaraAccessibilityService? = null }

    /** read_screen ki list ka ek item (click_index ke liye) */
    private class El(val node: AccessibilityNodeInfo, val r: Rect)
    @Volatile private var els: List<El> = emptyList()
    @Volatile private var elsPkg = ""
    @Volatile private var elsAt = 0L
    @Volatile var lastClickNote = ""
    @Volatile var lastClickPath = ""

    /** Asli screen ka size (navigation bar samet). Pehle bina nav-bar ki unchai li ja rahi thi, isliye neeche ke tap upar lagte the. */
    @Suppress("DEPRECATION")
    fun realSize(): Point {
        val p = Point()
        try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealSize(p) } catch (e: Exception) { }
        if (p.x <= 0 || p.y <= 0) { val dm = resources.displayMetrics; p.set(dm.widthPixels, dm.heightPixels) }
        return p
    }

    private var cursor: AiraCursorOverlay? = null

    private fun showCursorClick(x: Float, y: Float, typing: Boolean = false) {
        if (Store.b("acc_cursor", true)) cursor?.showClick(x, y, typing)
    }

    private fun showCursorSwipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        if (Store.b("acc_cursor", true)) cursor?.showSwipe(x1, y1, x2, y2)
    }

    fun previewCursorGesture(): String {
        val rs = realSize()
        showCursorClick(rs.x * 0.52f, rs.y * 0.48f, typing = false)
        val pkg = activePkg().ifBlank { packageName }
        val nodeCount = try {
            val r = rootInActiveWindow
            if (r != null && Store.b("acc_screen_read", true)) {
                val out = ArrayList<El>()
                collect(r, out, StringBuilder(), rs.x, rs.y, 0)
                out.size
            } else 0
        } catch (_: Throwable) { 0 }
        Privacy.log("accessibility_test", "$pkg ($nodeCount nodes)")
        return "Accessibility active • $pkg • $nodeCount interactive nodes detected"
    }

    override fun onServiceConnected() {
        inst = this
        try { cursor = AiraCursorOverlay(this) } catch (_: Throwable) { }
    }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = e.packageName?.toString().orEmpty()
            if (pkg.isNotBlank()) {
                try { ProactiveBrain.onForegroundAppChanged(applicationContext, pkg) } catch (_: Throwable) { }
            }
        }
    }
    override fun onInterrupt() {}
    override fun onDestroy() {
        try { cursor?.destroy() } catch (_: Throwable) { }
        cursor = null
        inst = null
        super.onDestroy()
    }

    fun home() { performGlobalAction(GLOBAL_ACTION_HOME) }

    /** Active window ka root. Kabhi kabhi thodi der null rehta hai, isliye jaldi dobara try. */
    private fun root(): AccessibilityNodeInfo? {
        for (i in 0 until 4) {
            val r = rootInActiveWindow
            if (r != null) return r
            try { Thread.sleep(25) } catch (_: Exception) { }
        }
        return null
    }

    fun activePkg(): String = rootInActiveWindow?.packageName?.toString() ?: ""

    fun pressKey(k: String): Boolean = when (k.lowercase()) {
        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        "lock" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false
        "screenshot" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false
        "enter" -> submit()
        else -> false
    }

    /** Keyboard ka Enter/Send/Search: pehle IME action, warna screen ka button. */
    fun submit(): Boolean {
        val r = root() ?: return false
        val f = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (f != null && Build.VERSION.SDK_INT >= 30 &&
            f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return true
        for (s in listOf("Send", "Search", "Go", "Done", "Submit")) if (clickText(s, true)) return true
        return false
    }

    // ---- screen reading: numbered list ----
    private fun collect(n: AccessibilityNodeInfo, out: ArrayList<El>, sb: StringBuilder, sw: Int, sh: Int, depth: Int) {
        if (out.size >= 140 || sb.length > 6000 || depth > 40) return
        if (!n.isVisibleToUser) return
        val r = Rect()
        n.getBoundsInScreen(r)
        val onScreen = r.width() > 0 && r.height() > 0 && r.right > 0 && r.bottom > 0 &&
            r.left < sw && r.top < sh
        if (onScreen) {
            val secure = n.isPassword
            val txt = if (secure) null else n.text?.toString()
            val desc = n.contentDescription?.toString()
            val hint = n.hintText?.toString()
            var label: String? = null
            var kind = ""
            if (secure) {
                kind = "input"
                label = "(secure field, type nahi karungi)"
            } else if (n.isEditable) {
                kind = "input"
                label = if (!txt.isNullOrBlank() && !n.isShowingHintText) txt else "(khali) " + (hint ?: desc ?: "")
            } else if (!txt.isNullOrBlank()) label = txt
            else if (!desc.isNullOrBlank()) label = desc
            if (label != null) {
                if (kind.isEmpty()) kind = when {
                    n.isCheckable -> if (n.isChecked) "chk:ON" else "chk:OFF"
                    n.isClickable -> "btn"
                    n.isScrollable -> "scroll"
                    else -> ""
                }
                out.add(El(n, r))
                val cx = ((r.centerX().toFloat() / sw) * 100).toInt()
                val cy = ((r.centerY().toFloat() / sh) * 100).toInt()
                sb.append('#').append(out.size).append(' ')
                if (kind.isNotEmpty()) sb.append('[').append(kind).append("] ")
                sb.append(label.take(100).replace('\n', ' ')).append(" @").append(cx).append(',').append(cy).append('\n')
            } else if (n.isClickable && n.childCount == 0) {
                out.add(El(n, r))
                val id = n.viewIdResourceName?.substringAfterLast('/') ?: "item"
                val cx = ((r.centerX().toFloat() / sw) * 100).toInt()
                val cy = ((r.centerY().toFloat() / sh) * 100).toInt()
                sb.append('#').append(out.size).append(" [btn] ").append(id).append(" @").append(cx).append(',').append(cy).append('\n')
            }
        }
        for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, out, sb, sw, sh, depth + 1) }
    }

    fun readScreen(): String {
        if (!Store.b("acc_screen_read", true)) return "Screen Reading disabled in Device > Accessibility."
        val root = root() ?: return "screen padh nahi paa rahi (koi window active nahi, phone lock to nahi?)"
        val pkg = root.packageName?.toString() ?: ""
        if (Privacy.blocked(pkg)) {
            els = emptyList()
            Privacy.log("blocked", pkg)
            return "Ye app ($pkg) protected hai (bank / payment / password). ULTRON ise nahi padhegi. User khud kare."
        }
        Privacy.log("read_screen", pkg)
        val rs = realSize()
        val out = ArrayList<El>()
        val sb = StringBuilder("app: $pkg\n(@x,y = screen par jagah, percent mein)\n")
        collect(root, out, sb, rs.x, rs.y, 0)
        els = out
        elsPkg = pkg
        elsAt = System.currentTimeMillis()
        if (out.size < 4) sb.append("(bahut kam items mile: ye app custom-drawn lagti hai. Button chunne ke liye click_visual(description) use karo)\n")
        return sb.toString().take(7000)
    }

    // ---- typing ----
    fun typeText(t: String, replace: Boolean = false): Boolean {
        if (!Store.b("acc_type_text", true)) return false
        val root = root() ?: return false
        var n: AccessibilityNodeInfo? = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (n == null || !n.isEditable) n = bestEditable(root)
        if (n == null || n.isPassword) return false
        if (!n.isFocused) {
            n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            try { Thread.sleep(90) } catch (e: Exception) { }
        }
        try {
            val nr = Rect(); n.getBoundsInScreen(nr)
            if (!nr.isEmpty) showCursorClick(nr.centerX().toFloat(), nr.centerY().toFloat(), typing = true)
        } catch (_: Throwable) { }
        val showing = n.isShowingHintText
        val cur = if (!replace && n.text != null && !showing) n.text.toString() else ""
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, cur + t)
        var forceReplace = false
        if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) {
            try { Thread.sleep(90) } catch (e: Exception) { }
            n.refresh()
            val want = (cur + t).length
            val got = n.text?.length ?: 0
            // lamba text: kai apps beech mein kaat deti hain, to asli length check karo
            if (t.length < 300 || got >= want - 2) return true
            lastClickNote = "SET_TEXT se sirf $got/$want akshar bane, paste se dobara"
            forceReplace = true
        }
        // fallback: clipboard se paste
        return try {
            val len = if (showing && !forceReplace) 0 else (n.text?.length ?: 0)
            val sel = Bundle()
            sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, if (replace || forceReplace) 0 else len)
            sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
            n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("sara", if (forceReplace && !replace) cur + t else t))
            n.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (e: Exception) { false }
    }

    private fun bestEditable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestTop = -1
        fun walk(x: AccessibilityNodeInfo) {
            if (x.isEditable && x.isVisibleToUser && !x.isPassword) {
                val r = Rect(); x.getBoundsInScreen(r)
                if (r.top > bestTop) { bestTop = r.top; best = x }
            }
            for (i in 0 until x.childCount) x.getChild(i)?.let { walk(it) }
        }
        walk(n)
        return best
    }

    // ---- clicking ----
    private fun matches(n: AccessibilityNodeInfo, t: String): Int {
        val a = n.text?.toString() ?: ""
        val d = n.contentDescription?.toString() ?: ""
        return when {
            a.equals(t, true) || d.equals(t, true) -> 2
            a.contains(t, true) || d.contains(t, true) -> 1
            else -> 0
        }
    }

    private fun findText(n: AccessibilityNodeInfo, t: String, skipEditable: Boolean, depth: Int,
                         best: Array<AccessibilityNodeInfo?>, score: IntArray) {
        if (depth > 40) return
        if (n.isVisibleToUser && !(skipEditable && n.isEditable)) {
            val m = matches(n, t)
            if (m > score[0]) { score[0] = m; best[0] = n }
        }
        if (score[0] == 2) return
        for (i in 0 until n.childCount) n.getChild(i)?.let { findText(it, t, skipEditable, depth + 1, best, score) }
    }

    private fun locate(t: String, skipEditable: Boolean): AccessibilityNodeInfo? {
        val root = root() ?: return null
        val best = arrayOfNulls<AccessibilityNodeInfo>(1)
        val score = intArrayOf(0)
        findText(root, t, skipEditable, 0, best, score)
        return best[0]
    }

    fun clickText(t: String, skipEditable: Boolean = false, force: Boolean = false): Boolean {
        if (!Store.b("acc_auto_click", true)) { lastClickNote = "Auto Click disabled in Device > Accessibility"; return false }
        val n = locate(t, skipEditable)
        if (n == null) { lastClickNote = "'$t' naam ka item screen par nahi mila (read_screen se sahi naam dekho)"; return false }
        if (Privacy.blocked(activePkg())) { lastClickNote = "protected app"; return false }
        val r = Rect(); n.getBoundsInScreen(r)
        return clickNode(n, r, false, force)
    }

    fun clickFirstText(vararg labels: String): Boolean {
        for (l in labels) if (clickText(l, true)) return true
        return false
    }

    /** Search results mein naam wala item (search field ko dobara nahi dabata). */
    fun clickSearchResult(q: String): Boolean {
        val root = root() ?: return false
        fun find(n: AccessibilityNodeInfo, d: Int): AccessibilityNodeInfo? {
            if (d > 40 || !n.isVisibleToUser) return null
            val label = listOfNotNull(n.text, n.contentDescription).joinToString(" ")
            if (!n.isEditable && label.contains(q, true)) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c, d + 1)?.let { return it } }
            return null
        }
        val n = find(root, 0) ?: return false
        val r = Rect(); n.getBoundsInScreen(r)
        return clickNode(n, r, false, false)
    }

    fun longClickText(t: String): Boolean {
        if (!Store.b("acc_auto_click", true)) { lastClickNote = "Auto Click disabled in Device > Accessibility"; return false }
        val n = locate(t, false)
        if (n == null) { lastClickNote = "'$t' naam ka item screen par nahi mila"; return false }
        val r = Rect(); n.getBoundsInScreen(r)
        return clickNode(n, r, true, true)
    }

    fun clickIndex(i: Int, force: Boolean = false): Boolean {
        if (!Store.b("acc_auto_click", true)) { lastClickNote = "Auto Click disabled in Device > Accessibility"; return false }
        val e = els.getOrNull(i - 1)
        if (e == null) { lastClickNote = "#$i number list mein nahi hai, pehle read_screen karo"; return false }
        if (System.currentTimeMillis() - elsAt > 45_000L) { lastClickNote = "list purani ho gayi, read_screen dobara karo"; return false }
        val cur = activePkg()
        if (cur.isNotEmpty() && elsPkg.isNotEmpty() && cur != elsPkg) { lastClickNote = "app badal gayi ($elsPkg se $cur), read_screen dobara karo"; return false }
        if (Privacy.blocked(cur)) { lastClickNote = "protected app"; return false }
        if (!e.node.refresh()) { lastClickNote = "ye item ab screen par nahi hai, read_screen dobara karo"; return false }
        return clickNode(e.node, e.r, false, force)
    }

    /** Sirf wahi node (ya uska chhota parent) jo sach mein usi button ka hissa ho; warna asli ungli jaisa tap. */
    private fun clickNode(n: AccessibilityNodeInfo, old: Rect, long: Boolean, force: Boolean): Boolean {
        val valid = n.refresh()
        val r = Rect()
        n.getBoundsInScreen(r)
        val u = if (valid && !r.isEmpty) r else old
        val nodeArea = maxOf(1L, u.width().toLong() * u.height())
        val act = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        if (!force) {
            var c: AccessibilityNodeInfo? = n
            var hops = 0
            while (c != null && hops < 4) {
                val ok = if (long) c.isLongClickable else c.isClickable
                if (ok) {
                    val cr = Rect()
                    c.getBoundsInScreen(cr)
                    val area = cr.width().toLong() * cr.height()
                    if (cr.contains(u.centerX(), u.centerY()) && area <= nodeArea * 6L && c.performAction(act)) {
                        lastClickPath = "action"
                        showCursorClick(u.centerX().toFloat(), u.centerY().toFloat(), typing = false)
                        return true
                    }
                    break   // bada container mila: uske click par bharosa nahi
                }
                c = c.parent
                hops++
            }
        }
        lastClickPath = "gesture"
        val x = u.centerX().toFloat()
        val y = u.centerY().toFloat()
        showCursorClick(x, y, typing = false)
        val ok = if (long) gesture(Path().apply { moveTo(x, y) }, 700) else tapPx(x, y)
        if (!ok) lastClickNote = "ungli-tap poora nahi hua"
        return ok
    }

    // ---- gestures ----
    /** Gesture bhej kar uske poore hone ka intezaar (worker thread par). */
    private fun gesture(p: Path, ms: Long): Boolean {
        val latch = CountDownLatch(1)
        var completed = false
        val cb = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { completed = true; latch.countDown() }
            override fun onCancelled(g: GestureDescription?) { latch.countDown() }
        }
        val onMain = Looper.myLooper() == Looper.getMainLooper()
        val sent = dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build(), if (onMain) null else cb, null)
        if (!sent) return false
        if (onMain) return true
        latch.await(ms + 600L, TimeUnit.MILLISECONDS)
        return completed
    }

    fun tapPx(x: Float, y: Float): Boolean {
        showCursorClick(x, y, typing = false)
        return gesture(Path().apply { moveTo(x, y) }, 45)
    }

    fun tap(xp: Float, yp: Float): Boolean {
        if (!Store.b("acc_auto_click", true)) { lastClickNote = "Auto Click disabled in Device > Accessibility"; return false }
        if (Privacy.blocked(activePkg())) { lastClickNote = "protected app"; return false }
        val rs = realSize()
        return tapPx(rs.x * xp, rs.y * yp)
    }

    // ---- verification: kya screen sach mein badli? ----
    class Snap(val sig: Int, val thumb: IntArray?)

    fun accSig(): Int {
        val root = rootInActiveWindow ?: return 0
        var h = (root.packageName?.toString() ?: "").hashCode()
        var count = 0
        fun walk(n: AccessibilityNodeInfo, d: Int) {
            if (d > 25 || count > 300 || !n.isVisibleToUser) return
            count++
            h = h * 31 + (n.text?.toString() ?: "").hashCode()
            h = h * 31 + (n.contentDescription?.toString() ?: "").hashCode()
            if (n.isChecked) h += 7
            if (n.isSelected) h += 13
            if (n.isFocused) h += 17
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, d + 1) }
        }
        walk(root, 0)
        return h * 31 + count
    }

    /** 24x48 chhoti tasveer (sirf is baat ki jaanch ke liye ke screen badli; kahin bheji nahi jati). */
    fun thumb(): IntArray? {
        if (Build.VERSION.SDK_INT < 30 || !Store.b("vision", true)) return null
        val latch = CountDownLatch(1)
        val res = arrayOfNulls<IntArray>(1)
        screenshotRaw { bmp ->
            if (bmp != null) {
                try {
                    val sm = Bitmap.createScaledBitmap(bmp, 24, 48, true)
                    val px = IntArray(24 * 48)
                    sm.getPixels(px, 0, 24, 0, 0, 24, 48)
                    res[0] = IntArray(px.size) { val c = px[it]; (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3 }
                } catch (e: Exception) { }
            }
            latch.countDown()
        }
        latch.await(3, TimeUnit.SECONDS)
        return res[0]
    }

    fun accSigSnap(): Snap = Snap(accSig(), null)

    fun snap(): Snap = Snap(accSig(), thumb())

    fun changed(a: Snap, b: Snap): Boolean {
        if (a.sig != b.sig) return true
        val x = a.thumb
        val y = b.thumb
        if (x != null && y != null && x.size == y.size) {
            var d = 0L
            for (i in x.indices) d += Math.abs(x[i] - y[i])
            return d.toDouble() / (x.size * 255.0) > 0.012
        }
        return false
    }

    /** Ungli ki direction: up = neeche ka content / agla reel */
    fun swipe(dir: String): Boolean {
        val rs = realSize()
        val w = rs.x.toFloat()
        val h = rs.y.toFloat()
        val p = Path()
        when (dir.lowercase()) {
            "up" -> { p.moveTo(w / 2f, h * 0.75f); p.lineTo(w / 2f, h * 0.25f); showCursorSwipe(w / 2f, h * 0.75f, w / 2f, h * 0.25f) }
            "down" -> { p.moveTo(w / 2f, h * 0.25f); p.lineTo(w / 2f, h * 0.75f); showCursorSwipe(w / 2f, h * 0.25f, w / 2f, h * 0.75f) }
            "left" -> { p.moveTo(w * 0.8f, h / 2f); p.lineTo(w * 0.2f, h / 2f); showCursorSwipe(w * 0.8f, h / 2f, w * 0.2f, h / 2f) }
            "right" -> { p.moveTo(w * 0.2f, h / 2f); p.lineTo(w * 0.8f, h / 2f); showCursorSwipe(w * 0.2f, h / 2f, w * 0.8f, h / 2f) }
            else -> return false
        }
        return gesture(p, 120)
    }

    /** direction = jis taraf ka content dekhna hai (down = neeche ka content) */
    fun scroll(dir: String): Boolean {
        val d = dir.lowercase()
        val n = root()?.let { bigScrollable(it) }
        if (n != null) {
            val ok = when (d) {
                "up" -> n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                "left" -> n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id)
                "right" -> n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id)
                else -> n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            }
            if (ok) return true
        }
        return swipe(when (d) { "up" -> "down"; "left" -> "right"; "right" -> "left"; else -> "up" })
    }

    private fun bigScrollable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0
        fun walk(x: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40) return
            if (x.isScrollable && x.isVisibleToUser) {
                val r = Rect(); x.getBoundsInScreen(r)
                val a = r.width() * r.height()
                if (a > bestArea) { bestArea = a; best = x }
            }
            for (i in 0 until x.childCount) x.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(n, 0)
        return best
    }

    /** Poora screenshot (Bitmap). Protected app / Privacy Lock par kabhi nahi. */
    fun screenshotRaw(cb: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30 || Privacy.locked() || Privacy.blocked(activePkg())) { cb(null); return }
        takeScreenshotApi30(cb)
    }

    @android.annotation.TargetApi(30)
    private fun takeScreenshotApi30(cb: (Bitmap?) -> Unit) {
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                    val buf = r.hardwareBuffer
                    try {
                        val hw = Bitmap.wrapHardwareBuffer(buf, r.colorSpace)
                        val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        cb(bmp)
                    } catch (_: Exception) { cb(null) }
                    finally { try { buf.close() } catch (_: Throwable) { } }
                }
                override fun onFailure(code: Int) { cb(null) }
            })
        } catch (_: Exception) { cb(null) }
    }

    /** Screenshot JPEG bytes (agent / click_visual ke liye). Fail par null. */
    fun screenshotBytes(width: Int = 720, quality: Int = 60, cb: (ByteArray?) -> Unit) {
        screenshotRaw { bmp ->
            if (bmp == null || bmp.width <= 0 || bmp.height <= 0) cb(null)
            else try {
                val tw = width.coerceAtLeast(1)
                val th = (bmp.height.toLong() * tw / bmp.width).toInt().coerceAtLeast(1)
                val sm = Bitmap.createScaledBitmap(bmp, tw, th, true)
                val os = ByteArrayOutputStream()
                sm.compress(Bitmap.CompressFormat.JPEG, quality, os)
                cb(os.toByteArray())
            } catch (_: Exception) { cb(null) }
        }
    }

    // ---- screenshot -> Gemini Live ----
    fun screenshot(done: (String) -> Unit) {
        Privacy.log("analyze_screen", activePkg())
        val textSummary = try { readScreen().take(1200) } catch (_: Throwable) { "" }
        screenshotBytes(640, 55) { b ->
            if (b != null) {
                Brain.gl?.sendImage(b)
                done(if (textSummary.isNotBlank()) "screenshot bhej diya. Screen text:\n$textSummary" else "screenshot bhej diya, ab usse dekhkar batao")
            } else {
                done(textSummary.ifBlank { readScreen() })
            }
        }
    }
}
