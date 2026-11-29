package com.tengwear.browser

import org.json.JSONArray
import org.json.JSONObject

/** 看图模式里的一张图片。 */
data class WebImage(
    val url: String,
    val width: Int,
    val height: Int,
    val alt: String
)

/**
 * 网页工具脚本集合：页内查找以外的所有能力都用注入 JS + prompt 回传实现。
 *
 * 之所以统一走 `prompt()`：GeckoView 161 没有 evaluateJS，
 * `javascript:` URI 注入 + PromptDelegate 是唯一稳定可用的双向通道（资源嗅探已用它跑通）。
 */
object WebTools {
    const val SOURCE_PREFIX = "TW_SOURCE:"
    const val SAVE_PREFIX = "TW_SAVE:"
    const val IMAGES_PREFIX = "TW_IMAGES:"
    const val TOAST_PREFIX = "TW_TOAST:"
    const val READER_OK_PREFIX = "TW_READER_OK:"

    /** 单个 prompt 消息的上限，超过就截断，避免 IPC 过大把页面搞崩。 */
    private const val SOURCE_LIMIT = 500_000
    private const val SAVE_LIMIT = 2_000_000

    /** 取页面源码：整个 documentElement 序列化后回传。 */
    val sourceJs: String = """
(function(){
  try {
    var html = '<!DOCTYPE html>' + (document.documentElement ? document.documentElement.outerHTML : '');
    if (html.length > 600000) html = html.slice(0, 600000) + '\n<!-- 内容过长，已截断 -->';
    window.prompt('TW_SOURCE:' + html, '');
  } catch(e) {
    window.prompt('TW_TOAST:读取源码失败：' + e, '');
  }
})();
""".trimIndent()

    /**
     * 保存网页：克隆 DOM，插入 <base> 保证相对图片/样式仍指向原站，
     * 去掉 script（离线快照不需要执行），整份 HTML 回传由 Kotlin 落盘。
     */
    val saveJs: String = """
(function(){
  try {
    var root = document.documentElement;
    if (!root) return;
    var de = root.cloneNode(true);
    var head = de.querySelector('head');
    var base = document.createElement('base');
    base.setAttribute('href', location.href);
    if (head) head.insertBefore(base, head.firstChild); else de.insertBefore(base, de.firstChild);
    var ss = de.querySelectorAll('script');
    for (var i = 0; i < ss.length; i++) { if (ss[i].parentNode) ss[i].parentNode.removeChild(ss[i]); }
    var html = '<!DOCTYPE html>\n' + de.outerHTML;
    if (html.length > 1200000) html = html.slice(0, 1200000) + '</body></html>';
    window.prompt('TW_SAVE:' + JSON.stringify({
      t: (document.title || location.host || '网页'),
      u: location.href,
      h: html
    }), '');
  } catch(e) {
    window.prompt('TW_TOAST:保存失败：' + e, '');
  }
})();
""".trimIndent()

    /** 看图模式：收集页面里所有可见图片（含背景图），最多 60 张。 */
    val imagesJs: String = """
(function(){
  try {
    var out = [], seen = {};
    var nodes = document.querySelectorAll('img, [style*="background-image"]');
    for (var i = 0; i < nodes.length && out.length < 60; i++) {
      var n = nodes[i], u = '';
      if (n.tagName === 'IMG') {
        u = n.currentSrc || n.src || n.getAttribute('data-src') || n.getAttribute('data-original') || '';
      } else {
        var bi = (n.getAttribute('style') || '').match(/url\(["']?([^"')]+)["']?\)/);
        if (bi) u = bi[1];
      }
      if (!u || u.indexOf('data:') === 0) continue;
      try { u = new URL(u, location.href).href; } catch(e) { continue; }
      if (!/^https?:/i.test(u) || seen[u]) continue;
      seen[u] = 1;
      var w = n.naturalWidth || parseInt(n.getAttribute('width') || '0', 10) || 0;
      var h = n.naturalHeight || parseInt(n.getAttribute('height') || '0', 10) || 0;
      if (w && w < 80) continue;
      out.push({ u: u, w: w, h: h, a: (n.getAttribute('alt') || '').slice(0, 60) });
    }
    window.prompt('TW_IMAGES:' + JSON.stringify(out), '');
  } catch(e) {
    window.prompt('TW_TOAST:看图失败：' + e, '');
  }
})();
""".trimIndent()

