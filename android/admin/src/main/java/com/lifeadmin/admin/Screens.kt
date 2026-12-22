package com.lifeadmin.admin

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch

// ==========================================================
//  登入
// ==========================================================

@Composable
fun LoginScreen(onLoggedIn: () -> Unit) {
    val app = admin()
    val scope = rememberCoroutineScope()
    var account by rememberSaveable { mutableStateOf(app.tokens.lastAccount) }
    var password by remember { mutableStateOf("") }
    var stage by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    fun submit() {
        if (stage != null || account.isBlank() || password.isEmpty()) return
        error = null
        scope.launch {
            try {
                app.api.login(account, password) { stage = it }
                app.tokens.lastAccount = account.trim().lowercase()
                onLoggedIn()
            } catch (e: Throwable) {
                error = errText(e)
            } finally {
                stage = null
            }
        }
    }
    Column(Modifier.fillMaxSize().imePadding().padding(28.dp), verticalArrangement = Arrangement.Center) {
        Text("🛡", fontSize = 48.sp)
        Text("生活管家 管理後台", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Navy)
        Text("使用 APP 會員帳號登入（需具備管理權限）", color = Soft, fontSize = 13.sp)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(account, { account = it.take(20) }, label = { Text("帳號") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(password, { password = it.take(64) }, label = { Text("密碼") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { submit() }))
        error?.let { Text(it, color = Bad, modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(16.dp))
        Button(onClick = ::submit, enabled = stage == null && account.isNotBlank() && password.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text(stage ?: "登入")
        }
        Spacer(Modifier.height(12.dp))
        Text("伺服器：${BuildConfig.API_BASE_URL}", color = Soft, fontSize = 12.sp)
    }
}

// ==========================================================
//  主畫面：總覽 / 會員 / 統計 / 檢舉
// ==========================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(nav: NavHostController, onLogout: () -> Unit) {
    val app = admin()
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var me by remember { mutableStateOf<AdminMe?>(null) }
    var confirmLogout by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        runCatching { app.api.require { me() } }.onSuccess { me = it }.onFailure {
            if ((it as? ApiException)?.code == CODE_FORBIDDEN) { app.api.logout(); onLogout() }
        }
    }
    val titles = listOf("總覽", "會員", "統計", "檢舉 / 申訴")
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Column { Text(titles[tab]); me?.let { Text("@${it.account} · ${if (it.role == "super") "超級管理員" else "管理員"}", fontSize = 12.sp, color = Soft) } } },
                actions = { TextButton(onClick = { confirmLogout = true }) { Text("登出") } }
            )
        },
        bottomBar = {
            NavigationBar {
                listOf("📊" to "總覽", "👤" to "會員", "📈" to "統計", "🚩" to "檢舉").forEachIndexed { i, (icon, label) ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text(icon, fontSize = 20.sp) }, label = { Text(label) })
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> OverviewTab(nav) { tab = it }
                1 -> UsersList(nav, "", "all")
                2 -> StatsTab()
                else -> ReportsTab(nav)
            }
        }
    }
    if (confirmLogout) AlertDialog(
        onDismissRequest = { confirmLogout = false },
        title = { Text("登出管理後台？") },
        confirmButton = { TextButton(onClick = { confirmLogout = false; scope.launch { app.api.logout(); onLogout() } }) { Text("登出", color = Bad) } },
        dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } }
    )
}

