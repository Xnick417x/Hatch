package io.github.xnick417x.hatch.engine

import java.io.File

import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// How opening an archive ended.
sealed interface OpenResult {
    data class Opened(val session: ArchiveSession) : OpenResult
    data object PasswordNeeded : OpenResult
    data object WrongPassword : OpenResult
    data class Failed(val kind: ErrorKind, val message: String, val detail: ErrorDetail? = null) : OpenResult
}

// Opening and inspecting archives. Nothing here changes anything on disk.
interface ArchiveRepository {
    val info: EngineInfo

    // Opens path; onReading reports progress for compressed tars.
    suspend fun open(
        path: String,
        password: String? = null,
        onReading: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): OpenResult

    // The same, reading a ZIP's names not marked UTF-8 as [names].
    suspend fun openNamed(
        path: String,
        password: String?,
        names: String?,
        onReading: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): OpenResult = open(path, password, onReading)

    // Where its first volume and journal are.
    suspend fun locate(path: String): Result<Located>

    // A half-extracted archive's journal, or null.
    suspend fun progressOf(path: String): JournalRecord?

    // The compressed layer path holds, by its contents; null when none.
    suspend fun sniffLayer(path: String): StreamLayer? = null

    // Whether path opens as an archive whatever its name, such as a renamed tar.
    suspend fun holdsArchive(path: String): Boolean = false
}

// An open archive; close it on leaving and before extracting.
interface ArchiveSession : AutoCloseable {
    val info: ArchiveInfo

    suspend fun list(dir: String): Result<List<ArchiveEntry>>
    suspend fun search(query: String, limit: Int = 500): Result<List<ArchiveEntry>>

    // How much space extracting into [output] needs.
    suspend fun plan(output: String, keepArchive: Boolean, keepFree: Long): Result<SpacePlan>

    // Lists an archive inside this one without writing anything.
    suspend fun lookInside(entryPath: String): Result<Inside> =
        Result.failure(UnsupportedOperationException("nested listing unavailable"))

    // Extracts one file to destPath without changing the archive.
    suspend fun extractEntry(entryPath: String, destPath: String): Result<String> =
        Result.failure(UnsupportedOperationException("single-entry extraction unavailable"))

    // Extracts several files and folders in one pass over the archive.
    suspend fun extractSelected(picks: List<ArchivePick>): Result<Long> =
        Result.failure(UnsupportedOperationException("extraction unavailable"))
}

