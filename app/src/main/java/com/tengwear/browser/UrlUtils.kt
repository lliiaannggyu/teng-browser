package com.tengwear.browser

/**
 * 极轻量的地址规范化：像真实浏览器一样，输入域名直接打开，输入其它内容走搜索。
 */
internal object UrlUtils {
    private val HOST_PATTERN = Regex("^[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+(:[0-9]+)?$")

    fun normalize(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null

        val lower = text.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) return text

        val authority = text.substringBefore('/').substringBefore('?')
        return if (HOST_PATTERN.matches(authority)) {
            "https://$text"
        } else {
            // 搜索引擎由用户在设置里选择（预置国际引擎 + 自定义）
            SearchEngines.searchUrl(text)
        }
    }
}
