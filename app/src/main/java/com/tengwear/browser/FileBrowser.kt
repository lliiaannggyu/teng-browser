package com.tengwear.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

/**
 * 内置文件管理器：Wear OS 没有系统文件管理器，下载、导入脚本、导入内核包都缺一个
 * 能浏览文件的入口，这里用普通 java.io.File 实现一个够用的版本。
 *
 * 访问范围：
 * - 应用私有目录（下载、filesDir、Android/data/<pkg>/files）无需任何权限；
 * - 整块内部存储（/sdcard）在 Android 11+ 需要「所有文件访问」权限，
 *   没有权限时列表会是空的，界面上给了一个跳转授权的按钮。
 */
internal object FileBrowser {

    /** 一个可浏览的起始位置。 */
    data class Root(val labelKey: Int, val dir: File)

    /** 目录里的一项。 */
    data class Entry(val file: File, val isDir: Boolean, val size: Long, val modified: Long) {
        val name: String get() = file.name
    }

    /** 起始位置列表（不存在的目录直接略过）。 */
    fun roots(context: Context): List<Root> = buildList {
        File(context.filesDir, "downloads").let {
            if (!it.exists()) it.mkdirs()
            add(Root(R.string.file_root_download, it))
        }
        add(Root(R.string.file_root_app, context.filesDir))
        context.getExternalFilesDir(null)?.let {
            if (!it.exists()) it.mkdirs()
            add(Root(R.string.file_root_ext, it))
        }
        val sdcard = Environment.getExternalStorageDirectory()
        if (sdcard != null && sdcard.exists()) {
            add(Root(R.string.file_root_sdcard, sdcard))
        }
    }

    /** 列目录：文件夹在前，同类按名称排序，跳过隐藏文件。 */
    fun list(dir: File): List<Entry> {
        val children = try {
            dir.listFiles()
        } catch (_: Throwable) {
            null
        } ?: return emptyList()
        return children
            .asSequence()
            .filter { !it.name.startsWith(".") }
            .map { Entry(it, it.isDirectory, if (it.isDirectory) 0L else it.length(), it.lastModified()) }
            .sortedWith(compareByDescending<Entry> { it.isDir }.thenBy { it.name.lowercase(Locale.ROOT) })
            .toList()
    }

    /** 是否已拿到「所有文件访问」权限（Android 11+）。 */
    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else true

    /** 跳系统设置授权；部分手表 ROM 没有这个页面，返回 false 表示打不开。 */
    fun requestAllFilesAccess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val tries = listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                .setData(Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        )
        for (intent in tries) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
                // 试下一个
            }
        }
        return false
    }

    /** 用其它应用打开文件；没有可用应用时跑 [onFail]。 */
    fun open(context: Context, file: File, onFail: () -> Unit) {
        val uri: Uri = try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (_: Throwable) {
            onFail()
            return
        }
        val mime = when (file.extension.lowercase(Locale.ROOT)) {
            "apk" -> "application/vnd.android.package-archive"
            "html", "htm" -> "text/html"
            "txt", "js", "json", "css" -> "text/plain"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "pdf" -> "application/pdf"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "zip" -> "application/zip"
            else -> "*/*"
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            onFail()
        }
    }

    /** 人类可读大小。 */
    fun sizeText(bytes: Long): String = when {
        bytes <= 0 -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024f)
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1048576f)
        else -> String.format(Locale.ROOT, "%.2f GB", bytes / 1073741824f)
    }

    /** 是不是可以当脚本导入的文本文件。 */
    fun isScriptFile(file: File): Boolean =
        file.extension.lowercase(Locale.ROOT) in setOf("js", "user.js", "txt")

    /** 是不是内核包（.apk）。 */
    fun isApk(file: File): Boolean = file.extension.equals("apk", ignoreCase = true)
}
