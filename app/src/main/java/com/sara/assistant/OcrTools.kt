package com.sara.assistant

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream

/** Clipboard smart actions (read/summarize/translate) aur Gemini Vision OCR Scanner (gallery/camera image se text). */
object OcrTools {
    fun readClipboard(ctx: Context): String {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        return try {
            val clip = cm.primaryClip ?: return ""
            if (clip.itemCount == 0) return ""
            clip.getItemAt(0).coerceToText(ctx)?.toString().orEmpty().trim()
        } catch (_: Throwable) { "" }
    }

    fun writeClipboard(ctx: Context, text: String, label: String = "ULTRON"): Boolean {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        return try {
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            true
        } catch (_: Throwable) { false }
    }

    /** Clipboard ka text OCR/Summary/Translation mode mein process karta hai (worker thread). */
    fun processClipboard(ctx: Context, mode: String): String {
        val text = readClipboard(ctx)
        if (text.isBlank()) return "Clipboard khali hai. Pehle kuch text copy karo."
        val prompt = when (mode) {
            "summary" -> "Summarize this text clearly in concise Urdu bullet points:\n\n$text"
            "en" -> "Translate this text accurately into natural English. Output only the translation:\n\n$text"
            "ur" -> "Translate this text accurately into natural Urdu. Output only the translation:\n\n$text"
            else -> return text
        }
        return Llm.ask("You are a concise, accurate text assistant.", listOf("user" to prompt), maxTokens = 900)
            ?: "ERR: Process nahi hua (${Llm.lastError.ifBlank { "API key check karo" }})"
    }

    fun decodeUri(ctx: Context, uri: Uri, maxDim: Int = 1280): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null
            var sample = 1
            while (maxOf(w / sample, h / sample) > maxDim) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: Throwable) { null }
    }

    /** Image bitmap se text nikaalna / summarize / translate karna (worker thread). */
    fun scanBitmap(bmp: Bitmap, mode: String): String {
        val os = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, os)
        val bytes = os.toByteArray()
        val task = when (mode) {
            "summary" -> "Read all visible text (Urdu, English, or Arabic) in this image and summarize the key points clearly in Urdu."
            "ur" -> "Extract all visible text in this image and translate it cleanly into natural Urdu."
            "en" -> "Extract all visible text in this image and translate it cleanly into natural English."
            else -> "Extract ALL visible text from this image accurately, preserving Urdu, English, Arabic, numbers, and line breaks. Output only the extracted text."
        }
        val res = Llm.ask(
            "You are a high-accuracy OCR and document vision assistant. Never invent text that is not visible.",
            listOf("user" to task),
            maxTokens = 1400,
            image = bytes
        )
        return res ?: "ERR: Scan nahi hua (${Llm.lastError.ifBlank { "API key check karo" }})"
    }
}
