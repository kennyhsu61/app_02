package com.lifeadmin.app.ui

import com.lifeadmin.app.i18n.tr

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.lifeadmin.app.Routes
import com.lifeadmin.app.data.SocialRepository
import com.lifeadmin.app.data.model.*
import com.lifeadmin.app.local.MainCategory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ==================== 社群（分頁） ====================

@Composable
fun SocialScreen(nav: NavHostController, onUnreadChanged: (Int) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
            listOf(tr("訊息"), tr("好友"), tr("群組"), tr("共享物品")).forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
        }
        when (tab) {
            0 -> ConversationsTab(nav, onUnreadChanged)
            1 -> FriendsTab(nav)
            2 -> GroupsTab(nav)
            3 -> SharedItemsList(groupId = 0L, modifier = Modifier.fillMaxSize())
        }
    }
}

/** 需要網路的頁面共用：載入 / 錯誤 / 重試 */
@Composable
fun <T> Remote(
    key: Any?,
    load: suspend () -> T,
    content: @Composable (T, reload: () -> Unit) -> Unit
) {
    var data by remember(key) { mutableStateOf<T?>(null) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(key, tick) {
        error = null
        try { data = load() } catch (e: Throwable) { error = friendlyError(e) ?: tr("載入失敗") }
    }
    val d = data
    when {
        d != null -> content(d) { tick++ }
        error != null -> Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("📡", fontSize = 40.sp)
            Text(error!!, color = TextSoft)
            Text(tr("（社群功能需要網路；物品與行事曆離線也能使用）"), color = TextSoft, fontSize = 12.sp)
            TextButton(onClick = { tick++ }) { Text(tr("重試")) }
        }
        else -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }
}

// ==================== 訊息列表 ====================

@Composable
private fun ConversationsTab(nav: NavHostController, onUnreadChanged: (Int) -> Unit) {
    val app = app()
    var list by remember { mutableStateOf<List<Conversation>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            try {
                val l = app.social.conversations()
                list = l; error = null
                onUnreadChanged(l.sumOf { it.unread })
            } catch (e: Throwable) {
                error = friendlyError(e)
            }
            delay(10_000)
        }
    }
    val l = list
    when {
        l == null && error != null -> EmptyState("📡", error!!)
        l == null -> Loading()
        l.isEmpty() -> EmptyState("💬", tr("還沒有對話。\n加好友或建立群組後就可以開始聊天"))
        else -> LazyColumn {
            items(l, key = { it.conv }) { c ->
                ClickRow(
                    text = c.title, sub = c.last?.let { m -> (if (c.kind == "group") m.sender.display + "：" else "") + m.content } ?: tr("（尚無訊息）"),
                    onClick = { nav.navigate(Routes.chat(c.conv, c.title)) },
                    leading = { if (c.kind != "group" && c.peer != null) UserAvatar(c.peer.id, c.title) else Avatar(if (c.kind == "group") tr("群") else c.title, color = if (c.kind == "group") Warn else Brand) },
                    trailing = {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(isoToLocal(c.last?.createdAt), fontSize = 12.sp, color = TextSoft)
                            if (c.unread > 0) Badge { Text("${c.unread}") }
                        }
                    }
                )
                HorizontalDivider()
            }
        }
    }
}

// ==================== 好友 ====================

