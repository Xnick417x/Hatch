package io.github.xnick417x.hatch.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeLeftTest {
    private val s = 1_000_000_000L

    @Test
    fun noEstimateInTheFirstFiveSeconds() {
        val t = TimeLeft()
        for (i in 0..4) assertNull(t.update(i * s, i * 100L, 10_000))
        assertEquals(95L, t.update(5 * s, 500, 10_000))
    }

    @Test
    fun aSteadyRateKeepsTheShownEnd() {
        val t = TimeLeft()
        var last: Long? = null
        for (i in 0..20) last = t.update(i * s, i * 100L, 10_000)
        // 2000 done at 100/s: 80 s left, counting down with the clock.
        assertEquals(80L, last)
        // A small wobble keeps the end already shown.
        assertEquals(79L, t.update(21 * s, 2_105, 10_000))
    }

    @Test
    fun aJumpingRateShowsNothing() {
        val t = TimeLeft()
        for (i in 0..5) t.update(i * s, i * 10L, 100_000)
        // Ten times faster in the newer half.
        for (i in 6..10) t.update(i * s, 50 + (i - 5) * 1_000L, 100_000)
        assertNull(t.update(11 * s, 6_050, 100_000))
    }

    @Test
    fun doneOrUnknownTotalShowsNothing() {
        val t = TimeLeft()
        for (i in 0..6) t.update(i * s, i * 100L, 10_000)
        assertNull(t.update(7 * s, 10_000, 10_000))
        assertNull(TimeLeft().update(0, 0, 0))
    }
}
