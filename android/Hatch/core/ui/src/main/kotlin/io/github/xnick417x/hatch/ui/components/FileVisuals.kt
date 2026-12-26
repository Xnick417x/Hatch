package io.github.xnick417x.hatch.ui.components

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.readCapped
import io.github.xnick417x.hatch.ui.theme.FileTints
import io.github.xnick417x.hatch.ui.theme.LocalResolvedTheme
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun FileKind.icon(): ImageVector = when (this) {
    FileKind.FOLDER -> Icons.Filled.Folder
    FileKind.ARCHIVE -> Icons.Outlined.FolderZip
    FileKind.IMAGE -> Icons.Outlined.Image
    FileKind.VIDEO -> Icons.Outlined.VideoFile
    FileKind.AUDIO -> Icons.Outlined.AudioFile
    FileKind.PDF -> Icons.Outlined.PictureAsPdf
    FileKind.DOCUMENT -> Icons.Outlined.Description
    FileKind.SPREADSHEET -> Icons.Outlined.TableChart
    FileKind.PRESENTATION -> Icons.Outlined.Slideshow
    FileKind.TEXT -> Icons.AutoMirrored.Outlined.TextSnippet
    FileKind.CODE -> Icons.Outlined.Code
    FileKind.APK -> Icons.Outlined.Android
    FileKind.FONT -> Icons.Outlined.FontDownload
    FileKind.EBOOK -> Icons.AutoMirrored.Outlined.MenuBook
    FileKind.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

@Composable
fun FileKind.tint(): Color {
    val dark = LocalResolvedTheme.current.dark
    return when (this) {
        FileKind.FOLDER -> if (dark) FileTints.folderDark else FileTints.folderLight
        FileKind.ARCHIVE -> if (dark) FileTints.archiveDark else FileTints.archiveLight
        FileKind.IMAGE -> if (dark) FileTints.imageDark else FileTints.imageLight
        FileKind.VIDEO -> if (dark) FileTints.videoDark else FileTints.videoLight
        FileKind.AUDIO -> if (dark) FileTints.audioDark else FileTints.audioLight
        FileKind.PDF -> if (dark) FileTints.pdfDark else FileTints.pdfLight
        FileKind.PRESENTATION -> if (dark) FileTints.videoDark else FileTints.videoLight
        FileKind.DOCUMENT, FileKind.TEXT, FileKind.EBOOK -> if (dark) FileTints.documentDark else FileTints.documentLight
        FileKind.SPREADSHEET, FileKind.APK -> if (dark) FileTints.apkDark else FileTints.apkLight
        FileKind.CODE -> if (dark) FileTints.codeDark else FileTints.codeLight
        FileKind.FONT, FileKind.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

// Draws a file type icon on a tinted circle, or a check mark when selected.
@Composable
fun FileIcon(
    kind: FileKind,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    selected: Boolean = false,
) {
    val dark = LocalResolvedTheme.current.dark
    val tint = kind.tint()
    val bgAlpha = if (kind == FileKind.ARCHIVE) 0.22f else 0.14f
    val iconTint = when {
        selected -> MaterialTheme.colorScheme.onPrimary
        kind == FileKind.OTHER -> if (dark) FileTints.unknownIconDark else FileTints.unknownIconLight
        else -> tint
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primary else tint.copy(alpha = bgAlpha)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (selected) Icons.Filled.Check else kind.icon(),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}

// An image, video frame, cover art or APK icon, else the type icon.
@Composable
fun FileThumbnail(
    path: String,
    kind: FileKind,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    selected: Boolean = false,
    enabled: Boolean = true,
    fillMedia: Boolean = false,
    shape: androidx.compose.ui.graphics.Shape = MaterialTheme.shapes.small,
) {
    if (selected || !enabled) {
        FileIcon(kind, modifier, size, selected)
        return
    }
    if (kind == FileKind.APK && (path.endsWith(".apk", ignoreCase = true) || isPackageBundlePath(path))) {
        val context = LocalContext.current
        var bitmap by remember(path) { mutableStateOf(ApkIconCache.peek(path)) }
        LaunchedEffect(path) {
            val fresh = withContext(Dispatchers.IO) { loadApkIcon(context, path) }
            if (fresh != null) bitmap = fresh
        }
        val loaded = bitmap
        if (loaded != null) {
            Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
                Image(
                    bitmap = loaded,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(size * 0.80f).clip(shape),
                )
            }
        } else {
            FileIcon(kind, modifier, size, selected = false)
        }
        return
    }
    if (kind == FileKind.AUDIO) {
        CoverThumbnail(path, kind, modifier, size, fillMedia, shape)
        return
    }
    if (kind != FileKind.IMAGE && kind != FileKind.VIDEO) {
        FileIcon(kind, modifier, size, selected)
        return
    }
    val context = LocalContext.current
    val decodePx = if (fillMedia || size >= 110.dp) 512 else 256
    val imageModifier = if (fillMedia) {
        modifier.fillMaxSize().clip(shape)
    } else {
        modifier.size(size).clip(shape)
    }
    SubcomposeAsyncImage(
        model = ImageRequest.Builder(context)
            .data(File(path))
            .size(decodePx)
            .crossfade(true)
            .build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = imageModifier,
        loading = { FileIcon(kind, Modifier.size(size), size) },
        error = {
            // A video file without a video track can still have a cover.
            if (kind == FileKind.VIDEO) {
                CoverThumbnail(path, kind, Modifier, size, fillMedia, shape)
            } else {
                FileIcon(kind, Modifier.size(size), size)
            }
        },
    )
}

// A song's cover art, else the type icon.
@Composable
private fun CoverThumbnail(
    path: String,
    kind: FileKind,
    modifier: Modifier,
    size: Dp,
    fillMedia: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
) {
    val context = LocalContext.current
    val cover by androidx.compose.runtime.produceState<File?>(null, path) {
        value = withContext(coverReads) { cachedMediaPicture(context, File(path), FileKind.AUDIO) }
    }
    val source = cover
    if (source == null) {
        FileIcon(kind, modifier, size)
        return
    }
    val request = remember(source) { ImageRequest.Builder(context).data(source).size(if (fillMedia) 512 else 256).build() }
    coil3.compose.AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = (if (fillMedia) modifier.fillMaxSize() else modifier.size(size)).clip(shape),
    )
}

// A light preview for Home: type icon, then the picture.
@Composable
fun QuickThumbnail(model: Any, kind: FileKind, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val context = LocalContext.current
    // A frame or cover is taken once and kept, so scrolling stays smooth.
    val media = kind == FileKind.VIDEO || kind == FileKind.AUDIO
    val shown by androidx.compose.runtime.produceState<Any?>(if (media) null else model, model, kind) {
        value = if (media) withContext(coverReads) { cachedMediaPicture(context, model, kind) } else model
    }
    val source = shown
    if (source == null) {
        FileIcon(kind, modifier, size)
        return
    }
    val request = remember(source) { ImageRequest.Builder(context).data(source).size(128).build() }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        FileIcon(kind, Modifier, size)
        coil3.compose.AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(MaterialTheme.shapes.small),
        )
    }
}

