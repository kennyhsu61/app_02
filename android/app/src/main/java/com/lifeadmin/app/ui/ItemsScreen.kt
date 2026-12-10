package com.lifeadmin.app.ui

import com.lifeadmin.app.i18n.tr

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.lifeadmin.app.Routes
import com.lifeadmin.app.local.*

@Composable
fun ItemsScreen(nav: NavHostController, requestedMain: String? = null, onRequestHandled: () -> Unit = {}) {
    val app = app()
    val local = remember { app.local() }
    val changes by local.changes.collectAsState()
    var mainIdx by rememberSaveable { mutableIntStateOf(0) } // 0 = 全部
    var sub by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LocalRepository.StatusFilter.ACTIVE) }
    var subs by remember { mutableStateOf<List<SubCategory>>(emptyList()) }
    var items by remember { mutableStateOf<List<Item>?>(null) }
    val main = if (mainIdx == 0) null else MainCategory.entries[mainIdx - 1]
    // 從首頁點某個分類進來：切到該分類
    LaunchedEffect(requestedMain) {
        val m = MainCategory.entries.firstOrNull { it.name == requestedMain } ?: return@LaunchedEffect
        mainIdx = m.ordinal + 1
        sub = null
        onRequestHandled()
    }

    LaunchedEffect(main, changes) { subs = main?.let { local.categories(it) } ?: emptyList() }
    LaunchedEffect(main, sub, query, filter, changes) { items = local.items(main, sub, query, filter) }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            ScrollableTabRow(selectedTabIndex = mainIdx, edgePadding = 8.dp, containerColor = MaterialTheme.colorScheme.background) {
                Tab(mainIdx == 0, { mainIdx = 0; sub = null }, text = { Text(tr("全部")) })
                MainCategory.entries.forEachIndexed { i, m ->
                    Tab(mainIdx == i + 1, { mainIdx = i + 1; sub = null }, text = { Text("${m.emoji} ${m.label}") })
                }
            }
            if (subs.isNotEmpty()) {
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { FilterChip(sub == null, { sub = null }, label = { Text(tr("全部")) }) }
                    items(subs, key = { it.id }) { s -> FilterChip(sub == s.name, { sub = if (sub == s.name) null else s.name }, label = { Text(tr(s.name)) }) }
                }
            }
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    query, { query = it }, placeholder = { Text(tr("搜尋名稱、品牌、存放位置")) }, singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null) }, modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { nav.navigate(Routes.RECORDS) }) { Text(tr("🧾 紀錄")) }
            }
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LocalRepository.StatusFilter.entries.forEach { f ->
                    FilterChip(filter == f, { filter = f }, label = { Text(f.label) })
                }
            }
            val list = items
            when {
                list == null -> Loading()
                list.isEmpty() -> EmptyState("📦", if (query.isBlank()) tr("還沒有物品，點右下角「＋」新增第一筆吧") else tr("找不到符合的物品"))
                else -> LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 88.dp)) {
                    items(list, key = { it.id }) { ItemRow(it) { nav.navigate(Routes.item(it.id)) } }
                }
            }
        }
        FloatingActionButton(
            onClick = { nav.navigate(Routes.itemEdit(0, main?.name.orEmpty())) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            containerColor = MaterialTheme.colorScheme.primary
        ) { Icon(Icons.Filled.Add, tr("新增物品")) }
    }
}
