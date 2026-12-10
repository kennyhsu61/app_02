package com.lifeadmin.app.i18n

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import java.util.Locale
import kotlin.system.exitProcess

enum class Lang(val code: String, val label: String) {
    ZH("zh", "繁體中文"), EN("en", "English");

    companion object {
        fun of(code: String?) = entries.firstOrNull { it.code == code } ?: ZH
    }
}

/**
 * APP 語言（繁體中文 / English）。
 * 程式中的文字以中文為 key，透過 tr() 取得目前語言的文字；切換語言時重新啟動 APP 讓所有畫面一併更新。
 */
object I18n {
    private const val PREFS = "app_settings"
    private const val KEY = "lang"

    @Volatile
    var lang: Lang = Lang.ZH
        private set

    val isEn: Boolean get() = lang == Lang.EN

    val locale: Locale get() = if (isEn) Locale.ENGLISH else Locale.TRADITIONAL_CHINESE

    /** APP 啟動時呼叫（Application.onCreate 最前面） */
    fun init(context: Context) {
        lang = Lang.of(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
        Locale.setDefault(locale)
    }

    /** 讓 Activity 的系統元件（日期選擇器等）也使用 APP 選的語言 */
    fun wrap(base: Context): Context {
        val l = Lang.of(base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
        val loc = if (l == Lang.EN) Locale.ENGLISH else Locale.TRADITIONAL_CHINESE
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(loc)
        return base.createConfigurationContext(cfg)
    }

    /** 切換語言：儲存後重新啟動 APP（登入狀態保留） */
    fun switchTo(activity: Activity, l: Lang) {
        if (l == lang) return
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, l.code).commit()
        val intent = activity.packageManager.getLaunchIntentForPackage(activity.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity.finishAffinity()
        if (intent != null) activity.startActivity(intent)
        exitProcess(0)
    }
}

/**
 * 翻譯：zh 是中文原文（可含 {0}、{1} 參數位置）。
 * 英文模式查對照表；找不到時試著比對伺服器組出來的動態訊息；都沒有就顯示原文。
 */
fun tr(zh: String, vararg args: Any?): String {
    var s = if (I18n.isEn) En.map[zh] ?: matchPattern(zh) ?: zh else zh
    args.forEachIndexed { i, a -> s = s.replace("{$i}", a?.toString() ?: "") }
    return s
}

private fun matchPattern(zh: String): String? {
    for ((re, rep) in En.patterns) {
        if (re.matches(zh)) return re.replace(zh, rep)
    }
    return null
}
