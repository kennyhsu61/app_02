package com.lifeadmin.app.data

import com.lifeadmin.app.data.model.*
import retrofit2.Response
import retrofit2.http.*

interface ApiService {
    // ---------- 登入 ----------
    @POST("api/v1/auth/pow-challenge")
    suspend fun powChallenge(@Body req: PowChallengeReq): Response<ApiResponse<PowChallenge>>

    @POST("api/v1/auth/register")
    suspend fun register(@Body req: CredentialsReq): Response<ApiResponse<TokenPair>>

    @POST("api/v1/auth/login")
    suspend fun login(@Body req: CredentialsReq): Response<ApiResponse<TokenPair>>

    @POST("api/v1/auth/biometric/challenge")
    suspend fun bioLoginChallenge(@Body req: BioLoginChallengeReq): Response<ApiResponse<BioChallenge>>

    @POST("api/v1/auth/biometric/login")
    suspend fun bioLogin(@Body req: BioLoginReq): Response<ApiResponse<TokenPair>>

    @POST("api/v1/auth/logout")
    suspend fun logout(): Response<ApiResponse<Any>>

    // ---------- 會員 ----------
    @GET("api/v1/me")
    suspend fun me(): Response<ApiResponse<Me>>

    @PATCH("api/v1/me")
    suspend fun updateMe(@Body req: UpdateMeReq): Response<ApiResponse<Me>>

    @PUT("api/v1/me/profile")
    suspend fun updateProfile(@Body req: Profile): Response<ApiResponse<Profile>>

    @PUT("api/v1/me/avatar")
    suspend fun setAvatar(@Body req: AvatarReq): Response<ApiResponse<AvatarResp>>

    @DELETE("api/v1/me/avatar")
    suspend fun deleteAvatar(): Response<ApiResponse<Any>>

    @HTTP(method = "DELETE", path = "api/v1/me", hasBody = true)
    suspend fun deleteMe(@Body req: DeleteMeReq): Response<ApiResponse<Any>>

    @POST("api/v1/me/vip-request")
    suspend fun vipRequest(@Body req: VipRequestReq): Response<ApiResponse<Any>>

    @POST("api/v1/me/terms")
    suspend fun acceptTerms(@Body req: TermsReq): Response<ApiResponse<Any>>

    @POST("api/v1/reports")
    suspend fun report(@Body req: ReportReq): Response<ApiResponse<Any>>

    @GET("api/v1/reports/mine")
    suspend fun myReports(): Response<ApiResponse<Items<MyReport>>>

    @POST("api/v1/me/stats")
    suspend fun reportStats(@Body req: StatsReq): Response<ApiResponse<Any>>

    @GET("api/v1/outfit/tryon/quota")
    suspend fun tryOnQuota(): Response<ApiResponse<TryOnQuota>>

    @POST("api/v1/outfit/tryon")
    suspend fun tryOn(@Body req: TryOnReq): Response<ApiResponse<TryOnResp>>

    @POST("api/v1/me/password")
    suspend fun changePassword(@Body req: ChangePasswordReq): Response<ApiResponse<Any>>

    // ---------- 指紋 ----------
    @GET("api/v1/biometric/credentials")
    suspend fun credentials(): Response<ApiResponse<CredentialList>>

    @POST("api/v1/biometric/credentials/challenge")
    suspend fun credentialChallenge(@Body req: CredentialChallengeReq): Response<ApiResponse<BioChallenge>>

    @POST("api/v1/biometric/credentials")
    suspend fun createCredential(@Body req: CreateCredentialReq): Response<ApiResponse<Credential>>

    @DELETE("api/v1/biometric/credentials/{id}")
    suspend fun deleteCredential(@Path("id") id: String): Response<ApiResponse<Any>>

    // ---------- 好友 ----------
    @GET("api/v1/friends")
    suspend fun friends(): Response<ApiResponse<Items<Friend>>>

    @DELETE("api/v1/friends/{id}")
    suspend fun deleteFriend(@Path("id") id: Long): Response<ApiResponse<Any>>

    @POST("api/v1/friends/invite")
    suspend fun createInvite(@Body body: Map<String, String> = emptyMap()): Response<ApiResponse<Invite>>

    @POST("api/v1/friends/invite/accept")
    suspend fun acceptInvite(@Body req: AcceptInviteReq): Response<ApiResponse<AcceptInviteResp>>

    @GET("api/v1/users/search")
    suspend fun searchUser(@Query("account") account: String): Response<ApiResponse<SearchUserResp>>

