package com.lifeadmin.app.local

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** 物品 / 使用紀錄 / 行事曆 / 穿搭：全部存在本機 SQLite */
class LocalRepository(context: Context, val userId: Long) {
    private val helper = LifeDb(context.applicationContext, userId)
    private val db get() = helper.writableDatabase

    /** 資料有變動時 +1，畫面以此重新查詢 */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes
    private fun changed() { _changes.value++ }

    fun close() = helper.close()

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    // ---------- 細類別 ----------

    suspend fun categories(main: MainCategory): List<SubCategory> = io {
        db.rawQuery("SELECT id, main, name, slot, sort FROM categories WHERE main = ? ORDER BY sort, id", arrayOf(main.name)).use { c ->
            c.map { SubCategory(it.getLong(0), MainCategory.of(it.getString(1)), it.getString(2), OutfitSlot.of(it.getStringOrNull(3)), it.getInt(4)) }
        }
    }

    suspend fun addCategory(main: MainCategory, name: String, slot: OutfitSlot?): Boolean = io {
        val max = db.rawQuery("SELECT COALESCE(MAX(sort), 0) FROM categories WHERE main = ?", arrayOf(main.name)).use { it.moveToFirst(); it.getInt(0) }
        val cv = ContentValues().apply {
            put("main", main.name); put("name", name.trim()); put("slot", slot?.name); put("sort", max + 1)
        }
        (db.insert("categories", null, cv) > 0).also { if (it) changed() }
    }

    suspend fun deleteCategory(id: Long) = io { db.delete("categories", "id = ?", arrayOf(id.toString())); changed() }

    // ---------- 物品 ----------

    enum class StatusFilter(val label: String) { ACTIVE("使用中"), ENDED("已結束"), ALL("全部") }

