package io.github.xnick417x.hatch.feature.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceVerdictTest {
    @Test
    fun `a plan that fits has nothing to explain`() {
        val v = spaceVerdict(plan())
        assertTrue(v.fits)
        assertTrue(v.notes.isEmpty())
        assertNull(v.offer)
        assertEquals(1_000L, v.needed)
        assertEquals(5_000L, v.free)
        assertEquals(4_000L, v.freeAfter)
        assertEquals(100L, v.keepFree)
    }

    @Test
    fun `another volume is explained in place, not when the archive is kept`() {
        assertEquals(listOf(SpaceNote.OtherVolume), spaceVerdict(plan(reclaims = false)).notes)
        assertTrue(spaceVerdict(plan(reclaims = false, keepArchive = true)).notes.isEmpty())
    }

    @Test
    fun `one file across the parts is explained only when in place does not fit`() {
        assertEquals(
            listOf(SpaceNote.FileBound(size = 900, parts = 3, suggestKeep = true)),
            spaceVerdict(plan(fits = false, normalFits = true, fileBoundSize = 900, fileBoundParts = 3)).notes,
        )
        assertTrue(spaceVerdict(plan(fits = true, fileBoundSize = 900, fileBoundParts = 3)).notes.isEmpty())
        assertTrue(spaceVerdict(plan(fits = false, keepArchive = true, fileBoundSize = 900)).notes.isEmpty())
    }

    @Test
    fun `a solid block suggests keeping the archive only when that fits`() {
        assertEquals(
            listOf(SpaceNote.SolidBlock(suggestKeep = true)),
            spaceVerdict(plan(fits = false, solidBlockBound = true, normalFits = true)).notes,
        )
        assertEquals(
            listOf(SpaceNote.SolidBlock(suggestKeep = false)),
            spaceVerdict(plan(fits = false, solidBlockBound = true, normalFits = false)).notes,
        )
        assertEquals(
            "when it fits there is nothing to suggest",
            listOf(SpaceNote.SolidBlock(suggestKeep = false)),
            spaceVerdict(plan(fits = true, solidBlockBound = true)).notes,
        )
    }

    @Test
    fun `a volume that can't free inside a file keeps the archive whole`() {
        assertEquals(listOf(SpaceNote.KeptWhole), spaceVerdict(plan(archiveKeptWhole = true)).notes)
    }

    @Test
    fun `an estimated in-place figure says so, only in place`() {
        assertEquals(listOf(SpaceNote.Estimated), spaceVerdict(plan(inPlaceEstimated = true)).notes)
        assertTrue(spaceVerdict(plan(inPlaceEstimated = true, keepArchive = true)).notes.isEmpty())
    }

    @Test
    fun `a refusal never fits and is shown first`() {
        val v = spaceVerdict(plan(fits = true, refusal = "The output folder is read only", reclaims = false))
        assertFalse(v.fits)
        assertEquals(listOf(SpaceNote.Refusal("The output folder is read only"), SpaceNote.OtherVolume), v.notes)
        assertNull("a refusal is not about space, so switching mode doesn't help", v.offer)
    }

    @Test
    fun `files in the way are counted`() {
        assertEquals(listOf(SpaceNote.FilesInTheWay(3)), spaceVerdict(plan(existingCount = 3)).notes)
    }

    @Test
    fun `the other mode is offered when it would fit`() {
        assertEquals(ModeOffer.KEEP_ARCHIVE, spaceVerdict(plan(fits = false, normalFits = true, inPlaceFits = false)).offer)
        assertEquals(
            ModeOffer.IN_PLACE,
            spaceVerdict(plan(fits = false, keepArchive = true, normalFits = false, inPlaceFits = true)).offer,
        )
        assertNull(spaceVerdict(plan(fits = false, normalFits = false, inPlaceFits = false)).offer)
    }

    @Test
    fun `no offer once a run started or when in place is refused`() {
        assertNull(spaceVerdict(plan(fits = false, either = false, normalFits = true)).offer)
        assertNull(
            spaceVerdict(plan(fits = false, keepArchive = true, inPlaceFits = true, normalFits = false), inPlaceAllowed = false).offer,
        )
    }
}
