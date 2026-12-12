package cn.shishu.study.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import cn.shishu.core.*
import java.io.ByteArrayInputStream
import java.io.IOException

@Composable internal fun ReaderWebPage(live: LiveReader, modifier: Modifier) {
    val described = if (live.request.full) modifier else modifier.semantics {
        contentDescription = live.doc.text.substring(live.request.offset, minOf(live.slice.end, live.request.offset + 220))
    }
    AndroidView(factory = { ReaderView(it, live.request.full) }, modifier = described, onRelease = { it.release() }, update = { it.show(live) })
}

private class ViewportRaster(bitmap: Bitmap) : ReaderRaster {
    private val image = bitmap.asImageBitmap()
    override val width = bitmap.width
    override val height = bitmap.height
    override val allocationBytes = bitmap.allocationByteCount
    override fun paint(target: DrawScope) { with(target) { drawImage(image) } }
}

@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
private class ReaderView(context: Context, private val full: Boolean) : WebView(context) {
    private val delivery = ReaderDelivery()
    private var live: LiveReader? = null
    private var polls = 0
    private val probe = Runnable { probe() }
    private val sample = Runnable {
        val issued = delivery.ticket
        evaluateJavascript("window.readerOffset && window.readerOffset($issued)") { value ->
            if (delivery.accepts(issued)) value?.toIntOrNull()?.takeIf { it >= 0 }?.let { live?.observe(it) }
        }
    }

    init {
        settings.apply {
            javaScriptEnabled = true; allowFileAccess = false; allowContentAccess = false; blockNetworkLoads = true
            domStorageEnabled = false; javaScriptCanOpenWindowsAutomatically = false; setSupportZoom(false); textZoom = 100
            cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        }
        isVerticalScrollBarEnabled = full; isFocusable = full; isLongClickable = full
        importantForAccessibility = if (full) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) { schedule() }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val path = ReaderHtml.asset(request.method, request.url.toString())
                if (path != null) {
                    val mime = when { path.endsWith(".js") -> "text/javascript"; path.endsWith(".css") -> "text/css"; else -> "font/woff2" }
                    try { return WebResourceResponse(mime, null, context.assets.open("math/$path")) } catch (_: IOException) { }
                }
                return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()))
            }
        }
    }

    fun show(next: LiveReader) {
        live = next
        if (!next.current() || width <= 0 || height <= 0) return
        setBackgroundColor(next.lease.environment.background)
        val previous = delivery.ticket
        delivery.show(next.frame(width, height), { html ->
            loadDataWithBaseURL(ReaderHtml.BASE, html, "text/html", "UTF-8", null)
        }) { script, accepted -> evaluateJavascript(script) { if (next.current()) accepted(it == "true") } }
        if (previous != delivery.ticket) { polls = 0; schedule() }
    }

    private fun schedule() {
        removeCallbacks(probe)
        if (!full && live?.let { it.lease.mayCapture(it.turn) } == true && isAttachedToWindow && polls < 64) postDelayed(probe, 64)
    }

    private fun probe() {
        val reader = live ?: return
        val issued = delivery.ticket
        val env = reader.lease.environment
        fun current() = reader.current() && delivery.accepts(issued) && isAttachedToWindow && isShown && width == env.width && height == env.height
        if (!current()) return
        polls++
        val args = "${delivery.edition},$issued,${reader.request.offset}"
        evaluateJavascript("window.readerPreview && window.readerPreview($args,$width,$height)") { response ->
            if (!current()) return@evaluateJavascript
            val ink = ReaderInk.parse(response, width, height, reader.slice)
            if (ink == null) { schedule(); return@evaluateJavascript }
            postVisualStateCallback(issued, object : VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (requestId != issued || !current()) return
                    evaluateJavascript("window.readerStill && window.readerStill($args,${ink.wave},${ink.left},${ink.top})") { stable ->
                        if (current()) {
                            if (stable == "true") reader.capture(ink.first, ink.end) {
                                try {
                                    viewport(env, ink)
                                } catch (_: OutOfMemoryError) { null } catch (_: RuntimeException) { null }
                            } else schedule()
                        }
                    }
                }
            })
        }
    }

    private fun viewport(env: ReaderEnvironment, ink: ReaderInk): ReaderRaster? {
        val bitmap = Bitmap.createBitmap(env.width, env.height, Bitmap.Config.ARGB_8888)
        var transferred = false
        try {
            if (bitmap.allocationByteCount > env.width * env.height * 4) return null
            bitmap.density = Bitmap.DENSITY_NONE
            val canvas = Canvas(bitmap); canvas.drawColor(env.background)
            canvas.translate(-scrollX.toFloat(), -scrollY.toFloat()); draw(canvas)
            if (!ink.visible(env.foreground, env.background, bitmap::getPixel)) return null
            return ViewportRaster(bitmap).also { transferred = true }
        } finally { if (!transferred) bitmap.recycle() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); schedule() }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility); if (visibility == View.VISIBLE && live != null) schedule()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width != oldWidth || height != oldHeight) live?.let(::show)
    }

    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        if (top != oldTop && full && live != null) { removeCallbacks(sample); postOnAnimation(sample) }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = full && super.dispatchTouchEvent(event)

    fun release() {
        delivery.release(); removeCallbacks(sample); removeCallbacks(probe); live = null; stopLoading(); destroy()
    }
}
