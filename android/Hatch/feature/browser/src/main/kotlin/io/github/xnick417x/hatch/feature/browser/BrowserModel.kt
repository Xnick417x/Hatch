package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.data.Settings
import io.github.xnick417x.hatch.files.ArchiveEncryption
import io.github.xnick417x.hatch.files.ArchiveFormat
import io.github.xnick417x.hatch.files.ClipContent
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.OperationState
import io.github.xnick417x.hatch.files.PackResume
import io.github.xnick417x.hatch.files.Volume

internal sealed interface FolderContent {
    data object Loading : FolderContent
    data object Ready : FolderContent
    data class Failed(val message: String?, val kind: FailureKind) : FolderContent
}

internal enum class FailureKind {
    // Android refused to list it; usually All files access is missing.
    PERMISSION,

    // It was deleted or unmounted while open.
    MISSING,
    OTHER,
}

internal data class BrowserUiState(
    val path: String,
    val volume: Volume? = null,
    val content: FolderContent = FolderContent.Loading,
    // Sorted, ready to show.
    val items: List<FileItem> = emptyList(),
    val refreshing: Boolean = false,
    val selection: Set<String> = emptySet(),
    // Paths a task holds, which can't be moved or deleted now.
    val busy: Set<String> = emptySet(),
    val settings: Settings = Settings(),
    val clip: ClipContent? = null,
    val readOnly: ReadOnlyReason? = null,
    // Another app's folder, changed through Shizuku.
    val viaShizuku: Boolean = false,
    // Whether Shizuku is on, running and allowed.
    val shizukuOn: Boolean = false,
    // The operation running in or into this folder, for the progress strip.
    val activeOperation: OperationState? = null,
    val engineAvailable: Boolean = true,
    val dialog: BrowserDialog? = null,
    // An item to scroll to once it is listed, as after "Show" on a new ZIP.
    val reveal: String? = null,
    // Briefly tinted once scrolled to, so it is easy to spot.
    val highlight: String? = null,
    val folderSizes: Map<String, Long> = emptyMap(),
) {
    // With system folders shown, Up climbs past a storage's top to /.
    val root: String get() = if (settings.showSystemFolders) "/" else rootOf(volume)
    val canGoUp: Boolean get() = path != root && parentOf(path) != null
    val selecting: Boolean get() = selection.isNotEmpty()
    val writable: Boolean get() = readOnly == null && content == FolderContent.Ready
    val isVolumeRoot: Boolean get() = volume != null && path == volume.path

    // The top of a storage and of the device lead back to Home.
    val showsHome: Boolean get() = isVolumeRoot || path == "/"

    // System Back still leaves at a storage's top, while Up keeps climbing.
    val canGoBackUp: Boolean get() = canGoUp && !isVolumeRoot

    // In list order, which is the order people expect actions to apply in.
    val selectedItems: List<FileItem> by lazy(LazyThreadSafetyMode.NONE) {
        if (selection.isEmpty()) emptyList() else items.filter { it.path in selection }
    }
}

internal sealed interface BrowserDialog {
    // A free suggested name, so the dialog can confirm at once.
    data class NewItem(val folder: Boolean, val suggested: String) : BrowserDialog
    data class Rename(val item: FileItem, val suggested: String = item.name) : BrowserDialog
    data class ConfirmRenameOverwrite(val item: FileItem, val name: String) : BrowserDialog
    data class Compress(
        val sources: List<String>,
        val suggested: String,
        val singleRegularFile: Boolean = false,
        val allRegularFiles: Boolean = singleRegularFile,
        val singleSourceName: String? = null,
        val initialFormat: ArchiveFormat = ArchiveFormat.ZIP,
        val initialLevel: Int? = null,
        val initialPassword: String = "",
        val initialEncryption: ArchiveEncryption = ArchiveEncryption.AES_256,
        val initialDeleteSource: Boolean? = null,
        val initialSeparateArchives: Boolean? = null,
        val initialSplitBytes: Long? = null,
        val initialSolid: Boolean = false,
    ) : BrowserDialog
    // A ZIP whose pack stopped, with the files it already took.
    data class StoppedZip(val zipPath: String) : BrowserDialog
    data class ConfirmCompressOverwrite(
        val sources: List<String>,
        val name: String,
        val format: ArchiveFormat,
        val level: Int,
        val password: String?,
        val encryption: ArchiveEncryption,
        val deleteSource: Boolean,
        val separateArchives: Boolean,
        val existingNames: List<String>,
        val singleRegularFile: Boolean = false,
        val allRegularFiles: Boolean = singleRegularFile,
        val singleSourceName: String? = null,
        val splitBytes: Long? = null,
        val solid: Boolean = false,
    ) : BrowserDialog
    data class PickExtractDestination(val archives: List<String>, val start: String) : BrowserDialog

    // Bytes counted in the background for a permanent delete.
    data class Delete(
        val paths: List<String>,
        val toTrash: Boolean,
        val bytes: Long? = null,
        val counting: Boolean = false,
        val halfExtracted: List<String> = emptyList(),
    ) : BrowserDialog

