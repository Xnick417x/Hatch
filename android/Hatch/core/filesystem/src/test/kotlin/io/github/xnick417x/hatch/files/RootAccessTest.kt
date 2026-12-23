package io.github.xnick417x.hatch.files

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootAccessTest {
    @Test
    fun `quotes names with spaces and single quotes for sh`() {
        assertEquals("'/data/my folder'", RootAccess.quote("/data/my folder"))
        assertEquals("'/data/it'\\''s'", RootAccess.quote("/data/it's"))
    }

    @Test
    fun `parses a folder line`() {
        val item = RootAccess.parseEntry("/data", "d|0|3452|1700000000|app")!!
        assertEquals("/data/app", item.path)
        assertTrue(item.isDirectory)
        assertTrue(item.canRead)
        assertFalse(item.canWrite)
        assertEquals(0L, item.size)
        assertEquals(1_700_000_000_000L, item.lastModified)
    }

    @Test
    fun `parses a file line whose name holds the separator`() {
        val item = RootAccess.parseEntry("/", "f|1|42|5|odd|name.txt")!!
        assertEquals("/odd|name.txt", item.path)
        assertEquals("odd|name.txt", item.name)
        assertFalse(item.isDirectory)
        assertTrue(item.isSymlink)
        assertEquals(42L, item.size)
    }

    @Test
    fun `marks dot names hidden and skips broken lines`() {
        assertTrue(RootAccess.parseEntry("/data", "f|0|1|1|.hidden")!!.isHidden)
        assertNull(RootAccess.parseEntry("/data", "garbage"))
        assertNull(RootAccess.parseEntry("/data", "f|0|1|1|"))
        assertNull(RootAccess.parseEntry("/data", "x|0|1|1|name"))
    }

    @Test
    fun `renaming replaces a file only when told to and never a folder`() {
        assertEquals(
            "{ [ -e '/data/b' ] || [ -L '/data/b' ]; } && exit 44\nmv -- '/data/a' '/data/b'",
            RootAccess.renameScript("/data/a", "/data/b", overwrite = false).replace(Regex("exit \\d+"), "exit 44"),
        )
        val over = RootAccess.renameScript("/data/a", "/data/b", overwrite = true)
        assertTrue(over.startsWith("{ [ -d '/data/b' ] || { [ -d '/data/a' ] && [ -e '/data/b' ]; }; } && exit "))
        assertTrue(over.endsWith("\nmv -f -- '/data/a' '/data/b'"))
    }

    // Runs a script in a plain shell, as Shizuku's shell would.
    private fun sh(script: String): Int = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start().run {
        inputStream.readBytes()
        waitFor()
    }

    @Test
    fun `saving keeps the same file and one backup of the first version`() {
        val dir = Files.createTempDirectory("root save's").toFile()
        val staged = File(dir, "staged")
        val file = File(dir, "it's a script.sh").apply { writeText("old") }
        file.setExecutable(true, true)
        val link = File(dir, "link").toPath()
        Files.createSymbolicLink(link, file.toPath())
        val key = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java).fileKey()
        val backup = File(file.path + RootAccess.BACKUP)

        staged.writeText("new")
        assertEquals(0, sh(RootAccess.saveScript(staged.path, file.path)))
        assertEquals("new", file.readText())
        assertEquals("old", backup.readText())
        assertTrue(file.canExecute())
        assertFalse(PosixFilePermission.OWNER_EXECUTE in Files.getPosixFilePermissions(backup.toPath()))
        assertEquals(key, Files.readAttributes(file.toPath(), BasicFileAttributes::class.java).fileKey())

        // Through a link the real file changes and the link stays.
        staged.writeText("newer")
        assertEquals(0, sh(RootAccess.saveScript(staged.path, link.toString())))
        assertTrue(Files.isSymbolicLink(link))
        assertEquals("newer", file.readText())
        assertEquals("old", backup.readText())
        assertFalse(File(staged.path + ".old").exists())
        dir.deleteRecursively()
    }

    @Test
    fun `saving makes a new file and refuses a folder or a missing parent`() {
        val dir = Files.createTempDirectory("rootsave").toFile()
        val staged = File(dir, "staged").apply { writeText("text") }
        val made = File(dir, "made.txt")
        assertEquals(0, sh(RootAccess.saveScript(staged.path, made.path)))
        assertEquals("text", made.readText())
        assertFalse(File(made.path + RootAccess.BACKUP).exists())
        val folder = File(dir, "folder").apply { mkdir() }
        assertEquals(1, sh(RootAccess.saveScript(staged.path, folder.path)))
        assertEquals(1, sh(RootAccess.saveScript(staged.path, "${dir.path}/none/x.txt")))
        dir.deleteRecursively()
    }

    @Test
    fun `protects the folders holding every app's and nothing inside them`() {
        listOf("/", "/storage/emulated/0", "/storage/emulated/0/Android", "/storage/emulated/0/Android/data/", "/storage/1234-5678/Android/obb")
            .forEach { assertTrue(it, RootAccess.isProtected(it)) }
        listOf("/storage/emulated/0/Download", "/storage/emulated/0/Android/data/com.example", "/storage/1234-5678/Android/obb/com.example")
            .forEach { assertFalse(it, RootAccess.isProtected(it)) }
    }

    @Test
    fun `reads how much a process has written`() {
        assertEquals(1234L, RootShell.writtenBytes("rchar: 5\nwchar: 1234\nsyscr: 1"))
        assertNull(RootShell.writtenBytes(""))
    }

    @Test
    fun `knows path parts`() {
        assertEquals("/", RootAccess.parentPath("/data"))
        assertEquals("/data", RootAccess.parentPath("/data/app/"))
        assertNull(RootAccess.parentPath("/"))
        assertEquals("app", RootAccess.nameOfPath("/data/app/"))
        assertEquals("/x", RootAccess.childPath("/", "x"))
    }

    @Test
    fun aCopyKnowsWhichFileItCameFrom() {
        val copy = RootAccess.copyFor("/data/adb/my module.zip", java.io.File("/cache"))
        assertEquals("/data/adb/my module.zip", RootAccess.originOf(copy.path))
        assertEquals(null, RootAccess.originOf("/storage/emulated/0/Download/a.zip"))
    }

    @Test
    fun clearingTheWorkFolderNeverFollowsLinks() = kotlinx.coroutines.runBlocking<Unit> {
        val base = java.nio.file.Files.createTempDirectory("work").toFile()
        val real = java.io.File(base, "real").apply { mkdirs() }
        val keep = java.io.File(real, "keep.txt").apply { writeText("keep") }
        val work = java.io.File(base, "work").apply { mkdirs() }
        java.nio.file.Files.createSymbolicLink(java.io.File(work, "link").toPath(), real.toPath())
        RootAccess.clearWork(work)
        assertEquals(false, work.exists())
        assertEquals("keep", keep.readText())
        base.deleteRecursively()
    }

    @Test
    fun shizukuOnlyReachesOtherAppsSharedFolders() {
        RootAccess.shizuku = true
        try {
            assertEquals(true, RootAccess.reaches("/storage/emulated/0/Android/data/com.a/files"))
            assertEquals(true, RootAccess.neededToExtract("/storage/emulated/0/Download/a.zip", "/storage/emulated/0/Android/obb/com.a"))
            assertEquals(false, RootAccess.reaches("/data/data/com.a"))
            assertEquals(false, RootAccess.reaches("/storage/emulated/0/Download"))
        } finally {
            RootAccess.shizuku = false
        }
        assertEquals(false, RootAccess.reaches("/storage/emulated/0/Android/data/com.a"))
    }

    @Test
    fun systemFoldersAreReadThroughShizukuButNeverChanged() {
        RootAccess.shizuku = true
        try {
            for (p in listOf("/", "/storage", "/storage/emulated", "/system/etc/hosts", "/data", "/data/local/tmp")) {
                assertEquals(p, true, RootAccess.reads(p))
                assertEquals(p, false, RootAccess.reaches(p))
            }
            for (p in listOf("/storage/emulated/0/Download", "/storage/1234-5678/a", "/sdcard", "/data/data/com.a", "/data/user/0/com.a")) {
                assertEquals(p, false, RootAccess.reads(p))
            }
            assertEquals(true, RootAccess.reads("/storage/emulated/0/Android/data/com.a"))
        } finally {
            RootAccess.shizuku = false
        }
        assertEquals(false, RootAccess.reads("/"))
    }

    @Test
    fun appFolderIsTheOneInsideAndroidDataOrObb() {
        assertEquals("/storage/emulated/0/Android/data/com.a", RootAccess.appFolder("/storage/emulated/0/Android/data/com.a/files/x"))
        assertEquals("/storage/emulated/0/Android/obb/com.a", RootAccess.appFolder("/storage/emulated/0/Android/obb/com.a/"))
        assertEquals(null, RootAccess.appFolder("/storage/emulated/0/Android/data"))
        assertEquals(null, RootAccess.appFolder("/data/data/com.a/files"))
    }
}
