-- ==========================================================
--  個人生活管家  MySQL 8.0+ 資料表（資料庫 life_admin）
--  只存「會員 / 好友 / 群組 / 訊息 / 共享物品」；個人物品存在手機 SQLite
--  字元集 utf8mb4；時間一律以 UTC 儲存（後端連線已設定 time_zone='+00:00'）
--  執行：go run ./cmd/migrate -config config.yaml sql/schema.sql
-- ==========================================================

-- ----------------------------------------------------------
-- 1. 會員
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS users (
  id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  account        VARCHAR(32)     NOT NULL COMMENT '登入帳號（一律小寫，4~20 碼英數底線）',
  password_hash  VARCHAR(255)    NOT NULL COMMENT 'Argon2id 雜湊（含 salt 與參數）',
  email          VARCHAR(254)    NOT NULL COMMENT 'E-Mail（必填，一律小寫）',
  phone          VARCHAR(20)     NOT NULL DEFAULT '' COMMENT '電話（非必填）',
  nickname       VARCHAR(32)     NOT NULL DEFAULT '' COMMENT '顯示名稱（空白則顯示帳號）',
  status         TINYINT         NOT NULL DEFAULT 1 COMMENT '1=正常 0=停用',
  register_ip    VARCHAR(45)     NOT NULL DEFAULT '',
  last_login_at  DATETIME(3)     NULL,
  last_login_ip  VARCHAR(45)     NOT NULL DEFAULT '',
  vip_until      DATETIME(3)     NULL COMMENT 'VIP 到期時間（NULL = 非 VIP）',
  terms_version  INT             NOT NULL DEFAULT 0 COMMENT '已同意的服務條款版本',
  terms_at       DATETIME(3)     NULL COMMENT '同意服務條款的時間',
  blocked_at     DATETIME(3)     NULL COMMENT '封鎖時間（status=0）',
  block_reason   VARCHAR(200)    NOT NULL DEFAULT '' COMMENT '封鎖原因',
  admin_note     VARCHAR(500)    NOT NULL DEFAULT '' COMMENT '管理員註記（會員看不到）',
  item_count     INT             NOT NULL DEFAULT 0 COMMENT 'APP 回報的本機物品數',
  item_count_at  DATETIME(3)     NULL,
  created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_account (account),
  UNIQUE KEY uk_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='會員';

-- ----------------------------------------------------------
-- 2. 指紋登入憑證（每帳號 1 組，由 config 控制）
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS biometric_credentials (
  id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  credential_id  CHAR(32)        NOT NULL,
  user_id        BIGINT UNSIGNED NOT NULL,
  name           VARCHAR(32)     NOT NULL,
  public_key     VARBINARY(600)  NOT NULL COMMENT 'EC P-256 公鑰（X.509 DER）',
  device_id      VARCHAR(64)     NOT NULL,
  status         TINYINT         NOT NULL DEFAULT 1 COMMENT '1=有效 0=已移除',
  last_used_at   DATETIME(3)     NULL,
  revoked_at     DATETIME(3)     NULL,
  created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_credential_id (credential_id),
  KEY idx_user_status (user_id, status),
  CONSTRAINT fk_bio_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='指紋登入憑證';

-- ----------------------------------------------------------
-- 3. 登入 Session（Refresh Token 只存 SHA-256）
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS user_sessions (
  id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  session_id          CHAR(32)        NOT NULL,
  user_id             BIGINT UNSIGNED NOT NULL,
  refresh_token_hash  CHAR(64)        NOT NULL,
  device_id           VARCHAR(64)     NOT NULL,
  login_method        VARCHAR(16)     NOT NULL COMMENT 'password / biometric / register',
  ip                  VARCHAR(45)     NOT NULL DEFAULT '',
  user_agent          VARCHAR(255)    NOT NULL DEFAULT '',
  expires_at          DATETIME(3)     NOT NULL,
  last_refresh_at     DATETIME(3)     NULL,
  revoked_at          DATETIME(3)     NULL,
  revoke_reason       VARCHAR(32)     NULL,
  created_at          DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_session_id (session_id),
  KEY idx_user (user_id),
  KEY idx_expires (expires_at),
  CONSTRAINT fk_sess_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登入 Session';

-- ----------------------------------------------------------
-- 4. 登入紀錄
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS login_logs (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id     BIGINT UNSIGNED NULL,
  account     VARCHAR(32)     NOT NULL,
  method      VARCHAR(16)     NOT NULL,
  success     TINYINT(1)      NOT NULL,
  reason      VARCHAR(32)     NOT NULL DEFAULT '',
  ip          VARCHAR(45)     NOT NULL DEFAULT '',
  device_id   VARCHAR(64)     NOT NULL DEFAULT '',
  user_agent  VARCHAR(255)    NOT NULL DEFAULT '',
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_user_time (user_id, created_at),
  KEY idx_account_time (account, created_at),
  KEY idx_ip_time (ip, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登入紀錄';

-- ----------------------------------------------------------
-- 5. 好友（雙向各存一筆，方便查詢）
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS friendships (
  user_id     BIGINT UNSIGNED NOT NULL,
  friend_id   BIGINT UNSIGNED NOT NULL,
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (user_id, friend_id),
  KEY idx_friend (friend_id),
  CONSTRAINT fk_fr_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
  CONSTRAINT fk_fr_friend FOREIGN KEY (friend_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='好友';

-- 以帳號搜尋加好友時的邀請（QR Code 加好友不需邀請，直接成為好友）
CREATE TABLE IF NOT EXISTS friend_requests (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  from_user   BIGINT UNSIGNED NOT NULL,
  to_user     BIGINT UNSIGNED NOT NULL,
  status      TINYINT         NOT NULL DEFAULT 0 COMMENT '0=待回覆 1=已接受 2=已拒絕 3=已取消',
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_to_status (to_user, status),
  KEY idx_from_status (from_user, status),
  CONSTRAINT fk_freq_from FOREIGN KEY (from_user) REFERENCES users (id) ON DELETE CASCADE,
  CONSTRAINT fk_freq_to FOREIGN KEY (to_user) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='好友邀請';

-- ----------------------------------------------------------
-- 6. 群組（家庭 / 親友 / 朋友 / 其他）
--    表名不可用 groups（MySQL 8 保留字）
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS user_groups (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  owner_id    BIGINT UNSIGNED NOT NULL COMMENT '建立者（可改名、加/移除成員、解散）',
  name        VARCHAR(32)     NOT NULL,
  kind        VARCHAR(16)     NOT NULL DEFAULT 'other' COMMENT 'family / relatives / friends / other',
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_owner (owner_id),
  CONSTRAINT fk_grp_owner FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='群組';

CREATE TABLE IF NOT EXISTS group_members (
  group_id    BIGINT UNSIGNED NOT NULL,
  user_id     BIGINT UNSIGNED NOT NULL,
  joined_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (group_id, user_id),
  KEY idx_user (user_id),
  CONSTRAINT fk_gm_group FOREIGN KEY (group_id) REFERENCES user_groups (id) ON DELETE CASCADE,
  CONSTRAINT fk_gm_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='群組成員（含建立者）';

-- ----------------------------------------------------------
-- 7. 共享物品：手機上的物品「快照」，主控權在 owner，可隨時停止共用（刪除）
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS shared_items (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  owner_id    BIGINT UNSIGNED NOT NULL,
  local_uuid  CHAR(36)        NOT NULL COMMENT '手機端物品 UUID',
  name        VARCHAR(100)    NOT NULL,
  category    VARCHAR(16)     NOT NULL COMMENT 'FOOD / CLOTHES / SHOES / MEDICINE / ELECTRONICS / WEARABLE',
  sub_category VARCHAR(32)    NOT NULL DEFAULT '',
  payload     JSON            NOT NULL COMMENT '品牌、Size、日期、數量、地點、附註…',
  photo_file  VARCHAR(80)     NOT NULL DEFAULT '' COMMENT 'upload_dir 內的檔名',
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_owner_uuid (owner_id, local_uuid),
  CONSTRAINT fk_si_owner FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='共享物品';

CREATE TABLE IF NOT EXISTS shared_item_groups (
  item_id     BIGINT UNSIGNED NOT NULL,
  group_id    BIGINT UNSIGNED NOT NULL,
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (item_id, group_id),
  KEY idx_group (group_id),
  CONSTRAINT fk_sig_item FOREIGN KEY (item_id) REFERENCES shared_items (id) ON DELETE CASCADE,
  CONSTRAINT fk_sig_group FOREIGN KEY (group_id) REFERENCES user_groups (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='物品共享給哪些群組';

-- ----------------------------------------------------------
-- 8. 訊息：conv = 'g:<群組ID>'（群組）或 'u:<小ID>:<大ID>'（好友私訊）
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS messages (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  conv        VARCHAR(48)     NOT NULL,
  sender_id   BIGINT UNSIGNED NOT NULL,
  content     VARCHAR(2000)   NOT NULL,
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_conv_id (conv, id),
  CONSTRAINT fk_msg_sender FOREIGN KEY (sender_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='訊息';

CREATE TABLE IF NOT EXISTS conversation_reads (
  user_id       BIGINT UNSIGNED NOT NULL,
  conv          VARCHAR(48)     NOT NULL,
  last_read_id  BIGINT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id, conv),
  CONSTRAINT fk_cr_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='訊息已讀位置';

-- ----------------------------------------------------------
-- 9. 共享物品的增減紀錄：群組成員可「使用 / 補充」共享物品，
--    伺服器先更新快照（大家立即看得到），擁有者 APP 之後取回並套用到手機上的物品（applied = 1）。
--    擁有者自己的增減也會記在這裡（applied = 1），讓成員看得到完整紀錄。
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS shared_item_logs (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  item_id     BIGINT UNSIGNED NOT NULL,
  user_id     BIGINT UNSIGNED NOT NULL COMMENT '誰做的',
  action      VARCHAR(16)     NOT NULL COMMENT 'use / restock',
  amount      DECIMAL(12,2)   NOT NULL,
  expiry_date DATE            NULL     COMMENT '補充時這批的有效期限',
  note        VARCHAR(200)    NOT NULL DEFAULT '',
  applied     TINYINT         NOT NULL DEFAULT 0 COMMENT '擁有者手機是否已套用',
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_item (item_id, id),
  KEY idx_pending (applied, item_id),
  CONSTRAINT fk_sil_item FOREIGN KEY (item_id) REFERENCES shared_items (id) ON DELETE CASCADE,
  CONSTRAINT fk_sil_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='共享物品增減紀錄';

-- ----------------------------------------------------------
-- 10. 群組共用行事曆：群組成員都看得到、都能新增；建立者或群組建立者可修改 / 刪除
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS group_events (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  group_id    BIGINT UNSIGNED NOT NULL,
  creator_id  BIGINT UNSIGNED NOT NULL,
  title       VARCHAR(100)    NOT NULL,
  kind        VARCHAR(8)      NOT NULL DEFAULT 'EVENT' COMMENT 'EVENT 行程 / TASK 工作',
  start_at    BIGINT          NOT NULL COMMENT 'epoch 毫秒',
  end_at      BIGINT          NULL,
  all_day     TINYINT         NOT NULL DEFAULT 0,
  remind_min  INT             NOT NULL DEFAULT -1 COMMENT '提前幾分鐘提醒，-1 不提醒',
  location    VARCHAR(100)    NOT NULL DEFAULT '',
  note        VARCHAR(1000)   NOT NULL DEFAULT '',
  done        TINYINT         NOT NULL DEFAULT 0,
  updated_by  BIGINT UNSIGNED NULL,
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_group_start (group_id, start_at),
  CONSTRAINT fk_ge_group FOREIGN KEY (group_id) REFERENCES user_groups (id) ON DELETE CASCADE,
  CONSTRAINT fk_ge_creator FOREIGN KEY (creator_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='群組共用行事曆';

-- 個人資料（只有本人看得到）與頭像（好友 / 同群組成員看得到）
CREATE TABLE IF NOT EXISTS user_profiles (
  user_id      BIGINT UNSIGNED NOT NULL,
  birthday     DATE            NULL,
  gender       VARCHAR(8)      NOT NULL DEFAULT '' COMMENT 'male / female / other / 空白',
  height_cm    DECIMAL(5,1)    NULL,
  weight_kg    DECIMAL(5,1)    NULL,
  education    VARCHAR(32)     NOT NULL DEFAULT '',
  occupation   VARCHAR(40)     NOT NULL DEFAULT '',
  blood_type   VARCHAR(4)      NOT NULL DEFAULT '',
  bio          VARCHAR(200)    NOT NULL DEFAULT '',
  avatar_file  VARCHAR(80)     NOT NULL DEFAULT '',
  avatar_at    BIGINT          NOT NULL DEFAULT 0 COMMENT '頭像更新時間（ms，給 APP 快取用）',
  updated_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (user_id),
  CONSTRAINT fk_profile_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='會員個人資料';

-- ----------------------------------------------------------
-- VIP 申請（後台審核）
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS vip_requests (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id      BIGINT UNSIGNED NOT NULL,
  note         VARCHAR(200)    NOT NULL DEFAULT '' COMMENT '申請說明',
  status       VARCHAR(10)     NOT NULL DEFAULT 'pending' COMMENT 'pending / approved / rejected',
  review_note  VARCHAR(200)    NOT NULL DEFAULT '',
  created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  reviewed_at  DATETIME(3)     NULL,
  PRIMARY KEY (id),
  KEY idx_status_time (status, created_at),
  KEY idx_user (user_id, created_at),
  CONSTRAINT fk_vip_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='VIP 申請';

-- ----------------------------------------------------------
-- 檢舉 / 申訴（後台處理）
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS reports (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  reporter_id  BIGINT UNSIGNED NOT NULL,
  kind         VARCHAR(10)     NOT NULL COMMENT 'report = 檢舉 / appeal = 申訴',
  target_type  VARCHAR(10)     NOT NULL COMMENT 'user / message / share / group / other',
  target       VARCHAR(100)    NOT NULL DEFAULT '' COMMENT '對象（帳號、群組名稱、物品名稱…）',
  target_user_id BIGINT UNSIGNED NULL COMMENT '對象為使用者時的會員 ID',
  reason       VARCHAR(16)     NOT NULL COMMENT 'copyright / privacy / harass / fraud / other',
  detail       VARCHAR(1000)   NOT NULL DEFAULT '',
  status       VARCHAR(10)     NOT NULL DEFAULT 'pending' COMMENT 'pending / resolved / rejected',
  admin_reply  VARCHAR(500)    NOT NULL DEFAULT '' COMMENT '處理結果說明（提出者看得到）',
  handled_by   BIGINT UNSIGNED NULL,
  created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  handled_at   DATETIME(3)     NULL,
  PRIMARY KEY (id),
  KEY idx_status_time (status, created_at),
  KEY idx_reporter (reporter_id, created_at),
  KEY idx_target_user (target_user_id),
  CONSTRAINT fk_rep_user FOREIGN KEY (reporter_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='檢舉與申訴';

-- ----------------------------------------------------------
-- 管理後台
-- ----------------------------------------------------------
CREATE TABLE IF NOT EXISTS admin_users (
  user_id     BIGINT UNSIGNED NOT NULL,
  role        VARCHAR(16)     NOT NULL DEFAULT 'admin' COMMENT 'super = 可新增管理員 / admin',
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (user_id),
  CONSTRAINT fk_admin_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='管理員（用 APP 會員帳號登入管理後台）';

CREATE TABLE IF NOT EXISTS admin_audit (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  admin_id     BIGINT UNSIGNED NOT NULL,
  action       VARCHAR(32)     NOT NULL,
  target_type  VARCHAR(16)     NOT NULL DEFAULT '',
  target_id    BIGINT UNSIGNED NOT NULL DEFAULT 0,
  detail       VARCHAR(500)    NOT NULL DEFAULT '',
  ip           VARCHAR(45)     NOT NULL DEFAULT '',
  created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_time (created_at),
  KEY idx_target (target_type, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='管理員操作紀錄（保留，不隨帳號刪除）';

CREATE TABLE IF NOT EXISTS vip_logs (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id     BIGINT UNSIGNED NOT NULL,
  action      VARCHAR(8)      NOT NULL COMMENT 'grant / revoke',
  vip_until   DATETIME(3)     NULL,
  admin_id    BIGINT UNSIGNED NULL,
  created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_action_time (action, created_at),
  KEY idx_user (user_id, created_at),
  CONSTRAINT fk_viplog_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='VIP 異動紀錄（統計新增 VIP 用）';
