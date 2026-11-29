package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R

class BotHostingService : Service() {
  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
      stopSelf()
      return START_NOT_STICKY
    }

    val onlineCount = intent?.getIntExtra(EXTRA_ONLINE_COUNT, 1) ?: 1
    val botSummary = intent?.getStringExtra(EXTRA_BOT_SUMMARY) ?: "Python bot runtime active"
    createNotificationChannel()
    val notification = buildNotification(onlineCount, botSummary)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ServiceCompat.startForeground(
        this,
        NOTIFICATION_ID,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
      )
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
    return START_STICKY
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = getSystemService(NotificationManager::class.java)
      val channel =
        NotificationChannel(
            CHANNEL_ID,
            "Python Bot Hosting",
            NotificationManager.IMPORTANCE_LOW,
          )
          .apply {
            description = "Keeps deployed Telegram Python bots online and polling updates."
          }
      manager.createNotificationChannel(channel)
    }
  }

  private fun buildNotification(onlineCount: Int, summary: String): Notification {
    val openIntent =
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    val pendingIntent =
      PendingIntent.getActivity(
        this,
        0,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val title =
      if (onlineCount == 1) "1 Telegram Bot Online" else "$onlineCount Telegram Bots Online"
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(title)
      .setContentText(summary)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(pendingIntent)
      .build()
  }

  companion object {
    private const val CHANNEL_ID = "pybot_hosting_channel"
    private const val NOTIFICATION_ID = 4042
    private const val ACTION_STOP = "com.example.service.STOP_HOSTING"
    private const val EXTRA_ONLINE_COUNT = "online_count"
    private const val EXTRA_BOT_SUMMARY = "bot_summary"

    fun updateServiceState(context: Context, onlineCount: Int, botNames: List<String>) {
      val appCtx = context.applicationContext
      if (onlineCount <= 0) {
        val stopIntent = Intent(appCtx, BotHostingService::class.java).apply { action = ACTION_STOP }
        appCtx.stopService(stopIntent)
        return
      }
      val summary = botNames.take(3).joinToString(", ")
      val startIntent =
        Intent(appCtx, BotHostingService::class.java).apply {
          putExtra(EXTRA_ONLINE_COUNT, onlineCount)
          putExtra(EXTRA_BOT_SUMMARY, summary)
        }
      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          appCtx.startForegroundService(startIntent)
        } else {
          appCtx.startService(startIntent)
        }
      } catch (_: Exception) {
        // Fallback silently if background FGS restriction applies; polling coroutine remains active
      }
    }
  }
}
