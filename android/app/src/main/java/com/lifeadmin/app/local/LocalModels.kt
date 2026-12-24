package com.lifeadmin.app.local

import com.lifeadmin.app.i18n.tr

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** 大類別 */
enum class MainCategory(val label: String, val emoji: String, val defaultUseType: UseType) {
    FOOD(tr("食物"), "🍱", UseType.CONSUMABLE),
    CLOTHES(tr("衣服"), "👕", UseType.REUSABLE),
    SHOES(tr("鞋子"), "👟", UseType.REUSABLE),
    MEDICINE(tr("藥品"), "💊", UseType.PORTION),
    ELECTRONICS(tr("電子設備"), "📱", UseType.REUSABLE),
    WEARABLE(tr("穿戴物品"), "⌚", UseType.REUSABLE);

    companion object {
        fun of(s: String?) = entries.firstOrNull { it.name == s } ?: FOOD
    }
}

/** 使用方式 */
enum class UseType(val label: String, val hint: String) {
    CONSUMABLE(tr("用完即消失"), tr("每使用一次扣數量，例如：罐頭、飲料")),
    PORTION(tr("可使用 N 次"), tr("每一份可使用多次，例如：奶粉一罐 40 匙、藥一盒 30 顆")),
    REUSABLE(tr("可重複使用"), tr("例如：衣服、鞋子；每按一次「使用完畢」數量減 1，也可標記損壞或丟棄"));

    companion object {
        fun of(s: String?) = entries.firstOrNull { it.name == s } ?: CONSUMABLE
    }
}

enum class ItemStatus(val label: String) {
    ACTIVE(tr("使用中")), USED_UP(tr("已用完")), BROKEN(tr("已損壞")), DISCARDED(tr("已丟棄")), GIVEN(tr("已送人"));

    companion object {
        fun of(s: String?) = entries.firstOrNull { it.name == s } ?: ACTIVE
    }
}

/** 衣服細類在「穿搭」頁的位置（從上到下） */
enum class OutfitSlot(val label: String) {
    HAT(tr("帽子")), OUTER(tr("外套")), TOP(tr("上衣")), BOTTOM(tr("褲子 / 裙子")), SHOES(tr("鞋子"));

    companion object {
        fun of(s: String?) = entries.firstOrNull { it.name == s }
    }
}

data class SubCategory(val id: Long, val main: MainCategory, val name: String, val slot: OutfitSlot?, val sort: Int)

data class Item(
    val id: Long = 0,
    val uuid: String = java.util.UUID.randomUUID().toString(),
    val main: MainCategory = MainCategory.FOOD,
    val sub: String = "",
    val brand: String = "",
    val name: String = "",
    val photo: String? = null,          // 本機檔名（filesDir/photos/）
    val size: String = "",
    val purchaseDate: LocalDate? = null,
    val mfgDate: LocalDate? = null,
    val expiryDate: LocalDate? = null,
    val quantity: Double = 1.0,          // 目前剩餘數量
    val unit: String = tr("個"),
    val useType: UseType = UseType.CONSUMABLE,
    val portions: Double = 0.0,          // PORTION：每一份可用幾次
    val remaining: Double = 0.0,         // PORTION：剩餘可用次數（全部份數合計）
    val useCount: Int = 0,               // 累計使用次數
    val lastUsedAt: Long? = null,
    val status: ItemStatus = ItemStatus.ACTIVE,
    val purchasePlace: String = "",
    val storage: String = "",            // 存放位置
    val storagePhoto: String? = null,    // 存放位置照片（filesDir/photos/）
    val price: Double? = null,
    val note: String = "",
    val ecoSole: Boolean = false,        // 環保鞋底（需定期穿）
    val lowStock: Double? = null,        // 低於此數量時提醒補貨
    val shared: Boolean = false,
    val shareGroups: List<Long> = emptyList(),
    val shareDirty: Boolean = false,     // 共享中但最新資料尚未上傳
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val title: String get() = listOf(brand, name).filter { it.isNotBlank() }.joinToString(" ")

    fun daysToExpiry(today: LocalDate = LocalDate.now()): Long? = expiryDate?.let { ChronoUnit.DAYS.between(today, it) }

    /** 依使用方式顯示剩餘量 */
    val stockText: String
        get() = when (useType) {
            UseType.CONSUMABLE -> tr("剩 {0} {1}", fmt(quantity), tr(unit))
            UseType.PORTION -> tr("剩 {0} 次", fmt(remaining)) + if (portions > 0) tr("（約 {0} {1}）", fmt(kotlin.math.ceil(remaining / portions)), tr(unit)) else ""
            // 可重複使用：顯示狀態與剩餘數量，不顯示使用次數
            UseType.REUSABLE -> if (status == ItemStatus.ACTIVE) tr("使用中 · 剩 {0} {1}", fmt(quantity), tr(unit)) else statusLabel
        }

    /** 狀態文字；可重複使用的物品用完稱為「使用完畢」 */
    val statusLabel: String
        get() = if (useType == UseType.REUSABLE && status == ItemStatus.USED_UP) tr("使用完畢") else status.label

    val isLowStock: Boolean
        get() = status == ItemStatus.ACTIVE && lowStock != null && when (useType) {
            UseType.CONSUMABLE -> quantity <= lowStock
            UseType.PORTION -> remaining <= lowStock
            UseType.REUSABLE -> false
        }

    companion object {
        fun fmt(d: Double): String = if (d == Math.floor(d)) d.toLong().toString() else "%.1f".format(d)
    }
}

