package com.lifeadmin.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifeadmin.app.i18n.tr

/** APP 功能說明：每個功能一張卡片，點開看使用步驟 */
object Help {
    data class Topic(val icon: String, val title: String, val summary: String, val steps: List<String>)

    val topics: List<Topic>
        get() = listOf(
            Topic(
                "🏠", tr("首頁"), tr("快速掌握快到期、需補貨的物品"),
                listOf(
                    tr("首頁顯示各分類的物品數量與本月購買花費，點分類會直接跳到「物品」頁並篩選該分類。"),
                    tr("「⏰ 即將到期（30 天內）」列出快到期的物品，點一下可看詳細資料。"),
                    tr("「🛒 該補貨了」列出數量低於補貨提醒的物品；「👟 環保鞋底該穿了」可直接按「今天穿了」。"),
                    tr("「📅 今天」與「✅ 未完成的工作」顯示今天的行程與待辦。"),
                    tr("右上角 ⚙ 進入設定，❓ 開啟本說明。")
                )
            ),
            Topic(
                "📦", tr("新增與管理物品"), tr("記錄買了什麼、放在哪裡、何時到期"),
                listOf(
                    tr("到「物品」頁按右下角「＋」新增物品，先選大類別（食物、衣服、鞋子、藥品、電子設備、穿戴物品），再選細類；細類不夠用可以自己新增。"),
                    tr("可填寫品牌、名稱、Size、數量、價格、購買日期 / 地點、製造日期、有效期限、附註。"),
                    tr("按相機圖示可拍照或從相簿選照片，照片會自動轉正並縮小。"),
                    tr("「存放位置」可以附照片，也能快速選用之前用過的位置，找東西更方便。"),
                    tr("「補貨提醒」填一個數量，剩餘數量低於它時會提醒你補貨。"),
                    tr("物品頁上方可依分類、狀態（使用中 / 已結束等）篩選與搜尋；點物品進入詳細頁，右上角可編輯或刪除。")
                )
            ),
            Topic(
                "✋", tr("使用物品與使用方式"), tr("用完即消失、可使用 N 次、可重複使用"),
                listOf(
                    tr("新增物品時選「使用方式」："),
                    tr("・用完即消失：每次使用扣數量，例如零食、飲料。"),
                    tr("・可使用 N 次：一份可以用很多次，例如奶粉一罐 40 匙；使用時會扣次數。"),
                    tr("・可重複使用：狀態顯示「使用中」與剩餘數量，例如衣服、電子設備；1 個不再使用時按「✔ 使用完畢」，數量減 1，數量歸零就移到「已結束」。"),
                    tr("在物品詳細頁按「使用一次」或「使用多份」記錄使用（可重複使用的物品沒有這兩個按鈕）。"),
                    tr("「可使用 N 次」的物品可以按「✔ 已使用完」，剩餘數量與所有批次會歸零並移到「已結束」；之後補貨會自動恢復使用中。"),
                    tr("按右上角「⋮」可標記已用完（可重複使用的物品沒有此項）、已損壞、已丟棄或已送人，標記錯了也能恢復；每個動作都會留下紀錄。")
                )
            ),
            Topic(
                "🛒", tr("補貨與購買紀錄"), tr("每批分開記錄有效期限"),
                listOf(
                    tr("在物品詳細頁按「＋ 補貨 / 新增數量」，填這批的數量、有效期限、購買日期 / 地點 / 價格。"),
                    tr("同一物品會分成多個「庫存批次」，使用時先扣最早到期的那批，物品的有效期限自動顯示最早的一批。"),
                    tr("單一批次可以修改或丟棄。"),
                    tr("物品頁的「🧾 紀錄」可搜尋所有使用 / 補貨紀錄（物品、地點、有效期限、成員），並加總花費。")
                )
            ),
            Topic(
                "⏰", tr("到期與環保鞋底提醒"), tr("到期前 1 個月、1 週、1 天通知"),
                listOf(
                    tr("有設定有效期限的物品，會在到期前 1 個月、1 週、1 天各通知一次；修改日期後會重新計算。"),
                    tr("APP 每 12 小時在背景檢查一次，手機重開機也會繼續。"),
                    tr("鞋類（運動鞋、休閒鞋、皮鞋、靴子）可勾選「環保鞋底」：超過 30 天沒穿會提醒你穿一下，避免鞋底脆化，之後每 30 天提醒一次。"),
                    tr("第一次使用請允許 APP 發送通知；到「設定 → 通知」可以按「立即檢查到期提醒」馬上檢查。")
                )
            ),
            Topic(
                "👕", tr("穿搭"), tr("把衣櫃裡的衣服搭成一套"),
                listOf(
                    tr("「穿搭」分頁會把帽子、上衣、褲 / 裙、鞋子各排成一列，左右滑動挑選；沒有資料的類別不會顯示。"),
                    tr("上方可切換「🧢 帽子」「🧥 加外套」是否加入搭配。"),
                    tr("按「🎲 隨機」讓 APP 幫你隨機搭一套。"),
                    tr("喜歡的組合按「儲存搭配」，之後在「我的搭配」可快速套用或刪除。"),
                    tr("按「今天穿這套」會記錄每件衣物的使用，也算環保鞋有穿到。")
                )
            ),
            Topic(
                "✨", tr("AI 模擬穿搭（VIP）"), tr("用 AI 看這套衣服穿起來的感覺"),
                listOf(
                    tr("在穿搭頁選好衣物後按「✨ AI 模擬穿搭」。非 VIP 會員會出現申請 VIP 的視窗。"),
                    tr("APP 會把選中的衣物（有照片送照片，沒照片送名稱）和個人資訊中的性別、年齡、身高、體重送給 AI，畫出體型相近的虛構模特兒穿上這套衣服。"),
                    tr("不會上傳你本人的照片；建議先到「設定 → 編輯個人資訊」填好身高、體重與性別，結果會更接近。"),
                    tr("每人每天可生成 3 次，生成失敗不扣次數；同一套衣服生成過，再看不扣次數，按「重新生成」才會再扣。"),
                    tr("結果會自動存到手機相簿（Pictures/LifeAdmin），也可在穿搭頁的「🖼 AI 穿搭紀錄」查看以前的紀錄。")
                )
            ),
            Topic(
                "📅", tr("行事曆"), tr("個人與群組的行程、工作待辦"),
                listOf(
                    tr("月曆上會標示行程與物品到期日，點日期可看當天內容。"),
                    tr("按右下角「＋」新增行程，選「行程」或「工作」；工作可以打勾完成。"),
                    tr("「提醒」可選開始時、10 分鐘前、1 小時前、1 天前、1 週前等。"),
                    tr("新增時可選「個人」或某個群組：群組行程所有成員都看得到、都能新增；建立者或群組建立者可修改 / 刪除，「工作」大家都能勾完成。"),
                    tr("不同群組用不同顏色顯示，上方可篩選只看個人或某個群組。")
                )
            ),
            Topic(
                "🤝", tr("好友"), tr("用 QR Code 或帳號加好友"),
                listOf(
                    tr("到「社群」分頁 →「好友」。"),
                    tr("按「我的 QR Code」讓對方掃描，掃描後立即成為好友；QR Code 10 分鐘內有效且只能用一次。"),
                    tr("按「掃描加好友」掃對方的 QR Code；用手機相機掃也會直接開啟 APP。"),
                    tr("也可以按「🔍 用帳號搜尋好友」輸入對方完整帳號送出好友邀請，對方在「好友邀請」接受後成為好友。"),
                    tr("好友看得到你的暱稱與頭像，個人資訊的其他內容只有你自己看得到。")
                )
            ),
            Topic(
                "👨‍👩‍👧", tr("群組與聊天"), tr("家庭、親友、朋友群組與訊息"),
                listOf(
                    tr("在「社群」分頁 →「群組」按右下角「＋」建立群組，選類型（家庭 / 親友 / 朋友 / 其他）並加入好友。"),
                    tr("建立者可以加入 / 移除成員、改名或解散群組；成員可以自行退出。"),
                    tr("點群組可看成員並進入聊天室；點好友可以私訊。「訊息」分頁列出所有對話，有未讀訊息時「社群」分頁會顯示數字。"),
                    tr("APP 關閉時，約每 15 分鐘檢查一次新訊息並通知你。")
                )
            ),
            Topic(
                "🔗", tr("共享物品給群組"), tr("家人一起看庫存、一起記錄使用"),
                listOf(
                    tr("在物品詳細頁按「共享到群組…」，選擇群組；物品資料與照片會分享給群組成員。"),
                    tr("共享中的物品會顯示「🔗 共享中」，可隨時「變更群組」或「停止共享」。"),
                    tr("群組成員到「社群 → 共享物品」點開物品，可以按「➖ 使用」或「➕ 補充」，系統會記錄是誰操作。"),
                    tr("擁有者的手機約 15 分鐘內（或打開物品頁時）會同步這些變動並通知你；雙方都看得到完整的增減紀錄。"),
                    tr("離線時的變動會先記下來，連上網路後自動補送。")
                )
            ),
            Topic(
                "👤", tr("個人資訊與頭像"), tr("暱稱、身高體重、頭像等"),
                listOf(
                    tr("到「設定 → 編輯個人資訊」，可填暱稱、E-Mail、電話、生日（顯示年齡）、性別、身高、體重（顯示 BMI）、血型、學歷、職業、自我介紹。"),
                    tr("個人資訊只有你自己看得到；暱稱與頭像好友和同群組成員看得到。"),
                    tr("頭像可拍照或從相簿選，會自動裁成正方形。"),
                    tr("密碼在「設定 → 安全 → 修改密碼」修改。")
                )
            ),
            Topic(
                "🔐", tr("登入、指紋與離線使用"), tr("指紋快速登入，沒網路也能看物品"),
                listOf(
                    tr("註冊時 E-Mail 必填、電話選填，並須同意服務條款。"),
                    tr("到「設定 → 安全」可設定指紋登入，每個帳號一組，重新設定會取代舊的。"),
                    tr("你的物品資料存在這支手機上；已登入時不需要網路也能查看、新增物品。"),
                    tr("好友、群組、訊息、共享物品需要連上網路。"),
                    tr("密碼連續輸錯多次會暫時鎖定，請稍後再試。")
                )
            ),
            Topic(
                "👑", tr("VIP 會員"), tr("申請 VIP 使用進階功能"),
                listOf(
                    tr("到「設定 → 會員等級」或在穿搭頁按「✨ AI 模擬穿搭」都可以申請 VIP，可填寫申請說明。"),
                    tr("申請後由管理員審核，結果會顯示在「會員等級」，包含 VIP 到期日（或永久）。"),
                    tr("目前 VIP 專屬功能：AI 模擬穿搭。")
                )
            ),
            Topic(
                "🌐", tr("語言切換"), tr("繁體中文 / English"),
                listOf(
                    tr("到「設定 → Language」，或在登入畫面右上角切換語言。"),
                    tr("切換後 APP 會重新啟動並套用新的語言。")
                )
            ),
            Topic(
                "🚩", tr("檢舉 / 申訴"), tr("遇到違規內容或使用者時"),
                listOf(
                    tr("到「設定 → 檢舉 / 申訴」，選擇類型（檢舉或申訴）、對象類型、對象與原因，並說明發生的情況後送出。"),
                    tr("在聊天室右上角、好友清單、群組成員、群組頁與共享物品視窗也都有「檢舉」，會自動帶入對象。"),
                    tr("到「設定 → 我的檢舉紀錄」可查看處理進度與管理員的回覆。"),
                    tr("檢舉人身分不會告知被檢舉人；請勿惡意或不實檢舉。")
                )
            ),
            Topic(
                "📜", tr("服務條款與刪除帳號"), tr("使用規範與帳號刪除"),
                listOf(
                    tr("到「設定 → 服務條款」可隨時查看條款內容；條款更新時，開啟 APP 會請你重新同意。"),
                    tr("設定頁最下方「刪除帳號」可以永久刪除帳號：會先列出會被刪除的資料，勾選「我了解刪除後無法復原」並輸入密碼後才會刪除。"),
                    tr("刪除後伺服器上的會員資料、好友、你建立的群組、共享物品與訊息都會刪除，這支手機上該帳號的物品資料也會一併清除，無法復原。")
                )
            )
        )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(onBack: () -> Unit) {
    val topics = Help.topics
    var open by rememberSaveable { mutableStateOf(setOf<Int>()) }
    val allOpen = open.size == topics.size
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(tr("APP 功能說明")) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } },
            actions = {
                TextButton(onClick = { open = if (allOpen) emptySet() else topics.indices.toSet() }) {
                    Text(if (allOpen) tr("全部收合") else tr("全部展開"))
                }
            }
        )
    }) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(tr("點選下方功能可查看使用方式。"), color = TextSoft, fontSize = 13.sp)
            }
            items(topics.indices.toList()) { i ->
                val t = topics[i]
                val expanded = i in open
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    modifier = Modifier.fillMaxWidth().animateContentSize()
                ) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { open = if (expanded) open - i else open + i }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(t.icon, fontSize = 24.sp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(t.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text(t.summary, color = TextSoft, fontSize = 13.sp)
                            }
                            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = TextSoft)
                        }
                        if (expanded) {
                            HorizontalDivider()
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                var n = 0
                                t.steps.forEach { s ->
                                    // 「・」開頭或以「：」結尾的是說明 / 子項目，不編號
                                    val plain = s.startsWith("・") || s.endsWith("：")
                                    Row {
                                        if (!plain) {
                                            n++
                                            Text("$n.", color = Brand, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.width(24.dp))
                                        } else if (s.startsWith("・")) Spacer(Modifier.width(24.dp))
                                        Text(s, fontSize = 14.sp, lineHeight = 21.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
