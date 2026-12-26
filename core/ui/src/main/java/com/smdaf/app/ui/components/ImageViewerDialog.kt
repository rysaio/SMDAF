package com.smdaf.app.ui.components

import android.content.*
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.*
import android.provider.MediaStore.Images.Media
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import coil.compose.*
import coil.imageLoader
import coil.request.*
import coil.size.Size
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.Lucide
import com.smdaf.app.ui.designsystem.SmdafIcons
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.*

private val PillBg = Color.Black.copy(alpha = 0.54f)
private val ScaleSpring = spring<Float>(stiffness = Spring.StiffnessMediumLow)
private val OffsetSpring = spring<Offset>(stiffness = Spring.StiffnessMediumLow)

/** 全屏图片查看器单张图片条目。 */
data class SmdafImageViewerItem(val url: String, val thumbnailUrl: String = "", val width: Int = 0, val height: Int = 0) {
    val normalizedUrl: String get() = normalizeBilibiliImageUrl(url)
}

internal fun computeZoomPanBounds(containerW: Float, containerH: Float, imgW: Float, imgH: Float, scale: Float): Offset {
    if (containerW <= 0f || containerH <= 0f || scale <= 1f) return Offset.Zero
    val fit = if (imgW > 0f && imgH > 0f) min(containerW / imgW, containerH / imgH) else 0f
    val cw = if (fit > 0f) imgW * fit else containerW
    val ch = if (fit > 0f) imgH * fit else containerH
    return Offset(((cw * scale - containerW) / 2f).coerceAtLeast(0f), ((ch * scale - containerH) / 2f).coerceAtLeast(0f))
}

internal fun computeDoubleTapTargetScale(containerW: Float, containerH: Float, imgW: Float, imgH: Float): Float {
    if (containerW > 0f && containerH > 0f && imgW > 0f && imgH > 0f && imgH / imgW >= 2.2f) {
        val fittedW = imgW * min(containerW / imgW, containerH / imgH)
        if (fittedW > 0f) return (containerW / fittedW).coerceIn(2.2f, 4.5f)
    }
    return 2.5f
}

