package com.tengwear.browser

import org.json.JSONArray
import java.util.Locale

/** 嗅探到的一个资源。 */
data class SniffedResource(
    val url: String,
    val name: String,
    val type: String,
    val size: Long = -1L
)

/**
 * 资源嗅探器（移植自浏览器"猫抓"类扩展的核心思路）。
 *
 * 真正的"隐藏下载链接"通常不在 DOM 里，而是：
 * 1) 页面脚本提前 XHR/fetch 拉过（注入时已经请求完了）→ 用 performance.getEntriesByType('resource') 回溯
 * 2) 地址写在 JS 字符串里（播放器配置、m3u8 源）→ 扫描 inline script 文本
 * 3) 播放时才产生 → hook fetch / XHR / MediaSource
 * 4) 动态插入 → MutationObserver
 *
 * 所有 JS 均通过 GeckoView 的 javascript: URI 注入，结果用 prompt() 走标准 PromptDelegate 回传。
 */
object ResourceSniffer {
    /** prompt 消息前缀：嗅探结果。 */
    const val PROMPT_PREFIX = "TW_SNIFF:"

    /** prompt 消息前缀：页面尺寸（供原生滚动条计算进度）。 */
    const val METRICS_PREFIX = "TW_METRICS:"

    /**
     * 注入到页面：安装嗅探钩子 + 立刻回溯已加载资源。
     * 每次页面加载完成后调用；重复调用只做一次增量收集，不清空已有结果。
     */
    val installJs: String = """
(function(){
  var W = window;
  if (!W.__twSniffInstalled) {
    W.__twSniffInstalled = true;
    W.__twResources = [];
    W.__twSeen = {};
    // 可下载资源扩展名（音视频/文档/压缩包/安装包）
    var RE = /\.(mp4|m4v|mkv|webm|avi|mov|flv|wmv|mp3|m4a|aac|flac|ogg|wav|wma|m3u8|mpd|ts|pdf|doc|docx|xls|xlsx|ppt|pptx|zip|rar|7z|tar|gz|apk|ipa|exe|dmg|iso|bin)( |\?|#|$)/i;

    function abs(u){
      if (!u) return null;
      u = String(u).trim().replace(/^['"]|['"]$/g, '').replace(/\\\//g, '/');
      try { return new URL(u, location.href).href; } catch(e){ return null; }
    }
    function push(u, tag, size){
      if (!u) return;
      u = abs(u); if (!u) return;
      if (u.indexOf('javascript:') === 0 || u.indexOf('data:') === 0 || u.indexOf('about:') === 0) return;
      if (u.indexOf('blob:') === 0) return;
      var path = u.split('#')[0];
      var hit = path.match(RE);
      var mediaTag = tag && /video|audio|source|track|embed/i.test(tag);
      if (!hit && !mediaTag) return;
      if (W.__twSeen[u]) {
        if (size > 0) {
          for (var i = 0; i < W.__twResources.length; i++) {
            if (W.__twResources[i].url === u && W.__twResources[i].size <= 0) W.__twResources[i].size = size;
          }
        }
        return;
      }
      W.__twSeen[u] = 1;
      var file = path.split('/').pop().split('?')[0];
      var name = file;
      try { name = decodeURIComponent(file) || 'resource'; } catch(e){ name = file || 'resource'; }
      var type = hit ? hit[1].toLowerCase() : 'media';
      W.__twResources.push({url: u, name: name, type: type, size: (size > 0 ? size : -1)});
    }

    // 1) 回溯已经发生过的网络请求（这是抓"隐藏链接"的关键：注入前就加载完的资源全在这里）
    W.__twCollectPerf = function(){
      try {
        var es = performance.getEntriesByType('resource');
        for (var i = 0; i < es.length; i++) {
          var e = es[i];
          push(e.name, '', e.encodedBodySize || e.transferSize || -1);
        }
      } catch(e){}
    };

    // 2) DOM 扫描（含 meta / link preload / video 的 currentSrc）
    W.__twScan = function(root){
      var base = root || document;
      if (!base.querySelectorAll) return;
      var nodes = base.querySelectorAll('video,audio,source,embed,track,a,link,meta');
      for (var i = 0; i < nodes.length; i++) {
        var n = nodes[i];
        var tag = n.tagName;
        if (tag === 'META') {
          var prop = (n.getAttribute('property') || n.getAttribute('name') || '').toLowerCase();
          if (prop.indexOf('og:video') === 0 || prop.indexOf('og:audio') === 0 || prop.indexOf('twitter:player') === 0) {
            push(n.getAttribute('content'), tag);
          }
          continue;
        }
        if (tag === 'LINK') {
          var rel = (n.getAttribute('rel') || '').toLowerCase();
          if (rel.indexOf('preload') >= 0 || rel.indexOf('prefetch') >= 0) push(n.getAttribute('href'), tag);
          continue;
        }
        var attrs = ['src','href','data-src','data-url','data-video','data-hls','poster'];
        for (var a = 0; a < attrs.length; a++) {
          var v = n.getAttribute && n.getAttribute(attrs[a]);
          if (v) push(v, tag);
        }
        try { if (n.src) push(n.src, tag); } catch(e){}
        try { if (n.currentSrc) push(n.currentSrc, tag); } catch(e){}
      }
    };

    // 3) 扫描 inline script 里的地址（播放器配置 / m3u8 源常以字符串写死）
    W.__twScanScripts = function(){
      var ss = document.querySelectorAll('script:not([src])');
      var budget = 1500000;
      for (var i = 0; i < ss.length && budget > 0; i++) {
        var t = ss[i].textContent;
        if (!t) continue;
        budget -= t.length;
        if (t.length > 400000) continue;
        var m = t.match(/https?:\/\/[^\s"'<>()\\]+/g);
        if (!m) continue;
        for (var j = 0; j < m.length; j++) push(m[j], 'script');
      }
    };

    // 4) hook fetch / XHR：捕获播放时才请求的分片
    var of = W.fetch;
    if (of && !of.__twHooked) {
      var nf = function(input){
        try {
          var u = (typeof input === 'string') ? input : (input && input.url);
          push(u, '');
        } catch(e){}
        return of.apply(this, arguments);
      };
      nf.__twHooked = true;
      W.fetch = nf;
    }
    var oo = XMLHttpRequest.prototype.open;
    if (!oo.__twHooked) {
      var no = function(method, url){
        try { push(url, ''); } catch(e){}
        return oo.apply(this, arguments);
      };
      no.__twHooked = true;
      XMLHttpRequest.prototype.open = no;
    }

    // 5) 动态节点监听（播放器延迟插入 / 懒加载）
    if (W.MutationObserver) {
      var pending = false;
      new MutationObserver(function(){
        if (pending) return;
        pending = true;
        setTimeout(function(){
          pending = false;
          W.__twScan(document);
        }, 500);
      }).observe(document.documentElement || document.body, {childList: true, subtree: true});
    }
  }

  // 每次调用都做一次全量回溯 + 扫描（增量由 seen 去重）
  W.__twCollectPerf();
  W.__twScan(document);
  W.__twScanScripts();
})();
""".trimIndent()

