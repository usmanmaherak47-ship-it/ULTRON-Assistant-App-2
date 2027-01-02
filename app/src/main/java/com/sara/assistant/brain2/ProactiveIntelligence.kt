package com.sara.assistant.brain2

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.sara.assistant.MainActivity
import com.sara.assistant.Mind
import com.sara.assistant.Store
import com.sara.assistant.Tasks
import java.util.Calendar

/**
 * AIRA Brain 2.0 — PART 02: Proactive Conversation & Engagement Engine.
 *
 * Initiates one genuinely useful question/suggestion when justified by real state:
 * - Unresolved question or missing info from an active task
 * - Failed task needing recovery decision
 * - Active mission waiting for next step
 * - Unfinished project follow-up
 *
 * Strictly enforces opt-out, quiet hours, cooldown, daily cap, rejected-suggestion suppression,
 * and never interrupts an active voice call or fabricates background activity.
 */
enum class ProactiveKind(val label: String) {
    MISSING_INFO("Missing Info"),
    TASK_FAILURE("Task Recovery"),
    ACTIVE_MISSION("Active Mission"),
    PROJECT_NEXT_STEP("Project Follow-up"),
    REMINDER_CHECK("Reminder")
}

data class ProactiveSignal(
    val id: String,
    val kind: ProactiveKind,
    val question: String,
    val reason: String,
    val priority: Int = 2 // 1 = highest
)

data class EngagementConfig(
    val enabled: Boolean = true,
    val quietStartHour: Int = 23,
    val quietEndHour: Int = 7,
    val cooldownMs: Long = 3 * 60 * 60 * 1000L, // 3 hours
    val maxPerDay: Int = 3
)

