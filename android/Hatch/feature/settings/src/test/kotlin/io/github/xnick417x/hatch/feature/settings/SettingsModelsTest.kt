package io.github.xnick417x.hatch.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class KeepFreeTest {
    private val gb = 1_000_000_000L

    @Test
    fun rangeIsZeroToTwentyGigabytesInHalves() {
        assertEquals(40, KeepFree.POSITIONS)
        assertEquals(0L, KeepFree.fromPosition(0f))
        assertEquals(20 * gb, KeepFree.fromPosition(40f))
        assertEquals(gb / 2, KeepFree.fromPosition(1f))
    }

    @Test
    fun positionsRoundToTheNearestStep() {
        assertEquals(gb, KeepFree.fromPosition(2.4f))
        assertEquals(3 * gb / 2, KeepFree.fromPosition(2.6f))
        assertEquals(0L, KeepFree.fromPosition(-3f))
        assertEquals(20 * gb, KeepFree.fromPosition(99f))
    }

    @Test
    fun positionOfAValue() {
        assertEquals(4f, KeepFree.toPosition(2 * gb), 0f)
        assertEquals(0f, KeepFree.toPosition(-1), 0f)
        assertEquals(40f, KeepFree.toPosition(50 * gb), 0f)
    }

    @Test
    fun snapClampsAndRounds() {
        assertEquals(0L, KeepFree.snap(-5))
        assertEquals(2 * gb, KeepFree.snap(2 * gb + 100))
        assertEquals(5 * gb / 2, KeepFree.snap(2 * gb + gb / 4))
        assertEquals(20 * gb, KeepFree.snap(30 * gb))
    }

    @Test
    fun stepMovesHalfAGigabyte() {
        assertEquals(5 * gb / 2, KeepFree.step(2 * gb, 1))
        assertEquals(3 * gb / 2, KeepFree.step(2 * gb, -1))
        assertEquals(2 * gb, KeepFree.step(2 * gb, 0))
    }

    @Test
    fun stepFromBetweenStepsLandsOnTheNeighbour() {
        val odd = 2 * gb + 300_000_000L
        assertEquals(5 * gb / 2, KeepFree.step(odd, 1))
        assertEquals(2 * gb, KeepFree.step(odd, -1))
    }

    @Test
    fun stepStaysInRange() {
        assertEquals(0L, KeepFree.step(0, -1))
        assertEquals(20 * gb, KeepFree.step(20 * gb, 1))
        assertEquals(20 * gb, KeepFree.step(30 * gb, 1))
        assertEquals(39 * gb / 2, KeepFree.step(30 * gb, -1))
    }

    @Test
    fun boundsForTheButtons() {
        assertFalse(KeepFree.canDecrease(0))
        assertTrue(KeepFree.canDecrease(gb / 2))
        assertTrue(KeepFree.canIncrease(0))
        assertFalse(KeepFree.canIncrease(20 * gb))
    }

    @Test
    fun gigabytesText() {
        assertEquals("0", KeepFree.gigabytes(0, Locale.US))
        assertEquals("2", KeepFree.gigabytes(2 * gb, Locale.US))
        assertEquals("2.5", KeepFree.gigabytes(5 * gb / 2, Locale.US))
        assertEquals("2,5", KeepFree.gigabytes(5 * gb / 2, Locale.GERMANY))
        assertEquals("2.3", KeepFree.gigabytes(2_300_000_000L, Locale.US))
        assertEquals("1.23", KeepFree.gigabytes(1_234_000_000L, Locale.US))
    }
}

class TrashDaysTest {
    @Test
    fun standardOptions() {
        assertEquals(listOf(7, 14, 30, 60, 90), TrashDays.OPTIONS)
        assertEquals(TrashDays.OPTIONS, TrashDays.optionsFor(30))
    }

    @Test
    fun anUnusualStoredValueStaysOffered() {
        assertEquals(listOf(7, 14, 30, 45, 60, 90), TrashDays.optionsFor(45))
        assertEquals(listOf(1, 7, 14, 30, 60, 90), TrashDays.optionsFor(1))
        assertEquals(listOf(7, 14, 30, 60, 90, 365), TrashDays.optionsFor(365))
    }

    @Test
    fun outOfRangeValuesAreClamped() {
        assertEquals(listOf(1, 7, 14, 30, 60, 90), TrashDays.optionsFor(0))
        assertEquals(listOf(7, 14, 30, 60, 90, 365), TrashDays.optionsFor(1000))
    }
}
