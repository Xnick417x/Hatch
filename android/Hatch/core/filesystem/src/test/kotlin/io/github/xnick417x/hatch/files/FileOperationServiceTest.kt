package io.github.xnick417x.hatch.files

import org.junit.Assert.assertEquals
import org.junit.Test

class FileOperationServiceTest {
    private fun op(id: Long, status: OperationStatus) =
        OperationState(id = id, operation = FileOperation.Copy(listOf("/a"), "/b"), status = status)

    @Test
    fun aCopyThatEndedBeforeTheServiceStartedIsStillToldOnce() {
        val told = mutableSetOf<Long>()
        val list = listOf(op(1, OperationStatus.DONE), op(2, OperationStatus.RUNNING), op(3, OperationStatus.FAILED))
        assertEquals(listOf(1L, 3L), FileOperationService.newlyFinished(list, told).map { it.id })
        assertEquals(emptyList<Long>(), FileOperationService.newlyFinished(list, told).map { it.id })
        assertEquals(listOf(2L), FileOperationService.newlyFinished(listOf(op(2, OperationStatus.DONE)), told).map { it.id })
    }
}
