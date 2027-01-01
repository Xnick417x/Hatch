package io.github.xnick417x.hatch.feature.archive

import io.github.xnick417x.hatch.engine.StreamLayer

import io.github.xnick417x.hatch.engine.ArchiveEntry
import io.github.xnick417x.hatch.engine.ArchiveInfo
import io.github.xnick417x.hatch.engine.ArchiveState
import io.github.xnick417x.hatch.engine.ErrorDetail
import io.github.xnick417x.hatch.engine.ErrorKind
import io.github.xnick417x.hatch.engine.Inside
import io.github.xnick417x.hatch.engine.SpacePlan
import io.github.xnick417x.hatch.engine.TaskState

// Where a fresh extraction puts its files.
enum class Destination {
    // Beside the archive; offered only with one top item.
    HERE,

    // The folder named after the archive.
    NEW_FOLDER,

    // A folder the person picked; the files go straight into it.
    CUSTOM,
}

// What the screen as a whole is showing.
sealed interface ArchiveStatus {
    // Set while a compressed tar is read in full.
    data class Opening(val fraction: Float? = null) : ArchiveStatus

    data class Password(val wrong: Boolean) : ArchiveStatus

    data class Failed(
        val kind: ErrorKind,
        val message: String,
        // A RAR 4 archive on a build without UnRAR.
        val needsRarBuild: Boolean,
        val detail: ErrorDetail? = null,
    ) : ArchiveStatus

    // The native engine could not be loaded, so nothing can be opened.
    data class Unavailable(val reason: String?) : ArchiveStatus

    // Open and browsable; [ArchiveUiState.info] is set.
    data object Ready : ArchiveStatus

    // A compressed file shown as its one inner file, layer by layer.
    data class Layer(val layer: StreamLayer) : ArchiveStatus

    // A task for this archive is queued or running, so it is not opened meanwhile.
    data class Busy(val task: TaskState) : ArchiveStatus

    // The task this screen watched extracted everything.
    data class Extracted(val output: String?, val keptArchive: Boolean) : ArchiveStatus
}

data class ContentsState(
    // From the archive's top, "" for the top itself.
    val dir: String = "",
    // Null while the folder loads.
    val entries: List<ArchiveEntry>? = null,
    val error: String? = null,
) {
    val atTop: Boolean get() = dir.isEmpty()
}

data class SearchState(
    val active: Boolean = false,
    val query: String = "",
    // Null until a search ran for [query].
    val results: List<ArchiveEntry>? = null,
    val running: Boolean = false,
    val error: String? = null,
)

data class ExtractOptions(
    val destination: Destination,
    val customFolder: String?,
    // Beside the archive works when it has one top item.
    val hereAvailable: Boolean,
    // Where "Next to the archive" ends up, such as Download/Photos.
    val hereResult: String?,
    val hereOutput: String,
    val newFolder: String,
    val keepArchive: Boolean,
    // The archive can't be extracted in place, so it is always kept.
    val keepForced: Boolean,
    val verifyFirst: Boolean,
    val keepFree: Long,
    // Whether starting saves these choices as the ones every archive opens with.
    val remember: Boolean = false,
    // Open the new folder or chosen destination once the extraction finishes.
    val openWhenDone: Boolean = false,
) {
    // The folder the space plan is worked out for.
    val planOutput: String?
        get() = when (destination) {
            Destination.HERE -> hereOutput
            Destination.NEW_FOLDER -> newFolder
            Destination.CUSTOM -> customFolder
        }
}

data class PlanState(
    val loading: Boolean = false,
    val plan: SpacePlan? = null,
    val error: String? = null,
)

// Why the main button can't be pressed right now.
enum class StartBlock {
    NO_ACCESS,
    STARTING,
    NO_FOLDER,
    PLANNING,
    NO_SPACE,
    REFUSED,
}

// Both results are null while it is being read.
data class InsideState(val name: String, val found: Inside? = null, val error: String? = null)

data class ArchiveUiState(
    val path: String,
    val title: String,
    val status: ArchiveStatus,
    // Kept after the session closes, so the header still has something to show.
    val info: ArchiveInfo? = null,
    val contents: ContentsState = ContentsState(),
    val search: SearchState = SearchState(),
    val options: ExtractOptions? = null,
    val plan: PlanState = PlanState(),
    val passwordDraft: String = "",
    val hasAccess: Boolean = true,
    val starting: Boolean = false,
    val extractingEntry: String? = null,
    // Files copied in the file manager, ready to go into this archive.
    val hasCopied: Boolean = false,
    // An archive inside this one being looked into.
    val inside: InsideState? = null,
    // Items picked in the list, to extract only those.
    val selection: List<ArchiveEntry> = emptyList(),
    // Inside a compressed file's tar: Back at its top returns to the layer.
    val layerBack: Boolean = false,
    // How the last Test of this archive went, shown on the Test button.
    val testResult: TestResult? = null,
) {
    val archiveState: ArchiveState? get() = info?.state

    // Whole ZIPs on the phone's own storage, with names read as they are.
    val canEdit: Boolean
        get() = status == ArchiveStatus.Ready && info != null && info.state == ArchiveState.FRESH && info.parts.size == 1 &&
            info.nameEncoding == null && info.primary.startsWith("/storage/") && info.primary.endsWith(".zip", ignoreCase = true)

    val selecting: Boolean get() = status == ArchiveStatus.Ready && selection.isNotEmpty()

    val verdict: SpaceVerdict?
        get() = plan.plan?.let { spaceVerdict(it, inPlaceAllowed = options?.keepForced != true) }

    // Why Extract, Continue or Finish is disabled, or null when it can be pressed.
    val startBlock: StartBlock?
        get() {
            if (!hasAccess) return StartBlock.NO_ACCESS
            if (starting) return StartBlock.STARTING
            val state = archiveState ?: return StartBlock.PLANNING
            if (state == ArchiveState.ORPHAN) return null
            val opts = options ?: return StartBlock.PLANNING
            if (state == ArchiveState.FRESH && opts.destination == Destination.CUSTOM && opts.customFolder == null) {
                return StartBlock.NO_FOLDER
            }
            if (plan.loading) return StartBlock.PLANNING
            val p = plan.plan ?: return null
            if (p.refusal != null) return StartBlock.REFUSED
            if (!p.fits) return StartBlock.NO_SPACE
            return null
        }

    // Testing reads the archive and changes nothing, so it only needs access.
    val testBlock: StartBlock?
        get() = when {
            !hasAccess -> StartBlock.NO_ACCESS
            starting -> StartBlock.STARTING
            else -> null
        }
}

sealed interface TestResult {
    data object Passed : TestResult
    data class Failed(val message: String?) : TestResult
}

// One-off things the screen does, outside its state.
sealed interface ArchiveEffect {
    data object Close : ArchiveEffect
    data class OpenTask(val id: Long) : ArchiveEffect
    // After starting: the output folder, not the task list.
    data class OpenFolder(val path: String) : ArchiveEffect
    // Goes to file operations, for a folder only Shizuku can change.
    data class ExtractViaShizuku(val operation: io.github.xnick417x.hatch.files.FileOperation, val folder: String) : ArchiveEffect
    data class OpenFile(val path: String, val name: String, val openAsText: Boolean = false) : ArchiveEffect
    data class Share(val paths: List<String>) : ArchiveEffect
    data class Message(val text: String) : ArchiveEffect
    data class MessageId(val id: Int, val arg: String = "") : ArchiveEffect
}