/** 全屏多图查看器：左右切图、双指自由缩放、双击智能缩放、下拉/单击关闭与保存原图。 */
@Composable
fun SmdafImageViewerDialog(images: List<SmdafImageViewerItem>, initialIndex: Int = 0, onDismiss: () -> Unit) {
    if (images.isEmpty()) return
    val pagerState = rememberPagerState(initialPage = initialIndex.coerceIn(0, images.lastIndex)) { images.size }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeScale by remember { mutableFloatStateOf(1f) }
    var dismissProgress by remember { mutableFloatStateOf(0f) }
    var resetSignal by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState.currentPage) {
        activeScale = 1f
        dismissProgress = 0f
    }

    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler(onBack = onDismiss)
        val bgAlpha = (1f - dismissProgress * 0.78f).coerceIn(0.18f, 1f)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = bgAlpha))) {
            HorizontalPager(pagerState, Modifier.fillMaxSize(), userScrollEnabled = dismissProgress <= 0.01f, beyondViewportPageCount = 1) { page ->
                val isCurrent = pagerState.currentPage == page
                ZoomableViewerPage(
                    item = images[page],
                    isCurrentPage = isCurrent,
                    resetSignal = if (isCurrent) resetSignal else 0,
                    onScaleChanged = { if (isCurrent) activeScale = it },
                    onDismissProgressChanged = { if (isCurrent) dismissProgress = it },
                    onDismiss = onDismiss,
                )
            }

            AnimatedVisibility(dismissProgress < 0.08f, Modifier.fillMaxSize(), fadeIn(), fadeOut()) {
                val page = pagerState.currentPage.coerceIn(0, images.lastIndex)
                val current = images[page]
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(14.dp, 10.dp)) {
                        Box(Modifier.align(Alignment.CenterStart).size(36.dp).clip(CircleShape).background(PillBg).clickable(onClick = onDismiss), Alignment.Center) {
                            Icon(SmdafIcons.Close, "关闭图片预览", Modifier.size(19.dp), Color.White)
                        }
                        if (images.size > 1) ViewerChip("${page + 1} / ${images.size}", Modifier.align(Alignment.Center))
                        if (activeScale > 1.05f) ViewerChip(String.format(Locale.US, "%.1f×", activeScale), Modifier.align(Alignment.CenterEnd)) { resetSignal++ }
                    }

                    Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(16.dp, 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        when {
                            images.size in 2..9 -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                repeat(images.size) { i ->
                                    val selected = i == page
                                    Box(Modifier.size(if (selected) 7.dp else 5.5.dp).clip(CircleShape).background(Color.White.copy(if (selected) 1f else 0.38f)))
                                }
                            }
                            current.width > 0 && current.height > 0 ->
                                Text("${current.width} × ${current.height}", color = Color.White.copy(0.72f), fontSize = 11.5.sp)
                            else -> Spacer(Modifier.width(1.dp))
                        }
                        Surface(color = PillBg, shape = CircleShape, modifier = Modifier.clip(CircleShape).clickable(enabled = !saving) {
                            val target = current.normalizedUrl.ifBlank { return@clickable }
                            saving = true
                            scope.launch {
                                val ok = saveImageToGallery(context, target)
                                saving = false
                                Toast.makeText(context, if (ok) "已保存到相册" else "保存图片失败", Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Row(Modifier.padding(13.dp, 7.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                                if (saving) CircularProgressIndicator(Modifier.size(14.dp), Color.White, 1.8.dp)
                                else Icon(Lucide.Download, "保存原图", Modifier.size(15.dp), Color.White)
                                Text("保存", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerChip(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val mod = if (onClick != null) modifier.clip(CircleShape).clickable(onClick = onClick) else modifier
    Surface(color = PillBg, shape = CircleShape, modifier = mod) {
        Text(text, Modifier.padding(11.dp, 5.dp), color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ZoomableViewerPage(
    item: SmdafImageViewerItem,
    isCurrentPage: Boolean,
    resetSignal: Int,
    onScaleChanged: (Float) -> Unit,
    onDismissProgressChanged: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(LocalDensity.current) { 128.dp.toPx() }
    val dismissRangePx = dismissThresholdPx * 2.2f

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var imgSize by remember(item.normalizedUrl) { mutableStateOf(IntSize(item.width, item.height)) }
    var loadState by remember(item.normalizedUrl) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Loading(null)) }
    var retryNonce by remember(item.normalizedUrl) { mutableIntStateOf(0) }

    val scaleAnim = remember(item.normalizedUrl) { Animatable(1f) }
    val offsetAnim = remember(item.normalizedUrl) { Animatable(Offset.Zero, Offset.VectorConverter) }
    val dismissDragY = remember(item.normalizedUrl) { Animatable(0f) }

    val cw = containerSize.width.toFloat()
    val ch = containerSize.height.toFloat()
    val iw = imgSize.width.toFloat()
    val ih = imgSize.height.toFloat()

    fun panBounds(scale: Float) = computeZoomPanBounds(cw, ch, iw, ih, scale)
    fun Offset.clamped(scale: Float) = panBounds(scale).let { Offset(x.coerceIn(-it.x, it.x), y.coerceIn(-it.y, it.y)) }
    fun animateTransform(scale: Float, offset: Offset) {
        onScaleChanged(scale)
        scope.launch {
            launch { scaleAnim.animateTo(scale, ScaleSpring) }
            launch { offsetAnim.animateTo(offset, OffsetSpring) }
        }
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && (scaleAnim.value != 1f || offsetAnim.value != Offset.Zero || dismissDragY.value != 0f)) {
            scaleAnim.snapTo(1f)
            offsetAnim.snapTo(Offset.Zero)
            dismissDragY.snapTo(0f)
        }
    }
    LaunchedEffect(resetSignal) {
        if (resetSignal > 0 && isCurrentPage) animateTransform(1f, Offset.Zero)
    }

    val request = remember(context, item.normalizedUrl, item.thumbnailUrl, retryNonce) {
        ImageRequest.Builder(context).data(item.normalizedUrl).size(Size.ORIGINAL).allowHardware(true).crossfade(false)
            .apply { if (item.thumbnailUrl.isNotBlank()) placeholderMemoryCacheKey(item.thumbnailUrl) }.build()
    }
    val dragFraction = (dismissDragY.value / dismissRangePx).coerceIn(0f, 1f)

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(item.normalizedUrl, containerSize, imgSize) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var zooming = false
                    var dismissing = false
                    var panAcc = Offset.Zero
                    var zoomAcc = 1f
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.isConsumed }) break
                        val zoomDelta = event.calculateZoom()
                        val panDelta = event.calculatePan()
                        if (!zooming && !dismissing) {
                            zoomAcc *= zoomDelta
                            panAcc += panDelta
                            val zoomMotion = abs(1f - zoomAcc) * event.calculateCentroidSize(useCurrent = true)
                            when {
                                event.changes.count { it.pressed } >= 2 || zoomMotion > slop -> zooming = true
                                scaleAnim.value > 1.02f && panAcc.getDistance() > slop -> {
                                    val bx = panBounds(scaleAnim.value).x
                                    val atEdge = (offsetAnim.value.x >= bx - 1f && panAcc.x > 0f) || (offsetAnim.value.x <= -bx + 1f && panAcc.x < 0f)
                                    if (!(abs(panAcc.x) > abs(panAcc.y) * 1.35f && atEdge)) zooming = true
                                }
                                scaleAnim.value <= 1.02f && panAcc.y > slop && panAcc.y > abs(panAcc.x) * 1.4f -> dismissing = true
                            }
                        }
                        if (zooming) {
                            val oldS = scaleAnim.value
                            val newS = (oldS * zoomDelta).coerceIn(0.85f, 5.5f)
                            val c = event.calculateCentroid(useCurrent = true)
                            val focal = if (c != Offset.Unspecified) c - Offset(cw / 2f, ch / 2f) else Offset.Zero
                            val nextOff = if (newS <= 1f) Offset.Zero else ((offsetAnim.value - focal) * (newS / oldS.coerceAtLeast(0.01f)) + focal + panDelta).clamped(newS)
                            scope.launch {
                                scaleAnim.snapTo(newS)
                                offsetAnim.snapTo(nextOff)
                            }
                            onScaleChanged(newS)
                        } else if (dismissing) {
                            val nextY = (dismissDragY.value + panDelta.y).coerceAtLeast(0f)
                            scope.launch { dismissDragY.snapTo(nextY) }
                            onDismissProgressChanged((nextY / dismissRangePx).coerceIn(0f, 1f))
                        }
                        if (zooming || dismissing) event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } while (event.changes.any { it.pressed })

                    if (dismissing) {
                        if (dismissDragY.value >= dismissThresholdPx) onDismiss()
                        else scope.launch { dismissDragY.animateTo(0f, ScaleSpring) { onDismissProgressChanged((value / dismissRangePx).coerceIn(0f, 1f)) } }
                    } else if (zooming) {
                        val finalS = scaleAnim.value.coerceIn(1f, 5f).let { if (it <= 1.02f) 1f else it }
                        val finalOff = if (finalS == 1f) Offset.Zero else offsetAnim.value.clamped(finalS)
                        if (finalS != scaleAnim.value || finalOff != offsetAnim.value) animateTransform(finalS, finalOff)
                    }
                }
            }
            .pointerInput(item.normalizedUrl, containerSize, imgSize) {
                detectTapGestures(
                    onTap = { onDismiss() },
                    onDoubleTap = { tap ->
                        val targetS = if (scaleAnim.value > 1.05f) 1f else computeDoubleTapTargetScale(cw, ch, iw, ih)
                        val targetOff = if (targetS <= 1f) Offset.Zero else {
                            val b = panBounds(targetS)
                            val yOff = if (iw > 0f && ih / iw >= 2.2f) b.y - (tap.y / ch.coerceAtLeast(1f)) * b.y * 2f else -(tap.y - ch / 2f) * (targetS - 1f)
                            Offset((-(tap.x - cw / 2f) * (targetS - 1f)).coerceIn(-b.x, b.x), yOff.coerceIn(-b.y, b.y))
                        }
                        animateTransform(targetS, targetOff)
                    },
                )
            },
    ) {
        val effScale = scaleAnim.value * (1f - dragFraction * 0.22f)
        AsyncImage(
            model = request,
            contentDescription = "查看原图",
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.High,
            onState = { state ->
                loadState = state
                val d = (state as? AsyncImagePainter.State.Success)?.result?.drawable
                if (d != null && d.intrinsicWidth > 0 && d.intrinsicHeight > 0) imgSize = IntSize(d.intrinsicWidth, d.intrinsicHeight)
            },
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = effScale
                scaleY = effScale
                translationX = offsetAnim.value.x
                translationY = offsetAnim.value.y + dismissDragY.value
            },
        )
        when (loadState) {
            is AsyncImagePainter.State.Loading -> CircularProgressIndicator(Modifier.size(30.dp), Color.White.copy(0.85f), 2.2.dp)
            is AsyncImagePainter.State.Error -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("图片加载失败", color = Color.White.copy(0.85f), fontSize = 13.5.sp)
                TextButton(onClick = { retryNonce++ }) { Text("重试", color = Color.White) }
            }
            else -> Unit
        }
    }
}

private suspend fun saveImageToGallery(context: Context, url: String): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val req = ImageRequest.Builder(context).data(url).size(Size.ORIGINAL).allowHardware(false).build()
        val bmp = ((context.imageLoader.execute(req) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            ?: return@runCatching false
        val name = "SMDAF_${System.currentTimeMillis()}.png"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(Media.DISPLAY_NAME, name)
                put(Media.MIME_TYPE, "image/png")
                put(Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SMDAF")
                put(Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
            val ok = runCatching { resolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } == true }.getOrDefault(false)
            if (ok) resolver.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null)
            else resolver.delete(uri, null, null)
            ok
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.cacheDir, "SMDAF")
            dir.mkdirs()
            File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }.getOrDefault(false)
}
