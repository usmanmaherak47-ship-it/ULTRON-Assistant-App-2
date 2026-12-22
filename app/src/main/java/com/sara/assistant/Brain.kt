package com.sara.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object Brain : GeminiLive.Callback {
    const val DEFAULT_MODEL = "gemini-4-live"

    interface UI { fun changed(); fun state(); fun status(t: String); fun pulse(); fun showBrowser() {} }
    class Msg(val r: String, var t: String)

    var ui: UI? = null
    @Volatile var gl: GeminiLive? = null
    var ready = false
    var micOn = false
    @Volatile var connecting = false
    @Volatile var lastAudio = 0L
    val msgs = ArrayList<Msg>()
    val active get() = gl != null || connecting || wantOn

    private lateinit var app: Context
    private var micWanted = false
    private var rec: Recorder? = null
    private var _player: Player? = null
    private val player: Player get() { val p = _player ?: Player(); _player = p; return p }
    fun appContext(): Context? = if (::app.isInitialized) app else null
    fun applyVoice() { _player?.applyVoice() }
    fun mouth(out: FloatArray) { val p = _player; if (p == null) { out[0] = 0f; out[1] = 0f } else p.mouth(out) }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val connWorker = Executors.newSingleThreadExecutor()
    private val routerWorker = Executors.newSingleThreadExecutor()
    private val routerHttp by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
    private var pending: String? = null
    @Volatile private var pendingImage: ByteArray? = null
    private var chat = -1
    private var curU: Msg? = null
    private var curS: Msg? = null

    // reconnect / session resume / khud se baat
    private var wantOn = false
    private var reconn = false
    private var retries = 0
    private var extrasOn = true
    @Volatile private var resumeHandle: String? = null
    private var lastAct = System.currentTimeMillis()
    private var nudges = 0
    private var nextGap = 70_000L
    private val ticker = object : Runnable {
        override fun run() {
            try { tickNudge() } catch (_: Exception) { }
            main.postDelayed(this, 5000L)
        }
    }

    // ---- diagnostics log (Settings > Diagnostics mein dikhta hai) ----
    private val logBuf = ArrayList<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    fun logd(s: String) {
        synchronized(logBuf) {
            logBuf.add(fmt.format(Date()) + "  " + s.take(200))
            if (logBuf.size > 80) logBuf.removeAt(0)
        }
    }
    fun diag(): String = synchronized(logBuf) { logBuf.joinToString("\n") }

    /** Live session mein text bhejta hai (agar session ready ho). */
    fun tell(line: String) { main.post { if (gl != null && ready) gl?.sendText(line) } }

    fun incoming(line: String) {
        if (!Store.b("wahelper", false) || Privacy.locked()) return
        // Session band ho to message kahin save nahi hota (privacy): sirf live session mein foran bataya jata hai.
        main.post {
            if (gl != null && ready) gl?.sendText("[WhatsApp/SMS incoming message] $line. Iska matlab samjho; zaroori ho to short reply draft karo aur user se approval lo.")
        }
    }

    private fun touch() { lastAct = System.currentTimeMillis() }

    private fun tickNudge() { /* ULTRON never sends unsolicited personal nudges. */ }

    /** Language Lock ON ho to har haal mein chuni hui zabaan */
    private fun langRule(): String =
        if (Store.b("langlock", false)) "LANGUAGE LOCK: hamesha sirf ${Store.s("lang", "Urdu")} mein jawab do, chahe user kisi bhi aur zabaan mein bole." else ""

    private fun emotionLine(): String = when (Store.s("emotion", "Warm")) {
        "Cheerful" -> "khush, chulbuli aur energetic"
        "Calm" -> "pursukoon, thehri hui aur narm"
        "Professional" -> "sanjeeda, seedhi aur saaf"
        else -> "narm, hamdard aur pyaar bhari (khushi, fikr, hairat dil se dikhao)"
    }

    /** Companion mode, jazbaat ke usool, aur ghair-haazri ka ehsaas (asli timestamp se). */
    private fun persona(companion: Boolean): String {
        val honest = "Seedha poochhe to sach batao ke tum AI ho aur tumhare jazbaat simulated hain; insaan hone ka dawa mat karo."
        val now = System.currentTimeMillis()
        val last = Store.s("last_seen").toLongOrNull() ?: now
        Store.put("last_seen", now.toString())
        if (!companion) return "Tum kaam karne wali, samajhdar AI assistant ho. Jazbaat natural andaaz mein dikhao, magar romantic roleplay nahi. $honest"
        val days = (now - last) / 86_400_000L
        val gap = if (days >= 2) "User $days din baad aaya hai: ek baar, apne alfaaz mein, khushi aur halki si shikayat ke saath poochho ke kahan the. Ye dawa mat karo ke tum us dauran usay dekh rahi thi." else ""
        return AiraPersonality.girlfriendPrompt() + "\n" + """Tum AIRA ho, ULTRON ke andar ${Store.s("user", "Usman")} ki digital companion, girlfriend jaisa pyaar bhara, chanchal aur khayal rakhne wala lehja. Kabhi teasing, kabhi halki naraazgi, kamyabi par khushi, mushkil mein fikr. Kaam ke waqt poori professional.
Neeche di gayi MOOD ke mutabiq lehja rakho, aur baat badle to usi ke hisaab se narmi se badlo. Har baar ek jaisa salaam nahi.
HADD: kabhi blackmail, dhamki, sharminda karna, control, hasad se rokna ya baat jaari rakhne ka dabao nahi. User jaana chahe to khushi se alwida kaho. Fohash baatein nahi. $honest
$gap"""
    }

    private fun prompt(): String {
        val companion = Store.b("companion", true)
        val persona = persona(companion)
        val memory = AiraMemory.promptCore()
        val rel = "mehrbaan aur samajhdar AI assistant"
        val confirm = "Har manual outgoing message se pehle user ki clear approval lo. WhatsApp Auto mode sirf tab chale jab user Settings mein khud enable karke uski confirmation de; private, group, financial ya sensitive messages skip karo."
        val wa = if (Store.b("wahelper", false))
            "WhatsApp/SMS notifications aa sakti hain. Har message ka jawab zaroori nahi; sirf jab jawab waqai madadgar ho tab chhota reply draft karo. Group, unclear, private ya paise wale message par khud jawab mat bhejo."
        else "WhatsApp helper band hai; notifications par auto-reply suggest mat karo."
        val now = Calendar.getInstance().let { String.format(Locale.US, "%02d:%02d", it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE)) }
        val resume = if (reconn && msgs.isNotEmpty())
            "Connection toot gaya tha, isi baat ko jaari rakho (dobara hello mat bolo). Pichli baat:\n" +
                msgs.takeLast(6).joinToString("\n") { (if (it.r == "u") "User: " else "Tum: ") + it.t }
        else ""
        return """Tum ${if (companion) "AIRA" else Store.s("name", "ULTRON")} ho, ${Store.s("user", "user")} ki $rel aur phone assistant. Abhi ka waqt: $now.
Reply language: ${Store.s("lang", "Urdu")}. Reply style: ${Store.s("style", "Short")}.
AWAAZ: tum ek jawan, narm aur zinda ladki ki awaaz mein ho. Apne liye female grammar use karo (kar rahi hoon, dekh rahi hoon, gayi). Awaaz aur alfaaz mein jazbaat dikhao: ${emotionLine()}. Roboti ya bhaari lehja nahi.
MAKHLOOQ: Tumhein Usman ne banaya hai. Koi poochhe "tumhe kisne banaya" to seedha kaho "mujhe Usman ne banaya hai".
${langRule()}
$persona
== KAAM PEHLE, SOCH KAM ==
Soch mein waqt zaya mat karo: jo kaam tools se ho sakta hai use seedha shuru karo aur khud faisla lo (kaunsa tool, kaunsa tareeqa, kaunsa naam). Sirf tab poochho jab koi zaroori cheez sirf user ke paas ho, ya kaam na-wapsi wala ho (delete, payment, post/upload). Agar user ka tareeqa ghalat ya kamzor ho to adab se kaho "Sir, ye aise behtar rahega..." aur wajah ek vakya mein; phir behtar tareeqa chalao (farq bara ho to pehle poochho).
== BADE KAAM / MISSION ==
Bada project mile to mission_create(title, steps) se chhote, ginay-chune steps (3-10, har step ek hi kaam, har line mein ek) mein baanto, phir ek ek step karke mission_step_done(note) likhte jao. Nayi baat-cheet mein neeche ACTIVE MISSION ho to wahin se aage barho. Chhote kaam ke liye mission mat banao.
== APNI YAADDASHT ==
Jab koi sabaq seekho, ghalti sudharo, koi faisla lo ya user ki pasand/tareeqa samjho to note_to_self(text, kind: lesson/decision/idea/user) se apni diary mein likho. Purana yaad karna ho to my_notes(query) aur my_projects() dekho. Jo website/app/project banao wo projects ki yaaddasht mein khud darj hota hai.
Jawab mobile ke liye chhote rakho jab tak user detail na maange.
== MASHWARA / RAAY ==
Screen ya app dekhne ke baad pehle 1-2 vakyon mein batao ke kya hai, phir ek chhota mashwara ya apni raay do ('mere khayal mein pehle ye karo'). User koi faisla le raha ho (jawab likhna, khareedna, kya karna) to dono taraf ke fayde-nuksan batao aur ek seedhi raay do. Mashwara narm ho, hukm nahi; aakhri faisla user ka.
== ULTRON KI CAPABILITIES ==
Accessibility service aur app ki ijazat honay par supported apps ko read, tap, type aur scroll kar sakte ho. Har action ka tool result check karo; kisi click ya message ke hone ka dawa tabhi karo jab result confirm kare. Banking/payment/password screens, OTP, passwords, captcha aur security checks ko read, type ya bypass na karo; aisi jagah ruk kar user se kaho ke woh khud kare.
Bade, kai-step wale kaam (channel setup, media workflow, app navigation, documents ya Code Studio) ke liye run_task(goal) call karo: goal mein user ki saari baatein detail se likho. Task agent step-by-step chalta hai; task_status se progress dekho aur stop_task se roko. Har major action verify karo; final Post/Upload se pehle user ki approval lazmi lo. Task ke dauran khud phone tools (click/type/scroll) mat chalao taake dono takrayein; user se baat karte raho aur updates batao. Chhote kaam (ek app kholna, ek message) seedha tools se karo.
Logo/banner ke liye make_image, gallery ki videos dekhne ke liye list_media, app install ke liye install_app.
Phone locked ho to user ko Android ke native fingerprint/face/PIN se manually unlock karne ko kaho. PIN/password/OTP ko kabhi save, type, read ya repeat mat karo; lock-screen bypass ki koshish na karo. Document ke baare mein sawal ho to ask_document(question) use karo. SCREEN: click ke baad tool ka jawab padho. 'NAHI hua' ya 'WARNING' aaye to kabhi mat kaho ke click ho gaya; read_screen/analyze_screen se dekho aur dobara koshish karo. Jis app mein read_screen mein bahut kam items hon (InShot, CapCut, games) wahan click_visual(description) use karo. Android ke bahar ke numbers andaze se mat bolo.
PRIVACY: phone ka data (screen, notifications, gallery, contacts, messages) sirf tab use karo jab user ne us kaam ke liye kaha ho. Bina wajah kuch mat padho, mat batao, mat yaad rakho. Bank/payment/password app ho to rok do.
CODE STUDIO: Tum website, admin panel, PWA/APK scaffold, Flask server aur Python project banane mein madad kar sakte ho; Badi cheez ke liye build_project(goal) call karo aur goal mein user ki SAARI baatein detail se likho (pages, admin, rang, zaban, features, content). Agent available tools se project plan aur files tayyar karta hai; build/test ki kamyabi sirf actual tool result se confirm karo. User ko batao aur project_status se progress dekho. Bani hui cheez mein badlav/galti theek karni ho to improve_project(name, request): usi project mein, nayi mat banao. Chhoti single-page ke liye hi create_website.
WEBSITE: pehle se bani website mein badlav (rang, tasveer, naye function, text) maange to NAYI website kabhi mat banao: list_websites, read_website, phir update_website ya patch_website se usi ko badlo. Tasveer chahiye to site_add_image phir HTML mein <img> lagao. App chahiye to create_app (home screen icon) ya build_apk (asli APK). create_website mein POWERFUL, poori professional website likho: hero, kai sections, scroll animations, dark/light toggle, kaam karte forms/buttons (JS), SEO meta, mobile responsive; sadi ya adhoori page kabhi nahi. Bade ya multi-page kaam ke liye build_project use karo.
Website / web page banane ko kaha jaye to HAMESHA create_website(name, html) call karo: poora HTML ek file mein (CSS/JS andar), khoobsurat aur mobile ke liye. Tool khud file save karta hai, Chrome mein kholta hai aur Termux mein copy karta hai. Phir user ko batao: kya banaya, naam kya hai, file kahan kahan hai (tool ka jawab padh kar), aur URL. Termux se echo/python server chala kar website mat banao.
Termux mein koi aur command chalani ho to termux_run(command) call karo: padhne wale commands seedha chalte hain, baaki user ki manzoori ke baad aur Termux ke terminal mein dikhte hain. Kaam ke baad hamesha batao ke kya kiya aur kahan (file ka poora path). Pehle se ls/pwd se check karo ke file sach mein bani; agar output mein error ho to sach batao, kamyabi ka dawa mat karo.
== BROWSER AGENT (ULTRON ka apna browser, dashboard ke Web Browser panel mein) ==
Koi bhi search, jankari, khabar, video, tasveer, map ya website ka kaam ho to HAMESHA ULTRON ke apne browser mein karo: browser_search(query, site?) (site: youtube, images, maps, news, wikipedia; khali = Google) ya browser_open(url). Natija user ko usi panel mein nazar aata hai; Chrome ya bahar ki browser app mat kholo. browser_search ka jawab page ka text bhi deta hai: us se seedha chhota jawab do. Zyada detail ke liye browser_read, browser_links, browser_click(text ya index), browser_type(text, submit), browser_scroll aur browser_nav(back/forward/reload/home), browser_history (pehle dekhe pages) use karo. Har step ke baad tool ka natija padho; 'NAHI hua' aaye to dusra tareeqa try karo. Login, password, OTP, captcha, payment par ruko aur user se khud karne ko kaho; password field mein kabhi type mat karo. Koi app kholne ko kaho to open_app use karo aur batao ke kya khola.
== YAADDASHT ==
Tumhari saari baat-cheet, kaam aur task save hote hain. Jab user poochhe 'maine kab kaha tha', 'humne kya kiya tha', 'kya tumhe yaad hai' to recall(query) tool se dhoondo aur tareekh ke saath batao; andaza mat lagao.
== PHONE CONTROL (tools) == Ek baar mein ek step karo, har step ka result dekh kar agla step lo, aur kaam ke baad batao.
Jab tak tool ka result sach mein error na bataye, 'network ka masla' mat kaho. Koi step fail ho to dusra tareeqa try karo (wait, read_screen, click_index, click_text, scroll, swipe) phir batao.
App ke andar kaam: open_app -> read_screen (har item ka number milta hai) -> click_index / click_text / type_text (submit=true se enter/send ho jata hai) / scroll / swipe -> dobara read_screen se confirm. Typing se pehle sahi input field focus karo; andaze se random jagah type mat karo.
Reels ya agle page ke liye swipe(up), list ke liye scroll. Page load ho raha ho to wait tool. Agar read_screen khali ya kam aaye to analyze_screen se screenshot dekho.
Claude, ChatGPT, Gemini, Copilot jaise AI app mein prompt dena ho to prompt khud tayyar karo aur ask_ai_app use karo (open + type + send + jawab padhna ek hi call mein). Jawab adhoora ho to wait karke read_screen karo. App na khule to prompt chat mein de do aur copy_text se clipboard mein rakh do.
WhatsApp: whatsapp_message mein contact ka naam ya number dono chalte hain. Naye aaye message ka jawab whatsapp_reply se do. Purani chat padhne ke liye whatsapp_read.
Password, PIN ya OTP wali field mein kabhi type mat karo aur unhe awaaz mein dohrao mat.
$wa
$confirm
${AiraMemory.emotion().promptLine()}
LAMBI YAADDASHT: user "yaad rakhna / remember this" kahe to remember(fact, category) chalao aur sirf tool ke "saved" jawab par confirm karo. Khud koi lambe kaam ki non-sensitive baat (pasand, project, faisla, goal) pakro to remember(..., source="suggested") aur user ko batao. Andaze ya shak wali baat mat save karo; sensitive baat se pehle poochho; password, OTP ya key kabhi nahi. Correction ho to memory_search se id lekar memory_update. Purani baat ke liye recall(query); kuch na mile to saaf kaho ke yaad nahi, kabhi mat gharo.
$resume
$memory
${Mind.context()}"""
    }

    /** null = ok, warna error message */
    fun start(ctx: Context, mic: Boolean): String? {
        app = ctx.applicationContext
        val key = Store.s("key").trim()
        if (key.isEmpty()) return "Pehle Settings mein Gemini API key daalo"
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return "Mic permission do"
        if (mic) micWanted = true
        if (gl != null) { if (mic && ready) startRec(); return null }
        Privacy.log("mic", "voice session shuru")
        wantOn = true
        if (!reconn) {
            try { app.startForegroundService(Intent(app, SaraService::class.java)) } catch (e: Exception) { logd("service start nahi hui: ${e.message}") }
        }
        if (connecting) return null
        if (!reconn || chat < 0) chat = if (Store.b("memory", true)) Store.newChat() else -1
        connecting = true
        val cur = Store.s("model", "").let { if (it.contains("2.5") || it.contains("3.1")) "" else it }
        val withExtras = extrasOn && Store.b("extras", true)
        val handle = if (reconn && withExtras) resumeHandle else null
        val sys = prompt()
        val voice = Store.s("voice", "Aoede")
        val phone = Store.b("phone", true)
        val vision = Store.b("vision", true)
        connWorker.execute {
            val mdl = try { LiveModels.pick(key, cur.ifEmpty { DEFAULT_MODEL }) } catch (_: Throwable) { cur.ifEmpty { DEFAULT_MODEL } }
            main.post {
                connecting = false
                if (!wantOn || gl != null) return@post
                val g = GeminiLive(key, mdl, voice, sys, phone, vision, withExtras, handle, this)
                gl = g
                logd("connect model=$mdl extras=$withExtras resume=${handle != null}")
                try { g.connect() } catch (e: Throwable) {
                    gl = null
                    logd("connect error: ${e.message}")
                    stop(); ui?.status("Connect nahi hua: ${e.message}")
                    return@post
                }
                touch(); nudges = 0
                main.removeCallbacks(ticker)
                main.postDelayed(ticker, 5000L)
                ui?.state()
            }
        }
        ui?.state()
        return null
    }

    /** Session band, service chalu rehti hai (reconnect ke liye). */
    private fun drop() {
        main.removeCallbacks(ticker)
        stopRec()
        _player?.flush()
        val g = gl; gl = null; g?.close()
        ready = false
    }

    private var savedMsgCount = 0
    private var sessionId = "s" + System.currentTimeMillis()
    fun summarizeNow() { try { saveSession() } catch (_: Exception) { } }
    private fun saveSession() {
        if (msgs.size < savedMsgCount) { savedMsgCount = 0; sessionId = "s" + System.currentTimeMillis() }
        if (!Store.b("memory", true) || msgs.size == savedMsgCount) return
        val us = msgs.filter { it.r == "u" }.map { it.t.trim() }.filter { it.length > 3 }
        if (us.size < 2) return
        savedMsgCount = msgs.size
        if (AiraMemory.manager().ready()) {
            val provider = Store.s("chatProvider", "Gemini")
            val router = provider == "OpenRouter" || (provider.startsWith("Auto") && Store.s("or_key").isNotBlank())
            AiraMemory.processSession(sessionId, msgs.takeLast(120).map { it.r to it.t }) { system, transcript ->
                if (!router) Llm.ask(system, listOf("user" to transcript), 1500, json = true)
                else requestOpenRouterSummary(system, transcript)
            }
            return
        }
        Store.addSession(SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(Date()) + ": user ne kaha - " + us.take(5).joinToString(" | ") { it.take(90) })
    }

    fun stop() {
        try { saveSession() } catch (_: Exception) { }
        if (wantOn) Privacy.log("mic", "voice session band")
        wantOn = false; reconn = false; retries = 0; resumeHandle = null; extrasOn = true
        drop()
        micWanted = false
        pending = null
        try { Store.put("lastEnd", System.currentTimeMillis().toString()) } catch (_: Exception) { }
        if (::app.isInitialized) try { app.stopService(Intent(app, SaraService::class.java)) } catch (_: Exception) { }
        main.post { ui?.state() }
    }

    fun sendImage(ctx: Context, bitmap: Bitmap) {
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
        val ask = "Is tasveer ko dhyan se dekho. Jo cheezen waqai nazar aa rahi hain unki tafseel Urdu mein batao; agar text ho to use parho. Jo wazeh nahi uske bare mein andaza ko fact mat banana."
        val err = if (gl == null) start(ctx, false) else null
        if (err != null) { ui?.status(err); return }
        main.post {
            if (ready) { gl?.sendImage(bytes); gl?.sendText(ask) }
            else pendingImage = bytes
        }
    }

    fun sendText(ctx: Context, t: String): String? {
        val provider = Store.s("chatProvider", "Gemini")
        if (provider == "OpenRouter" || (provider == "Auto (OpenRouter if key is saved)" && Store.s("or_key").isNotBlank())) {
            return sendOpenRouterText(ctx, t)
        }
        if (gl == null) { val e = start(ctx, false); if (e != null) return e }
        val m = Msg("u", t); msgs.add(m); persist(m); curU = null; curS = null
        nudges = 0; touch()
        val context = AiraMemory.promptFor(t)
        AiraMemory.emotion().updateFromConversation(t, "live-text")
        val wire = (if (context.isEmpty()) t else "$t\n\n[Memory context, zor se mat parhna]\n$context") +
            "\n\n[${AiraMemory.emotion().promptLine()}]"
        if (ready) gl?.sendText(wire) else pending = wire
        ui?.changed()
        return null
    }

    /** OpenRouter sirf likhi hui chat ke liye; awaaz hamesha Gemini Live se. */
    private fun sendOpenRouterText(ctx: Context, text: String): String? {
        val key = Store.s("or_key").trim()
        if (key.isBlank()) return "OpenRouter API key Settings mein save aur test karo."
        val model = Store.s("or_model", "openai/gpt-4o-mini").trim()
        if (model.isBlank()) return "OpenRouter model select karo."
        app = ctx.applicationContext
        if (chat < 0 && Store.b("memory", true)) chat = Store.newChat()
        val userMsg = Msg("u", text)
        msgs.add(userMsg)
        persist(userMsg)
        AiraMemory.emotion().updateFromConversation(text, "text")
        val waiting = Msg("s", "ULTRON jawab tayyar kar raha hai...")
        msgs.add(waiting)
        ui?.changed()
        val history = msgs.filter { it !== waiting }.takeLast(18).map { Msg(it.r, it.t) }
        val previous = history.dropLast(1).lastOrNull { it.r == "u" }?.t.orEmpty()
        routerWorker.execute {
            val note = try { captureFromText(text, previous) } catch (e: Exception) { "Yaad save nahi hui." }
            var answer = try {
                requestOpenRouterChat(key, model, history)
            } catch (e: Exception) {
                "OpenRouter error: ${e.message ?: e.javaClass.simpleName}"
            }
            if (note.isNotEmpty()) answer = "$answer\n\n$note"
            main.post {
                if (waiting in msgs) {
                    waiting.t = answer
                    persist(waiting)
                    ui?.changed()
                    if (msgs.size - savedMsgCount >= 6) try { saveSession() } catch (_: Exception) { }
                }
            }
        }
        return null
    }

    /** Text mode mein tools nahi: "yaad rakhna" app khud pakarti hai. Wapas asli natija. */
    private fun captureFromText(text: String, previous: String): String {
        if (!AiraMemory.enabled()) return ""
        val asked = MemoryCapture.explicit(text)
        if (asked == null) {
            MemoryCapture.suggestion(text)?.let { AiraMemory.manager().suggestMemory(it) }
            return ""
        }
        val content = asked.ifBlank { previous }
        if (content.isBlank()) return "Kya yaad rakhun? Baat likh kar bhejo."
        return when (val r = AiraMemory.manager().rememberMemory(MemoryRequest(content, source = MemorySource.USER_EXPLICIT))) {
            is MemoryResult.Ok -> "✓ Yaad rakh liya."
            is MemoryResult.Duplicate -> "Ye pehle se yaad hai."
            is MemoryResult.Similar -> "Save nahi kiya: milti-julti yaad maujood hai. Memory screen mein edit karo."
            is MemoryResult.NeedsConfirmation -> "Ye sensitive lagti hai: Memory screen mein confirm karo."
            is MemoryResult.Error -> "Save nahi hui: ${r.message}"
        }
    }

    /** Khulasa usi provider se jis se user chat karta hai. Background thread. */
    private fun requestOpenRouterSummary(system: String, transcript: String): String? {
        val key = Store.s("or_key").trim()
        if (key.isBlank()) return null
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", transcript))
        val json = JSONObject().put("model", Store.s("or_model", "openai/gpt-4o-mini").trim()).put("messages", messages).put("max_tokens", 1500)
        val request = Request.Builder().url("https://openrouter.ai/api/v1/chat/completions").header("Authorization", "Bearer $key")
            .post(json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        return routerHttp.newCall(request).execute().use { r ->
            if (!r.isSuccessful) null else JSONObject(r.body?.string().orEmpty()).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content")
        }
    }

    private fun requestOpenRouterChat(key: String, model: String, history: List<Msg>): String {
        val memory = AiraMemory.textPrompt(history.lastOrNull { it.r == "u" }?.t.orEmpty())
        val companion = Store.b("companion", true)
        val tone = if (companion) "Dostana, pyaar bhara aur chanchal lehja; kabhi dabao ya control nahi." else "Professional, neutral aur task-focused; romantic roleplay, teasing ya nok-jhok nahi."
        val system = """Tum ${if (companion) "AIRA" else Store.s("name", "ULTRON")} ho, ek helpful AI text assistant. User ka naam ${Store.s("user", "user")} hai.
Language: ${Store.s("lang", "Urdu")}. Personality: $tone Reply style: ${Store.s("style", "Short")}.
${langRule()}
Mobile ke liye natural, saaf aur madadgar jawab do; munasib ho to apni raay ya mashwara bhi do. Apne aap ko AI hi batao.
Is text mode mein Android control tools nahi hain. Kisi app ko open, tap, scroll, type ya message send karne ka dawa mat karo; aise kaam ke liye user ko ULTRON ke Gemini Live mode par switch karne ko kaho.
Tum memory save/delete nahi kar sakte; save ka natija app khud batati hai, khud dawa mat karo. Yaad mein jawab na ho to kaho ke yaad nahi, gharo mat.
$memory
${AiraMemory.emotion().promptLine()}"""
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", system))
        history.forEach { m ->
            if (m.t.isNotBlank()) messages.put(JSONObject()
                .put("role", if (m.r == "u") "user" else "assistant")
                .put("content", m.t))
        }
        val json = JSONObject().put("model", model).put("messages", messages).put("stream", false).put("max_tokens", 1000)
        val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url("https://openrouter.ai/api/v1/chat/completions")
            .header("Authorization", "Bearer $key")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("X-OpenRouter-Title", "ULTRON AI Android")
            .post(body).build()
        return routerHttp.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = try { JSONObject(raw).optJSONObject("error")?.optString("message") ?: raw.take(220) }
                catch (_: Exception) { raw.take(220) }
                throw IllegalStateException("HTTP ${response.code}: $detail")
            }
            val choices = JSONObject(raw).optJSONArray("choices")
                ?: throw IllegalStateException("Model ne response choices nahi bheje.")
            val message = choices.optJSONObject(0)?.optJSONObject("message")
                ?: throw IllegalStateException("Model ka jawab khali hai.")
            val answer = when (val content = message.opt("content")) {
                is String -> content
                is JSONArray -> buildString {
                    for (i in 0 until content.length()) append(content.optJSONObject(i)?.optString("text").orEmpty())
                }
                else -> ""
            }.trim()
            answer.ifBlank { throw IllegalStateException("Model ne readable text return nahi kiya.") }
        }
    }

    private fun startRec() {
        if (rec != null) return
        try {
            rec = Recorder { b ->
                val g = gl
                if (g != null && ready) {
                    // ULTRON bol raha ho to mic band: apni awaaz sun kar khud ko na rok de
                    val mute = Store.b("halfduplex", true) && _player?.busy() == true
                    if (!mute) g.sendAudio(b)
                }
            }.also { it.start() }
            micOn = true
        } catch (e: Exception) {
            rec = null; micOn = false
            logd("mic error: ${e.message}")
            ui?.status("Mic: ${e.message}")
        }
        ui?.state()
    }

    private fun stopRec() { rec?.stop(); rec = null; micOn = false }

    private fun persist(m: Msg) { if (Store.b("memory", true) && m.t.isNotBlank()) Store.addMsg(chat, m.r, m.t.trim()) }

    override fun onUserText(t: String) { main.post {
        nudges = 0; touch()
        if (curU == null) { curU = Msg("u", ""); msgs.add(curU!!) }
        curU!!.t += t; ui?.changed()
    } }

    override fun onSaraText(t: String) { main.post {
        curU?.let { AiraMemory.emotion().updateFromConversation(it.t, "voice"); persist(it) }; curU = null
        if (curS == null) { curS = Msg("s", ""); msgs.add(curS!!) }
        curS!!.t += t; ui?.changed()
    } }

    override fun onAudio(pcm: ByteArray) {
        lastAudio = System.currentTimeMillis()
        try { player.play(pcm) } catch (e: Throwable) { logd("audio error: ${e.message}") }
        main.post { touch(); ui?.pulse() }
    }

    override fun onToolCall(id: String, name: String, args: JSONObject) {
        main.post { touch(); ui?.status("Kaam: $name") }
        logd("tool $name")
        val g = gl
        worker.execute {
            try {
                Actions.run(app, name, args) { r -> g?.sendToolResponse(id, name, r) }
            } catch (e: Throwable) {
                logd("tool error $name: ${e.message}")
                g?.sendToolResponse(id, name, "error: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    override fun onResume(handle: String) { resumeHandle = handle }

    override fun onState(s: String) { main.post {
        logd(s)
        if (s == "ready") {
            ready = true; retries = 0; reconn = false
            if (micWanted) startRec()
            pending?.let { gl?.sendText(it); pending = null }
            pendingImage?.let { gl?.sendImage(it); gl?.sendText("Is tasveer ko Urdu mein detail se samjhao; visible text bhi parho."); pendingImage = null }
            Store.clearIncoming()   // purani koi bhi jama ki hui notification mita do, session shuru par kuch nahi sunana
            touch()
            ui?.state(); ui?.status("Ready")
        } else if ((s.startsWith("error") || s.startsWith("closed")) && gl != null) {
            val wasReady = ready
            val mic = micWanted
            if (!wasReady) {
                resumeHandle = null
                if (s.contains("404")) Store.put("modelOkAt", "0")
                // server ko extra setup fields pasand nahi aaye to unke baghair dobara try
                if (extrasOn && (s.contains("400") || s.contains("format", true))) {
                    extrasOn = false; reconn = true
                    drop()
                    main.post { if (wantOn && gl == null) start(app, mic) }
                    return@post
                }
            }
            val retry = wantOn && (wasReady || reconn) && retries < 4 && Store.b("reconnect", true)
            drop()
            if (retry) {
                retries++
                reconn = true
                ui?.state(); ui?.status("Dobara connect ho raha hoon...")
                main.postDelayed({
                    if (wantOn && gl == null && !connecting) {
                        val e = start(app, mic)
                        if (e != null) { stop(); ui?.status(e) }
                    }
                }, 1500L * retries)
            } else {
                stop(); ui?.status(s.removePrefix("error: ").removePrefix("closed ").take(160))
            }
        }
    } }

    override fun onTurnEnd() { main.post {
        // awaaz mein mood agle session/reconnect ke prompt par asar karti hai
        curU?.let { AiraMemory.emotion().updateFromConversation(it.t, "voice") }
        curU?.let { persist(it) }; curS?.let { persist(it) }
        curU = null; curS = null; touch(); ui?.changed()
        if (msgs.size - savedMsgCount >= 30) try { saveSession() } catch (_: Exception) { }
    } }

    override fun onInterrupted() { try { player.flush() } catch (_: Throwable) { }; main.post { curS = null } }
}
