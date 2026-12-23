package io.github.xnick417x.hatch.engine

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtractWholeTest {
    private val root = Files.createTempDirectory("whole").toFile()
    private val zip = File(root, "a.zip").apply { writeText("zip") }
    private val journal = File(Archives.journalOf(zip.path))

    @After
    fun clean() {
        root.deleteRecursively()
    }

    private class Backend(private val stopped: MutableList<Long> = mutableListOf(), private val steps: (NativeListener, () -> Boolean) -> Unit) : EngineBackend {
        override fun init(stateDir: String) = Result.success(EngineInfo("test", false))
        override fun locate(path: String) = Result.success(Located(path, false, "$path.hatchzip", path.removeSuffix(".zip")))
        override fun progressOf(path: String): Result<JournalRecord?> = Result.success(null)
        override fun readsNew() = 0L
        override fun readsGet(id: Long) = 0L to 0L
        override fun readsFree(id: Long) = Unit
        override fun open(path: String, password: String?, reads: Long): Result<ArchiveInfo> = Result.failure(IllegalStateException())
        override fun list(handle: Long, dir: String): Result<List<ArchiveEntry>> = Result.success(emptyList())
        override fun search(handle: Long, query: String, limit: Int): Result<List<ArchiveEntry>> = Result.success(emptyList())
        override fun close(handle: Long) = Unit
        override fun plan(handle: Long, output: String, keepArchive: Boolean, keepFree: Long): Result<SpacePlan> = Result.failure(IllegalStateException())
        override fun start(request: TaskRequest, listener: NativeListener): Result<Long> {
            Thread {
                steps(listener) { synchronized(stopped) { stopped.isNotEmpty() } }
                listener.onFinished()
            }.start()
            return Result.success(1L)
        }
        override fun progress(id: Long) = longArrayOf(5, 10, 0, 0, 0, 0)
        override fun stop(id: Long) {
            synchronized(stopped) { stopped += id }
        }
        override fun free(id: Long) = Unit
    }

    private val request = TaskRequest.Extract(zip.path, File(root, "out").path, 0, false, true, null, false)

    @Test
    fun aFinishedRunReturns() = runBlocking<Unit> {
        Backend { l, _ -> l.onUpdate("""{"type":"extracted","output":"/out","keep":true}""") }.extractWhole(request) { _, _ -> }
    }

    @Test
    fun aLockedArchiveSaysItNeedsAPassword() = runBlocking<Unit> {
        val backend = Backend { l, _ ->
            l.askPassword(false)
            l.onUpdate("""{"type":"failed","message":"gave up","resumable":false}""")
        }
        val e = runCatching { backend.extractWhole(request) { _, _ -> } }.exceptionOrNull() as EngineException
        assertEquals("passwordNeeded", e.detail?.code)
    }

    @Test
    fun aCancelledRunStopsTheEngineAndLeavesNoProgressFiles() = runBlocking<Unit> {
        val backend = Backend { _, stopped ->
            journal.writeText("half")
            while (!stopped()) Thread.sleep(5)
        }
        val job = launch(kotlinx.coroutines.Dispatchers.IO) { backend.extractWhole(request) { _, _ -> } }
        while (!journal.exists()) delay(5)
        job.cancel()
        job.join()
        assertFalse(journal.exists())
        assertTrue(zip.exists())
    }
}
