package io.github.xnick417x.hatch.feature.archive

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.cash.turbine.test
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.engine.ArchiveState
import io.github.xnick417x.hatch.engine.EngineInfo
import io.github.xnick417x.hatch.engine.ErrorKind
import io.github.xnick417x.hatch.engine.Inside
import io.github.xnick417x.hatch.engine.InsideItem
import io.github.xnick417x.hatch.engine.OpenResult
import io.github.xnick417x.hatch.engine.StreamLayer
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.ZipChanges
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.freeTargets
import io.github.xnick417x.hatch.files.outermost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchiveViewModelTest {
    @get:Rule
    val folders = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val archives = FakeArchiveRepository()
    private val tasks = FakeTaskRepository()
    private val settings = FakeSettingsRepository(Settings(keepFree = 100, verifyFirst = false, keepArchive = false))
    private val places = FakePlacesRepository()
    private val store = ViewModelStore()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun viewModel(
        path: String = ARCHIVE,
        engineUnavailable: Boolean = false,
        saved: Map<String, Any?> = emptyMap(),
    ): ArchiveViewModel {
        val factory = viewModelFactory {
            initializer {
                ArchiveViewModel(
                    savedState = SavedStateHandle(mapOf(ArchiveViewModel.KEY_PATH to path) + saved),
                    archives = archives,
                    tasks = tasks,
                    settings = settings,
                    places = places,
                    engineUnavailable = engineUnavailable,
                    engineProblem = if (engineUnavailable) "no library" else null,
                    debounceMillis = 300,
                )
            }
        }
        return ViewModelProvider.create(store, factory)[ArchiveViewModel::class]
    }

    private fun opened(session: FakeSession): FakeSession {
        archives.results.clear()
        archives.results += OpenResult.Opened(session)
        return session
    }

    private fun runVm(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { block() }

    // Opening

    @Test
    fun `a renamed compressed tar opens layer by layer`() = runVm {
        val session = FakeSession(info())
        archives.results += OpenResult.Opened(session)
        archives.layer = StreamLayer(format = "XZ", innerName = "Dxvk", innerIsTar = true)
        val vm = viewModel(path = "/sdcard/Download/Dxvk.wcp")
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Layer(archives.layer!!), vm.state.value.status)
        assertTrue("not read until its tar is opened", archives.passwords.isEmpty())

        vm.openLayer()
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)
        assertTrue(vm.state.value.layerBack)

        vm.backToLayer()
        assertEquals(ArchiveStatus.Layer(archives.layer!!), vm.state.value.status)
        assertFalse(vm.state.value.layerBack)
    }

    @Test
    fun `an archive inside is looked into, and closing it clears the result`() = runVm {
        val session = opened(FakeSession(info()))
        session.inside = Result.success(Inside(listOf(InsideItem("a.txt", dir = false, size = 3))))
        val vm = viewModel()
        advanceUntilIdle()
        vm.lookInside(entry("mods.zip"))
        assertEquals(InsideState("mods.zip"), vm.state.value.inside)
        advanceUntilIdle()
        assertEquals("a.txt", vm.state.value.inside?.found?.items?.single()?.path)
        vm.closeInside()
        assertNull(vm.state.value.inside)

        session.inside = Result.failure(IllegalStateException("broken"))
        vm.lookInside(entry("mods.zip"))
        advanceUntilIdle()
        assertEquals("broken", vm.state.value.inside?.error)
        vm.onHidden()
        assertNull(vm.state.value.inside)
    }

    @Test
    fun `a ZIP is closed while it is changed and read again after`() = runVm {
        val session = opened(FakeSession(info(primary = "/storage/emulated/0/a.zip")))
        val vm = viewModel()
        advanceUntilIdle()
        assertTrue(vm.state.value.canEdit)
        val asked = mutableListOf<FileOperation>()
        vm.edit(ZipChanges(remove = listOf("photos"))) { asked += it; assertTrue(session.closed); 7L }
        assertEquals(listOf<FileOperation>(FileOperation.EditZip("/storage/emulated/0/a.zip", null, ZipChanges(remove = listOf("photos")))), asked)
        advanceUntilIdle()
        assertTrue("stays closed meanwhile", vm.state.value.status is ArchiveStatus.Opening)
        opened(FakeSession(info(primary = "/storage/emulated/0/a.zip")))
        vm.onEditFinished()
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)
    }

    @Test
    fun `only a whole fresh ZIP can be changed`() = runVm {
        val good = ArchiveUiState("p", "t", ArchiveStatus.Ready, info = info(primary = "/storage/emulated/0/a.zip"))
        assertTrue(good.canEdit)
        for (bad in listOf("/storage/emulated/0/a.7z", "/data/user/0/app/cache/a.zip")) assertFalse(good.copy(info = info(primary = bad)).canEdit)
        assertFalse(good.copy(info = good.info!!.copy(parts = listOf("a.z01", "a.zip"))).canEdit)
        assertFalse(good.copy(info = good.info.copy(nameEncoding = "cp932")).canEdit)
    }

    @Test
    fun `a name that says tar skips the layer`() = runVm {
        archives.results += OpenResult.Opened(FakeSession(info()))
        archives.layer = StreamLayer(format = "XZ", innerName = "x.tar", innerIsTar = true)
        val vm = viewModel(path = "/sdcard/Download/x.tar.xz")
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)
    }

    @Test
    fun `picked items are handed over together and the selection ends`() = runVm {
        opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        vm.openDir("photos")
        advanceUntilIdle()
        val (a, b) = vm.state.value.contents.entries!!
        vm.toggleSelected(a)
        vm.toggleSelected(a)
        assertFalse(vm.state.value.selecting)
        vm.toggleSelected(a)
        vm.invertSelection()
        assertEquals(listOf(b.path), vm.state.value.selection.map { it.path })
        val picks = vm.picksOf(vm.state.value.selection)!!
        assertEquals(ARCHIVE to listOf(b), picks.archive to picks.items)
        vm.selectAll()
        assertEquals(2, vm.state.value.selection.size)
        assertEquals(listOf(a, b), vm.picksOf(vm.state.value.selection)!!.items)
        vm.clearSelection()
        assertFalse(vm.state.value.selecting)
        vm.selectAll()
        vm.up()
        assertFalse("a new folder starts unselected", vm.state.value.selecting)
    }

    @Test
    fun `items inside a picked folder are dropped and names stay apart`() {
        val folder = entry("photos", dir = true)
        val inside = entry("a.jpg", parent = "photos")
        val one = entry("a.jpg", parent = "x")
        val two = entry("A.jpg", parent = "y")
        val items = outermost(listOf(inside, folder, one, two))
        assertEquals(listOf(folder, one, two), items)
        assertEquals(listOf("photos", "a.jpg", "A (2).jpg"), freeTargets(items, java.io.File("/nowhere")).map { it.name })
    }

    @Test
    fun `password needed, then wrong, then right`() = runVm {
        val session = FakeSession(info())
        archives.results += OpenResult.PasswordNeeded
        archives.results += OpenResult.WrongPassword
        archives.results += OpenResult.Opened(session)
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Password(wrong = false), vm.state.value.status)

        vm.onPasswordChange("bad")
        vm.submitPassword()
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Password(wrong = true), vm.state.value.status)
        assertEquals("the field is cleared for the next try", "", vm.state.value.passwordDraft)

        vm.onPasswordChange("good")
        vm.submitPassword()
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)
        assertEquals(listOf(null, "bad", "good"), archives.passwords)

        // The password that opened it goes along with the extraction.
        vm.start()
        advanceUntilIdle()
        assertEquals("good", (tasks.submitted.single().first as TaskRequest.Extract).password)
    }

    @Test
    fun `a picked name encoding reopens the archive and goes with the extraction`() = runVm {
        archives.results += OpenResult.Opened(FakeSession(info().copy(nameEncoding = "cp437")))
        val vm = viewModel()
        advanceUntilIdle()
        vm.setNameEncoding("cp437")
        advanceUntilIdle()
        assertEquals("the same encoding doesn't reopen", listOf<String?>(null), archives.names)
        vm.setNameEncoding("cp932")
        advanceUntilIdle()
        assertEquals(listOf(null, "cp932"), archives.names)
        vm.start()
        advanceUntilIdle()
        assertEquals("cp932", (tasks.submitted.single().first as TaskRequest.Extract).nameEncoding)
    }

    @Test
    fun `an empty password is not submitted`() = runVm {
        archives.results += OpenResult.PasswordNeeded
        val vm = viewModel()
        advanceUntilIdle()
        vm.submitPassword()
        advanceUntilIdle()
        assertEquals(1, archives.passwords.size)
    }

    @Test
    fun `cancelling the password closes the screen`() = runVm {
        archives.results += OpenResult.PasswordNeeded
        val vm = viewModel()
        advanceUntilIdle()
        vm.effects.test {
            vm.cancelPassword()
            assertEquals(ArchiveEffect.Close, awaitItem())
        }
    }

    @Test
    fun `reading progress shows while a compressed tar is read`() = runVm {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = object : io.github.xnick417x.hatch.engine.ArchiveRepository by archives {
            override suspend fun openNamed(path: String, password: String?, names: String?, onReading: (Long, Long) -> Unit): OpenResult {
                onReading(25, 100)
                gate.await()
                return OpenResult.PasswordNeeded
            }
        }
        val vm = ArchiveViewModel(SavedStateHandle(mapOf(ArchiveViewModel.KEY_PATH to ARCHIVE)), slow, tasks, settings, places)
        runCurrent()
        assertEquals(ArchiveStatus.Opening(0.25f), vm.state.value.status)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Password(false), vm.state.value.status)
    }

    @Test
    fun `an unsupported RAR says it needs a build with RAR support`() = runVm {
        archives.results += OpenResult.Failed(ErrorKind.UNSUPPORTED, "RAR is not supported")
        val vm = viewModel(path = "/sdcard/game.rar")
        advanceUntilIdle()
        val status = vm.state.value.status as ArchiveStatus.Failed
        assertEquals(ErrorKind.UNSUPPORTED, status.kind)
        assertTrue(status.needsRarBuild)
    }

    @Test
    fun `a RAR build does not blame RAR support`() = runVm {
        val withRar = FakeArchiveRepository(info = EngineInfo("test", rar = true))
        withRar.results += OpenResult.Failed(ErrorKind.UNSUPPORTED, "odd")
        val vm = ArchiveViewModel(SavedStateHandle(mapOf(ArchiveViewModel.KEY_PATH to "/sdcard/x.rar")), withRar, tasks, settings, places)
        advanceUntilIdle()
        assertFalse((vm.state.value.status as ArchiveStatus.Failed).needsRarBuild)
    }

    @Test
    fun `retry opens again after a failure`() = runVm {
        archives.results += OpenResult.Failed(ErrorKind.DAMAGED, "CRC mismatch")
        archives.results += OpenResult.Opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        assertTrue(vm.state.value.status is ArchiveStatus.Failed)
        vm.retry()
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)
    }

    @Test
    fun `getting file access back retries a failed open`() = runVm {
        archives.results += OpenResult.Failed(ErrorKind.FAILED, "Permission denied")
        archives.results += OpenResult.Opened(FakeSession(info()))
        val vm = viewModel()
        vm.onAccessChanged(false)
        advanceUntilIdle()
        assertEquals(StartBlock.NO_ACCESS, vm.state.value.testBlock)
        vm.onAccessChanged(true)
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)
    }

    @Test
    fun `an unavailable engine opens nothing`() = runVm {
        archives.results += OpenResult.Opened(FakeSession(info()))
        val vm = viewModel(engineUnavailable = true)
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Unavailable("no library"), vm.state.value.status)
        assertTrue(archives.passwords.isEmpty())
    }

    // Browsing

    @Test
    fun `folders open, list folders first and go back up`() = runVm {
        opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(listOf("photos"), vm.state.value.contents.entries?.map { it.name })
        vm.openDir("photos")
        advanceUntilIdle()
        assertEquals(listOf("a.jpg", "b.jpg"), vm.state.value.contents.entries?.map { it.name })
        assertTrue(vm.up())
        advanceUntilIdle()
        assertTrue(vm.state.value.contents.atTop)
        assertFalse("back at the top leaves the screen", vm.up())
    }

    @Test
    fun `a folder that can't be listed shows an error`() = runVm {
        opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        vm.openDir("missing")
        advanceUntilIdle()
        assertEquals("the archive has no folder missing", vm.state.value.contents.error)
    }

    @Test
    fun `search waits for typing to stop`() = runVm {
        val session = opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        vm.setSearchActive(true)
        vm.onQueryChange("a")
        advanceTimeBy(100)
        vm.onQueryChange("a.j")
        advanceUntilIdle()
        assertEquals(listOf("a.j"), session.searches)
        assertEquals(listOf("a.jpg"), vm.state.value.search.results?.map { it.name })

        vm.openResult(vm.state.value.search.results!!.single())
        advanceUntilIdle()
        assertFalse(vm.state.value.search.active)
        assertEquals("photos", vm.state.value.contents.dir)
    }

    // Planning

    @Test
    fun `the plan follows the destination and the keep switch`() = runVm {
        val session = opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        val o = vm.state.value.options!!
        assertEquals(Destination.HERE, o.destination)
        assertEquals("/storage/emulated/0/Download/photos", o.hereResult)
        assertEquals(PlanCall("/storage/emulated/0/Download", false, 100), session.planCalls.single())

        vm.setDestination(Destination.NEW_FOLDER)
        assertTrue(vm.state.value.plan.loading)
        assertEquals(StartBlock.PLANNING, vm.state.value.startBlock)
        advanceUntilIdle()
        assertEquals(PlanCall("/storage/emulated/0/Download/photos", false, 100), session.planCalls.last())

        // Two quick changes plan once, for the last.
        vm.setKeepArchive(true)
        advanceTimeBy(100)
        vm.setKeepArchive(false)
        vm.setKeepArchive(true)
        advanceUntilIdle()
        assertEquals(3, session.planCalls.size)
        assertEquals(PlanCall("/storage/emulated/0/Download/photos", true, 100), session.planCalls.last())
        assertFalse(vm.state.value.plan.loading)
        assertNull(vm.state.value.startBlock)
    }

    @Test
    fun `an archive with several things at its top gets a folder by default`() = runVm {
        opened(FakeSession(info(singleRoot = false)))
        val vm = viewModel()
        advanceUntilIdle()
        val o = vm.state.value.options!!
        assertTrue(o.hereAvailable)
        assertEquals(Destination.NEW_FOLDER, o.destination)
        vm.setDestination(Destination.HERE)
        assertEquals(Destination.HERE, vm.state.value.options!!.destination)
    }

    @Test
    fun `a plan that doesn't fit blocks extracting`() = runVm {
        opened(FakeSession(info(), planResult = { Result.success(plan(fits = false, normalFits = false)) }))
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(StartBlock.NO_SPACE, vm.state.value.startBlock)
        vm.start()
        advanceUntilIdle()
        assertTrue(tasks.submitted.isEmpty())
    }

    @Test
    fun `a failed plan can be retried and doesn't block extracting`() = runVm {
        var fail = true
        val session = opened(
            FakeSession(info(), planResult = { if (fail) Result.failure(IllegalStateException("statfs failed")) else Result.success(plan()) }),
        )
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("statfs failed", vm.state.value.plan.error)
        assertNull(vm.state.value.startBlock)
        fail = false
        vm.retryPlan()
        advanceUntilIdle()
        assertEquals(2, session.planCalls.size)
        assertTrue(vm.state.value.plan.plan!!.fits)
    }

    @Test
    fun `the switch to the other mode is offered and taken`() = runVm {
        val session = opened(
            FakeSession(info(), planResult = { Result.success(plan(fits = it.keepArchive, normalFits = true, inPlaceFits = false, keepArchive = it.keepArchive)) }),
        )
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(ModeOffer.KEEP_ARCHIVE, vm.state.value.verdict!!.offer)
        vm.acceptOffer(ModeOffer.KEEP_ARCHIVE)
        advanceUntilIdle()
        assertTrue(vm.state.value.options!!.keepArchive)
        assertTrue(session.planCalls.last().keepArchive)
        assertTrue(vm.state.value.verdict!!.fits)
    }

    @Test
    fun `an archive that refuses in place is always kept`() = runVm {
        val session = opened(FakeSession(info(inPlaceRefusal = "solid RAR archives can only be extracted whole")))
        val vm = viewModel()
        advanceUntilIdle()
        assertTrue(vm.state.value.options!!.keepForced)
        assertTrue(vm.state.value.options!!.keepArchive)
        vm.setKeepArchive(false)
        advanceUntilIdle()
        assertTrue(vm.state.value.options!!.keepArchive)
        assertTrue(session.planCalls.all { it.keepArchive })
    }

    @Test
    fun `settings give the defaults`() = runVm {
        settings.flow.value = Settings(keepFree = 7, verifyFirst = true, keepArchive = true)
        val session = opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        val o = vm.state.value.options!!
        assertTrue(o.keepArchive)
        assertTrue(o.verifyFirst)
        assertEquals(7L, session.planCalls.single().keepFree)
    }

    // Starting

    @Test
    fun `extracting next to the archive closes the session and asks for here`() = runVm {
        val session = opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        vm.effects.test {
            vm.start()
            advanceUntilIdle()
            assertEquals(ArchiveEffect.OpenFolder("/storage/emulated/0/Download"), awaitItem())
        }
        assertTrue(session.closed)
        assertEquals(listOf(ARCHIVE to true), places.recorded)
        val (request, name) = tasks.submitted.single()
        assertEquals("photos.zip", name)
        assertEquals(
            TaskRequest.Extract(
                archive = ARCHIVE,
                output = "/storage/emulated/0/Download",
                keepFree = 100,
                verifyFirst = false,
                keepArchive = false,
                password = null,
                here = false,
            ),
            request,
        )
    }

    @Test
    fun `extracting into a new folder names it`() = runVm {
        opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        vm.setDestination(Destination.NEW_FOLDER)
        vm.setVerifyFirst(true)
        advanceUntilIdle()
        vm.start()
        advanceUntilIdle()
        val request = tasks.submitted.single().first as TaskRequest.Extract
        assertEquals("/storage/emulated/0/Download/photos", request.output)
        assertFalse(request.here)
        assertTrue(request.verifyFirst)
    }

    @Test
    fun `extracting into a chosen folder puts the files there`() = runVm {
        val session = opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        val movies = folders.newFolder("Movies").path
        vm.chooseFolder("$movies/")
        advanceUntilIdle()
        assertEquals(Destination.CUSTOM, vm.state.value.options!!.destination)
        assertEquals(movies, session.planCalls.last().output)
        vm.setKeepArchive(true)
        advanceUntilIdle()
        vm.start()
        advanceUntilIdle()
        val request = tasks.submitted.single().first as TaskRequest.Extract
        assertEquals(movies, request.output)
        assertFalse(request.here)
        assertTrue(request.keepArchive)
    }

    @Test
    fun `testing closes the session and submits a test`() = runVm {
        val session = opened(FakeSession(info(password = "pw")))
        val vm = viewModel()
        advanceUntilIdle()
        vm.test()
        advanceUntilIdle()
        assertTrue(session.closed)
        assertEquals(TaskRequest.Test(ARCHIVE, "pw"), tasks.submitted.single().first)
        assertTrue("tests are not recents", places.recorded.isEmpty())
    }

    @Test
    fun `a half-extracted archive continues where it was going`() = runVm {
        val session = opened(FakeSession(info(state = "resume", keepsArchive = true, output = "/storage/emulated/0/Out")))
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(ArchiveState.RESUME, vm.state.value.archiveState)
        assertEquals(PlanCall("/storage/emulated/0/Out", true, 100), session.planCalls.single())
        vm.start()
        advanceUntilIdle()
        val request = tasks.submitted.single().first as TaskRequest.Extract
        assertEquals("/storage/emulated/0/Out", request.output)
        assertFalse(request.here)
        assertTrue(request.keepArchive)
        assertTrue(session.closed)
    }

    @Test
    fun `a half-extracted archive can be restored`() = runVm {
        val session = opened(FakeSession(info(state = "resume")))
        val vm = viewModel()
        advanceUntilIdle()
        vm.restore()
        advanceUntilIdle()
        assertTrue(session.closed)
        assertEquals(TaskRequest.Restore(ARCHIVE), tasks.submitted.single().first)
    }

    @Test
    fun `an orphan only needs finishing`() = runVm {
        val session = opened(FakeSession(info(state = "orphan", output = "/storage/emulated/0/Out")))
        val vm = viewModel()
        advanceUntilIdle()
        assertTrue("the clean up needs no plan", session.planCalls.isEmpty())
        assertNull(vm.state.value.startBlock)
        vm.start()
        advanceUntilIdle()
        val request = tasks.submitted.single().first as TaskRequest.Extract
        assertEquals("/storage/emulated/0/Out", request.output)
        assertFalse(request.here)
    }

    @Test
    fun `starting twice submits once`() = runVm {
        opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        vm.start()
        vm.start()
        advanceUntilIdle()
        assertEquals(1, tasks.submitted.size)
    }

    // Tasks running for this archive

    @Test
    fun `an active task found first keeps the archive closed until it stops`() = runVm {
        tasks.set(task(5, ARCHIVE, TaskPhase.WORKING))
        opened(FakeSession(info(state = "resume")))
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(5L, (vm.state.value.status as ArchiveStatus.Busy).task.id)
        assertTrue("nothing was opened", archives.passwords.isEmpty())

        vm.pauseTask()
        assertEquals(listOf(5L), tasks.paused)
        vm.effects.test {
            vm.openTask()
            assertEquals(ArchiveEffect.OpenTask(5), awaitItem())
        }

        tasks.update(5) { it.copy(phase = TaskPhase.PAUSED) }
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)
        assertEquals(ArchiveState.RESUME, vm.state.value.archiveState)
    }

    @Test
    fun `a task for the first volume counts when a later one was opened`() = runVm {
        archives.located = "/sdcard/game.7z.001"
        tasks.set(task(5, "/sdcard/game.7z.001", TaskPhase.QUEUED))
        opened(FakeSession(info(primary = "/sdcard/game.7z.001")))
        val vm = viewModel(path = "/sdcard/game.7z.002")
        advanceUntilIdle()
        assertTrue(vm.state.value.status is ArchiveStatus.Busy)
    }

    @Test
    fun `a task started elsewhere closes the session, and its end shows where the files went`() = runVm {
        val session = opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)

        tasks.set(task(7, ARCHIVE, TaskPhase.WORKING))
        advanceUntilIdle()
        assertTrue(session.closed)
        assertTrue(vm.state.value.status is ArchiveStatus.Busy)

        tasks.update(7) { it.copy(phase = TaskPhase.EXTRACTED, output = "/storage/emulated/0/Download/photos") }
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Extracted("/storage/emulated/0/Download/photos", keptArchive = false), vm.state.value.status)
    }

    @Test
    fun `tasks for other archives are ignored`() = runVm {
        tasks.set(task(5, "/sdcard/other.zip", TaskPhase.WORKING))
        opened(FakeSession(info()))
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)
    }

    @Test
    fun `a pane taken off screen lets go of the archive and opens it again on return`() = runVm {
        val first = FakeSession(info())
        val second = FakeSession(info())
        archives.results += OpenResult.Opened(first)
        archives.results += OpenResult.Opened(second)
        val vm = viewModel()
        advanceUntilIdle()
        vm.onHidden()
        assertTrue(first.closed)
        vm.onShown()
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)
        assertFalse(second.closed)
        assertEquals(2, archives.passwords.size)
    }

    @Test
    fun `a task ending off screen waits for the screen before reopening`() = runVm {
        tasks.set(task(5, ARCHIVE, TaskPhase.WORKING))
        opened(FakeSession(info(state = "resume")))
        val vm = viewModel()
        advanceUntilIdle()
        vm.onHidden()
        tasks.update(5) { it.copy(phase = TaskPhase.PAUSED) }
        advanceUntilIdle()
        assertTrue(archives.passwords.isEmpty())
        vm.onShown()
        advanceUntilIdle()
        assertEquals(ArchiveStatus.Ready, vm.state.value.status)
    }

    @Test
    fun `a remembered folder that is gone falls back to the top`() = runVm {
        opened(FakeSession(info()))
        val vm = viewModel(saved = mapOf("archive_dir" to "photos/extracted"))
        advanceUntilIdle()
        assertTrue(vm.state.value.contents.atTop)
        assertEquals(listOf("photos"), vm.state.value.contents.entries?.map { it.name })
    }

    @Test
    fun `leaving the screen closes the session`() = runVm {
        val session = opened(FakeSession(info()))
        viewModel()
        advanceUntilIdle()
        store.clear()
        assertTrue(session.closed)
    }
}
