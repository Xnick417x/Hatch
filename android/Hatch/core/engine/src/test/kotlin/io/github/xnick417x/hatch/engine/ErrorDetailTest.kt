package io.github.xnick417x.hatch.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ErrorDetailTest {
    @Test
    fun theCodeComesWithTheError() {
        val reply = """{"error":{"kind":"damaged","message":"cut off","detail":{"code":"noSpace","more":42}}}"""
        val e = decodeReply(reply) { it }.exceptionOrNull() as EngineException
        assertEquals(ErrorKind.DAMAGED, e.kind)
        assertEquals(ErrorDetail("noSpace", more = 42), e.detail)
        val plain = decodeReply("""{"error":{"kind":"failed","message":"x","detail":null}}""") { it }.exceptionOrNull() as EngineException
        assertNull(plain.detail)
    }

    @Test
    fun aFailedUpdateKeepsItsCode() {
        val json = """{"type":"failed","message":"m","resumable":true,"detail":{"code":"missingPart","name":"a.7z.003"}}"""
        val u = EngineJson.decodeFromString(EngineUpdate.serializer(), json) as EngineUpdate.Failed
        assertEquals("a.7z.003", u.detail?.name)
    }
}
