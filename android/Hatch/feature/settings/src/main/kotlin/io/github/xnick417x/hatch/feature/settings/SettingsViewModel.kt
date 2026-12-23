package io.github.xnick417x.hatch.feature.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xnick417x.hatch.data.DualPane
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.SettingsRepository
import io.github.xnick417x.hatch.data.ThemeMode
import io.github.xnick417x.hatch.files.ShizukuAccess
import io.github.xnick417x.hatch.files.ShizukuAnswer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val settings: Settings = Settings(),
    // Where the slider is while a finger is on it; written when the finger lifts.
    val keepFreeDraft: Long? = null,
    val category: SettingsCategory = SettingsCategory.APPEARANCE,
    // Null until it has been read.
    val about: AboutInfo? = null,
    // Shizuku is running and allows Hatch.
    val shizukuReady: Boolean = false,
) {
    val keepFree: Long get() = keepFreeDraft ?: settings.keepFree
    val engineUnavailable: Boolean get() = about?.engineAvailable == false
}

sealed interface SettingsEffect {
    data object SaveFailed : SettingsEffect
    data object ShizukuNotRunning : SettingsEffect
    data object ShizukuDenied : SettingsEffect
}

class SettingsViewModel(
    private val repository: SettingsRepository,
    private val loadAbout: suspend () -> AboutInfo,
    private val savedState: SavedStateHandle,
    private val requestShizuku: suspend () -> ShizukuAnswer = { ShizukuAccess.request() },
    private val shizukuReady: Flow<Boolean> = ShizukuAccess.ready,
) : ViewModel() {

    private val _state = MutableStateFlow(
        SettingsUiState(
            category = savedState.get<String>(KEY_CATEGORY)
                ?.let { name -> SettingsCategory.entries.firstOrNull { it.name == name } }
                ?: SettingsCategory.APPEARANCE,
        ),
    )
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private val _effects = Channel<SettingsEffect>(Channel.BUFFERED)
    val effects: Flow<SettingsEffect> = _effects.receiveAsFlow()

    private var collector: Job? = null

    init {
        observe()
        viewModelScope.launch { shizukuReady.collect { on -> _state.update { it.copy(shizukuReady = on) } } }
        viewModelScope.launch {
            val about = runCatching { loadAbout() }.getOrElse { e ->
                if (e is CancellationException) throw e
                AboutInfo(appVersion = null, engineVersion = "", rarIncluded = false, engineAvailable = false)
            }
            _state.update { it.copy(about = about) }
        }
    }

    private fun observe() {
        collector?.cancel()
        _state.update { it.copy(loading = true, loadFailed = false) }
        collector = viewModelScope.launch {
            repository.settings
                .catch { _state.update { it.copy(loading = false, loadFailed = true) } }
                .collect { settings ->
                    _state.update { current ->
                        // The slider keeps its own value until the write it started comes back.
                        val draft = current.keepFreeDraft?.takeIf { it != settings.keepFree }
                        current.copy(loading = false, loadFailed = false, settings = settings, keepFreeDraft = draft)
                    }
                }
        }
    }

    fun retry() = observe()

    fun selectCategory(category: SettingsCategory) {
        savedState[KEY_CATEGORY] = category.name
        _state.update { it.copy(category = category) }
    }

    fun setThemeMode(mode: ThemeMode) = write { it.copy(themeMode = mode) }
    // One of dynamic color, green and yellow is always on; green is neither of the others.
    fun setDynamicColor(on: Boolean) = write { it.copy(dynamicColor = on, hatchZipYellow = false) }

    fun setHatchGreen(on: Boolean) = write { it.copy(dynamicColor = !on, hatchZipYellow = false) }

    fun setHatchZipYellow(on: Boolean) = write { it.copy(dynamicColor = !on, hatchZipYellow = on) }
    fun setPureBlack(on: Boolean) = write { it.copy(pureBlack = on) }
    fun setHighContrast(on: Boolean) = write { it.copy(highContrast = on) }

    // Moves the slider without saving, so a drag is one write rather than dozens.
    fun dragKeepFree(bytes: Long) {
        _state.update { it.copy(keepFreeDraft = KeepFree.snap(bytes)) }
    }

    fun commitKeepFree() {
        val current = _state.value
        val draft = current.keepFreeDraft ?: return
        if (draft == current.settings.keepFree) {
            _state.update { it.copy(keepFreeDraft = null) }
            return
        }
        write(onFailure = { _state.update { it.copy(keepFreeDraft = null) } }) { it.copy(keepFree = draft) }
    }

    fun stepKeepFree(delta: Int) {
        val next = KeepFree.step(_state.value.keepFree, delta)
        _state.update { it.copy(keepFreeDraft = null) }
        if (next != _state.value.settings.keepFree) write { it.copy(keepFree = next) }
    }

    fun setVerifyFirst(on: Boolean) = write { it.copy(verifyFirst = on) }
    fun setKeepArchive(on: Boolean) = write { it.copy(keepArchive = on) }
    fun setOpenWhenDone(on: Boolean) = write { it.copy(openWhenDone = on) }
    fun clearExtractChoice() = write { it.copy(extractDestination = null, extractFolder = null) }
    // Deleting during and after compressing are exclusive: one turns the other off.
    fun setDeleteSourceAfterCompress(on: Boolean) = write { it.copy(deleteSourceAfterCompress = on, deleteSourceDuringCompress = it.deleteSourceDuringCompress && !on) }
    fun setDeleteSourceDuringCompress(on: Boolean) = write { it.copy(deleteSourceDuringCompress = on, deleteSourceAfterCompress = it.deleteSourceAfterCompress && !on) }
    fun setCreateSeparateArchives(on: Boolean) = write { it.copy(createSeparateArchives = on) }

    fun setShowHidden(on: Boolean) = write { it.copy(showHidden = on) }
    fun setShowSystemFolders(on: Boolean) = write { it.copy(showSystemFolders = on) }
    fun setShowThumbnails(on: Boolean) = write { it.copy(showThumbnails = on) }
    fun setRemoteThumbnails(on: Boolean) = write { it.copy(remoteThumbnails = on) }
    fun setFoldersFirst(on: Boolean) = write { it.copy(sort = it.sort.copy(foldersFirst = on)) }
    fun setDualPane(mode: DualPane) = write { it.copy(dualPane = mode) }
    fun setDualPaneMode(on: Boolean) = write { it.copy(dualPaneMode = on) }
    fun setUseTrash(on: Boolean) = write { it.copy(useTrash = on) }
    fun setTrashDays(days: Int) = write { it.copy(trashDays = days.coerceIn(TrashDays.MIN, TrashDays.MAX)) }
    fun setConfirmDelete(on: Boolean) = write { it.copy(confirmDelete = on) }
    fun setLocalAppStorage(on: Boolean) = write { it.copy(localAppStorage = on) }
    fun setNetworkEnabled(on: Boolean) = write { it.copy(networkEnabled = on) }

    // On asks Shizuku first, and shows the system folders it can open.
    fun setShizukuAccess(on: Boolean) {
        if (!on) {
            write { it.copy(shizukuAccess = false) }
            return
        }
        viewModelScope.launch {
            when (requestShizuku()) {
                ShizukuAnswer.GRANTED -> write { it.copy(shizukuAccess = true, showSystemFolders = true) }
                ShizukuAnswer.DENIED -> _effects.send(SettingsEffect.ShizukuDenied)
                ShizukuAnswer.NOT_RUNNING -> _effects.send(SettingsEffect.ShizukuNotRunning)
            }
        }
    }
    fun setShowServersOnHome(on: Boolean) = write { it.copy(showServersOnHome = on) }

    private fun write(onFailure: () -> Unit = {}, transform: (Settings) -> Settings) {
        viewModelScope.launch {
            try {
                repository.update(transform)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure()
                _effects.send(SettingsEffect.SaveFailed)
            }
        }
    }

    private companion object {
        const val KEY_CATEGORY = "category"
    }
}