// The cover of a song in App Storage, for the player.
suspend fun songCover(context: Context, song: android.net.Uri): File? =
    withContext(coverReads) { cachedMediaPicture(context, song, FileKind.AUDIO) }

// Some apps keep a song's cover beside it and give it only when asked.
private fun ownerPicture(context: Context, uri: android.net.Uri): Bitmap? = runCatching {
    android.provider.DocumentsContract.getDocumentThumbnail(context.contentResolver, uri, android.graphics.Point(512, 512), null)
}.getOrNull()

// A few files at a time, so a big music folder doesn't flood the disk.
private val coverReads = Dispatchers.IO.limitedParallelism(4)

// Files found to have no picture, so scrolling doesn't read them again.
private val noPicture = LruCache<String, Boolean>(2000)

// A video frame at one second or a cover, cached as a small JPEG.
private fun cachedMediaPicture(context: Context, model: Any, kind: FileKind): File? = runCatching {
    val source = when (model) {
        is File -> "${model.path}|${model.length()}|${model.lastModified()}"
        else -> model.toString()
    }
    val key = if (kind == FileKind.AUDIO) "cover|$source" else source
    val hash = java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    val out = File(File(context.cacheDir, "video_frames").apply { mkdirs() }, "$hash.jpg")
    if (out.isFile && out.length() > 0) return@runCatching out
    if (noPicture.get(key) != null) return@runCatching null
    val retriever = android.media.MediaMetadataRetriever()
    val found = try {
        when (model) {
            is File -> retriever.setDataSource(model.path)
            is android.net.Uri -> retriever.setDataSource(context, model)
            else -> return@runCatching null
        }
        val frame = if (kind == FileKind.VIDEO) {
            retriever.getScaledFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 192, 192)
        } else {
            null
        }
        frame ?: retriever.embeddedPicture?.let { decodeScaledBitmap(it, 512) }
    } catch (_: RuntimeException) {
        null
    } finally {
        runCatching { retriever.release() }
    }
    val picture = found ?: if (kind == FileKind.AUDIO) {
        val input = if (model is android.net.Uri) context.contentResolver.openInputStream(model) else (model as File).inputStream()
        input?.use(::id3Cover)?.let { decodeScaledBitmap(it, 512) }
    } else {
        null
    } ?: (model as? android.net.Uri)?.let { ownerPicture(context, it) }
    if (picture == null) {
        noPicture.put(key, true)
        return@runCatching null
    }
    writeCacheFile(out) { picture.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
    out
}.getOrNull()

