package com.lifeadmin.app.data

import com.lifeadmin.app.i18n.tr

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.fragment.app.FragmentActivity
import com.lifeadmin.app.data.model.*
import com.lifeadmin.app.security.BiometricException
import com.lifeadmin.app.security.BiometricKeys
import com.lifeadmin.app.security.PowSolver
import java.util.UUID

class AuthRepository(
    private val appContext: Context,
    private val api: ApiClient,
    val tokens: TokenStore,
    private val device: DeviceStore
) {
    private val deviceId get() = device.deviceId

    val currentAccount: String? get() = tokens.account
    val currentUserId: Long get() = tokens.userId
    val isLoggedIn: Boolean get() = tokens.isLoggedIn

    var rememberedAccount: String?
        get() = device.rememberedAccount
        set(v) { device.rememberedAccount = v?.trim()?.lowercase() }

    // ---------- 帳號密碼 ----------

    suspend fun login(account: String, password: String, onStage: (String) -> Unit = {}): UserInfo =
        credentialsFlow("login", account, onStage) { pow, sol ->
            api.require { login(CredentialsReq(account.trim().lowercase(), password, deviceId, pow, sol)) }
        }

    suspend fun register(
        account: String, password: String, email: String, phone: String, nickname: String,
        onStage: (String) -> Unit = {}
    ): UserInfo = credentialsFlow("register", account, onStage) { pow, sol ->
        api.require {
            register(
                CredentialsReq(
                    account.trim().lowercase(), password, deviceId, pow, sol,
                    email = email.trim(), phone = phone.trim(), nickname = nickname.trim(),
                    termsVersion = com.lifeadmin.app.ui.Terms.VERSION
                )
            )
        }
    }

    /** 先解 PoW（防機器人）再送出；挑戰過期時自動重試一次 */
    private suspend fun credentialsFlow(
        purpose: String,
        account: String,
        onStage: (String) -> Unit,
        send: suspend (powId: String, solution: String) -> TokenPair
    ): UserInfo {
        val acct = account.trim().lowercase()
        repeat(2) { attempt ->
            onStage(tr("安全驗證中…"))
            val ch = api.require { powChallenge(PowChallengeReq(purpose, acct)) }
            val solution = PowSolver.solve(ch.nonce, ch.difficulty)
            onStage(if (purpose == "login") tr("登入中…") else tr("建立帳號中…"))
            try {
                val pair = send(ch.challengeId, solution)
                tokens.save(pair)
                return pair.user
            } catch (e: ApiException) {
                if (e.code != ErrorCode.POW_INVALID || attempt == 1) throw e
            }
        }
        throw ApiException(50000, tr("未知錯誤"))
    }

    // ---------- 指紋（每個帳號一組） ----------

    /** 優先用輸入帳號的指紋，否則用最近一次使用的 */
    fun preferredCredential(account: String?): LocalCredential? {
        val all = device.localCredentials()
        val acct = account?.trim()?.lowercase().orEmpty()
        return all.lastOrNull { acct.isNotEmpty() && it.account == acct } ?: all.lastOrNull()
    }

    /** 目前登入帳號在此裝置的指紋 */
    fun currentCredential(): LocalCredential? = tokens.account?.let { a -> device.localCredentials().lastOrNull { it.account == a } }

    private fun removeLocal(c: LocalCredential) {
        BiometricKeys.delete(c.keyAlias)
        device.removeLocal(c.credentialId)
    }

    suspend fun biometricLogin(activity: FragmentActivity, local: LocalCredential): UserInfo {
        val ch = try {
            api.require { bioLoginChallenge(BioLoginChallengeReq(local.credentialId, deviceId)) }
        } catch (e: ApiException) {
            if (e.code == ErrorCode.CREDENTIAL_INVALID) removeLocal(local)
            throw e
        }
        val sig = try {
            BiometricKeys.signature(local.keyAlias)
        } catch (e: KeyPermanentlyInvalidatedException) {
            removeLocal(local)
            throw ApiException(ErrorCode.CREDENTIAL_INVALID, tr("手機的指紋資料已變更，基於安全請用密碼登入後重新設定指紋"))
        } catch (e: BiometricException) {
            removeLocal(local)
            throw ApiException(ErrorCode.CREDENTIAL_INVALID, tr("本機指紋金鑰已遺失，請用密碼登入後重新設定"))
        }
        val unlocked = BiometricKeys.authenticate(activity, tr("指紋登入"), local.account, sig)
        unlocked.update("login|${ch.challengeId}|${ch.nonce}|$deviceId".toByteArray())
        val pair = api.require { bioLogin(BioLoginReq(local.credentialId, ch.challengeId, BiometricKeys.b64(unlocked.sign()), deviceId)) }
        tokens.save(pair)
        device.putLocal(local)
        return pair.user
    }

    /**
     * 離線也可用的「指紋解鎖」：已登入狀態下重新開啟 APP 時使用。
     * 只在本機驗證指紋（解鎖 Keystore 私鑰），不需連線。
     * @return false 表示此裝置的指紋已失效（需改用密碼登入）
     */
    suspend fun unlockWithFingerprint(activity: FragmentActivity): Boolean {
        val local = currentCredential() ?: return false
        val sig = try {
            BiometricKeys.signature(local.keyAlias)
        } catch (e: Exception) {
            removeLocal(local)
            return false
        }
        BiometricKeys.authenticate(activity, tr("指紋解鎖"), tr("個人生活管家"), sig)
        return true
    }

    suspend fun credentials(): CredentialList = api.require { credentials() }

    /** 建立指紋登入；伺服器端每個帳號只保留一組（會取代舊的） */
    suspend fun setupFingerprint(activity: FragmentActivity): Credential {
        val account = tokens.account ?: throw ApiException(40100, tr("請先登入"))
        val ch = api.require { credentialChallenge(CredentialChallengeReq(deviceId)) }
        val alias = "bio_" + UUID.randomUUID().toString().replace("-", "")
        try {
            val pub = BiometricKeys.generate(appContext, alias)
            val sig = BiometricKeys.signature(alias)
            val unlocked = BiometricKeys.authenticate(activity, tr("設定指紋登入"), tr("請使用已登錄在手機的指紋"), sig, maxFailures = 3)
            unlocked.update("register|${ch.challengeId}|${ch.nonce}|$deviceId".toByteArray())
            val cred = api.require {
                createCredential(
                    CreateCredentialReq(
                        android.os.Build.MODEL.take(20).ifBlank { tr("我的手機") }, BiometricKeys.b64(pub.encoded),
                        ch.challengeId, BiometricKeys.b64(unlocked.sign()), deviceId
                    )
                )
            }
            currentCredential()?.let { BiometricKeys.delete(it.keyAlias) }
            device.putLocal(LocalCredential(cred.credentialId, alias, account, cred.name))
            return cred
        } catch (e: Throwable) {
            BiometricKeys.delete(alias)
            throw e
        }
    }

    suspend fun removeFingerprint() {
        val list = runCatching { credentials().items }.getOrNull()
        list?.forEach { api.call { deleteCredential(it.credentialId) } }
        currentCredential()?.let { removeLocal(it) }
    }

    // ---------- 會員資料 ----------

    suspend fun me(): Me = api.require { me() }.also { MeState.update(it) }

    suspend fun updateProfile(p: Profile): Profile = api.require { updateProfile(p) }.also { pr ->
        MeState.me.value = MeState.me.value?.copy(profile = pr)
    }

    /** 上傳頭像（Base64 JPEG），回傳新的頭像版本 */
    suspend fun setAvatar(base64: String): Long = api.require { setAvatar(AvatarReq(base64)) }.avatarAt.also { MeState.setAvatarAt(it) }

    suspend fun deleteAvatar() {
        api.call { deleteAvatar() }
        MeState.setAvatarAt(0)
    }

    suspend fun updateMe(email: String, phone: String, nickname: String): Me =
        api.require { updateMe(UpdateMeReq(email.trim(), phone.trim(), nickname.trim())) }.also { tokens.updateNickname(it.nickname); MeState.update(it) }

    suspend fun changePassword(old: String, new: String) {
        api.call { changePassword(ChangePasswordReq(old, new)) }
    }

    // ---------- VIP / 服務條款 / 檢舉 ----------

    suspend fun requestVip(note: String) {
        api.call { vipRequest(VipRequestReq(note.trim())) }
        runCatching { me() }
    }

    suspend fun acceptTerms(version: Int) {
        api.call { acceptTerms(TermsReq(version)) }
        MeState.me.value = MeState.me.value?.copy(termsVersion = version)
    }

    suspend fun report(req: ReportReq) {
        api.call { report(req) }
    }

    suspend fun myReports(): List<MyReport> = api.require { myReports() }.items

    /** 回報本機物品數（只有數量）給後台統計；數量沒變且 1 天內回報過就略過 */
    suspend fun reportItemCount(count: Int) {
        val prefs = appContext.getSharedPreferences("stats", android.content.Context.MODE_PRIVATE)
        val key = "items_${tokens.userId}"
        val last = prefs.getInt(key, -1)
        val at = prefs.getLong(key + "_at", 0)
        if (last == count && System.currentTimeMillis() - at < 24 * 3600_000L) return
        api.call { reportStats(StatsReq(count)) }
        prefs.edit().putInt(key, count).putLong(key + "_at", System.currentTimeMillis()).apply()
    }

    /** 永久刪除帳號（伺服器端）；成功後清除這支手機上的登入狀態與指紋設定 */
    suspend fun deleteAccount(password: String) {
        api.call { deleteMe(DeleteMeReq(password)) }
        currentCredential()?.let { removeLocal(it) }
        if (rememberedAccount == tokens.account) rememberedAccount = null
        tokens.clear()
        MeState.clear()
    }

    suspend fun logout() {
        runCatching { api.call { logout() } }
        tokens.clear()
        MeState.clear()
    }
}
