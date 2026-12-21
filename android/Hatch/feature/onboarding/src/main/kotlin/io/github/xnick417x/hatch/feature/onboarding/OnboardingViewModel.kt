package io.github.xnick417x.hatch.feature.onboarding

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xnick417x.hatch.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OnboardingUiState(
    val pages: List<OnboardingPage>,
    val formats: List<FormatLabel>,
    // False when the engine failed to load; extraction is off.
    val engineAvailable: Boolean,
    // The person chose "Not now" for All files access and has seen what that costs.
    val storageDeferred: Boolean = false,
    // Asked at least once, so a refusal differs from "not asked".
    val notificationsAsked: Boolean = false,
    // Saving the finished flag is in flight; buttons stay disabled so it runs once.
    val finishing: Boolean = false,
)

sealed interface OnboardingEffect {
    data object Done : OnboardingEffect
}

class OnboardingViewModel(
    private val settings: SettingsRepository,
    engineAvailable: Boolean,
    sdkInt: Int,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val _state = MutableStateFlow(
        OnboardingUiState(
            pages = onboardingPages(sdkInt),
            formats = FormatLabel.entries,
            engineAvailable = engineAvailable,
            storageDeferred = savedState[KEY_DEFERRED] ?: false,
            notificationsAsked = savedState[KEY_ASKED] ?: false,
        ),
    )
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    private val _effects = Channel<OnboardingEffect>(Channel.BUFFERED)
    val effects: Flow<OnboardingEffect> = _effects.receiveAsFlow()

    fun deferStorage() {
        savedState[KEY_DEFERRED] = true
        _state.update { it.copy(storageDeferred = true) }
    }

    fun notificationsRequested() {
        savedState[KEY_ASKED] = true
        _state.update { it.copy(notificationsAsked = true) }
    }

    // Start and Skip both end here.
    fun finish() {
        if (_state.value.finishing) return
        _state.update { it.copy(finishing = true) }
        viewModelScope.launch {
            try {
                settings.update { it.copy(onboardingDone = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An unwritable settings file must not trap the person here.
            }
            _effects.send(OnboardingEffect.Done)
        }
    }

    private companion object {
        const val KEY_DEFERRED = "storage_deferred"
        const val KEY_ASKED = "notifications_asked"
    }
}
