package com.lifeadmin.app.data.model

import com.lifeadmin.app.i18n.tr

import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName

/** 後端統一回應格式 {"code":0,"message":"ok","data":{...}} */
data class ApiResponse<T>(val code: Int, val message: String, val data: T?)

// ---------- 登入 / 註冊 ----------

data class PowChallengeReq(val purpose: String, val account: String)

data class PowChallenge(
    @SerializedName("challenge_id") val challengeId: String,
    val nonce: String,
    val difficulty: Int,
    @SerializedName("expires_in") val expiresIn: Int
)

data class CredentialsReq(
    val account: String,
    val password: String,
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("pow_id") val powId: String,
    @SerializedName("pow_solution") val powSolution: String,
    val email: String? = null,
    val phone: String? = null,
    val nickname: String? = null,
    @SerializedName("terms_version") val termsVersion: Int? = null
)

data class UserInfo(val id: Long, val account: String, val nickname: String? = null)

data class TokenPair(
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("access_expires_in") val accessExpiresIn: Int,
    @SerializedName("refresh_token") val refreshToken: String,
    @SerializedName("refresh_expires_in") val refreshExpiresIn: Int,
    val user: UserInfo
)

data class RefreshReq(
    @SerializedName("refresh_token") val refreshToken: String,
    @SerializedName("device_id") val deviceId: String
)

data class Me(
    val id: Long,
    val account: String,
    val email: String,
    val phone: String,
    val nickname: String,
    @SerializedName("created_at") val createdAt: String?,
    val profile: Profile? = null,
    val vip: Boolean = false,
    @SerializedName("vip_until") val vipUntil: String? = null,
    @SerializedName("vip_pending") val vipPending: Boolean = false,
    @SerializedName("terms_version") val termsVersion: Int = 0,
    @SerializedName("terms_current") val termsCurrent: Int = 0
) {
    /** VIP 到期日（yyyy-MM-dd）；2099 年以後視為永久 → null */
    val vipUntilDate: String? get() = vipUntil?.take(10)?.takeIf { it < "2099" }
}

data class MyReport(
    val id: Long, val kind: String,
    @SerializedName("target_type") val targetType: String,
    val target: String, val reason: String, val detail: String, val status: String, val reply: String,
    @SerializedName("created_at") val createdAt: String?,
    @SerializedName("handled_at") val handledAt: String?
)

data class StatsReq(val items: Int)

data class VipRequestReq(val note: String)
data class TermsReq(val version: Int)
data class DeleteMeReq(val password: String)

/** 檢舉 / 申訴：kind = report / appeal；targetType = user / message / share / group / other；
 *  reason = copyright / privacy / harass / fraud / other */
data class ReportReq(
    val kind: String,
    @SerializedName("target_type") val targetType: String,
    val target: String,
    val reason: String,
    val detail: String
)

/** 個人資料（只有本人看得到）；avatarAt = 頭像更新時間（0 = 沒有頭像） */
data class Profile(
    val birthday: String? = "",
    val gender: String? = "",
    @SerializedName("height_cm") val heightCm: Double? = null,
    @SerializedName("weight_kg") val weightKg: Double? = null,
    val education: String? = "",
    val occupation: String? = "",
    @SerializedName("blood_type") val bloodType: String? = "",
    val bio: String? = "",
    @SerializedName("avatar_at") val avatarAt: Long = 0
)

data class AvatarReq(val photo: String)

data class AvatarResp(@SerializedName("avatar_at") val avatarAt: Long)

/** AI 模擬穿搭：slot = HAT/OUTER/TOP/BOTTOM/SHOES；photo 為 Base64 JPEG，可省略 */
data class TryOnItem(val slot: String, val desc: String, val photo: String? = null)
data class TryOnReq(val items: List<TryOnItem>)
data class TryOnResp(val image: String, val mime: String, val remaining: Int)
data class TryOnQuota(val enabled: Boolean, val vip: Boolean = false, val limit: Int, val remaining: Int)

data class UpdateMeReq(val email: String? = null, val phone: String? = null, val nickname: String? = null)

data class ChangePasswordReq(
    @SerializedName("old_password") val oldPassword: String,
    @SerializedName("new_password") val newPassword: String
)

// ---------- 指紋 ----------

data class BioLoginChallengeReq(
    @SerializedName("credential_id") val credentialId: String,
    @SerializedName("device_id") val deviceId: String
)

data class CredentialChallengeReq(@SerializedName("device_id") val deviceId: String)

data class BioChallenge(
    @SerializedName("challenge_id") val challengeId: String,
    val nonce: String,
    val purpose: String
)

data class BioLoginReq(
    @SerializedName("credential_id") val credentialId: String,
    @SerializedName("challenge_id") val challengeId: String,
    val signature: String,
    @SerializedName("device_id") val deviceId: String
)

data class CreateCredentialReq(
    val name: String,
    @SerializedName("public_key") val publicKey: String,
    @SerializedName("challenge_id") val challengeId: String,
    val signature: String,
    @SerializedName("device_id") val deviceId: String
)

data class Credential(
    @SerializedName("credential_id") val credentialId: String,
    val name: String,
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("created_at") val createdAt: String?,
    @SerializedName("last_used_at") val lastUsedAt: String?
)

data class CredentialList(val max: Int, val items: List<Credential>)

/** 本機指紋憑證（私鑰在 Android Keystore，這裡只有別名） */
data class LocalCredential(val credentialId: String, val keyAlias: String, val account: String, val name: String)

// ---------- 好友 ----------

data class UserBrief(val id: Long, val account: String, val nickname: String) {
    val display: String get() = nickname.ifBlank { account }
}

