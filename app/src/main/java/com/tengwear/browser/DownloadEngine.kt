package com.tengwear.browser

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID

/** 下载状态。 */
enum class DownloadStatus { IDLE, DOWNLOADING, PAUSED, COMPLETED, FAILED }

/** 一个下载分片（对应一个 HTTP Range 连接）。 */
data class DownloadBlock(
    val index: Int,
    val start: Long,
    val end: Long,
    var downloaded: Long = 0
) {
    val length: Long get() = end - start + 1
}

/** 一个下载任务，进度由 Compose 直接观察。 */
data class DownloadInfo(
    val id: String,
    val url: String,
    val fileName: String,
    val path: String,
    var totalSize: Long = -1L,
    var downloaded: Long = 0L,
    var status: DownloadStatus = DownloadStatus.IDLE,
    var error: String? = null,
    var blocks: List<DownloadBlock> = emptyList(),
    var etag: String? = null
) {
    val progress: Float get() = if (totalSize > 0) downloaded.toFloat() / totalSize else 0f
}

/**
 * 多线程断点续传下载引擎（移植 OkDownload / FileDownloader 的核心算法）：
 * - HEAD 探测 Content-Length + Accept-Ranges，按文件大小动态分块（最多 4 线程）
 * - 每块独立 HTTP Range 请求，各自写同一文件的指定 offset
 * - 每块进度 + ETag 持久化到 SharedPreferences，进程重启后可继续
 * - 暂停/继续/取消/失败重试；服务器不支持 Range 时自动回退单线程
 *
 * 零第三方依赖，适配 Wear OS v7a。
 */
object DownloadEngine {
    private const val PREFS = "tw_downloads"
    private const val MAX_THREADS = 4
    private const val BUFFER = 16 * 1024
    private const val CONNECT_TIMEOUT = 15_000
    private const val READ_TIMEOUT = 20_000

    private var appContext: Context? = null
    private lateinit var prefs: SharedPreferences
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()
    private val infos = LinkedHashMap<String, DownloadInfo>()

    @Volatile
    private var _snapshot: List<DownloadInfo> = emptyList()
    private val listeners = ArrayList<() -> Unit>()

    /** 供 Compose 观察：任何进度变化都会回调。 */
    fun snapshot(): List<DownloadInfo> = _snapshot

    fun addListener(listener: () -> Unit) { listeners.add(listener) }
    fun removeListener(listener: () -> Unit) { listeners.remove(listener) }

    private fun emit() {
        _snapshot = infos.values.map {
            it.copy(blocks = it.blocks.map { b -> b.copy() })
        }
        listeners.toList().forEach { it() }
    }

