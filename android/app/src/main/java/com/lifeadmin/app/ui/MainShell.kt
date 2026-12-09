package com.lifeadmin.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.lifeadmin.app.Routes
import com.lifeadmin.app.Tabs
import com.lifeadmin.app.local.*
import com.lifeadmin.app.notify.Scheduler
import com.lifeadmin.app.openRoute
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainShell(nav: NavHostController, initialTab: Int, onLogout: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(initialTab) }
    var itemsMain by rememberSaveable { mutableStateOf<String?>(null) } // 從首頁點分類時，物品頁要切到的大類別
    var unread by remember { mutableIntStateOf(0) }
    var inviteResult by remember { mutableStateOf<String?>(null) }
    var inviteConfirm by remember { mutableStateOf<String?>(null) }

    val notifyPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var started by rememberSaveable { mutableStateOf(false) } // 從其他頁返回時不重複執行
    LaunchedEffect(Unit) {
        if (started) return@LaunchedEffect
        started = true
        if (Build.VERSION.SDK_INT >= 33 && !com.lifeadmin.app.notify.Notifier.canNotify(context)) notifyPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        Scheduler.checkNow(context)
        runCatching { app.social.syncPending(app.local()) }
    }
    // 未讀訊息數（每 30 秒）
    LaunchedEffect(Unit) {
        while (true) {
            runCatching { unread = app.social.unread().total }
            delay(30_000)
        }
    }
    // QR Code 連結開啟的好友邀請
    val pendingInvite by app.pendingInvite.collectAsState()
    LaunchedEffect(pendingInvite) {
        val code = pendingInvite ?: return@LaunchedEffect
        app.pendingInvite.value = null
        inviteConfirm = code
    }
    val pendingRoute by app.pendingRoute.collectAsState()
    LaunchedEffect(pendingRoute) {
        val r = pendingRoute ?: return@LaunchedEffect
        app.pendingRoute.value = null
        openRoute(nav, r) { tab = it }
    }

    val titles = listOf("生活管家", "我的物品", "穿搭", "行事曆", "社群")
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (tab == Tabs.HOME) "嗨，${app.tokens.displayName}" else titles[tab], fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { nav.navigate(Routes.SETTINGS) }) { Icon(Icons.Filled.Settings, "設定") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                val tabsDef = listOf(
                    Triple("首頁", Icons.Filled.Home, Tabs.HOME),
                    Triple("物品", Icons.AutoMirrored.Filled.List, Tabs.ITEMS),
                    Triple("穿搭", Icons.Filled.Face, Tabs.OUTFIT),
                    Triple("行事曆", Icons.Filled.DateRange, Tabs.CALENDAR),
                    Triple("社群", Icons.Filled.Person, Tabs.SOCIAL)
                )
                tabsDef.forEach { (label, icon, idx) ->
                    NavigationBarItem(
                        selected = tab == idx, onClick = { tab = idx }, label = { Text(label) },
                        icon = {
                            if (idx == Tabs.SOCIAL && unread > 0) BadgedBox(badge = { Badge { Text(if (unread > 99) "99+" else "$unread") } }) { Icon(icon, label) }
                            else Icon(icon, label)
                        }
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tabs.HOME -> HomeScreen(nav, onTab = { tab = it }, onCategory = { m -> itemsMain = m.name; tab = Tabs.ITEMS })
                Tabs.ITEMS -> ItemsScreen(nav, requestedMain = itemsMain, onRequestHandled = { itemsMain = null })
                Tabs.OUTFIT -> OutfitScreen(nav)
                Tabs.CALENDAR -> CalendarScreen(nav)
                Tabs.SOCIAL -> SocialScreen(nav, onUnreadChanged = { unread = it })
            }
        }
    }

    inviteConfirm?.let { code ->
        AlertDialog(
            onDismissRequest = { inviteConfirm = null },
            title = { Text("加好友") },
            text = { Text("你開啟了一個好友邀請連結。\n確定要接受並加對方為好友嗎？\n（只接受你認識的人傳來的 QR Code）") },
            confirmButton = {
                TextButton(onClick = {
                    inviteConfirm = null
                    scope.launch {
                        inviteResult = try {
                            val r = app.social.acceptInvite(code)
                            if (r.already) "你和 ${r.friend.display} 已經是好友了" else "已和 ${r.friend.display} 成為好友！"
                        } catch (e: Throwable) {
                            friendlyError(e)
                        }
                    }
                }) { Text("接受") }
            },
            dismissButton = { TextButton(onClick = { inviteConfirm = null }) { Text("取消") } }
        )
    }
    inviteResult?.let { msg ->
        AlertDialog(onDismissRequest = { inviteResult = null }, title = { Text("加好友") }, text = { Text(msg) },
            confirmButton = { TextButton(onClick = { inviteResult = null }) { Text("好") } })
    }
}

// ---------- 首頁 ----------

