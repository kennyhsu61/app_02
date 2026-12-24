# 個人生活管家 APP（Android）＋ Go 後端

```
APP_02/
├─ dist/                                     ← 打包好的 APK
│   ├─ LifeAdmin-1.0.0-test-192.168.0.17.apk      測試版（http，連區網 192.168.0.17:8081）
│   ├─ LifeAdmin-1.0.0-release-180.176.144.69.apk 正式版（https，連 180.176.144.69:8444，只信任內建憑證）
│   ├─ LifeAdmin-Console-1.0.0-test-192.168.0.17.apk      管理後台 測試版
│   └─ LifeAdmin-Console-1.0.0-release-180.176.144.69.apk 管理後台 正式版
├─ backend/                                  ← Go API 伺服器
│   ├─ config.yaml          ★ MySQL / Redis / JWT 設定（含密碼，勿外流；範本：config.example.yaml）
│   ├─ sql/schema.sql       ★ MySQL 資料表（life_admin）
│   ├─ certs/               HTTPS 自簽憑證（server.key 為私鑰，不可外流）
│   ├─ uploads/             共享物品的照片
│   ├─ scripts/smoke_test.py 後端整合測試
│   ├─ start-server.bat     Windows 一鍵啟動
│   └─ cmd/{server,migrate,gencert,admin}、internal/{config,storage,security,server}
└─ android/                                  ← Kotlin 原生 APP（Jetpack Compose）
    ├─ app/                 會員 APP（com.lifeadmin.app）
    ├─ admin/               管理後台 APP（com.lifeadmin.admin，用有管理權限的會員帳號登入）
    ├─ tools/i18n/          英文翻譯：en.tsv → gen_en.py 產生 En.kt；check_tr.py 找出尚未翻譯的字串
    ├─ gradle.properties    ★ API 位址
    ├─ keystore/release.jks  正式版簽章金鑰（請備份！遺失將無法更新 APP）
    └─ keystore.properties   簽章密碼（勿提交到 Git）
```

## 一、啟動後端

1. 複製 `config.example.yaml` 為 `config.yaml`，填入 MySQL / Redis 密碼與 JWT 金鑰。資料庫名稱 `life_admin`，建立資料表：
   ```bash
   cd backend
   go run ./cmd/migrate -config config.yaml -create-db sql/schema.sql
   ```
2. Redis 與 APP_01 共用 Docker 容器 `gm-redis`，key 前綴 `la:`（APP_01 是 `gm:`），互不干擾。
3. 啟動：雙擊 `backend/start-server.bat`，或
   ```bash
   go run ./cmd/server -config config.yaml      # 或 bin/life-api.exe / bin/life-api-linux
   ```
   - HTTP `:8081`（測試版 APP）、HTTPS `:8444`（正式版 APP）。APP_01 使用 8080 / 8443，兩者可同時執行。
   - 正式版要從外網連線，路由器需把 **8444** 轉到這台電腦。
4. 檢查：`curl http://localhost:8081/healthz`
5. 整合測試（會建立 2 個 `t_xxxxxx_a/b` 測試帳號）：`python scripts/smoke_test.py`
6. **既有資料庫升級**（2026-12-16 版新增 VIP / 服務條款 / 檢舉）：只需執行一次
   ```bash
   go run ./cmd/migrate -config config.yaml sql/migrate_002_vip_terms_reports.sql sql/schema.sql
   ```
   2026-12-23 版新增管理後台，再執行一次：
   ```bash
   go run ./cmd/migrate -config config.yaml sql/migrate_003_admin.sql sql/schema.sql
   ```