    data class PickDestination(
        val sources: List<String>,
        val move: Boolean,
        val start: String,
        val disallowed: Set<String>,
    ) : BrowserDialog

    data class Properties(val paths: List<String>) : BrowserDialog
    data class ErrorDetails(val kind: OperationKind, val errors: List<String>) : BrowserDialog
}

internal enum class OperationKind { COPY, MOVE, DELETE, TRASH, RESTORE, EMPTY_TRASH, COMPRESS, EXTRACT }

internal val FileOperation.kind: OperationKind
    get() = when (this) {
        is FileOperation.Copy -> OperationKind.COPY
        is FileOperation.Move -> OperationKind.MOVE
        is FileOperation.Delete -> OperationKind.DELETE
        is FileOperation.Trash -> OperationKind.TRASH
        is FileOperation.Restore -> OperationKind.RESTORE
        is FileOperation.EmptyTrash -> OperationKind.EMPTY_TRASH
        is FileOperation.Compress -> if (resume == PackResume.RESTORE) OperationKind.EXTRACT else OperationKind.COMPRESS
        is FileOperation.EditZip -> OperationKind.COMPRESS
        is FileOperation.ExtractExtra -> if (picks != null) OperationKind.COPY else OperationKind.EXTRACT
    }

internal val FileOperation.itemCount: Int
    get() = when (this) {
        is FileOperation.Copy -> sources.size
        is FileOperation.Move -> sources.size
        is FileOperation.Delete -> paths.size
        is FileOperation.Trash -> paths.size
        is FileOperation.Restore -> items.size
        is FileOperation.EmptyTrash -> items.size
        is FileOperation.Compress -> sources.size
        is FileOperation.EditZip -> 1
        is FileOperation.ExtractExtra -> picks?.items?.size ?: 1
    }

// Returns true when the file operation touches the displayed folder.
internal fun touches(op: FileOperation, folder: String): Boolean = when (op) {
    is FileOperation.Copy -> op.destination == folder || op.sources.any { parentOf(it) == folder }
    is FileOperation.Move -> op.destination == folder || op.sources.any { parentOf(it) == folder }
    is FileOperation.Delete -> op.paths.any { parentOf(it) == folder }
    is FileOperation.Trash -> op.paths.any { parentOf(it) == folder }
    is FileOperation.Restore -> op.items.any { parentOf(it.originalPath) == folder }
    is FileOperation.EmptyTrash -> false
    is FileOperation.Compress -> parentOf(op.zipPath) == folder || op.sources.any { parentOf(it) == folder }
    is FileOperation.EditZip -> parentOf(op.archivePath) == folder
    is FileOperation.ExtractExtra -> op.outputDir == folder || parentOf(op.archivePath) == folder
}

// A snackbar message; the screen turns it into text.
internal sealed interface BrowserMessage {
    // No app takes this type; the action offers every app.
    data class NoAppToOpen(val path: String) : BrowserMessage
    data class Done(val kind: OperationKind, val count: Int) : BrowserMessage

    // Undo puts them back.
    data class Trashed(val count: Int, val paths: List<String>) : BrowserMessage

    // "Show" opens the folder holding it.
    data class Compressed(val zipPath: String) : BrowserMessage

    // A file only Shizuku can read, too big to copy out to open.
    data object ShizukuTooBig : BrowserMessage

    // An extraction finished; Open goes in, Show points it out.
    data class Extracted(val folder: String) : BrowserMessage

    // Some items failed while the rest went on; "Details" lists them.
    data class PartlyFailed(val kind: OperationKind, val errors: List<String>) : BrowserMessage
    data class Failed(val kind: OperationKind, val reason: String?) : BrowserMessage
    data class ServerGone(val kind: OperationKind) : BrowserMessage
    data class Cancelled(val kind: OperationKind) : BrowserMessage

    // A message from a repository, already written to be shown.
    data class Error(val text: String?) : BrowserMessage
    data class CantPaste(val problem: PasteProblem) : BrowserMessage
    data object InUse : BrowserMessage
    data class Renaming(val name: String) : BrowserMessage
    data object ReadOnly : BrowserMessage
    data object NothingToShare : BrowserMessage

    // Not even the "Open with" chooser could start.
    data object NoAppAtAll : BrowserMessage
    data class Bookmarked(val label: String) : BrowserMessage
    data class ExtractStarted(val count: Int) : BrowserMessage
    data object EngineUnavailable : BrowserMessage
}

internal sealed interface BrowserEffect {
    data class Show(val message: BrowserMessage) : BrowserEffect
    data class OpenArchive(val path: String) : BrowserEffect
    data class OpenEditor(val path: String, val htmlPreview: Boolean) : BrowserEffect
    data class OpenMedia(val items: List<MediaEntry>, val index: Int) : BrowserEffect
    data class OpenXapk(val path: String) : BrowserEffect
    data class OpenPackXapk(val apkPaths: List<String>, val obbPaths: List<String>) : BrowserEffect
}

// Where a folder's list was scrolled to, kept while the pane lives.
internal data class ScrollPosition(val index: Int = 0, val offset: Int = 0)
