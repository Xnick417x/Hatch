package io.github.xnick417x.hatch.feature.home

import io.github.xnick417x.hatch.data.Bookmark
import io.github.xnick417x.hatch.data.Recent
import io.github.xnick417x.hatch.data.RecentsFilter
import io.github.xnick417x.hatch.engine.JournalRecord
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.AppStorageProvider
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.NetworkServer
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.PackResume
import io.github.xnick417x.hatch.files.StandardFolder
import io.github.xnick417x.hatch.files.Volume
import io.github.xnick417x.hatch.files.VolumeKind

// One snapshot of every source the screen combines.
internal data class HomeInputs(
    val bookmarks: List<Bookmark>,
    val recents: List<Recent>,
    // Paths checked so far; unchecked ones count as present.
    val exists: Map<String, Boolean>,
    // Journals read for recent archives; null means none.
    val journals: Map<String, JournalRecord?>,
    // Without all files access, nothing is flagged as gone.
    val hasAccess: Boolean,
    val tasks: List<TaskState>,
    val operations: List<OperationState>,
    val volumes: List<Volume>,
    val folders: List<StandardFolder>,
    val trashCount: Int,
    val dialog: HomeDialog?,
    val refreshing: Boolean,
    val engineAvailable: Boolean,
    val engineProblem: String?,
    val localAppStorageEnabled: Boolean = false,
    val appStorages: List<AppStorageProvider> = emptyList(),
    val showNetworkServersOnHome: Boolean = false,
    val networkServers: List<NetworkServer> = emptyList(),
    val phoneFiles: List<PhoneFile> = emptyList(),
    val recentsFilter: RecentsFilter = RecentsFilter(),
)

internal fun buildHomeState(input: HomeInputs): HomeUiState {
    fun missing(path: String) = input.hasAccess && input.exists[path] == false
    return HomeUiState(
        loading = false,
        refreshing = input.refreshing,
        engineAvailable = input.engineAvailable,
        engineProblem = input.engineProblem,
        activeWork = activeWork(input.tasks, input.operations),
        continueTasks = continueTasks(input.tasks, input.volumes),
        halfExtracted = halfExtracted(input.recents, input.journals, input.tasks, input.volumes, ::missing),
        storageLoading = input.volumes.isEmpty(),
        volumes = storageVolumes(input.volumes),
        localAppStorageEnabled = input.localAppStorageEnabled,
        appStorages = input.appStorages,
        showNetworkServersOnHome = input.showNetworkServersOnHome,
        networkServers = input.networkServers,
        quickAccess = quickAccess(input.folders, input.trashCount),
        bookmarks = bookmarkEntries(input.bookmarks, input.volumes, ::missing, input.networkServers, input.appStorages),
        recents = recentEntries(input.recents, input.volumes, ::missing, input.phoneFiles, input.recentsFilter),
        dialog = input.dialog,
    )
}

// Volumes worth a card. The system root only shows when nothing else was found.
internal fun storageVolumes(volumes: List<Volume>): List<Volume> {
    val real = volumes.filter { it.kind != VolumeKind.SYSTEM }
    return real.ifEmpty { volumes }
}

// The running item goes first; queued ones count as more.
internal fun activeWork(tasks: List<TaskState>, operations: List<OperationState>): ActiveWork? {
    val activeTasks = tasks.filter { it.phase.isActive }
    val activeOps = operations.filter { it.isActive }
    val total = activeTasks.size + activeOps.size
    if (total == 0) return null
    val runningTask = activeTasks.firstOrNull { it.phase.isRunning }
    val runningOp = activeOps.firstOrNull { it.status != OperationStatus.QUEUED }
    val current = when {
        runningTask != null -> runningTask.toWork()
        runningOp != null -> runningOp.toWork()
        activeTasks.isNotEmpty() -> activeTasks.first().toWork()
        else -> activeOps.first().toWork()
    }
    return ActiveWork(current, more = total - 1)
}

private fun TaskState.toWork() = WorkItem.Task(name = name, kind = kind, phase = phase, fraction = fraction)

