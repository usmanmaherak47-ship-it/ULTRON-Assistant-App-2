package com.sara.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Pure JVM-testable wake-word & command phrase matcher. */
object WakeWordPolicy {
    private val defaultTriggers = listOf(
        "hey aira", "hey ultron", "hi aira", "hi ultron", "ok aira", "ok ultron",
        "aira suno", "ultron suno", "aira", "ultron", "ایرا", "الٹرون"
    )

    fun matchesWakePhrase(heard: String, customPhrase: String = ""): Boolean {
        val norm = heard.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (norm.isBlank()) return false
        val custom = customPhrase.lowercase().trim()
        if (custom.isNotBlank() && norm.contains(custom)) return true
        return defaultTriggers.any { trig ->
            norm == trig || norm.startsWith("$trig ") || norm.contains(" $trig")
        }
    }

    /** Extracts trailing command after wake phrase if user spoke in one breath (e.g. "Hey AIRA open YouTube"). */
    fun extractTrailingCommand(heard: String, customPhrase: String = ""): String {
        val raw = heard.trim()
        val low = raw.lowercase()
        val candidates = (listOf(customPhrase.trim()) + defaultTriggers).filter { it.isNotBlank() }
        for (c in candidates) {
            val idx = low.indexOf(c.lowercase())
            if (idx >= 0) {
                val after = raw.substring((idx + c.length).coerceAtMost(raw.length)).trim()
                if (after.length >= 2) return after
            }
        }
        return ""
    }
}

/**
 * 100% Free On-Device Speech & Wake-Word Engine using Android's native SpeechRecognizer
 * (prefers offline Whisper/on-device speech recognition when available).
 * Yields the microphone automatically whenever Gemini Live (Brain.active) starts.
 */
object WakeWordEngine {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var oneShotRecognizer: SpeechRecognizer? = null

    @Volatile var running = false
        private set
    @Volatile var pausedForVoice = false
        private set
    @Volatile var lastHeard = ""
        private set
    @Volatile var statusText = "Standby"
        private set

    var onWakeTriggered: ((String) -> Unit)? = null
    var onStatusChanged: ((String) -> Unit)? = null

    fun isEnabled(): Boolean = try { Store.b("wake_word_on", false) } catch (_: Throwable) { false }
    fun preferOffline(): Boolean = try { Store.b("offline_whisper_on", true) } catch (_: Throwable) { true }
    fun wakePhrase(): String = try { Store.s("wake_phrase", "Hey AIRA").ifBlank { "Hey AIRA" } } catch (_: Throwable) { "Hey AIRA" }

    fun setEnabled(ctx: Context, enabled: Boolean) {
        Store.put("wake_word_on", enabled)
        if (enabled) startLoop(ctx) else stopLoop()
    }