    /** 触发回传：用 prompt() 把资源 JSON 交给 Kotlin（GeckoView 标准回调，比自定义 scheme 可靠）。 */
    val reportJs: String = """
(function(){
  var data = JSON.stringify(window.__twResources || []);
  window.prompt('TW_SNIFF:' + data, '');
})();
""".trimIndent()

    /**
     * 页面尺寸监控：把 document 高度 / 视口高度回传给原生，用于绘制固定的滚动指示条。
     * 只在尺寸真正变化时上报（避免刷屏），滚动位置由 GeckoView 的 ScrollDelegate 提供。
     */
    val metricsJs: String = """
(function(){
  var lastH = -1, lastW = -1, lastVh = -1;
  function measure(){
    try {
      var de = document.documentElement;
      var b = document.body || {};
      var h = Math.max(de.scrollHeight || 0, b.scrollHeight || 0, window.innerHeight || 0);
      var w = Math.max(de.scrollWidth || 0, b.scrollWidth || 0, window.innerWidth || 0);
      var vh = window.innerHeight || 0;
      var vw = window.innerWidth || 0;
      if (Math.abs(h - lastH) < 16 && Math.abs(vh - lastVh) < 16 && Math.abs(w - lastW) < 16) return;
      lastH = h; lastW = w; lastVh = vh;
      window.prompt('TW_METRICS:' + JSON.stringify({h: h, w: w, vh: vh, vw: vw, y: window.scrollY || 0}), '');
    } catch(e){}
  }
  window.__twMeasure = measure;
  if (!window.__twMetricsHooked) {
    window.__twMetricsHooked = true;
    var t;
    function debounced(){ clearTimeout(t); t = setTimeout(measure, 180); }
    window.addEventListener('resize', debounced, {passive: true});
    window.addEventListener('load', debounced, {passive: true});
    if (window.ResizeObserver) {
      try { new ResizeObserver(debounced).observe(document.documentElement); } catch(e){}
    }
    if (window.visualViewport) window.visualViewport.addEventListener('resize', debounced, {passive: true});
  }
  measure();
})();
""".trimIndent()