private fun OperationState.toWork(): WorkItem.Operation {
    val (type, count) = when (val o = operation) {
        is FileOperation.Copy -> OperationType.COPY to o.sources.size
        is FileOperation.Move -> OperationType.MOVE to o.sources.size
        is FileOperation.Delete -> OperationType.DELETE to o.paths.size
        is FileOperation.Trash -> OperationType.TRASH to o.paths.size
        is FileOperation.Restore -> OperationType.RESTORE to o.items.size
        is FileOperation.EmptyTrash -> OperationType.EMPTY_TRASH to o.items.size
        is FileOperation.Compress -> (if (o.resume == PackResume.RESTORE) OperationType.EXTRACT else OperationType.COMPRESS) to o.sources.size
        is FileOperation.EditZip -> OperationType.COMPRESS to 1
        is FileOperation.ExtractExtra -> OperationType.EXTRACT to 1
    }
    return WorkItem.Operation(type = type, count = count, status = status, currentName = currentName, fraction = fraction)
}

// Stopped runs that can continue; failures need a journal.
internal fun continueTasks(tasks: List<TaskState>, volumes: List<Volume>): List<ResumableTask> =
    tasks.asSequence()
        .filter { it.kind == TaskKind.EXTRACT && it.canResume }
        .filter { it.phase != TaskPhase.FAILED || it.resumable }
        .sortedByDescending { it.finishedAt ?: it.createdAt }
        .map { t ->
            val status = when (t.phase) {
                TaskPhase.NO_SPACE -> ResumeStatus.NO_SPACE
                TaskPhase.FAILED -> ResumeStatus.FAILED
                else -> if (t.interrupted) ResumeStatus.INTERRUPTED else ResumeStatus.PAUSED
            }
            val output = t.output ?: (t.request as? TaskRequest.Extract)?.output
            ResumableTask(
                id = t.id,
                name = t.name,
                archive = t.request.archive,
                status = status,
                output = output?.let { displayPath(it, volumes) },
                bytesDone = t.bytesDone,
                bytesTotal = t.bytesTotal,
                canRestore = t.canRestore,
                message = t.message,
                detail = t.detail,
            )
        }
        .toList()

internal fun halfExtracted(
    recents: List<Recent>,
    journals: Map<String, JournalRecord?>,
    tasks: List<TaskState>,
    volumes: List<Volume>,
    missing: (String) -> Boolean,
): List<HalfExtracted> {
    // Any task for the archive already shows it.
    val known = tasks.mapTo(HashSet()) { it.request.archive }
    return recents.asSequence()
        .filter { it.isArchive && it.path !in known && !missing(it.path) }
        .mapNotNull { r ->
            val record = journals[r.path] ?: return@mapNotNull null
            HalfExtracted(
                path = r.path,
                name = nameOf(r.path),
                output = displayPath(record.output, volumes),
                totalSize = record.totalSize,
                format = record.format,
            )
        }
        .toList()
}

internal fun quickAccess(folders: List<StandardFolder>, trashCount: Int): List<QuickTile> =
    folders.map { QuickTile.Folder(it.id, it.path) } + QuickTile.Trash(trashCount) + QuickTile.System(SYSTEM_ROOT)

internal fun bookmarkEntries(
    bookmarks: List<Bookmark>,
    volumes: List<Volume>,
    missing: (String) -> Boolean,
    servers: List<NetworkServer> = emptyList(),
    appStorages: List<AppStorageProvider> = emptyList(),
): List<BookmarkEntry> = bookmarks.mapIndexed { i, b ->
    val serverId = b.serverId
    val treeUri = b.treeUri
    val server = serverId?.let { id -> servers.firstOrNull { it.id == id } }
    BookmarkEntry(
        path = b.path,
        label = b.label.ifBlank { nameOf(b.path) },
        isFile = b.isFile,
        previewPath = b.path.takeIf { b.isFile && b.isLocal },
        previewDocument = if (b.isFile && treeUri != null) b.safTrail?.lastOrNull()?.let { treeUri to it.documentId } else null,
        fileName = when {
            serverId != null -> nameOf(b.remotePath ?: "/")
            treeUri != null -> b.safTrail?.lastOrNull()?.name.orEmpty()
            else -> nameOf(b.path)
        },
        kind = when {
            serverId != null -> BookmarkKind.SERVER
            treeUri != null -> BookmarkKind.APP_STORAGE
            else -> BookmarkKind.LOCAL
        },
        // A file's row shows the folder it is in; its name is the label.
        location = when {
            serverId != null -> (server?.displayName.orEmpty()) + (b.remotePath ?: "/").let { if (b.isFile) parentOf(it) else it }
            treeUri != null -> listOfNotNull(b.appLabel).plus(b.safTrail.orEmpty().drop(1).let { if (b.isFile) it.dropLast(1) else it }.map { it.name }).joinToString("/")
            b.isFile -> displayPath(parentOf(b.path), volumes)
            else -> displayPath(b.path, volumes)
        },
        // A server or App Storage bookmark is gone with its source.
        missing = when {
            serverId != null -> servers.isNotEmpty() && server == null
            treeUri != null -> (appStorages.isNotEmpty() && appStorages.none { it.treeUri == treeUri }) || missing(b.path)
            else -> missing(b.path)
        },
        canMoveUp = i > 0,
        canMoveDown = i < bookmarks.lastIndex,
    )
}

