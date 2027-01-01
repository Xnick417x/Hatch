package io.github.xnick417x.hatch.engine

import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// The queue against a scripted engine, each task on its own thread.
class TaskRepositoryTest {
    private class Script(val steps: (NativeListener, FakeBackend, Long) -> Unit)

    private class FakeBackend : EngineBackend {
        val scripts = ConcurrentHashMap<String, Script>()
        val started = CopyOnWriteArrayList<TaskRequest>()
        val stopped = ConcurrentHashMap.newKeySet<Long>()
        val journals = ConcurrentHashMap<String, JournalRecord>()
        private val ids = AtomicLong(1)
        var failStart = false

        override fun init(stateDir: String) = Result.success(EngineInfo("test", false))
        override fun locate(path: String) = Result.success(Located(path, false, "$path.hatchzip", path.removeSuffix(".zip")))
        override fun progressOf(path: String): Result<JournalRecord?> = Result.success(journals[path])
        override fun readsNew() = 0L
        override fun readsGet(id: Long) = 0L to 0L
        override fun readsFree(id: Long) = Unit
        override fun open(path: String, password: String?, reads: Long): Result<ArchiveInfo> = Result.failure(IllegalStateException())
        override fun list(handle: Long, dir: String): Result<List<ArchiveEntry>> = Result.success(emptyList())
        override fun search(handle: Long, query: String, limit: Int): Result<List<ArchiveEntry>> = Result.success(emptyList())
        override fun close(handle: Long) = Unit
        override fun plan(handle: Long, output: String, keepArchive: Boolean, keepFree: Long): Result<SpacePlan> = Result.failure(IllegalStateException())

        override fun start(request: TaskRequest, listener: NativeListener): Result<Long> {
            if (failStart) return Result.failure(EngineException(ErrorKind.FAILED, "could not start"))
            started += request
            val id = ids.getAndIncrement()
            val script = scripts[request.archive] ?: Script { l, _, _ -> l.onUpdate("""{"type":"extracted","output":"/out","keep":false}""") }
            Thread {
                script.steps(listener, this, id)
                listener.onFinished()
            }.start()
            return Result.success(id)
        }

        @Volatile var counters = longArrayOf(10, 10, 0, 0, 0, 0)
        override fun progress(id: Long) = counters
        override fun stop(id: Long) {
            stopped += id
        }
        override fun free(id: Long) = Unit
    }

    private fun extract(archive: String, password: String? = null, output: String? = "/out") =
        TaskRequest.Extract(archive, output, 0, false, false, password, output == null)

    private suspend fun TaskRepository.awaitDone(id: Long): TaskState = withTimeout(10_000) {
        tasks.first { list -> list.any { it.id == id && !it.phase.isActive } }.first { it.id == id }
    }

    @Test
    fun tasksRunOneAfterAnotherInOrder() = runBlocking<Unit> {
        val backend = FakeBackend()
        val repo = EngineTaskRepository(backend, stateFile = null)
        val a = repo.submit(extract("/a.zip"), "a.zip")
        val b = repo.submit(extract("/b.zip"), "b.zip")
        assertEquals(TaskPhase.EXTRACTED, repo.awaitDone(a).phase)
        assertEquals(TaskPhase.EXTRACTED, repo.awaitDone(b).phase)
        assertEquals(listOf("/a.zip", "/b.zip"), backend.started.map { it.archive })
    }

    @Test
    fun aPausedRunThatKeepsNoProgressSaysContinueStartsOver() = runBlocking<Unit> {
        val backend = FakeBackend()
        backend.scripts["/a.rar"] = Script { l, _, _ -> l.onUpdate("""{"type":"working","output":"/out","keep":true,"block":0,"saves":false}"""); l.onUpdate("""{"type":"paused"}""") }
        backend.scripts["/b.zip"] = Script { l, _, _ -> l.onUpdate("""{"type":"working","output":"/out","keep":true,"block":0}"""); l.onUpdate("""{"type":"paused"}""") }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val unsaved = repo.awaitDone(repo.submit(extract("/a.rar"), "a.rar"))
        assertEquals(TaskPhase.PAUSED, unsaved.phase)
        assertTrue(unsaved.nothingSaved)
        val saved = repo.awaitDone(repo.submit(extract("/b.zip"), "b.zip"))
        assertEquals(TaskPhase.PAUSED, saved.phase)
        assertTrue(saved.savesProgress)
    }

