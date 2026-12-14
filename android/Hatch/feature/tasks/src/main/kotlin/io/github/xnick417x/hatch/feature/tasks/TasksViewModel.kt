package io.github.xnick417x.hatch.feature.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.engine.TaskRepository
import io.github.xnick417x.hatch.files.FileRepository
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationsRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn

data class TaskCard(
    val task: TaskState,
    val phase: PhaseLabel,
    val actions: List<TaskAction>,
)

data class OperationCard(
    val operation: OperationState,
    val actions: List<OperationAction>,
    val showFolder: String?,
)

data class TasksUiState(
    val loading: Boolean = true,
    val tasks: List<TaskCard> = emptyList(),
    val operations: List<OperationCard> = emptyList(),
    val canClearFinished: Boolean = false,
    val canClearFinishedOperations: Boolean = false,
    // Why the engine didn't load; extraction is off meanwhile.
    val engineError: String? = null,
    // The task whose restore waits for a yes.
    val confirmRestore: TaskCard? = null,
) {
    val isEmpty: Boolean get() = !loading && tasks.isEmpty() && operations.isEmpty()
}

sealed interface TasksEffect {
    data class OpenFolder(val path: String) : TasksEffect
    data class OpenArchive(val path: String) : TasksEffect

    // A restore was queued for the archive named [name].
    data class RestoreStarted(val name: String) : TasksEffect
}

// Paths the cards need checked; changes only on task changes.
private data class DiskKey(val archive: String, val output: String?, val phase: io.github.xnick417x.hatch.engine.TaskPhase)

class TasksViewModel(
    private val tasks: TaskRepository,
    private val operations: OperationsRepository,
    private val files: FileRepository,
    private val engineError: String?,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val effects = Channel<TasksEffect>(Channel.BUFFERED)
    val effect: Flow<TasksEffect> = effects.receiveAsFlow()

    private val restoreId = savedState.getStateFlow<Long?>(KEY_RESTORE, null)

    // Which archives and outputs exist, checked on phase changes.
    private val onDisk: Flow<Map<String, Boolean>> = tasks.tasks
        .map { list -> list.map { DiskKey(it.request.archive, it.output, it.phase) } }
        .distinctUntilChanged()
        .mapLatest { keys ->
            val paths = keys.flatMap { listOfNotNull(it.archive, it.output) }.toSet()
            paths.associateWith { path -> runCatching { files.stat(path) != null }.getOrDefault(false) }
        }
        .onStart { emit(emptyMap()) }

    val state: StateFlow<TasksUiState> = combine(
        tasks.tasks,
        operations.operations,
        onDisk,
        restoreId,
    ) { taskList, opList, disk, restoring ->
        val engineOk = engineError == null
        val cards = taskList.map { t ->
            TaskCard(
                task = t,
                phase = phaseLabel(t),
                actions = taskActions(
                    task = t,
                    outputExists = t.output?.let { disk[it] } ?: false,
                    archiveExists = disk[t.request.archive] ?: false,
                    engineAvailable = engineOk,
                ),
            )
        }
        TasksUiState(
            loading = false,
            tasks = cards,
            operations = opList.map { OperationCard(it, operationActions(it), showFolder(it)) },
            canClearFinished = hasFinished(taskList, opList),
            canClearFinishedOperations = opList.any { !it.isActive },
            engineError = engineError,
            confirmRestore = restoring?.let { id -> cards.firstOrNull { it.task.id == id && TaskAction.RESTORE in it.actions } },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TasksUiState(engineError = engineError))

    fun pause(id: Long) = tasks.pause(id)

    fun resume(id: Long) {
        if (engineError != null) return
        tasks.resume(id)
    }

    fun keepCaseTwins(id: Long) {
        if (engineError != null) return
        tasks.keepCaseTwins(id)
    }

    fun requestRestore(id: Long) {
        savedState[KEY_RESTORE] = id
    }

    fun cancelRestore() {
        savedState[KEY_RESTORE] = null
    }

    fun confirmRestore() {
        val id = restoreId.value ?: return
        savedState[KEY_RESTORE] = null
        if (engineError != null) return
        val task = tasks.tasks.value.firstOrNull { it.id == id } ?: return
        if (tasks.restore(id) != null) effects.trySend(TasksEffect.RestoreStarted(task.name))
    }

    fun dismissTask(id: Long) = tasks.dismiss(id)

    fun openFolder(path: String) {
        effects.trySend(TasksEffect.OpenFolder(path))
    }

    fun openArchive(path: String) {
        effects.trySend(TasksEffect.OpenArchive(path))
    }

    fun cancelOperation(id: Long) = operations.cancel(id)

    fun dismissOperation(id: Long) = operations.dismiss(id)

    fun clearFinishedOperations() = operations.clearFinished()

    fun clearFinished() {
        tasks.clearFinished()
        operations.clearFinished()
    }

    private companion object {
        const val KEY_RESTORE = "restore"
    }
}
