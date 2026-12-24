package com.lifeadmin.app.ui

import com.lifeadmin.app.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lifeadmin.app.data.model.Group
import com.lifeadmin.app.local.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemDetailScreen(id: Long, onBack: () -> Unit, onEdit: (Long) -> Unit) {
    val app = app()
    val local = remember { app.local() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val changes by local.changes.collectAsState()
    var item by remember { mutableStateOf<Item?>(null) }
    var logs by remember { mutableStateOf<List<UsageLog>>(emptyList()) }
    var batches by remember { mutableStateOf<List<ItemBatch>>(emptyList()) }
    var batchMenu by remember { mutableStateOf<ItemBatch?>(null) }
    var batchExpiryEdit by remember { mutableStateOf<ItemBatch?>(null) }
    var restockEdit by remember { mutableStateOf<RestockEditTarget?>(null) }
    var confirmUseUp by remember { mutableStateOf(false) }
    var confirmFinish by remember { mutableStateOf(false) }
    var batchDiscard by remember { mutableStateOf<ItemBatch?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var statusConfirm by remember { mutableStateOf<ItemStatus?>(null) }
    var amountDialog by remember { mutableStateOf<String?>(null) } // "use" / "restock"
    var shareDialog by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var groups by remember { mutableStateOf<List<Group>>(emptyList()) }
    var viewPhoto by remember { mutableStateOf<java.io.File?>(null) }

    LaunchedEffect(id, changes) {
        item = local.item(id)
        logs = local.usageLogs(id)
        batches = local.batches(id)
        loaded = true
    }
    // 共享中的物品：先取回群組成員的使用 / 補充
    LaunchedEffect(id) {
        if (local.item(id)?.shared == true) runCatching { app.social.syncAdjustments(local) }
    }
    LaunchedEffect(item?.shared) {
        if (item?.shared == true) groups = runCatching { app.social.groups() }.getOrDefault(emptyList())
    }

    /** 共享中的物品有變動時，自動把最新資料上傳 */
    fun syncShare() {
        val it = item ?: return
        scope.launch {
            val fresh = local.item(it.id) ?: return@launch
            if (fresh.shared) runCatching { app.social.share(local, fresh, fresh.shareGroups, uploadPhoto = false) }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(tr("物品資料")) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } },
            actions = {
                IconButton(onClick = { onEdit(id) }) { Icon(Icons.Filled.Edit, tr("編輯")) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, tr("更多")) }
                    DropdownMenu(menu, { menu = false }) {
                        val st = item?.status
                        if (st == ItemStatus.ACTIVE) {
                            (if (item?.useType == UseType.REUSABLE) listOf(ItemStatus.BROKEN, ItemStatus.DISCARDED, ItemStatus.GIVEN) // 可重複使用另有「使用完畢」按鈕
                             else listOf(ItemStatus.USED_UP, ItemStatus.BROKEN, ItemStatus.DISCARDED, ItemStatus.GIVEN)).forEach { s ->
                                DropdownMenuItem(text = { Text(tr("標記為「{0}」", s.label)) }, onClick = { menu = false; statusConfirm = s })
                            }
                        }
                        DropdownMenuItem(text = { Text(tr("刪除物品"), color = Danger) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = Danger) },
                            onClick = { menu = false; confirmDelete = true })
                    }
                }
            }
        )
    }) { pad ->
        val it = item
        if (!loaded) { Box(Modifier.padding(pad)) { Loading() }; return@Scaffold }
        if (it == null) { Box(Modifier.padding(pad)) { EmptyState("🔍", tr("找不到此物品")) }; return@Scaffold }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item {
                val f = remember(it.photo) { app.photos.file(it.photo) }
                Box(Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(16.dp)).background(BrandLight)
                    .clickable(enabled = f != null) { viewPhoto = f }, contentAlignment = Alignment.Center) {
                    if (f != null) AsyncImage(f, it.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Text(it.main.emoji, fontSize = 72.sp)
                }
                Spacer(Modifier.height(12.dp))
                Text(it.title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Chip("${it.main.emoji} ${it.main.label}${if (it.sub.isNotBlank()) " / ${tr(it.sub)}" else ""}", Brand)
                    Chip(it.statusLabel, if (it.status == ItemStatus.ACTIVE) Ok else TextSoft)
                    ExpiryChip(it)
                    if (it.ecoSole) Chip(tr("環保鞋底"), Warn)
                }
                Spacer(Modifier.height(8.dp))
                Text(it.stockText, fontSize = 18.sp, color = Brand, fontWeight = FontWeight.Medium)
                it.lastUsedAt?.let { t -> Text(tr("最後使用：{0}", t.fmtDateTime()), color = TextSoft, fontSize = 13.sp) }
                if (it.ecoSole && it.status == ItemStatus.ACTIVE) {
                    val days = it.daysSinceWorn()
                    Spacer(Modifier.height(6.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = (if (days >= ECO_SOLE_DAYS) Danger else Ok).copy(alpha = 0.12f))) {
                        Text(
                            if (days >= ECO_SOLE_DAYS) tr("⚠️ 已經 {0} 天沒穿了！環保鞋底太久沒穿會水解脆化，請穿一下（穿完按「今天穿了」）", days)
                            else tr("👟 環保鞋底：{0}至今 {1} 天，超過 {2} 天會提醒", if (it.lastUsedAt == null) tr("建立後") else tr("上次穿後"), days, ECO_SOLE_DAYS),
                            color = if (days >= ECO_SOLE_DAYS) Danger else TextSoft, fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                // 使用動作
                Spacer(Modifier.height(12.dp))
                if (it.status == ItemStatus.ACTIVE) {
                    if (it.useType != UseType.REUSABLE) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                scope.launch { local.useItem(it.id); syncShare(); app.social.reportOwnerLog(it, "use", 1.0); context.toast(tr("已記錄使用一次")) }
                            }, modifier = Modifier.weight(1f)) { Text(if (it.main == MainCategory.CLOTHES || it.main == MainCategory.SHOES) tr("今天穿了") else tr("使用一次")) }
                            OutlinedButton(onClick = { amountDialog = "use" }, modifier = Modifier.weight(1f)) { Text(tr("使用多份")) }
                        }
                    } else if (it.ecoSole) {
                        // 可重複使用不顯示「使用一次」；環保鞋底仍需記錄穿著日期，保留「今天穿了」
                        Button(onClick = {
                            scope.launch { local.useItem(it.id, note = tr("今天穿")); syncShare(); context.toast(tr("已記錄今天穿了")) }
                        }, modifier = Modifier.fillMaxWidth()) { Text(tr("今天穿了")) }
                    }
                    // 可使用 N 次（例如食物一罐分多次吃）：可以直接標記已使用完
                    if (it.useType == UseType.PORTION) {
                        OutlinedButton(
                            onClick = { confirmUseUp = true }, modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger)
                        ) { Text(tr("✔ 已使用完（直接結束此物品）")) }
                    }
                    // 可重複使用（衣服、鞋子、電子設備…）：「使用完畢」= 1 個單位使用結束，數量 - 1
                    if (it.useType == UseType.REUSABLE) {
                        OutlinedButton(
                            onClick = { confirmFinish = true }, modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger)
                        ) { Text(tr("✔ 使用完畢（數量 -1）")) }
                    }
                } else {
                    OutlinedButton(onClick = { scope.launch { local.setStatus(it.id, ItemStatus.ACTIVE); syncShare() } },
                        modifier = Modifier.fillMaxWidth()) { Text(tr("恢復為使用中")) }
                }
                // 補貨：所有物品都可以（用完的補貨後會自動恢復為使用中），並可填這批的有效期限
                Button(
                    onClick = { amountDialog = "restock" }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Ok)
                ) { Text(tr("＋ 補貨 / 新增數量（可填新的有效期限）")) }

                // 共享
                Spacer(Modifier.height(12.dp))
                Card(colors = CardDefaults.cardColors(containerColor = if (it.shared) BrandLight else Color.White)) {
                    Column(Modifier.padding(14.dp).fillMaxWidth()) {
                        if (it.shared) {
                            val names = it.shareGroups.mapNotNull { g -> groups.firstOrNull { x -> x.id == g }?.name }
                            Text(tr("🔗 共享中"), fontWeight = FontWeight.Bold)
                            Text(if (names.isEmpty()) tr("（群組載入中…）") else tr("群組：") + names.joinToString("、"), color = TextSoft, fontSize = 13.sp)
                            if (it.shareDirty) Text(tr("尚有變更未上傳，連上網路後會自動同步"), color = Warn, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { shareDialog = true }, enabled = !busy) { Text(tr("變更群組")) }
                                TextButton(onClick = {
                                    busy = true
                                    scope.launch {
                                        try { app.social.unshare(local, it); context.toast(tr("已停止共享")) }
                                        catch (e: Throwable) { friendlyError(e)?.let(context::toast) }
                                        finally { busy = false }
                                    }
                                }, enabled = !busy) { Text(tr("停止共享"), color = Danger) }
                            }
                        } else {
                            Text(tr("與家人朋友共享"), fontWeight = FontWeight.Bold)
                            Text(tr("選擇群組後，群組成員就能看到這件物品（只能看，不能修改；你可以隨時停止共享）"), color = TextSoft, fontSize = 13.sp)
                            TextButton(onClick = { shareDialog = true }) { Text(tr("共享到群組…")) }
                        }
                    }
                }

                SectionTitle(tr("詳細資料"))
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        InfoRow(tr("品牌"), it.brand)
                        InfoRow("Size", it.size)
                        InfoRow(tr("使用方式"), it.useType.label + if (it.useType == UseType.PORTION) tr("（每{0} {1} 次）", tr(it.unit), Item.fmt(it.portions)) else "")
                        InfoRow(tr("數量"), "${Item.fmt(it.quantity)} ${tr(it.unit)}")
                        InfoRow(tr("購買日期"), it.purchaseDate?.fmt())
                        InfoRow(tr("製造日期"), it.mfgDate?.fmt())
                        InfoRow(if (it.main == MainCategory.ELECTRONICS) tr("保固到期") else tr("有效期限"), it.expiryDate?.fmt())
                        InfoRow(tr("購買地點"), it.purchasePlace)
                        InfoRow(tr("存放位置"), it.storage.ifBlank { if (it.storagePhoto != null) tr("（見照片）") else "" })
                        val sf = remember(it.storagePhoto) { app.photos.file(it.storagePhoto) }
                        if (sf != null) {
                            AsyncImage(sf, tr("存放位置照片"), contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(160.dp)
                                    .clip(RoundedCornerShape(12.dp)).clickable { viewPhoto = sf })
                        }
                        InfoRow(tr("價格"), it.price?.let { p -> "$" + Item.fmt(p) })
                        InfoRow(tr("補貨提醒"), it.lowStock?.let { l -> tr("低於 {0}", Item.fmt(l)) })
                        InfoRow(tr("附註"), it.note)
                        InfoRow(tr("建立時間"), it.createdAt.fmtDateTime())
                    }
                }
                if (batches.isNotEmpty()) {
                    SectionTitle(tr("庫存批次（{0}）", batches.size))
                    Text(tr("使用時會先扣最早到期的那一批"), color = TextSoft, fontSize = 12.sp)
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                            batches.forEachIndexed { i, b ->
                                if (i > 0) HorizontalDivider()
                                Row(Modifier.fillMaxWidth().clickable { batchMenu = b }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${Item.fmt(b.left)} ${tr(it.unit)}", fontWeight = FontWeight.Medium)
                                        Text(listOfNotNull(
                                            b.purchaseDate?.let { d -> tr("購於 {0}", d.fmt()) }, b.place.ifBlank { null },
                                            b.price?.let { p -> "$" + Item.fmt(p) }, b.note.ifBlank { null }?.let { n -> tr(n) }
                                        ).joinToString(" · ").ifBlank { "—" }, color = TextSoft, fontSize = 12.sp)
                                    }
                                    val days = b.expiryDate?.let { d -> java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(), d) }
                                    when {
                                        b.expiryDate == null -> Chip(tr("無期限"), TextSoft)
                                        days!! < 0 -> Chip(tr("已過期 {0}", b.expiryDate.fmt()), Danger)
                                        days <= 7 -> Chip(tr("{0} 到期", b.expiryDate.fmt()), Warn)
                                        else -> Chip(tr("{0} 到期", b.expiryDate.fmt()), Ok)
                                    }
                                }
                            }
                        }
                    }
                }
                SectionTitle(tr("使用紀錄（{0}）", logs.size))
                if (logs.isEmpty()) Text(tr("尚無紀錄"), color = TextSoft)
            }
            items(logs, key = { l -> l.id }) { l ->
                val editable = l.action == UsageAction.RESTOCK
                Row(Modifier.fillMaxWidth().then(if (editable) Modifier.clickable {
                    scope.launch {
                        val b = local.batchForLog(l)
                        restockEdit = RestockEditTarget(b?.id, l.id, l.expiryDate, b?.purchaseDate, l.place, l.price, l.note)
                    }
                } else Modifier).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(l.at.fmtDateTime(), color = TextSoft, fontSize = 13.sp, modifier = Modifier.width(130.dp))
                    Text(l.action.label + when (l.action) {
                        UsageAction.USE -> if (l.amount != 1.0) " ×${Item.fmt(l.amount)}" else ""
                        UsageAction.RESTOCK -> " +${Item.fmt(l.amount)}"
                        else -> ""
                    } + if (l.note.isNotBlank()) "（${tr(l.note)}）" else "", modifier = Modifier.weight(1f))
                    if (editable) Text("✏️", fontSize = 14.sp, color = TextSoft)
                }
                LogExtra(l)
                HorizontalDivider()
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }

    viewPhoto?.let { f -> PhotoViewer(f) { viewPhoto = null } }
    val cur = item
    if (confirmDelete && cur != null) ConfirmDialog(tr("刪除物品"), tr("確定要刪除「{0}」及所有使用紀錄嗎？", cur.title) + if (cur.shared) tr("\n（也會停止共享）") else "",
        tr("刪除"), danger = true, onDismiss = { confirmDelete = false }) {
        scope.launch {
            if (cur.shared) runCatching { app.social.unshareDeleted(cur.uuid) }
            local.deleteItem(cur.id)
            app.photos.delete(cur.photo)
            app.photos.delete(cur.storagePhoto)
            onBack()
        }
    }
    if (confirmUseUp && cur != null) ConfirmDialog(
        tr("已使用完"), tr("「{0}」剩餘的 {1} 將歸零，並移到「已結束」清單（之後補貨可恢復）。", cur.title, cur.stockText),
        tr("已使用完"), danger = true, onDismiss = { confirmUseUp = false }
    ) {
        scope.launch {
            local.useUp(cur.id)
            syncShare()
            context.toast(tr("已標記為已使用完"))
        }
    }
    if (confirmFinish && cur != null) ConfirmDialog(
        tr("使用完畢"),
        if (cur.quantity <= 1.0) tr("「{0}」最後 1 {1} 使用完畢，數量歸零後會移到「已結束」清單（之後補貨或恢復可再使用）。", cur.title, tr(cur.unit))
        else tr("「{0}」1 {1} 使用完畢，數量 {2} → {3}。", cur.title, tr(cur.unit), Item.fmt(cur.quantity), Item.fmt(cur.quantity - 1)),
        tr("使用完畢"), danger = true, onDismiss = { confirmFinish = false }
    ) {
        scope.launch {
            val u = local.finishOne(cur.id, tr("使用完畢 1 {0}", tr(cur.unit)))
            syncShare()
            app.social.reportOwnerLog(cur, "use", 1.0, note = tr("使用完畢"))
            context.toast(if (u?.status == ItemStatus.USED_UP) tr("已全部使用完畢，移到「已結束」") else tr("已使用完畢 1 {0}，剩 {1}", tr(cur.unit), Item.fmt(u?.quantity ?: 0.0)))
        }
    }
    statusConfirm?.let { s ->
        if (cur != null) ConfirmDialog(tr("標記為「{0}」", s.label), tr("「{0}」將移到「已結束」清單，之後也可以恢復。", cur.title), onDismiss = { statusConfirm = null }) {
            scope.launch { local.setStatus(cur.id, s); syncShare() }
        }
    }
    amountDialog?.let { mode ->
        if (cur != null && mode == "use") AmountDialog(
            title = tr("使用多份"),
            label = if (cur.useType == UseType.PORTION) tr("使用幾次") else tr("使用多少{0}", cur.unit),
            onDismiss = { amountDialog = null }
        ) { v ->
            amountDialog = null
            scope.launch {
                local.useItem(cur.id, v)
                syncShare()
                app.social.reportOwnerLog(cur, "use", v)
            }
        }
        if (cur != null && mode == "restock") RestockDialog(cur, onDismiss = { amountDialog = null }) { r ->
            amountDialog = null
            scope.launch {
                local.restock(cur.id, r.units, r.note, r.expiry, r.purchaseDate, r.place, r.price)
                syncShare()
                app.social.reportOwnerLog(cur, "restock", r.units, r.expiry, r.note)
                context.toast(tr("已補貨 {0} {1}", Item.fmt(r.units), cur.unit) + (r.expiry?.let { d -> tr("，有效期限 {0}", d.fmt()) } ?: ""))
            }
        }
    }
    batchMenu?.let { b ->
        AlertDialog(
            onDismissRequest = { batchMenu = null },
            title = { Text(tr("這一批：{0} {1}", Item.fmt(b.left), cur?.unit.orEmpty())) },
            text = {
                Text(listOfNotNull(
                    tr("有效期限：") + (b.expiryDate?.fmt() ?: tr("未設定")),
                    b.purchaseDate?.let { d -> tr("購買日期：{0}", d.fmt()) },
                    b.place.ifBlank { null }?.let { p -> tr("購買地點：{0}", p) },
                    b.price?.let { p -> tr("價格：\$") + Item.fmt(p) },
                    b.note.ifBlank { null }?.let { n -> tr("備註：{0}", n) }
                ).joinToString("\n"))
            },
            confirmButton = {
                TextButton(onClick = {
                    batchMenu = null
                    restockEdit = RestockEditTarget(b.id, null, b.expiryDate, b.purchaseDate, b.place, b.price, b.note)
                }) { Text(tr("修改資訊")) }
            },
            dismissButton = { TextButton(onClick = { batchMenu = null; batchDiscard = b }) { Text(tr("丟棄這一批"), color = Danger) } }
        )
    }
    batchExpiryEdit?.let { b ->
        var d by remember(b.id) { mutableStateOf(b.expiryDate) }
        AlertDialog(
            onDismissRequest = { batchExpiryEdit = null },
            title = { Text(tr("修改這一批的有效期限")) },
            text = { DateField(tr("有效期限"), d, { d = it }) },
            confirmButton = { TextButton(onClick = { batchExpiryEdit = null; scope.launch { local.setBatchExpiry(b.id, d); syncShare() } }) { Text(tr("儲存")) } },
            dismissButton = { TextButton(onClick = { batchExpiryEdit = null }) { Text(tr("取消")) } }
        )
    }
    restockEdit?.let { t ->
        RestockEditDialog(t, electronics = cur?.main == MainCategory.ELECTRONICS, onDismiss = { restockEdit = null }) { e ->
            restockEdit = null
            scope.launch {
                local.editRestock(t.batchId, t.logId, e.expiry, e.purchaseDate, e.place, e.price, e.note)
                syncShare()
                context.toast(tr("已更新補貨資訊"))
            }
        }
    }
    batchDiscard?.let { b ->
        if (cur != null) ConfirmDialog(tr("丟棄這一批"), tr("將扣除 {0} {1}", Item.fmt(b.left), cur.unit) + (b.expiryDate?.let { d -> tr("（{0} 到期）", d.fmt()) } ?: "") + tr("，並留下紀錄。"),
            tr("丟棄"), danger = true, onDismiss = { batchDiscard = null }) {
            scope.launch { local.discardBatch(b.id); syncShare() }
        }
    }
    if (shareDialog && cur != null) ShareToGroupsDialog(cur.shareGroups, onDismiss = { shareDialog = false }) { ids ->
        shareDialog = false
        busy = true
        scope.launch {
            try {
                if (ids.isEmpty()) app.social.unshare(local, cur) else app.social.share(local, cur, ids)
                context.toast(if (ids.isEmpty()) tr("已停止共享") else tr("已共享到 {0} 個群組", ids.size))
            } catch (e: Throwable) {
                friendlyError(e)?.let(context::toast)
            } finally {
                busy = false
            }
        }
    }
}

