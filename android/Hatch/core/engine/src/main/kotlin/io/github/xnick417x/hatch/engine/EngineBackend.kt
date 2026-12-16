package io.github.xnick417x.hatch.engine

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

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
    fun compressRun(requestJson: String, opId: Long): Result<Boolean> = Result.failure(UnsupportedOperationException("native compressor unavailable"))
    fun extractExtra(archive: String, outputDir: String, opId: Long, layer: Boolean = false): Result<String> = Result.failure(UnsupportedOperationException("native extractor unavailable"))
    // The complete files of a cut-off or damaged ZIP; the archive is only read.
    fun salvageZip(archive: String, outputDir: String): Result<Recovered> = Result.failure(UnsupportedOperationException("recovery unavailable"))
    // The compressed layer a file holds, by its contents; null when none.
    fun sniffLayer(path: String): Result<StreamLayer?> = Result.success(null)
    // Whether a file opens as an archive, by its contents.
    fun holdsArchive(path: String): Result<Boolean> = Result.success(false)
    fun extractEntry(handle: Long, entryPath: String, destPath: String): Result<String> = Result.failure(UnsupportedOperationException("single-entry extraction unavailable"))
    fun extractFolder(handle: Long, folderPath: String, destDir: String): Result<Long> = Result.failure(UnsupportedOperationException("folder extraction unavailable"))
    // [opId] from compressNew() counts the bytes written and can stop it.
    fun extractSelected(handle: Long, picks: List<ArchivePick>, opId: Long = 0L): Result<Long> = Result.failure(UnsupportedOperationException("extraction unavailable"))
}

// Reads `{"ok": ...}` or `{"error": {...}}`.
internal fun <T> decodeReply(json: String, ok: (JsonElement) -> T): Result<T> = runCatching {
    val root = EngineJson.parseToJsonElement(json).jsonObject
    val error = root["error"]
    if (error is JsonObject) {
        val kind = error["kind"]?.jsonPrimitive?.content ?: "failed"
        val message = error["message"]?.jsonPrimitive?.content ?: "The engine failed."
        val detail = (error["detail"] as? JsonObject)?.let { runCatching { EngineJson.decodeFromJsonElement(ErrorDetail.serializer(), it) }.getOrNull() }
        throw EngineException(ErrorKind.of(kind), message, detail)
    }
    ok(root["ok"] ?: throw EngineException(ErrorKind.of("failed"), "The engine gave no answer."))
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
            it.jsonPrimitive.longOrNull ?: throw EngineException(ErrorKind.FAILED, "The engine did not start the task.")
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

    override fun compressRun(requestJson: String, opId: Long): Result<Boolean> =
        decodeReply(NativeBridge.compressRun(requestJson, opId)) { true }

    override fun extractExtra(archive: String, outputDir: String, opId: Long, layer: Boolean): Result<String> =
        decodeReply(NativeBridge.extractExtra(archive, outputDir, opId, layer)) {
            it.jsonPrimitive.content
        }

    override fun salvageZip(archive: String, outputDir: String): Result<Recovered> =
        decodeReply(NativeBridge.salvageZip(archive, outputDir)) { EngineJson.decodeFromJsonElement(Recovered.serializer(), it) }

    override fun sniffLayer(path: String): Result<StreamLayer?> =
        decodeReply(NativeBridge.sniffLayer(path)) {
            if (it is JsonNull) null else EngineJson.decodeFromJsonElement(StreamLayer.serializer(), it)
        }

    override fun holdsArchive(path: String): Result<Boolean> =
        decodeReply(NativeBridge.holdsArchive(path)) { it.jsonPrimitive.content == "true" }

    override fun extractEntry(handle: Long, entryPath: String, destPath: String): Result<String> =
        decodeReply(NativeBridge.extractEntry(handle, entryPath, destPath)) {
            it.jsonPrimitive.content
        }

    override fun extractFolder(handle: Long, folderPath: String, destDir: String): Result<Long> =
        decodeReply(NativeBridge.extractFolder(handle, folderPath, destDir)) {
            it.jsonPrimitive.longOrNull ?: 0L
        }

    override fun extractSelected(handle: Long, picks: List<ArchivePick>, opId: Long): Result<Long> {
        val json = EngineJson.encodeToString(ListSerializer(ArchivePick.serializer()), picks)
        return decodeReply(NativeBridge.extractSelected(handle, json, opId)) { it.jsonPrimitive.longOrNull ?: 0L }
    }
}
