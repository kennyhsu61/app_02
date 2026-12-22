package com.lifeadmin.app

import androidx.navigation.compose.currentBackStackEntryAsState
import com.lifeadmin.app.i18n.tr
import com.lifeadmin.app.ui.toast
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.lifeadmin.app.notify.Notifier
import com.lifeadmin.app.ui.*
import kotlinx.coroutines.launch

object Routes {
    const val LOGIN = "login"
    const val REGISTER = "register"
    const val LOCK = "lock"
    const val ONBOARD_FP = "onboard_fp"
    const val MAIN = "main?tab={tab}"
    const val ITEM_EDIT = "item_edit?id={id}&main={main}"
    const val ITEM = "item/{id}"
    const val CHAT = "chat?conv={conv}&title={title}"
    const val GROUP = "group/{id}"
    const val SHARED = "shared?group={group}&title={title}"
    const val SETTINGS = "settings"
    const val PROFILE = "profile"
    const val RECORDS = "records"
    const val TERMS = "terms"
    const val HELP = "help"
    const val REPORT = "report?type={type}&target={target}"
    const val REPORT_HISTORY = "report_history"
    const val TRYON_HISTORY = "tryon_history"

    fun main(tab: Int = 0) = "main?tab=$tab"
    /** 檢舉頁；type = user / message / share / group / other，target 會預先填好 */
    fun report(type: String = "user", target: String = "") = "report?type=$type&target=${Uri.encode(target)}"
    fun itemEdit(id: Long = 0, main: String = "") = "item_edit?id=$id&main=$main"
    fun item(id: Long) = "item/$id"
    fun chat(conv: String, title: String) = "chat?conv=${Uri.encode(conv)}&title=${Uri.encode(title)}"
    fun group(id: Long) = "group/$id"
    fun shared(group: Long = 0, title: String = "") = "shared?group=$group&title=${Uri.encode(title)}"
}

object Tabs {
    const val HOME = 0
    const val ITEMS = 1
    const val OUTFIT = 2
    const val CALENDAR = 3
    const val SOCIAL = 4
}

// BiometricPrompt 需要 FragmentActivity
class MainActivity : FragmentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.lifeadmin.app.i18n.I18n.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent { LifeTheme { AppNav() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        val app = application as App
        app.isForeground = true
        val since = app.backgroundSince
        if (since > 0 && System.currentTimeMillis() - since > App.AUTO_LOCK_MS &&
            app.auth.isLoggedIn && app.auth.currentCredential() != null
        ) app.locked.value = true
        app.backgroundSince = 0
    }

    override fun onStop() {
        super.onStop()
        val app = application as App
        app.isForeground = false
        app.backgroundSince = System.currentTimeMillis()
    }

    private fun handleIntent(intent: Intent?) {
        val app = application as App
        intent?.data?.let { uri ->
            if (uri.scheme == "lifeadmin" && uri.host == "friend") uri.getQueryParameter("code")?.let { app.pendingInvite.value = it }
        }
        // 只接受本 APP 通知帶的頁面（其他 APP 也能啟動本畫面，需驗證）
        val route = intent?.getStringExtra(Notifier.EXTRA_ROUTE)
        if (route != null && intent?.getStringExtra(Notifier.EXTRA_ROUTE_TOKEN) == app.device.routeToken) app.pendingRoute.value = route
    }
}

