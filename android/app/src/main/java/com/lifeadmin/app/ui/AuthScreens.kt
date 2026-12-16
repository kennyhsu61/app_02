package com.lifeadmin.app.ui

import com.lifeadmin.app.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifeadmin.app.R
import com.lifeadmin.app.security.BiometricKeys
import kotlinx.coroutines.launch

private val accountPattern = Regex("^[a-zA-Z0-9_]{4,20}$")
private val emailPattern = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")
private val phonePattern = Regex("^\\+?[0-9\\-]{6,20}$")

fun validPassword(p: String) = p.length in 8..64 && p.any { it.isDigit() } && p.any { it.isLetter() }

@Composable
private fun AuthBackground(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(180.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, BrandLight)))
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 24.dp, vertical = 32.dp),
            content = content
        )
        // 登入前也能切換語言
        LanguageButton(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(4.dp))
    }
}

@Composable
private fun Logo() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp).background(Brand, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_launcher_foreground), null, tint = Color.Unspecified, modifier = Modifier.size(56.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(tr("個人生活管家"), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextStrong)
            Text(tr("物品・到期・穿搭・行事曆・家人共享"), color = TextSoft, fontSize = 13.sp)
        }
    }
}

@Composable
fun PasswordField(value: String, onChange: (String) -> Unit, label: String, enabled: Boolean = true, imeAction: ImeAction = ImeAction.Done) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.take(64)) }, label = { Text(label) }, singleLine = true, enabled = enabled,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        trailingIcon = { if (value.isNotEmpty()) TextButton(onClick = { show = !show }) { Text(if (show) tr("隱藏") else tr("顯示")) } },
        modifier = Modifier.fillMaxWidth()
    )
}

// ---------- 登入 ----------

