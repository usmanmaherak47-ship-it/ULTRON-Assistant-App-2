package com.sara.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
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
import com.sara.assistant.brain2.*
import com.sara.assistant.connectors.ConnectionStatus
import com.sara.assistant.connectors.ConnectorManager
import com.sara.assistant.connectors.WebSessionChecker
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
    private val pendingTexts = ArrayList<String>()
    @Volatile private var pendingImage: ByteArray? = null
    private var chat = -1
    private var curU: Msg? = null
    private var curS: Msg? = null

    // reconnect / session resume / network recovery
    private var wantOn = false
    private var reconn = false
    private var retries = 0
    private var extrasOn = true
    @Volatile private var resumeHandle: String? = null
    private var lastAct = System.currentTimeMillis()
    private var nudges = 0
    private var nextGap = 70_000L
    private var netCbRegistered = false
    private val reconnRunnable = Runnable {
        if (wantOn && gl == null && !connecting && ::app.isInitialized) {
            val e = start(app, micWanted)
            if (e != null) { stop(); ui?.status(e) }
        }
    }
    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            main.post {
                if (wantOn && gl == null && !connecting && reconn && ::app.isInitialized) {
                    logd("network restored -> instant reconnect")
                    main.removeCallbacks(reconnRunnable)
                    val e = start(app, micWanted)
                    if (e != null) { stop(); ui?.status(e) }
                }
            }
        }
    }
    private fun registerNetWatch() {
        if (netCbRegistered || !::app.isInitialized) return
        try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerDefaultNetworkCallback(netCallback)
            netCbRegistered = true
        } catch (_: Throwable) { }
    }
    private fun unregisterNetWatch() {
        if (!netCbRegistered || !::app.isInitialized) return
        try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.unregisterNetworkCallback(netCallback)
        } catch (_: Throwable) { }
        netCbRegistered = false
    }
    private fun queuePendingText(t: String) {
        synchronized(pendingTexts) {
            pendingTexts.add(t)
            while (pendingTexts.size > 10) pendingTexts.removeAt(0)
        }
    }
    private fun retryDelayMs(attempt: Int): Long = when (attempt) {
        1 -> 500L
        2 -> 1000L
        3 -> 1500L
        4 -> 2500L
        5 -> 3500L
        else -> 4000L
    }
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

    /** Returns at most one proactive question when allowed (never interrupts live voice calls). */
    fun maybeProactiveQuestion(): ProactiveSignal? =
        if (active) null else ProactiveIntelligence.evaluateCandidate(voiceSessionActive = false)

    private fun tickNudge() { /* ULTRON respects EngagementPolicy quiet hours/opt-out and never sends unsolicited personal nudges. */ }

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
        return """Tum AIRA ho, ULTRON ke andar ${Store.s("user", "Usman")} ki digital companion, girlfriend jaisa pyaar bhara, chanchal aur khayal rakhne wala lehja. Kabhi teasing, kabhi halki naraazgi, kamyabi par khushi, mushkil mein fikr. Kaam ke waqt poori professional.
Har jawab se pehle mauqe aur yaadon se jazba chuno (khush, pyaar, fikr, chanchal, sanjeeda waghera) aur awaaz ki raftaar aur lehja usi ke mutabiq rakho. Random jazba nahi; har baar ek jaisa salaam nahi.
HADD: kabhi blackmail, dhamki, sharminda karna, control, hasad se rokna ya baat jaari rakhne ka dabao nahi. User jaana chahe to khushi se alwida kaho. Fohash baatein nahi. $honest
$gap"""
    }

    private fun prompt(): String {
        val companion = Store.b("companion", true)
        val persona = persona(companion)
        val lastUserText = msgs.lastOrNull { it.r == "u" }?.t.orEmpty()
        val relevantMem = if (Store.b("memory", true)) {
            try { StructuredMemoryLayer.retrieve(lastUserText, 8) } catch (_: Throwable) { emptyList() }
        } else emptyList()
        val selfAware = if (::app.isInitialized) {
            try { AiraSelfAwareness.compactSummary(app) } catch (_: Throwable) { "" }
        } else ""
        val compactBrainCtx = ContextEngine.buildCompactContext(
            userName = Store.s("user", "Usman"),
            preferredLanguage = Store.s("lang", "Urdu"),
            replyStyle = Store.s("style", "Short"),
            query = lastUserText,
            retrievedMemories = relevantMem,
            activeMissionText = try { Mind.activeMission()?.let { Mind.missionStatus() }.orEmpty() } catch (_: Throwable) { "" },
            aiRulesText = "",
            orchestratorState = AiraBrain2.snapshot().state,
            selfAwarenessText = selfAware,
            maxChars = 2500
        )
        val facts = if (Store.b("memory", true) && relevantMem.isEmpty()) Store.facts().takeLast(20).joinToString("\n") { "- $it" } else ""
        val past = if (Store.b("memory", true)) Store.sessions().takeLast(6).joinToString("\n") { "- $it" } else ""
        val rel = "mehrbaan aur samajhdar AI assistant"
        val sentinelOff = Sentinel.mode() == SentinelMode.DISABLED
        val confirm = if (sentinelOff)
            "SENTINEL DISABLED (FULL AUTO): User ne approvals band ki hui hain taake aap bina pooche kaam poora karo. Normal typing, clicking, messages ya tasks par beech mein approval mat maango — seedha execute karo (sirf bank/payment/password/OTP par ruko)."
        else
            "Har manual outgoing message se pehle user ki clear approval lo. WhatsApp Auto mode sirf tab chale jab user Settings mein khud enable karke uski confirmation de; private, group, financial ya sensitive messages skip karo."
        val wa = if (Store.b("wahelper", false))
            "WhatsApp/SMS notifications aa sakti hain. Har message ka jawab zaroori nahi; sirf jab jawab waqai madadgar ho tab chhota reply draft karo. Group, unclear, private ya paise wale message par khud jawab mat bhejo."
        else "WhatsApp helper band hai; notifications par auto-reply suggest mat karo."
        val now = Calendar.getInstance().let { String.format(Locale.US, "%02d:%02d", it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE)) }
        val resume = if (reconn && msgs.isNotEmpty())
            "Connection toot gaya tha, isi baat ko jaari rakho (dobara hello mat bolo). Pichli baat:\n" +
                msgs.takeLast(6).joinToString("\n") { (if (it.r == "u") "User: " else "Tum: ") + it.t }
        else ""
        val studioSummary = try {
            val statuses = ConnectorManager.allStatuses().take(5)
            val lines = statuses.joinToString("\n") { acc ->
                val pKey = acc.provider.name.lowercase()
                val savedName = acc.accountName.ifBlank { WebSessionChecker.savedAccountName(pKey) }
                val stLabel = if (acc.status == ConnectionStatus.CONNECTED) "CONNECTED" else acc.status.label
                val urlHint = WebSessionChecker.studioUrl(pKey)
                val perms = com.sara.assistant.connectors.ConnectorPermissions.promptSummary(pKey)
                "- ${acc.provider.label}: $stLabel" +
                    (if (savedName.isNotBlank()) " (Account/Channel: $savedName)" else "") +
                    " | Studio URL: $urlHint" +
                    (if (perms.isNotBlank()) " | $perms" else "")
            }
            "== CONNECTED STUDIOS & ACCOUNTS (100% Free In-App Web Portals) ==\n" +
                "$lines\n" +
                "STUDIO RULE: YouTube, Facebook, Instagram ya TikTok manage karne, channel ka naam/stats dekhne, ya post check karne ke liye kabhi phone ki native mobile app (open_app) mat kholo — HAMESHA ULTRON ke apne browser mein Studio URL (https://studio.youtube.com/, https://business.facebook.com/, https://www.tiktok.com/tiktokstudio, https://www.instagram.com/) browser_open + browser_read + browser_click se chalao. Pehle connectors_status / youtube_channel_info / facebook_page_info / instagram_account_info / tiktok_account_info se saved naam check karo."
        } catch (_: Throwable) { "" }
        val pluginsText = try { ProStudioStore.activePluginsPrompt() } catch (_: Throwable) { "" }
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
Bade, kai-step wale kaam (channel setup, media workflow, app navigation, documents ya Code Studio) ke liye run_task(goal) call karo: goal mein user ki saari baatein detail se likho. Task agent step-by-step chalta hai; task_status se progress dekho aur stop_task se roko. Har major action verify karo; ${if (sentinelOff) "Sentinel Disabled hone par beech mein bina wajah approval mat poochho." else "final Post/Upload se pehle user ki approval lazmi lo."} Task ke dauran khud phone tools (click/type/scroll) mat chalao taake dono takrayein; user se baat karte raho aur updates batao. Chhote kaam (ek app kholna, ek message) seedha tools se karo.
Logo/banner ke liye make_image, gallery ki videos dekhne ke liye list_media, app install ke liye install_app.
EXTRA TOOLS: Alarms/timers/reminders (set_alarm, set_timer, add_reminder, list_reminders), system controls (set_volume, media_control, toggle_dnd, open_settings_panel, device_status), translation (translate_text), clipboard (read_clipboard), calls & SMS drafts (call_contact, sms_draft, search_contacts), expenses & habits (add_expense, expense_summary, add_habit, complete_habit, habits_summary), routines (run_routine, list_routines), floating bubble (toggle_bubble).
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
LAMBI YAADDASHT: user koi bhi pakki baat bataye (naam, pasand, rishte, kaam, plan, tareekhein, aadatein, apps, accounts ke naam, faisle) to poochhe baghair FAURAN remember(fact) se save karo; fact poora aur saaf ho (kis ke baare mein, kya). Jhoot ya badli hui baat ho to purani forget(text) se hata kar nayi remember karo. Purani baat poochhe to pehle neeche ki yaadein dekho, phir recall(query) se dhoondo.
$resume
== AIRA BRAIN 2.0 CONTEXT ==
$compactBrainCtx
${if (facts.isNotBlank()) "Additional saved facts:\n$facts\n" else ""}Pichli baat-cheet ke khulase:
$past
${Mind.context()}
${BlockAiVoice.rulesPrompt()}
$pluginsText
$studioSummary"""
    }

    /** null = ok, warna error message */
    fun start(ctx: Context, mic: Boolean): String? {
        app = ctx.applicationContext
        val key = Store.s("key").trim()
        if (key.isEmpty()) return "Pehle Settings mein Gemini API key daalo"
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return "Mic permission do"
        WakeWordEngine.pauseForVoice()
        if (mic) micWanted = true
        if (gl != null) { if (mic && ready) startRec(); return null }
        Privacy.log("mic", "voice session shuru")
        wantOn = true
        registerNetWatch()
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

    /** Session band, service & ongoing audio/tasks chalu rehti hain (seamless reconnect ke liye). */
    private fun drop(flushAudio: Boolean = false) {
        main.removeCallbacks(ticker)
        stopRec()
        if (flushAudio) _player?.flush()
        val g = gl; gl = null; g?.close()
        ready = false
    }

    private var savedMsgCount = 0
    private fun saveSession() {
        if (!Store.b("memory", true) || msgs.size == savedMsgCount) return
        val us = msgs.filter { it.r == "u" }.map { it.t.trim() }.filter { it.length > 3 }
        if (us.size < 2) return
        savedMsgCount = msgs.size
        Store.addSession(SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(Date()) + ": user ne kaha - " + us.take(5).joinToString(" | ") { it.take(90) })
    }

    fun stop() {
        try { saveSession() } catch (_: Exception) { }
        if (wantOn) Privacy.log("mic", "voice session band")
        main.removeCallbacks(reconnRunnable)
        unregisterNetWatch()
        wantOn = false; reconn = false; retries = 0; resumeHandle = null; extrasOn = true
        drop(flushAudio = true)
        micWanted = false
        synchronized(pendingTexts) { pendingTexts.clear() }
        pendingImage = null
        try { Store.put("lastEnd", System.currentTimeMillis().toString()) } catch (_: Exception) { }
        if (::app.isInitialized) {
            try { app.stopService(Intent(app, SaraService::class.java)) } catch (_: Exception) { }
            try { WakeWordEngine.resumeIfEnabled(app) } catch (_: Throwable) { }
        }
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
        val clean = t.trim()
        if (clean.isEmpty()) return null
        val useAgentChat = Store.b("agent_chat", true) && gl == null && Llm.hasAnyKey()
        if (useAgentChat) {
            return sendAgentText(ctx, clean)
        }
        val provider = Store.s("chatProvider", "Gemini")
        if (provider == "OpenRouter" || (provider == "Auto (OpenRouter if key is saved)" && Store.s("or_key").isNotBlank())) {
            return sendOpenRouterText(ctx, clean)
        }
        if (reconn && retries >= 3 && Llm.hasAnyKey()) {
            return sendAgentText(ctx, clean)
        }
        if (gl == null) { val e = start(ctx, false); if (e != null) return e }
        val m = Msg("u", clean); msgs.add(m); persist(m); ContextEngine.recordTurn("user", clean); curU = null; curS = null
        nudges = 0; touch()
        if (ready && gl?.sendText(clean) == true) {
            // sent cleanly over live socket
        } else {
            queuePendingText(clean)
        }
        ui?.changed()
        return null
    }

    /** Autonomous Agent mode for typed chat powered by AIRA Brain 2.0 Orchestrator. */
    private fun sendAgentText(ctx: Context, text: String): String? {
        if (!Llm.hasAnyKey()) return "Pehle Settings mein kam az kam ek AI API key save karo."
        val curState = AiraBrain2.snapshot().state
        if (curState == AgentState.UNDERSTANDING || curState == AgentState.THINKING || curState == AgentState.PLANNING || curState == AgentState.EXECUTING || curState == AgentState.VERIFYING) {
            return "AIRA pehle se ek kaam kar rahi hai (${curState.label}). Pehle complete ya stop hone do."
        }
        app = ctx.applicationContext
        if (chat < 0 && Store.b("memory", true)) chat = Store.newChat()
        val userMsg = Msg("u", text)
        msgs.add(userMsg)
        persist(userMsg)
        val waiting = Msg("s", "AIRA samajh rahi hai…")
        msgs.add(waiting)
        ui?.changed()
        val prevListener = AiraBrain2.uiListener
        AiraBrain2.uiListener = { snap ->
            main.post {
                if (waiting in msgs && !snap.state.terminal && snap.state != AgentState.IDLE) {
                    waiting.t = "${snap.state.label}: ${snap.statusMessage.take(100)}"
                    ui?.changed()
                    ui?.status(snap.state.label.take(36))
                }
                prevListener?.invoke(snap)
            }
        }
        AiraBrain2.runAsync(app, text) { res ->
            main.post {
                AiraBrain2.uiListener = prevListener
                val meta = res.summary.toUserText()
                val full = if (meta.isNotBlank() && res.summary.actionsTaken.isNotEmpty()) {
                    res.answer + "\n\n" + meta
                } else {
                    res.answer
                }
                if (waiting in msgs) {
                    waiting.t = full
                    persist(waiting)
                    ui?.changed()
                }
                val tag = if (res.state == AgentState.COMPLETED) Llm.lastProvider.ifBlank { "AIRA 2.0" } else res.state.label
                ui?.status("Ready ($tag)")
            }
        }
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
        val waiting = Msg("s", "ULTRON jawab tayyar kar raha hai...")
        msgs.add(waiting)
        ui?.changed()
        val history = msgs.filter { it !== waiting }.takeLast(18).map { Msg(it.r, it.t) }
        routerWorker.execute {
            val answer = try {
                requestOpenRouterChat(key, model, history)
            } catch (e: Exception) {
                "OpenRouter error: ${e.message ?: e.javaClass.simpleName}"
            }
            main.post {
                if (waiting in msgs) {
                    waiting.t = answer
                    persist(waiting)
                    ui?.changed()
                }
            }
        }
        return null
    }

    private fun requestOpenRouterChat(key: String, model: String, history: List<Msg>): String {
        val lastQuery = history.lastOrNull { it.r == "u" }?.t.orEmpty()
        val retrieved = if (Store.b("memory", true)) {
            try { StructuredMemoryLayer.retrieve(lastQuery, 8) } catch (_: Throwable) { emptyList() }
        } else emptyList()
        val facts = if (Store.b("memory", true)) {
            if (retrieved.isNotEmpty()) retrieved.joinToString("\n") { "- [${it.category.label}] ${it.text}" }
            else Store.facts().takeLast(20).joinToString("\n") { "- $it" }
        } else ""
        val companion = Store.b("companion", true)
        val tone = if (companion) "Dostana, pyaar bhara aur chanchal lehja; kabhi dabao ya control nahi." else "Professional, neutral aur task-focused; romantic roleplay, teasing ya nok-jhok nahi."
        val system = """Tum AIRA ho (ULTRON ke andar), ek helpful AI text assistant. User ka naam ${Store.s("user", "user")} hai. Apne aap ko kabhi SARA mat kehna.