    @GET("api/v1/friend-requests")
    suspend fun friendRequests(): Response<ApiResponse<Items<FriendRequest>>>

    @POST("api/v1/friend-requests")
    suspend fun sendFriendRequest(@Body req: SendFriendRequestReq): Response<ApiResponse<StatusResp>>

    /** action = accept / reject / cancel */
    @POST("api/v1/friend-requests/{id}/{action}")
    suspend fun respondFriendRequest(@Path("id") id: Long, @Path("action") action: String): Response<ApiResponse<Any>>

    // ---------- 群組 ----------
    @GET("api/v1/groups")
    suspend fun groups(): Response<ApiResponse<Items<Group>>>

    @POST("api/v1/groups")
    suspend fun createGroup(@Body req: CreateGroupReq): Response<ApiResponse<Group>>

    @GET("api/v1/groups/{id}")
    suspend fun group(@Path("id") id: Long): Response<ApiResponse<Group>>

    @PATCH("api/v1/groups/{id}")
    suspend fun updateGroup(@Path("id") id: Long, @Body req: UpdateGroupReq): Response<ApiResponse<Group>>

    @DELETE("api/v1/groups/{id}")
    suspend fun deleteGroup(@Path("id") id: Long): Response<ApiResponse<Any>>

    @POST("api/v1/groups/{id}/members")
    suspend fun addMembers(@Path("id") id: Long, @Body req: AddMembersReq): Response<ApiResponse<Group>>

    @DELETE("api/v1/groups/{id}/members/{uid}")
    suspend fun removeMember(@Path("id") id: Long, @Path("uid") uid: Long): Response<ApiResponse<Group>>

    // ---------- 共享物品 ----------
    @GET("api/v1/shares")
    suspend fun shares(@Query("group_id") groupId: Long?): Response<ApiResponse<Items<SharedItem>>>

    @GET("api/v1/shares/mine")
    suspend fun myShares(): Response<ApiResponse<Items<SharedItem>>>

    @PUT("api/v1/shares/{uuid}")
    suspend fun upsertShare(@Path("uuid") uuid: String, @Body req: UpsertShareReq): Response<ApiResponse<UpsertShareResp>>

    @DELETE("api/v1/shares/{uuid}")
    suspend fun deleteShare(@Path("uuid") uuid: String): Response<ApiResponse<Any>>

    /** ref = 共享物品 ID（成員）或手機端 UUID（擁有者） */
    @GET("api/v1/shares/{ref}/logs")
    suspend fun shareLogs(@Path("ref") ref: String): Response<ApiResponse<Items<ShareLog>>>

    @POST("api/v1/shares/{ref}/logs")
    suspend fun addShareLog(@Path("ref") ref: String, @Body req: ShareLogReq): Response<ApiResponse<ShareLogResp>>

    @GET("api/v1/shares/pending")
    suspend fun pendingShareLogs(): Response<ApiResponse<Items<ShareLog>>>

    @POST("api/v1/shares/pending/ack")
    suspend fun ackShareLogs(@Body req: AckReq): Response<ApiResponse<Any>>

    // ---------- 群組共用行事曆 ----------
    @GET("api/v1/group-events")
    suspend fun groupEvents(@Query("from") from: Long, @Query("to") to: Long): Response<ApiResponse<Items<GroupEvent>>>

    @POST("api/v1/group-events")
    suspend fun createGroupEvent(@Body req: GroupEventReq): Response<ApiResponse<GroupEvent>>

    @PATCH("api/v1/group-events/{id}")
    suspend fun updateGroupEvent(@Path("id") id: Long, @Body req: GroupEventReq): Response<ApiResponse<GroupEvent>>

    @DELETE("api/v1/group-events/{id}")
    suspend fun deleteGroupEvent(@Path("id") id: Long): Response<ApiResponse<Any>>

    // ---------- 訊息 ----------
    @GET("api/v1/conversations")
    suspend fun conversations(): Response<ApiResponse<Items<Conversation>>>

    @GET("api/v1/unread")
    suspend fun unread(): Response<ApiResponse<UnreadResp>>

    @GET("api/v1/messages")
    suspend fun messages(
        @Query("conv") conv: String,
        @Query("after") after: Long?,
        @Query("before") before: Long?,
        @Query("limit") limit: Int = 50
    ): Response<ApiResponse<Items<Message>>>

    @POST("api/v1/messages")
    suspend fun sendMessage(@Body req: SendMessageReq): Response<ApiResponse<Message>>

    @POST("api/v1/conversations/read")
    suspend fun markRead(@Body req: MarkReadReq): Response<ApiResponse<Any>>
}