// A preview from an App Storage document, else the type icon.
@Composable
fun DocumentThumbnail(treeUri: String, documentId: String, kind: FileKind, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    if (kind != FileKind.IMAGE && kind != FileKind.VIDEO && kind != FileKind.AUDIO) {
        FileIcon(kind, modifier, size)
        return
    }
    val uri = remember(treeUri, documentId) {
        runCatching { android.provider.DocumentsContract.buildDocumentUriUsingTree(android.net.Uri.parse(treeUri), documentId) }.getOrNull()
    }
    if (uri == null) FileIcon(kind, modifier, size) else QuickThumbnail(uri, kind, modifier, size)
}

// Small memory cache of APK icons by path and mtime.
private object ApkIconCache {
    private val cache = LruCache<String, Pair<Long, ImageBitmap>>(128)
    fun peek(path: String): ImageBitmap? = synchronized(cache) { cache.get(path)?.second }
    fun getIfFresh(path: String, modified: Long): ImageBitmap? = synchronized(cache) {
        val hit = cache.get(path)
        if (hit != null && hit.first == modified) hit.second else null
    }
    fun put(path: String, modified: Long, bmp: ImageBitmap) = synchronized(cache) { cache.put(path, modified to bmp) }
}

// An app icon from App Storage or a server, via a temp file.
suspend fun apkIconViaCopy(context: Context, name: String, cacheKey: String, copy: suspend (File) -> Unit): ImageBitmap? =
    withContext(Dispatchers.IO) {
        val hash = java.security.MessageDigest.getInstance("SHA-1").digest(cacheKey.toByteArray()).joinToString("") { "%02x".format(it) }
        val saved = File(File(context.cacheDir, "apk_icons").apply { mkdirs() }, "$hash.png")
        if (saved.isFile) {
            android.graphics.BitmapFactory.decodeFile(saved.path)?.let { return@withContext it.asImageBitmap() }
        }
        val ext = name.substringAfterLast('.', "apk").lowercase(Locale.ROOT)
        val temp = File(File(context.cacheDir, "apk_icon_copies").apply { mkdirs() }, "$hash.${java.util.UUID.randomUUID()}.$ext")
        try {
            copy(temp)
            val icon = loadApkIcon(context, temp.path) ?: return@withContext null
            runCatching { writeCacheFile(saved) { icon.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
            icon
        } catch (_: Exception) {
            null
        } finally {
            temp.delete()
        }
    }

private fun loadApkIcon(context: Context, path: String): ImageBitmap? {
    val modified = File(path).lastModified()
    ApkIconCache.getIfFresh(path, modified)?.let { return it }
    val bmp = if (isPackageBundlePath(path)) {
        loadBundleIcon(context, path)
    } else {
        loadRawApkIcon(context, path)
    } ?: return null
    ApkIconCache.put(path, modified, bmp)
    return bmp
}

private fun isPackageBundlePath(path: String): Boolean {
    val lower = path.lowercase(Locale.ROOT)
    return lower.endsWith(".xapk") || lower.endsWith(".apks") || lower.endsWith(".apkm")
}

// Icon from an XAPK, APKS or APKM, else from its base APK.
private fun loadBundleIcon(context: Context, path: String): ImageBitmap? = runCatching {
    ZipFile(path).use { zip ->
        val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
        val iconEntry = entries.firstOrNull { isBundleIconName(it.name, rootOnly = true) }
            ?: entries.firstOrNull { isBundleIconName(it.name, rootOnly = false) }
        if (iconEntry != null && iconEntry.size in 1..4_000_000L) {
            val bytes = zip.getInputStream(iconEntry).use { it.readCapped(4_000_000) }
            bytes?.let { decodeScaledBitmap(it, 128) }?.let { return@use it.asImageBitmap() }
        }
        val baseApk = entries.firstOrNull { it.name.substringAfterLast('/').equals("base.apk", ignoreCase = true) }
            ?: entries.firstOrNull { entry ->
                val leaf = entry.name.substringAfterLast('/').lowercase(Locale.ROOT)
                leaf.endsWith(".apk") && !leaf.startsWith("config.") && !leaf.startsWith("split_")
            }
            ?: entries.firstOrNull { it.name.lowercase(Locale.ROOT).endsWith(".apk") }
        if (baseApk != null && baseApk.size in 1..120_000_000L) {
            val tmp = File.createTempFile("hatch_bundle_icon_", ".apk", context.cacheDir)
            try {
                // Stops at the size limit, whatever the ZIP header says.
                var total = 0L
                zip.getInputStream(baseApk).use { input ->
                    tmp.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (total <= 120_000_000L) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            output.write(buf, 0, n)
                        }
                    }
                }
                if (total > 120_000_000L) return@use null
                return@use loadRawApkIcon(context, tmp.path)
            } finally {
                tmp.delete()
            }
        }
        null
    }
}.getOrNull()

