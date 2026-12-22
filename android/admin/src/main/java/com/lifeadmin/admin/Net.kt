package com.lifeadmin.admin

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

// ==========================================================
//  資料模型（對應後端 /api/v1/admin/*）
// ==========================================================

data class ApiResponse<T>(val code: Int, val message: String, val data: T?)

data class PowChallengeReq(val purpose: String, val account: String)
data class PowChallenge(@SerializedName("challenge_id") val challengeId: String, val nonce: String, val difficulty: Int)
data class LoginReq(
    val account: String, val password: String,
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("pow_id") val powId: String,
    @SerializedName("pow_solution") val powSolution: String
)
data class UserInfo(val id: Long, val account: String, val nickname: String? = null)
data class TokenPair(
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("refresh_token") val refreshToken: String,
    val user: UserInfo
)
data class RefreshReq(@SerializedName("refresh_token") val refreshToken: String, @SerializedName("device_id") val deviceId: String)

data class AdminMe(val id: Long, val account: String, val nickname: String, val role: String)

data class Overview(
    @SerializedName("users_total") val usersTotal: Long = 0,
    @SerializedName("users_blocked") val usersBlocked: Long = 0,
    @SerializedName("users_new_today") val usersNewToday: Long = 0,
    @SerializedName("users_new_week") val usersNewWeek: Long = 0,
    @SerializedName("users_new_month") val usersNewMonth: Long = 0,
    @SerializedName("vip_total") val vipTotal: Long = 0,
    @SerializedName("vip_pending") val vipPending: Long = 0,
    @SerializedName("vip_new_month") val vipNewMonth: Long = 0,
    @SerializedName("groups_total") val groupsTotal: Long = 0,
    @SerializedName("group_members_total") val groupMembersTotal: Long = 0,
    @SerializedName("shared_items_total") val sharedItemsTotal: Long = 0,
    @SerializedName("items_total") val itemsTotal: Long = 0,
    @SerializedName("items_reporting_users") val itemsReportingUsers: Long = 0,
    @SerializedName("reports_pending") val reportsPending: Long = 0,
    @SerializedName("logins_today") val loginsToday: Long = 0,
    @SerializedName("active_today") val activeToday: Long = 0
)

data class Page<T>(val items: List<T>, val total: Int = 0, @SerializedName("page_size") val pageSize: Int = 30)
data class Items<T>(val items: List<T>)

data class UserRow(
    val id: Long, val account: String, val nickname: String, val email: String,
    val status: Int, val vip: Boolean,
    @SerializedName("vip_until") val vipUntil: String?,
    @SerializedName("vip_pending") val vipPending: Boolean,
    val admin: Boolean, val groups: Int,
    @SerializedName("created_at") val createdAt: String?,
    @SerializedName("last_login_at") val lastLoginAt: String?
) {
    val display get() = nickname.ifBlank { account }
    val blocked get() = status == 0
}

data class GroupBrief(val id: Long, val name: String, val owner: Boolean, val members: Int)
data class LoginRow(val method: String, val success: Boolean, val reason: String, val ip: String, @SerializedName("created_at") val createdAt: String?)

data class UserDetail(
    val user: UserRow, val phone: String,
    @SerializedName("register_ip") val registerIp: String,
    @SerializedName("last_login_ip") val lastLoginIp: String,
    @SerializedName("blocked_at") val blockedAt: String?,
    @SerializedName("block_reason") val blockReason: String,
    @SerializedName("admin_note") val adminNote: String,
    @SerializedName("item_count") val itemCount: Int,
    @SerializedName("item_count_at") val itemCountAt: String?,
    val friends: Int,
    @SerializedName("shared_items") val sharedItems: Int,
    @SerializedName("logins_30d") val logins30d: Int,
    @SerializedName("reports_by") val reportsBy: Int,
    @SerializedName("reports_against") val reportsAgainst: Int,
    val groups: List<GroupBrief>,
    @SerializedName("recent_logins") val recentLogins: List<LoginRow>
)

