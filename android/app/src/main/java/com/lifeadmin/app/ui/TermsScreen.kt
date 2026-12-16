package com.lifeadmin.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifeadmin.app.i18n.tr
import kotlinx.coroutines.launch

/** 服務條款。內容有重大修改時 VERSION + 1（伺服器 currentTermsVersion 也要一起改），舊版會員下次開 APP 需重新同意 */
object Terms {
    const val VERSION = 1
    const val EFFECTIVE = "2026-12-16"

    data class Section(val title: String, val body: String)

    val sections: List<Section>
        get() = listOf(
            Section(
                tr("一、總則"),
                tr("歡迎使用「個人生活管家」（以下稱本服務）。註冊或使用本服務，即表示你已閱讀、理解並同意遵守本條款。若不同意，請勿註冊或使用本服務。本服務得視需要修改本條款，重大修改會在 APP 內通知並請你重新同意。")
            ),
            Section(
                tr("二、禁止侵害他人著作權"),
                tr("你上傳或分享的照片、文字等內容，必須是你自己拍攝 / 創作，或已取得權利人授權。不得未經授權上傳、分享他人受著作權保護的作品（例如他人拍攝的照片、商品官方圖片、文章、插圖）。因侵權所生的法律責任由上傳者自行負擔。")
            ),
            Section(
                tr("三、禁止散布個人隱私資料"),
                tr("不得在訊息、群組、共享物品或任何內容中，未經當事人同意公開或散布他人的個人資料，包括但不限於姓名、電話、地址、身分證字號、照片、行蹤、帳號密碼及其他足以識別個人的資料。")
            ),
            Section(
                tr("四、禁止人身攻擊、騷擾及霸凌"),
                tr("不得對其他使用者進行辱罵、威脅、恐嚇、歧視、性騷擾、跟蹤、惡意排擠或其他任何形式的騷擾與霸凌，也不得重複傳送對方明確表示不想接收的訊息。")
            ),
            Section(
                tr("五、禁止詐騙及違法商品"),
                tr("不得利用本服務從事詐騙、冒用他人身分、散布不實資訊或誘導他人匯款，亦不得刊登、分享或交易任何違法物品，包括但不限於毒品、管制藥品、槍砲彈藥、仿冒品、贓物及其他法律禁止流通的物品。")
            ),
            Section(
                tr("六、使用者上傳內容的授權範圍"),
                tr("你上傳內容的著作權仍屬於你或原權利人。為提供服務，你同意授權本服務在必要範圍內，以非專屬、免費的方式儲存、複製、壓縮及傳送這些內容，僅用於：(1) 顯示給你本人及你選擇分享的好友或群組成員；(2) 備份與系統運作；(3) 你主動使用的功能，例如 AI 模擬穿搭會將選中的衣物照片傳送給 Google Gemini 處理。本服務不會將你的內容用於廣告或出售給第三方。你刪除內容或刪除帳號後，此授權即終止，伺服器上的資料將一併刪除。")
            ),
            Section(
                tr("七、平台移除違規內容的權利"),
                tr("如發現或經檢舉確認內容違反本條款或法律，本服務有權不經事先通知，移除該內容、限制部分功能、暫停或終止該帳號；情節重大或涉及犯罪者，將依法配合司法或主管機關調查。")
            ),
            Section(
                tr("八、使用者申訴及檢舉流程"),
                tr("1. 檢舉：到「設定 → 檢舉 / 申訴」，選擇對象類型（使用者、訊息、共享物品、群組或其他）與違規原因，並描述發生的情況後送出。\n2. 處理：我們會在收到後 7 個工作天內審查，必要時暫時隱藏相關內容；檢舉人身分不會告知被檢舉人。\n3. 結果：審查後依情節採取移除內容、警告、停權等處置。\n4. 申訴：若你的內容被移除或帳號被限制而有異議，可在同一頁面選擇「申訴」並說明理由，我們會重新審查並回覆結果。\n5. 請勿濫用檢舉功能，惡意或不實檢舉亦屬違規。")
            ),
            Section(
                tr("九、帳號刪除"),
                tr("你可以隨時在「設定 → 刪除帳號」永久刪除帳號。刪除後，伺服器上的會員資料、個人資訊、頭像、好友、你建立的群組、共享物品與私訊都會刪除且無法復原；這支手機上該帳號的物品資料也會一併清除。")
            )
        )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TermsScreen(onBack: () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(tr("服務條款")) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            TermsBody()
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun TermsBody() {
    Text(tr("版本 {0}，生效日期 {1}", Terms.VERSION, Terms.EFFECTIVE), color = TextSoft, fontSize = 12.sp)
    Terms.sections.forEach { s ->
        Spacer(Modifier.height(14.dp))
        Text(s.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        Text(s.body, fontSize = 14.sp, lineHeight = 21.sp)
    }
}

/**
 * 已登入會員：若同意過的條款版本比目前舊（包含條款上線前就註冊的會員），跳出視窗請他同意；
 * 不同意只能登出。離線讀不到會員資料時不擋。
 */
@Composable
fun TermsGate(onLogout: () -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    val me by com.lifeadmin.app.data.MeState.me.collectAsState()
    LaunchedEffect(Unit) { if (app.auth.isLoggedIn && me == null) runCatching { app.auth.me() } }
    val m = me ?: return
    if (m.termsCurrent <= 0 || m.termsVersion >= m.termsCurrent) return
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(tr("服務條款已更新")) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(tr("請閱讀並同意服務條款後繼續使用。"), color = Color(0xFF555555))
                TermsBody()
                ErrorText(error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    runCatching { app.auth.acceptTerms(Terms.VERSION) }.onFailure { error = friendlyError(it) }
                    busy = false
                }
            }) { Text(tr("我同意")) }
        },
        dismissButton = { TextButton(onClick = onLogout) { Text(tr("不同意並登出")) } }
    )
}
