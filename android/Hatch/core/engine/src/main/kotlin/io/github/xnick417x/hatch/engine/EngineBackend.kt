package io.github.xnick417x.hatch.engine

import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

// Runs one extraction to its end outside Tasks. The archive must be kept.
suspend fun EngineBackend.extractWhole(request: TaskRequest.Extract, onProgress: (Long, Long) -> Unit) {
    require(request.keepArchive)
    val primary = locate(request.archive).getOrNull()?.primary ?: request.archive
    val ended = CompletableDeferred<Unit>()
    val result = AtomicReference<Result<Unit>?>(null)
    val listener = object : NativeListener {
        override fun onUpdate(json: String) {
            when (val u = runCatching { EngineJson.decodeFromString(EngineUpdate.serializer(), json) }.getOrNull()) {
                is EngineUpdate.Extracted -> result.set(Result.success(Unit))
                is EngineUpdate.Failed -> result.compareAndSet(null, Result.failure(EngineException(ErrorKind.FAILED, u.message, u.detail)))
                is EngineUpdate.NoSpace -> result.set(Result.failure(EngineException(ErrorKind.FAILED, "not enough space", ErrorDetail("noSpace", more = u.plan.needed - u.plan.free))))
                else -> Unit
            }
        }

        override fun askPassword(wrong: Boolean): String? {
            val kind = if (wrong) ErrorKind.WRONG_PASSWORD else ErrorKind.PASSWORD_NEEDED
            result.set(Result.failure(EngineException(kind, "password needed", ErrorDetail(if (wrong) "wrongPassword" else "passwordNeeded"))))
            return null
        }

        override fun confirmReplace(json: String): String? = null

        override fun onFinished() {
            ended.complete(Unit)
        }
    }
    val id = start(request, listener).getOrThrow()
    try {
        while (withTimeoutOrNull(250) { ended.await() } == null) {
            progress(id).let { if (it.size >= 2) onProgress(it[0], it[1]) }
        }
    } finally {
        withContext(NonCancellable) {
            if (!ended.isCompleted) {
                stop(id)
                ended.await()
            }
            free(id)
            // A kept archive is whole, so an unfinished run leaves nothing to continue.
            if (result.get()?.isSuccess != true) Archives.progressSuffixes.forEach { File(primary + it).delete() }
        }
    }
    (result.get() ?: Result.failure(EngineException(ErrorKind.FAILED, "stopped"))).getOrThrow()
}

internal val EngineJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = true
    classDiscriminator = "type"
}

// The engine as typed calls: JNI here, a fake in tests.
interface EngineBackend {
    fun init(stateDir: String): Result<EngineInfo>
    fun locate(path: String): Result<Located>
    fun progressOf(path: String): Result<JournalRecord?>
    fun readsNew(): Long
    fun readsGet(id: Long): Pair<Long, Long>
    fun readsFree(id: Long)
    // Ends the open that counts into [id]; it fails.
    fun readsStop(id: Long) = Unit
    fun open(path: String, password: String?, reads: Long): Result<ArchiveInfo>

