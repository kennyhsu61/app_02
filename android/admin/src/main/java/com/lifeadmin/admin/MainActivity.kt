package com.lifeadmin.admin

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.flow.MutableSharedFlow
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class AdminApp : Application() {
    lateinit var tokens: TokenStore; private set
    lateinit var api: AdminApi; private set
    val sessionExpired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override fun onCreate() {
        super.onCreate()
        tokens = TokenStore(this)
        api = AdminApi(BuildConfig.API_BASE_URL, tokens) { sessionExpired.tryEmit(Unit) }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 畫面含會員個資：禁止截圖 / 錄影，最近使用畫面也不顯示內容
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent { AdminTheme { AdminNav() } }
    }
}

object R2 {
    const val LOGIN = "login"
    const val HOME = "home"
    const val USER = "user/{id}"
    const val GROUP = "group/{id}"
    const val USERS = "users?q={q}&filter={filter}"
    const val GROUPS = "groups?q={q}"
    const val VIP = "vip"
    const val AUDIT = "audit"
    fun user(id: Long) = "user/$id"
    fun group(id: Long) = "group/$id"
    fun users(q: String = "", filter: String = "all") = "users?q=${android.net.Uri.encode(q)}&filter=$filter"
    fun groups(q: String = "") = "groups?q=${android.net.Uri.encode(q)}"
}

@Composable
fun AdminNav() {
    val app = admin()
    val nav = rememberNavController()
    fun reset(route: String) = nav.navigate(route) { popUpTo(nav.graph.id) { inclusive = true } }
    LaunchedEffect(Unit) { app.sessionExpired.collect { reset(R2.LOGIN) } }
    NavHost(nav, startDestination = if (app.tokens.isLoggedIn) R2.HOME else R2.LOGIN) {
        composable(R2.LOGIN) { LoginScreen { reset(R2.HOME) } }
        composable(R2.HOME) { HomeScreen(nav, onLogout = { reset(R2.LOGIN) }) }
        composable(R2.USER, arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
            UserDetailScreen(e.arguments?.getLong("id") ?: 0L, nav)
        }
        composable(R2.GROUP, arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
            GroupDetailScreen(e.arguments?.getLong("id") ?: 0L, nav)
        }
        composable(
            R2.USERS, arguments = listOf(
                navArgument("q") { type = NavType.StringType; defaultValue = "" },
                navArgument("filter") { type = NavType.StringType; defaultValue = "all" }
            )
        ) { e -> UsersPage(nav, e.arguments?.getString("q").orEmpty(), e.arguments?.getString("filter") ?: "all") }
        composable(R2.GROUPS, arguments = listOf(navArgument("q") { type = NavType.StringType; defaultValue = "" })) { e ->
            GroupsPage(nav, e.arguments?.getString("q").orEmpty())
        }
        composable(R2.VIP) { VipRequestsPage(nav) }
        composable(R2.AUDIT) { AuditPage(nav) }
    }
}

// ==========================================================
//  共用 UI
// ==========================================================

val Navy = Color(0xFF26364F)
val NavyLight = Color(0xFFE3E9F2)
val Soft = Color(0xFF6B7280)
val Good = Color(0xFF2F6B5E)
val WarnC = Color(0xFFE08A1E)
val Bad = Color(0xFFC8473B)
val Gold = Color(0xFFB8860B)

@Composable
fun AdminTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(primary = Navy, secondary = Good, background = Color(0xFFF3F5F8), surface = Color(0xFFF3F5F8), error = Bad),
        content = content
    )
}

@Composable
fun admin(): AdminApp = LocalContext.current.applicationContext as AdminApp

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun errText(e: Throwable): String = (e as? ApiException)?.message ?: ("發生錯誤：" + (e.message ?: e.javaClass.simpleName))

private val timeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/** 伺服器的 UTC 時間 → 手機時區 */
fun fmtTime(iso: String?): String = iso?.let {
    runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).format(timeFmt) }.getOrDefault(it)
} ?: "—"

fun fmtDate(iso: String?): String = iso?.let {
    runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).format(dateFmt) }.getOrDefault(it.take(10))
} ?: "—"

/** VIP 到期文字（2099 年以後 = 永久） */
fun vipText(vip: Boolean, until: String?): String = when {
    !vip -> "非 VIP"
    until == null || until.startsWith("2099") -> "VIP（永久）"
    else -> "VIP（到 ${fmtDate(until)}）"
}

@Composable
fun Tag(text: String, color: Color) {
    Text(
        text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
fun Section(title: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontWeight = FontWeight.Bold, color = Navy, fontSize = 15.sp, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun WhiteCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White)
    Column((if (onClick != null) m.clickable(onClick = onClick) else m).padding(14.dp), content = content)
}

@Composable
fun KV(label: String, value: String?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = Soft, fontSize = 14.sp, modifier = Modifier.width(104.dp))
        Text(value?.ifBlank { "—" } ?: "—", fontSize = 14.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
fun StatTile(label: String, value: Long, sub: String? = null, color: Color = Navy, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    WhiteCard(modifier, onClick) {
        Text(label, color = Soft, fontSize = 13.sp)
        Text("%,d".format(value), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = color)
        if (sub != null) Text(sub, color = Soft, fontSize = 12.sp)
    }
}

@Composable
fun Loading() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

@Composable
fun ErrorBox(msg: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(msg, color = Bad)
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onRetry) { Text("重試") }
    }
}

/** 載入資料的共用框架：reload 改變就重新讀取 */
@Composable
fun <T> Load(key: Any?, load: suspend () -> T, content: @Composable (T, () -> Unit) -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    var data by remember(key) { mutableStateOf<T?>(null) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    LaunchedEffect(key, tick) {
        error = null
        runCatching { load() }.onSuccess { data = it }.onFailure { error = errText(it) }
    }
    val d = data
    when {
        d != null -> content(d) { tick++ }
        error != null -> ErrorBox(error!!) { tick++ }
        else -> Loading()
    }
}

/** 輸入文字的確認視窗 */
@Composable
fun InputDialog(
    title: String, label: String, initial: String = "", confirm: String = "確定", danger: Boolean = false,
    required: Boolean = false, maxLen: Int = 200, extra: (@Composable () -> Unit)? = null,
    onDismiss: () -> Unit, onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                extra?.invoke()
                OutlinedTextField(text, { text = it.take(maxLen) }, label = { Text(label) }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = !required || text.isNotBlank(), onClick = { onDismiss(); onConfirm(text.trim()) }) {
                Text(confirm, color = if (danger) Bad else Navy)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

val reasonLabels = mapOf("copyright" to "侵害著作權", "privacy" to "散布個人隱私", "harass" to "人身攻擊 / 騷擾 / 霸凌", "fraud" to "詐騙 / 違法商品", "other" to "其他")
val targetLabels = mapOf("user" to "使用者", "message" to "訊息", "share" to "共享物品", "group" to "群組", "other" to "其他")
val methodLabels = mapOf("password" to "帳密", "biometric" to "指紋", "register" to "註冊")
val groupKindLabels = mapOf("family" to "家人", "relatives" to "親戚", "friends" to "朋友", "other" to "其他")
