package com.sara.assistant

/** Voice unlock intentionally disabled: ULTRON never stores or types device credentials. */
object PinVault {
    fun save(secret: String): Boolean = false
    fun has(): Boolean = false
    fun clear() = Unit
    fun unlock(ctx: android.content.Context): String =
        "Android lock screen ko manually fingerprint, face unlock ya passcode se kholein. ULTRON PIN/password type nahi karta."
}
