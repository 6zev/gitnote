package io.github.wiiznokes.gitnote.ui.component

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageWidth
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.PlaceholderConfig
import io.github.wiiznokes.gitnote.MyApp
import io.github.wiiznokes.gitnote.R
import io.github.wiiznokes.gitnote.manager.isImageFileName
import io.github.wiiznokes.gitnote.manager.mimeTypeForFileName
import io.github.wiiznokes.gitnote.manager.resolveRelativeDestination
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Local attachment images without an image-loading dependency: decoding is
 * always downsampled to the display size (never full-size in the grid,
 * which is what made scrolling lag before) and bitmaps are kept in a
 * bounded LRU cache keyed by path + modification time + target size.
 */
private object AttachmentBitmapCache {
    private val cache = object : LruCache<String, Bitmap>(
        // about 1/8 of the heap, in KB
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt().coerceAtLeast(4096)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.byteCount / 1024
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

private fun decodeDownsampled(file: File, maxDimensionPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (bounds.outWidth / (sampleSize * 2) >= maxDimensionPx ||
        bounds.outHeight / (sampleSize * 2) >= maxDimensionPx
    ) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
    }
    return BitmapFactory.decodeFile(file.absolutePath, options)
}

private fun attachmentCacheKey(
    file: File,
    lastModifiedTimeMillis: Long,
    maxDimensionPx: Int,
): String = "${file.absolutePath}|$lastModifiedTimeMillis|$maxDimensionPx"

/** Cache-only lookup, safe to call during composition (no file stat). */
fun cachedAttachmentBitmap(
    file: File,
    lastModifiedTimeMillis: Long,
    maxDimensionPx: Int,
): Bitmap? = AttachmentBitmapCache.get(
    attachmentCacheKey(file, lastModifiedTimeMillis, maxDimensionPx)
)

// A fast fling can put dozens of thumbnails on screen at once: cap the
// parallel decodes and coalesce concurrent requests for the same image
// (several notes can reference it) instead of decoding it repeatedly.
private val decodeSemaphore = Semaphore(4)
private val inFlightDecodes = mutableMapOf<String, CompletableDeferred<Bitmap?>>()

suspend fun loadAttachmentBitmap(
    file: File,
    maxDimensionPx: Int,
    lastModifiedTimeMillis: Long? = null,
): Bitmap? = withContext(Dispatchers.IO) {
    // the stat calls live here too: they used to run on the main thread
    // for every thumbnail entering the grid while scrolling
    if (!file.isFile) return@withContext null
    val key = attachmentCacheKey(
        file,
        lastModifiedTimeMillis ?: file.lastModified(),
        maxDimensionPx,
    )
    AttachmentBitmapCache.get(key)?.let { return@withContext it }

    val (deferred, isOwner) = synchronized(inFlightDecodes) {
        val existing = inFlightDecodes[key]
        if (existing != null) {
            existing to false
        } else {
            val created = CompletableDeferred<Bitmap?>()
            inFlightDecodes[key] = created
            created to true
        }
    }
    if (!isOwner) return@withContext deferred.await()

    try {
        val bitmap = withContext(NonCancellable) {
            decodeSemaphore.withPermit {
                decodeDownsampled(file, maxDimensionPx)
            }
        }
        if (bitmap != null) AttachmentBitmapCache.put(key, bitmap)
        deferred.complete(bitmap)
        bitmap
    } catch (e: Exception) {
        deferred.completeExceptionally(e)
        throw e
    } finally {
        synchronized(inFlightDecodes) { inFlightDecodes.remove(key) }
    }
}

/** Resolve a markdown image destination to a file inside the repository. */
fun resolveAttachmentFile(
    repoPath: String,
    notePath: String,
    destination: String,
    assetsFolder: String,
): File? {
    val candidates = mutableListOf<File>()
    resolveRelativeDestination(notePath, destination)?.let { relative ->
        candidates.add(File(repoPath, relative))
    }
    // Obsidian-style bare embed: ![[photo.jpg]] may live in the assets folder
    val bare = destination.trim().trim('/').substringAfterLast('/')
    if (bare.isNotEmpty()) {
        if (assetsFolder.isNotEmpty()) {
            candidates.add(File(repoPath, "$assetsFolder/$bare"))
        }
        candidates.add(File(repoPath, destination.trim().trim('/')))
    }
    val repoCanonical = File(repoPath).canonicalPath
    return candidates.firstOrNull { file ->
        file.isFile && file.canonicalPath.startsWith(repoCanonical)
    }
}

/**
 * Markdown image transformer for the read-only preview: local images are
 * decoded downsampled and tapping one opens it full screen. Remote images
 * are not fetched (offline-first, no surprise network traffic).
 */
class LocalImageTransformer(
    private val repoPath: String,
    private val notePath: String,
    private val assetsFolder: String,
    private val onImageClick: (File) -> Unit,
) : ImageTransformer {

    @Composable
    override fun transform(link: String): ImageData {
        val file = remember(link, repoPath, notePath) {
            resolveAttachmentFile(repoPath, notePath, link, assetsFolder)
        }
        val bitmap by produceState<Bitmap?>(initialValue = null, file) {
            value = file?.let { loadAttachmentBitmap(it, MAX_PREVIEW_DIMENSION_PX) }
        }
        val painter: Painter = bitmap?.let { BitmapPainter(it.asImageBitmap()) }
            ?: ColorPainter(Color.Transparent)
        return ImageData(
            painter = painter,
            contentScale = ContentScale.FillWidth,
            modifier = if (file != null) {
                Modifier
                    .fillMaxWidth()
                    .clickable { onImageClick(file) }
            } else {
                Modifier.fillMaxWidth()
            },
        )
    }

    @Composable
    override fun intrinsicSize(painter: Painter): Size = painter.intrinsicSize

    override fun placeholderConfig(
        link: String,
        density: Density,
        containerSize: Size,
        imageWidth: ImageWidth,
        imageSize: Size,
        imageSizeChanged: ((String, Size) -> Unit)?,
    ): PlaceholderConfig {
        val intrinsicImageSize = imageSize
        val width = if (containerSize.width.isFinite() && containerSize.width > 0) {
            containerSize.width
        } else {
            with(density) { 240.dp.toPx() }
        }
        val height = if (intrinsicImageSize.width > 0 && intrinsicImageSize.height > 0) {
            width * intrinsicImageSize.height / intrinsicImageSize.width
        } else {
            with(density) { 180.dp.toPx() }
        }
        return PlaceholderConfig(Size(width, height))
    }

    companion object {
        private const val MAX_PREVIEW_DIMENSION_PX = 1600
    }
}

/** Small thumbnail for grid/list cards, decoded near its display size. */
@Composable
fun AttachmentThumbnail(
    repoPath: String,
    relativePath: String,
    lastModifiedTimeMillis: Long = 0L,
    modifier: Modifier = Modifier,
    maxDimensionPx: Int = 512,
) {
    val file = remember(repoPath, relativePath) { File(repoPath, relativePath) }
    // start from the cache so a card scrolling back into view does not
    // flash empty and resize; the placeholder below reserves the same
    // space while the first decode runs
    val bitmap by produceState<Bitmap?>(
        initialValue = cachedAttachmentBitmap(file, lastModifiedTimeMillis, maxDimensionPx),
        file,
        lastModifiedTimeMillis,
        maxDimensionPx,
    ) {
        if (value == null) {
            value = loadAttachmentBitmap(file, maxDimensionPx, lastModifiedTimeMillis)
        }
    }
    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.heightIn(max = 180.dp),
        )
    } else {
        Box(modifier = modifier)
    }
}

