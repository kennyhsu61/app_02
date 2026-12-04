package com.lifeadmin.app.ui

import androidx.compose.runtime.saveable.Saver
import com.lifeadmin.app.local.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 編輯中的物品存成 JSON 字串，讓 rememberSaveable 能在 APP 被系統暫時關閉
 * （例如開相機時記憶體不足）後還原，避免拍完照回來資料、大類別都被重設。
 */
val ItemDraftSaver: Saver<Item, String> = Saver(
    save = { it.toDraftJson() },
    restore = { runCatching { itemFromDraftJson(it) }.getOrNull() }
)

private fun Item.toDraftJson(): String = JSONObject().apply {
    put("id", id); put("uuid", uuid); put("main", main.name); put("sub", sub); put("brand", brand); put("name", name)
    put("photo", photo ?: JSONObject.NULL); put("size", size)
    put("purchaseDate", purchaseDate?.toString() ?: JSONObject.NULL)
    put("mfgDate", mfgDate?.toString() ?: JSONObject.NULL)
    put("expiryDate", expiryDate?.toString() ?: JSONObject.NULL)
    put("quantity", quantity); put("unit", unit); put("useType", useType.name)
    put("portions", portions); put("remaining", remaining); put("useCount", useCount)
    put("lastUsedAt", lastUsedAt ?: JSONObject.NULL); put("status", status.name)
    put("purchasePlace", purchasePlace); put("storage", storage); put("storagePhoto", storagePhoto ?: JSONObject.NULL)
    put("price", price ?: JSONObject.NULL); put("note", note); put("ecoSole", ecoSole); put("lowStock", lowStock ?: JSONObject.NULL)
    put("shared", shared); put("shareGroups", JSONArray(shareGroups)); put("shareDirty", shareDirty)
    put("createdAt", createdAt); put("updatedAt", updatedAt)
}.toString()

private fun itemFromDraftJson(s: String): Item {
    val o = JSONObject(s)
    fun str(k: String): String? = if (o.isNull(k)) null else o.getString(k)
    fun date(k: String): LocalDate? = str(k)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    fun dbl(k: String): Double? = if (o.isNull(k)) null else o.getDouble(k)
    fun lng(k: String): Long? = if (o.isNull(k)) null else o.getLong(k)
    val groups = o.optJSONArray("shareGroups")?.let { a -> List(a.length()) { a.getLong(it) } } ?: emptyList()
    return Item(
        id = o.getLong("id"), uuid = o.getString("uuid"), main = MainCategory.of(o.getString("main")), sub = o.getString("sub"),
        brand = o.getString("brand"), name = o.getString("name"), photo = str("photo"), size = o.getString("size"),
        purchaseDate = date("purchaseDate"), mfgDate = date("mfgDate"), expiryDate = date("expiryDate"),
        quantity = o.getDouble("quantity"), unit = o.getString("unit"), useType = UseType.of(o.getString("useType")),
        portions = o.getDouble("portions"), remaining = o.getDouble("remaining"), useCount = o.getInt("useCount"),
        lastUsedAt = lng("lastUsedAt"), status = ItemStatus.of(o.getString("status")),
        purchasePlace = o.getString("purchasePlace"), storage = o.getString("storage"), storagePhoto = str("storagePhoto"),
        price = dbl("price"), note = o.getString("note"), ecoSole = o.getBoolean("ecoSole"), lowStock = dbl("lowStock"),
        shared = o.getBoolean("shared"), shareGroups = groups, shareDirty = o.getBoolean("shareDirty"),
        createdAt = o.getLong("createdAt"), updatedAt = o.getLong("updatedAt")
    )
}