7. 指令版管理工具（管理後台 APP 也能做大部分操作；**設定管理員只能用這個**）：
   ```bash
   go run ./cmd/admin -config config.yaml vip-requests              # 待審核的 VIP 申請
   go run ./cmd/admin -config config.yaml vip-approve <帳號> [天數]  # 核准（天數省略 = 永久）
   go run ./cmd/admin -config config.yaml vip-reject <帳號> [原因]   # 退回
   go run ./cmd/admin -config config.yaml vip-revoke <帳號>          # 取消 VIP
   go run ./cmd/admin -config config.yaml vip-list                  # 目前的 VIP
   go run ./cmd/admin -config config.yaml reports [all]             # 待處理（或全部）檢舉 / 申訴
   go run ./cmd/admin -config config.yaml report-done <編號> [rejected]
   go run ./cmd/admin -config config.yaml users <關鍵字>              # 搜尋會員
   go run ./cmd/admin -config config.yaml admin-grant <帳號> [super]  # 設為管理後台帳號
   go run ./cmd/admin -config config.yaml admin-revoke <帳號>         # 取消管理權限
   go run ./cmd/admin -config config.yaml admin-list                 # 目前的管理員（kenny = super）
   ```

> Windows 上 Go 若出現 `Access is denied`（寫入 `C:\Program Files\Go`），請先設定
> `set GOPATH=%USERPROFILE%\go`（`start-server.bat` 已處理）。

## 二、APP 連線設定與打包

編輯 `android/gradle.properties` 的 `API_BASE_URL_DEBUG` / `API_BASE_URL_RELEASE` 後重新打包：

```powershell
$env:JAVA_HOME="d:\AI Code\Cluade\APP_01\_toolchain\jdk\jdk-17.0.21+9"
$env:ANDROID_HOME="d:\AI Code\Cluade\APP_01\_toolchain\sdk"
cd android
.\gradlew.bat assembleDebug assembleRelease     # 會同時打包會員 APP（app）與管理後台（admin）
```

新增或修改畫面上的中文字串後，更新英文翻譯：
```bash
cd android
python tools/i18n/check_tr.py     # 列出還沒翻譯的字串 → 加到 tools/i18n/en.tsv（中文<TAB>英文）
python tools/i18n/gen_en.py       # 重新產生 app/.../i18n/En.kt
```

更換伺服器 IP 時要重新產生憑證並放進 APP：
```bash
go run ./cmd/gencert -hosts <新IP>,192.168.0.17,127.0.0.1 -out certs -days 3650
copy certs\server.crt ..\android\app\src\main\res\raw\server_cert.crt
```
並修改 `android/app/src/main/res/xml/network_security_config.xml` 的 IP。管理後台的憑證與設定在 `android/admin/src/main/res/` 下，要一起換。

## 三、功能對照

