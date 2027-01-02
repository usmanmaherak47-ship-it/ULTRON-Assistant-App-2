package com.sara.assistant.brain2

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.sara.assistant.MainActivity
import com.sara.assistant.Privacy
import com.sara.assistant.SaraAccessibilityService
import com.sara.assistant.SysControls
import java.util.Locale

/**
 * AIRA Brain 2.0 — PART 02: Phone Intelligence, App Intelligence, Screen Understanding & Control Adapter.
 *
 * Reuses SaraAccessibilityService, SysControls, and Privacy without adding duplicate services
 * or requesting unrestricted QUERY_ALL_PACKAGES visibility.
 */
data class DeviceSnapshot(
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val sdkInt: Int,
    val totalRamMb: Long,
    val availRamMb: Long,
    val lowMemory: Boolean,
    val totalStorageGb: Double,
    val freeStorageGb: Double,
    val batteryPercent: Int,
    val charging: Boolean,
    val networkStatus: String,
    val accessibilityConnected: Boolean
) {
    fun toSummaryText(): String = buildString {
        appendLine("Device: $manufacturer $model (Android $androidVersion, SDK $sdkInt)")
        appendLine("RAM: ${availRamMb}MB free / ${totalRamMb}MB total${if (lowMemory) " [LOW]" else ""}")
        appendLine("Storage: ${String.format(Locale.US, "%.1f", freeStorageGb)}GB free / ${String.format(Locale.US, "%.1f", totalStorageGb)}GB total")
        appendLine("Battery: ${if (batteryPercent >= 0) "$batteryPercent%" else "Unknown"}${if (charging) " (charging)" else ""}")
        appendLine("Network: $networkStatus | Accessibility: ${if (accessibilityConnected) "ON" else "OFF"}")
    }.trim()
}

data class ScreenElement(
    val index: Int,
    val kind: String,
    val label: String,
    val xPct: Int,
    val yPct: Int
)

data class ScreenState(
    val activePackage: String,
    val protectedApp: Boolean,
    val elements: List<ScreenElement>,
    val isLoading: Boolean,
    val hasError: Boolean,
    val rawSummary: String
) {
    fun editableCount(): Int = elements.count { it.kind == "input" }
    fun buttonCount(): Int = elements.count { it.kind == "btn" || it.kind.startsWith("chk:") }
    fun fingerprint(): String = "$activePackage|${elements.size}|${elements.take(12).joinToString(",") { it.label.take(16) }}"
}

/** Pure JVM-testable screen parser and before/after state verifier. */
object ScreenUnderstanding {
    private val lineRx = Regex("^#(\\d+)\\s*(?:\\[([^]]+)])?\\s*(.*?)\\s*@(\\d+),(\\d+)$")
    private val loadingHints = listOf("loading", "please wait", "buffering", "syncing", "connecting", "load ho raha")
    private val errorHints = listOf("error", "failed", "something went wrong", "no internet", "try again", "nahi mila", "nahi hua")

    fun parse(rawDump: String): ScreenState {
        val text = rawDump.trim()
        if (text.isEmpty()) {
            return ScreenState("", false, emptyList(), false, true, "Screen dump empty")
        }
        val low = text.lowercase()
        val protected = low.contains("protected hai") || low.contains("bank / payment / password")
        var pkg = ""
        val els = ArrayList<ScreenElement>()
        for (line in text.lines()) {
            val l = line.trim()
            if (l.startsWith("app:")) {
                pkg = l.removePrefix("app:").trim()
                continue
            }
            val m = lineRx.matchEntire(l)
            if (m != null) {
                els.add(
                    ScreenElement(
                        index = m.groupValues[1].toIntOrNull() ?: els.size + 1,
                        kind = m.groupValues[2].trim(),
                        label = m.groupValues[3].trim(),
                        xPct = m.groupValues[4].toIntOrNull() ?: 50,
                        yPct = m.groupValues[5].toIntOrNull() ?: 50
                    )
                )
            }
        }
        val isLoading = loadingHints.any { low.contains(it) } && els.size <= 6
        val hasError = errorHints.any { low.contains(it) }
        val summary = buildString {
            append("App: ${pkg.ifBlank { "unknown" }} | Elements: ${els.size}")
            if (protected) append(" | PROTECTED")
            if (isLoading) append(" | LOADING")
            if (hasError) append(" | ERROR_DETECTED")
            val inputs = els.count { it.kind == "input" }
            val btns = els.count { it.kind == "btn" || it.kind.startsWith("chk:") }
            append(" | Buttons: $btns, Inputs: $inputs")
        }
        return ScreenState(pkg, protected, els, isLoading, hasError, summary)
    }

    fun findElement(state: ScreenState, query: String): ScreenElement? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        return state.elements.firstOrNull { it.label.equals(q, ignoreCase = true) }
            ?: state.elements.firstOrNull { it.label.lowercase().contains(q) }
    }

    /** Truthfully compares before/after screen states after an interaction. */
    fun verifyChanged(before: ScreenState?, after: ScreenState): Pair<Boolean, String> {
        if (before == null) return true to "Initial screen observed: ${after.rawSummary}"
        if (after.protectedApp) return false to "Protected app detected; ULTRON stopped interacting."
        if (before.activePackage != after.activePackage && after.activePackage.isNotBlank()) {
            return true to "App changed: ${before.activePackage} -> ${after.activePackage}"
        }
        val changed = before.fingerprint() != after.fingerprint()
        return if (changed) {
            true to "Screen state changed (${before.elements.size} -> ${after.elements.size} items)"
        } else {
            false to "No visible screen change detected after action"
        }
    }
}

