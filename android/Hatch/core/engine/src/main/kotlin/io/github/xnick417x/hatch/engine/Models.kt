package io.github.xnick417x.hatch.engine

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// What the engine was built with.
@Serializable
data class EngineInfo(
    val version: String,
    val rar: Boolean,
)

// Kinds of failure the engine tells apart; see `bridge::error` in Rust.
enum class ErrorKind {
    PASSWORD_NEEDED,
    WRONG_PASSWORD,
    UNSUPPORTED,
    DAMAGED,
    FAILED,
    ;

    companion object {
        fun of(kind: String): ErrorKind = when (kind) {
            "password_needed" -> PASSWORD_NEEDED
            "wrong_password" -> WRONG_PASSWORD
            "unsupported" -> UNSUPPORTED
            "damaged" -> DAMAGED
            else -> FAILED
        }
    }
}

// An engine error, with a message written to be shown as it is.
class EngineException(val kind: ErrorKind, message: String, val detail: ErrorDetail? = null) : Exception(message)

// What went wrong, as a code the app says in its own words; see `bridge::detail_json`.
@Serializable
data class ErrorDetail(
    val code: String,
    // noSpace: the bytes still missing, when known.
    val more: Long? = null,
    // missingPart: the file name of the part that is not there.
    val name: String? = null,
)

// A compressed file's one layer: `Dxvk.wcp` (XZ) holds the tar `Dxvk`.
@Serializable
data class StreamLayer(
    val format: String,
    val innerName: String,
    val innerIsTar: Boolean,
) {
    // The engine reads gz, bz2, xz and zstd tars in place, not LZ4.
    val opensHere: Boolean get() = innerIsTar && format != "LZ4"
}

// Changes to a ZIP's entries; see `bridge::ZipChanges`.
@Serializable
data class ZipChanges(
    val remove: List<String> = emptyList(),
    // The path now and the path wanted.
    val rename: List<String>? = null,
    // Files and folders on the phone, put into the folder [into].
    val add: List<String> = emptyList(),
    val into: String = "",
)

// What an archive inside an archive holds; see `bridge::Inside`.
@Serializable
data class Inside(
    val items: List<InsideItem> = emptyList(),
    // Why it was not read, in English.
    val skipped: String? = null,
)

// Paths inside archives further in are joined with "!/".
@Serializable
data class InsideItem(val path: String, val dir: Boolean, val size: Long)

// What a recovery from a damaged ZIP got back; see `bridge::Recovered`.
@Serializable
data class Recovered(
    val output: String,
    val files: Long,
    val bytes: Long,
    val folders: Long,
    val already: Long = 0,
    // One English line each: what could not be recovered and why.
    val lost: List<String> = emptyList(),
    val indexReached: Boolean = true,
)

@Serializable
data class Located(
    val primary: String,
    val hasProgress: Boolean,
    val journal: String,
    val defaultOutput: String,
)

// What a half-extracted archive's journal says, without opening it.
@Serializable
data class JournalRecord(
    val output: String,
    val keep: Boolean,
    val totalSize: Long,
    val format: String,
    // Whether any extracted file is recorded, so a resume skips it.
    val saved: Boolean = true,
    // Output bytes out, by the share of the archive past.
    val bytesDone: Long = 0,
)

enum class ArchiveState {
    // Nothing extracted yet.
    FRESH,

    // Half extracted: an extraction continues from its journal.
    RESUME,

    // Everything is out; only the clean up is left.
    ORPHAN,
}

@Serializable
data class ArchiveInfo(
    val handle: Long,
    val primary: String,
    val name: String,
    val parts: List<String>,
    val format: String,
    @SerialName("state") val stateName: String,
    val encrypted: Boolean,
    val password: String? = null,
    val keepsArchive: Boolean,
    val output: String,
    val hereOutput: String,
    val singleRoot: Boolean,
    val archiveSize: Long,
    val totalSize: Long,
    val remainingSize: Long,
    val itemCount: Long,
    val fileCount: Long,
    val inPlaceRefusal: String? = null,
    // Which refusal it is, for a translated text; null when there is none.
    val inPlaceCause: String? = null,
    // How names not marked UTF-8 were read, e.g. "cp932"; null when all are.
    val nameEncoding: String? = null,
) {
    // The first part's file name; the parts count is shown in the user's language.
    val shownName: String
        get() = if (parts.size > 1) parts.first().substringAfterLast('/') else name

    val state: ArchiveState
        get() = when (stateName) {
            "resume" -> ArchiveState.RESUME
            "orphan" -> ArchiveState.ORPHAN
            else -> ArchiveState.FRESH
        }
}

// One file or folder inside an archive.
@Serializable
data class ArchiveEntry(
    val name: String,
    // From the archive's top, `/` between names.
    val path: String,
    val dir: Boolean,
    val link: Boolean,
    val size: Long,
    // Files below a folder; 1 for a file.
    val files: Long,
    // Seconds since 1970.
    val mtime: Long? = null,
)

// An item to extract and the full path it gets.
@Serializable
data class ArchivePick(val path: String, val dest: String)