| # | 需求 | 實作 |
|---|---|---|
| 1 | 紀錄購買物品，大類別 + 細類 | 食物 / 衣服 / 鞋子 / 藥品 / 電子設備 / 穿戴物品；細類預設（茶、咖啡、肉類…），可自行新增 |
| 2 | 品牌、名稱、照片、Size、購買/製造/有效時間、數量、購買地點、附註 | 全部支援，另加「存放位置」（可附照片，並可快速選用之前用過的位置）「價格」「補貨提醒數量」 |
| 3 | 使用紀錄、消耗 / 多次 / 重複使用、損壞丟棄 | 三種使用方式：**用完即消失**（扣數量）、**可使用 N 次**（如奶粉一罐 40 匙）、**可重複使用**（顯示「使用中 · 剩 N」，沒有「使用一次」按鈕；按「✔ 使用完畢」= 1 個單位使用結束、數量 -1，歸零移到已結束）；可標記已用完 / 損壞 / 丟棄 / 送人，也可恢復；每次動作都有紀錄 |
| 4 | 到期前 1 個月、1 週、1 天通知；環保鞋底每月提醒 | 背景每 12 小時檢查（關機重開也會繼續）；同一級距只通知一次，改了日期會重新計算。環保鞋底：超過 30 天沒穿就提醒，之後每 30 天一次 |
| 5 | 物品存手機 SQLite，離線可用 | 每個帳號一個 `life_<id>.db`；已登入時開啟 APP 不需網路（有設定指紋則以指紋在本機解鎖） |
| 6 | 拍照或選手機照片 | 照片自動轉正、縮小後存在 APP 私有目錄 |
| 7 | 個人行事曆、安排工作 | 月曆（標示行程與物品到期日）、行程 / 工作待辦（可打勾完成）、提前提醒 |
| 14 | 補貨時記錄新的有效期限，可記錄與搜尋 | 物品頁「＋ 補貨」可填這批的數量、有效期限、購買日期 / 地點 / 價格；同一物品分「庫存批次」管理，使用時先扣最早到期的，物品有效期限自動取最早的一批；可修改或丟棄單一批次。物品頁「🧾 紀錄」可搜尋所有使用 / 補貨紀錄（物品、地點、有效期限、成員），並加總花費 |
| 15 | 共享成員可增減共享物品，系統記錄是誰 | 共享物品詳情有「➖ 使用」「➕ 補充」；伺服器立即更新快照並記錄成員，擁有者手機約 15 分鐘內（或打開物品頁時）同步套用並通知；成員與擁有者都看得到完整增減紀錄 |
| 16 | 社群共用行事曆 | 行事曆新增時可選「個人」或某個群組；群組成員都看得到、都能新增，建立者或群組建立者可修改 / 刪除，「工作」大家都能勾完成；依群組顯示顏色並可篩選；群組行程也會提醒 |
| 17 | 「可使用 N 次」的物品可直接標記「已使用完」 | 物品頁「✔ 已使用完」：剩餘數量 / 次數與所有批次歸零、移到「已結束」並留下紀錄；之後補貨會自動恢復使用中 |
| 18 | 個人資訊與頭像 | 設定 →「編輯個人資訊」：暱稱、E-Mail、電話、生日（顯示年齡）、性別、身高、體重（顯示 BMI）、血型、學歷、職業、自我介紹（只有本人看得到）；頭像可拍照或選照片（裁成正方形 512px），好友與同群組成員看得到 |
| 19 | 語言切換（繁體中文 / English） | 設定頁或登入畫面右上角切換，APP 會重新啟動套用 |
| 20 | AI 模擬穿搭（👑 VIP 專屬） | 穿搭頁「✨ AI 模擬穿搭」，非 VIP 會顯示申請視窗：把目前選的衣物（有照片送照片、沒照片送名稱）和個人資料中的性別、年齡、身高、體重送給 Google Gemini，畫出體型相近的虛構模特兒穿上這套衣服；**不傳本人照片**。每人每天 3 次、全站每天 20 次（生成失敗不扣次數），同一套生成過重看不扣次數。每張結果自動存到手機相簿（Pictures/LifeAdmin，Android 10 以上），並記錄在 APP 的「🖼 AI 穿搭紀錄」（依帳號存在本機，保留到自行刪除，可看當時穿了哪幾件、再存到相簿或刪除）。需在伺服器設定 `ai.gemini_api_key`（或環境變數 `GEMINI_API_KEY`）才會啟用，每張約 US$0.04 |
| 21 | VIP 會員 | 設定 →「會員等級」或穿搭頁申請 VIP（可填說明），由管理員用 `cmd/admin` 審核；可設定到期天數或永久 |
| 22 | 刪除帳號 | 設定頁最下方「刪除帳號」：先列出會刪除的資料並勾選「我了解刪除後無法復原」，再輸入密碼確認。伺服器刪除會員、個人資訊、頭像、好友、自己建立的群組、共享物品與照片、私訊、登入紀錄並登出所有裝置；手機上該帳號的物品資料庫與照片也一併清除 |
| 23 | 服務條款 | 註冊時須勾選同意；設定頁可隨時查看。內容：總則、禁止侵害著作權、禁止散布個人隱私、禁止人身攻擊騷擾霸凌、禁止詐騙及違法商品、上傳內容授權範圍、平台移除違規內容權利、申訴及檢舉流程、帳號刪除。條款改版時（APP `Terms.VERSION` 與伺服器 `currentTermsVersion` 一起 +1），舊版會員開 APP 會被要求重新同意，不同意只能登出 |
| 24 | 檢舉 / 申訴 | 設定 →「檢舉 / 申訴」：選類型（檢舉 / 申訴）、對象類型、對象、原因（著作權、隱私、騷擾霸凌、詐騙違法、其他）並說明，存入 `reports` 表供後台處理（每人每天 10 次）。聊天室右上角、好友清單、群組成員、群組頁、共享物品視窗都有「檢舉」可直接帶入對象；「我的檢舉紀錄」可看處理進度與管理員回覆 |
| 25 | 管理後台 APP | 獨立安裝（`LifeAdmin-Console-*.apk`），用具管理權限的會員帳號登入；畫面禁止截圖。**總覽**：總會員 / VIP / 群組 / 系統總物品數、今日新增與活躍、待審 VIP 與待處理檢舉、帳號與群組查詢。**會員**：搜尋（帳號、暱稱、E-Mail、ID）與篩選（VIP、VIP 待審、封鎖中、管理員），會員詳細（註冊日期、最後登入、VIP 狀態、群組狀態、好友、物品數、檢舉次數、IP、最近登入紀錄），給予 / 取消 VIP、修改會員密碼（可產生隨機密碼，修改後登出該會員所有裝置並解除登入鎖定；管理員帳號只有 super 能改）、封鎖 / 解除（封鎖會立即登出所有裝置）、管理員註記。**VIP 申請審核**（可選 30 / 90 / 365 天、永久或自訂）。**統計**：每日 / 每週 / 每月的新增會員、登入次數、重複登入會員（同期間登入 ≥2 次）、活躍與回訪會員、新增 VIP，含趨勢圖與明細。**檢舉 / 申訴**：檢視、標記已處理 / 不成立並回覆提出者、直接封鎖被檢舉帳號。所有管理操作都記錄在「管理員操作紀錄」 |
| 26 | APP 功能說明 | 首頁右上角「❓」或設定 → 關於 →「📖 APP 功能說明」：依功能分卡片（首頁、物品、使用方式、補貨與紀錄、到期與環保鞋底提醒、穿搭、AI 模擬穿搭、行事曆、好友、群組與聊天、共享物品、個人資訊、登入與離線、VIP、語言、檢舉 / 申訴、服務條款與刪除帳號），點開看操作步驟，可全部展開 / 收合；中英文皆有 |
| 8 | 會員登入、指紋登入（一組）、E-Mail 必填、電話選填 | Argon2id 密碼雜湊 + PoW 防機器人 + 失敗鎖定；指紋金鑰存手機安全硬體，每帳號一組（重新設定會取代舊的）；可修改會員資料與密碼 |
| 9 | 分享給其他會員、組群組 | 群組類型：家庭 / 親友 / 朋友 / 其他；建立者可加入/移除成員、改名、解散；成員可退出 |
| 10 | 指定物品分享給群組，存 MySQL，擁有者可隨時停止 | 物品頁「共享到群組」→ 上傳快照（含照片）到 MySQL；可變更群組或停止共享；物品數量變動會自動同步；離線時記下來，連線後補送 |
| 11 | 衣物搭配頁（帽子、上衣、褲/裙、鞋，左右滑動，可加外套，沒資料不顯示） | 「穿搭」分頁；可切換帽子 / 外套、隨機搭配、儲存搭配、「今天穿這套」（會記錄使用，也算環保鞋有穿到） |
| 12 | QR Code 加好友、好友清單 | QR Code（10 分鐘有效、一次一組）掃描即成為好友；也能用帳號搜尋送出好友邀請；用手機相機掃也會直接開啟 APP |
| 13 | 發訊息給好友與群組 | 群組聊天、好友私訊、未讀數；APP 關閉時約每 15 分鐘檢查新訊息並通知 |