data class VipRequestRow(
    val id: Long, @SerializedName("user_id") val userId: Long, val account: String, val nickname: String,
    val note: String, val status: String, @SerializedName("review_note") val reviewNote: String,
    @SerializedName("created_at") val createdAt: String?, @SerializedName("reviewed_at") val reviewedAt: String?
)

data class GroupRow(
    val id: Long, val name: String, val kind: String,
    @SerializedName("owner_id") val ownerId: Long, val owner: String, val members: Int,
    @SerializedName("shared_items") val sharedItems: Int, val events: Int,
    @SerializedName("created_at") val createdAt: String?
)
data class GroupMember(val id: Long, val account: String, val nickname: String, val status: Int, @SerializedName("joined_at") val joinedAt: String?)
data class GroupDetail(val group: GroupRow, val members: List<GroupMember>, val messages: Int)

data class StatBucket(
    val key: String,
    @SerializedName("new_users") val newUsers: Int,
    val logins: Int,
    @SerializedName("login_users") val loginUsers: Int,
    @SerializedName("repeat_logins") val repeatLogins: Int,
    val active: Int, val returning: Int,
    @SerializedName("new_vip") val newVip: Int
)
data class Stats(val period: String, val buckets: List<StatBucket>)

data class ReportRow(
    val id: Long, val kind: String,
    @SerializedName("reporter_id") val reporterId: Long, val reporter: String,
    @SerializedName("target_type") val targetType: String, val target: String,
    @SerializedName("target_user_id") val targetUserId: Long?,
    @SerializedName("target_status") val targetStatus: Int?,
    val reason: String, val detail: String, val status: String,
    @SerializedName("admin_reply") val adminReply: String,
    @SerializedName("handled_by") val handledBy: String,
    @SerializedName("created_at") val createdAt: String?,
    @SerializedName("handled_at") val handledAt: String?
)

data class AuditRow(
    val id: Long, val admin: String, val action: String,
    @SerializedName("target_type") val targetType: String, @SerializedName("target_id") val targetId: Long,
    val detail: String, @SerializedName("created_at") val createdAt: String?
)

data class VipReq(val days: Int = 0, val revoke: Boolean = false)
data class BlockReq(val blocked: Boolean, val reason: String)
data class NoteReq(val note: String)
data class PasswordReq(val password: String)
data class PasswordResp(@SerializedName("revoked_sessions") val revokedSessions: Int = 0)
data class ReviewVipReq(val approve: Boolean, val days: Int, val note: String)
data class HandleReportReq(val status: String, val reply: String)

interface AdminService {
    @POST("api/v1/auth/pow-challenge") suspend fun powChallenge(@Body r: PowChallengeReq): retrofit2.Response<ApiResponse<PowChallenge>>
    @POST("api/v1/auth/login") suspend fun login(@Body r: LoginReq): retrofit2.Response<ApiResponse<TokenPair>>
    @POST("api/v1/auth/logout") suspend fun logout(): retrofit2.Response<ApiResponse<Any>>

