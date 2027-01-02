package com.sara.assistant

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.View
import android.view.WindowManager

/** Foreground service: app background mein ho tab bhi voice session, reconnect aur tools chalte rahen. */
class SaraService : Service() {
    private var wl: PowerManager.WakeLock? = null
    private var glow: View? = null

    /** Edge Glow: doosri apps ke upar bhi kinaron par roshni (overlay permission ho to). */
    private fun showGlow() {
        try {
            if (!Store.b("edgeglow", true) || !Settings.canDrawOverlays(this)) return
            val v = EdgeGlowView(this)
            val lp = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT)
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(v, lp)
            glow = v
        } catch (e: Exception) { }
    }

    private fun hideGlow() {
        try { glow?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } } catch (e: Exception) { }
        glow = null
    }

    companion object { @Volatile var glowActive = false }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("sara", "ULTRON", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, SaraService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val action = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_pause),
            "Band karo",
            stop
        ).build()
        val n = Notification.Builder(this, "sara").setContentTitle("ULTRON background mein active hai")
            .setContentText("Tap karke app kholo").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pi).addAction(action).build()
        val hasMic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        try {
            if (Build.VERSION.SDK_INT >= 30 && hasMic) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(1, n)
            }
        } catch (e: Throwable) {
            Brain.logd("SaraService startForeground failed: ${e.message}")
            stopSelf()
            return
        }
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sara:live").apply {
                setReferenceCounted(false)
                acquire(4 * 60 * 60 * 1000L)
            }
        } catch (e: Exception) { }
        showGlow()
        glowActive = glow != null
        try { ProactiveBrain.start(this) } catch (_: Throwable) { }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "stop") { Brain.stop(); stopSelf() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        hideGlow()
        glowActive = false
        try { wl?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        super.onDestroy()
    }
}
