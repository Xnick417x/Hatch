package io.github.xnick417x.hatch.files

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemRootFallbackTest {
    private val sampleMounts = sequenceOf(
        "/dev/block/dm-0 / ext4 ro 0 0",
        "tmpfs /apex tmpfs rw 0 0",
        "/dev/block/loop1 /apex/com.android.art ext4 ro 0 0",
        "/dev/block/dm-1 /system_ext ext4 ro 0 0",
        "/dev/block/dm-2 /vendor ext4 ro 0 0",
        "fuse /storage/emulated/0 fuse rw 0 0",
        "vfat /storage/1234-ABCD vfat rw 0 0",
    )

    @Test
    fun `extracts direct children of root from mount table`() {
        val children = LocalFileRepository.fallbackChildNamesFromMounts("/", sampleMounts)
        assertEquals(setOf("apex", "system_ext", "vendor", "storage"), children)
    }

    @Test
    fun `extracts direct children of storage and apex from mount table`() {
        assertEquals(
            setOf("emulated", "1234-ABCD"),
            LocalFileRepository.fallbackChildNamesFromMounts("/storage", sampleMounts),
        )
        assertEquals(
            setOf("0"),
            LocalFileRepository.fallbackChildNamesFromMounts("/storage/emulated", sampleMounts),
        )
        assertEquals(
            setOf("com.android.art"),
            LocalFileRepository.fallbackChildNamesFromMounts("/apex", sampleMounts),
        )
    }

    @Test
    fun `search finds what the folder list shows at the root`() = runBlocking {
        val found = LocalFileRepository().search("/", "etc", showHidden = false, limit = 1).toList()
        assertEquals(listOf("/etc"), found.map { it.path })
    }

    @Test
    fun `search from the root leaves out kernel folders and storage seen twice`() {
        assertFalse(LocalFileRepository.searchesInto("/proc", from = "/"))
        assertFalse(LocalFileRepository.searchesInto("/data/media", from = "/data"))
        assertTrue(LocalFileRepository.searchesInto("/storage/emulated", from = "/"))
        assertTrue(LocalFileRepository.searchesInto("/mnt/vendor", from = "/mnt"))
    }
}