    @Test
    fun theStepShowsOnlyWhileNoBytesComeOut() = runBlocking<Unit> {
        val backend = FakeBackend()
        val end = CountDownLatch(1)
        backend.counters = longArrayOf(5, 10, 0, 0, 0, 1, 0, 0, 3)
        backend.scripts["/a.zip"] = Script { l, _, _ ->
            l.onUpdate("""{"type":"working","output":"/out","keep":false,"block":0}""")
            end.await(10, TimeUnit.SECONDS)
            l.onUpdate("""{"type":"extracted","output":"/out","keep":false}""")
        }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val id = repo.submit(extract("/a.zip"), "a.zip")
        suspend fun until(step: EngineStep?) = withTimeout(5_000) {
            repo.tasks.first { list -> list.any { it.id == id && it.phase == TaskPhase.WORKING && it.bytesDone > 0 && it.step == step } }
        }
        until(null)
        until(EngineStep.WRITING_OUT)
        // Bytes come out again, so the speed is back.
        backend.counters = longArrayOf(6, 10, 0, 0, 0, 1, 0, 0, 3)
        until(null)
        // A run that reports no step shows none, however long it stands still.
        backend.counters = longArrayOf(7, 10, 0, 0, 0, 1, 0, 0, 0)
        Thread.sleep(1_600)
        assertNull(repo.tasks.value.first { it.id == id }.step)
        end.countDown()
        assertNull(repo.awaitDone(id).step)
    }

    @Test
    fun anArchiveAlreadyQueuedIsNotQueuedTwice() = runBlocking<Unit> {
        val backend = FakeBackend()
        backend.scripts["/a.zip"] = Script { l, _, _ -> Thread.sleep(300); l.onUpdate("""{"type":"extracted","output":"/out","keep":false}""") }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val first = repo.submit(extract("/a.zip"), "a.zip")
        val again = repo.submit(extract("/a.zip"), "a.zip")
        assertEquals(first, again)
        repo.awaitDone(first)
        assertEquals(1, backend.started.size)
    }

    @Test
    fun aQueuedTaskCanBeTakenOffTheQueue() = runBlocking<Unit> {
        val backend = FakeBackend()
        backend.scripts["/a.zip"] = Script { l, _, _ -> Thread.sleep(400); l.onUpdate("""{"type":"extracted","output":"/out","keep":false}""") }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val a = repo.submit(extract("/a.zip"), "a.zip")
        val b = repo.submit(extract("/b.zip"), "b.zip")
        repo.pause(b)
        repo.awaitDone(a)
        assertEquals(TaskPhase.CANCELLED, repo.tasks.value.first { it.id == b }.phase)
        assertEquals(listOf("/a.zip"), backend.started.map { it.archive })
    }

    @Test
    fun pausingAskesTheEngineToStopAndEndsPaused() = runBlocking<Unit> {
        val backend = FakeBackend()
        backend.scripts["/a.zip"] = Script { l, b, id ->
            l.onUpdate("""{"type":"working","output":"/out","keep":false}""")
            // As the engine does once a batch is committed: the journal exists.
            b.journals["/a.zip"] = JournalRecord("/out", false, 100, "zip")
            while (id !in b.stopped) Thread.sleep(10)
            l.onUpdate("""{"type":"paused"}""")
        }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val a = repo.submit(extract("/a.zip"), "a.zip")
        withTimeout(5_000) { repo.tasks.first { l -> l.any { it.id == a && it.phase == TaskPhase.WORKING } } }
        repo.pause(a)
        val done = repo.awaitDone(a)
        assertEquals(TaskPhase.PAUSED, done.phase)
        assertTrue(done.resumable)
        assertTrue(done.canResume)
    }