    /**
     * 阅读模式：正文提取（Readability 的核心思路简化版）。
     * 1) 给 article/main/div/section 打分：正文越长、段落越多、链接密度越低分越高
     * 2) 取最高分节点克隆，剔除脚本/表单/导航/页脚等噪音
     * 3) 清空 body，用阅读器样式重建（浅底深字、大字号、图片自适应）
     */
    val readerJs: String = """
(function(){
  try {
    if (window.__twReaderOn) {
      window.prompt('TW_TOAST:已经在阅读模式里了', '');
      return;
    }
    function textOf(el) { return (el.innerText || el.textContent || '').trim(); }
    function score(el) {
      var t = textOf(el);
      if (t.length < 200) return 0;
      var ps = el.querySelectorAll('p').length;
      var as = el.querySelectorAll('a');
      var linkLen = 0;
      for (var i = 0; i < as.length; i++) linkLen += textOf(as[i]).length;
      var density = linkLen / (t.length || 1);
      return t.length * (1 - Math.min(density, 0.8)) + ps * 40;
    }
    var cands = document.querySelectorAll('article, main, [role=main], .post, .article, .content, #content, .entry-content, .markdown-body, div, section');
    var best = null, bestScore = 0;
    for (var i = 0; i < cands.length; i++) {
      var s = score(cands[i]);
      if (s > bestScore) { bestScore = s; best = cands[i]; }
    }
    if (!best) best = document.body;
    if (!best) return;
    var clone = best.cloneNode(true);
    var junk = clone.querySelectorAll('script,style,noscript,iframe,form,button,input,select,textarea,nav,footer,aside,video,audio,canvas,svg,header,menu');
    for (var j = 0; j < junk.length; j++) { if (junk[j].parentNode) junk[j].parentNode.removeChild(junk[j]); }
    var h1 = document.querySelector('h1');
    var title = (h1 && textOf(h1)) || document.title || location.host;
    var body = clone.innerHTML;
    if (body.replace(/<[^>]+>/g, '').trim().length < 120) {
      window.prompt('TW_TOAST:这个页面没有可提取的正文', '');
      return;
    }
    var art = document.createElement('div');
    art.innerHTML = body;
    // 清掉站点自带的 class / 内联配色，避免残留深底浅字
    var all = art.querySelectorAll('*');
    for (var n = 0; n < all.length; n++) {
      try {
        if (all[n].className !== undefined && typeof all[n].className === 'string') all[n].className = '';
        var st = all[n].getAttribute && all[n].getAttribute('style');
        if (st) all[n].setAttribute('style', st.replace(/color\s*:[^;]+;?/gi, '').replace(/background[^;]+;?/gi, ''));
      } catch(e) {}
    }
    var imgs = art.querySelectorAll('img');
    for (var k = 0; k < imgs.length; k++) {
      imgs[k].removeAttribute('width'); imgs[k].removeAttribute('height');
      imgs[k].setAttribute('style', 'max-width:100%;height:auto;display:block;margin:12px auto;border-radius:8px;');
    }
    var ps = art.querySelectorAll('p');
    for (var m = 0; m < ps.length; m++) ps[m].setAttribute('style', 'margin:0 0 14px;color:#111;');
    document.documentElement.style.background = '#ffffff';
    document.body.innerHTML = '';
    document.body.setAttribute('style', 'margin:0;padding:16px 18px 70px;background:#fff;color:#111;font-size:19px;line-height:1.75;word-wrap:break-word;overflow-x:hidden;');
    var h = document.createElement('h1');
    h.textContent = title;
    h.setAttribute('style', 'font-size:23px;line-height:1.35;margin:4px 0 16px;color:#111;font-weight:700;');
    document.body.appendChild(h);
    document.body.appendChild(art);
    window.__twReaderOn = true;
    window.scrollTo(0, 0);
    if (window.__twMeasure) setTimeout(window.__twMeasure, 300);
    window.prompt('TW_READER_OK:', '');
  } catch(e) {
    window.prompt('TW_TOAST:阅读模式失败：' + e, '');
  }
})();
""".trimIndent()

    /** 把用户脚本包成 IIFE，任何异常都不影响其它脚本和页面。 */
    fun wrapScript(code: String): String = """
(function(){
  try {
${code}
  } catch(e) {
    try { console.error('TW_USER_SCRIPT', e); } catch(_) {}
  }
})();
""".trimIndent()

    /** 解析源码回传（超长截断）。 */
    fun parseSource(message: String): String? {
        if (!message.startsWith(SOURCE_PREFIX)) return null
        val html = message.substring(SOURCE_PREFIX.length)
        return if (html.length > SOURCE_LIMIT) {
            html.take(SOURCE_LIMIT) + "\n\n<!-- 内容过长，已截断 -->"
        } else html
    }

    /** 解析保存网页回传，返回 (标题, 网址, HTML)。 */
    fun parseSavedPage(message: String): Triple<String, String, String>? {
        if (!message.startsWith(SAVE_PREFIX)) return null
        return try {
            val o = JSONObject(message.substring(SAVE_PREFIX.length))
            val html = o.optString("h")
            if (html.isEmpty()) return null
            val cut = if (html.length > SAVE_LIMIT) html.take(SAVE_LIMIT) else html
            Triple(o.optString("t").ifEmpty { "网页" }, o.optString("u"), cut)
        } catch (_: Exception) { null }
    }

    /** 解析看图模式回传。 */
    fun parseImages(message: String): List<WebImage>? {
        if (!message.startsWith(IMAGES_PREFIX)) return null
        return try {
            val arr = JSONArray(message.substring(IMAGES_PREFIX.length))
            val out = ArrayList<WebImage>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val u = o.optString("u")
                if (u.startsWith("http://", true) || u.startsWith("https://", true)) {
                    out.add(WebImage(u, o.optInt("w"), o.optInt("h"), o.optString("a")))
                }
            }
            out
        } catch (_: Exception) { null }
    }

    /** 解析提示消息。 */
    fun parseToast(message: String): String? =
        if (message.startsWith(TOAST_PREFIX)) message.substring(TOAST_PREFIX.length) else null
}