@Composable
private fun FriendsTab(nav: NavHostController) {
    val app = app()
    val openReport = LocalOpenReport.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var showQr by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var removeFriend by remember { mutableStateOf<Friend?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val scanner = rememberLauncherForScan { content ->
        scope.launch {
            message = try {
                val r = app.social.acceptInvite(content)
                reload++
                if (r.already) tr("你和 {0} 已經是好友了", r.friend.display) else tr("已和 {0} 成為好友！", r.friend.display)
            } catch (e: Throwable) {
                friendlyError(e)
            }
        }
    }

    Remote(reload, load = { app.social.friends() to app.social.friendRequests() }) { (friends, requests), refresh ->
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { showQr = true }, modifier = Modifier.weight(1f)) { Text(tr("我的 QR Code")) }
                    OutlinedButton(onClick = { scanner() }, modifier = Modifier.weight(1f)) { Text(tr("掃描加好友")) }
                }
                TextButton(onClick = { searchOpen = true }, modifier = Modifier.padding(horizontal = 4.dp)) { Text(tr("🔍 用帳號搜尋好友")) }
            }
            if (requests.isNotEmpty()) {
                item { SectionTitle(tr("好友邀請"), Modifier.padding(horizontal = 16.dp)) }
                items(requests, key = { "r${it.id}" }) { r ->
                    ClickRow(
                        text = r.user.display, sub = if (r.direction == "in") tr("想加你為好友") else tr("等待對方回覆"), onClick = {},
                        leading = { UserAvatar(r.user.id, r.user.display) },
                        trailing = {
                            Row {
                                if (r.direction == "in") {
                                    TextButton(onClick = { scope.launch { runCatching { app.social.respondFriendRequest(r.id, "accept") }; refresh() } }) { Text(tr("接受")) }
                                    TextButton(onClick = { scope.launch { runCatching { app.social.respondFriendRequest(r.id, "reject") }; refresh() } }) { Text(tr("拒絕"), color = TextSoft) }
                                } else {
                                    TextButton(onClick = { scope.launch { runCatching { app.social.respondFriendRequest(r.id, "cancel") }; refresh() } }) { Text(tr("取消")) }
                                }
                            }
                        }
                    )
                }
            }
            item { SectionTitle(tr("好友（{0}）", friends.size), Modifier.padding(horizontal = 16.dp)) }
            if (friends.isEmpty()) item { Text(tr("還沒有好友。請對方出示 QR Code 讓你掃描，或讓對方掃描你的 QR Code。"), color = TextSoft, modifier = Modifier.padding(16.dp)) }
            items(friends, key = { "f${it.id}" }) { f ->
                ClickRow(
                    text = f.brief.display, sub = "@${f.account}",
                    onClick = { nav.navigate(Routes.chat(SocialRepository.directConv(app.auth.currentUserId, f.id), f.brief.display)) },
                    leading = { UserAvatar(f.id, f.brief.display) },
                    trailing = {
                        Row {
                            TextButton(onClick = { openReport("user", "@${f.account}") }) { Text(tr("檢舉"), color = TextSoft) }
                            TextButton(onClick = { removeFriend = f }) { Text(tr("刪除"), color = TextSoft) }
                        }
                    }
                )
                HorizontalDivider(Modifier.padding(start = 68.dp))
            }
        }
    }

    if (showQr) MyQrDialog { showQr = false }
    if (searchOpen) SearchFriendDialog(onDismiss = { searchOpen = false }) { reload++ }
    removeFriend?.let { f ->
        ConfirmDialog(tr("刪除好友"), tr("確定刪除好友「{0}」？", f.brief.display), tr("刪除"), danger = true, onDismiss = { removeFriend = null }) {
            scope.launch {
                try { app.social.deleteFriend(f.id); reload++ } catch (e: Throwable) { friendlyError(e)?.let(context::toast) }
            }
        }
    }
    message?.let { m ->
        AlertDialog(onDismissRequest = { message = null }, text = { Text(m) }, confirmButton = { TextButton(onClick = { message = null }) { Text(tr("好")) } })
    }
}

/** 開啟 QR Code 掃描器，掃到內容後呼叫 onResult */
@Composable
fun rememberLauncherForScan(onResult: (String) -> Unit): () -> Unit {
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(ScanContract()) { r ->
        r.contents?.let(onResult)
    }
    return {
        launcher.launch(
            ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt(tr("掃描好友的 QR Code")).setBeepEnabled(false).setOrientationLocked(true)
        )
    }
}

fun qrBitmap(content: String, size: Int = 720): Bitmap {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) for (y in 0 until size) bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    return bmp
}

