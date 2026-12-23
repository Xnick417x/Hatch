package io.github.xnick417x.hatch.feature.settings

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import io.github.xnick417x.hatch.data.DualPane
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.ThemeMode
import io.github.xnick417x.hatch.files.ShizukuAnswer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val gb = 1_000_000_000L
    private val about = AboutInfo(appVersion = "1.0", engineVersion = "0.2.0", rarIncluded = true, engineAvailable = true)

    private fun viewModel(
        repo: FakeSettingsRepository,
        saved: SavedStateHandle = SavedStateHandle(),
        aboutInfo: suspend () -> AboutInfo = { about },
    ) = SettingsViewModel(repo, aboutInfo, saved)

    @Test
    fun loadsSettingsAndAbout() {
        val repo = FakeSettingsRepository(Settings(showHidden = true))
        val vm = viewModel(repo)
        val state = vm.state.value
        assertFalse(state.loading)
        assertFalse(state.loadFailed)
        assertTrue(state.settings.showHidden)
        assertEquals(about, state.about)
        assertFalse(state.engineUnavailable)
    }

    @Test
    fun everySettingIsWrittenThroughTheRepository() {
        val repo = FakeSettingsRepository()
        val vm = viewModel(repo)
        val cases: List<Pair<() -> Unit, (Settings) -> Boolean>> = listOf(
            { vm.setThemeMode(ThemeMode.DARK) } to { s -> s.themeMode == ThemeMode.DARK },
            { vm.setShowSystemFolders(true) } to { s -> s.showSystemFolders },
            { vm.setDynamicColor(false) } to { s -> !s.dynamicColor },
            { vm.setPureBlack(true) } to { s -> s.pureBlack },
            { vm.setHighContrast(true) } to { s -> s.highContrast },
            { vm.setVerifyFirst(true) } to { s -> s.verifyFirst },
            { vm.setKeepArchive(true) } to { s -> s.keepArchive },
            { vm.setOpenWhenDone(true) } to { s -> s.openWhenDone },
            { vm.setDeleteSourceAfterCompress(true) } to { s -> s.deleteSourceAfterCompress },
            { vm.setCreateSeparateArchives(true) } to { s -> s.createSeparateArchives },
            { vm.setShowHidden(true) } to { s -> s.showHidden },
            { vm.setShowThumbnails(false) } to { s -> !s.showThumbnails },
            { vm.setFoldersFirst(false) } to { s -> !s.sort.foldersFirst },
            { vm.setDualPane(DualPane.OFF) } to { s -> s.dualPane == DualPane.OFF },
            { vm.setDualPaneMode(true) } to { s -> s.dualPaneMode },
            { vm.setUseTrash(false) } to { s -> !s.useTrash },
            { vm.setTrashDays(90) } to { s -> s.trashDays == 90 },
            { vm.setConfirmDelete(false) } to { s -> !s.confirmDelete },
            { vm.stepKeepFree(1) } to { s -> s.keepFree == 5 * gb / 2 },
        )
        cases.forEachIndexed { index, (act, check) ->
            act()
            assertEquals("write count after case $index", index + 1, repo.writes)
            assertTrue("case $index reached the repository", check(repo.current.value))
            assertEquals("case $index reached the state", repo.current.value, vm.state.value.settings)
        }
    }

    @Test
    fun oneOfDynamicGreenAndYellowIsAlwaysOn() {
        val repo = FakeSettingsRepository()
        val vm = viewModel(repo)
        fun on() = repo.current.value.let { if (it.dynamicColor && it.hatchZipYellow) "both" else if (it.dynamicColor) "dynamic" else if (it.hatchZipYellow) "yellow" else "green" }
        assertEquals("dynamic", on())
        val steps: List<Pair<() -> Unit, String>> = listOf(
            { vm.setHatchZipYellow(true) } to "yellow",
            { vm.setDynamicColor(true) } to "dynamic",
            { vm.setDynamicColor(false) } to "green",
            { vm.setHatchZipYellow(true) } to "yellow",
            { vm.setHatchZipYellow(false) } to "dynamic",
            { vm.setHatchGreen(true) } to "green",
            { vm.setHatchGreen(false) } to "dynamic",
            { vm.setHatchZipYellow(true) } to "yellow",
            { vm.setHatchGreen(true) } to "green",
        )
        steps.forEachIndexed { index, (act, expected) ->
            act()
            assertEquals("after step $index", expected, on())
        }
    }

    @Test
    fun turningShizukuOnShowsSystemFoldersAndOffLeavesThem() {
        val repo = FakeSettingsRepository()
        val vm = SettingsViewModel(repo, { about }, SavedStateHandle(), requestShizuku = { ShizukuAnswer.GRANTED })
        vm.setShizukuAccess(true)
        assertTrue(repo.current.value.shizukuAccess)
        assertTrue(repo.current.value.showSystemFolders)
        vm.setShizukuAccess(false)
        assertFalse(repo.current.value.shizukuAccess)
        assertTrue(repo.current.value.showSystemFolders)
    }

    @Test
    fun shizukuNotRunningChangesNothing() {
        val repo = FakeSettingsRepository()
        val vm = SettingsViewModel(repo, { about }, SavedStateHandle(), requestShizuku = { ShizukuAnswer.NOT_RUNNING })
        vm.setShizukuAccess(true)
        assertFalse(repo.current.value.shizukuAccess)
        assertFalse(repo.current.value.showSystemFolders)
    }

    @Test
    fun outOfRangeValuesAreClampedBeforeWriting() {
        val repo = FakeSettingsRepository()
        val vm = viewModel(repo)
        vm.setTrashDays(0)
        assertEquals(1, repo.current.value.trashDays)
        vm.setTrashDays(5000)
        assertEquals(365, repo.current.value.trashDays)
    }

    @Test
    fun foldersFirstKeepsTheRestOfTheSortOrder() {
        val repo = FakeSettingsRepository()
        val vm = viewModel(repo)
        val before = repo.current.value.sort
        vm.setFoldersFirst(false)
        assertEquals(before.copy(foldersFirst = false), repo.current.value.sort)
    }

    @Test
    fun draggingWritesOnlyWhenTheFingerLifts() {
        val repo = FakeSettingsRepository(Settings(keepFree = 2 * gb))
        val vm = viewModel(repo)
        vm.dragKeepFree(3 * gb)
        vm.dragKeepFree(4 * gb + 100)
        assertEquals(0, repo.writes)
        assertEquals(4 * gb, vm.state.value.keepFree)
        assertEquals(2 * gb, vm.state.value.settings.keepFree)

        vm.commitKeepFree()
        assertEquals(1, repo.writes)
        assertEquals(4 * gb, repo.current.value.keepFree)
        assertNull(vm.state.value.keepFreeDraft)
        assertEquals(4 * gb, vm.state.value.keepFree)
    }

    @Test
    fun releasingOnTheSameValueWritesNothing() {
        val repo = FakeSettingsRepository(Settings(keepFree = 2 * gb))
        val vm = viewModel(repo)
        vm.dragKeepFree(2 * gb)
        vm.commitKeepFree()
        assertEquals(0, repo.writes)
        assertNull(vm.state.value.keepFreeDraft)
    }

    @Test
    fun steppingStopsAtTheEnds() {
        val repo = FakeSettingsRepository(Settings(keepFree = 0))
        val vm = viewModel(repo)
        vm.stepKeepFree(-1)
        assertEquals(0, repo.writes)
        repo.current.value = repo.current.value.copy(keepFree = KeepFree.MAX)
        vm.stepKeepFree(1)
        assertEquals(0, repo.writes)
        vm.stepKeepFree(-1)
        assertEquals(KeepFree.MAX - KeepFree.STEP, repo.current.value.keepFree)
    }

    @Test
    fun aFailedWriteIsReportedAndTheSliderSnapsBack() = runTest {
        val repo = FakeSettingsRepository(Settings(keepFree = 2 * gb))
        val vm = viewModel(repo)
        repo.failWrites = true
        vm.effects.test {
            vm.dragKeepFree(6 * gb)
            vm.commitKeepFree()
            assertEquals(SettingsEffect.SaveFailed, awaitItem())
            vm.setShowHidden(true)
            assertEquals(SettingsEffect.SaveFailed, awaitItem())
        }
        assertNull(vm.state.value.keepFreeDraft)
        assertEquals(2 * gb, vm.state.value.keepFree)
        assertFalse(vm.state.value.settings.showHidden)
    }

    @Test
    fun aFailedReadShowsAnErrorUntilRetried() {
        val repo = FakeSettingsRepository(Settings(pureBlack = true))
        repo.failReads = true
        val vm = viewModel(repo)
        assertTrue(vm.state.value.loadFailed)
        assertFalse(vm.state.value.loading)

        repo.failReads = false
        vm.retry()
        assertFalse(vm.state.value.loadFailed)
        assertTrue(vm.state.value.settings.pureBlack)
    }

    @Test
    fun theSelectedCategorySurvivesRecreation() {
        val saved = SavedStateHandle()
        val repo = FakeSettingsRepository()
        val vm = viewModel(repo, saved)
        assertEquals(SettingsCategory.APPEARANCE, vm.state.value.category)
        vm.selectCategory(SettingsCategory.ABOUT)
        assertEquals(SettingsCategory.ABOUT, vm.state.value.category)
        assertEquals(0, repo.writes)

        val recreated = viewModel(repo, saved)
        assertEquals(SettingsCategory.ABOUT, recreated.state.value.category)
    }

    @Test
    fun anUnknownSavedCategoryFallsBack() {
        val vm = viewModel(FakeSettingsRepository(), SavedStateHandle(mapOf("category" to "GONE")))
        assertEquals(SettingsCategory.APPEARANCE, vm.state.value.category)
    }

    @Test
    fun anEngineThatFailedToLoadIsReported() {
        val vm = viewModel(FakeSettingsRepository(), aboutInfo = { about.copy(engineAvailable = false, rarIncluded = false) })
        assertTrue(vm.state.value.engineUnavailable)
    }

    @Test
    fun aboutThatThrowsCountsAsUnavailable() {
        val vm = viewModel(FakeSettingsRepository(), aboutInfo = { error("no engine") })
        assertTrue(vm.state.value.engineUnavailable)
        assertNull(vm.state.value.about?.appVersion)
    }
}
