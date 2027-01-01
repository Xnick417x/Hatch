package io.github.xnick417x.hatch.files

import io.github.xnick417x.hatch.engine.ArchiveEntry
import io.github.xnick417x.hatch.engine.ArchiveInfo
import io.github.xnick417x.hatch.engine.ArchivePick
import io.github.xnick417x.hatch.engine.EngineBackend
import io.github.xnick417x.hatch.engine.EngineInfo
import io.github.xnick417x.hatch.engine.JournalRecord
import io.github.xnick417x.hatch.engine.Located
import io.github.xnick417x.hatch.engine.NativeListener
import io.github.xnick417x.hatch.engine.Recovered
import io.github.xnick417x.hatch.engine.ZipChanges
import io.github.xnick417x.hatch.engine.SpacePlan
import io.github.xnick417x.hatch.engine.TaskRequest
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class OperationsTest {
    private lateinit var root: File
    private var free = Long.MAX_VALUE

    private class OneVolume(private val path: String) : VolumeRepository {
        override val volumes: StateFlow<List<Volume>> = MutableStateFlow(
            listOf(Volume("v", "Test", path, VolumeKind.INTERNAL, 1L shl 40, 1L shl 40, true, false, false)),
        )
        override fun refresh() = Unit
        override fun volumeOf(path: String) = volumes.value.firstOrNull { path == it.path || path.startsWith(it.path + File.separator) || path.startsWith(it.path + "/") }
        override fun standardFolders() = emptyList<StandardFolder>()
    }

    private lateinit var trash: TrashRepository
    private lateinit var ops: LocalOperationsRepository

    @Before
    fun setUp() {
        root = Files.createTempDirectory("ops").toFile().canonicalFile
        trash = TrashRepository(OneVolume(root.path))
        ops = LocalOperationsRepository(trash, freeSpace = { free })
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun file(rel: String, text: String = rel): File =
        File(root, rel).apply { parentFile?.mkdirs(); writeText(text) }

    private fun dir(rel: String): File = File(root, rel).apply { mkdirs() }

    private suspend fun run(op: FileOperation, answer: ((Conflict) -> Pair<ConflictChoice, Boolean>)? = null): OperationState {
        val id = ops.enqueue(op)
        return withTimeout(10_000) {
            while (true) {
                val s = ops.operations.value.first { it.id == id }
                if (s.status == OperationStatus.WAITING && answer != null) {
                    val (c, all) = answer(s.conflict!!)
                    ops.resolve(id, c, all)
                    // Wait for the answer to land before looking again.
                    ops.operations.first { l -> l.first { it.id == id }.status != OperationStatus.WAITING || l.first { it.id == id }.conflict != s.conflict }
                }
                if (!s.isActive) return@withTimeout s
                kotlinx.coroutines.delay(10)
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }
    }

    @Test
    fun copiesFilesAndFoldersWithTheirContents() = runBlocking<Unit> {
        val a = file("src/a.txt", "alpha")
        file("src/folder/b.txt", "beta")
        file("src/folder/deep/c.bin", "x".repeat(100_000))
        val dest = dir("dest")
        val s = run(FileOperation.Copy(listOf(a.path, File(root, "src/folder").path), dest.path))
        assertEquals(s.message, OperationStatus.DONE, s.status)
        assertEquals("alpha", File(dest, "a.txt").readText())
        assertEquals("beta", File(dest, "folder/b.txt").readText())
        assertEquals(100_000, File(dest, "folder/deep/c.bin").length())
        assertTrue("sources stay", a.exists())
        assertFalse("no temporary files are left", dest.walkTopDown().any { it.name.endsWith(".hatch-copy") })
    }

    @Test
    fun aFolderCannotBePastedInsideItself() = runBlocking<Unit> {
        val folder = dir("folder")
        val inside = dir("folder/inner")
        for (op in listOf(FileOperation.Copy(listOf(folder.path), inside.path), FileOperation.Move(listOf(folder.path), folder.path))) {
            val s = run(op)
            assertEquals(OperationStatus.FAILED, s.status)
            assertTrue(s.message, s.message!!.contains("${R.string.files_err_inside_itself} "))
        }
        assertTrue(inside.exists())
    }

    @Test
    fun movingWithinAVolumeRenames() = runBlocking<Unit> {
        val a = file("a.txt", "alpha")
        val dest = dir("dest")
        val s = run(FileOperation.Move(listOf(a.path), dest.path))
        assertEquals(OperationStatus.DONE, s.status)
        assertFalse(a.exists())
        assertEquals("alpha", File(dest, "a.txt").readText())
    }

    @Test
    fun conflictsAreAskedAboutAndEachChoiceIsHonoured() = runBlocking<Unit> {
        val src = dir("src")
        file("src/keep.txt", "new keep")
        file("src/skip.txt", "new skip")
        file("src/both.txt", "new both")
        val dest = dir("dest")
        file("dest/keep.txt", "old keep")
        file("dest/skip.txt", "old skip")
        file("dest/both.txt", "old both")
        val asked = mutableListOf<String>()
        val s = run(FileOperation.Copy(src.listFiles()!!.map { it.path }.sorted(), dest.path)) { c ->
            asked += File(c.target).name
            when (File(c.target).name) {
                "keep.txt" -> ConflictChoice.REPLACE to false
                "skip.txt" -> ConflictChoice.SKIP to false
                else -> ConflictChoice.KEEP_BOTH to false
            }
        }
        assertEquals(OperationStatus.DONE, s.status)
        assertEquals(listOf("both.txt", "keep.txt", "skip.txt"), asked)
        assertEquals("new keep", File(dest, "keep.txt").readText())
        assertEquals("old skip", File(dest, "skip.txt").readText())
        assertEquals("old both", File(dest, "both.txt").readText())
        assertEquals("new both", File(dest, "both (2).txt").readText())
        assertEquals(1, s.skipped)
    }

    @Test
    fun applyToAllAnswersTheRestWithoutAsking() = runBlocking<Unit> {
        val src = dir("src")
        (1..5).forEach { file("src/f$it.txt", "new") }
        val dest = dir("dest")
        (1..5).forEach { file("dest/f$it.txt", "old") }
        var asked = 0
        val s = run(FileOperation.Copy(src.listFiles()!!.map { it.path }, dest.path)) {
            asked++
            ConflictChoice.SKIP to true
        }
        assertEquals(OperationStatus.DONE, s.status)
        assertEquals(1, asked)
        assertTrue((1..5).all { File(dest, "f$it.txt").readText() == "old" })
    }

    @Test
    fun foldersMergeWhenReplaced() = runBlocking<Unit> {
        file("src/shared/new.txt", "new")
        file("dest/shared/old.txt", "old")
        val s = run(FileOperation.Copy(listOf(File(root, "src/shared").path), File(root, "dest").path)) { ConflictChoice.REPLACE to false }
        assertEquals(OperationStatus.DONE, s.status)
        assertTrue(File(root, "dest/shared/new.txt").exists())
        assertTrue(File(root, "dest/shared/old.txt").exists())
    }

    @Test
    fun notEnoughSpaceCopiesNothing() = runBlocking<Unit> {
        free = 10
        val a = file("a.txt", "more than ten bytes")
        val dest = dir("dest")
        val s = run(FileOperation.Copy(listOf(a.path), dest.path))
        assertEquals(OperationStatus.FAILED, s.status)
        assertTrue(s.message, s.message!!.startsWith("${R.string.files_err_no_space} "))
        assertTrue(dest.listFiles()!!.isEmpty())
    }

    @Test
    fun deletingAHalfExtractedArchiveTakesItsProgressFilesAlong() = runBlocking<Unit> {
        val zip = file("game.zip")
        val journal = file("game.zip.hatchzip")
        val tail = file("game.zip.hatchzip-tail")
        val s = run(FileOperation.Delete(listOf(zip.path)))
        assertEquals(OperationStatus.DONE, s.status)
        assertFalse(zip.exists() || journal.exists() || tail.exists())
    }

    @Test
    fun aLinkIsCopiedAsALinkWhereTheStorageHoldsThem() = runBlocking<Unit> {
        val real = file("lib/real.so", "library")
        val link = File(root, "src/libm.so").apply { parentFile?.mkdirs() }
        Files.createSymbolicLink(link.toPath(), real.toPath())
        val old = file("dest/libm.so", "old")
        val s = run(FileOperation.Copy(listOf(link.path), old.parent!!)) { ConflictChoice.REPLACE to false }
        assertEquals(s.errors.toString(), OperationStatus.DONE, s.status)
        assertEquals(real.toPath(), Files.readSymbolicLink(old.toPath()))
        assertEquals(listOf("libm.so"), old.parentFile!!.list()!!.toList())
    }

    @Test
    fun aLinkBecomesTheRealFileWhereTheStorageHoldsNone() = runBlocking<Unit> {
        ops = LocalOperationsRepository(trash, freeSpace = { free }, makeLink = { _, _ -> throw java.io.IOException("no links") })
        val real = file("lib/real.so", "library")
        val link = File(root, "src/libm.so").apply { parentFile?.mkdirs() }
        Files.createSymbolicLink(link.toPath(), real.toPath())
        val dest = dir("dest")
        val copied = File(dest, "libm.so")
        val s = run(FileOperation.Copy(listOf(link.path), dest.path))
        assertEquals(s.errors.toString(), OperationStatus.DONE, s.status)
        assertFalse(Files.isSymbolicLink(copied.toPath()))
        assertEquals("library", copied.readText())
        copied.writeText("old")
        assertEquals(OperationStatus.DONE, run(FileOperation.Copy(listOf(link.path), dest.path)) { ConflictChoice.REPLACE to false }.status)
        assertEquals("library", copied.readText())
        assertEquals("library", real.readText())
        assertEquals(listOf("libm.so"), dest.list()!!.toList())
    }

    @Test
    fun aRefusedFolderLinkLeavesTheFileInItsPlace() = runBlocking<Unit> {
        ops = LocalOperationsRepository(trash, freeSpace = { free }, makeLink = { _, _ -> throw java.io.IOException("no links") })
        val link = File(root, "src/docs").apply { parentFile?.mkdirs() }
        Files.createSymbolicLink(link.toPath(), dir("real").toPath())
        val old = file("dest/docs", "old")
        val s = run(FileOperation.Copy(listOf(link.path), old.parent!!)) { ConflictChoice.REPLACE to false }
        assertEquals(OperationStatus.FAILED, s.status)
        assertEquals("old", old.readText())
        assertEquals(listOf("docs"), old.parentFile!!.list()!!.toList())
    }

    @Test
    fun deletingALinkLeavesWhatItPointsTo() = runBlocking<Unit> {
        val target = dir("target")
        val kept = file("target/kept.txt", "kept")
        val link = File(root, "link")
        val made = runCatching { Files.createSymbolicLink(link.toPath(), target.toPath()) }.isSuccess
        // Windows only makes links with developer mode on.
        assumeTrue(made)
        val s = run(FileOperation.Delete(listOf(link.path)))
        assertEquals(OperationStatus.DONE, s.status)
        assertFalse(Files.exists(link.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertEquals("kept", kept.readText())
    }

    @Test
    fun trashedFilesComeBackWhereTheyWere() = runBlocking<Unit> {
        val a = file("docs/a.txt", "alpha")
        val journal = file("docs/game.zip.hatchzip", "journal")
        val zip = file("docs/game.zip", "zip")
        val s = run(FileOperation.Trash(listOf(a.path, zip.path)))
        assertEquals(s.errors.toString(), OperationStatus.DONE, s.status)
        assertFalse(a.exists() || zip.exists() || journal.exists())
        val items = trash.items.value
        assertEquals(2, items.size)
        assertNotNull(trash.refresh().firstOrNull { it.name == "a.txt" })
        val restored = run(FileOperation.Restore(trash.items.value))
        assertEquals(OperationStatus.DONE, restored.status)
        assertEquals("alpha", a.readText())
        assertTrue("the archive's progress comes back with it", journal.exists())
        assertTrue(trash.items.value.isEmpty())
    }

    @Test
    fun compressingMakesAZipWithEveryFile() = runBlocking<Unit> {
        file("pack/a.txt", "alpha")
        file("pack/sub/b.txt", "beta")
        val zip = File(root, "pack.zip")
        val s = run(FileOperation.Compress(listOf(File(root, "pack").path), zip.path))
        assertEquals(OperationStatus.DONE, s.status)
        val names = java.util.zip.ZipFile(zip).use { z -> z.entries().toList().map { it.name }.sorted() }
        assertEquals(listOf("pack/", "pack/a.txt", "pack/sub/", "pack/sub/b.txt"), names)
        java.util.zip.ZipFile(zip).use { z -> assertArrayEquals("beta".toByteArray(), z.getInputStream(z.getEntry("pack/sub/b.txt")).readBytes()) }
    }

    @Test
    fun busyPathsAreRefused() = runBlocking<Unit> {
        val a = file("game.zip")
        ops.busy = { it == a.path }
        val s = run(FileOperation.Delete(listOf(a.path)))
        assertEquals(OperationStatus.FAILED, s.status)
        assertTrue(a.exists())
    }

    @Test
    fun copiesIntoTheFolderOfABusyArchiveStillRun() = runBlocking<Unit> {
        val archive = file("Download/game.zip", "extracting")
        val photo = file("Pictures/photo.jpg", "jpeg")
        val music = file("Download/song.mp3", "mp3")
        val folder = File(root, "Download")
        // Busy like an extraction: the archive and every folder that holds it.
        ops.busy = { touched -> archive.path == touched || archive.path.startsWith("$touched/") }
        assertEquals(OperationStatus.DONE, run(FileOperation.Copy(listOf(photo.path), folder.path)).status)
        assertEquals("jpeg", File(folder, "photo.jpg").readText())
        assertEquals(OperationStatus.DONE, run(FileOperation.Move(listOf(music.path), dir("Music").path)).status)
        assertEquals(OperationStatus.FAILED, run(FileOperation.Copy(listOf(archive.path), dir("Other").path)).status)
        assertEquals(OperationStatus.FAILED, run(FileOperation.Move(listOf(folder.path), dir("Elsewhere").path)).status)
        assertTrue(archive.exists())
    }

    @Test
    fun aHalfExtractedArchiveIsNeverMovedOrCopiedWithoutItsProgress() = runBlocking<Unit> {
        val zip = file("Download/game.zip", "truncated")
        file("Download/game.zip.hatchzip", "journal")
        file("Download/game.zip.hatchzip-tail", "tail")
        val dest = dir("Documents")
        for (op in listOf(FileOperation.Move(listOf(zip.path), dest.path), FileOperation.Copy(listOf(zip.path), dest.path))) {
            val s = run(op)
            assertEquals(OperationStatus.FAILED, s.status)
            assertTrue(s.message, s.message!!.contains("${R.string.files_err_half_copy} "))
        }
        // Nor the folder that holds it.
        val s = run(FileOperation.Move(listOf(File(root, "Download").path), dest.path))
        assertEquals(OperationStatus.FAILED, s.status)
        assertTrue(zip.exists() && File(zip.path + ".hatchzip").exists())
        assertTrue(dest.listFiles()!!.isEmpty())
    }

    @Test
    fun aHalfExtractedArchiveIsNeverReplaced() = runBlocking<Unit> {
        val old = file("Download/game.zip", "truncated")
        file("Download/game.zip.hatchzip", "journal")
        val newer = file("Other/game.zip", "a newer download")
        val s = run(FileOperation.Move(listOf(newer.path), File(root, "Download").path)) { ConflictChoice.REPLACE to false }
        assertEquals(OperationStatus.FAILED, s.status)
        assertEquals("truncated", old.readText())
        assertTrue("the newer file stays where it was", newer.exists())
    }

    @Test
    fun everyVolumeOfAHalfExtractedSetIsGuarded() = runBlocking<Unit> {
        file("Download/game.7z.001", "first")
        file("Download/game.7z.001.hatchzip", "journal")
        val second = file("Download/game.7z.002", "second")
        val other = file("Download/other.7z.002", "other")
        assertTrue(HalfExtracted.isArchive(second))
        assertFalse(HalfExtracted.isArchive(other))
        val s = run(FileOperation.Trash(listOf(second.path)))
        assertEquals(OperationStatus.FAILED, s.status)
        assertTrue(second.exists())
        // A journal whose archive is gone guards nothing.
        File(root, "Download/game.7z.001").delete()
        assertFalse(HalfExtracted.isArchive(second))
    }

    @Test
    fun restoringOverAFileSendsThatFileToTheTrash() = runBlocking<Unit> {
        val a = file("docs/a.txt", "old")
        assertEquals(OperationStatus.DONE, run(FileOperation.Trash(listOf(a.path))).status)
        file("docs/a.txt", "new")
        val s = run(FileOperation.Restore(trash.items.value)) { ConflictChoice.REPLACE to false }
        assertEquals(s.errors.toString(), OperationStatus.DONE, s.status)
        assertEquals("old", a.readText())
        // The file that was in the way is in the trash now, not gone.
        assertEquals(1, trash.items.value.size)
        assertEquals("new", File(trash.items.value.single().storedPath).readText())
    }

    @Test
    fun touchesSeesQueuedAndRunningOperations() = runBlocking<Unit> {
        val a = file("a.txt")
        val dest = dir("dest")
        ops.busy = { false }
        assertFalse(ops.touches(a.path))
        free = Long.MAX_VALUE
        run(FileOperation.Copy(listOf(a.path), dest.path))
        // Finished operations no longer count.
        assertFalse(ops.touches(dest.path))
    }

    @Test
    fun uniqueNamesCountUp() {
        val f = file("report.pdf")
        assertEquals("report (2).pdf", LocalOperationsRepository.uniqueName(f).name)
        file("report (2).pdf")
        assertEquals("report (3).pdf", LocalOperationsRepository.uniqueName(f).name)
        val d = dir("folder.v2")
        assertEquals("folder.v2 (2)", LocalOperationsRepository.uniqueName(d).name)
    }

    @Test
    fun namesSortAsPeopleExpect() {
        val names = listOf("file10", "File2", "file1", "a", "B")
        assertEquals(listOf("a", "B", "file1", "File2", "file10"), names.sortedWith(NaturalOrder))
    }

    private class FakeCompressBackend(private val notes: List<String> = emptyList(), private val onCompress: (String) -> Result<Boolean>) : EngineBackend {
        private val opIds = AtomicLong(1)
        override fun init(stateDir: String) = Result.success(EngineInfo("test", false))
        override fun locate(path: String) = Result.success(Located(path, false, "$path.hatchzip", path))
        override fun progressOf(path: String): Result<JournalRecord?> = Result.success(null)
        override fun readsNew() = 0L
        override fun readsGet(id: Long) = 0L to 0L
        override fun readsFree(id: Long) = Unit
        override fun open(path: String, password: String?, reads: Long): Result<ArchiveInfo> = Result.failure(IllegalStateException())
        override fun list(handle: Long, dir: String): Result<List<ArchiveEntry>> = Result.success(emptyList())
        override fun search(handle: Long, query: String, limit: Int): Result<List<ArchiveEntry>> = Result.success(emptyList())
        override fun close(handle: Long) = Unit
        override fun plan(handle: Long, output: String, keepArchive: Boolean, keepFree: Long): Result<SpacePlan> = Result.failure(IllegalStateException())
        override fun start(request: TaskRequest, listener: NativeListener): Result<Long> = Result.failure(IllegalStateException())
        override fun progress(id: Long) = LongArray(6)
        override fun stop(id: Long) = Unit
        override fun free(id: Long) = Unit
        override fun compressNew() = opIds.getAndIncrement()
        override fun compressRun(requestJson: String, opId: Long): Result<List<String>> = onCompress(requestJson).map { notes }
    }

    // Writes each pick as a file holding its path inside the archive.
    private class FakePicksBackend : EngineBackend by FakeCompressBackend(onCompress = { Result.success(true) }) {
        override fun openNamed(path: String, password: String?, names: String?, reads: Long) = Result.success(
            ArchiveInfo(
                handle = 1, primary = path, name = File(path).name, parts = listOf(path), format = "ZIP", stateName = "fresh",
                encrypted = false, keepsArchive = false, output = path, hereOutput = path, singleRoot = true,
                archiveSize = 1, totalSize = 1, remainingSize = 1, itemCount = 1, fileCount = 1,
            ),
        )

        override fun extractSelected(handle: Long, picks: List<ArchivePick>, opId: Long): Result<Long> {
            picks.forEach { File(it.dest).writeText(it.path) }
            return Result.success(picks.size.toLong())
        }
    }

    // Recovers until it is stopped, as the engine does between two entries.
    private class FakeSalvageBackend : EngineBackend by FakeCompressBackend(onCompress = { Result.success(true) }) {
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        override fun compressStop(id: Long) = stopped.countDown()
        override fun salvageZip(archive: String, outputDir: String, opId: Long): Result<Recovered> {
            started.countDown()
            check(stopped.await(8, TimeUnit.SECONDS)) { "never stopped" }
            return Result.success(Recovered(output = outputDir, files = 1, bytes = 1, folders = 0))
        }
    }

    @Test
    fun aRecoveryCanBeCancelledWhileItRuns() = runBlocking<Unit> {
        val backend = FakeSalvageBackend()
        ops = LocalOperationsRepository(trash, freeSpace = { free }, backend = backend)
        val id = ops.enqueue(FileOperation.ExtractExtra(file("cut.zip").path, dir("out").path, salvage = true))
        withContext(Dispatchers.IO) { assertTrue(backend.started.await(8, TimeUnit.SECONDS)) }
        ops.cancel(id)
        val done = withTimeout(10_000) {
            ops.operations.first { l -> l.first { it.id == id }.status !in listOf(OperationStatus.QUEUED, OperationStatus.RUNNING) }.first { it.id == id }
        }
        assertEquals(OperationStatus.CANCELLED, done.status)
        assertEquals(0L, backend.stopped.count)
    }

    // Works until it is stopped, as the engine does while it writes the new ZIP.
    private class FakeEditBackend(val replaced: Boolean) : EngineBackend by FakeCompressBackend(onCompress = { Result.success(true) }) {
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        override fun compressStop(id: Long) = stopped.countDown()
        override fun editZip(archive: String, password: String?, changes: ZipChanges, opId: Long): Result<Boolean> {
            started.countDown()
            check(stopped.await(8, TimeUnit.SECONDS)) { "never stopped" }
            return if (replaced) Result.success(true) else Result.failure(IllegalStateException("stopped"))
        }
    }

    @Test
    fun aZipEditCanBeCancelledUntilTheZipIsReplaced() = runBlocking<Unit> {
        for ((replaced, status) in listOf(false to OperationStatus.CANCELLED, true to OperationStatus.DONE)) {
            val backend = FakeEditBackend(replaced)
            ops = LocalOperationsRepository(trash, freeSpace = { free }, backend = backend)
            val id = ops.enqueue(FileOperation.EditZip(file("edit$replaced.zip").path, null, ZipChanges(remove = listOf("a"))))
            withContext(Dispatchers.IO) { assertTrue(backend.started.await(8, TimeUnit.SECONDS)) }
            ops.cancel(id)
            withTimeout(10_000) { ops.operations.first { l -> l.first { it.id == id }.finishedAt != null } }
            withContext(Dispatchers.IO) { Thread.sleep(200) }
            assertEquals(status, ops.operations.value.first { it.id == id }.status)
        }
    }

    private fun pick(archive: File) = ArchivePicks(
        archive.path,
        null,
        null,
        listOf(ArchiveEntry(name = "a.txt", path = "in/a.txt", dir = false, link = false, size = 8, files = 1)),
    )

    @Test
    fun archiveItemsAreExtractedAsATask() = runBlocking<Unit> {
        ops = LocalOperationsRepository(trash, freeSpace = { free }, backend = FakePicksBackend())
        val zip = file("a.zip")
        val out = dir("out")
        val done = run(FileOperation.ExtractExtra(zip.path, out.path, picks = pick(zip)))
        assertEquals(done.message, OperationStatus.DONE, done.status)
        assertEquals(out.path, done.destination)
        assertEquals("in/a.txt", File(out, "a.txt").readText())
        assertTrue(zip.exists())
    }

    @Test
    fun archiveItemsForOtherStorageAreSentAndTheCacheIsCleared() = runBlocking<Unit> {
        ops = LocalOperationsRepository(trash, freeSpace = { free }, backend = FakePicksBackend())
        val zip = file("a.zip")
        val cache = File(root, "cache")
        var got = emptyList<String>()
        val send: suspend (List<String>) -> Result<*> = { paths ->
            got = paths.map { File(it).readText() }
            Result.success(Unit)
        }
        val task = pick(zip).sendTask(cache, send)
        val done = run(task)
        assertEquals(done.message, OperationStatus.DONE, done.status)
        assertEquals(listOf("in/a.txt"), got)
        assertEquals(null, done.destination)
        assertFalse(File(task.outputDir).exists())

        val broken: suspend (List<String>) -> Result<*> = { Result.failure<Unit>(IllegalStateException("no connection")) }
        val failing = pick(zip).sendTask(cache, broken)
        val failed = run(failing)
        assertEquals(OperationStatus.FAILED, failed.status)
        assertEquals("no connection", failed.message)
        assertFalse(File(failing.outputDir).exists())
    }

    @Test
    fun disjointCompressionsRunInParallel() = runBlocking<Unit> {
        val a = file("a.txt", "alpha")
        val b = file("b.txt", "beta")
        val bothStarted = CountDownLatch(2)
        val ranTogether = AtomicBoolean(false)
        val parallelOps = LocalOperationsRepository(
            trash = trash,
            freeSpace = { free },
            backend = FakeCompressBackend {
                bothStarted.countDown()
                if (bothStarted.await(5, TimeUnit.SECONDS)) ranTogether.set(true)
                Result.success(true)
            },
        )
        val idA = parallelOps.enqueue(FileOperation.Compress(listOf(a.path), File(root, "a.zip").path, level = 6))
        val idB = parallelOps.enqueue(FileOperation.Compress(listOf(b.path), File(root, "b.zip").path, level = 6))
        val doneA = withTimeout(10_000) { parallelOps.operations.first { l -> l.any { it.id == idA && !it.isActive } }.first { it.id == idA } }
        val doneB = withTimeout(10_000) { parallelOps.operations.first { l -> l.any { it.id == idB && !it.isActive } }.first { it.id == idB } }
        assertEquals(doneA.message, OperationStatus.DONE, doneA.status)
        assertEquals(doneB.message, OperationStatus.DONE, doneB.status)
        assertTrue("disjoint compressions should run concurrently", ranTogether.get())
    }

    @Test
    fun aFileLeftOutOfAFinishedZipIsReported() = runBlocking<Unit> {
        val a = file("a.txt", "alpha")
        val note = "a.txt is not in the ZIP: it could not be read"
        val noted = LocalOperationsRepository(trash = trash, freeSpace = { free }, backend = FakeCompressBackend(listOf(note)) { Result.success(true) })
        val id = noted.enqueue(FileOperation.Compress(listOf(a.path), File(root, "a.zip").path, removeSources = true))
        val done = withTimeout(10_000) { noted.operations.first { l -> l.any { it.id == id && !it.isActive } }.first { it.id == id } }
        assertEquals(OperationStatus.FAILED, done.status)
        assertEquals(listOf(note), done.errors)
    }

    @Test
    fun overlappingCompressionsSerializeSafely() = runBlocking<Unit> {
        val a = file("a.txt", "alpha")
        val b = file("b.txt", "beta")
        val out = File(root, "same.zip")
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val serialOps = LocalOperationsRepository(
            trash = trash,
            freeSpace = { free },
            backend = FakeCompressBackend {
                val nowActive = active.incrementAndGet()
                peak.accumulateAndGet(nowActive, ::maxOf)
                Thread.sleep(150)
                active.decrementAndGet()
                Result.success(true)
            },
        )
        val idA = serialOps.enqueue(FileOperation.Compress(listOf(a.path), out.path, level = 6, overwrite = true))
        val idB = serialOps.enqueue(FileOperation.Compress(listOf(b.path), out.path, level = 6, overwrite = true))
        val doneA = withTimeout(10_000) { serialOps.operations.first { l -> l.any { it.id == idA && !it.isActive } }.first { it.id == idA } }
        val doneB = withTimeout(10_000) { serialOps.operations.first { l -> l.any { it.id == idB && !it.isActive } }.first { it.id == idB } }
        assertEquals(doneA.message, OperationStatus.DONE, doneA.status)
        assertEquals(doneB.message, OperationStatus.DONE, doneB.status)
        assertEquals(1, peak.get())
    }

    @Test
    fun aCopyBesideARunningCompressionDoesNotWait() = runBlocking<Unit> {
        val source = file("work/a.txt", "alpha")
        val photo = file("Pictures/photo.jpg", "jpeg")
        val out = dir("out")
        val release = CountDownLatch(1)
        val sideOps = LocalOperationsRepository(
            trash = trash,
            freeSpace = { free },
            backend = FakeCompressBackend {
                release.await(10, TimeUnit.SECONDS)
                Result.success(true)
            },
        )
        val zip = sideOps.enqueue(FileOperation.Compress(listOf(source.parent), File(out, "work.zip").path, level = 6))
        val copy = sideOps.enqueue(FileOperation.Copy(listOf(photo.path), out.path))
        val copied = withTimeout(5_000) { sideOps.operations.first { l -> l.any { it.id == copy && !it.isActive } }.first { it.id == copy } }
        assertEquals(copied.message, OperationStatus.DONE, copied.status)
        assertTrue("the compression is still running", sideOps.operations.value.first { it.id == zip }.isActive)
        // Copying into the folder being compressed still waits its turn.
        val inside = sideOps.enqueue(FileOperation.Copy(listOf(photo.path), File(root, "work").path))
        Thread.sleep(300)
        assertEquals(OperationStatus.QUEUED, sideOps.operations.value.first { it.id == inside }.status)
        release.countDown()
        val done = withTimeout(10_000) { sideOps.operations.first { l -> l.none { it.isActive } } }
        assertEquals(OperationStatus.DONE, done.first { it.id == inside }.status)
    }
}
