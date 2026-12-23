package com.pfapp.portfolio.feature.article

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.LocalAppColors
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import org.json.JSONArray
import org.json.JSONObject

/** 移动端 Chrome UA：部分资讯站点对 WebView 默认 UA 会返回阉割页/引导下载 App，伪装成 Chrome 移动版体验更正常 */
private const val MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

/** 每次整页翻译提交给后端的文本条数（约一屏 ~20 条，分多批翻译，边译边填） */
private const val TRANSLATE_BATCH = 24

/**
 * 注入到网页里的整页翻译辅助脚本（幂等）：
 * - `__pfCollect()`：收集页面可见英文文本节点，返回文本数组，同时把节点/原文/首尾空白存到 `window.__pfItems`；
 * - `__pfApply(start, json)`：把一批译文按起始下标填回对应文本节点（保留原首尾空白，避免行内拼接丢空格）；
 * - `__pfRestore()`：一键恢复原文（英文原稿）。
 * 注意：脚本内不使用 `$` 模板字符串，避免 Kotlin 字符串插值歧义。
 */
private const val TRANSLATE_JS = """
(function(){
  if (window.__pfCollect) return;
  window.__pfCollect = function() {
    try {
      var nodes = [];
      var root = document.body || document.documentElement;
      if (!root) return [];
      var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
      var n;
      while ((n = walker.nextNode())) {
        var p = n.parentNode;
        if (!p) continue;
        var tag = (p.nodeName || '').toUpperCase();
        if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT' || tag === 'TEXTAREA' || tag === 'CODE' || tag === 'PRE' || tag === 'SVG' || tag === 'OPTION' || tag === 'SELECT') continue;
        var v = n.nodeValue || '';
        if (!v.trim() || !/[A-Za-z]{2,}/.test(v) || /[\u4e00-\u9fff]/.test(v)) continue;
        var el = p, hidden = false;
        while (el && el.nodeType === 1) {
          var st = window.getComputedStyle(el);
          if (st && (st.display === 'none' || st.visibility === 'hidden')) { hidden = true; break; }
          el = el.parentElement;
        }
        if (hidden) continue;
        var lead = (v.match(/^\s*/) || [''])[0];
        var trail = (v.match(/\s*$/) || [''])[0];
        nodes.push({ node: n, orig: v, lead: lead, trail: trail });
      }
      window.__pfItems = nodes;
      window.__pfTranslated = false;
      var out = [];
      for (var i = 0; i < nodes.length; i++) {
        out.push((nodes[i].orig || '').trim().replace(/\s+/g, ' '));
      }
      return out;
    } catch (e) { return []; }
  };
  window.__pfApply = function(start, jsonList) {
    try {
      var list = JSON.parse(jsonList);
      var items = window.__pfItems || [];
      for (var i = 0; i < list.length; i++) {
        var it = items[start + i];
        var t = list[i];
        if (!it || typeof t !== 'string' || !t.trim()) continue;
        try { it.node.nodeValue = it.lead + t + it.trail; } catch (e) {}
      }
      return true;
    } catch (e) { return false; }
  };
  window.__pfRestore = function() {
    var items = window.__pfItems || [];
    for (var i = 0; i < items.length; i++) {
      try { items[i].node.nodeValue = items[i].orig; } catch (e) {}
    }
    window.__pfTranslated = false;
    return items.length;
  };
})();
"""