object PhoneDeviceInspector {
    fun isOnline(ctx: Context): Boolean {
        val status = try { SysControls.networkStatus(ctx) } catch (_: Throwable) { "Unknown" }
        return status != "Offline" && status != "Unknown"
    }

    fun batteryDetails(ctx: Context): Pair<Int, Boolean> = try {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = if (level >= 0) level * 100 / scale else -1
        val st = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
        pct to charging
    } catch (_: Throwable) {
        -1 to false
    }

    fun ramInfo(ctx: Context): Triple<Long, Long, Boolean> = try {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        Triple(mi.totalMem / (1024L * 1024L), mi.availMem / (1024L * 1024L), mi.lowMemory)
    } catch (_: Throwable) {
        Triple(0L, 0L, false)
    }

    fun storageInfo(): Pair<Double, Double> = try {
        val stat = StatFs(Environment.getDataDirectory().path)
        val total = stat.totalBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        val free = stat.availableBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        total to free
    } catch (_: Throwable) {
        0.0 to 0.0
    }

    fun snapshot(ctx: Context): DeviceSnapshot {
        val (totalRam, availRam, lowRam) = ramInfo(ctx)
        val (totalStorage, freeStorage) = storageInfo()
        val (batt, charging) = batteryDetails(ctx)
        return DeviceSnapshot(
            manufacturer = Build.MANUFACTURER ?: "Unknown",
            model = Build.MODEL ?: "Unknown",
            androidVersion = Build.VERSION.RELEASE ?: "?",
            sdkInt = Build.VERSION.SDK_INT,
            totalRamMb = totalRam,
            availRamMb = availRam,
            lowMemory = lowRam,
            totalStorageGb = totalStorage,
            freeStorageGb = freeStorage,
            batteryPercent = batt,
            charging = charging,
            networkStatus = try { SysControls.networkStatus(ctx) } catch (_: Throwable) { "Unknown" },
            accessibilityConnected = SaraAccessibilityService.inst != null
        )
    }
}

object AppIntelligence {
    data class InstalledApp(val label: String, val packageName: String)

    /** Lists launcher-visible apps using existing <queries> declaration (no QUERY_ALL_PACKAGES). */
    fun listLaunchableApps(ctx: Context, limit: Int = 60): List<InstalledApp> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            val matches = if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
            matches.map {
                InstalledApp(
                    label = it.loadLabel(pm).toString().trim(),
                    packageName = it.activityInfo.packageName
                )
            }
                .filter { it.label.isNotBlank() && it.packageName.isNotBlank() }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
                .take(limit)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun searchApps(ctx: Context, query: String): List<InstalledApp> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return listLaunchableApps(ctx, 25)
        return listLaunchableApps(ctx, 200).filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }.take(15)
    }

    fun foregroundPackage(): String = try {
        SaraAccessibilityService.inst?.activePkg().orEmpty()
    } catch (_: Throwable) {
        ""
    }

    fun returnToUltron(ctx: Context): String = try {
        val i = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        ctx.startActivity(i)
        "Returned to ULTRON"
    } catch (e: Throwable) {
        "NAHI hua: could not return to ULTRON (${e.message})"
    }

    fun appStatusText(ctx: Context, appNameOrPkg: String): String {
        val q = appNameOrPkg.trim()
        val hits = if (q.isNotBlank()) searchApps(ctx, q) else emptyList()
        val fg = foregroundPackage()
        return buildString {
            append("Foreground app: ${fg.ifBlank { "unknown (Accessibility OFF?)" }}")
            if (q.isNotBlank()) {
                if (hits.isEmpty()) append("\n'$q': not visible or not installed.")
                else append("\nInstalled match: ${hits.first().label} (${hits.first().packageName})")
            }
        }
    }
}

/** Coordinates live screen inspection and before/after state verification via SaraAccessibilityService. */
object PhoneController {
    @Volatile var lastScreenState: ScreenState? = null
        private set

    fun inspectScreen(): String {
        val svc = SaraAccessibilityService.inst
            ?: return "NAHI hua: Accessibility OFF hai. Settings > Permissions se enable karein."
        if (Privacy.locked()) {
            return "Privacy Lock ON hai; screen inspect block kar diya gaya."
        }
        val raw = svc.readScreen()
        val state = ScreenUnderstanding.parse(raw)
        lastScreenState = state
        return "${state.rawSummary}\n${raw.take(2200)}"
    }

    fun findElement(query: String): String {
        val svc = SaraAccessibilityService.inst
            ?: return "NAHI hua: Accessibility OFF hai."
        if (Privacy.locked()) return "Privacy Lock ON hai."
        val state = ScreenUnderstanding.parse(svc.readScreen())
        lastScreenState = state
        if (state.protectedApp) return "Protected app detected; element search blocked."
        val el = ScreenUnderstanding.findElement(state, query)
            ?: return "NAHI mila: '$query' screen par nahi mila (${state.elements.size} items scanned)."
        return "Found #${el.index} [${el.kind.ifBlank { "text" }}] '${el.label}' at (${el.xPct}%, ${el.yPct}%)"
    }

    fun verifyCurrentAgainstPrevious(): String {
        val svc = SaraAccessibilityService.inst
            ?: return "NAHI hua: Accessibility OFF hai."
        if (Privacy.locked()) return "Privacy Lock ON hai."
        val prev = lastScreenState
        val cur = ScreenUnderstanding.parse(svc.readScreen())
        lastScreenState = cur
        val (changed, msg) = ScreenUnderstanding.verifyChanged(prev, cur)
        return (if (changed) "VERIFIED: " else "UNCHANGED: ") + msg
    }
}
