package io.github.xnick417x.hatch.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// The run survives the app's death and Android 15's dataSync timeout.
@RunWith(AndroidJUnit4::class)
class ServiceWalkTest : WalkBase() {
    private val dir = File("/storage/emulated/0/Download/hatch-walk-service")
    private val archive = File(dir, "service.zip")
    private val running = File("/storage/emulated/0/Download/.hatch-walk-running")

    @Before
    fun setUp() = prepare()

    // walk.sh waits for the marker, then kills the app with kill -9.
    @Test
    fun startThenDie() {
        fresh()
        openArchive(archive, "application/zip")
        extractHere()
        waitForOutput()
        running.writeText("running")
        Thread.sleep(120_000)
        fail("The app was not killed while extracting")
    }

    @Test
    fun continueAfterDeath() {
        running.delete()
        assertTrue("The killed run's archive is gone already", archive.exists())
        openArchive(archive, "application/zip")
        tap("Continue")
        continueUntilGone(archive, 300_000)
        compare()
    }

    @Test
    fun timeoutPauses() {
        // Short and set early, so a fast runner can't finish before the timeout.
        shell("device_config set_sync_disabled_for_tests persistent")
        shell("device_config put activity_manager data_sync_fgs_timeout_duration 2000")
        fresh()
        try {
            openArchive(archive, "application/zip")
            extractHere()
            waitForOutput()
            device.pressHome()
            // Android ends the foreground service; the stopped service record may linger a while.
            val stopped = waitFor(60_000) { !serviceInForeground() }
            assertTrue("Still in the foreground after the timeout: ${services()}", stopped)
            val size = settledLength()
            Thread.sleep(5_000)
            assertTrue("The archive is gone: the run finished before the timeout", archive.exists())
            assertEquals("The run went on after the timeout", size, archive.length())
        } finally {
            shell("device_config delete activity_manager data_sync_fgs_timeout_duration")
            shell("device_config set_sync_disabled_for_tests none")
        }
        openArchive(archive, "application/zip")
        tap("Continue")
        continueUntilGone(archive, 300_000)
        compare()
    }

    private fun fresh() {
        running.delete()
        dir.deleteRecursively()
        dir.mkdirs()
        writeZip()
    }

    private fun waitForOutput() {
        val out = File(dir, "service")
        val ok = waitFor(60_000) { out.walkTopDown().any { it.isFile && it.length() > 0 } }
        if (!ok) fail("Nothing was extracted. On screen: ${screenTexts()}")
    }

    // The pause still saves the finished files, which cuts the archive once.
    private fun settledLength(): Long {
        var size = archive.length()
        var since = System.currentTimeMillis()
        val settled = waitFor(60_000) {
            val now = archive.length()
            if (now != size) {
                size = now
                since = System.currentTimeMillis()
            }
            System.currentTimeMillis() - since >= 5_000
        }
        assertTrue("The archive kept shrinking after the timeout", settled)
        return size
    }

    private fun services() = shell("dumpsys activity services $pkg/io.github.xnick417x.hatch.engine.ExtractionService")

    private fun serviceInForeground() = "isForeground=true" in services()

    private fun waitFor(millis: Long, check: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < until) {
            if (check()) return true
            Thread.sleep(500)
        }
        return check()
    }

    private fun compare() {
        Thread.sleep(1_000)
        val differ = (0 until COUNT).filter { i ->
            val f = File(dir, name(i))
            !f.isFile || !f.readBytes().contentEquals(bytes(i))
        }
        assertTrue("These files differ from the archive's: ${differ.map(::name)}", differ.isEmpty())
        assertEquals("Leftover files beside the output", COUNT, dir.walkTopDown().count { it.isFile })
        dir.deleteRecursively()
    }

    // Big enough to outlast 5 s; contents come from the index alone.
    private fun writeZip() {
        ZipOutputStream(archive.outputStream().buffered()).use { zip ->
            for (i in 0 until COUNT) {
                val data = bytes(i)
                val entry = ZipEntry(name(i))
                entry.method = ZipEntry.STORED
                entry.size = data.size.toLong()
                entry.compressedSize = data.size.toLong()
                entry.crc = CRC32().apply { update(data) }.value
                zip.putNextEntry(entry)
                zip.write(data)
                zip.closeEntry()
            }
        }
    }

    private fun name(i: Int) = "service/part${i % 7}/file $i.bin"

    private fun bytes(i: Int) = ByteArray(SIZE + i) { ((it * 31 + i * 17) % 251).toByte() }

    private companion object {
        const val COUNT = 1500
        const val SIZE = 128 * 1024
    }
}