    suspend fun items(
        main: MainCategory? = null,
        sub: String? = null,
        query: String = "",
        filter: StatusFilter = StatusFilter.ACTIVE
    ): List<Item> = io {
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()
        main?.let { where += "main = ?"; args += it.name }
        sub?.let { where += "sub = ?"; args += it }
        if (query.isNotBlank()) {
            where += "(name LIKE ? OR brand LIKE ? OR note LIKE ? OR storage LIKE ?)"
            val q = "%${query.trim()}%"
            repeat(4) { args += q }
        }
        when (filter) {
            StatusFilter.ACTIVE -> where += "status = 'ACTIVE'"
            StatusFilter.ENDED -> where += "status <> 'ACTIVE'"
            StatusFilter.ALL -> {}
        }
        val sql = "SELECT * FROM items" + (if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")) +
            " ORDER BY CASE WHEN expiry_date IS NULL THEN 1 ELSE 0 END, expiry_date, updated_at DESC"
        db.rawQuery(sql, args.toTypedArray()).use { c -> c.map(::readItem) }
    }

    suspend fun item(id: Long): Item? = io {
        db.rawQuery("SELECT * FROM items WHERE id = ?", arrayOf(id.toString())).use { c -> if (c.moveToFirst()) readItem(c) else null }
    }

    suspend fun itemsByIds(ids: Collection<Long>): Map<Long, Item> = io {
        if (ids.isEmpty()) return@io emptyMap()
        db.rawQuery("SELECT * FROM items WHERE id IN (${ids.joinToString(",")})", null).use { c -> c.map(::readItem).associateBy { it.id } }
    }

    /** 新增或更新，回傳 id */
    suspend fun saveItem(item: Item): Long = io {
        val now = System.currentTimeMillis()
        val cv = itemValues(item.copy(updatedAt = now))
        val id = if (item.id == 0L) {
            cv.put("created_at", now)
            db.insertOrThrow("items", null, cv)
        } else {
            db.update("items", cv, "id = ?", arrayOf(item.id.toString()))
            item.id
        }
        changed()
        id
    }

    /** 用過的存放位置（新的在前），附上該位置最近一張照片，供編輯時快速選用 */
    suspend fun storagePlaces(): List<Pair<String, String?>> = io {
        db.rawQuery(
            """SELECT storage,
                      (SELECT i2.storage_photo FROM items i2 WHERE i2.storage = i.storage AND i2.storage_photo IS NOT NULL
                       ORDER BY i2.updated_at DESC LIMIT 1)
               FROM items i WHERE storage <> '' GROUP BY storage ORDER BY MAX(updated_at) DESC LIMIT 20""", null
        ).use { c -> c.map { it.getString(0) to it.getStringOrNull(1) } }
    }

    suspend fun deleteItem(id: Long) = io { db.delete("items", "id = ?", arrayOf(id.toString())); changed() }

    /**
     * 使用一次（或多份）：
     *  - 用完即消失：數量 - amount，0 → 已用完
     *  - 可使用 N 次：剩餘次數 - amount，0 → 已用完
     *  - 可重複使用：使用次數 + 1
     */
    suspend fun useItem(id: Long, amount: Double = 1.0, note: String = "", at: Long = System.currentTimeMillis()): Item? = io {
        val it = readItemSync(id) ?: return@io null
        if (it.status != ItemStatus.ACTIVE) return@io it
        var u = it.copy(useCount = it.useCount + 1, lastUsedAt = at)
        when (it.useType) {
            UseType.CONSUMABLE -> {
                val q = (it.quantity - amount).coerceAtLeast(0.0)
                u = u.copy(quantity = q, status = if (q <= 0.0) ItemStatus.USED_UP else ItemStatus.ACTIVE)
            }
            UseType.PORTION -> {
                val r = (it.remaining - amount).coerceAtLeast(0.0)
                val q = if (it.portions > 0) kotlin.math.ceil(r / it.portions) else it.quantity
                u = u.copy(remaining = r, quantity = q, status = if (r <= 0.0) ItemStatus.USED_UP else ItemStatus.ACTIVE)
            }
            UseType.REUSABLE -> {}
        }
        writeItem(u)
        log(id, UsageAction.USE, amount, note, at)
        if (u.status == ItemStatus.USED_UP) log(id, UsageAction.USED_UP, 0.0, "", at)
        changed()
        u
    }

    /** 補貨：增加數量（PORTION 同時增加可用次數） */
    suspend fun restock(id: Long, units: Double, note: String = ""): Item? = io {
        val it = readItemSync(id) ?: return@io null
        val u = when (it.useType) {
            UseType.PORTION -> it.copy(quantity = it.quantity + units, remaining = it.remaining + units * it.portions)
            else -> it.copy(quantity = it.quantity + units)
        }.copy(status = ItemStatus.ACTIVE)
        writeItem(u)
        log(id, UsageAction.RESTOCK, units, note)
        changed()
        u
    }

    /** 標記損壞 / 丟棄 / 送人 / 恢復使用 */
    suspend fun setStatus(id: Long, status: ItemStatus, note: String = ""): Item? = io {
        val it = readItemSync(id) ?: return@io null
        val u = it.copy(status = status)
        writeItem(u)
        val action = when (status) {
            ItemStatus.BROKEN -> UsageAction.BROKEN
            ItemStatus.DISCARDED -> UsageAction.DISCARD
            ItemStatus.GIVEN -> UsageAction.GIVE
            ItemStatus.USED_UP -> UsageAction.USED_UP
            ItemStatus.ACTIVE -> UsageAction.RESTORE
        }
        log(id, action, 0.0, note)
        changed()
        u
    }

    suspend fun usageLogs(itemId: Long): List<UsageLog> = io {
        db.rawQuery("SELECT id, item_id, at, action, amount, note FROM usage_logs WHERE item_id = ? ORDER BY at DESC, id DESC LIMIT 200",
            arrayOf(itemId.toString())).use { c ->
            c.map { UsageLog(it.getLong(0), it.getLong(1), it.getLong(2), UsageAction.of(it.getString(3)), it.getDouble(4), it.getString(5)) }
        }
    }

    suspend fun deleteUsageLog(id: Long) = io { db.delete("usage_logs", "id = ?", arrayOf(id.toString())); changed() }

    // ---------- 共享狀態 ----------

    suspend fun setShared(id: Long, shared: Boolean, groups: List<Long>, dirty: Boolean) = io {
        val cv = ContentValues().apply {
            put("shared", if (shared) 1 else 0)
            put("share_groups", groups.joinToString(","))
            put("share_dirty", if (dirty) 1 else 0)
        }
        db.update("items", cv, "id = ?", arrayOf(id.toString()))
        changed()
    }

    suspend fun dirtyShares(): List<Item> = io {
        db.rawQuery("SELECT * FROM items WHERE shared = 1 AND share_dirty = 1", null).use { c -> c.map(::readItem) }
    }

    suspend fun sharedItems(): List<Item> = io {
        db.rawQuery("SELECT * FROM items WHERE shared = 1", null).use { c -> c.map(::readItem) }
    }

    // ---------- 提醒 ----------

    /** 使用中且在 days 天內到期（含已過期）的物品 */
    suspend fun expiring(days: Int): List<Item> = io {
        val limit = LocalDate.now().plusDays(days.toLong()).toString()
        db.rawQuery("SELECT * FROM items WHERE status = 'ACTIVE' AND expiry_date IS NOT NULL AND expiry_date <= ? ORDER BY expiry_date",
            arrayOf(limit)).use { c -> c.map(::readItem) }
    }

    /** 環保鞋底：超過 days 天沒穿的鞋子 */
    suspend fun ecoShoesToWear(days: Int = 30): List<Item> = io {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days.toLong())
        db.rawQuery("SELECT * FROM items WHERE main = 'SHOES' AND eco_sole = 1 AND status = 'ACTIVE' AND COALESCE(last_used_at, created_at) <= ?",
            arrayOf(cutoff.toString())).use { c -> c.map(::readItem) }
    }

