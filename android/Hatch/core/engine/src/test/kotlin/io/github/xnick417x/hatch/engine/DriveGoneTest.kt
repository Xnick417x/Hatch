package io.github.xnick417x.hatch.engine

import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveGoneTest {
    @Test
    fun onlyAnUnmountedDriveCountsAsGone() {
        val storage = Files.createTempDirectory("storage").toFile()
        storage.resolve("1234-ABCD/Download").mkdirs()
        storage.resolve("emulated/0").mkdirs()
        assertFalse(Archives.driveGone("${storage.path}/1234-ABCD/Download/a.zip", storage))
        assertTrue(Archives.driveGone("${storage.path}/5678-EF01/a.zip", storage))
        assertFalse(Archives.driveGone("${storage.path}/emulated/0/Download/a.zip", storage))
        assertFalse(Archives.driveGone("/data/user/0/a.zip", storage))
        storage.deleteRecursively()
    }
}
