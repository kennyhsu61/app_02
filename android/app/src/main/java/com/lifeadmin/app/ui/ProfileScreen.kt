package com.lifeadmin.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.SubcomposeAsyncImage
import com.lifeadmin.app.data.MeState
import com.lifeadmin.app.data.model.Profile
import com.lifeadmin.app.i18n.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.Period

/**
 * 使用者頭像：有上傳頭像就顯示照片，否則顯示名字第一個字。
 * 自己的頭像網址帶版本號（換頭像後立即更新）；別人的頭像由伺服器快取 10 分鐘。
 */
@Composable
fun UserAvatar(userId: Long, name: String, size: Dp = 40.dp, color: Color = Brand) {
    val app = app()
    val myAt by MeState.myAvatarAt.collectAsState()
    val isMe = userId == app.tokens.userId
    if (userId <= 0 || (isMe && myAt == 0L) || (!isMe && userId in MeState.noAvatar)) {
        Avatar(name, size, color)
        return
    }
    val url = app.social.avatarUrl(userId) + if (isMe) "?v=$myAt" else ""
    SubcomposeAsyncImage(
        model = url, contentDescription = name, contentScale = ContentScale.Crop,
        modifier = Modifier.size(size).clip(CircleShape),
        loading = { Avatar(name, size, color) },
        error = {
            if (!isMe) MeState.noAvatar.add(userId)
            Avatar(name, size, color)
        }
    )
}

private val genders = listOf("", "male", "female", "other")
private fun genderLabel(g: String) = when (g) {
    "male" -> tr("男"); "female" -> tr("女"); "other" -> tr("其他"); else -> tr("不填")
}

private val educations = listOf("", "elementary", "junior", "senior", "college", "bachelor", "master", "doctor")
fun educationLabel(e: String) = when (e) {
    "elementary" -> tr("國小"); "junior" -> tr("國中"); "senior" -> tr("高中 / 高職"); "college" -> tr("專科")
    "bachelor" -> tr("大學"); "master" -> tr("碩士"); "doctor" -> tr("博士"); "" -> tr("不填"); else -> e
}

private val bloodTypes = listOf("", "A", "B", "O", "AB")

