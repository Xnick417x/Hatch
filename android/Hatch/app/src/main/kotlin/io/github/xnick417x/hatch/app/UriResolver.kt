package io.github.xnick417x.hatch.app

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import io.github.xnick417x.hatch.files.LocalOperationsRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Turns a shared item into a real path, copying a stream to Downloads.
object UriResolver {
    sealed interface Resolved {
        data class Path(val path: String) : Resolved
        data class Copied(val path: String) : Resolved
        data class Failed(val reason: String) : Resolved
    }

    suspend fun resolve(context: Context, uri: Uri, copyIfNeeded: Boolean = true): Resolved = withContext(Dispatchers.IO) {
        // Links into private app folders are never opened or copied.
        if (uri.scheme == ContentResolver.SCHEME_FILE && !isSharedPath(uri.path)) return@withContext Resolved.Failed("private")
        pathOf(context, uri)?.takeIf { isSharedPath(it) }?.let { p ->
            val f = File(p)
            if (f.isFile && f.canRead()) return@withContext Resolved.Path(f.path)
        }
        if (!copyIfNeeded) return@withContext Resolved.Failed("no path")
        copyToDownloads(context, uri)
    }

    // Real file only from Android's providers or Hatch's own; else a copy.
    suspend fun resolveForExtract(context: Context, uri: Uri, copy: Boolean = true): Resolved = withContext(Dispatchers.IO) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return@withContext Resolved.Failed("not a link")
        val system = uri.authority == EXTERNAL_STORAGE || uri.authority == DOWNLOADS || isOwn(context, uri)
        val granted = system && runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)
        if (granted) {
            pathOf(context, uri)?.takeIf { isSharedPath(it) }?.let { p ->
                val f = File(p)
                if (f.isFile && f.canRead()) return@withContext Resolved.Path(f.path)
            }
        }
        if (!copy) return@withContext Resolved.Failed("no path")
        // A cache copy, extracted into Download and then removed.
        copyTo(context, uri, File(context.cacheDir, "$QUICK_EXTRACT_DIR/${java.util.UUID.randomUUID()}"))
    }

    // /sdcard and its aliases mapped to the name Android uses.
    fun storagePath(path: String): String {
        val root = Environment.getExternalStorageDirectory().path
        val alias = STORAGE_ALIASES.firstOrNull { path == it || path.startsWith("$it/") } ?: return path
        return root + path.removePrefix(alias)
    }

    private val STORAGE_ALIASES = listOf("/sdcard", "/mnt/sdcard", "/storage/self/primary", "/mnt/user/0/primary")

    // Shared storage only: under /storage, never an app's own data folder.
    fun isSharedPath(path: String?): Boolean {
        if (path.isNullOrEmpty()) return false
        val real = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
        val primary = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrNull()
        val shared = real.startsWith("/storage/") || (primary != null && (real == primary || real.startsWith("$primary/")))
        return shared && !real.contains("/Android/data/") && !real.contains("/Android/obb/") &&
            !real.endsWith("/Android/data") && !real.endsWith("/Android/obb")
    }

    // The path behind [uri] when one can be found without copying.
    fun pathOf(context: Context, uri: Uri): String? {
        when (uri.scheme) {
            ContentResolver.SCHEME_FILE -> return uri.path?.let(::storagePath)
            ContentResolver.SCHEME_CONTENT -> Unit
            else -> return null
        }
        val authority = uri.authority ?: return null
        ownPath(context, uri)?.let { return it }
        if (DocumentsContract.isDocumentUri(context, uri)) {
            val docId = DocumentsContract.getDocumentId(uri)
            when (authority) {
                EXTERNAL_STORAGE -> return externalDocumentPath(docId, Environment.getExternalStorageDirectory().path)
                DOWNLOADS -> {
                    if (docId.startsWith("raw:")) return docId.removePrefix("raw:")
                    downloadsByName(context, uri)?.let { return it }
                }
                MEDIA_DOCUMENTS -> {
                    val (type, id) = docId.split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                    val base = when (type) {
                        "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        else -> MediaStore.Files.getContentUri("external")
                    }
                    return dataColumn(context, Uri.withAppendedPath(base, id))
                }
            }
        }
        if (authority == "media" || authority.startsWith("media")) return dataColumn(context, uri)
        // Some file managers put the path in their own provider URIs.
        uri.path?.let { p ->
            val external = p.substringAfter("/external_files", "").takeIf { it.isNotEmpty() }?.let { Environment.getExternalStorageDirectory().path + it }
            val candidates = listOfNotNull(p, p.substringAfter("/root"), external)
            candidates.firstOrNull { it.startsWith("/storage/") && File(it).isFile }?.let { return it }
        }
        return dataColumn(context, uri)
    }

    private fun isOwn(context: Context, uri: Uri): Boolean = uri.authority == "${context.packageName}.files"

    // Hatch's own Open with links: storage/<rest> or root/<rest> under /storage.
    private fun ownPath(context: Context, uri: Uri): String? {
        if (!isOwn(context, uri)) return null
        val parts = uri.pathSegments
        val rest = parts.drop(1).joinToString("/").takeIf { it.isNotEmpty() } ?: return null
        val path = when (parts.firstOrNull()) {
            "storage" -> "${Environment.getExternalStorageDirectory().path}/$rest"
            "root" -> "/storage/$rest"
            else -> return null
        }
        return path.takeIf { isSharedPath(it) && File(it).isFile }
    }

    // The folder a URI names, from storage provider or file URIs.
    fun folderOf(context: Context, uri: Uri): String? {
        val path = when (uri.scheme) {
            ContentResolver.SCHEME_FILE -> uri.path?.let(::storagePath)
            ContentResolver.SCHEME_CONTENT -> when (uri.authority) {
                EXTERNAL_STORAGE -> documentIdOf(uri.pathSegments)?.let {
                    externalDocumentPath(it, Environment.getExternalStorageDirectory().path)
                }
                DOWNLOADS -> documentIdOf(uri.pathSegments)?.let { id ->
                    when {
                        // `document/downloads` or `root/downloads`, the whole Downloads folder.
                        id.removeSuffix(":") == "downloads" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path
                        id.startsWith("raw:") -> id.removePrefix("raw:")
                        // Folders inside Download, named by their MediaStore row.
                        id.startsWith("msd:") || id.startsWith("msf:") -> id.substringAfter(':').toLongOrNull()?.let {
                            dataColumn(context, MediaStore.Files.getContentUri("external", it))
                        }
                        else -> null
                    }
                }
                else -> uri.path?.let { p ->
                    val external = p.substringAfter("/external_files", "").takeIf { it.isNotEmpty() }?.let { Environment.getExternalStorageDirectory().path + it }
                    listOfNotNull(p, p.substringAfter("/root"), external)
                        .firstOrNull { it.startsWith("/storage/") && File(it).isDirectory }
                } ?: runCatching { pathOf(context, uri) }.getOrNull()
            }
            else -> null
        } ?: return null
        val dir = File(path).normalize()
        // Private files, Hatch's or any app's, are not for browsing.
        if (!dir.isDirectory || !isSharedPath(dir.path)) return null
        return dir.path
    }

    // The document a storage provider URI points at.
    fun documentIdOf(segments: List<String>): String? = when {
        segments.size >= 4 && segments[0] == "tree" && segments[2] == "document" -> segments[3]
        segments.size >= 2 && (segments[0] == "document" || segments[0] == "tree") -> segments[1]
        segments.size >= 2 && segments[0] == "root" -> segments[1] + ":"
        else -> null
    }.takeIf { !it.isNullOrEmpty() }

    // MIME types other apps use when they ask to show a folder.
    val FOLDER_TYPES = setOf(
        DocumentsContract.Document.MIME_TYPE_DIR,
        "vnd.android.document/root",
        "resource/folder",
        "inode/directory",
        "x-directory/normal",
    )

    // Like "primary:Download/game.zip" from the storage provider.
    fun externalDocumentPath(docId: String, primaryRoot: String): String? {
        val colon = docId.indexOf(':')
        if (colon < 0) return null
        val volume = docId.substring(0, colon)
        val rest = docId.substring(colon + 1)
        if (volume.isEmpty() || '/' in volume || volume == "." || volume == "..") return null
        val root = if (volume.equals("primary", ignoreCase = true)) primaryRoot else "/storage/$volume"
        return if (rest.isEmpty()) root else "$root/$rest"
    }

    @Suppress("DEPRECATION")
    private fun dataColumn(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.stringAt(MediaStore.MediaColumns.DATA) else null
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    // Downloads hides paths; same name and size means same file.
    private fun downloadsByName(context: Context, uri: Uri): String? {
        val (name, size) = nameAndSize(context, uri) ?: return null
        // One plain name of a known size, else the match can't be trusted.
        if (size == null || name != safeName(name)) return null
        val f = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name)
        return f.path.takeIf { f.isFile && f.length() == size }
    }

    private fun nameAndSize(context: Context, uri: Uri): Pair<String, Long?>? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val name = c.stringAt(OpenableColumns.DISPLAY_NAME) ?: return@use null
            val sizeIndex = c.getColumnIndex(OpenableColumns.SIZE)
            name to (if (sizeIndex >= 0 && !c.isNull(sizeIndex)) c.getLong(sizeIndex) else null)
        }
    }.getOrNull()

    // The name the other app gives its file, made safe; null when it says none.
    fun nameOf(context: Context, uri: Uri): String? = nameAndSize(context, uri)?.first?.let(::safeName)

    private fun copyToDownloads(context: Context, uri: Uri): Resolved =
        copyTo(context, uri, File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Hatch"))

    private val copyLock = Any()

    private fun copyTo(context: Context, uri: Uri, dir: File): Resolved {
        val name = nameAndSize(context, uri)?.first?.let(::safeName) ?: "archive"
        if (!dir.isDirectory && !dir.mkdirs()) return Resolved.Failed("${dir.name} could not be created")
        // The name is picked and taken in one step, so copies can't mix.
        val tmp = File(dir, ".${name}.${java.util.UUID.randomUUID()}.hatch-copy")
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: return Resolved.Failed("the sending app gave nothing to read")
            input.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out, 1 shl 20) } }
            val target = synchronized(copyLock) {
                val wanted = File(dir, name)
                val free = if (wanted.exists()) LocalOperationsRepository.uniqueName(wanted) else wanted
                if (tmp.renameTo(free)) free else null
            } ?: return Resolved.Failed("the copy could not be named $name")
            Resolved.Copied(target.path)
        } catch (e: Exception) {
            Resolved.Failed(e.message ?: e.toString())
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    // A display name sent by another app may hold anything, including a path.
    fun safeName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.map { if (it in "\\:*?\"<>|" || it.code < 32) '_' else it }.joinToString("")
        val name = cleaned.trimStart('.').ifEmpty { "archive" }
        if (name.length <= 200) return name
        // Cut from the middle, so .zip or .tar.gz stays on the end.
        val ext = name.substringAfter('.', "").takeLast(20).let { if (it.isEmpty()) "" else ".$it" }
        return name.take(200 - ext.length) + ext
    }

    private fun Cursor.stringAt(column: String): String? {
        val i = getColumnIndex(column)
        return if (i >= 0 && !isNull(i)) getString(i) else null
    }

    // Archives copied for a one-tap extract, removed once done.
    const val QUICK_EXTRACT_DIR = "quick_extract"
    private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"
    private const val DOWNLOADS = "com.android.providers.downloads.documents"
    private const val MEDIA_DOCUMENTS = "com.android.providers.media.documents"
}