/**
 * 应用内文章/网页阅读页：新闻、评级等链接都在 App 内用 WebView 打开，不再跳外部浏览器。
 * - 页内链接继续在当前 WebView 里打开（只允许 http/https，其它 scheme 直接拦截）；
 * - 系统返回键 / 左上角返回：优先网页后退，退无可退再返回上一页；
 * - 顶部有「翻译 / 原文」切换、标题、刷新；整页翻译由 WebView 收集英文文本节点 → 后端 /api/v1/translate 批量翻译 → 回填 DOM；
 * - 顶部细进度条显示加载进度，主文档加载失败给出重试；
 * - 系统栏 inset 由本页 Scaffold 默认 contentWindowInsets 处理（外层只保留底部导航栏 inset）。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArticleScreen(
    url: String,
    title: String,
    onBack: () -> Unit,
    vm: ArticleViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    // 深色模式适配：顶部栏/底色用主题 token；WebView 底色与网页内容跟随深浅切换
    val appColors = LocalAppColors.current
    val isDark = appColors.isDark
    val webBgArgb = appColors.pageBg.toArgb()
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var progress by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var pageTitle by remember { mutableStateOf(title.ifBlank { hostOf(url) }) }
    var translating by remember { mutableStateOf(false) }
    var translated by remember { mutableStateOf(false) }

    fun dispatchBatch(texts: List<String>, start: Int) {
        if (start >= texts.size) {
            translating = false
            translated = true
            return
        }
        val end = minOf(start + TRANSLATE_BATCH, texts.size)
        val chunk = texts.subList(start, end)
        vm.translate(chunk) { result ->
            if (result == null) {
                translating = false
                Toast.makeText(context, "翻译失败，请检查网络后重试", Toast.LENGTH_SHORT).show()
                return@translate
            }
            val wv = webView
            if (wv != null) {
                val json = JSONArray(result as List<*>).toString()
                wv.evaluateJavascript(
                    "window.__pfApply && window.__pfApply($start, " + JSONObject.quote(json) + ")",
                    null,
                )
            }
            dispatchBatch(texts, end)
        }
    }

    fun onToggleTranslate() {
        val wv = webView ?: return
        if (translated) {
            wv.evaluateJavascript("window.__pfRestore && window.__pfRestore()", null)
            translated = false
            return
        }
        if (translating) return
        wv.evaluateJavascript(
            "(function(){ try { return window.__pfCollect ? window.__pfCollect() : []; } catch(e) { return []; } })()",
        ) { raw ->
            val texts = parseTextArray(raw)
            if (texts.isEmpty()) {
                Toast.makeText(context, "当前页面没有可翻译的英文内容", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            translating = true
            dispatchBatch(texts, 0)
        }
    }

    val goBack: () -> Unit = {
        val wv = webView
        if (wv != null && wv.canGoBack()) wv.goBack() else onBack()
    }
    BackHandler(onBack = goBack)

    DisposableEffect(Unit) {
        onDispose {
            webView?.apply {
                stopLoading()
                destroy()
            }
            webView = null
        }
    }

    Scaffold(containerColor = PageBg) { padding ->
        Column(Modifier.fillMaxSize().background(PageBg).padding(padding)) {
            // 顶部栏：返回 + 标题（单行省略）+ 翻译/原文 + 刷新
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = goBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextPrimary)
                }
                Text(
                    text = pageTitle.ifBlank { "文章" },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (translating) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = ChipDark)
                    Spacer(Modifier.width(2.dp))
                }
                TextButton(onClick = { onToggleTranslate() }, enabled = !translating) {
                    Text(
                        text = when {
                            translated -> "原文"
                            translating -> "翻译中"
                            else -> "翻译"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (translating) TextSecondary else ChipDark,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = { webView?.reload() }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = TextPrimary)
                }
            }
            Box(Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.setSupportZoom(false)
                            settings.builtInZoomControls = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.userAgentString = MOBILE_UA
                            // 加载中 WebView 默认白底，先铺成页面底色（深色模式为深色底），避免与顶部标题栏/状态栏色差闪烁
                            setBackgroundColor(webBgArgb)
                            applyWebDarkMode(this, isDark)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    // 仅允许 http/https 在 WebView 内打开；其它（intent://、market://、mailto: 等）一律拦截，不跳外部应用
                                    val u = request?.url?.toString() ?: return true
                                    return !(u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true))
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    loading = true
                                    failed = false
                                    translating = false
                                    translated = false
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    loading = false
                                    if (title.isBlank()) {
                                        view?.title?.takeIf { it.isNotBlank() }?.let { pageTitle = it }
                                    }
                                    // 注入整页翻译辅助脚本（每次页面重载后 DOM 会重置，需要重新注入）
                                    view?.evaluateJavascript(TRANSLATE_JS, null)
                                    // 低版本（API 26~28）注入深色 CSS；高版本由系统算法深色处理
                                    if (isDark) applyFallbackDarkCss(view ?: return, true)
                                }

                                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                    if (request?.isForMainFrame == true) {
                                        failed = true
                                        loading = false
                                    }
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }
                            if (url.isNotBlank()) loadUrl(url)
                        }.also { webView = it }
                    },
                    update = { wv ->
                        wv.setBackgroundColor(webBgArgb)
                        applyWebDarkMode(wv, isDark)
                        wv.invalidate()
                    },
                )
                if (loading && progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                        color = PrimaryBlue,
                        trackColor = DividerColor,
                    )
                }
                if (failed) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("页面加载失败，请检查网络后重试", fontSize = 14.sp, color = TextSecondary)
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                failed = false
                                loading = true
                                webView?.reload()
                            },
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = ChipDark),
                        ) { Text("重试") }
                    }
                }
            }
        }
    }
}

private fun parseTextArray(raw: String?): List<String> {
    if (raw.isNullOrBlank() || raw == "null" || raw == "undefined") return emptyList()
    return try {
        val arr = JSONArray(raw)
        List(arr.length()) { i -> arr.optString(i, "") }
    } catch (e: Exception) {
        emptyList()
    }
}

private fun hostOf(url: String): String {
    val host = runCatching { Uri.parse(url).host }.getOrNull()
    return host?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: "文章"
}
/**
 * 让 WebView 里的网页内容跟随 App 深浅模式：
 * - Android 13(API 33)+ 用系统「算法深色」（Algorithmic Darkening），自动把浅色网页调成深色、保留图片原色；
 * - Android 10~12(API 29~32) 退回 WebSettings.forceDark；
 * - 更低版本（minSdk 26~28）无系统能力，注入一段基础深色 CSS（深底 + 浅字 + 链接变蓝），App 外壳照常切换。
 */
@Suppress("DEPRECATION")
private fun applyWebDarkMode(webView: WebView, dark: Boolean) {
    val s = webView.settings
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        s.isAlgorithmicDarkeningAllowed = dark
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        s.forceDark = if (dark) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF
    }
    applyFallbackDarkCss(webView, dark)
}

private const val FALLBACK_DARK_CSS_JS = """
(function(){
  var id='__pf_dark_css';
  var old=document.getElementById(id);
  if(old) old.remove();
  var s=document.createElement('style');
  s.id=id;
  s.textContent='html{background:#0B0E13 !important;}body{background:#0B0E13 !important;color:#E5E7EB !important;}a{color:#93C5FD !important;}article,main,section,div,p,span,li,h1,h2,h3,h4{color:inherit;}img,video{opacity:0.92;}';
  (document.head||document.documentElement).appendChild(s);
})();
"""

private const val FALLBACK_LIGHT_CSS_JS = """
(function(){var e=document.getElementById('__pf_dark_css');if(e)e.remove();})();
"""

private fun applyFallbackDarkCss(webView: WebView, dark: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return
    if (webView.url.isNullOrBlank()) return
    webView.evaluateJavascript(if (dark) FALLBACK_DARK_CSS_JS else FALLBACK_LIGHT_CSS_JS, null)
}
