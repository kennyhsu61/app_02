package com.lifeadmin.app.notify

import com.lifeadmin.app.i18n.tr

import android.content.Context
import androidx.work.*
import com.lifeadmin.app.App
import com.lifeadmin.app.local.CalendarEvent
import com.lifeadmin.app.local.Item
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * 每天檢查（WorkManager 約每 12 小時執行一次，手機重開機後也會繼續）：
 *  1. 到期提醒：到期前 30 天、7 天、1 天、當天/已過期 各通知一次
 *  2. 環保鞋底：超過 30 天沒穿就提醒，之後每 30 天提醒一次
 *  3. 補貨提醒：數量低於設定值
 */
class ReminderWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val local = app.localOrNull() ?: return Result.success()
        checkExpiry(local.expiring(30))
        local.ecoShoesToWear(30).forEach { shoe ->
            val key = "eco:${shoe.id}"
            val last = local.wasNotified(key)
            if (last == null || System.currentTimeMillis() - last >= TimeUnit.DAYS.toMillis(30)) {
                val days = TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - (shoe.lastUsedAt ?: shoe.createdAt))
                Notifier.show(
                    applicationContext, Notifier.CH_ECO, 300_000 + shoe.id.toInt(),
                    tr("👟 記得穿「{0}」", shoe.title),
                    tr("這雙是環保鞋底，已經 {0} 天沒穿了。環保鞋底太久沒穿會水解脆化，記得穿一下喔！", days),
                    "item:${shoe.id}"
                )
                local.markNotified(key)
            }
        }
        local.lowStock().forEach { item ->
            val key = "stock:${item.id}:${item.updatedAt / TimeUnit.DAYS.toMillis(7)}" // 每週最多一次
            if (local.wasNotified(key) == null) {
                Notifier.show(applicationContext, Notifier.CH_STOCK, 400_000 + item.id.toInt(),
                    tr("🛒 該補貨了：{0}", item.title), tr("{0}，已低於你設定的補貨提醒數量。", item.stockText), "item:${item.id}")
                local.markNotified(key)
            }
        }
        return Result.success()
    }

    private fun checkExpiry(items: List<Item>) {
        val local = (applicationContext as App).localOrNull() ?: return
        for (item in items) {
            val days = item.daysToExpiry() ?: continue
            // 選出目前所在的級距：已過期(0) / 1 天 / 7 天 / 30 天
            val tier = when {
                days <= 0 -> 0
                days <= 1 -> 1
                days <= 7 -> 7
                else -> 30
            }
            val key = "exp:${item.id}:${item.expiryDate}:$tier"
            if (local.wasNotified(key) != null) continue
            val text = when {
                days < 0 -> tr("已在 {0} 過期（{1} 天前），請盡快處理。", item.expiryDate, -days)
                days == 0L -> tr("今天（{0}）到期！", item.expiryDate)
                else -> tr("將在 {0} 天後（{1}）到期。", days, item.expiryDate) + if (item.storage.isNotBlank()) tr("\n存放位置：{0}", item.storage) else ""
            }
            Notifier.show(
                applicationContext, Notifier.CH_EXPIRY, 100_000 + item.id.toInt(),
                "⏰ ${item.main.emoji} ${item.title} " + if (days < 0) tr("已過期") else tr("快到期了"), text, "item:${item.id}"
            )
            local.markNotified(key)
        }
    }
}

/** 單一行程 / 工作的提醒（儲存行程時排程） */
class EventReminderWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val local = app.localOrNull() ?: return Result.success()
        val id = inputData.getLong("event_id", 0)
        val e = local.event(id) ?: return Result.success()
        if (e.startAt != inputData.getLong("start_at", -1) || e.done) return Result.success() // 已修改或已完成
        val time = Instant.ofEpochMilli(e.startAt).atZone(ZoneId.systemDefault())
        val whenText = if (e.allDay) time.format(DateTimeFormatter.ofPattern(tr("M/d（全天）"))) else time.format(DateTimeFormatter.ofPattern("M/d HH:mm"))
        Notifier.show(
            applicationContext, Notifier.CH_EVENT, 200_000 + id.toInt(),
            "📅 ${e.kind.label}：${e.title}",
            whenText + (if (e.location.isNotBlank()) "  @${e.location}" else "") + (if (e.note.isNotBlank()) "\n${e.note}" else ""),
            "calendar"
        )
        return Result.success()
    }
}

/** 行程時間文字（提醒用） */
private fun whenText(e: CalendarEvent): String {
    val time = Instant.ofEpochMilli(e.startAt).atZone(ZoneId.systemDefault())
    return (if (e.allDay) time.format(DateTimeFormatter.ofPattern(tr("M/d（全天）"))) else time.format(DateTimeFormatter.ofPattern("M/d HH:mm"))) +
        (if (e.location.isNotBlank()) "  @${e.location}" else "") + (if (e.note.isNotBlank()) "\n${e.note}" else "")
}

/** 群組行程的提醒（內容在排程時帶入，行程修改 / 刪除時會重新排程或取消） */
class GroupEventReminderWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getLong("id", 0)
        Notifier.show(applicationContext, Notifier.CH_EVENT, 600_000 + id.toInt(),
            inputData.getString("title").orEmpty(), inputData.getString("text").orEmpty(), "calendar")
        return Result.success()
    }
}

