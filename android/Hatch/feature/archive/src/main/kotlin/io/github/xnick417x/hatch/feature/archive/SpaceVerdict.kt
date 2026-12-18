package io.github.xnick417x.hatch.feature.archive

import io.github.xnick417x.hatch.engine.SpacePlan

// Something about a space plan worth explaining next to the verdict.
sealed interface SpaceNote {
    // Output on another volume can't use the freed archive space.
    data object OtherVolume : SpaceNote

    // A solid block frees only when whole; suggestKeep if that fits.
    data class SolidBlock(val suggestKeep: Boolean) : SpaceNote

    // FAT32 and exFAT can't free space inside a file.
    data object KeptWhole : SpaceNote

    // The space needed in place is an estimate; the run checks it again.
    data object Estimated : SpaceNote

    // One file of `size` across `parts` frees nothing until it is all out.
    data class FileBound(val size: Long, val parts: Int, val suggestKeep: Boolean) : SpaceNote

    // The engine's own reason for refusing, written to be shown as it is.
    data class Refusal(val text: String) : SpaceNote

    // Files are in the way; the person is asked first.
    data class FilesInTheWay(val count: Long) : SpaceNote
}

// The other mode, offered when it would fit and this one doesn't.
enum class ModeOffer {
    KEEP_ARCHIVE,
    IN_PLACE,
}

data class SpaceVerdict(
    val fits: Boolean,
    val needed: Long,
    val free: Long,
    val freeAfter: Long,
    val keepFree: Long,
    val inPlaceNeeds: Long,
    val normalNeeds: Long,
    val notes: List<SpaceNote>,
    val offer: ModeOffer?,
)

// Turns the engine's plan into screen text, testable alone.
fun spaceVerdict(plan: SpacePlan, inPlaceAllowed: Boolean = true): SpaceVerdict {
    val fits = plan.fits && plan.refusal == null
    val inPlace = !plan.keepArchive
    // A started or refused run can't change mode.
    val offer = when {
        fits || !plan.either || plan.refusal != null -> null
        inPlace && plan.normalFits -> ModeOffer.KEEP_ARCHIVE
        !inPlace && plan.inPlaceFits && inPlaceAllowed -> ModeOffer.IN_PLACE
        else -> null
    }
    val notes = buildList {
        plan.refusal?.let { add(SpaceNote.Refusal(it)) }
        // Matters only when the archive is freed as it goes.
        if (inPlace && !plan.reclaims) add(SpaceNote.OtherVolume)
        if (inPlace && plan.archiveKeptWhole) add(SpaceNote.KeptWhole)
        if (inPlace && plan.inPlaceEstimated) add(SpaceNote.Estimated)
        val bound = plan.fileBoundSize
        if (inPlace && !fits && bound != null) {
            add(SpaceNote.FileBound(bound, plan.fileBoundParts, plan.either && plan.normalFits))
        }
        if (inPlace && plan.solidBlockBound) {
            add(SpaceNote.SolidBlock(suggestKeep = !fits && plan.either && plan.normalFits))
        }
        if (plan.existingCount > 0) add(SpaceNote.FilesInTheWay(plan.existingCount))
    }
    return SpaceVerdict(
        fits = fits,
        needed = plan.needed,
        free = plan.free,
        freeAfter = plan.freeAfter,
        keepFree = plan.keepFree,
        inPlaceNeeds = plan.inPlaceNeeds,
        normalNeeds = plan.normalNeeds,
        notes = notes,
        offer = offer,
    )
}
