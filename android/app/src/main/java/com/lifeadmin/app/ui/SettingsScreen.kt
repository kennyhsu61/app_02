package com.lifeadmin.app.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifeadmin.app.BuildConfig
import com.lifeadmin.app.data.model.Me
import com.lifeadmin.app.notify.Notifier
import com.lifeadmin.app.notify.Scheduler
import com.lifeadmin.app.security.BiometricKeys
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onLogout: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var me by remember { mutableStateOf<Me?>(null) }
    var meError by remember { mutableStateOf<String?>(null) }
    var editProfile by remember { mutableStateOf(false) }
    var changePw by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    var hasFp by remember { mutableStateOf(app.auth.currentCredential() != null) }
    var fpBusy by remember { mutableStateOf(false) }
    var canNotify by remember { mutableStateOf(Notifier.canNotify(context)) }

    LaunchedEffect(Unit) {
        try { me = app.auth.me() } catch (e: Throwable) { meError = friendlyError(e) }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("設定") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(app.tokens.displayName, 56.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(app.tokens.displayName, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("@${app.auth.currentAccount}", color = TextSoft)
                        me?.let {
                            Text(it.email, color = TextSoft, fontSize = 13.sp)
                            if (it.phone.isNotBlank()) Text(it.phone, color = TextSoft, fontSize = 13.sp)
                        }
                        meError?.let { Text("（離線中，無法讀取會員資料）", color = TextSoft, fontSize = 12.sp) }
                    }
                    TextButton(onClick = { editProfile = true }, enabled = me != null) { Text("編輯") }
                }
            }

            SectionTitle("安全")
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("指紋登入 / 解鎖", fontSize = 16.sp)
                            Text(if (hasFp) "已開啟（每個帳號一組，重新設定會取代舊的）" else BiometricKeys.unavailableReason(context) ?: "未開啟",
                                color = TextSoft, fontSize = 13.sp)
                        }
                        if (fpBusy) CircularProgressIndicator(Modifier.size(24.dp))
                        else Switch(hasFp, { on ->
                            fpBusy = true
                            scope.launch {
                                try {
                                    if (on) app.auth.setupFingerprint(context.findActivity()) else app.auth.removeFingerprint()
                                    hasFp = app.auth.currentCredential() != null
                                    context.toast(if (hasFp) "已開啟指紋登入" else "已關閉指紋登入")
                                } catch (e: Throwable) {
                                    friendlyError(e)?.let(context::toast)
                                } finally {
                                    fpBusy = false
                                }
                            }
                        }, enabled = BiometricKeys.unavailableReason(context) == null || hasFp)
                    }
                    HorizontalDivider()
                    ClickRow("修改密碼", onClick = { changePw = true })
                }
            }

            SectionTitle("通知")
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column {
                    ClickRow(
                        "通知權限", if (canNotify) "已開啟：到期、環保鞋底、行事曆、訊息提醒" else "未開啟，將收不到到期提醒（點此開啟）",
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        }
                    )
                    HorizontalDivider()
                    ClickRow("立即檢查到期提醒", "到期前 1 個月 / 1 週 / 1 天各提醒一次", onClick = {
                        canNotify = Notifier.canNotify(context)
                        Scheduler.checkNow(context); context.toast("檢查中，有需要提醒的物品會跳出通知")
                    })
                }
            }

            SectionTitle("關於")
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp)) {
                    Text("個人生活管家 v${BuildConfig.VERSION_NAME}")
                    Text("個人物品存在本機（離線可用）；會員、好友、群組、訊息與共享物品存在伺服器", color = TextSoft, fontSize = 13.sp)
                    Text("伺服器：${BuildConfig.API_BASE_URL}", color = TextSoft, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(24.dp))
            OutlinedButton(onClick = { confirmLogout = true }, modifier = Modifier.fillMaxWidth()) { Text("登出", color = Danger) }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (editProfile) me?.let { m -> ProfileDialog(m, onDismiss = { editProfile = false }) { me = it; editProfile = false } }
    if (changePw) ChangePasswordDialog { changePw = false }
    if (confirmLogout) ConfirmDialog("登出", "確定要登出嗎？（手機上的物品資料會保留，下次登入同帳號即可看到）", "登出", danger = true,
        onDismiss = { confirmLogout = false }, onConfirm = onLogout)
}

@Composable
private fun ProfileDialog(me: Me, onDismiss: () -> Unit, onSaved: (Me) -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    var nickname by remember { mutableStateOf(me.nickname) }
    var email by remember { mutableStateOf(me.email) }
    var phone by remember { mutableStateOf(me.phone) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("會員資料") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(nickname, { nickname = it.take(20) }, label = { Text("暱稱") }, singleLine = true)
                OutlinedTextField(email, { email = it.take(254) }, label = { Text("E-Mail *") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                OutlinedTextField(phone, { phone = it.take(20) }, label = { Text("電話（選填）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                ErrorText(error)
            }
        },
        confirmButton = {
            TextButton(enabled = email.isNotBlank() && !busy, onClick = {
                busy = true
                scope.launch {
                    try { onSaved(app.auth.updateMe(email, phone, nickname)) } catch (e: Throwable) { error = friendlyError(e) } finally { busy = false }
                }
            }) { Text("儲存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun ChangePasswordDialog(onDismiss: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改密碼") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PasswordField(old, { old = it }, "目前密碼")
                PasswordField(new, { new = it }, "新密碼（8~64 碼英數混合）")
                PasswordField(confirm, { confirm = it }, "再輸入一次新密碼")
                if (confirm.isNotEmpty() && confirm != new) Text("兩次密碼不一致", color = Danger, fontSize = 12.sp)
                Text("修改後，其他裝置會被登出", color = TextSoft, fontSize = 12.sp)
                ErrorText(error)
            }
        },
        confirmButton = {
            TextButton(enabled = old.isNotEmpty() && validPassword(new) && new == confirm && !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        app.auth.changePassword(old, new); context.toast("密碼已修改"); onDismiss()
                    } catch (e: Throwable) { error = friendlyError(e) } finally { busy = false }
                }
            }) { Text("修改") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
