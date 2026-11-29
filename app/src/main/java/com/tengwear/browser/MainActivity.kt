package com.tengwear.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.wear.compose.foundation.ScrollInfoProvider
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.PagerState
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.ScrollIndicator
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebRequestError
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URI

private enum class Page { HOME, BROWSING, ERROR }

/** 文件管理器的用途：普通浏览，还是替系统文件选择器挑内核包 / 脚本。 */
private enum class FilePick { BROWSE, KERNEL, SCRIPT }

/** Wear OS 浏览器：三页滑动 + Gecko 引擎 + Wear Material 3 Expressive 原生组件。 */
class MainActivity : ComponentActivity() {

    private lateinit var geckoView: GeckoView
    private lateinit var session: GeckoSession
    private lateinit var runtime: GeckoRuntime
    private lateinit var prefs: SharedPreferences
    private lateinit var sessionSettings: GeckoSessionSettings

    /** 多标签页：每个标签一个独立 GeckoSession，切换时挂到同一个 GeckoView 上。 */
    private class BrowserTab(val session: GeckoSession) {
        var url: String = ""
        var canGoBack: Boolean = false
        var canGoForward: Boolean = false
        /** 上次离开该页面时的截图（标签页里的小圆预览）。 */
        var thumbnail: ImageBitmap? = null
    }

    private val tabs = mutableStateListOf<BrowserTab>()
    /** 当前标签下标。 */
    private val activeTab = mutableStateOf(0)
    /** 页面（标签）管理页是否打开。 */
    private val tabsOpen = mutableStateOf(false)
    /** 待确认删除的标签。 */
    private val tabToDelete = mutableStateOf<BrowserTab?>(null)
    /** 标签属性（url/缩略图）是普通字段，用版本号驱动页面管理页重组。 */
    private val tabsRevision = mutableStateOf(0)
    /** 隐身模式：开启后不再记录历史（不影响前进后退）。 */
    private val incognito = mutableStateOf(false)

    private val desktopMode = mutableStateOf(false)
    private var currentUrl: String? = null
    private var pagerState: PagerState? = null
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val page = mutableStateOf(Page.HOME)
    private val addressInput = mutableStateOf("")
    private val libraryTab = mutableStateOf(0) // 0 收藏 / 1 历史
    private val errorText = mutableStateOf("")
    private val loading = mutableStateOf(false)
    private val progress = mutableStateOf(0f)
    private val canGoBack = mutableStateOf(false)
    private val canGoForward = mutableStateOf(false)
    private val history = mutableStateListOf<String>()
    private val bookmarks = mutableStateListOf<String>()
    /** 浏览网页时手指/表冠是否正在滚动，驱动时钟自动隐藏。 */
    private val webScrolling = mutableStateOf(false)
    private var webScrollIdleJob: kotlinx.coroutines.Job? = null

    // ---- 网页滚动/缩放状态（由 JS metrics + GeckoView ScrollDelegate 驱动原生指示条）----
    /** 页面总高度（CSS px）。 */
    private val docHeight = mutableStateOf(0)
    /** 视口高度（CSS px）。 */
    private val viewportHeight = mutableStateOf(0)
    /** 当前滚动进度 0..1。 */
    private val scrollProgress = mutableStateOf(0f)
    /** 指示条滑块占总弧长比例（视口/整页）。 */
    private val thumbFraction = mutableStateOf(0.3f)
    /** 页面缩放倍数（CSS zoom，可小于 1）。 */
    private val zoomLevel = mutableStateOf(1f)
    /** 缩放百分比 HUD 是否显示。 */
    private val zoomHudVisible = mutableStateOf(false)
    private var zoomHudJob: kotlinx.coroutines.Job? = null
    private var currentZoom = 1f

    /** 浏览菜单：边缘上滑打开，模糊页面截图做背景。 */
    private val menuOpen = mutableStateOf(false)
    private val menuSnapshot = mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    /** 表冠模式：false 滚动网页 / true 缩放网页（菜单内切换）。 */
    private val crownZoom = mutableStateOf(false)
    /** 主题种子色：0 = 默认中性色，否则 ARGB 种子色（谷歌官方色阶生成）。 */
    private val themeSeed = mutableStateOf(0)
    /** 当前页是否已在收藏夹。 */
    private val bookmarked = mutableStateOf(false)
    /** 资源嗅探结果。 */
    private val sniffed = mutableStateListOf<SniffedResource>()
    private val sniffing = mutableStateOf(false)
    /** Compose 观察下载引擎快照（引擎本身是单例对象）。 */
    private val downloadSnapshot = mutableStateOf<List<DownloadInfo>>(emptyList())
    private val downloadListener: () -> Unit = { downloadSnapshot.value = DownloadEngine.snapshot() }
    /** 下载页当前分栏：0 文件 / 1 网页。 */
    private val downloadsTab = mutableStateOf(0)
    /** 已保存的网页快照。 */
    private val savedPages = mutableStateListOf<SavedPage>()

    // ---- 内核包：Gecko 原生库独立于主包，导入后才有网页引擎 ----
    /** 内核是否就绪。未就绪时不初始化 Gecko，界面只显示导入引导。 */
    private val kernelReady = mutableStateOf(false)
    private val kernelScreenOpen = mutableStateOf(false)
    private val kernelBusy = mutableStateOf(false)
    private val kernelMessage = mutableStateOf("")
    private var geckoInited = false

    // ---- 内置文件管理器（Wear OS 没有系统文件管理器）----
    private val filesOpen = mutableStateOf(false)
    /** 当前所在目录；null 表示停在「起始位置」列表。 */
    private val fileDir = mutableStateOf<java.io.File?>(null)
    private val fileEntries = mutableStateListOf<FileBrowser.Entry>()
    /** 长按文件弹出的操作面板。 */
    private val fileAction = mutableStateOf<java.io.File?>(null)
    private val fileToDelete = mutableStateOf<java.io.File?>(null)
    private val fileGranted = mutableStateOf(false)
    /** 当前浏览的起始目录（用于判断「上一级」是否已经退到起始位置）。 */
    private var fileRoot: java.io.File? = null
    /** 当前用途：普通浏览，还是替内核 / 脚本挑文件。 */
    private val filePick = mutableStateOf(FilePick.BROWSE)

    // ---- 页内查找 ----
    private val findOpen = mutableStateOf(false)
    private val findQuery = mutableStateOf("")
    private val findCurrent = mutableStateOf(0)
    private val findTotal = mutableStateOf(0)

    // ---- 源码 / 看图 / 阅读 ----
    private val sourceOpen = mutableStateOf(false)
    private val sourceText = mutableStateOf("")
    private val galleryOpen = mutableStateOf(false)
    private val galleryImages = mutableStateListOf<WebImage>()
    private val galleryThumbs = mutableStateMapOf<String, ImageBitmap>()
    private val previewImage = mutableStateOf<WebImage?>(null)
    private val readerOn = mutableStateOf(false)

    // ---- 脚本管理 ----
    private val scriptsOpen = mutableStateOf(false)
    private val scripts = mutableStateListOf<UserScript>()
    /** 脚本页模式：0 列表 / 1 链接添加 / 2 文本添加。 */
    private val scriptMode = mutableStateOf(0)
    private val scriptUrlInput = mutableStateOf("")
    private val scriptNameInput = mutableStateOf("")
    private val scriptCodeInput = mutableStateOf("")
    private val scriptBusy = mutableStateOf(false)
    private val scriptToDelete = mutableStateOf<UserScript?>(null)

    // ---- 搜索引擎 ----
    /** 引擎管理页是否打开（设置里进入）。 */
    private val enginesOpen = mutableStateOf(false)
    /** 长按放大镜弹出的快捷切换面板。 */
    private val enginePickerOpen = mutableStateOf(false)
    private val engines = mutableStateListOf<SearchEngine>()
    private val currentEngineId = mutableStateOf("bing")
    /** 引擎页模式：0 列表 / 1 添加自定义。 */
    private val engineMode = mutableStateOf(0)
    private val engineNameInput = mutableStateOf("")
    private val engineUrlInput = mutableStateOf("")
    private val engineToDelete = mutableStateOf<SearchEngine?>(null)
    /** 待删除的下载文件 / 网页快照。 */
    private val downloadToDelete = mutableStateOf<String?>(null)
    private val pageToDelete = mutableStateOf<SavedPage?>(null)
    private var edgeDownY = -1f
    private var edgeDownX = -1f
    private var edgeArmed = false
    private var edgeTriggered = false

    // 内核包 / 脚本的导入都改走内置文件管理器（FileBrowser），
    // 不再注册系统 OpenDocument：Wear OS 上通常没有这个应用。

    companion object {
        private const val PREFS_NAME = "teng_browser"
        private const val KEY_DESKTOP = "desktop_mode"
        private const val KEY_HISTORY = "history"
        private const val KEY_BOOKMARKS = "bookmarks"
        private const val KEY_CROWN_ZOOM = "crown_zoom"
        private const val KEY_THEME_SEED = "theme_seed"

        /** 缩放步进与范围：允许缩到 1 倍以下（手表屏幕小，缩小看全貌很有用）。 */
        private const val ZOOM_STEP = 0.1f
        private const val ZOOM_MIN = 0.4f
        private const val ZOOM_MAX = 3.0f
        /** 表冠每格滚动的距离（dp）。 */
        private const val CROWN_SCROLL_DP = 56f
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        desktopMode.value = prefs.getBoolean(KEY_DESKTOP, false)
        crownZoom.value = prefs.getBoolean(KEY_CROWN_ZOOM, false)
        themeSeed.value = prefs.getInt(KEY_THEME_SEED, 0)
        history.addAll(loadList(KEY_HISTORY))
        bookmarks.addAll(loadList(KEY_BOOKMARKS))
        DownloadEngine.init(this)
        DownloadEngine.addListener(downloadListener)
        downloadSnapshot.value = DownloadEngine.snapshot()
        ScriptStore.init(this)
        SavedPages.init(this)
        savedPages.addAll(SavedPages.list())
        refreshScripts()
        SearchEngines.init(this)
        refreshEngines()

        // 内核包（Gecko 原生库）是独立导入的：没导入就不初始化引擎，只显示引导页。
        kernelReady.value = resolveKernelReady()
        if (kernelReady.value) ensureGecko()
        setContent {
            MaterialTheme {
                // 主题：默认中性暗色；设置了种子色则用谷歌官方色阶（Material You 种子色生成）
                val seed = themeSeed.value
                val scheme = if (seed != 0) {
                    val roles = MaterialYouDark.colorRoles(seed)
                    MaterialTheme.colorScheme.copy(
                        primary = Color(roles.getValue("primary")),
                        onPrimary = Color(roles.getValue("onPrimary")),
                        primaryContainer = Color(roles.getValue("primaryContainer")),
                        onPrimaryContainer = Color(roles.getValue("onPrimaryContainer")),
                        secondary = Color(roles.getValue("secondary")),
                        onSecondary = Color(roles.getValue("onSecondary")),
                        secondaryContainer = Color(roles.getValue("secondaryContainer")),
                        onSecondaryContainer = Color(roles.getValue("onSecondaryContainer")),
                        tertiary = Color(roles.getValue("tertiary")),
                        onTertiary = Color(roles.getValue("onTertiary")),
                        tertiaryContainer = Color(roles.getValue("tertiaryContainer")),
                        onTertiaryContainer = Color(roles.getValue("onTertiaryContainer")),
                        background = Color(roles.getValue("background")),
                        onBackground = Color(roles.getValue("onBackground")),
                        onSurface = Color(roles.getValue("onSurface")),
                        onSurfaceVariant = Color(roles.getValue("onSurfaceVariant")),
                        error = Color(roles.getValue("error")),
                        onError = Color.Black,
                        onErrorContainer = Color(roles.getValue("onErrorContainer")),
                        outline = Color(roles.getValue("outline")),
                        outlineVariant = Color(roles.getValue("surfaceVariant")),
                        surfaceContainerLow = Color(roles.getValue("background")),
                        surfaceContainer = Color(roles.getValue("surfaceVariant")),
                        surfaceContainerHigh = Color(roles.getValue("surfaceVariant"))
                    )
                } else {
                    MaterialTheme.colorScheme.copy(
                        primary = Color(0xFFE8E8E8),
                        primaryDim = Color(0xFF9E9E9E),
                        onPrimary = Color.Black,
                        primaryContainer = Color(0xFF242424),
                        onPrimaryContainer = Color.White,
                        secondary = Color(0xFFB3B3B3),
                        secondaryDim = Color(0xFF7F7F7F),
                        onSecondary = Color.Black,
                        secondaryContainer = Color(0xFF1A1A1A),
                        onSecondaryContainer = Color(0xFFE8E8E8),
                        tertiary = Color(0xFFB3B3B3),
                        tertiaryDim = Color(0xFF7F7F7F),
                        onTertiary = Color.Black,
                        tertiaryContainer = Color(0xFF1A1A1A),
                        onTertiaryContainer = Color(0xFFE8E8E8),
                        background = Color.Black,
                        onBackground = Color.White,
                        surfaceContainerLow = Color(0xFF080808),
                        surfaceContainer = Color(0xFF141414),
                        surfaceContainerHigh = Color(0xFF242424),
                        onSurface = Color.White,
                        onSurfaceVariant = Color(0xFFB3B3B3),
                        outline = Color(0xFF4A4A4A),
                        outlineVariant = Color(0xFF2E2E2E),
                        error = Color(0xFFCF6666),
                        errorDim = Color(0xFF9E4A4A),
                        onError = Color.Black,
                        errorContainer = Color(0xFF2A1414),
                        onErrorContainer = Color(0xFFE8B3B3)
                    )
                }
                MaterialTheme(colorScheme = scheme) {
                    // 没有内核就没有任何网页引擎可用：此时只渲染导入引导，
                    // 绝不触碰 GeckoView 的类（缺 .so 会在初始化时直接崩）。
                    // 但挑内核包要靠内置文件管理器（手表没有系统文件选择器），
                    // 所以它得能盖在引导页上面。
                    if (!kernelReady.value) {
                        if (filesOpen.value) FileManagerScreen() else KernelSetupScreen()
                        return@MaterialTheme
                    }
                    val pager = rememberPagerState(initialPage = 0, pageCount = { 4 })
                    pagerState = pager
                    AppScaffold {
                        BrowserRoot(pager)
                    }
                }
            }
        }

        val incoming = intent?.data?.toString()
        if (!incoming.isNullOrEmpty()) {
            UrlUtils.normalize(incoming)?.let(::loadUrl) ?: showHome()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incoming = intent.data?.toString()
        if (!incoming.isNullOrEmpty()) {
            UrlUtils.normalize(incoming)?.let(::loadUrl) ?: showHome()
        }
    }

    /**
     * 内核是否真的能用。
     *
     * 光有 libxul.so 不够：主包已经把 assets/omni.ja 剔除了（省 15MB），
     * Gecko 启动时全靠 `-greomni <split 路径>` 把资源包指到内核包上。
     * 老版本内核包只有 .so、没有 omni.ja，强行初始化会直接崩溃，
     * 所以这里一并拦掉并提示重新导入。
     */
    private fun resolveKernelReady(): Boolean {
        if (!KernelPack.isInstalled(this)) return false
        if (KernelPack.omniSplitPath(this) != null) return true
        kernelMessage.value = getString(R.string.kernel_outdated)
        return false
    }

    /** 内核就绪后才初始化 Gecko；重复调用安全。 */
    private fun ensureGecko() {
        if (geckoInited) return
        geckoInited = true
        initGecko()
    }

    private fun initGecko() {
        val builder = GeckoRuntimeSettings.Builder()
            .javaScriptEnabled(true)
            .forceUserScalableEnabled(true)
            .lowMemoryDetection(true)
        // omni.ja（Gecko 的资源包）已经挪进内核包，主包里没有；
        // Gecko 默认会按 base.apk 路径去找，这里用后置的 -greomni 覆盖到 split 上。
        KernelPack.omniSplitPath(this)?.let { split ->
            builder.arguments(arrayOf("-greomni", split))
        }
        val runtimeSettings = builder.build()
        runtime = GeckoRuntime.getDefault(applicationContext) ?: GeckoRuntime.create(
            applicationContext, runtimeSettings
        )

        sessionSettings = GeckoSessionSettings().apply {
            setAllowJavascript(true)
            setUseTrackingProtection(false)
            setSuspendMediaWhenInactive(true)
            setUserAgentMode(
                if (desktopMode.value) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            )
            setViewportMode(
                if (desktopMode.value) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
            )
        }
        geckoView = GeckoView(this)
        // 右滑返回太灵敏：把网页区域排除在系统返回手势之外，只留最左侧 26dp 触发返回
        geckoView.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val w = v.width
            val h = v.height
            if (w > 0 && h > 0) {
                val edge = (26 * resources.displayMetrics.density).toInt()
                v.systemGestureExclusionRects = listOf(android.graphics.Rect(edge, 0, w, h))
            }
        }
        createTab()
        switchTab(0)
    }

