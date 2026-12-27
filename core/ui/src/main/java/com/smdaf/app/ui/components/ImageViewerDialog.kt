package com.smdaf.app.ui.components

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Size
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.Lucide
import com.smdaf.app.ui.designsystem.SmdafIcons
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.coil.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState

private val ViewerPillBg = Color.Black.copy(alpha = 0.54f)
private val ViewerZoomSpec = ZoomSpec(maxZoomFactor = 5f)

/** 全站统一大图查看器条目（动态图集、评论配图、头像与头图共用）。 */
data class SmdafImageViewerItem(
    val url: String,
    val thumbnailUrl: String = "",
    val width: Int = 0,
    val height: Int = 0,
) {
    val normalizedUrl: String get() = normalizeBilibiliImageUrl(url)
}

internal fun resolveViewerInitialIndex(size: Int, initialIndex: Int): Int =
    if (size <= 0) 0 else initialIndex.coerceIn(0, size - 1)

/**
 * 基于 Telephoto (`ZoomableAsyncImage`) 的全站统一全屏多图查看器：
 * - 自动支持硬件加速分块超清渲染（长图不糊不 OOM）、双指缩放、双击缩放/双击拖动快放、惯性平移与 `HorizontalPager` 边缘无缝切图；
 * - 统一提供顶部关闭/页码/缩放复位与底部指示点/原图保存至系统相册。
 */
@Composable
fun SmdafImageViewerDialog(
    images: List<SmdafImageViewerItem>,
    initialIndex: Int = 0,
    onDismiss: () -> Unit,
) {
    if (images.isEmpty()) return
    val pagerState = rememberPagerState(
        initialPage = resolveViewerInitialIndex(images.size, initialIndex),
        pageCount = { images.size },
    )
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeZoom by remember { mutableFloatStateOf(1f) }
    var resetSignal by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState.currentPage) { activeZoom = 1f }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler(onBack = onDismiss)
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val item = images[page]
                val isCurrent = pagerState.currentPage == page
                val zoomableState = rememberZoomableState(zoomSpec = ViewerZoomSpec)
                val imageState = rememberZoomableImageState(zoomableState)

                val userZoom = zoomableState.contentTransformation.scaleMetadata.userZoom
                LaunchedEffect(isCurrent, userZoom) {
                    if (isCurrent) activeZoom = userZoom
                }
                LaunchedEffect(isCurrent) {
                    if (!isCurrent && userZoom > 1.01f) zoomableState.resetZoom(animationSpec = snap())
                }
                LaunchedEffect(resetSignal) {
                    if (resetSignal > 0 && isCurrent) zoomableState.resetZoom()
                }

                val request = remember(context, item.normalizedUrl, item.thumbnailUrl) {
                    ImageRequest.Builder(context)
                        .data(item.normalizedUrl)
                        .size(Size.ORIGINAL)
                        .apply { if (item.thumbnailUrl.isNotBlank()) placeholderMemoryCacheKey(item.thumbnailUrl) }
                        .build()
                }

                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ZoomableAsyncImage(
                        model = request,
                        contentDescription = "查看原图",
                        state = imageState,
                        contentScale = ContentScale.Fit,
                        onClick = { onDismiss() },
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (!imageState.isImageDisplayed) {
                        CircularProgressIndicator(Modifier.size(30.dp), Color.White.copy(alpha = 0.85f), 2.2.dp)
                    }
                }
            }

            Box(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Box(
                    Modifier.align(Alignment.CenterStart).size(36.dp).clip(CircleShape).background(ViewerPillBg).clickable(onClick = onDismiss),
                    Alignment.Center,
                ) { Icon(SmdafIcons.Close, "关闭图片预览", Modifier.size(19.dp), Color.White) }
                if (images.size > 1) {
                    ViewerChip("${pagerState.currentPage + 1} / ${images.size}", Modifier.align(Alignment.Center))
                }
                if (activeZoom > 1.05f) {
                    ViewerChip(String.format(Locale.US, "%.1f×", activeZoom), Modifier.align(Alignment.CenterEnd)) { resetSignal++ }
                }
            }

            val current = images[pagerState.currentPage]
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 14.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                when {
                    images.size in 2..9 -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        repeat(images.size) { i ->
                            val selected = i == pagerState.currentPage
                            Box(Modifier.size(if (selected) 7.dp else 5.5.dp).clip(CircleShape).background(Color.White.copy(alpha = if (selected) 1f else 0.38f)))
                        }
                    }
                    current.width > 0 && current.height > 0 ->
                        Text("${current.width} × ${current.height}", color = Color.White.copy(alpha = 0.72f), fontSize = 11.5.sp)
                    else -> Spacer(Modifier.width(1.dp))
                }
                Surface(
                    color = ViewerPillBg,
                    shape = CircleShape,
                    modifier = Modifier.clip(CircleShape).clickable(enabled = !saving) {
                        val target = current.normalizedUrl.ifBlank { return@clickable }
                        saving = true
                        scope.launch {
                            val ok = saveImageToGallery(context, target)
                            saving = false
                            Toast.makeText(context, if (ok) "已保存到相册" else "保存图片失败", Toast.LENGTH_SHORT).show()
                        }
                    },
                ) {
                    Row(Modifier.padding(horizontal = 13.dp, vertical = 7.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                        if (saving) CircularProgressIndicator(Modifier.size(14.dp), Color.White, 1.8.dp)
                        else Icon(Lucide.Download, "保存原图", Modifier.size(15.dp), Color.White)
                        Text("保存", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerChip(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val mod = if (onClick != null) modifier.clip(CircleShape).clickable(onClick = onClick) else modifier
    Surface(color = ViewerPillBg, shape = CircleShape, modifier = mod) {
        Text(text, Modifier.padding(horizontal = 11.dp, vertical = 5.dp), color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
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
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SMDAF")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
            val written = runCatching {
                resolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } == true
            }.getOrDefault(false)
            if (written) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } else {
                resolver.delete(uri, null, null)
                false
            }
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.cacheDir, "SMDAF").apply { mkdirs() }
            FileOutputStream(File(dir, name)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }.getOrDefault(false)
}