    // Reads a ZIP's names not marked UTF-8 as [names]; null lets the engine guess.
    fun openNamed(path: String, password: String?, names: String?, reads: Long): Result<ArchiveInfo> = open(path, password, reads)
    fun list(handle: Long, dir: String): Result<List<ArchiveEntry>>
    fun search(handle: Long, query: String, limit: Int): Result<List<ArchiveEntry>>
    fun close(handle: Long)
    fun plan(handle: Long, output: String, keepArchive: Boolean, keepFree: Long): Result<SpacePlan>
    fun start(request: TaskRequest, listener: NativeListener): Result<Long>
    // `[done, total, archive left, read, read total, running]`.
    fun progress(id: Long): LongArray
    fun stop(id: Long)
    fun free(id: Long)
    fun compressNew(): Long = 0L
    fun compressProgress(id: Long): Pair<Long, Long> = 0L to 0L
    fun compressStop(id: Long) = Unit
    fun compressFree(id: Long) = Unit
    // Gives the files a finished ZIP left out or did not delete, each with why.
    fun compressRun(requestJson: String, opId: Long): Result<List<String>> = Result.failure(UnsupportedOperationException("native compressor unavailable"))
    fun extractExtra(archive: String, outputDir: String, opId: Long, layer: Boolean = false): Result<String> = Result.failure(UnsupportedOperationException("native extractor unavailable"))
    // The complete files of a cut-off or damaged ZIP; the archive is only read.
    fun salvageZip(archive: String, outputDir: String, opId: Long): Result<Recovered> = Result.failure(UnsupportedOperationException("recovery unavailable"))
    // The compressed layer a file holds, by its contents; null when none.
    fun sniffLayer(path: String): Result<StreamLayer?> = Result.success(null)
    // Whether a file opens as an archive, by its contents.
    fun holdsArchive(path: String): Result<Boolean> = Result.success(false)
    // Only when it succeeds is the ZIP replaced; [opId] from compressNew() can stop it.
    fun editZip(archive: String, password: String?, changes: ZipChanges, opId: Long): Result<Boolean> = Result.failure(UnsupportedOperationException("editing unavailable"))
    fun lookInside(handle: Long, entryPath: String): Result<Inside> = Result.failure(UnsupportedOperationException("nested listing unavailable"))
    fun extractEntry(handle: Long, entryPath: String, destPath: String): Result<String> = Result.failure(UnsupportedOperationException("single-entry extraction unavailable"))
    // [opId] from compressNew() counts the bytes written and can stop it.
    fun extractSelected(handle: Long, picks: List<ArchivePick>, opId: Long = 0L): Result<Long> = Result.failure(UnsupportedOperationException("extraction unavailable"))
}

private val UNEXPLAINED = ErrorDetail("stoppedUnexplained")

// Reads `{"ok": ...}` or `{"error": {...}}`.
internal fun <T> decodeReply(json: String, ok: (JsonElement) -> T): Result<T> = runCatching {
    val root = EngineJson.parseToJsonElement(json).jsonObject
    val error = root["error"]
    if (error is JsonObject) {
        val kind = error["kind"]?.jsonPrimitive?.content ?: "failed"
        val given = error["message"]?.jsonPrimitive?.content
        val message = given ?: "The engine failed."
        val detail = (error["detail"] as? JsonObject)?.let { runCatching { EngineJson.decodeFromJsonElement(ErrorDetail.serializer(), it) }.getOrNull() }
            ?: UNEXPLAINED.takeIf { given == null }
        throw EngineException(ErrorKind.of(kind), message, detail)
    }
    ok(root["ok"] ?: throw EngineException(ErrorKind.of("failed"), "The engine gave no answer.", UNEXPLAINED))
}

internal fun <T> decodeReply(json: String, strategy: DeserializationStrategy<T>): Result<T> =
    decodeReply(json) { EngineJson.decodeFromJsonElement(strategy, it) }

class NativeEngineBackend : EngineBackend {
    override fun init(stateDir: String) =
        decodeReply(NativeBridge.init(stateDir), EngineInfo.serializer())

    override fun locate(path: String) =
        decodeReply(NativeBridge.locate(path), Located.serializer())

    override fun progressOf(path: String): Result<JournalRecord?> =
        decodeReply(NativeBridge.progressOf(path)) {
            if (it is JsonNull) null else EngineJson.decodeFromJsonElement(JournalRecord.serializer(), it)
        }

    override fun readsNew() = NativeBridge.readsNew()

    override fun readsGet(id: Long): Pair<Long, Long> {
        val v = NativeBridge.readsGet(id)
        return (v.getOrNull(0) ?: 0L) to (v.getOrNull(1) ?: 0L)
    }

    override fun readsFree(id: Long) = NativeBridge.readsFree(id)

    override fun readsStop(id: Long) = NativeBridge.readsStop(id)

    override fun open(path: String, password: String?, reads: Long) = openNamed(path, password, null, reads)