    /** 新建一个标签（独立 session），并绑定回调；UI 状态只由当前标签驱动。 */
    private fun createTab(): BrowserTab {
        val tab = BrowserTab(GeckoSession(sessionSettings))
        tabs.add(tab)
        tabsRevision.value++
        bindTab(tab)
        tab.session.open(runtime)
        tab.session.panZoomController.setScrollFactor(2.0f)
        return tab
    }

    private fun isActive(tab: BrowserTab): Boolean = tabs.getOrNull(activeTab.value) === tab

    private fun bindTab(tab: BrowserTab) {
        val s = tab.session

        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                permissions: List<GeckoSession.PermissionDelegate.ContentPermission>,
                isSameDocument: Boolean
            ) {
                if (url == null || url.startsWith("about:") || url.startsWith("javascript:")) return
                tab.url = url
                if (!isActive(tab)) return
                currentUrl = url
                addressInput.value = url
                bookmarked.value = bookmarks.contains(url)
                // 隐身模式：不写入历史，也不落盘
                if (!incognito.value && (history.isEmpty() || history.first() != url)) {
                    history.add(0, url)
                    while (history.size > 20) history.removeAt(history.lastIndex)
                    saveList(KEY_HISTORY, history)
                }
            }

            override fun onCanGoBack(session: GeckoSession, canGo: Boolean) {
                tab.canGoBack = canGo
                if (isActive(tab)) canGoBack.value = canGo
            }

            override fun onCanGoForward(session: GeckoSession, canGo: Boolean) {
                tab.canGoForward = canGo
                if (isActive(tab)) canGoForward.value = canGo
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                val uri = request.uri
                // 允许内部 javascript: 注入（资源嗅探 / 页面尺寸 / 缩放）
                return if (uri.startsWith("http://", true) ||
                    uri.startsWith("https://", true) ||
                    uri.startsWith("javascript:", true) ||
                    uri.startsWith("about:blank", true)   // 清空标签用
                ) {
                    null
                } else {
                    GeckoResult.deny()
                }
            }

