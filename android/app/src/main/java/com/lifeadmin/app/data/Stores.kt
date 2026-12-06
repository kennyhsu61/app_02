package com.lifeadmin.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.lifeadmin.app.data.model.LocalCredential
import com.lifeadmin.app.data.model.TokenPair
import java.util.UUID

/** Token 以 AES-256-GCM 加密存放（金鑰在 Android Keystore） */
class TokenStore(context: Context) {
    private val prefs: SharedPreferences = run {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context, "secure_tokens", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    @Volatile var accessToken: String? = prefs.getString("access", null); private set
    @Volatile var refreshToken: String? = prefs.getString("refresh", null); private set
    @Volatile var account: String? = prefs.getString("account", null); private set
    @Volatile var userId: Long = prefs.getLong("user_id", 0L); private set
    @Volatile var nickname: String? = prefs.getString("nickname", null); private set

    val isLoggedIn: Boolean get() = refreshToken != null && userId > 0

    val displayName: String get() = nickname?.takeIf { it.isNotBlank() } ?: account.orEmpty()

    @Synchronized
    fun save(p: TokenPair) {
        accessToken = p.accessToken
        refreshToken = p.refreshToken
        account = p.user.account
        userId = p.user.id
        nickname = p.user.nickname
        prefs.edit()
            .putString("access", p.accessToken)
            .putString("refresh", p.refreshToken)
            .putString("account", p.user.account)
            .putLong("user_id", p.user.id)
            .putString("nickname", p.user.nickname)
            .apply()
    }

    @Synchronized
    fun updateNickname(n: String) {
        nickname = n
        prefs.edit().putString("nickname", n).apply()
    }

    @Synchronized
    fun clear() {
        accessToken = null
        refreshToken = null
        account = null
        userId = 0L
        nickname = null
        prefs.edit().clear().apply()
    }
}

/** 裝置設定：裝置 ID（隨機 UUID）、記住帳號、本機指紋憑證、通知紀錄 */
class DeviceStore(context: Context) {
    private val prefs = context.getSharedPreferences("device", Context.MODE_PRIVATE)
    private val gson = Gson()

    val deviceId: String = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("device_id", it).apply()
    }

    /** 通知 Intent 的驗證碼（只有本 APP 產生的通知帶得出來） */
    val routeToken: String = prefs.getString("route_token", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("route_token", it).apply()
    }

    var rememberedAccount: String?
        get() = prefs.getString("remember_account", null)
        set(v) = prefs.edit().apply { if (v == null) remove("remember_account") else putString("remember_account", v) }.apply()

    /** 背景通知已通知過的最新訊息 ID */
    var lastNotifiedMessageId: Long
        get() = prefs.getLong("last_notified_msg", 0L)
        set(v) = prefs.edit().putLong("last_notified_msg", v).apply()

    /** 刪除物品時離線而尚未成功「停止共享」的物品 UUID，下次連線再送 */
    @Synchronized
    fun pendingUnshare(): Set<String> = prefs.getStringSet("pending_unshare", emptySet())!!.toSet()

    @Synchronized
    fun addPendingUnshare(uuid: String) = prefs.edit().putStringSet("pending_unshare", pendingUnshare() + uuid).apply()

    @Synchronized
    fun removePendingUnshare(uuid: String) = prefs.edit().putStringSet("pending_unshare", pendingUnshare() - uuid).apply()

    /** 已套用到手機、但可能還沒成功回報伺服器的成員增減紀錄 ID */
    @Synchronized
    fun appliedShareLogs(): Set<String> = prefs.getStringSet("applied_share_logs", emptySet())!!.toSet()

    @Synchronized
    fun setAppliedShareLogs(ids: Set<String>) = prefs.edit().putStringSet("applied_share_logs", ids).commit()

    /** 已排程提醒的群組行程（行程被刪除時取消提醒用） */
    @Synchronized
    fun scheduledGroupEvents(): Set<String> = prefs.getStringSet("sched_group_events", emptySet())!!.toSet()

    @Synchronized
    fun setScheduledGroupEvents(ids: Set<String>) = prefs.edit().putStringSet("sched_group_events", ids).apply()

    // ---------- 本機指紋憑證（每個帳號一組） ----------

    @Synchronized
    fun localCredentials(): List<LocalCredential> {
        val json = prefs.getString("local_creds", null) ?: return emptyList()
        return runCatching {
            gson.fromJson<List<LocalCredential>>(json, object : TypeToken<List<LocalCredential>>() {}.type)
        }.getOrNull().orEmpty()
    }

    /** 同一帳號只保留一組 */
    @Synchronized
    fun putLocal(c: LocalCredential) =
        write(localCredentials().filter { it.credentialId != c.credentialId && it.account != c.account } + c)

    @Synchronized
    fun removeLocal(credentialId: String) = write(localCredentials().filter { it.credentialId != credentialId })

    private fun write(list: List<LocalCredential>) {
        prefs.edit().putString("local_creds", gson.toJson(list)).apply()
    }
}
