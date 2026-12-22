package com.lifeadmin.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifeadmin.app.data.model.Me
import com.lifeadmin.app.data.model.ReportReq
import com.lifeadmin.app.i18n.tr
import kotlinx.coroutines.launch

/** 從任何畫面開啟檢舉頁：LocalOpenReport.current("user", "@帳號") */
val LocalOpenReport = staticCompositionLocalOf<(String, String) -> Unit> { { _, _ -> } }

/** VIP 狀態文字 */
fun vipStatusText(me: Me?): String = when {
    me == null -> ""
    me.vip -> me.vipUntilDate?.let { tr("👑 VIP 會員（到期 {0}）", it) } ?: tr("👑 VIP 會員")
    me.vipPending -> tr("一般會員 · VIP 申請審核中")
    else -> tr("一般會員")
}

/** VIP 說明 / 申請視窗（已 VIP 或審核中只顯示狀態） */
@Composable
fun VipDialog(onDismiss: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val me by com.lifeadmin.app.data.MeState.me.collectAsState()
    LaunchedEffect(Unit) { runCatching { app.auth.me() } }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val m = me
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("👑 VIP 會員")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("VIP 專屬功能：\n• ✨ AI 模擬穿搭（每天 3 次）"))
                when {
                    m == null -> CircularProgressIndicator(Modifier.size(24.dp))
                    m.vip -> Text(vipStatusText(m), fontWeight = FontWeight.Bold, color = Brand)
                    m.vipPending -> Text(tr("已送出申請，請等候審核。審核通過後重新開啟此頁即可使用。"), color = Accent)
                    else -> {
                        Text(tr("送出申請後由管理員審核，通過後即可使用 VIP 功能。"), color = TextSoft, fontSize = 13.sp)
                        OutlinedTextField(note, { note = it.take(200) }, label = { Text(tr("申請說明（選填）")) }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    }
                }
                ErrorText(error)
            }
        },
        confirmButton = {
            if (m != null && !m.vip && !m.vipPending) TextButton(enabled = !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    runCatching { app.auth.requestVip(note) }
                        .onSuccess { context.toast(tr("已送出 VIP 申請")) }
                        .onFailure { error = friendlyError(it) }
                    busy = false
                }
            }) { Text(tr("申請 VIP")) }
            else TextButton(onClick = onDismiss) { Text(tr("好")) }
        },
        dismissButton = { if (m != null && !m.vip && !m.vipPending) TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

/** 刪除帳號：第 1 步說明後果並勾選了解；第 2 步輸入密碼確認 */
@Composable
fun DeleteAccountDialog(onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(1) }
    var understood by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(tr("刪除帳號"), color = Danger) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step == 1) {
                    Text(tr("刪除後將永久移除以下資料，且無法復原："), fontWeight = FontWeight.Bold)
                    Text(
                        tr("• 會員資料、個人資訊與頭像\n• 好友關係、好友邀請\n• 你建立的群組（成員會失去這些群組的訊息、行事曆與共享）\n• 你共享的物品、私訊、VIP 資格\n• 這支手機上此帳號的物品資料、照片與指紋登入設定"),
                        fontSize = 14.sp
                    )
                    Text(tr("其他手機上若也登入此帳號，會被自動登出，但那支手機上的本機物品資料需在該手機登出後手動清除。"), color = TextSoft, fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(understood, { understood = it })
                        Text(tr("我了解刪除後無法復原"))
                    }
                } else {
                    Text(tr("請輸入密碼確認刪除帳號「{0}」。", app.auth.currentAccount ?: ""))
                    PasswordField(password, { password = it }, tr("密碼"))
                    ErrorText(error)
                }
            }
        },
        confirmButton = {
            if (step == 1) TextButton(enabled = understood, onClick = { step = 2 }) { Text(tr("下一步"), color = if (understood) Danger else Color.Gray) }
            else TextButton(enabled = !busy && password.isNotEmpty(), onClick = {
                busy = true; error = null
                scope.launch {
                    val uid = app.auth.currentUserId
                    try {
                        app.auth.deleteAccount(password)
                        runCatching { app.wipeLocalData(uid) }
                        onDeleted()
                    } catch (e: Throwable) {
                        error = friendlyError(e)
                    } finally {
                        busy = false
                    }
                }
            }) { if (busy) CircularProgressIndicator(Modifier.size(18.dp)) else Text(tr("永久刪除"), color = Danger) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(tr("取消")) } }
    )
}

private data class Opt(val code: String, val label: String)

