package cn.shishu.study.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.text.Html
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import cn.shishu.core.OutputPolicy
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream

/** A local formula renderer only: no JS bridge, network, file access, links or HTML from model. */
@SuppressLint("SetJavaScriptEnabled")
@Composable fun MathText(text: String, streaming: Boolean = false) {
    var page by remember { mutableIntStateOf(0) }; var raw by remember { mutableStateOf(false) }
    var jump by remember { mutableStateOf(false) }; var pageInput by remember { mutableStateOf("") }
    val count = ((text.length + OutputPolicy.PAGE_CHARS - 1) / OutputPolicy.PAGE_CHARS).coerceAtLeast(1)
    val current = page.coerceIn(0, count - 1)
    val visible = remember(text, current) { OutputPolicy.page(text, current) }
    val formula = remember(visible) { listOf("\\(", "\\[", "$" ).any { it in visible } }
    Column {
        if (count > 1) {
            Text("长内容分页显示，全文已保留；跨页公式可按原文阅读。", style = MaterialTheme.typography.bodySmall)
            Row {
                TextButton({ page = current - 1 }, enabled = current > 0) { Text("上一页") }
                TextButton({ pageInput = (current + 1).toString(); jump = true }) { Text("${current + 1} / $count 页") }
                TextButton({ page = current + 1 }, enabled = current + 1 < count) { Text("下一页") }
            }
        }
        if (count > 1 || streaming || formula) TextButton({ raw = !raw }) { Text(if (raw) "公式排版" else "查看原文") }
        if (!formula || raw || streaming && current == count - 1) SelectionContainer { Text(visible.ifEmpty { "暂未收到内容；正在等待模型。" }) }
        else MathPage(visible)
    }
    if (jump) AlertDialog(onDismissRequest = { jump = false }, title = { Text("跳转页码") },
        text = { OutlinedTextField(pageInput, { pageInput = it }, label = { Text("1–$count") }, singleLine = true) },
        confirmButton = { TextButton({ page = (pageInput.toIntOrNull() ?: 1).coerceIn(1, count) - 1; jump = false }) { Text("跳转") } },
        dismissButton = { TextButton({ jump = false }) { Text("取消") } })
}

@SuppressLint("SetJavaScriptEnabled")
@Composable private fun MathPage(visible: String) {
    var height by remember { mutableFloatStateOf(110f) }
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    val font = (16 * LocalDensity.current.fontScale).coerceIn(12f, 32f)
    val html = remember(visible, color, font) {
        val rgb = "#%06X".format(0xFFFFFF and color)
        """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; font-src 'self'; img-src 'none'; connect-src 'none'">
            <link rel="stylesheet" href="katex.min.css"><script src="katex.min.js"></script><script src="contrib/auto-render.min.js"></script>
            <style>body{margin:0;padding:4px;color:$rgb;font: ${font}px/1.65 sans-serif;overflow-wrap:anywhere}#content{white-space:pre-wrap}.katex-display{overflow-x:auto;overflow-y:hidden;padding:6px 0}.katex{font-size:1.12em}</style>
            </head><body><div id="content">${Html.escapeHtml(visible)}</div><script>
            renderMathInElement(document.getElementById('content'),{delimiters:[{left:'\\[',right:'\\]',display:true},{left:'\\(',right:'\\)',display:false},{left:'${'$'}${'$'}',right:'${'$'}${'$'}',display:true},{left:'${'$'}',right:'${'$'}',display:false}],throwOnError:false,trust:false,strict:'warn'});
            </script></body></html>""".trimIndent()
    }
    AndroidView(modifier = Modifier.fillMaxWidth().height(height.dp), factory = { context ->
        FormulaView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true; settings.allowFileAccess = false; settings.allowContentAccess = false
            settings.blockNetworkLoads = true; settings.domStorageEnabled = false
            settings.setSupportZoom(false); isVerticalScrollBarEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?) = true
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse {
                    val uri = request?.url; val path = uri?.path.orEmpty().removePrefix("/assets/math/")
                    val allowed = uri?.host == "appassets.androidplatform.net" && uri.path?.startsWith("/assets/math/") == true &&
                        (path in listOf("katex.min.js", "katex.min.css", "contrib/auto-render.min.js") || path.matches(Regex("fonts/[A-Za-z0-9_-]+\\.woff2")))
                    return if (allowed) try {
                        WebResourceResponse(when { path.endsWith(".js") -> "text/javascript"; path.endsWith(".css") -> "text/css"; else -> "font/woff2" }, "UTF-8", context.assets.open("math/$path"))
                    } catch (_: Exception) { WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf())) }
                    else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
                }
                override fun onPageFinished(view: WebView, url: String?) {
                    val target = view as FormulaView
                    val document = target.tag
                    view.evaluateJavascript("Math.ceil(document.documentElement.scrollHeight)") { result ->
                        if (target.tag == document) result.toFloatOrNull()?.let { target.reportHeight?.invoke(it.coerceIn(42f, 600f)) }
                    }
                }
            }
        }
    }, onReset = { view -> view.reportHeight = null; view.stopLoading(); view.tag = null }, update = { view ->
        view.reportHeight = { height = it }
        if (view.tag != html) { view.tag = html; view.loadDataWithBaseURL("https://appassets.androidplatform.net/assets/math/", html, "text/html", "UTF-8", null) } },
        onRelease = { it.reportHeight = null; it.tag = null; it.stopLoading(); it.destroy() })
}

private class FormulaView(context: android.content.Context) : WebView(context) {
    var reportHeight: ((Float) -> Unit)? = null
}
