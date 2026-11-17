package cn.shishu.study.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import cn.shishu.study.data.AndroidCrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.*

@Composable fun CropScreen(vm: StudyViewModel, pending: PendingImage, back: () -> Unit) {
    val media = LocalLibrary.current.index.media[pending.originalMediaId] ?: return
    val file = remember(media.file) { File(vm.repo.mediaDir, media.file) }
    var spec by remember(pending.id) { mutableStateOf(pending.crop) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val handleSize = with(LocalDensity.current) { 26.dp.toPx() }
    fun persist() {
        val current = spec
        vm.captureAction { vm.repo.change { s -> s.copy(pendingImages = s.pendingImages.map { if (it.id == pending.id) it.copy(crop = current) else it }) } }
    }
    LaunchedEffect(file, spec.quarterTurns, checking) {
        error = ""; preview = null
        try { preview = withContext(Dispatchers.IO) { AndroidCrop.decode(file, if (checking) spec else spec.copy(rect = CropRect()), true) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { error = e.message?.take(160) ?: "预览失败，原图已保留" }
    }
    Page {
        Text(if (checking) "确认选区预览" else "裁剪识别范围", style = MaterialTheme.typography.headlineSmall)
        Text("拖动角或边调整矩形，框内拖动选区；双指缩放与平移。请保留完整条件、图形标注和要分析的作答。", style = MaterialTheme.typography.bodySmall)
        val bitmap = preview
        if (bitmap == null) { if (error.isBlank()) LinearProgressIndicator(Modifier.fillMaxWidth()) else Text(error, color = MaterialTheme.colorScheme.error) }
        else {
            val image = remember(bitmap) { bitmap.asImageBitmap() }
            fun layout(): Triple<Offset, Float, Float> {
                val fit = min(viewport.width.toFloat() / image.width, viewport.height.toFloat() / image.height)
                val w = image.width*fit*zoom; val h = image.height*fit*zoom
                return Triple(Offset((viewport.width-w)/2 + pan.x, (viewport.height-h)/2 + pan.y), w, h)
            }
            Canvas(Modifier.fillMaxWidth().height(380.dp).onSizeChanged { viewport = it }.pointerInput(image, viewport, checking, saving) {
                if (checking || saving) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val (origin, w, h) = layout()
                    val r = spec.rect
                    val left = origin.x + r.left*w; val right = origin.x+r.right*w
                    val top = origin.y+r.top*h; val bottom = origin.y+r.bottom*h
                    val x = down.position.x; val y = down.position.y
                    val nearX = x in (left-handleSize)..(right+handleSize)
                    val nearY = y in (top-handleSize)..(bottom+handleSize)
                    val l = nearY && abs(x-left) <= handleSize; val rr = nearY && abs(x-right) <= handleSize
                    val t = nearX && abs(y-top) <= handleSize; val b = nearX && abs(y-bottom) <= handleSize
                    val moving = !l && !rr && !t && !b && x in left..right && y in top..bottom
                    var multiple = false
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed > 1) {
                            multiple = true
                            val factor = event.calculateZoom()
                            val next = (zoom*factor).coerceIn(1f, 6f); val actual = next/zoom
                            val center = Offset(viewport.width/2f, viewport.height/2f)
                            val centroid = event.calculateCentroid(useCurrent = false)
                            if (centroid != Offset.Unspecified) pan = centroid-center-(centroid-center-pan)*actual+event.calculatePan()
                            zoom = next
                        } else if (pressed == 1) {
                            val delta = event.changes.first { it.pressed }.positionChange()
                            if (multiple || !moving && !l && !rr && !t && !b) pan += delta
                            else {
                                val (_, width, height) = layout(); val dx = delta.x/width; val dy = delta.y/height
                                val old = spec.rect
                                val minX = (12f/image.width).coerceAtMost(old.right-old.left); val minY = (12f/image.height).coerceAtMost(old.bottom-old.top)
                                val next = if (moving) {
                                    val mx = dx.coerceIn(-old.left, 1-old.right); val my = dy.coerceIn(-old.top, 1-old.bottom)
                                    CropRect(old.left+mx, old.top+my, old.right+mx, old.bottom+my)
                                } else CropRect(if (l) (old.left+dx).coerceIn(0f, old.right-minX) else old.left,
                                    if (t) (old.top+dy).coerceIn(0f, old.bottom-minY) else old.top,
                                    if (rr) (old.right+dx).coerceIn(old.left+minX, 1f) else old.right,
                                    if (b) (old.bottom+dy).coerceIn(old.top+minY, 1f) else old.bottom)
                                spec = spec.copy(rect = next)
                            }
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } while (event.changes.any { it.pressed })
                    persist()
                }
            }) {
                drawRect(Color(0xFF202936))
                val (origin, w, h) = layout()
                clipRect {
                    drawImage(image, dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()), dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)))
                    if (!checking) {
                        val r = spec.rect; val l = origin.x+r.left*w; val t = origin.y+r.top*h; val rr = origin.x+r.right*w; val b = origin.y+r.bottom*h
                        val shade = Color.Black.copy(alpha = .55f)
                        drawRect(shade, Offset.Zero, Size(size.width, t.coerceAtLeast(0f)))
                        drawRect(shade, Offset(0f, b), Size(size.width, (size.height-b).coerceAtLeast(0f)))
                        drawRect(shade, Offset(0f, t), Size(l.coerceAtLeast(0f), b-t))
                        drawRect(shade, Offset(rr, t), Size((size.width-rr).coerceAtLeast(0f), b-t))
                        drawRect(Color.Cyan, Offset(l, t), Size(rr-l, b-t), style = Stroke(2.dp.toPx()))
                        listOf(Offset(l,t), Offset(rr,t), Offset(l,b), Offset(rr,b), Offset((l+rr)/2,t), Offset((l+rr)/2,b), Offset(l,(t+b)/2), Offset(rr,(t+b)/2)).forEach {
                            drawCircle(Color.White, 5.dp.toPx(), it)
                        }
                    }
                }
            }
            Text("预览${bitmap.width}×${bitmap.height}；输出按选区分区解码，最长边≤4096、≤800万像素，PNG去除定位元数据。原图始终保留。", style = MaterialTheme.typography.bodySmall)
        }
        Row {
            TextButton({ spec = spec.copy(rect = CropGeometry.rotate(spec.rect), quarterTurns = (spec.quarterTurns+1)%4); checking = false; zoom = 1f; pan = Offset.Zero; persist() }, enabled = !saving) { Text("旋转90°") }
            TextButton({ spec = CropSpec(); checking = false; zoom = 1f; pan = Offset.Zero; persist() }, enabled = !saving) { Text("重置") }
            TextButton({ zoom = 1f; pan = Offset.Zero }, enabled = !saving) { Text("适应全图") }
        }
        TextButton({ checking = !checking; zoom = 1f; pan = Offset.Zero }, enabled = bitmap != null && !saving) { Text(if (checking) "返回调整" else "预览选区") }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        Button({ saving = true; vm.captureAction {
            try { vm.repo.confirmCrop(pending.id, spec, false); back() }
            finally { saving = false }
        } }, Modifier.fillMaxWidth(), enabled = bitmap != null && !saving) { Text("确认裁剪并附加") }
        OutlinedButton({ saving = true; vm.captureAction {
            try { vm.repo.confirmCrop(pending.id, spec, true); back() }
            finally { saving = false }
        } }, Modifier.fillMaxWidth(), enabled = bitmap != null && !saving) { Text("明确使用整张图片") }
        TextButton({ persist(); back() }, enabled = !saving) { Text("暂不确认 · 保留草稿返回") }
    }
}