@Composable
private fun OverviewTab(nav: NavHostController, goTab: (Int) -> Unit) {
    val app = admin()
    var query by rememberSaveable { mutableStateOf("") }
    Load(Unit, { app.api.require { overview() } }) { o, reload ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            Section("帳號與群組查詢")
            OutlinedTextField(query, { query = it.take(50) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("輸入帳號、暱稱、E-Mail、會員 ID 或群組名稱") })
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { nav.navigate(R2.users(query.trim())) }, modifier = Modifier.weight(1f)) { Text("🔍 查會員") }
                OutlinedButton(onClick = { nav.navigate(R2.groups(query.trim())) }, modifier = Modifier.weight(1f)) { Text("🔍 查群組") }
            }

            Section("總資訊", action = { TextButton(onClick = reload) { Text("重新整理") } })
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("總會員", o.usersTotal, "封鎖中 ${o.usersBlocked}", modifier = Modifier.weight(1f)) { nav.navigate(R2.users()) }
                StatTile("VIP 會員", o.vipTotal, "本月新增 ${o.vipNewMonth}", Gold, Modifier.weight(1f)) { nav.navigate(R2.users(filter = "vip")) }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("總群組", o.groupsTotal, "成員人次 ${o.groupMembersTotal}", modifier = Modifier.weight(1f)) { nav.navigate(R2.groups()) }
                StatTile("系統總物品", o.itemsTotal, "${o.itemsReportingUsers} 位會員回報 · 共享 ${o.sharedItemsTotal}", Good, Modifier.weight(1f))
            }
            Text("※ 物品存在會員手機，總數為各 APP 回報的數量（只回報數量，不含內容）", color = Soft, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))

            Section("今日")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("新增會員", o.usersNewToday, "本週 ${o.usersNewWeek} · 本月 ${o.usersNewMonth}", modifier = Modifier.weight(1f))
                StatTile("活躍會員", o.activeToday, "登入 ${o.loginsToday} 次", modifier = Modifier.weight(1f))
            }

            Section("待處理")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("VIP 申請", o.vipPending, "點此審核", if (o.vipPending > 0) WarnC else Navy, Modifier.weight(1f)) { nav.navigate(R2.VIP) }
                StatTile("檢舉 / 申訴", o.reportsPending, "點此處理", if (o.reportsPending > 0) Bad else Navy, Modifier.weight(1f)) { goTab(3) }
            }
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = { nav.navigate(R2.AUDIT) }) { Text("📝 管理員操作紀錄") }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ==========================================================
//  會員列表 / 查詢
// ==========================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsersPage(nav: NavHostController, q: String, filter: String) {
    Scaffold(topBar = { TopAppBar(title = { Text("會員查詢") }, navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("‹ 返回") } }) }) { pad ->
        Box(Modifier.padding(pad)) { UsersList(nav, q, filter) }
    }
}