@Composable
private fun MyQrDialog(onDismiss: () -> Unit) {
    val app = app()
    var invite by remember { mutableStateOf<Invite?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var left by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        try {
            val inv = app.social.createInvite()
            invite = inv; error = null
            left = inv.expiresIn
            while (left > 0) { delay(1000); left-- }
        } catch (e: Throwable) {
            error = friendlyError(e)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("我的好友 QR Code")) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                val inv = invite
                when {
                    error != null -> ErrorText(error)
                    inv == null -> CircularProgressIndicator()
                    else -> {
                        val bmp = remember(inv.qrContent) { qrBitmap(inv.qrContent).asImageBitmap() }
                        Image(bmp, "QR Code", Modifier.size(240.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(app.tokens.displayName, fontWeight = FontWeight.Bold)
                        Text(if (left > 0) tr("請對方用「掃描加好友」掃描（{0}:{1} 後失效）", left / 60, "%02d".format(left % 60)) else tr("已失效"),
                            color = TextSoft, fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("關閉")) } },
        dismissButton = { TextButton(onClick = { invite = null; refresh++ }) { Text(tr("重新產生")) } }
    )
}

@Composable
private fun SearchFriendDialog(onDismiss: () -> Unit, onChanged: () -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<SearchUserResp?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("用帳號加好友")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(account, { account = it.take(20); result = null; msg = null }, label = { Text(tr("輸入對方完整帳號")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Search))
                TextButton(onClick = {
                    busy = true
                    scope.launch {
                        try { result = app.social.searchUser(account) } catch (e: Throwable) { msg = friendlyError(e) } finally { busy = false }
                    }
                }, enabled = account.length >= 4 && !busy) { Text(tr("搜尋")) }
                result?.let { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        UserAvatar(r.user.id, r.user.display)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.user.display, fontWeight = FontWeight.Bold)
                            Text("@${r.user.account}", color = TextSoft, fontSize = 13.sp)
                        }
                        when {
                            r.isSelf -> Text(tr("這是你"), color = TextSoft)
                            r.isFriend -> Text(tr("已是好友"), color = TextSoft)
                            else -> TextButton(onClick = {
                                scope.launch {
                                    msg = try {
                                        if (app.social.sendFriendRequest(r.user.id) == "friends") tr("已成為好友！") else tr("已送出邀請，等待對方接受")
                                    } catch (e: Throwable) { friendlyError(e) }
                                    result = null
                                    onChanged()
                                }
                            }) { Text(tr("加好友")) }
                        }
                    }
                }
                msg?.let { Text(it, color = TextSoft) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("關閉")) } }
    )
}

// ==================== 群組 ====================

@Composable
private fun GroupsTab(nav: NavHostController) {
    val app = app()
    var reload by remember { mutableIntStateOf(0) }
    var create by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Remote(reload, load = { app.social.groups() }) { groups, _ ->
            if (groups.isEmpty()) EmptyState("👨‍👩‍👧", tr("還沒有群組。\n建立「家庭」、「親友」、「朋友」等群組，就能共享物品與聊天")) {
                Button(onClick = { create = true }) { Text(tr("建立群組")) }
            } else LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
                items(groups, key = { it.id }) { g ->
                    ClickRow(
                        text = g.name, sub = tr("{0} · {1} 人", GroupKind.label(g.kind), g.memberCount) + if (g.isOwner) tr(" · 我建立的") else "",
                        onClick = { nav.navigate(Routes.group(g.id)) },
                        leading = { Avatar(g.name, color = Warn) }
                    )
                    HorizontalDivider(Modifier.padding(start = 68.dp))
                }
            }
        }
        FloatingActionButton(onClick = { create = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Icon(Icons.Filled.Add, tr("建立群組"))
        }
    }
    if (create) GroupFormDialog(null, onDismiss = { create = false }) { g -> create = false; reload++; nav.navigate(Routes.group(g.id)) }
}

