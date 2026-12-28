package io.github.xnick417x.hatch.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameScrubTest {
    @Test
    fun theNearestFrameIsFoundAlsoWhenFramesAreUneven() {
        val times = longArrayOf(0, 33_000, 50_000, 120_000)
        assertEquals(0, nearestFrame(times, -5))
        assertEquals(1, nearestFrame(times, 33_000))
        assertEquals(1, nearestFrame(times, 41_000))
        assertEquals(2, nearestFrame(times, 42_000))
        assertEquals(3, nearestFrame(times, 900_000))
    }

    @Test
    fun aVideoWithoutFrameTimesGetsEvenStepsFromItsStart() {
        assertEquals(0L, evenFrames(0).first())
        val middle = evenFrames(10_000_000)
        assertEquals(121, middle.size)
        assertTrue(middle.first() < 10_000_000 && middle.last() > 10_000_000)
    }

    @Test
    fun aSeekNeverLandsAfterItsFrame() {
        assertEquals(42_966L, seekMillis(42_966_667))
        assertEquals(43_000L, seekMillis(43_000_000))
    }

    @Test
    fun frameTimesShowThousandths() {
        assertEquals("00:01.034", formatFrameTime(1_034))
        assertEquals("1:00:00.007", formatFrameTime(3_600_007))
    }
}