// Whether an extraction fits, in the engine's numbers.
@Serializable
data class SpacePlan(
    val free: Long,
    val needed: Long,
    val keepFree: Long,
    val fits: Boolean,
    val freeAfter: Long,
    val keepArchive: Boolean,
    val normalNeeds: Long,
    val inPlaceNeeds: Long,
    val normalFits: Boolean,
    val inPlaceFits: Boolean,
    // The in-place figure is worked out, not measured (one-frame tar.zst).
    val inPlaceEstimated: Boolean = false,
    // Nothing is extracted yet, so either mode can still be chosen.
    val either: Boolean,
    // False when output is on another volume.
    val reclaims: Boolean,
    val solidBlockBound: Boolean,
    val archiveKeptWhole: Boolean,
    // One file holds the space until all of it is out; null when none does.
    val fileBoundSize: Long? = null,
    val fileBoundParts: Int = 0,
    val refusal: String? = null,
    val existing: List<String> = emptyList(),
    val existingCount: Long = 0,
)

// What the app asks the engine to run; matches `bridge::TaskRequest`.
@Serializable
sealed interface TaskRequest {
    val archive: String

    @Serializable
    @SerialName("extract")
    data class Extract(
        override val archive: String,
        // Null continues an earlier run or uses the default folder.
        val output: String?,
        val keepFree: Long,
        val verifyFirst: Boolean,
        val keepArchive: Boolean,
        val password: String?,
        val here: Boolean,
        // The top item this run creates, guarded while it writes.
        val writes: String? = null,
        // When the disk fills, wait for space and go on instead of failing.
        val waitForSpace: Boolean = true,
        // How a ZIP's names not marked UTF-8 are read; null lets the engine guess.
        val nameEncoding: String? = null,
        // For a content:// archive: its name, and a file number set as it starts.
        val heldName: String? = null,
        val heldFd: Int? = null,
        // Names that differ only in case come out numbered instead of refused.
        val keepCaseTwins: Boolean = false,
        // One of several archives for the same folder: equal files are kept once.
        val merge: Boolean = false,
    ) : TaskRequest

    @Serializable
    @SerialName("test")
    data class Test(
        override val archive: String,
        val password: String?,
    ) : TaskRequest

    @Serializable
    @SerialName("restore")
    data class Restore(
        override val archive: String,
        // Only a RAR with encrypted names needs one; asked for when missing.
        val password: String? = null,
        val heldName: String? = null,
        val heldFd: Int? = null,
    ) : TaskRequest
}

// Updates a running task sends; matches `bridge::update_json`.
@Serializable
sealed interface EngineUpdate {
    @Serializable @SerialName("checking") data object Checking : EngineUpdate
    @Serializable @SerialName("unlocked") data class Unlocked(val password: String) : EngineUpdate
    @Serializable @SerialName("planned") data class Planned(val plan: SpacePlan) : EngineUpdate
    @Serializable @SerialName("no_space") data class NoSpace(val plan: SpacePlan) : EngineUpdate
    @Serializable @SerialName("verifying") data object Verifying : EngineUpdate
    @Serializable @SerialName("working") data class Working(val output: String, val keep: Boolean, val block: Long = 0, val saves: Boolean = true) : EngineUpdate
    @Serializable @SerialName("paused") data object Paused : EngineUpdate
    @Serializable @SerialName("waitingForSpace") data class WaitingForSpace(val missing: Long) : EngineUpdate
    @Serializable @SerialName("extracted") data class Extracted(val output: String, val keep: Boolean) : EngineUpdate
    @Serializable @SerialName("tested") data class Tested(val entries: Long) : EngineUpdate
    @Serializable
    @SerialName("restored")
    data class Restored(
        val entries: Long,
        val output: String,
        val kept: Boolean,
        val setAside: Long,
        // Files left as they are: changed after the run, or not checkable.
        val changed: Long = 0,
        val unchecked: Long = 0,
        val leftNames: List<String> = emptyList(),
    ) : EngineUpdate

    @Serializable
    @SerialName("failed")
    data class Failed(val message: String, val resumable: Boolean, val detail: ErrorDetail? = null) : EngineUpdate
}

// Files already in the way, asked about before anything starts.
@Serializable
data class ReplaceQuestion(
    val existing: List<String>,
    val output: String,
    val removesArchive: Boolean,
)

// The choice per file in the way; unlisted ones are replaced.
@Serializable
data class ReplaceAnswer(
    // Keep the existing file; the archive's copy is dropped.
    val keep: List<String> = emptyList(),
    // Keep both: the archive's copy is extracted under a new name.
    val both: List<String> = emptyList(),
)

// The encodings a ZIP's names not marked UTF-8 can be read in, with labels.
val NAME_ENCODINGS = listOf(
    "cp437" to "CP437",
    "cp932" to "CP932 (Shift-JIS)",
    "gbk" to "GBK",
    "big5" to "Big5",
    "euc-kr" to "EUC-KR",
    "cp866" to "CP866",
    "cp1251" to "CP1251",
    "utf-8" to "UTF-8",
)
