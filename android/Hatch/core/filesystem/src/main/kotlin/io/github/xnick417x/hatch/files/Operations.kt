package io.github.xnick417x.hatch.files

import io.github.xnick417x.hatch.engine.Archives
import io.github.xnick417x.hatch.engine.EngineBackend
import io.github.xnick417x.hatch.engine.ZipChanges
import io.github.xnick417x.hatch.engine.EngineException
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.extractWhole
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Supported output formats for native compression.
enum class ArchiveFormat(
    val id: String,
    val extension: String,
    val label: String,
    val supportsPassword: Boolean,
    val supportsLevel: Boolean,
    val singleFileOnly: Boolean,
) {
    ZIP("zip", ".zip", "ZIP", true, true, false),
    SEVEN_Z("7z", ".7z", "7Z", true, true, false),
    RAR("rar", ".rar", "RAR", true, true, false),
    TAR("tar", ".tar", "TAR", false, false, false),
    TAR_GZ("tar.gz", ".tar.gz", "TAR.GZ", false, true, false),
    TAR_BZ2("tar.bz2", ".tar.bz2", "TAR.BZ2", false, true, false),
    TAR_XZ("tar.xz", ".tar.xz", "TAR.XZ", false, true, false),
    TAR_ZST("tar.zst", ".tar.zst", "TAR.ZST", false, true, false),
    TAR_LZ4("tar.lz4", ".tar.lz4", "TAR.LZ4", false, true, false),
    GZ("gz", ".gz", "GZ", false, true, true),
    BZ2("bz2", ".bz2", "BZ2", false, true, true),
    XZ("xz", ".xz", "XZ", false, true, true),
    ZST("zst", ".zst", "ZST", false, true, true),
    LZ4("lz4", ".lz4", "LZ4", false, true, true),
    ;

    companion object {
        fun availableFor(singleRegularFile: Boolean): List<ArchiveFormat> =
            entries.filter { !it.singleFileOnly || singleRegularFile }
    }
}

// Encryption methods supported for password-protected ZIP, 7Z and RAR archives.
enum class ArchiveEncryption(val id: String) {
    AES_256("aes256"),
    AES_128("aes128"),
    ZIP_CRYPTO("zipcrypto"),
    AES_256_DATA_ONLY("aes256_no_headers"),
    ;

    companion object {
        fun forFormat(format: ArchiveFormat): List<ArchiveEncryption> = when (format) {
            ArchiveFormat.ZIP -> listOf(AES_256, AES_128, ZIP_CRYPTO)
            ArchiveFormat.SEVEN_Z, ArchiveFormat.RAR -> listOf(AES_256, AES_256_DATA_ONLY)
            else -> emptyList()
        }
    }
}

// Compression level presets mapped to encoder levels 0-9.
enum class CompressionLevel(val level: Int) {
    STORE(0),
    FASTEST(1),
    FAST(3),
    NORMAL(6),
    MAXIMUM(8),
    ULTRA(9),
}

@Serializable
private data class NativeCompressRequest(
    val sources: List<String>,
    val output: String,
    val format: String,
    val level: Int,
    val password: String? = null,
    val encryption: String? = null,
    val overwrite: Boolean = false,
    val split: Long? = null,
    val removeSources: Boolean = false,
    val deleteSource: Boolean = false,
    val solid: Boolean = false,
    val resume: String? = null,
)

// What to do with a ZIP whose pack stopped: pack the rest, end it as it is, or undo it.
enum class PackResume { CONTINUE, FINISH, RESTORE }

// A compress split into parts starts at name.001.
fun FileOperation.Compress.resultPath(): String =
    if (splitBytes != null && !File(zipPath).exists() && File("$zipPath.001").exists()) "$zipPath.001" else zipPath

sealed interface FileOperation {
    data class Copy(val sources: List<String>, val destination: String) : FileOperation
    data class Move(val sources: List<String>, val destination: String) : FileOperation

    // Gone for good.
    data class Delete(val paths: List<String>) : FileOperation

    // Into the volume's trash folder, from where it can be restored.
    data class Trash(val paths: List<String>) : FileOperation
    data class Restore(val items: List<TrashItem>) : FileOperation
    data class EmptyTrash(val items: List<TrashItem>, val expired: Boolean = false) : FileOperation

    data class Compress(
        val sources: List<String>,
        val zipPath: String,
        val level: Int = Deflater.DEFAULT_COMPRESSION,
        val format: ArchiveFormat = ArchiveFormat.ZIP,
        val password: String? = null,
        val encryption: ArchiveEncryption = ArchiveEncryption.AES_256,
        val deleteSource: Boolean = false,
        val overwrite: Boolean = false,
        // Part size for name.001, name.002...; null for one file.
        val splitBytes: Long? = null,
        // One folder to a plain ZIP: each file goes once it is checked in the archive.
        val removeSources: Boolean = false,
        // RAR only: all files in one compressed stream.
        val solid: Boolean = false,
        // Set for a stopped pack into zipPath; its journal knows the files.
        val resume: PackResume? = null,
    ) : FileOperation

    // Streams and .tar.lz4; `layer`: inner file, `salvage`: damaged ZIP, `picks`: only those.
    data class ExtractExtra(
        val archivePath: String,
        val outputDir: String,
        val layer: Boolean = false,
        val salvage: Boolean = false,
        val picks: ArchivePicks? = null,
        // For storage without paths: gets the picks from outputDir, a cache folder.
        val sendTo: (suspend (List<String>) -> Result<*>)? = null,
        // Everything in it, for folders only Shizuku can change; needs [password] if locked.
        val whole: Boolean = false,
        val password: String? = null,
        val names: String? = null,
    ) : FileOperation

    // Entries of a ZIP removed, renamed or added; a checked copy replaces it.
    data class EditZip(val archivePath: String, val password: String?, val changes: ZipChanges) : FileOperation
}

enum class ConflictChoice { REPLACE, SKIP, KEEP_BOTH }

data class Conflict(
    val source: String,
    val target: String,
    val sourceIsDirectory: Boolean,
    val targetIsDirectory: Boolean,
    val sourceSize: Long,
    val targetSize: Long,
    val sourceModified: Long,
    val targetModified: Long,
    // Replace merges folders; a restore replaces whatever is there.
    val merges: Boolean = false,
)

enum class OperationStatus { QUEUED, RUNNING, WAITING, DONE, FAILED, CANCELLED }

