package com.sara.assistant

import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Jab accessibility ko button nahi dikhte (InShot, CapCut, games): screenshot Gemini ko dikha kar button ki jagah poochhna. */
object Vision {
    class Found(val x: Float, val y: Float, val label: String)

    /** (Found, "") ya (null, wajah) */
    fun locate(svc: SaraAccessibilityService, desc: String): Pair<Found?, String> {
        if (desc.isBlank()) return Pair(null, "description khali hai")
        if (Privacy.locked()) return Pair(null, "Privacy Lock ON hai")
        val pkg = svc.activePkg()
        if (Privacy.blocked(pkg)) return Pair(null, "Ye app ($pkg) protected hai, ULTRON ise nahi dekhegi.")
        if (!Store.b("vision", true)) return Pair(null, "Screen Vision band hai (Settings > Advanced mein ON karo).")
        Privacy.log("click_visual", "$pkg: ${desc.take(40)}")
        val latch = CountDownLatch(1)
        val box = arrayOfNulls<ByteArray>(1)
        svc.screenshotBytes(1080, 80) { b -> box[0] = b; latch.countDown() }
        latch.await(6, TimeUnit.SECONDS)
        val img = box[0] ?: return Pair(null, "screenshot nahi mila (Android 11+ chahiye, ya screen secure hai)")
        val model = Store.s("agentmodel", Llm.DEFAULT_TEXT_MODEL).ifEmpty { Llm.DEFAULT_TEXT_MODEL }
        val q = "This is a screenshot of an Android phone. Find the single best UI element that matches: \"$desc\". " +
            "If it is not clearly visible, set found to false. Reply with JSON only: " +
            "{\"found\":true,\"label\":\"what you see there\",\"box_2d\":[ymin,xmin,ymax,xmax]} " +
            "with all four numbers normalized to 0-1000 relative to the whole image."
        val raw = Llm.ask("You locate UI elements in Android screenshots. Reply with JSON only.", listOf(Pair("user", q)), 500, true, img, model)
            ?: return Pair(null, "Gemini jawab nahi de saka: " + Llm.lastError.take(80))
        val j = try {
            val s = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            JSONObject(s.substring(s.indexOf('{'), s.lastIndexOf('}') + 1))
        } catch (e: Exception) { return Pair(null, "jawab samajh nahi aaya") }
        if (!j.optBoolean("found", false)) return Pair(null, "'$desc' screen par saaf nazar nahi aaya. Doosra naam/description try karo ya scroll karo.")
        val b = j.optJSONArray("box_2d")
        if (b == null || b.length() < 4) return Pair(null, "jagah nahi mili")
        val ymin = b.optDouble(0); val xmin = b.optDouble(1); val ymax = b.optDouble(2); val xmax = b.optDouble(3)
        if (xmax <= xmin || ymax <= ymin) return Pair(null, "jagah ghalat aayi")
        val rs = svc.realSize()
        val cx = ((xmin + xmax) / 2.0 / 1000.0 * rs.x).toFloat().coerceIn(2f, rs.x - 2f)
        val cy = ((ymin + ymax) / 2.0 / 1000.0 * rs.y).toFloat().coerceIn(2f, rs.y - 2f)
        return Pair(Found(cx, cy, j.optString("label").ifBlank { desc }.take(60)), "")
    }
}
