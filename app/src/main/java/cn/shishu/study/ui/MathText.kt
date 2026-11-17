package cn.shishu.study.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.text.Html
import android.webkit.*
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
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
    val visible = if (streaming) text.substringBeforeLast("\n\n", "").ifBlank { "正在生成，完整段落和公式就绪后显示…" } else text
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
        WebView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true; settings.allowFileAccess = false; settings.allowContentAccess = false
            settings.blockNetworkLoads = true; settings.domStorageEnabled = false
            settings.setSupportZoom(false); isVerticalScrollBarEnabled = false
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
                    view.evaluateJavascript("Math.ceil(document.documentElement.scrollHeight)") { result ->
                        result.toFloatOrNull()?.let { height = it.coerceIn(42f, 12_000f) }
                    }
                }
            }
        }
    }, update = { view -> if (view.tag != html) { view.tag = html; view.loadDataWithBaseURL("https://appassets.androidplatform.net/assets/math/", html, "text/html", "UTF-8", null) } },
        onRelease = { it.stopLoading(); it.destroy() })
}
