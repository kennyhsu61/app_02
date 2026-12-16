package com.lifeadmin.app.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * 個人物品資料庫（手機本機 SQLite，離線可用）。
 * 每個會員一個檔案：life_<userId>.db，同一支手機切換帳號資料不會混在一起。
 */
class LifeDb(context: Context, userId: Long) : SQLiteOpenHelper(context, "life_$userId.db", null, VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE categories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                main TEXT NOT NULL,
                name TEXT NOT NULL,
                slot TEXT,
                sort INTEGER NOT NULL DEFAULT 0,
                UNIQUE(main, name))"""
        )
        db.execSQL(
            """CREATE TABLE items (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uuid TEXT NOT NULL UNIQUE,
                main TEXT NOT NULL,
                sub TEXT NOT NULL DEFAULT '',
                brand TEXT NOT NULL DEFAULT '',
                name TEXT NOT NULL,
                photo TEXT,
                size TEXT NOT NULL DEFAULT '',
                purchase_date TEXT,
                mfg_date TEXT,
                expiry_date TEXT,
                quantity REAL NOT NULL DEFAULT 1,
                unit TEXT NOT NULL DEFAULT '個',
                use_type TEXT NOT NULL,
                portions REAL NOT NULL DEFAULT 0,
                remaining REAL NOT NULL DEFAULT 0,
                use_count INTEGER NOT NULL DEFAULT 0,
                last_used_at INTEGER,
                status TEXT NOT NULL DEFAULT 'ACTIVE',
                purchase_place TEXT NOT NULL DEFAULT '',
                storage TEXT NOT NULL DEFAULT '',
                storage_photo TEXT,
                price REAL,
                note TEXT NOT NULL DEFAULT '',
                eco_sole INTEGER NOT NULL DEFAULT 0,
                low_stock REAL,
                shared INTEGER NOT NULL DEFAULT 0,
                share_groups TEXT NOT NULL DEFAULT '',
                share_dirty INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL)"""
        )
        db.execSQL("CREATE INDEX idx_items_main ON items(main, status)")
        db.execSQL("CREATE INDEX idx_items_expiry ON items(expiry_date)")
        db.execSQL(
            """CREATE TABLE usage_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                item_id INTEGER NOT NULL REFERENCES items(id) ON DELETE CASCADE,
                at INTEGER NOT NULL,
                action TEXT NOT NULL,
                amount REAL NOT NULL DEFAULT 0,
                note TEXT NOT NULL DEFAULT '',
                expiry_date TEXT,
                place TEXT NOT NULL DEFAULT '',
                price REAL,
                actor TEXT NOT NULL DEFAULT '')"""
        )
        db.execSQL("CREATE INDEX idx_usage_item ON usage_logs(item_id, at)")
        createBatches(db)
        db.execSQL(
            """CREATE TABLE events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                kind TEXT NOT NULL DEFAULT 'EVENT',
                start_at INTEGER NOT NULL,
                end_at INTEGER,
                all_day INTEGER NOT NULL DEFAULT 0,
                remind_min INTEGER NOT NULL DEFAULT -1,
                location TEXT NOT NULL DEFAULT '',
                note TEXT NOT NULL DEFAULT '',
                done INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL)"""
        )
        db.execSQL("CREATE INDEX idx_events_start ON events(start_at)")
        db.execSQL(
            """CREATE TABLE outfits (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                hat INTEGER, outer_item INTEGER, top INTEGER, bottom INTEGER, shoes INTEGER,
                created_at INTEGER NOT NULL)"""
        )
        // 已送出的通知（避免重複通知）
        db.execSQL("CREATE TABLE notify_log (key TEXT PRIMARY KEY, at INTEGER NOT NULL)")
        createTryOnHistory(db)
        seedCategories(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE items ADD COLUMN storage_photo TEXT")
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE usage_logs ADD COLUMN expiry_date TEXT")
            db.execSQL("ALTER TABLE usage_logs ADD COLUMN place TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE usage_logs ADD COLUMN price REAL")
            db.execSQL("ALTER TABLE usage_logs ADD COLUMN actor TEXT NOT NULL DEFAULT ''")
            createBatches(db)
        }
        if (oldVersion < 4) createTryOnHistory(db)
    }

    /** AI 模擬穿搭紀錄：圖片檔在 filesDir/tryon/；combo_key = 衣物組合 + 身形資料的雜湊（同一組重看不扣次數） */
    private fun createTryOnHistory(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE tryon_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                combo_key TEXT NOT NULL,
                file TEXT NOT NULL,
                items TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL)"""
        )
        db.execSQL("CREATE INDEX idx_tryon_key ON tryon_history (combo_key, id)")
    }

    /** 庫存批次（同一物品分次購買、不同有效期限） */
    private fun createBatches(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE item_batches (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                item_id INTEGER NOT NULL REFERENCES items(id) ON DELETE CASCADE,
                left_qty REAL NOT NULL,
                expiry_date TEXT,
                purchase_date TEXT,
                place TEXT NOT NULL DEFAULT '',
                price REAL,
                note TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL)"""
        )
        db.execSQL("CREATE INDEX idx_batches_item ON item_batches(item_id, expiry_date)")
    }

    private fun seedCategories(db: SQLiteDatabase) {
        val seed = mapOf(
            MainCategory.FOOD to listOf("茶", "咖啡", "肉類", "海鮮", "蔬菜", "水果", "乳製品", "奶粉", "米麵", "零食", "飲料", "調味料", "罐頭", "冷凍食品", "其他"),
            MainCategory.CLOTHES to listOf("帽子", "上衣", "襯衫", "外套", "褲子", "裙子", "洋裝", "內衣", "襪子", "其他"),
            MainCategory.SHOES to listOf("運動鞋", "休閒鞋", "皮鞋", "高跟鞋", "靴子", "涼鞋 / 拖鞋", "其他"),
            MainCategory.MEDICINE to listOf("處方藥", "成藥", "保健食品", "外用藥", "醫療用品", "其他"),
            MainCategory.ELECTRONICS to listOf("手機", "電腦", "平板", "家電", "相機", "耳機", "配件", "其他"),
            MainCategory.WEARABLE to listOf("手錶", "眼鏡", "首飾", "包包", "皮帶", "圍巾", "其他")
        )
        val slots = mapOf(
            "帽子" to OutfitSlot.HAT, "上衣" to OutfitSlot.TOP, "襯衫" to OutfitSlot.TOP, "洋裝" to OutfitSlot.TOP,
            "外套" to OutfitSlot.OUTER, "褲子" to OutfitSlot.BOTTOM, "裙子" to OutfitSlot.BOTTOM
        )
        seed.forEach { (main, names) ->
            names.forEachIndexed { i, n ->
                val slot = if (main == MainCategory.CLOTHES) slots[n]?.name else null
                db.execSQL("INSERT INTO categories (main, name, slot, sort) VALUES (?, ?, ?, ?)", arrayOf(main.name, n, slot, i))
            }
        }
    }

    companion object {
        const val VERSION = 4
    }
}
