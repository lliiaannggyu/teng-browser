package com.tengwear.browser

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID

/** 一个搜索引擎。template 里的 `{q}` 会被替换成 URL 编码后的关键词。 */
data class SearchEngine(
    val id: String,
    val name: String,
    val template: String,
    val builtin: Boolean = false
)

/**
 * 搜索引擎仓库：预置一批国际引擎（不含国产），支持自定义增删，
 * 当前选择与自定义列表都存在独立 SharedPreferences 里。
 * 预置引擎被删除时只记 id 到「已移除」集合，随时可以一键恢复。
 */
object SearchEngines {
    private const val PREFS = "tw_search_engines"
    private const val KEY_CUSTOM = "custom"
    private const val KEY_REMOVED = "removed"
    private const val KEY_CURRENT = "current"
    private const val FALLBACK_ID = "bing"

    /** 预置引擎：全部为国际引擎，刻意不放百度 / 搜狗 / 360 之类。 */
    val builtin: List<SearchEngine> = listOf(
        SearchEngine("bing", "Bing", "https://www.bing.com/search?q={q}", true),
        SearchEngine("google", "Google", "https://www.google.com/search?q={q}", true),
        SearchEngine("ddg", "DuckDuckGo", "https://duckduckgo.com/?q={q}", true),
        SearchEngine("brave", "Brave", "https://search.brave.com/search?q={q}", true),
        SearchEngine("startpage", "Startpage", "https://www.startpage.com/sp/search?query={q}", true),
        SearchEngine("yandex", "Yandex", "https://yandex.com/search/?text={q}", true),
        SearchEngine("ecosia", "Ecosia", "https://www.ecosia.org/search?q={q}", true),
        SearchEngine("qwant", "Qwant", "https://www.qwant.com/?q={q}", true)
    )

    private var prefs: SharedPreferences? = null
    private var custom: MutableList<SearchEngine> = mutableListOf()
    private var removed: MutableSet<String> = mutableSetOf()
    private var currentId: String = FALLBACK_ID
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        reload()
        loaded = true
    }

    private fun reload() {
        val p = prefs ?: return
        currentId = p.getString(KEY_CURRENT, FALLBACK_ID) ?: FALLBACK_ID
        removed = (p.getString(KEY_REMOVED, "") ?: "")
            .split(',')
            .filter { it.isNotBlank() }
            .toMutableSet()
        custom = runCatching {
            val arr = JSONArray(p.getString(KEY_CUSTOM, "[]") ?: "[]")
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val tpl = o.optString("template")
                if (tpl.isBlank()) return@mapNotNull null
                SearchEngine(
                    id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
                    name = o.optString("name").ifEmpty { hostOf(tpl) },
                    template = tpl,
                    builtin = false
                )
            }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    /** 当前可用的全部引擎：预置（剔除已删除的）+ 自定义。永远至少有一个。 */
    fun all(): List<SearchEngine> {
        val list = builtin.filterNot { removed.contains(it.id) } + custom
        return list.ifEmpty { listOf(builtin.first()) }
    }

    fun current(): SearchEngine {
        val list = all()
        return list.firstOrNull { it.id == currentId } ?: list.first()
    }

    fun select(id: String) {
        if (all().none { it.id == id }) return
        currentId = id
        prefs?.edit()?.putString(KEY_CURRENT, id)?.apply()
    }

    /** 添加自定义引擎；地址不合法返回 null。 */
    fun add(name: String, rawUrl: String): SearchEngine? {
        val tpl = normalizeTemplate(rawUrl) ?: return null
        val engine = SearchEngine(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { hostOf(tpl) }.take(24),
            template = tpl,
            builtin = false
        )
        custom.add(0, engine)
        persistCustom()
        return engine
    }

    /** 删除引擎：预置的记入移除集合，自定义的直接丢弃。 */
    fun remove(engine: SearchEngine) {
        if (engine.builtin) removed.add(engine.id) else custom.removeAll { it.id == engine.id }
        persistCustom()
        prefs?.edit()?.putString(KEY_REMOVED, removed.joinToString(","))?.apply()
        if (currentId == engine.id) {
            currentId = all().first().id
            prefs?.edit()?.putString(KEY_CURRENT, currentId)?.apply()
        }
    }

    /** 恢复所有预置引擎（自定义的不动）。 */
    fun restoreDefaults() {
        removed.clear()
        prefs?.edit()?.putString(KEY_REMOVED, "")?.apply()
        if (all().none { it.id == currentId }) {
            currentId = FALLBACK_ID
            prefs?.edit()?.putString(KEY_CURRENT, currentId)?.apply()
        }
    }

    /** 把关键词拼进当前引擎的搜索地址。 */
    fun searchUrl(query: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val tpl = current().template
        return when {
            tpl.contains("{q}") -> tpl.replace("{q}", encoded)
            tpl.contains("%s") -> tpl.replace("%s", encoded)
            else -> tpl + encoded
        }
    }

    /**
     * 校验并规范化用户填的搜索地址：
     * 缺协议自动补 https；缺占位符就按 `?q=` / `&q=` 补到末尾。
     */
    fun normalizeTemplate(raw: String): String? {
        var t = raw.trim()
        if (t.isEmpty()) return null
        if (!t.startsWith("http://") && !t.startsWith("https://")) {
            t = if (t.startsWith("//")) "https:$t" else "https://$t"
        }
        val authority = t.substringAfter("://").substringBefore('/').substringBefore('?')
        if (authority.isBlank() || !authority.contains('.')) return null
        return when {
            t.contains("{q}") -> t
            t.contains("%s") -> t.replace("%s", "{q}")
            t.endsWith("=") || t.endsWith("?") || t.endsWith("&") -> t + "{q}"
            t.contains('?') -> "$t&q={q}"
            else -> "$t?q={q}"
        }
    }

    private fun persistCustom() {
        val arr = JSONArray()
        custom.forEach { e ->
            arr.put(JSONObject().put("id", e.id).put("name", e.name).put("template", e.template))
        }
        prefs?.edit()?.putString(KEY_CUSTOM, arr.toString())?.apply()
    }

    private fun hostOf(url: String): String =
        url.substringAfter("://").substringBefore('/').removePrefix("www.").ifEmpty { "自定义" }
}
