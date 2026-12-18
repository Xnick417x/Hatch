package io.github.xnick417x.hatch.feature.browser

import io.github.xnick417x.hatch.files.ArchiveFormat
import io.github.xnick417x.hatch.files.ClipMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NamesTest {
    @Test
    fun insideMeansBelowNotJustSharingAPrefix() {
        assertTrue(isSameOrInside("/a/b", "/a/b"))
        assertTrue(isSameOrInside("/a/b/c", "/a/b"))
        assertFalse(isSameOrInside("/a/bc", "/a/b"))
        assertTrue(isSameOrInside("/system", "/"))
    }

    @Test
    fun parentsAndNamesOfAndroidPaths() {
        assertEquals("/storage/emulated/0", parentOf("/storage/emulated/0/Download"))
        assertEquals("/", parentOf("/system"))
        assertNull(parentOf("/"))
        assertEquals("Download", nameOf("/storage/emulated/0/Download/"))
        assertEquals("/", nameOf("/"))
        assertEquals("/a.zip", childOf("/", "a.zip"))
        assertEquals("/x/a.zip", childOf("/x", "a.zip"))
    }

    @Test
    fun stemKeepsDoubleExtensionsTogether() {
        assertEquals("photo", stemOf("photo.jpg", false))
        assertEquals("logs", stemOf("logs.tar.gz", false))
        assertEquals(".bashrc", stemOf(".bashrc", false))
        assertEquals("my.folder", stemOf("my.folder", true))
    }

    @Test
    fun aFolderAnotherSharedArchiveTookIsNumbered() {
        val d = "/storage/emulated/0/Download/game"
        assertEquals(d, unusedIn(emptySet(), d))
        assertEquals("$d (2)", unusedIn(setOf(d), d))
        assertEquals("$d (3)", unusedIn(setOf(d, "$d (2)"), d))
    }

    @Test
    fun archiveFolderNameStripsSplitAndDoubleExtensions() {
        assertEquals("game", archiveFolderName("game.zip"))
        assertEquals("logs", archiveFolderName("logs.tar.xz"))
        assertEquals("bundle", archiveFolderName("bundle.tar.xz.gz"))
        assertEquals("game", archiveFolderName("game.7z.001"))
        assertEquals("movie", archiveFolderName("movie.part01.rar"))
        assertEquals("data", archiveFolderName("data.z01"))
        assertEquals("..zip-extracted", archiveFolderName("..zip"))
    }

    @Test
    fun zipNameComesFromTheItemOrTheFolder() {
        assertEquals("photo.zip", defaultZipName(listOf("photo.jpg" to false), "Camera"))
        assertEquals("Holiday.zip", defaultZipName(listOf("Holiday" to true), "Camera"))
        assertEquals("Camera.zip", defaultZipName(listOf("a.jpg" to false, "b.jpg" to false), "Camera"))
        assertEquals("Archive.zip", defaultZipName(listOf("a" to false, "b" to false), "", fallback = "Archive"))
    }

    @Test
    fun zipExtensionIsAddedOnce() {
        assertEquals("a.zip", withZipExtension("a"))
        assertEquals("a.ZIP", withZipExtension(" a.ZIP "))
    }

    @Test
    fun archiveNameForFormatPreservesTarAndSingleFileExtensions() {
        assertEquals(
            "backup.tar.xz",
            archiveNameForFormat("backup.zip", ArchiveFormat.ZIP, ArchiveFormat.XZ, "backup.tar"),
        )
        assertEquals(
            "backup.tar.gz",
            archiveNameForFormat("backup.tar.xz", ArchiveFormat.XZ, ArchiveFormat.GZ, "backup.tar"),
        )
        assertEquals(
            "backup.zip",
            archiveNameForFormat("backup.tar.gz", ArchiveFormat.GZ, ArchiveFormat.ZIP, "backup.tar"),
        )
        assertEquals(
            "notes.txt.gz",
            archiveNameForFormat("notes.zip", ArchiveFormat.ZIP, ArchiveFormat.GZ, "notes.txt"),
        )
        assertEquals(
            "bundle.tar.xz.gz",
            archiveNameForFormat("bundle.zip", ArchiveFormat.ZIP, ArchiveFormat.GZ, "bundle.tar.xz"),
        )
        assertEquals(
            "custom.tar.xz",
            archiveNameForFormat("custom.tar", ArchiveFormat.ZIP, ArchiveFormat.XZ, "backup.tar"),
        )
        assertEquals(
            "Photos.7z",
            archiveNameForFormat("Photos.zip", ArchiveFormat.ZIP, ArchiveFormat.SEVEN_Z, null),
        )
    }

    @Test
    fun uniqueNameCountsUpAndIgnoresCase() {
        assertEquals("a.zip", uniqueName("a.zip", setOf("b.zip")))
        assertEquals("a (2).zip", uniqueName("a.zip", setOf("A.ZIP")))
        assertEquals("a (3).zip", uniqueName("a.zip", setOf("a.zip", "a (2).zip")))
        assertEquals("New folder (2)", uniqueName("New folder", setOf("New folder"), isDirectory = true))
        assertEquals("logs (2).tar.gz", uniqueName("logs.tar.gz", setOf("logs.tar.gz")))
    }

    @Test
    fun pasteProblems() {
        assertEquals(PasteProblem.IntoItself("b"), pasteProblem(listOf("/x/b"), ClipMode.COPY, "/x/b/c"))
        assertEquals(PasteProblem.IntoItself("b"), pasteProblem(listOf("/x/b"), ClipMode.CUT, "/x/b"))
        assertEquals(PasteProblem.SameFolder(1), pasteProblem(listOf("/x/a.txt"), ClipMode.CUT, "/x"))
        // A copy into the same folder is a duplicate prompt case.
        assertNull(pasteProblem(listOf("/x/a.txt"), ClipMode.COPY, "/x"))
        assertNull(pasteProblem(listOf("/x/b"), ClipMode.CUT, "/x/bc"))
    }

    @Test
    fun readOnlyReasons() {
        val v = FakeVolumes.internal()
        assertEquals(ReadOnlyReason.SYSTEM, readOnlyReason("/", null, true))
        assertEquals(ReadOnlyReason.OTHER_APPS, readOnlyReason("$ROOT/Android/data/com.example", v, true))
        assertEquals(ReadOnlyReason.READ_ONLY_VOLUME, readOnlyReason(ROOT, v.copy(isReadOnly = true), true))
        assertEquals(ReadOnlyReason.NOT_ALLOWED, readOnlyReason(ROOT, v, false))
        assertNull(readOnlyReason("$ROOT/Download", v, true))
    }
}