    /** 必须在 Application/Activity onCreate 调用一次。 */
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        prefs = appContext!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        loadAll()
    }

    private fun downloadDir(): File {
        val dir = File(appContext!!.filesDir, "downloads")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    // ---------- 持久化 ----------

    private fun loadAll() {
        infos.clear()
        for (key in prefs.all.keys) {
            try {
                val json = JSONObject(prefs.getString(key, null) ?: continue)
                val url = json.getString("url")
                val fileName = json.getString("fileName")
                val path = json.getString("path")
                val total = json.getLong("total")
                val etag = json.optString("etag").takeIf { it.isNotEmpty() }
                val arr = json.getJSONArray("blocks")
                val blocks = (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    DownloadBlock(o.getInt("i"), o.getLong("s"), o.getLong("e"), o.getLong("d"))
                }
                val done = blocks.sumOf { it.downloaded } >= total && total > 0
                infos[key] = DownloadInfo(
                    id = key, url = url, fileName = fileName, path = path,
                    totalSize = total, downloaded = blocks.sumOf { it.downloaded },
                    status = if (done) DownloadStatus.COMPLETED else DownloadStatus.PAUSED,
                    blocks = blocks, etag = etag
                )
            } catch (_: Exception) {
                prefs.edit().remove(key).apply()
            }
        }
        emit()
    }

    private fun save(info: DownloadInfo) {
        if (info.totalSize <= 0) return
        val arr = JSONArray()
        info.blocks.forEach { b ->
            arr.put(JSONObject().put("i", b.index).put("s", b.start)
                .put("e", b.end).put("d", b.downloaded))
        }
        val json = JSONObject()
            .put("url", info.url)
            .put("fileName", info.fileName)
            .put("path", info.path)
            .put("total", info.totalSize)
            .put("etag", info.etag ?: "")
            .put("blocks", arr)
        prefs.edit().putString(info.id, json.toString()).apply()
    }

    // ---------- 公开操作 ----------

    /** 新建并开始下载；fileName 为空时从 URL / Content-Disposition 推断。 */
    fun start(url: String, fileName: String? = null): DownloadInfo {
        init(appContext ?: throw IllegalStateException("DownloadEngine.init not called"))
        val cleanFileName = fileName?.takeIf { it.isNotBlank() } ?: guessFileName(url)
        val info = DownloadInfo(
            id = UUID.nameUUIDFromBytes((url + "|" + cleanFileName).toByteArray()).toString(),
            url = url,
            fileName = cleanFileName,
            path = File(downloadDir(), cleanFileName).absolutePath
        )
        synchronized(infos) { infos[info.id] = info }
        emit()
        launchDownload(info)
        return info
    }

    fun pause(id: String) {
        val info = synchronized(infos) { infos[id] } ?: return
        if (info.status != DownloadStatus.DOWNLOADING) return
        info.status = DownloadStatus.PAUSED
        save(info)
        emit()
        jobs[id]?.cancel()
    }

    fun resume(id: String) {
        val info = synchronized(infos) { infos[id] } ?: return
        if (info.status == DownloadStatus.DOWNLOADING || info.status == DownloadStatus.COMPLETED) return
        info.error = null
        launchDownload(info)
    }

    fun cancel(id: String) {
        jobs[id]?.cancel()
        synchronized(infos) {
            infos.remove(id)?.let { File(it.path).delete() }
        }
        prefs.edit().remove(id).apply()
        emit()
    }

    /** 按文件路径删除：清掉任务记录 + 本地文件（下载页长按删除用）。 */
    fun removeByPath(path: String) {
        val id = synchronized(infos) {
            infos.entries.firstOrNull { it.value.path == path }?.key
        }
        if (id != null) {
            jobs[id]?.cancel()
            synchronized(infos) { infos.remove(id) }
            prefs.edit().remove(id).apply()
            emit()
        }
        runCatching { File(path).delete() }
    }

    fun retry(id: String) {
        val info = synchronized(infos) { infos[id] } ?: return
        info.blocks = emptyList()
        info.downloaded = 0
        info.totalSize = -1
        info.etag = null
        File(info.path).delete()
        prefs.edit().remove(id).apply()
        launchDownload(info)
    }

    // ---------- 核心下载逻辑 ----------

    private fun launchDownload(info: DownloadInfo) {
        jobs[info.id]?.cancel()
        info.status = DownloadStatus.DOWNLOADING
        info.error = null
        emit()
        jobs[info.id] = scope.launch {
            try {
                prepare(info)
                val file = File(info.path)
                if (!file.exists()) file.createNewFile()
                // 各分片并发下载，每块独立 RandomAccessFile 写指定 offset
                val blockJobs = info.blocks.map { block ->
                    launch { downloadBlock(info, block) }
                }
                blockJobs.forEach { it.join() }
                if (!isActive) return@launch
                synchronized(infos) { info.downloaded = info.blocks.sumOf { it.downloaded } }
                if (info.downloaded >= info.totalSize) {
                    info.status = DownloadStatus.COMPLETED
                    prefs.edit().remove(info.id).apply()
                } else {
                    info.status = DownloadStatus.PAUSED
                    save(info)
                }
                emit()
            } catch (e: Exception) {
                if (isActive) {
                    info.status = DownloadStatus.FAILED
                    info.error = e.message ?: e.javaClass.simpleName
                    save(info)
                    emit()
                }
            }
        }
    }

    /** HEAD 探测长度和 Range 支持，计算分块；已有断点则直接复用。 */
    private fun prepare(info: DownloadInfo) {
        if (info.blocks.isNotEmpty() && info.totalSize > 0) return
        val conn = URL(info.url).openConnection() as HttpURLConnection
        conn.requestMethod = "HEAD"
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.instanceFollowRedirects = true
        val code = conn.responseCode
        if (code !in 200..299) throw java.io.IOException("HTTP $code")
        var total = conn.getHeaderFieldLong("Content-Length", -1L)
        val acceptRanges = conn.getHeaderField("Accept-Ranges")?.contains("bytes", true) == true
        val etag = conn.getHeaderField("ETag")
        info.etag = etag
        if (total <= 0) {
            // 部分服务器 HEAD 不给长度：用 Range 0-0 试探
            val probe = URL(info.url).openConnection() as HttpURLConnection
            probe.setRequestProperty("Range", "bytes=0-0")
            probe.connectTimeout = CONNECT_TIMEOUT
            probe.readTimeout = READ_TIMEOUT
            val pc = probe.responseCode
            val range = probe.getHeaderField("Content-Range")
            total = if (pc == 206 && range != null)
                range.substringAfterLast('/').toLongOrNull() ?: -1L
            else probe.getHeaderFieldLong("Content-Length", -1L)
            probe.disconnect()
        }
        conn.disconnect()
        if (total <= 0) throw java.io.IOException("无法获取文件大小")
        info.totalSize = total
        val threads = when {
            !acceptRanges || total < 1_000_000 -> 1
            total < 5_000_000 -> 2
            total < 50_000_000 -> 3
            else -> MAX_THREADS
        }
        val size = (total + threads - 1) / threads
        info.blocks = (0 until threads).map { i ->
            DownloadBlock(i, i * size, minOf((i + 1) * size - 1, total - 1))
        }
        save(info)
    }

    private fun downloadBlock(info: DownloadInfo, block: DownloadBlock) {
        var raf: RandomAccessFile? = null
        var conn: HttpURLConnection? = null
        try {
            val from = block.start + block.downloaded
            if (from > block.end) return
            conn = URL(info.url).openConnection() as HttpURLConnection
            conn.connectTimeout = CONNECT_TIMEOUT
            conn.readTimeout = READ_TIMEOUT
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Range", "bytes=$from-${block.end}")
            info.etag?.let { conn!!.setRequestProperty("If-Range", it) }
            val code = conn.responseCode
            if (code != 206 && code != 200) throw java.io.IOException("分片 HTTP $code")
            // 服务器忽略 Range 返回 200：从头重写该块，避免数据错位
            val seek = if (code == 206) from else block.start
            if (code == 200) block.downloaded = 0
            val input = conn.inputStream
            raf = RandomAccessFile(File(info.path), "rw")
            raf.seek(seek)
            val buf = ByteArray(BUFFER)
            var lastSave = System.currentTimeMillis()
            while (!Thread.currentThread().isInterrupted) {
                val n = input.read(buf)
                if (n < 0) break
                raf.write(buf, 0, n)
                block.downloaded += n
                // 不直接累加 info.downloaded（32 位设备 Long 写入非原子），每次从分片汇总
                synchronized(infos) { info.downloaded = info.blocks.sumOf { b -> b.downloaded } }
                val now = System.currentTimeMillis()
                if (now - lastSave > 800) {
                    save(info)
                    emit()
                    lastSave = now
                }
            }
            input.close()
        } catch (e: Exception) {
            if (!Thread.currentThread().isInterrupted()) {
                info.error = e.message ?: e.javaClass.simpleName
                info.status = DownloadStatus.FAILED
            }
        } finally {
            try { raf?.close() } catch (_: Exception) {}
            try { conn?.disconnect() } catch (_: Exception) {}
            save(info)
        }
    }

    /** 从 URL 路径推断文件名，解码并去掉查询串。 */
    private fun guessFileName(url: String): String {
        val raw = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val name = try {
            java.net.URLDecoder.decode(raw, "UTF-8")
        } catch (_: Exception) { raw }
        if (name.isBlank()) return "download_${System.currentTimeMillis()}"
        if (name.length > 80) return name.take(80)
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    }

    /** 已完成文件列表（供 UI 展示）。 */
    fun completedFiles(): List<File> = infos.values
        .filter { it.status == DownloadStatus.COMPLETED }
        .map { File(it.path) }
        .filter { it.exists() }
}