## 四、API 一覽（統一格式 `{"code":0,"message":"ok","data":{}}`）

| 方法 | 路徑 | 說明 |
|---|---|---|
| POST | `/api/v1/auth/pow-challenge` | 防機器人挑戰 |
| POST | `/api/v1/auth/register` | 註冊 `{account,password,email,phone?,nickname?,device_id,pow_id,pow_solution}` |
| POST | `/api/v1/auth/login` | 帳密登入 |
| POST | `/api/v1/auth/biometric/challenge`、`/biometric/login` | 指紋登入 |
| POST | `/api/v1/auth/refresh`、`/auth/logout` | 換發 Token / 登出 |
| GET/PATCH | `/api/v1/me` | 會員資料（E-Mail、電話、暱稱） |
| POST | `/api/v1/me/password` | 修改密碼（其他裝置會被登出） |
| PUT | `/api/v1/me/profile` | 更新個人資料（生日、性別、身高、體重、血型、學歷、職業、自我介紹；只有本人看得到） |
| PUT / DELETE | `/api/v1/me/avatar` | 上傳（Base64 JPEG/PNG，≤512KB）/ 移除頭像 |
| GET | `/api/v1/users/{id}/avatar` | 下載頭像（本人、好友、同群組成員才看得到，其餘一律 404） |
| GET | `/api/v1/outfit/tryon/quota` | AI 模擬穿搭是否啟用、今天剩餘次數 |
| POST | `/api/v1/outfit/tryon` | 生成 AI 模擬穿搭圖（VIP 限定；1～6 件衣物，回傳 Base64 圖片） |
| DELETE | `/api/v1/me` | 刪除帳號（body：`password`），永久刪除伺服器上所有資料並登出所有裝置 |
| POST | `/api/v1/me/vip-request` | 申請 VIP（同時只能有一筆待審） |
| POST | `/api/v1/me/terms` | 同意目前版本的服務條款 |
| POST | `/api/v1/reports` | 檢舉 / 申訴 |
| GET | `/api/v1/reports/mine` | 我的檢舉紀錄與處理結果 |
| POST | `/api/v1/me/stats` | APP 回報本機物品數（只有數量，供後台統計） |
| GET | `/api/v1/admin/me`、`/admin/overview` | 管理員資訊 / 總覽（以下 `/admin/*` 皆需在 `admin_users`） |
| GET | `/api/v1/admin/users?q=&filter=&page=`、`/admin/users/{id}` | 會員查詢 / 詳細 |
| POST / PUT | `/api/v1/admin/users/{id}/vip`、`/block`、`/note`、`/password` | 給予或取消 VIP / 封鎖或解除 / 註記 / 修改會員密碼 |
| GET / POST | `/api/v1/admin/vip-requests`、`/admin/vip-requests/{id}` | VIP 申請列表 / 核准或退回 |
| GET | `/api/v1/admin/groups?q=`、`/admin/groups/{id}` | 群組查詢 / 詳細 |
| GET | `/api/v1/admin/stats?period=day\|week\|month` | 統計 |
| GET / POST | `/api/v1/admin/reports`、`/admin/reports/{id}` | 檢舉列表 / 處理 |
| GET | `/api/v1/admin/audit` | 管理員操作紀錄 |
| GET/POST/DELETE | `/api/v1/biometric/credentials…` | 指紋設定 |
| GET / DELETE | `/api/v1/friends`、`/friends/{id}` | 好友清單 / 刪除 |
| POST | `/api/v1/friends/invite`、`/friends/invite/accept` | 產生 QR Code / 掃描加好友 |
| GET | `/api/v1/users/search?account=` | 以完整帳號搜尋 |
| GET/POST | `/api/v1/friend-requests`、`/friend-requests/{id}/{accept\|reject\|cancel}` | 好友邀請 |
| GET/POST | `/api/v1/groups` | 群組清單 / 建立 |
| GET/PATCH/DELETE | `/api/v1/groups/{id}` | 群組詳情 / 修改 / 解散 |
| POST / DELETE | `/api/v1/groups/{id}/members`、`/members/{uid}` | 加入 / 移除（退出）成員 |
| GET | `/api/v1/shares?group_id=&category=` | 我看得到的共享物品 |
| GET | `/api/v1/shares/mine` | 我共享出去的物品 |
| PUT / DELETE | `/api/v1/shares/{uuid}` | 共享（含照片）/ 停止共享 |
| GET | `/api/v1/shares/{id}/photo` | 共享照片（需為擁有者或同群組） |
| GET / POST | `/api/v1/shares/{id 或 uuid}/logs` | 增減紀錄 / 成員使用或補充 `{action: use\|restock, amount, expiry_date?, note?}` |
| GET | `/api/v1/shares/pending` | 擁有者尚未套用的成員增減 |
| POST | `/api/v1/shares/pending/ack` | 擁有者回報已套用 `{ids}` |
| GET / POST | `/api/v1/group-events?from=&to=` | 群組共用行事曆（毫秒時間） / 新增 |
| PATCH / DELETE | `/api/v1/group-events/{id}` | 修改（或只改 `done`）/ 刪除 |
| GET | `/api/v1/conversations`、`/api/v1/unread` | 對話清單 / 未讀 |
| GET/POST | `/api/v1/messages` | 讀取（`conv=g:1` 或 `u:1:2`，`after` / `before`）/ 傳送 |
| POST | `/api/v1/conversations/read` | 標記已讀 |