@Composable
fun HomeScreen(nav: NavHostController, onTab: (Int) -> Unit, onCategory: (MainCategory) -> Unit) {
    val app = app()
    val local = remember { app.local() }
    val changes by local.changes.collectAsState()
    var expiring by remember { mutableStateOf<List<Item>>(emptyList()) }
    var eco by remember { mutableStateOf<List<Item>>(emptyList()) }
    var low by remember { mutableStateOf<List<Item>>(emptyList()) }
    var today by remember { mutableStateOf<List<CalendarEvent>>(emptyList()) }
    var tasks by remember { mutableStateOf<List<CalendarEvent>>(emptyList()) }
    var counts by remember { mutableStateOf<Map<MainCategory, Int>>(emptyMap()) }
    var spend by remember { mutableStateOf(0.0) }
    val scope = rememberCoroutineScope()
    var ecoAlert by remember { mutableStateOf<List<Item>>(emptyList()) }

    LaunchedEffect(changes) {
        expiring = local.expiring(30)
        eco = local.ecoShoesToWear(ECO_SOLE_DAYS)
        // 環保鞋底超過 1 個月沒穿：每天第一次開啟時跳出警告
        if (eco.isNotEmpty() && ecoAlert.isEmpty()) {
            val key = "eco_popup:" + LocalDate.now()
            val shown = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                (local.wasNotified(key) != null).also { if (!it) local.markNotified(key) }
            }
            if (!shown) ecoAlert = eco
        }
        low = local.lowStock()
        val zone = ZoneId.systemDefault()
        val d = LocalDate.now()
        today = local.events(d.atStartOfDay(zone).toInstant().toEpochMilli(), d.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli())
        tasks = local.pendingTasks()
        counts = local.countsByMain()
        spend = local.spending(d.withDayOfMonth(1), d).values.sum()
    }

    if (ecoAlert.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { ecoAlert = emptyList() },
            title = { Text("⚠️ 環保鞋底該穿了") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("以下鞋子超過 1 個月沒穿，環保鞋底太久沒穿會水解脆化（鞋底變黏、龜裂、剝落）：", fontSize = 14.sp)
                    ecoAlert.forEach { shoe ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("• ${shoe.title}（${shoe.daysSinceWorn()} 天）", Modifier.weight(1f), fontSize = 14.sp)
                            TextButton(onClick = {
                                scope.launch { local.useItem(shoe.id, 1.0, "今天穿") }
                                ecoAlert = ecoAlert.filter { it.id != shoe.id }
                            }) { Text("今天穿了") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { ecoAlert = emptyList() }) { Text("知道了") } }
        )
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            // 類別統計
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(MainCategory.entries) { m ->
                    Card(
                        Modifier.width(92.dp).clickable { onCategory(m) },
                        colors = CardDefaults.cardColors(containerColor = Color.White)
                    ) {
                        Column(Modifier.padding(12.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(m.emoji, fontSize = 26.sp)
                            Text(m.label, fontSize = 13.sp, color = TextSoft)
                            Text("${counts[m] ?: 0}", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Brand)
                        }
                    }
                }
            }
            if (spend > 0) {
                Spacer(Modifier.height(8.dp))
                Text("本月購買花費：$${Item.fmt(spend)}", color = TextSoft, fontSize = 13.sp)
            }
        }

        item { SectionTitle("⏰ 即將到期（30 天內）") }
        if (expiring.isEmpty()) item { HintCard("目前沒有快到期的物品 👍") }
        items(expiring, key = { "e${it.id}" }) { ItemRow(it) { nav.navigate(Routes.item(it.id)) } }

        if (eco.isNotEmpty()) {
            item { SectionTitle("👟 環保鞋底該穿了") }
            items(eco, key = { "s${it.id}" }) { shoe ->
                ItemRow(shoe, extra = {
                    TextButton(onClick = { scope.launch { local.useItem(shoe.id, 1.0, "今天穿") } }) { Text("今天穿了") }
                }) { nav.navigate(Routes.item(shoe.id)) }
            }
        }
        if (low.isNotEmpty()) {
            item { SectionTitle("🛒 該補貨了") }
            items(low, key = { "l${it.id}" }) { ItemRow(it) { nav.navigate(Routes.item(it.id)) } }
        }

        item {
            SectionTitle("📅 今天", action = { TextButton(onClick = { onTab(Tabs.CALENDAR) }) { Text("行事曆") } })
        }
        if (today.isEmpty()) item { HintCard("今天沒有安排行程") }
        items(today, key = { "t${it.id}" }) { EventRow(it, onToggle = { e -> scope.launch { local.setDone(e.id, !e.done) } }) { onTab(Tabs.CALENDAR) } }

        val otherTasks = tasks.filter { t -> today.none { it.id == t.id } }
        if (otherTasks.isNotEmpty()) {
            item { SectionTitle("✅ 未完成的工作") }
            items(otherTasks.take(10), key = { "k${it.id}" }) { EventRow(it, showDate = true, onToggle = { e -> scope.launch { local.setDone(e.id, !e.done) } }) { onTab(Tabs.CALENDAR) } }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun HintCard(text: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Text(text, color = TextSoft, modifier = Modifier.padding(16.dp))
    }
}

@Composable
fun ItemRow(item: Item, extra: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ItemPhoto(item, 56.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title.ifBlank { "(未命名)" }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(item.main.label, item.sub, item.size).filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = 13.sp, color = TextSoft, maxLines = 1
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.stockText, fontSize = 12.sp, color = TextSoft)
                    ExpiryChip(item)
                    if (item.status != ItemStatus.ACTIVE) Chip(item.status.label, TextSoft)
                    if (item.shared) Chip("共享中", Brand)
                }
            }
            extra?.invoke()
        }
    }
}