/** 建立（group == null）或修改群組 */
@Composable
private fun GroupFormDialog(group: Group?, onDismiss: () -> Unit, onDone: (Group) -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(group?.name ?: "") }
    var kind by remember { mutableStateOf(group?.kind ?: "family") }
    var friends by remember { mutableStateOf<List<Friend>>(emptyList()) }
    val chosen = remember { mutableStateListOf<Long>() }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (group == null) friends = runCatching { app.social.friends() }.getOrDefault(emptyList()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (group == null) tr("建立群組") else tr("修改群組")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(20) }, label = { Text(tr("群組名稱")) }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GroupKind.all.forEach { (k, label) -> FilterChip(kind == k, { kind = k }, label = { Text(label) }) }
                }
                if (group == null) {
                    Text(tr("加入成員（好友）"), color = TextSoft, fontSize = 13.sp)
                    if (friends.isEmpty()) Text(tr("（目前沒有好友，可之後再加入）"), color = TextSoft, fontSize = 13.sp)
                    LazyColumn(Modifier.heightIn(max = 220.dp)) {
                        items(friends, key = { it.id }) { f ->
                            Row(Modifier.fillMaxWidth().clickable { if (f.id in chosen) chosen.remove(f.id) else chosen.add(f.id) },
                                verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(f.id in chosen, { c -> if (c) chosen.add(f.id) else chosen.remove(f.id) })
                                Text(f.brief.display)
                            }
                        }
                    }
                }
                ErrorText(error)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        onDone(if (group == null) app.social.createGroup(name, kind, chosen.toList()) else app.social.updateGroup(group.id, name.trim(), kind))
                    } catch (e: Throwable) {
                        error = friendlyError(e)
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (group == null) tr("建立") else tr("儲存")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupDetailScreen(id: Long, onBack: () -> Unit, onChat: (String, String) -> Unit, onShared: (Long, String) -> Unit) {
    val openReport = LocalOpenReport.current
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var edit by remember { mutableStateOf<Group?>(null) }
    var addMembers by remember { mutableStateOf<Group?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val me = app.auth.currentUserId

    Scaffold(topBar = {
        TopAppBar(title = { Text(tr("群組")) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } })
    }) { pad ->
        Box(Modifier.padding(pad)) {
            Remote(reload, load = { app.social.group(id) }) { g, _ ->
                LazyColumn(contentPadding = PaddingValues(16.dp)) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Avatar(g.name, 56.dp, Warn)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(g.name, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                Text(tr("{0} · {1} 人", GroupKind.label(g.kind), g.memberCount), color = TextSoft)
                            }
                            if (g.isOwner) TextButton(onClick = { edit = g }) { Text(tr("修改")) }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onChat("g:${g.id}", g.name) }, modifier = Modifier.weight(1f)) { Text(tr("💬 群組聊天")) }
                            OutlinedButton(onClick = { onShared(g.id, g.name) }, modifier = Modifier.weight(1f)) { Text(tr("📦 共享物品")) }
                        }
                        SectionTitle(tr("成員"), action = { if (g.isOwner) TextButton(onClick = { addMembers = g }) { Text(tr("＋ 加入成員")) } })
                    }
                    items(g.members.orEmpty(), key = { it.id }) { m ->
                        ClickRow(
                            text = m.display + if (m.id == me) tr("（我）") else "", sub = if (m.id == g.ownerId) tr("建立者") else "@${m.account}", onClick = {},
                            leading = { UserAvatar(m.id, m.display) },
                            trailing = {
                                Row {
                                    if (m.id != me) TextButton(onClick = { openReport("user", "@${m.account}") }) { Text(tr("檢舉"), color = TextSoft) }
                                    if (g.isOwner && m.id != g.ownerId) TextButton(onClick = {
                                        confirm = tr("確定把「{0}」移出群組？", m.display) to {
                                            scope.launch { runCatching { app.social.removeMember(g.id, m.id) }.onFailure { e -> friendlyError(e)?.let(context::toast) }; reload++ }
                                        }
                                    }) { Text(tr("移除"), color = TextSoft) }
                                }
                            }
                        )
                    }
                    item {
                        Spacer(Modifier.height(24.dp))
                        if (g.isOwner) TextButton(onClick = {
                            confirm = tr("解散後群組訊息與共享關聯都會刪除（物品本身不受影響）。確定解散「{0}」？", g.name) to {
                                scope.launch { runCatching { app.social.deleteGroup(g.id) }.onSuccess { onBack() }.onFailure { e -> friendlyError(e)?.let(context::toast) } }
                            }
                        }) { Text(tr("解散群組"), color = Danger) }
                        else TextButton(onClick = {
                            confirm = tr("退出後，你共享到此群組的物品也會停止共享到這個群組。確定退出？") to {
                                scope.launch { runCatching { app.social.removeMember(g.id, me) }.onSuccess { onBack() }.onFailure { e -> friendlyError(e)?.let(context::toast) } }
                            }
                        }) { Text(tr("退出群組"), color = Danger) }
                        if (!g.isOwner) TextButton(onClick = { openReport("group", g.name) }) { Text(tr("⚠ 檢舉此群組"), color = TextSoft) }
                    }
                }
            }
        }
    }
    edit?.let { g -> GroupFormDialog(g, onDismiss = { edit = null }) { edit = null; reload++ } }
    addMembers?.let { g -> AddMembersDialog(g, onDismiss = { addMembers = null }) { addMembers = null; reload++ } }
    confirm?.let { (text, action) -> ConfirmDialog(tr("確認"), text, onDismiss = { confirm = null }, onConfirm = action) }
}

