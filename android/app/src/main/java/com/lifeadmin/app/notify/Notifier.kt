package com.lifeadmin.app.notify

import com.lifeadmin.app.i18n.tr

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.lifeadmin.app.MainActivity
import com.lifeadmin.app.R

object Notifier {
    const val CH_EXPIRY = "expiry"
    const val CH_ECO = "eco_shoes"
    const val CH_EVENT = "event"
    const val CH_MESSAGE = "message"
    const val CH_STOCK = "low_stock"
    const val CH_SHARE = "shared_items"

    /** 點通知後要開啟的頁面（MainActivity 讀取） */
    const val EXTRA_ROUTE = "route"
    const val EXTRA_ROUTE_TOKEN = "route_token"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        listOf(
            NotificationChannel(CH_EXPIRY, tr("到期提醒"), NotificationManager.IMPORTANCE_HIGH).apply { description = tr("食物、藥品等到期前 1 個月、1 週、1 天提醒") },
            NotificationChannel(CH_ECO, tr("環保鞋底提醒"), NotificationManager.IMPORTANCE_DEFAULT).apply { description = tr("環保鞋底的鞋子太久沒穿時提醒（約每月一次）") },
            NotificationChannel(CH_EVENT, tr("行事曆提醒"), NotificationManager.IMPORTANCE_HIGH).apply { description = tr("行程與工作提醒") },
            NotificationChannel(CH_MESSAGE, tr("訊息"), NotificationManager.IMPORTANCE_HIGH).apply { description = tr("好友與群組的新訊息") },
            NotificationChannel(CH_STOCK, tr("補貨提醒"), NotificationManager.IMPORTANCE_DEFAULT).apply { description = tr("數量低於設定值時提醒補貨") },
            NotificationChannel(CH_SHARE, tr("共享物品"), NotificationManager.IMPORTANCE_DEFAULT).apply { description = tr("群組成員使用或補充你共享的物品") }
        ).forEach { nm.createNotificationChannel(it) }
    }

    fun canNotify(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun show(context: Context, channel: String, id: Int, title: String, text: String, route: String? = null) {
        if (!canNotify(context)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            route?.let {
                putExtra(EXTRA_ROUTE, it)
                putExtra(EXTRA_ROUTE_TOKEN, (context.applicationContext as com.lifeadmin.app.App).device.routeToken)
            }
        }
        val pi = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (_: SecurityException) {
        }
    }
}
