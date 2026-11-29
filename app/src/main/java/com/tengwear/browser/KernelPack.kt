package com.tengwear.browser

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.util.zip.ZipFile

/**
 * 内核包管理：Gecko 的原生库（134MB 的 .so）不再打进浏览器主包，
 * 而是作为一个独立的「内核包」文件，由用户在设置里导入。
 *
 * ## 为什么内核必须是 split APK，而不能是随便一个 bin/zip 文件
 *
 * 1. Android 10 起 SELinux 禁止应用执行自己数据目录里的文件（W^X），
 *    把 .so 解压到 filesDir 再 System.load 会被内核直接拒绝；
 * 2. linker namespace 只允许加载「本应用 APK 自带、或随 split 一起安装」的原生库，
 *    别的 App 的 nativeLibraryDir 不在允许路径里。
 *
 * 所以唯一可行的形态是：**与本应用同包名、同签名的 split APK**。
 * 导入时用 [PackageInstaller] 以 MODE_INHERIT_EXISTING 把 split 装到本应用上，
 * 系统会把它里面的 .so 解到应用自己的 nativeLibraryDir，之后
 * GeckoView 的 findLibrary("xul") 才能正常命中。全程不需要任何反射黑科技。
 *
 * 副作用（有意为之）：主包与内核包可以分开升级——只改 UI 时重新安装主包即可，
 * 134MB 的内核不会重复传输。
 */
internal object KernelPack {

    /** split 名称，必须和手工打包内核时写入清单的一致。 */
    const val SPLIT_NAME = "kernel"

    private const val TAG = "KernelPack"
    private const val ACTION_RESULT = "com.tengwear.browser.action.KERNEL_INSTALL_RESULT"

    /** 导入过程的回调事件。 */
    sealed interface Event {
        /** 正在安装（系统在后台解包）。 */
        data object Working : Event
        /** 系统需要用户在界面上点一下「安装」确认。 */
        data class NeedsConfirm(val intent: Intent?) : Event
        /** 安装成功，需要重启应用才能加载新内核。 */
        data object Installed : Event
        /** 失败，message 为原因。 */
        data class Failed(val message: String) : Event
    }

    private var pendingCallback: ((Event) -> Unit)? = null
    private var resultReceiver: BroadcastReceiver? = null

    /** 内核是否可用：优先看 nativeLibraryDir 里有没有 libxul.so，其次看 split 是否在列表里。 */
    fun isInstalled(context: Context): Boolean {
        val dir = context.applicationInfo.nativeLibraryDir
        if (!dir.isNullOrEmpty() && File(dir, "libxul.so").exists()) return true
        return installedSplitNames(context).contains(SPLIT_NAME)
    }

    /** 已安装的 split 列表（ApplicationInfo 直接给出，不需要额外 flag）。 */
    fun installedSplitNames(context: Context): List<String> =
        context.applicationInfo?.splitNames?.toList() ?: emptyList()

    /**
     * 内核 split 的 APK 路径，且该 split 里确实带着 assets/omni.ja。
     *
     * 主包已经剔除了 omni.ja（省 15MB），Gecko 默认会去 base.apk 里找它，
     * 所以启动时要多传一个 `-greomni <split 路径>` 把它指到内核包上。
     * 老版本内核包（只有 .so）不含 omni.ja，这里返回 null，让 Gecko 用默认路径。
     */
    fun omniSplitPath(context: Context): String? =
        omniPathIn(context.applicationInfo?.splitSourceDirs)

    /**
     * 从 PackageManager 重新读一次 split 路径。
     *
     * 刚装完新 split 时，进程里缓存的 applicationInfo 可能还是旧的，
     * 导入回调里要用这个版本才能判断新内核到底带不带 omni.ja。
     */
    fun omniSplitPathFresh(context: Context): String? {
        val info = try {
            context.packageManager.getPackageInfo(context.packageName, 0)?.applicationInfo
        } catch (_: Throwable) {
            null
        }
        return omniPathIn(info?.splitSourceDirs)
    }

    /** 在 split 路径里找带 assets/omni.ja 的那个。 */
    private fun omniPathIn(dirs: Array<String?>?): String? {
        if (dirs == null) return null
        for (path in dirs) {
            if (path.isNullOrEmpty()) continue
            val f = File(path)
            if (!f.isFile) continue
            try {
                ZipFile(f).use { zip ->
                    if (zip.getEntry("assets/omni.ja") != null) return path
                }
            } catch (_: Throwable) {
                // 读不了就当没有，退回默认路径
            }
        }
        return null
    }

