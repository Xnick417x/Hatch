package io.github.xnick417x.hatch.feature.archive

import io.github.xnick417x.hatch.data.Bookmark
import io.github.xnick417x.hatch.data.PlacesRepository
import io.github.xnick417x.hatch.data.Recent
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.SettingsRepository
import io.github.xnick417x.hatch.engine.ArchiveEntry
import io.github.xnick417x.hatch.engine.ArchiveInfo
import io.github.xnick417x.hatch.engine.ArchivePick
import io.github.xnick417x.hatch.engine.ArchiveRepository
import io.github.xnick417x.hatch.engine.ArchiveSession
import io.github.xnick417x.hatch.engine.EngineInfo
import io.github.xnick417x.hatch.engine.JournalRecord
import io.github.xnick417x.hatch.engine.Located
import io.github.xnick417x.hatch.engine.OpenResult
import io.github.xnick417x.hatch.engine.ReplaceAnswer
import io.github.xnick417x.hatch.engine.SpacePlan
import io.github.xnick417x.hatch.engine.StreamLayer
import io.github.xnick417x.hatch.engine.TaskEvent
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskPrompt
import io.github.xnick417x.hatch.engine.TaskRepository
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update

const val ARCHIVE = "/storage/emulated/0/Download/photos.zip"

fun info(
    state: String = "fresh",
    singleRoot: Boolean = true,
    primary: String = ARCHIVE,
    password: String? = null,
    keepsArchive: Boolean = false,
    output: String = "/storage/emulated/0/Download/photos",
    inPlaceRefusal: String? = null,
) = ArchiveInfo(
    handle = 1,
    primary = primary,
    name = primary.substringAfterLast('/'),
    parts = listOf(primary),
    format = "ZIP",
    stateName = state,
    encrypted = false,
    password = password,
    keepsArchive = keepsArchive,
    output = output,
    hereOutput = if (singleRoot) "/storage/emulated/0/Download" else output,
    singleRoot = singleRoot,
    archiveSize = 1_000,
    totalSize = 2_000,
    remainingSize = if (state == "resume") 800 else 2_000,
    itemCount = 3,
    fileCount = 2,
    inPlaceRefusal = inPlaceRefusal,
)

fun plan(
    fits: Boolean = true,
    keepArchive: Boolean = false,
    either: Boolean = true,
    reclaims: Boolean = true,
    solidBlockBound: Boolean = false,
    archiveKeptWhole: Boolean = false,
    normalFits: Boolean = fits,
    inPlaceFits: Boolean = fits,
    refusal: String? = null,
    existingCount: Long = 0,
    fileBoundSize: Long? = null,
    fileBoundParts: Int = 0,
) = SpacePlan(
    free = 5_000,
    needed = 1_000,
    keepFree = 100,
    fits = fits,
    freeAfter = 4_000,
    keepArchive = keepArchive,
    normalNeeds = 2_000,
    inPlaceNeeds = 1_000,
    normalFits = normalFits,
    inPlaceFits = inPlaceFits,
    either = either,
    reclaims = reclaims,
    solidBlockBound = solidBlockBound,
    archiveKeptWhole = archiveKeptWhole,
    refusal = refusal,
    existingCount = existingCount,
    fileBoundSize = fileBoundSize,
    fileBoundParts = fileBoundParts,
)

data class PlanCall(val output: String, val keepArchive: Boolean, val keepFree: Long)

class FakeSession(
    override val info: ArchiveInfo,
    private val folders: Map<String, List<ArchiveEntry>> = mapOf(
        "" to listOf(entry("photos", dir = true)),
        "photos" to listOf(entry("b.jpg", parent = "photos"), entry("a.jpg", parent = "photos")),
    ),
    var planResult: (PlanCall) -> Result<SpacePlan> = { Result.success(plan(keepArchive = it.keepArchive)) },
) : ArchiveSession {
    var closed = false
    val planCalls = mutableListOf<PlanCall>()
    val searches = mutableListOf<String>()

    override suspend fun list(dir: String): Result<List<ArchiveEntry>> =
        folders[dir]?.let { Result.success(it) } ?: Result.failure(IllegalStateException("the archive has no folder $dir"))

    override suspend fun search(query: String, limit: Int): Result<List<ArchiveEntry>> {
        searches += query
        return Result.success(folders.values.flatten().filter { it.name.contains(query, ignoreCase = true) })
    }

    val picked = mutableListOf<ArchivePick>()

    override suspend fun extractSelected(picks: List<ArchivePick>): Result<Long> {
        picked += picks
        return Result.success(picks.size.toLong())
    }

    override suspend fun plan(output: String, keepArchive: Boolean, keepFree: Long): Result<SpacePlan> {
        val call = PlanCall(output, keepArchive, keepFree)
        planCalls += call
        return planResult(call)
    }

    override fun close() {
        closed = true
    }
}

