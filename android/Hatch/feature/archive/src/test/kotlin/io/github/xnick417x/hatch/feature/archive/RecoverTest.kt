package io.github.xnick417x.hatch.feature.archive

import io.github.xnick417x.hatch.engine.ErrorDetail
import io.github.xnick417x.hatch.engine.ErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoverTest {
    @Test
    fun recoveredFolderDropsTheZipEnding() {
        assertEquals("game", recoveredName("game.zip"))
        assertEquals("game", recoveredName("game.ZIP"))
        assertEquals("game", recoveredName("game.zip.001"))
        assertEquals("game", recoveredName("game.z01"))
        assertEquals("v1.2", recoveredName("v1.2.zip"))
    }

    @Test
    fun onlyDamagedZipsOfferRecovery() {
        val damaged = failed(ErrorDetail("damaged"))
        assertTrue(canRecover(damaged, "/sdcard/a.zip"))
        assertFalse(canRecover(damaged, "/sdcard/a.7z"))
        assertTrue(canRecover(failed(ErrorDetail("cutShort")), "/sdcard/a.zip"))
        assertFalse(canRecover(failed(ErrorDetail("cutShort")), "/sdcard/a.7z"))
        assertFalse(canRecover(failed(ErrorDetail("wrongPassword")), "/sdcard/a.zip"))
        assertFalse(canRecover(failed(null), "/sdcard/a.zip"))
    }

    private fun failed(detail: ErrorDetail?) = ArchiveStatus.Failed(ErrorKind.DAMAGED, "bad", needsRarBuild = false, detail = detail)
}
