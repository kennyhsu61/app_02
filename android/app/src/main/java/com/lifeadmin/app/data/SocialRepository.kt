package com.lifeadmin.app.data

import com.lifeadmin.app.data.model.*
import com.lifeadmin.app.local.Item
import com.lifeadmin.app.local.LocalRepository
import com.lifeadmin.app.local.PhotoStore

class SocialRepository(
    private val api: ApiClient,
    private val device: DeviceStore,
    private val photos: PhotoStore
) {
    val baseUrl: String get() = api.baseUrl

    fun sharePhotoUrl(id: Long) = "${api.baseUrl}api/v1/shares/$id/photo"

    // ---------- 好友 ----------

    suspend fun friends(): List<Friend> = api.require { friends() }.items
    suspend fun deleteFriend(id: Long) { api.call { deleteFriend(id) } }
    suspend fun createInvite(): Invite = api.require { createInvite() }
    suspend fun acceptInvite(codeOrQr: String): AcceptInviteResp = api.require { acceptInvite(AcceptInviteReq(codeOrQr)) }
    suspend fun searchUser(account: String): SearchUserResp = api.require { searchUser(account.trim().lowercase()) }
    suspend fun friendRequests(): List<FriendRequest> = api.require { friendRequests() }.items
    suspend fun sendFriendRequest(userId: Long): String = api.require { sendFriendRequest(SendFriendRequestReq(userId)) }.status
    suspend fun respondFriendRequest(id: Long, action: String) { api.call { respondFriendRequest(id, action) } }

    // ---------- 群組 ----------

    suspend fun groups(): List<Group> = api.require { groups() }.items
    suspend fun group(id: Long): Group = api.require { group(id) }
    suspend fun createGroup(name: String, kind: String, members: List<Long>): Group =
        api.require { createGroup(CreateGroupReq(name.trim(), kind, members)) }
    suspend fun updateGroup(id: Long, name: String?, kind: String?): Group = api.require { updateGroup(id, UpdateGroupReq(name, kind)) }
    suspend fun deleteGroup(id: Long) { api.call { deleteGroup(id) } }
    suspend fun addMembers(id: Long, ids: List<Long>): Group = api.require { addMembers(id, AddMembersReq(ids)) }
    suspend fun removeMember(id: Long, uid: Long) { api.call { removeMember(id, uid) } }

    // ---------- 共享物品 ----------

    suspend fun shares(groupId: Long? = null): List<SharedItem> = api.require { shares(groupId) }.items

    /** 上傳物品快照並共享到指定群組 */
    suspend fun share(local: LocalRepository, item: Item, groupIds: List<Long>, uploadPhoto: Boolean = true) {
        val photo = if (uploadPhoto) photos.base64ForUpload(item.photo) else null
        api.require {
            upsertShare(
                item.uuid,
                UpsertShareReq(
                    name = item.title.ifBlank { item.name }.take(100),
                    category = item.main.name,
                    subCategory = item.sub,
                    payload = payloadOf(item),
                    groupIds = groupIds,
                    photo = photo,
                    removePhoto = item.photo == null
                )
            )
        }
        local.setShared(item.id, true, groupIds, dirty = false)
    }

    /** 停止共享（伺服器上的快照與照片會刪除） */
    suspend fun unshare(local: LocalRepository?, item: Item) {
        api.call { deleteShare(item.uuid) }
        local?.setShared(item.id, false, emptyList(), dirty = false)
    }

    /** 刪除本機物品時呼叫：離線就記下來，之後再送 */
    suspend fun unshareDeleted(uuid: String) {
        try {
            api.call { deleteShare(uuid) }
        } catch (e: ApiException) {
            if (e.code == ErrorCode.NETWORK) device.addPendingUnshare(uuid) else throw e
        }
    }

    /** 把離線期間的變更補送到伺服器（APP 開啟時呼叫） */
    suspend fun syncPending(local: LocalRepository) {
        device.pendingUnshare().forEach { uuid ->
            runCatching { api.call { deleteShare(uuid) } }.onSuccess { device.removePendingUnshare(uuid) }
        }
        local.dirtyShares().forEach { item ->
            runCatching { share(local, item, item.shareGroups, uploadPhoto = true) }
        }
        // 伺服器端已不存在（例如群組被解散）→ 同步本機狀態
        runCatching { api.require { myShares() }.items }.getOrNull()?.let { remote ->
            val byUuid = remote.associateBy { it.uuid.lowercase() }
            local.sharedItems().forEach { item ->
                val r = byUuid[item.uuid.lowercase()]
                if (r == null) local.setShared(item.id, false, emptyList(), false)
                else if (r.groupIds.toSet() != item.shareGroups.toSet()) local.setShared(item.id, r.groupIds.isNotEmpty(), r.groupIds, false)
            }
        }
    }

    private fun payloadOf(i: Item): Map<String, Any?> = mapOf(
        "brand" to i.brand,
        "size" to i.size,
        "stock" to i.stockText,
        "quantity" to i.quantity,
        "unit" to i.unit,
        "use_type" to i.useType.label,
        "status" to i.status.label,
        "purchase_date" to i.purchaseDate?.toString(),
        "mfg_date" to i.mfgDate?.toString(),
        "expiry_date" to i.expiryDate?.toString(),
        "purchase_place" to i.purchasePlace,
        "storage" to i.storage,
        "note" to i.note,
        "eco_sole" to i.ecoSole
    )

    // ---------- 訊息 ----------

    suspend fun conversations(): List<Conversation> = api.require { conversations() }.items
    suspend fun unread(): UnreadResp = api.require { unread() }
    suspend fun messagesAfter(conv: String, after: Long): List<Message> = api.require { messages(conv, after.takeIf { it > 0 }, null) }.items
    suspend fun messagesBefore(conv: String, before: Long): List<Message> = api.require { messages(conv, null, before) }.items
    suspend fun send(conv: String?, peerId: Long?, text: String): Message = api.require { sendMessage(SendMessageReq(conv, peerId, text)) }
    suspend fun markRead(conv: String, lastId: Long) { runCatching { api.call { markRead(MarkReadReq(conv, lastId)) } } }

    companion object {
        fun directConv(a: Long, b: Long) = if (a < b) "u:$a:$b" else "u:$b:$a"
    }
}