    @GET("api/v1/admin/me") suspend fun me(): retrofit2.Response<ApiResponse<AdminMe>>
    @GET("api/v1/admin/overview") suspend fun overview(): retrofit2.Response<ApiResponse<Overview>>
    @GET("api/v1/admin/users") suspend fun users(@Query("q") q: String, @Query("filter") filter: String, @Query("page") page: Int): retrofit2.Response<ApiResponse<Page<UserRow>>>
    @GET("api/v1/admin/users/{id}") suspend fun user(@Path("id") id: Long): retrofit2.Response<ApiResponse<UserDetail>>
    @POST("api/v1/admin/users/{id}/vip") suspend fun setVip(@Path("id") id: Long, @Body r: VipReq): retrofit2.Response<ApiResponse<Any>>
    @POST("api/v1/admin/users/{id}/block") suspend fun block(@Path("id") id: Long, @Body r: BlockReq): retrofit2.Response<ApiResponse<Any>>
    @POST("api/v1/admin/users/{id}/password") suspend fun setPassword(@Path("id") id: Long, @Body r: PasswordReq): retrofit2.Response<ApiResponse<PasswordResp>>
    @PUT("api/v1/admin/users/{id}/note") suspend fun note(@Path("id") id: Long, @Body r: NoteReq): retrofit2.Response<ApiResponse<Any>>
    @GET("api/v1/admin/vip-requests") suspend fun vipRequests(@Query("status") status: String): retrofit2.Response<ApiResponse<Items<VipRequestRow>>>
    @POST("api/v1/admin/vip-requests/{id}") suspend fun reviewVip(@Path("id") id: Long, @Body r: ReviewVipReq): retrofit2.Response<ApiResponse<Any>>
    @GET("api/v1/admin/groups") suspend fun groups(@Query("q") q: String, @Query("page") page: Int): retrofit2.Response<ApiResponse<Page<GroupRow>>>
    @GET("api/v1/admin/groups/{id}") suspend fun group(@Path("id") id: Long): retrofit2.Response<ApiResponse<GroupDetail>>
    @GET("api/v1/admin/stats") suspend fun stats(@Query("period") period: String): retrofit2.Response<ApiResponse<Stats>>
    @GET("api/v1/admin/reports") suspend fun reports(@Query("status") status: String): retrofit2.Response<ApiResponse<Items<ReportRow>>>
    @POST("api/v1/admin/reports/{id}") suspend fun handleReport(@Path("id") id: Long, @Body r: HandleReportReq): retrofit2.Response<ApiResponse<Any>>
    @GET("api/v1/admin/audit") suspend fun audit(@Query("page") page: Int): retrofit2.Response<ApiResponse<Items<AuditRow>>>
}

// ==========================================================
//  Token（AES-256-GCM 加密存放）與裝置 ID
// ==========================================================

class TokenStore(context: Context) {
    private val prefs = run {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context, "admin_tokens", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }
    private val plain = context.getSharedPreferences("admin_device", Context.MODE_PRIVATE)

    val deviceId: String = plain.getString("device_id", null) ?: UUID.randomUUID().toString().also { plain.edit().putString("device_id", it).apply() }
    var lastAccount: String
        get() = plain.getString("last_account", "").orEmpty()
        set(v) = plain.edit().putString("last_account", v).apply()

    @Volatile var accessToken: String? = prefs.getString("access", null); private set
    @Volatile var refreshToken: String? = prefs.getString("refresh", null); private set
    @Volatile var account: String = prefs.getString("account", "").orEmpty(); private set
    val isLoggedIn get() = refreshToken != null

    @Synchronized fun save(p: TokenPair) {
        accessToken = p.accessToken; refreshToken = p.refreshToken; account = p.user.account
        prefs.edit().putString("access", p.accessToken).putString("refresh", p.refreshToken).putString("account", p.user.account).apply()
    }

    @Synchronized fun clear() {
        accessToken = null; refreshToken = null; account = ""
        prefs.edit().clear().apply()
    }
}

class ApiException(val code: Int, override val message: String) : Exception(message)

const val CODE_FORBIDDEN = 40310

class AdminApi(baseUrl: String, private val tokens: TokenStore, private val onSessionExpired: () -> Unit) {
    private val gson = Gson()
    private val origin = baseUrl.toHttpUrl()
    private val refreshUrl = baseUrl.trimEnd('/') + "/api/v1/auth/refresh"
    private val lock = Any()

    private val baseHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val authInterceptor = Interceptor { chain ->
        val req = chain.request()
        val same = req.url.scheme == origin.scheme && req.url.host == origin.host && req.url.port == origin.port
        val path = req.url.encodedPath
        val token = tokens.accessToken
        if (same && token != null && (!path.contains("/api/v1/auth/") || path.endsWith("/auth/logout")))
            chain.proceed(req.newBuilder().header("Authorization", "Bearer $token").build())
        else chain.proceed(req)
    }