    fun isAvailable(ctx: Context): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(ctx)
    } catch (_: Throwable) { false }

    private fun hasMicPerm(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private val restartRunnable = Runnable {
        appContext?.let { if (running && !pausedForVoice && !Brain.active) listenInternal(it) }
    }

    @Volatile private var appContext: Context? = null

    fun onActivityResume(ctx: Context) {
        appContext = ctx.applicationContext
        if (isEnabled() && !Brain.active && !pausedForVoice) {
            startLoop(ctx)
        }
    }

    fun onActivityPause() {
        main.removeCallbacks(restartRunnable)
        destroyRecognizer()
        running = false
        updateStatus("Paused (background)")
    }

    fun pauseForVoice() {
        pausedForVoice = true
        main.post {
            main.removeCallbacks(restartRunnable)
            destroyRecognizer()
            running = false
            updateStatus("Yielded mic to AIRA Live")
        }
    }

    fun resumeIfEnabled(ctx: Context) {
        appContext = ctx.applicationContext
        pausedForVoice = false
        if (isEnabled() && !Brain.active) {
            main.postDelayed({
                if (!pausedForVoice && isEnabled() && !Brain.active) startLoop(ctx)
            }, 700L)
        }
    }

    fun startLoop(ctx: Context): String {
        val app = ctx.applicationContext
        appContext = app
        if (!hasMicPerm(app)) {
            updateStatus("Mic permission needed")
            return "Mic permission allow karo"
        }
        if (!isAvailable(app)) {
            updateStatus("On-device SpeechRecognizer unavailable")
            return "Device par offline speech service available nahi hai"
        }
        if (Brain.active || pausedForVoice) {
            updateStatus("AIRA Live is active")
            return "Live voice chal rahi hai"
        }
        running = true
        main.post { listenInternal(app) }
        return "Wake word sun raha hai (${wakePhrase()})"
    }

    fun stopLoop() {
        running = false
        main.post {
            main.removeCallbacks(restartRunnable)
            destroyRecognizer()
            updateStatus("Stopped")
        }
    }

    private fun updateStatus(s: String) {
        statusText = s
        onStatusChanged?.invoke(s)
    }

    private fun destroyRecognizer() {
        try { recognizer?.cancel() } catch (_: Throwable) { }
        try { recognizer?.destroy() } catch (_: Throwable) { }
        recognizer = null
    }

    private fun buildIntent(ctx: Context): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        if (preferOffline()) {
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
    }

    private fun listenInternal(ctx: Context) {
        if (!running || pausedForVoice || Brain.active) return
        destroyRecognizer()
        val sr = try { SpeechRecognizer.createSpeechRecognizer(ctx) } catch (_: Throwable) { null }
        if (sr == null) {
            updateStatus("SpeechRecognizer init failed")
            running = false
            return
        }
        recognizer = sr
        val phrase = wakePhrase()
        updateStatus("Listening for \"$phrase\"…")

        fun checkMatch(bundle: Bundle?): Boolean {
            val texts = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val joined = texts.firstOrNull().orEmpty()
            if (joined.isNotBlank()) lastHeard = joined
            val matched = texts.firstOrNull { WakeWordPolicy.matchesWakePhrase(it, phrase) }
            if (matched != null) {
                val cmd = WakeWordPolicy.extractTrailingCommand(matched, phrase)
                updateStatus("Wake detected: $matched")
                pauseForVoice()
                onWakeTriggered?.invoke(cmd)
                return true
            }
            return false
        }

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                checkMatch(partialResults)
            }

            override fun onResults(results: Bundle?) {
                if (!checkMatch(results)) scheduleRestart(300L)
            }

            override fun onError(error: Int) {
                val delay = when (error) {
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1100L
                    SpeechRecognizer.ERROR_AUDIO -> 1500L
                    else -> 450L
                }
                scheduleRestart(delay)
            }
        })

        try {
            sr.startListening(buildIntent(ctx))
        } catch (_: Throwable) {
            scheduleRestart(1000L)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!running || pausedForVoice || Brain.active) return
        main.removeCallbacks(restartRunnable)
        main.postDelayed(restartRunnable, delayMs)
    }

    /** One-shot offline/speech dictation for Playground or Chat. */
    fun listenOnceOffline(ctx: Context, onResult: (String) -> Unit, onError: (String) -> Unit) {
        val app = ctx.applicationContext
        if (!hasMicPerm(app)) { onError("Mic permission allow karo"); return }
        if (!isAvailable(app)) { onError("Speech service available nahi hai"); return }
        val wasWake = running
        if (wasWake) pauseForVoice()
        main.post {
            try { oneShotRecognizer?.destroy() } catch (_: Throwable) { }
            val sr = try { SpeechRecognizer.createSpeechRecognizer(app) } catch (_: Throwable) { null }
            if (sr == null) { onError("SpeechRecognizer start nahi hua"); return@post }
            oneShotRecognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onResults(results: Bundle?) {
                    val txt = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    try { sr.destroy() } catch (_: Throwable) { }
                    oneShotRecognizer = null
                    if (wasWake) resumeIfEnabled(app)
                    if (txt.isBlank()) onError("Koi awaaz samajh nahi aayi") else onResult(txt)
                }
                override fun onError(error: Int) {
                    try { sr.destroy() } catch (_: Throwable) { }
                    oneShotRecognizer = null
                    if (wasWake) resumeIfEnabled(app)
                    onError("Speech error ($error)")
                }
            })
            try { sr.startListening(buildIntent(app)) } catch (e: Throwable) { onError(e.message ?: "error") }
        }
    }
}