@Composable
fun UsersList(nav: NavHostController, initialQ: String, initialFilter: String) {
    val app = admin()
    var q by rememberSaveable { mutableStateOf(initialQ) }
    var applied by rememberSaveable { mutableStateOf(initialQ) }
    var filter by rememberSaveable { mutableStateOf(initialFilter) }
    val list = remember { mutableStateListOf<UserRow>() }
    var page by remember { mutableIntStateOf(1) }
    var total by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    suspend fun load(p: Int) {
        loading = true; error = null
        runCatching { app.api.require { users(applied, filter, p) } }
            .onSuccess { r -> if (p == 1) list.clear(); list.addAll(r.items); total = r.total; page = p }
            .onFailure { error = errText(it) }
        loading = false
    }
    LaunchedEffect(applied, filter) { load(1) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(q, { q = it.take(50) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            placeholder = { Text("帳號 / 暱稱 / E-Mail / ID") },
            trailingIcon = { TextButton(onClick = { applied = q.trim() }) { Text("搜尋") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { applied = q.trim() }))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("all" to "全部", "vip" to "👑 VIP", "vip_pending" to "VIP 待審", "blocked" to "⛔ 封鎖中", "admin" to "🛡 管理員").forEach { (k, v) ->
                FilterChip(filter == k, { filter = k }, label = { Text(v) })
            }
        }
        Text("共 $total 位", color = Soft, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
        error?.let { Text(it, color = Bad, modifier = Modifier.padding(horizontal = 14.dp)) }
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { u -> UserCard(u) { nav.navigate(R2.user(u.id)) } }
            item {
                if (loading) Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else if (list.size < total) TextButton(onClick = { scope.launch { load(page + 1) } }, modifier = Modifier.fillMaxWidth()) { Text("載入更多") }
                else if (list.isEmpty()) Text("沒有符合的會員", color = Soft, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

@Composable
private fun UserCard(u: UserRow, onClick: () -> Unit) {
    WhiteCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(u.display, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text("@${u.account}", color = Soft, fontSize = 13.sp, maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (u.admin) Tag("管理員", Navy)
            if (u.vip) Tag("VIP", Gold) else if (u.vipPending) Tag("VIP 待審", WarnC)
            if (u.blocked) Tag("封鎖", Bad)
        }
        Text("#${u.id} · 註冊 ${fmtDate(u.createdAt)} · 最後登入 ${fmtTime(u.lastLoginAt)} · 群組 ${u.groups}", color = Soft, fontSize = 12.sp)
    }
}

// ==========================================================
//  會員詳細：VIP、封鎖、註記
// ==========================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserDetailScreen(id: Long, nav: NavHostController) {
    val app = admin()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<String?>(null) } // vip / revoke / block / unblock / note / password
    var pwDone by remember { mutableStateOf<Pair<String, Int>?>(null) } // 新密碼, 登出裝置數
    var reloadKey by remember { mutableIntStateOf(0) }
    fun act(block: suspend () -> Unit, done: String) {
        scope.launch {
            runCatching { block() }.onSuccess { context.toast(done); reloadKey++ }.onFailure { context.toast(errText(it)) }
        }
    }
    Scaffold(topBar = { TopAppBar(title = { Text("會員資料") }, navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("‹ 返回") } }) }) { pad ->
        Box(Modifier.padding(pad)) {
            Load(id to reloadKey, { app.api.require { user(id) } }) { d, _ ->
                val u = d.user
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
                    Spacer(Modifier.height(6.dp))
                    WhiteCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(u.display, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (u.admin) Tag("管理員", Navy)
                            if (u.vip) Tag("VIP", Gold)
                            if (u.blocked) Tag("封鎖中", Bad) else Tag("正常", Good)
                        }
                        Text("@${u.account} · 會員 #${u.id}", color = Soft)
                        Spacer(Modifier.height(8.dp))
                        KV("E-Mail", u.email)
                        KV("電話", d.phone)
                        KV("註冊日期", fmtTime(u.createdAt))
                        KV("最後登入", fmtTime(u.lastLoginAt))
                        KV("近 30 天登入", "${d.logins30d} 次")
                        KV("VIP 狀態", vipText(u.vip, u.vipUntil) + if (u.vipPending) "（有待審申請）" else "")
                        KV("群組", "${d.groups.size} 個（建立 ${d.groups.count { it.owner }} 個）")
                        KV("好友", "${d.friends} 位")
                        KV("物品", "${d.itemCount} 件（回報於 ${fmtTime(d.itemCountAt)}）· 共享 ${d.sharedItems} 件")
                        KV("檢舉", "提出 ${d.reportsBy} 件 · 被檢舉 ${d.reportsAgainst} 件")
                        KV("註冊 IP", d.registerIp)
                        KV("最後登入 IP", d.lastLoginIp)
                        if (u.blocked) {
                            KV("封鎖時間", fmtTime(d.blockedAt))
                            KV("封鎖原因", d.blockReason)
                        }
                    }

                    Section("管理操作")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { dialog = "vip" }, modifier = Modifier.weight(1f)) { Text(if (u.vip) "👑 調整 VIP" else "👑 給予 VIP") }
                        if (u.vip) OutlinedButton(onClick = { dialog = "revoke" }, modifier = Modifier.weight(1f)) { Text("取消 VIP") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (u.blocked) OutlinedButton(onClick = { dialog = "unblock" }, modifier = Modifier.weight(1f)) { Text("解除封鎖") }
                        else if (!u.admin) OutlinedButton(onClick = { dialog = "block" }, modifier = Modifier.weight(1f)) { Text("⛔ 封鎖帳號", color = Bad) }
                        OutlinedButton(onClick = { dialog = "note" }, modifier = Modifier.weight(1f)) { Text("📝 註記") }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { dialog = "password" }, modifier = Modifier.fillMaxWidth()) { Text("🔑 修改會員密碼") }

                    Section("管理員註記（會員看不到）")
                    WhiteCard { Text(d.adminNote.ifBlank { "（無）" }, color = if (d.adminNote.isBlank()) Soft else Color.Unspecified) }

                    Section("群組狀態")
                    if (d.groups.isEmpty()) Text("沒有加入任何群組", color = Soft)
                    d.groups.forEach { g ->
                        WhiteCard(Modifier.padding(bottom = 6.dp), onClick = { nav.navigate(R2.group(g.id)) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(g.name, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                Tag(if (g.owner) "建立者" else "成員", if (g.owner) Navy else Soft)
                                Text("  ${g.members} 人", color = Soft, fontSize = 13.sp)
                            }
                        }
                    }

                    Section("最近登入紀錄")
                    WhiteCard {
                        if (d.recentLogins.isEmpty()) Text("沒有紀錄", color = Soft)
                        d.recentLogins.forEach { l ->
                            Row(Modifier.padding(vertical = 3.dp)) {
                                Text(fmtTime(l.createdAt), fontSize = 13.sp, modifier = Modifier.width(130.dp))
                                Text(methodLabels[l.method] ?: l.method, fontSize = 13.sp, modifier = Modifier.width(44.dp))
                                Text(if (l.success) "成功" else "失敗 ${l.reason}", fontSize = 13.sp, color = if (l.success) Good else Bad, modifier = Modifier.weight(1f))
                                Text(l.ip, fontSize = 12.sp, color = Soft)
                            }
                        }
                    }
                    Spacer(Modifier.height(28.dp))
                }

                when (dialog) {
                    "vip" -> VipDaysDialog(onDismiss = { dialog = null }) { days ->
                        act({ app.api.call { setVip(id, VipReq(days = days)) } }, "已設定 VIP")
                    }
                    "revoke" -> InputDialog("取消 VIP", "原因（選填）", confirm = "取消 VIP", danger = true, onDismiss = { dialog = null }) {
                        act({ app.api.call { setVip(id, VipReq(revoke = true)) } }, "已取消 VIP")
                    }
                    "block" -> InputDialog(
                        "封鎖「${u.display}」", "封鎖原因（必填，會記錄）", confirm = "封鎖", danger = true, required = true,
                        extra = { Text("封鎖後會立即登出所有裝置，無法再登入，直到解除封鎖。", color = Soft, fontSize = 13.sp) },
                        onDismiss = { dialog = null }
                    ) { reason -> act({ app.api.call { block(id, BlockReq(true, reason)) } }, "已封鎖") }
                    "unblock" -> InputDialog("解除封鎖", "說明（選填）", confirm = "解除封鎖", onDismiss = { dialog = null }) { reason ->
                        act({ app.api.call { block(id, BlockReq(false, reason)) } }, "已解除封鎖")
                    }
                    "password" -> PasswordResetDialog(u, onDismiss = { dialog = null }) { pw ->
                        scope.launch {
                            runCatching { app.api.require { setPassword(id, PasswordReq(pw)) } }
                                .onSuccess { r -> pwDone = pw to r.revokedSessions; reloadKey++ }
                                .onFailure { context.toast(errText(it)) }
                        }
                    }
                    "note" -> InputDialog("管理員註記", "註記內容（最多 500 字）", initial = d.adminNote, confirm = "儲存", maxLen = 500, onDismiss = { dialog = null }) { note ->
                        act({ app.api.call { note(id, NoteReq(note)) } }, "已儲存註記")
                    }
                }
                pwDone?.let { (pw, n) ->
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text("密碼已修改") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("帳號：${u.account}")
                                Text("新密碼：$pw", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(if (n > 0) "已登出 $n 個裝置。" else "該會員目前沒有登入中的裝置。", color = Soft, fontSize = 13.sp)
                                Text("請透過安全的方式告知會員，並請會員登入後到「設定 → 安全 → 修改密碼」改成自己的密碼。關閉此視窗後將不會再顯示。", color = Soft, fontSize = 13.sp)
                            }
                        },
                        confirmButton = { TextButton(onClick = { pwDone = null }) { Text("完成") } },
                        dismissButton = {
                            TextButton(onClick = {
                                val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                                val clip = android.content.ClipData.newPlainText("password", pw)
                                clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                                cm.setPrimaryClip(clip)
                                context.toast("已複製密碼")
                            }) { Text("📋 複製") }
                        }
                    )
                }
            }
        }
    }
}