data class Friend(val id: Long, val account: String, val nickname: String, val since: String?) {
    val brief get() = UserBrief(id, account, nickname)
}

data class Items<T>(val items: List<T>)

data class Invite(val code: String, @SerializedName("qr_content") val qrContent: String, @SerializedName("expires_in") val expiresIn: Int)

data class AcceptInviteReq(val code: String)

data class AcceptInviteResp(val friend: UserBrief, val already: Boolean)

data class SearchUserResp(val user: UserBrief, @SerializedName("is_friend") val isFriend: Boolean, @SerializedName("is_self") val isSelf: Boolean)

data class FriendRequest(val id: Long, val user: UserBrief, val direction: String, @SerializedName("created_at") val createdAt: String)

data class SendFriendRequestReq(@SerializedName("user_id") val userId: Long)

data class StatusResp(val status: String)

// ---------- 群組 ----------

object GroupKind {
    val all = listOf("family" to tr("家庭"), "relatives" to tr("親友"), "friends" to tr("朋友"), "other" to tr("其他"))
    fun label(k: String) = all.firstOrNull { it.first == k }?.second ?: tr("其他")
}

data class Group(
    val id: Long,
    val name: String,
    val kind: String,
    @SerializedName("owner_id") val ownerId: Long,
    @SerializedName("is_owner") val isOwner: Boolean,
    @SerializedName("member_count") val memberCount: Int,
    val members: List<UserBrief>? = null
)

data class CreateGroupReq(val name: String, val kind: String, @SerializedName("member_ids") val memberIds: List<Long>)

data class UpdateGroupReq(val name: String? = null, val kind: String? = null)

data class AddMembersReq(@SerializedName("user_ids") val userIds: List<Long>)

// ---------- 共享物品 ----------

data class UpsertShareReq(
    val name: String,
    val category: String,
    @SerializedName("sub_category") val subCategory: String,
    val payload: Map<String, Any?>,
    @SerializedName("group_ids") val groupIds: List<Long>,
    val photo: String? = null,
    @SerializedName("remove_photo") val removePhoto: Boolean = false
)

data class UpsertShareResp(val id: Long, val uuid: String, @SerializedName("group_ids") val groupIds: List<Long>)

data class SharedItem(
    val id: Long,
    val uuid: String,
    val owner: UserBrief,
    @SerializedName("is_mine") val isMine: Boolean,
    val name: String,
    val category: String,
    @SerializedName("sub_category") val subCategory: String,
    val payload: JsonObject?,
    @SerializedName("has_photo") val hasPhoto: Boolean,
    @SerializedName("group_ids") val groupIds: List<Long>,
    @SerializedName("updated_at") val updatedAt: String
) {
    fun str(key: String): String? = payload?.get(key)?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
}

// ---------- 共享物品增減紀錄 ----------

data class ShareLogReq(
    val action: String,                                   // use / restock
    val amount: Double,
    @SerializedName("expiry_date") val expiryDate: String? = null,
    val note: String = ""
)

data class ShareLogResp(val id: Long, @SerializedName("item_id") val itemId: Long, val payload: JsonObject?)

data class ShareLog(
    val id: Long,
    @SerializedName("item_id") val itemId: Long,
    @SerializedName("item_uuid") val itemUuid: String? = null,
    @SerializedName("item_name") val itemName: String? = null,
    val user: UserBrief,
    val action: String,
    val amount: Double,
    @SerializedName("expiry_date") val expiryDate: String?,
    val note: String,
    val applied: Boolean,
    @SerializedName("created_at") val createdAt: String
) {
    val actionLabel: String get() = if (action == "use") tr("使用") else tr("補充")
}

data class AckReq(val ids: List<Long>)

// ---------- 群組共用行事曆 ----------

data class GroupEvent(
    val id: Long,
    @SerializedName("group_id") val groupId: Long,
    @SerializedName("group_name") val groupName: String,
    val creator: UserBrief,
    val title: String,
    val kind: String,
    @SerializedName("start_at") val startAt: Long,
    @SerializedName("end_at") val endAt: Long?,
    @SerializedName("all_day") val allDay: Boolean,
    @SerializedName("remind_min") val remindMin: Int,
    val location: String,
    val note: String,
    val done: Boolean,
    @SerializedName("can_edit") val canEdit: Boolean,
    @SerializedName("updated_at") val updatedAt: String
)

/** 新增 / 修改群組行程；null 的欄位不送（修改時代表不變） */
data class GroupEventReq(
    @SerializedName("group_id") val groupId: Long? = null,
    val title: String? = null,
    val kind: String? = null,
    @SerializedName("start_at") val startAt: Long? = null,
    @SerializedName("end_at") val endAt: Long? = null,
    @SerializedName("all_day") val allDay: Boolean? = null,
    @SerializedName("remind_min") val remindMin: Int? = null,
    val location: String? = null,
    val note: String? = null,
    val done: Boolean? = null,
    @SerializedName("clear_end") val clearEnd: Boolean? = null
)

// ---------- 訊息 ----------

data class Message(
    val id: Long,
    val conv: String,
    val sender: UserBrief,
    val content: String,
    @SerializedName("created_at") val createdAt: String
)

data class Conversation(
    val conv: String,
    val kind: String,
    val title: String,
    @SerializedName("group_id") val groupId: Long?,
    val peer: UserBrief?,
    val last: Message?,
    val unread: Int
)

data class UnreadResp(val total: Int, val items: List<Conversation>)

data class SendMessageReq(val conv: String?, @SerializedName("peer_id") val peerId: Long?, val content: String)

data class MarkReadReq(val conv: String, @SerializedName("last_id") val lastId: Long)