/** 檢舉 / 申訴頁 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportScreen(presetType: String = "", presetTarget: String = "", onBack: () -> Unit, onTerms: () -> Unit, onHistory: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val kinds = listOf(Opt("report", tr("檢舉違規")), Opt("appeal", tr("申訴（對處置結果有異議）")))
    val targets = listOf(
        Opt("user", tr("使用者")), Opt("message", tr("訊息")), Opt("share", tr("共享物品")),
        Opt("group", tr("群組")), Opt("other", tr("其他"))
    )
    val reasons = listOf(
        Opt("copyright", tr("侵害著作權")), Opt("privacy", tr("散布個人隱私資料")), Opt("harass", tr("人身攻擊、騷擾或霸凌")),
        Opt("fraud", tr("詐騙或違法商品")), Opt("other", tr("其他"))
    )
    var kind by rememberSaveable { mutableStateOf("report") }
    var targetType by rememberSaveable { mutableStateOf(presetType.takeIf { t -> targets.any { it.code == t } } ?: "user") }
    var target by rememberSaveable { mutableStateOf(presetTarget.take(100)) }
    var reason by rememberSaveable { mutableStateOf("harass") }
    var detail by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(tr("檢舉 / 申訴")) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } },
            actions = { TextButton(onClick = onHistory) { Text(tr("我的紀錄")) } }
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("我們會在 7 個工作天內審查；檢舉人身分不會告知被檢舉人。"), color = TextSoft, fontSize = 13.sp)
            Dropdown(tr("類型"), kinds, kinds.first { it.code == kind }, { it.label }, { kind = it.code }, Modifier.fillMaxWidth())
            Dropdown(tr("對象類型"), targets, targets.first { it.code == targetType }, { it.label }, { targetType = it.code }, Modifier.fillMaxWidth())
            OutlinedTextField(
                target, { target = it.take(100) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(tr("對象（帳號、群組名稱、物品名稱等）")) }
            )
            Dropdown(tr("原因"), reasons, reasons.first { it.code == reason }, { it.label }, { reason = it.code }, Modifier.fillMaxWidth())
            OutlinedTextField(
                detail, { detail = it.take(1000) }, minLines = 4, modifier = Modifier.fillMaxWidth(),
                label = { Text(tr("說明發生的情況（時間、內容等）")) },
                supportingText = { Text("${detail.length} / 1000") }
            )
            ErrorText(error)
            LoadingButton(tr("送出"), busy, enabled = detail.trim().length >= 5, modifier = Modifier.fillMaxWidth()) {
                busy = true; error = null
                scope.launch {
                    runCatching { app.auth.report(ReportReq(kind, targetType, target.trim(), reason, detail.trim())) }
                        .onSuccess { context.toast(tr("已送出，感謝你的回報")); onHistory() }
                        .onFailure { error = friendlyError(it) }
                    busy = false
                }
            }
            TextButton(onClick = onTerms) { Text(tr("查看服務條款")) }
        }
    }
}

/** 我的檢舉 / 申訴紀錄與處理結果 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportHistoryScreen(onBack: () -> Unit, onNew: () -> Unit) {
    val app = app()
    var list by remember { mutableStateOf<List<com.lifeadmin.app.data.model.MyReport>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { runCatching { app.auth.myReports() }.onSuccess { list = it }.onFailure { error = friendlyError(it) } }
    val reasonLabel = mapOf(
        "copyright" to tr("侵害著作權"), "privacy" to tr("散布個人隱私資料"), "harass" to tr("人身攻擊、騷擾或霸凌"),
        "fraud" to tr("詐騙或違法商品"), "other" to tr("其他")
    )
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(tr("我的檢舉紀錄")) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } },
            actions = { TextButton(onClick = onNew) { Text(tr("＋ 新增")) } }
        )
    }) { pad ->
        val l = list
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                error != null && l == null -> Column(Modifier.padding(16.dp)) { ErrorText(error) }
                l == null -> Loading()
                l.isEmpty() -> EmptyState("📮", tr("還沒有檢舉或申訴紀錄"))
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    l.forEach { r ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Column(Modifier.padding(14.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (r.kind == "appeal") tr("申訴") else tr("檢舉"), fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.width(8.dp))
                                    Text(isoToLocal(r.createdAt).orEmpty(), color = TextSoft, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                    when (r.status) {
                                        "resolved" -> Chip(tr("已處理"), Brand)
                                        "rejected" -> Chip(tr("不成立"), TextSoft)
                                        else -> Chip(tr("審查中"), Warn)
                                    }
                                }
                                if (r.target.isNotBlank()) Text(tr("對象：{0}", r.target), fontSize = 14.sp)
                                Text(tr("原因：{0}", reasonLabel[r.reason] ?: r.reason), fontSize = 14.sp)
                                Text(r.detail, color = TextSoft, fontSize = 13.sp)
                                if (r.reply.isNotBlank()) {
                                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                                    Text(tr("處理結果：{0}", r.reply), color = Brand, fontSize = 14.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
