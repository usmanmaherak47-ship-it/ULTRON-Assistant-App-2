package com.sara.assistant

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Task chalne ke dauran app ko zinda rakhta hai (foreground service) aur screen jagaye rakhta hai. */
class TaskService : Service() {
    private var wl: PowerManager.WakeLock? = null

    companion object {
        @Volatile private var inst: TaskService? = null
        fun update(title: String, text: String) {
            val s = inst ?: return
            try {
                s.getSystemService(NotificationManager::class.java).notify(2, s.build(title, text))
            } catch (e: Exception) { }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    private fun build(title: String, text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 3, Intent(this, TaskService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val action = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_pause),
            "Roko",
            stop
        ).build()
        return Notification.Builder(this, "sara_taskrun").setContentTitle("ULTRON task: $title")
            .setContentText(text.take(100)).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pi).setOngoing(true)
            .addAction(action).build()
    }

    @Suppress("DEPRECATION")
    override fun onCreate() {
        super.onCreate()
        inst = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("sara_taskrun", "ULTRON task chal raha hai", NotificationManager.IMPORTANCE_LOW))
        val n = build(Tasks.current?.goal?.take(60) ?: Coder.current?.name?.ifBlank { null } ?: "chal raha hai", "Shuru ho raha hai...")
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(2, n)
        } catch (e: Throwable) {
            Brain.logd("TaskService startForeground failed: ${e.message}")
            stopSelf()
            return
        }
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wl = pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "sara:task").apply {
                setReferenceCounted(false)
                acquire(45 * 60 * 1000L)
            }
        } catch (e: Exception) { }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "stop") { Tasks.stop(); stopSelf() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        inst = null
        try { wl?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        super.onDestroy()
    }
}