/** 紀錄的補充資訊：有效期限、購買地點、價格、共享成員 */
@Composable
fun LogExtra(l: UsageLog) {
    val parts = listOfNotNull(
        l.actor.ifBlank { null }?.let { "👤 $it" },
        l.expiryDate?.let { tr("有效期限 {0}", it.fmt()) },
        l.place.ifBlank { null }?.let { "📍 $it" },
        l.price?.let { "$" + Item.fmt(it) }
    )
    if (parts.isNotEmpty()) Text(parts.joinToString("  "), color = TextSoft, fontSize = 12.sp, modifier = Modifier.padding(start = 130.dp, bottom = 4.dp))
}

/** 要修改的補貨資訊（批次 / 補貨紀錄，至少有一個） */
data class RestockEditTarget(
    val batchId: Long?, val logId: Long?, val expiry: java.time.LocalDate?, val purchaseDate: java.time.LocalDate?,
    val place: String, val price: Double?, val note: String
)

@Composable
fun RestockEditDialog(t: RestockEditTarget, electronics: Boolean, onDismiss: () -> Unit, onOk: (RestockEditTarget) -> Unit) {
    var expiry by remember(t) { mutableStateOf(t.expiry) }
    var purchase by remember(t) { mutableStateOf(t.purchaseDate) }
    var place by remember(t) { mutableStateOf(t.place) }
    var price by remember(t) { mutableStateOf(t.price?.let { Item.fmt(it) } ?: "") }
    var note by remember(t) { mutableStateOf(t.note) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(tr("修改補貨資訊")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DateField(if (electronics) tr("保固到期日") else tr("有效期限"), expiry, { expiry = it })
                if (t.batchId != null) DateField(tr("購買日期"), purchase, { purchase = it })
                OutlinedTextField(place, { place = it.take(60) }, label = { Text(tr("購買地點")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(price, { price = it.filter { c -> c.isDigit() || c == '.' }.take(10) }, label = { Text(tr("價格")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it.take(100) }, label = { Text(tr("備註")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (t.batchId == null) Text(tr("這一批已用完，只會修改紀錄"), color = TextSoft, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onOk(t.copy(expiry = expiry, purchaseDate = purchase, place = place.trim(), price = price.toDoubleOrNull(), note = note.trim()))
            }) { Text(tr("儲存")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

data class RestockInput(val units: Double, val expiry: java.time.LocalDate?, val purchaseDate: java.time.LocalDate?, val place: String, val price: Double?, val note: String)

/** 補貨：數量 + 這一批的有效期限、購買日期、地點、價格 */
@Composable
fun RestockDialog(item: Item, onDismiss: () -> Unit, onOk: (RestockInput) -> Unit) {
    var units by remember { mutableStateOf("1") }
    var expiry by remember { mutableStateOf<java.time.LocalDate?>(null) }
    var purchase by remember { mutableStateOf<java.time.LocalDate?>(java.time.LocalDate.now()) }
    var place by remember { mutableStateOf(item.purchasePlace) }
    var price by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(tr("補貨")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(units, { units = it.filter { c -> c.isDigit() || c == '.' }.take(8) }, label = { Text(tr("補多少{0}", item.unit)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                DateField(if (item.main == MainCategory.ELECTRONICS) tr("這批的保固到期日") else tr("這批的有效期限"), expiry, { expiry = it })
                Text(tr("不同有效期限會分批記錄，使用時先扣最早到期的"), color = TextSoft, fontSize = 12.sp)
                DateField(tr("購買日期"), purchase, { purchase = it })
                OutlinedTextField(place, { place = it.take(60) }, label = { Text(tr("購買地點")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(price, { price = it.filter { c -> c.isDigit() || c == '.' }.take(10) }, label = { Text(tr("價格")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it.take(100) }, label = { Text(tr("備註")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                units.toDoubleOrNull()?.takeIf { it > 0 }?.let { onOk(RestockInput(it, expiry, purchase, place.trim(), price.toDoubleOrNull(), note.trim())) }
            }) { Text(tr("確定")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

@Composable
fun AmountDialog(title: String, label: String, onDismiss: () -> Unit, onOk: (Double) -> Unit) {
    var v by remember { mutableStateOf("1") }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            OutlinedTextField(v, { v = it.filter { c -> c.isDigit() || c == '.' }.take(8) }, label = { Text(label) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        },
        confirmButton = { TextButton(onClick = { v.toDoubleOrNull()?.takeIf { it > 0 }?.let(onOk) }) { Text(tr("確定")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

/** 選擇要共享到哪些群組（需連線） */
@Composable
fun ShareToGroupsDialog(selected: List<Long>, onDismiss: () -> Unit, onConfirm: (List<Long>) -> Unit) {
    val app = app()
    var groups by remember { mutableStateOf<List<Group>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val chosen = remember { mutableStateListOf<Long>().apply { addAll(selected) } }
    LaunchedEffect(Unit) {
        try { groups = app.social.groups() } catch (e: Throwable) { error = friendlyError(e) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("共享到群組")) },
        text = {
            Column {
                val g = groups
                when {
                    error != null -> ErrorText(error)
                    g == null -> CircularProgressIndicator()
                    g.isEmpty() -> Text(tr("你還沒有加入任何群組。請先到「社群 → 群組」建立群組（例如：家庭）。"))
                    else -> g.forEach { grp ->
                        Row(Modifier.fillMaxWidth().clickable { if (grp.id in chosen) chosen.remove(grp.id) else chosen.add(grp.id) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(grp.id in chosen, { c -> if (c) chosen.add(grp.id) else chosen.remove(grp.id) })
                            Text(tr("{0}（{1} 人）", grp.name, grp.memberCount))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(chosen.toList()) }, enabled = groups != null) { Text(tr("確定")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}
