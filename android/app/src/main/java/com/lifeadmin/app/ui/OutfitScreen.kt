package com.lifeadmin.app.ui

import com.lifeadmin.app.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.lifeadmin.app.Routes
import com.lifeadmin.app.local.*
import kotlinx.coroutines.launch

/**
 * 穿搭頁：從上到下 帽子 / 外套 / 上衣 / 褲子(裙子) / 鞋子，每列左右滑動切換。
 * 沒有資料的列不顯示；帽子、外套可切換是否加入。
 */
@Composable
fun OutfitScreen(nav: NavHostController) {
    val app = app()
    val local = remember { app.local() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val changes by local.changes.collectAsState()
    var bySlot by remember { mutableStateOf<Map<OutfitSlot, List<Item>>?>(null) }
    var outfits by remember { mutableStateOf<List<Outfit>>(emptyList()) }
    var withHat by rememberSaveable { mutableStateOf(true) }
    var withOuter by rememberSaveable { mutableStateOf(false) }
    var saveDialog by remember { mutableStateOf(false) }
    var deleteOutfit by remember { mutableStateOf<Outfit?>(null) }
    // AI 模擬穿搭
    var quota by remember { mutableStateOf<com.lifeadmin.app.data.model.TryOnQuota?>(null) }
    var askConsent by remember { mutableStateOf(false) }
    var generating by remember { mutableStateOf(false) }
    var tryOnResult by remember { mutableStateOf<TryOnShown?>(null) }
    var vipDialog by remember { mutableStateOf(false) }
    var tryOnCount by remember { mutableIntStateOf(0) }
    val tryOnPrefs = remember { context.getSharedPreferences("tryon", android.content.Context.MODE_PRIVATE) }
    LaunchedEffect(Unit) {
        quota = runCatching { app.social.tryOnQuota() }.getOrNull()
        if (com.lifeadmin.app.data.MeState.me.value == null) runCatching { app.auth.me() }
    }

    LaunchedEffect(changes) {
        bySlot = OutfitSlot.entries.associateWith { local.itemsForSlot(it) }
        outfits = local.outfits()
        tryOnCount = local.tryOnHistory().size
    }
    val data = bySlot ?: run { Loading(); return }
    if (data.values.all { it.isEmpty() }) {
        EmptyState("👗", tr("還沒有衣服或鞋子。\n新增「衣服」（細類選帽子、上衣、外套、褲子、裙子）或「鞋子」後，就能在這裡搭配。")) {
            Button(onClick = { nav.navigate(Routes.itemEdit(0, MainCategory.CLOTHES.name)) }) { Text(tr("新增衣服")) }
        }
        return
    }

    // 每列的 PagerState
    val pagers = OutfitSlot.entries.associateWith { slot -> rememberPagerState { data[slot].orEmpty().size } }
    val visible = OutfitSlot.entries.filter { slot ->
        data[slot].orEmpty().isNotEmpty() && when (slot) {
            OutfitSlot.HAT -> withHat
            OutfitSlot.OUTER -> withOuter
            else -> true
        }
    }
    fun current(slot: OutfitSlot): Item? = data[slot].orEmpty().getOrNull(pagers.getValue(slot).currentPage)

    // ---- AI 模擬穿搭 ----
    fun selection() = visible.mapNotNull { s -> current(s)?.let { s.name to it } }
    fun tryOnKey(sel: List<Pair<String, Item>>): String {
        val p = com.lifeadmin.app.data.MeState.me.value?.profile
        val raw = sel.joinToString("|") { (s, i) -> "$s:${i.id}:${i.photo}:${i.sub}:${i.title}" } +
            "#${p?.gender}:${p?.heightCm}:${p?.weightKg}:${p?.birthday}"
        return java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(32)
    }
    fun generate() {
        val sel = selection()
        if (sel.isEmpty()) return
        val key = tryOnKey(sel)
        generating = true
        scope.launch {
            runCatching { app.social.tryOn(sel) }
                .onSuccess { (bytes, remaining) ->
                    quota = quota?.copy(remaining = remaining)
                    val name = app.photos.saveTryOn(bytes)
                    local.addTryOn(key, name, sel.map { (s, i) -> "${OutfitSlot.valueOf(s).label}：${i.title.ifBlank { i.sub }}" })
                    val f = app.photos.tryOnFile(name) ?: return@onSuccess
                    // 自動存一份到手機相簿（Android 10 以上不需權限）
                    val inGallery = android.os.Build.VERSION.SDK_INT >= 29 && app.photos.exportToGallery(f)
                    tryOnResult = TryOnShown(f, System.currentTimeMillis(), inGallery)
                }
                .onFailure { e ->
                    friendlyError(e)?.let(context::toast)
                    quota = runCatching { app.social.tryOnQuota() }.getOrNull() ?: quota
                }
            generating = false
        }
    }
    fun startTryOn() {
        val q = quota
        when {
            q != null && !q.vip -> vipDialog = true
            q != null && !q.enabled -> context.toast(tr("AI 模擬穿搭尚未啟用"))
            !tryOnPrefs.getBoolean("consent", false) -> askConsent = true
            else -> {
                scope.launch {
                    // 同一組衣物生成過：直接顯示上次的結果，不扣次數
                    val cached = local.latestTryOn(tryOnKey(selection()))?.let { app.photos.tryOnFile(it.file) }
                    if (cached != null) tryOnResult = TryOnShown(cached, cached.lastModified())
                    else if (q != null && q.remaining <= 0) context.toast(tr("今天的 AI 模擬穿搭次數已用完，明天再試"))
                    else generate()
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (data[OutfitSlot.HAT].orEmpty().isNotEmpty()) FilterChip(withHat, { withHat = !withHat }, label = { Text(tr("🧢 帽子")) })
            if (data[OutfitSlot.OUTER].orEmpty().isNotEmpty()) FilterChip(withOuter, { withOuter = !withOuter }, label = { Text(tr("🧥 加外套")) })
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                scope.launch { visible.forEach { s -> pagers.getValue(s).let { p -> if (p.pageCount > 1) p.animateScrollToPage((0 until p.pageCount).random()) } } }
            }) { Text(tr("🎲 隨機")) }
        }

        visible.forEach { slot ->
            SlotRow(slot, data.getValue(slot), pagers.getValue(slot), height = when (slot) {
                OutfitSlot.HAT, OutfitSlot.SHOES -> 110.dp
                OutfitSlot.BOTTOM -> 170.dp
                else -> 150.dp
            }) { nav.navigate(Routes.item(it.id)) }
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val ids = visible.mapNotNull { current(it)?.id }
                scope.launch { local.wear(ids); context.toast(tr("已記錄今天穿的 {0} 件", ids.size)) }
            }, modifier = Modifier.weight(1f)) { Text(tr("今天穿這套")) }
            OutlinedButton(onClick = { saveDialog = true }, modifier = Modifier.weight(1f)) { Text(tr("儲存搭配")) }
        }

        Spacer(Modifier.height(8.dp))
        FilledTonalButton(onClick = ::startTryOn, enabled = !generating, modifier = Modifier.fillMaxWidth()) {
            Text(
                when {
                    quota == null -> tr("✨ AI 模擬穿搭")
                    quota?.vip == false -> tr("👑 AI 模擬穿搭（VIP 專屬）")
                    quota?.enabled == false -> tr("✨ AI 模擬穿搭（尚未啟用）")
                    else -> tr("✨ AI 模擬穿搭（今天剩 {0} 次）", quota?.remaining ?: 0)
                }
            )
        }
        if (tryOnCount > 0) TextButton(onClick = { nav.navigate(Routes.TRYON_HISTORY) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(tr("🖼 AI 穿搭紀錄（{0} 張）", tryOnCount))
        }

        if (outfits.isNotEmpty()) {
            SectionTitle(tr("我的搭配"))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(outfits, key = { it.id }) { o ->
                    InputChip(
                        selected = false,
                        onClick = {
                            withHat = o.hat != null; withOuter = o.outer != null
                            scope.launch {
                                OutfitSlot.entries.forEach { s ->
                                    val idx = data[s].orEmpty().indexOfFirst { it.id == o.idFor(s) }
                                    if (idx >= 0) pagers.getValue(s).animateScrollToPage(idx)
                                }
                            }
                        },
                        label = { Text(o.name) },
                        trailingIcon = { Text("✕", modifier = Modifier.padding(start = 4.dp).clickableNoRipple { deleteOutfit = o }) }
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (saveDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { saveDialog = false },
            title = { Text(tr("儲存搭配")) },
            text = { OutlinedTextField(name, { name = it.take(20) }, label = { Text(tr("名稱（例：上班日、週末出遊）")) }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    saveDialog = false
                    scope.launch {
                        local.saveOutfit(
                            Outfit(
                                name = name.ifBlank { tr("搭配 {0}", outfits.size + 1) },
                                hat = if (OutfitSlot.HAT in visible) current(OutfitSlot.HAT)?.id else null,
                                outer = if (OutfitSlot.OUTER in visible) current(OutfitSlot.OUTER)?.id else null,
                                top = current(OutfitSlot.TOP)?.id,
                                bottom = current(OutfitSlot.BOTTOM)?.id,
                                shoes = current(OutfitSlot.SHOES)?.id
                            )
                        )
                        context.toast(tr("已儲存"))
                    }
                }) { Text(tr("儲存")) }
            },
            dismissButton = { TextButton(onClick = { saveDialog = false }) { Text(tr("取消")) } }
        )
    }
    if (vipDialog) VipDialog {
        vipDialog = false
        scope.launch { quota = runCatching { app.social.tryOnQuota() }.getOrNull() ?: quota }
    }
    if (askConsent) {
        val p = com.lifeadmin.app.data.MeState.me.value?.profile
        val missing = p == null || p.heightCm == null || p.weightKg == null || p.gender.isNullOrBlank()
        AlertDialog(
            onDismissRequest = { askConsent = false },
            title = { Text(tr("AI 模擬穿搭")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("AI 會畫出一位和你體型相近的虛構模特兒，穿上目前選的這套衣服，讓你看大概的搭配效果。"))
                    Text(tr("會傳送給 Google Gemini 的資料：\n• 個人資料中的性別、年齡、身高、體重\n• 選中衣物的照片與名稱\n\n不會傳送你本人的照片、姓名或帳號。"), color = TextSoft, fontSize = 13.sp)
                    Text(tr("每人每天可生成 {0} 次；同一套搭配生成過會保存在手機，再看不會扣次數。", quota?.limit ?: 3), color = TextSoft, fontSize = 13.sp)
                    if (missing) Text(tr("提示：到「設定 → 編輯個人資訊」填寫性別、身高、體重，結果會更接近你的身形。"), color = Accent, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askConsent = false
                    tryOnPrefs.edit().putBoolean("consent", true).apply()
                    startTryOn()
                }) { Text(tr("同意並生成")) }
            },
            dismissButton = { TextButton(onClick = { askConsent = false }) { Text(tr("取消")) } }
        )
    }
    if (generating) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(tr("AI 生成中…")) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CircularProgressIndicator()
                    Text(tr("大約需要 10～40 秒，請勿離開此頁"))
                }
            },
            confirmButton = {}
        )
    }
    tryOnResult?.let { r ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { tryOnResult = null }) {
            Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("AI 模擬穿搭"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    AsyncImage(
                        model = coil.request.ImageRequest.Builder(context).data(r.file)
                            .memoryCacheKey("${r.file.name}:${r.version}").diskCachePolicy(coil.request.CachePolicy.DISABLED).build(),
                        contentDescription = tr("AI 模擬穿搭"),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).clip(RoundedCornerShape(12.dp))
                    )
                    Text(tr("這是 AI 產生的示意圖，只供參考大概的搭配效果，衣物細節和實際穿起來可能不同。"), color = TextSoft, fontSize = 12.sp)
                    if (r.inGallery) Text(tr("✔ 已自動存到手機相簿（Pictures/LifeAdmin）"), color = Brand, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { tryOnResult = null; nav.navigate(Routes.TRYON_HISTORY) }, modifier = Modifier.weight(1f)) { Text(tr("全部紀錄")) }
                        OutlinedButton(onClick = {
                            val q = quota
                            if (q != null && q.remaining <= 0) context.toast(tr("今天的 AI 模擬穿搭次數已用完，明天再試"))
                            else { tryOnResult = null; generate() }
                        }, modifier = Modifier.weight(1f)) { Text(tr("重新生成")) }
                    }
                    TextButton(onClick = { tryOnResult = null }, modifier = Modifier.align(Alignment.End)) { Text(tr("關閉")) }
                }
            }
        }
    }
    deleteOutfit?.let { o ->
        ConfirmDialog(tr("刪除搭配"), tr("確定刪除「{0}」？（不會刪除衣物）", o.name), tr("刪除"), danger = true, onDismiss = { deleteOutfit = null }) {
            scope.launch { local.deleteOutfit(o.id) }
        }
    }
}

