package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.data.Bookmark
import io.github.xnick417x.hatch.data.PlacesRepository
import io.github.xnick417x.hatch.data.Recent
import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.data.SettingsRepository
import io.github.xnick417x.hatch.engine.TaskEvent
import io.github.xnick417x.hatch.engine.TaskPrompt
import io.github.xnick417x.hatch.engine.ReplaceAnswer
import io.github.xnick417x.hatch.engine.TaskRepository
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.ConflictChoice
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FileRepository
import io.github.xnick417x.hatch.files.FolderStats
import io.github.xnick417x.hatch.files.NameProblem
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationsRepository
import io.github.xnick417x.hatch.files.Space
import io.github.xnick417x.hatch.files.StandardFolder
import io.github.xnick417x.hatch.files.TrashItem
import io.github.xnick417x.hatch.files.Volume
import io.github.xnick417x.hatch.files.VolumeKind
import io.github.xnick417x.hatch.files.VolumeRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flowOf

const val ROOT = "/storage/emulated/0"

fun file(path: String, size: Long = 10, modified: Long = 0, kind: FileKind = FileKind.OTHER, half: Boolean = false) = FileItem(
    path = path,
    name = nameOf(path),
    isDirectory = false,
    size = size,
    lastModified = modified,
    isHidden = nameOf(path).startsWith("."),
    isSymlink = false,
    canRead = true,
    canWrite = true,
    kind = kind,
    halfExtracted = half,
)

fun folder(path: String, children: Int = 0, canWrite: Boolean = true) = FileItem(
    path = path,
    name = nameOf(path).ifEmpty { path },
    isDirectory = true,
    size = 0,
    lastModified = 0,
    isHidden = nameOf(path).startsWith("."),
    isSymlink = false,
    canRead = true,
    canWrite = canWrite,
    kind = FileKind.FOLDER,
    childCount = children,
)

class FakeFiles : FileRepository {
    // Folder path to what is in it.
    val tree = HashMap<String, MutableList<FileItem>>()
    val failures = HashMap<String, Throwable>()
    val watches = HashMap<String, MutableSharedFlow<Unit>>()
    val listCalls = mutableListOf<Pair<String, Boolean>>()
    var folderStatsFor: (String) -> Flow<FolderStats> = { flowOf(FolderStats(done = true)) }

    fun put(vararg items: FileItem) {
        for (i in items) {
            tree.getOrPut(parentOf(i.path)!!) { mutableListOf() }.add(i)
            if (i.isDirectory) tree.getOrPut(i.path) { mutableListOf() }
        }
    }

    override suspend fun list(path: String, showHidden: Boolean): Result<List<FileItem>> {
        listCalls += path to showHidden
        failures[path]?.let { return Result.failure(it) }
        val items = tree[path] ?: return Result.failure(java.io.IOException("This folder no longer exists."))
        return Result.success(items.filter { showHidden || !it.isHidden })
    }

    override fun watch(path: String): Flow<Unit> = watches.getOrPut(path) { MutableSharedFlow() }

    override suspend fun stat(path: String): FileItem? {
        if (tree.containsKey(path)) {
            val parent = parentOf(path)
            return tree[parent]?.firstOrNull { it.path == path } ?: folder(path)
        }
        return tree[parentOf(path)]?.firstOrNull { it.path == path }
    }

    val searches = mutableListOf<String>()

    override fun search(root: String, query: String, showHidden: Boolean, limit: Int): Flow<FileItem> {
        searches += query
        return tree.values.flatten()
            .filter { it.path.startsWith(root) && it.name.contains(query, ignoreCase = true) && (showHidden || !it.isHidden) }
            .sortedBy { it.path }
            .asFlow()
    }

    override fun folderStats(path: String): Flow<FolderStats> = folderStatsFor(path)

    // Folder sizes, and the folders a quick measure gives up on.
    val sizes = HashMap<String, Long>()
    val bigFolders = HashSet<String>()

    override suspend fun measureFolderSize(path: String, force: Boolean, quick: Boolean): Long? =
        if (quick && path in bigFolders) null else sizes[path]

    override suspend fun createFolder(parent: String, name: String): Result<FileItem> {
        val f = folder("$parent/$name")
        put(f)
        return Result.success(f)
    }

    override suspend fun createFile(parent: String, name: String): Result<FileItem> {
        val f = file("$parent/$name")
        put(f)
        return Result.success(f)
    }

    var renameError: String? = null
    var renameMillis = 0L

    override suspend fun rename(path: String, newName: String, overwrite: Boolean): Result<FileItem> {
        delay(renameMillis)
        renameError?.let { return Result.failure(java.io.IOException(it)) }
        val parent = parentOf(path)!!
        val list = tree[parent]!!
        val old = list.first { it.path == path }
        list.remove(old)
        if (overwrite) list.removeAll { it.name == newName }
        val renamed = old.copy(path = "$parent/$newName", name = newName)
        list.add(renamed)
        return Result.success(renamed)
    }

    override suspend fun sha256(path: String, onProgress: (Long, Long) -> Unit): Result<String> {
        onProgress(5, 10)
        onProgress(10, 10)
        return Result.success("abc123")
    }