## 五、安全注意事項

- `backend/config.yaml`、`certs/server.key`、`android/keystore*` 含密碼或私鑰，勿外流（已加入 `.gitignore`）。
- MySQL 主機在公網，建議在防火牆只允許後端主機 IP 連 3306，並為此 APP 建立只有 `life_admin` 權限的帳號。
- 共享物品照片存在 `backend/uploads/`，搬移伺服器時要一起搬。

### 已實作的防護

| 位置 | 防護 |
|---|---|
| 服務端 | 明文 HTTP（8081）只接受區網 / 本機來源（依實際連線 IP 判斷，偽造 `X-Forwarded-For` 無效）；外網一律走 HTTPS 8444 |
| 服務端 | 每位使用者 API 總量限流 600 次/分；登入、註冊、驗證碼、訊息等另有個別限流（Redis 故障時拒絕） |
| 服務端 | 上傳照片需能解析為 JPEG/PNG，尺寸 1–6000 px（擋偽裝檔頭的惡意檔案） |
| 服務端 | 參數化 SQL、群組/訊息/共享/照片皆驗證權限、Argon2id + PoW + 失敗鎖定、Refresh Token 輪替與重用偵測、TLS ≥ 1.2、安全標頭 |
| APP | Access Token 只送給自家 API 主機（同 scheme/host/port） |
| APP | 通知點開的頁面需帶本機隨機驗證碼，其他 APP 偽造的 Intent 不接受 |
| APP | 好友邀請連結需使用者確認後才接受 |
| APP | 設定指紋後，APP 在背景超過 5 分鐘回來需重新驗證指紋 |
| APP | Token 存 EncryptedSharedPreferences、指紋金鑰在安全硬體、`allowBackup=false`、正式版憑證釘選 |

### 建議（需手動處理）

- MySQL 連線目前 `tls=skip-verify`，建議改用 CA 驗證，並以防火牆限制 3306 來源。
- `config.yaml` 檔案權限只給執行服務的帳號讀取。
- 測試版 APK（debuggable、明文 HTTP）僅限區網測試，勿對外散佈。
- 手機本機資料庫與照片未加密；若手機可能遺失 / 被 root，可考慮 SQLCipher。
