package io.github.xnick417x.hatch.files

import android.os.FileObserver
import android.os.StatFs
import io.github.xnick417x.hatch.engine.Archives
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// A folder's contents counted so far; [done] once all of it is counted.
data class FolderStats(
    val files: Long = 0,
    val folders: Long = 0,
    val bytes: Long = 0,
    val done: Boolean = false,
    // Folders that could not be read.
    val unreadable: Long = 0,
)

// Free and total bytes of the volume holding a path.
data class Space(val free: Long, val total: Long)

// Reading and naming files; copying goes through Operations.
interface FileRepository {
    suspend fun list(path: String, showHidden: Boolean): Result<List<FileItem>>

    // Emits whenever something in [path] changes, debounced.
    fun watch(path: String): Flow<Unit>
    suspend fun stat(path: String): FileItem?

    // Names containing [query], ignoring case, found under [root]; at most [limit].
    fun search(root: String, query: String, showHidden: Boolean, limit: Int = 2000): Flow<FileItem>
    fun folderStats(path: String): Flow<FolderStats>
    fun cachedFolderSize(path: String): Long? = null

    // Every byte under [path]; a [quick] one gives up on a big folder with null.
    suspend fun measureFolderSize(path: String, force: Boolean = false, quick: Boolean = false): Long? = null
    fun invalidateFolderSizes(parentPath: String? = null) = Unit
    suspend fun createFolder(parent: String, name: String): Result<FileItem>
    suspend fun createFile(parent: String, name: String): Result<FileItem>
    // [overwrite] replaces a file that has the new name; never a folder.
    suspend fun rename(path: String, newName: String, overwrite: Boolean = false): Result<FileItem>
    suspend fun sha256(path: String, onProgress: (Long, Long) -> Unit = { _, _ -> }): Result<String>
    fun space(path: String): Space?

    // Why name can't be used in parent, or null if it can.
    fun nameProblem(parent: String, name: String, taken: Set<String>? = null): NameProblem?
}

enum class NameProblem {
    EMPTY,
    DOT,
    SLASH,
    TOO_LONG,
    RESERVED_CHARACTERS,
    EXISTS,
}

