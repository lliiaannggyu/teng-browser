package com.tengwear.browser

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 一个用户脚本。 */
data class UserScript(
    val id: String,
    val name: String,
    val code: String,
    val enabled: Boolean,
    val source: String,
    val time: Long
)

/**
 * 用户脚本仓库：存在独立 SharedPreferences 里（JSON 数组），
 * 页面加载完成后把「已启用」的脚本逐个注入到页面。
 */
object ScriptStore {
    private const val PREFS = "tw_scripts"
    private const val KEY = "list"

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    private fun requirePrefs(): SharedPreferences =
        prefs ?: throw IllegalStateException("ScriptStore.init not called")

    fun list(): List<UserScript> {
        val raw = requirePrefs().getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val code = o.optString("code")
                if (code.isBlank()) return@mapNotNull null
                UserScript(
                    id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
                    name = o.optString("name").ifEmpty { "脚本" },
                    code = code,
                    enabled = o.optBoolean("enabled", true),
                    source = o.optString("source"),
                    time = o.optLong("time")
                )
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun persist(items: List<UserScript>) {
        val arr = JSONArray()
        items.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id).put("name", s.name).put("code", s.code)
                    .put("enabled", s.enabled).put("source", s.source).put("time", s.time)
            )
        }
        requirePrefs().edit().putString(KEY, arr.toString()).apply()
    }

    /** 添加脚本；名称优先取 UserScript 的 @name 元数据。 */
    fun add(name: String, code: String, source: String): UserScript {
        val list = list().toMutableList()
        val finalName = name.trim().ifEmpty { detectName(code) ?: "脚本 ${list.size + 1}" }
        val script = UserScript(
            id = UUID.randomUUID().toString(),
            name = finalName.take(40),
            code = code,
            enabled = true,
            source = source,
            time = System.currentTimeMillis()
        )
        list.add(0, script)
        persist(list)
        return script
    }

    fun remove(id: String) {
        persist(list().filterNot { it.id == id })
    }

    fun setEnabled(id: String, enabled: Boolean) {
        persist(list().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    /** 已启用的脚本，已包装成 try/catch IIFE，可直接注入。 */
    fun enabledCode(): List<String> = list().filter { it.enabled }.map { WebTools.wrapScript(it.code) }

    /** 从 `// @name xxx` 或 `// ==UserScript==` 头里猜脚本名。 */
    fun detectName(code: String): String? {
        val meta = Regex("""@name\s+([^\r\n*]+)""").find(code)?.groupValues?.getOrNull(1)?.trim()
        if (!meta.isNullOrEmpty()) return meta
        return null
    }
}