/** Pure JVM-testable engagement gate & history tracker. */
class EngagementPolicy(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val hourProvider: () -> Int = { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
) {
    private val sentIds = HashSet<String>()
    private val rejectedIds = HashSet<String>()
    private var lastSentAt: Long = 0L
    private var sentTodayCount: Int = 0
    private var lastDayBucket: Long = -1L

    fun isQuietHour(cfg: EngagementConfig, hour: Int = hourProvider()): Boolean {
        return if (cfg.quietStartHour > cfg.quietEndHour) {
            hour >= cfg.quietStartHour || hour < cfg.quietEndHour
        } else if (cfg.quietStartHour < cfg.quietEndHour) {
            hour in cfg.quietStartHour until cfg.quietEndHour
        } else false
    }

    fun canInitiate(
        signal: ProactiveSignal,
        cfg: EngagementConfig,
        voiceSessionActive: Boolean = false
    ): Pair<Boolean, String> {
        if (!cfg.enabled) return false to "Proactive engagement disabled by user"
        if (voiceSessionActive) return false to "Voice conversation active — do not interrupt"
        if (isQuietHour(cfg)) return false to "Quiet hours active"
        val now = clock()
        val bucket = now / 86_400_000L
        if (bucket != lastDayBucket) {
            lastDayBucket = bucket
            sentTodayCount = 0
        }
        if (signal.id in rejectedIds) return false to "Suggestion previously rejected by user"
        if (signal.id in sentIds) return false to "Duplicate suggestion already asked"
        if (sentTodayCount >= cfg.maxPerDay) return false to "Daily proactive limit reached"
        if (lastSentAt > 0L && (now - lastSentAt) < cfg.cooldownMs) return false to "Cooldown active"
        return true to "Allowed"
    }

    fun markSent(signalId: String) {
        val now = clock()
        val bucket = now / 86_400_000L
        if (bucket != lastDayBucket) {
            lastDayBucket = bucket
            sentTodayCount = 0
        }
        sentIds.add(signalId)
        lastSentAt = now
        sentTodayCount++
    }

    fun markRejected(signalId: String) {
        rejectedIds.add(signalId)
    }

    fun reset() {
        sentIds.clear()
        rejectedIds.clear()
        lastSentAt = 0L
        sentTodayCount = 0
        lastDayBucket = -1L
    }
}

object QuestionGenerator {
    /** Selects at most ONE useful proactive question from live app state & memory. */
    fun pickBest(
        unresolvedQuestion: String,
        lastFailedGoal: String,
        activeMissionTitle: String,
        unfinishedProjectName: String,
        knownMemoryTexts: List<String> = emptyList()
    ): ProactiveSignal? {
        fun alreadyAnswered(topic: String): Boolean {
            val t = topic.trim().lowercase()
            if (t.isBlank()) return false
            return knownMemoryTexts.any { it.lowercase().contains(t) && it.lowercase().contains("resolved") }
        }

        if (unresolvedQuestion.isNotBlank()) {
            return ProactiveSignal(
                id = "missing_${unresolvedQuestion.hashCode()}",
                kind = ProactiveKind.MISSING_INFO,
                question = unresolvedQuestion,
                reason = "Active task needs your clarification",
                priority = 1
            )
        }
        if (lastFailedGoal.isNotBlank() && !alreadyAnswered(lastFailedGoal)) {
            val short = lastFailedGoal.take(70)
            return ProactiveSignal(
                id = "fail_${short.hashCode()}",
                kind = ProactiveKind.TASK_FAILURE,
                question = "Pichla kaam \"$short\" mukammal nahi ho saka tha. Kya aap chahte hain ke main isay dobara try karoon ya sirf error ki wajah bataun?",
                reason = "Recent task failed",
                priority = 1
            )
        }
        if (activeMissionTitle.isNotBlank() && !alreadyAnswered(activeMissionTitle)) {
            val short = activeMissionTitle.take(65)
            return ProactiveSignal(
                id = "mission_${short.hashCode()}",
                kind = ProactiveKind.ACTIVE_MISSION,
                question = "Hamara active mission \"$short\" abhi jaari hai. Kya iska agla step shuru karein?",
                reason = "Active mission waiting",
                priority = 2
            )
        }
        if (unfinishedProjectName.isNotBlank() && !alreadyAnswered(unfinishedProjectName)) {
            val short = unfinishedProjectName.take(60)
            return ProactiveSignal(
                id = "proj_${short.hashCode()}",
                kind = ProactiveKind.PROJECT_NEXT_STEP,
                question = "Humari pichli baat mein \"$short\" par kaam chal raha tha. Kya aaj isay aage barhayein?",
                reason = "Project follow-up",
                priority = 3
            )
        }
        return null
    }
}

object ProactiveIntelligence {
    private const val CHANNEL_ID = "ultron_proactive"
    private const val NOTIF_ID = 7105
    val policy = EngagementPolicy()

    fun config(): EngagementConfig = EngagementConfig(
        enabled = try { Store.b("proactive_enabled", true) } catch (_: Throwable) { true },
        quietStartHour = 23,
        quietEndHour = 7,
        cooldownMs = 3 * 60 * 60 * 1000L,
        maxPerDay = 3
    )

    fun evaluateCandidate(voiceSessionActive: Boolean = false): ProactiveSignal? {
        val lastRes = AiraBrain2.lastResult
        val failedGoal = if (lastRes?.state == AgentState.FAILED) lastRes.understanding.rawText else ""
        val missionTitle = try { Mind.activeMission()?.optString("title").orEmpty() } catch (_: Throwable) { "" }
        val projName = try { Mind.projects().firstOrNull()?.optString("name").orEmpty() } catch (_: Throwable) { "" }
        val mems = try { StructuredMemoryLayer.retrieve(missionTitle.ifBlank { projName }, 5).map { it.text } } catch (_: Throwable) { emptyList() }
        val candidate = QuestionGenerator.pickBest(
            unresolvedQuestion = ContextEngine.unresolvedQuestion,
            lastFailedGoal = failedGoal,
            activeMissionTitle = missionTitle,
            unfinishedProjectName = projName,
            knownMemoryTexts = mems
        ) ?: return null
        val (allowed, _) = policy.canInitiate(candidate, config(), voiceSessionActive)
        return if (allowed) candidate else null
    }

    /** Optionally sends a single respectful background notification when allowed and not running a live call. */
    fun maybeNotify(ctx: Context, voiceSessionActive: Boolean = false): Boolean {
        if (!try { Store.b("proactive_notifs", false) } catch (_: Throwable) { false }) return false
        if (Tasks.running) return false
        val sig = evaluateCandidate(voiceSessionActive) ?: return false
        return try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "AIRA Proactive Questions", NotificationManager.IMPORTANCE_LOW)
            )
            val open = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(ctx, NOTIF_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("AIRA: ${sig.kind.label}")
                .setContentText(sig.question.take(120))
                .setStyle(Notification.BigTextStyle().bigText(sig.question))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_ID, n)
            policy.markSent(sig.id)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
