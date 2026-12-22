package io.github.xnick417x.hatch.feature.archive

import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveLogicTest {
    @Test
    fun `crumbs start at the archive and walk down`() {
        assertEquals(listOf("a.zip" to ""), archiveCrumbs("a.zip", ""))
        assertEquals(
            listOf("a.zip" to "", "x" to "x", "y" to "x/y"),
            archiveCrumbs("a.zip", "x/y/"),
        )
    }

    @Test
    fun `internal storage reads as a name`() {
        val root = "/storage/emulated/0"
        assertEquals("Internal storage/Download", displayPath("/storage/emulated/0/Download", root, "Internal storage"))
        assertEquals("Internal storage", displayPath("/storage/emulated/0", "$root/", "Internal storage"))
        assertEquals("/storage/emulated/01/x", displayPath("/storage/emulated/01/x", root, "Internal storage"))
        assertEquals("/storage/1234-5678/x", displayPath("/storage/1234-5678/x", root, "Internal storage"))
    }

    @Test
    fun `two panes only where there is room and the window is not a phone`() {
        assertFalse(useTwoPanes(400.dp, compactWindow = true, embedded = false))
        assertFalse("a wide compact window stays single", useTwoPanes(590.dp, compactWindow = true, embedded = false))
        assertTrue(useTwoPanes(700.dp, compactWindow = false, embedded = false))
        assertFalse("a medium window minus a rail can be too narrow", useTwoPanes(520.dp, compactWindow = false, embedded = false))
        assertTrue("an embedded pane goes by its own width", useTwoPanes(600.dp, compactWindow = true, embedded = true))
        assertFalse(useTwoPanes(450.dp, compactWindow = false, embedded = true))
    }

    @Test
    fun `the side panel stays between its limits`() {
        assertEquals(360.dp, panelWidth(560.dp))
        assertEquals(400.dp, panelWidth(1000.dp))
        assertEquals(420.dp, panelWidth(2000.dp))
    }

    @Test
    fun `the extract panel shrinks to a smaller phone only`() {
        assertEquals(1f, panelScale(428, 932, 0.9f), 0f)
        assertEquals(0.885f, panelScale(381, 825, 1f), 0.001f)
        assertEquals("never too small to read", 0.85f, panelScale(320, 640, 1f), 0f)
        assertEquals("larger text stays large", 1f, panelScale(381, 825, 1.3f), 0f)
        assertEquals("landscape", 1f, panelScale(825, 381, 1f), 0f)
    }

    @Test
    fun `phases read by kind`() {
        assertEquals(R.string.archive_phase_extracting, phaseLabel(task(1, ARCHIVE, TaskPhase.WORKING)))
        assertEquals(R.string.archive_phase_testing, phaseLabel(task(1, ARCHIVE, TaskPhase.WORKING, kind = TaskKind.TEST)))
        assertEquals(R.string.archive_phase_restoring, phaseLabel(task(1, ARCHIVE, TaskPhase.WORKING, kind = TaskKind.RESTORE)))
        assertEquals(R.string.archive_phase_queued, phaseLabel(task(1, ARCHIVE, TaskPhase.QUEUED)))
        assertEquals(R.string.archive_phase_checking, phaseLabel(task(1, ARCHIVE, TaskPhase.CHECKING)))
        assertEquals(R.string.archive_phase_reading, phaseLabel(task(1, ARCHIVE, TaskPhase.CHECKING).copy(readTotal = 10)))
        assertFalse(canPause(task(1, ARCHIVE, TaskPhase.PAUSING)))
        assertTrue(canPause(task(1, ARCHIVE, TaskPhase.QUEUED)))
    }
}