    /**
     * 导入内核包。
     *
     * @param uri 用户通过文件选择器挑中的内核 APK
     * @param onEvent 回调在后台线程触发，调用方需切回主线程
     */
    fun import(context: Context, uri: Uri, onEvent: (Event) -> Unit) {
        val app = context.applicationContext
        pendingCallback = onEvent
        Thread {
            val file = try {
                copyToCache(app, uri)
            } catch (t: Throwable) {
                deliver(Event.Failed(t.message ?: "读取内核文件失败"))
                return@Thread
            }
            installFromFile(app, file, onEvent)
        }.start()
    }

    /**
     * 直接用本地文件导入。用 adb 把内核拷进
     * `Android/data/com.tengwear.browser/files/kernel.apk` 后走这条路，
     * 免得依赖手表上不一定好用的系统文件选择器。
     */
    fun importFile(context: Context, file: File, onEvent: (Event) -> Unit) {
        val app = context.applicationContext
        pendingCallback = onEvent
        Thread { installFromFile(app, file, onEvent) }.start()
    }

    /** 已放进应用目录、等待导入的内核文件（没有则返回 null）。 */
    fun stagedKernel(context: Context): File? = listOfNotNull(
        context.getExternalFilesDir(null)?.let { File(it, "kernel.apk") },
        File(context.filesDir, "kernel.apk")
    ).firstOrNull { it.isFile && it.length() > 1_000_000L }

    private fun installFromFile(app: Context, file: File, onEvent: (Event) -> Unit) {
        if (!looksLikeKernel(file)) {
            deliver(Event.Failed("所选文件不是内核包（缺少 libxul.so）"))
            return
        }
        deliver(Event.Working)
        installSplit(app, file)
    }

    private fun copyToCache(app: Context, uri: Uri): File {
        val out = File(app.cacheDir, "kernel-import.apk")
        val input = app.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("无法打开所选文件")
        input.use { ins ->
            out.outputStream().use { ins.copyTo(it) }
        }
        if (out.length() < 1_000_000L) throw IllegalStateException("文件太小，可能没选对")
        return out
    }

    /** 粗校验：是 zip，且带 lib/<abi>/libxul.so 或 classes.dex。 */
    private fun looksLikeKernel(file: File): Boolean = try {
        ZipFile(file).use { zip ->
            var hasXul = false
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val name = entries.nextElement().name
                if (name.endsWith("/libxul.so")) hasXul = true
            }
            hasXul
        }
    } catch (_: Throwable) {
        false
    }

    private fun installSplit(app: Context, apk: File) {
        try {
            ensureReceiver(app)
            val installer = app.packageManager.packageInstaller
            // MODE_INHERIT_EXISTING + setAppPackageName：这是系统给「只装一个 split」准备的模式，
            // Play 商店的按需模块也是走同一条路。
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_INHERIT_EXISTING
            )
            params.setAppPackageName(app.packageName)
            params.setSize(apk.length())

            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("kernel.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                session.commit(buildResultIntent(app).intentSender)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "install split failed", t)
            deliver(Event.Failed(t.message ?: "安装内核失败"))
        }
    }

    private fun buildResultIntent(app: Context): android.app.PendingIntent {
        val intent = Intent(ACTION_RESULT).setPackage(app.packageName)
        // API 31+ 必须显式声明可变性：系统要往这个 Intent 里塞结果。
        return android.app.PendingIntent.getBroadcast(
            app,
            0,
            intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
        )
    }

    private fun ensureReceiver(app: Context) {
        if (resultReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val status = intent.getIntExtra(
                    PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE
                )
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                when (status) {
                    PackageInstaller.STATUS_SUCCESS -> {
                        // 安装成功后内核已经落盘，进程必须重启才能加载新 .so。
                        File(app.cacheDir, "kernel-import.apk").delete()
                        deliver(Event.Installed)
                        releaseReceiver(app)
                    }
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        @Suppress("DEPRECATION")
                        val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                        deliver(Event.NeedsConfirm(confirm))
                    }
                    else -> {
                        deliver(Event.Failed(message?.takeIf { it.isNotBlank() } ?: "安装失败（$status）"))
                        releaseReceiver(app)
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            app,
            receiver,
            IntentFilter(ACTION_RESULT),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        resultReceiver = receiver
    }

    private fun releaseReceiver(app: Context) {
        resultReceiver?.let {
            try {
                app.unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        resultReceiver = null
    }

    private fun deliver(event: Event) {
        pendingCallback?.invoke(event)
    }
}
