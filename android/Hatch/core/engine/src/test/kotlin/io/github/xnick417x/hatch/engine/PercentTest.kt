package io.github.xnick417x.hatch.engine

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class PercentTest {
    @Test
    fun percentFollowsTheLanguage() {
        assertEquals("42%", percentText(0.429f, Locale.US))
        assertEquals("0.4%", percentText(0.004f, Locale.US))
        assertEquals("0.1%", percentText(0.00001f, Locale.US))
        assertEquals("0%", percentText(0f, Locale.US))
        assertEquals("100%", percentText(1.5f, Locale.US))
        assertEquals("%42", percentText(0.42f, Locale.forLanguageTag("tr")))
        assertEquals("0,4 %", percentText(0.004f, Locale.GERMANY))
    }
}
