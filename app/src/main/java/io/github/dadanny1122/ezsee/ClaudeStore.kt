package io.github.dadanny1122.ezsee

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 釘在小工具上的 Claude 對話或專案連結（用官方 Claude App 開）。 */
data class ClaudePin(
    val title: String,
    val url: String,
    /** 放在「已釘選」區（像 claude.ai 側欄的已釘選）。 */
    val pinned: Boolean = false,
    /** 上次從小工具打開的時間，「最近項目」依這個排序。 */
    val lastOpened: Long = 0L,
)

/**
 * 對話連結清單（標題＋網址）只存在這支手機的 App 私有空間裡，不需要任何 API 金鑰。
 */
object ClaudeStore {
    private const val PREFS = "claude_prefs"
    private const val KEY_EXPERIMENTAL_SYNC = "experimental_sync"

    /** 實驗功能：App 內登入網站／讀 Gemini App 畫面來同步清單。預設關閉。 */
    fun experimentalSync(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_EXPERIMENTAL_SYNC, false)

    fun setExperimentalSync(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_EXPERIMENTAL_SYNC, on).apply()

    private const val KEY_PINS = "pins"


    fun pins(context: Context): List<ClaudePin> {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val list = readPins(sp.getString(KEY_PINS, null))
        return list
    }

    private fun readPins(raw: String?): List<ClaudePin> {
        if (raw == null) return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ClaudePin(
                    o.getString("title"), o.getString("url"),
                    o.optBoolean("pinned", false), o.optLong("lastOpened", 0L)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setPins(context: Context, pins: List<ClaudePin>) {
        val arr = JSONArray()
        pins.forEach {
            arr.put(JSONObject().put("title", it.title).put("url", it.url)
                .put("pinned", it.pinned).put("lastOpened", it.lastOpened))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PINS, arr.toString())
            .apply()
    }

    /** 新增或更新一個連結（同網址就更新名稱），新加的排在最前面。 */
    fun upsertPin(context: Context, title: String, url: String, pinned: Boolean = false) {
        val list = pins(context).toMutableList()
        val i = list.indexOfFirst { it.url == url }
        if (i >= 0) list[i] = list[i].copy(title = title)
        else list.add(0, ClaudePin(title, url, pinned, System.currentTimeMillis()))
        setPins(context, list)
    }

    /** 記錄剛打開過，讓它排到「最近項目」最上面。 */
    fun touchPin(context: Context, url: String) {
        setPins(context, pins(context).map {
            if (it.url == url) it.copy(lastOpened = System.currentTimeMillis()) else it
        })
    }

    /**
     * 把匯入的連結併進清單：已存在的網址只補上較新的時間，不改你取的名字和釘選狀態。
     * 回傳新增了幾筆。
     */
    fun mergeImported(context: Context, imported: List<ClaudePin>): Int {
        val list = pins(context).toMutableList()
        var added = 0
        imported.forEach { p ->
            val i = list.indexOfFirst { it.url == p.url }
            if (i >= 0) {
                list[i] = list[i].copy(lastOpened = maxOf(list[i].lastOpened, p.lastOpened))
            } else {
                list.add(p); added++
            }
        }
        setPins(context, list)
        return added
    }

    /**
     * 一鍵同步：把某一種（Claude 或 Gemini）的「最近項目」換成網站上看到的清單，順序也照網站。
     * 已釘選的項目一律保留；網站上已經沒有的未釘選項目會被移除（例如你在網站上刪掉的對話）。
     * 回傳（新增數, 移除數）。
     */
    fun syncFromSite(context: Context, kind: OfficialApps.LinkKind, links: List<Pair<String, String>>): Pair<Int, Int> {
        val now = System.currentTimeMillis()
        val all = pins(context)
        val mine = all.filter { OfficialApps.linkKind(it.url) == kind }
        val others = all.filter { OfficialApps.linkKind(it.url) != kind }
        val pinned = mine.filter { it.pinned }
        val pinnedUrls = pinned.map { it.url }.toSet()
        val siteUrls = links.map { it.first }.toSet()
        val recents = links.distinctBy { it.first }.filterNot { it.first in pinnedUrls }.mapIndexed { i, (url, title) ->
            val old = mine.firstOrNull { it.url == url }
            ClaudePin(title.ifBlank { old?.title ?: "未命名對話" }, url, false, now - i)
        }
        val added = recents.count { r -> mine.none { it.url == r.url } }
        val removed = mine.count { !it.pinned && it.url !in siteUrls }
        setPins(context, pinned + recents + others)
        return added to removed
    }

    private const val KEY_TAB = "tab"
    fun tab(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TAB, "gemini") ?: "gemini"
    fun setTab(context: Context, tab: String) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TAB, tab).apply()
}
