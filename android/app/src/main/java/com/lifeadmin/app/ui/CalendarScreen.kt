package com.lifeadmin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.lifeadmin.app.Routes
import com.lifeadmin.app.local.CalendarEvent
import com.lifeadmin.app.local.EventKind
import com.lifeadmin.app.local.Item
import com.lifeadmin.app.notify.Scheduler
import kotlinx.coroutines.launch
import java.time.*

@Composable
fun CalendarScreen(nav: NavHostController) {
    val app = app()
    val local = remember { app.local() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val changes by local.changes.collectAsState()
    val zone = ZoneId.systemDefault()
    var month by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var selected by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val ym = YearMonth.parse(month)
    val sel = LocalDate.parse(selected)
    var events by remember { mutableStateOf<List<CalendarEvent>>(emptyList()) }
    var expiries by remember { mutableStateOf<Map<LocalDate, List<Item>>>(emptyMap()) }
    var editing by remember { mutableStateOf<CalendarEvent?>(null) }

    // 6 週的格子（從週日開始）
    val gridStart = ym.atDay(1).let { it.minusDays((it.dayOfWeek.value % 7).toLong()) }
    val gridEnd = gridStart.plusDays(41)
    LaunchedEffect(month, changes) {
        events = local.events(gridStart.atStartOfDay(zone).toInstant().toEpochMilli(), gridEnd.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        expiries = local.expiryDates(gridStart, gridEnd)
    }
    fun eventsOn(d: LocalDate): List<CalendarEvent> {
        val s = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val e = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return events.filter { it.startAt < e && (it.endAt ?: it.startAt) >= s }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 88.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { month = ym.minusMonths(1).toString() }) { Text("‹", fontSize = 24.sp) }
                    Text("${ym.year} 年 ${ym.monthValue} 月", fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                    TextButton(onClick = { month = ym.plusMonths(1).toString() }) { Text("›", fontSize = 24.sp) }
                }
                Row {
                    listOf("日", "一", "二", "三", "四", "五", "六").forEach {
                        Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, color = TextSoft, fontSize = 12.sp)
                    }
                }
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(4.dp)) {
                        for (w in 0 until 6) {
                            Row {
                                for (d in 0 until 7) {
                                    val day = gridStart.plusDays((w * 7 + d).toLong())
                                    val inMonth = YearMonth.from(day) == ym
                                    val isSel = day == sel
                                    val isToday = day == LocalDate.now()
                                    val hasEvent = eventsOn(day).isNotEmpty()
                                    val hasExpiry = expiries[day] != null
                                    Column(
                                        Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(10.dp))
                                            .background(if (isSel) Brand else Color.Transparent)
                                            .clickable { selected = day.toString(); if (!inMonth) month = YearMonth.from(day).toString() },
                                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            "${day.dayOfMonth}",
                                            color = when { isSel -> Color.White; !inMonth -> Color(0xFFBDB8AE); d == 0 -> Danger; else -> TextStrong },
                                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                                            textDecoration = if (isToday && !isSel) TextDecoration.Underline else null
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                            if (hasEvent) Dot(if (isSel) Color.White else Brand)
                                            if (hasExpiry) Dot(if (isSel) Accent else Danger)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(Brand); Text(" 行程 / 工作   ", fontSize = 12.sp, color = TextSoft)
                    Dot(Danger); Text(" 物品到期", fontSize = 12.sp, color = TextSoft)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { month = YearMonth.now().toString(); selected = LocalDate.now().toString() }) { Text("今天") }
                }
                SectionTitle("${sel.monthValue} 月 ${sel.dayOfMonth} 日（${"日一二三四五六"[sel.dayOfWeek.value % 7]}）")
            }
            val dayEvents = eventsOn(sel)
            if (dayEvents.isEmpty() && expiries[sel] == null) item { HintCard("這天沒有安排，點右下角「＋」新增行程或工作") }
            items(dayEvents, key = { it.id }) { e ->
                EventRow(e, onToggle = { scope.launch { local.setDone(e.id, !e.done); Scheduler.scheduleEvent(context, e.copy(done = !e.done)) } }) { editing = e }
            }
            expiries[sel]?.let { list ->
                item { SectionTitle("到期物品") }
                items(list, key = { "x${it.id}" }) { ItemRow(it) { nav.navigate(Routes.item(it.id)) } }
            }
        }
        FloatingActionButton(
            onClick = {
                val start = sel.atTime(LocalTime.now().plusHours(1).withMinute(0).withSecond(0).withNano(0)).atZone(zone).toInstant().toEpochMilli()
                editing = CalendarEvent(startAt = start, endAt = start + 3_600_000, remindMin = 30)
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        ) { Icon(Icons.Filled.Add, "新增行程") }
    }

    editing?.let { e ->
        EventEditDialog(e, onDismiss = { editing = null }, onDelete = if (e.id != 0L) ({
            scope.launch { local.deleteEvent(e.id); Scheduler.cancelEvent(context, e.id) }
            editing = null
        }) else null) { saved ->
            scope.launch {
                val id = local.saveEvent(saved)
                Scheduler.scheduleEvent(context, saved.copy(id = id))
            }
            editing = null
        }
    }
}

