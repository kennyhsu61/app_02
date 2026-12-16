package com.lifeadmin.app.data

import com.lifeadmin.app.data.model.*
import com.lifeadmin.app.local.CalendarEvent
import com.lifeadmin.app.local.EventKind
import com.lifeadmin.app.local.Item
import com.lifeadmin.app.local.ItemBatch
import com.lifeadmin.app.local.LocalRepository
import com.lifeadmin.app.local.PhotoStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

/** 擁有者手機套用了一筆成員增減（通知用） */
data class AppliedAdjustment(val itemId: Long, val itemTitle: String, val who: String, val action: String, val amount: Double, val unit: String)

class SocialRepository(
    private val api: ApiClient,
    private val device: DeviceStore,
    private val photos: PhotoStore
) {
    val baseUrl: String get() = api.baseUrl

    fun sharePhotoUrl(id: Long) = "${api.baseUrl}api/v1/shares/$id/photo"
    fun avatarUrl(userId: Long) = "${api.baseUrl}api/v1/users/$userId/avatar"

    // ---------- AI 模擬穿搭 ----------

    suspend fun tryOnQuota(): TryOnQuota = api.require { tryOnQuota() }

    /**
     * 送出選好的衣物（有照片送照片，沒照片只送文字描述），回傳生成的圖片與今天剩餘次數。
     * 不會傳送使用者本人照片；身高體重等由伺服器從個人資料讀取。
     */
    suspend fun tryOn(items: List<Pair<String, Item>>): Pair<ByteArray, Int> {
        val req = TryOnReq(items.map { (slot, item) ->
            TryOnItem(
                slot = slot,
                desc = listOf(item.sub, item.title).filter { it.isNotBlank() }.distinct().joinToString(" ").take(60),
                photo = photos.base64ForUpload(item.photo, maxKB = 350, maxSide = 768)
            )
        })
        val resp = api.require { tryOn(req) }
        return android.util.Base64.decode(resp.image, android.util.Base64.DEFAULT) to resp.remaining
    }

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
                    payload = payloadOf(item, local.batches(item.id)),
                    groupIds = groupIds,
                    photo = photo,
                    removePhoto = item.photo == null
                )
            )
        }
        local.setShared(item.id, true, groupIds, dirty = false)
    }

    /** 停止共享（伺服器上的快照與照片會刪除）；先把成員還沒套用的增減取回，避免遺失 */
    suspend fun unshare(local: LocalRepository?, item: Item) {
        if (local != null) runCatching { syncAdjustments(local) }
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
        runCatching { syncAdjustments(local) }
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

    private fun payloadOf(i: Item, batches: List<ItemBatch>): Map<String, Any?> = mapOf(
        "brand" to i.brand,
        "size" to i.size,
        "stock" to i.stockText,
        "quantity" to i.quantity,
        "remaining" to i.remaining,
        "portions" to i.portions,
        "use_count" to i.useCount,
        "unit" to i.unit,
        "use_type" to i.useType.label,
        "use_type_code" to i.useType.name,
        "batches" to batches.map { b -> mapOf("left" to b.left, "expiry_date" to b.expiryDate?.toString()) },
        "status" to i.status.label,
        "purchase_date" to i.purchaseDate?.toString(),
        "mfg_date" to i.mfgDate?.toString(),
        "expiry_date" to i.expiryDate?.toString(),
        "purchase_place" to i.purchasePlace,
        "storage" to i.storage,
        "note" to i.note,
        "eco_sole" to i.ecoSole
    )

    // ---------- 共享物品增減 ----------

    private val adjustLock = Mutex()

    /** 增減紀錄（誰在什麼時候使用 / 補充了多少） */
    suspend fun shareLogs(id: Long): List<ShareLog> = api.require { shareLogs(id.toString()) }.items

    /** 群組成員使用 / 補充共享物品，回傳更新後的快照 */
    suspend fun adjustShare(id: Long, action: String, amount: Double, expiry: LocalDate?, note: String): ShareLogResp =
        api.require { addShareLog(id.toString(), ShareLogReq(action, amount, expiry?.toString(), note.trim())) }

    /** 擁有者自己在手機上增減共享中的物品：回報一筆紀錄，讓成員看得到（離線就略過） */
    suspend fun reportOwnerLog(item: Item, action: String, amount: Double, expiry: LocalDate? = null, note: String = "") {
        if (!item.shared) return
        runCatching { api.call { addShareLog(item.uuid, ShareLogReq(action, amount, expiry?.toString(), note.trim())) } }
    }

    /**
     * 取回成員對我共享物品的增減，套用到手機上的物品，再回報伺服器已套用。
     * 已套用的紀錄 ID 先記在手機，回報失敗下次也不會重複套用。
     */
    suspend fun syncAdjustments(local: LocalRepository): List<AppliedAdjustment> = adjustLock.withLock {
        val pending = api.require { pendingShareLogs() }.items
        val applied = device.appliedShareLogs().toMutableSet()
        // 伺服器已沒有待套用的，就不必再記著
        applied.retainAll(pending.map { it.id.toString() }.toSet())
        val out = mutableListOf<AppliedAdjustment>()
        val touched = mutableSetOf<Long>()
        for (p in pending) {
            if (p.id.toString() in applied) continue
            val item = p.itemUuid?.let { local.itemByUuid(it) }
            if (item != null) {
                val who = p.user.display
                when (p.action) {
                    "use" -> local.useItem(item.id, p.amount, p.note, actor = who)
                    "restock" -> local.restock(item.id, p.amount, p.note,
                        expiry = p.expiryDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                        purchaseDate = LocalDate.now(), actor = who)
                }
                out += AppliedAdjustment(item.id, item.title, who, p.action, p.amount, item.unit)
                touched += item.id
            }
            applied += p.id.toString()
            device.setAppliedShareLogs(applied)
        }
        if (pending.isNotEmpty()) {
            runCatching { api.call { ackShareLogs(AckReq(pending.map { it.id })) } }
                .onSuccess { device.setAppliedShareLogs(emptySet()) }
        }
        // 上傳最新快照（數量、批次）
        touched.forEach { id -> local.item(id)?.takeIf { it.shared }?.let { runCatching { share(local, it, it.shareGroups, uploadPhoto = false) } } }
        out
    }

    // ---------- 群組共用行事曆 ----------

    suspend fun groupEvents(from: Long, to: Long): List<CalendarEvent> = api.require { groupEvents(from, to) }.items.map { it.toCalendar() }

    /** 新增或修改群組行程（e.groupId 必填） */
    suspend fun saveGroupEvent(e: CalendarEvent): CalendarEvent {
        val req = GroupEventReq(
            groupId = e.groupId, title = e.title, kind = e.kind.name, startAt = e.startAt, endAt = e.endAt, allDay = e.allDay,
            remindMin = e.remindMin, location = e.location, note = e.note, clearEnd = if (e.endAt == null) true else null
        )
        val r = if (e.remoteId == 0L) api.require { createGroupEvent(req) } else api.require { updateGroupEvent(e.remoteId, req.copy(groupId = null)) }
        return r.toCalendar()
    }

    suspend fun setGroupEventDone(remoteId: Long, done: Boolean): CalendarEvent =
        api.require { updateGroupEvent(remoteId, GroupEventReq(done = done)) }.toCalendar()

    suspend fun deleteGroupEvent(remoteId: Long) { api.call { deleteGroupEvent(remoteId) } }

    private fun GroupEvent.toCalendar() = CalendarEvent(
        id = -id, title = title, kind = EventKind.of(kind), startAt = startAt, endAt = endAt, allDay = allDay,
        remindMin = remindMin, location = location, note = note, done = done, createdAt = 0L,
        groupId = groupId, groupName = groupName, remoteId = id, creator = creator.display, canEdit = canEdit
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
