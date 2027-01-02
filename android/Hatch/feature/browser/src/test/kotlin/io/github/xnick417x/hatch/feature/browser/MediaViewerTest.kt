package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.files.FileKind
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaViewerTest {
    private fun taken(vararg times: Long) = times.map { MediaEntry("/p/$it.jpg", "$it.jpg", FileKind.IMAGE, 1, it) }

    @Test
    fun `deleting a photo shows the newer one, whichever way the folder is sorted`() {
        assertEquals(1, pageAfterDelete(taken(5, 4, 3, 2, 1), 2))
        assertEquals(2, pageAfterDelete(taken(1, 2, 3, 4, 5), 2))
    }

    @Test
    fun `at the end it shows the one that is left`() {
        assertEquals(0, pageAfterDelete(taken(5, 4, 3), 0))
        assertEquals(1, pageAfterDelete(taken(1, 2, 3), 2))
        assertEquals(0, pageAfterDelete(taken(2, 1), 1))
    }

    @Test
    fun `sorted by anything but date it shows the next one`() {
        assertEquals(2, pageAfterDelete(taken(4, 1, 5, 2), 2))
        assertEquals(1, pageAfterDelete(taken(3, 3, 3), 1))
    }
}
