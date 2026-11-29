package com.tengwear.browser

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID

/** 一份已保存的网页（单文件 HTML 快照）。 */
data class SavedPage(
    val id: String,
    val title: String,
    val url: String,
    val path: String,
    val time: Long,
    val size: Int
)

/**
 * 保存网页仓库：HTML 落到 filesDir/pages，索引落到 SharedPreferences。
 *
 * 打开方式：GeckoView 的内容进程读不到应用私有目录的 file://，
 * 所以用 [LocalPageServer] 在 127.0.0.1 上把目录以 HTTP 暴露出来，
 * 浏览器按普通网址加载，图片与相对链接也照常解析。
 */
object SavedPages {
    private const val PREFS = "tw_pages"
    private const val KEY = "list"

    private var prefs: SharedPreferences? = null
    private var dir: File? = null

    fun init(context: Context) {
        if (prefs != null) return
        val ctx = context.applicationContext
        prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val d = File(ctx.filesDir, "pages")
        if (!d.exists()) d.mkdirs()
        dir = d
    }

    private fun requirePrefs(): SharedPreferences =
        prefs ?: throw IllegalStateException("SavedPages.init not called")

    fun dir(): File = dir ?: throw IllegalStateException("SavedPages.init not called")

    fun list(): List<SavedPage> {
        val raw = requirePrefs().getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val p = o.optString("path")
                if (p.isBlank()) return@mapNotNull null
                SavedPage(
                    id = o.optString("id"),
                    title = o.optString("title").ifEmpty { "网页" },
                    url = o.optString("url"),
                    path = p,
                    time = o.optLong("time"),
                    size = o.optInt("size")
                )
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun persist(items: List<SavedPage>) {
        val arr = JSONArray()
        items.forEach { p ->
            arr.put(
                JSONObject().put("id", p.id).put("title", p.title).put("url", p.url)
                    .put("path", p.path).put("time", p.time).put("size", p.size)
            )
        }
        requirePrefs().edit().putString(KEY, arr.toString()).apply()
    }

    /** 落盘一份网页快照。 */
    fun save(title: String, url: String, html: String): SavedPage? {
        return try {
            val id = UUID.randomUUID().toString().replace("-", "").take(12)
            val file = File(dir(), "$id.html")
            file.writeText(html, Charsets.UTF_8)
            val page = SavedPage(
                id = id,
                title = title.take(60).ifEmpty { "网页" },
                url = url,
                path = file.absolutePath,
                time = System.currentTimeMillis(),
                size = html.length
            )
            val list = list().toMutableList()
            list.add(0, page)
            persist(list)
            page
        } catch (_: Exception) { null }
    }

    fun remove(page: SavedPage) {
        try { File(page.path).delete() } catch (_: Exception) { }
        persist(list().filterNot { it.id == page.id })
    }

    /** 供本地服务访问的 URL 路径（文件名 + .html）。 */
    fun localPathOf(page: SavedPage): String = File(page.path).name
}

/**
 * 极简本地静态页面服务：只监听 127.0.0.1，只回 filesDir/pages 下的 .html。
 * 让 GeckoView 能用普通 http 地址打开保存的网页（内容进程可访问回环地址）。
 */
object LocalPageServer {
    private var socket: ServerSocket? = null
    private var port: Int = 0
    @Volatile
    private var running = false

    /** 启动（幂等），返回端口号；失败返回 0。 */
    @Synchronized
    fun ensureStarted(root: File): Int {
        if (running && port > 0) return port
        return try {
            val ss = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
            socket = ss
            port = ss.localPort
            running = true
            Thread {
                while (running) {
                    val client = try { ss.accept() } catch (_: Exception) { null } ?: break
                    Thread { serve(client, root) }.apply { isDaemon = true }.start()
                }
            }.apply { isDaemon = true; name = "tw-page-server" }.start()
            port
        } catch (_: Exception) {
            running = false
            port = 0
            0
        }
    }

    fun urlFor(root: File, fileName: String): String? {
        val p = ensureStarted(root)
        if (p <= 0) return null
        return "http://127.0.0.1:$p/$fileName"
    }

    private fun serve(client: java.net.Socket, root: File) {
        try {
            client.soTimeout = 4000
            val input = client.getInputStream().bufferedReader()
            val requestLine = input.readLine() ?: return
            // 吃掉请求头
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
            }
            val rawPath = requestLine.split(' ').getOrNull(1) ?: "/"
            val name = rawPath.substringBefore('?').trimStart('/')
            // 只允许 [A-Za-z0-9._-]，杜绝目录穿越
            val safe = name.isNotEmpty() && name.matches(Regex("[A-Za-z0-9._-]+\\.html"))
            val file = if (safe) File(root, name) else null
            val out = client.getOutputStream()
            if (file == null || !file.exists() || !file.isFile) {
                val body = "not found".toByteArray()
                out.write(
                    ("HTTP/1.1 404 Not Found\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray()
                )
                out.write(body)
            } else {
                val body = file.readBytes()
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n" +
                        "Cache-Control: no-cache\r\n\r\n").toByteArray()
                )
                out.write(body)
            }
            out.flush()
        } catch (_: Exception) {
        } finally {
            try { client.close() } catch (_: Exception) { }
        }
    }
}