@Composable
fun AppNav() {
    val nav = rememberNavController()
    val app = LocalContext.current.applicationContext as App
    val scope = rememberCoroutineScope()

    val start = remember {
        when {
            !app.auth.isLoggedIn -> Routes.LOGIN
            app.auth.currentCredential() != null -> Routes.LOCK
            else -> Routes.main()
        }
    }

    fun reset(route: String) = nav.navigate(route) { popUpTo(nav.graph.id) { inclusive = true } }
    val toMain = { reset(Routes.main()) }
    val logout: () -> Unit = { scope.launch { app.auth.logout(); reset(Routes.LOGIN) } }

    LaunchedEffect(Unit) { app.sessionExpired.collect { app.locked.value = false; reset(Routes.LOGIN) } }
    val locked by app.locked.collectAsState()

    Box(Modifier.fillMaxSize()) {
    CompositionLocalProvider(LocalOpenReport provides { type, target -> nav.navigate(Routes.report(type, target)) }) {
    NavHost(nav, startDestination = start) {
        composable(Routes.LOGIN) { LoginScreen(onLoggedIn = toMain, onRegister = { nav.navigate(Routes.REGISTER) }) }
        composable(Routes.REGISTER) {
            RegisterScreen(onBack = { nav.popBackStack() }, onRegistered = { reset(Routes.ONBOARD_FP) }, onTerms = { nav.navigate(Routes.TERMS) })
        }
        composable(Routes.ONBOARD_FP) { FingerprintOnboarding(onDone = toMain) }
        composable(Routes.LOCK) {
            // 改用密碼：不清除登入狀態（離線時仍可回到解鎖畫面），密碼登入成功後會換新 Token
            LockScreen(onUnlocked = toMain, onUsePassword = { reset(Routes.LOGIN) })
        }
        composable(Routes.MAIN, arguments = listOf(navArgument("tab") { type = NavType.IntType; defaultValue = 0 })) { e ->
            MainShell(nav, initialTab = e.arguments?.getInt("tab") ?: 0, onLogout = logout)
        }
        composable(
            Routes.ITEM_EDIT,
            arguments = listOf(
                navArgument("id") { type = NavType.LongType; defaultValue = 0L },
                navArgument("main") { type = NavType.StringType; defaultValue = "" }
            )
        ) { e ->
            ItemEditScreen(
                id = e.arguments?.getLong("id") ?: 0L,
                presetMain = e.arguments?.getString("main").orEmpty(),
                onBack = { nav.popBackStack() },
                onSaved = { id ->
                    nav.popBackStack()
                    if ((e.arguments?.getLong("id") ?: 0L) == 0L) nav.navigate(Routes.item(id))
                }
            )
        }
        composable(Routes.ITEM, arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
            ItemDetailScreen(
                id = e.arguments?.getLong("id") ?: 0L,
                onBack = { nav.popBackStack() },
                onEdit = { nav.navigate(Routes.itemEdit(it)) }
            )
        }
        composable(
            Routes.CHAT,
            arguments = listOf(
                navArgument("conv") { type = NavType.StringType; defaultValue = "" },
                navArgument("title") { type = NavType.StringType; defaultValue = "" }
            )
        ) { e ->
            ChatScreen(conv = e.arguments?.getString("conv").orEmpty(), title = e.arguments?.getString("title").orEmpty(), onBack = { nav.popBackStack() })
        }
        composable(Routes.GROUP, arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
            GroupDetailScreen(
                id = e.arguments?.getLong("id") ?: 0L,
                onBack = { nav.popBackStack() },
                onChat = { conv, title -> nav.navigate(Routes.chat(conv, title)) },
                onShared = { gid, title -> nav.navigate(Routes.shared(gid, title)) }
            )
        }
        composable(
            Routes.SHARED,
            arguments = listOf(
                navArgument("group") { type = NavType.LongType; defaultValue = 0L },
                navArgument("title") { type = NavType.StringType; defaultValue = "" }
            )
        ) { e ->
            SharedItemsScreen(groupId = e.arguments?.getLong("group") ?: 0L, title = e.arguments?.getString("title").orEmpty(), onBack = { nav.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            val ctx = LocalContext.current
            SettingsScreen(
                onBack = { nav.popBackStack() }, onLogout = logout, onProfile = { nav.navigate(Routes.PROFILE) },
                onTerms = { nav.navigate(Routes.TERMS) }, onReport = { nav.navigate(Routes.report()) },
                onReportHistory = { nav.navigate(Routes.REPORT_HISTORY) }, onHelp = { nav.navigate(Routes.HELP) },
                onAccountDeleted = { ctx.toast(tr("帳號已刪除")); reset(Routes.LOGIN) }
            )
        }
        composable(Routes.TRYON_HISTORY) { TryOnHistoryScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.TERMS) { TermsScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.HELP) { HelpScreen(onBack = { nav.popBackStack() }) }
        composable(
            Routes.REPORT,
            arguments = listOf(
                navArgument("type") { type = NavType.StringType; defaultValue = "user" },
                navArgument("target") { type = NavType.StringType; defaultValue = "" }
            )
        ) { e ->
            ReportScreen(
                presetType = e.arguments?.getString("type").orEmpty(), presetTarget = e.arguments?.getString("target").orEmpty(),
                onBack = { nav.popBackStack() }, onTerms = { nav.navigate(Routes.TERMS) },
                onHistory = { nav.navigate(Routes.REPORT_HISTORY) { popUpTo(Routes.REPORT) { inclusive = true } } }
            )
        }
        composable(Routes.REPORT_HISTORY) { ReportHistoryScreen(onBack = { nav.popBackStack() }, onNew = { nav.navigate(Routes.report()) }) }
        composable(Routes.PROFILE) { ProfileScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.RECORDS) { RecordsScreen(onBack = { nav.popBackStack() }, onOpenItem = { nav.navigate(Routes.item(it)) }) }
    }
    }
    // 既有會員需同意新版服務條款（只在主畫面檢查）
    val entry by nav.currentBackStackEntryAsState()
    if (!locked && entry?.destination?.route == Routes.MAIN) TermsGate(onLogout = logout)
    // 自動上鎖：蓋在目前畫面上（解鎖後回到原本的畫面，編輯中的資料不會遺失）
    if (locked) {
        androidx.activity.compose.BackHandler { /* 上鎖時不能返回到底下的畫面 */ }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            LockScreen(
                onUnlocked = { app.locked.value = false },
                onUsePassword = { app.locked.value = false; reset(Routes.LOGIN) }
            )
        }
    }
    }
}

/** 處理通知點擊的目的地 */
fun openRoute(nav: NavHostController, route: String, selectTab: (Int) -> Unit) {
    when {
        route.startsWith("item:") -> route.removePrefix("item:").toLongOrNull()?.let { nav.navigate(Routes.item(it)) }
        route == "calendar" -> selectTab(Tabs.CALENDAR)
        route == "messages" -> selectTab(Tabs.SOCIAL)
        route.startsWith("chat:") -> {
            // chat:<conv>:<title>，conv 本身含冒號（g:1 或 u:1:2）
            val rest = route.removePrefix("chat:")
            val parts = rest.split(":")
            val (conv, title) = if (parts.firstOrNull() == "g") "${parts[0]}:${parts[1]}" to parts.drop(2).joinToString(":")
            else "${parts[0]}:${parts[1]}:${parts[2]}" to parts.drop(3).joinToString(":")
            nav.navigate(Routes.chat(conv, title))
        }
    }
}
