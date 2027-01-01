package io.github.xnick417x.hatch.feature.browser

import androidx.lifecycle.SavedStateHandle
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.files.Clipboard
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FolderStats
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.RootAccess
import io.github.xnick417x.hatch.files.SortField
import io.github.xnick417x.hatch.files.SortOrder
import io.github.xnick417x.hatch.files.TrashItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BrowserViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val files = FakeFiles()
    private val volumes = FakeVolumes()
    private val operations = FakeOperations()
    private val clipboard = Clipboard()
    private val trash = FakeTrash()
    private val settings = FakeSettings(Settings(confirmDelete = false))
    private val places = FakePlaces()
    private val tasks = FakeTasks()
    private val launcher = FakeLauncher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        files.put(
            folder("$ROOT/b"),
            file("$ROOT/a.txt", size = 30),
            folder("$ROOT/A"),
            file("$ROOT/c.bin", size = 5),
            file("$ROOT/.secret"),
            folder("$ROOT/b/inner"),
            file("$ROOT/b/inner/deep.txt"),
            file("$ROOT/game.zip", kind = FileKind.ARCHIVE),
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun vm(path: String = ROOT, engine: Boolean = true) = BrowserViewModel(
        SavedStateHandle(),
        path,
        BrowserDeps(files, volumes, operations, clipboard, trash, settings, places, tasks, launcher, engine, compute = dispatcher, io = dispatcher),
    )

    private fun TestScope.effectsOf(vm: BrowserViewModel): List<BrowserEffect> {
        val list = mutableListOf<BrowserEffect>()
        backgroundScope.launch { vm.effects.collect { list += it } }
        return list
    }

    private val BrowserViewModel.names get() = state.value.items.map { it.name }

    @Test
    fun listsSortedWithFoldersFirstAndHidesHiddenFiles() = runTest(dispatcher) {
        val vm = vm()
        assertEquals(FolderContent.Ready, vm.state.value.content)
        assertEquals(listOf("A", "b", "a.txt", "c.bin", "game.zip"), vm.names)
    }

    @Test
    fun sortChangeResortsWithoutReadingAgain() = runTest(dispatcher) {
        val vm = vm()
        val reads = files.listCalls.size
        vm.setSort(SortOrder(field = SortField.SIZE, descending = true, foldersFirst = false))
        assertEquals(listOf("a.txt", "game.zip", "c.bin", "b", "A"), vm.names)
        assertEquals(reads, files.listCalls.size)
    }

    @Test
    fun showingHiddenFilesListsAgain() = runTest(dispatcher) {
        val vm = vm()
        vm.setShowHidden(true)
        assertTrue(".secret" in vm.names)
        assertEquals(ROOT to true, files.listCalls.last())
    }

    @Test
    fun selectionTogglesSelectsAllAndInverts() = runTest(dispatcher) {
        val vm = vm()
        vm.longPress("$ROOT/a.txt")
        assertEquals(setOf("$ROOT/a.txt"), vm.state.value.selection)
        vm.toggle("$ROOT/b")
        vm.toggle("$ROOT/a.txt")
        assertEquals(setOf("$ROOT/b"), vm.state.value.selection)
        vm.invertSelection()
        assertEquals(setOf("$ROOT/A", "$ROOT/a.txt", "$ROOT/c.bin", "$ROOT/game.zip"), vm.state.value.selection)
        vm.selectAll()
        assertEquals(5, vm.state.value.selection.size)
        assertTrue(vm.back())
        assertFalse(vm.state.value.selecting)
    }

    @Test
    fun tapWhileSelectingTogglesInsteadOfOpening() = runTest(dispatcher) {
        val vm = vm()
        vm.longPress("$ROOT/a.txt")
        vm.open(vm.state.value.items.first { it.name == "b" })
        assertEquals(ROOT, vm.state.value.path)
        assertEquals(setOf("$ROOT/a.txt", "$ROOT/b"), vm.state.value.selection)
    }

    @Test
    fun pasteRefusesAFolderIntoItself() = runTest(dispatcher) {
        val vm = vm("$ROOT/b/inner")
        val effects = effectsOf(vm)
        clipboard.copy(listOf("$ROOT/b"))
        vm.paste()
        assertTrue(operations.enqueued.isEmpty())
        assertEquals(BrowserEffect.Show(BrowserMessage.CantPaste(PasteProblem.IntoItself("b"))), effects.single())
    }

    @Test
    fun pastingACutIntoItsOwnFolderMakesACopy() = runTest(dispatcher) {
        val vm = vm()
        vm.cutToClipboard(listOf("$ROOT/a.txt"))
        vm.paste()
        assertEquals(FileOperation.Copy(listOf("$ROOT/a.txt"), ROOT), operations.enqueued.single())
        assertNull(clipboard.content.value)
    }

    @Test
    fun pasteCopiesAndACutIsUsedUp() = runTest(dispatcher) {
        val vm = vm("$ROOT/b")
        clipboard.copy(listOf("$ROOT/a.txt"))
        vm.paste()
        assertEquals(FileOperation.Copy(listOf("$ROOT/a.txt"), "$ROOT/b"), operations.enqueued.last())
        assertTrue(clipboard.content.value != null)

        clipboard.cut(listOf("$ROOT/c.bin"))
        vm.paste()
        assertEquals(FileOperation.Move(listOf("$ROOT/c.bin"), "$ROOT/b"), operations.enqueued.last())
        assertNull(clipboard.content.value)
    }

    @Test
    fun deleteGoesToTheTrashWhenItCan() = runTest(dispatcher) {
        val vm = vm()
        vm.requestDelete(listOf("$ROOT/a.txt"))
        assertEquals(FileOperation.Trash(listOf("$ROOT/a.txt")), operations.enqueued.last())
    }

    @Test
    fun deleteIsPermanentWhenTheVolumeHasNoTrashOrTheTrashIsOff() = runTest(dispatcher) {
        trash.supported = { false }
        val vm = vm()
        vm.requestDelete(listOf("$ROOT/a.txt"))
        assertEquals(FileOperation.Delete(listOf("$ROOT/a.txt")), operations.enqueued.last())

        trash.supported = { true }
        settings.flow.value = settings.flow.value.copy(useTrash = false)
        vm.requestDelete(listOf("$ROOT/c.bin"))
        assertEquals(FileOperation.Delete(listOf("$ROOT/c.bin")), operations.enqueued.last())
    }

    @Test
    fun permanentDeleteConfirmsWithTheCountedSize() = runTest(dispatcher) {
        settings.flow.value = Settings(confirmDelete = true, useTrash = false)
        files.folderStatsFor = { flowOf(FolderStats(files = 1, bytes = 100), FolderStats(files = 2, bytes = 200, done = true)) }
        val vm = vm()
        vm.requestDelete(listOf("$ROOT/a.txt", "$ROOT/b"))
        val d = vm.state.value.dialog as BrowserDialog.Delete
        assertFalse(d.toTrash)
        assertEquals(230L, d.bytes)
        assertFalse(d.counting)
        assertTrue(operations.enqueued.isEmpty())
        vm.confirmDelete()
        assertEquals(FileOperation.Delete(listOf("$ROOT/a.txt", "$ROOT/b")), operations.enqueued.single())
        assertNull(vm.state.value.dialog)
    }

    @Test
    fun deletingAHalfExtractedArchiveForGoodAlwaysAsks() = runTest(dispatcher) {
        trash.supported = { false }
        files.put(file("$ROOT/big.7z", kind = FileKind.ARCHIVE, half = true))
        val vm = vm()
        vm.requestDelete(listOf("$ROOT/big.7z"))
        val d = vm.state.value.dialog as BrowserDialog.Delete
        assertEquals(listOf("big.7z"), d.halfExtracted)
        assertTrue(operations.enqueued.isEmpty())
    }

    @Test
    fun busyItemsCantBeCopiedMovedCompressedOrDeleted() = runTest(dispatcher) {
        operations.busy = { it == "$ROOT/game.zip" }
        val vm = vm()
        val effects = effectsOf(vm)
        assertEquals(setOf("$ROOT/game.zip"), vm.state.value.busy)
        val paths = listOf("$ROOT/game.zip")
        vm.copyToClipboard(paths)
        vm.cutToClipboard(paths)
        vm.requestDelete(paths)
        vm.requestTransfer(paths, move = false, start = null)
        vm.transfer(paths, "$ROOT/b", move = false)
        vm.requestCompress(paths, fallback = "Archive")
        assertNull(clipboard.content.value)
        assertNull(vm.state.value.dialog)
        assertTrue(operations.enqueued.isEmpty())
        assertEquals(List(6) { BrowserEffect.Show(BrowserMessage.InUse) }, effects)
    }

    @Test
    fun aSlowRenameLocksTheItemUntilItEnds() = runTest(dispatcher) {
        val vm = vm()
        val effects = effectsOf(vm)
        val item = vm.state.value.items.first { it.path == "$ROOT/game.zip" }
        files.renameMillis = 5_000
        vm.rename(item, "new.zip")
        testScheduler.advanceTimeBy(1_000)
        assertEquals(setOf(item.path), vm.state.value.busy)
        vm.requestRename(item.path)
        assertNull(vm.state.value.dialog)
        vm.rename(item, "other.zip")
        testScheduler.advanceUntilIdle()
        assertTrue(vm.state.value.items.any { it.name == "new.zip" })
        assertTrue(vm.state.value.items.none { it.name == "other.zip" || it.name == "game.zip" })
        assertTrue(vm.state.value.busy.isEmpty())
        assertEquals(List(2) { BrowserEffect.Show(BrowserMessage.Renaming("game.zip")) }, effects)
    }

    @Test
    fun backClimbsToTheVolumeRootAndStops() = runTest(dispatcher) {
        val vm = vm("$ROOT/b/inner")
        assertTrue(vm.back())
        assertEquals("$ROOT/b", vm.state.value.path)
        assertTrue(vm.back())
        assertEquals(ROOT, vm.state.value.path)
        assertFalse(vm.back())
        assertEquals(ROOT, vm.state.value.path)
    }

    @Test
    fun backClosesThePropertiesPanelFirst() = runTest(dispatcher) {
        val vm = vm("$ROOT/b")
        vm.showProperties(listOf("$ROOT/b/inner"))
        assertTrue(vm.state.value.dialog is BrowserDialog.Properties)
        assertTrue(vm.back())
        assertNull(vm.state.value.dialog)
        assertNull(vm.properties.state.value)
        assertEquals("$ROOT/b", vm.state.value.path)
    }

    @Test
    fun outsideFolderIsOpenedOnceAndNotRecorded() = runTest(dispatcher) {
        val vm = vm()
        vm.open(vm.state.value.items.first { it.name == "b" })
        // The app echoing back its first folder must not pull the pane back there.
        vm.openFromOutside(ROOT)
        assertEquals("$ROOT/b", vm.state.value.path)
        vm.openFromOutside("$ROOT/A")
        assertEquals("$ROOT/A", vm.state.value.path)
        assertTrue(places.recentList.value.isEmpty())
    }

    @Test
    fun upClimbsPastTheStorageOnlyWithSystemFoldersShown() = runTest(dispatcher) {
        val vm = vm()
        assertFalse(vm.goUp())
        settings.update { it.copy(showSystemFolders = true) }
        // System Back still leaves at the storage's top.
        assertFalse(vm.back())
        assertTrue(vm.goUp())
        assertEquals(parentOf(ROOT), vm.state.value.path)
        while (vm.goUp()) Unit
        assertEquals("/", vm.state.value.path)
    }

    @Test
    fun numberedRequestsReopenTheSameFolderButAreNeverReplayed() = runTest(dispatcher) {
        val vm = vm()
        vm.openFromOutside("$ROOT/A", request = 1)
        assertEquals("$ROOT/A", vm.state.value.path)
        assertTrue(vm.goUp())
        assertEquals(ROOT, vm.state.value.path)
        // The same request again, as after rotation, leaves the pane where it is.
        vm.openFromOutside("$ROOT/A", request = 1)
        assertEquals(ROOT, vm.state.value.path)
        // A new request for the same folder opens it again.
        vm.openFromOutside("$ROOT/A", request = 2)
        assertEquals("$ROOT/A", vm.state.value.path)
    }

    @Test
    fun archivesOpenInHatchZipAndOtherFilesInOtherApps() = runTest(dispatcher) {
        val vm = vm()
        val effects = effectsOf(vm)
        vm.open(vm.state.value.items.first { it.name == "game.zip" })
        assertEquals(BrowserEffect.OpenArchive("$ROOT/game.zip"), effects.single())
        assertTrue(places.recentList.value.first().isArchive)

        vm.open(vm.state.value.items.first { it.name == "a.txt" })
        assertEquals(BrowserEffect.OpenEditor("$ROOT/a.txt", htmlPreview = false), effects.last())

        launcher.opens = false
        vm.open(vm.state.value.items.first { it.name == "c.bin" })
        val message = (effects.last() as BrowserEffect.Show).message
        assertEquals(BrowserMessage.NoAppToOpen("$ROOT/c.bin"), message)
        vm.onMessageAction(message)
        assertEquals("$ROOT/c.bin" to "*/*", launcher.openedWith.single())
    }

    @Test
    fun mediaFilesOpenInBuiltInViewerWithFolderPlaylist() = runTest(dispatcher) {
        files.put(
            file("$ROOT/1.jpg", kind = FileKind.IMAGE),
            file("$ROOT/2.mp4", kind = FileKind.VIDEO),
            file("$ROOT/3.mp3", kind = FileKind.AUDIO),
        )
        val vm = vm()
        val effects = effectsOf(vm)
        val clip = vm.state.value.items.first { it.name == "2.mp4" }
        vm.open(clip)
        val opened = effects.single() as BrowserEffect.OpenMedia
        assertEquals(listOf("$ROOT/1.jpg", "$ROOT/2.mp4"), opened.items.map { it.path })
        assertEquals(1, opened.index)

        val song = vm.state.value.items.first { it.name == "3.mp3" }
        vm.open(song)
        val openedAudio = effects.last() as BrowserEffect.OpenMedia
        assertEquals(listOf("$ROOT/3.mp3"), openedAudio.items.map { it.path })
        assertEquals(0, openedAudio.index)
        assertEquals("01:05", formatMediaDuration(65_000L))
        assertEquals("1:01:01", formatMediaDuration(3_661_000L))

        vm.openWith("$ROOT/1.jpg")
        assertEquals("$ROOT/1.jpg" to "image/jpeg", launcher.openedWith.last())
    }

    @Test
    fun withoutTheEngineArchivesOpenLikeOtherFiles() = runTest(dispatcher) {
        val vm = vm(engine = false)
        vm.open(vm.state.value.items.first { it.name == "game.zip" })
        assertEquals(listOf("$ROOT/game.zip"), launcher.opened)
        vm.extractHere(listOf("$ROOT/game.zip"))
        assertTrue(tasks.submitted.isEmpty())
    }

    @Test
    fun extractHereSubmitsEachArchiveWithTheSettings() = runTest(dispatcher) {
        settings.flow.value = Settings(keepFree = 7, verifyFirst = true, keepArchive = true)
        val vm = vm()
        vm.extractHere(listOf("$ROOT/game.zip"))
        val (request, name) = tasks.submitted.single()
        assertEquals("game.zip", name)
        assertEquals(TaskRequest.Extract("$ROOT/game.zip", ROOT, 7, verifyFirst = true, keepArchive = true, password = null, here = false), request)
        vm.extractHere(listOf("$ROOT/a.txt"))
        assertEquals(1, tasks.submitted.size)
    }

    @Test
    fun extractToFolderTargetsArchiveNamedSubfolder() = runTest(dispatcher) {
        files.put(file("$ROOT/bundle.tar.xz", kind = FileKind.ARCHIVE))
        settings.flow.value = Settings(keepFree = 5, verifyFirst = false, keepArchive = true)
        val vm = vm()
        vm.extractToFolder(listOf("$ROOT/bundle.tar.xz"))
        val (request, name) = tasks.submitted.single()
        assertEquals("bundle.tar.xz", name)
        assertEquals(TaskRequest.Extract("$ROOT/bundle.tar.xz", "$ROOT/bundle", 5, verifyFirst = false, keepArchive = true, password = null, here = false), request)
    }

    @Test
    fun onlySeveralArchivesForOneFolderMerge() = runTest(dispatcher) {
        files.put(file("$ROOT/takeout-1.zip", kind = FileKind.ARCHIVE), file("$ROOT/takeout-2.zip", kind = FileKind.ARCHIVE))
        val vm = vm()
        vm.extractTo(listOf("$ROOT/takeout-1.zip"), "$ROOT/out")
        vm.extractTo(listOf("$ROOT/takeout-1.zip", "$ROOT/takeout-2.zip"), "$ROOT/out")
        assertEquals(listOf(false, true, true), tasks.submitted.map { (it.first as TaskRequest.Extract).merge })
    }

    @Test
    fun trashedItemsCanBeUndone() = runTest(dispatcher) {
        val vm = vm()
        val effects = effectsOf(vm)
        vm.requestDelete(listOf("$ROOT/a.txt"))
        val op = operations.enqueued.single()
        trash.items.value = listOf(TrashItem("1", "a.txt", "$ROOT/a.txt", "$ROOT/.HatchTrash/files/1", 5, 30, false))
        operations.finishedFlow.emit(OperationState(id = 1, operation = op, status = OperationStatus.DONE))
        val message = (effects.single() as BrowserEffect.Show).message
        assertEquals(BrowserMessage.Trashed(1, listOf("$ROOT/a.txt")), message)
        vm.onMessageAction(message)
        assertEquals(FileOperation.Restore(trash.items.value), operations.enqueued.last())
    }

    @Test
    fun partFailuresOfferDetails() = runTest(dispatcher) {
        val vm = vm("$ROOT/b")
        val effects = effectsOf(vm)
        clipboard.copy(listOf("$ROOT/a.txt", "$ROOT/c.bin"))
        vm.paste()
        operations.finishedFlow.emit(
            OperationState(id = 1, operation = operations.enqueued.single(), status = OperationStatus.FAILED, errors = listOf("c.bin: the disk is full")),
        )
        val message = (effects.single() as BrowserEffect.Show).message
        assertEquals(BrowserMessage.PartlyFailed(OperationKind.COPY, listOf("c.bin: the disk is full")), message)
        vm.onMessageAction(message)
        assertTrue(vm.state.value.dialog is BrowserDialog.ErrorDetails)
    }

    @Test
    fun operationsStartedElsewhereGetNoSnackbarHere() = runTest(dispatcher) {
        val vm = vm()
        val effects = effectsOf(vm)
        operations.finishedFlow.emit(OperationState(id = 99, operation = FileOperation.Delete(listOf("$ROOT/x")), status = OperationStatus.DONE))
        assertTrue(effects.isEmpty())
    }

    @Test
    fun aWholeArchiveExtractedHereReportsItsProblem() = runTest(dispatcher) {
        val vm = vm()
        val effects = effectsOf(vm)
        val op = FileOperation.ExtractExtra("$ROOT/game.zip", ROOT, whole = true)
        operations.finishedFlow.emit(OperationState(id = 98, operation = op, status = OperationStatus.FAILED, errors = listOf("pk: no")))
        assertEquals(BrowserEffect.Show(BrowserMessage.PartlyFailed(op.kind, listOf("pk: no"))), effects.single())
    }

    @Test
    fun compressPromptsBeforeOverwritingAndSupportsRename() = runTest(dispatcher) {
        files.put(file("$ROOT/b/b.zip"), file("$ROOT/b/one.txt"), file("$ROOT/b/two.txt"))
        val vm = vm("$ROOT/b")
        vm.requestCompress(listOf("$ROOT/b/one.txt", "$ROOT/b/two.txt"), fallback = "Archive")
        val d = vm.state.value.dialog as BrowserDialog.Compress
        assertEquals("b.zip", d.suggested)
        assertNull(vm.compressNameProblem("b"))
        vm.compress(d.sources, "b")
        val confirm = vm.state.value.dialog as BrowserDialog.ConfirmCompressOverwrite
        assertEquals(listOf("b.zip"), confirm.existingNames)
        assertTrue(operations.enqueued.isEmpty())
        vm.renameCompress(confirm)
        val renamedDialog = vm.state.value.dialog as BrowserDialog.Compress
        assertEquals("b (2).zip", renamedDialog.suggested)
        vm.compress(d.sources, "b", overwrite = true)
        assertEquals(FileOperation.Compress(d.sources, "$ROOT/b/b.zip", overwrite = true), operations.enqueued.single())
    }

    @Test
    fun compressRemembersLastFormatAndTracksSingleSourceName() = runTest(dispatcher) {
        files.put(file("$ROOT/b/data.tar"))
        val vm = vm("$ROOT/b")
        vm.compress(listOf("$ROOT/b/data.tar"), "data.tar.xz", format = io.github.xnick417x.hatch.files.ArchiveFormat.XZ)
        advanceUntilIdle()
        vm.requestCompress(listOf("$ROOT/b/data.tar"), fallback = "Archive")
        val d = vm.state.value.dialog as BrowserDialog.Compress
        assertEquals(io.github.xnick417x.hatch.files.ArchiveFormat.XZ, d.initialFormat)
        assertEquals("data.tar.xz", d.suggested)
        assertEquals("data.tar", d.singleSourceName)
        assertTrue(d.singleRegularFile)
    }

    @Test
    fun renameAllowsACaseOnlyChangeAndReportsFailures() = runTest(dispatcher) {
        val vm = vm()
        val effects = effectsOf(vm)
        val item = vm.state.value.items.first { it.name == "a.txt" }
        assertNull(vm.renameProblem(item, "A.TXT"))
        assertNull(vm.renameProblem(item, "c.bin"))
        val dir = vm.state.value.items.first { it.isDirectory }
        assertEquals(io.github.xnick417x.hatch.files.NameProblem.EXISTS, vm.renameProblem(item, dir.name))
        files.renameError = "a.txt is half extracted."
        vm.rename(item, "new.txt")
        assertEquals(BrowserEffect.Show(BrowserMessage.Error("a.txt is half extracted.")), effects.single())
    }

    @Test
    fun renameOntoAnotherFileAsksBeforeOverwriting() = runTest(dispatcher) {
        val vm = vm()
        val item = vm.state.value.items.first { it.name == "a.txt" }
        vm.rename(item, "c.bin")
        assertEquals(BrowserDialog.ConfirmRenameOverwrite(item, "c.bin"), vm.state.value.dialog)
        assertTrue("a.txt" in vm.names)
        vm.rename(item, "c.bin", overwrite = true)
        advanceUntilIdle()
        assertNull(vm.state.value.dialog)
        assertEquals(1, vm.names.count { it == "c.bin" })
        assertTrue("a.txt" !in vm.names)
    }

    @Test
    fun newFolderSuggestsAFreeNameAndRevealsIt() = runTest(dispatcher) {
        files.put(folder("$ROOT/New folder"))
        val vm = vm()
        vm.requestNew(folder = true, defaultName = "New folder")
        val d = vm.state.value.dialog as BrowserDialog.NewItem
        assertEquals("New folder (2)", d.suggested)
        vm.create(d.suggested, folder = true)
        assertNull(vm.state.value.dialog)
        assertTrue("New folder (2)" in vm.names)
        assertEquals("$ROOT/New folder (2)", vm.state.value.reveal)
    }

    @Test
    fun readOnlyFoldersRefuseNewItemsAndPaste() = runTest(dispatcher) {
        files.put(folder("/system"))
        val vm = vm("/system")
        val effects = effectsOf(vm)
        vm.requestNew(folder = true, defaultName = "New folder")
        clipboard.copy(listOf("$ROOT/a.txt"))
        vm.paste()
        assertNull(vm.state.value.dialog)
        assertTrue(operations.enqueued.isEmpty())
        assertEquals(List(2) { BrowserEffect.Show(BrowserMessage.ReadOnly) }, effects)
    }

    @Test
    fun aChangeOnDiskListsAgain() = runTest(dispatcher) {
        val vm = vm()
        files.put(file("$ROOT/new.txt"))
        files.watches.getValue(ROOT).emit(Unit)
        assertTrue("new.txt" in vm.names)
    }

    @Test
    fun anUnreadableFolderSaysWhy() = runTest(dispatcher) {
        files.failures["$ROOT/b"] = SecurityException("HatchZip is not allowed to read this folder.")
        val vm = vm("$ROOT/b")
        val content = vm.state.value.content as FolderContent.Failed
        assertEquals(FailureKind.PERMISSION, content.kind)
        assertFalse(vm.state.value.writable)
    }

    @Test
    fun systemFoldersAreReadOnlyAndClimbToTheDeviceRoot() = runTest(dispatcher) {
        files.put(folder("/system"), folder("/system/bin"))
        val vm = vm("/system/bin")
        assertEquals(ReadOnlyReason.SYSTEM, vm.state.value.readOnly)
        assertTrue(vm.back())
        assertTrue(vm.back())
        assertEquals("/", vm.state.value.path)
        assertFalse(vm.back())
    }

    @Test
    fun aSystemLinkIntoStorageOpensTheRealFolderAndTakesAPaste() = runTest(dispatcher) {
        files.put(folder("/system"))
        val deps = BrowserDeps(
            files, volumes, operations, clipboard, trash, settings, places, tasks, launcher, true,
            compute = dispatcher, io = dispatcher, realPath = { it.replace("/sdcard", ROOT) },
        )
        val vm = BrowserViewModel(SavedStateHandle(), "/system", deps)
        vm.navigate("/sdcard/A")
        assertEquals("$ROOT/A", vm.state.value.path)
        assertNull(vm.state.value.readOnly)
        assertTrue(vm.state.value.writable)
        vm.navigate("/system")
        assertEquals("/system", vm.state.value.path)
        assertEquals(ReadOnlyReason.SYSTEM, vm.state.value.readOnly)
    }

    @Test
    fun theHomeArrowShowsOnlyAtTheTopOfAStorageAndTheDevice() = runTest(dispatcher) {
        files.put(folder("/system"))
        val vm = vm()
        for (system in listOf(false, true)) {
            settings.update { it.copy(showSystemFolders = system) }
            vm.navigate(ROOT)
            assertTrue(vm.state.value.showsHome)
            assertEquals(system, vm.state.value.canGoUp)
            vm.navigate("$ROOT/b")
            assertFalse(vm.state.value.showsHome)
        }
        vm.navigate("/")
        assertTrue(vm.state.value.showsHome)
        assertFalse(vm.state.value.canGoUp)
        vm.navigate("/system")
        assertFalse(vm.state.value.showsHome)
    }

    @Test
    fun theSystemFolderNoteStaysButStopsSuggestingShizukuOnceItIsOn() = runTest(dispatcher) {
        files.put(folder("/system"))
        val vm = vm("/system")
        assertEquals(listOf(InfoNote.ReadOnly(ReadOnlyReason.SYSTEM, suggestShizuku = true)), infoNotes(vm.state.value))
        RootAccess.shizuku = true
        try {
            assertEquals(listOf(InfoNote.ReadOnly(ReadOnlyReason.SYSTEM, suggestShizuku = false)), infoNotes(vm.state.value))
            assertFalse(vm.state.value.writable)
        } finally {
            RootAccess.shizuku = false
        }
        assertEquals(listOf(InfoNote.ReadOnly(ReadOnlyReason.SYSTEM, suggestShizuku = true)), infoNotes(vm.state.value))
    }

    @Test
    fun scrollPositionsAreKeptPerFolder() = runTest(dispatcher) {
        val vm = vm()
        vm.saveScroll(ROOT, ScrollPosition(40, 12))
        vm.open(vm.state.value.items.first { it.name == "b" })
        vm.back()
        assertEquals(ScrollPosition(40, 12), vm.scrollFor(ROOT))
        assertEquals(ScrollPosition(), vm.scrollFor("$ROOT/b"))
    }

    @Test
    fun aBigFolderShowsItsFullSizeNotAPartialOne() = runTest(dispatcher) {
        files.sizes["$ROOT/A"] = 10
        files.sizes["$ROOT/b"] = 507
        files.bigFolders += "$ROOT/b"
        val vm = vm()
        testScheduler.advanceUntilIdle()
        assertEquals(mapOf("$ROOT/A" to 10L, "$ROOT/b" to 507L), vm.state.value.folderSizes)
    }
}
