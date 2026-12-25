package com.sara.assistant

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent

/** Quick System Controls: volume, media, DND, Wi-Fi/BT settings panels, aur asli battery/network status. */
object SysControls {
    private fun audio(ctx: Context): AudioManager? =
        ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    fun volumePercent(ctx: Context, stream: Int = AudioManager.STREAM_MUSIC): Int {
        val am = audio(ctx) ?: return 0
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        return (am.getStreamVolume(stream) * 100 / max).coerceIn(0, 100)
    }

    fun setVolume(ctx: Context, percent: Int, streamName: String = "media"): String {
        val am = audio(ctx) ?: return "AudioManager available nahi"
        val stream = when (streamName.lowercase()) {
            "ring", "ringer" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notif", "notification" -> AudioManager.STREAM_NOTIFICATION
            else -> AudioManager.STREAM_MUSIC
        }
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        val p = percent.coerceIn(0, 100)
        val target = (max * p / 100f).toInt().coerceIn(0, max)
        return try {
            am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
            "${streamName.replaceFirstChar { it.uppercase() }} volume $p% kar diya"
        } catch (e: Throwable) {
            "Volume change nahi hua: ${e.message ?: "DND permission check karo"}"
        }
    }

    fun stepVolume(ctx: Context, up: Boolean, streamName: String = "media"): String {
        val am = audio(ctx) ?: return "AudioManager available nahi"
        val stream = when (streamName.lowercase()) {
            "ring", "ringer" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            else -> AudioManager.STREAM_MUSIC
        }
        val dir = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        return try {
            am.adjustStreamVolume(stream, dir, AudioManager.FLAG_SHOW_UI)
            "${streamName.replaceFirstChar { it.uppercase() }} volume ab ${volumePercent(ctx, stream)}%"
        } catch (e: Throwable) {
            "Volume badal nahi saka: ${e.message}"
        }
    }

    fun mediaAction(ctx: Context, action: String): String {
        val am = audio(ctx) ?: return "AudioManager available nahi"
        val code = when (action.lowercase()) {
            "play", "pause", "toggle", "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "prev", "previous", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return "Supported actions: play_pause, next, previous, stop"
        }
        return try {
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
            "Media command bhej di: $action"
        } catch (e: Throwable) {
            "Media control fail: ${e.message}"
        }
    }

    fun dndEnabled(ctx: Context): Boolean {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
    }

    fun toggleDnd(ctx: Context, on: Boolean): String {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return "NotificationManager nahi mila"
        if (!nm.isNotificationPolicyAccessGranted) {
            openPanel(ctx, "dnd")
            return "DND toggle ke liye Notification Policy access ON karo (settings khol di hai)."
        }
        return try {
            nm.setInterruptionFilter(
                if (on) NotificationManager.INTERRUPTION_FILTER_NONE
                else NotificationManager.INTERRUPTION_FILTER_ALL
            )
            if (on) "Do Not Disturb ON kar diya" else "Do Not Disturb OFF kar diya"
        } catch (e: Throwable) {
            "DND change nahi hua: ${e.message}"
        }
    }

    fun openPanel(ctx: Context, target: String): String {
        val action = when (target.lowercase()) {
            "wifi", "wi-fi" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
            "internet", "data" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIRELESS_SETTINGS
            "bluetooth", "bt" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "volume", "sound" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS
            "dnd" -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
            "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            else -> Settings.ACTION_SETTINGS
        }
        return try {
            ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "$target panel khol diya"
        } catch (_: Throwable) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Settings khol di"
            } catch (e: Throwable) {
                "Settings nahi khul saki: ${e.message}"
            }
        }
    }

    fun batteryInfo(ctx: Context): String {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = if (level >= 0) level * 100 / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return if (pct >= 0) "$pct%${if (charging) " (charging)" else ""}" else "Unknown"
    }

    fun networkStatus(ctx: Context): String {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "Unknown"
        val net = cm.activeNetwork ?: return "Offline"
        val caps = cm.getNetworkCapabilities(net) ?: return "Offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi Connected"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }
    }

    fun quickSummary(ctx: Context): String {
        val media = volumePercent(ctx, AudioManager.STREAM_MUSIC)
        val ring = volumePercent(ctx, AudioManager.STREAM_RING)
        val dnd = if (dndEnabled(ctx)) "ON" else "OFF"
        return "Battery: ${batteryInfo(ctx)}\nNetwork: ${networkStatus(ctx)}\nMedia Vol: $media% | Ring: $ring%\nDND: $dnd"
    }
}