    /**
     * 页面缩放：对 body 应用 CSS zoom。
     * 放在 body 上而不是 html：body 的包含块仍是视口，缩放后会按视口宽度重新排版，
     * 不会出现内容整体偏移/被裁掉；小于 1 倍时能真正看到更多内容。
     */
    fun zoomJs(level: Float): String = """
(function(){
  try {
    var de = document.documentElement;
    var body = document.body;
    if (!body) return;
    // 记录当前阅读位置占整页的比例，缩放后按比例还原，不会跳到空白处
    var oldMax = Math.max(1, de.scrollHeight - window.innerHeight);
    var ratio = (window.scrollY || 0) / oldMax;
    de.style.overflowX = 'hidden';
    de.style.zoom = '';
    body.style.zoom = '$level';
    window.__twZoom = $level;
    function restore(){
      try {
        var m = Math.max(0, de.scrollHeight - window.innerHeight);
        window.scrollTo(0, Math.round(ratio * m));
      } catch(e){}
    }
    requestAnimationFrame(function(){ restore(); setTimeout(restore, 120); setTimeout(restore, 320); });
    if (window.__twMeasure) setTimeout(window.__twMeasure, 150);
  } catch(e){}
})();
""".trimIndent()

    /** 解析 prompt 消息（TW_SNIFF: 前缀 + JSON 数组），返回资源列表。 */
    fun parseMessage(message: String): List<SniffedResource> {
        if (!message.startsWith(PROMPT_PREFIX)) return emptyList()
        val decoded = message.substring(PROMPT_PREFIX.length)
        val result = ArrayList<SniffedResource>()
        try {
            val arr = JSONArray(decoded)
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val url = o.optString("url")
                if (url.isEmpty() || !seen.add(url)) continue
                if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) continue
                val name = o.optString("name").ifEmpty { url.substringAfterLast('/') }
                val type = o.optString("type").ifEmpty { "media" }
                val size = o.optLong("size", -1L)
                result.add(SniffedResource(url, name, type, size))
            }
        } catch (_: Exception) { }
        // 媒体优先，其次按类型、大小排
        return result.sortedWith(compareBy({ typeRank(it.type) }, { it.name.lowercase(Locale.getDefault()) }))
    }

    private fun typeRank(type: String): Int = when (type.lowercase(Locale.getDefault())) {
        "m3u8", "mpd" -> 0
        "mp4", "mkv", "webm", "mov", "avi", "m4v", "flv" -> 1
        "mp3", "m4a", "aac", "flac", "ogg", "wav" -> 2
        "ts", "media" -> 3
        else -> 4
    }

    /** 解析页面尺寸消息，返回 (docHeight, docWidth, viewportHeight, viewportWidth, scrollY)。 */
    fun parseMetrics(message: String): IntArray? {
        if (!message.startsWith(METRICS_PREFIX)) return null
        return try {
            val o = org.json.JSONObject(message.substring(METRICS_PREFIX.length))
            intArrayOf(
                o.optInt("h", 0), o.optInt("w", 0),
                o.optInt("vh", 0), o.optInt("vw", 0),
                o.optInt("y", 0)
            )
        } catch (_: Exception) { null }
    }

    /** 判断 URL 是否为可下载资源（用于点击链接时提示）。 */
    fun isDownloadable(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "").lowercase(Locale.getDefault())
        return ext in setOf(
            "mp4", "m4v", "mkv", "webm", "avi", "mov", "flv", "mp3", "m4a",
            "aac", "flac", "ogg", "wav", "m3u8", "mpd", "ts", "pdf", "doc",
            "docx", "xls", "xlsx", "ppt", "pptx", "zip", "rar", "7z", "tar",
            "gz", "apk", "exe", "iso"
        )
    }
}