enum class UsageAction(val label: String) {
    USE(tr("使用")), RESTOCK(tr("補貨")), BROKEN(tr("損壞")), DISCARD(tr("丟棄")), GIVE(tr("送人")), USED_UP(tr("用完")), RESTORE(tr("恢復使用"));

    companion object {
        fun of(s: String?) = entries.firstOrNull { it.name == s } ?: USE
    }
}

/** 可設定「環保鞋底」的鞋子細類（太久沒穿鞋底會水解脆化） */
val ECO_SOLE_SUBS = listOf("運動鞋", "休閒鞋", "皮鞋", "靴子")
const val ECO_SOLE_DAYS = 30

/** 環保鞋底：距離上次穿（或建立）幾天 */
fun Item.daysSinceWorn(now: Long = System.currentTimeMillis()): Long =
    java.util.concurrent.TimeUnit.MILLISECONDS.toDays(now - (lastUsedAt ?: createdAt))

data class UsageLog(
    val id: Long,
    val itemId: Long,
    val at: Long,
    val action: UsageAction,
    val amount: Double,
    val note: String,
    val expiryDate: LocalDate? = null,   // 補貨：這批的有效期限
    val place: String = "",              // 補貨：購買地點
    val price: Double? = null,           // 補貨：價格
    val actor: String = ""               // 共享成員代為增減時，成員的名稱
)

/** 搜尋紀錄用：紀錄 + 物品名稱 */
data class LogRecord(val log: UsageLog, val itemTitle: String, val main: MainCategory, val unit: String)

/**
 * 庫存批次：同一個物品分次購買、各自有不同有效期限。
 * left 以「單位」計（瓶、罐、盒…）；使用時先扣最早到期的批次，物品的有效期限 = 還有剩的批次中最早到期的。
 */
data class ItemBatch(
    val id: Long = 0,
    val itemId: Long,
    val left: Double,
    val expiryDate: LocalDate?,
    val purchaseDate: LocalDate?,
    val place: String = "",
    val price: Double? = null,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

enum class EventKind(val label: String) {
    EVENT(tr("行程")), TASK(tr("工作 / 待辦"));

    companion object {
        fun of(s: String?) = entries.firstOrNull { it.name == s } ?: EVENT
    }
}

data class CalendarEvent(
    val id: Long = 0,
    val title: String = "",
    val kind: EventKind = EventKind.EVENT,
    val startAt: Long = System.currentTimeMillis(),
    val endAt: Long? = null,
    val allDay: Boolean = false,
    val remindMin: Int = -1,           // 提前幾分鐘提醒，-1 = 不提醒
    val location: String = "",
    val note: String = "",
    val done: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    // ---- 群組共用行事曆（存在伺服器；本機行程這些欄位為預設值）----
    val groupId: Long? = null,
    val groupName: String = "",
    val remoteId: Long = 0,
    val creator: String = "",
    val canEdit: Boolean = true
) {
    val isGroup: Boolean get() = groupId != null
}

/** AI 模擬穿搭紀錄；items = 每件衣物一行（例：「上衣：白色 T 恤」） */
data class TryOnRecord(val id: Long, val key: String, val file: String, val items: List<String>, val createdAt: Long)

data class Outfit(
    val id: Long = 0,
    val name: String,
    val hat: Long?,
    val outer: Long?,
    val top: Long?,
    val bottom: Long?,
    val shoes: Long?,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun idFor(slot: OutfitSlot) = when (slot) {
        OutfitSlot.HAT -> hat
        OutfitSlot.OUTER -> outer
        OutfitSlot.TOP -> top
        OutfitSlot.BOTTOM -> bottom
        OutfitSlot.SHOES -> shoes
    }
}
