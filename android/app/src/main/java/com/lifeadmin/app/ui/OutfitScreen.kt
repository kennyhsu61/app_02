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

    LaunchedEffect(changes) {
        bySlot = OutfitSlot.entries.associateWith { local.itemsForSlot(it) }
        outfits = local.outfits()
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