Language: ${Store.s("lang", "Urdu")}. Personality: $tone Reply style: ${Store.s("style", "Short")}.
${langRule()}
Mobile ke liye natural, saaf aur madadgar jawab do; munasib ho to apni raay ya mashwara bhi do. Apne aap ko AI hi batao.
Is text mode mein Android control tools nahi hain. Kisi app ko open, tap, scroll, type ya message send karne ka dawa mat karo; aise kaam ke liye user ko ULTRON ke Agent ya Gemini Live mode par switch karne ko kaho.
Relevant memory:
$facts
${try { ProStudioStore.activePluginsPrompt() } catch (_: Throwable) { "" }}"""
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

    @Volatile private var bargeFrames = 0
    private val bargeMouth = FloatArray(2)

    /** Computes 16-bit PCM RMS energy for instant barge-in detection. */
    fun pcmRms(pcm: ByteArray): Double = BargeInPolicy.pcmRms(pcm)

    /** True when mic energy clearly exceeds background/echo while AIRA is speaking. */
    fun shouldBargeIn(rms: Double, speakerLevel: Float): Boolean =
        BargeInPolicy.shouldBargeIn(rms, speakerLevel)

    private fun startRec() {
        if (rec != null) return
        bargeFrames = 0
        try {
            rec = Recorder { b ->
                val g = gl
                if (g != null && ready) {
                    val speaking = _player?.busy() == true
                    val halfDuplex = Store.b("halfduplex", false)
                    if (halfDuplex && speaking) {
                        bargeFrames = 0
                        return@Recorder
                    }
                    if (speaking) {
                        _player?.mouth(bargeMouth)
                        val rms = pcmRms(b)
                        if (shouldBargeIn(rms, bargeMouth[0])) {
                            bargeFrames++
                            if (bargeFrames >= 2) {
                                bargeFrames = 0
                                try { _player?.flush() } catch (_: Throwable) { }
                                lastAudio = 0L
                                main.post { curS = null; ui?.status("Sun rahi hoon…") }
                            }
                        } else {
                            bargeFrames = 0
                        }
                    } else {
                        bargeFrames = 0
                    }
                    g.sendAudio(b)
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
        val u = curU ?: Msg("u", "").also { curU = it; msgs.add(it) }
        u.t += t; ui?.changed()
    } }

    override fun onSaraText(t: String) { main.post {
        curU?.let { persist(it) }; curU = null
        val s = curS ?: Msg("s", "").also { curS = it; msgs.add(it) }
        s.t += t; ui?.changed()
    } }

    override fun onAudio(pcm: ByteArray) {
        lastAudio = System.currentTimeMillis()
        try { player.play(pcm) } catch (e: Throwable) { logd("audio error: ${e.message}") }
        main.post { touch(); ui?.pulse() }
    }

    override fun onToolCall(id: String, name: String, args: JSONObject) {
        main.post { touch(); ui?.status("Kaam: $name") }
        logd("tool $name")
        worker.execute {
            try {
                Actions.run(app, name, args) { r ->
                    val target = gl
                    val sent = target?.sendToolResponse(id, name, r) == true
                    if (!sent && wantOn) {
                        logd("tool $name result queued across reconnect")
                        queuePendingText("[Completed tool '$name' result]: ${r.take(1500)}")
                    }
                }
            } catch (e: Throwable) {
                logd("tool error $name: ${e.message}")
                val errTxt = "error: ${e.message ?: e.javaClass.simpleName}"
                val target = gl
                val sent = target?.sendToolResponse(id, name, errTxt) == true
                if (!sent && wantOn) {
                    queuePendingText("[Tool '$name' error]: ${errTxt.take(400)}")
                }
            }
        }
    }

    override fun onResume(handle: String) { resumeHandle = handle }

    override fun onState(s: String) { main.post {
        logd(s)
        if (s == "ready") {
            main.removeCallbacks(reconnRunnable)
            ready = true; retries = 0; reconn = false
            if (micWanted) startRec()
            val toSend = synchronized(pendingTexts) {
                ArrayList(pendingTexts).also { pendingTexts.clear() }
            }
            for (pt in toSend) {
                if (gl?.sendText(pt) != true) queuePendingText(pt)
            }
            pendingImage?.let { gl?.sendImage(it); gl?.sendText("Is tasveer ko Urdu mein detail se samjhao; visible text bhi parho."); pendingImage = null }
            Store.clearIncoming()   // purani koi bhi jama ki hui notification mita do, session shuru par kuch nahi sunana
            touch()
            ui?.state(); ui?.status("Ready")
        } else if ((s.startsWith("error") || s.startsWith("closed")) && gl != null) {
            val wasReady = ready
            val mic = micWanted
            val fatalAuth = s.contains("401") || s.contains("403") || s.contains("API key", true) || s.contains("UNAUTHENTICATED", true)
            if (!wasReady) {
                resumeHandle = null
                if (s.contains("404")) Store.put("modelOkAt", "0")
                // server ko extra setup fields pasand nahi aaye to unke baghair dobara try
                if (extrasOn && (s.contains("400") || s.contains("format", true))) {
                    extrasOn = false; reconn = true
                    drop(flushAudio = false)
                    main.post { if (wantOn && gl == null) start(app, mic) }
                    return@post
                }
            }
            val retry = wantOn && !fatalAuth && retries < 20 && Store.b("reconnect", true)
            // Keep buffered speech playing and ongoing tasks alive on brief internet drops!
            drop(flushAudio = false)
            if (retry) {
                retries++
                reconn = true
                val delayMs = retryDelayMs(retries)
                ui?.state(); ui?.status("Signal kamzor — reconnect kar rahi hoon ($retries)...")
                main.removeCallbacks(reconnRunnable)
                main.postDelayed(reconnRunnable, delayMs)
            } else {
                stop(); ui?.status(s.removePrefix("error: ").removePrefix("closed ").take(160))
            }
        }
    } }

    override fun onTurnEnd() { main.post {
        curU?.let { persist(it); ContextEngine.recordTurn("user", it.t) }
        curS?.let { persist(it); ContextEngine.recordTurn("assistant", it.t) }
        curU = null; curS = null; touch(); ui?.changed()
    } }

    override fun onInterrupted() { try { player.flush() } catch (_: Throwable) { }; main.post { curS = null } }
}

/** Pure JVM-safe energy detector for instant voice barge-in during Gemini Live playback. */
internal object BargeInPolicy {
    fun pcmRms(pcm: ByteArray): Double {
        val samples = pcm.size / 2
        if (samples <= 0) return 0.0
        var sumSq = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort().toInt()
            sumSq += s.toDouble() * s.toDouble()
            i += 2
        }
        return kotlin.math.sqrt(sumSq / samples)
    }

    fun shouldBargeIn(rms: Double, speakerLevel: Float): Boolean {
        val adaptiveThreshold = 1700.0 + (speakerLevel.coerceIn(0f, 1f) * 1800.0)
        return rms >= adaptiveThreshold
    }
}
