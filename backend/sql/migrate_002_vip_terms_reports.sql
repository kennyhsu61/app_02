-- 既有資料庫升級：VIP、服務條款同意紀錄（新安裝直接用 schema.sql 即可）
-- 執行一次：go run ./cmd/migrate -config config.yaml sql/migrate_002_vip_terms_reports.sql sql/schema.sql
ALTER TABLE users
  ADD COLUMN vip_until     DATETIME(3) NULL COMMENT 'VIP 到期時間（NULL = 非 VIP）' AFTER last_login_ip,
  ADD COLUMN terms_version INT         NOT NULL DEFAULT 0 COMMENT '已同意的服務條款版本' AFTER vip_until,
  ADD COLUMN terms_at      DATETIME(3) NULL COMMENT '同意服務條款的時間' AFTER terms_version;