    @Test
    fun anotherAppsFileGetsAFileNumberAsItStartsOrSaysItIsOutOfReach() = runBlocking<Unit> {
        val backend = FakeBackend()
        val repo = EngineTaskRepository(backend, stateFile = null)
        val link = "content://downloads/1"
        repo.openHeld = { if (it == link) 42 else null }
        val held = extract(link).copy(heldName = "game.zip")
        repo.awaitDone(repo.submit(held, "game.zip"))
        val sent = backend.started.single() as TaskRequest.Extract
        assertEquals(42, sent.heldFd)
        assertEquals("game.zip", sent.heldName)
        assertEquals("the number is not kept for a rerun", null, (repo.tasks.value.single().request as TaskRequest.Extract).heldFd)

        val gone = repo.awaitDone(repo.submit(extract("content://other/2"), "other.zip"))
        assertEquals(TaskPhase.FAILED, gone.phase)
        assertEquals("heldGone", gone.detail?.code)
        assertEquals("nothing reaches the engine", 1, backend.started.size)
    }

    @Test
    fun onlyWholeArchivesAreReadFromAnotherAppsFile() {
        assertTrue(Archives.canHold("game.zip"))
        assertTrue(Archives.canHold("game.tar.xz"))
        assertFalse(Archives.canHold("game.7z.001"))
        assertFalse(Archives.canHold("game.part1.rar"))
        assertFalse(Archives.canHold("game.tar.lz4"))
        assertFalse(Archives.canHold("notes.txt"))
    }

    @Test
    fun oneCompressedFileGoesToTheEngineAndOnlyLz4ToTheHelper() {
        assertTrue(Archives.isSingleStream("disk.img.xz"))
        assertTrue(Archives.isSingleStream("dump.sql.GZ"))
        assertFalse(Archives.isSingleStream("game.tar.xz"))
        assertFalse(Archives.isSingleStream("game.tgz"))
        assertFalse(Archives.isExtraArchive("disk.img.zst"))
        assertTrue(Archives.isExtraArchive("disk.img.lz4"))
        assertTrue(Archives.isExtraArchive("game.tar.lz4"))
    }

    @Test
    fun aFullDiskShowsWhatToFreeUntilTheRunGoesOn() = runBlocking<Unit> {
        val backend = FakeBackend()
        val freed = java.util.concurrent.CountDownLatch(1)
        backend.scripts["/a.zip"] = Script { l, _, _ ->
            l.onUpdate("""{"type":"working","output":"/out","keep":false}""")
            l.onUpdate("""{"type":"waitingForSpace","missing":5000}""")
            freed.await()
            l.onUpdate("""{"type":"working","output":"/out","keep":false}""")
            l.onUpdate("""{"type":"extracted","output":"/out","keep":false}""")
        }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val a = repo.submit(extract("/a.zip"), "a.zip")
        val waiting = withTimeout(5_000) { repo.tasks.first { l -> l.any { it.id == a && it.waitingFor != null } } }.first { it.id == a }
        assertEquals(5000L, waiting.waitingFor)
        assertEquals(TaskPhase.WORKING, waiting.phase)
        freed.countDown()
        val done = repo.awaitDone(a)
        assertEquals(TaskPhase.EXTRACTED, done.phase)
        assertEquals(null, done.waitingFor)
    }

