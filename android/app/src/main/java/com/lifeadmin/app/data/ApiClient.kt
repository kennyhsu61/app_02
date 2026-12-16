package com.lifeadmin.app.data

import com.lifeadmin.app.i18n.tr

import com.lifeadmin.app.data.model.ApiResponse
import com.lifeadmin.app.data.model.RefreshReq
import com.lifeadmin.app.data.model.TokenPair
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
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
import java.io.IOException
import java.util.concurrent.TimeUnit

/** API 錯誤：code 對應後端錯誤碼；-1 表示網路錯誤 */
class ApiException(val code: Int, override val message: String, val retryAfter: Int = 0) : Exception(message)

object ErrorCode {
    const val NETWORK = -1
    const val POW_INVALID = 40010
    const val CHALLENGE_INVALID = 40011
    const val INVITE_INVALID = 40040
    const val NOT_FRIEND = 40042
    const val ACCOUNT_LOCKED = 40301
    const val CREDENTIAL_LOCKED = 40302
    const val CREDENTIAL_INVALID = 40401
    const val RATE_LIMITED = 42900
}

class ApiClient(
    baseUrl: String,
    private val tokenStore: TokenStore,
    private val deviceId: () -> String,
    private val onSessionExpired: () -> Unit
) {
    private val gson = Gson()
    private val refreshLock = Any()
    private val json = "application/json; charset=utf-8".toMediaType()
    private val refreshUrl = baseUrl.trimEnd('/') + "/api/v1/auth/refresh"
    private val apiOrigin = baseUrl.toHttpUrl()

    private val baseHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    /** 自動加上 Access Token（登入類 API 除外）；只送給自家 API 主機，避免載入其他網址時外洩 */
    private val authInterceptor = Interceptor { chain ->
        val req = chain.request()
        val path = req.url.encodedPath
        val sameOrigin = req.url.scheme == apiOrigin.scheme && req.url.host == apiOrigin.host && req.url.port == apiOrigin.port
        val needsAuth = sameOrigin && (!path.contains("/api/v1/auth/") || path.endsWith("/auth/logout"))
        val token = tokenStore.accessToken
        if (needsAuth && token != null) {
            chain.proceed(req.newBuilder().header("Authorization", "Bearer $token").build())
        } else chain.proceed(req)
    }

    /** 收到 401 時用 Refresh Token 換新（同步、單一執行緒，避免輪換衝突） */
    private val tokenAuthenticator = object : Authenticator {
        override fun authenticate(route: Route?, response: Response): Request? {
            val sent = response.request.header("Authorization") ?: return null
            if (response.priorResponse != null) return null
            synchronized(refreshLock) {
                val current = tokenStore.accessToken
                if (current != null && sent != "Bearer $current") {
                    return response.request.newBuilder().header("Authorization", "Bearer $current").build()
                }
                val rt = tokenStore.refreshToken ?: return null
                val pair = refreshBlocking(rt)
                if (pair == null) {
                    tokenStore.clear()
                    onSessionExpired()
                    return null
                }
                tokenStore.save(pair)
                return response.request.newBuilder().header("Authorization", "Bearer ${pair.accessToken}").build()
            }
        }
    }

    private fun refreshBlocking(refreshToken: String): TokenPair? = try {
        val body = gson.toJson(RefreshReq(refreshToken, deviceId())).toRequestBody(json)
        baseHttp.newCall(Request.Builder().url(refreshUrl).post(body).build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val type = object : TypeToken<ApiResponse<TokenPair>>() {}.type
            gson.fromJson<ApiResponse<TokenPair>>(resp.body?.charStream(), type)?.data
        }
    } catch (e: IOException) {
        null
    }

    /** 已帶登入 Token 的 HTTP Client（Coil 讀取共享物品照片也用這個） */
    val authedHttp: OkHttpClient = baseHttp.newBuilder()
        // AI 模擬穿搭生成圖片需要較久
        .addInterceptor { chain ->
            if (chain.request().url.encodedPath.endsWith("/outfit/tryon"))
                chain.withReadTimeout(120, TimeUnit.SECONDS).withWriteTimeout(60, TimeUnit.SECONDS).proceed(chain.request())
            else chain.proceed(chain.request())
        }
        .addInterceptor(authInterceptor)
        .authenticator(tokenAuthenticator)
        .build()

    val baseUrl: String = baseUrl.trimEnd('/') + "/"

    val service: ApiService = Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(authedHttp)
        .addConverterFactory(GsonConverterFactory.create(gson))
        .build()
        .create(ApiService::class.java)

    /** 執行 API 並取出 data；失敗則丟出 ApiException */
    suspend fun <T> call(block: suspend ApiService.() -> retrofit2.Response<ApiResponse<T>>): T? {
        val resp = try {
            service.block()
        } catch (e: IOException) {
            throw ApiException(ErrorCode.NETWORK, tr("無法連線到伺服器，請檢查網路"))
        }
        val body = resp.body()
        if (resp.isSuccessful && body != null && body.code == 0) return body.data
        val err = body ?: resp.errorBody()?.charStream()?.let {
            runCatching {
                gson.fromJson<ApiResponse<Map<String, Any>>>(it, object : TypeToken<ApiResponse<Map<String, Any>>>() {}.type)
            }.getOrNull()
        }
        val retry = ((err?.data as? Map<*, *>)?.get("retry_after") as? Number)?.toInt() ?: 0
        throw ApiException(err?.code ?: resp.code(), err?.message ?: tr("伺服器錯誤 ({0})", resp.code()), retry)
    }

    suspend fun <T> require(block: suspend ApiService.() -> retrofit2.Response<ApiResponse<T>>): T =
        call(block) ?: throw ApiException(50000, tr("伺服器回應格式錯誤"))
}
