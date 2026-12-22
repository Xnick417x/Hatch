package io.github.xnick417x.hatch.feature.home

import io.github.xnick417x.hatch.files.VolumeKind
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSectionsTest {
    private val volumes = listOf(
        volume(),
        volume(path = "/storage/1234-ABCD", label = "SD card", kind = VolumeKind.SD_CARD),
        systemVolume,
    )

    @Test
    fun `display path names the volume`() {
        assertEquals("Internal storage", displayPath(ROOT, volumes))
        assertEquals("Internal storage/Download/x", displayPath("$ROOT/Download/x", volumes))
        assertEquals("SD card/Films", displayPath("/storage/1234-ABCD/Films", volumes))
        // The system root isn't a volume, so paths stay as they are.
        assertEquals("/data/local/tmp", displayPath("/data/local/tmp", volumes))
        // A sibling whose name starts the same is not inside the volume.
        assertEquals("/storage/emulated/01", displayPath("/storage/emulated/01", volumes))
    }

    @Test
    fun `names and parents use forward slashes on any machine`() {
        assertEquals("a.zip", nameOf("$ROOT/Download/a.zip"))
        assertEquals("Download", nameOf("$ROOT/Download/"))
        assertEquals("/", nameOf("/"))
        assertEquals("$ROOT/Download", parentOf("$ROOT/Download/a.zip"))
        assertEquals("/", parentOf("/storage"))
        assertEquals("/", parentOf("/"))
    }

    @Test
    fun `one column holds everything in order`() {
        val a = homeArrangement(columns = 1, hasActive = true, hasContinue = true)
        assertEquals(emptyList<HomeSection>(), a.top)
        assertEquals(
            listOf(
                listOf(
                    HomeSection.ACTIVE,
                    HomeSection.CONTINUE,
                    HomeSection.STORAGE,
                    HomeSection.QUICK_ACCESS,
                    HomeSection.BOOKMARKS,
                    HomeSection.RECENT,
                ),
            ),
            a.columns,
        )
        assertEquals(
            listOf(HomeSection.STORAGE, HomeSection.QUICK_ACCESS, HomeSection.BOOKMARKS, HomeSection.RECENT),
            homeArrangement(columns = 1, hasActive = false, hasContinue = false).columns.single(),
        )
    }

    @Test
    fun `two columns put active work across the top`() {
        val a = homeArrangement(columns = 2, hasActive = true, hasContinue = true)
        assertEquals(listOf(HomeSection.ACTIVE), a.top)
        assertEquals(
            listOf(
                listOf(HomeSection.CONTINUE, HomeSection.STORAGE, HomeSection.QUICK_ACCESS),
                listOf(HomeSection.BOOKMARKS, HomeSection.RECENT),
            ),
            a.columns,
        )
    }

    @Test
    fun `three columns never leave the middle one empty`() {
        val busy = homeArrangement(columns = 3, hasActive = true, hasContinue = false)
        assertEquals(listOf(HomeSection.ACTIVE), busy.columns[1])
        val idle = homeArrangement(columns = 3, hasActive = false, hasContinue = false)
        assertEquals(3, idle.columns.size)
        assertEquals(true, idle.columns.none { it.isEmpty() })
    }

    @Test
    fun `quick access ends with trash and system`() {
        val tiles = quickAccess(emptyList(), trashCount = 0)
        assertEquals(listOf(QuickTile.Trash(0), QuickTile.System("/")), tiles)
    }

    @Test
    fun `a blank bookmark label falls back to the folder name`() {
        val entries = bookmarkEntries(listOf(io.github.xnick417x.hatch.data.Bookmark("$ROOT/Work", " ")), volumes, missing = { false })
        assertEquals("Work", entries.single().label)
    }
}
