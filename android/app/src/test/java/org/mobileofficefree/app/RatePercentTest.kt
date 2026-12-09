package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RatePercentTest {
    @Test
    fun turkishAndPlainNumbersAreRead() {
        assertEquals(20.0, RatePercent.parse("20")!!, 0.0)
        assertEquals(2.5, RatePercent.parse("2,5")!!, 0.0)
        assertEquals(4.5, RatePercent.parse(" 4.5 ")!!, 0.0)
        assertEquals(5.0, RatePercent.parse("%5")!!, 0.0)
        assertEquals(5.0, RatePercent.parse("5 %")!!, 0.0)
        assertEquals(0.5, RatePercent.parse(",5")!!, 0.0)
        assertEquals(0.0, RatePercent.parse("0")!!, 0.0)
        assertEquals(100.0, RatePercent.parse("100")!!, 0.0)
        assertEquals(12.3456, RatePercent.parse("12,3456")!!, 0.0)
        // While typing "5,5" the field briefly holds "5,": not an error.
        assertEquals(5.0, RatePercent.parse("5,")!!, 0.0)
    }

    @Test
    fun anythingElseIsRefused() {
        for (bad in listOf("", "  ", "%", "abc", "-5", "100,01", "101", "1e2", "2,5,0", "12,34567", ",", "NaN")) {
            assertNull(bad, RatePercent.parse(bad))
        }
    }

    @Test
    fun percentsAreShownWithoutNeedlessDecimals() {
        assertEquals("20", RatePercent.format(20.0))
        assertEquals("2,5", RatePercent.format(2.5))
        assertEquals("0", RatePercent.format(0.0))
        assertEquals("100", RatePercent.format(100.0))
        assertEquals("12,3456", RatePercent.format(12.3456))
        // What is shown reads back as the same number.
        for (p in listOf(40.0, 5.0, 2.5, 0.25, 33.3333)) assertEquals(p, RatePercent.parse(RatePercent.format(p))!!, 0.0)
    }

    @Test
    fun defaultsAreTheTemplatesRates() {
        assertEquals(listOf(20.0, 40.0, 5.0, 5.0), HakedisRate.entries.map { it.defaultPercent })
    }
}
