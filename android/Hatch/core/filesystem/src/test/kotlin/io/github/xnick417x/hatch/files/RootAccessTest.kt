package io.github.xnick417x.hatch.files

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import kotlinx.coroutines.runBlocking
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
    fun `a stopped ZIP stays beside its journal`() {
        val dir = Files.createTempDirectory("stopped-zip").toFile()
        val work = File(dir, "a.zip.hatchzip-packing").apply { writeText("x") }
        assertFalse(HalfExtracted.isArchive(work))
        File(dir, "a.zip.hatchzip-pack").writeText("{}")
        assertEquals(File(dir, "a.zip").path, io.github.xnick417x.hatch.engine.Archives.stoppedZip(work.path))
        assertTrue(HalfExtracted.isArchive(work))
        assertTrue(HalfExtracted.within(dir))
        dir.deleteRecursively()
    }

    @Test
    fun `finds half-extracted archives through the shell`() {
        val dir = Files.createTempDirectory("shizuku half's").toFile()
        val inner = File(dir, "in").apply { mkdirs() }
        fun make(name: String, text: String = "x") = File(inner, name).apply { writeText(text) }.path
        val archive = make("a.zip")
        val plain = make("b.zip")
        val part = make("c.zip.002")
        make("a.zip.hatchzip", "{}")
        make("c.zip.001")
        make("c.zip.001.hatchzip", "{}")
        withShell {
            assertEquals(setOf(archive, part), RootAccess.halfExtracted(listOf(archive, plain, part)))
            assertTrue(RootAccess.holdsHalfExtracted(dir.path))
            listOf("a.zip", "a.zip.hatchzip", "c.zip.001", "c.zip.001.hatchzip").forEach { File(inner, it).delete() }
            assertFalse(RootAccess.holdsHalfExtracted(dir.path))
            // A finished run's journal without its archive no longer matters.
            make("d.zip.hatchzip", "{\"done\":true}")
            assertFalse(RootAccess.holdsHalfExtracted(dir.path))
            make("d.zip.hatchzip", "{\"done\":false,\"committed_len\":5}")
            assertTrue(RootAccess.holdsHalfExtracted(dir.path))
        }
        dir.deleteRecursively()
    }

    @Test
    fun `lists files, folders, odd names and links`() {
        val dir = Files.createTempDirectory("shizuku list").toFile()
        File(dir, "folder").mkdirs()
        File(dir, "it's a|b ./c.txt".replace("/", "")).writeText("12345")
        File(dir, ".hidden").writeText("")
        File(dir, "directory|x").writeText("1")
        Files.createSymbolicLink(File(dir, "to folder").toPath(), File(dir, "folder").toPath())
        Files.createSymbolicLink(File(dir, "broken").toPath(), File(dir, "gone").toPath())
        repeat(3000) { File(dir, "many-$it").writeText("m") }
        val items = withShell { RootAccess.list(dir.path, showHidden = true).getOrThrow() }.associateBy { it.name }
        assertEquals(dir.list()!!.toSet(), items.keys)
        assertTrue(items.getValue("folder").isDirectory)
        assertEquals(5L, items.getValue("it's a|b .c.txt").size)
        assertEquals(File(dir, ".hidden").lastModified() / 1000, items.getValue(".hidden").lastModified / 1000)
        assertFalse(items.getValue("directory|x").isDirectory)
        assertTrue(items.getValue("to folder").let { it.isDirectory && it.isSymlink })
        assertTrue(items.getValue("broken").let { !it.isDirectory && it.isSymlink })
        withShell { assertTrue(RootAccess.list(File(dir, "gone").path, showHidden = true).isFailure) }
        dir.deleteRecursively()
    }

    @Test
    fun `a rename that only changes case works and spares another file`() {
        val dir = Files.createTempDirectory("shizuku case").toFile()
        val file = File(dir, "photo's.jpg").apply { writeText("p") }
        val folder = File(dir, "saves").apply { mkdirs() }
        withShell {
            assertEquals("Photo's.JPG", RootAccess.rename(file.path, "Photo's.JPG").getOrThrow().name)
            assertEquals("Saves", RootAccess.rename(folder.path, "Saves").getOrThrow().name)
        }
        assertEquals(setOf("Photo's.JPG", "Saves"), dir.list()!!.toSet())
        // Where case matters, the other name can be another file.
        File(dir, "a").writeText("1")
        File(dir, "A").writeText("2")
        withShell { assertTrue(RootAccess.rename(File(dir, "a").path, "A").isFailure) }
        assertEquals("12", File(dir, "a").readText() + File(dir, "A").readText())
        // Here both names are one file, as on shared storage.
        Files.delete(File(dir, "A").toPath())
        Files.createSymbolicLink(File(dir, "A").toPath(), File(dir, "a").toPath())
        assertEquals(0, sh(RootAccess.caseRenameScript(File(dir, "a").path, File(dir, "A").path, File(dir, "tmp").path)))
        assertFalse(File(dir, "tmp").exists())
        dir.deleteRecursively()
    }

    // Shizuku's part played by a plain shell, or by [answer] when it is given.
    private fun <T> withShell(answer: ((List<String>) -> Process)? = null, block: suspend () -> T): T {
        val before = RootShell.starter
        RootShell.stop()
        RootShell.starter = answer ?: { ProcessBuilder(it).start() }
        try {
            return runBlocking { block() }
        } finally {
            RootShell.stop()
            RootShell.starter = before
        }
    }

    @Test
    fun `copy and move never touch what is already at the target`() {
        val dir = Files.createTempDirectory("shizuku-copy").toFile()
        val source = File(dir, "from/saves").apply { mkdirs() }
        File(source, "new.txt").writeText("new")
        val target = File(dir, "to/saves").apply { mkdirs() }
        File(target, "old.txt").writeText("old")
        withShell {
            assertTrue(RootAccess.copy(source.path, target.path, replace = false).isFailure)
            assertTrue(RootAccess.move(source.path, target.path, replace = false).isFailure)
        }
        assertEquals(listOf("old.txt"), target.list()!!.toList())
        assertEquals("new", File(source, "new.txt").readText())
        dir.deleteRecursively()
    }

    @Test
    fun `no answer is not the same as nothing there`() {
        val dir = Files.createTempDirectory("shizuku-look").toFile()
        val file = File(dir, "a").apply { writeText("a") }
        withShell {
            assertEquals("a", RootAccess.lookup(file.path).getOrThrow()!!.name)
            assertNull(RootAccess.lookup(File(dir, "b").path).getOrThrow())
        }
        withShell({ throw java.io.IOException("stopped") }) {
            assertTrue(RootAccess.lookup(file.path).isFailure)
            assertTrue(RootAccess.copy(file.path, File(dir, "b").path, replace = false).isFailure)
        }
        dir.deleteRecursively()
    }

    @Test
    fun `a failed copy still cleans up after itself`() {
        val dir = Files.createTempDirectory("shizuku-fail").toFile()
        val target = File(dir, "copy")
        withShell { assertTrue(RootAccess.copy(File(dir, "gone").path, target.path, replace = false).isFailure) }
        assertFalse(target.exists())
        dir.deleteRecursively()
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