    @Test
    fun aPasswordIsAskedForAndKeptForTheRunOnly() = runBlocking<Unit> {
        val backend = FakeBackend()
        backend.scripts["/s.zip"] = Script { l, _, _ ->
            val p = l.askPassword(false)
            if (p == "secret") {
                l.onUpdate("""{"type":"unlocked","password":"secret"}""")
                l.onUpdate("""{"type":"extracted","output":"/out","keep":false}""")
            } else {
                l.onUpdate("""{"type":"failed","message":"Extraction cancelled. The archive was not modified.","resumable":false}""")
            }
        }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val id = repo.submit(extract("/s.zip"), "s.zip")
        val prompt = withTimeout(5_000) { repo.prompt.first { it != null } } as TaskPrompt.Password
        assertEquals(id, prompt.taskId)
        assertFalse(prompt.wrong)
        repo.answerPassword(id, "secret")
        val done = repo.awaitDone(id)
        assertEquals(TaskPhase.EXTRACTED, done.phase)
        // Finished: the password isn't kept in memory any longer.
        assertNull((done.request as TaskRequest.Extract).password)
        assertNull(repo.prompt.value)
    }

    @Test
    fun pausingWhileAQuestionWaitsAnswersItWithGivingUp() = runBlocking<Unit> {
        val backend = FakeBackend()
        backend.scripts["/s.zip"] = Script { l, _, _ ->
            val p = l.askPassword(false)
            assertNull(p)
            l.onUpdate("""{"type":"failed","message":"Extraction cancelled. The archive was not modified.","resumable":false}""")
        }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val id = repo.submit(extract("/s.zip"), "s.zip")
        withTimeout(5_000) { repo.prompt.first { it != null } }
        repo.pause(id)
        val done = repo.awaitDone(id)
        assertEquals(TaskPhase.PAUSED, done.phase)
    }

    @Test
    fun aTaskThatCouldNotStartFails() = runBlocking<Unit> {
        val backend = FakeBackend().apply { failStart = true }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val id = repo.submit(extract("/a.zip"), "a.zip")
        val done = repo.awaitDone(id)
        assertEquals(TaskPhase.FAILED, done.phase)
        assertEquals("could not start", done.message)
    }

    @Test
    fun interruptedExtractionsComeBackAfterARestartWithoutPasswords() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("tasks").toFile()
        val state = File(dir, "tasks.json")
        val backend = FakeBackend()
        backend.scripts["/a.zip"] = Script { l, b, id ->
            l.onUpdate("""{"type":"working","output":"/out","keep":false}""")
            b.journals["/a.zip"] = JournalRecord("/out", false, 100, "zip")
            while (id !in b.stopped) Thread.sleep(10)
            l.onUpdate("""{"type":"paused"}""")
        }
        val repo = EngineTaskRepository(backend, stateFile = state)
        val id = repo.submit(extract("/a.zip", password = "secret"), "a.zip")
        withTimeout(5_000) { repo.tasks.first { l -> l.any { it.id == id && it.phase == TaskPhase.WORKING } } }
        repo.pause(id)
        repo.awaitDone(id)
        // Saving runs in the background.
        withTimeout(5_000) { while (!state.exists() || !state.readText().contains("/a.zip")) kotlinx.coroutines.delay(20) }
        assertFalse("passwords are never saved", state.readText().contains("secret"))

        val again = EngineTaskRepository(backend, stateFile = state)
        val restored = withTimeout(5_000) { again.tasks.first { it.isNotEmpty() } }.single()
        assertEquals(TaskPhase.PAUSED, restored.phase)
        assertTrue(restored.interrupted)
        assertFalse(restored.nothingSaved)
        assertEquals("/out", restored.output)