/** Full-screen image with basic pinch zoom / pan. */
@Composable
fun FullScreenImage(file: File, onDismiss: () -> Unit) {
    val bitmap by produceState<Bitmap?>(initialValue = null, file) {
        value = loadAttachmentBitmap(file, 2560)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable { if (scale <= 1f) onDismiss() }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 5f)
                        offset = if (scale > 1f) offset + pan else Offset.Zero
                    }
                },
        ) {
            bitmap?.let { current ->
                Image(
                    bitmap = current.asImageBitmap(),
                    contentDescription = file.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                )
            }
        }
    }
}

/**
 * Open an attachment with an external app through the FileProvider. The
 * path comes from note content (possibly synced from a remote), so it is
 * validated to stay inside the repository before any URI is issued.
 */
fun openAttachmentExternal(context: Context, repoPath: String, relativePath: String) {
    val file = File(repoPath, relativePath)
    val repoCanonical = File(repoPath).canonicalPath
    if (!file.isFile || !file.canonicalPath.startsWith(repoCanonical)) {
        MyApp.appModule.uiHelper.makeToast(
            MyApp.appModule.uiHelper.getString(R.string.note_not_found)
        )
        return
    }
    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeTypeForFileName(file.name))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        clipData = ClipData.newUri(context.contentResolver, file.name, uri)
    }
    try {
        context.startActivity(
            Intent.createChooser(intent, file.name)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    } catch (_: ActivityNotFoundException) {
        MyApp.appModule.uiHelper.makeToast(
            MyApp.appModule.uiHelper.getString(R.string.open_attachment_failed)
        )
    }
}

fun isImageAttachment(relativePath: String): Boolean = isImageFileName(relativePath)
