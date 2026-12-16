package com.lifeadmin.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.lifeadmin.app.data.*
import com.lifeadmin.app.local.LocalRepository
import com.lifeadmin.app.local.PhotoStore
import com.lifeadmin.app.notify.Notifier
import com.lifeadmin.app.notify.Scheduler
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

class App : Application(), ImageLoaderFactory {
    lateinit var api: ApiClient; private set
    lateinit var tokens: TokenStore; private set
    lateinit var device: DeviceStore; private set
    lateinit var auth: AuthRepository; private set
    lateinit var social: SocialRepository; private set
    lateinit var photos: PhotoStore; private set

    /** Refresh Token 也失效時發出，UI 收到後導回登入頁 */
    val sessionExpired = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** 從 QR Code 連結（lifeadmin://friend?code=）開啟時暫存的邀請碼 */
    val pendingInvite = MutableStateFlow<String?>(null)

    /** 點通知要前往的頁面 */
    val pendingRoute = MutableStateFlow<String?>(null)

    @Volatile var isForeground = false

    /** 指紋上鎖：APP 在背景超過 AUTO_LOCK_MS 後回到前景，需重新驗證指紋 */
    val locked = MutableStateFlow(false)
    @Volatile var backgroundSince = 0L

    private var local: LocalRepository? = null

    override fun onCreate() {
        super.onCreate()
        com.lifeadmin.app.i18n.I18n.init(this)
        com.lifeadmin.app.data.MeState.init(this)
        tokens = TokenStore(this)
        device = DeviceStore(this)
        photos = PhotoStore(this)
        api = ApiClient(BuildConfig.API_BASE_URL, tokens, { device.deviceId }) { sessionExpired.tryEmit(Unit) }
        auth = AuthRepository(this, api, tokens, device)
        social = SocialRepository(api, device, photos)
        Notifier.createChannels(this)
        Scheduler.schedulePeriodic(this)
    }

    /** 目前登入會員的本機資料庫 */
    @Synchronized
    fun local(): LocalRepository {
        val uid = tokens.userId
        check(uid > 0) { "not logged in" }
        local?.let { if (it.userId == uid) return it else it.close() }
        return LocalRepository(this, uid).also { local = it }
    }

    /** 刪除帳號後：清掉這支手機上該帳號的物品資料庫、照片與 AI 穿搭快取 */
    suspend fun wipeLocalData(uid: Long) {
        // 此時登入狀態已清除，不能用 local()；直接開這個帳號的資料庫
        val repo = synchronized(this) { local?.takeIf { it.userId == uid }.also { local = null } } ?: LocalRepository(this, uid)
        val photosToDelete = runCatching { repo.allPhotoNames() }.getOrDefault(emptyList())
        repo.close()
        photosToDelete.forEach { photos.delete(it) }
        deleteDatabase("life_$uid.db")
        getSharedPreferences("tryon", MODE_PRIVATE).edit().clear().apply()
    }

    @Synchronized
    fun localOrNull(): LocalRepository? = if (tokens.isLoggedIn) local() else null

    companion object {
        const val AUTO_LOCK_MS = 5 * 60_000L
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { api.authedHttp }
        .crossfade(true)
        .build()
}