/** 修改會員密碼：可手動輸入或產生隨機密碼；規則與會員 APP 相同（8~64 碼、英文 + 數字、不可含帳號） */
@Composable
fun PasswordResetDialog(u: UserRow, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val err = when {
        pw.isEmpty() -> null
        pw.length !in 8..64 -> "密碼需 8~64 碼"
        !pw.any { it.isLetter() } || !pw.any { it.isDigit() } -> "需同時包含英文字母與數字"
        pw.lowercase().contains(u.account.lowercase()) -> "密碼不可包含帳號"
        pw2.isNotEmpty() && pw2 != pw -> "兩次輸入的密碼不一致"
        else -> null
    }
    val okToSave = pw.isNotEmpty() && err == null && pw == pw2
    val vt = if (show) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改「${u.display}」的密碼") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("帳號：${u.account}", color = Soft, fontSize = 13.sp)
                Text("修改後會立即登出該會員所有裝置（含指紋登入），需用新密碼重新登入；登入失敗鎖定也會一併解除。", color = Soft, fontSize = 13.sp)
                if (u.admin) Text("⚠ 這是管理員帳號，只有最高管理員可以修改。", color = Bad, fontSize = 13.sp)
                OutlinedTextField(pw, { pw = it.take(64) }, label = { Text("新密碼") }, singleLine = true, visualTransformation = vt, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pw2, { pw2 = it.take(64) }, label = { Text("再輸入一次") }, singleLine = true, visualTransformation = vt, modifier = Modifier.fillMaxWidth())
                if (err != null) Text(err, color = Bad, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(show, { show = it })
                    Text("顯示密碼", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { val g = randomPassword(); pw = g; pw2 = g; show = true }) { Text("🎲 產生隨機密碼") }
                }
            }
        },
        confirmButton = { TextButton(enabled = okToSave, onClick = { onDismiss(); onConfirm(pw) }) { Text("修改密碼", color = Bad) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 10 碼隨機密碼：避開容易看錯的 0/O、1/l/I，保證含英文與數字 */
fun randomPassword(): String {
    val letters = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ"
    val digits = "23456789"
    val rnd = java.security.SecureRandom()
    while (true) {
        val p = (1..10).map { if (rnd.nextInt(10) < 3) digits[rnd.nextInt(digits.length)] else letters[rnd.nextInt(letters.length)] }.joinToString("")
        if (p.any { it.isDigit() } && p.any { it.isLetter() }) return p
    }
}

/** 選擇 VIP 天數：30 / 90 / 365 天 / 永久 / 自訂 */
@Composable
fun VipDaysDialog(title: String = "給予 VIP", extra: (@Composable () -> Unit)? = null, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var choice by remember { mutableStateOf("30") }
    var custom by remember { mutableStateOf("") }
    val days = when (choice) { "forever" -> 0; "custom" -> custom.toIntOrNull() ?: -1; else -> choice.toInt() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                extra?.invoke()
                listOf("30" to "30 天", "90" to "90 天", "365" to "1 年", "forever" to "永久", "custom" to "自訂天數").forEach { (k, v) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(choice == k, { choice = k })
                        Text(v)
                    }
                }
                if (choice == "custom") OutlinedTextField(custom, { custom = it.filter(Char::isDigit).take(4) }, label = { Text("天數（1～3650）") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(enabled = days in 0..3650 && !(choice == "custom" && days == 0), onClick = { onDismiss(); onConfirm(days) }) { Text("確定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

// ==========================================================
//  VIP 申請審核
// ==========================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VipRequestsPage(nav: NavHostController) {
    val app = admin()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by rememberSaveable { mutableStateOf("pending") }
    var approve by remember { mutableStateOf<VipRequestRow?>(null) }
    var reject by remember { mutableStateOf<VipRequestRow?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    fun act(block: suspend () -> Unit, done: String) {
        scope.launch { runCatching { block() }.onSuccess { context.toast(done); reloadKey++ }.onFailure { context.toast(errText(it)) } }
    }
    Scaffold(topBar = { TopAppBar(title = { Text("VIP 申請審核") }, navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("‹ 返回") } }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("pending" to "待審核", "approved" to "已核准", "rejected" to "已退回", "all" to "全部").forEach { (k, v) ->
                    FilterChip(status == k, { status = k }, label = { Text(v) })
                }
            }
            Load(status to reloadKey, { app.api.require { vipRequests(status) }.items }) { list, _ ->
                LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (list.isEmpty()) item { Text("沒有申請", color = Soft, modifier = Modifier.padding(8.dp)) }
                    items(list, key = { it.id }) { v ->
                        WhiteCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(v.nickname.ifBlank { v.account }, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                when (v.status) {
                                    "approved" -> Tag("已核准", Good)
                                    "rejected" -> Tag("已退回", Soft)
                                    else -> Tag("待審核", WarnC)
                                }
                            }
                            Text("@${v.account} · 申請於 ${fmtTime(v.createdAt)}", color = Soft, fontSize = 12.sp)
                            if (v.note.isNotBlank()) Text("說明：${v.note}", fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                            if (v.reviewNote.isNotBlank()) Text("審核備註：${v.reviewNote}", color = Soft, fontSize = 13.sp)
                            if (v.reviewedAt != null) Text("審核於 ${fmtTime(v.reviewedAt)}", color = Soft, fontSize = 12.sp)
                            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { nav.navigate(R2.user(v.userId)) }) { Text("會員資料") }
                                Spacer(Modifier.weight(1f))
                                if (v.status == "pending") {
                                    OutlinedButton(onClick = { reject = v }) { Text("退回") }
                                    Button(onClick = { approve = v }) { Text("核准") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    approve?.let { v ->
        VipDaysDialog("核准「${v.nickname.ifBlank { v.account }}」成為 VIP", onDismiss = { approve = null }) { days ->
            act({ app.api.call { reviewVip(v.id, ReviewVipReq(true, days, "")) } }, "已核准")
        }
    }
    reject?.let { v ->
        InputDialog("退回申請", "退回原因（選填）", confirm = "退回", danger = true, onDismiss = { reject = null }) { note ->
            act({ app.api.call { reviewVip(v.id, ReviewVipReq(false, 0, note)) } }, "已退回")
        }
    }
}

// ==========================================================
//  群組
// ==========================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsPage(nav: NavHostController, initialQ: String) {
    val app = admin()
    var q by rememberSaveable { mutableStateOf(initialQ) }
    var applied by rememberSaveable { mutableStateOf(initialQ) }
    Scaffold(topBar = { TopAppBar(title = { Text("群組查詢") }, navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("‹ 返回") } }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(q, { q = it.take(50) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                placeholder = { Text("群組名稱或建立者帳號") },
                trailingIcon = { TextButton(onClick = { applied = q.trim() }) { Text("搜尋") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { applied = q.trim() }))
            Load(applied, { app.api.require { groups(applied, 1) } }) { page, _ ->
                LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Text("共 ${page.total} 個群組" + if (page.total > page.items.size) "（顯示前 ${page.items.size} 個，請用關鍵字縮小範圍）" else "", color = Soft, fontSize = 12.sp) }
                    if (page.items.isEmpty()) item { Text("沒有符合的群組", color = Soft) }
                    items(page.items, key = { it.id }) { g ->
                        WhiteCard(onClick = { nav.navigate(R2.group(g.id)) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(g.name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Tag(groupKindLabels[g.kind] ?: g.kind, Navy)
                            }
                            Text("#${g.id} · 建立者 @${g.owner} · ${g.members} 人 · 共享 ${g.sharedItems} · 行程 ${g.events} · 建立於 ${fmtDate(g.createdAt)}", color = Soft, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupDetailScreen(id: Long, nav: NavHostController) {
    val app = admin()
    Scaffold(topBar = { TopAppBar(title = { Text("群組資料") }, navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("‹ 返回") } }) }) { pad ->
        Box(Modifier.padding(pad)) {
            Load(id, { app.api.require { group(id) } }) { d, _ ->
                val g = d.group
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
                    Spacer(Modifier.height(6.dp))
                    WhiteCard {
                        Text(g.name, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text("群組 #${g.id} · ${groupKindLabels[g.kind] ?: g.kind}", color = Soft)
                        Spacer(Modifier.height(8.dp))
                        KV("建立者", "@${g.owner}")
                        KV("建立時間", fmtTime(g.createdAt))
                        KV("成員", "${g.members} 人")
                        KV("共享物品", "${g.sharedItems} 件")
                        KV("行事曆", "${g.events} 筆")
                        KV("群組訊息", "${d.messages} 則")
                    }
                    Section("成員")
                    d.members.forEach { m ->
                        WhiteCard(Modifier.padding(bottom = 6.dp), onClick = { nav.navigate(R2.user(m.id)) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(m.nickname.ifBlank { m.account }, fontWeight = FontWeight.Medium)
                                Text("  @${m.account}", color = Soft, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                if (m.id == g.ownerId) Tag("建立者", Navy)
                                if (m.status == 0) Tag("封鎖", Bad)
                            }
                            Text("加入於 ${fmtDate(m.joinedAt)}", color = Soft, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

// ==========================================================
//  統計：日 / 週 / 月
// ==========================================================

private data class Metric(val label: String, val color: Color, val value: (StatBucket) -> Int)

@Composable
private fun StatsTab() {
    val app = admin()
    var period by rememberSaveable { mutableStateOf("day") }
    var metric by rememberSaveable { mutableIntStateOf(0) }
    val metrics = listOf(
        Metric("新增會員", Navy) { it.newUsers },
        Metric("登入次數", Good) { it.logins },
        Metric("重複登入會員", WarnC) { it.repeatLogins },
        Metric("活躍會員", Color(0xFF3B82F6)) { it.active },
        Metric("新增 VIP", Gold) { it.newVip }
    )
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("day" to "每日（14 天）", "week" to "每週（12 週）", "month" to "每月（12 個月）").forEach { (k, v) ->
                FilterChip(period == k, { period = k }, label = { Text(v) })
            }
        }
        Load(period, { app.api.require { stats(period) } }) { st, reload ->
            val b = st.buckets
            val cur = b.lastOrNull()
            val unit = when (period) { "week" -> "本週"; "month" -> "本月"; else -> "今日" }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
                if (cur != null) {
                    Section(unit, action = { TextButton(onClick = reload) { Text("重新整理") } })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("新增會員", cur.newUsers.toLong(), modifier = Modifier.weight(1f))
                        StatTile("新增 VIP", cur.newVip.toLong(), color = Gold, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("登入", cur.logins.toLong(), "${cur.loginUsers} 位會員", Good, Modifier.weight(1f))
                        StatTile("重複登入", cur.repeatLogins.toLong(), "登入 2 次以上的會員", WarnC, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("活躍會員", cur.active.toLong(), "有使用 APP", modifier = Modifier.weight(1f))
                        if (period != "day") StatTile("回訪會員", cur.returning.toLong(), "2 天以上有使用", modifier = Modifier.weight(1f))
                        else Spacer(Modifier.weight(1f))
                    }
                }

                Section("趨勢")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    metrics.forEachIndexed { i, m -> FilterChip(metric == i, { metric = i }, label = { Text(m.label) }) }
                }
                val m = metrics[metric]
                WhiteCard(Modifier.padding(top = 8.dp)) { BarChart(b.map { shortKey(period, it.key) to m.value(it) }, m.color) }

                Section("明細")
                WhiteCard {
                    Row {
                        listOf("期間" to 1.4f, "新會員" to 1f, "登入" to 1f, "登入人" to 1f, "重複" to 1f, "活躍" to 1f, "VIP" to 0.8f).forEach { (t, w) ->
                            Text(t, color = Soft, fontSize = 12.sp, modifier = Modifier.weight(w))
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    b.asReversed().forEach { r ->
                        Row(Modifier.padding(vertical = 3.dp)) {
                            Text(shortKey(period, r.key), fontSize = 13.sp, modifier = Modifier.weight(1.4f))
                            listOf(r.newUsers to 1f, r.logins to 1f, r.loginUsers to 1f, r.repeatLogins to 1f, r.active to 1f, r.newVip to 0.8f).forEach { (v, w) ->
                                Text("$v", fontSize = 13.sp, modifier = Modifier.weight(w), color = if (v == 0) Soft else Color.Unspecified)
                            }
                        }
                    }
                }
                Text(
                    "登入 = 帳密或指紋登入（不含註冊）；重複登入 = 同一期間登入 2 次以上的會員數；活躍 = 當期有使用 APP 的會員數（自 2026-12-23 起記錄）",
                    color = Soft, fontSize = 11.sp, modifier = Modifier.padding(vertical = 8.dp)
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

private fun shortKey(period: String, k: String): String = when (period) {
    "day" -> k.drop(5)            // 12-23
    "week" -> k.drop(5) + " 週"   // 12-21 週（週一日期）
    else -> k                      // 2026-12
}

@Composable
private fun BarChart(data: List<Pair<String, Int>>, color: Color) {
    val max = (data.maxOfOrNull { it.second } ?: 0).coerceAtLeast(1)
    Column {
        Row(Modifier.fillMaxWidth().height(150.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            data.forEach { (_, v) ->
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
                    if (v > 0) Text("$v", fontSize = 9.sp, color = Soft, maxLines = 1)
                    Canvas(Modifier.fillMaxWidth().fillMaxHeight(fraction = (v.toFloat() / max * 0.85f).coerceAtLeast(0.01f))) {
                        drawRoundRect(color, Offset.Zero, Size(size.width, size.height), CornerRadius(4.dp.toPx()))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            data.forEachIndexed { i, (k, _) ->
                // 標籤太擠時隔一個顯示
                Text(if (data.size <= 7 || (data.lastIndex - i) % 2 == 0) k.substringBefore(" ") else "", fontSize = 8.sp, color = Soft,
                    maxLines = 1, modifier = Modifier.weight(1f))
            }
        }
    }
}

// ==========================================================
//  檢舉 / 申訴
// ==========================================================

@Composable
private fun ReportsTab(nav: NavHostController) {
    val app = admin()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by rememberSaveable { mutableStateOf("pending") }
    var handle by remember { mutableStateOf<Pair<ReportRow, String>?>(null) } // 報告, resolved/rejected
    var blockTarget by remember { mutableStateOf<ReportRow?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    fun act(block: suspend () -> Unit, done: String) {
        scope.launch { runCatching { block() }.onSuccess { context.toast(done); reloadKey++ }.onFailure { context.toast(errText(it)) } }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("pending" to "待處理", "resolved" to "已處理", "rejected" to "不成立", "all" to "全部").forEach { (k, v) ->
                FilterChip(status == k, { status = k }, label = { Text(v) })
            }
        }
        Load(status to reloadKey, { app.api.require { reports(status) }.items }) { list, _ ->
            LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (list.isEmpty()) item { Text("沒有資料", color = Soft, modifier = Modifier.padding(8.dp)) }
                items(list, key = { it.id }) { r ->
                    WhiteCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Tag(if (r.kind == "appeal") "申訴" else "檢舉", if (r.kind == "appeal") Navy else Bad)
                            Text("#${r.id}", color = Soft, fontSize = 12.sp)
                            Text(fmtTime(r.createdAt), color = Soft, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            when (r.status) {
                                "resolved" -> Tag("已處理", Good)
                                "rejected" -> Tag("不成立", Soft)
                                else -> Tag("待處理", WarnC)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        KV("提出者", "@${r.reporter}")
                        KV("對象", "${targetLabels[r.targetType] ?: r.targetType}：${r.target.ifBlank { "—" }}" +
                            if (r.targetStatus == 0) "（已封鎖）" else "")
                        KV("原因", reasonLabels[r.reason] ?: r.reason)
                        Text(r.detail, fontSize = 14.sp, modifier = Modifier.padding(vertical = 4.dp))
                        if (r.adminReply.isNotBlank() || r.handledAt != null) {
                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            Text("處理說明：${r.adminReply.ifBlank { "（無）" }}", color = Good, fontSize = 13.sp)
                            Text("由 @${r.handledBy} 於 ${fmtTime(r.handledAt)} 處理", color = Soft, fontSize = 12.sp)
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { nav.navigate(R2.user(r.reporterId)) }) { Text("提出者資料") }
                            r.targetUserId?.let { tid ->
                                TextButton(onClick = { nav.navigate(R2.user(tid)) }) { Text("對象資料") }
                                if (r.targetStatus == 1) TextButton(onClick = { blockTarget = r }) { Text("封鎖對象", color = Bad) }
                            }
                            if (r.status == "pending") {
                                OutlinedButton(onClick = { handle = r to "rejected" }) { Text("不成立") }
                                Button(onClick = { handle = r to "resolved" }) { Text("已處理") }
                            }
                        }
                    }
                }
            }
        }
    }
    handle?.let { (r, st) ->
        InputDialog(
            if (st == "resolved") "標記為已處理" else "標記為不成立",
            "給提出者的說明（會顯示在對方 APP）", initial = if (st == "resolved") "已確認並處理，感謝你的回報。" else "經審查未發現違規。",
            confirm = "送出", maxLen = 500, onDismiss = { handle = null }
        ) { reply -> act({ app.api.call { handleReport(r.id, HandleReportReq(st, reply)) } }, "已更新") }
    }
    blockTarget?.let { r ->
        InputDialog(
            "封鎖「${r.target}」", "封鎖原因（必填）", initial = "檢舉 #${r.id}：${reasonLabels[r.reason] ?: r.reason}",
            confirm = "封鎖", danger = true, required = true, onDismiss = { blockTarget = null }
        ) { reason -> act({ app.api.call { block(r.targetUserId!!, BlockReq(true, reason)) } }, "已封鎖") }
    }
}

// ==========================================================
//  管理員操作紀錄
// ==========================================================

private val actionLabels = mapOf(
    "vip_grant" to "給予 VIP", "vip_revoke" to "取消 VIP", "vip_approve" to "核准 VIP 申請", "vip_reject" to "退回 VIP 申請",
    "block" to "封鎖", "unblock" to "解除封鎖", "note" to "修改註記",
    "report_resolved" to "檢舉已處理", "report_rejected" to "檢舉不成立"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuditPage(nav: NavHostController) {
    val app = admin()
    Scaffold(topBar = { TopAppBar(title = { Text("管理員操作紀錄") }, navigationIcon = { TextButton(onClick = { nav.popBackStack() }) { Text("‹ 返回") } }) }) { pad ->
        Box(Modifier.padding(pad)) {
            Load(Unit, { app.api.require { audit(1) }.items }) { list, _ ->
                LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (list.isEmpty()) item { Text("沒有紀錄", color = Soft) }
                    items(list, key = { it.id }) { a ->
                        WhiteCard(onClick = if (a.targetType == "user") ({ nav.navigate(R2.user(a.targetId)) }) else null) {
                            Row {
                                Text(actionLabels[a.action] ?: a.action, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                Text(fmtTime(a.createdAt), color = Soft, fontSize = 12.sp)
                            }
                            Text("@${a.admin} → ${if (a.targetType == "user") "會員" else "檢舉"} #${a.targetId}" +
                                if (a.detail.isNotBlank()) " · ${a.detail}" else "", color = Soft, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}
