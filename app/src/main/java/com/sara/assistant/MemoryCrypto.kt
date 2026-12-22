package com.sara.assistant

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Export file: "AIRA1" + salt(16) + iv(12) + AES-256-GCM. Passphrase kahin save nahi hota. */
object MemoryCrypto {
    private val magic = "AIRA1".toByteArray()
    const val MIN_PASS = 8

    private fun cipher(mode: Int, pass: String, salt: ByteArray, iv: ByteArray): Cipher {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pass.toCharArray(), salt, 120_000, 256)).encoded
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }
    }

    fun encrypt(text: String, pass: String): ByteArray {
        require(pass.length >= MIN_PASS) { "passphrase kam az kam $MIN_PASS characters" }
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        return magic + salt + iv + cipher(Cipher.ENCRYPT_MODE, pass, salt, iv).doFinal(text.toByteArray(Charsets.UTF_8))
    }

    /** Ghalat passphrase ya badli hui file par exception. */
    fun decrypt(data: ByteArray, pass: String): String {
        require(data.size > 33 && data.copyOfRange(0, 5).contentEquals(magic)) { "ye AIRA export file nahi" }
        val c = cipher(Cipher.DECRYPT_MODE, pass, data.copyOfRange(5, 21), data.copyOfRange(21, 33))
        return String(c.doFinal(data, 33, data.size - 33), Charsets.UTF_8)
    }
}