class LocalFileRepository(
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val quickNodes: Int = MAX_ROW_MEASURE_NODES,
) : FileRepository {
    private val folderSizeCache = ConcurrentHashMap<String, Long>()

    override fun cachedFolderSize(path: String): Long? = folderSizeCache[path]

    override fun invalidateFolderSizes(parentPath: String?) {
        if (parentPath == null) {
            folderSizeCache.clear()
            return
        }
        val norm = normalizeDir(parentPath)
        val prefix = if (norm == "/") "/" else "$norm/"
        // The folders above hold this one, so their sizes are stale too.
        folderSizeCache.keys.removeIf { it == norm || it.startsWith(prefix) || norm.startsWith("$it/") }
    }

    override suspend fun measureFolderSize(path: String, force: Boolean, quick: Boolean): Long? = withContext(io) {
        if (!force) {
            folderSizeCache[path]?.let { return@withContext it }
        }
        val dir = File(path)
        if (!dir.isDirectory || !dir.canRead() || isOtherAppsData(dir)) return@withContext null
        // What the kernel shows there takes no space, and counting it never ends.
        if (KERNEL.matches(path)) return@withContext null
        val start = runCatching { dir.toPath() }.getOrNull() ?: return@withContext null
        if (runCatching { Files.isSymbolicLink(start) }.getOrDefault(false)) return@withContext null
        val ctx = currentCoroutineContext()
        val deadline = System.nanoTime() + MAX_ROW_MEASURE_NS
        var bytes = 0L
        var nodes = 0
        var tooBig = false
        fun stopHere(): Boolean {
            if (quick && (nodes >= quickNodes || System.nanoTime() >= deadline)) tooBig = true
            return tooBig || !ctx.isActive
        }
        runCatching {
            Files.walkFileTree(
                start,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(current: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (stopHere()) return FileVisitResult.TERMINATE
                        if (current != start && (attrs.isSymbolicLink || isOtherAppsData(current.toFile()))) {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        nodes++
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (stopHere()) return FileVisitResult.TERMINATE
                        nodes++
                        if (!attrs.isSymbolicLink) bytes += attrs.size()
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
                },
            )
        }
        // A count cut short is not the folder's size.
        ctx.ensureActive()
        if (tooBig) return@withContext null
        folderSizeCache[path] = bytes
        bytes
    }

    override suspend fun list(path: String, showHidden: Boolean): Result<List<FileItem>> = withContext(io) {
        val dir = File(path)
        val direct = dir.list()
        // A folder the app itself can't read is listed through Shizuku instead.
        if (RootAccess.reads(path) && (direct == null || isOtherAppsData(dir))) {
            val listed = RootAccess.list(path, showHidden)
            if (listed.isSuccess || fallbackEntries(dir) == null) return@withContext listed
        }
        runCatching {
            if (!dir.exists()) throw IOException(Words.get(R.string.files_err_folder_gone))
            if (!dir.isDirectory) throw IOException(Words.get(R.string.files_err_not_folder))
            val names = direct ?: fallbackEntries(dir)
                ?: throw SecurityException(Words.get(R.string.files_err_no_read))
            val synthesized = direct == null
            names.asSequence()
                .filter { showHidden || !it.startsWith(".") }
                // HatchZip's own progress files are shown only to those who show hidden files.
                .filter { showHidden || !Archives.isSideFile(it) }
                .map { name ->
                    val child = File(dir, name)
                    val item = FileItem.from(child)
                    if (synthesized && item.isDirectory && !item.canRead && hasFallbackEntries(child)) {
                        item.copy(canRead = true)
                    } else {
                        item
                    }
                }
                .toList()
        }
    }

    override fun watch(path: String): Flow<Unit> = callbackFlow {
        val mask = FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or
            FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or FileObserver.ATTRIB or
            FileObserver.DELETE_SELF or FileObserver.MOVE_SELF
        val observer = object : FileObserver(File(path), mask) {
            override fun onEvent(event: Int, p: String?) {
                trySend(Unit)
            }
        }
        runCatching { observer.startWatching() }
        awaitClose { runCatching { observer.stopWatching() } }
    }.conflate().debounce(350)

    override suspend fun stat(path: String): FileItem? = withContext(io) {
        val f = File(path)
        when {
            f.exists() || runCatching { Files.isSymbolicLink(f.toPath()) }.getOrDefault(false) -> FileItem.from(f)
            // Inside a folder the app can't search, a file only Shizuku can see looks missing.
            RootAccess.reads(path) -> RootAccess.stat(path)
            else -> null
        }
    }

    override fun search(root: String, query: String, showHidden: Boolean, limit: Int): Flow<FileItem> = flow {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return@flow
        var found = 0
        // Breadth first, so near matches come before deep ones.
        val queue = ArrayDeque<File>()
        queue.add(File(root))
        while (queue.isNotEmpty() && found < limit) {
            currentCoroutineContext().ensureActive()
            val dir = queue.removeFirst()
            for ((child, known) in childrenToSearch(dir)) {
                val name = child.name
                if (!showHidden && (name.startsWith(".") || Archives.isSideFile(name))) continue
                if (name.lowercase().contains(needle)) {
                    emit(known ?: FileItem.from(child, countChildren = false))
                    found++
                    if (found >= limit) break
                }
                val folder = known?.let { it.isDirectory && !it.isSymlink } ?: (child.isDirectory && !LocalOperationsRepository.isLink(child))
                if (folder && !isOtherAppsData(child) && searchesInto(child.path, from = root)) {
                    queue.add(child)
                }
            }
        }
    }.flowOn(io)

    // What the folder list would show, also where the app itself can't look.
    private suspend fun childrenToSearch(dir: File): List<Pair<File, FileItem?>> {
        dir.listFiles()?.let { direct -> return direct.map { it to null } }
        if (RootAccess.reads(dir.path)) {
            RootAccess.list(dir.path, showHidden = true).getOrNull()?.let { listed -> return listed.map { File(it.path) to it } }
        }
        return fallbackEntries(dir).orEmpty().map { File(dir, it) to null }
    }

    override fun folderStats(path: String): Flow<FolderStats> =
        if (RootAccess.reads(path) && !RootAccess.appCanRead(path)) RootAccess.folderStats(path) else localFolderStats(path)

    private fun localFolderStats(path: String): Flow<FolderStats> = channelFlow {
        var stats = FolderStats()
        var lastEmit = 0L
        val start = File(path).toPath()
        val ctx = currentCoroutineContext()
        Files.walkFileTree(
            start,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!ctx.isActive) return FileVisitResult.TERMINATE
                    if (dir != start) stats = stats.copy(folders = stats.folders + 1)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!ctx.isActive) return FileVisitResult.TERMINATE
                    stats = stats.copy(files = stats.files + 1, bytes = stats.bytes + attrs.size())
                    val now = System.nanoTime()
                    if (now - lastEmit > 150_000_000L) {
                        lastEmit = now
                        trySend(stats)
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    stats = stats.copy(unreadable = stats.unreadable + 1)
                    return FileVisitResult.CONTINUE
                }
            },
        )
        ctx.ensureActive()
        folderSizeCache[path] = stats.bytes
        send(stats.copy(done = true))
    }.conflate().flowOn(io)

    override suspend fun createFolder(parent: String, name: String): Result<FileItem> = withContext(io) {
        runCatching {
            nameProblem(parent, name)?.let { throw IllegalArgumentException(describe(it)) }
            if (RootAccess.reaches(parent) && !RootAccess.appCanWriteIn(parent)) return@withContext RootAccess.create(parent, name.trim(), folder = true)
            val dir = File(parent, name.trim())
            if (!dir.mkdir()) throw IOException(Words.get(R.string.files_err_folder_not_made_here))
            invalidateFolderSizes(parent)
            FileItem.from(dir)
        }
    }

    override suspend fun createFile(parent: String, name: String): Result<FileItem> = withContext(io) {
        runCatching {
            nameProblem(parent, name)?.let { throw IllegalArgumentException(describe(it)) }
            if (RootAccess.reaches(parent) && !RootAccess.appCanWriteIn(parent)) return@withContext RootAccess.create(parent, name.trim(), folder = false)
            val file = File(parent, name.trim())
            if (!file.createNewFile()) throw IOException(Words.get(R.string.files_err_file_not_made_here))
            invalidateFolderSizes(parent)
            FileItem.from(file)
        }
    }

    override suspend fun rename(path: String, newName: String, overwrite: Boolean): Result<FileItem> = withContext(io) {
        val shizukuParent = File(path).parent
        if (shizukuParent != null && RootAccess.reaches(shizukuParent) && !RootAccess.appCanWriteIn(shizukuParent)) {
            val trimmed = newName.trim()
            if (trimmed == File(path).name) return@withContext RootAccess.stat(path)?.let { Result.success(it) } ?: Result.failure(IOException(Words.get(R.string.files_gone_named, File(path).name)))
            val caseOnly = trimmed.equals(File(path).name, ignoreCase = true)
            nameProblem(shizukuParent, trimmed)?.takeUnless { (overwrite || caseOnly) && it == NameProblem.EXISTS }?.let { return@withContext Result.failure(IllegalArgumentException(describe(it))) }
            return@withContext RootAccess.rename(path, trimmed, overwrite)
        }
        runCatching {
            val from = File(path)
            val parent = from.parentFile ?: throw IOException(Words.get(R.string.files_err_cant_rename))
            val trimmed = newName.trim()
            if (trimmed == from.name) return@runCatching FileItem.from(from)
            // A case-only rename finds itself on case-insensitive volumes.
            val other = File(parent, trimmed)
            val caseOnly = trimmed.equals(from.name, ignoreCase = true) &&
                (!other.exists() || runCatching { Files.isSameFile(other.toPath(), from.toPath()) }.getOrDefault(false))
            val replaces = overwrite && !caseOnly && from.isFile && other.isFile
            if (!caseOnly) {
                nameProblem(parent.path, trimmed)
                    ?.takeUnless { replaces && it == NameProblem.EXISTS }
                    ?.let { throw IllegalArgumentException(describe(it)) }
            }
            if (replaces && HalfExtracted.isArchive(other)) {
                throw IOException(Words.get(R.string.files_err_half_replace, other.name))
            }
            if (from.isDirectory && HalfExtracted.within(from)) {
                throw IOException(Words.get(R.string.files_err_holds_half_rename, from.name))
            }
            // Renaming a half-extracted archive would lose its progress.
            if (!from.isDirectory && HalfExtracted.isArchive(from)) {
                throw IOException(Words.get(R.string.files_err_half_rename, from.name))
            }
            val to = File(parent, trimmed)
            val ok = if (caseOnly) {
                val tmp = File(parent, ".hatch-rename-${System.nanoTime()}")
                from.renameTo(tmp) && (tmp.renameTo(to) || run { tmp.renameTo(from); false })
            } else {
                from.renameTo(to)
            }
            if (!ok) throw IOException(Words.get(R.string.files_err_rename_failed))
            invalidateFolderSizes(parent.path)
            FileItem.from(to)
        }
    }

    override suspend fun sha256(path: String, onProgress: (Long, Long) -> Unit): Result<String> = withContext(io) {
        if (RootAccess.reads(path) && !File(path).canRead()) {
            val total = RootAccess.stat(path)?.size ?: 0
            return@withContext RootAccess.sha256(path, total, onProgress)
        }
        runCatching {
            val file = File(path)
            val total = file.length()
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(1 shl 20)
            var done = 0L
            FileInputStream(file).use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    done += n
                    onProgress(done, total)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
    }

    override fun space(path: String): Space? = runCatching {
        var dir = File(path)
        while (!dir.exists()) dir = dir.parentFile ?: return null
        val s = StatFs(dir.path)
        Space(free = s.availableBytes, total = s.totalBytes)
    }.getOrNull()

    override fun nameProblem(parent: String, name: String, taken: Set<String>?): NameProblem? {
        val n = name.trim()
        return when {
            n.isEmpty() -> NameProblem.EMPTY
            n == "." || n == ".." -> NameProblem.DOT
            n.contains('/') || n.contains('\u0000') -> NameProblem.SLASH
            n.toByteArray().size > 255 -> NameProblem.TOO_LONG
            // Shared storage and SD cards are FAT-like underneath and refuse these.
            n.any { it in "\\:*?\"<>|" } -> NameProblem.RESERVED_CHARACTERS
            if (taken != null) n.lowercase() in taken else File(parent, n).exists() -> NameProblem.EXISTS
            else -> null
        }
    }

    companion object {
        private const val MAX_ROW_MEASURE_NODES = 15_000
        private const val MAX_ROW_MEASURE_NS = 500_000_000L

        fun describe(p: NameProblem): String = when (p) {
            NameProblem.EMPTY -> Words.get(R.string.files_name_empty)
            NameProblem.DOT -> Words.get(R.string.files_name_dot)
            NameProblem.SLASH -> Words.get(R.string.files_name_slash)
            NameProblem.TOO_LONG -> Words.get(R.string.files_name_too_long)
            NameProblem.RESERVED_CHARACTERS -> Words.get(R.string.files_name_reserved)
            NameProblem.EXISTS -> Words.get(R.string.files_name_exists)
        }

        // Another app's private folders, which no app may read on Android 11 and later.
        fun isOtherAppsData(file: File): Boolean {
            val p = file.path
            return p.matches(Regex(".*/Android/(data|obb)(/.*)?$"))
        }

        // Fakes child names for SELinux-locked folders like / and /storage.
        internal fun fallbackEntries(dir: File): Array<String>? {
            val norm = normalizeDir(dir.path)
            if (norm !in KNOWN_SYSTEM_CHILDREN && norm != "/apex" && norm != "/mnt") return null
            val candidates = linkedSetOf<String>()
            KNOWN_SYSTEM_CHILDREN[norm]?.let { candidates.addAll(it) }
            runCatching {
                File("/proc/mounts").bufferedReader().useLines { lines ->
                    candidates.addAll(fallbackChildNamesFromMounts(norm, lines))
                }
            }
            val present = candidates.filter { name ->
                val child = File(dir, name)
                child.exists() || runCatching { Files.isSymbolicLink(child.toPath()) }.getOrDefault(false)
            }.sorted()
            return if (present.isEmpty()) null else present.toTypedArray()
        }

        private fun hasFallbackEntries(dir: File): Boolean = fallbackEntries(dir) != null

        // Child folder names under parentPath from /proc/mounts.
        internal fun fallbackChildNamesFromMounts(parentPath: String, mountLines: Sequence<String>): Set<String> {
            val norm = normalizeDir(parentPath)
            val prefix = if (norm == "/") "/" else "$norm/"
            val found = linkedSetOf<String>()
            for (line in mountLines) {
                val firstSpace = line.indexOf(' ')
                if (firstSpace < 0) continue
                val secondSpace = line.indexOf(' ', firstSpace + 1)
                if (secondSpace <= firstSpace + 1) continue
                val mount = line.substring(firstSpace + 1, secondSpace)
                if (!mount.startsWith(prefix) || mount.length <= prefix.length) continue
                val rest = mount.substring(prefix.length)
                val slash = rest.indexOf('/')
                val child = if (slash < 0) rest else rest.substring(0, slash)
                if (child.isNotEmpty() && child != "." && child != "..") found.add(child)
            }
            return found
        }

        private fun normalizeDir(path: String): String {
            val trimmed = path.trimEnd('/')
            return trimmed.ifEmpty { "/" }
        }

        private val KERNEL = Regex("/(proc|sys|dev|d)(/.*)?")

        // Other names for shared storage, which would list every file twice.
        private val STORAGE_AGAIN = Regex("/(mnt|data/media)(/.*)?")

        // Whether a search started in [from] looks inside [path].
        internal fun searchesInto(path: String, from: String): Boolean =
            listOf(KERNEL, STORAGE_AGAIN).none { it.matches(path) && !it.matches(from) }

        private val KNOWN_SYSTEM_CHILDREN = mapOf(
            "/" to listOf(
                "apex", "bin", "cache", "config", "d", "data", "dev", "etc", "mnt", "odm", "oem",
                "proc", "product", "sbin", "sdcard", "storage", "sys", "system", "system_dlkm",
                "system_ext", "vendor", "vendor_dlkm",
            ),
            "/storage" to listOf("emulated", "self"),
            "/storage/emulated" to listOf("0"),
            "/data" to listOf("local", "media"),
            "/data/local" to listOf("tmp"),
        )
    }
}
