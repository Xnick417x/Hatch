package io.github.xnick417x.hatch.app

import io.github.xnick417x.hatch.engine.TaskKind
import io.github.xnick417x.hatch.engine.TaskPhase
import io.github.xnick417x.hatch.engine.TaskRequest
import io.github.xnick417x.hatch.engine.TaskState
import io.github.xnick417x.hatch.files.HalfExtracted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BusyTest {
    private fun task(archive: String, output: String?, writes: String? = null) = TaskState(
        id = 1,
        kind = TaskKind.EXTRACT,
        request = TaskRequest.Extract(archive, output, 0, false, false, null, output == null, writes),
        name = archive.substringAfterLast('/'),
        phase = TaskPhase.WORKING,
        output = output,
    )

    @Test
    fun theArchiveItsVolumesAndProgressFilesAreBusy() {
        val t = task("/d/Download/game.7z.001", "/d/Games/game")
        for (p in listOf("/d/Download/game.7z.001", "/d/Download/game.7z.002", "/d/Download/game.7z.001.hatchzip", "/d/Download/game.7z.001.hatchzip-tail", "/d/Download")) {
            assertTrue(p, Busy.touches(t, p))
        }
        assertFalse(Busy.touches(t, "/d/Download/other.zip"))
        assertFalse(Busy.touches(t, "/d/Download/gamer.7z.001"))
    }

    @Test
    fun aDedicatedOutputFolderIsBusyInsideAndAround() {
        val t = task("/d/Download/game.zip", "/d/Games/game")
        assertTrue(Busy.touches(t, "/d/Games/game/level1.dat"))
        assertTrue(Busy.touches(t, "/d/Games"))
        assertFalse(Busy.touches(t, "/d/Games/other"))
    }

    @Test
    fun extractingNextToTheArchiveLeavesTheRestOfTheFolderUsableWhenItsTopIsKnown() {
        // The archive's single top folder has a name of its own.
        val t = task("/d/Download/MyGame-v1.2.zip", "/d/Download", writes = "/d/Download/MyGame")
        assertTrue(Busy.touches(t, "/d/Download/MyGame/levels"))
        assertTrue(Busy.touches(t, "/d/Download"))
        assertFalse(Busy.touches(t, "/d/Download/photos.zip"))
    }

    @Test
    fun extractingNextToTheArchiveWithUnknownTopLeavesSiblingsUsable() {
        val t = task("/d/Download/MyGame-v1.2.zip", "/d/Download")
        assertTrue(Busy.touches(t, "/d/Download/MyGame-v1.2.zip"))
        assertTrue(Busy.touches(t, "/d/Download"))
        assertFalse(Busy.touches(t, "/d/Download/notes.txt"))
        assertFalse(Busy.touches(t, "/d/Download/other.zip"))
        // Before the output is known, only archive and parent are locked.
        val fresh = task("/d/Download/game.zip", null)
        assertTrue(Busy.touches(fresh, "/d/Download/game.zip"))
        assertTrue(Busy.touches(fresh, "/d/Download"))
        assertFalse(Busy.touches(fresh, "/d/Download/whatever.txt"))
        assertFalse(Busy.touches(fresh, "/d/Music/song.mp3"))
    }

    @Test
    fun setsFollowEachFormatsVolumeNames() {
        assertTrue(HalfExtracted.inSet("game.7z.001", "game.7z.002"))
        assertTrue(HalfExtracted.inSet("Game.7z.001", "game.7Z.010"))
        assertTrue(HalfExtracted.inSet("game.part1.rar", "game.part02.rar"))
        assertTrue(HalfExtracted.inSet("game.rar", "game.r00"))
        assertTrue(HalfExtracted.inSet("game.zip", "game.z01"))
        assertTrue(HalfExtracted.inSet("game.zip", "game.zip.hatchzip-tail"))
        assertTrue(HalfExtracted.inSet("logs.tar.xz", "logs.tar.xz.hatchzip-state-0"))
        assertTrue(HalfExtracted.inSet("logs.tar.xz", "logs.tar.xz.hatchzip-folders"))
        assertTrue(HalfExtracted.inSet("game.tar.xz.001", "game.tar.xz.003"))
        // The same base name in another format is another archive.
        assertFalse(HalfExtracted.inSet("game.7z.001", "game.zip"))
        assertFalse(HalfExtracted.inSet("setup.zip", "setup.exe"))
    }

    @Test
    fun aTestOnlyHoldsItsArchive() {
        val t = TaskState(
            id = 2,
            kind = TaskKind.TEST,
            request = TaskRequest.Test("/d/Download/game.zip", null),
            name = "game.zip",
            phase = TaskPhase.VERIFYING,
        )
        assertTrue(Busy.touches(t, "/d/Download/game.zip"))
        assertFalse(Busy.touches(t, "/d/Download/notes.txt"))
    }

    @Test
    fun theTopFolderMatchesWhateverCaseIsOnDisk() {
        val t = task("/d/Download/MyGame-v1.2.zip", "/d/Download", writes = "/d/Download/MyGame")
        assertTrue(Busy.touches(t, "/d/Download/mygame"))
    }

    @Test
    fun sharedStorageFoldersMatchInAnyCase() {
        val t = task("/storage/emulated/0/Download/game.zip", "/storage/emulated/0/Games/game")
        assertTrue(Busy.touches(t, "/storage/emulated/0/games/GAME/level1.dat"))
        assertTrue(Busy.touches(t, "/storage/emulated/0/download/GAME.zip"))
        assertFalse(Busy.touches(t, "/storage/emulated/0/Games/other"))
    }

    @Test
    fun `several shared parts of a set become one extraction`() {
        val d = "/storage/emulated/0/Download"
        assertEquals(
            listOf("$d/game.7z.001", "$d/game.rar", "$d/b.part1.rar", "$d/logs.zip", "$d/x/game.7z.002"),
            onePerSet(
                listOf(
                    "$d/game.7z.002", "$d/game.7z.001", "$d/game.7z.003", "$d/game.r00", "$d/game.rar",
                    "$d/b.part2.rar", "$d/b.part1.rar", "$d/logs.zip", "$d/logs.zip", "$d/x/game.7z.002",
                ),
            ),
        )
    }
}
