package com.lifeadmin.app.data

import android.content.Context
import android.content.SharedPreferences
import com.lifeadmin.app.data.model.Me
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * 目前登入者的會員資料與頭像版本（各畫面共用，修改後立即更新）。
 * 頭像版本會存起來，離線時也能顯示快取的頭像。
 */
object MeState {
    val me = MutableStateFlow<Me?>(null)
    /** 自己的頭像版本（0 = 沒有頭像）；改變時網址也會改變，避免看到舊的快取 */
    val myAvatarAt = MutableStateFlow(0L)
    /** 沒有頭像（或沒權限看）的使用者：這次執行期間不再重複下載 */
    val noAvatar: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        prefs = context.getSharedPreferences("me_state", Context.MODE_PRIVATE)
        myAvatarAt.value = prefs?.getLong("avatar_at", 0L) ?: 0L
    }

    fun update(m: Me) {
        me.value = m
        m.profile?.let { setAvatarAt(it.avatarAt) }
    }

    fun setAvatarAt(v: Long) {
        myAvatarAt.value = v
        prefs?.edit()?.putLong("avatar_at", v)?.apply()
        me.value = me.value?.let { it.copy(profile = (it.profile ?: com.lifeadmin.app.data.model.Profile()).copy(avatarAt = v)) }
    }

    fun clear() {
        me.value = null
        noAvatar.clear()
        setAvatarAt(0)
    }
}
