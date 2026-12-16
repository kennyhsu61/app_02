package com.lifeadmin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.lifeadmin.app.i18n.tr
import com.lifeadmin.app.local.TryOnRecord
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun fmtTime(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

/** AI 模擬穿搭紀錄：存在這支手機（目前帳號），保留到自行刪除 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TryOnHistoryScreen(onBack: () -> Unit) {
    val app = app()
    val local = remember { app.local() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val changes by local.changes.collectAsState()
    var records by remember { mutableStateOf<List<TryOnRecord>?>(null) }
    var open by remember { mutableStateOf<TryOnRecord?>(null) }
    var confirmDelete by remember { mutableStateOf<TryOnRecord?>(null) }
    LaunchedEffect(changes) { records = local.tryOnHistory() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(tr("AI 穿搭紀錄")) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } }
        )
    }) { pad ->
        val list = records
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                list == null -> Loading()
                list.isEmpty() -> EmptyState("🖼", tr("還沒有 AI 穿搭紀錄。\n到「穿搭」頁選好衣服，按「✨ AI 模擬穿搭」產生第一張。"))
                else -> LazyVerticalGrid(
                    GridCells.Fixed(2),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(list, key = { it.id }) { r ->
                        val f = remember(r.file) { app.photos.tryOnFile(r.file) }
                        Card(onClick = { open = r }, shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f).background(BrandLight)) {
                                if (f != null) AsyncImage(f, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                else Text(tr("圖片已遺失"), color = TextSoft, modifier = Modifier.align(Alignment.Center))
                            }
                            Text(fmtTime(r.createdAt), fontSize = 12.sp, color = TextSoft, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                    }
                }
            }
        }
    }

    open?.let { r ->
        val f = remember(r.file) { app.photos.tryOnFile(r.file) }
        Dialog(onDismissRequest = { open = null }) {
            Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(fmtTime(r.createdAt), fontWeight = FontWeight.Bold)
                    if (f != null) AsyncImage(
                        f, tr("AI 模擬穿搭"), contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).clip(RoundedCornerShape(12.dp))
                    )
                    if (r.items.isNotEmpty()) {
                        Text(tr("這套穿搭"), color = TextSoft, fontSize = 13.sp)
                        r.items.forEach { Text("• $it", fontSize = 14.sp) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (f != null && android.os.Build.VERSION.SDK_INT >= 29) OutlinedButton(onClick = {
                            scope.launch { context.toast(if (app.photos.exportToGallery(f)) tr("已存到相簿") else tr("儲存失敗")) }
                        }, modifier = Modifier.weight(1f)) { Text(tr("存到相簿")) }
                        OutlinedButton(onClick = { confirmDelete = r }, modifier = Modifier.weight(1f)) { Text(tr("刪除"), color = Danger) }
                    }
                    TextButton(onClick = { open = null }, modifier = Modifier.align(Alignment.End)) { Text(tr("關閉")) }
                }
            }
        }
    }
    confirmDelete?.let { r ->
        ConfirmDialog(
            tr("刪除紀錄"), tr("確定刪除這張 AI 穿搭圖？（已存到手機相簿的那份不受影響）"), tr("刪除"), danger = true,
            onDismiss = { confirmDelete = null }
        ) {
            open = null
            scope.launch { local.deleteTryOn(r.id); app.photos.deleteTryOn(r.file) }
        }
    }
}
