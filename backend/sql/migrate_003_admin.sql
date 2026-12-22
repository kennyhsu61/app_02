-- 管理後台：封鎖 / 註記、物品數回報、管理員、操作紀錄、VIP 異動紀錄、檢舉回覆
-- 既有資料庫執行一次：go run ./cmd/migrate -config config.yaml sql/migrate_003_admin.sql sql/schema.sql
ALTER TABLE users
  ADD COLUMN blocked_at    DATETIME(3)  NULL COMMENT '封鎖時間（status=0）' AFTER terms_at,
  ADD COLUMN block_reason  VARCHAR(200) NOT NULL DEFAULT '' COMMENT '封鎖原因' AFTER blocked_at,
  ADD COLUMN admin_note    VARCHAR(500) NOT NULL DEFAULT '' COMMENT '管理員註記（會員看不到）' AFTER block_reason,
  ADD COLUMN item_count    INT          NOT NULL DEFAULT 0 COMMENT 'APP 回報的本機物品數' AFTER admin_note,
  ADD COLUMN item_count_at DATETIME(3)  NULL AFTER item_count;

ALTER TABLE reports
  ADD COLUMN target_user_id BIGINT UNSIGNED NULL COMMENT '對象為使用者時的會員 ID' AFTER target,
  ADD COLUMN admin_reply    VARCHAR(500) NOT NULL DEFAULT '' COMMENT '處理結果說明（提出者看得到）' AFTER status,
  ADD COLUMN handled_by     BIGINT UNSIGNED NULL AFTER admin_reply,
  ADD KEY idx_target_user (target_user_id);
