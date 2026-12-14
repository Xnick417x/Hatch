package io.github.xnick417x.hatch.feature.home

import io.github.xnick417x.hatch.data.Bookmark
import io.github.xnick417x.hatch.data.PlacesRepository
import io.github.xnick417x.hatch.data.Recent
import io.github.xnick417x.hatch.engine.ArchiveRepository
import io.github.xnick417x.hatch.engine.EngineInfo
import io.github.xnick417x.hatch.engine.ErrorKind
import io.github.xnick417x.hatch.engine.JournalRecord
import io.github.xnick417x.hatch.engine.Located
import io.github.xnick417x.hatch.engine.OpenResult
import io.github.xnick417x.hatch.engine.ReplaceAnswer
import io.github.xnick417x.hatch.engine.TaskEvent
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskPrompt
import io.github.xnick417x.hatch.engine.TaskRepository
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.ConflictChoice
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationsRepository
import io.github.xnick417x.hatch.files.StandardFolder
import io.github.xnick417x.hatch.files.TrashItem
import io.github.xnick417x.hatch.files.Volume
import io.github.xnick417x.hatch.files.VolumeKind
import io.github.xnick417x.hatch.files.VolumeRepository
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

const val ROOT = "/storage/emulated/0"

fun volume(
    path: String = ROOT,
    label: String = "Internal storage",
    kind: VolumeKind = VolumeKind.INTERNAL,
    readOnly: Boolean = false,
) = Volume(
    id = path,
    label = label,
    path = path,
    kind = kind,
    totalBytes = 100,
    freeBytes = 40,
    isPrimary = kind == VolumeKind.INTERNAL,
    isRemovable = kind == VolumeKind.SD_CARD,
    isReadOnly = readOnly,
)

val systemVolume = volume(path = "/", label = "System", kind = VolumeKind.SYSTEM, readOnly = true)

fun extractTask(
    id: Long,
    archive: String = "$ROOT/Download/game$id.zip",
    phase: TaskPhase = TaskPhase.PAUSED,
    resumable: Boolean = true,
    interrupted: Boolean = false,
    kind: TaskKind = TaskKind.EXTRACT,
    output: String? = "$ROOT/Download/game$id",
    finishedAt: Long? = id,
) = TaskState(
    id = id,
    kind = kind,
    request = when (kind) {
        TaskKind.EXTRACT -> TaskRequest.Extract(archive, null, 0, verifyFirst = false, keepArchive = false, password = null, here = false)
        TaskKind.TEST -> TaskRequest.Test(archive, null)
        TaskKind.RESTORE -> TaskRequest.Restore(archive)
    },
    name = archive.substringAfterLast('/'),
    phase = phase,
    output = output,
    bytesDone = 25,
    bytesTotal = 100,
    resumable = resumable,
    interrupted = interrupted,
    createdAt = 0,
    finishedAt = finishedAt,
)

class FakeVolumes(initial: List<Volume> = listOf(volume(), systemVolume)) : VolumeRepository {
    override val volumes = MutableStateFlow(initial)
    var refreshes = 0
    var folders = listOf(StandardFolder("downloads", "$ROOT/Download"), StandardFolder("music", "$ROOT/Music"))

    override fun refresh() {
        refreshes++
    }

    override fun volumeOf(path: String): Volume? = volumes.value.filter { it.kind != VolumeKind.SYSTEM }
        .filter { path == it.path || path.startsWith(it.path + "/") }
        .maxByOrNull { it.path.length }

    override fun standardFolders(): List<StandardFolder> = folders
}

class FakePlaces : PlacesRepository {
    val bookmarkState = MutableStateFlow<List<Bookmark>>(emptyList())
    val recentState = MutableStateFlow<List<Recent>>(emptyList())

    // Makes the next collection of [bookmarks] fail, to test the error state.
    var failNext = false
    val moves = mutableListOf<Pair<Int, Int>>()

    override val bookmarks: Flow<List<Bookmark>> = flow {
        if (failNext) {
            failNext = false
            throw IOException("disk on fire")
        }
        emitAll(bookmarkState)
    }
    override val recents: Flow<List<Recent>> = recentState

