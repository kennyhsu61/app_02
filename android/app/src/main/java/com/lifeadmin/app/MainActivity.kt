package com.lifeadmin.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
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

    fun main(tab: Int = 0) = "main?tab=$tab"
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
        (application as App).isForeground = true
    }

    override fun onStop() {
        super.onStop()
        (application as App).isForeground = false
    }

    private fun handleIntent(intent: Intent?) {
        val app = application as App
        intent?.data?.let { uri ->
            if (uri.scheme == "lifeadmin" && uri.host == "friend") uri.getQueryParameter("code")?.let { app.pendingInvite.value = it }
        }
        intent?.getStringExtra(Notifier.EXTRA_ROUTE)?.let { app.pendingRoute.value = it }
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

    LaunchedEffect(Unit) { app.sessionExpired.collect { reset(Routes.LOGIN) } }

    NavHost(nav, startDestination = start) {
        composable(Routes.LOGIN) { LoginScreen(onLoggedIn = toMain, onRegister = { nav.navigate(Routes.REGISTER) }) }
        composable(Routes.REGISTER) {
            RegisterScreen(onBack = { nav.popBackStack() }, onRegistered = { reset(Routes.ONBOARD_FP) })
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
        composable(Routes.SETTINGS) { SettingsScreen(onBack = { nav.popBackStack() }, onLogout = logout) }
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
