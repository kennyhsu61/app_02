package com.lifeadmin.app.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * 物品照片存在 APP 私有目錄（filesDir/photos），只有本 APP 讀得到。
 * 存檔時自動轉正（EXIF）並縮小到長邊 1600px，避免佔用太多空間。
 */
class PhotoStore(private val context: Context) {
    private companion object { const val TAG = "PhotoStore" }
    private val dir = File(context.filesDir, "photos").apply { mkdirs() }

    fun file(name: String?): File? = name?.let { File(dir, it) }?.takeIf { it.exists() }

    /** 給相機 APP 寫入的暫存檔 URI */
    fun newCameraUri(): Pair<Uri, File> {
        val camDir = File(context.cacheDir, "camera").apply { mkdirs() }
        val f = File(camDir, "cap_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
        return uri to f
    }

    /** 從相簿 / 相機匯入，回傳儲存的檔名 */
    suspend fun import(uri: Uri): String? = withContext(Dispatchers.IO) {
        // 先以 1600px 讀取；高畫素照片記憶體不足時改用 1024px 再試一次
        for (side in intArrayOf(1600, 1024)) {
            val name = runCatching {
                val bmp = decodeScaled(uri, side) ?: return@runCatching null
                val n = UUID.randomUUID().toString() + ".jpg"
                File(dir, n).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                bmp.recycle()
                n
            }.onFailure { Log.w(TAG, "import failed at $side px", it) }.getOrNull()
            if (name != null) return@withContext name
        }
        null
    }

    suspend fun importFile(f: File): String? = import(Uri.fromFile(f)).also { f.delete() }

    /** 複製一份照片（每個物品各自擁有檔案，刪除時互不影響） */
    suspend fun copy(name: String?): String? = withContext(Dispatchers.IO) {
        val src = file(name) ?: return@withContext null
        runCatching {
            val n = UUID.randomUUID().toString() + ".jpg"
            src.copyTo(File(dir, n)); n
        }.getOrNull()
    }

    // ---------- AI 模擬穿搭結果（同一組衣物生成過就重用，不再花費） ----------
    private val tryOnDir = File(context.filesDir, "tryon").apply { mkdirs() }

    fun tryOnFile(name: String?): File? = name?.let { File(tryOnDir, File(it).name) }?.takeIf { it.exists() }

    /** 存一張新的 AI 穿搭圖，回傳檔名（紀錄保留到使用者自行刪除） */
    suspend fun saveTryOn(bytes: ByteArray): String = withContext(Dispatchers.IO) {
        val name = "tryon_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.img"
        File(tryOnDir, name).writeBytes(bytes)
        name
    }

    fun deleteTryOn(name: String?) { tryOnFile(name)?.delete() }

    /** 存一份到手機相簿（Pictures/LifeAdmin） */
    suspend fun exportToGallery(f: File): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val isPng = f.inputStream().use { it.read() } == 0x89
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "outfit_${System.currentTimeMillis()}." + if (isPng) "png" else "jpg")
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, if (isPng) "image/png" else "image/jpeg")
                if (android.os.Build.VERSION.SDK_INT >= 29) put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/LifeAdmin")
            }
            val cr = context.contentResolver
            val uri = cr.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
            cr.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } ?: return@runCatching false
            true
        }.getOrDefault(false)
    }

    fun delete(name: String?) {
        if (name != null && name.startsWith("tryon:")) return deleteTryOn(name.removePrefix("tryon:"))
        name?.let { File(dir, it).delete() }
    }

    /** 共享上傳用：長邊 1024px、壓到 maxKB 以下，回傳 Base64 */
    suspend fun base64ForUpload(name: String?, maxKB: Int = 900, maxSide: Int = 1024): String? = withContext(Dispatchers.IO) {
        val f = file(name) ?: return@withContext null
        val bmp = decodeScaled(Uri.fromFile(f), maxSide) ?: return@withContext null
        var q = 80
        var bytes: ByteArray
        do {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, q, out)
            bytes = out.toByteArray()
            q -= 15
        } while (bytes.size > maxKB * 1024 && q > 20)
        bmp.recycle()
        if (bytes.size > maxKB * 1024) null else Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /** 頭像：裁成正方形、512px、壓到 maxKB 以下，回傳 Base64 */
    suspend fun avatarBase64(uri: Uri, maxKB: Int = 400): String? = withContext(Dispatchers.IO) {
        val src = decodeScaled(uri, 1024) ?: return@withContext null
        val side = minOf(src.width, src.height)
        val square = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val out512 = if (side > 512) Bitmap.createScaledBitmap(square, 512, 512, true) else square
        var q = 88
        var bytes: ByteArray
        do {
            val out = ByteArrayOutputStream()
            out512.compress(Bitmap.CompressFormat.JPEG, q, out)
            bytes = out.toByteArray()
            q -= 12
        } while (bytes.size > maxKB * 1024 && q > 20)
        listOf(src, square, out512).distinct().forEach { it.recycle() }
        if (bytes.size > maxKB * 1024) null else Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun decodeScaled(uri: Uri, maxSide: Int): Bitmap? {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // 只讀長寬：此模式下 decodeStream 一定回傳 null，結果在 bounds 裡，不能用回傳值判斷成敗
        (cr.openInputStream(uri) ?: return null).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            Log.w(TAG, "cannot read image size: $uri")
            return null
        }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val raw = cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val rotation = runCatching {
            cr.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        val scale = minOf(1f, maxSide.toFloat() / maxOf(raw.width, raw.height))
        if (rotation == 0f && scale >= 1f) return raw
        val m = Matrix().apply { postScale(scale, scale); postRotate(rotation) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it != raw) raw.recycle() }
    }
}