    suspend fun lowStock(): List<Item> = io {
        db.rawQuery("SELECT * FROM items WHERE status = 'ACTIVE' AND low_stock IS NOT NULL", null).use { c -> c.map(::readItem).filter { it.isLowStock } }
    }

    suspend fun countsByMain(): Map<MainCategory, Int> = io {
        db.rawQuery("SELECT main, COUNT(*) FROM items WHERE status = 'ACTIVE' GROUP BY main", null).use { c ->
            c.map { MainCategory.of(it.getString(0)) to it.getInt(1) }.toMap()
        }
    }

    /** 此期間的花費（依購買日期） */
    suspend fun spending(from: LocalDate, to: LocalDate): Map<MainCategory, Double> = io {
        db.rawQuery("SELECT main, SUM(price) FROM items WHERE price IS NOT NULL AND purchase_date BETWEEN ? AND ? GROUP BY main",
            arrayOf(from.toString(), to.toString())).use { c -> c.map { MainCategory.of(it.getString(0)) to it.getDouble(1) }.toMap() }
    }

    fun wasNotified(key: String): Long? =
        db.rawQuery("SELECT at FROM notify_log WHERE key = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getLong(0) else null }

    fun markNotified(key: String) {
        db.execSQL("INSERT OR REPLACE INTO notify_log (key, at) VALUES (?, ?)", arrayOf(key, System.currentTimeMillis()))
    }

    // ---------- 穿搭 ----------

    /** 某個位置可選的衣物 / 鞋子（使用中） */
    suspend fun itemsForSlot(slot: OutfitSlot): List<Item> = io {
        val sql = if (slot == OutfitSlot.SHOES) {
            "SELECT * FROM items WHERE main = 'SHOES' AND status = 'ACTIVE' ORDER BY COALESCE(last_used_at, 0), id"
        } else {
            "SELECT i.* FROM items i JOIN categories c ON c.main = i.main AND c.name = i.sub " +
                "WHERE i.main = 'CLOTHES' AND i.status = 'ACTIVE' AND c.slot = '${slot.name}' ORDER BY COALESCE(i.last_used_at, 0), i.id"
        }
        db.rawQuery(sql, null).use { c -> c.map(::readItem) }
    }

    suspend fun outfits(): List<Outfit> = io {
        db.rawQuery("SELECT id, name, hat, outer_item, top, bottom, shoes, created_at FROM outfits ORDER BY id DESC", null).use { c ->
            c.map { Outfit(it.getLong(0), it.getString(1), it.getLongOrNull(2), it.getLongOrNull(3), it.getLongOrNull(4), it.getLongOrNull(5), it.getLongOrNull(6), it.getLong(7)) }
        }
    }

    suspend fun saveOutfit(o: Outfit): Long = io {
        val cv = ContentValues().apply {
            put("name", o.name); put("hat", o.hat); put("outer_item", o.outer); put("top", o.top)
            put("bottom", o.bottom); put("shoes", o.shoes); put("created_at", o.createdAt)
        }
        db.insert("outfits", null, cv).also { changed() }
    }

    suspend fun deleteOutfit(id: Long) = io { db.delete("outfits", "id = ?", arrayOf(id.toString())); changed() }

    /** 「今天穿這套」：每件記錄一次使用 */
    suspend fun wear(ids: List<Long>) {
        ids.forEach { useItem(it, 1.0, "穿搭") }
    }

    // ---------- 行事曆 ----------

    suspend fun events(from: Long, to: Long): List<CalendarEvent> = io {
        db.rawQuery("SELECT * FROM events WHERE start_at < ? AND COALESCE(end_at, start_at) >= ? ORDER BY all_day DESC, start_at",
            arrayOf(to.toString(), from.toString())).use { c -> c.map(::readEvent) }
    }

    suspend fun event(id: Long): CalendarEvent? = io {
        db.rawQuery("SELECT * FROM events WHERE id = ?", arrayOf(id.toString())).use { c -> if (c.moveToFirst()) readEvent(c) else null }
    }

    suspend fun pendingTasks(): List<CalendarEvent> = io {
        db.rawQuery("SELECT * FROM events WHERE kind = 'TASK' AND done = 0 ORDER BY start_at LIMIT 50", null).use { c -> c.map(::readEvent) }
    }

    suspend fun saveEvent(e: CalendarEvent): Long = io {
        val cv = ContentValues().apply {
            put("title", e.title); put("kind", e.kind.name); put("start_at", e.startAt); put("end_at", e.endAt)
            put("all_day", if (e.allDay) 1 else 0); put("remind_min", e.remindMin); put("location", e.location)
            put("note", e.note); put("done", if (e.done) 1 else 0); put("created_at", e.createdAt)
        }
        val id = if (e.id == 0L) db.insertOrThrow("events", null, cv) else {
            db.update("events", cv, "id = ?", arrayOf(e.id.toString())); e.id
        }
        changed()
        id
    }

    suspend fun deleteEvent(id: Long) = io { db.delete("events", "id = ?", arrayOf(id.toString())); changed() }

    suspend fun setDone(id: Long, done: Boolean) = io {
        db.execSQL("UPDATE events SET done = ? WHERE id = ?", arrayOf(if (done) 1 else 0, id)); changed()
    }

    /** 某期間有到期物品的日期（行事曆標示用） */
    suspend fun expiryDates(from: LocalDate, to: LocalDate): Map<LocalDate, List<Item>> = io {
        db.rawQuery("SELECT * FROM items WHERE status = 'ACTIVE' AND expiry_date BETWEEN ? AND ?", arrayOf(from.toString(), to.toString())).use { c ->
            c.map(::readItem).groupBy { it.expiryDate!! }
        }
    }

    // ---------- 讀寫 ----------

    private fun readItemSync(id: Long): Item? =
        db.rawQuery("SELECT * FROM items WHERE id = ?", arrayOf(id.toString())).use { c -> if (c.moveToFirst()) readItem(c) else null }

    private fun writeItem(i: Item) {
        db.update("items", itemValues(i.copy(updatedAt = System.currentTimeMillis())), "id = ?", arrayOf(i.id.toString()))
    }

    private fun log(itemId: Long, action: UsageAction, amount: Double, note: String, at: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply {
            put("item_id", itemId); put("at", at); put("action", action.name); put("amount", amount); put("note", note)
        }
        db.insert("usage_logs", null, cv)
        // 共享中的物品：數量 / 狀態有變，標記需重新上傳
        db.execSQL("UPDATE items SET share_dirty = 1 WHERE id = ? AND shared = 1", arrayOf(itemId))
    }

    private fun itemValues(i: Item) = ContentValues().apply {
        put("uuid", i.uuid); put("main", i.main.name); put("sub", i.sub); put("brand", i.brand.trim()); put("name", i.name.trim())
        put("photo", i.photo); put("size", i.size.trim())
        put("purchase_date", i.purchaseDate?.toString()); put("mfg_date", i.mfgDate?.toString()); put("expiry_date", i.expiryDate?.toString())
        put("quantity", i.quantity); put("unit", i.unit.trim()); put("use_type", i.useType.name)
        put("portions", i.portions); put("remaining", i.remaining); put("use_count", i.useCount); put("last_used_at", i.lastUsedAt)
        put("status", i.status.name); put("purchase_place", i.purchasePlace.trim()); put("storage", i.storage.trim()); put("storage_photo", i.storagePhoto)
        put("price", i.price); put("note", i.note.trim()); put("eco_sole", if (i.ecoSole) 1 else 0); put("low_stock", i.lowStock)
        put("shared", if (i.shared) 1 else 0); put("share_groups", i.shareGroups.joinToString(","))
        put("share_dirty", if (i.shareDirty) 1 else 0); put("updated_at", i.updatedAt)
    }

    private fun readItem(c: Cursor): Item {
        fun s(n: String) = c.getString(c.getColumnIndexOrThrow(n))
        fun sn(n: String) = c.getStringOrNull(c.getColumnIndexOrThrow(n))
        fun d(n: String) = c.getDouble(c.getColumnIndexOrThrow(n))
        fun dn(n: String) = c.getColumnIndexOrThrow(n).let { if (c.isNull(it)) null else c.getDouble(it) }
        fun l(n: String) = c.getLong(c.getColumnIndexOrThrow(n))
        fun ln(n: String) = c.getLongOrNull(c.getColumnIndexOrThrow(n))
        fun date(n: String) = sn(n)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return Item(
            id = l("id"), uuid = s("uuid"), main = MainCategory.of(s("main")), sub = s("sub"), brand = s("brand"), name = s("name"),
            photo = sn("photo"), size = s("size"), purchaseDate = date("purchase_date"), mfgDate = date("mfg_date"),
            expiryDate = date("expiry_date"), quantity = d("quantity"), unit = s("unit"), useType = UseType.of(s("use_type")),
            portions = d("portions"), remaining = d("remaining"), useCount = l("use_count").toInt(), lastUsedAt = ln("last_used_at"),
            status = ItemStatus.of(s("status")), purchasePlace = s("purchase_place"), storage = s("storage"), storagePhoto = sn("storage_photo"), price = dn("price"),
            note = s("note"), ecoSole = l("eco_sole") == 1L, lowStock = dn("low_stock"), shared = l("shared") == 1L,
            shareGroups = s("share_groups").split(",").mapNotNull { it.toLongOrNull() }, shareDirty = l("share_dirty") == 1L,
            createdAt = l("created_at"), updatedAt = l("updated_at")
        )
    }

    private fun readEvent(c: Cursor): CalendarEvent {
        fun i(n: String) = c.getColumnIndexOrThrow(n)
        return CalendarEvent(
            id = c.getLong(i("id")), title = c.getString(i("title")), kind = EventKind.of(c.getString(i("kind"))),
            startAt = c.getLong(i("start_at")), endAt = c.getLongOrNull(i("end_at")), allDay = c.getInt(i("all_day")) == 1,
            remindMin = c.getInt(i("remind_min")), location = c.getString(i("location")), note = c.getString(i("note")),
            done = c.getInt(i("done")) == 1, createdAt = c.getLong(i("created_at"))
        )
    }
}

private fun Cursor.getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)
private fun Cursor.getLongOrNull(i: Int): Long? = if (isNull(i)) null else getLong(i)
private inline fun <T> Cursor.map(f: (Cursor) -> T): List<T> {
    val out = ArrayList<T>(count.coerceAtLeast(0))
    while (moveToNext()) out += f(this)
    return out
}
