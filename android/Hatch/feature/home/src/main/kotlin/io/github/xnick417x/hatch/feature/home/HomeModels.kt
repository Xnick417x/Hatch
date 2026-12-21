package io.github.xnick417x.hatch.feature.home

import io.github.xnick417x.hatch.engine.ErrorDetail
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.files.AppStorageProvider
import io.github.xnick417x.hatch.files.NetworkServer
import io.github.xnick417x.hatch.files.OperationStatus
import io.github.xnick417x.hatch.files.Volume

// Everything the home screen shows, derived in [HomeViewModel] and drawn as is.
data class HomeUiState(
    // True until the bookmarks and recents have been read once.
    val loading: Boolean = true,
    val error: HomeError? = null,
    val refreshing: Boolean = false,
    val engineAvailable: Boolean = true,
    // The loader's own words, for a bug report. Null when the engine loaded.
    val engineProblem: String? = null,
    val activeWork: ActiveWork? = null,
    val continueTasks: List<ResumableTask> = emptyList(),
    val halfExtracted: List<HalfExtracted> = emptyList(),
    // The volume list is read in the background and starts empty.
    val storageLoading: Boolean = true,
    val volumes: List<Volume> = emptyList(),
    val localAppStorageEnabled: Boolean = false,
    val appStorages: List<AppStorageProvider> = emptyList(),
    val showNetworkServersOnHome: Boolean = false,
    val networkServers: List<NetworkServer> = emptyList(),
    val quickAccess: List<QuickTile> = emptyList(),
    val bookmarks: List<BookmarkEntry> = emptyList(),
    val recents: List<RecentEntry> = emptyList(),
    val dialog: HomeDialog? = null,
) {
    val hasContinue: Boolean get() = continueTasks.isNotEmpty() || halfExtracted.isNotEmpty()
    val grantedAppStorages: List<AppStorageProvider> get() = appStorages.filter { it.granted && it.treeUri != null }
    val ungrantedAppStorages: List<AppStorageProvider> get() = appStorages.filter { !it.granted }
}

data class HomeError(val detail: String?)

// The working card's task and how many wait behind it.
data class ActiveWork(val current: WorkItem, val more: Int)

sealed interface WorkItem {
    val fraction: Float?

    data class Task(
        val name: String,
        val kind: TaskKind,
        val phase: TaskPhase,
        override val fraction: Float?,
    ) : WorkItem

    data class Operation(
        val type: OperationType,
        // Top level items the operation was asked to handle.
        val count: Int,
        val status: OperationStatus,
        val currentName: String?,
        override val fraction: Float?,
    ) : WorkItem
}

enum class OperationType { COPY, MOVE, DELETE, TRASH, RESTORE, EMPTY_TRASH, COMPRESS, EXTRACT }

enum class ResumeStatus { PAUSED, INTERRUPTED, NO_SPACE, FAILED }

// An extraction that stopped part way and can carry on from its journal.
data class ResumableTask(
    val id: Long,
    val name: String,
    val archive: String,
    val status: ResumeStatus,
    // Where the files go, as shown to people.
    val output: String?,
    val bytesDone: Long,
    val bytesTotal: Long,
    val canRestore: Boolean,
    val message: String?,
    val detail: ErrorDetail? = null,
) {
    val fraction: Float?
        get() = if (bytesTotal > 0 && bytesDone > 0) (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f) else null
}

// A recent archive with an unknown journal, as after reinstall.
data class HalfExtracted(
    val path: String,
    val name: String,
    val output: String,
    val totalSize: Long,
    val format: String,
)

sealed interface QuickTile {
    data class Folder(val id: String, val path: String) : QuickTile
    data class Trash(val count: Int) : QuickTile
    data class System(val path: String) : QuickTile
}

enum class BookmarkKind { LOCAL, SERVER, APP_STORAGE }

data class BookmarkEntry(
    val path: String,
    val label: String,
    val kind: BookmarkKind = BookmarkKind.LOCAL,
    val isFile: Boolean = false,
    // The file's own name, for its icon; the label can be renamed.
    val fileName: String = "",
    // Where a media bookmark's preview is read from.
    val previewPath: String? = null,
    val previewDocument: Pair<String, String>? = null,
    // Where it is, as shown to people.
    val location: String,
    val missing: Boolean,
    val canMoveUp: Boolean,
    val canMoveDown: Boolean,
)

data class RecentEntry(
    val path: String,
    val name: String,
    val location: String,
    val isArchive: Boolean,
    val openedAt: Long,
    val missing: Boolean,
    // A new file from the phone; opened archives and folders keep the default.
    val kind: io.github.xnick417x.hatch.files.FileKind? = null,
    val isFile: Boolean = false,
)

sealed interface HomeDialog {
    data class ConfirmRestore(val taskId: Long, val name: String) : HomeDialog
    data class RenameBookmark(val path: String, val label: String) : HomeDialog
    data object ConfirmClearRecents : HomeDialog
}

sealed interface HomeEffect {
    data class OpenFolder(val path: String) : HomeEffect
    data class OpenArchive(val path: String) : HomeEffect
    data class OpenAppStorage(val treeUri: String, val label: String) : HomeEffect
    // A file on the phone, opened in its folder as a tap there would.
    data class OpenLocalFile(val path: String) : HomeEffect
    // Opens the item's folder in Files, scrolled to it and tinted.
    data class RevealLocal(val path: String) : HomeEffect
    data class OpenServerFolder(val serverId: String, val path: String, val isFile: Boolean = false) : HomeEffect
    // App Storage trail from root, as (document id, name) pairs.
    data class OpenAppStorageFolder(
        val treeUri: String,
        val label: String,
        val trail: List<Pair<String, String>>,
        val isFile: Boolean = false,
    ) : HomeEffect
    data class Message(val message: HomeMessage) : HomeEffect
}

sealed interface HomeMessage {
    data class RestoreStarted(val name: String) : HomeMessage
    data object RestoreNotStarted : HomeMessage
    data class NotFound(val name: String, val isArchive: Boolean) : HomeMessage
    data object SaveFailed : HomeMessage
    data object AccessNotKept : HomeMessage
}

// The sections a column can hold.
enum class HomeSection { ACTIVE, CONTINUE, STORAGE, APP_STORAGE, QUICK_ACCESS, BOOKMARKS, RECENT }

// Full-width sections first, then the columns.
data class HomeArrangement(val top: List<HomeSection>, val columns: List<List<HomeSection>>)