@Composable
fun LoginScreen(onLoggedIn: () -> Unit, onRegister: () -> Unit) {
    val app = app()
    val repo = app.auth
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var account by rememberSaveable { mutableStateOf(repo.rememberedAccount.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var rememberMe by rememberSaveable { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun done(acct: String) {
        repo.rememberedAccount = if (rememberMe) acct else null
        onLoggedIn()
    }

    fun passwordLogin() {
        error = null; loading = true
        scope.launch {
            try {
                done(repo.login(account, password) { stage = it }.account)
            } catch (e: Throwable) {
                error = friendlyError(e)
            } finally {
                loading = false
            }
        }
    }

    fun fingerprintLogin() {
        error = null
        BiometricKeys.unavailableReason(context)?.let { error = it; return }
        val cred = repo.preferredCredential(account)
        if (cred == null) {
            error = tr("此裝置尚未設定指紋登入，請先用帳號密碼登入後到「設定」開啟")
            return
        }
        loading = true; stage = tr("指紋驗證中…")
        scope.launch {
            try {
                done(repo.biometricLogin(context.findActivity(), cred).account)
            } catch (e: Throwable) {
                error = friendlyError(e)
            } finally {
                loading = false
            }
        }
    }

    AuthBackground {
        Logo()
        Spacer(Modifier.height(32.dp))
        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp)) {
                Text(tr("登入"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = account, onValueChange = { account = it.take(20) }, label = { Text(tr("帳號")) }, singleLine = true, enabled = !loading,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                PasswordField(password, { password = it }, tr("密碼"), enabled = !loading)
                Row(Modifier.clickable { rememberMe = !rememberMe }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(rememberMe, { rememberMe = it })
                    Text(tr("記住帳號"))
                }
                ErrorText(error)
                Spacer(Modifier.height(12.dp))
                LoadingButton(tr("登入"), loading, stage, enabled = accountPattern.matches(account) && password.isNotEmpty(), onClick = ::passwordLogin)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onRegister, enabled = !loading, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(tr("還沒有帳號？立即註冊"), fontSize = 16.sp)
                }
            }
        }
        Spacer(Modifier.height(36.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(shape = CircleShape, color = Color.White, shadowElevation = 6.dp,
                modifier = Modifier.size(84.dp).clickable(enabled = !loading, onClick = ::fingerprintLogin)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_fingerprint), tr("指紋登入"), tint = Brand, modifier = Modifier.size(50.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(tr("指紋登入"), color = TextStrong)
        }
    }
}

// ---------- 註冊 ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegisterScreen(onBack: () -> Unit, onRegistered: () -> Unit, onTerms: () -> Unit) {
    val repo = app().auth
    val scope = rememberCoroutineScope()
    var account by rememberSaveable { mutableStateOf("") }
    var nickname by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var agreed by rememberSaveable { mutableStateOf(false) }

    val accountOk = accountPattern.matches(account)
    val emailOk = emailPattern.matches(email.trim())
    val phoneOk = phone.isBlank() || phonePattern.matches(phone.trim())
    val pwOk = validPassword(password) && !password.lowercase().contains(account.lowercase().ifBlank { "\u0000" })
    val canSubmit = accountOk && emailOk && phoneOk && pwOk && password == confirm && nickname.length <= 20 && agreed

    Scaffold(topBar = {
        TopAppBar(title = { Text(tr("註冊會員")) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) }
        })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(20.dp)) {
            OutlinedTextField(account, { account = it.take(20) }, label = { Text(tr("帳號 *")) }, singleLine = true,
                supportingText = { Text(tr("4~20 碼英文、數字或底線")) }, isError = account.isNotEmpty() && !accountOk,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(email, { email = it.take(254) }, label = { Text("E-Mail *") }, singleLine = true,
                isError = email.isNotEmpty() && !emailOk, supportingText = { Text(tr("必填，可用於找回帳號")) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(phone, { phone = it.take(20) }, label = { Text(tr("電話（選填）")) }, singleLine = true, isError = !phoneOk,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(nickname, { nickname = it.take(20) }, label = { Text(tr("暱稱（選填，好友看到的名字）")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            PasswordField(password, { password = it }, tr("密碼 *"), imeAction = ImeAction.Next)
            Text(tr("8~64 碼，需同時包含英文字母與數字，且不可包含帳號"), color = if (password.isNotEmpty() && !pwOk) Danger else TextSoft, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            PasswordField(confirm, { confirm = it }, tr("再輸入一次密碼 *"))
            if (confirm.isNotEmpty() && confirm != password) Text(tr("兩次密碼不一致"), color = Danger, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(agreed, { agreed = it })
                Text(tr("我已閱讀並同意"))
                TextButton(onClick = onTerms, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(tr("《服務條款》")) }
            }
            Spacer(Modifier.height(4.dp))
            ErrorText(error)
            Spacer(Modifier.height(12.dp))
            LoadingButton(tr("建立帳號"), loading, stage, enabled = canSubmit) {
                error = null; loading = true
                scope.launch {
                    try {
                        repo.register(account, password, email, phone, nickname) { stage = it }
                        repo.rememberedAccount = account
                        onRegistered()
                    } catch (e: Throwable) {
                        error = friendlyError(e)
                    } finally {
                        loading = false
                    }
                }
            }
        }
    }
}

// ---------- 指紋解鎖（已登入，重新開啟 APP 時；離線可用） ----------

@Composable
fun LockScreen(onUnlocked: () -> Unit, onUsePassword: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun unlock() {
        error = null
        BiometricKeys.unavailableReason(context)?.let { error = it; return }
        busy = true
        scope.launch {
            try {
                if (app.auth.unlockWithFingerprint(context.findActivity())) onUnlocked()
                else error = tr("此裝置的指紋已變更或失效，請改用密碼登入")
            } catch (e: Throwable) {
                error = friendlyError(e)
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { unlock() }

    AuthBackground {
        Logo()
        Spacer(Modifier.height(64.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tr("歡迎回來，{0}", app.tokens.displayName), fontSize = 20.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(32.dp))
            Surface(shape = CircleShape, color = Color.White, shadowElevation = 6.dp,
                modifier = Modifier.size(104.dp).clickable(enabled = !busy, onClick = ::unlock)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_fingerprint), tr("指紋解鎖"), tint = Brand, modifier = Modifier.size(64.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(tr("點一下以指紋解鎖"), color = TextSoft)
            Spacer(Modifier.height(16.dp))
            ErrorText(error)
            Spacer(Modifier.height(32.dp))
            TextButton(onClick = onUsePassword) { Text(tr("改用帳號密碼登入")) }
        }
    }
}

// ---------- 註冊後：設定指紋 ----------

@Composable
fun FingerprintOnboarding(onDone: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val unavailable = remember { BiometricKeys.unavailableReason(context) }

    AuthBackground {
        Logo()
        Spacer(Modifier.height(48.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(R.drawable.ic_fingerprint), null, tint = Brand, modifier = Modifier.size(88.dp))
            Spacer(Modifier.height(16.dp))
            Text(tr("要開啟指紋登入嗎？"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(tr("開啟後可用指紋快速登入，也可用指紋解鎖 APP（沒有網路也能用）。之後也可以在「設定」開啟或關閉。"),
                color = TextSoft, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            if (unavailable != null) Text(unavailable, color = Warn, textAlign = TextAlign.Center)
            ErrorText(error)
            Spacer(Modifier.height(16.dp))
            LoadingButton(tr("開啟指紋登入"), busy, tr("設定中…"), enabled = unavailable == null) {
                error = null; busy = true
                scope.launch {
                    try {
                        app.auth.setupFingerprint(context.findActivity())
                        context.toast(tr("已開啟指紋登入"))
                        onDone()
                    } catch (e: Throwable) {
                        error = friendlyError(e)
                    } finally {
                        busy = false
                    }
                }
            }
            TextButton(onClick = onDone) { Text(tr("先跳過")) }
        }
    }
}