            override fun onLoadError(
                session: GeckoSession,
                uri: String?,
                error: WebRequestError
            ): GeckoResult<String>? {
                if (isActive(tab)) showError(getString(R.string.load_failed).format(error.code))
                return null
            }
        }

        // 资源嗅探器 / 页面尺寸：JS prompt() 回传（GeckoView 标准回调）
        s.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onTextPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.TextPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
                val message = prompt.message ?: return null
                if (message.startsWith(ResourceSniffer.PROMPT_PREFIX)) {
                    val found = ResourceSniffer.parseMessage(message)
                    mainScope.launch {
                        sniffed.clear()
                        sniffed.addAll(found)
                        sniffing.value = false
                    }
                    return GeckoResult.fromValue(prompt.confirm(""))
                }
                if (message.startsWith(ResourceSniffer.METRICS_PREFIX)) {
                    ResourceSniffer.parseMetrics(message)?.let { m ->
                        if (isActive(tab)) {
                            docHeight.value = m[0]
                            viewportHeight.value = m[2]
                            if (m[2] > 0) {
                                thumbFraction.value =
                                    (m[2].toFloat() / m[0].coerceAtLeast(1)).coerceIn(0.06f, 1f)
                            }
                            updateScrollProgress(m[4].toFloat())
                        }
                    }
                    return GeckoResult.fromValue(prompt.confirm(""))
                }
                if (message.startsWith(WebTools.SOURCE_PREFIX)) {
                    WebTools.parseSource(message)?.let { html ->
                        mainScope.launch {
                            sourceText.value = html
                            sourceOpen.value = true
                        }
                    }
                    return GeckoResult.fromValue(prompt.confirm(""))
                }
                if (message.startsWith(WebTools.SAVE_PREFIX)) {
                    val parsed = WebTools.parseSavedPage(message)
                    mainScope.launch {
                        val page = parsed?.let { SavedPages.save(it.first, it.second, it.third) }
                        if (page != null) {
                            savedPages.clear()
                            savedPages.addAll(SavedPages.list())
                            toast(getString(R.string.save_page_done))
                        } else {
                            toast(getString(R.string.save_page_failed))
                        }
                    }
                    return GeckoResult.fromValue(prompt.confirm(""))
                }
                if (message.startsWith(WebTools.IMAGES_PREFIX)) {
                    val images = WebTools.parseImages(message)
                    mainScope.launch {
                        galleryImages.clear()
                        if (images != null) galleryImages.addAll(images)
                        if (galleryImages.isEmpty()) {
                            galleryOpen.value = false
                            toast(getString(R.string.image_empty))
                        } else {
                            galleryOpen.value = true
                        }
                    }
                    return GeckoResult.fromValue(prompt.confirm(""))
                }
                if (message.startsWith(WebTools.READER_OK_PREFIX)) {
                    mainScope.launch {
                        readerOn.value = true
                        toast(getString(R.string.reader_mode))
                    }
                    return GeckoResult.fromValue(prompt.confirm(""))
                }
                WebTools.parseToast(message)?.let { text ->
                    mainScope.launch { toast(text) }
                    return GeckoResult.fromValue(prompt.confirm(""))
                }
                return null
            }
        }

        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (url.startsWith("about:") || url.startsWith("javascript:")) return
                if (!isActive(tab)) return
                loading.value = true
                progress.value = 0f
                errorText.value = ""
                addressInput.value = url
                // 新页面：缩放与滚动状态归位
                currentZoom = 1f
                zoomLevel.value = 1f
                scrollProgress.value = 0f
                docHeight.value = 0
                thumbFraction.value = 0.3f
                // 新页面：阅读模式与查找状态归零
                readerOn.value = false
                findOpen.value = false
                findCurrent.value = 0
                findTotal.value = 0
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (!isActive(tab)) return
                loading.value = false
                progress.value = 1f
                if (success) {
                    injectJs(ResourceSniffer.installJs)
                    injectJs(ResourceSniffer.metricsJs)
                    // 用户脚本：页面加载完成后逐个注入（已启用才注入）
                    ScriptStore.enabledCode().forEach { injectJs(it) }
                }
            }

            override fun onProgressChange(session: GeckoSession, value: Int) {
                if (isActive(tab)) progress.value = value / 100f
            }
        }

        // 滚动位置：原生回调，用来画固定在屏幕上的指示条
        s.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                if (!isActive(tab)) return
                updateScrollProgress(scrollY.toFloat())
                markWebScrolling()
            }
        }
    }

    /** 切换到第 index 个标签：把它的 session 挂到 GeckoView，并恢复按钮/地址栏状态。 */
    private fun switchTab(index: Int) {
        android.util.Log.i("TENG", "switchTab(" + index + ") size=" + tabs.size)
        val tab = tabs.getOrNull(index) ?: return
        activeTab.value = index
        tabsRevision.value++
        session = tab.session
        geckoView.setSession(tab.session)
        canGoBack.value = tab.canGoBack
        canGoForward.value = tab.canGoForward
        currentUrl = tab.url.ifEmpty { null }
        addressInput.value = tab.url
        bookmarked.value = tab.url.isNotEmpty() && bookmarks.contains(tab.url)
        scrollProgress.value = 0f
        docHeight.value = 0
        zoomLevel.value = 1f
        currentZoom = 1f
        page.value = if (tab.url.isEmpty()) Page.HOME else Page.BROWSING
    }

    /** 新建标签并切过去（回到首页输入框）。 */
    private fun newTab() {
        android.util.Log.i("TENG", "newTab() before size=" + tabs.size)
        val tab = createTab()
        switchTab(tabs.indexOf(tab))
        page.value = Page.HOME
        addressInput.value = ""
    }

    /** 关闭指定标签；关掉当前标签时切到相邻的一个。 */
    private fun closeTab(index: Int) {
        val tab = tabs.getOrNull(index) ?: return
        if (tabs.size <= 1) {
            // 只剩一个：不清空列表，直接把它重置成空标签
            tab.session.loadUri("about:blank")
            tab.url = ""
            tab.thumbnail = null
            tab.canGoBack = false
            tab.canGoForward = false
            tabsRevision.value++
            if (isActive(tab)) {
                currentUrl = null
                addressInput.value = ""
                canGoBack.value = false
                canGoForward.value = false
                page.value = Page.HOME
            }
            return
        }
        val removingActive = index == activeTab.value
        try { tab.session.close() } catch (_: Exception) { }
        tabs.removeAt(index)
        tabsRevision.value++
        if (removingActive) {
            activeTab.value = -1
            switchTab(index.coerceAtMost(tabs.lastIndex))
        } else if (index < activeTab.value) {
            activeTab.value -= 1
        }
    }

    // ---------- 界面 ----------

    @Composable
    private fun BrowserRoot(pager: PagerState) {
        BackHandler { handleBack() }
        when (page.value) {
            Page.HOME -> {
                HorizontalPagerScaffold(pagerState = pager) {
                    HorizontalPager(
                        state = pager,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    ) { index ->
                        when (index) {
                            0 -> SearchPage(pager)
                            1 -> LibraryPage(pager)
                            2 -> DownloadsPage(pager)
                            3 -> SettingsPage(pager)
                        }
                    }
                }
            }
            Page.BROWSING -> BrowsingScreen()
            Page.ERROR -> ErrorScreen()
        }
        // 全屏工具层：页面源码 / 看图 / 单图预览 / 脚本管理
        if (sourceOpen.value) SourceScreen()
        if (galleryOpen.value) GalleryScreen()
        previewImage.value?.let { ImagePreview(it) }
        if (scriptsOpen.value) ScriptsScreen()
        if (filesOpen.value) FileManagerScreen()
        if (enginesOpen.value) EnginesScreen()
        if (enginePickerOpen.value) EnginePicker()
        if (kernelScreenOpen.value) KernelSetupScreen(withBack = true)
        // 搜索页（首页第 0 页）也能上滑呼出浏览菜单：此时没有 BrowsingScreen 承载
        if (menuOpen.value && page.value != Page.BROWSING && !tabsOpen.value) BrowsingMenu()
        // 页面管理：首页/错误页也要能打开（浏览页在 BrowsingScreen 内渲染）
        if (tabsOpen.value && page.value != Page.BROWSING) TabSwitcher()
    }

    private fun goToPage(index: Int) {
        mainScope.launch { pagerState?.animateScrollToPage(index) }
    }

    /**
     * 库 [ScrollInfoProvider] 扩展点：翻页滑动中 anchor 返回 NaN，让 [ScreenScaffold]
     * 自带的 scrollAway 把时钟滑走；列表静止后按库的标准滚动位置逻辑恢复显示。
     */
    @Composable
    private fun rememberPagerAwareScrollInfo(pager: PagerState, list: ScrollInfoProvider?): ScrollInfoProvider =
        remember(pager, list) {
            object : ScrollInfoProvider {
                override val isScrollAwayValid: Boolean get() = true
                override val isScrollable: Boolean get() = true
                override val isScrollInProgress: Boolean
                    get() = pager.isScrollInProgress || (list?.isScrollInProgress ?: false)
                override val anchorItemOffset: Float
                    get() = if (pager.isScrollInProgress) Float.NaN else (list?.anchorItemOffset ?: 0f)
                override val lastItemOffset: Float get() = list?.lastItemOffset ?: 0f
            }
        }

    /** 页面一：搜索框居中。 */
    @Composable
    private fun SearchPage(pager: PagerState) {
        ScreenScaffold(
            scrollInfoProvider = rememberPagerAwareScrollInfo(pager, null),
            scrollIndicator = null
        ) { _ ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                AddressField()
                Spacer(Modifier.height(8.dp))
                // 页面管理入口不再放按钮：从屏幕下边缘上滑即可呼出浏览菜单
            }
        }
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Composable
    private fun AddressField(autoFocus: Boolean = false) {
        val focusManager = LocalFocusManager.current
        val fieldFocus = remember { FocusRequester() }
        LaunchedEffect(autoFocus) {
            if (autoFocus) fieldFocus.requestFocus()
        }
        TextField(
            value = addressInput.value,
            onValueChange = { addressInput.value = it },
            singleLine = true,
            shape = RoundedCornerShape(50),
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .focusRequester(fieldFocus),
            leadingIcon = {
                // 单击开始搜索，长按弹出搜索引擎快捷切换面板
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(50))
                        .combinedClickable(
                            onClick = {
                                focusManager.clearFocus()
                                navigateTo(addressInput.value)
                            },
                            onLongClick = {
                                focusManager.clearFocus()
                                openEnginePicker()
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = stringResource(R.string.cd_go),
                        // 搜索框是白底，图标必须用深色才看得清
                        tint = Color(0xFF3C3C3C)
                    )
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    focusManager.clearFocus()
                    navigateTo(addressInput.value)
                }
            ),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color(0xCCFFFFFF),
                unfocusedContainerColor = Color(0xCCFFFFFF),
                focusedTextColor = Color.Black,
                unfocusedTextColor = Color.Black,
                cursorColor = Color.Black,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent
            )
        )
    }

    /** 页面二：小按钮切换收藏 / 历史（默认收藏），列表满宽按钮并随边缘缩放。 */
    @Composable
    private fun LibraryPage(pager: PagerState) {
        val listState = rememberScalingLazyListState()
        ScreenScaffold(
            scrollInfoProvider = rememberPagerAwareScrollInfo(pager, ScrollInfoProvider(listState)),
            scrollIndicator = { ScrollIndicator(listState) }
        ) { contentPadding ->
            ScalingLazyColumn(
                state = listState,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                item {
                    CompactButton(onClick = { libraryTab.value = 1 - libraryTab.value }) {
                        Text(
                            stringResource(
                                if (libraryTab.value == 0) R.string.tab_bookmark
                                else R.string.tab_history
                            ),
                            maxLines = 1
                        )
                    }
                }
                val urls = if (libraryTab.value == 0) bookmarks else history
                if (urls.isEmpty()) {
                    item {
                        Text(
                            stringResource(
                                if (libraryTab.value == 0) R.string.empty_bookmark
                                else R.string.empty_history
                            ),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                } else {
                    urls.forEach { url ->
                        item {
                            Button(
                                onClick = { loadUrl(url) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(hostOf(url), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    /** 页面三：设置，ScalingLazyColumn 官方组件，靠近屏幕上下边缘自动缩放。 */
    @Composable
    private fun SettingsPage(pager: PagerState) {
        val listState = rememberScalingLazyListState()
        ScreenScaffold(
            scrollInfoProvider = rememberPagerAwareScrollInfo(pager, ScrollInfoProvider(listState)),
            scrollIndicator = { ScrollIndicator(listState) }
        ) { contentPadding ->
            ScalingLazyColumn(
                state = listState,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                item { ListHeader { Text(stringResource(R.string.tab_settings)) } }
                item {
                    // 按钮直接显示当前浏览模式：手机 / PC
                    SettingButton(Icons.Filled.Refresh, stringResource(
                        if (desktopMode.value) R.string.mode_pc else R.string.mode_phone
                    )) {
                        toggleDesktopMode()
                    }
                }
                item {
                    // 当前搜索引擎直接显示在按钮上，点进去管理（增删 / 切换）
                    SettingButton(
                        Icons.Filled.Search,
                        getString(
                            R.string.engine_current,
                            engines.firstOrNull { it.id == currentEngineId.value }?.name
                                ?: SearchEngines.current().name
                        )
                    ) { openEngines() }
                }
                item {
                    // 内核包状态：未导入时也放在这里，方便随时补装
                    SettingButton(
                        Icons.Filled.Info,
                        getString(
                            if (kernelReady.value) R.string.kernel_state_on else R.string.kernel_state_off
                        )
                    ) { kernelScreenOpen.value = true }
                }
                item {
                    SettingButton(Icons.Filled.Delete, stringResource(R.string.menu_clear_history), ::clearHistory)
                }
                item {
                    Button(onClick = { openScripts() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.scripts), maxLines = 1)
                    }
                }
                item {
                    // Wear OS 没有系统文件管理器：下载的文件、脚本、内核包都在这里浏览
                    SettingButton(Icons.Filled.List, stringResource(R.string.file_manager)) {
                        openFiles()
                    }
                }
                item { ListHeader { Text(stringResource(R.string.theme_header)) } }
                item {
                    // 谷歌官方色板种子色：默认 + Google 四色，色阶由种子色自动生成
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeSwatch(null, themeSeed.value == 0)
                        ThemeSwatch(Color(0xFF4285F4), themeSeed.value == 0xFF4285F4.toInt())
                        ThemeSwatch(Color(0xFFEA4335), themeSeed.value == 0xFFEA4335.toInt())
                        ThemeSwatch(Color(0xFFFBBC04), themeSeed.value == 0xFFFBBC04.toInt())
                        ThemeSwatch(Color(0xFF34A853), themeSeed.value == 0xFF34A853.toInt())
                    }
                }
            }
        }
    }

    @Composable
    private fun SettingButton(
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        label: String,
        onClick: () -> Unit
    ) {
        Button(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(icon, contentDescription = null)
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    /**
     * 下载页：小按钮切换「文件 / 网页」两个分栏，列表样式与收藏/历史页完全一致。
     * 文件 = 下载任务与已完成文件；网页 = 保存下来的网页快照。
     */
    @Composable
    private fun DownloadsPage(pager: PagerState) {
        val listState = rememberScalingLazyListState()
        val scheme = MaterialTheme.colorScheme
        ScreenScaffold(
            scrollInfoProvider = rememberPagerAwareScrollInfo(pager, ScrollInfoProvider(listState)),
            scrollIndicator = { ScrollIndicator(listState) }
        ) { contentPadding ->
            ScalingLazyColumn(
                state = listState,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .background(scheme.background)
            ) {
                item {
                    CompactButton(onClick = { downloadsTab.value = 1 - downloadsTab.value }) {
                        Text(
                            stringResource(
                                if (downloadsTab.value == 0) R.string.tab_files
                                else R.string.tab_pages
                            ),
                            maxLines = 1
                        )
                    }
                }
                if (downloadsTab.value == 0) {
                    // 嗅探结果（从浏览菜单「嗅探」过来时出现）
                    if (sniffed.isNotEmpty()) {
                        item { ListHeader { Text(stringResource(R.string.sniff_found, sniffed.size)) } }
                        items(sniffed.size) { i ->
                            val res = sniffed[i]
                            Button(onClick = { startSniffed(res) }, modifier = Modifier.fillMaxWidth()) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(res.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        buildString {
                                            append(res.type.uppercase())
                                            if (res.size > 0) append(" · ").append(formatSize(res.size))
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = scheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    val tasks = downloadSnapshot.value
                    if (tasks.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.empty_files),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else {
                        items(tasks.size) { i -> DownloadTaskItem(tasks[i]) }
                    }
                } else {
                    if (savedPages.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.empty_pages),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else {
                        items(savedPages.size) { i ->
                            val p = savedPages[i]
                            LongPressButton(
                                text = p.title,
                                sub = hostOf(p.url),
                                onClick = { openSavedPage(p) },
                                onLongClick = { pageToDelete.value = p }
                            )
                        }
                    }
                }
            }
        }
        pageToDelete.value?.let { p ->
            ConfirmOverlay(
                title = stringResource(R.string.delete_page_title),
                desc = stringResource(R.string.delete_page_desc),
                onCancel = { pageToDelete.value = null },
                onConfirm = {
                    pageToDelete.value = null
                    SavedPages.remove(p)
                    savedPages.clear()
                    savedPages.addAll(SavedPages.list())
                    toast(getString(R.string.deleted))
                }
            )
        }
        downloadToDelete.value?.let { path ->
            ConfirmOverlay(
                title = stringResource(R.string.delete_file_title),
                desc = stringResource(R.string.delete_file_desc),
                onCancel = { downloadToDelete.value = null },
                onConfirm = {
                    downloadToDelete.value = null
                    DownloadEngine.removeByPath(path)
                    downloadSnapshot.value = DownloadEngine.snapshot()
                    toast(getString(R.string.deleted))
                }
            )
        }
    }

    /** 列表里的满宽按钮，支持长按（用于保存的网页）。 */
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Composable
    private fun LongPressButton(
        text: String,
        sub: String,
        onClick: () -> Unit,
        onLongClick: () -> Unit
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(MaterialTheme.colorScheme.primary)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onPrimary
            )
            Text(
                sub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f)
            )
        }
    }

    /** 通用二次确认框（删除文件 / 网页 / 脚本）。 */
    @Composable
    private fun ConfirmOverlay(
        title: String,
        desc: String,
        onCancel: () -> Unit,
        onConfirm: () -> Unit
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF2B2B2B))
                    .padding(horizontal = 12.dp, vertical = 14.dp)
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = Color.White)
                Spacer(Modifier.height(4.dp))
                Text(
                    desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(0.86f)
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactButton(onClick = onCancel) {
                        Text(stringResource(R.string.cancel), maxLines = 1)
                    }
                    CompactButton(onClick = onConfirm) {
                        Text(stringResource(R.string.delete), maxLines = 1)
                    }
                }
            }
        }
    }

    // ---------- 页内查找 ----------

    /** 查找栏：输入即高亮全部匹配（GeckoView 原生 finder），可逐条前后跳。 */
    @Composable
    private fun FindBar() {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f))
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            ) {
                TextField(
                    value = findQuery.value,
                    onValueChange = { findQuery.value = it },
                    singleLine = true,
                    placeholder = {
                        Text(
                            stringResource(R.string.find_hint),
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    textStyle = MaterialTheme.typography.bodySmall,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth(),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                        focusedTextColor = Color.Black,
                        unfocusedTextColor = Color.Black,
                        cursorColor = Color.Black,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedPlaceholderColor = Color(0xFF7A7A7A),
                        unfocusedPlaceholderColor = Color(0xFF7A7A7A)
                    )
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        findTotal.value > 0 ->
                            stringResource(R.string.find_count, findCurrent.value, findTotal.value)
                        findQuery.value.isNotBlank() -> stringResource(R.string.find_none)
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactButton(
                        onClick = { runFind(forward = false) },
                        enabled = findTotal.value > 0
                    ) { Text(stringResource(R.string.find_prev), maxLines = 1) }
                    CompactButton(
                        onClick = { runFind(forward = true) },
                        enabled = findTotal.value > 0
                    ) { Text(stringResource(R.string.find_next), maxLines = 1) }
                    CompactButton(onClick = { closeFindBar() }) {
                        Text(stringResource(R.string.find_close), maxLines = 1)
                    }
                }
            }
        }
        // 输入停顿后再查，避免每个按键都触发一次页面扫描
        LaunchedEffect(findQuery.value) {
            val q = findQuery.value
            kotlinx.coroutines.delay(280)
            if (q == findQuery.value) runFind(forward = true)
        }
    }

    // ---------- 页面源码 ----------

    @Composable
    private fun SourceScreen() {
        val scheme = MaterialTheme.colorScheme
        BackHandler { sourceOpen.value = false }
        val lines = remember(sourceText.value) {
            val arr = sourceText.value.split('\n')
            if (arr.size > 6000) arr.take(6000) + listOf("… 内容过长，已截断") else arr
        }
        Box(Modifier.fillMaxSize().background(scheme.background)) {
            val listState = rememberScalingLazyListState()
            ScalingLazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 12.dp, vertical = 18.dp
                ),
                verticalArrangement = Arrangement.spacedBy(1.dp),
                horizontalAlignment = Alignment.Start
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CompactButton(onClick = {
                            copyToClipboard(sourceText.value)
                            toast(getString(R.string.source_copied))
                        }) { Text(stringResource(R.string.source_copy), maxLines = 1) }
                        CompactButton(onClick = { sourceOpen.value = false }) {
                            Text(stringResource(R.string.find_close), maxLines = 1)
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.view_source),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                items(lines.size) { i ->
                    Text(
                        lines[i],
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                            lineHeight = 12.sp
                        ),
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            ScrollIndicator(listState)
        }
    }

    // ---------- 看图模式 ----------

    @Composable
    private fun GalleryScreen() {
        val scheme = MaterialTheme.colorScheme
        BackHandler { galleryOpen.value = false }
        LaunchedEffect(galleryImages.size) {
            galleryImages.forEach { img ->
                if (!galleryThumbs.containsKey(img.url)) {
                    decodeImage(img.url)?.let { galleryThumbs[img.url] = it }
                }
            }
        }
        Box(Modifier.fillMaxSize().background(scheme.background)) {
            // 吃掉触摸，避免手指滑过覆盖层时把下面的网页带着滚
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { }
            )
            val listState = rememberScalingLazyListState()
            ScalingLazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 10.dp, vertical = 16.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${galleryImages.size} 张",
                            style = MaterialTheme.typography.titleSmall,
                            color = scheme.onSurface
                        )
                        CompactButton(onClick = { galleryOpen.value = false }) {
                            Text(stringResource(R.string.find_close), maxLines = 1)
                        }
                    }
                }
                items((galleryImages.size + 1) / 2) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GalleryThumb(galleryImages[row * 2])
                        if (row * 2 + 1 < galleryImages.size) {
                            GalleryThumb(galleryImages[row * 2 + 1])
                        }
                    }
                }
            }
            ScrollIndicator(listState)
        }
    }

    @Composable
    private fun GalleryThumb(img: WebImage) {
        val bmp = galleryThumbs[img.url]
        Box(
            modifier = Modifier
                .size(82.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { previewImage.value = img },
            contentAlignment = Alignment.Center
        ) {
            if (bmp != null) {
                Image(
                    painter = BitmapPainter(bmp),
                    contentDescription = img.alt.ifEmpty { null },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text("…", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    @Composable
    private fun ImagePreview(img: WebImage) {
        BackHandler { previewImage.value = null }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { }
            )
            galleryThumbs[img.url]?.let { bmp ->
                Image(
                    painter = BitmapPainter(bmp),
                    contentDescription = img.alt.ifEmpty { null },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp)
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactButton(onClick = { openImageInTab(img.url) }) {
                        Text(stringResource(R.string.image_open_tab), maxLines = 1)
                    }
                    CompactButton(onClick = { previewImage.value = null }) {
                        Text(stringResource(R.string.find_close), maxLines = 1)
                    }
                }
            }
        }
    }

    // ---------- 内置文件管理器 ----------

    /**
     * 打开文件管理器。
     *
     * Wear OS 一般没有系统文件选择器（`OpenDocument` 会直接抛异常），
     * 所以「导入内核包」「导入脚本」都改从这里挑文件，靠 [FilePick] 区分用途。
     */
    private fun openFiles(pick: FilePick = FilePick.BROWSE) {
        filePick.value = pick
        filesOpen.value = true
        fileDir.value = null
        fileRoot = null
        refreshFiles()
    }

    /**
     * 关闭文件管理器。
     *
     * 如果是替某个页面挑文件，退出去时把那页重新打开，
     * 免得用户点了「完成」却停在一个空白的设置页上。
     */
    private fun closeFiles() {
        filesOpen.value = false
        when (filePick.value) {
            FilePick.KERNEL -> kernelScreenOpen.value = true
            FilePick.SCRIPT -> scriptsOpen.value = true
            FilePick.BROWSE -> Unit
        }
        filePick.value = FilePick.BROWSE
    }

    /** 重新列一遍当前目录（从系统授权页返回、删除文件后都要调）。 */
    private fun refreshFiles() {
        fileGranted.value = FileBrowser.hasAllFilesAccess()
        fileEntries.clear()
        fileDir.value?.let { dir -> fileEntries.addAll(FileBrowser.list(dir)) }
    }

    private fun enterDir(dir: java.io.File) {
        fileDir.value = dir
        refreshFiles()
    }

    /** 返回上一级；已经在起始目录时退回起始位置列表。 */
    private fun fileGoUp() {
        val cur = fileDir.value ?: return
        val root = fileRoot
        if (root != null && cur.absolutePath == root.absolutePath) {
            fileDir.value = null
            fileRoot = null
        } else {
            fileDir.value = cur.parentFile
        }
        refreshFiles()
    }

    /** 把选中的文本文件当成用户脚本导入。 */
    private fun importScriptFile(file: java.io.File) {
        try {
            if (file.length() > 2_000_000L) {
                toast(getString(R.string.file_script_failed))
                return
            }
            val code = file.readText()
            ScriptStore.add(file.name.substringBeforeLast('.'), code, file.absolutePath)
            refreshScripts()
            toast(getString(R.string.file_script_done))
        } catch (_: Throwable) {
            toast(getString(R.string.file_script_failed))
        }
    }

    /**
     * 文件被点中：目录就进去，文件按当前用途处理。
     *
     * 普通浏览时交给别的应用打开；挑选内核 / 脚本时直接执行导入，
     * 这样手表上没有系统文件选择器也能把文件选进来。
     */
    private fun onFileClick(entry: FileBrowser.Entry) {
        if (entry.isDir) {
            enterDir(entry.file)
            return
        }
        when (filePick.value) {
            FilePick.BROWSE -> FileBrowser.open(this, entry.file) {
                toast(getString(R.string.file_open_failed))
            }

            FilePick.KERNEL -> if (FileBrowser.isApk(entry.file)) {
                // 选中即开始装 split；先收起列表、回到内核页看安装进度
                filesOpen.value = false
                filePick.value = FilePick.BROWSE
                kernelScreenOpen.value = true
                startKernelImportFile(entry.file)
            } else {
                toast(getString(R.string.file_pick_wrong))
            }

            FilePick.SCRIPT -> if (FileBrowser.isScriptFile(entry.file)) {
                // 脚本页一直开着，收起列表就回到脚本列表，导入后刷新能看到新条目
                filesOpen.value = false
                filePick.value = FilePick.BROWSE
                importScriptFile(entry.file)
            } else {
                toast(getString(R.string.file_pick_wrong))
            }
        }
    }

    @Composable
    private fun FileManagerScreen() {
        val scheme = MaterialTheme.colorScheme
        val listState = rememberScalingLazyListState()
        BackHandler {
            when {
                fileToDelete.value != null -> fileToDelete.value = null
                fileAction.value != null -> fileAction.value = null
                fileDir.value != null -> fileGoUp()
                else -> closeFiles()
            }
        }
        Box(Modifier.fillMaxSize().background(scheme.background)) {
            ScreenScaffold(
                scrollInfoProvider = ScrollInfoProvider(listState),
                scrollIndicator = { ScrollIndicator(listState) }
            ) { contentPadding ->
                ScalingLazyColumn(
                    state = listState,
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize()
                ) {
                    val dir = fileDir.value
                    item {
                        ListHeader {
                            Text(
                                when {
                                    filePick.value == FilePick.KERNEL ->
                                        stringResource(R.string.file_pick_kernel)
                                    filePick.value == FilePick.SCRIPT ->
                                        stringResource(R.string.file_pick_script)
                                    dir == null -> stringResource(R.string.file_manager)
                                    else -> dir.name.ifEmpty { "/" }
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    // 选择模式下多一句提示，省得用户不知道该点什么文件
                    if (filePick.value != FilePick.BROWSE) {
                        item {
                            Text(
                                stringResource(
                                    if (filePick.value == FilePick.KERNEL) R.string.file_pick_kernel_hint
                                    else R.string.file_pick_script_hint
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    }
                    if (dir == null) {
                        // 起始位置：下载 / 应用私有目录 / 对外可见目录 / 内部存储
                        FileBrowser.roots(this@MainActivity).forEach { root ->
                            item {
                                FileRow(
                                    name = stringResource(root.labelKey),
                                    detail = root.dir.absolutePath,
                                    onClick = {
                                        fileRoot = root.dir
                                        enterDir(root.dir)
                                    }
                                )
                            }
                        }
                    } else {
                        item {
                            CompactButton(onClick = { fileGoUp() }) {
                                Text(stringResource(R.string.file_up), maxLines = 1)
                            }
                        }
                        if (fileEntries.isEmpty()) {
                            item {
                                Text(
                                    stringResource(R.string.file_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = TextAlign.Center,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                        items(fileEntries.size) { i ->
                            val entry = fileEntries[i]
                            FileRow(
                                name = entry.name,
                                detail = if (entry.isDir) stringResource(R.string.file_dir)
                                else FileBrowser.sizeText(entry.size),
                                isDir = entry.isDir,
                                onClick = { onFileClick(entry) },
                                // 选择模式下不给长按面板，避免误删 / 误用「打开」
                                onLongClick = if (filePick.value == FilePick.BROWSE) {
                                    { fileAction.value = entry.file }
                                } else {
                                    null
                                }
                            )
                        }
                        // 内部存储要「所有文件访问」权限，没授权时列表是空的
                        if (!fileGranted.value && !dir.absolutePath.startsWith(filesDir.absolutePath)) {
                            item {
                                Text(
                                    stringResource(R.string.file_grant_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = TextAlign.Center,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                            item {
                                CompactButton(onClick = {
                                    if (!FileBrowser.requestAllFilesAccess(this@MainActivity)) {
                                        toast(getString(R.string.file_grant_failed))
                                    }
                                }) {
                                    Text(stringResource(R.string.file_grant), maxLines = 1)
                                }
                            }
                        }
                    }
                    item {
                        CompactButton(onClick = { closeFiles() }) {
                            Text(stringResource(R.string.done), maxLines = 1)
                        }
                    }
                }
            }
        }

        // 长按：按文件类型给出操作
        fileAction.value?.let { f ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        f.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                    CompactButton(onClick = {
                        fileAction.value = null
                        FileBrowser.open(this@MainActivity, f) {
                            toast(getString(R.string.file_open_failed))
                        }
                    }) { Text(stringResource(R.string.file_open), maxLines = 1) }

                    if (FileBrowser.isApk(f)) {
                        CompactButton(onClick = {
                            fileAction.value = null
                            // 收起文件列表，回到内核页显示安装进度
                            filesOpen.value = false
                            kernelScreenOpen.value = true
                            startKernelImportFile(f)
                        }) { Text(stringResource(R.string.file_import_kernel), maxLines = 1) }
                    }
                    if (FileBrowser.isScriptFile(f)) {
                        CompactButton(onClick = {
                            fileAction.value = null
                            importScriptFile(f)
                        }) { Text(stringResource(R.string.file_import_script), maxLines = 1) }
                    }
                    CompactButton(onClick = {
                        fileAction.value = null
                        fileToDelete.value = f
                    }) { Text(stringResource(R.string.delete), maxLines = 1) }

                    CompactButton(onClick = { fileAction.value = null }) {
                        Text(stringResource(R.string.cancel), maxLines = 1)
                    }
                }
            }
        }

        fileToDelete.value?.let { f ->
            ConfirmOverlay(
                title = stringResource(R.string.file_delete_title),
                desc = f.absolutePath,
                onCancel = { fileToDelete.value = null },
                onConfirm = {
                    fileToDelete.value = null
                    if (f.isDirectory) f.deleteRecursively() else f.delete()
                    refreshFiles()
                }
            )
        }
    }

    /** 文件/文件夹一行：名称 + 次要信息，支持长按。 */
    @Composable
    private fun FileRow(
        name: String,
        detail: String,
        isDir: Boolean = false,
        onClick: () -> Unit,
        onLongClick: (() -> Unit)? = null
    ) {
        val scheme = MaterialTheme.colorScheme
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .clip(RoundedCornerShape(50))
                .background(scheme.surfaceContainerHigh)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface
            )
            Text(
                detail,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = if (isDir) scheme.primary else scheme.onSurfaceVariant
            )
        }
    }

    // ---------- 脚本管理 ----------

    @Composable
    private fun ScriptsScreen() {
        val scheme = MaterialTheme.colorScheme
        BackHandler {
            when {
                scriptToDelete.value != null -> scriptToDelete.value = null
                scriptMode.value != 0 -> scriptMode.value = 0
                else -> scriptsOpen.value = false
            }
        }
        val listState = rememberScalingLazyListState()
        Box(Modifier.fillMaxSize().background(scheme.background)) {
            ScreenScaffold(
                scrollInfoProvider = ScrollInfoProvider(listState),
                scrollIndicator = { ScrollIndicator(listState) }
            ) { contentPadding ->
                ScalingLazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    item { ListHeader { Text(stringResource(R.string.scripts)) } }
                    when (scriptMode.value) {
                        0 -> {
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    CompactButton(onClick = { scriptMode.value = 1 }) {
                                        Text(stringResource(R.string.script_add_url), maxLines = 1)
                                    }
                                    CompactButton(onClick = { pickScriptFile() }) {
                                        Text(stringResource(R.string.script_add_file), maxLines = 1)
                                    }
                                    CompactButton(onClick = { scriptMode.value = 2 }) {
                                        Text(stringResource(R.string.script_add_text), maxLines = 1)
                                    }
                                }
                            }
                            if (scripts.isEmpty()) {
                                item {
                                    Text(
                                        stringResource(R.string.script_empty),
                                        style = MaterialTheme.typography.bodySmall,
                                        textAlign = TextAlign.Center,
                                        color = scheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                items(scripts.size) { i -> ScriptItem(scripts[i]) }
                            }
                            item {
                                CompactButton(onClick = { scriptsOpen.value = false }) {
                                    Text(stringResource(R.string.done), maxLines = 1)
                                }
                            }
                        }
                        1 -> {
                            item {
                                Text(
                                    stringResource(R.string.script_url_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                            item { ScriptField(scriptUrlInput, stringResource(R.string.script_url_hint)) }
                            item { AddCancelRow(onAdd = { addScriptFromUrl() }) }
                        }
                        else -> {
                            item {
                                ScriptField(
                                    scriptNameInput,
                                    stringResource(R.string.script_name_hint)
                                )
                            }
                            item {
                                ScriptField(
                                    scriptCodeInput,
                                    stringResource(R.string.script_code_hint),
                                    singleLine = false
                                )
                            }
                            item { AddCancelRow(onAdd = { addScriptFromText() }) }
                        }
                    }
                }
            }
        }
        scriptToDelete.value?.let { s ->
            ConfirmOverlay(
                title = stringResource(R.string.script_delete_title),
                desc = s.name,
                onCancel = { scriptToDelete.value = null },
                onConfirm = {
                    scriptToDelete.value = null
                    ScriptStore.remove(s.id)
                    refreshScripts()
                    toast(getString(R.string.deleted))
                }
            )
        }
    }

    @Composable
    private fun ScriptItem(script: UserScript) {
        val scheme = MaterialTheme.colorScheme
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                script.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactButton(onClick = {
                    ScriptStore.setEnabled(script.id, !script.enabled)
                    refreshScripts()
                    toast(
                        getString(
                            if (!script.enabled) R.string.script_on else R.string.script_off
                        )
                    )
                }) {
                    Text(
                        stringResource(
                            if (script.enabled) R.string.script_disable else R.string.script_enable
                        ),
                        maxLines = 1
                    )
                }
                CompactButton(onClick = { scriptToDelete.value = script }) {
                    Text(stringResource(R.string.delete), maxLines = 1)
                }
            }
        }
    }

    @Composable
    private fun AddCancelRow(onAdd: () -> Unit) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactButton(onClick = onAdd) {
                Text(stringResource(R.string.add), maxLines = 1)
            }
            CompactButton(onClick = { scriptMode.value = 0 }) {
                Text(stringResource(R.string.cancel), maxLines = 1)
            }
        }
    }

    @Composable
    private fun ScriptField(
        value: androidx.compose.runtime.MutableState<String>,
        hint: String,
        singleLine: Boolean = true
    ) {
        TextField(
            value = value.value,
            onValueChange = { value.value = it },
            singleLine = singleLine,
            placeholder = { Text(hint, style = MaterialTheme.typography.bodySmall) },
            textStyle = MaterialTheme.typography.bodySmall,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(if (singleLine) 52.dp else 92.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.White,
                unfocusedContainerColor = Color.White,
                focusedTextColor = Color.Black,
                unfocusedTextColor = Color.Black,
                cursorColor = Color.Black,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedPlaceholderColor = Color(0xFF7A7A7A),
                unfocusedPlaceholderColor = Color(0xFF7A7A7A)
            )
        )
    }

    // ---------- 搜索引擎 ----------

    /** 引擎管理页：点按切换、长按删除、可添加自定义、可恢复预置。 */
    @Composable
    private fun EnginesScreen() {
        val scheme = MaterialTheme.colorScheme
        BackHandler {
            when {
                engineToDelete.value != null -> engineToDelete.value = null
                engineMode.value != 0 -> engineMode.value = 0
                else -> enginesOpen.value = false
            }
        }
        val listState = rememberScalingLazyListState()
        Box(Modifier.fillMaxSize().background(scheme.background)) {
            ScreenScaffold(
                scrollInfoProvider = ScrollInfoProvider(listState),
                scrollIndicator = { ScrollIndicator(listState) }
            ) { contentPadding ->
                ScalingLazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    item { ListHeader { Text(stringResource(R.string.search_engine)) } }
                    if (engineMode.value == 0) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                CompactButton(onClick = { engineMode.value = 1 }) {
                                    Text(stringResource(R.string.engine_add), maxLines = 1)
                                }
                                CompactButton(onClick = { restoreEngines() }) {
                                    Text(stringResource(R.string.engine_restore), maxLines = 1)
                                }
                            }
                        }
                        items(engines.size) { i ->
                            val e = engines[i]
                            val selected = e.id == currentEngineId.value
                            LongPressButton(
                                text = (if (selected) "✓ " else "") + e.name,
                                sub = stringResource(
                                    if (e.builtin) R.string.engine_builtin else R.string.engine_custom
                                ),
                                onClick = { pickEngine(e) },
                                onLongClick = { engineToDelete.value = e }
                            )
                        }
                        item {
                            Text(
                                stringResource(R.string.engine_quick_hint),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center,
                                color = scheme.onSurfaceVariant
                            )
                        }
                        item {
                            CompactButton(onClick = { enginesOpen.value = false }) {
                                Text(stringResource(R.string.done), maxLines = 1)
                            }
                        }
                    } else {
                        item {
                            ScriptField(engineNameInput, stringResource(R.string.engine_name_hint))
                        }
                        item {
                            ScriptField(engineUrlInput, stringResource(R.string.engine_url_hint))
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CompactButton(onClick = { addEngine() }) {
                                    Text(stringResource(R.string.add), maxLines = 1)
                                }
                                CompactButton(onClick = { engineMode.value = 0 }) {
                                    Text(stringResource(R.string.cancel), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
        engineToDelete.value?.let { e ->
            ConfirmOverlay(
                title = stringResource(R.string.engine_delete_title),
                desc = e.name,
                onCancel = { engineToDelete.value = null },
                onConfirm = {
                    engineToDelete.value = null
                    SearchEngines.remove(e)
                    refreshEngines()
                    toast(getString(R.string.deleted))
                }
            )
        }
    }

    /** 长按放大镜弹出的快捷切换面板：圆屏上直接列出现有引擎。 */
    @Composable
    private fun EnginePicker() {
        BackHandler { enginePickerOpen.value = false }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center
        ) {
            val listState = rememberScalingLazyListState()
            Box(
                modifier = Modifier
                    .fillMaxSize(0.94f)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF2B2B2B))
            ) {
                ScalingLazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 10.dp,
                        vertical = 14.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    item {
                        Text(
                            stringResource(R.string.search_engine),
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White
                        )
                    }
                    items(engines.size) { i ->
                        val e = engines[i]
                        val selected = e.id == currentEngineId.value
                        Button(
                            onClick = { pickEngine(e) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                (if (selected) "✓ " else "") + e.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    item {
                        CompactButton(onClick = { enginePickerOpen.value = false }) {
                            Text(stringResource(R.string.find_close), maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    /** 人类可读的文件大小。 */
    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "${bytes} B"
        bytes < 1024 * 1024 -> String.format("%.0f KB", bytes / 1024f)
        bytes < 1024L * 1024 * 1024 -> String.format("%.1f MB", bytes / (1024f * 1024f))
        else -> String.format("%.2f GB", bytes / (1024f * 1024f * 1024f))
    }

    /** 单个下载任务卡片：文件名 + 进度条 + 状态 + 操作按钮；完成后点击打开、长按删除。 */
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Composable
    private fun DownloadTaskItem(task: DownloadInfo) {
        val scheme = MaterialTheme.colorScheme
        val done = task.status == DownloadStatus.COMPLETED
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
        ) {
            Text(
                task.fileName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .combinedClickable(
                        enabled = done,
                        onClick = { openDownloadedFile(task.path) },
                        onLongClick = { downloadToDelete.value = task.path }
                    )
                    .padding(vertical = 4.dp),
                textAlign = TextAlign.Center
            )
            androidx.compose.material3.LinearProgressIndicator(
                progress = { task.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = scheme.primary,
                trackColor = scheme.surfaceContainerHigh
            )
            Text(
                buildString {
                    append(
                        when (task.status) {
                            DownloadStatus.COMPLETED -> getString(R.string.download_done)
                            DownloadStatus.FAILED -> getString(R.string.download_failed) + ": ${task.error ?: ""}"
                            DownloadStatus.PAUSED -> getString(R.string.download_paused)
                            DownloadStatus.DOWNLOADING -> getString(R.string.download_running) +
                                " ${(task.progress * 100).toInt()}%"
                            DownloadStatus.IDLE -> ""
                        }
                    )
                    if (task.totalSize > 0) append(" · ").append(formatSize(task.totalSize))
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (task.status == DownloadStatus.FAILED) scheme.error else scheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (task.status) {
                    DownloadStatus.DOWNLOADING -> CompactButton(onClick = { DownloadEngine.pause(task.id) }) {
                        Text(stringResource(R.string.download_pause))
                    }
                    DownloadStatus.PAUSED -> CompactButton(onClick = { DownloadEngine.resume(task.id) }) {
                        Text(stringResource(R.string.download_resume))
                    }
                    DownloadStatus.FAILED -> CompactButton(onClick = { DownloadEngine.retry(task.id) }) {
                        Text(stringResource(R.string.download_retry))
                    }
                    else -> {}
                }
                // 已完成的文件不显示「取消」：点名字打开、长按删除
                if (!done) {
                    CompactButton(onClick = { DownloadEngine.cancel(task.id) }) {
                        Text(stringResource(R.string.download_cancel))
                    }
                }
            }
        }
    }

    /** 主题色色板圆形按钮：null 表示默认中性主题。 */
    @Composable
    private fun ThemeSwatch(color: Color?, selected: Boolean) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(color ?: MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) Color.White else MaterialTheme.colorScheme.outlineVariant,
                    shape = androidx.compose.foundation.shape.CircleShape
                )
                .clickable {
                    val seed = color?.toArgb() ?: 0
                    themeSeed.value = seed
                    prefs.edit().putInt(KEY_THEME_SEED, seed).apply()
                },
            contentAlignment = Alignment.Center
        ) {
            if (color == null) {
                Text(
                    stringResource(R.string.theme_default),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 8.sp,
                    lineHeight = 9.sp,
                    maxLines = 1
                )
            }
        }
    }

    /**
     * 浏览网页的 [ScrollInfoProvider]：手指/表冠滚动中 anchor 返回 NaN，
     * 让 [ScreenScaffold] 注册给 [AppScaffold] 的时钟自动滑走；停止滚动后恢复显示。
     * 菜单打开时同样隐藏时钟。与首页翻页时钟完全同一套库机制。
     */
    @Composable
    private fun rememberWebScrollInfo(): ScrollInfoProvider =
        remember {
            object : ScrollInfoProvider {
                override val isScrollAwayValid: Boolean get() = true
                override val isScrollable: Boolean get() = true
                override val isScrollInProgress: Boolean get() = webScrolling.value || menuOpen.value
                override val anchorItemOffset: Float
                    get() = if (webScrolling.value || menuOpen.value) Float.NaN else 0f
                override val lastItemOffset: Float get() = 0f
            }
        }

    /** 浏览页：GeckoView 放在 ScreenScaffold 内容层内（避免被挡住触摸），时钟由注册机制驱动。 */
    @Composable
    private fun BrowsingScreen() {
        ScreenScaffold(
            scrollInfoProvider = rememberWebScrollInfo(),
            scrollIndicator = null
        ) { _ ->
            // 不加 padding：网页铺满圆形屏幕，避免出现方形黑边；时钟悬浮在上并自动隐藏
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { geckoView },
                    modifier = Modifier.fillMaxSize()
                )
                BrowsingOverlay()
                WebScrollBar()
                if (findOpen.value) FindBar()
                if (menuOpen.value) {
                    if (tabsOpen.value) TabSwitcher() else BrowsingMenu()
                }
                // HUD 放最后：菜单打开时调缩放也能看到百分比
                ZoomHud()
            }
        }
    }

    /**
     * 网页滚动指示条：贴圆屏右缘的一段弧，**固定在屏幕上**（不随页面滚动移动）。
     * 位置由原生 [GeckoSession.ScrollDelegate] + 页面尺寸驱动，不是页面内的 DOM 元素。
     */
    @Composable
    private fun WebScrollBar() {
        val scrollable = docHeight.value > viewportHeight.value + 8
        if (!scrollable) return
        val progress = scrollProgress.value.coerceIn(0f, 1f)
        val thumbF = thumbFraction.value.coerceIn(0.05f, 1f)
        val active by animateFloatAsState(
            targetValue = if (webScrolling.value) 1f else 0f,
            animationSpec = tween(260),
            label = "webScrollBarAlpha"
        )
        // 与历史/收藏页的原生 ScrollIndicator 同款：只有一根圆角短条，没有轨道
        val fg = MaterialTheme.colorScheme.onSurface
        val halo = Color.Black.copy(alpha = 0.45f)
        val totalSweep = 56f
        val start = -totalSweep / 2f
        val thumbSweep = (totalSweep * thumbF).coerceIn(10f, totalSweep)
        val thumbStart = start + (totalSweep - thumbSweep) * progress

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = active }
                .drawBehind {
                    val radius = size.minDimension / 2f - 9.dp.toPx()
                    val topLeft = androidx.compose.ui.geometry.Offset(
                        size.width / 2f - radius,
                        size.height / 2f - radius
                    )
                    val arcSize = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f)
                    // 滑块加深色描边：白色滑块叠在任意背景上都清晰
                    drawArc(
                        color = halo,
                        startAngle = thumbStart,
                        sweepAngle = thumbSweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 9.dp.toPx(),
                            cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    )
                    // 滑块
                    drawArc(
                        color = fg,
                        startAngle = thumbStart,
                        sweepAngle = thumbSweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 4.dp.toPx(),
                            cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    )
                }
        )
    }

    /** 缩放百分比 HUD：只在调整缩放时短暂出现，居中显示。 */
    @Composable
    private fun ZoomHud() {
        val alpha by animateFloatAsState(
            targetValue = if (zoomHudVisible.value) 1f else 0f,
            animationSpec = tween(180),
            label = "zoomHud"
        )
        if (alpha < 0.01f) return
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .graphicsLayer { this.alpha = alpha }
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    "${(zoomLevel.value * 100).toInt()}%",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }

    /** 浏览菜单：模糊页面截图做背景，网址跑马灯 + 后退/前进/收藏/分享 + 表冠模式切换。 */
    @Composable
    private fun BrowsingMenu() {
        val scheme = MaterialTheme.colorScheme
        // 从搜索页呼出时没有当前网页：只保留不依赖网页的入口（页面管理 / 隐身 / 下载 / 表冠）
        val onHome = page.value != Page.BROWSING
        Box(modifier = Modifier.fillMaxSize()) {
            // 背景：当前页面截图（已高斯模糊）+ 轻度压暗
            val snapshot = menuSnapshot.value
            if (snapshot != null) {
                Image(
                    painter = BitmapPainter(snapshot),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(14.dp)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.22f))
            )
            // 拦截层：吃掉所有触摸防止误触网页；轻点空白处关闭菜单（按钮点击不算）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var tapOnScrim = !down.isConsumed
                            val downPos = down.position
                            do {
                                val event = awaitPointerEvent()
                                if (tapOnScrim && event.changes.any { it.positionChanged() }) {
                                    tapOnScrim = false
                                }
                                event.changes.forEach { it.consume() }
                            } while (event.changes.any { it.pressed })
                            if (tapOnScrim) closeMenu()
                        }
                    }
            )
            // 内容：可滚动列表（ScalingLazyColumn，边缘自动缩放）；紧凑排布，两屏内可看全
            val listState = rememberScalingLazyListState()
            ScalingLazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 20.dp, vertical = 34.dp
                ),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                autoCentering = androidx.wear.compose.foundation.lazy.AutoCenteringParams()
            ) {
                item { MarqueeUrl(url = currentUrl ?: "") }
                if (!onHome) item {
                    // 四个圆形图标按钮放一行，横向刚好放得下，不再拆两行
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        MenuIconButton(
                            Icons.Filled.ArrowBack,
                            enabled = canGoBack.value,
                            contentDescription = stringResource(R.string.cd_back)
                        ) {
                            session.goBack()
                        }
                        MenuIconButton(
                            Icons.Filled.ArrowForward,
                            enabled = canGoForward.value,
                            contentDescription = stringResource(R.string.cd_forward)
                        ) {
                            session.goForward()
                        }
                        MenuIconButton(
                            if (bookmarked.value) Icons.Filled.Star else Icons.Outlined.Star,
                            enabled = (currentUrl != null),
                            contentDescription = stringResource(R.string.menu_bookmark_add)
                        ) {
                            addBookmark()
                        }
                        MenuIconButton(
                            Icons.Filled.Share,
                            enabled = (currentUrl != null),
                            contentDescription = stringResource(R.string.share)
                        ) {
                            shareCurrentUrl()
                        }
                    }
                }
                item {
                    // 第二排图标：页面管理 / 隐身 / 缩小 / 放大
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        MenuCircle(onClick = { openTabsPage() }) {
                            Icon(
                                Icons.Filled.List,
                                contentDescription = stringResource(R.string.cd_tabs),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        MenuCircle(
                            onClick = { toggleIncognito() },
                            container = if (incognito.value) MaterialTheme.colorScheme.tertiaryContainer
                            else MaterialTheme.colorScheme.primary,
                            content = if (incognito.value) MaterialTheme.colorScheme.onTertiaryContainer
                            else MaterialTheme.colorScheme.onPrimary
                        ) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = stringResource(R.string.cd_incognito),
                                tint = if (incognito.value) MaterialTheme.colorScheme.onTertiaryContainer
                                else MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        if (!onHome) {
                            MenuCircle(onClick = { changeZoom(-ZOOM_STEP) }) {
                                Text(
                                    "-",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                            MenuCircle(onClick = { changeZoom(ZOOM_STEP) }) {
                                Text(
                                    "+",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }
                }
                if (!onHome) item {
                    // 第三排：回主页 / 页内查找 / 保存网页 / 页面源码
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        MenuCircle(onClick = { closeMenu(); goAppHome() }) {
                            Icon(
                                Icons.Filled.Home,
                                contentDescription = stringResource(R.string.cd_home_page),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        MenuCircle(onClick = { openFindBar() }) {
                            Icon(
                                Icons.Filled.Search,
                                contentDescription = stringResource(R.string.cd_find),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        MenuCircle(onClick = { closeMenu(); savePage() }) {
                            CircleGlyph("存")
                        }
                        MenuCircle(onClick = { closeMenu(); openSource() }) {
                            CircleGlyph("源")
                        }
                    }
                }
                item {
                    // 第四排：看图 / 阅读 / 下载 / 资源嗅探（没有网页时只留下载）
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (!onHome) {
                            MenuCircle(onClick = { closeMenu(); openGallery() }) {
                                CircleGlyph("图")
                            }
                            MenuCircle(
                                onClick = { closeMenu(); toggleReader() },
                                container = if (readerOn.value) MaterialTheme.colorScheme.tertiaryContainer
                                else MaterialTheme.colorScheme.primary,
                                content = if (readerOn.value) MaterialTheme.colorScheme.onTertiaryContainer
                                else MaterialTheme.colorScheme.onPrimary
                            ) {
                                CircleGlyph(
                                    "读",
                                    color = if (readerOn.value) MaterialTheme.colorScheme.onTertiaryContainer
                                    else MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                        MenuCircle(onClick = { closeMenu(); showDownloadsPage() }) {
                            CircleGlyph("下")
                        }
                        if (!onHome) {
                            MenuCircle(onClick = { sniffAndShow() }) {
                                CircleGlyph("嗅")
                            }
                        }
                    }
                }
                item {
                    CompactButton(onClick = {
                        crownZoom.value = !crownZoom.value
                        prefs.edit().putBoolean(KEY_CROWN_ZOOM, crownZoom.value).apply()
                    }) {
                        Text(
                            stringResource(if (crownZoom.value) R.string.crown_zoom else R.string.crown_scroll),
                            maxLines = 1
                        )
                    }
                }
            }
            ScrollIndicator(listState)
        }
    }

    /**
     * 页面（标签）管理：可滚动的两列小圆，顶部一个＋新建；
     * 点击切换，长按删除并二次确认。
     */
    @Composable
    private fun TabSwitcher() {
        Box(modifier = Modifier.fillMaxSize()) {
            // 不透明底：从首页打开时避免把搜索框透出来
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            )
            val snapshot = menuSnapshot.value
            if (snapshot != null) {
                Image(
                    painter = BitmapPainter(snapshot),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(18.dp)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.62f))
            )
            // 点空白处返回菜单；只在拖动时消费事件，避免干扰按钮点击和长按
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var tap = !down.isConsumed
                            do {
                                val e = awaitPointerEvent()
                                if (e.changes.any { it.positionChanged() }) {
                                    tap = false
                                    e.changes.forEach { it.consume() }
                                }
                            } while (e.changes.any { it.pressed })
                            if (tap) tabsOpen.value = false
                        }
                    }
            )

            val revision = tabsRevision.value // 订阅标签属性变化
            val listState = rememberScalingLazyListState()
            ScalingLazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 16.dp, vertical = 42.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                item {
                    // 顶部：新建页面
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable {
                                android.util.Log.i("TENG", "plus tapped")
                                newTab()
                                tabsOpen.value = false
                                closeMenu()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "＋",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
                items((tabs.size + 1) / 2) { row ->
                    @Suppress("UNUSED_EXPRESSION") revision
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TabCircle(tabs[row * 2], row * 2)
                        if (row * 2 + 1 < tabs.size) TabCircle(tabs[row * 2 + 1], row * 2 + 1)
                    }
                }
            }

            tabToDelete.value?.let { DeleteTabConfirm(it) }
        }
    }

    /** 单个页面：小圆 + 域名；点击打开，长按删除。 */
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Composable
    private fun TabCircle(tab: BrowserTab, index: Int) {
        val active = index == activeTab.value
        val host = hostOf(tab.url.ifEmpty { "新页面" })
        val thumb = tab.thumbnail
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(78.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(
                        if (active) MaterialTheme.colorScheme.primary
                        else Color.White.copy(alpha = 0.88f)
                    )
                    .then(
                        if (active) Modifier.border(
                            2.dp, MaterialTheme.colorScheme.primary,
                            androidx.compose.foundation.shape.CircleShape
                        ) else Modifier
                    )
                    .combinedClickable(
                        onClick = {
                            switchTab(index)
                            tabsOpen.value = false
                            closeMenu()
                        },
                        onLongClick = { tabToDelete.value = tab }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (thumb != null) {
                    // 有截图：显示页面缩略图
                    Image(
                        painter = BitmapPainter(thumb),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        host.take(1).uppercase(),
                        style = MaterialTheme.typography.titleLarge,
                        color = if (active) MaterialTheme.colorScheme.onPrimary else Color.Black
                    )
                }
            }
            Text(
                host,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.85f)
            )
        }
    }

    /** 删除页面二次确认。 */
    @Composable
    private fun DeleteTabConfirm(tab: BrowserTab) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF2B2B2B))
                    .padding(horizontal = 12.dp, vertical = 14.dp)
            ) {
                Text(
                    stringResource(R.string.tab_delete_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.tab_delete_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(0.8f)
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactButton(onClick = { tabToDelete.value = null }) {
                        Text(stringResource(R.string.cancel), maxLines = 1)
                    }
                    CompactButton(onClick = {
                        val i = tabs.indexOf(tab)
                        tabToDelete.value = null
                        if (i >= 0) closeTab(i)
                    }) {
                        Text(stringResource(R.string.delete), maxLines = 1)
                    }
                }
            }
        }
    }

    /** 菜单里的圆形图标按钮（可自定义内容，尺寸与 IconButton 一致）。 */
    @Composable
    private fun MenuCircle(
        onClick: () -> Unit,
        enabled: Boolean = true,
        container: Color = MaterialTheme.colorScheme.primary,
        content: Color = MaterialTheme.colorScheme.onPrimary,
        child: @Composable () -> Unit
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(40.dp),
            colors = androidx.compose.material3.IconButtonDefaults.iconButtonColors(
                containerColor = container,
                contentColor = content,
                disabledContainerColor = Color(0xFFD5D5D5),
                disabledContentColor = Color(0xFF8A8A8A)
            )
        ) { child() }
    }

    /** 圆形按钮里的单字图标（图标库没有对应图标时用文字，表盘上更直观）。 */
    @Composable
    private fun CircleGlyph(text: String, color: Color = MaterialTheme.colorScheme.onPrimary) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = color, fontSize = 15.sp)
    }

    @Composable
    private fun MenuIconButton(
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        enabled: Boolean,
        contentDescription: String,
        tint: Color = Color.Unspecified,
        onClick: () -> Unit
    ) {
        androidx.compose.material3.IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(40.dp),
            colors = androidx.compose.material3.IconButtonDefaults.iconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                // 不可用：淡灰底 + 中灰图标，不再是一片死黑
                disabledContainerColor = Color(0xFFD5D5D5),
                disabledContentColor = Color(0xFF8A8A8A)
            )
        ) {
            Icon(icon, contentDescription = contentDescription, tint = tint,
                modifier = Modifier.size(22.dp))
        }
    }

    /** 网址显示：短网址居中静态显示，长网址自动滚动，不超出屏幕。 */
    @Composable
    private fun MarqueeUrl(url: String) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                // 白底黑字：在任何模糊背景上都清晰
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            val density = LocalDensity.current
            val containerPx = with(density) { maxWidth.toPx() }
            val textMeasurer = rememberTextMeasurer()
            val urlStyle = MaterialTheme.typography.bodyMedium
            val layout = remember(url, urlStyle) {
                textMeasurer.measure(
                    text = AnnotatedString(url),
                    style = urlStyle,
                    maxLines = 1,
                    softWrap = false,
                    constraints = Constraints()
                )
            }
            if (layout.size.width > containerPx) {
                Text(
                    url,
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.Black,
                    modifier = Modifier
                        .fillMaxWidth()
                        .basicMarquee(iterations = Int.MAX_VALUE)
                )
            } else {
                Text(
                    url,
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.Black
                )
            }
        }
    }

    @Composable
    private fun BrowsingOverlay() {
        Box(modifier = Modifier.fillMaxSize()) {
            if (loading.value) {
                CircularProgressIndicator(
                    progress = { progress.value },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    startAngle = 292f,
                    endAngle = 248f,
                    strokeWidth = 6.dp
                )
            }
        }
    }

    @Composable
    private fun ErrorScreen() {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            TransformingLazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                item {
                    Text(
                        errorText.value,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                item {
                    Button(onClick = { currentUrl?.let(::loadUrl) ?: showHome() }) {
                        Text(stringResource(R.string.retry))
                    }
                }
            }
        }
    }

    // ---------- 逻辑 ----------

    private fun loadList(key: String): List<String> =
        prefs.getString(key, "")!!.split('\n').filter { it.isNotBlank() }

    private fun saveList(key: String, list: List<String>) {
        prefs.edit().putString(key, list.joinToString("\n")).apply()
    }

    private fun hostOf(url: String): String = runCatching {
        URI(url).host?.removePrefix("www.") ?: url
    }.getOrDefault(url)

    private fun navigateTo(input: String) {
        val url = UrlUtils.normalize(input)
        if (url == null) showHome() else loadUrl(url)
    }

    private fun loadUrl(url: String) {
        currentUrl = url
        addressInput.value = url
        page.value = Page.BROWSING
        errorText.value = ""
        loading.value = true
        progress.value = 0f
        if (!isNetworkAvailable()) {
            showError(getString(R.string.no_network))
            return
        }
        session.loadUri(url)
    }

    private fun showHome() {
        session.stop()
        page.value = Page.HOME
        addressInput.value = ""
        errorText.value = ""
        loading.value = false
        currentUrl = null
        menuOpen.value = false
        webScrollIdleJob?.cancel()
        webScrolling.value = false
        goToPage(0)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("text", text))
    }

    /** 回到应用主页（搜索页），当前页面留在「页面」列表里可随时切回。 */
    private fun goAppHome() {
        showHome()
    }

    /** 直接跳到下载页（分栏 0 文件 / 1 网页）。 */
    private fun showDownloadsPage() {
        if (page.value == Page.BROWSING) page.value = Page.HOME
        goToPage(2)
    }

    /** 嗅探当前页资源，然后跳到下载页查看结果。 */
    private fun sniffAndShow() {
        sniffResources()
        closeMenu()
        downloadsTab.value = 0
        if (page.value == Page.BROWSING) page.value = Page.HOME
        goToPage(2)
    }

    private fun startSniffed(res: SniffedResource) {
        val info = DownloadEngine.start(res.url, res.name)
        toast("${getString(R.string.download_started)}: ${info.fileName}")
    }

    // ---------- 页内查找 ----------

    private fun openFindBar() {
        closeMenu()
        findQuery.value = ""
        findCurrent.value = 0
        findTotal.value = 0
        findOpen.value = true
        runCatching { session.finder.setDisplayFlags(GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL) }
    }

    private fun closeFindBar() {
        findOpen.value = false
        findQuery.value = ""
        findCurrent.value = 0
        findTotal.value = 0
        runCatching { session.finder.clear() }
    }

    /**
     * 执行一次查找。同一个关键词再次调用就是「下一个」，
     * 高亮由 GeckoView 原生 finder 负责（不需要自己改 DOM）。
     */
    private fun runFind(forward: Boolean) {
        val q = findQuery.value.trim()
        val s = tabs.getOrNull(activeTab.value)?.session ?: return
        if (q.isEmpty()) {
            runCatching { s.finder.clear() }
            findCurrent.value = 0
            findTotal.value = 0
            return
        }
        try {
            s.finder.setDisplayFlags(GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL)
            val flags = if (forward) GeckoSession.FINDER_FIND_FORWARD
            else GeckoSession.FINDER_FIND_BACKWARDS
            s.finder.find(q, flags)?.accept { result ->
                val r = result
                mainScope.launch {
                    findCurrent.value = r?.current ?: 0
                    findTotal.value = r?.total ?: 0
                }
            }
        } catch (_: Exception) { }
    }

    // ---------- 保存网页 / 源码 / 看图 / 阅读 ----------

    private fun savePage() {
        if (page.value != Page.BROWSING) return
        injectJs(WebTools.saveJs)
        toast(getString(R.string.save_page_saving))
    }

    private fun openSource() {
        if (page.value != Page.BROWSING) return
        sourceText.value = getString(R.string.source_loading)
        sourceOpen.value = true
        injectJs(WebTools.sourceJs)
    }

    private fun openGallery() {
        if (page.value != Page.BROWSING) return
        galleryImages.clear()
        galleryThumbs.clear()
        injectJs(WebTools.imagesJs)
    }

    private fun toggleReader() {
        if (page.value != Page.BROWSING) return
        if (readerOn.value) {
            // 退出阅读模式：重新加载原页（DOM 已被改写，只能重载还原）
            val url = currentUrl
            readerOn.value = false
            if (url != null) loadUrl(url) else showHome()
        } else {
            injectJs(WebTools.readerJs)
            toast(getString(R.string.reader_loading))
        }
    }

    /** 用本地回环服务打开保存的网页。 */
    private fun openSavedPage(p: SavedPage) {
        val url = LocalPageServer.urlFor(SavedPages.dir(), SavedPages.localPathOf(p))
        if (url == null) toast(getString(R.string.save_page_failed)) else loadUrl(url)
    }

    private fun openImageInTab(url: String) {
        previewImage.value = null
        galleryOpen.value = false
        newTab()
        loadUrl(url)
    }

    /** 打开已下载的文件（交给系统找能处理它的应用）。 */
    private fun openDownloadedFile(path: String) {
        val file = File(path)
        if (!file.exists()) {
            toast(getString(R.string.file_missing))
            return
        }
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.fileprovider", file
            )
            val ext = file.extension.lowercase()
            val mime = android.webkit.MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(ext) ?: "*/*"
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (_: Exception) {
            try {
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    this, "$packageName.fileprovider", file
                )
                startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("*/*")
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        getString(R.string.share)
                    )
                )
            } catch (_: Exception) {
                toast(getString(R.string.file_open_none))
            }
        }
    }

    /** 异步解码一张图片，缩到 160px 左右，手表内存扛得住。 */
    private suspend fun decodeImage(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 15000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) GeckoView")
            val bytes = conn.inputStream.use { input ->
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(32 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    total += n
                    if (total > 6 * 1024 * 1024) break   // 单张 6MB 上限
                    buf.write(chunk, 0, n)
                }
                buf.toByteArray()
            }
            conn.disconnect()
            if (bytes.isEmpty()) return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 160 || bounds.outHeight / (sample * 2) >= 160) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
        }.getOrNull()
    }

    // ---------- 脚本管理 ----------

    private fun refreshScripts() {
        scripts.clear()
        scripts.addAll(ScriptStore.list())
    }

    private fun openScripts() {
        refreshScripts()
        scriptMode.value = 0
        scriptsOpen.value = true
    }

    /** 挑脚本文件：同样走内置文件管理器（手表上没有系统文件选择器）。 */
    private fun pickScriptFile() {
        openFiles(FilePick.SCRIPT)
    }

    // ---------- 搜索引擎 ----------

    private fun refreshEngines() {
        engines.clear()
        engines.addAll(SearchEngines.all())
        currentEngineId.value = SearchEngines.current().id
    }

    private fun openEngines() {
        refreshEngines()
        engineMode.value = 0
        enginesOpen.value = true
    }

    private fun openEnginePicker() {
        refreshEngines()
        enginePickerOpen.value = true
    }

    /** 切换当前引擎；顺手关掉快捷面板（从管理页点选时无副作用）。 */
    private fun pickEngine(engine: SearchEngine) {
        SearchEngines.select(engine.id)
        refreshEngines()
        enginePickerOpen.value = false
        toast(getString(R.string.engine_switched, engine.name))
    }

    private fun addEngine() {
        val engine = SearchEngines.add(engineNameInput.value, engineUrlInput.value)
        if (engine == null) {
            toast(getString(R.string.engine_add_failed))
            return
        }
        SearchEngines.select(engine.id)
        engineNameInput.value = ""
        engineUrlInput.value = ""
        engineMode.value = 0
        refreshEngines()
        toast(getString(R.string.engine_added, engine.name))
    }

    private fun restoreEngines() {
        SearchEngines.restoreDefaults()
        refreshEngines()
        toast(getString(R.string.engine_restored))
    }

    private fun addScriptFromUrl() {
        val url = scriptUrlInput.value.trim()
        if (url.isEmpty() || scriptBusy.value) return
        scriptBusy.value = true
        mainScope.launch {
            val code = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 15000
                    conn.readTimeout = 20000
                    conn.instanceFollowRedirects = true
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) GeckoView")
                    conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                }.getOrNull()
            }
            scriptBusy.value = false
            if (code.isNullOrBlank()) {
                toast(getString(R.string.script_failed))
            } else {
                ScriptStore.add("", code.take(512_000), url)
                refreshScripts()
                scriptUrlInput.value = ""
                scriptMode.value = 0
                toast(getString(R.string.script_added))
            }
        }
    }

    private fun addScriptFromText() {
        val code = scriptCodeInput.value.trim()
        if (code.isEmpty()) return
        ScriptStore.add(scriptNameInput.value, code, "text")
        refreshScripts()
        scriptNameInput.value = ""
        scriptCodeInput.value = ""
        scriptMode.value = 0
        toast(getString(R.string.script_added))
    }

    // ---------- 浏览菜单 ----------

    /** 打开菜单：对 GeckoView 的 Surface 直接截图并高斯模糊，完成后再显示菜单。 */
    private fun openMenu() {
        tabsOpen.value = false
        if (findOpen.value) closeFindBar()
        // 搜索页没有网页画面可截图，直接用纯色底
        if (page.value != Page.BROWSING) {
            menuSnapshot.value = null
            menuOpen.value = true
            return
        }
        try {
            val surface = findSurface(geckoView)
            if (surface == null) {
                menuOpen.value = true
                return
            }
            val w = surface.width.coerceAtLeast(1)
            val h = surface.height.coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            when (surface) {
                is android.view.SurfaceView -> PixelCopy.request(surface, bmp, { result ->
                    if (result == PixelCopy.SUCCESS) {
                        menuSnapshot.value = blurBitmap(bmp, 36f).asImageBitmap()
                    }
                    menuOpen.value = true
                }, Handler(Looper.getMainLooper()))
                is android.view.TextureView -> {
                    surface.getBitmap(bmp)
                    menuSnapshot.value = blurBitmap(bmp, 36f).asImageBitmap()
                    menuOpen.value = true
                }
                else -> menuOpen.value = true
            }
        } catch (e: Exception) {
            menuOpen.value = true
        }
    }

    /** 在 GeckoView 内查找承载网页画面的 SurfaceView / TextureView。 */
    private fun findSurface(root: android.view.View): android.view.View? {
        if (root is android.view.SurfaceView || root is android.view.TextureView) return root
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                findSurface(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    /** 对位图做高斯模糊：先高倍降采样再双线性放大（必然生效），再叠加 BlurMaskFilter 增强柔化。 */
    private fun blurBitmap(src: Bitmap, radius: Float): Bitmap {
        return try {
            val factor = 16
            val smallW = (src.width / factor).coerceAtLeast(1)
            val smallH = (src.height / factor).coerceAtLeast(1)
            val small = Bitmap.createScaledBitmap(src, smallW, smallH, true)
            val up = Bitmap.createScaledBitmap(small, src.width, src.height, true)
            val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(out)
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                isFilterBitmap = true
                maskFilter = android.graphics.BlurMaskFilter(
                    radius, android.graphics.BlurMaskFilter.Blur.NORMAL
                )
            }
            canvas.drawBitmap(up, 0f, 0f, paint)
            out
        } catch (e: Exception) {
            android.util.Log.d("TW", "blurBitmap ex=${e.message}")
            src
        }
    }

    private fun closeMenu() {
        menuOpen.value = false
        tabsOpen.value = false
        tabToDelete.value = null
        menuSnapshot.value = null
    }

    /** 打开页面管理：先抓一张当前页截图当缩略图。 */
    private fun openTabsPage() {
        captureThumb(tabs.getOrNull(activeTab.value))
        tabsOpen.value = true
    }

    /** 抓当前 GeckoView 画面，存为该标签的缩略图。 */
    private fun captureThumb(tab: BrowserTab?) {
        if (tab == null) return
        try {
            val surface = findSurface(geckoView) ?: return
            val w = surface.width
            val h = surface.height
            if (w <= 0 || h <= 0) return
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            when (surface) {
                is android.view.SurfaceView -> PixelCopy.request(surface, bmp, { r ->
                    if (r == PixelCopy.SUCCESS) tab.thumbnail = bmp.asImageBitmap()
                }, Handler(Looper.getMainLooper()))
                is android.view.TextureView -> {
                    surface.getBitmap(bmp)
                    tab.thumbnail = bmp.asImageBitmap()
                }
            }
        } catch (_: Exception) { }
    }

    /** 隐身模式开关：开启后新产生的历史不写入、不落盘（前进后退不受影响）。 */
    private fun toggleIncognito() {
        incognito.value = !incognito.value
        Toast.makeText(
            this,
            if (incognito.value) R.string.incognito_on else R.string.incognito_off,
            Toast.LENGTH_SHORT
        ).show()
    }

    /** 添加当前页到收藏夹。 */
    private fun addBookmark() {
        val url = currentUrl ?: return
        if (!bookmarks.contains(url)) {
            bookmarks.add(0, url)
            saveList(KEY_BOOKMARKS, bookmarks)
            bookmarked.value = true
            Toast.makeText(this, R.string.bookmark_added, Toast.LENGTH_SHORT).show()
        }
    }

    /** 分享当前网址。 */
    private fun shareCurrentUrl() {
        currentUrl?.let {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, it)
            }
            if (share.resolveActivity(packageManager) != null) {
                startActivity(Intent.createChooser(share, getString(R.string.share)))
            }
        }
    }

    /** 向当前页面注入 JS（javascript: URI 由导航代理放行）。 */
    private fun injectJs(js: String) {
        if (page.value != Page.BROWSING) return
        try {
            session.loadUri("javascript:" + android.net.Uri.encode(js))
        } catch (_: Exception) { }
    }

    /** 触发资源嗅探：先装钩子（页面加载完已装），再让 JS 把结果回传给 Kotlin。 */
    private fun sniffResources() {
        if (page.value != Page.BROWSING) return
        sniffing.value = true
        injectJs(ResourceSniffer.installJs)
        injectJs(ResourceSniffer.reportJs)
        // 兜底：若 prompt 回传失败，2.5 秒后结束等待
        mainScope.launch {
            kotlinx.coroutines.delay(2500)
            sniffing.value = false
        }
    }

    // ---------- 缩放（CSS zoom，可缩到 1 倍以下）----------

    /** 调整缩放：delta 为倍数的增量（如 +0.1 / -0.1）。 */
    private fun changeZoom(delta: Float) {
        if (page.value != Page.BROWSING) return
        currentZoom = (currentZoom + delta).coerceIn(ZOOM_MIN, ZOOM_MAX)
        zoomLevel.value = currentZoom
        injectJs(ResourceSniffer.zoomJs(currentZoom))
        // 缩放后页面尺寸变了，重新量一次（原生滚动条要用）
        mainScope.launch {
            kotlinx.coroutines.delay(120)
            injectJs(ResourceSniffer.metricsJs)
        }
        zoomHudJob?.cancel()
        zoomHudVisible.value = true
        zoomHudJob = mainScope.launch {
            kotlinx.coroutines.delay(900)
            zoomHudVisible.value = false
        }
    }

    // ---------- 滚动指示条数据 ----------

    /** 由 ScrollDelegate / JS metrics 更新滚动进度。 */
    private fun updateScrollProgress(y: Float) {
        val dh = docHeight.value
        val vh = viewportHeight.value
        if (dh <= 0 || vh <= 0) return
        val max = (dh - vh).coerceAtLeast(1).toFloat()
        scrollProgress.value = (y / max).coerceIn(0f, 1f)
        thumbFraction.value = (vh.toFloat() / dh).coerceIn(0.06f, 1f)
    }

    /** 表冠滚动网页：走 GeckoView 原生 PanZoomController，滚轮/表冠都能用。 */
    private fun crownScroll(delta: Float) {
        val px = (delta * CROWN_SCROLL_DP * resources.displayMetrics.density).toDouble()
        try {
            session.panZoomController.scrollBy(
                org.mozilla.geckoview.ScreenLength.zero(),
                org.mozilla.geckoview.ScreenLength.fromPixels(px),
                org.mozilla.geckoview.PanZoomController.SCROLL_BEHAVIOR_SMOOTH
            )
        } catch (_: Exception) { }
        markWebScrolling()
    }

    private fun showError(message: String) {
        errorText.value = message
        loading.value = false
        page.value = Page.ERROR
    }

    private fun toggleDesktopMode() {
        desktopMode.value = !desktopMode.value
        prefs.edit().putBoolean(KEY_DESKTOP, desktopMode.value).apply()
        // 所有标签一起切换 UA / 视口模式
        tabs.forEach { tab ->
            tab.session.settings.setUserAgentMode(
                if (desktopMode.value) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            )
            tab.session.settings.setViewportMode(
                if (desktopMode.value) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
            )
        }
        Toast.makeText(
            this,
            if (desktopMode.value) R.string.desktop_on else R.string.desktop_off,
            Toast.LENGTH_SHORT
        ).show()
        currentUrl?.let(::loadUrl) ?: run { page.value = Page.HOME }
    }

    private fun clearHistory() {
        history.clear()
        saveList(KEY_HISTORY, history)
        Toast.makeText(this, R.string.history_cleared, Toast.LENGTH_SHORT).show()
    }

    // ---------- 内核包 ----------

    /**
     * 内核导入引导 / 管理页。
     * 两种入口：完全没有内核时作为整屏引导（[withBack] = false）；
     * 设置里点「内核」时作为覆盖层（[withBack] = true）。
     */
    @Composable
    private fun KernelSetupScreen(withBack: Boolean = false) {
        val scheme = MaterialTheme.colorScheme
        val stagedKernel = remember { KernelPack.stagedKernel(this) }
        if (withBack) BackHandler { kernelScreenOpen.value = false }
        Box(
            Modifier
                .fillMaxSize()
                .background(scheme.background),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 18.dp)
            ) {
                Text(
                    stringResource(R.string.kernel_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onBackground
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.kernel_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(10.dp))
                when {
                    kernelBusy.value -> {
                        CircularProgressIndicator()
                        Text(
                            kernelMessage.value.ifEmpty { stringResource(R.string.kernel_installing) },
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                    kernelReady.value -> Button(onClick = { kernelScreenOpen.value = false }) {
                        Text(stringResource(R.string.kernel_ready), maxLines = 1)
                    }
                    else -> Button(onClick = { pickKernel() }) {
                        Text(stringResource(R.string.kernel_import), maxLines = 1)
                    }
                }
                if (kernelReady.value) {
                    Spacer(Modifier.height(6.dp))
                    CompactButton(onClick = { pickKernel() }) {
                        Text(stringResource(R.string.kernel_reimport), maxLines = 1)
                    }
                } else if (stagedKernel != null) {
                    Spacer(Modifier.height(6.dp))
                    CompactButton(onClick = { startKernelImportFile(stagedKernel) }) {
                        Text(stringResource(R.string.kernel_import_local), maxLines = 1)
                    }
                }
                if (!kernelBusy.value && kernelMessage.value.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        kernelMessage.value,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.kernel_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    /**
     * 挑内核包。
     *
     * 不再调系统文件选择器：Wear OS 上通常没有这个应用，`OpenDocument` 会直接抛异常。
     * 改用内置文件管理器（[FilePick.KERNEL] 模式），点中 .apk 即开始导入。
     * 打开前要先收起内核页，否则它盖在文件管理器上面。
     */
    private fun pickKernel() {
        kernelMessage.value = ""
        kernelScreenOpen.value = false
        openFiles(FilePick.KERNEL)
    }

    /** 导入已经拷进应用目录的内核文件（adb push / 文件管理器选中的本地文件）。 */
    private fun startKernelImportFile(file: java.io.File) {
        kernelBusy.value = true
        kernelMessage.value = getString(R.string.kernel_installing)
        KernelPack.importFile(this, file) { event -> handleKernelEvent(event) }
    }

    private fun handleKernelEvent(event: KernelPack.Event) {
        runOnUiThread {
            when (event) {
                is KernelPack.Event.Working ->
                    kernelMessage.value = getString(R.string.kernel_installing)

                is KernelPack.Event.NeedsConfirm -> {
                    kernelMessage.value = getString(R.string.kernel_confirm)
                    event.intent?.let {
                        try {
                            startActivity(it)
                        } catch (_: Exception) {
                        }
                    }
                }

                is KernelPack.Event.Installed -> {
                    kernelBusy.value = false
                    // 刚装完 split，进程里缓存的 applicationInfo 可能还是旧的，
                    // 这里重新查一次，确认新内核确实带着 omni.ja 再重启。
                    if (KernelPack.omniSplitPathFresh(this) == null) {
                        kernelReady.value = false
                        kernelMessage.value = getString(R.string.kernel_outdated)
                    } else {
                        kernelReady.value = true
                        kernelMessage.value = getString(R.string.kernel_installed)
                        // 新 .so 只在新进程里才会被 linker 加载，必须重启一次
                        Handler(Looper.getMainLooper()).postDelayed({ restartApp() }, 900)
                    }
                }

                is KernelPack.Event.Failed -> {
                    kernelBusy.value = false
                    kernelMessage.value = event.message
                }
            }
        }
    }

    /** 换进程：重新拉起自己再退出旧进程。 */
    private fun restartApp() {
        val intent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        if (intent != null) startActivity(intent)
        finishAffinity()
        kotlin.system.exitProcess(0)
    }

    private fun handleBack() {
        when {
            fileToDelete.value != null -> fileToDelete.value = null
            fileAction.value != null -> fileAction.value = null
            filesOpen.value -> {
                if (fileDir.value != null) fileGoUp() else closeFiles()
            }
            kernelScreenOpen.value -> kernelScreenOpen.value = false
            engineToDelete.value != null -> engineToDelete.value = null
            enginePickerOpen.value -> enginePickerOpen.value = false
            enginesOpen.value -> {
                if (engineMode.value != 0) engineMode.value = 0 else enginesOpen.value = false
            }
            scriptToDelete.value != null -> scriptToDelete.value = null
            scriptsOpen.value -> {
                if (scriptMode.value != 0) scriptMode.value = 0 else scriptsOpen.value = false
            }
            previewImage.value != null -> previewImage.value = null
            galleryOpen.value -> galleryOpen.value = false
            sourceOpen.value -> sourceOpen.value = false
            findOpen.value -> closeFindBar()
            pageToDelete.value != null -> pageToDelete.value = null
            downloadToDelete.value != null -> downloadToDelete.value = null
            tabToDelete.value != null -> tabToDelete.value = null
            tabsOpen.value -> tabsOpen.value = false
            menuOpen.value -> closeMenu()
            page.value == Page.BROWSING -> {
                if (canGoBack.value) session.goBack() else showHome()
            }
            page.value == Page.ERROR -> showHome()
            page.value == Page.HOME -> {
                val pager = pagerState
                if (pager != null && pager.currentPage != 0) goToPage(0) else finish()
            }
        }
    }

    /**
     * 表冠：浏览时滚动网页或缩放网页（菜单内切换）。
     * Wear OS 旋转表冠走 AXIS_SCROLL（三星虚拟表冠同样），鼠标滚轮走 AXIS_VSCROLL，
     * 两者都处理；滚动交给 GeckoView 的 PanZoomController，不再依赖 View 自己消费。
     */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (page.value == Page.BROWSING && event.actionMasked == MotionEvent.ACTION_SCROLL) {
            if (menuOpen.value || enginePickerOpen.value || enginesOpen.value ||
                sourceOpen.value || galleryOpen.value || filesOpen.value || scriptsOpen.value
            ) return true
            val rotary = event.getAxisValue(MotionEvent.AXIS_SCROLL)
            val vertical = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val horizontal = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            val delta = when {
                Math.abs(rotary) > 0.001f -> rotary
                Math.abs(vertical) > 0.001f -> vertical
                Math.abs(horizontal) > 0.001f -> horizontal
                else -> 0f
            }
            if (delta != 0f) {
                if (crownZoom.value) {
                    // 向上转（负值）= 放大
                    changeZoom(if (delta < 0f) ZOOM_STEP else -ZOOM_STEP)
                } else {
                    crownScroll(delta)
                }
                return true
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    /** 浏览网页时：手指滚动隐藏时钟；从屏幕下边缘上滑打开菜单；菜单打开时拦截全部触摸。 */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // 内核没导入时整个界面只有导入引导，不参与任何手势拦截
        if (!kernelReady.value) return super.dispatchTouchEvent(event)
        val browsing = page.value == Page.BROWSING
        // 搜索页（首页第 0 页）用同样的底部上滑呼出浏览菜单；其它首页分页留给列表滚动，不抢手势
        val homeSearch = page.value == Page.HOME && (pagerState?.currentPage ?: 0) == 0
        if ((browsing || homeSearch) && !menuOpen.value && !sourceOpen.value &&
            !galleryOpen.value && previewImage.value == null &&
            !enginePickerOpen.value && !enginesOpen.value &&
            !filesOpen.value && !scriptsOpen.value && !kernelScreenOpen.value
        ) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    edgeDownY = event.y
                    edgeDownX = event.x
                    edgeTriggered = false
                    edgeArmed = event.y > resources.displayMetrics.heightPixels * 0.84f
                    if (browsing) markWebScrolling()
                }
                MotionEvent.ACTION_MOVE -> {
                    // 已经从底部边缘上滑：吞掉整个手势，页面不会跟着滚
                    if (edgeTriggered) return true
                    if (edgeArmed && event.y - edgeDownY < -18f &&
                        kotlin.math.abs(event.x - edgeDownX) < 70f
                    ) {
                        edgeTriggered = true
                        edgeArmed = false
                        if (browsing) {
                            // 给网页发 CANCEL，顺带停掉已经在进行的惯性滚动
                            val cancel = MotionEvent.obtain(event)
                            cancel.action = MotionEvent.ACTION_CANCEL
                            super.dispatchTouchEvent(cancel)
                            cancel.recycle()
                        }
                        openMenu()
                        return true
                    }
                    if (browsing) markWebScrolling()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (edgeTriggered) {
                        edgeTriggered = false
                        edgeArmed = false
                        return true
                    }
                    edgeArmed = false
                    if (browsing) scheduleWebScrollIdle()
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun markWebScrolling() {
        webScrollIdleJob?.cancel()
        if (!webScrolling.value) webScrolling.value = true
    }

    private fun scheduleWebScrollIdle() {
        webScrollIdleJob?.cancel()
        webScrollIdleJob = mainScope.launch {
            kotlinx.coroutines.delay(800)
            webScrolling.value = false
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun onResume() {
        super.onResume()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 从系统设置授权页回来时刷新文件列表
        if (filesOpen.value) refreshFiles()
    }

    override fun onPause() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        handleBack()
    }

    override fun onDestroy() {
        DownloadEngine.removeListener(downloadListener)
        mainScope.cancel()
        // 内核未导入时 Gecko 从未初始化，直接访问 lateinit 会崩
        if (geckoInited) {
            runCatching { geckoView.releaseSession() }
            tabs.forEach { runCatching { it.session.close() } }
        }
        super.onDestroy()
    }
}