@Composable
private fun AddMembersDialog(group: Group, onDismiss: () -> Unit, onDone: () -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    var friends by remember { mutableStateOf<List<Friend>?>(null) }
    val chosen = remember { mutableStateListOf<Long>() }
    var error by remember { mutableStateOf<String?>(null) }
    val existing = group.members.orEmpty().map { it.id }.toSet()
    LaunchedEffect(Unit) {
        try { friends = app.social.friends().filter { it.id !in existing } } catch (e: Throwable) { error = friendlyError(e) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("加入成員")) },
        text = {
            Column {
                val f = friends
                when {
                    error != null -> ErrorText(error)
                    f == null -> CircularProgressIndicator()
                    f.isEmpty() -> Text(tr("所有好友都已在群組中，或你還沒有好友"))
                    else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(f, key = { it.id }) { fr ->
                            Row(Modifier.fillMaxWidth().clickable { if (fr.id in chosen) chosen.remove(fr.id) else chosen.add(fr.id) },
                                verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(fr.id in chosen, { c -> if (c) chosen.add(fr.id) else chosen.remove(fr.id) })
                                Text(fr.brief.display)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotEmpty(), onClick = {
                scope.launch {
                    try { app.social.addMembers(group.id, chosen.toList()); onDone() } catch (e: Throwable) { error = friendlyError(e) }
                }
            }) { Text(tr("加入")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

// ==================== 共享物品 ====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedItemsScreen(groupId: Long, title: String, onBack: () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(if (title.isBlank()) tr("共享物品") else tr("{0} 的共享物品", title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } })
    }) { pad -> SharedItemsList(groupId, Modifier.padding(pad).fillMaxSize()) }
}

@Composable
fun SharedItemsList(groupId: Long, modifier: Modifier) {
    val app = app()
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<SharedItem?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    // 社群頁（未指定群組）：最上方先選群組，0 = 全部
    var groupFilter by rememberSaveable { mutableStateOf(0L) }
    val groups by produceState(emptyList<Group>(), groupId, refresh) {
        if (groupId == 0L) value = runCatching { app.social.groups() }.getOrDefault(value)
    }
    LaunchedEffect(groups) {
        if (groupFilter != 0L && groups.isNotEmpty() && groups.none { it.id == groupFilter }) groupFilter = 0L
    }
    Column(modifier) {
        if (groupId == 0L && groups.isNotEmpty()) {
            LazyRow(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { FilterChip(groupFilter == 0L, { groupFilter = 0L }, label = { Text(tr("👥 全部群組")) }) }
                items(groups, key = { it.id }) { g -> FilterChip(groupFilter == g.id, { groupFilter = g.id }, label = { Text(g.name) }) }
            }
        }
        LazyRow(contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { FilterChip(category == null, { category = null }, label = { Text(tr("全部類別")) }) }
            items(MainCategory.entries) { m -> FilterChip(category == m.name, { category = m.name }, label = { Text("${m.emoji} ${m.label}") }) }
        }
        Remote(groupId to refresh, load = { app.social.shares(groupId.takeIf { it > 0 }) }) { all, _ ->
            val list = all.filter {
                (category == null || it.category == category) && (groupFilter == 0L || groupFilter in it.groupIds)
            }
            if (list.isEmpty()) EmptyState("📦", tr("目前沒有共享物品。\n在物品頁面點「共享到群組」，群組成員就能看到"))
            else LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                items(list, key = { it.id }) { s -> SharedRow(s) { open = s } }
            }
        }
    }
    open?.let { s -> SharedItemDialog(s, onChanged = { refresh++ }) { open = null } }
}

@Composable
private fun SharedRow(s: SharedItem, onClick: () -> Unit) {
    val app = app()
    val main = MainCategory.of(s.category)
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(BrandLight), contentAlignment = Alignment.Center) {
                if (s.hasPhoto) AsyncImage(app.social.sharePhotoUrl(s.id), s.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text(main.emoji, fontSize = 26.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(s.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(main.label, s.subCategory.ifBlank { null }?.let { tr(it) }, s.str("stock")?.let { tr(it) }).joinToString(" · "), fontSize = 13.sp, color = TextSoft, maxLines = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(if (s.isMine) tr("我的") else s.owner.display, if (s.isMine) Brand else Warn)
                    s.str("expiry_date")?.let { Chip(tr("到期 {0}", it), TextSoft) }
                }
            }
        }
    }
}

@Composable
private fun SharedItemDialog(s: SharedItem, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val app = app()
    val openReport = LocalOpenReport.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var payload by remember { mutableStateOf(s.payload) }
    var logs by remember { mutableStateOf<List<ShareLog>?>(null) }
    var logError by remember { mutableStateOf<String?>(null) }
    var action by remember { mutableStateOf<String?>(null) } // use / restock
    var busy by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    fun str(k: String): String? = payload?.get(k)?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
    val unit = str("unit").orEmpty()
    val useCode = str("use_type_code")
    val isPortion = useCode == "PORTION" || str("use_type") == "可使用 N 次"
    LaunchedEffect(s.id, tick) {
        try { logs = app.social.shareLogs(s.id); logError = null } catch (e: Throwable) { logError = friendlyError(e) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (s.hasPhoto) AsyncImage(app.social.sharePhotoUrl(s.id), s.name, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)))
                Spacer(Modifier.height(8.dp))
                InfoRow(tr("擁有者"), s.owner.display)
                InfoRow(tr("類別"), MainCategory.of(s.category).label + if (s.subCategory.isNotBlank()) " / ${tr(s.subCategory)}" else "")
                InfoRow(tr("品牌"), str("brand"))
                InfoRow("Size", str("size"))
                InfoRow(tr("剩餘"), str("stock")?.let { tr(it) })
                InfoRow(tr("狀態"), str("status"))
                InfoRow(tr("購買日期"), str("purchase_date"))
                InfoRow(tr("製造日期"), str("mfg_date"))
                InfoRow(tr("有效期限"), str("expiry_date"))
                // 分批的有效期限
                val batches = runCatching { payload?.getAsJsonArray("batches") }.getOrNull()?.mapNotNull { e ->
                    runCatching { e.asJsonObject }.getOrNull()?.let { o ->
                        val left = o.get("left")?.takeIf { !it.isJsonNull }?.asDouble ?: 0.0
                        val exp = o.get("expiry_date")?.takeIf { !it.isJsonNull }?.asString
                        left to exp
                    }
                }.orEmpty().filter { it.first > 0.0001 }
                if (batches.size > 1 || batches.any { it.second != null }) {
                    InfoRow(tr("庫存批次"), batches.joinToString("\n") { (left, exp) ->
                        "${com.lifeadmin.app.local.Item.fmt(left)} $unit · " + (exp?.let { tr("{0} 到期", it) } ?: tr("無期限"))
                    })
                }
                InfoRow(tr("購買地點"), str("purchase_place"))
                InfoRow(tr("存放位置"), str("storage"))
                InfoRow(tr("附註"), str("note"))
                InfoRow(tr("更新時間"), isoToLocal(s.updatedAt))

                Spacer(Modifier.height(8.dp))
                if (s.isMine) {
                    Text(tr("這是你的物品，請到「物品」頁使用或補貨，成員也會看到紀錄。"), color = TextSoft, fontSize = 12.sp)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { action = "use" }, enabled = !busy, modifier = Modifier.weight(1f)) { Text(tr("➖ 使用")) }
                        OutlinedButton(onClick = { action = "restock" }, enabled = !busy, modifier = Modifier.weight(1f)) { Text(tr("➕ 補充")) }
                    }
                    Text(tr("會記錄是你做的，並同步到 {0} 的手機", s.owner.display), color = TextSoft, fontSize = 12.sp)
                }

                Spacer(Modifier.height(8.dp))
                Text(tr("增減紀錄"), fontWeight = FontWeight.Bold)
                val l = logs
                when {
                    logError != null -> Text(logError!!, color = Danger, fontSize = 12.sp)
                    l == null -> CircularProgressIndicator(Modifier.size(20.dp))
                    l.isEmpty() -> Text(tr("還沒有紀錄"), color = TextSoft, fontSize = 13.sp)
                    else -> l.take(50).forEach { g ->
                        Column(Modifier.padding(vertical = 3.dp)) {
                            Text("👤 ${g.user.display}  ${g.actionLabel} " +
                                (if (g.action == "use") "×${com.lifeadmin.app.local.Item.fmt(g.amount)}" else "+${com.lifeadmin.app.local.Item.fmt(g.amount)} $unit"),
                                fontSize = 13.sp)
                            Text(listOfNotNull(isoToLocal(g.createdAt), g.expiryDate?.let { tr("有效期限 {0}", it) }, g.note.ifBlank { null },
                                if (!g.applied && g.user.id != s.owner.id) tr("（擁有者手機尚未同步）") else null).joinToString(" · "),
                                color = TextSoft, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("關閉")) } },
        dismissButton = {
            if (!s.isMine) TextButton(onClick = { onDismiss(); openReport("share", "${s.name}（@${s.owner.account}）") }) { Text(tr("檢舉"), color = TextSoft) }
        }
    )

    action?.let { act ->
        MemberAdjustDialog(act, unit, isPortion, onDismiss = { action = null }) { amount, expiry, note ->
            action = null
            busy = true
            scope.launch {
                try {
                    val r = app.social.adjustShare(s.id, act, amount, expiry, note)
                    payload = r.payload ?: payload
                    tick++
                    onChanged()
                    context.toast(if (act == "use") tr("已記錄使用") else tr("已記錄補充"))
                } catch (e: Throwable) {
                    friendlyError(e)?.let(context::toast)
                } finally {
                    busy = false
                }
            }
        }
    }
}

