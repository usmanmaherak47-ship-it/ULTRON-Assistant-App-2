package com.sara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

enum class UpdateChannel(val id: String, val label: String) {
    STABLE("stable", "Stable (Production)"),
    BETA("beta", "Beta (Prerelease)");

    companion object {
        fun fromId(raw: String?): UpdateChannel =
            if (raw.equals("stable", ignoreCase = true)) STABLE else BETA
    }
}

data class UpdateManifest(
    val schemaVersion: Int,
    val packageId: String,
    val channel: UpdateChannel,
    val versionName: String,
    val versionCode: Long,
    val apkName: String,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val commitSha: String,
    val releaseNotes: String,
    val publishedAt: String,
    val prerelease: Boolean,
    val minSdk: Int,
    val signerSha256: String,
    val htmlUrl: String = "",
    val hasManifest: Boolean = true,
    val releaseLabel: String = ""
)

sealed class CompatibilityResult {
    data object Compatible : CompatibilityResult()
    data object UpToDate : CompatibilityResult()
    data class Incompatible(val reason: String) : CompatibilityResult()
}

object UpdateManifestHelper {
    private val ALLOWED_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")

    fun normalizeSha256(raw: String?): String =
        raw.orEmpty().trim().replace(":", "").lowercase(Locale.US)

    fun isValidSha256(raw: String?): Boolean =
        SHA256_REGEX.matches(normalizeSha256(raw))

