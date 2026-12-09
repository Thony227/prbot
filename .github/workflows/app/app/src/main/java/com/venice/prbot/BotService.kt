package com.venice.prbot

import android.app.*
import android.content.Intent
import android.os.IBinder

class BotService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, s: Int): Int {
        val n = Notification.Builder(this, "bot")
            .setContentTitle("PR Bot")
            .setContentText("Le bot tourne")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(
                NotificationChannel("bot", "Bot", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, n)
        return START_STICKY
    }
}