/**
 * 與伺服器同步（約每 15 分鐘，APP 開著或關著都會跑）：
 *  1. 成員對我共享物品的使用 / 補充 → 套用到手機並通知
 *  2. 群組行事曆 → 重新排程提醒
 *  3. 新訊息通知（APP 未開啟時）
 */
class MessageWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        if (!app.auth.isLoggedIn) return Result.success()
        app.localOrNull()?.let { local ->
            runCatching { app.social.syncAdjustments(local) }.getOrNull()?.forEach { a ->
                val verb = if (a.action == "use") tr("使用了") else tr("補充了")
                Notifier.show(applicationContext, Notifier.CH_SHARE, 700_000 + a.itemId.toInt(),
                    "📦 ${a.who} $verb「${a.itemTitle}」", "$verb ${com.lifeadmin.app.local.Item.fmt(a.amount)} ${if (a.action == "use") "" else a.unit}".trim(),
                    "item:${a.itemId}")
            }
        }
        Scheduler.refreshGroupReminders(applicationContext)
        if (app.isForeground) return Result.success()
        val me = app.auth.currentUserId
        val unread = runCatching { app.social.unread() }.getOrNull() ?: return Result.success()
        val lastNotified = app.device.lastNotifiedMessageId
        val fresh = unread.items.filter { (it.last?.id ?: 0) > lastNotified && it.last?.sender?.id != me }
        if (fresh.isNotEmpty()) {
            val text = fresh.take(3).joinToString("\n") { c -> "${c.title}：${c.last?.content.orEmpty().take(40)}" }
            Notifier.show(applicationContext, Notifier.CH_MESSAGE, 500_000, tr("💬 {0} 則未讀訊息", unread.total), text,
                fresh.singleOrNull()?.let { "chat:${it.conv}:${it.title}" } ?: "messages")
            app.device.lastNotifiedMessageId = fresh.maxOf { it.last!!.id }
        }
        return Result.success()
    }
}

object Scheduler {
    fun schedulePeriodic(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(
            "daily_reminder", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ReminderWorker>(12, TimeUnit.HOURS).build()
        )
        wm.enqueueUniquePeriodicWork(
            "message_check", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<MessageWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
        )
    }

    /** 立即檢查一次到期 / 環保鞋提醒（APP 開啟、物品新增修改時） */
    fun checkNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "reminder_now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ReminderWorker>().build()
        )
    }

    fun scheduleEvent(context: Context, e: CalendarEvent) {
        val wm = WorkManager.getInstance(context)
        val name = "event_${e.id}"
        if (e.remindMin < 0 || e.done) {
            wm.cancelUniqueWork(name)
            return
        }
        // 全天行程以當天 09:00 為準
        val base = if (e.allDay) {
            Instant.ofEpochMilli(e.startAt).atZone(ZoneId.systemDefault()).toLocalDate().atTime(9, 0)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        } else e.startAt
        val delay = base - e.remindMin * 60_000L - System.currentTimeMillis()
        if (delay < -60_000L) {
            wm.cancelUniqueWork(name)
            return
        }
        wm.enqueueUniqueWork(
            name, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<EventReminderWorker>()
                .setInitialDelay(delay.coerceAtLeast(0), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf("event_id" to e.id, "start_at" to e.startAt))
                .build()
        )
    }

    fun cancelEvent(context: Context, id: Long) = WorkManager.getInstance(context).cancelUniqueWork("event_$id")

    private fun remindAt(e: CalendarEvent): Long {
        val base = if (e.allDay) {
            Instant.ofEpochMilli(e.startAt).atZone(ZoneId.systemDefault()).toLocalDate().atTime(9, 0)
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        } else e.startAt
        return base - e.remindMin * 60_000L
    }

    /** 取回近期的群組行程並排程提醒；已刪除或改成不提醒的會取消 */
    suspend fun refreshGroupReminders(context: Context) {
        val app = context.applicationContext as App
        if (!app.auth.isLoggedIn) return
        val now = System.currentTimeMillis()
        val events = runCatching { app.social.groupEvents(now - TimeUnit.DAYS.toMillis(1), now + TimeUnit.DAYS.toMillis(45)) }.getOrNull() ?: return
        val wm = WorkManager.getInstance(context)
        val wanted = mutableSetOf<String>()
        for (e in events) {
            if (e.remindMin < 0 || e.done) continue
            val delay = remindAt(e) - now
            if (delay < -60_000L) continue
            wanted += e.remoteId.toString()
            wm.enqueueUniqueWork(
                "gevent_${e.remoteId}", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<GroupEventReminderWorker>()
                    .setInitialDelay(delay.coerceAtLeast(0), TimeUnit.MILLISECONDS)
                    .setInputData(workDataOf("id" to e.remoteId, "title" to "📅 ${e.groupName}・${e.kind.label}：${e.title}", "text" to whenText(e)))
                    .build()
            )
        }
        (app.device.scheduledGroupEvents() - wanted).forEach { wm.cancelUniqueWork("gevent_$it") }
        app.device.setScheduledGroupEvents(wanted)
    }
}