@Composable
private fun SlotRow(slot: OutfitSlot, items: List<Item>, pager: PagerState, height: Dp, onOpen: (Item) -> Unit) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(slot.label, fontWeight = FontWeight.Bold, color = TextSoft, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text(tr("{0} / {1}  ‹ 左右滑動 ›", pager.currentPage + 1, items.size), color = TextSoft, fontSize = 12.sp)
        }
        HorizontalPager(
            state = pager,
            contentPadding = PaddingValues(horizontal = 56.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth().height(height)
        ) { page ->
            val item = items[page]
            val photos = app().photos
            val f = remember(item.photo) { photos.file(item.photo) }
            Card(
                onClick = { onOpen(item) },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(Modifier.fillMaxSize()) {
                    if (f != null) AsyncImage(f, item.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().background(BrandLight.copy(alpha = 0.4f)))
                    else Box(Modifier.fillMaxSize().background(BrandLight), contentAlignment = Alignment.Center) { Text(item.main.emoji, fontSize = 40.sp) }
                    Text(
                        item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, fontSize = 13.sp,
                        modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                    if (item.ecoSole) Chip(tr("環保鞋底"), Accent, Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(50)).background(Color.White))
                }
            }
        }
    }
}

@Composable
fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)

/** 顯示中的 AI 穿搭結果；version 用來在重新生成後刷新圖片快取 */
private data class TryOnShown(val file: java.io.File, val version: Long, val inGallery: Boolean = false)