private fun isBundleIconName(entryName: String, rootOnly: Boolean): Boolean {
    val normalized = entryName.replace('\\', '/').trimStart('/')
    if (rootOnly && '/' in normalized) return false
    val leaf = normalized.substringAfterLast('/').lowercase(Locale.ROOT)
    return leaf == "icon.png" || leaf == "icon.webp" || leaf == "icon.jpg" || leaf == "icon.jpeg"
}

private fun decodeScaledBitmap(bytes: ByteArray, maxPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}

private fun loadRawApkIcon(context: Context, path: String): ImageBitmap? = runCatching {
    val pm = context.packageManager
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        pm.getPackageArchiveInfo(path, 0)
    } ?: return null
    val appInfo = info.applicationInfo ?: return null
    appInfo.sourceDir = path
    appInfo.publicSourceDir = path
    val drawable = appInfo.loadIcon(pm) ?: return null
    drawableToBitmap(drawable, 128).asImageBitmap()
}.getOrNull()

private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(canvas)
    return bmp
}

// A small badge, such as "Half extracted", on a row.
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.tertiaryContainer) {
    Box(
        modifier
            .clip(MaterialTheme.shapes.extraSmall)
            .background(color)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        androidx.compose.material3.Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }
}

// Written to a temp file and moved, so no broken thumbnail.
private fun writeCacheFile(target: File, write: (java.io.OutputStream) -> Unit) {
    val temp = File(target.parentFile, ".${target.name}.${java.util.UUID.randomUUID()}.tmp")
    try {
        temp.outputStream().use(write)
        if (!temp.renameTo(target)) error("rename")
    } finally {
        if (temp.exists()) temp.delete()
    }
}