    override suspend fun addBookmark(path: String, label: String) {
        bookmarkState.value = bookmarkState.value + Bookmark(path, label)
    }

    override suspend fun removeBookmark(path: String) {
        bookmarkState.value = bookmarkState.value.filterNot { it.path == path }
    }

    override suspend fun renameBookmark(path: String, label: String) {
        bookmarkState.value = bookmarkState.value.map { if (it.path == path) it.copy(label = label) else it }
    }

    override suspend fun moveBookmark(from: Int, to: Int) {
        moves += from to to
        bookmarkState.value = bookmarkState.value.toMutableList().apply { add(to, removeAt(from)) }
    }

    override suspend fun recordRecent(path: String, isArchive: Boolean) {
        recentState.value = listOf(Recent(path, isArchive, System.currentTimeMillis())) + recentState.value.filterNot { it.path == path }
    }

    override suspend fun removeRecent(path: String) {
        recentState.value = recentState.value.filterNot { it.path == path }
    }

    override suspend fun clearRecents() {
        recentState.value = emptyList()
    }
}

class FakeTasks(initial: List<TaskState> = emptyList()) : TaskRepository {
    override val tasks = MutableStateFlow(initial)
    override val prompt: StateFlow<TaskPrompt?> = MutableStateFlow(null)
    val finishedEvents = MutableSharedFlow<TaskEvent>(extraBufferCapacity = 8)
    override val finished: SharedFlow<TaskEvent> = finishedEvents
    val resumed = mutableListOf<Long>()
    val restored = mutableListOf<Long>()
    var restoreResult: Long? = 99

    override fun submit(request: TaskRequest, name: String): Long = 0
    override fun pause(id: Long) = Unit
    override fun keepCaseTwins(id: Long) {}
    override fun resume(id: Long) {
        resumed += id
    }

    override fun restore(id: Long): Long? {
        restored += id
        return restoreResult
    }

    override fun dismiss(id: Long) = Unit
    override fun clearFinished() = Unit
    override fun answerPassword(taskId: Long, password: String?) = Unit
    override fun answerReplace(taskId: Long, answer: ReplaceAnswer?) = Unit
    override fun pauseAll() = Unit
}

class FakeOperations(initial: List<OperationState> = emptyList()) : OperationsRepository {
    override val operations = MutableStateFlow(initial)
    override val finished: SharedFlow<OperationState> = MutableSharedFlow()
    override var busy: (String) -> Boolean = { false }
    override fun enqueue(operation: FileOperation): Long = 0
    override fun cancel(id: Long) = Unit
    override fun resolve(id: Long, choice: ConflictChoice, applyToAll: Boolean) = Unit
    override fun dismiss(id: Long) = Unit
    override fun clearFinished() = Unit
}

class FakeTrash(initial: List<TrashItem> = emptyList()) : TrashSource {
    override val items = MutableStateFlow(initial)
    var refreshes = 0
    override suspend fun refresh() {
        refreshes++
    }
}

class FakeArchives : ArchiveRepository {
    override val info = EngineInfo(version = "test", rar = false)
    val journals = mutableMapOf<String, JournalRecord>()
    val progressCalls = mutableListOf<String>()

    override suspend fun open(path: String, password: String?, onReading: (Long, Long) -> Unit): OpenResult =
        OpenResult.Failed(ErrorKind.FAILED, "not in tests")

    override suspend fun locate(path: String): Result<Located> = Result.failure(IOException("not in tests"))

    override suspend fun progressOf(path: String): JournalRecord? {
        progressCalls += path
        return journals[path]
    }
}

// Paths in [missing] don't exist; everything else does.
class FakePaths : PathChecker {
    val missing = mutableSetOf<String>()
    override fun exists(path: String): Boolean = path !in missing
}

fun trashItem(id: String) = TrashItem(id, id, "$ROOT/$id", "$ROOT/.HatchTrash/files/$id", 0, 1, false)