    /** Strictly allow HTTPS URLs on GitHub release hosts without userinfo or non-standard ports. */
    fun isAllowedDownloadUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        return try {
            val uri = URI(rawUrl.trim())
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
            val host = uri.host?.lowercase(Locale.US) ?: return false
            scheme == "https" &&
                host in ALLOWED_HOSTS &&
                uri.userInfo == null &&
                (uri.port == -1 || uri.port == 443)
        } catch (_: Throwable) {
            false
        }
    }

    /** Compares dotted/hyphenated version strings ("1.0.14.2" > "1.0.14.1", "1.0.14-beta" == "1.0.14"). */
    fun isNewerVersionName(candidate: String, current: String): Boolean {
        fun parts(s: String): List<Int> {
            val cleaned = s.trim().removePrefix("v").substringBefore("-").substringBefore("+")
            return cleaned.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        }
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun parse(jsonText: String, fallbackHtmlUrl: String = ""): UpdateManifest? {
        return try {
            val j = JSONObject(jsonText)
            val packageId = j.optString("packageId").trim()
            val versionName = j.optString("versionName").trim().removePrefix("v")
            val versionCode = j.optLong("versionCode", 0L)
            val apkUrl = j.optString("apkUrl").trim()
            val sha256 = normalizeSha256(j.optString("sha256"))
            if (packageId.isBlank() || versionName.isBlank() || versionCode <= 0L) return null
            if (!isAllowedDownloadUrl(apkUrl)) return null
            if (!isValidSha256(sha256)) return null
            val channel = UpdateChannel.fromId(j.optString("channel", if (j.optBoolean("prerelease", false)) "beta" else "stable"))
            UpdateManifest(
                schemaVersion = j.optInt("schemaVersion", 1),
                packageId = packageId,
                channel = channel,
                versionName = versionName,
                versionCode = versionCode,
                apkName = j.optString("apkName").trim().ifBlank { "ULTRON.apk" },
                apkUrl = apkUrl,
                sha256 = sha256,
                sizeBytes = j.optLong("sizeBytes", 0L).coerceAtLeast(0L),
                commitSha = j.optString("commitSha").trim(),
                releaseNotes = j.optString("releaseNotes").trim(),
                publishedAt = j.optString("publishedAt").trim(),
                prerelease = j.optBoolean("prerelease", channel == UpdateChannel.BETA),
                minSdk = j.optInt("minSdk", 26).coerceAtLeast(1),
                signerSha256 = normalizeSha256(j.optString("signerSha256")),
                htmlUrl = j.optString("htmlUrl").trim().ifBlank { fallbackHtmlUrl },
                hasManifest = true,
                releaseLabel = j.optString("releaseLabel").trim()
            )
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Picks the best release JSON object from GitHub `/releases` array for the requested channel.
     * - STABLE: strictly ignores prereleases and drafts.
     * - BETA: considers both prereleases and stable releases (non-draft), preferring the highest tag/version.
     */
    fun selectRelease(releases: JSONArray, channel: UpdateChannel): JSONObject? {
        var best: JSONObject? = null
        var bestTag = ""
        for (i in 0 until releases.length()) {
            val r = releases.optJSONObject(i) ?: continue
            if (r.optBoolean("draft", false)) continue
            val isPre = r.optBoolean("prerelease", false)
            if (channel == UpdateChannel.STABLE && isPre) continue
            val assets = r.optJSONArray("assets") ?: continue
            var hasApk = false
            for (j in 0 until assets.length()) {
                val n = assets.optJSONObject(j)?.optString("name").orEmpty()
                if (n.endsWith(".apk", ignoreCase = true)) {
                    hasApk = true
                    break
                }
            }
            if (!hasApk) continue
            val tag = r.optString("tag_name").trim()
            if (best == null || isNewerVersionName(tag, bestTag)) {
                best = r
                bestTag = tag
            }
        }
        return best
    }

    fun findAssetUrl(release: JSONObject, predicate: (String) -> Boolean): Pair<String, Long>? {
        val assets = release.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name").trim()
            if (predicate(name)) {
                val url = a.optString("browser_download_url").trim()
                if (isAllowedDownloadUrl(url)) return url to a.optLong("size", 0L).coerceAtLeast(0L)
            }
        }
        return null
    }

    /** Builds a legacy fallback manifest for older GitHub Releases that predate update.json. */
    fun fromLegacyRelease(release: JSONObject, expectedPackageId: String): UpdateManifest? {
        val apk = findAssetUrl(release) { it.endsWith(".apk", ignoreCase = true) } ?: return null
        val rawTag = release.optString("tag_name").trim()
        val versionName = rawTag.removePrefix("v").substringBefore("-beta").substringBefore("-rc").trim()
        if (versionName.isBlank()) return null
        val isPre = release.optBoolean("prerelease", false)
        return UpdateManifest(
            schemaVersion = 0,
            packageId = expectedPackageId,
            channel = if (isPre) UpdateChannel.BETA else UpdateChannel.STABLE,
            versionName = versionName,
            versionCode = 0L,
            apkName = "ULTRON.apk",
            apkUrl = apk.first,
            sha256 = "",
            sizeBytes = apk.second,
            commitSha = release.optString("target_commitish").trim(),
            releaseNotes = release.optString("body").trim(),
            publishedAt = release.optString("published_at").trim(),
            prerelease = isPre,
            minSdk = 26,
            signerSha256 = "",
            htmlUrl = release.optString("html_url").trim(),
            hasManifest = false
        )
    }

    fun evaluateCompatibility(
        manifest: UpdateManifest,
        installedPackageId: String,
        installedVersionName: String,
        installedVersionCode: Long,
        deviceSdk: Int
    ): CompatibilityResult {
        if (manifest.packageId != installedPackageId) {
            return CompatibilityResult.Incompatible(
                "Package ID mismatch: update '${manifest.packageId}' hai jabke installed app '$installedPackageId' hai."
            )
        }
        if (deviceSdk < manifest.minSdk) {
            return CompatibilityResult.Incompatible(
                "Ye update Android API ${manifest.minSdk}+ maangti hai (is phone par API $deviceSdk hai)."
            )
        }
        if (manifest.hasManifest) {
            if (manifest.versionCode > installedVersionCode) return CompatibilityResult.Compatible
            if (manifest.versionCode == installedVersionCode && !isNewerVersionName(manifest.versionName, installedVersionName)) {
                return CompatibilityResult.UpToDate
            }
            if (manifest.versionCode < installedVersionCode) {
                return CompatibilityResult.UpToDate
            }
            // Reject same versionCode even if versionName bumped so Android won't reject or lose ordering.
            return CompatibilityResult.Incompatible(
                "Version code (${manifest.versionCode}) installed build ($installedVersionCode) se bara hona chahiye."
            )
        }
        return if (isNewerVersionName(manifest.versionName, installedVersionName)) {
            CompatibilityResult.Compatible
        } else {
            CompatibilityResult.UpToDate
        }
    }

    fun verifySha256Hex(actualHex: String, expectedHex: String): Boolean {
        val a = normalizeSha256(actualHex)
        val e = normalizeSha256(expectedHex)
        return isValidSha256(a) && isValidSha256(e) && a == e
    }

    fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
