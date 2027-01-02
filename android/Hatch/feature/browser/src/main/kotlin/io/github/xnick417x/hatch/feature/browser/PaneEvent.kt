package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.data.ViewMode
import io.github.xnick417x.hatch.files.ArchiveEncryption
import io.github.xnick417x.hatch.files.ArchiveFormat
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.PackResume
import io.github.xnick417x.hatch.files.SortOrder

// Everything the pane's UI can ask for. The stateful wrapper routes each one.
internal sealed interface PaneEvent {
    data class Open(val item: FileItem) : PaneEvent
    data class LongPress(val path: String) : PaneEvent
    data class Select(val paths: Set<String>) : PaneEvent
    data class Navigate(val path: String) : PaneEvent
    data object GoUp : PaneEvent
    data object GoHome : PaneEvent
    data object GoToStorage : PaneEvent
    data object Refresh : PaneEvent
    data object Retry : PaneEvent
    data object Search : PaneEvent
    data object Settings : PaneEvent
    data class SetViewMode(val mode: ViewMode) : PaneEvent
    data class SetListSize(val size: Int) : PaneEvent
    data class SetGridSize(val size: Int) : PaneEvent
    data class SetSort(val order: SortOrder) : PaneEvent
    data class SetShowHidden(val show: Boolean) : PaneEvent
    data object SelectAll : PaneEvent
    data object InvertSelection : PaneEvent
    data object ClearSelection : PaneEvent
    data class Act(val action: ItemAction, val paths: List<String>) : PaneEvent
    data object Paste : PaneEvent
    data object ClearClipboard : PaneEvent
    data class New(val folder: Boolean) : PaneEvent
    data object BookmarkFolder : PaneEvent
    data object FolderProperties : PaneEvent
    data class CancelOperation(val id: Long) : PaneEvent
    data object Revealed : PaneEvent
    data object Focus : PaneEvent

    // Answers from dialogs.
    data object DismissDialog : PaneEvent
    data class ConfirmDelete(val permanent: Boolean = false) : PaneEvent
    data class Create(val name: String, val folder: Boolean) : PaneEvent
    data class Rename(val item: FileItem, val name: String, val overwrite: Boolean = false) : PaneEvent
    data class EditRename(val item: FileItem, val name: String) : PaneEvent
    data class Compress(
        val sources: List<String>,
        val name: String,
        val format: ArchiveFormat = ArchiveFormat.ZIP,
        val level: Int = 6,
        val password: String? = null,
        val encryption: ArchiveEncryption = ArchiveEncryption.AES_256,
        val deleteSource: Boolean = false,
        val separateArchives: Boolean = false,
        val overwrite: Boolean? = null,
        val splitBytes: Long? = null,
        val removeSources: Boolean = false,
        val solid: Boolean = false,
    ) : PaneEvent
    data class ResumeZip(val zipPath: String, val how: PackResume) : PaneEvent
    data class RenameCompress(val dialog: BrowserDialog.ConfirmCompressOverwrite) : PaneEvent
    // The compress dialog's delete and separate ticks become the Settings defaults.
    data class RememberCompress(val after: Boolean, val during: Boolean, val separate: Boolean) : PaneEvent
    data class ExtractTo(val archives: List<String>, val destination: String) : PaneEvent
    data class Transfer(val paths: List<String>, val destination: String, val move: Boolean) : PaneEvent
    data class TransferToAppStorage(
        val paths: List<String>,
        val treeUri: String,
        val documentId: String,
        val label: String,
        val move: Boolean,
    ) : PaneEvent
    data class TransferToNetwork(
        val paths: List<String>,
        val serverId: String,
        val path: String,
        val label: String,
        val move: Boolean,
    ) : PaneEvent
    data object Hash : PaneEvent
}