/** 編輯個人資訊：頭像、暱稱、E-Mail、電話、生日、性別、身高、體重、血型、學歷、職業、自我介紹 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(onBack: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val me by MeState.me.collectAsState()
    var loadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { runCatching { app.auth.me() }.onFailure { loadError = friendlyError(it) } }

    var loaded by rememberSaveable { mutableStateOf(false) }
    var nickname by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var birthday by rememberSaveable { mutableStateOf("") }
    var gender by rememberSaveable { mutableStateOf("") }
    var height by rememberSaveable { mutableStateOf("") }
    var weight by rememberSaveable { mutableStateOf("") }
    var blood by rememberSaveable { mutableStateOf("") }
    var education by rememberSaveable { mutableStateOf("") }
    var occupation by rememberSaveable { mutableStateOf("") }
    var bio by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var avatarBusy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(me) {
        val m = me ?: return@LaunchedEffect
        if (loaded) return@LaunchedEffect
        val p = m.profile ?: Profile()
        nickname = m.nickname; email = m.email; phone = m.phone
        birthday = p.birthday.orEmpty(); gender = p.gender.orEmpty(); blood = p.bloodType.orEmpty()
        height = p.heightCm?.let { com.lifeadmin.app.local.Item.fmt(it) }.orEmpty()
        weight = p.weightKg?.let { com.lifeadmin.app.local.Item.fmt(it) }.orEmpty()
        education = p.education.orEmpty(); occupation = p.occupation.orEmpty(); bio = p.bio.orEmpty()
        loaded = true
    }

    // ---- 頭像：拍照 / 選照片 ----
    fun uploadAvatar(uri: Uri, cleanup: File? = null) {
        avatarBusy = true
        scope.launch {
            try {
                val b64 = app.photos.avatarBase64(uri)
                if (b64 == null) context.toast(tr("無法讀取照片"))
                else { app.auth.setAvatar(b64); context.toast(tr("頭像已更新")) }
            } catch (e: Throwable) {
                friendlyError(e)?.let(context::toast)
            } finally {
                cleanup?.delete()
                avatarBusy = false
            }
        }
    }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraPath?.let(::File)
        cameraPath = null
        if (f == null) return@rememberLauncherForActivityResult
        scope.launch {
            var tries = 0
            while (ok && f.length() == 0L && tries < 15) { delay(200); tries++ }
            if (f.length() > 0L) uploadAvatar(Uri.fromFile(f), f)
            else { f.delete(); if (ok) context.toast(tr("沒有取得照片，請再拍一次")) }
        }
    }
    fun launchCamera() {
        val (uri, f) = app.photos.newCameraUri()
        cameraPath = f.absolutePath
        runCatching { takePicture.launch(uri) }.onFailure { cameraPath = null; f.delete(); context.toast(tr("找不到可用的相機 APP")) }
    }
    val cameraPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else context.toast(tr("需要相機權限才能拍照"))
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) uploadAvatar(uri)
    }

    fun save() {
        error = null
        val h = height.trim().takeIf { it.isNotEmpty() }?.let { it.toDoubleOrNull() ?: run { error = tr("身高格式錯誤"); return } }
        val w = weight.trim().takeIf { it.isNotEmpty() }?.let { it.toDoubleOrNull() ?: run { error = tr("體重格式錯誤"); return } }
        saving = true
        scope.launch {
            try {
                app.auth.updateMe(email, phone, nickname)
                app.auth.updateProfile(
                    Profile(birthday, gender, h, w, education, occupation.trim(), blood, bio.trim(), MeState.myAvatarAt.value)
                )
                context.toast(tr("個人資訊已儲存"))
                onBack()
            } catch (e: Throwable) {
                error = friendlyError(e)
            } finally {
                saving = false
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(tr("個人資訊")) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } },
            actions = { TextButton(onClick = ::save, enabled = loaded && !saving) { Text(tr("儲存"), fontWeight = FontWeight.Bold) } }
        )
    }) { pad ->
        if (!loaded) {
            Box(Modifier.padding(pad)) { if (loadError != null) EmptyState("📡", loadError!!) else Loading() }
            return@Scaffold
        }
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 頭像
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(contentAlignment = Alignment.Center) {
                    UserAvatar(app.tokens.userId, nickname.ifBlank { app.tokens.displayName }, 112.dp)
                    if (avatarBusy) Box(Modifier.size(112.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera()
                        else cameraPerm.launch(Manifest.permission.CAMERA)
                    }, enabled = !avatarBusy) { Text(tr("📷 拍照")) }
                    OutlinedButton(onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        enabled = !avatarBusy) { Text(tr("🖼 選照片")) }
                    val hasAvatar by MeState.myAvatarAt.collectAsState()
                    if (hasAvatar > 0) TextButton(onClick = {
                        avatarBusy = true
                        scope.launch {
                            try { app.auth.deleteAvatar() } catch (e: Throwable) { friendlyError(e)?.let(context::toast) } finally { avatarBusy = false }
                        }
                    }, enabled = !avatarBusy) { Text(tr("移除")) }
                }
                Text(tr("頭像好友與群組成員看得到"), color = TextSoft, fontSize = 12.sp)
            }

            SectionTitle(tr("會員資料"))
            OutlinedTextField(nickname, { nickname = it.take(20) }, label = { Text(tr("暱稱")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(email, { email = it.take(254) }, label = { Text("E-Mail") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(phone, { phone = it.take(20) }, label = { Text(tr("電話（選填）")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())

            SectionTitle(tr("個人資料"))
            Text(tr("以下資料只有你自己看得到"), color = TextSoft, fontSize = 12.sp)
            val bd = birthday.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            DateField(tr("生日"), bd, { birthday = it?.toString().orEmpty() })
            bd?.let { Text(tr("{0} 歲", Period.between(it, LocalDate.now()).years), color = TextSoft, fontSize = 13.sp) }
            Dropdown(tr("性別"), genders, gender, ::genderLabel, { gender = it }, Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(height, { height = it.filter { c -> c.isDigit() || c == '.' }.take(5) }, label = { Text(tr("身高（公分）")) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                OutlinedTextField(weight, { weight = it.filter { c -> c.isDigit() || c == '.' }.take(5) }, label = { Text(tr("體重（公斤）")) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
            }
            val hv = height.toDoubleOrNull()
            val wv = weight.toDoubleOrNull()
            if (hv != null && wv != null && hv >= 30) {
                val bmi = wv / ((hv / 100) * (hv / 100))
                val level = when {
                    bmi < 18.5 -> tr("過輕"); bmi < 24 -> tr("正常"); bmi < 27 -> tr("過重"); else -> tr("肥胖")
                }
                Text("BMI " + String.format(java.util.Locale.US, "%.1f", bmi) + "（$level）", color = TextSoft, fontSize = 13.sp)
            }
            Dropdown(tr("血型"), bloodTypes, blood, { if (it.isEmpty()) tr("不填") else it }, { blood = it }, Modifier.fillMaxWidth())
            Dropdown(tr("學歷"), educations, education, ::educationLabel, { education = it }, Modifier.fillMaxWidth())
            OutlinedTextField(occupation, { occupation = it.take(40) }, label = { Text(tr("職業")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(bio, { bio = it.take(200) }, label = { Text(tr("自我介紹")) }, minLines = 2, modifier = Modifier.fillMaxWidth())
            ErrorText(error)
            Button(onClick = ::save, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text(if (saving) tr("儲存中…") else tr("儲存"))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
