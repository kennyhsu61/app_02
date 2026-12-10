package com.lifeadmin.app.ui

import com.lifeadmin.app.i18n.tr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifeadmin.app.local.*

/** 所有物品的使用 / 補貨紀錄，可搜尋（物品名稱、品牌、備註、購買地點、有效期限、成員名稱） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordsScreen(onBack: () -> Unit, onOpenItem: (Long) -> Unit) {
    val app = app()
    val local = remember { app.local() }
    val changes by local.changes.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LocalRepository.LogFilter.ALL) }
    var list by remember { mutableStateOf<List<LogRecord>?>(null) }
    LaunchedEffect(query, filter, changes) { list = local.searchLogs(query, filter) }

    Scaffold(topBar = {
        TopAppBar(title = { Text(tr("使用 / 補貨紀錄")) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(
                query, { query = it.take(40) }, singleLine = true,
                placeholder = { Text(tr("搜尋物品、地點、有效期限（例：2026-12）、成員")) },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            )
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(LocalRepository.LogFilter.entries) { f -> FilterChip(filter == f, { filter = f }, label = { Text(f.label) }) }
            }
            val l = list
            when {
                l == null -> Loading()
                l.isEmpty() -> EmptyState("🧾", if (query.isBlank()) tr("還沒有任何紀錄") else tr("找不到符合的紀錄"))
                else -> {
                    if (filter == LocalRepository.LogFilter.RESTOCK || query.isNotBlank()) {
                        val spent = l.filter { it.log.action == UsageAction.RESTOCK }.mapNotNull { it.log.price }.sum()
                        if (spent > 0) Text(tr("合計花費 \${0}（共 {1} 筆）", Item.fmt(spent), l.size), color = TextSoft, fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                    LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp)) {
                        items(l, key = { it.log.id }) { r -> RecordRow(r) { onOpenItem(r.log.itemId) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordRow(r: LogRecord, onClick: () -> Unit) {
    val l = r.log
    val color = when (l.action) {
        UsageAction.RESTOCK -> Ok
        UsageAction.USE -> Brand
        UsageAction.DISCARD, UsageAction.BROKEN -> Danger
        else -> TextSoft
    }
    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp).clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.main.emoji} ${r.itemTitle}", fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Chip(l.action.label + when (l.action) {
                    UsageAction.USE -> if (l.amount != 1.0) " ×${Item.fmt(l.amount)}" else ""
                    UsageAction.RESTOCK -> " +${Item.fmt(l.amount)} ${tr(r.unit)}"
                    UsageAction.DISCARD -> if (l.amount > 0) " ${Item.fmt(l.amount)} ${tr(r.unit)}" else ""
                    else -> ""
                }, color)
            }
            Text(l.at.fmtDateTime() + if (l.note.isNotBlank()) "  ${tr(l.note)}" else "", color = TextSoft, fontSize = 12.sp)
            val extra = listOfNotNull(
                l.actor.ifBlank { null }?.let { "👤 $it" },
                l.expiryDate?.let { tr("有效期限 {0}", it.fmt()) },
                l.place.ifBlank { null }?.let { "📍 $it" },
                l.price?.let { "$" + Item.fmt(it) }
            )
            if (extra.isNotEmpty()) Text(extra.joinToString("  "), color = TextSoft, fontSize = 12.sp)
        }
    }
}