        // Stopped before the engine saved anything.
        backend.journals["/a.zip"] = JournalRecord("/out", false, 100, "zip", saved = false)
        val fresh = EngineTaskRepository(backend, stateFile = state)
        assertTrue(withTimeout(5_000) { fresh.tasks.first { it.isNotEmpty() } }.single().nothingSaved)
        dir.deleteRecursively()
    }

    @Test
    fun aSavedTaskWhoseJournalIsGoneIsDropped() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("tasks").toFile()
        val state = File(dir, "tasks.json")
        state.writeText("""[{"request":{"type":"extract","archive":"/gone.zip","output":"/out","keepFree":0,"verifyFirst":false,"keepArchive":false,"password":null,"here":false},"name":"gone.zip"}]""")
        val repo = EngineTaskRepository(FakeBackend(), stateFile = state)
        kotlinx.coroutines.delay(300)
        assertTrue(repo.tasks.value.isEmpty())
        dir.deleteRecursively()
    }

    @Test
    fun tasksWithDisjointOutputsRunInParallel() = runBlocking<Unit> {
        val backend = FakeBackend()
        val bothStarted = CountDownLatch(2)
        val ranTogether = AtomicBoolean(false)
        val parallelScript = Script { l, _, _ ->
            bothStarted.countDown()
            if (bothStarted.await(5, TimeUnit.SECONDS)) ranTogether.set(true)
            l.onUpdate("""{"type":"extracted","output":"/out","keep":false}""")
        }
        backend.scripts["/a.zip"] = parallelScript
        backend.scripts["/b.zip"] = parallelScript
        val repo = EngineTaskRepository(backend, stateFile = null)
        val a = repo.submit(extract("/a.zip", output = "/out-a"), "a.zip")
        val b = repo.submit(extract("/b.zip", output = "/out-b"), "b.zip")
        assertEquals(TaskPhase.EXTRACTED, repo.awaitDone(a).phase)
        assertEquals(TaskPhase.EXTRACTED, repo.awaitDone(b).phase)
        assertTrue("disjoint extractions should run concurrently", ranTogether.get())
    }

    @Test
    fun archivesMergedIntoTheirOwnFolderTakeTurns() = runBlocking<Unit> {
        val backend = FakeBackend()
        val end = CountDownLatch(1)
        backend.scripts["/dir/a.zip"] = Script { l, _, _ ->
            end.await(10, TimeUnit.SECONDS)
            l.onUpdate("""{"type":"extracted","output":"/dir","keep":false}""")
        }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val a = repo.submit(extract("/dir/a.zip", output = "/dir").copy(merge = true), "a.zip")
        val b = repo.submit(extract("/dir/b.zip", output = "/dir").copy(merge = true), "b.zip")
        // Something else is not held up, and by then b.zip had its chance to start.
        repo.awaitDone(repo.submit(extract("/other/c.zip", output = "/other"), "c.zip"))
        assertEquals(listOf("/dir/a.zip", "/other/c.zip"), backend.started.map { it.archive })
        end.countDown()
        assertEquals(TaskPhase.EXTRACTED, repo.awaitDone(a).phase)
        assertEquals(TaskPhase.EXTRACTED, repo.awaitDone(b).phase)
        assertEquals("/dir/b.zip", backend.started.last().archive)
    }

    @Test
    fun concurrentPasswordPromptsSerializeCleanly() = runBlocking<Unit> {
        val backend = FakeBackend()
        backend.scripts["/a.zip"] = Script { l, _, _ ->
            val pw = l.askPassword(false)
            assertEquals("pw-a", pw)
            l.onUpdate("""{"type":"extracted","output":"/out-a","keep":false}""")
        }
        backend.scripts["/b.zip"] = Script { l, _, _ ->
            val pw = l.askPassword(false)
            assertEquals("pw-b", pw)
            l.onUpdate("""{"type":"extracted","output":"/out-b","keep":false}""")
        }
        val repo = EngineTaskRepository(backend, stateFile = null)
        val a = repo.submit(extract("/a.zip", output = "/out-a"), "a.zip")
        val b = repo.submit(extract("/b.zip", output = "/out-b"), "b.zip")
        val first = withTimeout(5_000) { repo.prompt.first { it != null } } as TaskPrompt.Password
        repo.answerPassword(first.taskId, if (first.taskId == a) "pw-a" else "pw-b")
        val second = withTimeout(5_000) { repo.prompt.first { it != null && it.taskId != first.taskId } } as TaskPrompt.Password
        repo.answerPassword(second.taskId, if (second.taskId == a) "pw-a" else "pw-b")
        assertEquals(TaskPhase.EXTRACTED, repo.awaitDone(a).phase)
        assertEquals(TaskPhase.EXTRACTED, repo.awaitDone(b).phase)
        assertNull(repo.prompt.value)
    }
}
