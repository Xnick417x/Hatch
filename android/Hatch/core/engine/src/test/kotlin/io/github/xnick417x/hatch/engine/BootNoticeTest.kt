package io.github.xnick417x.hatch.engine

import java.nio.file.Files
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Test

class BootNoticeTest {
    @Test
    fun onlyRunsThatCanStillContinueAreNamed() {
        val dir = Files.createTempDirectory("boot").toFile()
        val here = dir.resolve("here.zip").apply { writeText("zip") }
        val emptied = dir.resolve("emptied.7z")
        dir.resolve("emptied.7z.hatchzip").writeText("journal")
        val gone = dir.resolve("gone.rar")
        val saved = listOf(here, emptied, gone).map {
            SavedTask(TaskRequest.Extract(it.path, null, 0, false, false, null, false), it.name)
        }
        val state = dir.resolve("tasks.json")
        state.writeText(EngineJson.encodeToString(ListSerializer(SavedTask.serializer()), saved))
        assertEquals(listOf("here.zip", "emptied.7z"), BootNotice.pausedNames(state))
        assertEquals(emptyList<String>(), BootNotice.pausedNames(dir.resolve("missing.json")))
        dir.deleteRecursively()
    }
}