internal fun recentEntries(
    recents: List<Recent>,
    volumes: List<Volume>,
    missing: (String) -> Boolean,
    phone: List<PhoneFile> = emptyList(),
    filter: RecentsFilter = RecentsFilter(),
): List<RecentEntry> {
    val opened = recents.map { r ->
        val name = nameOf(r.path)
        RecentEntry(
            path = r.path,
            name = name,
            location = displayPath(parentOf(r.path), volumes),
            isArchive = r.isArchive,
            openedAt = r.openedAt,
            missing = missing(r.path),
            kind = if (r.isFile) FileKind.of(name, isDirectory = false) else null,
            isFile = r.isFile,
        )
    }
    val known = recents.mapTo(HashSet()) { it.path }
    val found = phone.filter { f ->
        f.path !in known && f.path !in filter.removed && f.addedAt > filter.clearedAt &&
            filter.extractions.none { s -> f.addedAt in s.from..s.to && isWithin(f.path, s.path) }
    }.map { f ->
        val name = nameOf(f.path)
        val kind = FileKind.of(name, isDirectory = false)
        RecentEntry(
            path = f.path,
            name = name,
            location = displayPath(parentOf(f.path), volumes),
            isArchive = kind == FileKind.ARCHIVE,
            openedAt = f.addedAt,
            missing = false,
            kind = kind,
            isFile = true,
        )
    }
    return (opened + found).sortedByDescending { it.openedAt }.take(MAX_RECENT_ROWS)
}

private fun isWithin(path: String, folder: String): Boolean = path == folder || path.startsWith(folder.trimEnd('/') + "/")

private const val MAX_RECENT_ROWS = 48

// Volume root shown by name, like "Internal storage/Download".
internal fun displayPath(path: String, volumes: List<Volume>): String {
    val volume = volumes
        .filter { it.kind != VolumeKind.SYSTEM }
        .filter { path == it.path || path.startsWith(it.path.trimEnd('/') + "/") }
        .maxByOrNull { it.path.length }
        ?: return path
    val rest = path.removePrefix(volume.path).trim('/')
    return if (rest.isEmpty()) volume.label else "${volume.label}/$rest"
}

// Strings with "/", not java.io.File, so tests agree.
internal fun nameOf(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

internal fun parentOf(path: String): String {
    val trimmed = path.trimEnd('/')
    val slash = trimmed.lastIndexOf('/')
    return if (slash <= 0) "/" else trimmed.substring(0, slash)
}

// Which sections go where, by how many columns fit.
internal fun homeArrangement(
    columns: Int,
    hasActive: Boolean,
    hasContinue: Boolean,
    hasAppStorage: Boolean = false,
): HomeArrangement {
    val active = listOfNotNull(HomeSection.ACTIVE.takeIf { hasActive })
    val resume = listOfNotNull(HomeSection.CONTINUE.takeIf { hasContinue })
    val storageBlock = listOfNotNull(
        HomeSection.STORAGE,
        HomeSection.APP_STORAGE.takeIf { hasAppStorage },
        HomeSection.QUICK_ACCESS,
    )
    return when {
        columns <= 1 -> HomeArrangement(
            top = emptyList(),
            columns = listOf(active + resume + storageBlock + listOf(HomeSection.BOOKMARKS, HomeSection.RECENT)),
        )
        columns == 2 -> HomeArrangement(
            top = active,
            columns = listOf(
                resume + storageBlock,
                listOf(HomeSection.BOOKMARKS, HomeSection.RECENT),
            ),
        )
        hasActive || hasContinue -> HomeArrangement(
            top = emptyList(),
            columns = listOf(
                storageBlock,
                active + resume,
                listOf(HomeSection.BOOKMARKS, HomeSection.RECENT),
            ),
        )
        else -> HomeArrangement(
            top = emptyList(),
            columns = listOf(
                storageBlock,
                listOf(HomeSection.BOOKMARKS),
                listOf(HomeSection.RECENT),
            ),
        )
    }
}

internal const val SYSTEM_ROOT = "/"