    override fun openNamed(path: String, password: String?, names: String?, reads: Long) =
        decodeReply(NativeBridge.open(path, password, names, reads), ArchiveInfo.serializer())

    override fun list(handle: Long, dir: String) =
        decodeReply(NativeBridge.list(handle, dir), ListSerializer(ArchiveEntry.serializer()))

    override fun search(handle: Long, query: String, limit: Int) =
        decodeReply(NativeBridge.search(handle, query, limit), ListSerializer(ArchiveEntry.serializer()))

    override fun close(handle: Long) = NativeBridge.close(handle)

    override fun plan(handle: Long, output: String, keepArchive: Boolean, keepFree: Long) =
        decodeReply(NativeBridge.plan(handle, output, keepArchive, keepFree), SpacePlan.serializer())

    override fun start(request: TaskRequest, listener: NativeListener): Result<Long> {
        val json = EngineJson.encodeToString(TaskRequest.serializer(), request)
        return decodeReply(NativeBridge.start(json, listener)) {
            it.jsonPrimitive.longOrNull ?: throw EngineException(ErrorKind.FAILED, "The engine did not start the task.", UNEXPLAINED)
        }
    }

    override fun progress(id: Long): LongArray = NativeBridge.progress(id)

    override fun stop(id: Long) = NativeBridge.stop(id)

    override fun free(id: Long) = NativeBridge.free(id)

    override fun compressNew() = NativeBridge.compressNew()

    override fun compressProgress(id: Long): Pair<Long, Long> {
        val v = NativeBridge.compressProgress(id)
        return (v.getOrNull(0) ?: 0L) to (v.getOrNull(1) ?: 0L)
    }

    override fun compressStop(id: Long) = NativeBridge.compressStop(id)

    override fun compressFree(id: Long) = NativeBridge.compressFree(id)

    override fun compressRun(requestJson: String, opId: Long): Result<List<String>> =
        decodeReply(NativeBridge.compressRun(requestJson, opId), ListSerializer(String.serializer()))

    override fun extractExtra(archive: String, outputDir: String, opId: Long, layer: Boolean): Result<String> =
        decodeReply(NativeBridge.extractExtra(archive, outputDir, opId, layer)) {
            it.jsonPrimitive.content
        }

    override fun salvageZip(archive: String, outputDir: String, opId: Long): Result<Recovered> =
        decodeReply(NativeBridge.salvageZip(archive, outputDir, opId)) { EngineJson.decodeFromJsonElement(Recovered.serializer(), it) }

    override fun sniffLayer(path: String): Result<StreamLayer?> =
        decodeReply(NativeBridge.sniffLayer(path)) {
            if (it is JsonNull) null else EngineJson.decodeFromJsonElement(StreamLayer.serializer(), it)
        }

    override fun holdsArchive(path: String): Result<Boolean> =
        decodeReply(NativeBridge.holdsArchive(path)) { it.jsonPrimitive.content == "true" }

    override fun editZip(archive: String, password: String?, changes: ZipChanges, opId: Long): Result<Boolean> =
        decodeReply(NativeBridge.editZip(archive, password, EngineJson.encodeToString(ZipChanges.serializer(), changes), opId)) { true }

    override fun lookInside(handle: Long, entryPath: String): Result<Inside> =
        decodeReply(NativeBridge.lookInside(handle, entryPath), Inside.serializer())

    override fun extractEntry(handle: Long, entryPath: String, destPath: String): Result<String> =
        decodeReply(NativeBridge.extractEntry(handle, entryPath, destPath)) {
            it.jsonPrimitive.content
        }

    override fun extractSelected(handle: Long, picks: List<ArchivePick>, opId: Long): Result<Long> {
        val json = EngineJson.encodeToString(ListSerializer(ArchivePick.serializer()), picks)
        return decodeReply(NativeBridge.extractSelected(handle, json, opId)) { it.jsonPrimitive.longOrNull ?: 0L }
    }
}
