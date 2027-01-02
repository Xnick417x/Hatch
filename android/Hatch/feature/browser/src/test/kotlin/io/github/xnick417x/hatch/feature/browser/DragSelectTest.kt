package io.github.xnick417x.hatch.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DragSelectTest {
    private val keys = listOf("a", "b", "c", "d", "e")

    @Test
    fun `a drag selects everything between, both ways, and keeps what was selected`() {
        assertEquals(setOf("a", "c", "d", "e"), dragSelection(setOf("a"), keys, "c", "e"))
        assertEquals(setOf("e", "b", "c"), dragSelection(setOf("e"), keys, "c", "b"))
    }

    @Test
    fun `sliding back lets go of the items passed`() {
        assertEquals(setOf("a", "c"), dragSelection(setOf("a"), keys, "c", "c"))
    }

    @Test
    fun `an item that is gone from the folder changes nothing`() {
        assertNull(dragSelection(setOf("a"), keys, "gone", "c"))
        assertNull(dragSelection(setOf("a"), keys, "c", "parent-up"))
    }

    @Test
    fun `the list scrolls only near its edges, faster closer in`() {
        assertEquals(0f, edgeScroll(500f, 1000, 100f, 800f))
        assertTrue(edgeScroll(50f, 1000, 100f, 800f) < 0f)
        assertTrue(edgeScroll(990f, 1000, 100f, 800f) > edgeScroll(910f, 1000, 100f, 800f))
        assertEquals(800f, edgeScroll(1500f, 1000, 100f, 800f))
    }
}