    override fun space(path: String): Space = Space(free = 100, total = 1000)

    override fun nameProblem(parent: String, name: String, taken: Set<String>?): NameProblem? {
        val n = name.trim()
        return when {
            n.isEmpty() -> NameProblem.EMPTY
            n.contains('/') -> NameProblem.SLASH
            tree[parent]?.any { it.name.equals(n, ignoreCase = true) } == true -> NameProblem.EXISTS
            else -> null
        }
    }
}

class FakeVolumes(list: List<Volume> = listOf(internal())) : VolumeRepository {
    override val volumes = MutableStateFlow(list)
    override fun refresh() = Unit
    override fun volumeOf(path: String): Volume? =
        volumes.value.filter { path == it.path || path.startsWith(it.path.trimEnd('/') + "/") }.maxByOrNull { it.path.length }

    override fun standardFolders(): List<StandardFolder> = emptyList()

    companion object {
        fun internal() = Volume(
            id = "primary",
            label = "Internal storage",
            path = ROOT,
            kind = VolumeKind.INTERNAL,
            totalBytes = 1000,
            freeBytes = 100,
            isPrimary = true,
            isRemovable = false,
            isReadOnly = false,
        )
    }
}

class FakeOperations : OperationsRepository {
    val enqueued = mutableListOf<FileOperation>()
    override val operations = MutableStateFlow<List<OperationState>>(emptyList())
    val finishedFlow = MutableSharedFlow<OperationState>(extraBufferCapacity = 16)
    override val finished: SharedFlow<OperationState> = finishedFlow
    override var busy: (String) -> Boolean = { false }
    private var next = 1L

    override fun enqueue(operation: FileOperation): Long {
        enqueued += operation
        return next++
    }

    override fun cancel(id: Long) = Unit
    override fun resolve(id: Long, choice: ConflictChoice, applyToAll: Boolean) = Unit
    override fun dismiss(id: Long) = Unit
    override fun clearFinished() = Unit
}

class FakeSettings(initial: Settings = Settings()) : SettingsRepository {
    val flow = MutableStateFlow(initial)
    override val settings: Flow<Settings> = flow
    override suspend fun update(transform: (Settings) -> Settings) {
        flow.value = transform(flow.value)
    }
}

class FakePlaces : PlacesRepository {
    val bookmarkList = MutableStateFlow<List<Bookmark>>(emptyList())
    val recentList = MutableStateFlow<List<Recent>>(emptyList())
    override val bookmarks: Flow<List<Bookmark>> = bookmarkList
    override val recents: Flow<List<Recent>> = recentList
    override suspend fun addBookmark(path: String, label: String) {
        bookmarkList.value = bookmarkList.value + Bookmark(path, label)
    }

    override suspend fun removeBookmark(path: String) = Unit
    override suspend fun renameBookmark(path: String, label: String) = Unit
    override suspend fun moveBookmark(from: Int, to: Int) = Unit
    override suspend fun recordRecent(path: String, isArchive: Boolean) {
        recentList.value = listOf(Recent(path, isArchive, 0)) + recentList.value
    }

    override suspend fun removeRecent(path: String) = Unit
    override suspend fun clearRecents() = Unit
}

class FakeTasks : TaskRepository {
    val submitted = mutableListOf<Pair<TaskRequest, String>>()
    override val tasks = MutableStateFlow<List<TaskState>>(emptyList())
    override val prompt: StateFlow<TaskPrompt?> = MutableStateFlow(null)
    override val finished: SharedFlow<TaskEvent> = MutableSharedFlow()
    override fun submit(request: TaskRequest, name: String): Long {
        submitted += request to name
        return submitted.size.toLong()
    }

    override fun pause(id: Long) = Unit
    override fun keepCaseTwins(id: Long) {}
    override fun resume(id: Long) = Unit
    override fun restore(id: Long): Long? = null
    override fun dismiss(id: Long) = Unit
    override fun clearFinished() = Unit
    override fun answerPassword(taskId: Long, password: String?) = Unit
    override fun answerReplace(taskId: Long, answer: ReplaceAnswer?) = Unit
    override fun pauseAll() = Unit
}

internal class FakeLauncher(var opens: Boolean = true) : FileLauncher {
    val opened = mutableListOf<String>()
    val openedWith = mutableListOf<Pair<String, String>>()
    val shared = mutableListOf<List<String>>()
    override fun open(path: String): Boolean {
        opened += path
        return opens
    }

    override fun openWith(path: String, mimeType: String): Boolean {
        openedWith += path to mimeType
        return true
    }

    override fun share(paths: List<String>): Boolean {
        shared += paths
        return paths.isNotEmpty()
    }
}

internal class FakeTrash(var supported: (String) -> Boolean = { true }) : TrashAccess {
    override val items = MutableStateFlow<List<TrashItem>>(emptyList())
    var refreshes = 0
    override fun supports(path: String) = supported(path)
    override suspend fun refresh(): List<TrashItem> {
        refreshes++
        return items.value
    }
}
