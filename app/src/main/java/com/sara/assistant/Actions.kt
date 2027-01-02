package com.sara.assistant

import android.Manifest
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import org.json.JSONObject
import java.io.File
import com.sara.assistant.brain2.*
import com.sara.assistant.connectors.*
import com.sara.assistant.cloud.*
import com.sara.assistant.research.*
import com.sara.assistant.workstation.*
import java.util.TimeZone

object Actions {
    private const val NOSVC = "Accessibility OFF hai. Settings > Permissions se ULTRON ko ON karo."
    private fun settle() = Thread.sleep(700)
    private val journaled = setOf("open_app", "whatsapp_message", "whatsapp_reply", "ask_ai_app", "open_url", "web_search",
        "install_app", "make_image", "run_task", "browser_open", "browser_search", "create_website", "update_website", "patch_website", "create_app", "build_apk", "build_project", "improve_project")

    /** Worker thread par chalta hai. done() result Gemini ko bhejta hai (ek hi baar). */
    fun run(ctx: Context, name: String, a: JSONObject, done0: (String) -> Unit) {
        val done: (String) -> Unit = { r -> ActivityLog.result(name, r); done0(r) }
        try {
            val svc = SaraAccessibilityService.inst
            Privacy.guard(name)?.let { done(it); return }
            Sentinel.check(ctx, name, a)?.let { done(it); return }
            Privacy.record(name, a)
            CrashLog.crumb("tool $name")
            ActivityLog.tool(name, a)
            if (name in journaled) Memory.journal("kaam", name + " " + a.toString().take(160))
            when (name) {
                "copy_text" -> {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("sara", a.optString("text")))
                    done("clipboard mein copy ho gaya")
                }
                "recall" -> done(Memory.search(a.optString("query")))
                "note_to_self" -> done(Mind.note(a.optString("kind", "idea"), a.optString("text")))
                "my_notes" -> done(Mind.search(a.optString("query")))
                "my_projects" -> done(Mind.projectsText())
                "mission_create" -> done(Mind.missionCreate(a.optString("title"), a.optString("steps")))
                "mission_step_done" -> done(Mind.missionDone(a.optString("note")))
                "mission_status" -> done(Mind.missionStatus())
                "mission_cancel" -> done(Mind.missionCancel())
                "forget" -> { val n = StructuredMemoryLayer.forget(a.optString("text")); done(if (n > 0) "$n yaad hata di" else "aisi koi yaad nahi mili") }
                "unlock_phone" -> done("Android lock-screen automation is disabled. Unlock the phone manually with Android security.")
                "create_website" -> done(createWebsite(ctx, a.optString("name"), a.optString("html")))
                "build_project" -> done(Coder.start(ctx, a.optString("goal"), a.optString("name"), a.optString("stack", "static"), "build"))
                "improve_project" -> done(Coder.start(ctx, a.optString("request"), a.optString("name"), "", "improve"))
                "project_status" -> done(Coder.statusText())
                "stop_project" -> { Coder.stop(); done("project rok raha hoon") }
                "run_project" -> done(Coder.runProject(ctx, a.optString("name")))
                "list_websites" -> done(listWebsites(ctx))
                "read_website" -> done(readWebsite(ctx, a.optString("name")))
                "update_website" -> done(updateWebsite(ctx, a.optString("name"), a.optString("html")))
                "patch_website" -> done(patchWebsite(ctx, a.optString("name"), a.optString("find"), a.optString("replace")))
                "site_add_image" -> done(siteAddImage(ctx, a.optString("name"), a.optString("prompt"), a.optString("source", "generate"), a.optString("size", "wide"), a.optInt("index", 1)))
                "create_app" -> done(createApp(ctx, a.optString("name"), a.optString("html")))
                "build_apk" -> done(buildApk(ctx, a.optString("name")))
                "click_visual" -> done(if (svc == null) NOSVC else clickVisual(svc, a.optString("description")))
                "termux_run" -> done(Termux.request(ctx, a.optString("command")))
                "ask_document" -> done(Docs.ask(ctx, a.optString("name"), a.optString("question")).removePrefix("ERR: "))
                "run_task" -> done(Tasks.start(ctx, a.optString("goal")))
                "task_status" -> done(Tasks.statusText())
                "stop_task" -> { Tasks.stop(); done("task rok raha hoon") }
                "make_image" -> done(Img.make(ctx, a.optString("kind", "logo"), a.optString("title"), a.optString("subtitle"), a.optString("prompt")))
                "list_media" -> done(Img.listMedia(ctx, a.optString("kind", "video"), a.optInt("limit", 8), a.optBoolean("oldest_first", false)))
                "install_app" -> done(installApp(ctx, a.optString("name")))
                "app_installed" -> done(if (findPkg(ctx, a.optString("name")) != null) "haan, ${a.optString("name")} installed hai" else "nahi, ${a.optString("name")} installed nahi hai")
                "torch" -> done(torch(ctx, a.optBoolean("on", true)))
                "open_app" -> done(openApp(ctx, a.optString("name")))
                "close_app" -> done(closeApp(ctx, a.optString("name")))
                "whatsapp_message" -> done(whatsapp(ctx, a.optString("phone"), a.optString("text"), a.optBoolean("send", false)))
                "whatsapp_reply" -> done(waReply(ctx, a.optString("contact"), a.optString("text")))
                "whatsapp_read" -> done(waRead(ctx, a.optString("contact")))
                "ask_ai_app" -> done(askAi(ctx, a.optString("app"), a.optString("prompt"), a.optInt("wait_seconds", 12)))
                "open_url" -> if (a.optBoolean("external", false)) { val r = openUrl(ctx, a.optString("url")); settle(); done(r) } else done(WebAgent.exec("browser_open", a))
                "web_search" -> if (a.optBoolean("external", false)) { val r = openUrl(ctx, "https://www.google.com/search?q=" + Uri.encode(a.optString("query"))); settle(); done(r) } else done(WebAgent.exec("browser_search", a))
                "browser_open", "browser_search", "browser_read", "browser_links", "browser_click", "browser_type", "browser_scroll", "browser_nav", "browser_history", "browser_screenshot" -> done(WebAgent.exec(name, a))
                "remember" -> {
                    if (!Store.b("memory", true)) done("memory off hai")
                    else {
                        val out = StructuredMemoryLayer.remember(a.optString("fact"))
                        val msg = when (out.status) {
                            "saved" -> "saved"
                            "updated_conflict" -> "updated existing memory"
                            "duplicate" -> "already remembered"
                            "blocked_sensitive" -> "NAHI hua: sensitive info (password/OTP/PIN/API key/card) memory mein save nahi hoti"
                            else -> "khali yaad save nahi hui"
                        }
                        done(msg)
                    }
                }
                "read_screen" -> done(svc?.readScreen() ?: NOSVC)
                "analyze_screen" -> if (svc == null) done(NOSVC) else svc.screenshot(done)
                "type_text" -> done(if (svc == null) NOSVC else typeIt(svc, a.optString("text"), a.optBoolean("replace", false), a.optBoolean("submit", false)))
                "read_notifications" -> done(SaraNotificationListener.snapshot())
                "press_key" -> done(if (a.optString("key") == "lock" && !Store.b("lockauto", true)) "Screen Lock Automation OFF hai" else if (svc == null) NOSVC else { val ok = svc.pressKey(a.optString("key")); settle(); if (ok) "done" else "failed" })
                "scroll" -> done(if (svc == null) NOSVC else { val ok = svc.scroll(a.optString("direction", "down")); settle(); if (ok) "scrolled" else "failed" })
                "swipe" -> done(if (svc == null) NOSVC else { val ok = svc.swipe(a.optString("direction", "up")); settle(); if (ok) "swiped" else "failed" })
                "click_text" -> done(if (svc == null) NOSVC else { val t = a.optString("text"); verified(svc, "click '$t'") { f -> svc.clickText(t, false, f) } })
                "click_index" -> done(if (svc == null) NOSVC else { val i = a.optDouble("index", 0.0).toInt(); verified(svc, "click #$i") { f -> svc.clickIndex(i, f) } })
                "long_press" -> done(if (svc == null) NOSVC else { val t = a.optString("text"); verified(svc, "long press '$t'") { _ -> svc.longClickText(t) } })
                "tap" -> done(if (svc == null) NOSVC else { val x = a.optDouble("x", 0.5).toFloat(); val y = a.optDouble("y", 0.5).toFloat(); verified(svc, "tap (${(x * 100).toInt()}%, ${(y * 100).toInt()}%)") { _ -> svc.tap(x, y) } })
                "wait" -> {
                    val ms = (a.optDouble("seconds", 1.0) * 1000).toLong().coerceIn(200L, 15000L)
                    Thread.sleep(ms)
                    done("waited")
                }
                "set_alarm" -> done(Reminders.setAlarm(ctx, a.optInt("hour", 7), a.optInt("minute", 0), a.optString("label", "ULTRON Alarm")))
                "set_timer" -> done(Reminders.setTimer(ctx, a.optInt("seconds", 60), a.optString("label", "ULTRON Timer")))
                "add_reminder" -> done(Reminders.addReminderInMinutes(ctx, a.optString("title"), a.optInt("minutes", 10)))
                "list_reminders" -> done(Reminders.listText())
                "set_volume" -> done(SysControls.setVolume(ctx, a.optInt("percent", 50), a.optString("stream", "media")))
                "media_control" -> done(SysControls.mediaAction(ctx, a.optString("action", "play_pause")))
                "toggle_dnd" -> done(SysControls.toggleDnd(ctx, a.optBoolean("on", true)))
                "open_settings_panel" -> done(SysControls.openPanel(ctx, a.optString("panel", "wifi")))
                "device_status" -> done(SysControls.quickSummary(ctx))
                "translate_text" -> {
                    val tr = Translator.translate(a.optString("text"), a.optString("target_lang", "English"))
                    if (a.optBoolean("speak", false)) Translator.speak(ctx, tr, a.optString("target_lang", "English"))
                    done(tr)
                }
                "read_clipboard" -> done(OcrTools.processClipboard(ctx, a.optString("mode", "read")))
                "call_contact" -> done(CallHelper.dial(ctx, a.optString("target")))
                "sms_draft" -> done(CallHelper.smsDraft(ctx, a.optString("target"), a.optString("message")))
                "search_contacts" -> done(CallHelper.searchText(ctx, a.optString("query")))
                "add_expense" -> done(Tracker.addExpense(a.optDouble("amount", 0.0), a.optString("category", "Other"), a.optString("note")))
                "expense_summary" -> done(Tracker.expenseSummary())
                "add_habit" -> done(Tracker.addHabit(a.optString("name")))
                "complete_habit" -> done(Tracker.completeHabitByName(a.optString("name")))
                "habits_summary" -> done(Tracker.habitsSummary())
                "run_routine" -> done(Routines.runByName(ctx, a.optString("name")))
                "list_routines" -> done(Routines.listText())
                "toggle_bubble" -> {
                    val on = a.optBoolean("on", true)
                    if (on) done(FloatingBubbleService.start(ctx))
                    else { FloatingBubbleService.stop(ctx); done("Floating Quick Bubble band ho gaya.") }
                }
                // PART 02 — Self-Awareness & Diagnostics
                "aira_system_report" -> done(AiraSelfAwareness.systemReport(ctx))
                "aira_capability_report" -> done(AiraSelfAwareness.capabilityReport(ctx))
                "aira_health_report" -> done(AiraSelfAwareness.healthReport(ctx))
                "aira_permission_report" -> done(AiraSelfAwareness.permissionReport(ctx))
                "aira_recent_errors" -> done(AiraSelfAwareness.recentErrorsReport())
                // PART 02 — Device & App Intelligence
                "device_info" -> done(PhoneDeviceInspector.snapshot(ctx).toSummaryText())
                "battery_status" -> done("Battery: ${SysControls.batteryInfo(ctx)}")
                "storage_status" -> {
                    val (tot, free) = PhoneDeviceInspector.storageInfo()
                    done("Storage: %.1fGB free / %.1fGB total".format(java.util.Locale.US, free, tot))
                }
                "memory_status" -> {
                    val (tot, avail, low) = PhoneDeviceInspector.ramInfo(ctx)
                    done("RAM: ${avail}MB free / ${tot}MB total${if (low) " [LOW MEMORY]" else ""}")
                }
                "network_status" -> done("Network: ${SysControls.networkStatus(ctx)}")
                "app_list" -> {
                    val apps = AppIntelligence.listLaunchableApps(ctx, 40)
                    done(if (apps.isEmpty()) "No launcher-visible apps found." else apps.joinToString("\n") { "• ${it.label} (${it.packageName})" })
                }
                "app_search" -> {
                    val q = a.optString("query")
                    val hits = AppIntelligence.searchApps(ctx, q)
                    done(if (hits.isEmpty()) "'$q' se milti app nahi mili." else hits.joinToString("\n") { "• ${it.label} (${it.packageName})" })
                }
                "app_status" -> done(AppIntelligence.appStatusText(ctx, a.optString("name")))
                "return_to_ultron" -> done(AppIntelligence.returnToUltron(ctx))
                // PART 02 — Screen Understanding & Verification
                "screen_inspect" -> done(PhoneController.inspectScreen())
                "screen_find_element" -> done(PhoneController.findElement(a.optString("query")))
                "screen_verify" -> done(PhoneController.verifyCurrentAgainstPrevious())
                "phone_permission_status" -> done(AiraSelfAwareness.permissionReport(ctx))
                "accessibility_status" -> done(if (SaraAccessibilityService.inst != null) "Accessibility ACTIVE (protected apps stay blocked)" else "Accessibility OFF. Enable in Settings > Permissions.")
                "notification_status" -> done(if (SaraNotificationListener.connected) "Notification Listener CONNECTED" else "Notification Listener OFF. Enable in Settings > Permissions.")
                // PART 02 — Autonomous Task Checkpoints
                "agent_task_status" -> {
                    val sn = AiraBrain2.snapshot()
                    val cp = AiraBrain2.get(ctx).loadCheckpoint()
                    val cpLine = if (cp != null) "\nCheckpoint: ${cp.goal.take(60)} (${PlanningEngine.progressText(cp)}, ${cp.status.name})" else "\nCheckpoint: none"
                    done("State: ${sn.state.name} | ${sn.statusMessage}$cpLine")
                }
                "agent_task_pause" -> { AiraBrain2.get(ctx).requestPause(); done("AIRA orchestrator task paused with checkpoint saved.") }
                "agent_task_resume" -> {
                    val ok = AiraBrain2.resumeCheckpointAsync(ctx) { }
                    done(if (ok) "Resuming AIRA task from saved checkpoint." else "No resumable checkpoint found.")
                }
                "agent_task_stop" -> { AiraBrain2.get(ctx).requestStop(); done("AIRA orchestrator task stopped safely.") }
                // PART 03 — Advanced Web Research Engine
                "research_search" -> done(AiraResearchEngine.run(a.optString("query"), ResearchDepth.QUICK).toReportText())
                "research_deep" -> {
                    val depth = ResearchDepth.entries.firstOrNull { it.name.equals(a.optString("depth"), true) } ?: ResearchDepth.DEEP
                    done(AiraResearchEngine.run(a.optString("query"), depth).toReportText())
                }
                "research_status" -> done(AiraResearchEngine.statusSummary())
                "research_report" -> {
                    val last = AiraResearchEngine.lastResult
                    if (last != null) done(last.toReportText())
                    else {
                        val saved = ResearchRepository.listReports().firstOrNull()
                        done(if (saved != null) "${saved.optString("q")}\n${saved.optString("summary")}" else "Koi saved research report abhi nahi hai.")
                    }
                }
                "research_sources" -> {
                    val srcs = AiraResearchEngine.lastResult?.sources.orEmpty()
                    done(if (srcs.isEmpty()) "No sources available from the latest research session." else srcs.joinToString("\n") { "[${it.id}] ${it.title.ifBlank { it.domain }} (${it.credibility}) — ${it.url}" })
                }
                // PART 03 — AIRA Workstation (Local + Remote Cloud)
                "workstation_status" -> done(WorkstationManager.statusSummary())
                "workstation_start" -> {
                    val s = WorkstationManager.start(a.optBoolean("prefer_remote", false))
                    done("Workstation [${s.provider}] status=${s.status.label}: ${s.lastMessage}")
                }
                "workstation_stop" -> done(WorkstationManager.stop().second)
                "workstation_screenshot" -> done(WorkstationManager.screenshot().second)
                "workstation_open_url" -> done(WorkstationManager.openUrl(a.optString("url")).second)
                "workstation_task_pause" -> done(WorkstationManager.pause())
                "workstation_task_resume" -> done(WorkstationManager.resume())
                // PART 03 — Unified Connectors & Social Accounts
                "connectors_status" -> done(ConnectorManager.summaryText())
                "google_connect_status" -> {
                    val st = GoogleOAuthManager.accountStatus()
                    done("Google: ${st.status.label} | ${st.note}")
                }
                "google_account_info" -> done(ConnectorManager.googleApi.accountInfo().let { "[${it.status.label}] ${it.message}" })
                "google_drive_search" -> done(ConnectorManager.googleApi.searchDrive(a.optString("query")).let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "google_calendar_list" -> done(ConnectorManager.googleApi.listCalendarEvents().let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "youtube_channel_info" -> done(ConnectorManager.youtube.channelInfo().let { "[${it.status.label}] ${it.message}" })
                "youtube_video_list" -> done(ConnectorManager.youtube.listVideos().let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "youtube_analytics" -> {
                    val cal = java.util.Calendar.getInstance()
                    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    val end = a.optString("end_date").ifBlank { fmt.format(cal.time) }
                    cal.add(java.util.Calendar.DAY_OF_YEAR, -28)
                    val start = a.optString("start_date").ifBlank { fmt.format(cal.time) }
                    done(ConnectorManager.youtube.analyticsReport(start, end).let { "[${it.status.label}] ${it.message}\n${it.data}" })
                }
                "youtube_comment_list" -> done(ConnectorManager.youtube.listComments(a.optString("video_id")).let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "facebook_pages_list" -> done(FacebookPageConnector.listPages().let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "facebook_page_info" -> done(FacebookPageConnector.pageInfo().let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "facebook_publish" -> done(FacebookPageConnector.publishPost(a.optString("message")).let { "[${it.status.label}] ${it.message}" })
                "facebook_insights" -> done(FacebookPageConnector.insights().let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "instagram_account_info" -> done(InstagramConnector.accountInfo().let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "instagram_media_list" -> done(InstagramConnector.listMedia().let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "instagram_publish" -> done(InstagramConnector.publishImage(a.optString("image_url"), a.optString("caption")).let { "[${it.status.label}] ${it.message}" })
                "instagram_insights" -> done(InstagramConnector.insights().let { "[${it.status.label}] ${it.message}" })
                "tiktok_account_info" -> done(TikTokConnector.creatorInfo().let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "tiktok_upload_draft" -> done(TikTokConnector.uploadDraft(a.optString("title")).let { "[${it.status.label}] ${it.message}" })
                "tiktok_publish_status" -> done(TikTokConnector.publishStatus(a.optString("publish_id")).let { "[${it.status.label}] ${it.message}\n${it.data}" })
                "social_prepare_plan" -> {
                    val tags = a.optString("hashtags").split(",", " ").map { it.trim() }.filter { it.isNotEmpty() }
                    val content = SocialMediaContent(
                        title = a.optString("title"),
                        description = a.optString("description"),
                        hashtags = tags,
                        mediaPath = a.optString("media_path")
                    )
                    val plans = SocialMediaOrchestrator.preparePlan(
                        content = content,
                        accounts = ConnectorManager.allStatuses(),
                        targets = listOf(ConnectorProvider.YOUTUBE, ConnectorProvider.FACEBOOK, ConnectorProvider.INSTAGRAM, ConnectorProvider.TIKTOK)
                    )
                    done(SocialMediaOrchestrator.formatPlanText(plans))
                }
                "cloud_health" -> {
                    val r = CloudAuthManager.client.health()
                    done(if (r.ok && r.json != null) "CONNECTED | service=${r.json.optString("service", "aira-api")} | status=${r.json.optString("status", "UP")} | oauth=${r.json.optBoolean("googleOAuthConfigured")}" else "NOT READY (${r.httpCode}): ${r.message}")
                }
                "cloud_task_create" -> {
                    val kind = a.optString("kind").trim()
                    if (kind.isBlank()) done("task kind required") else {
                        val rawPayload = a.optString("payload").trim()
                        val payload = if (rawPayload.startsWith("{")) {
                            try { JSONObject(rawPayload) } catch (_: Throwable) { JSONObject().put("text", rawPayload) }
                        } else if (rawPayload.isNotBlank()) {
                            JSONObject().put("text", rawPayload)
                        } else JSONObject()
                        val r = CloudAuthManager.client.createTask(kind, payload, a.optString("idempotency_key").trim())
                        done(if (r.ok && r.json != null) "Task created: ${r.json.optJSONObject("task")?.optString("id") ?: "ok"} (${r.json.optJSONObject("task")?.optString("status") ?: "queued"})" else "Cloud task error (${r.httpCode}): ${r.message}")
                    }
                }
                "cloud_task_status" -> {
                    val id = a.optString("task_id").trim()
                    if (!Regex("^[A-Za-z0-9_-]{1,80}$").matches(id)) done("invalid task_id format") else {
                        val r = CloudAuthManager.client.taskStatus(id)
                        done(if (r.ok && r.json != null) r.json.optJSONObject("task")?.toString() ?: r.message else "Cloud task status error (${r.httpCode}): ${r.message}")
                    }
                }
                "cloud_task_cancel" -> {
                    val id = a.optString("task_id").trim()
                    if (!Regex("^[A-Za-z0-9_-]{1,80}$").matches(id)) done("invalid task_id format") else {
                        val r = CloudAuthManager.client.cancelTask(id)
                        done(if (r.ok) "Task cancelled: $id" else "Cloud task cancel error (${r.httpCode}): ${r.message}")
                    }
                }
                else -> done("unknown function")
            }
        } catch (e: Exception) { done("error: ${e.message}") }
    }

    private fun starter(ctx: Context): Context = SaraAccessibilityService.inst ?: ctx

    private fun typeIt(svc: SaraAccessibilityService, t: String, replace: Boolean, submit: Boolean): String {
        if (!svc.typeText(t, replace)) return "input field nahi mila. Pehle field par click_text ya click_index karo, ya read_screen se field dhoondo"
        if (!submit) return "typed"
        Thread.sleep(400)
        return if (svc.submit()) "typed aur enter/send ho gaya" else "typed, par send button nahi mila"
    }

    private fun torch(ctx: Context, on: Boolean): String {
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            return "Torch ke liye Camera permission Settings > Permissions mein allow karo"
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        cm.setTorchMode(id, on)
        return if (on) "torch on" else "torch off"
    }

    // ---------------- apps ----------------
    private fun alias(l: String): String = when (l.trim()) {
        "واٹس ایپ", "واٹسایپ", "व्हाट्सएप" -> "WhatsApp"
        "کروم" -> "Chrome"
        "یوٹیوب" -> "YouTube"
        "کلاؤڈ", "کلاڈ", "کلود" -> "Claude"
        "چیٹ جی پی ٹی", "چیٹ جی پیٹی" -> "ChatGPT"
        "جیمنائی", "جمنی" -> "Gemini"
        else -> l.trim()
    }

    private fun findPkg(ctx: Context, label0: String): String? {
        val label = alias(label0)
        val pm = ctx.packageManager
        val l = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val hit = l.firstOrNull { it.loadLabel(pm).toString().equals(label, true) }
            ?: l.firstOrNull { it.loadLabel(pm).toString().contains(label, true) }
            ?: l.firstOrNull { it.activityInfo.packageName.contains(label.replace(" ", ""), true) }
        return hit?.activityInfo?.packageName
    }

    /** App kholta hai, package wapas deta hai (nahi mila to null). */
    private fun launch(ctx: Context, label: String): String? {
        val pkg = findPkg(ctx, label) ?: return null
        val it = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return null
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        starter(ctx).startActivity(it)
        return pkg
    }

    private fun waitApp(svc: SaraAccessibilityService, part: String, ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (svc.activePkg().contains(part, true)) return true
            Thread.sleep(250)
        }
        return false
    }

    private fun openApp(ctx: Context, label: String): String {
        val pkg = launch(ctx, label) ?: return "app nahi mila: $label"
        SaraAccessibilityService.inst?.let { waitApp(it, pkg, 6000) }
        settle()
        return "$label khul gaya"
    }

    // ---------------- click verification ----------------
    /** Click karo aur DEKHO ke screen sach mein badli. Jhoota "ho gaya" nahi. */
    private fun verified(svc: SaraAccessibilityService, what: String, attempt: (Boolean) -> Boolean): String {
        svc.lastClickNote = ""
        svc.lastClickPath = ""
        val before = svc.snap()
        var ok = attempt(false)
        if (!ok) return "$what NAHI hua: ${svc.lastClickNote.ifEmpty { "item nahi mila ya click nahi laga" }}. User ko 'ho gaya' mat kaho; read_screen karke dobara dekho."
        Thread.sleep(1000)
        var after = svc.snap()
        if (svc.changed(before, after)) return "$what kiya, screen badal gayi (kaam hua). Ab read_screen se agla qadam dekho."
        if (svc.lastClickPath == "action") {
            ok = attempt(true)
            Thread.sleep(1000)
            after = svc.snap()
            if (ok && svc.changed(before, after)) return "$what kiya (asli ungli-tap se), screen badal gayi."
        }
        return "WARNING: $what bheja par screen NAHI badli, shayad click nahi laga. User ko 'ho gaya' mat kaho. analyze_screen karo ya click_visual(description) try karo, ya doosra text/button chuno."
    }

    private fun clickVisual(svc: SaraAccessibilityService, desc: String): String {
        val (f, err) = Vision.locate(svc, desc)
        if (f == null) return err
        svc.lastClickNote = ""
        val before = svc.snap()
        if (!svc.tapPx(f.x, f.y)) return "tap nahi chala: ${svc.lastClickNote.ifEmpty { "gesture fail" }}"
        Thread.sleep(1000)
        val after = svc.snap()
        val rs = svc.realSize()
        val pos = "(${(f.x / rs.x * 100).toInt()}%, ${(f.y / rs.y * 100).toInt()}%)"
        return if (svc.changed(before, after)) "'${f.label}' par tap kiya $pos, screen badal gayi."
        else "WARNING: '${f.label}' par tap kiya $pos par screen NAHI badli. User ko 'ho gaya' mat kaho; dobara dekho."
    }

    // ---------------- websites / apps ----------------
    private fun siteReload(ctx: Context, n: String) {
        val port = Sites.ensureServer(ctx)
        if (port > 0) Sites.openPreview(ctx, Sites.url(n) + "?v=" + System.currentTimeMillis())
    }

    private fun mirror(ctx: Context, n: String, html: String): String {
        if (Privacy.locked() || !Store.b("termuxon", true) || !Termux.installed(ctx) || !Termux.permitted(ctx)) return "(Termux mein copy nahi hui: Termux ready nahi)"
        val err = Termux.putFile(ctx, "\$HOME/sara_sites/$n/index.html", html.toByteArray(Charsets.UTF_8))
        return if (err.isEmpty()) "Termux mein: ~/sara_sites/$n/index.html" else "Termux copy nahi hui: ${err.take(100)}"
    }

    /** Nayi website. Naam pehle se ho to NAYI nahi banti: update_website / patch_website se wahi badlo. */
    private fun createWebsite(ctx: Context, name: String, html: String): String {
        if (html.isBlank()) return "html khali hai"
        if (html.length > 150_000) return "HTML bahut bara hai (150 KB se kam chahiye)"
        val n = Sites.clean(name)
        if (Sites.read(ctx, n) != null) return "Website '$n' pehle se maujood hai. Naya mat banao: usi ko badalne ke liye read_website phir update_website ya patch_website use karo."
        try { Sites.save(ctx, n, html) } catch (e: Exception) { return "file save nahi hui: ${e.message}" }
        val sb = StringBuilder("Website '$n' ban gayi.\nAsli file (ULTRON ke andar): sites/$n/index.html\n")
        val pub = Sites.savePublic(ctx, n, html)
        if (pub.isNotEmpty()) sb.append("Files app mein: $pub\n")
        sb.append(mirror(ctx, n, html)).append('\n')
        val port = Sites.ensureServer(ctx)
        if (port > 0) {
            sb.append(Sites.openPreview(ctx, Sites.url(n)))
        } else sb.append("Local server start nahi hua; Files app se Documents/ULTRON/$n.html kholo.")
        Mind.recordProject(n, "website", Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "website $n" })
        Memory.journal("kaam", "website bani: $n")
        return sb.toString()
    }

    private fun listWebsites(ctx: Context): String {
        val l = Sites.list(ctx)
        if (l.isEmpty()) return "abhi koi website nahi hai"
        val f = java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.getDefault())
        return l.joinToString("\n") { d ->
            val imgs = File(d, "images").listFiles()?.size ?: 0
            "${d.name} | ${f.format(java.util.Date(d.lastModified()))} | images: $imgs | app(PWA): ${if (File(d, "manifest.webmanifest").exists()) "haan" else "nahi"}"
        }
    }

    private fun readWebsite(ctx: Context, name: String): String {
        val n = Sites.resolve(ctx, name) ?: return "website nahi mili. list_websites se naam dekho."
        val h = Sites.read(ctx, n) ?: return "website '$n' ki file nahi mili"
        return "Website '$n' ka HTML (isi ko badalna hai, nayi mat banao):\n" + h.take(60_000)
    }

    private fun updateWebsite(ctx: Context, name: String, html: String): String {
        if (html.isBlank()) return "html khali hai"
        if (html.length > 150_000) return "HTML bahut bara hai (150 KB se kam chahiye)"
        val n = Sites.resolve(ctx, name) ?: return "website nahi mili. list_websites dekho; nayi banani ho to create_website."
        Sites.update(ctx, n, html)?.let { return it }
        Sites.savePublic(ctx, n, html)
        val m = mirror(ctx, n, html)
        if (File(File(Sites.dir(ctx), n), "manifest.webmanifest").exists()) Sites.makePwa(ctx, n, n)
        siteReload(ctx, n)
        Memory.journal("kaam", "website update: $n")
        return "Website '$n' wahi update ho gayi (nayi nahi bani; purani copy index.prev.html mein). $m. Chrome mein dobara khol di: ${Sites.url(n)}"
    }

    private fun patchWebsite(ctx: Context, name: String, find: String, repl: String): String {
        val n = Sites.resolve(ctx, name) ?: return "website nahi mili. list_websites dekho."
        val r = Sites.patch(ctx, n, find, repl)
        if (r != "OK") return r
        val html = Sites.read(ctx, n) ?: ""
        mirror(ctx, n, html)
        siteReload(ctx, n)
        Memory.journal("kaam", "website patch: $n")
        return "Website '$n' mein badlav ho gaya (wahi website). Chrome mein dobara khol di."
    }

    private fun siteAddImage(ctx: Context, name: String, prompt: String, source: String, size: String, index: Int): String {
        val n = Sites.resolve(ctx, name) ?: return "website nahi mili. Pehle create_website."
        val (w, h) = when (size.lowercase()) { "square" -> Pair(1024, 1024); "tall" -> Pair(720, 1280); else -> Pair(1280, 720) }
        val bmp: android.graphics.Bitmap
        val how: String
        if (source.equals("gallery", true)) {
            if (Privacy.locked()) return "Privacy Lock ON hai"
            bmp = Img.galleryImage(ctx, index) ?: return "gallery se tasveer nahi mili (Gallery permission ya khali gallery)"
            how = "gallery ki tasveer #$index"
        } else {
            val g = if (prompt.isNotBlank()) Img.generate(prompt, w, h) else null
            bmp = g ?: Img.fallback(prompt.ifBlank { n }, w, h)
            how = if (g != null) "AI se bani tasveer" else "ULTRON ka apna design (AI image nahi chali)"
        }
        val rel = Sites.saveImage(ctx, n, bmp, prompt.ifBlank { "img" })
        Memory.journal("kaam", "site image: $n $rel")
        return "Tasveer website '$n' mein jud gayi ($how): $rel. Ab update_website ya patch_website se HTML mein <img src=\"$rel\" alt=\"...\"> lagao (wahi website)."
    }

    /** Website ko installable app (PWA) banana. HTML diya ho to pehle wahi website update. */
    private fun createApp(ctx: Context, name: String, html: String): String {
        var n = Sites.resolve(ctx, name)
        if (n == null) {
            if (html.isBlank()) return "website nahi mili aur html bhi nahi diya"
            val r = createWebsite(ctx, name, html)
            n = Sites.resolve(ctx, name) ?: return r
        } else if (html.isNotBlank()) {
            Sites.update(ctx, n, html)?.let { return it }
        }
        Sites.makePwa(ctx, n, n)
        val h = Sites.read(ctx, n) ?: ""
        mirror(ctx, n, h)
        siteReload(ctx, n)
        Memory.journal("kaam", "app (PWA) bani: $n")
        return "'$n' ab installable app hai (PWA). Chrome menu (teen nuqte) > 'Install app' ya 'Add to Home screen' dabao, to home screen par icon aa jayega. Pehli baar ULTRON chalti ho; baad mein offline bhi khulegi. Asli APK chahiye to build_apk('$n')."
    }

    /** Website ko asli APK banana: project Termux mein jata hai aur terminal mein build chalti hai. */
    private fun buildApk(ctx: Context, name: String): String {
        val n = Sites.resolve(ctx, name) ?: return "website nahi mili. list_websites dekho."
        if (!Store.b("termuxon", true) || !Termux.installed(ctx) || !Termux.permitted(ctx))
            return "Termux ready nahi (Settings > Phone & Messaging > Termux mein setup karo)."
        val id = ApkBuilder.idOf(n)
        val zip = ApkBuilder.buildZip(ctx, n, n) ?: return "website bahut bari hai (3 MB se kam chahiye)"
        val err = Termux.putFile(ctx, "\$HOME/sara_apps/$id/p.zip", zip)
        if (err.isNotEmpty()) return "Termux ko files nahi bhej saki: ${err.take(120)}"
        Termux.run(ctx, "cd \"\$HOME/sara_apps/$id\" && unzip -oq p.zip && rm -f p.zip && bash build_app.sh", true)
        Memory.journal("kaam", "APK build shuru: $n")
        return "APK ki build Termux ke terminal session mein shuru ho gayi (pehli baar 5-15 minute). Khatam hone par file: Downloads/$id.apk. Files app se kholkar install karo (unknown apps ki ijazat deni pad sakti hai). Termux kholkar progress dekh sakte ho."
    }

    /** Play Store mein app search kholta hai (Install button agent/user dabata hai). */
    private fun installApp(ctx: Context, label: String): String {
        if (label.isBlank()) return "app ka naam batao"
        if (findPkg(ctx, label) != null) return "$label pehle se installed hai, open_app se kholo"
        val c = starter(ctx)
        try {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(label) + "&c=apps"))
                .setPackage("com.android.vending").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=" + Uri.encode(label) + "&c=apps"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        settle()
        Thread.sleep(1500)
        return "Play Store mein '$label' ki search khul gayi. read_screen karo, sahi app ka result kholo aur Install dabao; phir 10 second ke wait ke saath app_installed se check karo."
    }

    private fun closeApp(ctx: Context, label: String): String {
        val pkg = findPkg(ctx, label) ?: return "app nahi mila: $label"
        SaraAccessibilityService.inst?.home()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(pkg)
        return "$label band kiya"
    }

    private fun openUrl(ctx: Context, url: String): String {
        val u = if (url.startsWith("http")) url else "https://$url"
        val c = starter(ctx)
        try {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).setPackage("com.android.chrome").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return "Chrome mein khola: $u"
    }

    // ---------------- AI app (ChatGPT / Claude / Gemini ...) ----------------
    /** Chhota prompt ho to usay poora, detail wala prompt bana deti hai (role, maqsad, shartein, output ka format). */
    private fun expandPrompt(prompt: String): String {
        if (!Store.b("longprompt", true) || prompt.length >= 450) return prompt
        val sys = "You are an expert prompt engineer. Rewrite the user's short request as ONE complete, detailed prompt for an AI assistant. " +
            "Keep the user's exact intent and language. Include: role, clear goal, context, a numbered list of concrete requirements and features, " +
            "constraints, quality bar, and the exact output format wanted. 250 to 600 words. Output ONLY the final prompt text, nothing else."
        val r = Llm.ask(sys, listOf(Pair("user", prompt)), 2500)
        return if (r != null && r.length > prompt.length) r.trim().take(4500) else prompt
    }

    private fun askAi(ctx: Context, app: String, prompt: String, waitSec: Int): String {
        val svc = SaraAccessibilityService.inst ?: return NOSVC
        if (prompt.isBlank()) return "prompt khali hai"
        val p = expandPrompt(prompt)
        val pkg = launch(ctx, app) ?: return "app nahi mila: $app"
        waitApp(svc, pkg, 7000)
        Thread.sleep(1500)
        var typed = false
        for (i in 0 until 6) {
            if (svc.typeText(p, true)) { typed = true; break }
            Thread.sleep(800)
        }
        if (!typed) {
            for (h in listOf("Message", "Ask", "Chat", "Type", "Prompt", "Reply", "Write")) {
                if (svc.clickText(h, true)) {
                    Thread.sleep(500)
                    if (svc.typeText(p, true)) { typed = true; break }
                }
            }
        }
        if (!typed) return "$app mein text box nahi mila. Shayad login ya koi popup hai, read_screen karke dekho."
        Thread.sleep(600)
        var sent = false
        for (s in listOf("Send message", "Send prompt", "Send", "Submit")) {
            if (svc.clickText(s, true)) { sent = true; break }
        }
        if (!sent) sent = svc.submit()
        if (!sent) return "prompt likh diya par send button nahi mila. click_index se send dabao."
        val note = if (p.length != prompt.length) " (prompt ${prompt.length} se ${p.length} akshar tak mukammal kiya gaya)" else ""
        if (waitSec <= 0) return "prompt bhej diya$note"
        Thread.sleep(waitSec.coerceIn(3, 40) * 1000L)
        return "prompt bhej diya$note. Screen par ab ye hai (jawab adhoora ho to wait karke read_screen karo):\n" + svc.readScreen()
    }

    // ---------------- WhatsApp ----------------
    private val isoCc = mapOf("PK" to "92", "IN" to "91", "AE" to "971", "SA" to "966", "GB" to "44", "US" to "1",
        "CA" to "1", "BD" to "880", "AF" to "93", "QA" to "974", "OM" to "968", "KW" to "965", "TR" to "90", "AU" to "61")

    private fun cc(ctx: Context): String {
        val s = Store.s("cc").filter { it.isDigit() }
        if (s.isNotEmpty()) return s
        try {
            val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            val c = isoCc[tm.simCountryIso.uppercase()]
            if (c != null) return c
        } catch (e: Exception) { }
        return when (TimeZone.getDefault().id) {
            "Asia/Karachi" -> "92"
            "Asia/Kolkata", "Asia/Calcutta" -> "91"
            "Asia/Dubai" -> "971"
            "Asia/Riyadh" -> "966"
            "Europe/London" -> "44"
            else -> ""
        }
    }

    private fun normalize(ctx: Context, raw: String): String? {
        val d = raw.filter { it.isDigit() }
        if (d.length < 7) return null
        if (raw.trim().startsWith("+")) return d
        if (d.startsWith("00")) return d.substring(2)
        val c = cc(ctx)
        if (d.startsWith("0")) return if (c.isNotEmpty()) c + d.substring(1) else d.trimStart('0')
        if (d.length <= 10 && c.isNotEmpty() && !d.startsWith(c)) return c + d
        return d
    }

    private fun contactNumber(ctx: Context, name: String): String? {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val cur = ctx.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?", arrayOf("%" + name.trim() + "%"), null) ?: return null
        var first: String? = null
        cur.use {
            while (it.moveToNext()) {
                val num = it.getString(0) ?: continue
                val nm = it.getString(1) ?: ""
                if (nm.equals(name.trim(), true)) return num
                if (first == null) first = num
            }
        }
        return first
    }

    private fun resolvePhone(ctx: Context, to: String): String? {
        if (to.none { it.isLetter() }) return normalize(ctx, to)
        val n = contactNumber(ctx, to) ?: return null
        return normalize(ctx, n)
    }

    private fun openWa(ctx: Context, url: String?) {
        val c = starter(ctx)
        for (p in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            try {
                val i = if (url != null) Intent(Intent.ACTION_VIEW, Uri.parse(url)) else ctx.packageManager.getLaunchIntentForPackage(p)
                if (i == null) continue
                i.setPackage(p)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                c.startActivity(i)
                return
            } catch (e: Exception) { }
        }
    }

    /** WhatsApp ki search se naam wali chat kholta hai (contact number na mile to). */
    private fun openChat(ctx: Context, svc: SaraAccessibilityService, name: String): Boolean {
        openWa(ctx, null)
        waitApp(svc, "whatsapp", 6000)
        Thread.sleep(1200)
        var opened = false
        for (i in 0 until 3) {
            if (svc.clickText("Search", true)) {
                Thread.sleep(600)
                if (svc.typeText(name, true)) {
                    Thread.sleep(1300)
                    opened = svc.clickText(name, true)
                }
            }
            if (opened) break
            svc.pressKey("back")
            Thread.sleep(700)
        }
        if (opened) Thread.sleep(900)
        return opened
    }

    private fun clickSend(svc: SaraAccessibilityService, tries: Int): Boolean {
        for (i in 0 until tries) {
            if (svc.clickText("Send", true) || svc.clickText("भेजें", true)) return true
            Thread.sleep(700)
        }
        return false
    }

    private fun whatsapp(ctx: Context, to: String, text: String, send: Boolean): String {
        val svc = SaraAccessibilityService.inst
        if (to.isBlank() || text.isBlank()) return "naam ya number aur message dono chahiye"
        // confirmation ON ho to pehle sirf draft; user ki haan ke baad send=true ke saath dobara bulao
        val draftOnly = !send
        val num = resolvePhone(ctx, to)
        if (num == null) {
            if (svc == null) return NOSVC
            if (!openChat(ctx, svc, to)) return "WhatsApp mein '$to' ki chat nahi mili. Naam ya number check karo."
            if (!svc.typeText(text, true)) return "chat khuli par message box nahi mila"
            Thread.sleep(400)
            if (draftOnly) return "draft '$to' ki chat mein likha hai, bheja nahi. User se poochho; haan kahe to whatsapp_message dobara send=true ke saath bulao."
            return if (clickSend(svc, 5)) "message bhej diya: $to" else "message likha par Send button nahi mila"
        }
        openWa(ctx, "https://wa.me/$num?text=" + Uri.encode(text))
        if (draftOnly) return "WhatsApp mein draft tayyar hai, bheja nahi. User se poochho; haan kahe to whatsapp_message dobara send=true ke saath bulao."
        if (svc == null) return "WhatsApp draft khul gaya, par khud bhejne ke liye Accessibility ON karo. User Send khud dabaye."
        return if (clickSend(svc, 14)) "message bhej diya: $to" else "WhatsApp khula par Send button nahi mila"
    }

    private fun waReply(ctx: Context, contact: String, text: String): String {
        val key = WaAuto.find(contact) ?: return "is contact ki koi recent WhatsApp notification nahi, whatsapp_message use karo"
        return if (WaAuto.send(ctx, key, text)) "jawab bhej diya: $key" else "reply fail hua, whatsapp_message use karo"
    }

    private fun waRead(ctx: Context, to: String): String {
        val svc = SaraAccessibilityService.inst ?: return NOSVC
        val num = resolvePhone(ctx, to)
        if (num != null) {
            openWa(ctx, "https://wa.me/$num")
            waitApp(svc, "whatsapp", 6000)
            Thread.sleep(1500)
        } else if (!openChat(ctx, svc, to)) return "WhatsApp mein '$to' ki chat nahi mili"
        return svc.readScreen()
    }
}
