package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UpdaterTest {
    private val validSha = "a6ab921375ad861a56986dae391982548c584976776a6b26ad8616e810c3a45b"
    private val sampleUrl =
        "https://github.com/usmanmaherak47-ship-it/ULTRON-Assistant-App-2/releases/download/v1.0.14.1-beta/ULTRON-1.0.14.1-beta.apk"

    private fun manifestJson(
        packageId: String = "com.sara.assistant",
        channel: String = "beta",
        versionName: String = "1.0.14.1",
        versionCode: Long = 27L,
        apkUrl: String = sampleUrl,
        sha256: String = validSha,
        minSdk: Int = 26,
        prerelease: Boolean = true
    ): String = JSONObject()
        .put("schemaVersion", 1)
        .put("packageId", packageId)
        .put("channel", channel)
        .put("versionName", versionName)
        .put("versionCode", versionCode)
        .put("apkName", "ULTRON-1.0.14.1-beta.apk")
        .put("apkUrl", apkUrl)
        .put("sha256", sha256)
        .put("sizeBytes", 6000000L)
        .put("commitSha", "abb490ed1234567890abcdef1234567890abcdef")
        .put("releaseNotes", "Added OTA manifest verification")
        .put("publishedAt", "2026-12-25T12:00:00Z")
        .put("prerelease", prerelease)
        .put("minSdk", minSdk)
        .put("signerSha256", validSha)
        .put("releaseLabel", "Version 2")
        .toString()

    @Test
    fun versionComparisonHandlesMultiPartAndSuffixes() {
        assertTrue(UpdateManifestHelper.isNewerVersionName("1.0.14.1", "1.0.14"))
        assertTrue(UpdateManifestHelper.isNewerVersionName("1.0.14.10", "1.0.14.9"))
        assertTrue(UpdateManifestHelper.isNewerVersionName("v1.0.14.2-beta", "1.0.14.1"))
        assertFalse(UpdateManifestHelper.isNewerVersionName("1.0.13", "1.0.14"))
        assertFalse(UpdateManifestHelper.isNewerVersionName("1.0.14-beta", "1.0.14"))
        assertTrue(Updater.newer("1.1.0", "1.0.99"))
    }

    @Test
    fun repoValidationMatchesOwnerSlashName() {
        assertTrue(Updater.validRepo("usmanmaherak47-ship-it/ULTRON-Assistant-App-2"))
        assertFalse(Updater.validRepo(""))
        assertFalse(Updater.validRepo("https://github.com/a/b"))
        assertFalse(Updater.validRepo("a/b/c"))
        assertFalse(Updater.validRepo("../evil"))
    }

    @Test
    fun allowedDownloadUrlRestrictsToHttpsGitHubHosts() {
        assertTrue(UpdateManifestHelper.isAllowedDownloadUrl(sampleUrl))
        assertTrue(UpdateManifestHelper.isAllowedDownloadUrl("https://api.github.com/repos/a/b/releases"))
        assertTrue(UpdateManifestHelper.isAllowedDownloadUrl("https://objects.githubusercontent.com/abc"))
        assertTrue(UpdateManifestHelper.isAllowedDownloadUrl("https://release-assets.githubusercontent.com/xyz"))
        assertFalse(UpdateManifestHelper.isAllowedDownloadUrl("http://github.com/a/b/c.apk"))
        assertFalse(UpdateManifestHelper.isAllowedDownloadUrl("https://evil.example.com/ULTRON.apk"))
        assertFalse(UpdateManifestHelper.isAllowedDownloadUrl("https://github.com@evil.example.com/ULTRON.apk"))
        assertFalse(UpdateManifestHelper.isAllowedDownloadUrl("javascript:alert(1)"))
    }

    @Test
    fun parseAcceptsValidManifestAndRejectsInvalidOnes() {
        val m = UpdateManifestHelper.parse(manifestJson())
        assertNotNull(m)
        assertEquals("com.sara.assistant", m!!.packageId)
        assertEquals(UpdateChannel.BETA, m.channel)
        assertEquals(27L, m.versionCode)
        assertEquals(validSha, m.sha256)
        assertEquals("Version 2", m.releaseLabel)
        assertEquals("Version 2", m.releaseLabel)

        assertNull(UpdateManifestHelper.parse(manifestJson(sha256 = "not-a-sha")))
        assertNull(UpdateManifestHelper.parse(manifestJson(apkUrl = "https://evil.com/a.apk")))
        assertNull(UpdateManifestHelper.parse(manifestJson(versionCode = 0L)))
        assertNull(UpdateManifestHelper.parse(manifestJson(packageId = "")))
    }

    @Test
    fun sha256VerificationWorksForFileAndHex() {
        assertTrue(UpdateManifestHelper.verifySha256Hex(validSha.uppercase(), validSha))
        assertFalse(UpdateManifestHelper.verifySha256Hex("0".repeat(64), validSha))
        val tmp = File.createTempFile("ultron_sha_test", ".bin")
        try {
            tmp.writeText("ultron-ota-test", Charsets.UTF_8)
            val digest = UpdateManifestHelper.computeSha256(tmp)
            assertEquals(64, digest.length)
            assertTrue(UpdateManifestHelper.verifySha256Hex(digest, digest.uppercase()))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun compatibilityChecksPackageVersionCodeAndMinSdk() {
        val m = UpdateManifestHelper.parse(manifestJson(versionName = "1.0.14.2", versionCode = 28L))!!
        assertEquals(
            CompatibilityResult.Compatible,
            UpdateManifestHelper.evaluateCompatibility(m, "com.sara.assistant", "1.0.14", 26L, 34)
        )
        assertEquals(
            CompatibilityResult.UpToDate,
            UpdateManifestHelper.evaluateCompatibility(m, "com.sara.assistant", "1.0.14.2", 28L, 34)
        )
        assertEquals(
            CompatibilityResult.UpToDate,
            UpdateManifestHelper.evaluateCompatibility(m, "com.sara.assistant", "1.0.14.5", 30L, 34)
        )
        assertTrue(
            UpdateManifestHelper.evaluateCompatibility(m, "com.other.app", "1.0.14", 26L, 34)
                is CompatibilityResult.Incompatible
        )
        assertTrue(
            UpdateManifestHelper.evaluateCompatibility(m, "com.sara.assistant", "1.0.14", 26L, 24)
                is CompatibilityResult.Incompatible
        )
        // Same versionCode with higher versionName must be rejected to guarantee monotonic versionCode.
        assertTrue(
            UpdateManifestHelper.evaluateCompatibility(m, "com.sara.assistant", "1.0.14", 28L, 34)
                is CompatibilityResult.Incompatible
        )
    }

    @Test
    fun channelSelectionRespectsStableVsBeta() {
        fun rel(tag: String, pre: Boolean, draft: Boolean = false) = JSONObject()
            .put("tag_name", tag)
            .put("prerelease", pre)
            .put("draft", draft)
            .put("assets", JSONArray().put(JSONObject().put("name", "ULTRON.apk").put("browser_download_url", sampleUrl)))

        val arr = JSONArray()
            .put(rel("v1.0.13", false))
            .put(rel("v1.0.14.2-beta", true))
            .put(rel("v1.0.15.0-beta", true, draft = true))

        assertEquals("v1.0.13", UpdateManifestHelper.selectRelease(arr, UpdateChannel.STABLE)?.optString("tag_name"))
        assertEquals("v1.0.14.2-beta", UpdateManifestHelper.selectRelease(arr, UpdateChannel.BETA)?.optString("tag_name"))
    }
}