data class OperationState(
    val id: Long,
    val operation: FileOperation,
    val status: OperationStatus = OperationStatus.QUEUED,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val itemsDone: Int = 0,
    val itemsTotal: Int = 0,
    val currentName: String? = null,
    // Waiting on the person: what is in the way.
    val conflict: Conflict? = null,
    // Files that failed while the rest went on, with why.
    val errors: List<String> = emptyList(),
    val skipped: Int = 0,
    val message: String? = null,
    val speed: Long = 0,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
) {
    val fraction: Float?
        get() = when {
            bytesTotal > 0 -> (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
            itemsTotal > 0 -> (itemsDone.toFloat() / itemsTotal).coerceIn(0f, 1f)
            else -> null
        }

    val isActive get() = status == OperationStatus.QUEUED || status == OperationStatus.RUNNING || status == OperationStatus.WAITING

    // Where the result is, for "Show" after it finishes.
    val destination: String?
        get() = when (val o = operation) {
            is FileOperation.Copy -> o.destination
            is FileOperation.Move -> o.destination
            is FileOperation.Compress -> if (o.resume == PackResume.RESTORE) File(o.zipPath).parent else o.zipPath
            is FileOperation.ExtractExtra -> o.outputDir.takeIf { o.sendTo == null }
            else -> null
        }
}

interface OperationsRepository {
    val operations: StateFlow<List<OperationState>>
    val finished: SharedFlow<OperationState>
    fun enqueue(operation: FileOperation): Long
    fun cancel(id: Long)
    fun resolve(id: Long, choice: ConflictChoice, applyToAll: Boolean)

    // Answers only the current question, so a second tap can't skip.
    fun resolveIf(id: Long, conflict: Conflict, choice: ConflictChoice, applyToAll: Boolean) =
        resolve(id, choice, applyToAll)
    fun dismiss(id: Long)

    // Whether a queued or running operation uses path or a parent.
    fun touches(path: String): Boolean = false

    // Every path an operation that is queued or running reads or writes.
    fun activePaths(): List<String> = emptyList()
    fun clearFinished()

    // Paths that may not be touched now, such as a busy archive.
    var busy: (String) -> Boolean
}

private class Cancelled : Exception()

class LocalOperationsRepository(
    private val trash: TrashRepository,
    private val onActive: (Boolean) -> Unit = {},
    private val freeSpace: (File) -> Long = { runCatching { android.os.StatFs(it.path).availableBytes }.getOrDefault(Long.MAX_VALUE) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val backend: EngineBackend? = null,
    private val maxConcurrent: Int = MAX_CONCURRENT_OPS,
    // The engine's error in the person's language, when it has one.
    private val explain: (EngineException) -> String? = { null },
    private val makeLink: (Path, Path) -> Unit = { link, to -> Files.createSymbolicLink(link, to) },
) : OperationsRepository {
    private val ids = AtomicLong(1)
    private val _ops = MutableStateFlow<List<OperationState>>(emptyList())
    override val operations: StateFlow<List<OperationState>> = _ops.asStateFlow()
    private val _finished = MutableSharedFlow<OperationState>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val finished: SharedFlow<OperationState> = _finished.asSharedFlow()
    override var busy: (String) -> Boolean = { false }

    // Runs separate operations in parallel; overlapping ones wait.
    private val schedulerLock = Any()
    private val runningPaths = mutableMapOf<Long, List<String>>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val activeTempFiles = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val activeNativeOps = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private val activeReads = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private val jobs = mutableMapOf<Long, Job>()
    private val cancelledIds = mutableSetOf<Long>()
    private val answers = java.util.concurrent.ConcurrentHashMap<Long, CompletableDeferred<Pair<ConflictChoice, Boolean>>>()

    init {
        scope.launch { dispatch() }
    }

    private fun update(id: Long, f: (OperationState) -> OperationState) =
        _ops.update { list -> list.map { if (it.id == id) f(it) else it } }

    private fun state(id: Long) = _ops.value.firstOrNull { it.id == id }

    override fun enqueue(operation: FileOperation): Long {
        val id = synchronized(schedulerLock) {
            val nextId = ids.getAndIncrement()
            _ops.update { it + OperationState(id = nextId, operation = operation) }
            nextId
        }
        onActive(true)
        wake.trySend(Unit)
        return id
    }

    override fun cancel(id: Long) {
        var cancelledQueued = false
        val jobToCancel = synchronized(schedulerLock) {
            val s = state(id) ?: return
            if (!s.isActive) return
            if (s.status == OperationStatus.QUEUED) {
                update(id) { it.copy(status = OperationStatus.CANCELLED, finishedAt = now()) }
                cancelledQueued = true
                null
            } else {
                cancelledIds += id
                jobs[id]
            }
        }
        activeNativeOps[id]?.let { backend?.compressStop(it) }
        activeReads[id]?.let { backend?.readsStop(it) }
        answers.remove(id)?.cancel()
        if (cancelledQueued) {
            wake.trySend(Unit)
            if (_ops.value.none { it.isActive }) onActive(false)
            return
        }
        jobToCancel?.cancel()
    }

    private suspend fun dispatch() {
        while (scope.isActive) {
            val toLaunch = synchronized(schedulerLock) {
                buildList {
                    while (runningPaths.size < maxConcurrent) {
                        val next = _ops.value.firstOrNull { candidate ->
                            if (candidate.status != OperationStatus.QUEUED) return@firstOrNull false
                            val paths = lockPaths(candidate.operation)
                            runningPaths.values.none { active -> pathsOverlap(paths, active) }
                        } ?: break
                        runningPaths[next.id] = lockPaths(next.operation)
                        update(next.id) { it.copy(status = OperationStatus.RUNNING, startedAt = now()) }
                        add(next.id to next.operation)
                    }
                }
            }
            for ((id, op) in toLaunch) {
                // A cancel before the job starts still runs the clean-up.
                val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
                    try {
                        run(id, op)
                    } finally {
                        update(id) { if (it.status == OperationStatus.RUNNING) it.copy(status = OperationStatus.CANCELLED, finishedAt = now()) else it }
                        synchronized(schedulerLock) {
                            runningPaths.remove(id)
                            jobs.remove(id)
                            cancelledIds.remove(id)
                        }
                        wake.trySend(Unit)
                        if (_ops.value.none { it.isActive }) onActive(false)
                    }
                }
                val cancelNow = synchronized(schedulerLock) {
                    if (cancelledIds.remove(id)) {
                        true
                    } else {
                        if (id in runningPaths) jobs[id] = job
                        false
                    }
                }
                if (cancelNow) job.cancel()
            }
            wake.receive()
        }
    }

    override fun resolve(id: Long, choice: ConflictChoice, applyToAll: Boolean) {
        answers.remove(id)?.complete(choice to applyToAll)
    }

    override fun resolveIf(id: Long, conflict: Conflict, choice: ConflictChoice, applyToAll: Boolean) {
        if (state(id)?.conflict == conflict) resolve(id, choice, applyToAll)
    }

    override fun activePaths(): List<String> = _ops.value.filter { it.isActive }.flatMap { pathsOf(it.operation) }

    override fun touches(path: String): Boolean = _ops.value.any { s ->
        s.isActive && pathsOf(s.operation).any { within(path, it) || within(it, path) }
    }

    private fun pathsOf(op: FileOperation): List<String> = when (op) {
        is FileOperation.Copy -> op.sources + created(op.sources, op.destination)
        is FileOperation.Move -> op.sources + created(op.sources, op.destination)
        is FileOperation.Delete -> op.paths
        is FileOperation.Trash -> op.paths
        is FileOperation.Restore -> op.items.map { it.originalPath }
        is FileOperation.EmptyTrash -> emptyList()
        is FileOperation.Compress -> op.sources + op.zipPath
        is FileOperation.EditZip -> op.changes.add + op.archivePath
        is FileOperation.ExtractExtra -> {
            val parent = File(op.archivePath).parent
            val picks = op.picks
            if (picks != null) {
                listOf(op.archivePath) + picks.items.map { File(op.outputDir, safeEntryName(it.name)).path }
            } else if (parent != null && samePath(op.outputDir, parent)) {
                listOf(op.archivePath)
            } else {
                listOf(op.archivePath, op.outputDir)
            }
        }
    }

    // Only the names a copy makes, so other work in that folder goes on.
    private fun created(sources: List<String>, destination: String): List<String> =
        sources.map { File(destination, File(it).name).path }

    private fun lockPaths(op: FileOperation): List<String> = when (op) {
        is FileOperation.Restore -> op.items.map { it.originalPath } + op.items.map { it.storedPath }
        is FileOperation.EmptyTrash -> op.items.map { it.storedPath }
        else -> pathsOf(op)
    }

    private fun pathsOverlap(a: List<String>, b: List<String>): Boolean =
        a.any { pa -> b.any { pb -> within(pa, pb) || within(pb, pa) } }

    override fun dismiss(id: Long) {
        _ops.update { list -> list.filterNot { it.id == id && !it.isActive } }
    }

    override fun clearFinished() {
        _ops.update { list -> list.filter { it.isActive } }
    }

    private suspend fun run(id: Long, op: FileOperation) {
        if (state(id)?.status == OperationStatus.CANCELLED) return
        update(id) { it.copy(status = OperationStatus.RUNNING, startedAt = now()) }
        val ctx = RunContext(id)
        try {
            refuseBusy(op)
            when (op) {
                // Folders only Shizuku can read or change go through it.
                is FileOperation.Copy -> if (RootAccess.neededToCopy(op.sources, op.destination)) {
                    shizukuTransfer(ctx, op.sources, op.destination, move = false)
                } else {
                    transfer(ctx, op.sources, op.destination, move = false)
                }
                is FileOperation.Move -> if (RootAccess.neededToMove(op.sources, op.destination)) {
                    shizukuTransfer(ctx, op.sources, op.destination, move = true)
                } else {
                    transfer(ctx, op.sources, op.destination, move = true)
                }
                is FileOperation.Delete -> if (RootAccess.neededToRemove(op.paths)) shizukuDelete(ctx, op.paths) else delete(ctx, op.paths)
                is FileOperation.Trash -> moveToTrash(ctx, op.paths)
                is FileOperation.Restore -> restoreFromTrash(ctx, op.items)
                is FileOperation.EmptyTrash -> emptyTrash(ctx, op.items)
                is FileOperation.Compress -> if (RootAccess.neededToCompress(op.sources, op.zipPath)) shizukuCompress(ctx, op) else compress(ctx, op)
                is FileOperation.EditZip -> editZip(ctx, op)
                is FileOperation.ExtractExtra -> if (op.whole || op.sendTo == null && RootAccess.neededToExtract(op.archivePath, op.outputDir)) {
                    shizukuExtract(ctx, op)
                } else {
                    extractExtra(ctx, op)
                }
            }
            update(id) {
                it.copy(
                    status = if (it.errors.isEmpty()) OperationStatus.DONE else OperationStatus.FAILED,
                    message = if (it.errors.isEmpty()) null else Words.get(R.string.files_err_some_failed, it.errors.size),
                    finishedAt = now(),
                    currentName = null,
                    conflict = null,
                )
            }
        } catch (e: CancellationException) {
            update(id) { it.copy(status = OperationStatus.CANCELLED, finishedAt = now(), conflict = null, currentName = null) }
        } catch (e: Cancelled) {
            update(id) { it.copy(status = OperationStatus.CANCELLED, finishedAt = now(), conflict = null, currentName = null) }
        } catch (e: Exception) {
            update(id) { it.copy(status = OperationStatus.FAILED, message = e.message ?: e.toString(), finishedAt = now(), conflict = null, currentName = null) }
        }
        state(id)?.let { _finished.tryEmit(it) }
    }

    private fun refuseBusy(op: FileOperation) {
        // Sources may be shrinking, and restores may write into outputs.
        val touched = pathsOf(op)
        touched.firstOrNull { busy(it) }?.let {
            throw IOException(Words.get(R.string.files_err_in_use, File(it).name))
        }
    }

    // Per-run state: the "apply to all" answer and progress counters.
    private inner class RunContext(val id: Long) {
        var always: ConflictChoice? = null
        var bytes = 0L
        var items = 0
        var lastTick = 0L
        var lastBytes = 0L

        suspend fun checkCancelled() {
            currentCoroutineContext().ensureActive()
        }

        fun progress(add: Long, name: String? = null) {
            bytes += add
            val t = System.nanoTime()
            if (t - lastTick > 200_000_000L) {
                val speed = if (lastTick == 0L) 0 else ((bytes - lastBytes) * 1_000_000_000L) / (t - lastTick)
                lastTick = t
                lastBytes = bytes
                val b = bytes
                update(id) { s ->
                    s.copy(
                        bytesDone = b,
                        currentName = name ?: s.currentName,
                        speed = if (s.speed == 0L) speed else (s.speed * 7 + speed * 3) / 10,
                    )
                }
            }
        }

        fun itemDone(name: String) {
            items++
            val n = items
            val b = bytes
            update(id) { it.copy(itemsDone = n, bytesDone = b, currentName = name) }
        }

        fun error(what: String) = update(id) { it.copy(errors = it.errors + what) }
        fun skipped() = update(id) { it.copy(skipped = it.skipped + 1) }

        suspend fun ask(conflict: Conflict): ConflictChoice {
            always?.let { return it }
            val answer = CompletableDeferred<Pair<ConflictChoice, Boolean>>()
            answers[id] = answer
            update(id) { it.copy(status = OperationStatus.WAITING, conflict = conflict) }
            val (choice, all) = answer.await()
            update(id) { it.copy(status = OperationStatus.RUNNING, conflict = null) }
            if (all) always = choice
            return choice
        }
    }

    // Copy and move.

    private data class Plan(val bytes: Long, val items: Int)

    private fun measure(paths: List<File>): Plan {
        var bytes = 0L
        var items = 0
        for (p in paths) {
            p.walkTopDown().onEnter { !isLink(it) || it == p }.forEach {
                items++
                if (it.isFile && !isLink(it)) bytes += it.length()
            }
        }
        return Plan(bytes, items)
    }

    private suspend fun transfer(ctx: RunContext, sources: List<String>, destination: String, move: Boolean) {
        val dest = File(destination)
        if (!dest.isDirectory) throw IOException(Words.get(R.string.files_err_dest_gone))
        val files = sources.map(::File).filter { it.exists() || isLink(it) }
        if (files.isEmpty()) throw IOException(Words.get(R.string.files_err_paste_gone))
        // A half-extracted archive only works beside its progress files.
        for (f in files) {
            if (HalfExtracted.isArchive(f)) {
                throw IOException(Words.get(R.string.files_err_half_copy, f.name))
            }
            if (move && f.isDirectory && !isLink(f) && HalfExtracted.within(f)) {
                throw IOException(Words.get(R.string.files_err_holds_half_move, f.name))
            }
        }
        clearStaleCopies(dest)
        for (f in files) {
            // Compared by path components, so "/a/bc" is not inside "/a/b".
            val inside = dest.canonicalFile.toPath().startsWith(f.canonicalFile.toPath())
            if (f.isDirectory && !isLink(f) && inside) {
                throw IOException(Words.get(R.string.files_err_inside_itself, f.name))
            }
        }
        val plan = measure(files)
        update(ctx.id) { it.copy(bytesTotal = plan.bytes, itemsTotal = plan.items) }

        // Moving within one volume is a rename and needs no space; anything else does.
        val renameable = move && files.all { sameVolume(it, dest) }
        if (!renameable) {
            val free = freeSpace(dest)
            if (plan.bytes > free) {
                throw IOException(
                    Words.get(R.string.files_err_no_space, human(plan.bytes), human(free)),
                )
            }
        }
        for (f in files) {
            ctx.checkCancelled()
            val target = File(dest, f.name)
            if (move && sameFile(target, f)) {
                // Cut and pasted back where it was.
                ctx.itemDone(f.name)
                continue
            }
            copyOrMove(ctx, f, target, move, renameable)
        }
    }

    private suspend fun copyOrMove(ctx: RunContext, source: File, wanted: File, move: Boolean, renameable: Boolean) {
        ctx.checkCancelled()
        var target = wanted
        val exists = target.exists() || isLink(target)
        // Same file by another route: replacing would delete it.
        if (exists && sameFile(source, target)) {
            if (!move) target = uniqueName(target) else {
                ctx.itemDone(source.name)
                return
            }
        }
        if (exists && target == wanted) {
            val bothFolders = source.isDirectory && !isLink(source) && target.isDirectory && !isLink(target)
            val choice = ctx.ask(
                Conflict(
                    source = source.path,
                    target = target.path,
                    sourceIsDirectory = source.isDirectory,
                    targetIsDirectory = target.isDirectory,
                    sourceSize = source.length(),
                    targetSize = target.length(),
                    sourceModified = source.lastModified(),
                    targetModified = target.lastModified(),
                    merges = bothFolders,
                ),
            )
            when (choice) {
                ConflictChoice.SKIP -> {
                    ctx.skipped()
                    ctx.progress(if (source.isFile) source.length() else 0)
                    ctx.itemDone(source.name)
                    return
                }
                ConflictChoice.KEEP_BOTH -> target = uniqueName(target)
                ConflictChoice.REPLACE -> if (HalfExtracted.isArchive(target)) {
                    ctx.error(Words.get(R.string.files_err_half_no_replace, target.name))
                    return
                } else if (isLink(target)) {
                    // Replacing a link replaces the link, not what it points to.
                    if (!runCatching { Files.deleteIfExists(target.toPath()) }.getOrDefault(false)) {
                        ctx.error(Words.get(R.string.files_err_link_in_way, target.name))
                        return
                    }
                    copyOrMove(ctx, source, target, move, renameable)
                    return
                } else if (bothFolders) {
                    // Folders merge: their contents are pasted in, each asked about on its own.
                    mergeInto(ctx, source, target, move, renameable)
                    return
                } else if (target.isDirectory && !isLink(target) && !source.isDirectory) {
                    ctx.error(Words.get(R.string.files_err_folder_in_way, target.name))
                    return
                } else if (!target.isDirectory && source.isDirectory) {
                    ctx.error(Words.get(R.string.files_err_file_in_way, target.name))
                    return
                }
            }
        }
        if (move && renameable && !target.exists() && !isLink(target)) {
            if (source.renameTo(target)) {
                ctx.progress(measure(listOf(target)).bytes)
                ctx.itemDone(source.name)
                return
            }
        }
        if (isLink(source)) {
            val made = copyLink(ctx, source, target, replace = exists && target == wanted)
            if (made && move) source.delete()
            ctx.itemDone(source.name)
            return
        }
        if (source.isDirectory) {
            if (!target.exists() && !target.mkdirs()) {
                ctx.error(Words.get(R.string.files_err_folder_not_made, target.name))
                return
            }
            mergeInto(ctx, source, target, move, renameable)
            return
        }
        val ok = copyFile(ctx, source, target, replace = exists && target == wanted)
        if (ok && move) {
            if (!source.delete()) ctx.error(Words.get(R.string.files_err_original_kept, source.name))
        }
        ctx.itemDone(source.name)
    }

    // Links are compared by where they sit, not by what they point to.
    private fun sameFile(a: File, b: File): Boolean {
        if (a.absolutePath == b.absolutePath) return true
        if (isLink(a) || isLink(b)) {
            return a.name == b.name && runCatching { a.parentFile?.canonicalFile == b.parentFile?.canonicalFile }.getOrDefault(false)
        }
        return runCatching { Files.isSameFile(a.toPath(), b.toPath()) }.getOrDefault(false)
    }

    private suspend fun mergeInto(ctx: RunContext, source: File, target: File, move: Boolean, renameable: Boolean) {
        val children = source.listFiles()
        if (children == null) {
            ctx.error(Words.get(R.string.files_err_folder_unreadable, source.name))
            return
        }
        for (child in children) copyOrMove(ctx, child, File(target, child.name), move, renameable)
        target.setLastModified(source.lastModified())
        if (move && source.listFiles()?.isEmpty() == true) source.delete()
        ctx.itemDone(source.name)
    }

    // Copies to a temp file and renames, so no half file is left.
    private suspend fun copyFile(ctx: RunContext, source: File, target: File, replace: Boolean): Boolean {
        // A short unique name: long names fit, and two copies never share one.
        val tmp = File(target.parentFile, ".${UUID.randomUUID()}.hatch-copy")
        val tmpKey = tmp.absolutePath
        activeTempFiles += tmpKey
        try {
            FileInputStream(source).channel.use { input ->
                FileOutputStream(tmp).channel.use { output ->
                    val size = input.size()
                    var pos = 0L
                    while (pos < size) {
                        ctx.checkCancelled()
                        val n = input.transferTo(pos, minOf(CHUNK, size - pos), output)
                        if (n <= 0) {
                            // Some FUSE mounts return 0 from transferTo; fall back to a buffer copy.
                            pos += bufferCopy(ctx, input, output, pos, size)
                            break
                        }
                        pos += n
                        ctx.progress(n, source.name)
                    }
                    output.force(false)
                }
            }
            if (tmp.length() != source.length()) throw IOException(Words.get(R.string.files_err_wrong_size))
            tmp.setLastModified(source.lastModified())
            if (replace) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } else if (!tmp.renameTo(target)) {
                throw IOException(Words.get(R.string.files_err_copy_not_named, target.name))
            }
            return true
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            tmp.delete()
            val why = if (e.message?.contains("ENOSPC") == true) Words.get(R.string.files_err_disk_full) else e.message ?: e.toString()
            ctx.error("${source.name}: $why")
            return false
        } finally {
            activeTempFiles -= tmpKey
        }
    }

    private suspend fun bufferCopy(ctx: RunContext, input: FileChannel, output: FileChannel, from: Long, size: Long): Long {
        val buf = java.nio.ByteBuffer.allocate(1 shl 20)
        var pos = from
        input.position(from)
        while (pos < size) {
            ctx.checkCancelled()
            buf.clear()
            val n = input.read(buf)
            if (n < 0) break
            buf.flip()
            while (buf.hasRemaining()) output.write(buf)
            pos += n
            ctx.progress(n.toLong())
        }
        return pos - from
    }

    // True once the link, or the file it leads to, is at [target].
    private suspend fun copyLink(ctx: RunContext, source: File, target: File, replace: Boolean): Boolean {
        // Made under another name first, so a refused link never costs the old file.
        val tmp = File(target.parentFile, ".${UUID.randomUUID()}.hatch-copy")
        activeTempFiles += tmp.absolutePath
        try {
            makeLink(tmp.toPath(), Files.readSymbolicLink(source.toPath()))
            if (replace) Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) else Files.move(tmp.toPath(), target.toPath())
            return true
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(tmp.toPath()) }
        } finally {
            activeTempFiles -= tmp.absolutePath
        }
        if (!source.isFile) {
            ctx.error(Words.get(R.string.files_err_no_links, source.name))
            return false
        }
        // Shared storage can't hold links, so it gets the file itself.
        update(ctx.id) { it.copy(bytesTotal = it.bytesTotal + source.length()) }
        return copyFile(ctx, source, target, replace)
    }

    // Removes half copies a killed process left, skipping live ones.
    private fun clearStaleCopies(dir: File) {
        dir.listFiles { f -> f.name.startsWith(".") && (f.name.endsWith(".hatch-copy") || f.name.endsWith(".hatchzip-copy")) && f.absolutePath !in activeTempFiles }
            ?.forEach { runCatching { Files.deleteIfExists(it.toPath()) } }
    }

    // Copy, move and delete through Shizuku. Progress counts the items picked.

    private suspend fun shizukuTransfer(ctx: RunContext, sources: List<String>, destination: String, move: Boolean) {
        if (!RootAccess.isDirectory(destination)) throw IOException(Words.get(R.string.files_err_dest_gone))
        val present = sources.filter { RootAccess.exists(it) }
        if (present.isEmpty()) throw IOException(Words.get(R.string.files_err_paste_gone))
        for (s in present) {
            if (within(destination, s) && RootAccess.isDirectory(s)) throw IOException(Words.get(R.string.files_err_inside_itself, File(s).name))
        }
        RootAccess.halfExtracted(present).firstOrNull()?.let { throw IOException(Words.get(R.string.files_err_half_copy, File(it).name)) }
        if (move) {
            for (s in present) {
                val folder = RootAccess.stat(s)?.let { it.isDirectory && !it.isSymlink } == true
                if (folder && RootAccess.holdsHalfExtracted(s)) throw IOException(Words.get(R.string.files_err_holds_half_move, File(s).name))
            }
        }
        update(ctx.id) { it.copy(itemsTotal = present.size) }
        // A move within one partition is a rename and needs no space.
        val copied = present.filter { s -> !move || File(s).parent?.let { RootAccess.canRename(it, destination) } != true }
        val sizes = copied.associateWith { ctx.checkCancelled(); RootAccess.bytesIn(it) ?: 0L }
        val total = sizes.values.sum()
        update(ctx.id) { it.copy(bytesTotal = total) }
        val free = RootAccess.freeBytes(destination)
        if (free != null && total > free) {
            val needed = copied.sumOf { RootAccess.bytesOnDisk(it) ?: sizes.getValue(it) }
            if (needed > free) throw IOException(Words.get(R.string.files_err_no_space, human(needed), human(free)))
        }
        for (s in present) {
            ctx.checkCancelled()
            val name = File(s).name
            update(ctx.id) { it.copy(currentName = name) }
            val target = File(destination, name).path
            val before = ctx.bytes
            if (!(move && samePath(s, target))) shizukuCopyOrMove(ctx, s, target, move)
            ctx.bytes = before + (sizes[s] ?: 0L)
            ctx.itemDone(name)
        }
    }

    private suspend fun shizukuCopyOrMove(ctx: RunContext, source: String, wanted: String, move: Boolean) {
        ctx.checkCancelled()
        val name = File(source).name
        val src = RootAccess.stat(source) ?: run {
            ctx.error(Words.get(R.string.files_gone_named, name))
            return
        }
        var target = wanted
        var replace = false
        val existing = RootAccess.lookup(target).getOrElse {
            ctx.error("$name: ${it.message}")
            return
        }
        if (existing != null) {
            val srcFolder = src.isDirectory && !src.isSymlink
            val targetFolder = existing.isDirectory && !existing.isSymlink
            val choice = ctx.ask(
                Conflict(
                    source = source,
                    target = target,
                    sourceIsDirectory = src.isDirectory,
                    targetIsDirectory = existing.isDirectory,
                    sourceSize = src.size,
                    targetSize = existing.size,
                    sourceModified = src.lastModified,
                    targetModified = existing.lastModified,
                    merges = srcFolder && targetFolder,
                ),
            )
            when (choice) {
                ConflictChoice.SKIP -> {
                    ctx.skipped()
                    return
                }
                ConflictChoice.KEEP_BOTH -> target = RootAccess.uniqueName(target, srcFolder)
                ConflictChoice.REPLACE -> when {
                    !targetFolder && RootAccess.halfExtracted(listOf(target)).isNotEmpty() -> {
                        ctx.error(Words.get(R.string.files_err_half_no_replace, existing.name))
                        return
                    }
                    // Replacing a link replaces the link, never what it points to.
                    existing.isSymlink -> RootAccess.delete(target).onFailure {
                        ctx.error(Words.get(R.string.files_err_link_in_way, existing.name))
                        return
                    }
                    srcFolder && targetFolder -> {
                        shizukuMerge(ctx, source, target, move)
                        return
                    }
                    targetFolder -> {
                        ctx.error(Words.get(R.string.files_err_folder_in_way, existing.name))
                        return
                    }
                    srcFolder -> {
                        ctx.error(Words.get(R.string.files_err_file_in_way, existing.name))
                        return
                    }
                    else -> replace = true
                }
            }
        }
        var seen = 0L
        val written = { now: Long ->
            if (now > seen) ctx.progress(now - seen)
            seen = maxOf(seen, now)
        }
        val result = if (move) RootAccess.move(source, target, replace, written) else RootAccess.copy(source, target, replace, written)
        ctx.checkCancelled()
        result.onFailure {
            ctx.error("$name: ${it.message}")
            return
        }
    }

    // Both are folders and Replace was picked: merge them, asking about each entry.
    private suspend fun shizukuMerge(ctx: RunContext, source: String, target: String, move: Boolean) {
        val names = RootAccess.childNames(source) ?: run {
            ctx.error(Words.get(R.string.files_err_folder_unreadable, File(source).name))
            return
        }
        for (child in names) shizukuCopyOrMove(ctx, File(source, child).path, File(target, child).path, move)
        if (move) RootAccess.removeEmptyFolder(source)
    }

    // The engine can't use Shizuku, so archives are unpacked and made in a work folder.
    private suspend fun <T> withShizukuWork(block: suspend (File) -> T): T {
        val work = File(RootAccess.sharedWork ?: throw IOException(Words.get(R.string.files_net_dest_unavailable)), UUID.randomUUID().toString())
        if (!work.mkdirs()) throw IOException(Words.get(R.string.files_err_folder_not_made_here))
        try {
            return block(work)
        } finally {
            withContext(NonCancellable) {
                RootAccess.clearWork(work)
            }
        }
    }

    private suspend fun shizukuExtract(ctx: RunContext, op: FileOperation.ExtractExtra) = withShizukuWork { work ->
        val native = backend ?: throw IOException(Words.get(R.string.files_err_no_engine))
        val given = File(op.archivePath)
        val archive = if (given.canRead()) given else shizukuStageArchive(op.archivePath, File(work, "in"))
        if (HalfExtracted.isArchive(archive)) throw IOException(Words.get(R.string.files_err_half_copy, archive.name))
        val out = File(work, "out").apply { mkdirs() }
        if (op.whole) {
            update(ctx.id) { it.copy(currentName = archive.name) }
            val request = TaskRequest.Extract(
                archive = archive.path,
                output = out.path,
                keepFree = 0,
                verifyFirst = false,
                keepArchive = true,
                password = op.password,
                here = false,
                waitForSpace = false,
                nameEncoding = op.names,
            )
            try {
                native.extractWhole(request) { done, total -> update(ctx.id) { it.copy(bytesDone = done, bytesTotal = total) } }
            } catch (e: EngineException) {
                throw IOException(explain(e) ?: e.message, e)
            }
        } else {
            extractExtra(ctx, op.copy(archivePath = archive.path, outputDir = out.path, picks = op.picks?.copy(archive = archive.path)))
        }
        ctx.checkCancelled()
        RootAccess.openUp(out.path)
        RootAccess.makeFolders(op.outputDir).getOrThrow()
        shizukuPlace(ctx, out, op.outputDir)
    }

    // Copies an archive only Shizuku can read, with the other parts of its set.
    private suspend fun shizukuStageArchive(path: String, into: File): File {
        val name = File(path).name
        val folder = File(path).parent ?: throw IOException(Words.get(R.string.files_read_failed_named, name))
        val parts = RootAccess.childNames(folder).orEmpty().filter { it == name || HalfExtracted.inSet(name, it) && Archives.progressSuffixes.none(it::endsWith) }
        val sources = parts.ifEmpty { listOf(name) }.map { File(folder, it).path }
        checkShizukuRoom(sources, into)
        for (s in sources) RootAccess.copyOut(s, File(into, File(s).name)).getOrThrow()
        return File(into, name)
    }

    private suspend fun checkShizukuRoom(sources: List<String>, into: File) {
        into.mkdirs()
        val needed = sources.sumOf { RootAccess.bytesOnDisk(it) ?: 0L }
        val free = freeSpace(into)
        if (needed > free) throw IOException(Words.get(R.string.files_err_no_space, human(needed), human(free)))
    }

    // Copies what was made in [out], since Shizuku can't remove Hatch's files.
    private suspend fun shizukuPlace(ctx: RunContext, out: File, destination: String) {
        val made = out.listFiles().orEmpty().sortedBy { it.name }.map { it.path }
        ctx.bytes = 0
        update(ctx.id) { it.copy(bytesDone = 0, bytesTotal = 0) }
        if (made.isNotEmpty()) shizukuTransfer(ctx, made, destination, move = false)
    }

    private suspend fun shizukuCompress(ctx: RunContext, op: FileOperation.Compress) = withShizukuWork { work ->
        val target = File(op.zipPath)
        val folder = target.parent ?: throw IOException(Words.get(R.string.files_err_dest_gone))
        val sources = op.sources.filter { RootAccess.exists(it) }
        if (sources.isEmpty()) throw IOException(Words.get(R.string.files_err_compress_gone))
        val first = if (op.splitBytes != null) "${op.zipPath}.001" else op.zipPath
        if (RootAccess.isDirectory(op.zipPath)) throw IOException(Words.get(R.string.files_err_is_folder, target.name))
        if (!op.overwrite && (RootAccess.exists(op.zipPath) || RootAccess.exists(first))) throw IOException(Words.get(R.string.files_err_exists, target.name))
        val deletes = op.deleteSource || op.removeSources
        if (deletes && sources.any { within(op.zipPath, it) }) throw IOException(Words.get(R.string.files_err_inside_deleted, target.name))
        // What the app can't fully read is copied first and given to the app.
        val hidden = sources.filter { RootAccess.neededToRemove(listOf(it)) }
        checkShizukuRoom(hidden, File(work, "in"))
        val staged = sources.mapIndexed { i, s ->
            ctx.checkCancelled()
            if (s !in hidden) return@mapIndexed s
            val copy = File(work, "in/$i/${File(s).name}").apply { parentFile?.mkdirs() }
            update(ctx.id) { it.copy(currentName = copy.name) }
            RootAccess.copy(s, copy.path, replace = false).getOrThrow()
            // Links and sockets don't go in an archive, so the originals then stay.
            if (RootAccess.hasSpecial(copy.path)) ctx.skipped()
            RootAccess.giveToApp(copy.path).getOrThrow()
            copy.path
        }
        val out = File(work, "out").apply { mkdirs() }
        compress(ctx, op.copy(sources = staged, zipPath = File(out, target.name).path, deleteSource = false, removeSources = false, overwrite = false))
        ctx.checkCancelled()
        RootAccess.openUp(out.path)
        if (op.overwrite) {
            ctx.always = ConflictChoice.REPLACE
            // Parts of an older, longer set would spoil the new one.
            if (op.splitBytes != null) {
                val old = RootAccess.childNames(folder).orEmpty().filter { it.startsWith("${target.name}.") && it.removePrefix("${target.name}.").matches(PART) }
                for (part in old) if (!File(out, part).exists()) RootAccess.delete(File(folder, part).path).getOrThrow()
            }
        }
        shizukuPlace(ctx, out, folder)
        val whole = state(ctx.id)?.let { it.errors.isEmpty() && it.skipped == 0 } == true
        if (deletes && whole) shizukuDelete(ctx, sources)
    }

    private suspend fun shizukuDelete(ctx: RunContext, paths: List<String>) {
        update(ctx.id) { it.copy(itemsTotal = paths.size) }
        for (p in paths) {
            ctx.checkCancelled()
            val name = File(p).name
            update(ctx.id) { it.copy(currentName = name) }
            RootAccess.delete(p).onFailure { ctx.error("$name: ${it.message}") }
            ctx.checkCancelled()
            ctx.itemDone(name)
        }
    }

    // Delete and trash.

    private suspend fun delete(ctx: RunContext, paths: List<String>) {
        val files = paths.map(::File)
        val plan = measure(files)
        update(ctx.id) { it.copy(itemsTotal = plan.items) }
        for (f in files) deleteTree(ctx, f)
    }

    // Deletes a link, never what it points to.
    private suspend fun deleteTree(ctx: RunContext, f: File) {
        ctx.checkCancelled()
        val folder = f.isDirectory && !isLink(f)
        if (folder) {
            f.listFiles()?.forEach { deleteTree(ctx, it) }
        }
        val gone = runCatching { Files.deleteIfExists(f.toPath()); true }.getOrDefault(false)
        if (!gone) ctx.error(Words.get(R.string.files_err_not_deleted, f.name))
        // A half-extracted archive's progress files go with it.
        if (gone && !folder) {
            File(Archives.journalOf(f.path)).delete()
            File("${f.path}.hatchzip-tail").delete()
        }
        ctx.itemDone(f.name)
    }

    private suspend fun moveToTrash(ctx: RunContext, paths: List<String>) {
        update(ctx.id) { it.copy(itemsTotal = paths.size) }
        for (p in paths) {
            ctx.checkCancelled()
            val f = File(p)
            // Another volume of a half-extracted set; the set would break.
            if (HalfExtracted.isArchive(f) && !HalfExtracted.carriesJournal(f)) {
                ctx.error(Words.get(R.string.files_err_belongs_half, f.name))
                ctx.itemDone(f.name)
                continue
            }
            val result = trash.put(f)
            result.onFailure { ctx.error("${f.name}: ${it.message}") }
            ctx.itemDone(f.name)
        }
    }

    private suspend fun restoreFromTrash(ctx: RunContext, items: List<TrashItem>) {
        update(ctx.id) { it.copy(itemsTotal = items.size) }
        for (item in items) {
            ctx.checkCancelled()
            var target = File(item.originalPath)
            if (target.exists()) {
                val choice = ctx.ask(
                    Conflict(item.storedPath, target.path, item.isDirectory, target.isDirectory, item.size, target.length(), item.deletedAt, target.lastModified()),
                )
                when (choice) {
                    ConflictChoice.SKIP -> {
                        ctx.skipped()
                        ctx.itemDone(item.name)
                        continue
                    }
                    ConflictChoice.KEEP_BOTH -> {
                        // A half-extracted archive's progress needs its own name.
                        val stored = File(item.storedPath)
                        if (File(item.storedPath + ".hatchzip").exists() || (stored.isDirectory && HalfExtracted.within(stored))) {
                            ctx.error(Words.get(R.string.files_err_half_own_name, item.name))
                            ctx.itemDone(item.name)
                            continue
                        }
                        target = uniqueName(target)
                    }
                    ConflictChoice.REPLACE -> {
                        if (HalfExtracted.isArchive(target) || (target.isDirectory && HalfExtracted.within(target))) {
                            ctx.error(Words.get(R.string.files_err_holds_half_no_replace, target.name))
                            ctx.itemDone(item.name)
                            continue
                        }
                        if (busy(target.path)) {
                            ctx.error(Words.get(R.string.files_err_in_use_now, target.name))
                            ctx.itemDone(item.name)
                            continue
                        }
                        // What is in the way goes to the trash rather than away for good.
                        trash.put(target).onFailure {
                            ctx.error(Words.get(R.string.files_err_not_moved_aside, target.name, it.message.orEmpty()))
                            ctx.itemDone(item.name)
                            continue
                        }
                    }
                }
            }
            trash.restore(item, target).onFailure { ctx.error("${item.name}: ${it.message}") }
            ctx.itemDone(item.name)
        }
    }

    private suspend fun emptyTrash(ctx: RunContext, items: List<TrashItem>) {
        update(ctx.id) { it.copy(itemsTotal = items.size) }
        for (item in items) {
            ctx.checkCancelled()
            deleteTree(ctx, File(item.storedPath))
            val stored = File(item.storedPath)
            if (!stored.exists() && !isLink(stored)) trash.forget(item)
        }
    }

    // Compress.

    private suspend fun compress(ctx: RunContext, op: FileOperation.Compress) {
        val sources = op.sources.map(::File).filter { it.exists() }
        if (sources.isEmpty()) throw IOException(Words.get(R.string.files_err_compress_gone))
        val target = File(op.zipPath)
        if (target.isDirectory) throw IOException(Words.get(R.string.files_err_is_folder, target.name))
        if (target.exists() && !op.overwrite) throw IOException(Words.get(R.string.files_err_exists, target.name))
        // Deleting a folder that holds the new archive would delete the archive too.
        if ((op.deleteSource || op.removeSources) && sources.any { it.isDirectory && within(op.resultPath(), it.path) }) {
            throw IOException(Words.get(R.string.files_err_inside_deleted, target.name))
        }
        val native = backend
        if (op.removeSources || op.resume != null) {
            val engine = native ?: throw IOException(Words.get(R.string.files_err_no_compressor))
            compressNative(ctx, op, engine)
            return
        }
        if (native != null && (op.format != ArchiveFormat.ZIP || !op.password.isNullOrEmpty() || op.level >= 0 || op.splitBytes != null)) {
            compressNative(ctx, op, native)
            val made = File(op.resultPath())
            if (op.deleteSource && made.isFile) removeCompressedSources(ctx, sources, made)
            return
        }
        if (op.format != ArchiveFormat.ZIP || !op.password.isNullOrEmpty() || op.splitBytes != null) {
            throw IOException(Words.get(R.string.files_err_no_compressor_for, op.format.label))
        }
        val plan = measure(sources)
        update(ctx.id) { it.copy(bytesTotal = plan.bytes, itemsTotal = plan.items) }
        target.parentFile?.let(::clearStaleCopies)
        val tmp = File(target.parentFile, ".${UUID.randomUUID()}.hatch-copy")
        val tmpKey = tmp.absolutePath
        activeTempFiles += tmpKey
        try {
            ZipOutputStream(FileOutputStream(tmp).buffered(1 shl 18)).use { out ->
                out.setLevel(op.level)
                // Folders being walked must not pack the archive being written.
                val skip = setOf(tmp.canonicalPath, target.canonicalPath)
                for (s in sources) addToZip(ctx, out, s, s.name, skip)
            }
            val replaced = runCatching {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                true
            }.getOrElse {
                if (op.overwrite && target.exists()) target.delete()
                tmp.renameTo(target)
            }
            if (!replaced) throw IOException(Words.get(R.string.files_err_archive_not_named, target.name))
        } catch (e: Exception) {
            tmp.delete()
            throw e
        } finally {
            activeTempFiles -= tmpKey
        }
        if (op.deleteSource && target.isFile) removeCompressedSources(ctx, sources, target)
    }

    private suspend fun removeCompressedSources(ctx: RunContext, sources: List<File>, archive: File) {
        val archiveCanonical = runCatching { archive.canonicalPath }.getOrDefault(archive.path)
        for (source in sources) {
            ctx.checkCancelled()
            val srcCanonical = runCatching { source.canonicalPath }.getOrDefault(source.path)
            if (srcCanonical == archiveCanonical) continue
            deleteTree(ctx, source)
        }
    }

    // Native compression for every format, with polled progress and cancel.
    private suspend fun compressNative(ctx: RunContext, op: FileOperation.Compress, native: EngineBackend) = coroutineScope {
        val opId = native.compressNew()
        activeNativeOps[ctx.id] = opId
        if (!currentCoroutineContext().isActive || synchronized(schedulerLock) { ctx.id in cancelledIds }) {
            native.compressStop(opId)
            activeNativeOps.remove(ctx.id)
            native.compressFree(opId)
            throw CancellationException()
        }
        val level = if (op.level < 0) CompressionLevel.NORMAL.level else op.level.coerceIn(0, 9)
        val payload = Json.encodeToString(
            NativeCompressRequest.serializer(),
            NativeCompressRequest(
                sources = op.sources,
                output = op.zipPath,
                format = op.format.id,
                level = level,
                password = op.password?.takeIf { it.isNotEmpty() },
                encryption = op.encryption.id,
                overwrite = op.overwrite,
                split = op.splitBytes,
                removeSources = op.removeSources,
                deleteSource = op.deleteSource,
                solid = op.solid && op.format == ArchiveFormat.RAR,
                resume = op.resume?.name?.lowercase(),
            ),
        )
        val poller = launch {
            while (isActive) {
                delay(200)
                val (done, total) = native.compressProgress(opId)
                update(ctx.id) { it.copy(bytesDone = done, bytesTotal = total, currentName = File(op.zipPath).name) }
            }
        }
        try {
            val result = native.compressRun(payload, opId)
            currentCoroutineContext().ensureActive()
            val notes = result.getOrThrow()
            update(ctx.id) { it.copy(errors = it.errors + notes.take(MAX_ERRORS)) }
        } catch (e: CancellationException) {
            native.compressStop(opId)
            throw e
        } finally {
            activeNativeOps.remove(ctx.id)
            poller.cancel()
            native.compressFree(opId)
        }
    }

    // Runs native streaming extraction for .tar.lz4 and single-stream formats.
    private suspend fun extractExtra(ctx: RunContext, op: FileOperation.ExtractExtra) = coroutineScope {
        val native = backend ?: throw IOException(Words.get(R.string.files_err_no_engine))
        if (op.salvage) {
            salvage(ctx, op, native)
            return@coroutineScope
        }
        val picks = op.picks
        if (picks != null) {
            extractPicks(ctx, op, picks, native)
            return@coroutineScope
        }
        val opId = native.compressNew()
        activeNativeOps[ctx.id] = opId
        if (!currentCoroutineContext().isActive || synchronized(schedulerLock) { ctx.id in cancelledIds }) {
            native.compressStop(opId)
            activeNativeOps.remove(ctx.id)
            native.compressFree(opId)
            throw CancellationException()
        }
        val name = File(op.archivePath).name
        val poller = launch {
            while (isActive) {
                delay(200)
                val (done, total) = native.compressProgress(opId)
                update(ctx.id) { it.copy(bytesDone = done, bytesTotal = total, currentName = name) }
            }
        }
        try {
            val result = native.extractExtra(op.archivePath, op.outputDir, opId, op.layer)
            currentCoroutineContext().ensureActive()
            result.getOrThrow()
        } catch (e: CancellationException) {
            native.compressStop(opId)
            throw e
        } finally {
            activeNativeOps.remove(ctx.id)
            poller.cancel()
            native.compressFree(opId)
        }
    }

    // The ZIP stays as it was unless everything succeeds.
    private suspend fun editZip(ctx: RunContext, op: FileOperation.EditZip) {
        val native = backend ?: throw IOException(Words.get(R.string.files_err_no_engine))
        update(ctx.id) { it.copy(currentName = File(op.archivePath).name) }
        val opId = native.compressNew()
        activeNativeOps[ctx.id] = opId
        try {
            currentCoroutineContext().ensureActive()
            if (synchronized(schedulerLock) { ctx.id in cancelledIds }) throw CancellationException()
            val result = native.editZip(op.archivePath, op.password, op.changes, opId)
            // Once replaced it is done, even if Cancel came in the last moment.
            if (result.isFailure) {
                currentCoroutineContext().ensureActive()
                if (synchronized(schedulerLock) { ctx.id in cancelledIds }) throw CancellationException()
            }
            result.getOrThrow()
        } finally {
            activeNativeOps.remove(ctx.id)
            native.compressFree(opId)
        }
    }

    // What can be read of a damaged ZIP; Cancel stops it between two entries.
    private suspend fun salvage(ctx: RunContext, op: FileOperation.ExtractExtra, native: EngineBackend) {
        update(ctx.id) { it.copy(currentName = File(op.archivePath).name) }
        val opId = native.compressNew()
        activeNativeOps[ctx.id] = opId
        try {
            currentCoroutineContext().ensureActive()
            if (synchronized(schedulerLock) { ctx.id in cancelledIds }) throw CancellationException()
            val result = native.salvageZip(op.archivePath, op.outputDir, opId)
            currentCoroutineContext().ensureActive()
            if (synchronized(schedulerLock) { ctx.id in cancelledIds }) throw CancellationException()
            val got = result.getOrThrow()
            val lost = got.lost + if (got.indexReached) emptyList() else listOf(Words.get(R.string.files_err_salvage_cut))
            update(ctx.id) { it.copy(itemsDone = (got.files + got.already).toInt(), itemsTotal = (got.files + got.already).toInt(), errors = lost.take(MAX_ERRORS)) }
        } finally {
            activeNativeOps.remove(ctx.id)
            native.compressFree(opId)
        }
    }

    // Items copied out of an archive: it is read again, then they are written.
    private suspend fun extractPicks(ctx: RunContext, op: FileOperation.ExtractExtra, picks: ArchivePicks, native: EngineBackend) = coroutineScope {
        val opId = native.compressNew()
        val reads = native.readsNew()
        activeNativeOps[ctx.id] = opId
        activeReads[ctx.id] = reads
        val name = File(op.archivePath).name
        val out = File(op.outputDir)
        val poller = launch {
            while (isActive) {
                delay(200)
                val written = native.compressProgress(opId).first
                // Until something is written, how much of the archive was read.
                val (done, total) = if (written > 0) written to picks.totalBytes else native.readsGet(reads)
                update(ctx.id) { it.copy(bytesDone = minOf(done, total), bytesTotal = total, currentName = name) }
            }
        }
        val cancelled = { synchronized(schedulerLock) { ctx.id in cancelledIds } }
        try {
            currentCoroutineContext().ensureActive()
            if (cancelled()) throw CancellationException()
            if (op.sendTo != null) out.mkdirs()
            val result = picks.extractInto(native, out, opId, reads)
            currentCoroutineContext().ensureActive()
            if (cancelled()) throw CancellationException()
            val made = result.getOrThrow()
            if (op.sendTo != null) {
                poller.cancel()
                poller.join()
                // Sending reports no progress, so the bar runs without a number.
                update(ctx.id) { it.copy(bytesDone = 0, bytesTotal = 0) }
                val sent = JobNotices.asStep { op.sendTo.invoke(made.map { it.path }) }
                currentCoroutineContext().ensureActive()
                sent.getOrThrow()
            }
            update(ctx.id) { it.copy(bytesDone = picks.totalBytes, bytesTotal = picks.totalBytes) }
        } finally {
            activeNativeOps.remove(ctx.id)
            activeReads.remove(ctx.id)
            poller.cancel()
            native.readsFree(reads)
            native.compressFree(opId)
            if (op.sendTo != null) runCatching { out.deleteRecursively() }
        }
    }

    private suspend fun addToZip(ctx: RunContext, out: ZipOutputStream, f: File, name: String, skip: Set<String>) {
        ctx.checkCancelled()
        if (isLink(f)) {
            ctx.skipped()
            return
        }
        if (f.isDirectory) {
            out.putNextEntry(ZipEntry("$name/").apply { time = f.lastModified() })
            out.closeEntry()
            ctx.itemDone(f.name)
            f.listFiles()?.filter { it.canonicalPath !in skip }?.sortedBy { it.name }?.forEach { addToZip(ctx, out, it, "$name/${it.name}", skip) }
            return
        }
        try {
            out.putNextEntry(ZipEntry(name).apply { time = f.lastModified() })
            FileInputStream(f).use { input ->
                val buf = ByteArray(1 shl 18)
                while (true) {
                    ctx.checkCancelled()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    ctx.progress(n.toLong(), f.name)
                }
            }
            out.closeEntry()
        } catch (e: IOException) {
            // A half-written entry would make a ZIP that looks whole but is not.
            throw IOException(Words.get(R.string.files_err_unreadable_no_archive, f.name, e.message.orEmpty()), e)
        }
        ctx.itemDone(f.name)
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        const val MAX_CONCURRENT_OPS = 3
        private const val CHUNK = 8L shl 20
        private const val MAX_ERRORS = 200

        private fun samePath(a: String, b: String): Boolean =
            File(a).absoluteFile.toPath().normalize() == File(b).absoluteFile.toPath().normalize()

        fun isLink(f: File): Boolean = runCatching { Files.isSymbolicLink(f.toPath()) }.getOrDefault(false)

        // Whether [path] is [root] or inside it, by path components.
        fun within(path: String, root: String): Boolean {
            val p = File(sharedCase(path)).absoluteFile.toPath().normalize()
            val r = File(sharedCase(root)).absoluteFile.toPath().normalize()
            return p.startsWith(r)
        }

        // Shared storage and SD cards ignore case, so Photos and photos are one.
        fun sharedCase(path: String): String = if (path.startsWith("/storage/")) path.lowercase(java.util.Locale.ROOT) else path

        fun sameVolume(a: File, b: File): Boolean = runCatching {
            val da = Files.readAttributes(a.toPath(), "unix:dev", LinkOption.NOFOLLOW_LINKS)["dev"]
            val db = Files.readAttributes(b.toPath(), "unix:dev")["dev"]
            da != null && da == db
        }.getOrElse {
            // No device numbers: same root is a guess; a failed rename copies.
            rootOf(a.absolutePath) == rootOf(b.absolutePath)
        }

        private fun rootOf(path: String): String {
            val parts = path.split('/').filter { it.isNotEmpty() }
            return when {
                parts.size >= 3 && parts[0] == "storage" && parts[1] == "emulated" -> "/storage/emulated/${parts[2]}"
                parts.size >= 2 && parts[0] == "storage" -> "/storage/${parts[1]}"
                else -> "/"
            }
        }

        // `report.pdf` becomes `report (2).pdf`, then `report (3).pdf`.
        fun uniqueName(target: File): File {
            val parent = target.parentFile ?: return target
            val name = target.name
            val dot = if (target.isDirectory) -1 else name.lastIndexOf('.').takeIf { it > 0 } ?: -1
            val stem = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            var n = 2
            while (true) {
                val candidate = File(parent, "$stem ($n)$ext")
                if (!candidate.exists()) return candidate
                n++
            }
        }

        fun human(bytes: Long): String {
            if (bytes < 1000) return "$bytes B"
            val units = listOf("kB", "MB", "GB", "TB")
            var v = bytes.toDouble()
            var i = -1
            while (v >= 1000 && i < units.size - 1) {
                v /= 1000
                i++
            }
            return "%.1f %s".format(v, units[i])
        }
    }
}

// The number of one part of a split archive.
private val PART = Regex("""\d{3,}""")
