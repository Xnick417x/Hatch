package io.github.xnick417x.hatch.feature.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InPlaceLimitTest {
    @Test
    fun `every cause the engine names has its own text`() {
        val causes = listOf("parts", "hardLink", "rar", "tar", "rpm", "disk", "zipIndex", "zip", "stream")
        assertEquals(causes.size, causes.mapNotNull { inPlaceLimit(it) }.toSet().size)
    }

    @Test
    fun `an unknown cause falls back to the engine's words`() {
        assertNull(inPlaceLimit(null))
        assertNull(inPlaceLimit("somethingNew"))
    }
}
