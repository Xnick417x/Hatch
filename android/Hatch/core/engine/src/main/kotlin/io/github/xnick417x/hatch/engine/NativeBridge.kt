package io.github.xnick417x.hatch.engine

// JNI functions from lib.rs; failures return JSON errors.
internal object NativeBridge {
    init {
        System.loadLibrary("hatch_android")
    }

    @JvmStatic external fun init(stateDir: String): String
    @JvmStatic external fun locate(path: String): String
    @JvmStatic external fun progressOf(path: String): String
    @JvmStatic external fun readsNew(): Long
    @JvmStatic external fun readsGet(id: Long): LongArray
    @JvmStatic external fun readsFree(id: Long)
    @JvmStatic external fun readsStop(id: Long)
    @JvmStatic external fun open(path: String, password: String?, names: String?, reads: Long): String
    @JvmStatic external fun list(handle: Long, dir: String): String
    @JvmStatic external fun search(handle: Long, query: String, limit: Int): String
    @JvmStatic external fun close(handle: Long)
    @JvmStatic external fun plan(handle: Long, output: String, keepArchive: Boolean, keepFree: Long): String
    @JvmStatic external fun start(request: String, listener: NativeListener): String
    @JvmStatic external fun progress(id: Long): LongArray
    @JvmStatic external fun stop(id: Long)
    @JvmStatic external fun free(id: Long)
    @JvmStatic external fun compressNew(): Long
    @JvmStatic external fun compressProgress(id: Long): LongArray
    @JvmStatic external fun compressStop(id: Long)
    @JvmStatic external fun compressFree(id: Long)
    @JvmStatic external fun compressRun(request: String, opId: Long): String
    @JvmStatic external fun extractExtra(archive: String, outputDir: String, opId: Long, layer: Boolean): String
    @JvmStatic external fun sniffLayer(path: String): String
    @JvmStatic external fun holdsArchive(path: String): String
    @JvmStatic external fun salvageZip(archive: String, outputDir: String, opId: Long): String
    @JvmStatic external fun editZip(archive: String, password: String?, changes: String, opId: Long): String
    @JvmStatic external fun lookInside(handle: Long, entryPath: String): String
    @JvmStatic external fun extractEntry(handle: Long, entryPath: String, destPath: String): String
    @JvmStatic external fun extractSelected(handle: Long, picks: String, opId: Long): String
}

// Called on the task's thread; may block for an answer.
interface NativeListener {
    fun onUpdate(json: String)
    fun askPassword(wrong: Boolean): String?
    fun confirmReplace(json: String): String?
    fun onFinished()
}
