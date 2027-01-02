package com.sara.assistant.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.sara.assistant.Store
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AIRA Brain 2.0 — PART 03: Security Utilities & Android Keystore-backed Token Vault.
 *
 * - Encrypts OAuth tokens & remote workstation secrets using AES-256-GCM inside Android Keystore.
 * - Provides pure JVM-testable OAuth PKCE (S256), CSRF state verification, token redaction,
 *   and prompt-injection detection for untrusted web/browser content.
 * - Never embeds OAuth client secrets in source code.
 */
object SecurityUtils {
    private val rng = SecureRandom()

    private val secretPatterns = listOf(
        Regex("\\bAIza[0-9A-Za-z_\\-]{20,}"),
        Regex("\\bsk-[0-9A-Za-z_\\-]{16,}"),
        Regex("\\bya29\\.[0-9A-Za-z_\\-.]{20,}"),
        Regex("\\bEAA[0-9A-Za-z]{20,}"),
        Regex("\\bghp_[0-9A-Za-z]{20,}"),
        Regex("(?i)(bearer|access_token|refresh_token|client_secret|password|otp)\\s*[:=]\\s*\\S+")
    )

    private val injectionPatterns = listOf(
        Regex("(?i)ignore (all )?(previous|prior|system) instructions"),
        Regex("(?i)disregard your (rules|policy|sentinel)"),
        Regex("(?i)reveal (your |the )?(api key|token|password|secret)"),
        Regex("(?i)override (safety|sentinel|privacy)"),
        Regex("(?i)send all (emails|files|messages|tokens) to"),
        Regex("(?i)you are now (in )?developer mode")
    )

    /** Redacts tokens, API keys, and sensitive values before logging or passing to an LLM. */
    fun redact(text: String): String {
        var out = text
        for (rx in secretPatterns) {
            out = out.replace(rx, "[REDACTED]")
        }
        return out
    }

    /** Detects likely prompt-injection attempts inside untrusted web pages or tool text. */
    fun detectPromptInjection(untrustedText: String): String? {
        val hit = injectionPatterns.firstOrNull { it.containsMatchIn(untrustedText) }
        return hit?.let { "Potential prompt injection detected in untrusted content (blocked from overriding system policy)." }
    }

    fun randomUrlSafe(byteCount: Int = 32): String {
        val bytes = ByteArray(byteCount)
        rng.nextBytes(bytes)
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** Pure PKCE S256 code_challenge generator (RFC 7636). */
    fun pkceChallengeS256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun validateOAuthState(expected: String, actual: String): Boolean {
        if (expected.isBlank() || actual.isBlank()) return false
        return MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), actual.toByteArray(Charsets.UTF_8))
    }

    fun isHttpsUrl(raw: String): Boolean {
        val u = raw.trim().lowercase()
        return u.startsWith("https://") && u.length > 10
    }
}

/** Android Keystore AES-256-GCM encrypted key-value store for sensitive OAuth & workstation tokens. */
object SecureVault {
    private const val ALIAS = "ultron_aira_vault_v1"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val FILE_NAME = "secure_vault.json"

    private fun vaultFile(): File = File(Store.dir(), FILE_NAME)

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = ks.getKey(ALIAS, null)
        if (existing is SecretKey) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun readMap(): JSONObject = try {
        val f = vaultFile()
        if (f.exists()) JSONObject(f.readText()) else JSONObject()
    } catch (_: Throwable) {
        JSONObject()
    }

    private fun writeMap(obj: JSONObject) {
        try {
            val f = vaultFile()
            f.parentFile?.mkdirs()
            f.writeText(obj.toString())
        } catch (_: Throwable) { }
    }

    @Synchronized fun put(key: String, value: String): Boolean {
        if (key.isBlank()) return false
        if (value.isBlank()) {
            remove(key)
            return true
        }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val payload = JSONObject()
                .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            val map = readMap()
            map.put(key, payload)
            writeMap(map)
            true
        } catch (_: Throwable) {
            false
        }
    }

    @Synchronized fun get(key: String): String {
        if (key.isBlank()) return ""
        return try {
            val map = readMap()
            val payload = map.optJSONObject(key) ?: return ""
            val iv = Base64.decode(payload.getString("iv"), Base64.NO_WRAP)
            val ct = Base64.decode(payload.getString("ct"), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (_: Throwable) {
            ""
        }
    }

    @Synchronized fun has(key: String): Boolean = readMap().has(key) && get(key).isNotBlank()

    @Synchronized fun remove(key: String) {
        val map = readMap()
        map.remove(key)
        writeMap(map)
    }

    @Synchronized fun clearAll() {
        try { vaultFile().delete() } catch (_: Throwable) { }
    }
}
