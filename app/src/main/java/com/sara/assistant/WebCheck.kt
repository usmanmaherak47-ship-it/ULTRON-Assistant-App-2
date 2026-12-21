package com.sara.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Page ko chhupe hue WebView mein asli tarah chala kar dekhna: JS error, gum files, khali page, bekar buttons. */
object WebCheck {
    class Result(val errors: List<String>, val textLen: Int, val buttons: Int, val clicked: Int)

    private const val SMOKE = "(function(){var o={text:0,buttons:0,clicked:0,err:[],broken:[]};try{" +
        "window.addEventListener('submit',function(e){e.preventDefault()},true);" +
        "o.text=document.body?document.body.innerText.length:0;" +
        "var els=[].slice.call(document.querySelectorAll('button,[onclick],input[type=submit],input[type=button]')).slice(0,40);o.buttons=els.length;" +
        "els.forEach(function(e){try{e.click();o.clicked++}catch(x){o.err.push(String(x))}});" +
        "[].slice.call(document.querySelectorAll('a[href^=\"#\"]')).slice(0,20).forEach(function(a){try{a.click()}catch(x){}});" +
        "o.broken=[].slice.call(document.images).filter(function(i){return i.complete&&i.naturalWidth===0}).map(function(i){return i.getAttribute('src')}).slice(0,6);" +
        "}catch(x){o.err.push(String(x))}return JSON.stringify(o)})()"

    fun check(ctx: Context, url: String, timeoutMs: Long = 20000): Result {
        val errors: MutableList<String> = Collections.synchronizedList(ArrayList<String>())
        val latch = CountDownLatch(1)
        val info = arrayOf("")
        val main = Handler(Looper.getMainLooper())
        var wv: WebView? = null
        main.post {
            try {
                val w = WebView(ctx.applicationContext)
                wv = w
                w.settings.javaScriptEnabled = true
                w.settings.domStorageEnabled = true
                w.webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                        if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR)
                            errors.add("JS error: ${m.message().take(160)} (${m.sourceId().substringAfterLast('/')}:${m.lineNumber()})")
                        return true
                    }
                    override fun onJsAlert(v: WebView?, u: String?, msg: String?, r: JsResult): Boolean { r.confirm(); return true }
                    override fun onJsConfirm(v: WebView?, u: String?, msg: String?, r: JsResult): Boolean { r.confirm(); return true }
                    override fun onJsPrompt(v: WebView?, u: String?, msg: String?, d: String?, r: JsPromptResult): Boolean { r.confirm(d ?: "test"); return true }
                }
                w.webViewClient = object : WebViewClient() {
                    override fun onReceivedError(v: WebView?, req: WebResourceRequest, err: WebResourceError) {
                        errors.add("LOAD error: ${req.url.toString().substringAfter("8765/")} (${err.description})")
                    }
                    override fun onReceivedHttpError(v: WebView?, req: WebResourceRequest, resp: WebResourceResponse) {
                        errors.add("HTTP ${resp.statusCode}: ${req.url.toString().substringAfter("8765/")} (file nahi mili)")
                    }
                    override fun onPageFinished(v: WebView, u: String) {
                        main.postDelayed({
                            v.evaluateJavascript(SMOKE) { r ->
                                info[0] = r ?: ""
                                main.postDelayed({ latch.countDown() }, 900)
                            }
                        }, 1500)
                    }
                }
                w.loadUrl(url)
            } catch (e: Exception) { errors.add("WebView nahi chala: ${e.message}"); latch.countDown() }
        }
        latch.await(timeoutMs + 4000, TimeUnit.MILLISECONDS)
        main.post { try { wv?.stopLoading(); wv?.destroy() } catch (e: Exception) { } }
        var text = -1
        var buttons = 0
        var clicked = 0
        try {
            val raw = JSONTokener(info[0]).nextValue() as? String
            if (raw != null) {
                val j = JSONObject(raw)
                text = j.optInt("text", -1)
                buttons = j.optInt("buttons")
                clicked = j.optInt("clicked")
                val er = j.optJSONArray("err")
                if (er != null) for (i in 0 until er.length()) errors.add("Button click error: ${er.optString(i).take(140)}")
                val br = j.optJSONArray("broken")
                if (br != null) for (i in 0 until br.length()) errors.add("Tasveer nahi khuli: ${br.optString(i)}")
            }
        } catch (e: Exception) { }
        if (info[0].isEmpty() && errors.isEmpty()) errors.add("Page poora load nahi hua (timeout)")
        if (text in 0..19) errors.add("Page lagbhag khali hai (sirf $text akshar dikhte hain)")
        return Result(errors.toList().distinct().take(12), text, buttons, clicked)
    }
}
