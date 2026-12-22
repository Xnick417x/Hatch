package io.github.xnick417x.hatch.feature.onboarding

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OnboardingViewModelTest {
    private class FakeSettings(var failWith: Exception? = null) : SettingsRepository {
        val state = MutableStateFlow(Settings())
        var updates = 0
        override val settings: Flow<Settings> = state
        override suspend fun update(transform: (Settings) -> Settings) {
            updates++
            failWith?.let { throw it }
            state.value = transform(state.value)
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        settings: SettingsRepository = FakeSettings(),
        engine: Boolean = true,
        sdk: Int = 34,
        saved: SavedStateHandle = SavedStateHandle(),
    ) = OnboardingViewModel(settings, engine, sdk, saved)

    @Test
    fun `initial state reflects the device and the engine`() {
        val state = viewModel(engine = false, sdk = 31).state.value
        assertEquals(onboardingPages(31), state.pages)
        assertEquals(FormatLabel.entries, state.formats)
        assertFalse(state.engineAvailable)
        assertFalse(state.storageDeferred)
        assertFalse(state.finishing)
    }

    @Test
    fun `finish saves the flag and then signals done`() = runTest {
        val settings = FakeSettings()
        val vm = viewModel(settings = settings)
        vm.effects.test {
            vm.finish()
            assertEquals(OnboardingEffect.Done, awaitItem())
        }
        assertTrue(settings.state.value.onboardingDone)
        assertTrue(vm.state.value.finishing)
    }

    @Test
    fun `finish runs once even when tapped twice`() = runTest {
        val settings = FakeSettings()
        val vm = viewModel(settings = settings)
        vm.effects.test {
            vm.finish()
            vm.finish()
            assertEquals(OnboardingEffect.Done, awaitItem())
            expectNoEvents()
        }
        assertEquals(1, settings.updates)
    }

    @Test
    fun `a failed save still lets the person in`() = runTest {
        val vm = viewModel(settings = FakeSettings(failWith = IOException("disk full")))
        vm.effects.test {
            vm.finish()
            assertEquals(OnboardingEffect.Done, awaitItem())
        }
    }

    @Test
    fun `not now and the notification request survive process death`() {
        val saved = SavedStateHandle()
        val first = viewModel(saved = saved)
        first.deferStorage()
        first.notificationsRequested()
        assertTrue(first.state.value.storageDeferred)

        val restored = viewModel(saved = saved).state.value
        assertTrue(restored.storageDeferred)
        assertTrue(restored.notificationsAsked)
    }
}