    private val authenticator = object : Authenticator {
        override fun authenticate(route: Route?, response: Response): Request? {
            val sent = response.request.header("Authorization") ?: return null
            if (response.priorResponse != null) return null
            synchronized(lock) {
                val cur = tokens.accessToken
                if (cur != null && sent != "Bearer $cur") return response.request.newBuilder().header("Authorization", "Bearer $cur").build()
                val rt = tokens.refreshToken ?: return null
                val pair = try {
                    val body = gson.toJson(RefreshReq(rt, tokens.deviceId)).toRequestBody("application/json; charset=utf-8".toMediaType())
                    baseHttp.newCall(Request.Builder().url(refreshUrl).post(body).build()).execute().use { r ->
                        if (!r.isSuccessful) null
                        else gson.fromJson<ApiResponse<TokenPair>>(r.body?.charStream(), object : TypeToken<ApiResponse<TokenPair>>() {}.type)?.data
                    }
                } catch (e: IOException) { null }
                if (pair == null) {
                    tokens.clear(); onSessionExpired(); return null
                }
                tokens.save(pair)
                return response.request.newBuilder().header("Authorization", "Bearer ${pair.accessToken}").build()
            }
        }
    }

    val service: AdminService = Retrofit.Builder()
        .baseUrl(baseUrl.trimEnd('/') + "/")
        .client(baseHttp.newBuilder().addInterceptor(authInterceptor).authenticator(authenticator).build())
        .addConverterFactory(GsonConverterFactory.create(gson))
        .build().create(AdminService::class.java)

    suspend fun <T> call(block: suspend AdminService.() -> retrofit2.Response<ApiResponse<T>>): T? {
        val resp = try { service.block() } catch (e: IOException) { throw ApiException(-1, "無法連線到伺服器，請檢查網路") }
        val body = resp.body()
        if (resp.isSuccessful && body != null && body.code == 0) return body.data
        val err = body ?: resp.errorBody()?.charStream()?.let {
            runCatching { gson.fromJson<ApiResponse<Any>>(it, object : TypeToken<ApiResponse<Any>>() {}.type) }.getOrNull()
        }
        throw ApiException(err?.code ?: resp.code(), err?.message ?: "伺服器錯誤 (${resp.code()})")
    }

    suspend fun <T> require(block: suspend AdminService.() -> retrofit2.Response<ApiResponse<T>>): T =
        call(block) ?: throw ApiException(50000, "伺服器回應格式錯誤")

    /** 帳密登入（先解 PoW），再確認是管理員；不是管理員就立即登出 */
    suspend fun login(account: String, password: String, onStage: (String) -> Unit): AdminMe {
        val acct = account.trim().lowercase()
        onStage("安全驗證中…")
        val ch = require { powChallenge(PowChallengeReq("login", acct)) }
        val sol = PowSolver.solve(ch.nonce, ch.difficulty)
        onStage("登入中…")
        tokens.save(require { login(LoginReq(acct, password, tokens.deviceId, ch.challengeId, sol)) })
        return try {
            require { me() }
        } catch (e: ApiException) {
            logout()
            throw if (e.code == CODE_FORBIDDEN) ApiException(e.code, "此帳號沒有管理後台權限") else e
        }
    }

    suspend fun logout() {
        runCatching { call { logout() } }
        tokens.clear()
    }
}

object PowSolver {
    suspend fun solve(nonce: String, difficulty: Int): String = withContext(Dispatchers.Default) {
        val md = MessageDigest.getInstance("SHA-256")
        val prefix = "$nonce:".toByteArray()
        var n = 0L
        while (true) {
            if (n and 0xFFF == 0L) ensureActive()
            md.update(prefix); md.update(n.toString().toByteArray())
            if (zeros(md.digest()) >= difficulty) return@withContext n.toString()
            n++
        }
        @Suppress("UNREACHABLE_CODE") ""
    }

    private fun zeros(b: ByteArray): Int {
        var c = 0
        for (x in b) {
            val v = x.toInt() and 0xFF
            if (v == 0) { c += 8; continue }
            c += Integer.numberOfLeadingZeros(v) - 24
            break
        }
        return c
    }
}
