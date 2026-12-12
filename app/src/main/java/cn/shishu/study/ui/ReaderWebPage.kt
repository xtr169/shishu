package cn.shishu.study.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import cn.shishu.core.*
import java.io.ByteArrayInputStream
import java.io.IOException

@Composable internal fun ReaderWebPage(doc: LongReader, page: Int, full: Boolean, offset: Int, modifier: Modifier, onOffset: (Int) -> Unit) {
    val font = with(LocalDensity.current) { 16.sp.toPx() }
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    AndroidView(factory = { ReaderView(it, full) }, modifier = modifier, onRelease = { it.release() }, update = { view ->
        view.show(doc, page, font, color, offset, onOffset)
    })
}

@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
private class ReaderView(context: Context, private val full: Boolean) : WebView(context) {
    private val gate = ReaderGeneration()
    private var edition = 0L
    private var ticket = 0L
    private var refresh: (() -> Unit)? = null
    private var onOffset: ((Int) -> Unit)? = null
    private val sample = Runnable {
        val issued = ticket
        evaluateJavascript("window.readerOffset && window.readerOffset($issued)") { value ->
            if (gate.accepts(issued)) value.toIntOrNull()?.takeIf { it >= 0 }?.let { onOffset?.invoke(it) }
        }
    }

    init {
        setBackgroundColor(Color.TRANSPARENT)
        settings.apply {
            javaScriptEnabled = true; allowFileAccess = false; allowContentAccess = false; blockNetworkLoads = true
            domStorageEnabled = false; javaScriptCanOpenWindowsAutomatically = false; setSupportZoom(false); textZoom = 100
        }
        isVerticalScrollBarEnabled = full; isFocusable = full; isLongClickable = full
        importantForAccessibility = if (full) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val url = request.url.toString()
                val path = url.removePrefix(ReaderHtml.BASE)
                if (request.method == "GET" && url.startsWith(ReaderHtml.BASE) && ReaderHtml.allowedAsset(path)) {
                    val mime = when { path.endsWith(".js") -> "text/javascript"; path.endsWith(".css") -> "text/css"; else -> "font/woff2" }
                    try { return WebResourceResponse(mime, null, context.assets.open("math/$path")) } catch (_: IOException) { }
                }
                return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()))
            }
        }
    }

    fun show(doc: LongReader, page: Int, font: Float, color: Int, offset: Int, observed: (Int) -> Unit) {
        onOffset = if (full) observed else null
        refresh = {
            if (width > 0) {
                val frame = ReaderFrame(doc, page, width, font, color)
                val previous = gate.frame
                gate.bind(frame)?.let { issued ->
                    ticket = issued
                    fun load() {
                        edition = issued
                        loadDataWithBaseURL(ReaderHtml.BASE, ReaderHtml.document(frame, edition, offset), "text/html", "UTF-8", null)
                    }
                    if (frame.sameDocument(previous)) evaluateJavascript(ReaderHtml.layout(frame, edition, issued, offset)) { applied ->
                        if (applied != "true" && gate.accepts(issued)) load()
                    } else load()
                }
            }
        }
        refresh?.invoke()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width != oldWidth) refresh?.invoke()
    }

    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        if (top != oldTop && onOffset != null) { removeCallbacks(sample); postOnAnimation(sample) }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = full && super.dispatchTouchEvent(event)

    fun release() {
        gate.release(); removeCallbacks(sample); refresh = null; onOffset = null; stopLoading(); destroy()
    }
}