@Composable
private fun Dot(c: Color) = Box(Modifier.size(5.dp).clip(CircleShape).background(c))

@Composable
fun EventRow(e: CalendarEvent, showDate: Boolean = false, onToggle: (CalendarEvent) -> Unit, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (e.kind == EventKind.TASK) {
                Checkbox(e.done, { onToggle(e) })
            } else {
                Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(2.dp)).background(Brand))
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(e.title, fontWeight = FontWeight.Medium, textDecoration = if (e.done) TextDecoration.LineThrough else null,
                    color = if (e.done) TextSoft else TextStrong)
                val start = e.startAt.toLocalDateTime()
                val time = when {
                    e.allDay -> "全天"
                    e.endAt != null -> start.format(timeFmt) + " - " + e.endAt.toLocalDateTime().format(timeFmt)
                    else -> start.format(timeFmt)
                }
                Text((if (showDate) start.toLocalDate().fmt() + " " else "") + time + (if (e.location.isNotBlank()) "  @${e.location}" else ""),
                    fontSize = 13.sp, color = TextSoft)
            }
            Chip(e.kind.label, if (e.kind == EventKind.TASK) Warn else Brand)
            if (e.remindMin >= 0) Text(" 🔔", fontSize = 12.sp)
        }
    }
}

private val remindOptions = listOf(-1 to "不提醒", 0 to "開始時", 10 to "10 分鐘前", 30 to "30 分鐘前", 60 to "1 小時前", 180 to "3 小時前", 1440 to "1 天前", 10080 to "1 週前")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventEditDialog(initial: CalendarEvent, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (CalendarEvent) -> Unit) {
    val zone = ZoneId.systemDefault()
    var e by remember { mutableStateOf(initial) }
    val start = e.startAt.toLocalDateTime()
    val end = (e.endAt ?: e.startAt).toLocalDateTime()
    var pickTime by remember { mutableStateOf<String?>(null) } // "start" / "end"

    fun setStart(dt: LocalDateTime) {
        val dur = (e.endAt ?: e.startAt) - e.startAt
        val s = dt.atZone(zone).toInstant().toEpochMilli()
        e = e.copy(startAt = s, endAt = s + dur.coerceAtLeast(0))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "新增" else "編輯") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EventKind.entries.forEach { k -> FilterChip(e.kind == k, { e = e.copy(kind = k) }, label = { Text(k.label) }) }
                }
                OutlinedTextField(e.title, { e = e.copy(title = it.take(60)) }, label = { Text("標題 *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                DateField("日期", start.toLocalDate(), { d -> d?.let { setStart(it.atTime(start.toLocalTime())) } })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("全天", modifier = Modifier.weight(1f))
                    Switch(e.allDay, { e = e.copy(allDay = it) })
                }
                if (!e.allDay) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimeField("開始", start.toLocalTime(), Modifier.weight(1f)) { pickTime = "start" }
                        TimeField("結束", end.toLocalTime(), Modifier.weight(1f)) { pickTime = "end" }
                    }
                }
                Dropdown("提醒", remindOptions, remindOptions.firstOrNull { it.first == e.remindMin } ?: remindOptions[0], { it.second },
                    { e = e.copy(remindMin = it.first) })
                OutlinedTextField(e.location, { e = e.copy(location = it.take(60)) }, label = { Text("地點") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(e.note, { e = e.copy(note = it.take(500)) }, label = { Text("備註") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                if (onDelete != null) TextButton(onClick = onDelete) { Text("刪除", color = Danger) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val fixed = if (e.allDay) {
                    val s = start.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
                    e.copy(startAt = s, endAt = s + 86_399_000)
                } else e
                onSave(fixed.copy(title = fixed.title.trim()))
            }, enabled = e.title.isNotBlank()) { Text("儲存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )

    pickTime?.let { which ->
        val t = if (which == "start") start.toLocalTime() else end.toLocalTime()
        val state = rememberTimePickerState(t.hour, t.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickTime = null },
            confirmButton = {
                TextButton(onClick = {
                    val nt = LocalTime.of(state.hour, state.minute)
                    if (which == "start") setStart(start.toLocalDate().atTime(nt))
                    else {
                        var en = start.toLocalDate().atTime(nt)
                        if (en.isBefore(start)) en = en.plusDays(1)
                        e = e.copy(endAt = en.atZone(zone).toInstant().toEpochMilli())
                    }
                    pickTime = null
                }) { Text("確定") }
            },
            dismissButton = { TextButton(onClick = { pickTime = null }) { Text("取消") } },
            text = { TimePicker(state) }
        )
    }
}

@Composable
private fun TimeField(label: String, t: LocalTime, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    LaunchedEffect(src) { src.interactions.collect { if (it is PressInteraction.Release) onClick() } }
    OutlinedTextField(t.format(timeFmt), {}, readOnly = true, label = { Text(label) }, interactionSource = src, modifier = modifier)
}