fun entry(name: String, dir: Boolean = false, parent: String = "") = ArchiveEntry(
    name = name,
    path = if (parent.isEmpty()) name else "$parent/$name",
    dir = dir,
    link = false,
    size = 10,
    files = if (dir) 2 else 1,
)

class FakeArchiveRepository(
    override val info: EngineInfo = EngineInfo(version = "test", rar = false),
    var located: String? = ARCHIVE,
) : ArchiveRepository {
    // Answers in order; the last one repeats.
    val results = ArrayDeque<OpenResult>()
    val passwords = mutableListOf<String?>()
    val names = mutableListOf<String?>()
    var reading: Pair<Long, Long>? = null
    var layer: StreamLayer? = null

    override suspend fun open(path: String, password: String?, onReading: (Long, Long) -> Unit): OpenResult {
        passwords += password
        reading?.let { (done, total) -> onReading(done, total) }
        return if (results.size > 1) results.removeFirst() else results.first()
    }

    override suspend fun openNamed(path: String, password: String?, names: String?, onReading: (Long, Long) -> Unit): OpenResult {
        this.names += names
        return open(path, password, onReading)
    }

    override suspend fun locate(path: String): Result<Located> =
        located?.let { Result.success(Located(primary = it, hasProgress = false, journal = "$it.hatchzip", defaultOutput = "")) }
            ?: Result.failure(IllegalStateException("not found"))

    override suspend fun progressOf(path: String): JournalRecord? = null

    override suspend fun sniffLayer(path: String): StreamLayer? = layer
}

class FakeTaskRepository : TaskRepository {
    private val _tasks = MutableStateFlow<List<TaskState>>(emptyList())
    override val tasks: StateFlow<List<TaskState>> = _tasks
    override val prompt: StateFlow<TaskPrompt?> = MutableStateFlow(null)
    override val finished: SharedFlow<TaskEvent> = MutableSharedFlow()
    val submitted = mutableListOf<Pair<TaskRequest, String>>()
    val paused = mutableListOf<Long>()
    private var next = 10L

    override fun submit(request: TaskRequest, name: String): Long {
        submitted += request to name
        val id = next++
        val kind = when (request) {
            is TaskRequest.Extract -> TaskKind.EXTRACT
            is TaskRequest.Test -> TaskKind.TEST
            is TaskRequest.Restore -> TaskKind.RESTORE
        }
        set(TaskState(id = id, kind = kind, request = request, name = name))
        return id
    }

    fun set(vararg tasks: TaskState) {
        _tasks.value = tasks.toList()
    }

    fun update(id: Long, f: (TaskState) -> TaskState) {
        _tasks.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    override fun pause(id: Long) {
        paused += id
    }

    override fun keepCaseTwins(id: Long) {}
    override fun resume(id: Long) = Unit
    override fun restore(id: Long): Long? = null
    override fun dismiss(id: Long) = Unit
    override fun clearFinished() = Unit
    override fun answerPassword(taskId: Long, password: String?) = Unit
    override fun answerReplace(taskId: Long, answer: ReplaceAnswer?) = Unit
    override fun pauseAll() = Unit
}

fun task(id: Long, archive: String, phase: TaskPhase, kind: TaskKind = TaskKind.EXTRACT, output: String? = null) = TaskState(
    id = id,
    kind = kind,
    request = TaskRequest.Extract(archive, null, 0, false, false, null, false),
    name = archive.substringAfterLast('/'),
    phase = phase,
    output = output,
)

class FakeSettingsRepository(initial: Settings = Settings()) : SettingsRepository {
    val flow = MutableStateFlow(initial)
    override val settings: Flow<Settings> = flow
    override suspend fun update(transform: (Settings) -> Settings) = flow.update(transform)
}

class FakePlacesRepository : PlacesRepository {
    val recorded = mutableListOf<Pair<String, Boolean>>()
    override val bookmarks: Flow<List<Bookmark>> = emptyFlow()
    override val recents: Flow<List<Recent>> = emptyFlow()
    override suspend fun addBookmark(path: String, label: String) = Unit
    override suspend fun removeBookmark(path: String) = Unit
    override suspend fun renameBookmark(path: String, label: String) = Unit
    override suspend fun moveBookmark(from: Int, to: Int) = Unit
    override suspend fun recordRecent(path: String, isArchive: Boolean) {
        recorded += path to isArchive
    }
    override suspend fun removeRecent(path: String) = Unit
    override suspend fun clearRecents() = Unit
}
