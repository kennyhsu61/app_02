package com.lifeadmin.app.ui

import com.lifeadmin.app.i18n.tr

import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import com.lifeadmin.app.App
import com.lifeadmin.app.data.ApiException
import com.lifeadmin.app.data.ErrorCode
import com.lifeadmin.app.local.Item
import com.lifeadmin.app.security.BiometricException
import com.lifeadmin.app.security.BiometricKeys
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Composable
fun app(): App = LocalContext.current.applicationContext as App

fun Context.findActivity(): FragmentActivity {
    var c = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    error("FragmentActivity not found")
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

/** 例外轉成使用者看得懂的訊息；使用者自行取消回傳 null */
fun friendlyError(e: Throwable): String? = when (e) {
    is BiometricException -> when {
        BiometricKeys.isUserCancel(e) -> null
        e.errorCode == BiometricPrompt.ERROR_LOCKOUT -> tr("指紋錯誤次數過多，手機已暫時鎖定指紋辨識，請約 30 秒後再試")
        e.errorCode == BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> tr("指紋錯誤次數過多，請先用手機螢幕密碼解鎖一次即可恢復")
        e.errorCode == BiometricPrompt.ERROR_NO_BIOMETRICS -> tr("手機尚未登錄指紋，請先到手機設定新增指紋")
        e.errorCode == BiometricKeys.ERROR_TOO_MANY_FAILS -> tr("指紋驗證失敗太多次，請確認使用的是已登錄在手機的指紋")
        else -> e.message?.let { tr(it) }
    }
    is ApiException -> when {
        (e.code == ErrorCode.ACCOUNT_LOCKED || e.code == ErrorCode.RATE_LIMITED || e.code == ErrorCode.CREDENTIAL_LOCKED) && e.retryAfter > 0 ->
            tr("{0}（約 {1} 分鐘後再試）", e.message?.let { tr(it) }, (e.retryAfter + 59) / 60)
        else -> e.message?.let { tr(it) }
    }
    is kotlinx.coroutines.CancellationException -> null
    else -> tr("發生錯誤：{0}", e.message ?: e.javaClass.simpleName)
}

@Composable
fun ErrorText(msg: String?) {
    if (msg != null) Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun LoadingButton(text: String, loading: Boolean, loadingText: String = tr("處理中…"), enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled && !loading, shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().height(52.dp)
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(10.dp))
            Text(loadingText)
        } else Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun EmptyState(emoji: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(emoji, fontSize = 48.sp)
        Spacer(Modifier.height(12.dp))
        Text(text, color = TextSoft, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            action()
        }
    }
}

@Composable
fun CenterBox(content: @Composable BoxScope.() -> Unit) =
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center, content = content)

@Composable
fun Loading() = CenterBox { CircularProgressIndicator() }

/** 物品照片：有照片顯示照片，否則顯示類別圖示 */
@Composable
fun ItemPhoto(item: Item, size: Dp, modifier: Modifier = Modifier, corner: Dp = 12.dp) {
    val photos = app().photos
    val file = remember(item.photo) { photos.file(item.photo) }
    Box(
        modifier.size(size).clip(RoundedCornerShape(corner)).background(BrandLight),
        contentAlignment = Alignment.Center
    ) {
        if (file != null) {
            AsyncImage(model = file, contentDescription = item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else Text(item.main.emoji, fontSize = (size.value * 0.45f).sp)
    }
}

@Composable
fun Chip(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

/** 到期標籤 */
@Composable
fun ExpiryChip(item: Item) {
    val d = item.daysToExpiry() ?: return
    when {
        d < 0 -> Chip(tr("已過期 {0} 天", -d), Danger)
        d == 0L -> Chip(tr("今天到期"), Danger)
        d <= 7 -> Chip(tr("{0} 天後到期", d), Danger)
        d <= 30 -> Chip(tr("{0} 天後到期", d), Warn)
        else -> Chip(tr("到期 {0}", item.expiryDate), TextSoft)
    }
}

// ---------- 日期 ----------

val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd")
val timeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
val dateTimeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm")

fun LocalDate.fmt(): String = format(dateFmt)
fun Long.toLocalDateTime() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDateTime()
fun Long.fmtDateTime(): String = toLocalDateTime().format(dateTimeFmt)

/** 後端 ISO 時間字串 → 本地時間顯示 */
fun isoToLocal(s: String?): String = s?.let {
    runCatching { Instant.parse(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M/d HH:mm")) }.getOrNull()
}.orEmpty()

/** 可點選的日期欄位（Material 日期選擇器），可清除 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, value: LocalDate?, onChange: (LocalDate?) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value?.fmt() ?: "", onValueChange = {}, readOnly = true, label = { Text(label) },
        trailingIcon = {
            if (value != null) TextButton(onClick = { onChange(null) }) { Text(tr("清除")) }
        },
        modifier = modifier.fillMaxWidth(),
        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            .also { src ->
                LaunchedEffect(src) {
                    src.interactions.collect { if (it is androidx.compose.foundation.interaction.PressInteraction.Release) open = true }
                }
            }
    )
    if (open) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = (value ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    open = false
                }) { Text(tr("確定")) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(tr("取消")) } }
        ) { DatePicker(state) }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String = tr("確定"), danger: Boolean = false, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) {
                Text(confirm, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

/** 單選下拉選單 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Dropdown(label: String, options: List<T>, selected: T?, text: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = selected?.let(text) ?: "", onValueChange = {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor().fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { o ->
                DropdownMenuItem(text = { Text(text(o)) }, onClick = { onSelect(o); expanded = false })
            }
        }
    }
}

@Composable
fun InfoRow(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, color = TextSoft, modifier = Modifier.width(96.dp))
        Text(value, modifier = Modifier.weight(1f))
    }
}

@Composable
fun ClickRow(text: String, sub: String? = null, onClick: () -> Unit, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading(); Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(text, fontSize = 16.sp)
            if (!sub.isNullOrBlank()) Text(sub, color = TextSoft, fontSize = 13.sp)
        }
        trailing?.invoke()
    }
}

@Composable
fun Avatar(name: String, size: Dp = 40.dp, color: Color = Brand) {
    Box(Modifier.size(size).clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = color, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp)
    }
}

/** 全螢幕看照片，點一下關閉 */
@Composable
fun PhotoViewer(file: java.io.File, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            coil.compose.AsyncImage(file, null, contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
    }
}
