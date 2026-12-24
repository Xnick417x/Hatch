package io.github.xnick417x.hatch.files

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Cached used and available space for a granted SAF app storage tree.
data class AppStorageUsage(
    val usedBytes: Long,
    val freeBytes: Long,
    val totalBytes: Long,
)

// An app exposing storage through Android's DocumentsProvider.
data class AppStorageProvider(
    val id: String,
    val label: String,
    val packageName: String,
    val authority: String,
    val treeUri: String? = null,
    val granted: Boolean = false,
    val usedBytes: Long = -1L,
    val freeBytes: Long = -1L,
    val totalBytes: Long = -1L,
    val measuring: Boolean = false,
) {
    // The app's share of the phone's storage.
    val usedFraction: Float
        get() = when {
            usedBytes >= 0L && totalBytes > 0L -> (usedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            usedBytes >= 0L && freeBytes > 0L -> (usedBytes.toFloat() / (usedBytes + freeBytes)).coerceIn(0f, 1f)
            else -> 0f
        }
}

// Represents a file or folder inside a granted SAF document tree.
data class SafItem(
    val uri: String,
    val documentId: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val mimeType: String,
    val canWrite: Boolean,
    val kind: FileKind,
)

// Real phone path of an App Storage document; null if unknown.
object SafRealPath {
    private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"
    private const val TERMUX = "com.termux.documents"
    private val volumeId = Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")

    fun of(authority: String?, documentId: String, exists: (String) -> Boolean = { java.io.File(it).exists() }): String? {
        if (authority == null || documentId.isEmpty()) return null
        return when (authority) {
            // Termux names every document by its absolute path inside its own home.
            TERMUX -> documentId.takeIf { it.startsWith("/") }
            EXTERNAL_STORAGE -> externalStoragePath(documentId)
            // Other apps: only an absolute-path ID that exists or is in app data.
            else -> documentId.takeIf { id ->
                id.startsWith("/") && !id.contains("/../") && (exists(id) || appDataFolder.matches(id))
            }
        }
    }

    private val appDataFolder = Regex("^/data/(data|user/\\d+)/[A-Za-z0-9_.]+(/.*)?$")

    // "primary:" is internal storage; "1A2B-3C4D:" is that SD or USB.
    private fun externalStoragePath(documentId: String): String? {
        val volume = documentId.substringBefore(':', missingDelimiterValue = "")
        if (volume.isEmpty()) return null
        val rest = documentId.substringAfter(':').trim('/')
        val root = when {
            volume == "primary" -> "/storage/emulated/0"
            volume == "home" -> "/storage/emulated/0/Documents"
            volumeId.matches(volume) -> "/storage/$volume"
            else -> return null
        }
        return if (rest.isEmpty()) root else "$root/$rest"
    }
}

// Finds and opens app-exposed storage (Termux, emulators, etc.).
class AndroidAppStorageRepository(
    private val context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val app = context.applicationContext
    private val usageCache = ConcurrentHashMap<String, AppStorageUsage>()
    private val folderSizeCache = ConcurrentHashMap<String, Long>()
    private val dirtyUris = ConcurrentHashMap.newKeySet<String>()

    // Clears cached SAF folder size measurements so the next refresh recounts them.
    fun invalidateUsage(treeUri: String? = null) {
        if (treeUri == null) {
            usageCache.clear()
            folderSizeCache.clear()
            dirtyUris.clear()
        } else {
            usageCache.remove(treeUri)
            invalidateFolderSizes(treeUri)
            dirtyUris.add(treeUri)
        }
    }

    fun invalidateFolderSizes(treeUri: String? = null) {
        if (treeUri == null) {
            folderSizeCache.clear()
            return
        }
        val prefix = "$treeUri::"
        folderSizeCache.keys.removeIf { it.startsWith(prefix) }
    }

    fun cachedFolderSize(treeUri: String, documentId: String): Long? =
        folderSizeCache["$treeUri::$documentId"]

    // Finds installed DocumentsProviders and merges granted URIs.
    suspend fun discover(
        saved: List<Pair<String, String>>,
        savedUsage: Map<String, Long> = emptyMap(),
    ): List<AppStorageProvider> = withContext(io) {
        val pm = app.packageManager
        val intent = Intent(DocumentsContract.PROVIDER_INTERFACE)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentContentProviders(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentContentProviders(intent, 0)
        }
        val persisted = app.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri }
        val persistedByAuth = persisted.associateBy { it.authority.orEmpty() }
        val savedByUri = saved.toMap()
        val (deviceFree, deviceTotal) = deviceSpace()
        // Seeds the cache from saved sizes unless that URI was invalidated.
        for ((uriStr, used) in savedUsage) {
            if (used >= 0L && !usageCache.containsKey(uriStr) && uriStr !in dirtyUris) {
                usageCache[uriStr] = AppStorageUsage(used, deviceFree, deviceTotal)
            }
        }

        val result = linkedMapOf<String, AppStorageProvider>()
        for (info in resolved) {
            val provider = info.providerInfo ?: continue
            val authority = provider.authority ?: continue
            val appFlags = provider.applicationInfo?.flags ?: 0
            val isSystemApp = (appFlags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
            if (isSystemApp) continue
            if (authority in SYSTEM_AUTHORITIES || SYSTEM_PREFIXES.any { authority.startsWith(it) }) continue
            if (provider.packageName == app.packageName) continue
            val grantedUri = persistedByAuth[authority]
            // Cloud-only providers hide from the tree picker without this flag.
            if (grantedUri == null && NON_TREE_CLOUD_PREFIXES.any { authority.startsWith(it) || provider.packageName.startsWith(it) }) continue
            val grantedStr = grantedUri?.toString()
            val cached = grantedStr?.let { usageCache[it] }
            val label = provider.applicationInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
                ?: provider.loadLabel(pm).toString().ifBlank { authority }
            result[authority] = AppStorageProvider(
                id = grantedStr ?: "provider:$authority",
                label = grantedStr?.let { savedByUri[it] } ?: label,
                packageName = provider.packageName,
                authority = authority,
                treeUri = grantedStr,
                granted = grantedUri != null,
                usedBytes = cached?.usedBytes ?: -1L,
                freeBytes = cached?.freeBytes ?: if (grantedUri != null) deviceFree else -1L,
                totalBytes = cached?.totalBytes ?: if (grantedUri != null) deviceTotal else -1L,
                measuring = grantedUri != null && cached == null,
            )
        }
        // Adds picked trees whose authority wasn't discovered.
        for ((uriStr, label) in saved) {
            val uri = runCatching { uriStr.toUri() }.getOrNull() ?: continue
            val auth = uri.authority.orEmpty()
            if (auth in result && result[auth]?.treeUri == uriStr) continue
            val active = persisted.any { it.toString() == uriStr }
            if (!active) continue
            val key = if (auth.isNotEmpty() && auth !in result) auth else uriStr
            val cached = usageCache[uriStr]
            result[key] = AppStorageProvider(
                id = uriStr,
                label = label.ifBlank { resolveLabel(uri) },
                packageName = resolvePackage(auth),
                authority = auth,
                treeUri = uriStr,
                granted = true,
                usedBytes = cached?.usedBytes ?: -1L,
                freeBytes = cached?.freeBytes ?: deviceFree,
                totalBytes = cached?.totalBytes ?: deviceTotal,
                measuring = cached == null,
            )
        }
        result.values.sortedWith(compareByDescending<AppStorageProvider> { it.granted }.thenBy { it.label.lowercase() })
    }

    // Used bytes in a granted tree against free space.
    suspend fun measureUsage(
        treeUri: String,
        authority: String,
        force: Boolean = false,
        onProgress: (Long) -> Unit = {},
    ): AppStorageUsage = withContext(io) {
        if (!force) {
            usageCache[treeUri]?.let { return@withContext it }
        }
        val (deviceFree, deviceTotal) = deviceSpace()
        val (rootFree, rootTotal) = queryRootSpace(authority)
        val freeBytes = if (rootFree > 0L) rootFree else deviceFree
        val totalBytes = if (rootTotal > 0L) rootTotal else deviceTotal
        val maxPlausible = if (totalBytes > 0L) totalBytes else Long.MAX_VALUE
        val usedBytes = walkTreeStats(treeUri.toUri(), null, authority, maxPlausible, onProgress).bytes
        AppStorageUsage(usedBytes = usedBytes, freeBytes = freeBytes, totalBytes = totalBytes).also {
            usageCache[treeUri] = it
            dirtyUris.remove(treeUri)
        }
    }

    // Counts files, folders and bytes under a folder for Properties.
    suspend fun folderStats(treeUri: String, documentId: String): FolderStats = withContext(io) {
        val uri = treeUri.toUri()
        val (_, deviceTotal) = deviceSpace()
        walkTreeStats(uri, documentId, uri.authority.orEmpty(), if (deviceTotal > 0L) deviceTotal else Long.MAX_VALUE).also {
            if (it.done) folderSizeCache["$treeUri::$documentId"] = it.bytes
        }.copy(done = true)
    }

    // Null when the folder is too big to count in full; [quick] gives up sooner.
    suspend fun measureFolderSize(
        treeUri: String,
        documentId: String,
        force: Boolean = false,
        quick: Boolean = false,
    ): Long? = withContext(io) {
        val key = "$treeUri::$documentId"
        if (!force) {
            folderSizeCache[key]?.let { return@withContext it }
        }
        val uri = treeUri.toUri()
        val (_, deviceTotal) = deviceSpace()
        val maxPlausible = if (deviceTotal > 0L) deviceTotal else Long.MAX_VALUE
        val stats = walkTreeStats(
            tree = uri,
            startDocId = documentId,
            authority = uri.authority.orEmpty(),
            maxFileBytes = maxPlausible,
            maxNodes = if (quick) MAX_ROW_MEASURE_NODES else MAX_MEASURE_NODES,
            maxMs = if (quick) MAX_ROW_MEASURE_MS else MAX_MEASURE_MS,
        )
        if (!stats.done) return@withContext null
        folderSizeCache[key] = stats.bytes
        stats.bytes
    }

    // Counts immediate visible children inside a SAF directory.
    suspend fun countChildren(treeUri: String, documentId: String, showHidden: Boolean): Int? = withContext(io) {
        runCatching {
            val tree = treeUri.toUri()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
            val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            app.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                var count = 0
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                    if (showHidden || !name.startsWith(".")) count++
                }
                count
            }
        }.getOrNull()
    }

    // Walks a tree without Wine and Termux link bridges; done if no limit hit.
    private suspend fun walkTreeStats(
        tree: Uri,
        startDocId: String?,
        authority: String,
        maxFileBytes: Long,
        onProgress: (Long) -> Unit = {},
        maxNodes: Int = MAX_MEASURE_NODES,
        maxMs: Long = MAX_MEASURE_MS,
    ): FolderStats {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return FolderStats(done = true)
        val startId = startDocId ?: rootDocId
        val fromRoot = startDocId == null || startDocId == rootDocId
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val queue = ArrayDeque<Pair<String, Int>>()
        val seen = HashSet<String>()
        val seenFileKeys = HashSet<Pair<Long, Long>>()
        queue.add(startId to 0)
        seen.add(startId)
        var files = 0L
        var folders = 0L
        var bytes = 0L
        var nodes = 0
        var lastReport = SystemClock.elapsedRealtime()
        val deadline = lastReport + maxMs
        while (queue.isNotEmpty() && nodes < maxNodes && SystemClock.elapsedRealtime() < deadline) {
            currentCoroutineContext().ensureActive()
            val (docId, depth) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val entries = ArrayList<WalkEntry>()
            runCatching {
                app.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    while (cursor.moveToNext() && nodes < maxNodes) {
                        nodes++
                        val childId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                        val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                        val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                        entries += WalkEntry(childId, name, isDir, size, mod)
                    }
                }
            }
            val hasUsrSibling = entries.any { it.isDir && it.name == "usr" }
            val inWineUsers = docId.contains("/users/", ignoreCase = true)
            for (entry in entries) {
                if (shouldSkipSymlinkBridge(authority, rootDocId, entry.docId, entry.name, entry.isDir, fromRoot && depth == 0, hasUsrSibling, inWineUsers)) {
                    continue
                }
                if (entry.isDir) {
                    folders++
                    if (depth < MAX_MEASURE_DEPTH && seen.add(entry.docId)) {
                        queue.add(entry.docId to (depth + 1))
                    }
                } else {
                    files++
                    if (entry.size in 1L..maxFileBytes) {
                        val duplicate = entry.size >= DEDUP_MIN_BYTES && entry.lastModified > 0L &&
                            !seenFileKeys.add(entry.size to entry.lastModified)
                        if (!duplicate) bytes += entry.size
                    }
                }
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                lastReport = now
                onProgress(bytes)
            }
        }
        return FolderStats(files = files, folders = folders, bytes = bytes, done = queue.isEmpty() && nodes < maxNodes)
    }

    private data class WalkEntry(
        val docId: String,
        val name: String,
        val isDir: Boolean,
        val size: Long,
        val lastModified: Long,
    )

    // Skips known link bridges (Termux, Wine, usrmerge, virtual dirs).
    private fun shouldSkipSymlinkBridge(
        authority: String,
        rootDocId: String,
        childId: String,
        name: String,
        isDir: Boolean,
        atRootLevel: Boolean,
        hasUsrSibling: Boolean,
        inWineUsers: Boolean,
    ): Boolean {
        if (authority == TERMUX_AUTHORITY && atRootLevel && name == "storage") return true
        if (isDir && name.equals("dosdevices", ignoreCase = true)) return true
        if (isDir && name.length == 2 && name[0].isLetter() && name[1] == ':') return true
        if (isDir && name in VIRTUAL_DIR_NAMES) return true
        if (isDir && hasUsrSibling && name in USRMERGE_SYMLINK_DIRS) return true
        if (isDir && inWineUsers && name in WINE_HOST_LINK_DIRS) return true
        if (rootDocId.startsWith("/") && !rootDocId.startsWith("/storage/") &&
            (childId.startsWith("/storage/") || childId.startsWith("/sdcard/") || childId.startsWith("/proc/") || childId.startsWith("/sys/"))
        ) {
            return true
        }
        return false
    }

    private fun queryRootSpace(authority: String): Pair<Long, Long> {
        if (authority.isBlank()) return -1L to -1L
        val rootsUri = DocumentsContract.buildRootsUri(authority)
        val projection = arrayOf(
            DocumentsContract.Root.COLUMN_AVAILABLE_BYTES,
            DocumentsContract.Root.COLUMN_CAPACITY_BYTES,
        )
        return runCatching {
            app.contentResolver.query(rootsUri, projection, null, null, null)?.use { cursor ->
                val availIdx = cursor.getColumnIndex(DocumentsContract.Root.COLUMN_AVAILABLE_BYTES)
                val capIdx = cursor.getColumnIndex(DocumentsContract.Root.COLUMN_CAPACITY_BYTES)
                if (cursor.moveToFirst()) {
                    val avail = if (availIdx >= 0 && !cursor.isNull(availIdx)) cursor.getLong(availIdx) else -1L
                    val cap = if (capIdx >= 0 && !cursor.isNull(capIdx)) cursor.getLong(capIdx) else -1L
                    avail to cap
                } else {
                    -1L to -1L
                }
            } ?: (-1L to -1L)
        }.getOrDefault(-1L to -1L)
    }

    private fun deviceSpace(): Pair<Long, Long> = runCatching {
        val stat = StatFs(Environment.getDataDirectory().path)
        stat.availableBytes to stat.totalBytes
    }.getOrElse {
        runCatching {
            val stat = StatFs(Environment.getExternalStorageDirectory().path)
            stat.availableBytes to stat.totalBytes
        }.getOrDefault(-1L to -1L)
    }

    // All persisted trees still accessible, for destination pickers.
    suspend fun grantedTrees(): List<AppStorageProvider> = withContext(io) {
        val persisted = app.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri }
        persisted.mapNotNull { uri ->
            val auth = uri.authority.orEmpty()
            if (auth in SYSTEM_AUTHORITIES || SYSTEM_PREFIXES.any { auth.startsWith(it) }) return@mapNotNull null
            val uriStr = uri.toString()
            AppStorageProvider(
                id = uriStr,
                label = resolveLabel(uri),
                packageName = resolvePackage(auth),
                authority = auth,
                treeUri = uriStr,
                granted = true,
            )
        }.sortedBy { it.label.lowercase() }
    }

    // The tree picker intent, hinting at a provider's roots if given.
    fun grantIntent(authority: String?): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
        )
        if (!authority.isNullOrBlank()) {
            putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildRootsUri(authority))
        }
    }

    // Persists read and write access to a picked tree and names it.
    fun persistTree(uri: Uri, fallbackLabel: String? = null): Triple<String, String, String> {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { app.contentResolver.takePersistableUriPermission(uri, flags) }
            .onFailure {
                runCatching {
                    app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        val authority = uri.authority.orEmpty()
        val label = fallbackLabel?.takeIf { it.isNotBlank() } ?: resolveLabel(uri)
        return Triple(label, authority, resolvePackage(authority))
    }

    // Whether access to uri was really kept after the picker.
    fun isPersisted(uri: Uri): Boolean =
        app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    fun revokeTree(uriStr: String) {
        val uri = runCatching { uriStr.toUri() }.getOrNull() ?: return
        // One at a time: a read-only grant has no write part to release.
        runCatching { app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        runCatching { app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    fun rootDocumentId(treeUri: String): String =
        DocumentsContract.getTreeDocumentId(treeUri.toUri())

    // Lists immediate children of a folder inside a SAF document tree.
    suspend fun list(treeUri: String, documentId: String?, showHidden: Boolean): Result<List<SafItem>> = withContext(io) {
        runCatching {
            val tree = treeUri.toUri()
            val parentId = documentId ?: DocumentsContract.getTreeDocumentId(tree)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_FLAGS,
            )
            val items = mutableListOf<SafItem>()
            app.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val flagsIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
                while (cursor.moveToNext()) {
                    val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else docId
                    if (!showHidden && name.startsWith(".")) continue
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else "application/octet-stream"
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                    val modified = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                    val flags = if (flagsIdx >= 0 && !cursor.isNull(flagsIdx)) cursor.getInt(flagsIdx) else 0
                    val writeFlags = DocumentsContract.Document.FLAG_SUPPORTS_WRITE or DocumentsContract.Document.FLAG_SUPPORTS_DELETE or
                        (if (isDir) DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE else 0)
                    val canWrite = (flags and writeFlags) != 0
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                    items += SafItem(
                        uri = docUri.toString(),
                        documentId = docId,
                        name = name,
                        isDirectory = isDir,
                        size = if (isDir) 0L else size,
                        lastModified = modified,
                        mimeType = mime,
                        canWrite = canWrite,
                        kind = FileKind.of(name, isDir),
                    )
                }
            } ?: throw IOException(Words.get(R.string.files_saf_unreadable))
            items.sortedWith(compareBy<SafItem> { !it.isDirectory }.thenComparator { a, b -> NaturalOrder.compare(a.name, b.name) })
        }
    }

    suspend fun createFolder(treeUri: String, parentDocId: String, name: String): Result<Unit> = withContext(io) {
        runCatching {
            val trimmed = name.trim()
            if (trimmed.isEmpty() || trimmed.contains('/')) throw IllegalArgumentException(Words.get(R.string.files_invalid_folder_name))
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), parentDocId)
            DocumentsContract.createDocument(app.contentResolver, parentUri, DocumentsContract.Document.MIME_TYPE_DIR, trimmed)
                ?: throw IOException(Words.get(R.string.files_folder_failed))
            invalidateUsage(treeUri)
        }
    }

    suspend fun createFile(treeUri: String, parentDocId: String, name: String): Result<Unit> = withContext(io) {
        runCatching {
            val trimmed = name.trim()
            if (trimmed.isEmpty() || trimmed.contains('/')) throw IllegalArgumentException(Words.get(R.string.files_invalid_file_name))
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), parentDocId)
            DocumentsContract.createDocument(app.contentResolver, parentUri, mimeTypeOf(trimmed), trimmed)
                ?: throw IOException(Words.get(R.string.files_file_failed))
            invalidateUsage(treeUri)
        }
    }

    // Renames, or copies and deletes when the provider can't rename.
    suspend fun rename(
        treeUri: String,
        documentId: String,
        newName: String,
        parentDocId: String? = null,
        item: SafItem? = null,
    ): Result<Unit> = withContext(io) {
        runCatching {
            val trimmed = newName.trim()
            if (trimmed.isEmpty() || trimmed.contains('/')) throw IllegalArgumentException(Words.get(R.string.files_invalid_name))
            if (item != null && trimmed == item.name) return@runCatching
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), documentId)
            val directOk = runCatching {
                DocumentsContract.renameDocument(app.contentResolver, docUri, trimmed) != null
            }.getOrDefault(false)
            if (directOk) {
                invalidateUsage(treeUri)
                return@runCatching
            }
            if (parentDocId == null || item == null) {
                throw IOException(Words.get(R.string.files_saf_no_rename))
            }
            val siblings = list(treeUri, parentDocId, showHidden = true).getOrDefault(emptyList())
            if (siblings.any { it.documentId != item.documentId && it.name == trimmed }) {
                throw IOException(Words.get(R.string.files_name_exists))
            }
            copySafRecursive(treeUri, item, treeUri, parentDocId, overrideName = trimmed)
            if (!DocumentsContract.deleteDocument(app.contentResolver, docUri)) {
                throw IOException(Words.get(R.string.files_saf_moved_kept, trimmed))
            }
            invalidateUsage(treeUri)
        }
    }

    suspend fun delete(treeUri: String, documentId: String): Result<Unit> = withContext(io) {
        runCatching {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), documentId)
            if (!DocumentsContract.deleteDocument(app.contentResolver, docUri)) {
                throw IOException(Words.get(R.string.files_saf_item_not_deleted))
            }
            invalidateUsage(treeUri)
        }
    }

    suspend fun deleteItems(treeUri: String, items: List<SafItem>): Result<Int> = JobNotices.track(R.plurals.files_op_deleting, items.size, null, io) {
        runCatching {
            val tree = treeUri.toUri()
            var deleted = 0
            var failed = 0
            for (item in items) {
                currentCoroutineContext().ensureActive()
                val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, item.documentId)
                val ok = runCatching { DocumentsContract.deleteDocument(app.contentResolver, docUri) }.getOrDefault(false)
                if (ok) deleted++ else failed++
            }
            if (deleted > 0) invalidateUsage(treeUri)
            if (failed > 0) {
                if (deleted == 0) {
                    throw IOException(Words.get(R.string.files_saf_items_not_deleted))
                }
                throw IOException(Words.get(R.string.files_saf_deleted_some, deleted, items.size))
            }
            deleted
        }
    }

    // Copies or moves items to a local folder; sources go after success.
    suspend fun exportItemsToLocal(
        treeUri: String,
        items: List<SafItem>,
        destDir: String,
        move: Boolean,
    ): Result<Int> = JobNotices.track(if (move) R.plurals.files_op_moving else R.plurals.files_op_copying, items.size, destDir, io) {
        runCatching {
            val parent = File(destDir)
            if (!parent.isDirectory) throw IOException(Words.get(R.string.files_saf_dest_missing))
            var count = 0
            for (item in items) {
                currentCoroutineContext().ensureActive()
                exportRecursive(treeUri, item, parent)
                if (move) {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), item.documentId)
                    if (!DocumentsContract.deleteDocument(app.contentResolver, docUri)) {
                        throw IOException(Words.get(R.string.files_saf_copied_kept, item.name))
                    }
                }
                count++
            }
            if (move) invalidateUsage(treeUri)
            count
        }
    }

    // Copies or moves local files into an App Storage folder.
    suspend fun importLocalPaths(
        treeUri: String,
        parentDocId: String,
        localPaths: List<String>,
        move: Boolean,
    ): Result<Int> = JobNotices.track(if (move) R.plurals.files_op_moving else R.plurals.files_op_copying, localPaths.size, null, io) {
        runCatching {
            var count = 0
            for (path in localPaths) {
                currentCoroutineContext().ensureActive()
                val source = File(path)
                if (!source.exists()) throw IOException(Words.get(R.string.files_gone_named, source.name))
                importLocalRecursive(treeUri, parentDocId, source)
                if (move && !source.deleteRecursively()) {
                    throw IOException(Words.get(R.string.files_saf_copied_kept, source.name))
                }
                count++
            }
            invalidateUsage(treeUri)
            count
        }
    }

    private suspend fun importLocalRecursive(treeUri: String, parentDocId: String, source: File) {
        currentCoroutineContext().ensureActive()
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), parentDocId)
        if (source.isDirectory) {
            val dirUri = DocumentsContract.createDocument(
                app.contentResolver,
                parentUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                source.name,
            ) ?: throw IOException(Words.get(R.string.files_folder_failed_named, source.name))
            val childDocId = DocumentsContract.getDocumentId(dirUri)
            val children = source.listFiles().orEmpty()
            for (child in children) {
                importLocalRecursive(treeUri, childDocId, child)
            }
            return
        }
        val created = DocumentsContract.createDocument(
            app.contentResolver,
            parentUri,
            mimeTypeOf(source.name),
            source.name,
        ) ?: throw IOException(Words.get(R.string.files_create_failed_named, source.name))
        fillDocument(created, "${source.name}") { FileInputStream(source) }
    }

    // Copies or moves items within or between App Storage locations.
    suspend fun transferSafItems(
        srcTreeUri: String,
        items: List<SafItem>,
        dstTreeUri: String,
        dstParentDocId: String,
        move: Boolean,
    ): Result<Int> = JobNotices.track(if (move) R.plurals.files_op_moving else R.plurals.files_op_copying, items.size, null, io) {
        runCatching {
            var count = 0
            // Moving into the folder it is already in changes nothing.
            val here = if (move && srcTreeUri == dstTreeUri) {
                list(dstTreeUri, dstParentDocId, showHidden = true).getOrDefault(emptyList()).map { it.documentId }.toSet()
            } else {
                emptySet()
            }
            for (item in items) {
                currentCoroutineContext().ensureActive()
                if (item.documentId in here) {
                    count++
                    continue
                }
                if (srcTreeUri == dstTreeUri && item.isDirectory &&
                    (dstParentDocId == item.documentId || dstParentDocId.startsWith("${item.documentId}/"))
                ) {
                    throw IOException(Words.get(R.string.files_saf_inside_itself, item.name))
                }
                copySafRecursive(srcTreeUri, item, dstTreeUri, dstParentDocId)
                if (move) {
                    val srcUri = DocumentsContract.buildDocumentUriUsingTree(srcTreeUri.toUri(), item.documentId)
                    if (!DocumentsContract.deleteDocument(app.contentResolver, srcUri)) {
                        throw IOException(Words.get(R.string.files_saf_copied_kept, item.name))
                    }
                }
                count++
            }
            invalidateUsage(dstTreeUri)
            if (move) invalidateUsage(srcTreeUri)
            count
        }
    }

    private suspend fun copySafRecursive(
        srcTreeUri: String,
        item: SafItem,
        dstTreeUri: String,
        dstParentDocId: String,
        overrideName: String? = null,
    ) {
        currentCoroutineContext().ensureActive()
        val targetName = overrideName ?: item.name
        val dstParentUri = DocumentsContract.buildDocumentUriUsingTree(dstTreeUri.toUri(), dstParentDocId)
        if (item.isDirectory) {
            val dirUri = DocumentsContract.createDocument(
                app.contentResolver,
                dstParentUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                targetName,
            ) ?: throw IOException(Words.get(R.string.files_folder_failed_named, targetName))
            val newParentId = DocumentsContract.getDocumentId(dirUri)
            // A folder copy that fails partway is removed, not left half full.
            try {
                val children = list(srcTreeUri, item.documentId, showHidden = true).getOrThrow()
                for (child in children) {
                    copySafRecursive(srcTreeUri, child, dstTreeUri, newParentId)
                }
            } catch (e: Throwable) {
                runCatching { DocumentsContract.deleteDocument(app.contentResolver, dirUri) }
                throw e
            }
            return
        }
        val mime = if (overrideName != null) mimeTypeOf(targetName) else item.mimeType.ifBlank { mimeTypeOf(targetName) }
        val created = DocumentsContract.createDocument(
            app.contentResolver,
            dstParentUri,
            mime,
            targetName,
        ) ?: throw IOException(Words.get(R.string.files_create_failed_named, targetName))
        fillDocument(created, "$targetName") { app.contentResolver.openInputStream(item.uri.toUri()) ?: throw IOException(Words.get(R.string.files_read_failed_named, targetName)) }
    }

    // Fills a new document; on failure it's removed, not left cut off.
    private fun fillDocument(created: Uri, name: String, open: () -> java.io.InputStream) {
        try {
            open().use { input ->
                app.contentResolver.openOutputStream(created)?.use { output ->
                    input.copyTo(output, 1 shl 16)
                } ?: throw IOException(Words.get(R.string.files_write_failed_named, name))
            }
        } catch (e: Throwable) {
            runCatching { DocumentsContract.deleteDocument(app.contentResolver, created) }
            throw e
        }
    }

    private suspend fun exportRecursive(treeUri: String, item: SafItem, parent: File): File {
        // Another app names its files; a name with a path can't leave the folder.
        val name = item.name
        if (name.isEmpty() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it == '\u0000' }) {
            throw IOException(Words.get(R.string.files_unsafe_name, name))
        }
        val target = File(parent, name)
        if (item.isDirectory) {
            if (!target.exists() && !target.mkdirs()) throw IOException(Words.get(R.string.files_create_failed_named, target.name))
            val children = list(treeUri, item.documentId, showHidden = true).getOrThrow()
            for (child in children) {
                exportRecursive(treeUri, child, target)
            }
            return target
        }
        val out = if (target.exists()) LocalOperationsRepository.uniqueName(target) else target
        try {
            app.contentResolver.openInputStream(item.uri.toUri())?.use { input ->
                FileOutputStream(out).use { output -> input.copyTo(output, 1 shl 16) }
            } ?: throw IOException(Words.get(R.string.files_read_failed_named, item.name))
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
        return out
    }

    // Whether a bookmarked item is still there; unknown counts as yes.
    fun documentExists(treeUri: String, documentId: String): Boolean? = try {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), documentId)
        // A missing document comes back as no result, not an error.
        app.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } ?: false
    } catch (_: java.io.FileNotFoundException) {
        false
    } catch (e: IllegalArgumentException) {
        if (e.cause is java.io.FileNotFoundException || e.message?.contains("not found", ignoreCase = true) == true) false else null
    } catch (_: Exception) {
        null
    }

    fun openIntent(uriStr: String, mimeType: String): Intent {
        if (mimeType.equals("application/vnd.android.package-archive", ignoreCase = true) && !app.packageManager.canRequestPackageInstalls()) {
            return Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uriStr.toUri(), mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun shareIntent(uriStr: String, mimeType: String): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uriStr.toUri())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun shareItemsIntent(items: List<SafItem>): Intent? {
        val files = items.filter { !it.isDirectory }
        if (files.isEmpty()) return null
        if (files.size == 1) return shareIntent(files[0].uri, files[0].mimeType)
        val uris = ArrayList<Uri>(files.size)
        val mimes = HashSet<String>()
        for (file in files) {
            uris.add(file.uri.toUri())
            mimes.add(file.mimeType.ifBlank { "*/*" })
        }
        val commonType = when {
            mimes.size == 1 -> mimes.first()
            mimes.map { it.substringBefore('/') }.distinct().size == 1 -> "${mimes.first().substringBefore('/')}/*"
            else -> "*/*"
        }
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = commonType
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun resolveLabel(uri: Uri): String {
        val auth = uri.authority.orEmpty()
        val pm = app.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveContentProvider(auth, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveContentProvider(auth, 0)
        }
        val appLabel = info?.applicationInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
        val docName = runCatching { DocumentFile.fromTreeUri(app, uri)?.name }.getOrNull()?.takeIf { it.isNotBlank() }
        return when {
            appLabel != null && docName != null && !docName.equals(appLabel, ignoreCase = true) -> "$appLabel ($docName)"
            appLabel != null -> appLabel
            docName != null -> docName
            else -> auth.ifBlank { Words.get(R.string.files_app_storage) }
        }
    }

    private fun resolvePackage(authority: String): String {
        if (authority.isBlank()) return ""
        val pm = app.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveContentProvider(authority, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveContentProvider(authority, 0)
        }
        return info?.packageName.orEmpty()
    }

    private companion object {
        const val TERMUX_AUTHORITY = "com.termux.documents"
        const val MAX_MEASURE_NODES = 300_000
        const val MAX_MEASURE_DEPTH = 20
        const val MAX_MEASURE_MS = 20_000L
        const val MAX_ROW_MEASURE_NODES = 12_000
        const val MAX_ROW_MEASURE_MS = 700L
        const val PROGRESS_INTERVAL_MS = 400L
        const val DEDUP_MIN_BYTES = 4_096L
        val VIRTUAL_DIR_NAMES = setOf("proc", "sys", "dev", "apex", "mnt", "tmp")
        val USRMERGE_SYMLINK_DIRS = setOf("bin", "sbin", "lib", "lib64", "lib32")
        val WINE_HOST_LINK_DIRS = setOf("Desktop", "Documents", "Downloads", "Music", "Pictures", "Videos", "My Documents", "Templates")
        val SYSTEM_AUTHORITIES = setOf(
            "com.android.externalstorage.documents",
            "com.android.providers.downloads.documents",
            "com.android.providers.media.documents",
            "com.android.mtp.documents",
            "com.android.shell.documents",
            "com.android.traceur.documents",
            "com.android.documentsui.documents",
            "com.google.android.documentsui.documents",
        )
        val SYSTEM_PREFIXES = listOf(
            "com.google.android.apps.docs",
            "com.google.android.apps.nbu.files",
            "com.google.android.documentsui",
            "com.android.documentsui",
            "com.android.traceur",
            "com.android.providers.",
            "com.sec.android.app.myfiles",
        )
        val NON_TREE_CLOUD_PREFIXES = listOf(
            "me.proton.android.drive",
            "ch.protonmail.android",
            "mega.privacy.android.app",
            "com.dropbox.android",
            "com.microsoft.skydrive",
            "com.box.android",
            "com.pcloud.pcloud",
        )
    }
}
