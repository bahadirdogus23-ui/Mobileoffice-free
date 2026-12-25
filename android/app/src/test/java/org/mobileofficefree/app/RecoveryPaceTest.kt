package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryPaceTest {
    private val pace = RecoveryPace()
    private var now = 1_000_000L

    /** One look of the loop, [RECOVERY_FIRST_MS] after the one before; a due copy takes [took] ms. */
    private fun look(edits: Long, took: Long = 100, works: Boolean = true): Boolean {
        now += RECOVERY_FIRST_MS
        if (!pace.due(edits, now)) return false
        now += took
        pace.tried(edits, works, now, took)
        return true
    }

    @Test
    fun theFirstEditIsCopiedAtTheNextLook() {
        assertTrue(look(1))
    }

    @Test
    fun whatWasTypedAfterACopyIsCopiedAtThePause() {
        assertTrue(look(1))
        // Still typing: not at every look…
        assertFalse(look(2))
        assertFalse(look(3))
        // …but as soon as it pauses.
        assertTrue(look(3))
    }

    @Test
    fun typingWithoutAPauseIsCopiedEveryHalfMinute() {
        var edits = 0L
        val copies = (1..120).count { look(++edits) }
        // Ten minutes: about every 30 seconds.
        assertTrue("$copies copies", copies in 15..21)
    }

    @Test
    fun nothingIsCopiedAgainWhileNothingChanged() {
        assertTrue(look(1))
        assertEquals(0, (1..720).count { look(1) })
        // The app going to the background asks for a copy only when the last one is not enough.
        assertTrue(pace.holds(1))
        assertFalse(pace.holds(2))
    }

    @Test
    fun aCopyThatTakesLongIsMadeLessOften() {
        // A large presentation: five seconds a copy. Changed between every two looks…
        var edits = 0L
        val from = now
        var copying = 0L
        repeat(120) { if (look(++edits, took = 5_000)) copying += 5_000 }
        // …the copies take about a tenth of the time at most.
        assertTrue("$copying of ${now - from}", copying * 8 < now - from)
        // At a pause too.
        assertTrue(generateSequence { look(edits, took = 5_000) }.take(20).any { it })
    }

    @Test
    fun aCopyThatFailedIsNotTriedAtEveryLook() {
        val tries = (1..60).count { look(7, works = false) }
        // Five minutes with no room for it: about ten tries, and never taken for one that is there.
        assertTrue("$tries tries", tries in 5..11)
        assertFalse(pace.holds(7))
    }

    @Test
    fun afterASaveEverythingStartsAgain() {
        look(1)
        pace.reset()
        assertFalse(pace.holds(1))
        assertTrue(look(2))
    }
}