/** 成員使用 / 補充共享物品 */
@Composable
private fun MemberAdjustDialog(
    action: String, unit: String, isPortion: Boolean, onDismiss: () -> Unit,
    onOk: (Double, java.time.LocalDate?, String) -> Unit
) {
    var amount by remember { mutableStateOf("1") }
    var expiry by remember { mutableStateOf<java.time.LocalDate?>(null) }
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (action == "use") tr("使用") else tr("補充")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' }.take(8) },
                    label = { Text(if (action == "use") (if (isPortion) tr("使用幾次") else tr("使用多少{0}", unit)) else tr("補充多少{0}", unit)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                if (action == "restock") DateField(tr("這批的有效期限"), expiry, { expiry = it })
                OutlinedTextField(note, { note = it.take(100) }, label = { Text(tr("備註（選填）")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = { amount.toDoubleOrNull()?.takeIf { it > 0 }?.let { onOk(it, expiry, note) } }) { Text(tr("確定")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

// ==================== 聊天 ====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(conv: String, title: String, onBack: () -> Unit) {
    val app = app()
    val openReport = LocalOpenReport.current
    val scope = rememberCoroutineScope()
    val me = app.auth.currentUserId
    val messages = remember { mutableStateListOf<Message>() }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var olderDone by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun merge(list: List<Message>) {
        val ids = messages.map { it.id }.toHashSet()
        val fresh = list.filter { it.id !in ids }
        if (fresh.isNotEmpty()) {
            messages.addAll(fresh); messages.sortBy { it.id }
        }
    }
    // 輪詢新訊息（每 3 秒）
    LaunchedEffect(conv) {
        while (true) {
            try {
                val after = messages.lastOrNull()?.id ?: 0
                val list = app.social.messagesAfter(conv, after)
                val wasEmpty = messages.isEmpty()
                merge(list)
                if (list.isNotEmpty()) {
                    app.social.markRead(conv, messages.last().id)
                    listState.animateScrollToItem(messages.size)
                    if (wasEmpty && list.size < 50) olderDone = true
                }
                error = null
            } catch (e: Throwable) {
                error = friendlyError(e)
            }
            delay(3000)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } },
                actions = {
                    TextButton(onClick = {
                        if (conv.startsWith("g:")) openReport("message", tr("群組「{0}」的訊息", title))
                        else openReport("message", tr("與「{0}」的私訊", title))
                    }) { Text(tr("⚠ 檢舉"), color = TextSoft) }
                })
        },
        bottomBar = {
            Row(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().imePadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it.take(1000) }, placeholder = { Text(tr("輸入訊息")) }, maxLines = 4, modifier = Modifier.weight(1f))
                IconButton(enabled = text.isNotBlank() && !sending, onClick = {
                    val t = text.trim()
                    sending = true
                    scope.launch {
                        try {
                            val m = app.social.send(conv, null, t)
                            text = ""
                            merge(listOf(m))
                            listState.animateScrollToItem(messages.size)
                        } catch (e: Throwable) {
                            error = friendlyError(e)
                        } finally {
                            sending = false
                        }
                    }
                }) { Icon(Icons.AutoMirrored.Filled.Send, tr("傳送"), tint = Brand) }
            }
        }
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = listState, contentPadding = PaddingValues(12.dp)) {
            item {
                if (!olderDone && messages.isNotEmpty()) TextButton(onClick = {
                    scope.launch {
                        runCatching { app.social.messagesBefore(conv, messages.first().id) }.onSuccess { older ->
                            if (older.size < 50) olderDone = true
                            merge(older)
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(tr("載入更早的訊息")) }
                error?.let { Text(it, color = Danger, fontSize = 12.sp) }
            }
            items(messages, key = { it.id }) { m ->
                val mine = m.sender.id == me
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                    if (!mine && conv.startsWith("g:")) Text(m.sender.display, fontSize = 12.sp, color = TextSoft)
                    Row(verticalAlignment = Alignment.Bottom) {
                        if (mine) Text(isoToLocal(m.createdAt), fontSize = 10.sp, color = TextSoft, modifier = Modifier.padding(end = 4.dp))
                        Text(
                            m.content,
                            color = if (mine) Color.White else TextStrong,
                            modifier = Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(16.dp))
                                .background(if (mine) Brand else Color.White).padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                        if (!mine) Text(isoToLocal(m.createdAt), fontSize = 10.sp, color = TextSoft, modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
    }
}