class EngineArchiveRepository(
    private val backend: EngineBackend,
    override val info: EngineInfo,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ArchiveRepository {

    override suspend fun open(
        path: String,
        password: String?,
        onReading: (Long, Long) -> Unit,
    ): OpenResult = openNamed(path, password, null, onReading)

    override suspend fun openNamed(
        path: String,
        password: String?,
        names: String?,
        onReading: (Long, Long) -> Unit,
    ): OpenResult = coroutineScope {
        val reads = backend.readsNew()
        val poller = launch {
            while (isActive) {
                delay(200)
                val (done, total) = backend.readsGet(reads)
                if (total > 0) onReading(done, total)
            }
        }
        try {
            // The open can't be interrupted, so a late handle is closed here.
            var opened: ArchiveInfo? = null
            val result = try {
                withContext(io + NonCancellable) { backend.openNamed(path, password, names, reads).also { opened = it.getOrNull() } }
            } catch (e: CancellationException) {
                opened?.let { backend.close(it.handle) }
                throw e
            }
            if (!currentCoroutineContext().isActive) {
                opened?.let { backend.close(it.handle) }
                throw CancellationException("the archive screen went away while it opened")
            }
            result.fold(
                onSuccess = { OpenResult.Opened(EngineArchiveSession(backend, it, io)) },
                onFailure = { e ->
                    when ((e as? EngineException)?.kind) {
                        ErrorKind.PASSWORD_NEEDED -> OpenResult.PasswordNeeded
                        ErrorKind.WRONG_PASSWORD -> OpenResult.WrongPassword
                        null -> OpenResult.Failed(ErrorKind.FAILED, e.message.orEmpty())
                        else -> OpenResult.Failed(e.kind, e.message.orEmpty(), e.detail)
                    }
                },
            )
        } finally {
            poller.cancel()
            backend.readsFree(reads)
        }
    }

    override suspend fun locate(path: String) = withContext(io) { backend.locate(path) }

    override suspend fun progressOf(path: String): JournalRecord? =
        withContext(io) { backend.progressOf(path).getOrNull() }

    override suspend fun sniffLayer(path: String): StreamLayer? =
        withContext(io) { backend.sniffLayer(path).getOrNull() }

    override suspend fun holdsArchive(path: String): Boolean =
        withContext(io) { backend.holdsArchive(path).getOrDefault(false) }
}

private class EngineArchiveSession(
    private val backend: EngineBackend,
    override val info: ArchiveInfo,
    private val io: CoroutineDispatcher,
) : ArchiveSession {
    @Volatile private var closed = false

    override suspend fun list(dir: String) = withContext(io) { backend.list(info.handle, dir) }

    override suspend fun search(query: String, limit: Int) =
        withContext(io) { backend.search(info.handle, query, limit) }

    override suspend fun plan(output: String, keepArchive: Boolean, keepFree: Long) =
        withContext(io) { backend.plan(info.handle, output, keepArchive, keepFree) }

    override suspend fun lookInside(entryPath: String) =
        withContext(io) { backend.lookInside(info.handle, entryPath) }

    override suspend fun extractEntry(entryPath: String, destPath: String) =
        withContext(io) { backend.extractEntry(info.handle, entryPath, destPath) }

    override suspend fun extractSelected(picks: List<ArchivePick>) =
        withContext(io) { backend.extractSelected(info.handle, picks) }

    override fun close() {
        if (!closed) {
            closed = true
            backend.close(info.handle)
        }
    }
}

// Which file names HatchZip opens as archives.
object Archives {
    private val endings = listOf(
        ".zip", ".7z", ".rar", ".tar",
        ".tar.gz", ".tgz",
        ".tar.bz2", ".tbz2", ".tbz",
        ".tar.xz", ".txz",
        ".tar.zst", ".tzst",
        ".tar.lz4", ".tlz4",
        ".gz", ".bz2", ".xz", ".zst", ".lz4",
        ".ar", ".deb", ".iso", ".dmg", ".rpm",
    )

    // LZ4, which hatchzip-core doesn't read, goes through the streaming helper.
    private val extraEndings = listOf(".tar.lz4", ".tlz4", ".lz4")
    private val coreTarEndings = listOf(".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tbz", ".tar.xz", ".txz", ".tar.zst", ".tzst")
    private val singleStreamEndings = listOf(".gz", ".bz2", ".xz", ".zst")

    fun isExtraArchive(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return extraEndings.any { lower.endsWith(it) }
    }

    // One compressed file such as game.img.xz, which comes out beside it as game.img.
    fun isSingleStream(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return singleStreamEndings.any { lower.endsWith(it) } && coreTarEndings.none { lower.endsWith(it) }
    }

    // Formats people may open, besides the ones [isArchive] recognises on sight.
    private val openable = listOf(".jar", ".apk", ".xapk", ".apks", ".apkm", ".aab", ".cbz", ".cbr", ".epub", ".exe", ".xpi", ".docx", ".xlsx", ".pptx", ".odt")

    fun isArchive(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return endings.any { lower.endsWith(it) } || isVolume(lower)
    }

    // Also opens ZIP-based formats and self-extracting archives.
    fun canOpenAsArchive(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return isArchive(lower) || openable.any { lower.endsWith(it) }
    }

    // `game.7z.001`, `game.r00`, `game.part2.rar`: later volumes of a set.
    fun isVolume(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        val ext = lower.substringAfterLast('.', "")
        // `x.zip.001` is a part; `report.2024` has no inner name, so it isn't.
        if (ext.length >= 3 && ext.all(Char::isDigit) && '.' in lower.substringBeforeLast('.')) return true
        if (ext.length == 3 && ext[0] == 'r' && ext.drop(1).all(Char::isDigit)) return true
        if (ext.length == 3 && ext[0] == 'z' && ext.drop(1).all(Char::isDigit)) return true
        return false
    }

    // The format name from a file name; null if unknown or a volume.
    fun formatOf(name: String): String? {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> "TAR.GZ"
            lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") || lower.endsWith(".tbz") -> "TAR.BZ2"
            lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> "TAR.XZ"
            lower.endsWith(".tar.zst") || lower.endsWith(".tzst") -> "TAR.ZST"
            lower.endsWith(".tar.lz4") || lower.endsWith(".tlz4") -> "TAR.LZ4"
            lower.endsWith(".zip") -> "ZIP"
            lower.endsWith(".7z") -> "7Z"
            lower.endsWith(".rar") -> "RAR"
            lower.endsWith(".tar") -> "TAR"
            lower.endsWith(".ar") -> "AR"
            lower.endsWith(".deb") -> "DEB"
            lower.endsWith(".iso") -> "ISO"
            lower.endsWith(".dmg") -> "DMG"
            lower.endsWith(".rpm") -> "RPM"
            lower.endsWith(".gz") -> "GZ"
            lower.endsWith(".bz2") -> "BZ2"
            lower.endsWith(".xz") -> "XZ"
            lower.endsWith(".zst") -> "ZST"
            lower.endsWith(".lz4") -> "LZ4"
            else -> null
        }
    }

    // The journal a half-extracted archive leaves next to its first volume.
    fun journalOf(primary: String) = "$primary.hatchzip"

    // An archive another app handed over as a link, read through an open file.
    fun isHeld(archive: String) = archive.startsWith("content://")

    // Names Hatch reads straight from another app's file: one whole archive.
    fun canHold(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return isArchive(lower) && !isExtraArchive(lower) && !isVolume(lower) && !Regex("""\.part\d+\.rar$""").containsMatchIn(lower)
    }

    // A USB drive or SD card under /storage that is no longer mounted.
    fun driveGone(path: String, storage: File = File("/storage")): Boolean {
        val parts = File(path).absolutePath.removePrefix(storage.path + "/").split('/')
        if (!File(path).absolutePath.startsWith(storage.path + "/") || parts.size < 2) return false
        if (parts[0] == "emulated" || parts[0] == "self") return false
        val root = File(storage, parts[0])
        return !root.isDirectory || root.list().isNullOrEmpty()
    }

    // An archive's progress files, as upstream's PROGRESS_SUFFIXES in engine.rs.
    val progressSuffixes = listOf(
        ".hatchzip", ".hatchzip-tail", ".hatchzip-folders", ".hatchzip-pack",
        ".hatchzip-state-0", ".hatchzip-state-1", ".hatchzip-state-0.tmp", ".hatchzip-state-1.tmp",
    )

    // A ZIP still being packed with its sources removed; its journal is beside it.
    const val PACKING = ".hatchzip-packing"

    // The ZIP an unfinished pack was making, or null for any other file.
    fun stoppedZip(path: String): String? =
        path.removeSuffix(PACKING).takeIf { it != path && java.io.File("$it.hatchzip-pack").exists() }

    // HatchZip's own side files, hidden from listings.
    fun isSideFile(name: String): Boolean =
        name.endsWith(".hatchzip-part") || progressSuffixes.any { name.endsWith(it) }
}
