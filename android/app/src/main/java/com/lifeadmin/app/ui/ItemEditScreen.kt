package com.lifeadmin.app.ui

import com.lifeadmin.app.i18n.tr

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.lifeadmin.app.local.*
import com.lifeadmin.app.notify.Scheduler
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemEditScreen(id: Long, presetMain: String, onBack: () -> Unit, onSaved: (Long) -> Unit) {
    val app = app()
    val local = remember { app.local() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 開相機時 APP 可能被系統暫時關閉，編輯中的資料一律用 rememberSaveable 保存，回來後才不會被重設
    var original by remember { mutableStateOf<Item?>(null) }
    var loaded by rememberSaveable { mutableStateOf(id == 0L) }
    var item by rememberSaveable(stateSaver = ItemDraftSaver) {
        val m = MainCategory.entries.firstOrNull { it.name == presetMain } ?: MainCategory.FOOD
        mutableStateOf(Item(main = m, useType = m.defaultUseType, unit = defaultUnit(m)))
    }
    // 數字欄位用字串編輯
    var qty by rememberSaveable { mutableStateOf("1") }
    var portions by rememberSaveable { mutableStateOf("") }
    var remaining by rememberSaveable { mutableStateOf("") }
    var price by rememberSaveable { mutableStateOf("") }
    var lowStock by rememberSaveable { mutableStateOf("") }
    var subs by remember { mutableStateOf<List<SubCategory>>(emptyList()) }
    var addSub by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var newPhotos by rememberSaveable { mutableStateOf(arrayListOf<String>()) } // 這次編輯匯入的照片（取消時刪除）
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }   // 相機寫入的暫存檔
    var photoForStorage by rememberSaveable { mutableStateOf(false) } // 目前拍照 / 選照片是給「存放位置」用
    var places by remember { mutableStateOf<List<Pair<String, String?>>>(emptyList()) }
    var viewPhoto by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(id) {
        if (id != 0L) {
            val it = local.item(id)
            original = it
            // 已有編輯中的資料（APP 被關閉後還原）就不要用資料庫內容蓋掉
            if (!loaded && it != null) {
                item = it
                qty = Item.fmt(it.quantity); portions = if (it.portions > 0) Item.fmt(it.portions) else ""
                remaining = Item.fmt(it.remaining); price = it.price?.let(Item::fmt).orEmpty(); lowStock = it.lowStock?.let(Item::fmt).orEmpty()
            }
            loaded = true
        }
    }
    LaunchedEffect(item.main) { subs = local.categories(item.main) }
    LaunchedEffect(Unit) { places = local.storagePlaces() }
    var hasBatches by remember { mutableStateOf(false) }
    LaunchedEffect(id) { if (id != 0L) hasBatches = local.batches(id).isNotEmpty() }

    fun setPhoto(name: String?) {
        if (name == null) { context.toast(tr("無法讀取照片")); return }
        newPhotos = ArrayList(newPhotos + name)
        item = if (photoForStorage) item.copy(storagePhoto = name) else item.copy(photo = name)
    }
    /** 選用之前用過的存放位置：帶入名稱；那個位置有照片、而這次還沒有照片時，複製一份 */
    fun usePlace(name: String, photo: String?) {
        item = item.copy(storage = name)
        if (photo != null && item.storagePhoto == null) scope.launch {
            app.photos.copy(photo)?.let { newPhotos = ArrayList(newPhotos + it); item = item.copy(storagePhoto = it) }
        }
    }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraPath?.let(::File)
        cameraPath = null
        if (f == null) { if (ok) context.toast(tr("找不到剛拍的照片，請再拍一次")); return@rememberLauncherForActivityResult }
        scope.launch {
            // 有些相機 APP 會晚一點才寫完檔案，或明明存好了卻回傳「取消」：以檔案實際內容為準
            var tries = 0
            while (ok && f.length() == 0L && tries < 15) { delay(200); tries++ }
            if (f.length() > 0L) setPhoto(app.photos.importFile(f))
            else { f.delete(); if (ok) context.toast(tr("沒有取得照片，請再拍一次")) }
        }
    }
    fun launchCamera(forStorage: Boolean) {
        photoForStorage = forStorage
        val (uri, f) = app.photos.newCameraUri()
        cameraPath = f.absolutePath
        runCatching { takePicture.launch(uri) }.onFailure { cameraPath = null; f.delete(); context.toast(tr("找不到可用的相機 APP")) }
    }
    val cameraPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera(photoForStorage) else context.toast(tr("需要相機權限才能拍照"))
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { setPhoto(app.photos.import(uri)) }
    }

    fun cancel() {
        newPhotos.forEach { app.photos.delete(it) }
        onBack()
    }

    fun save() {
        val q = qty.toDoubleOrNull()
        if (item.name.isBlank()) { error = tr("請輸入名稱"); return }
        if (q == null || q < 0) { error = tr("數量格式錯誤"); return }
        val p = portions.toDoubleOrNull() ?: 0.0
        if (item.useType == UseType.PORTION && p <= 0) { error = tr("請輸入每{0}可使用幾次", item.unit.ifBlank { tr("份") }); return }
        val isNew = item.id == 0L
        val rem = when {
            item.useType != UseType.PORTION -> 0.0
            isNew || original?.useType != UseType.PORTION || original?.portions != p || original?.quantity != q -> q * p
            else -> remaining.toDoubleOrNull() ?: (q * p)
        }
        val toSave = item.copy(
            quantity = q, portions = p, remaining = rem,
            price = price.toDoubleOrNull(), lowStock = lowStock.toDoubleOrNull(),
            ecoSole = item.main == MainCategory.SHOES && item.ecoSole && (item.sub in ECO_SOLE_SUBS || item.sub == original?.sub),
            status = if (item.status == ItemStatus.USED_UP && (q > 0 && item.useType == UseType.CONSUMABLE || rem > 0)) ItemStatus.ACTIVE else item.status,
            shareDirty = item.shared
        )
        saving = true
        scope.launch {
            try {
                val newId = local.saveItem(toSave)
                // 換掉的舊照片 / 這次匯入但沒用到的照片
                original?.photo?.takeIf { it != toSave.photo }?.let { app.photos.delete(it) }
                original?.storagePhoto?.takeIf { it != toSave.storagePhoto }?.let { app.photos.delete(it) }
                newPhotos.filter { it != toSave.photo && it != toSave.storagePhoto }.forEach { app.photos.delete(it) }
                if (toSave.shared) runCatching { app.social.share(local, toSave.copy(id = newId), toSave.shareGroups) }
                Scheduler.checkNow(context)
                onSaved(newId)
            } catch (e: Throwable) {
                error = friendlyError(e)
            } finally {
                saving = false
            }
        }
    }

    @Composable
    fun PhotoButtons(hasPhoto: Boolean, forStorage: Boolean, onRemove: () -> Unit) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                photoForStorage = forStorage
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera(forStorage)
                else cameraPerm.launch(Manifest.permission.CAMERA)
            }, modifier = Modifier.weight(1f)) { Text(tr("📷 拍照")) }
            OutlinedButton(onClick = {
                photoForStorage = forStorage
                pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }, modifier = Modifier.weight(1f)) { Text(tr("🖼 選照片")) }
            if (hasPhoto) TextButton(onClick = onRemove) { Text(tr("移除")) }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (id == 0L) tr("新增物品") else tr("編輯物品")) },
            navigationIcon = { IconButton(onClick = ::cancel) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回")) } },
            actions = { TextButton(onClick = ::save, enabled = !saving) { Text(tr("儲存"), fontWeight = FontWeight.Bold) } }
        )
    }) { pad ->
        if (!loaded) { Box(Modifier.padding(pad)) { Loading() }; return@Scaffold }
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {

            // 照片
            val photoFile = remember(item.photo) { app.photos.file(item.photo) }
            Box(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(16.dp)).background(BrandLight), contentAlignment = Alignment.Center) {
                if (photoFile != null) AsyncImage(photoFile, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text(item.main.emoji, fontSize = 64.sp)
            }
            PhotoButtons(item.photo != null, forStorage = false, onRemove = { item = item.copy(photo = null) })

            SectionTitle(tr("分類"))
            Dropdown(tr("大類別"), MainCategory.entries, item.main, { "${it.emoji} ${it.label}" }, { m ->
                if (m != item.main) item = item.copy(main = m, sub = "", useType = if (item.id == 0L) m.defaultUseType else item.useType,
                    unit = if (item.id == 0L) defaultUnit(m) else item.unit)
            })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dropdown(tr("細類"), subs.map { it.name }, item.sub.ifBlank { null }, { tr(it) }, {
                    item = item.copy(sub = it, ecoSole = item.ecoSole && (it in ECO_SOLE_SUBS || it == original?.sub))
                }, Modifier.weight(1f))
                IconButton(onClick = { addSub = true }) { Icon(Icons.Filled.Add, tr("新增細類")) }
            }
            if (item.main == MainCategory.SHOES && (item.sub in ECO_SOLE_SUBS || item.ecoSole)) {
                Card(colors = CardDefaults.cardColors(containerColor = if (item.ecoSole) Warn.copy(alpha = 0.12f) else Color.White)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("👟 環保鞋底"), fontWeight = FontWeight.Medium)
                            Text(tr("環保鞋底太久沒穿會水解脆化，超過 1 個月沒穿會跳出警告提醒你"), color = TextSoft, fontSize = 12.sp)
                        }
                        Switch(item.ecoSole, { item = item.copy(ecoSole = it) })
                    }
                }
            }

            SectionTitle(tr("基本資料"))
            OutlinedTextField(item.name, { item = item.copy(name = it.take(60)) }, label = { Text(tr("名稱 *")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(item.brand, { item = item.copy(brand = it.take(40)) }, label = { Text(tr("品牌")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(item.size, { item = item.copy(size = it.take(30)) }, label = { Text(tr("Size / 規格")) }, singleLine = true, modifier = Modifier.fillMaxWidth())

            SectionTitle(tr("日期"))
            DateField(tr("購買日期"), item.purchaseDate, { item = item.copy(purchaseDate = it) })
            DateField(tr("製造日期"), item.mfgDate, { item = item.copy(mfgDate = it) })
            if (hasBatches) {
                // 分批管理時，有效期限 = 還有剩的批次中最早到期的，請到物品頁的「庫存批次」修改
                OutlinedTextField(item.expiryDate?.fmt() ?: tr("未設定"), {}, readOnly = true, enabled = false,
                    label = { Text((if (item.main == MainCategory.ELECTRONICS) tr("保固到期日") else tr("有效期限")) + tr("（依庫存批次）")) },
                    supportingText = { Text(tr("此物品已分批記錄，請在物品頁的「庫存批次」修改各批的有效期限")) },
                    modifier = Modifier.fillMaxWidth())
            } else {
                DateField(if (item.main == MainCategory.ELECTRONICS) tr("保固到期日") else tr("有效期限"), item.expiryDate, { item = item.copy(expiryDate = it) })
            }
            Text(tr("到期前 1 個月、1 週、1 天會跳出通知"), color = TextSoft, fontSize = 12.sp)

            SectionTitle(tr("數量與使用方式"))
            Dropdown(tr("使用方式"), UseType.entries, item.useType, { it.label }, { item = item.copy(useType = it) })
            Text(item.useType.hint, color = TextSoft, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(qty, { qty = it.filter { c -> c.isDigit() || c == '.' }.take(8) }, label = { Text(tr("數量")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                OutlinedTextField(item.unit, { item = item.copy(unit = it.take(6)) }, label = { Text(tr("單位")) }, singleLine = true, modifier = Modifier.weight(1f))
            }
            if (item.useType == UseType.PORTION) {
                OutlinedTextField(portions, { portions = it.filter { c -> c.isDigit() || c == '.' }.take(8) },
                    label = { Text(tr("每{0}可使用幾次 *（例：奶粉一罐 40 匙）", item.unit.ifBlank { tr("份") })) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                if (item.id != 0L && original?.useType == UseType.PORTION) {
                    OutlinedTextField(remaining, { remaining = it.filter { c -> c.isDigit() || c == '.' }.take(8) },
                        label = { Text(tr("目前剩餘次數")) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                }
            }
            if (item.useType != UseType.REUSABLE) {
                OutlinedTextField(lowStock, { lowStock = it.filter { c -> c.isDigit() || c == '.' }.take(8) },
                    label = { Text(if (item.useType == UseType.PORTION) tr("剩餘次數低於多少時提醒補貨（選填）") else tr("數量低於多少時提醒補貨（選填）")) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
            }

            SectionTitle(tr("其他"))
            OutlinedTextField(item.purchasePlace, { item = item.copy(purchasePlace = it.take(60)) }, label = { Text(tr("購買地點")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(item.storage, { item = item.copy(storage = it.take(60)) }, label = { Text(tr("存放位置（例：冰箱冷凍、衣櫃左）")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            val otherPlaces = places.filter { it.first != item.storage.trim() }
            if (otherPlaces.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    otherPlaces.forEach { (name, photo) ->
                        AssistChip(onClick = { usePlace(name, photo) }, label = { Text((if (photo != null) "📷 " else "") + name) })
                    }
                }
            }
            val storageFile = remember(item.storagePhoto) { app.photos.file(item.storagePhoto) }
            if (storageFile != null) {
                AsyncImage(storageFile, tr("存放位置照片"), contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(12.dp)).clickable { viewPhoto = storageFile })
            } else {
                Text(tr("可拍下存放的櫃子 / 抽屜，之後找東西更方便"), color = TextSoft, fontSize = 12.sp)
            }
            PhotoButtons(item.storagePhoto != null, forStorage = true, onRemove = { item = item.copy(storagePhoto = null) })
            OutlinedTextField(price, { price = it.filter { c -> c.isDigit() || c == '.' }.take(10) }, label = { Text(tr("價格")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(item.note, { item = item.copy(note = it.take(500)) }, label = { Text(tr("附註")) }, minLines = 3, modifier = Modifier.fillMaxWidth())

            ErrorText(error)
            LoadingButton(tr("儲存"), saving, tr("儲存中…"), onClick = ::save)
            Spacer(Modifier.height(24.dp))
        }
    }

    viewPhoto?.let { f -> PhotoViewer(f) { viewPhoto = null } }
    if (addSub) AddSubCategoryDialog(item.main, onDismiss = { addSub = false }) { name, slot ->
        scope.launch {
            if (local.addCategory(item.main, name, slot)) {
                subs = local.categories(item.main); item = item.copy(sub = name)
            } else context.toast(tr("此細類已存在"))
        }
        addSub = false
    }
}

fun defaultUnit(m: MainCategory) = when (m) {
    MainCategory.FOOD -> tr("個")
    MainCategory.CLOTHES -> tr("件")
    MainCategory.SHOES -> tr("雙")
    MainCategory.MEDICINE -> tr("盒")
    MainCategory.ELECTRONICS -> tr("台")
    MainCategory.WEARABLE -> tr("個")
}

@Composable
fun AddSubCategoryDialog(main: MainCategory, onDismiss: () -> Unit, onAdd: (String, OutfitSlot?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var slot by remember { mutableStateOf<OutfitSlot?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("新增「{0}」細類", main.label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(16) }, label = { Text(tr("細類名稱")) }, singleLine = true)
                if (main == MainCategory.CLOTHES) {
                    val opts: List<OutfitSlot?> = listOf(null, OutfitSlot.HAT, OutfitSlot.OUTER, OutfitSlot.TOP, OutfitSlot.BOTTOM)
                    Dropdown(tr("在穿搭頁的位置"), opts, slot, { it?.label ?: tr("不參與穿搭") }, { slot = it })
                }
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(name.trim(), slot) }, enabled = name.isNotBlank()) { Text(tr("新增")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } }
    )
}
